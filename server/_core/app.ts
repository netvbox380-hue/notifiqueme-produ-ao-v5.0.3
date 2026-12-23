import express from "express";
import cors from "cors";
import cookieParser from "cookie-parser";
import { Readable } from "stream";

import { getDb } from "../db";
import { files, deliveries, notifications, tenants } from "../../drizzle/schema";
import { and, eq } from "drizzle-orm";
import { getStorageMode, resolveLocalUploadUrl, storageGet, storageHead, LOCAL_UPLOADS_DIR } from "../storage";
import { createExpressMiddleware } from "@trpc/server/adapters/express";
import { assertTenantInScopeOrThrow } from "./ownership";
import { assertAuthenticatedAccess } from "./trpc";
import { confirmLegacyPendingUpload } from "./uploadLifecycle";
import { TRPCError } from "@trpc/server";
import { isPersonalStickerFileKey } from "../../shared/stickerImage";
import { getSanitizedRequestMeta, requestContextMiddleware, updateRequestContext } from "./requestContext";

import { registerOAuthRoutes } from "./oauth";
import { appRouter } from "../routers";
import { createContext } from "./context";
import { ENV } from "./env";
import { processAuthorizedPaymentNotification, processPaymentNotification, processSubscriptionNotification, verifyWebhookSignature } from "./mercadoPago";
import { registerNativeAuthRoutes } from "./nativeAuth";

function normalizeOrigin(origin: string) {
  return origin.replace(/\/$/, "");
}

function isPrivateLanOrigin(o: string) {
  // Ex.: http://192.168.0.12:8888
  return (
    /^https?:\/\/192\.168\./.test(o) ||
    /^https?:\/\/10\./.test(o) ||
    /^https?:\/\/172\.(1[6-9]|2\d|3[0-1])\./.test(o) ||
    /^https?:\/\/[\w-]+\.local(?::\d+)?$/.test(o)
  );
}

/**
 * Cria o app Express SEM dar listen().
 * - Usado pelo Render (index.ts dá listen)
 * - Usado pelo Netlify Functions (serverless-http)
 */
export async function createApp() {
  const app = express();
  app.disable("x-powered-by");
  // Direct/local requests trust no forwarding headers by default. Configure trusted proxy hops explicitly.
  const proxyHops = process.env.TRUST_PROXY_HOPS ?? (process.env.RENDER === "true" ? "1" : "0");
  if (!/^\d+$/.test(proxyHops) || Number(proxyHops) > 5) throw new Error("Invalid TRUST_PROXY_HOPS");
  app.set("trust proxy", Number(proxyHops));
  app.use(requestContextMiddleware);
  app.use((_req, res, next) => {
    res.setHeader("X-Content-Type-Options", "nosniff");
    res.setHeader("X-Frame-Options", "DENY");
    res.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");
    res.setHeader("Permissions-Policy", "camera=(), microphone=(), geolocation=()");
    if (ENV.isProduction) {
      res.setHeader("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
    }
    next();
  });

  // Em produção, não deixa subir sem segredos
  if (ENV.isProduction) {
    if (!ENV.cookieSecret) {
      throw new Error("[ENV] COOKIE_SECRET não definido em produção.");
    }
    if (!ENV.jwtSecret) {
      throw new Error("[ENV] JWT_SECRET não definido em produção.");
    }
  }

  // Healthcheck simples
  app.get("/healthz", (_req, res) => res.status(200).send("ok"));

  // Body
  app.use(express.json({ limit: "2mb" }));
  app.use(express.urlencoded({ extended: true, limit: "2mb" }));

  // Native Android auth uses a separate bearer token class; web cookies remain unchanged.
  registerNativeAuthRoutes(app);

  // Cookies
  app.use(cookieParser(ENV.cookieSecret || "dev-cookie-secret"));

  // CORS somente para API (quando front e api estão em domínios diferentes)
  const allowedOrigins = new Set<string>();

  // Dev only: never allow localhost/loopback origins to make credentialed requests in production.
  if (!ENV.isProduction) {
    allowedOrigins.add("http://localhost:5173");
    allowedOrigins.add("http://localhost:3000");
    allowedOrigins.add("http://localhost:8888");
    allowedOrigins.add("http://127.0.0.1:5173");
    allowedOrigins.add("http://127.0.0.1:3000");
    allowedOrigins.add("http://127.0.0.1:8888");
  }

  const extraOrigins = String(
    process.env.CORS_ALLOWED_ORIGINS || process.env.ALLOWED_ORIGINS || ""
  )
    .split(",")
    .map((v) => normalizeOrigin(v.trim()))
    .filter(Boolean);

  for (const origin of extraOrigins) allowedOrigins.add(origin);

  // Produção / domínio configurado (se existir)
  if (ENV.appUrl) allowedOrigins.add(normalizeOrigin(ENV.appUrl));

  const corsOptions = {
    origin: (origin: string | undefined, callback: (error: Error | null, allow?: boolean) => void) => {
      if (!origin) return callback(null, true);

      const o = normalizeOrigin(origin);

      // ✅ Dev em rede local (celular)
      if (!ENV.isProduction && isPrivateLanOrigin(o)) return callback(null, true);

      if (allowedOrigins.has(o)) return callback(null, true);

      return callback(new Error(`Not allowed by CORS: ${origin}`));
    },
    credentials: true,
    methods: ["GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"],
    allowedHeaders: [
      "Content-Type",
      "Authorization",
      "x-native-device",
      "x-cron-secret",
      "x-trpc-batch",
      "x-trpc-source",
      "trpc-accept",
    ],
  };

  // Preflight (Render usa /api/trpc, Netlify pode chegar como /trpc)
  app.options("/api/trpc", cors(corsOptions));
  app.options("/api/trpc/*", cors(corsOptions));
  app.options("/trpc", cors(corsOptions));
  app.options("/trpc/*", cors(corsOptions));


  /**
   * ✅ Proxy de mídia (principalmente vídeos)
   * - Evita problemas de CORS/Range no S3 (HTML5 video precisa de Range)
   * - Mantém auth/tenant/entrega (deliveries) no backend
   *
   * Uso: /api/media?fileKey=uploads/...
   */
  const mediaHandler = async (req: express.Request, res: express.Response) => {
    try {
      // Block cross-site browser requests that rely on ambient session cookies.
      if (!req.headers.authorization) {
        const originHeader = typeof req.headers.origin === "string" ? normalizeOrigin(req.headers.origin) : "";
        const host = req.get("host");
        const selfOrigin = host ? normalizeOrigin(`${req.protocol}://${host}`) : "";
        const isAllowedOrigin = (o: string) =>
          Boolean(o) &&
          (o === selfOrigin ||
            allowedOrigins.has(o) ||
            (!ENV.isProduction && isPrivateLanOrigin(o)));
        if (originHeader && !isAllowedOrigin(originHeader)) {
          return res.status(403).json({ error: "Origem não autorizada" });
        }
        const fetchSite = String(req.headers["sec-fetch-site"] || "").toLowerCase();
        if (fetchSite === "cross-site") {
          if (extraOrigins.length === 0) {
            return res.status(403).json({ error: "Origem não autorizada" });
          }
          if (!originHeader) {
            let refererOrigin = "";
            const refererHeader = typeof req.headers.referer === "string" ? req.headers.referer : "";
            if (refererHeader) {
              try {
                refererOrigin = normalizeOrigin(new URL(refererHeader).origin);
              } catch {
                refererOrigin = "";
              }
            }
            if (!refererOrigin || !isAllowedOrigin(refererOrigin)) {
              return res.status(403).json({ error: "Origem não autorizada" });
            }
          }
        }
      }

      const ctx = await createContext({ req, res });

      if (ctx.authUnavailable) return res.status(503).json({ error: "Autenticação temporariamente indisponível" });
      if (!ctx.user) {
        return res.status(401).json({ error: "Não autenticado" });
      }
      updateRequestContext({
        userId: ctx.user.id,
        tenantId: ctx.user.tenantId ?? null,
      });
      await assertAuthenticatedAccess(ctx.user, req);

      const fileKey = String(req.params[0] ? `uploads/${req.params[0]}` : req.query.fileKey || "").trim();

      if (!fileKey || !fileKey.startsWith("uploads/") || fileKey.includes("..") || fileKey.includes("\\") || fileKey.includes("\0")) {
        return res.status(400).json({ error: "fileKey inválido" });
      }

      const db = await getDb();
      if (!db) return res.status(503).json({ error: "Banco temporariamente indisponível" });

      const row = (
        await db.select().from(files).where(eq(files.fileKey, fileKey)).limit(1)
      )?.[0];

      if (!row) return res.status(404).json({ error: "Arquivo não encontrado" });

      const currentUser = ctx.user;
      const role = currentUser.role;

      const hasDeliveredAccess = async (tid: number) => {
        if (row.relatedNotificationId) {
          const direct = await db
            .select({ id: deliveries.id })
            .from(deliveries)
            .where(
              and(
                eq(deliveries.notificationId, row.relatedNotificationId),
                eq(deliveries.userId, currentUser.id),
                eq(deliveries.tenantId, tid),
              ),
            )
            .limit(1);
          if (direct.length) return true;
        }
        const viaImageUrl = await db
          .select({ id: deliveries.id })
          .from(deliveries)
          .innerJoin(notifications, eq(notifications.id, deliveries.notificationId))
          .where(
            and(
              eq(deliveries.userId, currentUser.id),
              eq(deliveries.tenantId, tid),
              eq(notifications.tenantId, tid),
              eq(notifications.imageUrl, row.fileKey),
            ),
          )
          .limit(1);
        return viaImageUrl.length > 0;
      };

      // Personal stickers are strictly private to their creator (never exposed to resellers, peer admins, users, or non-owning owner).
      if (isPersonalStickerFileKey(row.fileKey)) {
        if (Number(row.uploadedBy) !== Number(currentUser.id)) {
          return res.status(403).json({ error: "Sem acesso" });
        }
        if (role === "admin" && (!currentUser.tenantId || Number(row.tenantId) !== Number(currentUser.tenantId))) {
          return res.status(403).json({ error: "Sem acesso" });
        }
        if (role !== "admin" && role !== "owner") {
          return res.status(403).json({ error: "Sem acesso" });
        }
      } else if (role === "owner") {
        // owner tem acesso administrativo global
      } else if (role === "reseller") {
        await assertTenantInScopeOrThrow(db, ctx.user, Number(row.tenantId));
      } else if (role === "admin") {
        const tid = Number(ctx.user.tenantId || 0);
        if (!tid || Number(row.tenantId) !== tid) {
          return res.status(403).json({ error: "Sem acesso" });
        }
        const isOwnUpload = Number(row.uploadedBy) === Number(ctx.user.id);
        if (!isOwnUpload && !(await hasDeliveredAccess(tid))) {
          return res.status(403).json({ error: "Sem acesso" });
        }
      } else if (role === "user") {
        const tid = Number(ctx.user.tenantId || 0);
        if (!tid || Number(row.tenantId) !== tid) {
          return res.status(403).json({ error: "Sem acesso" });
        }
        const canDirect = Number(row.uploadedBy) === Number(ctx.user.id);
        if (!canDirect && !(await hasDeliveredAccess(tid))) {
          return res.status(403).json({ error: "Sem acesso" });
        }
      } else {
        return res.status(403).json({ error: "Sem acesso" });
      }

      if (!(await confirmLegacyPendingUpload(db, row))) {
        return res.status(404).json({ error: "Arquivo não encontrado" });
      }

      res.setHeader("Cache-Control", "private, no-store");
      res.setHeader("X-Content-Type-Options", "nosniff");

      // Local delivery stays inside the authorized request, including Range/HEAD,
      // without invoking S3 URL signing.
      if (getStorageMode() === "local") {
        const localUrl = resolveLocalUploadUrl(row.fileKey);
        if (localUrl.startsWith("/uploads-unavailable/")) {
          return res.status(412).json({ error: "Uploads locais indisponíveis no Netlify." });
        }
        if (row.mimeType) res.setHeader("Content-Type", row.mimeType);
        return res.sendFile(row.fileKey.slice("uploads/".length), { root: LOCAL_UPLOADS_DIR, dotfiles: "deny", cacheControl: false }, error => {
          if (error && !res.headersSent) res.status((error as any).status === 404 ? 404 : 500).end();
          else if (error) res.destroy(error);
        });
      }

      // HEAD rápido para VideoView / MediaMetadataRetriever / navegadores:
      // tratado ANTES de storageGet() para nunca assinar URL nem baixar objeto no S3.
      if (req.method === "HEAD") {
        try {
          const head = await storageHead(row.fileKey);
          const contentType = head.contentType || row.mimeType || "application/octet-stream";
          res.setHeader("Content-Type", contentType);
          if (typeof head.size === "number" && head.size >= 0) {
            res.setHeader("Content-Length", String(head.size));
          } else if (typeof row.fileSize === "number" && row.fileSize >= 0) {
            res.setHeader("Content-Length", String(row.fileSize));
          }
          res.setHeader("Accept-Ranges", "bytes");
          return res.status(200).end();
        } catch (headErr: any) {
          const missing = headErr?.name === "NotFound" || headErr?.name === "NoSuchKey" ||
            headErr?.$metadata?.httpStatusCode === 404;
          if (missing) return res.status(404).json({ error: "Arquivo não encontrado" });
          throw headErr;
        }
      }

      // Somente GET em modo S3 assina a URL temporária e busca os bytes no bucket.
      const got = await storageGet(row.fileKey);

      // proxy (S3 signed URL) com suporte a Range
      const headers: Record<string, string> = {};
      const range = req.headers.range;
      if (typeof range === "string" && range) headers["Range"] = range;

      const s3FetchStartedAt = Date.now();
      const upstream = await fetch(got.url, { headers });
      console.info("[STORAGE S3_GET]", {
        key: row.fileKey,
        mode: "s3",
        status: upstream.status,
        ranged: Boolean(headers["Range"]),
        ...getSanitizedRequestMeta({ durationMs: Date.now() - s3FetchStartedAt }),
      });

      res.status(upstream.status);

      // repassa headers importantes p/ video
      const passthrough = [
        "content-type",
        "content-length",
        "content-range",
        "accept-ranges",
        "etag",
        "last-modified",
      ];

      for (const h of passthrough) {
        const v = upstream.headers.get(h);
        if (v) res.setHeader(h, v);
      }
      if (!upstream.headers.get("content-type") && row.mimeType) {
        res.setHeader("Content-Type", row.mimeType);
      }
      if (!upstream.headers.get("accept-ranges")) {
        res.setHeader("Accept-Ranges", "bytes");
      }

      if (!upstream.body) return res.end();

      // ✅ Compat: dependendo do runtime, `fetch()` pode devolver
      // Web ReadableStream (undici) OU Node.js Readable.
      // Se tentarmos `Readable.fromWeb()` num Node stream, explode e vira 500.
      const body: any = upstream.body as any;

      // Node.js Readable
      if (body && typeof body.pipe === "function") {
        res.on("close", () => {
          try { if (!res.writableEnded) body.destroy?.(); } catch {}
        });
        body.pipe(res);
        return;
      }

      // Web ReadableStream
      if (typeof (Readable as any).fromWeb === "function") {
        const nodeStream = (Readable as any).fromWeb(body);
        res.on("close", () => {
          try { if (!res.writableEnded) nodeStream.destroy?.(); } catch {}
        });
        nodeStream.pipe(res);
        return;
      }

      // Fallback extremo (não ideal para vídeos grandes, mas evita 500)
      const buf = Buffer.from(await upstream.arrayBuffer());
      res.end(buf);
    } catch (e) {
      if (e instanceof TRPCError) {
        const status = e.cause?.message === "AUTH_UNAVAILABLE" ? 503 : e.code === "UNAUTHORIZED" ? 401 : e.code === "FORBIDDEN" ? 403 : 500;
        return res.status(status).json({ error: e.message });
      }
      console.error("[media proxy] error:", e);
      return res.status(500).json({ error: "Falha ao carregar mídia" });
    }
  };

  // Netlify Functions: basePath "/.netlify/functions/api" => rota fica "/media"
  app.get("/media", mediaHandler);
  // Render/Express direto (sem redirects)
  app.get("/api/media", mediaHandler);
  app.get("/uploads/*", mediaHandler);
  // Never fall through to public static middleware for upload paths.
  app.use("/uploads", (_req, res) => res.status(404).end());


  // URL pública e estável da logo; o backend renova a URL assinada do storage.
  app.get("/api/tenant-logo/:tenantId", async (req, res) => {
    try {
      const tenantId = Number(req.params.tenantId);
      if (!Number.isInteger(tenantId) || tenantId <= 0) return res.status(400).end();
      const db = await getDb();
      if (!db) return res.status(500).end();
      const [tenant] = await db.select({ fileKey: tenants.brandLogoFileKey }).from(tenants).where(eq(tenants.id, tenantId)).limit(1);
      if (!tenant?.fileKey) return res.status(404).end();
      const got = await storageGet(tenant.fileKey);
      res.setHeader("Cache-Control", "public, max-age=300, stale-while-revalidate=3600");
      if (got.url.startsWith("/uploads/")) {
        if (!tenant.fileKey.startsWith("uploads/") || tenant.fileKey.includes("..") || tenant.fileKey.includes("\\")) return res.status(404).end();
        return res.sendFile(tenant.fileKey.slice("uploads/".length), { root: LOCAL_UPLOADS_DIR, dotfiles: "deny" });
      }
      return res.redirect(302, got.url);
    } catch (error) {
      console.error("[tenant-logo]", error);
      return res.status(500).end();
    }
  });

  // Webhook público do Mercado Pago (a confirmação real é consultada na API do provedor)
  app.post("/api/webhooks/mercado-pago", async (req, res) => {
    try {
      const dataId = String(req.body?.data?.id || req.query?.["data.id"] || req.query?.id || "");
      if (!dataId) return res.status(400).json({ error: "data.id ausente" });
      if (!verifyWebhookSignature(req.headers as any, dataId)) return res.status(401).json({ error: "assinatura inválida" });
      const eventId = String(req.body?.id || req.headers["x-request-id"] || `${req.body?.type || "payment"}:${dataId}`);
      const eventType = String(req.body?.type || req.body?.action || "payment");
      if (/subscription_authorized_payment/i.test(eventType)) {
        await processAuthorizedPaymentNotification(dataId, eventId, eventType, req.body || {});
      } else if (/subscription_preapproval/i.test(eventType)) {
        await processSubscriptionNotification(dataId, eventId, eventType, req.body || {});
      } else {
        await processPaymentNotification(dataId, eventId, eventType, req.body || {});
      }
      return res.status(200).json({ received: true });
    } catch (error) {
      console.error("[MercadoPago webhook]", error);
      return res.status(500).json({ error: "falha ao processar webhook" });
    }
  });

  // tRPC (monta nos dois caminhos)
  const trpcHandler = createExpressMiddleware({
    router: appRouter,
    createContext,
    responseMeta({ errors }) {
      if (errors.length && errors.every(error => error.cause?.message === "AUTH_UNAVAILABLE")) return { status: 503 };
      return {};
    },
  });

  app.use("/api/trpc", cors(corsOptions), trpcHandler);
  app.use("/trpc", cors(corsOptions), trpcHandler);

  // OAuth (opcional)
  if (ENV.oAuthServerUrl) {
    app.use("/oauth", cors(corsOptions));
    registerOAuthRoutes(app);
  }

  return app;
}
