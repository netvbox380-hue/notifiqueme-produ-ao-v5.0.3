import { randomUUID } from "node:crypto";
import { and, eq, isNull, sql } from "drizzle-orm";
import { nativeDeviceChallenges, users } from "../../drizzle/schema";
import { getDb } from "../db";
import type { RefreshTransaction } from "./nativeRefresh";

/** Native-only opaque, single-use challenge; no web JWT can be substituted. */
export async function createNativeDeviceChallenge(userId: number, expectedPasswordHash: string) {
  const db = await getDb();
  const id = randomUUID();
  await db.transaction(async tx => {
    const [user] = await tx.select({ passwordHash: users.passwordHash }).from(users)
      .where(eq(users.id, userId)).for("update");
    if (!user || user.passwordHash !== expectedPasswordHash) {
      throw Object.assign(new Error("Login changed during authentication"), { code: "UNAUTHORIZED" });
    }
    await tx.insert(nativeDeviceChallenges).values({ id, userId,
      expiresAt: sql`clock_timestamp() + interval '10 minutes'` });
  });
  return id;
}

export async function lockNativeDeviceChallenge(token: unknown, tx: RefreshTransaction) {
  if (typeof token !== "string" || !/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/.test(token)) return null;
  const [row] = await tx.select().from(nativeDeviceChallenges)
    .where(eq(nativeDeviceChallenges.id, token)).for("update");
  if (!row || row.consumedAt) return null;
  const [active] = await tx.select({ valid: sql<boolean>`${nativeDeviceChallenges.expiresAt} > clock_timestamp()` })
    .from(nativeDeviceChallenges).where(eq(nativeDeviceChallenges.id, row.id));
  return active?.valid ? row : null;
}

export async function consumeNativeDeviceChallenge(id: string, tx: RefreshTransaction) {
  const rows = await tx.update(nativeDeviceChallenges).set({ consumedAt: sql`clock_timestamp()` })
    .where(and(eq(nativeDeviceChallenges.id, id), isNull(nativeDeviceChallenges.consumedAt),
      sql`${nativeDeviceChallenges.expiresAt} > clock_timestamp()`)).returning({ id: nativeDeviceChallenges.id });
  return rows.length === 1;
}
