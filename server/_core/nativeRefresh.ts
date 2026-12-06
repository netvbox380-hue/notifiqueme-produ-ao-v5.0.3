import { randomBytes, randomUUID, createHash } from "node:crypto";
import { and, eq, gt, isNull, sql } from "drizzle-orm";
import { authSessions, nativeRefreshTokens } from "../../drizzle/schema";
import { getDb } from "../db";

export const NATIVE_SESSION_MS = 30 * 24 * 60 * 60 * 1000;
export const NATIVE_ACCESS_SECONDS = 15 * 60;
export function newRefreshToken() { return randomBytes(32).toString("base64url"); }
export function refreshHash(token: string) { return createHash("sha256").update(token).digest("hex"); }
export function validRefreshToken(token: unknown): token is string {
  return typeof token === "string" && /^[A-Za-z0-9_-]{43}$/.test(token);
}

/** Internal only: caller must authenticate and authorize the user first. */
export async function createNativeRefreshSession(userId: number) {
  const db = await getDb();
  const refreshToken = newRefreshToken();
  return db.transaction(async tx => {
    const [session] = await tx.insert(authSessions).values({
      id: randomUUID(), userId, expiresAt: new Date(Date.now() + NATIVE_SESSION_MS),
    }).returning();
    await tx.insert(nativeRefreshTokens).values({
      sessionId: session.id, tokenHash: refreshHash(refreshToken),
    });
    return { session, refreshToken };
  });
}

/** Serialize on the parent session. Replay revocation must COMMIT, never throw inside the transaction. */
export async function rotateNativeRefreshToken(
  token: unknown,
  authorize: (userId: number) => Promise<boolean>,
) {
  if (!validRefreshToken(token)) return null;
  const hash = refreshHash(token);
  const db = await getDb();
  // Authorize outside the transaction to avoid acquiring additional pooled connections while holding locks.
  const [candidate] = await db.select({
    sessionId: nativeRefreshTokens.sessionId, userId: authSessions.userId,
  }).from(nativeRefreshTokens).innerJoin(authSessions, eq(authSessions.id, nativeRefreshTokens.sessionId))
    .where(and(eq(nativeRefreshTokens.tokenHash, hash), isNull(authSessions.revokedAt),
      gt(authSessions.expiresAt, sql`now()`))).limit(1);
  if (!candidate || !(await authorize(candidate.userId))) return null;
  return db.transaction(async tx => {
    const [session] = await tx.select().from(authSessions).where(and(
      eq(authSessions.id, candidate.sessionId), eq(authSessions.userId, candidate.userId),
      isNull(authSessions.revokedAt), gt(authSessions.expiresAt, sql`statement_timestamp()`),
    )).for("update");
    if (!session) return null;
    const [credential] = await tx.select().from(nativeRefreshTokens).where(and(
      eq(nativeRefreshTokens.tokenHash, hash), eq(nativeRefreshTokens.sessionId, session.id),
    )).limit(1);
    if (!credential) return null;
    if (credential.consumedAt) {
      await tx.update(authSessions).set({ revokedAt: sql`statement_timestamp()` })
        .where(eq(authSessions.id, session.id));
      return null;
    }
    const refreshToken = newRefreshToken();
    await tx.update(nativeRefreshTokens).set({ consumedAt: sql`statement_timestamp()` })
      .where(eq(nativeRefreshTokens.tokenHash, hash));
    await tx.insert(nativeRefreshTokens).values({ sessionId: session.id, tokenHash: refreshHash(refreshToken) });
    return { session, refreshToken };
  });
}
