import { randomBytes, randomUUID, createHash, createCipheriv, createDecipheriv } from "node:crypto";
import { and, eq, sql } from "drizzle-orm";
import { authSessions, nativeRefreshTokens } from "../../drizzle/schema";
import { revokeNativeInstallationInTransaction } from "./nativeInstallations";
import { getDb } from "../db";

export const NATIVE_SESSION_MS = 30 * 24 * 60 * 60 * 1000;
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

// Ephemeral process-scoped AES-256-GCM key protects in-flight refresh recovery entries in RAM.
const ephemeralRecoveryKey = randomBytes(32);
const recoveryByKey = new Map<string, PendingRotationRecovery>();
const recoveryKeyBySession = new Map<string, string>();

function buildRecoveryKey(consumedHash: string, clientRequestId: string) {
  return createHash("sha256")
    .update(`nm-refresh-retry:v1:${consumedHash}:${clientRequestId}`)
    .digest("hex");
}

function sealRecoveryToken(sessionId: string, consumedHash: string, nextRefreshToken: string) {
  const iv = randomBytes(12);
  const cipher = createCipheriv("aes-256-gcm", ephemeralRecoveryKey, iv);
  cipher.setAAD(Buffer.from(`${sessionId}:${consumedHash}`, "utf8"));
  const ciphertext = Buffer.concat([cipher.update(nextRefreshToken, "utf8"), cipher.final()]);
  return { iv, tag: cipher.getAuthTag(), ciphertext };
}

function unsealRecoveryToken(entry: PendingRotationRecovery, consumedHash: string): string | null {
  try {
    const decipher = createDecipheriv("aes-256-gcm", ephemeralRecoveryKey, entry.iv);
    decipher.setAAD(Buffer.from(`${entry.sessionId}:${consumedHash}`, "utf8"));
    decipher.setAuthTag(entry.tag);
    return Buffer.concat([decipher.update(entry.ciphertext), decipher.final()]).toString("utf8");
  } catch {
    return null;
  }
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

function storePendingRefreshRecovery(params: {
  sessionId: string;
  userId: number;
  consumedHash: string;
  clientRequestId: string;
  nextRefreshToken: string;
  nextTokenHash: string;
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
  const sealed = sealRecoveryToken(params.sessionId, params.consumedHash, params.nextRefreshToken);
  recoveryByKey.set(key, {
    sessionId: params.sessionId,
    userId: params.userId,
    nextTokenHash: params.nextTokenHash,
    ...sealed,
    expiresAtMs: nowMs + REFRESH_RECOVERY_TTL_MS,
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
          const recovery = lookupPendingRefreshRecovery(hash, clientRequestId, session.id, session.userId);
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
                evictNativeRefreshRecoveryBySession(session.id);
                emitReject("recovery_session_expired", session);
                return null;
              }
              if (!(await authorize(session.userId, tx, replacement.deviceHash))) {
                evictNativeRefreshRecoveryBySession(session.id);
                emitReject("recovery_authz_denied", session);
                return null;
              }
              if (!(await active())) {
                evictNativeRefreshRecoveryBySession(session.id);
                emitReject("recovery_session_expired", session);
                return null;
              }
              const nextRefreshToken = unsealRecoveryToken(recovery, hash);
              if (nextRefreshToken) {
                return { session, refreshToken: nextRefreshToken, deviceHash: replacement.deviceHash, recovered: true as const };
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
        evictNativeRefreshRecoveryBySession(session.id);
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
      evictNativeRefreshRecoveryBySession(session.id);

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
      const refreshToken = newRefreshToken();
      const nextTokenHash = refreshHash(refreshToken);
      await tx.update(nativeRefreshTokens).set({ consumedAt: sql`clock_timestamp()` })
        .where(eq(nativeRefreshTokens.tokenHash, hash));
      await tx.insert(nativeRefreshTokens).values({ sessionId: session.id, tokenHash: nextTokenHash, deviceHash: credential.deviceHash });
      if (clientRequestId) {
        storedSessionId = session.id;
        storedRecoveryKey = storePendingRefreshRecovery({
          sessionId: session.id,
          userId: session.userId,
          consumedHash: hash,
          clientRequestId,
          nextRefreshToken: refreshToken,
          nextTokenHash,
        });
      }
      return { session, refreshToken, deviceHash: credential.deviceHash, recovered: false as const };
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
    evictNativeRefreshRecoveryBySession(session.id);
    return true;
  });
}
