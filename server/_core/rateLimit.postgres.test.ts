import { randomUUID } from "node:crypto";
import { afterAll, describe, expect, it } from "vitest";
import { TRPCError } from "@trpc/server";
import { eq } from "drizzle-orm";
import { getDb } from "../db";
import { rateLimits } from "../../drizzle/schema";
import { assertRateLimit } from "./rateLimit";

const enabled = Boolean(process.env.NOTIFIQUEME_TEST_PG_URL);
const pgDescribe = enabled ? describe : describe.skip;
const createdKeys: string[] = [];

const request = (ip = "198.51.100.42", forwardedFor?: string) => ({
  ip,
  headers: forwardedFor ? { "x-forwarded-for": forwardedFor } : {},
  socket: { remoteAddress: ip },
});

afterAll(async () => {
  if (!enabled || createdKeys.length === 0) return;
  const db = await getDb();
  await db.delete(rateLimits).where(
    // Unique test keys only; no production or shared rate-limit rows are touched.
    (await import("drizzle-orm")).inArray(rateLimits.key, createdKeys),
  );
});

pgDescribe("PostgreSQL-backed rate limiting", () => {
  it("enforces exactly 10 admissions across 100 concurrent requests", async () => {
    const key = `ci.concurrent.${randomUUID()}`;
    createdKeys.push(`${key}:${key.startsWith("ci.forwarded.") ? "203.0.113.9" : "198.51.100.42"}`);

    const results = await Promise.all(
      Array.from({ length: 100 }, async () => {
        try {
          await assertRateLimit({
            req: request(),
            key,
            limit: 10,
            windowMs: 60_000,
          });
          return "allowed";
        } catch (error) {
          if (error instanceof TRPCError && error.code === "TOO_MANY_REQUESTS") {
            return "limited";
          }
          throw error;
        }
      }),
    );

    expect(results.filter((value) => value === "allowed")).toHaveLength(10);
    expect(results.filter((value) => value === "limited")).toHaveLength(90);

    const db = await getDb();
    const [row] = await db
      .select({ count: rateLimits.count })
      .from(rateLimits)
      .where(eq(rateLimits.key, `${key}:198.51.100.42`))
      .limit(1);
    expect(row?.count).toBe(100);
  });

  it("does not trust a caller-supplied X-Forwarded-For to split the bucket", async () => {
    const key = `ci.forwarded.${randomUUID()}`;
    createdKeys.push(`${key}:${key.startsWith("ci.forwarded.") ? "203.0.113.9" : "198.51.100.42"}`);

    await assertRateLimit({
      req: request("203.0.113.9", "192.0.2.1"),
      key,
      limit: 2,
      windowMs: 60_000,
    });
    await assertRateLimit({
      req: request("203.0.113.9", "198.51.100.200"),
      key,
      limit: 2,
      windowMs: 60_000,
    });
    await expect(
      assertRateLimit({
        req: request("203.0.113.9", "203.0.113.250"),
        key,
        limit: 2,
        windowMs: 60_000,
      }),
    ).rejects.toMatchObject({ code: "TOO_MANY_REQUESTS" });
  });

  it("resets an expired bucket atomically without carrying the old count", async () => {
    const key = `ci.expiry.${randomUUID()}`;
    createdKeys.push(`${key}:${key.startsWith("ci.forwarded.") ? "203.0.113.9" : "198.51.100.42"}`);
    await assertRateLimit({ req: request(), key, limit: 1, windowMs: 60_000 });

    const db = await getDb();
    await db
      .update(rateLimits)
      .set({ resetAt: new Date(Date.now() - 1_000) })
      .where(eq(rateLimits.key, `${key}:198.51.100.42`));

    await expect(
      assertRateLimit({ req: request(), key, limit: 1, windowMs: 60_000 }),
    ).resolves.toBeUndefined();
    await expect(
      assertRateLimit({ req: request(), key, limit: 1, windowMs: 60_000 }),
    ).rejects.toMatchObject({ code: "TOO_MANY_REQUESTS" });
  });
});
