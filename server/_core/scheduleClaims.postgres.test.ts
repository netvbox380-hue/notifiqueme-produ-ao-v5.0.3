import { randomUUID } from "node:crypto";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { eq, inArray } from "drizzle-orm";
import { schedules, tenants, users } from "../../drizzle/schema";
import { getDb } from "../db";
import { claimScheduleExecution } from "./scheduleClaims";

const pgDescribe = process.env.NOTIFIQUEME_TEST_PG_URL ? describe : describe.skip;

pgDescribe("Atomic schedule execution claims on PostgreSQL", () => {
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
      name: "CI schedule claim",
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
      await db.delete(schedules).where(inArray(schedules.id, scheduleIds));
    }
    if (adminId) await db.delete(users).where(eq(users.id, adminId));
    if (tenantId) await db.delete(tenants).where(eq(tenants.id, tenantId));
  }, 30000);

  async function insertDueSchedule(params: {
    lastRunStatus?: string | null;
    lastRunAt?: Date | null;
    isActive?: boolean;
  } = {}) {
    const db = await getDb();
    const past = new Date(Date.now() - 60 * 60_000);
    const [row] = await db.insert(schedules).values({
      tenantId,
      title: "CI atomic claim",
      content: "Synthetic schedule",
      createdBy: adminId,
      targetType: "all",
      targetIds: [],
      scheduledFor: past,
      nextRunAt: past,
      recurrence: "daily",
      isActive: params.isActive ?? true,
      lastRunStatus: params.lastRunStatus ?? null,
      lastRunAt: params.lastRunAt ?? null,
    }).returning({ id: schedules.id });
    scheduleIds.push(row.id);
    return row.id;
  }

  it("allows exactly one of two concurrent cron workers to claim a due schedule", async () => {
    const db = await getDb();
    const id = await insertDueSchedule();
    const claimedAt = new Date();
    const cutoff = new Date(claimedAt.getTime() - 10 * 60_000);

    const results = await Promise.all([
      claimScheduleExecution(db, id, cutoff, claimedAt),
      claimScheduleExecution(db, id, cutoff, claimedAt),
    ]);

    expect(results.filter((rows: any[]) => rows.length === 1)).toHaveLength(1);
    expect(results.reduce((count: number, rows: any[]) => count + rows.length, 0)).toBe(1);

    const [row] = await db.select().from(schedules).where(eq(schedules.id, id));
    expect(row.lastRunStatus).toBe("processing");
    expect(row.lastRunAt?.getTime()).toBe(claimedAt.getTime());
  }, 30000);

  it("does not steal a fresh processing lease", async () => {
    const db = await getDb();
    const freshAt = new Date();
    const id = await insertDueSchedule({
      lastRunStatus: "processing",
      lastRunAt: freshAt,
    });

    const claimed = await claimScheduleExecution(
      db,
      id,
      new Date(freshAt.getTime() - 10 * 60_000),
      new Date(freshAt.getTime() + 1_000),
    );

    expect(claimed).toHaveLength(0);
    const [row] = await db.select().from(schedules).where(eq(schedules.id, id));
    expect(row.lastRunAt?.getTime()).toBe(freshAt.getTime());
  }, 30000);

  it("recovers a stale processing schedule", async () => {
    const db = await getDb();
    const staleAt = new Date(Date.now() - 20 * 60_000);
    const id = await insertDueSchedule({
      lastRunStatus: "processing",
      lastRunAt: staleAt,
    });
    const claimedAt = new Date();

    const claimed = await claimScheduleExecution(
      db,
      id,
      new Date(Date.now() - 10 * 60_000),
      claimedAt,
    );

    expect(claimed).toHaveLength(1);
    const [row] = await db.select().from(schedules).where(eq(schedules.id, id));
    expect(row.lastRunStatus).toBe("processing");
    expect(row.lastRunAt?.getTime()).toBe(claimedAt.getTime());
  }, 30000);

  it("does not claim an inactive schedule", async () => {
    const db = await getDb();
    const id = await insertDueSchedule({ isActive: false });
    const claimed = await claimScheduleExecution(
      db,
      id,
      new Date(),
      new Date(),
    );
    expect(claimed).toHaveLength(0);
  }, 30000);
});
