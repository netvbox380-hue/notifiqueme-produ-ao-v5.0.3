import { beforeEach, describe, expect, it, vi } from "vitest";
import { SignJWT } from "jose";
import type { Request } from "express";
vi.mock("./env", () => ({ ENV: { sessionSecret: "test-only-session-secret", sessionCookieName: "app_session_id" } }));
vi.mock("../db", () => ({ getUserByOpenId: vi.fn() }));
vi.mock("./authSessions", () => ({
  createAuthSession: vi.fn(), findActiveAuthSession: vi.fn(),
  admitLegacySession: vi.fn(), revokeAuthSession: vi.fn(),
}));
import { sdk } from "./sdk";
import { getUserByOpenId } from "../db";
import { createAuthSession, findActiveAuthSession, admitLegacySession, revokeAuthSession } from "./authSessions";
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
    expect(admitLegacySession).not.toHaveBeenCalled();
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
  it("rejects tokens without required expiration", async () => {
    const token = await new SignJWT({}).setProtectedHeader({alg:"HS256"})
      .setSubject(user.openId).setIssuedAt().sign(new TextEncoder().encode("test-only-session-secret"));
    await expect(sdk.authenticateRequest(request(token))).rejects.toThrow();
  });
});
