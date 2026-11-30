import { randomUUID } from "node:crypto";
import { and, eq, gt, isNull, sql } from "drizzle-orm";
import { authSessions } from "../../drizzle/schema";
import { getDb } from "../db";

/** Internal storage only. Callers must establish identity before issuing a session. */
export async function createAuthSession(userId: number, expiresAt: Date) {
  if (!Number.isInteger(userId) || userId <= 0 ||
      !Number.isFinite(expiresAt.getTime()) || expiresAt.getTime() <= Date.now()) {
    throw new Error("Invalid session parameters");
  }
  const db = await getDb();
  const [session] = await db.insert(authSessions)
    .values({ id: randomUUID(), userId, expiresAt })
    .returning();
  if (!session) throw new Error("Session creation failed");
  return session;
}

/** A missing, expired, revoked or foreign session never authorizes a request. */
export async function findActiveAuthSession(id: string, userId: number) {
  const db = await getDb();
  const [session] = await db.select().from(authSessions).where(and(
    eq(authSessions.id, id), eq(authSessions.userId, userId),
    isNull(authSessions.revokedAt), gt(authSessions.expiresAt, sql`now()`),
  )).limit(1);
  return session ?? null;
}

/** Idempotent, scoped revocation; concurrent calls cannot overwrite the first timestamp. */
export async function revokeAuthSession(id: string, userId: number) {
  const db = await getDb();
  const rows = await db.update(authSessions)
    .set({ revokedAt: sql`now()` })
    .where(and(eq(authSessions.id, id), eq(authSessions.userId, userId),
      isNull(authSessions.revokedAt)))
    .returning({ id: authSessions.id });
  return rows.length === 1;
}
