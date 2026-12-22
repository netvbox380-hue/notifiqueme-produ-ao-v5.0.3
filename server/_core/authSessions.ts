import { randomUUID } from "node:crypto";
import { and, eq, gt, inArray, isNull, sql } from "drizzle-orm";
import { authSessions, nativeDeviceChallenges, nativeRefreshTokens, pushSubscriptions, users } from "../../drizzle/schema";
import { revokeNativeInstallationInTransaction } from "./nativeInstallations";
import { getDb } from "../db";
import {
  evictNativeRefreshRecoveryBySessionInTransaction,
  evictNativeRefreshRecoveryByUserInTransaction,
  type RefreshTransaction,
} from "./nativeRefresh";

const validUserId = (id: number) => Number.isInteger(id) && id > 0 && id <= 2147483647;
const validSessionId = (id: string) => typeof id === "string" &&
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(id);

export type PasswordSessionAdmission = {
  expectedOpenId: string;
  expectedPasswordHash: string;
  beforeCreate?: (tx: RefreshTransaction) => Promise<void>;
};

export class SessionCredentialMismatchError extends Error {
  readonly code = "SESSION_CREDENTIAL_MISMATCH";
  constructor() {
    super("Session credentials changed during authentication");
    this.name = "SessionCredentialMismatchError";
  }
}

/** Internal storage only. Callers must establish identity before issuing a session. */
export async function createAuthSession(userId: number, expiresAt: Date, admission?: PasswordSessionAdmission) {
  if (!validUserId(userId) || !(expiresAt instanceof Date) ||
      !Number.isFinite(expiresAt.getTime()) || expiresAt.getTime() <= Date.now()) {
    throw new Error("Invalid session parameters");
  }
  const db = await getDb();
  if (admission) {
    if (!admission.expectedOpenId || !admission.expectedPasswordHash) throw new Error("Invalid password session admission");
    return db.transaction(async tx => {
      const [current] = await tx.select({ id: users.id, openId: users.openId, passwordHash: users.passwordHash })
        .from(users).where(eq(users.id, userId)).for("update");
      if (!current || current.openId !== admission.expectedOpenId ||
          current.passwordHash !== admission.expectedPasswordHash) throw new SessionCredentialMismatchError();
      await admission.beforeCreate?.(tx);
      const [session] = await tx.insert(authSessions)
        .values({ id: randomUUID(), userId, expiresAt })
        .returning();
      if (!session) throw new Error("Session creation failed");
      return session;
    });
  }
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

/** Extend an active, unrevoked session for rolling/sliding expiry. */
export async function extendAuthSession(id: string, userId: number, expiresAt: Date) {
  if (!validSessionId(id) || !validUserId(userId) || !(expiresAt instanceof Date) ||
      !Number.isFinite(expiresAt.getTime()) || expiresAt.getTime() <= Date.now()) {
    return null;
  }
  const db = await getDb();
  const [session] = await db.update(authSessions)
    .set({ expiresAt })
    .where(and(
      eq(authSessions.id, id), eq(authSessions.userId, userId),
      isNull(authSessions.revokedAt), gt(authSessions.expiresAt, sql`now()`),
    ))
    .returning();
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
    await evictNativeRefreshRecoveryBySessionInTransaction(id, tx);
    return !session.revokedAt;
  });
}

/**
 * Atomically update credentials and revoke every session. Lock sessions and
 * pending native challenges before the user row to match native auth's
 * session/challenge -> user lock order. Re-read after the update so a login
 * that held the user lock first cannot leave a newly inserted session alive.
 */
export async function resetPasswordAndRevokeSessionsInTransaction(
  tx: RefreshTransaction,
  userId: number,
  updateUser: (tx: RefreshTransaction) => Promise<void>,
) {
  if (!validUserId(userId)) throw new Error("Invalid user id");

  await tx.select({ id: authSessions.id }).from(authSessions)
    .where(eq(authSessions.userId, userId)).orderBy(authSessions.id).for("update");
  await tx.select({ id: nativeDeviceChallenges.id }).from(nativeDeviceChallenges)
    .where(and(eq(nativeDeviceChallenges.userId, userId), isNull(nativeDeviceChallenges.consumedAt)))
    .orderBy(nativeDeviceChallenges.id).for("update");

  await updateUser(tx);

  const sessions = await tx.select({ id: authSessions.id }).from(authSessions)
    .where(eq(authSessions.userId, userId)).orderBy(authSessions.id).for("update");
  await tx.update(authSessions).set({
    revokedAt: sql`coalesce(${authSessions.revokedAt}, clock_timestamp())`,
  }).where(eq(authSessions.userId, userId));
  for (const session of sessions) {
    await revokeNativeInstallationInTransaction(session.id, tx);
    await evictNativeRefreshRecoveryBySessionInTransaction(session.id, tx);
  }
  await evictNativeRefreshRecoveryByUserInTransaction(userId, tx);
  await tx.delete(pushSubscriptions).where(eq(pushSubscriptions.userId, userId));

  await tx.update(nativeDeviceChallenges).set({
    consumedAt: sql`coalesce(${nativeDeviceChallenges.consumedAt}, clock_timestamp())`,
  }).where(and(eq(nativeDeviceChallenges.userId, userId), isNull(nativeDeviceChallenges.consumedAt)));
}

/** Revoke every auth session, native installation, FCM token, challenge and web push subscription for a user. */
export async function revokeAllUserSessionsInTransaction(
  tx: RefreshTransaction,
  userId: number,
) {
  if (!validUserId(userId)) return;
  const sessions = await tx.select({ id: authSessions.id }).from(authSessions)
    .where(eq(authSessions.userId, userId)).orderBy(authSessions.id).for("update");
  await tx.update(authSessions).set({
    revokedAt: sql`coalesce(${authSessions.revokedAt}, clock_timestamp())`,
  }).where(eq(authSessions.userId, userId));
  for (const session of sessions) {
    await revokeNativeInstallationInTransaction(session.id, tx);
    await evictNativeRefreshRecoveryBySessionInTransaction(session.id, tx);
  }
  await evictNativeRefreshRecoveryByUserInTransaction(userId, tx);
  await tx.delete(pushSubscriptions).where(eq(pushSubscriptions.userId, userId));
  await tx.update(nativeDeviceChallenges).set({
    consumedAt: sql`coalesce(${nativeDeviceChallenges.consumedAt}, clock_timestamp())`,
  }).where(and(eq(nativeDeviceChallenges.userId, userId), isNull(nativeDeviceChallenges.consumedAt)));
}

/** Revoke native sessions/installations/FCM tokens bound to specific revoked trusted device token hashes. */
export async function revokeSessionsByDeviceHashesInTransaction(
  tx: RefreshTransaction,
  userId: number,
  deviceHashes: string[],
) {
  if (!validUserId(userId) || !deviceHashes.length) return;
  const rows = await tx.select({ sessionId: nativeRefreshTokens.sessionId })
    .from(nativeRefreshTokens)
    .innerJoin(authSessions, eq(authSessions.id, nativeRefreshTokens.sessionId))
    .where(and(
      eq(authSessions.userId, userId),
      inArray(nativeRefreshTokens.deviceHash, deviceHashes),
    ));
  const sessionIds = Array.from(new Set(rows.map((r) => r.sessionId)));
  if (!sessionIds.length) return;
  await tx.update(authSessions).set({
    revokedAt: sql`coalesce(${authSessions.revokedAt}, clock_timestamp())`,
  }).where(and(eq(authSessions.userId, userId), inArray(authSessions.id, sessionIds)));
  for (const sid of sessionIds) {
    await revokeNativeInstallationInTransaction(sid, tx);
    await evictNativeRefreshRecoveryBySessionInTransaction(sid, tx);
  }
}
