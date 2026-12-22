import { z } from "zod";
import webpush from "web-push";
import { router, protectedProcedure } from "../_core/trpc";
import { ENV } from "../_core/env";
import { getDb } from "../db";
import { pushSubscriptions } from "../../drizzle/schema";
import { and, desc, eq, inArray } from "drizzle-orm";
import { TRPCError } from "@trpc/server";
import { assertRateLimit } from "../_core/rateLimit";

const ALLOWED_PUSH_EXACT_HOSTS = new Set([
  "fcm.googleapis.com",
  "android.googleapis.com",
  "updates.push.services.mozilla.com",
  "updates-autopush.stage.mozaws.net",
  "push.services.mozilla.com",
  "web.push.apple.com",
]);

const ALLOWED_PUSH_HOST_SUFFIXES = [
  ".push.apple.com",
  ".notify.windows.com",
  ".push.services.mozilla.com",
  ".push.samsungosp.com",
];

const MAX_PUSH_SUBSCRIPTIONS_PER_USER = 10;

function isAllowedPushHost(host: string): boolean {
  if (ALLOWED_PUSH_EXACT_HOSTS.has(host)) return true;
  if (ALLOWED_PUSH_HOST_SUFFIXES.some((suffix) => host.endsWith(suffix) && host.length > suffix.length)) {
    return true;
  }
  const extraHosts = String(process.env.PUSH_ALLOWED_HOSTS || "")
    .split(",")
    .map((h) => h.trim().toLowerCase())
    .filter(Boolean);
  return extraHosts.includes(host);
}

export function assertSafePushEndpoint(rawEndpoint: string): string {
  const trimmed = rawEndpoint.trim();
  let parsed: URL;
  try {
    parsed = new URL(trimmed);
  } catch {
    throw new TRPCError({ code: "BAD_REQUEST", message: "Endpoint de push inválido" });
  }
  if (parsed.protocol !== "https:" || parsed.username || parsed.password) {
    throw new TRPCError({ code: "BAD_REQUEST", message: "Endpoint de push deve usar HTTPS válido" });
  }
  const host = parsed.hostname.toLowerCase().replace(/^\[|\]$/g, "");
  const isPrivateOrLocal =
    !host ||
    host === "localhost" ||
    host.endsWith(".localhost") ||
    host.endsWith(".local") ||
    host.endsWith(".internal") ||
    /^127\./.test(host) ||
    /^10\./.test(host) ||
    /^0\./.test(host) ||
    /^169\.254\./.test(host) ||
    /^192\.168\./.test(host) ||
    /^172\.(1[6-9]|2\d|3[01])\./.test(host) ||
    host === "::1" ||
    /^fe80:/i.test(host) ||
    /^f[cd][0-9a-f]{2}:/i.test(host);
  if (isPrivateOrLocal || !isAllowedPushHost(host)) {
    throw new TRPCError({ code: "BAD_REQUEST", message: "Endpoint de push não permitido" });
  }
  return parsed.toString();
}

function ensureVapid() {
  const pub = ENV.vapidPublicKey;
  const priv = ENV.vapidPrivateKey;
  const subj = ENV.vapidSubject || "mailto:admin@notifique-me.local";

  if (!pub || !priv) return false;

  webpush.setVapidDetails(subj, pub, priv);
  return true;
}

async function requireDb() {
  const db = await getDb();
  if (!db) {
    throw new TRPCError({
      code: "INTERNAL_SERVER_ERROR",
      message: "DB indisponível",
    });
  }
  return db;
}

function isExpiredSubscription(error: unknown): boolean {
  const candidate = error as { statusCode?: unknown; status?: unknown; body?: unknown; message?: unknown };
  const statusCode = Number(candidate?.statusCode ?? candidate?.status ?? 0);
  if (statusCode === 404 || statusCode === 410) return true;
  const message = String(candidate?.body ?? candidate?.message ?? error ?? "").toLowerCase();
  return ["expired", "not registered", "unsubscribe", "invalid token"].some((term) => message.includes(term));
}

async function safeSendAndPrune(db: Awaited<ReturnType<typeof requireDb>>, subscription: typeof pushSubscriptions.$inferSelect, payload: string) {
  let timeoutHandle: ReturnType<typeof setTimeout> | undefined;
  try {
    await Promise.race([
      webpush.sendNotification(
        {
          endpoint: subscription.endpoint,
          keys: { p256dh: subscription.p256dh, auth: subscription.auth },
        },
        payload,
        { urgency: "high", TTL: 300 }
      ),
      new Promise<never>((_, reject) => {
        timeoutHandle = setTimeout(() => {
          reject(new Error("Push test timeout (8000ms)"));
        }, 8000);
      }),
    ]);
    return { ok: true as const };
  } catch (error) {
    const expired = isExpiredSubscription(error);
    if (expired) {
      await db
        .delete(pushSubscriptions)
        .where(and(eq(pushSubscriptions.userId, subscription.userId), eq(pushSubscriptions.endpoint, subscription.endpoint)))
        .catch(() => undefined);
    }
    return {
      ok: false as const,
      expired,
      error: error instanceof Error ? error.message : String(error),
    };
  } finally {
    if (timeoutHandle) clearTimeout(timeoutHandle);
  }
}

export const pushRouter = router({
  publicKey: protectedProcedure.query(() => {
    return { publicKey: ENV.vapidPublicKey || "" };
  }),

  diagnostics: protectedProcedure
    .input(z.object({ endpoint: z.string().optional() }))
    .mutation(async ({ ctx, input }) => {
      const db = await requireDb();
      const rows = await db
        .select({
          id: pushSubscriptions.id,
          endpoint: pushSubscriptions.endpoint,
          userAgent: pushSubscriptions.userAgent,
          updatedAt: pushSubscriptions.updatedAt,
        })
        .from(pushSubscriptions)
        .where(eq(pushSubscriptions.userId, ctx.user.id));

      const normalizedEndpoint = input.endpoint?.trim() || null;
      const matching = normalizedEndpoint
        ? rows.filter((row) => row.endpoint === normalizedEndpoint)
        : [];

      const maskEndpoint = (endpoint: string) =>
        endpoint.length > 44
          ? `${endpoint.slice(0, 28)}…${endpoint.slice(-12)}`
          : endpoint;

      const result = {
        checkedAt: new Date().toISOString(),
        userId: ctx.user.id,
        tenantId: ctx.user.tenantId ?? null,
        authenticated: true,
        vapidConfigured: Boolean(ENV.vapidPublicKey && ENV.vapidPrivateKey),
        vapidSubjectConfigured: Boolean(ENV.vapidSubject),
        subscriptionsInDatabase: rows.length,
        endpointProvided: Boolean(normalizedEndpoint),
        endpointMatched: matching.length > 0,
        subscriptions: rows.map((row) => ({
          id: row.id,
          endpoint: maskEndpoint(row.endpoint),
          userAgent: row.userAgent || null,
          updatedAt: row.updatedAt || null,
          matchesCurrentDevice: Boolean(normalizedEndpoint && row.endpoint === normalizedEndpoint),
        })),
      };

      console.info("[PUSH DIAGNOSTICS]", {
        userId: result.userId,
        tenantId: result.tenantId,
        vapidConfigured: result.vapidConfigured,
        subscriptionsInDatabase: result.subscriptionsInDatabase,
        endpointMatched: result.endpointMatched,
      });

      return result;
    }),

  subscribe: protectedProcedure
    .input(
      z.object({
        endpoint: z.string().min(1),
        keys: z.object({
          p256dh: z.string().min(1),
          auth: z.string().min(1),
        }),
        userAgent: z.string().optional(),
      })
    )
    .mutation(async ({ ctx, input }) => {
      await assertRateLimit({
        req: ctx.req,
        key: "push.subscribe",
        scope: String(ctx.user.id),
        limit: 30,
        windowMs: 60_000,
      });
      const db = await requireDb(); // ✅ FIX
      const userId = ctx.user.id;
      const endpoint = assertSafePushEndpoint(input.endpoint);

      console.info("[PUSH SUBSCRIBE] iniciando", {
        userId,
        tenantId: ctx.user.tenantId ?? null,
        endpoint: endpoint.length > 44
          ? `${endpoint.slice(0, 28)}…${endpoint.slice(-12)}`
          : endpoint,
      });

      await db
        .insert(pushSubscriptions)
        .values({
          userId,
          tenantId: ctx.user.tenantId ?? null,
          endpoint,
          p256dh: input.keys.p256dh,
          auth: input.keys.auth,
          userAgent: input.userAgent,
          updatedAt: new Date(),
        } as any)
        .onConflictDoUpdate({
          target: pushSubscriptions.endpoint,
          set: {
            userId,
            tenantId: ctx.user.tenantId ?? null,
            p256dh: input.keys.p256dh,
            auth: input.keys.auth,
            userAgent: input.userAgent,
            updatedAt: new Date(),
          } as any,
        });

      // Keep at most the 10 most recent subscriptions per user to prevent amplification.
      const overflow = await db
        .select({ id: pushSubscriptions.id })
        .from(pushSubscriptions)
        .where(eq(pushSubscriptions.userId, userId))
        .orderBy(desc(pushSubscriptions.updatedAt), desc(pushSubscriptions.id))
        .offset(MAX_PUSH_SUBSCRIPTIONS_PER_USER);
      if (overflow.length) {
        await db
          .delete(pushSubscriptions)
          .where(and(eq(pushSubscriptions.userId, userId), inArray(pushSubscriptions.id, overflow.map((row) => row.id))));
      }

      console.info("[PUSH SUBSCRIBE] subscription salva", {
        userId,
        tenantId: ctx.user.tenantId ?? null,
      });

      return { success: true, syncedAt: new Date().toISOString() };
    }),

  unsubscribe: protectedProcedure
    .input(z.object({ endpoint: z.string().min(1) }))
    .mutation(async ({ ctx, input }) => {
      const db = await requireDb(); // ✅ FIX
      const userId = ctx.user.id;

      await db
        .delete(pushSubscriptions)
        .where(
          and(eq(pushSubscriptions.userId, userId), eq(pushSubscriptions.endpoint, input.endpoint))
        );

      return { success: true };
    }),

  /**
   * Teste de push
   */
  test: protectedProcedure.mutation(async ({ ctx }) => {
    await assertRateLimit({
      req: ctx.req,
      key: "push.test",
      scope: String(ctx.user.id),
      limit: 10,
      windowMs: 60_000,
    });
    if (!ensureVapid()) {
      return { success: false, error: "VAPID não configurado" };
    }

    const db = await requireDb(); // ✅ FIX

    const subs = await db
      .select()
      .from(pushSubscriptions)
      .where(eq(pushSubscriptions.userId, ctx.user.id));

    if (!subs.length) {
      return { success: false, error: "Usuário sem subscription" };
    }

    const payload = JSON.stringify({
      title: "Notifique-me",
      body: "Push funcionando ✅",
      url: "/my-notifications",
      // ✅ ajuda a testar contador no ícone (Android/Chrome)
      badgeCount: 1,
      ts: Date.now(),
    });

    console.info("[PUSH TEST] envio iniciado", {
      userId: ctx.user.id,
      subscriptions: subs.length,
    });

    const results: Awaited<ReturnType<typeof safeSendAndPrune>>[] = new Array(subs.length);
    let cursor = 0;
    const concurrency = Math.min(5, subs.length);
    await Promise.all(
      Array.from({ length: concurrency }, async () => {
        while (cursor < subs.length) {
          const idx = cursor++;
          results[idx] = await safeSendAndPrune(db, subs[idx] as any, payload);
        }
      }),
    );

    const sent = results.filter((result) => result.ok).length;
    const failures = results.filter((result) => !result.ok);

    console.info("[PUSH TEST] resultado", {
      userId: ctx.user.id,
      sent,
      total: subs.length,
      failures: failures.length,
    });

    return {
      success: sent > 0,
      sent,
      total: subs.length,
      expiredRemoved: failures.filter((result) => "expired" in result && result.expired).length,
      errors: failures.map((result) =>
        "expired" in result && result.expired
          ? "Inscrição expirada removida"
          : "Falha ao entregar notificação de teste"
      ),
    };
  }),
});
