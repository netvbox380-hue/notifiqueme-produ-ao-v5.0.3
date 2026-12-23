import { and, asc, eq, inArray, isNull, lte, or, sql } from "drizzle-orm";
import { getDb } from "../db";
import { jobQueue, notifications, pushSubscriptions, deliveries, schedules, users, userGroups, groups, files } from "../../drizzle/schema";
import { sendPushToUsers } from "./push";
import { createScheduleAdminAlert, syncScheduleAdminAlert } from "./adminAlerts";
import { resolveRecipientIds, validateExplicitRecipientIds } from "./recipientScope";
import { assertUploadsConfirmed } from "./uploadLifecycle";

export type JobType = "dispatch_notification";

export type DispatchNotificationPayload = {
  notificationId: number;
  userIds?: number[];
  audience?: "users" | "admins";
};

function now() {
  return new Date();
}

function safeJsonParse<T>(s: string): T {
  return JSON.parse(s) as T;
}

/**
 * Mark a scheduled dispatch as failed only after its queue retry budget is
 * exhausted. A transient provider/database error must not publish a false
 * failure while the queue is still going to retry the same notification.
 */
type ScheduleFailureAlert = {
  scheduleId: number;
  creatorId: number;
  tenantId: number;
  scheduleTitle: string;
  status: "failed";
  message: string;
  targetCount: number;
  successCount: number;
  failureCount: number;
  notificationId: number;
  scheduledFor: Date | null;
  executedAt: Date;
};

/** Update durable schedule state inside the same transaction as terminalizing its queue job. */
async function markTerminalScheduleDispatchFailure(
  executor: any,
  payloadStr: string,
  message: string,
): Promise<ScheduleFailureAlert | null> {
  let payload: DispatchNotificationPayload;
  try {
    payload = safeJsonParse<DispatchNotificationPayload>(payloadStr);
  } catch {
    return null;
  }

  const notificationId = Number(payload?.notificationId);
  if (!Number.isSafeInteger(notificationId) || notificationId <= 0) return null;

  const [notification] = await executor
    .select({
      id: notifications.id,
      scheduleId: notifications.scheduleId,
      tenantId: notifications.tenantId,
      title: notifications.title,
    })
    .from(notifications)
    .where(eq(notifications.id, notificationId))
    .limit(1);

  if (!notification?.scheduleId) return null;

  const [schedule] = await executor
    .select({
      id: schedules.id,
      tenantId: schedules.tenantId,
      createdBy: schedules.createdBy,
      title: schedules.title,
      scheduledFor: schedules.scheduledFor,
      lastNotificationId: schedules.lastNotificationId,
      lastRunStatus: schedules.lastRunStatus,
      lastTargetCount: schedules.lastTargetCount,
      lastSuccessCount: schedules.lastSuccessCount,
      lastFailureCount: schedules.lastFailureCount,
    })
    .from(schedules)
    .where(and(
      eq(schedules.id, notification.scheduleId),
      eq(schedules.tenantId, notification.tenantId),
    ))
    .limit(1);

  if (
    !schedule ||
    Number(schedule.lastNotificationId) !== notificationId ||
    schedule.lastRunStatus !== "processing"
  ) return null;

  const failedAt = now();
  const updated = await executor
    .update(schedules)
    .set({
      lastRunAt: failedAt,
      lastRunStatus: "failed",
      lastRunMessage: String(message).slice(0, 5000),
    })
    .where(and(
      eq(schedules.id, schedule.id),
      eq(schedules.tenantId, notification.tenantId),
      eq(schedules.lastNotificationId, notificationId),
      eq(schedules.lastRunStatus, "processing"),
    ))
    .returning({ id: schedules.id });

  if (!updated[0]) return null;

  return {
    scheduleId: Number(schedule.id),
    creatorId: Number(schedule.createdBy),
    tenantId: Number(schedule.tenantId),
    scheduleTitle: String(schedule.title || notification.title || `Agendamento #${schedule.id}`),
    status: "failed",
    message: String(message).slice(0, 1000),
    targetCount: Number(schedule.lastTargetCount || 0),
    successCount: Number(schedule.lastSuccessCount || 0),
    failureCount: Number(schedule.lastFailureCount || 0),
    notificationId,
    scheduledFor: schedule.scheduledFor,
    executedAt: failedAt,
  };
}

/** Public integration-test seam; production calls the transactional helper above. */
export async function recordTerminalScheduleDispatchFailure(
  db: any,
  payloadStr: string,
  message: string,
) {
  const alert = await db.transaction((tx: any) =>
    markTerminalScheduleDispatchFailure(tx, payloadStr, message),
  );
  if (!alert) return false;
  await createScheduleAdminAlert({ db, ...alert });
  return true;
}

/**
 * A queued job can be claimed immediately. A processing job is recoverable only
 * after its lease expires. The same predicate is used by SELECT and the
 * conditional UPDATE so two workers cannot reclaim the same expired lease.
 */
function claimableJobPredicate(cutoff: Date) {
  return or(
    and(
      eq(jobQueue.status, "queued"),
      or(isNull(jobQueue.lockedAt), lte(jobQueue.lockedAt, cutoff)),
    ),
    and(
      eq(jobQueue.status, "processing"),
      or(isNull(jobQueue.lockedAt), lte(jobQueue.lockedAt, cutoff)),
    ),
  );
}

/**
 * Enqueue a job. If dedupeKey is provided, it will be used to avoid duplicates.
 */
export async function enqueueJob(params: {
  type: JobType;
  payload: unknown;
  runAt?: Date;
  dedupeKey?: string;
  /** Existing transaction executor, used when enqueue must commit atomically with domain state. */
  executor?: any;
}) {
  const executor = params.executor ?? await getDb();
  const payloadStr = JSON.stringify(params.payload ?? {});

  try {
    await executor.insert(jobQueue).values({
      type: params.type,
      payload: payloadStr,
      runAt: params.runAt ?? now(),
      dedupeKey: params.dedupeKey,
    });
  } catch (e: any) {
    // Preserve the existing idempotent behavior for a previously enqueued key.
    if (!params.executor && String(e?.message || "").toLowerCase().includes("duplicate")) return;
    throw e;
  }
}

/**
 * Claims and processes jobs.
 * - Uses a simple lock (lockedAt) to avoid concurrent workers sending duplicates.
 */
export async function processJobs(opts?: { limit?: number; dedupeKey?: string }) {
  const db = await getDb();
  const limit = opts?.limit ?? 50;
  const targetDedupeKey = opts?.dedupeKey;
  const lockTtlMs = 5 * 60 * 1000;
  const maxAttempts = 5;

  let processed = 0;

  for (let i = 0; i < limit; i++) {
    const claimedAt = now();
    const cutoff = new Date(claimedAt.getTime() - lockTtlMs);

    // A worker may have terminated after claiming a job. Expire exhausted
    // leases explicitly instead of leaving them permanently in "processing".
    const exhausted = await db.transaction(async (tx: any) => {
      const rows = await tx
        .update(jobQueue)
        .set({
          status: "failed",
          lockedAt: null,
          lastError: "Worker interrompido; limite de tentativas de recuperação atingido",
          updatedAt: claimedAt,
        })
        .where(
          and(
            eq(jobQueue.status, "processing"),
            or(isNull(jobQueue.lockedAt), lte(jobQueue.lockedAt, cutoff)),
            sql`${jobQueue.attempts} >= ${maxAttempts}`,
          ),
        )
        .returning({ type: jobQueue.type, payload: jobQueue.payload });

      const alerts: ScheduleFailureAlert[] = [];
      for (const row of rows) {
        if (row.type !== "dispatch_notification") continue;
        const alert = await markTerminalScheduleDispatchFailure(
          tx,
          row.payload,
          "Worker interrompido; limite de tentativas de recuperação atingido. A mensagem pode já estar disponível na caixa de entrada e o push pode ter sido aceito antes da interrupção.",
        );
        if (alert) alerts.push(alert);
      }
      return alerts;
    });

    for (const alert of exhausted) {
      try {
        await createScheduleAdminAlert({ db, ...alert });
      } catch (error) {
        console.error("[QUEUE] não foi possível criar alerta de falha terminal do agendamento", error);
      }
    }

    const eligible = claimableJobPredicate(cutoff);
    const next = await db
      .select()
      .from(jobQueue)
      .where(
        and(
          lte(jobQueue.runAt, claimedAt),
          eligible,
          sql`${jobQueue.attempts} < ${maxAttempts}`,
          ...(targetDedupeKey ? [eq(jobQueue.dedupeKey, targetDedupeKey)] : []),
        ),
      )
      .orderBy(asc(jobQueue.runAt), asc(jobQueue.id))
      .limit(1);

    const job = next[0];
    if (!job) break;

    // Atomic lease acquisition: a competing worker must still see the exact
    // eligible state selected above. Every claim consumes one bounded attempt.
    const locked = await db
      .update(jobQueue)
      .set({
        status: "processing",
        lockedAt: claimedAt,
        attempts: sql`${jobQueue.attempts} + 1`,
        updatedAt: claimedAt,
      })
      .where(
        and(
          eq(jobQueue.id, job.id),
          lte(jobQueue.runAt, claimedAt),
          claimableJobPredicate(cutoff),
          sql`${jobQueue.attempts} < ${maxAttempts}`,
        ),
      )
      .returning({ id: jobQueue.id, attempts: jobQueue.attempts });

    const claim = locked[0];
    if (!claim) continue;

    const claimAttempts = Number(claim.attempts);
    try {
      await handleJob(job.type as JobType, job.payload);

      // Fencing by the lease timestamp prevents an expired worker from
      // overwriting the state of a newer worker that reclaimed this job.
      const completed = await db
        .update(jobQueue)
        .set({
          status: "done",
          lastError: null,
          lockedAt: null,
          updatedAt: now(),
        })
        .where(
          and(
            eq(jobQueue.id, job.id),
            eq(jobQueue.status, "processing"),
            eq(jobQueue.lockedAt, claimedAt),
          ),
        )
        .returning({ id: jobQueue.id });

      if (completed[0]) processed++;
    } catch (err: any) {
      const msg = String(err?.stack || err?.message || err);
      const backoffMs = Math.min(
        30_000 * Math.pow(2, claimAttempts - 1),
        10 * 60_000,
      );
      const nextRunAt = new Date(Date.now() + backoffMs);
      const terminal = claimAttempts >= maxAttempts;

      const terminalAlert = await db.transaction(async (tx: any) => {
        const updated = await tx
          .update(jobQueue)
          .set({
            status: terminal ? "failed" : "queued",
            lastError: msg.slice(0, 5000),
            lockedAt: null,
            runAt: terminal ? job.runAt : nextRunAt,
            updatedAt: now(),
          })
          .where(
            and(
              eq(jobQueue.id, job.id),
              eq(jobQueue.status, "processing"),
              eq(jobQueue.lockedAt, claimedAt),
            ),
          )
          .returning({ id: jobQueue.id });

        // Queue terminal state and schedule failure commit or roll back together.
        if (terminal && updated[0] && job.type === "dispatch_notification") {
          const safeAlertMsg = String(err?.message || "Falha ao processar envio agendado")
            .replace(/\s+/g, " ")
            .trim()
            .slice(0, 300);
          return markTerminalScheduleDispatchFailure(tx, job.payload, safeAlertMsg);
        }
        return null;
      });

      if (terminalAlert) {
        try {
          await createScheduleAdminAlert({ db, ...terminalAlert });
        } catch (failureError) {
          console.error("[QUEUE] não foi possível criar alerta de falha terminal do agendamento", failureError);
        }
      }

      // keep going
    }
  }

  return { processed };
}

async function handleJob(type: JobType, payloadStr: string) {
  const db = await getDb();

  if (type === "dispatch_notification") {
    const payload = safeJsonParse<DispatchNotificationPayload>(payloadStr);

    const notif = await db
      .select()
      .from(notifications)
      .where(eq(notifications.id, payload.notificationId))
      .limit(1);

    const n = notif[0];
    if (!n) return;

    // If the durable schedule state already records this exact notification
    // as complete, a queue retry after a crash must not send it again.
    if (n.scheduleId) {
      const [scheduleState] = await db
        .select({
          lastNotificationId: schedules.lastNotificationId,
          lastRunStatus: schedules.lastRunStatus,
        })
        .from(schedules)
        .where(and(
          eq(schedules.id, n.scheduleId),
          eq(schedules.tenantId, n.tenantId),
        ))
        .limit(1);
      if (
        Number(scheduleState?.lastNotificationId) === Number(n.id) &&
        ["sent", "partial", "failed"].includes(String(scheduleState?.lastRunStatus))
      ) return;
    }

    // Revalidate every stored attachment at dispatch time, not only when the
    // notification was created. This closes the queue-delay/state-change gap.
    const linkedFiles = await db
      .select({ fileKey: files.fileKey })
      .from(files)
      .where(eq(files.relatedNotificationId, Number(n.id)));
    const attachmentKeys = linkedFiles.map((file: { fileKey: string }) => String(file.fileKey));
    if (typeof n.imageUrl === "string" && n.imageUrl.startsWith("uploads/")) {
      attachmentKeys.push(n.imageUrl);
    }
    await assertUploadsConfirmed(db, attachmentKeys);

    // Resolve e REVALIDA destinatários no worker. O payload nunca é tratado como autoridade.
    const creatorRows = await db
      .select({ id: users.id, role: users.role, tenantId: users.tenantId })
      .from(users)
      .where(eq(users.id, Number(n.createdBy)))
      .limit(1);

    const creator = creatorRows[0];
    if (!creator) return;
    const creatorRole = String(creator.role || "");
    if (
      creatorRole !== "owner" &&
      (creatorRole !== "admin" || Number(creator.tenantId) !== Number(n.tenantId))
    ) {
      return;
    }

    const actor = { id: Number(n.createdBy), role: creatorRole, tenantId: creator.tenantId ?? null };
    const audience = payload.audience === "admins" && actor.role === "owner" ? "admins" : "users";
    const snapshotUserIds = (payload.userIds ?? [])
      .map((id) => Number(id))
      .filter((id) => Number.isInteger(id) && id > 0);

    let userIds = snapshotUserIds.length
      ? await validateExplicitRecipientIds({
          db,
          actor,
          tenantId: Number(n.tenantId),
          userIds: snapshotUserIds,
          audience,
        })
      : await resolveRecipientIds({
          db,
          actor,
          tenantId: Number(n.tenantId),
          targetType: n.targetType as "all" | "users" | "groups",
          targetIds: ((n.targetIds || []) as unknown as number[]),
          audience,
          strictExplicit: false,
        });

    userIds = Array.from(new Set(userIds));
    const BATCH_SIZE = 500;
    // Create deliveries idempotently in chunks to avoid N+1 database round-trips.
    if (userIds.length) {
      const deliveredAt = now();
      await db.transaction(async (tx) => {
        for (let i = 0; i < userIds.length; i += BATCH_SIZE) {
          const chunk = userIds.slice(i, i + BATCH_SIZE);
          await tx
            .insert(deliveries)
            .values(
              chunk.map((uid) => ({
                tenantId: n.tenantId,
                notificationId: n.id,
                userId: uid,
                status: "delivered" as const,
                deliveredAt,
                isRead: false,
              })),
            )
            .onConflictDoNothing({
              target: [deliveries.tenantId, deliveries.notificationId, deliveries.userId],
            });
        }
      });
    }

    const dispatchedAt = now();
    // Any thrown error is retried by the durable queue. The schedule is marked
    // failed only when that retry budget is exhausted, not on the first error.
    const pushResult = await sendPushToUsers({
      tenantId: n.tenantId,
      userIds,
      title: n.title,
      content: n.content,
      notificationId: n.id,
    });

    const pushSentUserIds = Array.from(new Set(pushResult?.sentUserIds ?? []));
    const pushFailedUserIds = Array.from(new Set(pushResult?.failedUserIds ?? []));
    const pushSkippedUserIds = Array.from(new Set(pushResult?.skippedUserIds ?? []));

    if (userIds.length) {
      await db
        .update(deliveries)
        .set({ status: "delivered", deliveredAt: dispatchedAt, errorMessage: null })
        .where(
          and(
            eq(deliveries.tenantId, n.tenantId),
            eq(deliveries.notificationId, n.id),
            inArray(deliveries.userId, userIds)
          )
        );
    }

    const applyGroupedErrorUpdates = async (targetUserIds: number[], fallbackMessage: string) => {
      if (!targetUserIds.length) return;
      const byMessage = new Map<string, number[]>();
      for (const userId of targetUserIds) {
        const message = String(pushResult?.errorsByUserId?.[userId] || fallbackMessage).slice(0, 5000);
        const list = byMessage.get(message);
        if (list) list.push(userId);
        else byMessage.set(message, [userId]);
      }
      for (const [message, groupedIds] of byMessage) {
        for (let i = 0; i < groupedIds.length; i += BATCH_SIZE) {
          const chunk = groupedIds.slice(i, i + BATCH_SIZE);
          await db
            .update(deliveries)
            .set({
              status: "delivered",
              deliveredAt: dispatchedAt,
              errorMessage: message,
            })
            .where(
              and(
                eq(deliveries.tenantId, n.tenantId),
                eq(deliveries.notificationId, n.id),
                inArray(deliveries.userId, chunk)
              )
            );
        }
      }
    };

    await applyGroupedErrorUpdates(
      pushFailedUserIds,
      "Falha ao enviar push; entregue na caixa de entrada",
    );
    await applyGroupedErrorUpdates(
      pushSkippedUserIds,
      "Usuário sem push ativo; entregue na caixa de entrada",
    );

    if (n.scheduleId) {
      const successCount = userIds.length;
      const failureCount = 0;
      const skippedCount = pushSkippedUserIds.length;
      const pushFailedCount = pushFailedUserIds.length;
      const pushSentCount = pushSentUserIds.length;
      const messageParts: string[] = [];
      if (!pushResult?.pushConfigured) messageParts.push("Entrega garantida na caixa de entrada; push desativado porque o VAPID não está configurado");
      else {
        if (pushSentCount > 0) messageParts.push(`${pushSentCount} push enviado(s)`);
        if (skippedCount > 0) messageParts.push(`${skippedCount} usuário(s) sem push ativo; entregue(s) na caixa de entrada`);
        if (pushFailedCount > 0) messageParts.push(`${pushFailedCount} push com falha; mensagem preservada na caixa de entrada`);
      }

      const finalStatus = pushFailedCount > 0 ? "partial" : "sent";
      const finalMessage = messageParts.length ? messageParts.join(" • ") : "Entregue na caixa de entrada";

      const scheduleUpdated = await db
        .update(schedules)
        .set({
          lastRunAt: dispatchedAt,
          lastRunStatus: finalStatus,
          lastRunMessage: finalMessage,
          lastNotificationId: n.id,
          lastTargetCount: userIds.length,
          lastSuccessCount: successCount,
          lastFailureCount: failureCount,
        })
        .where(and(
          eq(schedules.id, n.scheduleId),
          eq(schedules.tenantId, n.tenantId),
          eq(schedules.lastNotificationId, n.id),
          eq(schedules.lastRunStatus, "processing"),
        ))
        .returning({ id: schedules.id });

      // A retry after a completed dispatch must not create another admin alert.
      if (scheduleUpdated[0]) {
        await syncScheduleAdminAlert({
          db,
          scheduleId: Number(n.scheduleId),
          creatorId: Number(n.createdBy),
          tenantId: Number(n.tenantId),
          scheduleTitle: String(n.title || `Agendamento #${n.scheduleId}`),
          status: finalStatus,
          message: finalMessage,
          targetCount: userIds.length,
          successCount,
          failureCount,
          notificationId: Number(n.id),
          executedAt: dispatchedAt,
        });
      }
    }

    return;
  }

  throw new Error(`Unknown job type: ${type}`);
}
