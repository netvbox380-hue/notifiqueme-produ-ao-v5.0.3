import { randomUUID } from "node:crypto";
import { and, eq, gt, isNull, sql } from "drizzle-orm";
import { authSessions } from "../../drizzle/schema";
import { revokeNativeInstallationInTransaction } from "./nativeInstallations";
import { getDb } from "../db";

const validUserId = (id: number) => Number.isInteger(id) && id > 0 && id <= 2147483647;
const validSessionId = (id: string) => typeof id === "string" &&
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(id);

/** Internal storage only. Callers must establish identity before issuing a session. */
export async function createAuthSession(userId: number, expiresAt: Date) {
  if (!validUserId(userId) || !(expiresAt instanceof Date) ||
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
  if (!validSessionId(id) || !validUserId(userId)) return null;
  const db = await getDb();
  const [session] = await db.select().from(authSessions).where(and(
    eq(authSessions.id, id), eq(authSessions.userId, userId),
    isNull(authSessions.revokedAt), gt(authSessions.expiresAt, sql`now()`),
  )).limit(1);
  return session ?? null;
}

/** Idempotent, scoped revocation; concurrent calls cannot overwrite the first timestamp. */
export async function revokeAuthSession(id: string, userId: number) {
  if (!validSessionId(id) || !validUserId(userId)) return false;
  const db = await getDb();
  return db.transaction(async tx => {
    const [session] = await tx.select({ id: authSessions.id, revokedAt: authSessions.revokedAt })
      .from(authSessions).where(and(eq(authSessions.id, id), eq(authSessions.userId, userId))).for("update");
    if (!session) return false;
    if (!session.revokedAt) {
      await tx.update(authSessions).set({ revokedAt: sql`now()` })
        .where(and(eq(authSessions.id, id), eq(authSessions.userId, userId), isNull(authSessions.revokedAt)));
    }
    // Keep every revocation path consistent, including administrative/session-wide revocation.
    await revokeNativeInstallationInTransaction(id, tx);
    return !session.revokedAt;
  });
}
