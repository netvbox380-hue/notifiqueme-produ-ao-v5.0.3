// server/_core/sdk.ts
import type { Request } from "express";
import { SignJWT, jwtVerify } from "jose";
import { ENV } from "./env";
import { getUserByOpenId } from "../db";
import { createAuthSession, findActiveAuthSession, admitLegacySession, revokeAuthSession } from "./authSessions";

const WEB_SESSION_MS = 30 * 24 * 60 * 60 * 1000;
// Fixed migration boundary; cannot be extended by restarting the service.
const LEGACY_CUTOFF = Date.parse("2027-01-31T00:00:00Z");

type CreateTokenOptions = {
  expiresInMs?: number; // default 30d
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

async function verifySessionToken(token: string) {
  const key = getJwtSecretKey();

  const { payload } = await jwtVerify(token, key, {
    algorithms: ["HS256"],
    requiredClaims: ["sub", "iat", "exp"],
  });

  const openId = typeof payload.sub === "string" ? payload.sub : null;
  if (!openId || typeof payload.iat !== "number" || typeof payload.exp !== "number" ||
      !Number.isSafeInteger(payload.iat) || !Number.isSafeInteger(payload.exp) ||
      payload.iat > Math.floor(Date.now() / 1000) || payload.exp <= payload.iat ||
      payload.exp - payload.iat > WEB_SESSION_MS / 1000) throw new Error("Invalid session claims");
  if (payload.jti !== undefined && (typeof payload.jti !== "string" || payload.kind !== "web-session-v1")) throw new Error("Invalid session type");
  if (payload.jti === undefined && payload.kind !== undefined) throw new Error("Invalid legacy session");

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
  if (!user) throw new Error("Session user unavailable");
  const now = Math.floor(Date.now() / 1000);
  const exp = now + Math.floor(expiresInMs / 1000);
  const session = await createAuthSession(user.id, new Date(exp * 1000));
  return new SignJWT({ kind: "web-session-v1" })
    .setProtectedHeader({ alg: "HS256" })
    .setSubject(openId)
    .setJti(session.id)
    .setIssuedAt(now)
    .setExpirationTime(exp)
    .sign(key);
}

/** All HTTP callers share the same persistent admission check. */
async function authenticateRequest(req: Request) {
  const token = parseCookieHeader(req.headers.cookie)[COOKIE_NAME];
  if (!token) return null;
  const { openId, payload } = await verifySessionToken(token);
  const user = await getUserByOpenId(openId);
  if (!user) return null;
  const session = typeof payload.jti === "string"
    ? await findActiveAuthSession(payload.jti, user.id)
    : Date.now() < LEGACY_CUTOFF
      ? await admitLegacySession(token, user.id, new Date(Math.min(payload.exp! * 1000, LEGACY_CUTOFF)))
      : null;
  if (!session) return null;
  return { openId, user, sessionId: session.id };
}

async function revokeRequestSession(req: Request) {
  const auth = await authenticateRequest(req);
  if (auth) await revokeAuthSession(auth.sessionId, auth.user.id);
}

export const sdk = {
  COOKIE_NAME,
  createSessionToken,
  verifySessionToken,
  authenticateRequest,
  revokeRequestSession,
};
