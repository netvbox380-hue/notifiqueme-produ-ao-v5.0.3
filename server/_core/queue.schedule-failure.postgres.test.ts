import { randomUUID } from "node:crypto";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { and, eq, inArray, sql } from "drizzle-orm";
import { deliveries, notifications, schedules, tenants, users } from "../../drizzle/schema";
import { getDb } from "../db";
import { recordTerminalScheduleDispatchFailure } from "./queue";

const pgDescribe = process.env.NOTIFIQUEME_TEST_PG_URL ? describe : describe.skip;

pgDescribe("Terminal scheduled dispatch failure on PostgreSQL", () => {
  let tenantId = 0;
  let adminId = 0;
  const scheduleIds: number[] = [];

  beforeAll(async () => {
    if (
      process.env.NODE_ENV !== "test" ||
      process.env.DATABASE_URL !== process.env.NOTIFIQUEME_TEST_PG_URL
    ) {
      throw new Error("Isolated PostgreSQL test database required");
    }
    const db = await getDb();
    const [tenant] = await db.insert(tenants).values({
      name: "CI terminal schedule failure",
      slug: randomUUID(),
    }).returning({ id: tenants.id });
    tenantId = tenant.id;

    const [admin] = await db.insert(users).values({
      openId: randomUUID(),
      tenantId,
      role: "admin",
    }).returning({ id: users.id });
    adminId = admin.id;
  }, 30000);

  afterAll(async () => {
    const db = await getDb();
    if (scheduleIds.length) {
      const relatedNotifications = await db
        .select({ id: notifications.id })
        .from(notifications)
        .where(inArray(notifications.scheduleId, scheduleIds));
      const notificationIds = relatedNotifications.map((row) => row.id);
      if (notificationIds.length) {
        await db.delete(deliveries).where(inArray(deliveries.notificationId, notificationIds));
        await db.delete(notifications).where(inArray(notifications.id, notificationIds));
      }
      await db.delete(schedules).where(inArray(schedules.id, scheduleIds));
    }
    if (adminId) await db.delete(users).where(eq(users.id, adminId));
    if (tenantId) await db.delete(tenants).where(eq(tenants.id, tenantId));
  }, 30000);

  async function createProcessingSchedule() {
    const db = await getDb();
    const scheduledFor = new Date(Date.now() - 60_000);
    const [schedule] = await db.insert(schedules).values({
      tenantId,
      title: "CI terminal dispatch",
      content: "Synthetic scheduled notification",
      createdBy: adminId,
      targetType: "users",
      targetIds: [adminId],
      scheduledFor,
      nextRunAt: null,
      recurrence: "none",
      isActive: false,
      lastRunAt: new Date(),
      lastRunStatus: "processing",
      lastRunMessage: "Mensagem programada em processamento",
      lastTargetCount: 1,
      lastSuccessCount: 0,
      lastFailureCount: 0,
    }).returning({ id: schedules.id });
    scheduleIds.push(schedule.id);

    const [notification] = await db.insert(notifications).values({
      tenantId,
      title: "Mensagem agendada de teste",
      content: "Conteúdo sintético",
      createdBy: adminId,
      targetType: "users",
      targetIds: [adminId],
      isScheduled: true,
      scheduleId: schedule.id,
      isActive: true,
    }).returning({ id: notifications.id });

    await db.update(schedules)
      .set({ lastNotificationId: notification.id })
      .where(eq(schedules.id, schedule.id));

    return { scheduleId: schedule.id, notificationId: notification.id };
  }

  it("marks a run failed only once after terminal queue failure", async () => {
    const db = await getDb();
    const { scheduleId, notificationId } = await createProcessingSchedule();
    const payload = JSON.stringify({ notificationId, userIds: [adminId] });

    const first = await recordTerminalScheduleDispatchFailure(
      db,
      payload,
      "Falha após esgotar as tentativas",
    );
    const second = await recordTerminalScheduleDispatchFailure(
      db,
      payload,
      "Falha repetida",
    );

    expect(first).toBe(true);
    expect(second).toBe(false);

    const [schedule] = await db.select().from(schedules)
      .where(eq(schedules.id, scheduleId));
    expect(schedule.lastRunStatus).toBe("failed");
    expect(schedule.lastRunMessage).toContain("Falha após esgotar");

    const alerts = await db.select({ count: sql<number>`count(*)::int` })
      .from(notifications)
      .where(and(
        eq(notifications.scheduleId, scheduleId),
        eq(notifications.title, "Falha no agendamento: CI terminal dispatch"),
      ));
    expect(Number(alerts[0]?.count ?? 0)).toBe(1);
  }, 30000);

  it("does not let a terminal stale job overwrite a completed run", async () => {
    const db = await getDb();
    const { scheduleId, notificationId } = await createProcessingSchedule();
    await db.update(schedules)
      .set({ lastRunStatus: "sent", lastRunMessage: "Entrega concluída" })
      .where(eq(schedules.id, scheduleId));

    const updated = await recordTerminalScheduleDispatchFailure(
      db,
      JSON.stringify({ notificationId }),
      "Falha antiga",
    );

    expect(updated).toBe(false);
    const [schedule] = await db.select().from(schedules)
      .where(eq(schedules.id, scheduleId));
    expect(schedule.lastRunStatus).toBe("sent");
    expect(schedule.lastRunMessage).toBe("Entrega concluída");
  }, 30000);
});
