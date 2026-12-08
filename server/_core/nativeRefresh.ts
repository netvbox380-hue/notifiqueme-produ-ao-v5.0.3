import { randomBytes, randomUUID, createHash } from "node:crypto";
import { and, eq, sql } from "drizzle-orm";
import { authSessions, nativeRefreshTokens } from "../../drizzle/schema";
import { revokeNativeInstallationInTransaction } from "./nativeInstallations";
import { getDb } from "../db";

export const NATIVE_SESSION_MS = 30 * 24 * 60 * 60 * 1000;
export const NATIVE_ACCESS_SECONDS = 15 * 60;
export function newRefreshToken() { return randomBytes(32).toString("base64url"); }
export function refreshHash(token: string) { return createHash("sha256").update(token).digest("hex"); }
export function validRefreshToken(token: unknown): token is string {
  return typeof token === "string" && /^[A-Za-z0-9_-]{43}$/.test(token) && Buffer.from(token, "base64url").toString("base64url") === token;
}

/** Internal only: caller must authenticate and authorize the user first. */
export async function createNativeRefreshSession(userId: number) {
  const db = await getDb();
  return db.transaction(tx => createNativeRefreshSessionInTransaction(userId, tx));
}

export async function createNativeRefreshSessionInTransaction(userId: number, tx: RefreshTransaction, deviceHash: string | null = null) {
    const refreshToken = newRefreshToken();
    const [session] = await tx.insert(authSessions).values({
      id: randomUUID(), userId, expiresAt: new Date(Date.now() + NATIVE_SESSION_MS),
    }).returning();
    await tx.insert(nativeRefreshTokens).values({
      sessionId: session.id, tokenHash: refreshHash(refreshToken), deviceHash,
    });
    return { session, refreshToken };
}

export type RefreshTransaction = Parameters<Parameters<Awaited<ReturnType<typeof getDb>>["transaction"]>[0]>[0];

/** Authorization must use the supplied transaction, not acquire another pooled connection.
 * The caller must lock any mutable authorization records it relies on.
 * Replay revocation must commit, even when current authorization is denied.
 */
export async function rotateNativeRefreshToken(
  token: unknown,
  authorize: (userId: number, tx: RefreshTransaction, deviceHash: string | null) => Promise<boolean>,
) {
  if (!validRefreshToken(token)) return null;
  const hash = refreshHash(token);
  const db = await getDb();
  return db.transaction(async tx => {
    const [candidate] = await tx.select({ sessionId: nativeRefreshTokens.sessionId })
      .from(nativeRefreshTokens).where(eq(nativeRefreshTokens.tokenHash, hash)).limit(1);
    if (!candidate) return null;
    const [session] = await tx.select().from(authSessions)
      .where(eq(authSessions.id, candidate.sessionId)).for("update");
    if (!session || session.revokedAt) return null;
    const [credential] = await tx.select().from(nativeRefreshTokens).where(and(
      eq(nativeRefreshTokens.tokenHash, hash), eq(nativeRefreshTokens.sessionId, session.id),
    )).limit(1);
    if (!credential) return null;
    if (credential.consumedAt) {
      await tx.update(authSessions).set({ revokedAt: sql`clock_timestamp()` })
        .where(eq(authSessions.id, session.id));
      // Refresh-token replay revokes the session; release its FCM claim atomically too.
      await revokeNativeInstallationInTransaction(session.id, tx);
      return null;
    }
    // Check wall-clock expiry after lock acquisition, and again after authorization.
    const active = async () => {
      const [row] = await tx.select({ active: sql<boolean>`${authSessions.expiresAt} > clock_timestamp()` })
        .from(authSessions).where(eq(authSessions.id, session.id));
      return row?.active === true;
    };
    if (!(await active()) || !(await authorize(session.userId, tx, credential.deviceHash)) || !(await active())) return null;
    const refreshToken = newRefreshToken();
    await tx.update(nativeRefreshTokens).set({ consumedAt: sql`clock_timestamp()` })
      .where(eq(nativeRefreshTokens.tokenHash, hash));
    await tx.insert(nativeRefreshTokens).values({ sessionId: session.id, tokenHash: refreshHash(refreshToken), deviceHash: credential.deviceHash });
    return { session, refreshToken, deviceHash: credential.deviceHash };
  });
}

/** Possession of a refresh credential permits revocation only, never access. */
export async function revokeNativeRefreshSession(token: unknown) {
  if (!validRefreshToken(token)) return false;
  const db = await getDb();
  return db.transaction(async tx => {
    const [credential] = await tx.select({ sessionId: nativeRefreshTokens.sessionId })
      .from(nativeRefreshTokens).where(eq(nativeRefreshTokens.tokenHash, refreshHash(token))).limit(1);
    if (!credential) return false;
    const [session] = await tx.select().from(authSessions)
      .where(eq(authSessions.id, credential.sessionId)).for("update");
    if (!session) return false;
    if (!session.revokedAt) await tx.update(authSessions).set({ revokedAt: sql`clock_timestamp()` })
      .where(eq(authSessions.id, session.id));
    // Release the provider-token claim in the same transaction as logout.
    // Otherwise the next login gets a new installation but the unchanged FCM
    // token remains owned by the old installation and cannot be rebound.
    await revokeNativeInstallationInTransaction(session.id, tx);
    return true;
  });
}
