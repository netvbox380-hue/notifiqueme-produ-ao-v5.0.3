// server/_core/sdk.ts
import type { Request, Response } from "express";
import { SignJWT, jwtVerify } from "jose";
import { ENV } from "./env";
import { getUserByOpenId } from "../db";
import { createAuthSession, extendAuthSession, findActiveAuthSession, revokeAuthSession } from "./authSessions";
import { requiresDeviceProtection, isTrustedDevice } from "./deviceSecurity";
import { getSessionCookieOptions } from "./cookies";

import { NATIVE_ACCESS_SECONDS, validRefreshToken, refreshHash } from "./nativeRefresh";
import type { RefreshTransaction } from "./nativeRefresh";

export const WEB_SESSION_MS = 90 * 24 * 60 * 60 * 1000;
export const WEB_SESSION_RENEW_THRESHOLD_MS = 24 * 60 * 60 * 1000;

type CreateTokenOptions = {
  expiresInMs?: number; // default 30d
  expectedUserId?: number;
  expectedPasswordHash?: string;
  beforeCreate?: (tx: RefreshTransaction) => Promise<void>;
};

// ✅ fonte única de cookie name
export const COOKIE_NAME = (ENV.sessionCookieName || "app_session_id").trim();

function getJwtSecretKey() {
  const secret = ENV.sessionSecret;
  if (!secret) {
    throw new Error(
      "SESSION_SECRET não está definido (ENV.sessionSecret). Configure a variável de ambiente de sessão."
    );
  }
  return new TextEncoder().encode(secret);
}

function parseCookieHeader(cookieHeader: string | undefined) {
  const map: Record<string, string> = {};
  if (!cookieHeader) return map;

  // "a=b; c=d"
  const parts = cookieHeader.split(";");
  for (const raw of parts) {
    const part = raw.trim();
    if (!part) continue;

    const idx = part.indexOf("=");
    if (idx === -1) continue;

    const key = part.slice(0, idx).trim();
    const value = part.slice(idx + 1).trim();
    if (!key) continue;

    try {
      map[key] = decodeURIComponent(value);
    } catch {
      map[key] = value;
    }
  }

  return map;
}

async function verifySessionToken(token: string, expectedKind: "web-session-v1" | "native-session-v1" | "native-access-v2" = "web-session-v1") {
  const key = getJwtSecretKey();

  const { payload } = await jwtVerify(token, key, {
    algorithms: ["HS256"],
    requiredClaims: ["sub", "iat", "exp"],
  });

  const openId = typeof payload.sub === "string" ? payload.sub : null;
  if (!openId || typeof payload.iat !== "number" || typeof payload.exp !== "number" ||
      !Number.isSafeInteger(payload.iat) || !Number.isSafeInteger(payload.exp) ||
      payload.iat > Math.floor(Date.now() / 1000) + 10 || payload.exp <= payload.iat ||
      payload.exp - payload.iat > (expectedKind === "native-access-v2" ? NATIVE_ACCESS_SECONDS : WEB_SESSION_MS / 1000)) throw new Error("Invalid session claims");
  if (typeof payload.jti !== "string" || payload.kind !== expectedKind) throw new Error("Invalid session type");

  return {
    openId,
    payload,
  };
}

async function createSessionToken(openId: string, opts?: CreateTokenOptions) {
  const key = getJwtSecretKey();
  const expiresInMs = opts?.expiresInMs ?? WEB_SESSION_MS;
  if (!Number.isFinite(expiresInMs) || expiresInMs < 1000 || expiresInMs > WEB_SESSION_MS) throw new Error("Invalid session lifetime");
  const user = await getUserByOpenId(openId);
  if (!user || (opts?.expectedUserId !== undefined && user.id !== opts.expectedUserId)) throw new Error("Session user unavailable");
  if (opts?.beforeCreate && !opts.expectedPasswordHash) throw new Error("Password admission required for transactional session action");
  const now = Math.floor(Date.now() / 1000);
  const exp = now + Math.floor(expiresInMs / 1000);
  const session = opts?.expectedPasswordHash
    ? await createAuthSession(user.id, new Date(exp * 1000), {
      expectedOpenId: openId,
      expectedPasswordHash: opts.expectedPasswordHash,
      beforeCreate: opts.beforeCreate,
    })
    : await createAuthSession(user.id, new Date(exp * 1000));
  return new SignJWT({ kind: "web-session-v1" })
    .setProtectedHeader({ alg: "HS256" })
    .setSubject(openId)
    .setJti(session.id)
    .setIssuedAt(now)
    .setExpirationTime(exp)
    .sign(key);
}

/** All HTTP callers share the same persistent admission check. */
async function createNativeSessionToken(openId: string, opts?: CreateTokenOptions) {
  const key = getJwtSecretKey();
  const expiresInMs = opts?.expiresInMs ?? WEB_SESSION_MS;
  if (!Number.isFinite(expiresInMs) || expiresInMs < 1000 || expiresInMs > WEB_SESSION_MS) throw new Error("Invalid session lifetime");
  const user = await getUserByOpenId(openId);
  if (!user || (opts?.expectedUserId !== undefined && user.id !== opts.expectedUserId)) throw new Error("Session user unavailable");
  const now = Math.floor(Date.now() / 1000);
  const exp = now + Math.floor(expiresInMs / 1000);
  const session = await createAuthSession(user.id, new Date(exp * 1000));
  return new SignJWT({ kind: "native-session-v1" })
    .setProtectedHeader({ alg: "HS256" })
    .setSubject(openId)
    .setJti(session.id)
    .setIssuedAt(now)
    .setExpirationTime(exp)
    .sign(key);
}

async function signWebSessionToken(openId: string, sessionId: string, expiresAt: Date) {
  const key = getJwtSecretKey();
  const now = Math.floor(Date.now() / 1000);
  const exp = Math.floor(expiresAt.getTime() / 1000);
  if (!openId || !sessionId || !Number.isSafeInteger(exp) || exp <= now || exp - now > WEB_SESSION_MS / 1000) {
    throw new Error("Invalid session lifetime");
  }
  return new SignJWT({ kind: "web-session-v1" })
    .setProtectedHeader({ alg: "HS256" })
    .setSubject(openId)
    .setJti(sessionId)
    .setIssuedAt(now)
    .setExpirationTime(exp)
    .sign(key);
}

function shouldRenewWebSession(auth: { tokenKind?: string; sessionExpiresAt?: Date }): boolean {
  if (auth.tokenKind !== "web-session-v1" || !(auth.sessionExpiresAt instanceof Date)) return false;
  return auth.sessionExpiresAt.getTime() < Date.now() + WEB_SESSION_MS - WEB_SESSION_RENEW_THRESHOLD_MS;
}

/** Rolling/sliding renewal for active web cookie sessions; never touches native bearer requests. */
async function maybeRenewWebSession(
  req: Request,
  res: Response | undefined,
  auth: { openId: string; user: { id: number }; sessionId: string; sessionExpiresAt: Date; tokenKind: string },
): Promise<boolean> {
  if (!shouldRenewWebSession(auth)) return false;
  if (!res || res.headersSent || typeof res.cookie !== "function") return false;
  const nowMs = Date.now();
  try {
    const nextExpiresAt = new Date(Math.floor((nowMs + WEB_SESSION_MS) / 1000) * 1000);
    const extended = await extendAuthSession(auth.sessionId, auth.user.id, nextExpiresAt);
    if (!extended) return false;
    const token = await signWebSessionToken(auth.openId, extended.id, extended.expiresAt);
    const cookieOpts = getSessionCookieOptions(req);
    res.cookie(COOKIE_NAME, token, {
      ...cookieOpts,
      maxAge: WEB_SESSION_MS,
    });
    return true;
  } catch {
    return false;
  }
}

/** Sign only an already-persisted native refresh session; never extend its expiry. */
async function signNativeAccessToken(openId: string, session: { id: string; expiresAt: Date }, deviceHash: string | null = null) {
  const now = Math.floor(Date.now() / 1000);
  const exp = Math.min(now + NATIVE_ACCESS_SECONDS, Math.floor(session.expiresAt.getTime() / 1000));
  if (!openId || !Number.isSafeInteger(exp) || exp <= now) throw new Error("Native session expired");
  const accessToken = await new SignJWT({ kind: "native-access-v2", ...(deviceHash ? { deviceHash } : {}) })
    .setProtectedHeader({ alg: "HS256" })
    .setSubject(openId).setJti(session.id).setIssuedAt(now).setExpirationTime(exp)
    .sign(getJwtSecretKey());
  return { accessToken, expiresIn: exp - now, tokenType: "Bearer" as const };
}

export type AuthFailureReason =
  | "malformed_authorization_header"
  | "missing_token"
  | "jwt_expired"
  | "jwt_invalid"
  | "user_not_found"
  | "session_revoked_or_expired"
  | "device_claim_missing"
  | "device_header_invalid"
  | "device_hash_mismatch"
  | "trusted_device_revoked";

const authFailureByRequest = new WeakMap<object, { reason: AuthFailureReason; userId?: number }>();

export function getAuthFailureDiagnostic(req: Request): { reason: AuthFailureReason; userId?: number } | undefined {
  return authFailureByRequest.get(req);
}

/** Web cookies and native bearer tokens are intentionally different token classes. */
async function authenticateRequest(req: Request) {
  authFailureByRequest.delete(req);
  const fail = (reason: AuthFailureReason, userId?: number) => {
    authFailureByRequest.set(req, { reason, ...(userId !== undefined ? { userId } : {}) });
    return null;
  };
  const authorization = req.headers.authorization || "";
  const bearer = /^Bearer ([A-Za-z0-9._~-]+)$/.exec(authorization)?.[1];
  // An explicitly supplied invalid Authorization header must not fall back to a web cookie.
  if (authorization && !bearer) return fail("malformed_authorization_header");
  const isNative = Boolean(bearer);
  const token = bearer || parseCookieHeader(req.headers.cookie)[COOKIE_NAME];
  if (!token) return fail("missing_token");
  let verified: Awaited<ReturnType<typeof verifySessionToken>>;
  try {
    verified = await verifySessionToken(token, isNative ? "native-access-v2" : "web-session-v1");
  } catch (error: any) {
    const code = String(error?.code || "");
    return fail(code === "ERR_JWT_EXPIRED" ? "jwt_expired" : "jwt_invalid");
  }
  const { openId, payload } = verified;
  const user = await getUserByOpenId(openId);
  if (!user) return fail("user_not_found");
  const needsNativeDeviceCheck =
    payload.kind === "native-access-v2" && (Boolean(payload.deviceHash) || requiresDeviceProtection(user.role));
  if (needsNativeDeviceCheck) {
    const device = req.headers["x-native-device"];
    const hasMatchingDeviceHeader =
      typeof payload.deviceHash === "string" &&
      validRefreshToken(device) &&
      refreshHash(device) === payload.deviceHash;
    if (hasMatchingDeviceHeader) {
      const [session, trusted] = await Promise.all([
        findActiveAuthSession(payload.jti!, user.id),
        isTrustedDevice(user.id, device),
      ]);
      if (!session) return fail("session_revoked_or_expired", user.id);
      if (!trusted) return fail("trusted_device_revoked", user.id);
      return {
        openId,
        user,
        sessionId: session.id,
        sessionExpiresAt: session.expiresAt,
        tokenKind: payload.kind as string,
        deviceVerified: true,
      };
    }
    const session = await findActiveAuthSession(payload.jti!, user.id);
    if (!session) return fail("session_revoked_or_expired", user.id);
    if (typeof payload.deviceHash !== "string") return fail("device_claim_missing", user.id);
    if (!validRefreshToken(device)) return fail("device_header_invalid", user.id);
    return fail("device_hash_mismatch", user.id);
  }
  const session = await findActiveAuthSession(payload.jti!, user.id);
  if (!session) return fail("session_revoked_or_expired", user.id);
  return {
    openId,
    user,
    sessionId: session.id,
    sessionExpiresAt: session.expiresAt,
    tokenKind: payload.kind as string,
    deviceVerified: false,
  };
}

async function revokeRequestSession(req: Request) {
  const auth = await authenticateRequest(req);
  if (auth) await revokeAuthSession(auth.sessionId, auth.user.id);
}

export const sdk = {
  COOKIE_NAME,
  WEB_SESSION_MS,
  createSessionToken,
  createNativeSessionToken,
  signNativeAccessToken,
  signWebSessionToken,
  shouldRenewWebSession,
  maybeRenewWebSession,
  verifySessionToken,
  authenticateRequest,
  revokeRequestSession,
};
