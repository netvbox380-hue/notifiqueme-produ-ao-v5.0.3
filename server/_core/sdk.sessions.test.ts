import { beforeEach, describe, expect, it, vi } from "vitest";
import { SignJWT } from "jose";
import type { Request } from "express";
vi.mock("./env", () => ({ ENV: { sessionSecret: "test-only-session-secret", sessionCookieName: "app_session_id" } }));
vi.mock("../db", () => ({ getUserByOpenId: vi.fn() }));
vi.mock("./authSessions", () => ({
  createAuthSession: vi.fn(), extendAuthSession: vi.fn(), findActiveAuthSession: vi.fn(),
  revokeAuthSession: vi.fn(),
}));
import { sdk } from "./sdk";
import { getUserByOpenId } from "../db";
import { createAuthSession, extendAuthSession, findActiveAuthSession, revokeAuthSession } from "./authSessions";
const id = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee";
const user = { id: 42, openId: "test-user" };
const row = { id, userId: 42, createdAt: new Date(), expiresAt: new Date(Date.now()+60000), revokedAt: null };
const request = (token: string) => ({ headers: { cookie: `app_session_id=${token}` } } as Request);
beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(getUserByOpenId).mockResolvedValue(user as any);
  vi.mocked(createAuthSession).mockResolvedValue(row);
  vi.mocked(findActiveAuthSession).mockResolvedValue(row);
});
describe("persistent web sessions", () => {
  it("issues a JTI associated with a persisted session", async () => {
    const token = await sdk.createSessionToken(user.openId);
    expect((await sdk.verifySessionToken(token)).payload.jti).toBe(id);
    expect(createAuthSession).toHaveBeenCalledWith(42, expect.any(Date));
    expect((await sdk.authenticateRequest(request(token)))?.sessionId).toBe(id);
    expect(findActiveAuthSession).toHaveBeenCalledWith(id, 42);
  });
  it("rejects missing or revoked modern sessions without legacy fallback", async () => {
    const token = await sdk.createSessionToken(user.openId);
    vi.mocked(findActiveAuthSession).mockResolvedValue(null);
    expect(await sdk.authenticateRequest(request(token))).toBeNull();
    expect(createAuthSession).toHaveBeenCalledTimes(1);
  });
  it("revokes the session associated with the presented token", async () => {
    const token = await sdk.createSessionToken(user.openId);
    await sdk.revokeRequestSession(request(token));
    expect(revokeAuthSession).toHaveBeenCalledWith(id, 42);
  });
  it("propagates database failure rather than accepting a signed token", async () => {
    const token = await sdk.createSessionToken(user.openId);
    vi.mocked(findActiveAuthSession).mockRejectedValue(new Error("DB unavailable"));
    await expect(sdk.authenticateRequest(request(token))).rejects.toThrow("DB unavailable");
  });
  it("rejects signed legacy credentials before any user lookup", async () => {
    const token = await new SignJWT({}).setProtectedHeader({alg:"HS256"})
      .setSubject(user.openId).setIssuedAt().setExpirationTime("10m")
      .sign(new TextEncoder().encode("test-only-session-secret"));
    expect(await sdk.authenticateRequest(request(token))).toBeNull();
    expect(getUserByOpenId).not.toHaveBeenCalled();
    expect(createAuthSession).not.toHaveBeenCalled();
  });
  it("refuses issuance when the authenticated account identity changed", async () => {
    await expect(sdk.createSessionToken(user.openId, { expectedUserId: 99 })).rejects.toThrow("Session user unavailable");
    expect(createAuthSession).not.toHaveBeenCalled();
  });
  it("passes the validated password version into transactional session creation", async () => {
    const beforeCreate = vi.fn().mockResolvedValue(undefined);
    await sdk.createSessionToken(user.openId, {
      expectedUserId: user.id,
      expectedPasswordHash: "validated-password-hash",
      beforeCreate,
    });
    expect(createAuthSession).toHaveBeenCalledWith(42, expect.any(Date), {
      expectedOpenId: user.openId,
      expectedPasswordHash: "validated-password-hash",
      beforeCreate,
    });
  });
  it("rejects tokens without required expiration", async () => {
    const token = await new SignJWT({}).setProtectedHeader({alg:"HS256"})
      .setSubject(user.openId).setIssuedAt().sign(new TextEncoder().encode("test-only-session-secret"));
    expect(await sdk.authenticateRequest(request(token))).toBeNull();
  });
});

describe("short native access credentials", () => {
  it("signs a persisted session without creating a second session", async () => {
    const result = await sdk.signNativeAccessToken(user.openId, { id, expiresAt: new Date(Date.now() + 86400000) });
    expect(result.expiresIn).toBe(900);
    const { payload } = await sdk.verifySessionToken(result.accessToken, "native-access-v2");
    expect(payload.jti).toBe(id);
    expect(payload.exp! - payload.iat!).toBe(900);
    expect(createAuthSession).not.toHaveBeenCalled();
    expect(await sdk.authenticateRequest({ headers: { authorization: `Bearer ${result.accessToken}` } } as Request)).not.toBeNull();
    expect(await sdk.authenticateRequest(request(result.accessToken))).toBeNull();
  });
  it("caps access expiry at the parent session deadline", async () => {
    const result = await sdk.signNativeAccessToken(user.openId, row);
    expect(result.expiresIn).toBeGreaterThan(0);
    expect(result.expiresIn).toBeLessThanOrEqual(60);
    await expect(sdk.signNativeAccessToken(user.openId, { id, expiresAt: new Date(0) })).rejects.toThrow();
  });
  it("rejects a signed v2 token exceeding 15 minutes", async () => {
    const token = await new SignJWT({ kind: "native-access-v2" }).setProtectedHeader({ alg: "HS256" })
      .setSubject(user.openId).setJti(id).setIssuedAt().setExpirationTime("16m")
      .sign(new TextEncoder().encode("test-only-session-secret"));
    expect(await sdk.authenticateRequest({ headers: { authorization: `Bearer ${token}` } } as Request)).toBeNull();
  });
  it("tolerates minor multi-instance iat clock skew up to 10s while rejecting far-future iat", async () => {
    const nowSec = Math.floor(Date.now() / 1000);
    const slightlyAhead = await new SignJWT({ kind: "native-access-v2" }).setProtectedHeader({ alg: "HS256" })
      .setSubject(user.openId).setJti(id).setIssuedAt(nowSec + 5).setExpirationTime(nowSec + 905)
      .sign(new TextEncoder().encode("test-only-session-secret"));
    expect(await sdk.authenticateRequest({ headers: { authorization: `Bearer ${slightlyAhead}` } } as Request)).not.toBeNull();

    const farFuture = await new SignJWT({ kind: "native-access-v2" }).setProtectedHeader({ alg: "HS256" })
      .setSubject(user.openId).setJti(id).setIssuedAt(nowSec + 60).setExpirationTime(nowSec + 960)
      .sign(new TextEncoder().encode("test-only-session-secret"));
    expect(await sdk.authenticateRequest({ headers: { authorization: `Bearer ${farFuture}` } } as Request)).toBeNull();
  });
});

describe("native V1 retirement", () => {
  it("rejects a correctly signed legacy native bearer before database admission", async () => {
    const token = await new SignJWT({ kind: "native-session-v1" }).setProtectedHeader({ alg: "HS256" })
      .setSubject(user.openId).setJti(id).setIssuedAt().setExpirationTime("30d")
      .sign(new TextEncoder().encode("test-only-session-secret"));
    expect(await sdk.authenticateRequest({ headers: { authorization: `Bearer ${token}` } } as Request)).toBeNull();
    expect(getUserByOpenId).not.toHaveBeenCalled();
    expect(findActiveAuthSession).not.toHaveBeenCalled();
  });
  it("does not fall back to a valid web cookie when authorization is malformed", async () => {
    const web = await sdk.createSessionToken(user.openId);
    expect(await sdk.authenticateRequest({ headers: { authorization: "Bearer invalid token", cookie: `app_session_id=${web}` } } as Request)).toBeNull();
    expect(await sdk.authenticateRequest(request(web))).not.toBeNull();
  });
});

describe("sliding 90-day web sessions", () => {
  it("uses a 90-day web session lifetime", () => {
    expect(sdk.WEB_SESSION_MS).toBe(90 * 24 * 60 * 60 * 1000);
  });

  it("renews an active web session older than 24 hours and sets a fresh cookie", async () => {
    const olderExpiresAt = new Date(Date.now() + sdk.WEB_SESSION_MS - 2 * 24 * 60 * 60 * 1000);
    const extendedExpiresAt = new Date(Math.floor((Date.now() + sdk.WEB_SESSION_MS) / 1000) * 1000);
    vi.mocked(extendAuthSession).mockResolvedValue({
      ...row,
      expiresAt: extendedExpiresAt,
    });
    const res = { headersSent: false, cookie: vi.fn() } as any;
    const req = { protocol: "https", headers: {} } as Request;

    const renewed = await sdk.maybeRenewWebSession(req, res, {
      openId: user.openId,
      user: { id: user.id },
      sessionId: id,
      sessionExpiresAt: olderExpiresAt,
      tokenKind: "web-session-v1",
    });

    expect(renewed).toBe(true);
    expect(extendAuthSession).toHaveBeenCalledWith(id, user.id, expect.any(Date));
    expect(res.cookie).toHaveBeenCalledWith(
      "app_session_id",
      expect.any(String),
      expect.objectContaining({ maxAge: sdk.WEB_SESSION_MS, httpOnly: true, secure: true }),
    );
  });

  it("skips renewal when web session is fresh (<24h old) or request is native bearer", async () => {
    const freshExpiresAt = new Date(Date.now() + sdk.WEB_SESSION_MS - 60_000);
    const oldExpiresAt = new Date(Date.now() + 24 * 60 * 60 * 1000);
    const res = { headersSent: false, cookie: vi.fn() } as any;
    const req = { protocol: "https", headers: {} } as Request;

    expect(await sdk.maybeRenewWebSession(req, res, {
      openId: user.openId,
      user: { id: user.id },
      sessionId: id,
      sessionExpiresAt: freshExpiresAt,
      tokenKind: "web-session-v1",
    })).toBe(false);

    expect(await sdk.maybeRenewWebSession(req, res, {
      openId: user.openId,
      user: { id: user.id },
      sessionId: id,
      sessionExpiresAt: oldExpiresAt,
      tokenKind: "native-access-v2",
    })).toBe(false);

    expect(extendAuthSession).not.toHaveBeenCalled();
    expect(res.cookie).not.toHaveBeenCalled();
  });
});
