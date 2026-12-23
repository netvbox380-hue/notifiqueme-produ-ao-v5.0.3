import { z } from "zod";
import { adminOnlyProcedure, protectedProcedure, router } from "../_core/trpc";
import { getDb } from "../db";
import { deliveries, files, notifications, personalStickers, schedules, tenants } from "../../drizzle/schema";
import { isPersonalStickerFileKey } from "../../shared/stickerImage";
import { storageDelete } from "../storage";
import { and, eq, sql } from "drizzle-orm";
import { TRPCError } from "@trpc/server";
import { assertTenantInScopeOrThrow, getResellerIdForUser } from "../_core/ownership";
import { lockMetadataRegistration } from "../_core/uploadLifecycle";

function requireDbOrThrow(db: any) {
  if (!db) {
    throw new TRPCError({
      code: "INTERNAL_SERVER_ERROR",
      message: "Banco de dados não disponível",
    });
  }
}

function requireTenantId(ctx: any): number {
  const tid = ctx.user?.tenantId;
  if (!tid) throw new TRPCError({ code: "FORBIDDEN", message: "Sem tenant" });
  return tid;
}

async function hasDeliveredAccessToFile(db: any, userId: number, tenantId: number, file: any): Promise<boolean> {
  if (file.relatedNotificationId) {
    const direct = await db
      .select({ id: deliveries.id })
      .from(deliveries)
      .where(
        and(
          eq(deliveries.notificationId, file.relatedNotificationId),
          eq(deliveries.userId, userId),
          eq(deliveries.tenantId, tenantId),
        ),
      )
      .limit(1);
    if (direct.length) return true;
  }

  // Scheduled notifications may reference a reusable uploaded fileKey in notifications.imageUrl.
  if (typeof file.fileKey === "string" && file.fileKey.startsWith("uploads/")) {
    const viaImageUrl = await db
      .select({ id: deliveries.id })
      .from(deliveries)
      .innerJoin(notifications, eq(notifications.id, deliveries.notificationId))
      .where(
        and(
          eq(deliveries.userId, userId),
          eq(deliveries.tenantId, tenantId),
          eq(notifications.tenantId, tenantId),
          eq(notifications.imageUrl, file.fileKey),
        ),
      )
      .limit(1);
    if (viaImageUrl.length) return true;
  }

  return false;
}

async function assertUserCanAccessFileOrThrow(db: any, ctx: any, file: any) {
  const tid = requireTenantId(ctx);
  if (Number(file.tenantId) !== Number(tid)) {
    throw new TRPCError({ code: "FORBIDDEN", message: "Você não tem permissão para acessar este arquivo" });
  }

  if (Number(file.uploadedBy) === Number(ctx.user.id)) return;

  if (!(await hasDeliveredAccessToFile(db, Number(ctx.user.id), tid, file))) {
    throw new TRPCError({ code: "FORBIDDEN", message: "Você não tem permissão para acessar este arquivo" });
  }
}

export const filesRouter = router({
  /**
   * ✅ IMPORTANTE:
   * Upload de arquivo NÃO deve ser feito por tRPC com Buffer.
   * Use o uploadRouter (REST/multipart) e grave apenas o metadata aqui.
   */
  createMetadata: adminOnlyProcedure
    .input(
      z.object({
        tenantId: z.number().optional(), // owner pode escolher
        filename: z.string().min(1),
        fileKey: z.string().min(1),
        url: z.string().min(1),
        mimeType: z.string().optional(),
        fileSize: z.number().int().nonnegative().optional(),
        relatedNotificationId: z.number().optional(),
        isPublic: z.boolean().default(false),
      })
    )
    .mutation(async ({ ctx, input }) => {
      const db = await getDb();
      requireDbOrThrow(db);

      const role = ctx.user.role;

      // tenant alvo:
      // - owner: pode escolher tenantId (obrigatório para salvar com consistência)
      // - admin/user: sempre o tenantId do usuário
      const tenantId =
        role === "owner" ? input.tenantId : requireTenantId(ctx);

      if (!tenantId) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: "tenantId é obrigatório (owner deve informar)",
        });
      }

      await assertTenantInScopeOrThrow(db, ctx.user, tenantId);

      const expectedPrefix = `uploads/${tenantId}/${ctx.user.id}/`;
      if (
        !input.fileKey.startsWith(expectedPrefix) ||
        input.fileKey.includes("..") ||
        input.fileKey.includes("\\") ||
        input.fileKey.includes("\0")
      ) {
        throw new TRPCError({
          code: "FORBIDDEN",
          message: "Chave de arquivo fora do seu escopo autorizado",
        });
      }

      if (input.relatedNotificationId) {
        const [ownedNotification] = await db
          .select({ id: notifications.id })
          .from(notifications)
          .where(and(
            eq(notifications.id, input.relatedNotificationId),
            eq(notifications.tenantId, tenantId),
            eq(notifications.createdBy, Number(ctx.user.id)),
          ))
          .limit(1);
        if (!ownedNotification) throw new TRPCError({ code: "FORBIDDEN", message: "Notificação fora do seu escopo" });
      }

      const inserted = await db.transaction(async tx => {
        await lockMetadataRegistration(tx, input.fileKey, tenantId, Number(ctx.user.id));
        return tx
        .insert(files)
        .values({
          tenantId,
          filename: input.filename,
          fileKey: input.fileKey,
          url: input.url,
          mimeType: input.mimeType ?? null,
          fileSize: input.fileSize ?? null,
          uploadedBy: ctx.user.id,
          uploadedAt: new Date(),
          relatedNotificationId: input.relatedNotificationId ?? null,
          isPublic: input.isPublic,
        } as any)
        .returning({ id: files.id });
      });

      return {
        success: true,
        id: inserted[0]?.id || 0,
      };
    }),

  list: protectedProcedure
    .input(
      z.object({
        limit: z.number().min(1).max(200).default(20),
        offset: z.number().min(0).default(0),
        tenantId: z.number().optional().nullable(), // owner pode filtrar
      })
    )
    .query(async ({ ctx, input }) => {
      const db = await getDb();
      requireDbOrThrow(db);

      const role = ctx.user.role;

      // regras:
      // - owner: pode ver tudo, opcionalmente filtrar por tenantId
      // - admin: só do próprio tenant
      // - user: só o que ele enviou + do tenant dele
      let whereClause: any = undefined;

      const notPersonalSticker = sql`${files.fileKey} NOT LIKE '%/stickers/%'`;
      if (role === "owner") {
        whereClause = input.tenantId
          ? and(eq(files.tenantId, input.tenantId), notPersonalSticker)
          : notPersonalSticker;
      } else if (role === "reseller") {
        if (input.tenantId) {
          await assertTenantInScopeOrThrow(db, ctx.user, input.tenantId);
          whereClause = and(eq(files.tenantId, input.tenantId), notPersonalSticker);
        }
      } else if (role === "admin") {
        const tid = requireTenantId(ctx);
        whereClause = and(eq(files.tenantId, tid), eq(files.uploadedBy, ctx.user.id));
      } else {
        const tid = requireTenantId(ctx);
        whereClause = and(eq(files.tenantId, tid), eq(files.uploadedBy, ctx.user.id));
      }

      let data: any[];
      let total = 0;

      if (role === "reseller" && !input.tenantId) {
        const resellerId = await getResellerIdForUser(db, Number(ctx.user.id));
        const rows = await db
          .select({ file: files })
          .from(files)
          .innerJoin(tenants, eq(tenants.id, files.tenantId))
          .where(and(eq(tenants.resellerId as any, resellerId), notPersonalSticker))
          .orderBy(sql`${files.id} DESC`)
          .limit(input.limit)
          .offset(input.offset);
        const totalRows = await db
          .select({ count: sql<number>`count(*)` })
          .from(files)
          .innerJoin(tenants, eq(tenants.id, files.tenantId))
          .where(and(eq(tenants.resellerId as any, resellerId), notPersonalSticker));
        data = rows.map((r: any) => r.file);
        total = Number(totalRows?.[0]?.count ?? 0);
      } else {
        data = await db
          .select()
          .from(files)
          .where(whereClause)
          .orderBy(sql`${files.id} DESC`)
          .limit(input.limit)
          .offset(input.offset);

        const totalRows = await db
          .select({ count: sql<number>`count(*)` })
          .from(files)
          .where(whereClause);
        total = Number(totalRows?.[0]?.count ?? 0);
      }

      return {
        success: true,
        data,
        total,
      };
    }),

  
  listByNotificationId: protectedProcedure
    .input(
      z.object({
        notificationId: z.number().int().positive(),
      })
    )
    .query(async ({ ctx, input }) => {
      const db = await getDb();
      requireDbOrThrow(db);

      const role = ctx.user.role;

      if (role === "user") {
        const tid = requireTenantId(ctx);
        const canSeeNotification = await db
          .select({ id: deliveries.id })
          .from(deliveries)
          .where(
            and(
              eq(deliveries.notificationId, input.notificationId),
              eq(deliveries.userId, ctx.user.id),
              eq(deliveries.tenantId, tid),
            )
          )
          .limit(1);

        if (!canSeeNotification.length) {
          throw new TRPCError({ code: "FORBIDDEN", message: "Sem permissão" });
        }
      }

      let adminIsRecipient = false;
      if (role === "admin") {
        const tid = requireTenantId(ctx);
        const [ownedNotification] = await db
          .select({ id: notifications.id })
          .from(notifications)
          .where(and(
            eq(notifications.id, input.notificationId),
            eq(notifications.tenantId, tid),
            eq(notifications.createdBy, Number(ctx.user.id)),
          ))
          .limit(1);
        if (!ownedNotification) {
          const [deliveredToAdmin] = await db
            .select({ id: deliveries.id })
            .from(deliveries)
            .where(and(
              eq(deliveries.notificationId, input.notificationId),
              eq(deliveries.userId, ctx.user.id),
              eq(deliveries.tenantId, tid),
            ))
            .limit(1);
          if (!deliveredToAdmin) throw new TRPCError({ code: "FORBIDDEN", message: "Sem permissão" });
          adminIsRecipient = true;
        }
      }

      if (!["owner", "reseller", "admin", "user"].includes(role)) {
        throw new TRPCError({ code: "FORBIDDEN", message: "Sem permissão" });
      }

      const whereClause =
        role === "owner"
          ? eq(files.relatedNotificationId, input.notificationId)
          : role === "reseller"
          ? undefined
          : role === "admin" && !adminIsRecipient
          ? and(
              eq(files.tenantId, requireTenantId(ctx)),
              eq(files.uploadedBy, ctx.user.id),
              eq(files.relatedNotificationId, input.notificationId)
            )
          : and(
              eq(files.tenantId, requireTenantId(ctx)),
              eq(files.relatedNotificationId, input.notificationId)
            );

      let resellerRows: any[] | null = null;
      if (role === "reseller") {
        const resellerId = await getResellerIdForUser(db, Number(ctx.user.id));
        const rowsJoined = await db
          .select({ file: files })
          .from(files)
          .innerJoin(tenants, eq(tenants.id, files.tenantId))
          .where(and(
            eq(files.relatedNotificationId, input.notificationId),
            eq(tenants.resellerId as any, resellerId),
          ))
          .orderBy(sql`${files.id} ASC`);
        resellerRows = rowsJoined.map((r: any) => r.file);
      }

      const rowsRaw = resellerRows ?? await db
  .select()
  .from(files)
  .where(whereClause)
  .orderBy(sql`${files.id} ASC`);

// ✅ Compat + correção: se a URL estiver vazia, devolve o fileKey (uploads/...)
// Assim o front consegue resolver (imagem: signed via getFileUrl | vídeo: proxy /api/media).
const rows = rowsRaw.map((r) => {
  const key = (r as any)?.fileKey as string | undefined;
  const url = (r as any)?.url as string | undefined;

  if ((!url || url.trim() === "") && key && key.startsWith("uploads/")) {
    return { ...(r as any), url: key };
  }
  return r as any;
});

return { success: true, data: rows };

    }),

getDownloadUrl: protectedProcedure
    .input(z.number())
    .query(async ({ ctx, input: fileId }) => {
      const db = await getDb();
      requireDbOrThrow(db);

      const rows = await db.select().from(files).where(eq(files.id, fileId)).limit(1);
      if (!rows.length) {
        throw new TRPCError({ code: "NOT_FOUND", message: "Arquivo não encontrado" });
      }

      const file = rows[0];

      // autorização:
      // - owner: ok
      // - admin: só do tenant dele
      // - user: se uploadedBy dele OU isPublic
      if (isPersonalStickerFileKey(file.fileKey) && Number(file.uploadedBy) !== Number(ctx.user.id)) {
        throw new TRPCError({ code: "FORBIDDEN", message: "Sem permissão" });
      }
      if (ctx.user.role === "owner") {
      } else if (ctx.user.role === "reseller") {
        await assertTenantInScopeOrThrow(db, ctx.user, Number(file.tenantId));
      } else if (ctx.user.role === "admin") {
        const tid = requireTenantId(ctx);
        if (Number(file.tenantId) !== tid) {
          throw new TRPCError({ code: "FORBIDDEN", message: "Sem permissão" });
        }
        if (
          Number(file.uploadedBy) !== Number(ctx.user.id) &&
          !(await hasDeliveredAccessToFile(db, Number(ctx.user.id), tid, file))
        ) {
          throw new TRPCError({ code: "FORBIDDEN", message: "Sem permissão" });
        }
      } else if (ctx.user.role === "user") {
        await assertUserCanAccessFileOrThrow(db, ctx, file);
      } else {
        throw new TRPCError({ code: "FORBIDDEN", message: "Sem permissão" });
      }

      const url = `/api/media?fileKey=${encodeURIComponent(file.fileKey)}`;

      return { success: true, url, filename: file.filename };
    }),

  delete: protectedProcedure
    .input(z.number())
    .mutation(async ({ ctx, input: fileId }) => {
      const db = await getDb();
      requireDbOrThrow(db);

      const rows = await db.select().from(files).where(eq(files.id, fileId)).limit(1);
      if (!rows.length) {
        throw new TRPCError({ code: "NOT_FOUND", message: "Arquivo não encontrado" });
      }

      const file = rows[0];

      // autorização:
      // - owner: ok
      // - admin: só do tenant dele
      // - user: só se uploadedBy dele
      if (isPersonalStickerFileKey(file.fileKey) && Number(file.uploadedBy) !== Number(ctx.user.id)) {
        throw new TRPCError({ code: "FORBIDDEN", message: "Sem permissão" });
      }
      if (ctx.user.role === "owner") {
      } else if (ctx.user.role === "reseller") {
        await assertTenantInScopeOrThrow(db, ctx.user, Number(file.tenantId));
      } else if (ctx.user.role === "admin") {
        const tid = requireTenantId(ctx);
        if (file.tenantId !== tid || Number(file.uploadedBy) !== Number(ctx.user.id)) throw new TRPCError({ code: "FORBIDDEN", message: "Sem permissão" });
      } else {
        const tid = requireTenantId(ctx);
        if (file.tenantId !== tid || file.uploadedBy !== ctx.user.id) {
          throw new TRPCError({ code: "FORBIDDEN", message: "Você não tem permissão para deletar este arquivo" });
        }
      }

      // Protege figurinhas pessoais (evita exclusão em cascata via personalStickers.fileId)
      if (isPersonalStickerFileKey(file.fileKey)) {
        throw new TRPCError({
          code: "FORBIDDEN",
          message: "Use a gestão de figurinhas para remover figurinhas pessoais",
        });
      }
      const [stickerRef] = await db
        .select({ id: personalStickers.id })
        .from(personalStickers)
        .where(eq(personalStickers.fileId, file.id))
        .limit(1);
      if (stickerRef) {
        throw new TRPCError({
          code: "FORBIDDEN",
          message: "Use a gestão de figurinhas para remover figurinhas pessoais",
        });
      }

      // Protege arquivos referenciados por notificações ou agendamentos
      if (file.relatedNotificationId != null) {
        throw new TRPCError({
          code: "CONFLICT",
          message: "Arquivo em uso por notificação",
        });
      }
      const [notifRef] = await db
        .select({ id: notifications.id })
        .from(notifications)
        .where(eq(notifications.imageUrl, file.fileKey))
        .limit(1);
      const [schedRef] = await db
        .select({ id: schedules.id })
        .from(schedules)
        .where(eq(schedules.imageUrl, file.fileKey))
        .limit(1);
      if (notifRef || schedRef) {
        throw new TRPCError({
          code: "CONFLICT",
          message: "Arquivo em uso por notificação ou agendamento",
        });
      }

      await storageDelete(file.fileKey);
      await db.delete(files).where(eq(files.id, fileId));

      return { success: true, message: "Arquivo deletado com sucesso" };
    }),

  getById: protectedProcedure
    .input(z.number())
    .query(async ({ ctx, input: fileId }) => {
      const db = await getDb();
      requireDbOrThrow(db);

      const rows = await db.select().from(files).where(eq(files.id, fileId)).limit(1);
      if (!rows.length) {
        throw new TRPCError({ code: "NOT_FOUND", message: "Arquivo não encontrado" });
      }

      const file = rows[0];

      if (isPersonalStickerFileKey(file.fileKey) && Number(file.uploadedBy) !== Number(ctx.user.id)) {
        throw new TRPCError({ code: "FORBIDDEN", message: "Sem permissão" });
      }

      if (ctx.user.role === "owner") {
        return { success: true, data: file };
      }

      if (ctx.user.role === "reseller") {
        await assertTenantInScopeOrThrow(db, ctx.user, Number(file.tenantId));
        return { success: true, data: file };
      }

      if (ctx.user.role === "admin") {
        const tid = requireTenantId(ctx);
        if (
          Number(file.tenantId) !== tid ||
          (Number(file.uploadedBy) !== Number(ctx.user.id) &&
            !(await hasDeliveredAccessToFile(db, Number(ctx.user.id), tid, file)))
        ) {
          throw new TRPCError({ code: "FORBIDDEN", message: "Sem permissão" });
        }
        return { success: true, data: file };
      }

      if (ctx.user.role === "user") {
        await assertUserCanAccessFileOrThrow(db, ctx, file);
        return { success: true, data: file };
      }

      throw new TRPCError({ code: "FORBIDDEN", message: "Sem permissão" });
    }),
});
