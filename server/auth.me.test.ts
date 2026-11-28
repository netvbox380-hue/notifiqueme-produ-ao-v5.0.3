import { describe, expect, it, vi } from "vitest";
import { authRouter } from "./routers/auth";
import type { TrpcContext } from "./_core/context";

vi.mock("./_core/tenantAccess", () => ({
  ensureTenantAccessOrThrow: vi.fn(async () => undefined),
}));
vi.mock("./_core/deviceSecurity", async (importOriginal) => ({
  ...await importOriginal<typeof import("./_core/deviceSecurity")>(),
  isTrustedDevice: vi.fn(async () => true),
}));

describe("auth.me public profile", () => {
  it.each(["user", "admin", "reseller", "owner"] as const)("excludes private fields for %s", async (role) => {
    const now = new Date("2026-01-01T00:00:00Z");
    const profile = {
      id: 1, tenantId: role === "owner" ? null : 2, createdByAdminId: null,
      openId: "sample-user", name: "Sample", email: "sample@example.com",
      loginMethod: "local", role, announcementEnabled: true,
      announcementBody: "Example", createdAt: now, updatedAt: now, lastSignedIn: now,
    };
    const user = { ...profile, passwordHash: "private-hash", futureSecret: "private" };
    const ctx = {
      user, sessionCookieName: "app_session_id",
      req: { headers: { cookie: "nm_trusted_device=test" } } as TrpcContext["req"],
      res: {} as TrpcContext["res"],
    };
    const result = await authRouter.createCaller(ctx).me();
    expect(result).toEqual({ user: profile });
    expect(result.user).not.toHaveProperty("passwordHash");
    expect(result.user).not.toHaveProperty("futureSecret");
  });
  it("rejects unauthenticated requests", async () => {
    const ctx = { user: null, sessionCookieName: "app_session_id",
      req: { headers: {} } as TrpcContext["req"], res: {} as TrpcContext["res"] };
    await expect(authRouter.createCaller(ctx).me()).rejects.toMatchObject({ code: "UNAUTHORIZED" });
  });
});
