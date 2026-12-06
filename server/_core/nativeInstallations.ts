import { randomUUID } from "node:crypto";
import { and, eq, isNull, sql } from "drizzle-orm";
import { authSessions, nativeRefreshTokens, nativeInstallations } from "../../drizzle/schema";
import { getDb } from "../db";
import type { RefreshTransaction } from "./nativeRefresh";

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

/** Revocation never reactivates a registration; a fresh session is required. */
export async function revokeNativeInstallation(sessionId: string, userId: number) {
  const db = await getDb();
  return db.transaction(async tx => {
    const [session] = await tx.select({ id: authSessions.id }).from(authSessions)
      .where(and(eq(authSessions.id, sessionId), eq(authSessions.userId, userId))).for("update");
    if (!session) return false;
    await tx.update(nativeInstallations).set({ revokedAt: sql`clock_timestamp()` })
      .where(and(eq(nativeInstallations.sessionId, sessionId), isNull(nativeInstallations.revokedAt)));
    return true;
  });
}
