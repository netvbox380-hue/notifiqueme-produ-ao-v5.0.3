import { randomUUID } from "node:crypto";
import { and, eq, isNull, sql } from "drizzle-orm";
import { authSessions, nativeRefreshTokens, nativeInstallations, nativeFcmTokens, users, tenants } from "../../drizzle/schema";
import { getDb } from "../db";
import type { RefreshTransaction } from "./nativeRefresh";
import { encryptFcmToken, fcmTokenHash, validFcmToken } from "./nativeFcmVault";

/**
 * Internal storage foundation. The caller must first authenticate a native
 * access token and authorize the current account/device/tenant. No transport
 * is enabled here. The session is the sole ownership source.
 */
export async function registerNativeInstallation(sessionId: string, userId: number,
  authorize: (tx: RefreshTransaction, boundHash: string | null) => Promise<boolean> = async () => true) {
  const db = await getDb();
  return db.transaction(async tx => {
    const [session] = await tx.select({ id: authSessions.id })
      .from(authSessions)
      .where(and(eq(authSessions.id, sessionId), eq(authSessions.userId, userId),
        isNull(authSessions.revokedAt), sql`${authSessions.expiresAt} > clock_timestamp()`))
      .for("update");
    if (!session) return null;
    // Web sessions have no native refresh credential and cannot register.
    const [native] = await tx.select({ hash: nativeRefreshTokens.tokenHash, deviceHash: nativeRefreshTokens.deviceHash })
      .from(nativeRefreshTokens).where(eq(nativeRefreshTokens.sessionId, sessionId)).limit(1);
    if (!native || !(await authorize(tx, native.deviceHash))) return null;
    const [active] = await tx.select({ id: authSessions.id }).from(authSessions)
      .where(and(eq(authSessions.id, sessionId), sql`${authSessions.expiresAt} > clock_timestamp()`));
    if (!active) return null;
    const [existing] = await tx.select().from(nativeInstallations)
      .where(eq(nativeInstallations.sessionId, sessionId));
    if (existing) return existing.revokedAt ? null : existing;
    const [created] = await tx.insert(nativeInstallations)
      .values({ id: randomUUID(), sessionId }).returning();
    return created;
  });
}

/** Update only the existing authenticated installation. A token already
 * assigned to another installation cannot be taken over by merely knowing it.
 * Account switching must revoke the previous registration and rotate the
 * provider token on the client. No external network operation occurs here.
 */
export async function bindNativeFcmToken(sessionId: string, userId: number, token: unknown, key: Buffer,
  authorize: (tx: RefreshTransaction, boundHash: string | null) => Promise<boolean>) {
  if (!validFcmToken(token) || key.length !== 32) return "invalid" as const;
  const db = await getDb();
  const hash = fcmTokenHash(token);
  return db.transaction(async tx => {
    const [session] = await tx.select({ id: authSessions.id }).from(authSessions)
      .where(and(eq(authSessions.id, sessionId), eq(authSessions.userId, userId),
        isNull(authSessions.revokedAt), sql`${authSessions.expiresAt} > clock_timestamp()`)).for("update");
    if (!session) return "denied" as const;
    const [credential] = await tx.select({ deviceHash: nativeRefreshTokens.deviceHash })
      .from(nativeRefreshTokens).where(and(eq(nativeRefreshTokens.sessionId, sessionId),
        isNull(nativeRefreshTokens.consumedAt))).limit(1);
    if (!credential || !(await authorize(tx, credential.deviceHash))) return "denied" as const;
    const [installation] = await tx.select({ id: nativeInstallations.id }).from(nativeInstallations)
      .where(and(eq(nativeInstallations.sessionId, sessionId), isNull(nativeInstallations.revokedAt)));
    if (!installation) return "denied" as const;
    const [account] = await tx.select({ tenantId: users.tenantId }).from(users)
      .where(eq(users.id, userId)).for("share");
    if (!account?.tenantId) return "denied" as const;
    const [tenant] = await tx.select({ id: tenants.id }).from(tenants)
      .where(and(eq(tenants.id, account.tenantId), eq(tenants.status, "active"),
        sql`coalesce(${tenants.subscriptionExpiresAt} > (clock_timestamp() AT TIME ZONE 'UTC'), true)`)).for("share");
    if (!tenant) return "denied" as const;
    const [previous] = await tx.select({ tenantId: nativeFcmTokens.tenantId })
      .from(nativeFcmTokens).where(eq(nativeFcmTokens.installationId, installation.id));
    // A new session/installation is required after a tenant transfer.
    // Legacy rows are deliberately not reassigned, even to the current tenant.
    if (previous && previous.tenantId !== account.tenantId) return "denied" as const;
    // Serialize claims for the same fingerprint across sessions without locking
    // another account's parent session or allowing cross-account reassignment.
    await tx.execute(sql`SELECT pg_advisory_xact_lock(hashtextextended(${"native-fcm:" + hash}, 0))`);
    const [active] = await tx.select({ id: authSessions.id }).from(authSessions)
      .where(and(eq(authSessions.id, sessionId), sql`${authSessions.expiresAt} > clock_timestamp()`));
    if (!active) return "denied" as const;
    const [claimed] = await tx.select({ installationId: nativeFcmTokens.installationId })
      .from(nativeFcmTokens).where(eq(nativeFcmTokens.tokenHash, hash));
    if (claimed && claimed.installationId !== installation.id) return "conflict" as const;
    const encryptedToken = encryptFcmToken(token, installation.id, key);
    await tx.insert(nativeFcmTokens).values({ installationId: installation.id, tokenHash: hash, encryptedToken, tenantId: account.tenantId })
      .onConflictDoUpdate({ target: nativeFcmTokens.installationId,
        set: { tokenHash: hash, encryptedToken, updatedAt: sql`clock_timestamp()` } });
    return "bound" as const;
  });
}

/** Revocation never reactivates a registration; a fresh session is required. */
export async function revokeNativeInstallationInTransaction(sessionId: string, tx: RefreshTransaction) {
  const [installation] = await tx.select({ id: nativeInstallations.id }).from(nativeInstallations)
    .where(eq(nativeInstallations.sessionId, sessionId)).for("update");
  if (!installation) return false;
  await tx.delete(nativeFcmTokens).where(eq(nativeFcmTokens.installationId, installation.id));
  await tx.update(nativeInstallations).set({ revokedAt: sql`coalesce(${nativeInstallations.revokedAt}, clock_timestamp())` })
    .where(eq(nativeInstallations.id, installation.id));
  return true;
}

export async function revokeNativeInstallation(sessionId: string, userId: number) {
  const db = await getDb();
  return db.transaction(async tx => {
    const [session] = await tx.select({ id: authSessions.id }).from(authSessions)
      .where(and(eq(authSessions.id, sessionId), eq(authSessions.userId, userId))).for("update");
    if (!session) return false;
    await revokeNativeInstallationInTransaction(sessionId, tx);
    return true;
  });
}
