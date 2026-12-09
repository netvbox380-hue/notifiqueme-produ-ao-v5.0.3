import { and, eq, isNull, lte, ne, or, sql } from "drizzle-orm";
import { schedules } from "../../drizzle/schema";

/**
 * Atomically acquires a due schedule execution.
 *
 * The freshness check must live in the UPDATE predicate, not only in the
 * preceding SELECT: multiple cron workers can read the same due row before
 * either one writes its processing marker.
 */
export async function claimScheduleExecution(
  db: any,
  scheduleId: number,
  staleProcessingCutoff: Date,
  claimedAt: Date,
) {
  return db
    .update(schedules)
    .set({
      lastRunStatus: "processing",
      lastRunAt: claimedAt,
      lastRunMessage: null,
    })
    .where(
      and(
        eq(schedules.id, scheduleId),
        eq(schedules.isActive, true),
        sql`COALESCE(${schedules.nextRunAt}, ${schedules.scheduledFor}) <= NOW()`,
        or(
          isNull(schedules.lastRunStatus),
          ne(schedules.lastRunStatus, "processing"),
          isNull(schedules.lastRunAt),
          lte(schedules.lastRunAt, staleProcessingCutoff),
        ),
      ),
    )
    .returning({ id: schedules.id });
}
