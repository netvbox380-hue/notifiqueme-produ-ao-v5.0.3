import { randomUUID } from "crypto";
import { and, desc, eq, or, sql } from "drizzle-orm";
import { TRPCError } from "@trpc/server";
import { z } from "zod";
import {
  files,
  notifications,
  personalStickers,
  schedules,
} from "../../drizzle/schema";
import {
  inspectStickerBinary,
  STICKER_ALLOWED_MIME_TYPES,
  STICKER_LIMITS,
} from "../../shared/stickerImage";
import { getTenantPlanLimits } from "../_core/credits";
import { assertTenantInScopeOrThrow } from "../_core/ownership";
import { assertRateLimit } from "../_core/rateLimit";
import { protectedProcedure, router } from "../_core/trpc";
import { getDb } from "../db";
import { storageDelete, storagePut, storageReadBytes } from "../storage";

function requireStickerActor(ctx: any): { actorId: number; role: "admin" | "owner" } {
  const role = String(ctx.user?.role || "");
  if (role !== "admin" && role !== "owner") {
    throw new TRPCError({
      code: "FORBIDDEN",
      message: "Apenas admin/owner podem gerenciar figurinhas pessoais",
    });
  }
  const actorId = Number(ctx.user?.id);
  if (!Number.isFinite(actorId) || actorId <= 0) {
    throw new TRPCError({ code: "UNAUTHORIZED", message: "Não autenticado" });
  }
  return { actorId, role };
}

function requireTenantId(ctx: any): number {
  const tid = Number(ctx.user?.tenantId || 0);
  if (!tid) throw new TRPCError({ code: "FORBIDDEN", message: "Sem tenant" });
  return tid;
}

function decodeBase64Data(input: string): Buffer {
  const base64 = input.includes("base64,")
    ? input.split("base64,")[1]
    : input.includes(",")
      ? input.split(",")[1]
      : input;
  return Buffer.from(base64, "base64");
}

function sanitizeLabel(value: string, maxLen: number, fallback: string): string {
  const clean = value.replace(/[\u0000-\u001f\u007f]/g, "").trim().slice(0, maxLen);
  return clean || fallback;
}

function sanitizeStickerFilename(name: string, ext: string): string {
  const base = name
    .normalize("NFD")
    .replace(/[\u0300-\u036f]/g, "")
    .replace(/[^a-zA-Z0-9._-]/g, "_")
    .replace(/_+/g, "_")
    .replace(/^_|_$/g, "")
    .slice(0, 80);
  return `${base || "figurinha"}.${ext}`;
}

function serializeSticker(row: typeof personalStickers.$inferSelect) {
  return {
    id: row.id,
    tenantId: row.tenantId,
    userId: row.userId,
    fileId: row.fileId,
    name: row.name,
    category: row.category,
    fileKey: row.fileKey,
    mimeType: row.mimeType,
    width: row.width,
    height: row.height,
    fileSize: row.fileSize,
    hasTransparency: Boolean(row.hasTransparency),
    sourcePlatform: row.sourcePlatform,
    mediaUrl: `/api/media?fileKey=${encodeURIComponent(row.fileKey)}`,
    createdAt: row.createdAt,
    updatedAt: row.updatedAt,
  };
}

export const stickersRouter = router({
  list: protectedProcedure
    .input(
      z
        .object({
          tenantId: z.number().int().positive().optional(),
          category: z.string().max(STICKER_LIMITS.maxCategoryLength).optional(),
          search: z.string().max(120).optional(),
        })
        .optional()
    )
    .query(async ({ ctx, input }) => {
      const { actorId, role } = requireStickerActor(ctx);
      const db = await getDb();
      if (!db) throw new TRPCError({ code: "INTERNAL_SERVER_ERROR", message: "Banco indisponível" });

      let whereClause: any;
      if (role === "admin") {
        const tid = requireTenantId(ctx);
        if (input?.tenantId != null && Number(input.tenantId) !== tid) {
          throw new TRPCError({ code: "FORBIDDEN", message: "Tenant fora do seu escopo" });
        }
        whereClause = and(
          eq(personalStickers.tenantId, tid),
          eq(personalStickers.userId, actorId)
        );
      } else {
        if (input?.tenantId != null) {
          await assertTenantInScopeOrThrow(db, ctx.user, input.tenantId);
          whereClause = and(
            eq(personalStickers.tenantId, input.tenantId),
            eq(personalStickers.userId, actorId)
          );
        } else {
          whereClause = eq(personalStickers.userId, actorId);
        }
      }

      const rows = await db
        .select()
        .from(personalStickers)
        .where(whereClause)
        .orderBy(desc(personalStickers.createdAt), desc(personalStickers.id));

      const catFilter = input?.category?.trim().toLowerCase() || "";
      const searchFilter = input?.search?.trim().toLowerCase() || "";

      const filtered = rows.filter((row) => {
        if (catFilter && catFilter !== "todas" && row.category.toLowerCase() !== catFilter) {
          return false;
        }
        if (
          searchFilter &&
          !row.name.toLowerCase().includes(searchFilter) &&
          !row.category.toLowerCase().includes(searchFilter)
        ) {
          return false;
        }
        return true;
      });

      return {
        success: true,
        data: filtered.map(serializeSticker),
      };
    }),

  create: protectedProcedure
    .input(
      z.object({
        tenantId: z.number().int().positive().optional(),
        name: z.string().min(1).max(STICKER_LIMITS.maxNameLength),
        category: z.string().max(STICKER_LIMITS.maxCategoryLength).optional(),
        mimeType: z.enum(STICKER_ALLOWED_MIME_TYPES),
        fileData: z.string().min(1),
        hasTransparency: z.boolean().optional(),
        sourcePlatform: z.enum(["pwa", "android"]).default("pwa"),
      })
    )
    .mutation(async ({ ctx, input }) => {
      const { actorId, role } = requireStickerActor(ctx);
      const db = await getDb();
      if (!db) throw new TRPCError({ code: "INTERNAL_SERVER_ERROR", message: "Banco indisponível" });

      let tenantId: number;
      if (role === "admin") {
        tenantId = requireTenantId(ctx);
        if (input.tenantId != null && Number(input.tenantId) !== tenantId) {
          throw new TRPCError({ code: "FORBIDDEN", message: "Tenant fora do seu escopo" });
        }
      } else {
        const candidate = Number(input.tenantId || ctx.user?.tenantId || 0);
        if (!candidate) {
          throw new TRPCError({ code: "BAD_REQUEST", message: "tenantId obrigatório" });
        }
        tenantId = candidate;
      }

      await assertTenantInScopeOrThrow(db, ctx.user, tenantId);
      await assertRateLimit({
        req: ctx.req,
        key: "stickers.create",
        scope: String(actorId),
        limit: 60,
        windowMs: 60_000,
      });

      const [{ count: existingCount }] = await db
        .select({ count: sql<number>`count(*)` })
        .from(personalStickers)
        .where(
          and(
            eq(personalStickers.tenantId, tenantId),
            eq(personalStickers.userId, actorId)
          )
        );
      if (Number(existingCount ?? 0) >= STICKER_LIMITS.maxPerUser) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: `Limite máximo de ${STICKER_LIMITS.maxPerUser} figurinhas pessoais atingido.`,
        });
      }

      const buffer = decodeBase64Data(input.fileData);
      if (!buffer.length || buffer.length > STICKER_LIMITS.maxBytes) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: `A figurinha deve ter entre 1 byte e ${Math.round(STICKER_LIMITS.maxBytes / (1024 * 1024))} MB.`,
        });
      }

      const parsed = inspectStickerBinary(buffer, input.mimeType);
      if (!parsed) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: "Arquivo de figurinha inválido. Envie uma imagem PNG ou WebP válida.",
        });
      }
      if (
        parsed.width < STICKER_LIMITS.minDimension ||
        parsed.height < STICKER_LIMITS.minDimension ||
        parsed.width > STICKER_LIMITS.maxDimension ||
        parsed.height > STICKER_LIMITS.maxDimension
      ) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: `Dimensões da figurinha devem estar entre ${STICKER_LIMITS.minDimension}px e ${STICKER_LIMITS.maxDimension}px.`,
        });
      }

      const ext = parsed.mimeType === "image/webp" ? "webp" : "png";
      const safeName = sanitizeLabel(input.name, STICKER_LIMITS.maxNameLength, "Figurinha");
      const safeCategory = sanitizeLabel(input.category || "geral", STICKER_LIMITS.maxCategoryLength, "geral");
      const filename = sanitizeStickerFilename(safeName, ext);
      const fileKey = `uploads/${tenantId}/${actorId}/stickers/${Date.now()}-${randomUUID().slice(0, 12)}.${ext}`;

      const putResult = await storagePut(fileKey, buffer, parsed.mimeType);

      try {
        const created = await db.transaction(async (tx) => {
          const [fileRow] = await tx
            .insert(files)
            .values({
              tenantId,
              filename,
              fileKey: putResult.key,
              url: "",
              mimeType: parsed.mimeType,
              fileSize: buffer.length,
              uploadedBy: actorId,
              uploadedAt: new Date(),
              relatedNotificationId: null,
              isPublic: false,
            } as any)
            .returning({ id: files.id, fileKey: files.fileKey });

          if (!fileRow) throw new Error("Falha ao registrar arquivo da figurinha");

          const [stickerRow] = await tx
            .insert(personalStickers)
            .values({
              tenantId,
              userId: actorId,
              fileId: fileRow.id,
              name: safeName,
              category: safeCategory,
              fileKey: fileRow.fileKey,
              mimeType: parsed.mimeType,
              width: parsed.width,
              height: parsed.height,
              fileSize: buffer.length,
              hasTransparency: input.hasTransparency ?? parsed.hasAlpha,
              sourcePlatform: input.sourcePlatform,
              createdAt: new Date(),
              updatedAt: new Date(),
            } as any)
            .returning();

          return stickerRow;
        });

        return {
          success: true,
          sticker: serializeSticker(created),
        };
      } catch (err) {
        await storageDelete(putResult.key).catch(() => undefined);
        throw err;
      }
    }),

  update: protectedProcedure
    .input(
      z.object({
        id: z.number().int().positive(),
        name: z.string().min(1).max(STICKER_LIMITS.maxNameLength).optional(),
        category: z.string().min(1).max(STICKER_LIMITS.maxCategoryLength).optional(),
      })
    )
    .mutation(async ({ ctx, input }) => {
      const { actorId, role } = requireStickerActor(ctx);
      const db = await getDb();
      if (!db) throw new TRPCError({ code: "INTERNAL_SERVER_ERROR", message: "Banco indisponível" });

      const [existing] = await db
        .select()
        .from(personalStickers)
        .where(eq(personalStickers.id, input.id))
        .limit(1);

      if (!existing) {
        throw new TRPCError({ code: "NOT_FOUND", message: "Figurinha não encontrada" });
      }
      if (Number(existing.userId) !== actorId) {
        throw new TRPCError({ code: "FORBIDDEN", message: "Figurinha fora do seu escopo" });
      }
      if (role === "admin" && Number(existing.tenantId) !== requireTenantId(ctx)) {
        throw new TRPCError({ code: "FORBIDDEN", message: "Figurinha fora do seu escopo" });
      }

      const nextName =
        input.name != null
          ? sanitizeLabel(input.name, STICKER_LIMITS.maxNameLength, existing.name)
          : existing.name;
      const nextCategory =
        input.category != null
          ? sanitizeLabel(input.category, STICKER_LIMITS.maxCategoryLength, existing.category)
          : existing.category;

      const [updated] = await db
        .update(personalStickers)
        .set({
          name: nextName,
          category: nextCategory,
          updatedAt: new Date(),
        })
        .where(and(eq(personalStickers.id, existing.id), eq(personalStickers.userId, actorId)))
        .returning();

      return {
        success: true,
        sticker: serializeSticker(updated),
      };
    }),

  delete: protectedProcedure
    .input(z.object({ id: z.number().int().positive() }))
    .mutation(async ({ ctx, input }) => {
      const { actorId, role } = requireStickerActor(ctx);
      const db = await getDb();
      if (!db) throw new TRPCError({ code: "INTERNAL_SERVER_ERROR", message: "Banco indisponível" });

      const [existing] = await db
        .select()
        .from(personalStickers)
        .where(eq(personalStickers.id, input.id))
        .limit(1);

      if (!existing) {
        throw new TRPCError({ code: "NOT_FOUND", message: "Figurinha não encontrada" });
      }
      if (Number(existing.userId) !== actorId) {
        throw new TRPCError({ code: "FORBIDDEN", message: "Figurinha fora do seu escopo" });
      }
      if (role === "admin" && Number(existing.tenantId) !== requireTenantId(ctx)) {
        throw new TRPCError({ code: "FORBIDDEN", message: "Figurinha fora do seu escopo" });
      }

      await db
        .delete(personalStickers)
        .where(and(eq(personalStickers.id, existing.id), eq(personalStickers.userId, actorId)));

      // Clean up the underlying file ONLY if nothing else references it (preserves sent messages).
      const [fileRow] = await db
        .select()
        .from(files)
        .where(eq(files.id, existing.fileId))
        .limit(1);

      if (fileRow && fileRow.relatedNotificationId == null) {
        const [otherSticker] = await db
          .select({ id: personalStickers.id })
          .from(personalStickers)
          .where(
            or(
              eq(personalStickers.fileId, existing.fileId),
              eq(personalStickers.fileKey, existing.fileKey)
            )
          )
          .limit(1);
        const [notifRef] = await db
          .select({ id: notifications.id })
          .from(notifications)
          .where(eq(notifications.imageUrl, existing.fileKey))
          .limit(1);
        const [schedRef] = await db
          .select({ id: schedules.id })
          .from(schedules)
          .where(eq(schedules.imageUrl, existing.fileKey))
          .limit(1);

        if (!otherSticker && !notifRef && !schedRef) {
          await storageDelete(existing.fileKey).catch(() => undefined);
          await db.delete(files).where(eq(files.id, existing.fileId)).catch(() => undefined);
        }
      }

      return { success: true, id: existing.id };
    }),

  /**
   * Creates an independent one-time message attachment copy from a personal sticker
   * so the sticker stays preserved and reusable across all devices and future messages.
   */
  prepareAttachment: protectedProcedure
    .input(
      z.object({
        id: z.number().int().positive(),
        tenantId: z.number().int().positive().optional(),
      })
    )
    .mutation(async ({ ctx, input }) => {
      const { actorId, role } = requireStickerActor(ctx);
      const db = await getDb();
      if (!db) throw new TRPCError({ code: "INTERNAL_SERVER_ERROR", message: "Banco indisponível" });

      const [sticker] = await db
        .select()
        .from(personalStickers)
        .where(eq(personalStickers.id, input.id))
        .limit(1);

      if (!sticker) {
        throw new TRPCError({ code: "NOT_FOUND", message: "Figurinha não encontrada" });
      }
      if (Number(sticker.userId) !== actorId) {
        throw new TRPCError({ code: "FORBIDDEN", message: "Figurinha fora do seu escopo" });
      }

      let targetTenantId: number;
      if (role === "admin") {
        targetTenantId = requireTenantId(ctx);
        if (Number(sticker.tenantId) !== targetTenantId) {
          throw new TRPCError({ code: "FORBIDDEN", message: "Figurinha fora do seu escopo" });
        }
        if (input.tenantId != null && Number(input.tenantId) !== targetTenantId) {
          throw new TRPCError({ code: "FORBIDDEN", message: "Tenant fora do seu escopo" });
        }
      } else {
        targetTenantId = Number(input.tenantId ?? sticker.tenantId);
        await assertTenantInScopeOrThrow(db, ctx.user, targetTenantId);
      }

      await assertRateLimit({
        req: ctx.req,
        key: "stickers.prepareAttachment",
        scope: String(actorId),
        limit: 120,
        windowMs: 60_000,
      });

      const { limits } = await getTenantPlanLimits(targetTenantId);
      let buffer: Buffer;
      try {
        buffer = await storageReadBytes(sticker.fileKey);
      } catch {
        throw new TRPCError({
          code: "NOT_FOUND",
          message: "Arquivo da figurinha não está disponível no armazenamento",
        });
      }

      if (buffer.length > limits.maxFileSizeBytes) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: `Figurinha excede o tamanho máximo do plano (${Math.ceil(limits.maxFileSizeBytes / (1024 * 1024))}MB)`,
        });
      }

      const ext = sticker.mimeType === "image/webp" ? "webp" : "png";
      const filename = sanitizeStickerFilename(sticker.name, ext);
      const attachmentKey = `uploads/${targetTenantId}/${actorId}/${Date.now()}-${randomUUID().slice(0, 10)}.${ext}`;

      const putResult = await storagePut(attachmentKey, buffer, sticker.mimeType);

      try {
        const [inserted] = await db
          .insert(files)
          .values({
            tenantId: targetTenantId,
            filename,
            fileKey: putResult.key,
            url: "",
            mimeType: sticker.mimeType,
            fileSize: buffer.length,
            uploadedBy: actorId,
            uploadedAt: new Date(),
            relatedNotificationId: null,
            isPublic: false,
          } as any)
          .returning({ id: files.id, fileKey: files.fileKey });

        return {
          success: true,
          fileId: inserted.id,
          fileKey: inserted.fileKey,
          filename,
          mimeType: sticker.mimeType,
          fileSize: buffer.length,
          url: `/api/media?fileKey=${encodeURIComponent(inserted.fileKey)}`,
        };
      } catch (err) {
        await storageDelete(putResult.key).catch(() => undefined);
        throw err;
      }
    }),
});
