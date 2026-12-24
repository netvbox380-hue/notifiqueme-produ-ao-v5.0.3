import { randomBytes } from "node:crypto";
import { z } from "zod";
import { protectedProcedure, router } from "../_core/trpc";
import { getDb } from "../db";
import { files, deliveries, notifications, fileUploadLifecycle } from "../../drizzle/schema";
import { eq, and, sql } from "drizzle-orm";
import { TRPCError } from "@trpc/server";
import { storageCreatePutUrl, storagePut, storageHead, storageDelete } from "../storage";
import { getTenantPlanLimits } from "../_core/credits";
import { assertRateLimit } from "../_core/rateLimit";
import { assertTenantInScopeOrThrow } from "../_core/ownership";
import { confirmLegacyPendingUpload } from "../_core/uploadLifecycle";
import { matchesDeclaredMime } from "../_core/mediaMagic";
import { isPersonalStickerFileKey } from "../../shared/stickerImage";


const allowedTypes = new Set([
  "image/jpeg",
  "image/png",
  "image/gif",
  "image/webp",
  "video/mp4",
  "video/webm",
  "video/quicktime",
  "audio/mpeg",
  "audio/wav",
  "audio/ogg",
]);

function requireTenantId(ctx: any): number {
  const tid = ctx.user?.tenantId;
  if (!tid) throw new TRPCError({ code: "FORBIDDEN", message: "Sem tenant" });
  return tid;
}

function sanitizeFilename(name: string) {
  const base = name.split("/").pop()?.split("\\").pop() ?? "file";
  return base.replace(/[^a-zA-Z0-9._-]/g, "_").slice(0, 180) || "file";
}

function extFromMime(mime: string) {
  if (mime === "image/jpeg") return "jpg";
  if (mime === "image/png") return "png";
  if (mime === "image/gif") return "gif";
  if (mime === "image/webp") return "webp";
  if (mime === "video/mp4") return "mp4";
  if (mime === "video/webm") return "webm";
  if (mime === "video/quicktime") return "mov";
  if (mime === "audio/mpeg") return "mp3";
  if (mime === "audio/wav") return "wav";
  if (mime === "audio/ogg") return "ogg";
  return "bin";
}


async function assertRelatedNotificationScope(db: any, ctx: any, tenantId: number, notificationId?: number) {
  if (!notificationId) return;
  const [row] = await db
    .select({ id: notifications.id })
    .from(notifications)
    .where(and(
      eq(notifications.id, notificationId),
      eq(notifications.tenantId, tenantId),
      eq(notifications.createdBy, Number(ctx.user.id)),
    ))
    .limit(1);
  if (!row) throw new TRPCError({ code: "FORBIDDEN", message: "Notificação fora do seu escopo" });
}
function decodeBase64Data(input: string): Buffer {
  const base64 = input.includes("base64,")
    ? input.split("base64,")[1]
    : input.includes(",")
      ? input.split(",")[1]
      : input;
  return Buffer.from(base64, "base64");
}

export const uploadRouter = router({
  /**
   * ✅ Upload direto via S3 Presigned URL
   * - Evita limites do Netlify CLI / Netlify Functions / body-parser
   * - Mantém compatibilidade: o método `upload` (base64) continua existindo.
   */
  createPutUrl: protectedProcedure
    .input(
      z.object({
        filename: z.string().min(1),
        mimeType: z.string().min(1),
        fileSize: z.number().int().positive(),
        // Explicit opt-in preserves older cached PWA clients.
        createOnly: z.boolean().default(false),
        relatedNotificationId: z.number().optional(),
        tenantId: z.number().optional(),
        isPublic: z.boolean().default(false),
      })
    )
    .mutation(async ({ ctx, input }) => {
      if (ctx.user.role !== "admin" && ctx.user.role !== "owner") {
        throw new TRPCError({
          code: "FORBIDDEN",
          message: "Apenas admin/owner podem enviar arquivos",
        });
      }

      if (!allowedTypes.has(input.mimeType)) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: "Tipo de arquivo não permitido.",
        });
      }

      

      const tenantId =
        ctx.user.role === "owner" ? input.tenantId : requireTenantId(ctx);

      if (!tenantId) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: "tenantId obrigatório",
        });
      }

      const db = await getDb();
      if (!db) throw new TRPCError({ code: "INTERNAL_SERVER_ERROR", message: "Banco indisponível" });
      await Promise.all([
        assertTenantInScopeOrThrow(db, ctx.user, tenantId),
        assertRelatedNotificationScope(db, ctx, tenantId, input.relatedNotificationId),
      ]);

      // ✅ plano + rate limit em paralelo (economiza 1 round-trip de banco por arquivo)
      const [{ limits }] = await Promise.all([
        getTenantPlanLimits(tenantId, db),
        assertRateLimit({ req: ctx.req, key: "upload.createPutUrl", limit: 120, windowMs: 60_000 }),
      ]);

      const maxSize = limits.maxFileSizeBytes;
      if (input.fileSize > maxSize) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: `Arquivo muito grande (máx ${Math.ceil(maxSize / (1024 * 1024))}MB)`,
        });
      }

      const safeName = sanitizeFilename(input.filename);
      const ext = extFromMime(input.mimeType);

      const ts = Date.now();
      const rand = randomBytes(6).toString("hex");
      const fileKey = `uploads/${tenantId}/${ctx.user.id}/${ts}-${rand}.${ext}`;

      const putTtlSeconds = 900;
      let putUrl: string;
      try {
        ({ putUrl } = await storageCreatePutUrl(fileKey, input.mimeType, putTtlSeconds, input.createOnly, input.fileSize));
      } catch (e) {
        // Se estiver em modo local (sem S3), este fluxo não é suportado.
        throw new TRPCError({
          code: "PRECONDITION_FAILED",
          message:
            "Upload direto requer S3 configurado. Configure MY_AWS_* ou use upload padrão.",
        });
      }

      // Single atomic PostgreSQL writable CTE: inserts files + file_upload_lifecycle
      // in 1 DB round-trip instead of 4 (BEGIN + INSERT + INSERT + COMMIT).
      const insertedResult: any = await db.execute(sql`
        WITH inserted_file AS (
          INSERT INTO files (
            "tenantId", filename, "fileKey", url, "mimeType", "fileSize",
            "uploadedBy", "uploadedAt", "relatedNotificationId", "isPublic"
          )
          VALUES (
            ${tenantId},
            ${safeName},
            ${fileKey},
            ${""},
            ${input.mimeType},
            ${input.fileSize},
            ${ctx.user.id},
            statement_timestamp() AT TIME ZONE 'UTC',
            ${input.relatedNotificationId ?? null},
            ${input.isPublic}
          )
          RETURNING id, "fileKey"
        ),
        inserted_lifecycle AS (
          INSERT INTO file_upload_lifecycle (file_id, state, created_at, expires_at)
          SELECT
            id,
            ${"PENDING"},
            statement_timestamp(),
            statement_timestamp() + (${putTtlSeconds} * INTERVAL '1 second')
          FROM inserted_file
          RETURNING file_id
        )
        SELECT f.id, f."fileKey"
        FROM inserted_file f
        JOIN inserted_lifecycle l ON l.file_id = f.id
      `);
      const insertedRows = insertedResult?.rows ?? insertedResult;
      const insertedRow = insertedRows?.[0];
      if (!insertedRow?.id) throw new Error("Upload metadata insert returned no row");

      return {
        success: true,
        fileId: Number(insertedRow.id) || 0,
        fileKey: String(insertedRow.fileKey || fileKey),
        putUrl,
        requiredHeaders: input.createOnly
          ? { "Content-Type": input.mimeType, "If-None-Match": "*" }
          : { "Content-Type": input.mimeType },
      };
    }),

  confirmPutUpload: protectedProcedure
    .input(z.object({
      fileId: z.number().int().positive().optional(),
      fileKey: z.string().min(1).max(500).optional(),
      filename: z.string().min(1).max(180).optional(),
      mimeType: z.string().min(1).optional(),
      fileSize: z.number().int().positive().optional(),
      relatedNotificationId: z.number().int().positive().optional(),
    }).refine((value) => value.fileId !== undefined || value.fileKey !== undefined, {
      message: "Informe fileId ou fileKey",
    }))
    .mutation(async ({ ctx, input }) => {
      if (ctx.user.role !== "admin" && ctx.user.role !== "owner") {
        throw new TRPCError({ code: "FORBIDDEN", message: "Apenas admin/owner podem confirmar uploads" });
      }

      const db = await getDb();
      if (!db) throw new TRPCError({ code: "INTERNAL_SERVER_ERROR", message: "Banco indisponível" });

      let [row] = input.fileId
        ? await db.select().from(files).where(eq(files.id, input.fileId)).limit(1)
        : [];
      if (!row && input.fileKey) {
        [row] = await db.select().from(files).where(eq(files.fileKey, input.fileKey)).limit(1);
      }

      // A presigned PUT may reach storage while its metadata row is absent at
      // confirmation time. Recover only when the caller proves ownership of
      // the exact tenant/user key and S3 confirms the uploaded bytes.
      if (!row && input.fileKey && input.filename && input.mimeType && input.fileSize) {
        console.warn("[UPLOAD CONFIRM] recuperando metadados ausentes de files", {
          actorId: Number(ctx.user.id),
          hasFileId: input.fileId !== undefined,
          fileId: input.fileId ?? null,
          fileKey: input.fileKey,
        });
        const match = /^uploads\/(\d+)\/(\d+)\/([^/]+)$/.exec(input.fileKey);
        const tenantId = match ? Number(match[1]) : 0;
        const uploaderId = match ? Number(match[2]) : 0;
        const expectedPrefix = tenantId > 0 && uploaderId === Number(ctx.user.id)
          ? `uploads/${tenantId}/${ctx.user.id}/`
          : "";
        if (!Number.isSafeInteger(tenantId) || tenantId <= 0 || !expectedPrefix || !input.fileKey.startsWith(expectedPrefix) ||
            input.fileKey.includes("..") || input.fileKey.includes("\\") ||
            !allowedTypes.has(input.mimeType)) {
          throw new TRPCError({ code: "FORBIDDEN", message: "Chave de upload fora do escopo autorizado" });
        }
        await assertTenantInScopeOrThrow(db, ctx.user, tenantId);
        await assertRelatedNotificationScope(db, ctx, tenantId, input.relatedNotificationId);
        const { limits } = await getTenantPlanLimits(tenantId);
        if (input.fileSize > limits.maxFileSizeBytes) {
          throw new TRPCError({
            code: "BAD_REQUEST",
            message: `Arquivo muito grande (máx ${Math.ceil(limits.maxFileSizeBytes / (1024 * 1024))}MB)`,
          });
        }
        let recoveredObject: Awaited<ReturnType<typeof storageHead>>;
        try {
          recoveredObject = await storageHead(input.fileKey);
        } catch (error: any) {
          const missing = error?.name === "NotFound" || error?.name === "NoSuchKey" ||
            error?.$metadata?.httpStatusCode === 404;
          if (missing) throw new TRPCError({ code: "PRECONDITION_FAILED", message: "O arquivo ainda não foi recebido pelo armazenamento" });
          throw new TRPCError({ code: "INTERNAL_SERVER_ERROR", message: "Não foi possível verificar o arquivo no armazenamento" });
        }
        if (recoveredObject.size == null || recoveredObject.size > limits.maxFileSizeBytes) {
          throw new TRPCError({
            code: "BAD_REQUEST",
            message: `Arquivo muito grande (máx ${Math.ceil(limits.maxFileSizeBytes / (1024 * 1024))}MB)`,
          });
        }
        const expectedMime = input.mimeType.split(";")[0].trim().toLowerCase();
        const actualMime = String(recoveredObject.contentType || "").split(";")[0].trim().toLowerCase();
        if (recoveredObject.size !== input.fileSize || actualMime !== expectedMime) {
          throw new TRPCError({ code: "BAD_REQUEST", message: "O tamanho ou tipo do arquivo enviado não corresponde ao solicitado" });
        }
        const recovered = await db.transaction(async (tx: any) => {
          await tx.execute(sql`SELECT pg_advisory_xact_lock(hashtextextended(${input.fileKey!}, 0))`);
          const [existing] = await tx.select().from(files).where(eq(files.fileKey, input.fileKey!)).limit(1);
          if (existing) return existing;
          const now = new Date();
          const [created] = await tx.insert(files).values({
            tenantId,
            filename: sanitizeFilename(input.filename!),
            fileKey: input.fileKey!,
            url: "",
            mimeType: input.mimeType!,
            fileSize: input.fileSize!,
            uploadedBy: ctx.user.id,
            uploadedAt: now,
            relatedNotificationId: input.relatedNotificationId ?? null,
            isPublic: false,
          } as any).returning();
          if (!created) throw new Error("Upload metadata recovery returned no row");
          await tx.insert(fileUploadLifecycle).values({
            fileId: created.id,
            state: "CONFIRMED",
            createdAt: now,
            expiresAt: new Date(now.getTime() + 900 * 1000),
            confirmedAt: now,
            updatedAt: now,
          });
          return created;
        });
        row = recovered;
      }
      if (!row) throw new TRPCError({ code: "NOT_FOUND", message: "Upload não encontrado" });

      await assertTenantInScopeOrThrow(db, ctx.user, Number(row.tenantId));
      if (Number(row.uploadedBy) !== Number(ctx.user.id)) {
        throw new TRPCError({ code: "FORBIDDEN", message: "Upload não pertence ao usuário autenticado" });
      }
      if (input.fileKey && row.fileKey !== input.fileKey) {
        throw new TRPCError({ code: "CONFLICT", message: "O identificador e a chave do upload não correspondem" });
      }

      const expectedPrefix = `uploads/${row.tenantId}/${ctx.user.id}/`;
      if (!row.fileKey.startsWith(expectedPrefix)) {
        throw new TRPCError({ code: "FORBIDDEN", message: "Chave de upload fora do escopo autorizado" });
      }

      const [lifecycle] = await db.select().from(fileUploadLifecycle)
        .where(eq(fileUploadLifecycle.fileId, row.id)).limit(1);
      if (lifecycle && !["PENDING", "CONFIRMED"].includes(lifecycle.state)) {
        throw new TRPCError({ code: "PRECONDITION_FAILED", message: "Upload não está disponível para confirmação" });
      }

      let actual: Awaited<ReturnType<typeof storageHead>>;
      try {
        actual = await storageHead(row.fileKey);
      } catch (error: any) {
        const missing = error?.name === "NotFound" || error?.name === "NoSuchKey" ||
          error?.$metadata?.httpStatusCode === 404;
        if (missing) {
          throw new TRPCError({ code: "PRECONDITION_FAILED", message: "O arquivo ainda não foi recebido pelo armazenamento" });
        }
        throw new TRPCError({ code: "INTERNAL_SERVER_ERROR", message: "Não foi possível verificar o arquivo no armazenamento" });
      }

      const expectedSize = Number(row.fileSize);
      const expectedType = String(row.mimeType || "").split(";")[0].trim().toLowerCase();
      const actualType = String(actual.contentType || "").split(";")[0].trim().toLowerCase();
      if (actual.size !== expectedSize || actualType !== expectedType) {
        // Tracked uploads are never deleted while a PUT may still be valid.
        if (lifecycle) {
          throw new TRPCError({ code: "BAD_REQUEST", message: "O tamanho ou tipo do arquivo enviado não corresponde ao solicitado" });
        }
        try {
          await storageDelete(row.fileKey);
        } catch {
          // Keep the reference so a later retry can locate the incompatible object.
          throw new TRPCError({ code: "INTERNAL_SERVER_ERROR", message: "Não foi possível remover o arquivo incompatível; o cadastro foi preservado para nova tentativa" });
        }
        await db.delete(files).where(eq(files.id, row.id));
        throw new TRPCError({ code: "BAD_REQUEST", message: "O tamanho ou tipo do arquivo enviado não corresponde ao solicitado" });
      }

      if (lifecycle?.state === "PENDING") {
        const now = new Date();
        const changed = await db.update(fileUploadLifecycle)
          .set({ state: "CONFIRMED", confirmedAt: now, updatedAt: now })
          .where(and(eq(fileUploadLifecycle.fileId, row.id), eq(fileUploadLifecycle.state, "PENDING")))
          .returning({ fileId: fileUploadLifecycle.fileId });
        if (!changed.length) {
          const [current] = await db.select().from(fileUploadLifecycle)
            .where(eq(fileUploadLifecycle.fileId, row.id)).limit(1);
          if (current?.state !== "CONFIRMED") {
            throw new TRPCError({ code: "PRECONDITION_FAILED", message: "Estado do upload alterado durante a confirmação" });
          }
        }
      }
      return { success: true, fileId: row.id, fileKey: row.fileKey, fileSize: actual.size };
    }),

  upload: protectedProcedure
    .input(
      z.object({
        filename: z.string().min(1, "Nome do arquivo é obrigatório"),
        fileData: z.string().min(1, "fileData é obrigatório"),
        mimeType: z.string().min(1, "Tipo MIME é obrigatório"),
        relatedNotificationId: z.number().optional(),
        tenantId: z.number().optional(),
        isPublic: z.boolean().default(false),
      })
    )
    .mutation(async ({ ctx, input }) => {
      if (ctx.user.role !== "admin" && ctx.user.role !== "owner") {
        throw new TRPCError({
          code: "FORBIDDEN",
          message: "Apenas admin/owner podem enviar arquivos",
        });
      }

      if (!allowedTypes.has(input.mimeType)) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: "Tipo de arquivo não permitido.",
        });
      }

      const buffer = decodeBase64Data(input.fileData);

      

      const tenantId =
        ctx.user.role === "owner" ? input.tenantId : requireTenantId(ctx);

      if (!tenantId) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: "tenantId obrigatório",
        });
      }

      const dbScope = await getDb();
      if (!dbScope) throw new TRPCError({ code: "INTERNAL_SERVER_ERROR", message: "Banco indisponível" });
      await assertTenantInScopeOrThrow(dbScope, ctx.user, tenantId);
      await assertRelatedNotificationScope(dbScope, ctx, tenantId, input.relatedNotificationId);

      const { limits } = await getTenantPlanLimits(tenantId);

      // ✅ rate limit upload
      await assertRateLimit({ req: ctx.req, key: "upload.upload", limit: 120, windowMs: 60_000 });

      const maxSize = limits.maxFileSizeBytes;
      if (buffer.length > maxSize) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: `Arquivo muito grande (máx ${Math.ceil(maxSize / (1024 * 1024))}MB)`,
        });
      }
      if (!buffer.length || !matchesDeclaredMime(buffer, input.mimeType)) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: "Conteúdo do arquivo não corresponde ao tipo informado.",
        });
      }

      const safeName = sanitizeFilename(input.filename);
      const ext = extFromMime(input.mimeType);

      const ts = Date.now();
      const rand = randomBytes(6).toString("hex");
      const fileKey = `uploads/${tenantId}/${ctx.user.id}/${ts}-${rand}.${ext}`;

      const putResult = await storagePut(fileKey, buffer, input.mimeType);

      const db = await getDb();
      if (!db) {
        throw new TRPCError({
          code: "INTERNAL_SERVER_ERROR",
          message: "Banco indisponível",
        });
      }

      const inserted = await db
        .insert(files)
        .values({
          tenantId,
          filename: safeName,
          fileKey: putResult.key,
          url: putResult.url || "",
          mimeType: input.mimeType,
          fileSize: buffer.length,
          uploadedBy: ctx.user.id,
          uploadedAt: new Date(),
          relatedNotificationId: input.relatedNotificationId ?? null,
          isPublic: input.isPublic,
        } as any)
        .returning({ id: files.id, fileKey: files.fileKey, url: files.url });

      return {
        success: true,
        fileId: inserted[0]?.id || 0,
        fileKey: inserted[0]?.fileKey || putResult.key,
        url: inserted[0]?.url || putResult.url,
      };
    }),

  getFileUrl: protectedProcedure
    .input(
      z.object({
        fileId: z.number().optional(),
        fileKey: z.string().optional(),
      })
    )
    .query(async ({ ctx, input }) => {
      if (!input.fileId && !input.fileKey) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: "Informe fileId ou fileKey",
        });
      }

      const db = await getDb();
      if (!db) {
        throw new TRPCError({
          code: "INTERNAL_SERVER_ERROR",
          message: "Banco indisponível",
        });
      }

      let row: any;

      if (input.fileId) {
        row = (
          await db.select().from(files).where(eq(files.id, input.fileId)).limit(1)
        )?.[0];
      } else {
        row = (
          await db.select().from(files).where(eq(files.fileKey, input.fileKey!)).limit(1)
        )?.[0];
      }

      if (!row) {
        throw new TRPCError({
          code: "NOT_FOUND",
          message: "Arquivo não encontrado",
        });
      }

      const hasDeliveredAccess = async (tid: number) => {
        if (row.relatedNotificationId) {
          const direct = await db
            .select({ id: deliveries.id })
            .from(deliveries)
            .where(
              and(
                eq(deliveries.notificationId, row.relatedNotificationId),
                eq(deliveries.userId, ctx.user.id),
                eq(deliveries.tenantId, tid),
              ),
            )
            .limit(1);
          if (direct.length) return true;
        }
        if (typeof row.fileKey === "string" && row.fileKey.startsWith("uploads/")) {
          const viaImageUrl = await db
            .select({ id: deliveries.id })
            .from(deliveries)
            .innerJoin(notifications, eq(notifications.id, deliveries.notificationId))
            .where(
              and(
                eq(deliveries.userId, ctx.user.id),
                eq(deliveries.tenantId, tid),
                eq(notifications.tenantId, tid),
                eq(notifications.imageUrl, row.fileKey),
              ),
            )
            .limit(1);
          if (viaImageUrl.length) return true;
        }
        return false;
      };

      // 🔒 Controle de acesso estrito por perfil (fail-closed)
      if (isPersonalStickerFileKey(row.fileKey) && Number(row.uploadedBy) !== Number(ctx.user.id)) {
        throw new TRPCError({ code: "FORBIDDEN", message: "Sem acesso" });
      }
      if (ctx.user.role === "owner") {
        // owner tem escopo global
      } else if (ctx.user.role === "reseller") {
        await assertTenantInScopeOrThrow(db, ctx.user, Number(row.tenantId));
      } else if (ctx.user.role === "admin") {
        const tid = requireTenantId(ctx);
        const isOwnUpload = Number(row.tenantId) === Number(tid) && Number(row.uploadedBy) === Number(ctx.user.id);
        if (!isOwnUpload && !(Number(row.tenantId) === Number(tid) && await hasDeliveredAccess(tid))) {
          throw new TRPCError({
            code: "FORBIDDEN",
            message: "Sem acesso",
          });
        }
      } else if (ctx.user.role === "user") {
        const tid = requireTenantId(ctx);
        if (Number(row.tenantId) !== Number(tid)) {
          throw new TRPCError({ code: "FORBIDDEN", message: "Sem acesso" });
        }
        if (Number(row.uploadedBy) !== Number(ctx.user.id) && !(await hasDeliveredAccess(tid))) {
          throw new TRPCError({
            code: "FORBIDDEN",
            message: "Sem acesso",
          });
        }
      } else {
        throw new TRPCError({ code: "FORBIDDEN", message: "Sem acesso" });
      }

      if (!(await confirmLegacyPendingUpload(db, row))) {
        throw new TRPCError({ code: "PRECONDITION_FAILED", message: "O arquivo ainda não está disponível no armazenamento" });
      }

      // ✅ Sempre gerar URL atual do storage para evitar signed URL expirada salva no banco.
      // Mesmo que `row.url` exista, ela pode ser temporária e já ter vencido.
      return { success: true, fileId: row.id, fileKey: row.fileKey, url: `/api/media?fileKey=${encodeURIComponent(row.fileKey)}` };
    }),
});
