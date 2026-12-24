// server/routers/notifications.ts
import { z } from "zod";
import { router, adminOnlyProcedure, protectedProcedure } from "../_core/trpc";
import { getDb } from "../db";
import {
  notifications,
  deliveries,
  users,
  userGroups,
  files,
  groups,
  feedbackPresets,
  adminMarketingSegments,
} from "../../drizzle/schema";
import { and, desc, eq, inArray, isNotNull, isNull, sql } from "drizzle-orm";
import { TRPCError } from "@trpc/server";
import { checkAndConsumeCredits, getTenantPlanLimits } from "../_core/credits";

import { assertRateLimit } from "../_core/rateLimit";
import { assertTenantInScopeOrThrow } from "../_core/ownership";
import { jsonbArrayExpr, jsonbParam } from "../_core/jsonb";
import { ENV } from "../_core/env";
import { enqueueJob, processJobs } from "../_core/queue";
import { assertAttachmentPolicy } from "../_core/notificationPolicy";
import { optionalMediaUrlSchema } from "../_core/mediaUrl";
import { confirmAuthorizedUploadBatch, deleteUnreferencedNotificationFiles, lockConfirmedUploadReferences } from "../_core/uploadLifecycle";
import { resolveRecipientIds } from "../_core/recipientScope";
import { DEFAULT_FEEDBACK_PRESETS } from "../data/defaultFeedbackPresets";
import { getRequestContext, getSanitizedRequestMeta } from "../_core/requestContext";


function requireTenant(ctx: any): number {
  if (ctx.user?.role !== "admin") {
    throw new TRPCError({ code: "FORBIDDEN", message: "Apenas admin pode operar mensagens deste tenant" });
  }
  const t = ctx.user?.tenantId;
  if (!t) throw new TRPCError({ code: "FORBIDDEN", message: "Sem tenant" });
  return t;
}

async function resolveFeedbackSnapshot(db: any, actorId: number, tenantId: number, requestedSegment?: string) {
  let segment = requestedSegment?.trim() || "";
  if (!segment) {
    const [assigned] = await db.select({ segment: adminMarketingSegments.segment })
      .from(adminMarketingSegments)
      .where(eq(adminMarketingSegments.userId, actorId))
      .limit(1);
    segment = assigned?.segment || "generic";
  }

  const rows = await db.select().from(feedbackPresets)
    .where(and(
      eq(feedbackPresets.segment, segment),
      eq(feedbackPresets.active, true),
      sql`(${feedbackPresets.tenantId} = ${tenantId} OR ${feedbackPresets.tenantId} IS NULL)`
    ))
    .orderBy(feedbackPresets.tenantId, feedbackPresets.order);

  const custom = rows.filter((r: any) => Number(r.tenantId) === tenantId && Number(r.createdByUserId) === actorId);
  const selected = custom.length ? custom : rows.filter((r: any) => r.tenantId == null);
  if (!selected.length) {
    const fallbackSegment = DEFAULT_FEEDBACK_PRESETS.some((r) => r.segment === segment) ? segment : "generic";
    const defaults = DEFAULT_FEEDBACK_PRESETS.filter((r) => r.segment === fallbackSegment);
    return { segment: fallbackSegment, options: defaults.map((r) => ({ key: r.key, label: r.label, emoji: r.emoji })) };
  }
  return { segment, options: selected.map((r: any) => ({ key: String(r.key), label: String(r.label), emoji: String(r.emoji || "💬") })) };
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

function isLikelySignedUrl(v?: string) {
  if (!v) return false;
  return (
    v.includes("X-Amz-Signature=") ||
    v.includes("X-Amz-Credential=") ||
    v.includes("X-Amz-Algorithm=") ||
    v.includes("X-Amz-Date=")
  );
}

function normalizeStoredMedia(value?: string) {
  if (!value) return undefined;

  // ✅ melhor: salvar fileKey (uploads/...) no DB
  if (value.startsWith("uploads/")) return value;

  // ❌ evitar gravar URL assinada (expira)
  if (isLikelySignedUrl(value)) return undefined;

  // ✅ se você quiser aceitar URL pública direta, mantém
  return value;
}

export function resolveUniqueAttachmentsByKey<
  T extends {
    id: number;
    fileKey: string;
    tenantId: number | null;
    uploadedBy: number | null;
    relatedNotificationId: number | null;
  },
>(
  rows: readonly T[],
  requestedKeys: readonly string[],
  context: { tenantId: number; actorId: number; isOwner: boolean },
): { resolved: T[]; missingKeys: string[]; duplicateKeys: string[] } {
  const byKey = new Map<string, T[]>();
  for (const row of rows) {
    const existing = byKey.get(row.fileKey);
    if (existing) existing.push(row);
    else byKey.set(row.fileKey, [row]);
  }

  const resolved: T[] = [];
  const missingKeys: string[] = [];
  const duplicateKeys: string[] = [];

  for (const key of requestedKeys) {
    const candidates = byKey.get(key);
    if (!candidates || candidates.length === 0) {
      missingKeys.push(key);
      continue;
    }
    if (candidates.length === 1) {
      resolved.push(candidates[0]);
      continue;
    }
    duplicateKeys.push(key);
    const inScope = candidates.filter(
      (r) =>
        Number(r.tenantId) === context.tenantId &&
        (context.isOwner || Number(r.uploadedBy) === context.actorId),
    );
    const unattachedInScope = inScope.filter((r) => r.relatedNotificationId == null);
    const pickHighestId = (list: readonly T[]) =>
      list.reduce((best, cur) => (Number(cur.id) > Number(best.id) ? cur : best));

    if (unattachedInScope.length > 0) {
      resolved.push(pickHighestId(unattachedInScope));
    } else if (inScope.length > 0) {
      resolved.push(pickHighestId(inScope));
    } else {
      resolved.push(candidates[0]);
    }
  }

  return { resolved, missingKeys, duplicateKeys };
}

async function attachFilesToNotifications<
  T extends { notificationId?: number; id?: number; tenantId?: number }
>(rows: T[]): Promise<(T & { attachments?: any[] })[]> {
  const ids = Array.from(
    new Set(
      rows
        .map((r: any) => (r.notificationId ?? r.id) as number | undefined)
        .filter((v): v is number => typeof v === "number" && Number.isFinite(v))
    )
  );

  if (!ids.length) return rows as any;

  const db = await requireDb();

  const frows = await db
    .select({
      id: files.id,
      tenantId: files.tenantId,
      filename: files.filename,
      fileKey: files.fileKey,
      url: files.url,
      mimeType: files.mimeType,
      fileSize: files.fileSize,
      uploadedAt: files.uploadedAt,
      relatedNotificationId: files.relatedNotificationId,
      isPublic: files.isPublic,
      uploadedBy: files.uploadedBy,
    })
    .from(files)
    .where(inArray(files.relatedNotificationId, ids))
    .orderBy(sql`${files.id} ASC`);

  const byNotif = new Map<number, any[]>();
  for (const f of frows as any[]) {
    const nid = Number((f as any).relatedNotificationId);
    if (!byNotif.has(nid)) byNotif.set(nid, []);

    const key = String((f as any).fileKey || "");
    const url = String((f as any).url || "");

    // ✅ sempre expõe um "url" utilizável:
    // - se for uploads/... devolve o fileKey (o front resolve: imagem -> signed; vídeo -> proxy)
    // - senão, devolve a url já gravada
    const usableUrl =
      key && key.startsWith("uploads/") ? key : url;

    byNotif.get(nid)!.push({
      id: (f as any).id,
      tenantId: (f as any).tenantId,
      filename: (f as any).filename,
      fileKey: (f as any).fileKey,
      url: usableUrl,
      mimeType: (f as any).mimeType,
      fileSize: (f as any).fileSize,
      uploadedAt: (f as any).uploadedAt,
    });
  }

  return rows.map((r: any) => {
    const nid = Number(r.notificationId ?? r.id);
    const rowTenantId = r.tenantId != null ? Number(r.tenantId) : null;
    const rawAttachments = byNotif.get(nid) ?? [];
    const attachments = rowTenantId != null
      ? rawAttachments.filter((a: any) => a.tenantId == null || Number(a.tenantId) === rowTenantId)
      : rawAttachments;
    return { ...r, attachments };
  });
}


function notificationScopeClause(ctx: any) {
  if (ctx.user?.role === "owner") return eq(notifications.createdBy, Number(ctx.user.id));
  return and(
    eq(notifications.tenantId, requireTenant(ctx)),
    eq(notifications.createdBy, Number(ctx.user.id)),
  );
}

/**
 * Outbox search: title/content plus the real recipient or group names.
 * The term is always bound as a parameter; LIKE wildcards are escaped so a
 * literal "%" or "_" never widens the caller's scope.
 */
export function notificationSearchClause(term: string) {
  const pattern = `%${term.replace(/[\\%_]/g, (match) => `\\${match}`)}%`;
  return sql`(
    ${notifications.title} ILIKE ${pattern} ESCAPE '\\'
    OR ${notifications.content} ILIKE ${pattern} ESCAPE '\\'
    OR (
      ${notifications.targetType} = 'users'
      AND EXISTS (
        SELECT 1
        FROM jsonb_array_elements_text(${jsonbArrayExpr(notifications.targetIds)}) AS target_recipients(target_recipient_id)
        JOIN users AS target_recipient ON target_recipient.id = target_recipient_id::int
        WHERE target_recipient_id ~ '^[0-9]+$'
          AND target_recipient."tenantId" = ${notifications.tenantId}
          AND (
            target_recipient."createdByAdminId" = ${notifications.createdBy}
            OR target_recipient.role = 'admin'
          )
          AND (
            target_recipient.name ILIKE ${pattern} ESCAPE '\\'
            OR target_recipient.email ILIKE ${pattern} ESCAPE '\\'
            OR target_recipient."openId" ILIKE ${pattern} ESCAPE '\\'
          )
      )
    )
    OR (
      ${notifications.targetType} = 'groups'
      AND EXISTS (
        SELECT 1
        FROM jsonb_array_elements_text(${jsonbArrayExpr(notifications.targetIds)}) AS target_groups(target_group_id)
        JOIN groups AS target_group ON target_group.id = target_group_id::int
        WHERE target_group_id ~ '^[0-9]+$'
          AND target_group."tenantId" = ${notifications.tenantId}
          AND target_group."createdByAdminId" = ${notifications.createdBy}
          AND target_group.name ILIKE ${pattern} ESCAPE '\\'
      )
    )
  )`;
}

export const notificationsRouter = router({
  list: protectedProcedure
    .input(
      z.object({
        limit: z.number().min(1).max(200).default(100),
        offset: z.number().min(0).default(0),
        tenantId: z.number().optional().nullable(),
        search: z.string().trim().max(120).optional(),
      })
    )
    .query(async ({ ctx, input }) => {
      if (!ctx.user) throw new TRPCError({ code: "UNAUTHORIZED" });
      if (ctx.user.role === "user") throw new TRPCError({ code: "FORBIDDEN" });

      const db = await requireDb();

      // 🔐 Isolamento de listagem (OUTBOX):
      // - admin: lista somente mensagens do próprio admin dentro do próprio tenant
      // - owner: lista SOMENTE notificações criadas pelo próprio owner
      //   (e opcionalmente filtra por tenantId se informado)
      const isOwner = ctx.user.role === "owner";
      const adminTenantId = ctx.user.tenantId ?? null;
      const requestedTenantId = input.tenantId ?? null;

      if (!isOwner && !adminTenantId) {
        throw new TRPCError({ code: "FORBIDDEN" });
      }

      const base = db.select().from(notifications);

      const whereClauses: any[] = [];
      if (isOwner) {
        whereClauses.push(eq(notifications.createdBy, ctx.user.id));
        if (requestedTenantId) whereClauses.push(eq(notifications.tenantId, requestedTenantId));
      } else {
        whereClauses.push(eq(notifications.tenantId, adminTenantId!));
        whereClauses.push(eq(notifications.createdBy, ctx.user.id));
      }

      const searchTerm = input.search?.trim();
      if (searchTerm) whereClauses.push(notificationSearchClause(searchTerm));

      const q = whereClauses.length ? base.where(and(...whereClauses)) : base;

      const listStartedAt = Date.now();
      const dataRaw = await q
        .orderBy(sql`${notifications.createdAt} DESC`)
        .limit(input.limit)
        .offset(input.offset);

      // Mantém imageUrl bruto (uploads/... ou URL externa) sem assinar URLs S3
      // ociosas na listagem; mídia privada continua servida via /api/media.
      const dataBase = (dataRaw as any[]).map((row) => ({
        ...row,
        imageUrl: row.imageUrl ?? undefined,
      }));

      const dataWithAttachments = await attachFilesToNotifications(dataBase as any);

      const notificationIds = dataWithAttachments
        .map((n: any) => Number(n.id))
        .filter((n: number) => Number.isFinite(n));

      const userIds = Array.from(
        new Set(
          dataWithAttachments
            .flatMap((n: any) => (Array.isArray(n.targetIds) ? n.targetIds : []))
            .map((id: any) => Number(id))
            .filter((id: number) => Number.isFinite(id))
        )
      );

      const groupIds = Array.from(
        new Set(
          dataWithAttachments
            .filter((n: any) => n.targetType === "groups")
            .flatMap((n: any) => (Array.isArray(n.targetIds) ? n.targetIds : []))
            .map((id: any) => Number(id))
            .filter((id: number) => Number.isFinite(id))
        )
      );

      const [deliveryRows, targetUsers, targetGroups] = await Promise.all([
        notificationIds.length
          ? db
              .select({
                notificationId: deliveries.notificationId,
                userId: deliveries.userId,
                status: deliveries.status,
                isRead: deliveries.isRead,
              })
              .from(deliveries)
              .innerJoin(users, eq(users.id, deliveries.userId))
              .where(
                isOwner
                  ? inArray(deliveries.notificationId, notificationIds)
                  : and(
                      inArray(deliveries.notificationId, notificationIds),
                      eq(deliveries.tenantId, Number(adminTenantId)),
                      eq(users.tenantId, Number(adminTenantId)),
                      eq(users.createdByAdminId, Number(ctx.user.id)),
                    )
              )
          : Promise.resolve([] as any[]),
        userIds.length
          ? db
              .select({ id: users.id, name: users.name, email: users.email, openId: users.openId })
              .from(users)
              .where(
                isOwner
                  ? inArray(users.id, userIds)
                  : and(
                      eq(users.tenantId, Number(adminTenantId)),
                      eq(users.createdByAdminId, Number(ctx.user.id)),
                      inArray(users.id, userIds),
                    )
              )
          : Promise.resolve([] as any[]),
        groupIds.length
          ? db
              .select({ id: groups.id, name: groups.name })
              .from(groups)
              .where(
                isOwner
                  ? inArray(groups.id, groupIds)
                  : and(
                      eq(groups.tenantId, Number(adminTenantId)),
                      eq(groups.createdByAdminId, Number(ctx.user.id)),
                      inArray(groups.id, groupIds),
                    )
              )
          : Promise.resolve([] as any[]),
      ]);

      const userById = new Map((targetUsers as any[]).map((u: any) => [Number(u.id), u]));
      const groupById = new Map((targetGroups as any[]).map((g: any) => [Number(g.id), String(g.name || `Grupo #${g.id}`)]));
      const deliveryByNotification = new Map<number, any[]>();
      for (const row of deliveryRows as any[]) {
        const nid = Number(row.notificationId);
        if (!deliveryByNotification.has(nid)) deliveryByNotification.set(nid, []);
        deliveryByNotification.get(nid)!.push(row);
      }

      const data = dataWithAttachments.map((n: any) => {
        const ids = Array.isArray(n.targetIds) ? n.targetIds.map((id: any) => Number(id)).filter((id: number) => Number.isFinite(id)) : [];
        const targetType = String(n.targetType || "all");
        const targetUsersResolved = targetType === "users" ? ids.map((id: number) => userById.get(id)).filter(Boolean) : [];
        const groupNames = targetType === "groups" ? ids.map((id: number) => groupById.get(id) || `Grupo #${id}`) : [];
        const singleRecipient = targetType === "users" && targetUsersResolved.length === 1
          ? {
              id: Number((targetUsersResolved[0] as any).id),
              name: String((targetUsersResolved[0] as any).name || (targetUsersResolved[0] as any).openId || (targetUsersResolved[0] as any).email || `Usuário #${(targetUsersResolved[0] as any).id}`),
              email: (targetUsersResolved[0] as any).email || null,
              openId: (targetUsersResolved[0] as any).openId || null,
            }
          : null;

        const drows = deliveryByNotification.get(Number(n.id)) || [];
        const delivered = drows.length;
        const read = drows.filter((d: any) => Boolean(d.isRead)).length;
        const failed = drows.filter((d: any) => String(d.status || "") === "failed").length;

        const recipientLabel = singleRecipient
          ? singleRecipient.name
          : targetType === "all"
          ? (isOwner ? "Todos os admins" : "Todos os usuários")
          : targetType === "groups" && groupNames.length === 1
          ? `Grupo ${groupNames[0]}`
          : targetType === "groups" && groupNames.length > 1
          ? `${groupNames.length} grupos`
          : delivered > 0
          ? `${delivered} destinatário(s)`
          : "Destinatários";

        return {
          ...n,
          singleRecipient,
          groupNames,
          recipientLabel,
          delivered,
          read,
          failed,
        };
      });

      const totalBase = db
        .select({ count: sql<number>`count(*)` })
        .from(notifications);

      const totalQ = whereClauses.length ? totalBase.where(and(...whereClauses)) : totalBase;

      const totalRows = await totalQ;
      const total = Number(totalRows?.[0]?.count ?? 0);

      if (getRequestContext()) {
        console.info("[NOTIFICATIONS LIST]", {
          rows: data.length,
          total,
          limit: input.limit,
          offset: input.offset,
          hasSearch: Boolean(searchTerm),
          ...getSanitizedRequestMeta({ durationMs: Date.now() - listStartedAt }),
        });
      }

      return { data, total };
    }),

  /**
   * ADMIN/OWNER: apagar mensagens enviadas (notifications + deliveries)
   * - Escalável: executa em lotes para não travar o banco
   * - Sem lixeira (permanente)
   */
  purgeSent: adminOnlyProcedure
    .input(
      z.object({
        // owner pode informar tenantId; admin usa o próprio
        tenantId: z.number().optional().nullable(),

        mode: z.enum(["all", "range", "older_than_days"]),
        from: z.date().optional(),
        to: z.date().optional(),
        days: z.number().min(1).max(3650).optional(),

        // limites para não estourar timeout
        batchSize: z.number().min(100).max(5000).default(2000),
        maxBatches: z.number().min(1).max(10).default(5),
      })
    )
    .mutation(async ({ ctx, input }) => {
      const db = await requireDb();

      // resolve tenant
      const effectiveTenantId =
        ctx.user?.role === "owner"
          ? (input.tenantId ?? null)
          : (ctx.user?.tenantId ?? null);

      if (!effectiveTenantId) {
        throw new TRPCError({ code: "FORBIDDEN", message: "Sem tenant" });
      }

      const tenantId = Number(effectiveTenantId);
      await assertTenantInScopeOrThrow(db, ctx.user, tenantId);

      const now = new Date();
      const cutoff =
        input.mode === "older_than_days" && input.days
          ? new Date(now.getTime() - input.days * 24 * 60 * 60 * 1000)
          : null;

      const from = input.mode === "range" ? input.from ?? null : null;
      const to = input.mode === "range" ? input.to ?? null : null;

      let totalDeletedNotifications = 0;
      let totalDeletedDeliveries = 0;
      let batches = 0;
      let done = false;

      while (batches < input.maxBatches) {
        batches++;

        // pega IDs a apagar em lote (mais antigos primeiro)
        const idsRows = await db
          .select({ id: notifications.id })
          .from(notifications)
          .where(
            and(
              eq(notifications.tenantId, tenantId),
              eq(notifications.createdBy, Number(ctx.user.id)),
              input.mode === "all"
                ? sql`true`
                : input.mode === "older_than_days" && cutoff
                ? sql`${notifications.createdAt} < ${cutoff.toISOString()}::timestamptz`
                : input.mode === "range" && from && to
                ? sql`${notifications.createdAt} >= ${from.toISOString()}::timestamptz AND ${notifications.createdAt} <= ${to.toISOString()}::timestamptz`
                : sql`false`
            ) as any
          )
          .orderBy(sql`${notifications.id} ASC`)
          .limit(input.batchSize);

        const ids = (idsRows as any[]).map((r) => Number(r.id)).filter((n) => Number.isFinite(n));
        if (!ids.length) {
          done = true;
          break;
        }

        const deletedDeliveriesCount = await db.transaction(async (tx) => {
          const delDeliveries = await tx
            .delete(deliveries)
            .where(and(eq(deliveries.tenantId, tenantId), inArray(deliveries.notificationId, ids)))
            .returning({ id: deliveries.id });

          await tx
            .delete(notifications)
            .where(and(
              eq(notifications.tenantId, tenantId),
              eq(notifications.createdBy, Number(ctx.user.id)),
              inArray(notifications.id, ids),
            ));

          return delDeliveries.length;
        });

        totalDeletedDeliveries += deletedDeliveriesCount;
        totalDeletedNotifications += ids.length;
        await deleteUnreferencedNotificationFiles(db, ids).catch(() => undefined);
      }

      // deliveries count aproximado (cálculo real é caro); deixa 0 e reporta notifications.
      return {
        success: true,
        deletedNotifications: totalDeletedNotifications,
        deletedDeliveries: totalDeletedDeliveries,
        batches,
        // true quando não encontrou mais itens para apagar
        done,
      };
    }),

  feedbackResponders: adminOnlyProcedure
    .input(
      z.object({
        notificationIds: z.array(z.number()).min(1).max(500),
        limitPerNotification: z.number().min(1).max(100).default(50),
      })
    )
    .query(async ({ ctx, input }) => {
      const db = await requireDb();

      const scopedNotificationIds = Array.from(
        new Set(input.notificationIds.map((id) => Number(id)).filter((id) => Number.isFinite(id)))
      );

      if (!scopedNotificationIds.length) return { byId: {} };

      const notificationScopeRows = await db
        .select({ id: notifications.id, tenantId: notifications.tenantId, createdBy: notifications.createdBy })
        .from(notifications)
        .where(inArray(notifications.id, scopedNotificationIds));

      const allowedNotificationIds = notificationScopeRows
        .filter((row: any) => {
          if (ctx.user?.role === "owner") {
            return Number(row.createdBy) === Number(ctx.user.id);
          }
          return Number(row.tenantId) === Number(ctx.user?.tenantId ?? 0) && Number(row.createdBy) === Number(ctx.user.id);
        })
        .map((row: any) => Number(row.id));

      if (!allowedNotificationIds.length) return { byId: {} };

      const rows = await db
        .select({
          notificationId: deliveries.notificationId,
          deliveryId: deliveries.id,
          userId: deliveries.userId,
          name: users.name,
          email: users.email,
          openId: users.openId,
          feedback: deliveries.feedback,
          feedbackAt: deliveries.feedbackAt,
          isRead: deliveries.isRead,
        })
        .from(deliveries)
        .innerJoin(users, eq(users.id, deliveries.userId))
        .where(
          ctx.user?.role === "owner"
            ? and(
                inArray(deliveries.notificationId, allowedNotificationIds),
                isNotNull(deliveries.feedback)
              )
            : and(
                inArray(deliveries.notificationId, allowedNotificationIds),
                isNotNull(deliveries.feedback),
                eq(users.tenantId, Number(ctx.user?.tenantId)),
                eq(users.createdByAdminId, Number(ctx.user.id))
              )
        )
        .orderBy(desc(deliveries.feedbackAt), desc(deliveries.id));

      const byId: Record<number, { items: any[] }> = {};
      for (const notificationId of allowedNotificationIds) {
        byId[notificationId] = { items: [] };
      }

      for (const row of rows as any[]) {
        const nid = Number(row.notificationId);
        const bucket = byId[nid] ?? { items: [] };
        if (bucket.items.length >= input.limitPerNotification) continue;
        bucket.items.push({
          notificationId: nid,
          deliveryId: Number(row.deliveryId),
          userId: Number(row.userId),
          name: row.name || null,
          email: row.email || null,
          openId: row.openId || null,
          feedback: row.feedback,
          feedbackAt: row.feedbackAt,
          isRead: Boolean(row.isRead),
        });
        byId[nid] = bucket;
      }

      return { byId };
    }),


  deliveryMap: adminOnlyProcedure
    .input(z.object({ notificationId: z.number() }))
    .query(async ({ ctx, input }) => {
      const db = await requireDb();
      const tenantId = ctx.user?.role === "owner" ? null : requireTenant(ctx);

      const notificationRows = await db
        .select({
          id: notifications.id,
          tenantId: notifications.tenantId,
          title: notifications.title,
          createdAt: notifications.createdAt,
          targetType: notifications.targetType,
          targetIds: notifications.targetIds,
          createdBy: notifications.createdBy,
        })
        .from(notifications)
        .where(
          tenantId
            ? and(
                eq(notifications.id, input.notificationId),
                eq(notifications.tenantId, tenantId),
                eq(notifications.createdBy, Number(ctx.user.id)),
              )
            : and(
                eq(notifications.id, input.notificationId),
                eq(notifications.createdBy, Number(ctx.user.id)),
              ),
        )
        .limit(1);

      const notification = notificationRows[0] as any;
      if (!notification) throw new TRPCError({ code: "NOT_FOUND", message: "Mensagem não encontrada" });

      const rows = await db
        .select({
          deliveryId: deliveries.id,
          userId: deliveries.userId,
          status: deliveries.status,
          isRead: deliveries.isRead,
          deliveredAt: deliveries.deliveredAt,
          readAt: deliveries.readAt,
          errorMessage: deliveries.errorMessage,
          feedback: deliveries.feedback,
          name: users.name,
          openId: users.openId,
          email: users.email,
        })
        .from(deliveries)
        .innerJoin(users, eq(users.id, deliveries.userId))
        .where(and(
          eq(deliveries.notificationId, input.notificationId),
          eq(deliveries.tenantId, Number(notification.tenantId)),
          ...(ctx.user?.role === "owner" ? [] : [
            eq(users.tenantId, Number(notification.tenantId)),
            eq(users.createdByAdminId, Number(ctx.user.id)),
          ])
        ))
        .orderBy(desc(deliveries.id));

      const userIds = rows.map((r: any) => Number(r.userId)).filter(Boolean);
      let groupsByUser = new Map<number, string[]>();
      if (userIds.length) {
        const memberships = await db
          .select({ userId: userGroups.userId, groupName: groups.name })
          .from(userGroups)
          .innerJoin(groups, eq(groups.id, userGroups.groupId))
          .where(and(
            eq(groups.tenantId, Number(notification.tenantId)),
            ...(ctx.user?.role === "owner" ? [] : [eq(groups.createdByAdminId, Number(ctx.user.id))]),
            inArray(userGroups.userId, userIds)
          ));
        for (const m of memberships as any[]) {
          const uid = Number(m.userId);
          const arr = groupsByUser.get(uid) ?? [];
          arr.push(String(m.groupName));
          groupsByUser.set(uid, arr);
        }
      }

      const summary = { sent: 0, read: 0, failed: 0, pending: 0, partial: 0, total: rows.length };
      const items = rows.map((row: any) => {
        const status = String(row.status || "sent");
        if (status === "failed") summary.failed += 1;
        else if (row.isRead || status === "read") summary.read += 1;
        else if (status === "sent" || status === "delivered") summary.sent += 1;
        else summary.pending += 1;
        return {
          deliveryId: Number(row.deliveryId),
          userId: Number(row.userId),
          name: row.name || row.openId || `Usuário #${row.userId}`,
          email: row.email || null,
          openId: row.openId || null,
          status,
          isRead: Boolean(row.isRead),
          deliveredAt: row.deliveredAt,
          readAt: row.readAt,
          errorMessage: row.errorMessage || null,
          feedback: row.feedback || null,
          groupNames: groupsByUser.get(Number(row.userId)) ?? [],
        };
      });

      return { notification, summary, items };
    }),

  feedbackSummary: adminOnlyProcedure
    .input(
      z.object({
        notificationIds: z.array(z.number()).min(1).max(500),
      })
    )
    .query(async ({ ctx, input }) => {
      const db = await requireDb();

      const scoped = await db
        .select({ id: notifications.id })
        .from(notifications)
        .where(and(inArray(notifications.id, input.notificationIds), notificationScopeClause(ctx)));
      const allowedIds = scoped.map((row: any) => Number(row.id));
      if (!allowedIds.length) return { byId: {} };

      const rows = await db
        .select({
          notificationId: deliveries.notificationId,
          feedback: deliveries.feedback,
          count: sql<number>`count(*)`,
        })
        .from(deliveries)
        .innerJoin(users, eq(users.id, deliveries.userId))
        .where(
          ctx.user?.role === "owner"
            ? and(inArray(deliveries.notificationId, allowedIds), isNotNull(deliveries.feedback))
            : and(
                inArray(deliveries.notificationId, allowedIds),
                isNotNull(deliveries.feedback),
                eq(users.tenantId, Number(ctx.user?.tenantId)),
                eq(users.createdByAdminId, Number(ctx.user.id))
              )
        )
        .groupBy(deliveries.notificationId, deliveries.feedback);

      // normaliza pra { [notificationId]: { liked: n, ... , total: n } }
      const byId: Record<number, any> = {};
      for (const r of rows as any[]) {
        const nid = Number(r.notificationId);
        const fb = String(r.feedback);
        const c = Number(r.count ?? 0);
        if (!byId[nid]) byId[nid] = { total: 0 };
        byId[nid][fb] = c;
        byId[nid].total += c;
      }

      return { byId };
    }),


  send: adminOnlyProcedure
    .input(
      z.object({
        tenantId: z.number().optional(), // owner precisa informar; admin ignora
        title: z.string().min(1).max(255),
        content: z.string().min(1),
        priority: z.enum(["normal", "important", "urgent"]).default("normal"),
        targetType: z.enum(["all", "users", "groups"]),
        targetIds: z.array(z.number()).default([]),
        audience: z.enum(["users", "admins"]).optional(),
        imageUrl: optionalMediaUrlSchema,
        attachmentFileKeys: z.array(z.string()).optional().default([]),
        feedbackSegment: z.string().min(1).max(80).optional(),
      })
    )
    .mutation(async ({ ctx, input }) => {
      const db = await requireDb();

      const isOwner = ctx.user?.role === "owner";

      let tenantId: number;
      if (isOwner) {
        if (!input.tenantId) {
          throw new TRPCError({
            code: "BAD_REQUEST",
            message: "tenantId é obrigatório (owner deve informar)",
          });
        }
        tenantId = input.tenantId;
      } else {
        tenantId = requireTenant(ctx);
      }

      const actorId = Number(ctx.user?.id);

      await assertTenantInScopeOrThrow(db, ctx.user, tenantId);
      const audience = isOwner ? (input.audience ?? "admins") : "users";
      const userIds = await resolveRecipientIds({
        db,
        actor: { id: actorId, role: String(ctx.user?.role || "") },
        tenantId,
        targetType: input.targetType,
        targetIds: input.targetIds,
        audience,
      });

      if (!userIds.length) {
        throw new TRPCError({ code: "BAD_REQUEST", message: "Nenhum destinatário" });
      }

      const feedbackSnapshot = await resolveFeedbackSnapshot(db, actorId, tenantId, input.feedbackSegment);

      /* CREDITS_LIMITS */
      // ✅ Rate limit (envio)
      await assertRateLimit({ req: ctx.req, key: "notifications.send", limit: 30, windowMs: 60_000 });

      const { limits } = await getTenantPlanLimits(tenantId);

      // ✅ Limite de destinatários por envio
      if (userIds.length > limits.maxRecipientsPerSend) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: `Este plano permite até ${limits.maxRecipientsPerSend} destinatários por envio.`,
        });
      }

      // ✅ Limites de anexos (quantidade + tamanho total)
      const attachmentKeysPre = Array.from(
        new Set(
          (input.attachmentFileKeys ?? [])
            .map((k) => normalizeStoredMedia(k))
            .filter((k): k is string => Boolean(k) && typeof k === "string" && k.startsWith("uploads/"))
        )
      );

      // ⚠️ precisa existir antes de validar anexos (evita "Cannot access 'safeImage' before initialization")
      const safeImage = normalizeStoredMedia(input.imageUrl);

      const safeImageKey =
        safeImage && typeof safeImage === "string" && safeImage.startsWith("uploads/") ? safeImage : null;

      const allAttachmentKeys = Array.from(
        new Set([...(attachmentKeysPre ?? []), ...(safeImageKey ? [safeImageKey] : [])])
      );

      let validatedAttachmentIds: number[] = [];
      if (allAttachmentKeys.length) {
        const rawFmeta = await db
          .select({
            id: files.id,
            fileKey: files.fileKey,
            fileSize: files.fileSize,
            mimeType: files.mimeType,
            tenantId: files.tenantId,
            uploadedBy: files.uploadedBy,
            relatedNotificationId: files.relatedNotificationId,
          })
          .from(files)
          .where(inArray(files.fileKey, allAttachmentKeys));

        const { resolved: fmeta, missingKeys, duplicateKeys } = resolveUniqueAttachmentsByKey(
          rawFmeta,
          allAttachmentKeys,
          { tenantId, actorId, isOwner },
        );

        if (duplicateKeys.length > 0) {
          console.warn("[NOTIFICATIONS SEND] chaves duplicadas em files deduplicadas", {
            tenantId,
            actorId,
            expectedCount: allAttachmentKeys.length,
            rawFoundCount: rawFmeta.length,
            duplicateKeys,
          });
        }

        if (missingKeys.length > 0) {
          console.warn("[NOTIFICATIONS SEND] anexos não encontrados", {
            tenantId,
            actorId,
            expectedCount: allAttachmentKeys.length,
            rawFoundCount: rawFmeta.length,
            uniqueFoundCount: fmeta.length,
            missingKeys,
            duplicateKeys,
            inputAttachmentCount: input.attachmentFileKeys?.length ?? 0,
            hasImageUrl: Boolean(input.imageUrl),
          });
          throw new TRPCError({ code: "BAD_REQUEST", message: "Um ou mais anexos não foram encontrados" });
        }

        const totalBytes = fmeta.reduce((acc, file) => acc + Number(file.fileSize ?? 0), 0);
        const imagesCount = fmeta.filter((file) => String(file.mimeType || "").startsWith("image/")).length;
        const videosCount = fmeta.filter((file) => String(file.mimeType || "").startsWith("video/")).length;

        if (imagesCount > limits.maxImagesPerMessage) {
          throw new TRPCError({
            code: "BAD_REQUEST",
            message: `Seu plano permite até ${limits.maxImagesPerMessage} imagens por mensagem.`,
          });
        }
        if (videosCount > limits.maxVideosPerMessage) {
          throw new TRPCError({
            code: "BAD_REQUEST",
            message: `Seu plano permite até ${limits.maxVideosPerMessage} vídeos por mensagem.`,
          });
        }
        if (totalBytes > limits.maxTotalAttachmentBytes) {
          const mb = Math.ceil(limits.maxTotalAttachmentBytes / (1024 * 1024));
          throw new TRPCError({
            code: "BAD_REQUEST",
            message: `Anexos excedem o limite do plano (${mb}MB por mensagem).`,
          });
        }

        await confirmAuthorizedUploadBatch(db, fmeta, async file => {
          await assertTenantInScopeOrThrow(db, ctx.user, Number(file.tenantId));
          assertAttachmentPolicy({
            actorRole: ctx.user?.role,
            actorId,
            messageTenantId: tenantId,
            fileTenantId: Number(file.tenantId),
            uploadedBy: Number(file.uploadedBy),
            relatedNotificationId: file.relatedNotificationId,
          });
        });

        validatedAttachmentIds = fmeta.map((file) => Number(file.id));
      }

      const now = new Date();

      // Operação atômica: créditos, notificação, anexos e deliveries são
      // confirmados juntos. Qualquer falha reverte todo o envio no banco.
      const notificationId = await db.transaction(async (tx) => {
        await lockConfirmedUploadReferences(tx, allAttachmentKeys);
        await checkAndConsumeCredits({
          tenantId,
          cost: userIds.length,
          executor: tx as any,
        });

        const inserted = await tx
          .insert(notifications)
          .values({
            tenantId,
            title: input.title,
            content: input.content,
            priority: input.priority,
            createdBy: actorId,
            targetType: input.targetType,
            // preserva a intenção original (IDs de usuários ou de grupos).
            // Os destinatários efetivos ficam em deliveries.
            targetIds: jsonbParam(input.targetType === "all" ? [] : input.targetIds),
            imageUrl: safeImage,
            feedbackSegment: feedbackSnapshot.segment,
            feedbackOptions: jsonbParam(feedbackSnapshot.options),
            isScheduled: false,
            scheduleId: null,
            isActive: true,
            createdAt: now,
          } as any)
          .returning({ id: notifications.id });

        const createdId = Number(inserted[0]?.id);
        if (!createdId) {
          throw new TRPCError({
            code: "INTERNAL_SERVER_ERROR",
            message: "Não foi possível criar a notificação",
          });
        }

        if (validatedAttachmentIds.length) {
          const linkedFiles = await tx
            .update(files)
            .set({ relatedNotificationId: createdId })
            .where(
              and(
                eq(files.tenantId, tenantId),
                ...(isOwner ? [] : [eq(files.uploadedBy, actorId)]),
                inArray(files.id, validatedAttachmentIds),
                isNull(files.relatedNotificationId),
              ),
            )
            .returning({ id: files.id });

          if (linkedFiles.length !== validatedAttachmentIds.length) {
            throw new TRPCError({
              code: "CONFLICT",
              message: "Um dos anexos foi utilizado por outro envio. Atualize a página e tente novamente.",
            });
          }
        }

        const DELIVERY_CHUNK_SIZE = 500;
        for (let i = 0; i < userIds.length; i += DELIVERY_CHUNK_SIZE) {
          const chunk = userIds.slice(i, i + DELIVERY_CHUNK_SIZE);
          await tx.insert(deliveries).values(
            chunk.map((userId) => ({
              tenantId,
              notificationId: createdId,
              userId,
              status: "sent",
              deliveredAt: now,
              isRead: false,
              errorMessage: null,
            })) as any,
          );
        }

        // The durable dispatch job commits with the notification, credits,
        // attachments and inbox rows. A process crash after commit cannot
        // silently lose the push attempt.
        await enqueueJob({
          type: "dispatch_notification",
          payload: { notificationId: createdId, userIds, audience },
          runAt: now,
          dedupeKey: `notification:${createdId}:dispatch`,
          executor: tx,
        });

        return createdId;
      });

      // Try to dispatch THIS exact notification promptly, keeping the durable job as
      // the source of truth. In production, bound the inline wait (12s) so large "Todos"
      // broadcasts finish pushing in the background without timing out the HTTP response.
      const dispatchJobKey = `notification:${notificationId}:dispatch`;
      const dispatchPromise = processJobs({ limit: 1, dedupeKey: dispatchJobKey }).catch((dispatchError) => {
        console.error("[PUSH] despacho imediato adiado para retry da fila", {
          tenantId,
          notificationId,
          error: dispatchError,
        });
      });
      if (process.env.NODE_ENV === "test") {
        await dispatchPromise;
      } else if (ENV.isNetlify || ENV.isAwsLambda) {
        await Promise.race([
          dispatchPromise,
          new Promise<void>((resolve) => setTimeout(resolve, 12_000)),
        ]);
      } else {
        // Persistent Node server (e.g., Render): the notification, credits, attachments,
        // deliveries and durable job_queue row are already committed atomically above.
        // Return immediately and let push dispatch (Web Push + Native FCM) finish in background.
        void dispatchPromise;
      }

      return {
        success: true,
        notificationId,
        queued: userIds.length,
        push: { queued: true },
      };
    }),

  inboxList: protectedProcedure
    .input(
      z.object({
        limit: z.number().min(1).max(200).default(50),
        offset: z.number().min(0).default(0),
      })
    )
    .query(async ({ ctx, input }) => {
      const tenantId = ctx.user.tenantId;
      if (tenantId == null) return { data: [] };

      const db = await requireDb();

      const rowsRaw = await db
        .select({
          deliveryId: deliveries.id,
          notificationId: notifications.id,
          title: notifications.title,
          content: notifications.content,
          imageUrl: notifications.imageUrl,
          priority: notifications.priority,
          createdAt: notifications.createdAt,
          isRead: deliveries.isRead,
          readAt: deliveries.readAt,
          feedback: deliveries.feedback,
          feedbackAt: deliveries.feedbackAt,
          feedbackSegment: notifications.feedbackSegment,
          feedbackOptions: notifications.feedbackOptions,
        })
        .from(deliveries)
        .innerJoin(notifications, eq(deliveries.notificationId, notifications.id))
        .where(and(
          eq(deliveries.userId, ctx.user.id),
          eq(deliveries.tenantId, tenantId),
          eq(notifications.tenantId, tenantId),
        ))
        .orderBy(desc(deliveries.id))
        .limit(input.limit)
        .offset(input.offset);

      // ✅ Inbox do usuário final:
      // manter `uploads/...` quando existir, para o front decidir:
      // - imagem => URL assinada
      // - vídeo => proxy /api/media com suporte a Range/CORS
      const rows = await attachFilesToNotifications(rowsRaw as any);

      return { data: rows };
    }),

  inboxCount: protectedProcedure.query(async ({ ctx }) => {
    const tenantId = ctx.user.tenantId;
    if (tenantId == null) return { count: 0 };

    const db = await requireDb();

    const rows = await db
      .select({ count: sql<number>`count(*)` })
      .from(deliveries)
      .innerJoin(notifications, eq(deliveries.notificationId, notifications.id))
      .where(and(
        eq(deliveries.userId, ctx.user.id),
        eq(deliveries.tenantId, tenantId),
        eq(notifications.tenantId, tenantId),
        eq(deliveries.isRead, false),
      ));

    return { count: Number(rows?.[0]?.count ?? 0) };
  }),

  markAsRead: protectedProcedure
    .input(z.object({ deliveryId: z.number() }))
    .mutation(async ({ ctx, input }) => {
      const tenantId = ctx.user.tenantId;
      if (tenantId == null) return { success: true };

      const db = await requireDb();

      await db
        .update(deliveries)
        .set({ isRead: true, readAt: new Date() })
        .where(and(
          eq(deliveries.id, input.deliveryId),
          eq(deliveries.userId, ctx.user.id),
          eq(deliveries.tenantId, tenantId),
        ));

      return { success: true };
    }),



  markAllAsRead: protectedProcedure
    .mutation(async ({ ctx }) => {
      const tenantId = ctx.user.tenantId;
      if (tenantId == null) return { success: true };

      const db = await requireDb();

      await db
        .update(deliveries)
        .set({ isRead: true, readAt: new Date() })
        .where(and(
          eq(deliveries.userId, ctx.user.id),
          eq(deliveries.tenantId, tenantId),
          eq(deliveries.isRead, false),
        ));

      return { success: true };
    }),

  setFeedback: protectedProcedure
    .input(
      z.object({
        deliveryId: z.number(),
        feedback: z.string().regex(/^[a-z0-9_]+$/).min(1).max(80),
      })
    )
    .mutation(async ({ ctx, input }) => {
      const tenantId = ctx.user.tenantId;
      if (tenantId == null) throw new TRPCError({ code: "NOT_FOUND", message: "Mensagem não encontrada." });

      const db = await requireDb();

      const [row] = await db.select({ options: notifications.feedbackOptions })
        .from(deliveries)
        .innerJoin(notifications, eq(deliveries.notificationId, notifications.id))
        .where(and(
          eq(deliveries.id, input.deliveryId),
          eq(deliveries.userId, ctx.user.id),
          eq(deliveries.tenantId, tenantId),
          eq(notifications.tenantId, tenantId),
        ))
        .limit(1);
      if (!row) throw new TRPCError({ code: "NOT_FOUND", message: "Mensagem não encontrada." });
      const options = Array.isArray(row.options) && row.options.length
        ? row.options
        : DEFAULT_FEEDBACK_PRESETS.filter((item) => item.segment === "streaming").map(({ key, label, emoji }) => ({ key, label, emoji }));
      if (!options.some((option: any) => option?.key === input.feedback)) {
        throw new TRPCError({ code: "BAD_REQUEST", message: "Resposta não disponível para esta mensagem." });
      }

      await db
        .update(deliveries)
        .set({ feedback: input.feedback, feedbackAt: new Date() })
        .where(and(
          eq(deliveries.id, input.deliveryId),
          eq(deliveries.userId, ctx.user.id),
          eq(deliveries.tenantId, tenantId),
        ));

      return { success: true };
    }),

  // ✅ Apagar TODAS as mensagens do usuário (permanente)
  // - Remove somente deliveries do usuário atual
  // - Não mexe em notifications (para não afetar outros usuários/tenant)
  clearAll: protectedProcedure.mutation(async ({ ctx }) => {
    const tenantId = ctx.user.tenantId;
    if (tenantId == null) return { success: true };

    const db = await requireDb();

    await db.delete(deliveries).where(and(
      eq(deliveries.userId, ctx.user.id),
      eq(deliveries.tenantId, tenantId),
    ));

    return { success: true };
  }),
});
