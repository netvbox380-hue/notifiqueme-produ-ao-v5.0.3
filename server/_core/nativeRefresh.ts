import { randomBytes, randomUUID, createHash, createHmac, createCipheriv, createDecipheriv } from "node:crypto";
import { and, eq, gt, isNull, lt, sql } from "drizzle-orm";
import { authSessions, nativeRefreshRecoveries, nativeRefreshTokens } from "../../drizzle/schema";
import { revokeNativeInstallationInTransaction } from "./nativeInstallations";
import { getDb } from "../db";
import { ENV } from "./env";

export const NATIVE_SESSION_MS = 90 * 24 * 60 * 60 * 1000;
export const NATIVE_ACCESS_SECONDS = 15 * 60;
const REFRESH_RECOVERY_TTL_MS = 24 * 60 * 60 * 1000;
const MAX_REFRESH_RECOVERY_ENTRIES = 10_000;

export function newRefreshToken() { return randomBytes(32).toString("base64url"); }
export function refreshHash(token: string) { return createHash("sha256").update(token).digest("hex"); }
export function validRefreshToken(token: unknown): token is string {
  return typeof token === "string" && /^[A-Za-z0-9_-]{43}$/.test(token) && Buffer.from(token, "base64url").toString("base64url") === token;
}

type PendingRotationRecovery = {
  sessionId: string;
  userId: number;
  nextTokenHash: string;
  iv: Buffer;
  tag: Buffer;
  ciphertext: Buffer;
  expiresAtMs: number;
};

// Ephemeral fallback key only when SESSION_SECRET is unset (e.g., isolated unit tests).
const ephemeralRecoveryKey = randomBytes(32);
const recoveryByKey = new Map<string, PendingRotationRecovery>();
const recoveryKeyBySession = new Map<string, string>();

function getRecoveryEncryptionKey(): Buffer {
  const secret = ENV.sessionSecret;
  if (!secret) return ephemeralRecoveryKey;
  return createHmac("sha256", secret).update("nm-native-refresh-recovery:v1").digest();
}

export function buildRefreshRecoveryKey(consumedHash: string, clientRequestId: string) {
  return createHash("sha256")
    .update(`nm-refresh-retry:v1:${consumedHash}:${clientRequestId}`)
    .digest("hex");
}

function buildRecoveryKey(consumedHash: string, clientRequestId: string) {
  return buildRefreshRecoveryKey(consumedHash, clientRequestId);
}

export function serializeSealedRecovery(sealed: { iv: Buffer; tag: Buffer; ciphertext: Buffer }): string {
  return `v1.${sealed.iv.toString("base64url")}.${sealed.tag.toString("base64url")}.${sealed.ciphertext.toString("base64url")}`;
}

export function deserializeSealedRecovery(raw: string): { iv: Buffer; tag: Buffer; ciphertext: Buffer } | null {
  if (typeof raw !== "string") return null;
  const parts = raw.split(".");
  if (parts.length !== 4 || parts[0] !== "v1") return null;
  try {
    const iv = Buffer.from(parts[1], "base64url");
    const tag = Buffer.from(parts[2], "base64url");
    const ciphertext = Buffer.from(parts[3], "base64url");
    if (iv.length !== 12 || tag.length !== 16 || ciphertext.length === 0) return null;
    return { iv, tag, ciphertext };
  } catch {
    return null;
  }
}

export function sealRecoveryToken(sessionId: string, consumedHash: string, nextRefreshToken: string) {
  const iv = randomBytes(12);
  const cipher = createCipheriv("aes-256-gcm", getRecoveryEncryptionKey(), iv);
  cipher.setAAD(Buffer.from(`${sessionId}:${consumedHash}`, "utf8"));
  const ciphertext = Buffer.concat([cipher.update(nextRefreshToken, "utf8"), cipher.final()]);
  return { iv, tag: cipher.getAuthTag(), ciphertext };
}

export function unsealRecoveryToken(
  entry: { sessionId: string; iv: Buffer; tag: Buffer; ciphertext: Buffer },
  consumedHash: string,
): string | null {
  try {
    const decipher = createDecipheriv("aes-256-gcm", getRecoveryEncryptionKey(), entry.iv);
    decipher.setAAD(Buffer.from(`${entry.sessionId}:${consumedHash}`, "utf8"));
    decipher.setAuthTag(entry.tag);
    return Buffer.concat([decipher.update(entry.ciphertext), decipher.final()]).toString("utf8");
  } catch {
    return null;
  }
}

export function clearNativeRefreshRecoveryMemoryForTests() {
  recoveryByKey.clear();
  recoveryKeyBySession.clear();
}

function pruneExpiredRecoveries(nowMs: number) {
  for (const [key, entry] of recoveryByKey) {
    if (entry.expiresAtMs <= nowMs) {
      recoveryByKey.delete(key);
      if (recoveryKeyBySession.get(entry.sessionId) === key) {
        recoveryKeyBySession.delete(entry.sessionId);
      }
    }
  }
}

export function evictNativeRefreshRecoveryBySession(sessionId: string) {
  const existingKey = recoveryKeyBySession.get(sessionId);
  if (existingKey) {
    recoveryByKey.delete(existingKey);
    recoveryKeyBySession.delete(sessionId);
  }
}

export function evictNativeRefreshRecoveryByUser(userId: number) {
  for (const [key, entry] of recoveryByKey) {
    if (entry.userId === userId) {
      recoveryByKey.delete(key);
      if (recoveryKeyBySession.get(entry.sessionId) === key) {
        recoveryKeyBySession.delete(entry.sessionId);
      }
    }
  }
}

export async function evictNativeRefreshRecoveryBySessionInTransaction(sessionId: string, tx: RefreshTransaction) {
  await tx.delete(nativeRefreshRecoveries).where(eq(nativeRefreshRecoveries.sessionId, sessionId));
  evictNativeRefreshRecoveryBySession(sessionId);
}

export async function evictNativeRefreshRecoveryByUserInTransaction(userId: number, tx: RefreshTransaction) {
  await tx.delete(nativeRefreshRecoveries).where(eq(nativeRefreshRecoveries.userId, userId));
  evictNativeRefreshRecoveryByUser(userId);
}

function storePendingRefreshRecovery(params: {
  sessionId: string;
  userId: number;
  consumedHash: string;
  clientRequestId: string;
  nextRefreshToken: string;
  nextTokenHash: string;
  sealed?: { iv: Buffer; tag: Buffer; ciphertext: Buffer };
  expiresAtMs?: number;
}) {
  const nowMs = Date.now();
  evictNativeRefreshRecoveryBySession(params.sessionId);
  if (recoveryByKey.size >= MAX_REFRESH_RECOVERY_ENTRIES) {
    pruneExpiredRecoveries(nowMs);
    while (recoveryByKey.size >= MAX_REFRESH_RECOVERY_ENTRIES) {
      const oldestKey = recoveryByKey.keys().next().value;
      if (!oldestKey) break;
      const oldest = recoveryByKey.get(oldestKey);
      recoveryByKey.delete(oldestKey);
      if (oldest && recoveryKeyBySession.get(oldest.sessionId) === oldestKey) {
        recoveryKeyBySession.delete(oldest.sessionId);
      }
    }
  }
  const key = buildRecoveryKey(params.consumedHash, params.clientRequestId);
  const sealed = params.sealed ?? sealRecoveryToken(params.sessionId, params.consumedHash, params.nextRefreshToken);
  recoveryByKey.set(key, {
    sessionId: params.sessionId,
    userId: params.userId,
    nextTokenHash: params.nextTokenHash,
    ...sealed,
    expiresAtMs: params.expiresAtMs ?? (nowMs + REFRESH_RECOVERY_TTL_MS),
  });
  recoveryKeyBySession.set(params.sessionId, key);
  return key;
}

function lookupPendingRefreshRecovery(consumedHash: string, clientRequestId: string, sessionId: string, userId: number) {
  const key = buildRecoveryKey(consumedHash, clientRequestId);
  const entry = recoveryByKey.get(key);
  if (!entry) return null;
  if (entry.expiresAtMs <= Date.now() || entry.sessionId !== sessionId || entry.userId !== userId) {
    recoveryByKey.delete(key);
    if (recoveryKeyBySession.get(entry.sessionId) === key) {
      recoveryKeyBySession.delete(entry.sessionId);
    }
    return null;
  }
  return entry;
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

export type NativeRefreshRejectReason =
  | "invalid_token_format"
  | "unknown_token"
  | "session_missing"
  | "session_revoked"
  | "credential_missing"
  | "replay_no_client_request_id"
  | "replay_recovery_miss"
  | "replay_replacement_already_used"
  | "recovery_session_expired"
  | "recovery_authz_denied"
  | "session_expired"
  | "authz_denied";

export type NativeRefreshRejectDiagnostic = {
  reason: NativeRefreshRejectReason;
  userId?: number;
  sessionRef?: string;
  hasClientRequestId: boolean;
  serverUptimeSec: number;
};

function shortSessionRef(sessionId: string): string {
  return createHash("sha256").update(sessionId).digest("hex").slice(0, 10);
}

/** Authorization must use the supplied transaction, not acquire another pooled connection.
 * The caller must lock any mutable authorization records it relies on.
 * Replay revocation must commit, even when current authorization is denied.
 *
 * When a mobile client supplies a per-attempt 256-bit `clientRequestId`, a retry of the exact
 * same `(consumedToken, clientRequestId)` pair recovers the already-issued unconsumed replacement
 * token without revoking the 30-day session (protecting against dropped mobile HTTP responses).
 * Any reuse without a matching `clientRequestId`, or after the replacement token has been used,
 * triggers immediate persistent replay revocation.
 */
export async function rotateNativeRefreshToken(
  token: unknown,
  authorize: (userId: number, tx: RefreshTransaction, deviceHash: string | null) => Promise<boolean>,
  opts?: {
    clientRequestId?: unknown;
    onReject?: (diag: NativeRefreshRejectDiagnostic) => void;
  },
) {
  const clientRequestId = validRefreshToken(opts?.clientRequestId) ? opts.clientRequestId : null;
  const emitReject = (reason: NativeRefreshRejectReason, session?: { id: string; userId: number }) => {
    opts?.onReject?.({
      reason,
      ...(session ? { userId: session.userId, sessionRef: shortSessionRef(session.id) } : {}),
      hasClientRequestId: Boolean(clientRequestId),
      serverUptimeSec: Math.floor(process.uptime()),
    });
  };
  if (!validRefreshToken(token)) {
    emitReject("invalid_token_format");
    return null;
  }
  const hash = refreshHash(token);
  const db = await getDb();
  let storedRecoveryKey: string | null = null;
  let storedSessionId: string | null = null;
  try {
    return await db.transaction(async tx => {
      const [candidate] = await tx.select({ sessionId: nativeRefreshTokens.sessionId })
        .from(nativeRefreshTokens).where(eq(nativeRefreshTokens.tokenHash, hash)).limit(1);
      if (!candidate) {
        emitReject("unknown_token");
        return null;
      }
      const [session] = await tx.select().from(authSessions)
        .where(eq(authSessions.id, candidate.sessionId)).for("update");
      if (!session) {
        emitReject("session_missing");
        return null;
      }
      if (session.revokedAt) {
        evictNativeRefreshRecoveryBySession(session.id);
        emitReject("session_revoked", session);
        return null;
      }
      const [credential] = await tx.select().from(nativeRefreshTokens).where(and(
        eq(nativeRefreshTokens.tokenHash, hash), eq(nativeRefreshTokens.sessionId, session.id),
      )).limit(1);
      if (!credential) {
        emitReject("credential_missing", session);
        return null;
      }

      // Check wall-clock expiry after lock acquisition, and again after authorization.
      const active = async () => {
        const [row] = await tx.select({ active: sql<boolean>`${authSessions.expiresAt} > clock_timestamp()` })
          .from(authSessions).where(eq(authSessions.id, session.id));
        return row?.active === true;
      };

      if (credential.consumedAt) {
        let replayReason: NativeRefreshRejectReason = clientRequestId
          ? "replay_recovery_miss"
          : "replay_no_client_request_id";
        if (clientRequestId) {
          let recovery: { sessionId: string; userId: number; nextTokenHash: string; iv: Buffer; tag: Buffer; ciphertext: Buffer } | null =
            lookupPendingRefreshRecovery(hash, clientRequestId, session.id, session.userId);
          if (!recovery) {
            const recoveryKey = buildRecoveryKey(hash, clientRequestId);
            const [persisted] = await tx.select({
              sessionId: nativeRefreshRecoveries.sessionId,
              userId: nativeRefreshRecoveries.userId,
              nextTokenHash: nativeRefreshRecoveries.nextTokenHash,
              sealedToken: nativeRefreshRecoveries.sealedToken,
            }).from(nativeRefreshRecoveries).where(and(
              eq(nativeRefreshRecoveries.recoveryKey, recoveryKey),
              eq(nativeRefreshRecoveries.sessionId, session.id),
              eq(nativeRefreshRecoveries.userId, session.userId),
              gt(nativeRefreshRecoveries.expiresAt, sql`clock_timestamp()`),
            )).limit(1);
            if (persisted) {
              const unserialized = deserializeSealedRecovery(persisted.sealedToken);
              if (unserialized) {
                recovery = {
                  sessionId: persisted.sessionId,
                  userId: persisted.userId,
                  nextTokenHash: persisted.nextTokenHash,
                  ...unserialized,
                };
              }
            }
          }
          if (recovery) {
            const [replacement] = await tx.select({
              consumedAt: nativeRefreshTokens.consumedAt,
              deviceHash: nativeRefreshTokens.deviceHash,
            }).from(nativeRefreshTokens).where(and(
              eq(nativeRefreshTokens.tokenHash, recovery.nextTokenHash),
              eq(nativeRefreshTokens.sessionId, session.id),
            )).limit(1);
            if (replacement && !replacement.consumedAt) {
              if (!(await active())) {
                await evictNativeRefreshRecoveryBySessionInTransaction(session.id, tx);
                emitReject("recovery_session_expired", session);
                return null;
              }
              if (!(await authorize(session.userId, tx, replacement.deviceHash))) {
                await evictNativeRefreshRecoveryBySessionInTransaction(session.id, tx);
                emitReject("recovery_authz_denied", session);
                return null;
              }
              if (!(await active())) {
                await evictNativeRefreshRecoveryBySessionInTransaction(session.id, tx);
                emitReject("recovery_session_expired", session);
                return null;
              }
              const nextRefreshToken = unsealRecoveryToken(recovery, hash);
              if (nextRefreshToken) {
                const nextExpiresAt = new Date(Date.now() + NATIVE_SESSION_MS);
                const [extendedSession] = await tx.update(authSessions)
                  .set({ expiresAt: nextExpiresAt })
                  .where(and(eq(authSessions.id, session.id), isNull(authSessions.revokedAt)))
                  .returning();
                if (!extendedSession) {
                  await evictNativeRefreshRecoveryBySessionInTransaction(session.id, tx);
                  emitReject("session_revoked", session);
                  return null;
                }
                return { session: extendedSession, refreshToken: nextRefreshToken, deviceHash: replacement.deviceHash, recovered: true as const };
              }
            } else if (replacement?.consumedAt) {
              replayReason = "replay_replacement_already_used";
            }
          }
        }
        await tx.update(authSessions).set({ revokedAt: sql`clock_timestamp()` })
          .where(eq(authSessions.id, session.id));
        // Refresh-token replay revokes the session; release its FCM claim atomically too.
        await revokeNativeInstallationInTransaction(session.id, tx);
        await evictNativeRefreshRecoveryBySessionInTransaction(session.id, tx);
        emitReject(replayReason, session);
        console.warn("[NativeAuth] refresh replay detected; session revoked", {
          userId: session.userId,
          sessionRef: shortSessionRef(session.id),
          reason: replayReason,
          hasClientRequestId: Boolean(clientRequestId),
          serverUptimeSec: Math.floor(process.uptime()),
        });
        return null;
      }

      // The client presented the newest unconsumed token, proving any prior rotation succeeded.
      await evictNativeRefreshRecoveryBySessionInTransaction(session.id, tx);

      if (!(await active())) {
        emitReject("session_expired", session);
        return null;
      }
      if (!(await authorize(session.userId, tx, credential.deviceHash))) {
        emitReject("authz_denied", session);
        return null;
      }
      if (!(await active())) {
        emitReject("session_expired", session);
        return null;
      }
      const nextExpiresAt = new Date(Date.now() + NATIVE_SESSION_MS);
      const [extendedSession] = await tx.update(authSessions)
        .set({ expiresAt: nextExpiresAt })
        .where(and(eq(authSessions.id, session.id), isNull(authSessions.revokedAt)))
        .returning();
      if (!extendedSession) {
        emitReject("session_revoked", session);
        return null;
      }
      const refreshToken = newRefreshToken();
      const nextTokenHash = refreshHash(refreshToken);
      await tx.update(nativeRefreshTokens).set({ consumedAt: sql`clock_timestamp()` })
        .where(eq(nativeRefreshTokens.tokenHash, hash));
      await tx.insert(nativeRefreshTokens).values({ sessionId: session.id, tokenHash: nextTokenHash, deviceHash: credential.deviceHash });
      if (clientRequestId) {
        const recoveryKey = buildRecoveryKey(hash, clientRequestId);
        const sealed = sealRecoveryToken(session.id, hash, refreshToken);
        const recoveryExpiresAt = new Date(Date.now() + REFRESH_RECOVERY_TTL_MS);
        await tx.insert(nativeRefreshRecoveries).values({
          recoveryKey,
          sessionId: session.id,
          userId: session.userId,
          nextTokenHash,
          sealedToken: serializeSealedRecovery(sealed),
          expiresAt: recoveryExpiresAt,
        }).onConflictDoUpdate({
          target: nativeRefreshRecoveries.recoveryKey,
          set: {
            sessionId: session.id,
            userId: session.userId,
            nextTokenHash,
            sealedToken: serializeSealedRecovery(sealed),
            expiresAt: recoveryExpiresAt,
          },
        });
        await tx.delete(nativeRefreshRecoveries).where(lt(nativeRefreshRecoveries.expiresAt, sql`clock_timestamp()`));
        storedSessionId = session.id;
        storedRecoveryKey = storePendingRefreshRecovery({
          sessionId: session.id,
          userId: session.userId,
          consumedHash: hash,
          clientRequestId,
          nextRefreshToken: refreshToken,
          nextTokenHash,
          sealed,
          expiresAtMs: recoveryExpiresAt.getTime(),
        });
      }
      return { session: extendedSession, refreshToken, deviceHash: credential.deviceHash, recovered: false as const };
    });
  } catch (error) {
    if (storedRecoveryKey && storedSessionId) {
      if (recoveryKeyBySession.get(storedSessionId) === storedRecoveryKey) {
        recoveryKeyBySession.delete(storedSessionId);
      }
      recoveryByKey.delete(storedRecoveryKey);
    }
    throw error;
  }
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
    await evictNativeRefreshRecoveryBySessionInTransaction(session.id, tx);
    return true;
  });
}
