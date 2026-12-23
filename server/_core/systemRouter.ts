import { timingSafeEqual } from "node:crypto";
import { z } from "zod";
import { notifyOwner } from "./notification";
import { ownerProcedure, publicProcedure, router } from "./trpc";
import { getDb } from "../db";
import {
  schedules,
  notifications,
  deliveries,
  users,
  userGroups,
  groups,
  diagnosticCaptures,
  authSessions,
  rateLimits,
  jobQueue,
} from "../../drizzle/schema";
import { and, eq, inArray, isNull, lt, lte, ne, or, sql } from "drizzle-orm";
import { TRPCError } from "@trpc/server";
import { checkAndConsumeCredits } from "./credits";
import { jsonbParam } from "./jsonb";
import { getTenantStatusInfo } from "./tenantAccess";
import { ENV } from "./env";
import { enqueueJob, processJobs } from "./queue";
import { claimScheduleExecution } from "./scheduleClaims";
import { createScheduleAdminAlert } from "./adminAlerts";
import { resolveRecipientIds } from "./recipientScope";
import { deleteUnreferencedNotificationFiles, lockConfirmedUploadReferences } from "./uploadLifecycle";

/**
 * systemRouter
 * health + readiness + execução automática de recorrência (com push)
 */

/**
 * 🔒 Protege endpoints de CRON (runSchedules / cleanupOldMessages).
 *
 * Regras:
 * - Se CRON_SECRET está configurada: exige o header x-cron-secret correto (sempre, prod ou dev).
 * - Se CRON_SECRET NÃO está configurada:
 *   - Em produção: RECUSA a chamada (fail-closed). Evita que esses endpoints fiquem
 *     publicamente abertos por esquecimento de configuração no host de deploy.
 *   - Em desenvolvimento: permite (para não travar `npm run run:schedules` local).
 */
function assertCronSecretOrThrow(ctx: any) {
  const expected = (ENV.cronSecret || "").trim();

  if (!expected) {
    if (ENV.isProduction) {
      throw new TRPCError({
        code: "UNAUTHORIZED",
        message:
          "CRON_SECRET não configurado. Defina a variável de ambiente CRON_SECRET para habilitar este endpoint em produção.",
      });
    }
    return; // dev sem secret: permite
  }

  const got = String(ctx.req.headers["x-cron-secret"] ?? "").trim();
  const gotBuf = Buffer.from(got, "utf8");
  const expectedBuf = Buffer.from(expected, "utf8");
  if (!got || gotBuf.length !== expectedBuf.length || !timingSafeEqual(gotBuf, expectedBuf)) {
    throw new TRPCError({ code: "UNAUTHORIZED", message: "CRON secret inválido" });
  }
}

function addRecurrence(base: Date, recurrence: "none" | "hourly" | "daily" | "weekly" | "monthly" | "yearly") {
  const next = new Date(base);
  if (recurrence === "hourly") next.setHours(next.getHours() + 1);
  if (recurrence === "daily") next.setDate(next.getDate() + 1);
  if (recurrence === "weekly") next.setDate(next.getDate() + 7);
  if (recurrence === "monthly") next.setMonth(next.getMonth() + 1);
  if (recurrence === "yearly") next.setFullYear(next.getFullYear() + 1);
  return next;
}

function coerceDate(value: unknown, fallback = new Date()) {
  if (value instanceof Date && !Number.isNaN(value.getTime())) return value;
  if (typeof value === "string" || typeof value === "number") {
    const parsed = new Date(value);
    if (!Number.isNaN(parsed.getTime())) return parsed;
  }
  return fallback;
}

async function resolveScheduleRecipientIds(db: any, schedule: any) {
  const creatorRows = await db
    .select({ id: users.id, role: users.role, tenantId: users.tenantId })
    .from(users)
    .where(eq(users.id, Number(schedule.createdBy)))
    .limit(1);

  const creator = creatorRows[0];
  if (!creator) return [];
  const creatorRole = String(creator.role || "");
  if (
    creatorRole !== "owner" &&
    (creatorRole !== "admin" || Number(creator.tenantId) !== Number(schedule.tenantId))
  ) {
    return [];
  }

  return resolveRecipientIds({
    db,
    actor: { id: Number(schedule.createdBy), role: creatorRole, tenantId: creator.tenantId ?? null },
    tenantId: Number(schedule.tenantId),
    targetType: schedule.targetType as "all" | "users" | "groups",
    targetIds: ((schedule.targetIds ?? []) as number[]),
    audience: "users",
    strictExplicit: false,
  });
}

// Push de schedules agora é processado via fila (job_queue).
// (o envio fica centralizado em server/_core/push.ts)

async function executeSchedules(limit: number) {
  const db = await getDb();
  if (!db) return { executed: 0, processedJobs: 0 };

  const now = new Date();

  // ✅ usa nextRunAt (fallback pra scheduledFor)
  const dueAt = sql`COALESCE(${schedules.nextRunAt}, ${schedules.scheduledFor})`;
  // Evita enviar Date JS como parâmetro em expressão SQL crua com postgres-js.
  // Para colunas timestamp do Drizzle usamos Date; para este filtro usamos NOW() do banco.
  const dueNow = sql`${dueAt} <= NOW()`;
  const staleProcessingCutoff = new Date(Date.now() - 10 * 60 * 1000);

  const due = await db
    .select()
    .from(schedules)
    .where(
      and(
        eq(schedules.isActive, true),
        dueNow,
        or(
          isNull(schedules.lastRunStatus),
          ne(schedules.lastRunStatus, "processing"),
          isNull(schedules.lastRunAt),
          lte(schedules.lastRunAt, staleProcessingCutoff),
        ),
      ),
    )
    .orderBy(dueAt)
    .limit(limit);

  let executed = 0;

  for (const s of due as any[]) {
    const lastRunAt = coerceDate(s.lastRunAt, new Date(0));
    const isFreshProcessing = s.lastRunStatus === "processing" && lastRunAt.getTime() > staleProcessingCutoff.getTime();
    if (isFreshProcessing) continue;

    const claimed = await claimScheduleExecution(
      db,
      Number(s.id),
      staleProcessingCutoff,
      now,
    );

    if (!claimed[0]?.id) continue;

    let userIds: number[];
    try {
      userIds = await resolveScheduleRecipientIds(db, s);
    } catch (resolveErr: any) {
      const base = coerceDate(s.nextRunAt ?? s.scheduledFor, now);
      const safeErr = String(resolveErr?.message || "Falha ao resolver destinatários do agendamento")
        .replace(/\s+/g, " ")
        .trim()
        .slice(0, 300);
      const updateWhere = and(
        eq(schedules.id, s.id),
        eq(schedules.tenantId, s.tenantId),
        eq(schedules.lastRunStatus, "processing"),
        eq(schedules.lastRunAt, now),
      );
      const updated = await db
        .update(schedules)
        .set({
          ...(s.recurrence === "none" ? { isActive: false, nextRunAt: null } : { nextRunAt: addRecurrence(base, s.recurrence) as any }),
          lastExecutedAt: now as any,
          lastRunAt: now as any,
          lastRunStatus: "failed",
          lastRunMessage: safeErr,
          lastTargetCount: 0,
          lastSuccessCount: 0,
          lastFailureCount: 0,
        })
        .where(updateWhere)
        .returning({ id: schedules.id });
      if (updated[0]) {
        await createScheduleAdminAlert({
          db,
          scheduleId: Number(s.id),
          creatorId: Number(s.createdBy),
          tenantId: Number(s.tenantId),
          scheduleTitle: String(s.title || `Agendamento #${s.id}`),
          status: "failed",
          message: safeErr,
          targetCount: 0,
          successCount: 0,
          failureCount: 0,
          notificationId: Number(s.lastNotificationId || 0) || null,
          scheduledFor: s.scheduledFor ?? s.nextRunAt ?? null,
          executedAt: now,
        });
      }
      continue;
    }

    // Mesmo sem destinatários, avança a recorrência para não travar em loop infinito
    if (!userIds.length) {
      const base = coerceDate(s.nextRunAt ?? s.scheduledFor, now);
      const updateWhere = and(
        eq(schedules.id, s.id),
        eq(schedules.tenantId, s.tenantId),
        eq(schedules.lastRunStatus, "processing"),
        eq(schedules.lastRunAt, now),
      );
      const updated = await db
        .update(schedules)
        .set({
          ...(s.recurrence === "none" ? { isActive: false, nextRunAt: null } : { nextRunAt: addRecurrence(base, s.recurrence) as any }),
          lastExecutedAt: now as any,
          lastRunAt: now as any,
          lastRunStatus: "failed",
          lastRunMessage: "Nenhum destinatário válido encontrado",
          lastTargetCount: 0,
          lastSuccessCount: 0,
          lastFailureCount: 0,
        })
        .where(updateWhere)
        .returning({ id: schedules.id });
      if (updated[0]) {
        await createScheduleAdminAlert({
          db,
          scheduleId: Number(s.id),
          creatorId: Number(s.createdBy),
          tenantId: Number(s.tenantId),
          scheduleTitle: String(s.title || `Agendamento #${s.id}`),
          status: "failed",
          message: "Nenhum destinatário válido encontrado",
          targetCount: 0,
          successCount: 0,
          failureCount: 0,
          notificationId: Number(s.lastNotificationId || 0) || null,
          scheduledFor: s.scheduledFor ?? s.nextRunAt ?? null,
          executedAt: now,
        });
      }
      continue;
    }

    const base = coerceDate(s.nextRunAt ?? s.scheduledFor, now);
    const runKey = base.toISOString();
    const dedupeKey = `schedule:${s.id}:run:${runKey}`;

    let notificationId: number | undefined;
    try {
      const tenantInfo = await getTenantStatusInfo(Number(s.tenantId));
      if (tenantInfo.effectiveStatus === "expired") {
        throw new Error("Plano expirado. Renove a assinatura para reativar os agendamentos.");
      }
      if (tenantInfo.effectiveStatus === "suspended") {
        throw new Error("Tenant suspenso. Regularize o plano para reativar os agendamentos.");
      }

      notificationId = await db.transaction(async tx => {
        // A stable key also lets recovery adopt a job created by the previous
        // non-atomic implementation instead of creating/charging a second message.
        const existingJobs = await tx
          .select({ payload: jobQueue.payload })
          .from(jobQueue)
          .where(eq(jobQueue.dedupeKey, dedupeKey))
          .limit(1);

        let id: number | undefined;
        if (existingJobs[0]) {
          let existingPayload: any;
          try {
            existingPayload = JSON.parse(existingJobs[0].payload);
          } catch {
            throw new Error("Payload da fila existente para este agendamento é inválido");
          }
          const existingId = Number(existingPayload?.notificationId);
          if (!Number.isSafeInteger(existingId) || existingId <= 0) {
            throw new Error("A fila existente não contém uma notificação válida");
          }
          const [existingNotification] = await tx
            .select({ id: notifications.id })
            .from(notifications)
            .where(and(
              eq(notifications.id, existingId),
              eq(notifications.scheduleId, s.id),
              eq(notifications.tenantId, s.tenantId),
            ))
            .limit(1);
          if (!existingNotification) {
            throw new Error("A fila existente aponta para uma notificação ausente ou incompatível");
          }
          id = existingNotification.id;
        } else if (s.lastRunStatus === "processing" && s.lastRunAt) {
          // Recover a notification inserted before a crash by the former
          // multi-transaction flow, even if its queue row was never created.
          const [orphanedNotification] = await tx
            .select({ id: notifications.id })
            .from(notifications)
            .where(and(
              eq(notifications.scheduleId, s.id),
              eq(notifications.tenantId, s.tenantId),
              eq(notifications.isScheduled, true),
              sql`${notifications.createdAt} >= ${s.lastRunAt}`,
            ))
            .orderBy(sql`${notifications.createdAt} DESC`, sql`${notifications.id} DESC`)
            .limit(1);
          if (orphanedNotification) id = orphanedNotification.id;
        }

        if (!id) {
          await lockConfirmedUploadReferences(tx, s.imageUrl ? [String(s.imageUrl)] : []);
          await checkAndConsumeCredits({ tenantId: Number(s.tenantId), cost: userIds.length, executor: tx as any });
          const inserted = await tx
            .insert(notifications)
            .values({
              tenantId: s.tenantId,
              title: s.title,
              content: s.content,
              priority: s.priority,
              createdBy: s.createdBy,
              targetType: s.targetType,
              targetIds: jsonbParam(s.targetType === "all" ? [] : (Array.isArray(s.targetIds) ? s.targetIds : [])),
              imageUrl: s.imageUrl,
              feedbackSegment: s.feedbackSegment || "generic",
              feedbackOptions: jsonbParam(Array.isArray(s.feedbackOptions) ? s.feedbackOptions : []),
              scheduleId: s.id,
              isScheduled: true,
              createdAt: now as any,
              isActive: true,
            } as any)
            .returning({ id: notifications.id });
          id = inserted[0]?.id;
          if (!id) throw new Error("Não foi possível criar a notificação agendada");
        }

        // Notification, dispatch job and schedule advancement commit together.
        // A process crash can therefore leave either all three persisted or none.
        if (!existingJobs[0]) {
          await enqueueJob({
            type: "dispatch_notification",
            payload: { notificationId: id, userIds },
            runAt: now,
            dedupeKey,
            executor: tx,
          });
        }

        const scheduleProgress: Record<string, unknown> = {
          lastRunAt: now as any,
          lastRunStatus: "processing",
          lastRunMessage: "Mensagem programada em processamento",
          lastNotificationId: id,
          lastTargetCount: userIds.length,
          lastSuccessCount: 0,
          lastFailureCount: 0,
          lastExecutedAt: now as any,
        };
        if (s.recurrence === "none") {
          scheduleProgress.isActive = false;
          scheduleProgress.nextRunAt = null;
        } else {
          scheduleProgress.nextRunAt = addRecurrence(base, s.recurrence) as any;
        }
        await tx
          .update(schedules)
          .set(scheduleProgress as any)
          .where(eq(schedules.id, s.id));

        return id;
      });
    } catch (err: any) {
      const failMessage = String(err?.message || err || "Falha ao consumir créditos do agendamento").slice(0, 500);

      // A connection can fail while COMMIT is being acknowledged even though
      // PostgreSQL committed the notification, queue job and schedule update.
      // Reconcile by the stable run key before recording a terminal schedule
      // failure; otherwise a valid queued dispatch could be suppressed.
      let reconciliationUncertain = false;
      try {
        const [existingJob] = await db
          .select({ payload: jobQueue.payload })
          .from(jobQueue)
          .where(eq(jobQueue.dedupeKey, dedupeKey))
          .limit(1);
        if (existingJob) {
          let payload: any;
          try {
            payload = JSON.parse(existingJob.payload);
          } catch {
            throw new Error("Payload da fila persistida para este agendamento é inválido");
          }
          const existingId = Number(payload?.notificationId);
          if (!Number.isSafeInteger(existingId) || existingId <= 0) {
            throw new Error("A fila persistida não contém uma notificação válida");
          }
          const [existingNotification] = await db
            .select({ id: notifications.id })
            .from(notifications)
            .where(and(
              eq(notifications.id, existingId),
              eq(notifications.scheduleId, s.id),
              eq(notifications.tenantId, s.tenantId),
            ))
            .limit(1);
          if (!existingNotification) {
            throw new Error("A fila persistida aponta para uma notificação ausente ou incompatível");
          }
          notificationId = existingNotification.id;
          executed++;
          continue;
        }
      } catch (reconciliationError) {
        reconciliationUncertain = true;
        console.error("[SCHEDULE] não foi possível reconciliar o resultado da transação", {
          scheduleId: s.id,
          dedupeKey,
          error: reconciliationError,
        });
      }

      // When commit outcome cannot be established, keep the processing marker.
      // The next cron pass will retry after the lease expires and reuse dedupeKey.
      if (reconciliationUncertain) continue;

      const updateWhere = and(
        eq(schedules.id, s.id),
        eq(schedules.tenantId, s.tenantId),
        eq(schedules.lastRunStatus, "processing"),
        eq(schedules.lastRunAt, now),
      );
      const updated = await db
        .update(schedules)
        .set({
          ...(s.recurrence === "none" ? { isActive: false, nextRunAt: null } : { nextRunAt: addRecurrence(base, s.recurrence) as any }),
          lastExecutedAt: now as any,
          lastRunAt: now as any,
          lastRunStatus: "failed",
          lastRunMessage: failMessage,
          lastTargetCount: userIds.length,
          lastSuccessCount: 0,
          lastFailureCount: userIds.length,
        })
        .where(updateWhere)
        .returning({ id: schedules.id });

      if (updated[0]) {
        await createScheduleAdminAlert({
          db,
          scheduleId: Number(s.id),
          creatorId: Number(s.createdBy),
          tenantId: Number(s.tenantId),
          scheduleTitle: String(s.title || `Agendamento #${s.id}`),
          status: "failed",
          message: failMessage,
          targetCount: userIds.length,
          successCount: 0,
          failureCount: userIds.length,
          notificationId: Number(s.lastNotificationId || 0) || null,
          scheduledFor: s.scheduledFor ?? s.nextRunAt ?? null,
          executedAt: now,
        });
      }
      continue;
    }

    if (!notificationId) continue;

    executed++;
  }

  const { processed } = await processJobs({ limit: 100 });
  return { executed, processedJobs: processed };
}

export const systemRouter = router({
  health: publicProcedure.query(() => ({
    ok: true,
    time: Date.now(),
  })),

  ready: publicProcedure.query(async () => {
    const db = await getDb();
    if (!db) return { ok: false };
    return { ok: true };
  }),

  notifyOwner: ownerProcedure
    .input(
      z.object({
        title: z.string(),
        content: z.string(),
      })
    )
    .mutation(async ({ input }) => {
      const delivered = await notifyOwner(input);
      return { success: delivered };
    }),

  /**
   * 🔥 endpoint chamado por CRON (Render)
   */
  runSchedules: publicProcedure
    .input(z.object({ limit: z.number().min(1).max(200).default(50) }).optional())
    .mutation(async ({ ctx, input }) => {
      // 🔒 fail-closed em produção (ver assertCronSecretOrThrow)
      assertCronSecretOrThrow(ctx);

      const r = await executeSchedules(input?.limit ?? 50);
      return { success: true, executed: r.executed, processedJobs: r.processedJobs };
    }),

  /**
   * Limpeza automática (CRON): remove notifications/deliveries antigos
   * - Protegido por CRON_SECRET
   * - Em lotes para não travar o banco
   */
  cleanupOldMessages: publicProcedure
    .input(
      z
        .object({
          retentionDays: z.number().min(1).max(3650).default(30),
          batchSize: z.number().min(100).max(5000).default(2000),
          maxBatches: z.number().min(1).max(10).default(5),
        })
        .optional()
    )
    .mutation(async ({ ctx, input }) => {
      // 🔒 fail-closed em produção (ver assertCronSecretOrThrow)
      assertCronSecretOrThrow(ctx);

      const db = await getDb();
      if (!db) return { success: false, deletedNotifications: 0, deletedDeliveries: 0, done: true };

      const retentionDays = input?.retentionDays ?? 30;
      const batchSize = input?.batchSize ?? 2000;
      const maxBatches = input?.maxBatches ?? 5;

      const cutoff = new Date(Date.now() - retentionDays * 24 * 60 * 60 * 1000);

      let deletedSessions = 0;
      const failures: string[] = [];
      try {
        for (let i = 0; i < maxBatches; i++) {
          const expired = await db.select({ id: authSessions.id }).from(authSessions)
            .where(lte(authSessions.expiresAt, sql`now()`)).orderBy(authSessions.expiresAt, authSessions.id).limit(batchSize);
          if (!expired.length) break;
          const removed = await db.delete(authSessions).where(and(inArray(authSessions.id, expired.map(row => row.id)), lte(authSessions.expiresAt, sql`now()`))).returning({ id: authSessions.id });
          deletedSessions += removed.length;
          if (expired.length < batchSize) break;
        }
      } catch { failures.push("sessions"); }

      let deletedRateLimits = 0;
      try {
        for (let i = 0; i < maxBatches; i++) {
          const expired = await db.select({ key: rateLimits.key }).from(rateLimits)
            .where(lte(rateLimits.resetAt, sql`statement_timestamp() AT TIME ZONE 'UTC'`)).orderBy(rateLimits.resetAt, rateLimits.key).limit(batchSize);
          if (!expired.length) break;
          const removed = await db.delete(rateLimits)
            .where(and(inArray(rateLimits.key, expired.map(row => row.key)), lte(rateLimits.resetAt, sql`statement_timestamp() AT TIME ZONE 'UTC'`)))
            .returning({ key: rateLimits.key });
          deletedRateLimits += removed.length;
          if (expired.length < batchSize) break;
        }
      } catch { failures.push("rate_limits"); }

      let deletedNotifications = 0;
      let deletedDeliveries = 0;
      let batches = 0;
      let done = false;

      try {
      while (batches < maxBatches) {
        batches++;
        const idsRows = await db
          .select({ id: notifications.id })
          .from(notifications)
          .where(lt(notifications.createdAt, cutoff))
          .orderBy(sql`${notifications.id} ASC`)
          .limit(batchSize);

        const ids = (idsRows as any[]).map((r) => Number(r.id)).filter((n: number) => Number.isFinite(n));
        if (!ids.length) {
          done = true;
          break;
        }

        const removed = await db.transaction(async tx => {
          const deliveryRows = await tx.delete(deliveries).where(inArray(deliveries.notificationId, ids)).returning({ id: deliveries.id });
          const notificationRows = await tx.delete(notifications).where(inArray(notifications.id, ids)).returning({ id: notifications.id });
          return { deliveries: deliveryRows.length, notifications: notificationRows.length };
        });
        deletedDeliveries += removed.deliveries;
        deletedNotifications += removed.notifications;
        await deleteUnreferencedNotificationFiles(db, ids).catch(() => undefined);
      }

      } catch { failures.push("notifications"); }
      let deletedDiagnosticCaptures = 0;
      try {
        const expiredCaptures = await db.delete(diagnosticCaptures)
          .where(lte(diagnosticCaptures.expiresAt, new Date())).returning({ id: diagnosticCaptures.id });
        deletedDiagnosticCaptures = expiredCaptures.length;
      } catch { failures.push("diagnostics"); }

      return {
        success: failures.length === 0,
        failures,
        deletedSessions,
        deletedRateLimits,
        deletedNotifications,
        deletedDeliveries,
        deletedDiagnosticCaptures,
        batches,
        done,
      };
    }),
});