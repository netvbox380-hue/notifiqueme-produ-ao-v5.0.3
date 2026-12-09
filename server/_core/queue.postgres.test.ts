import { randomUUID } from "node:crypto";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { and, eq, inArray } from "drizzle-orm";
import { jobQueue } from "../../drizzle/schema";
import { getDb } from "../db";
import { enqueueJob, processJobs } from "./queue";

const pgDescribe = process.env.NOTIFIQUEME_TEST_PG_URL ? describe : describe.skip;

pgDescribe("Notification queue lease recovery on PostgreSQL", () => {
  const ids: number[] = [];

  beforeAll(async () => {
    if (
      process.env.NODE_ENV !== "test" ||
      process.env.DATABASE_URL !== process.env.NOTIFIQUEME_TEST_PG_URL
    ) {
      throw new Error("Isolated PostgreSQL test database required");
    }
  });

  afterAll(async () => {
    if (!ids.length) return;
    const db = await getDb();
    await db.delete(jobQueue).where(inArray(jobQueue.id, ids));
  });

  async function insertJob(params: {
    status: "queued" | "processing";
    lockedAt: Date | null;
    attempts?: number;
  }) {
    const db = await getDb();
    const old = new Date(Date.now() - 10 * 60_000);
    const [row] = await db
      .insert(jobQueue)
      .values({
        type: `test_unknown_${randomUUID()}`,
        status: params.status,
        payload: "{}",
        runAt: old,
        lockedAt: params.lockedAt,
        attempts: params.attempts ?? 0,
      })
      .returning({ id: jobQueue.id });
    ids.push(row.id);
    return row.id;
  }

  it("commits queue insertion with its caller transaction and rolls it back on failure", async () => {
    const db = await getDb();
    const rolledBackKey = `ci-atomic-rollback:${randomUUID()}`;
    const committedKey = `ci-atomic-commit:${randomUUID()}`;

    await expect(db.transaction(async (tx: any) => {
      await enqueueJob({
        type: "dispatch_notification",
        payload: { notificationId: 987654, userIds: [] },
        dedupeKey: rolledBackKey,
        executor: tx,
      });
      throw new Error("force transaction rollback");
    })).rejects.toThrow("force transaction rollback");

    const rolledBack = await db.select({ id: jobQueue.id })
      .from(jobQueue)
      .where(eq(jobQueue.dedupeKey, rolledBackKey));
    expect(rolledBack).toHaveLength(0);

    await db.transaction(async (tx: any) => {
      await enqueueJob({
        type: "dispatch_notification",
        payload: { notificationId: 987655, userIds: [] },
        dedupeKey: committedKey,
        executor: tx,
      });
    });

    const [committed] = await db.select({ id: jobQueue.id })
      .from(jobQueue)
      .where(eq(jobQueue.dedupeKey, committedKey));
    expect(committed?.id).toBeTruthy();
    ids.push(committed.id);
  }, 30000);

  it("reclaims one expired processing lease exactly once across concurrent workers", async () => {
    const db = await getDb();
    const expiredAt = new Date(Date.now() - 10 * 60_000);
    const id = await insertJob({
      status: "processing",
      lockedAt: expiredAt,
      attempts: 0,
    });

    await Promise.all([
      processJobs({ limit: 1 }),
      processJobs({ limit: 1 }),
    ]);

    const [row] = await db
      .select()
      .from(jobQueue)
      .where(eq(jobQueue.id, id));

    // The synthetic job intentionally fails in the handler. Its failed claim
    // is returned to the queue with one consumed attempt and a future retry.
    expect(row.status).toBe("queued");
    expect(row.attempts).toBe(1);
    expect(row.lockedAt).toBeNull();
    expect(row.runAt.getTime()).toBeGreaterThan(Date.now());
    expect(row.lastError).toContain("Unknown job type");
  }, 30000);

  it("marks an expired lease failed after the bounded attempt budget", async () => {
    const db = await getDb();
    const id = await insertJob({
      status: "processing",
      lockedAt: new Date(Date.now() - 10 * 60_000),
      attempts: 5,
    });

    await processJobs({ limit: 1 });

    const [row] = await db
      .select()
      .from(jobQueue)
      .where(eq(jobQueue.id, id));

    expect(row.status).toBe("failed");
    expect(row.attempts).toBe(5);
    expect(row.lockedAt).toBeNull();
    expect(row.lastError).toContain("limite de tentativas");
  }, 30000);

  it("does not steal a processing job whose lease is still valid", async () => {
    const db = await getDb();
    const id = await insertJob({
      status: "processing",
      lockedAt: new Date(),
      attempts: 1,
    });

    await processJobs({ limit: 1 });

    const [row] = await db
      .select()
      .from(jobQueue)
      .where(and(eq(jobQueue.id, id), eq(jobQueue.status, "processing")));

    expect(row).toBeDefined();
    expect(row.attempts).toBe(1);
  }, 30000);
});
