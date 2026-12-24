import { beforeEach, describe, expect, it, vi } from "vitest";

const mocks = vi.hoisted(() => ({
  getDb: vi.fn(),
  authenticateRequest: vi.fn(),
  shouldRenewWebSession: vi.fn(),
  maybeRenewWebSession: vi.fn(),
  ensureTenantAccessOrThrow: vi.fn(),
}));

describe("auth and trusted-device performance optimizations", () => {
  beforeEach(() => {
    vi.resetModules();
    vi.clearAllMocks();
  });

  it("isTrustedDevice throttles lastSeenAt updates within 5 minutes while always checking DB", async () => {
    const updateWhere = vi.fn(async () => undefined);
    const updateSet = vi.fn(() => ({ where: updateWhere }));
    const updateMock = vi.fn(() => ({ set: updateSet }));
    const selectLimit = vi.fn();

    vi.doMock("../db", () => ({
      getDb: vi.fn(async () => ({
        select: () => ({
          from: () => ({
            where: () => ({ limit: selectLimit }),
          }),
        }),
        update: updateMock,
      })),
    }));

    const { isTrustedDevice, TRUSTED_DEVICE_TOUCH_INTERVAL_MS } = await import("./deviceSecurity");

    // Recent lastSeenAt (< 5 min): valid, no blocking UPDATE
    selectLimit.mockResolvedValueOnce([{ id: 7, lastSeenAt: new Date(Date.now() - 10_000) }]);
    await expect(isTrustedDevice(4, "valid-device-token")).resolves.toBe(true);
    expect(updateMock).not.toHaveBeenCalled();

    // Stale lastSeenAt (>= 5 min): valid, updates lastSeenAt once
    selectLimit.mockResolvedValueOnce([
      { id: 7, lastSeenAt: new Date(Date.now() - TRUSTED_DEVICE_TOUCH_INTERVAL_MS - 10_000) },
    ]);
    await expect(isTrustedDevice(4, "valid-device-token")).resolves.toBe(true);
    expect(updateMock).toHaveBeenCalledTimes(1);

    // Revoked / absent row: still rejected immediately
    selectLimit.mockResolvedValueOnce([]);
    await expect(isTrustedDevice(4, "revoked-device-token")).resolves.toBe(false);
    expect(updateMock).toHaveBeenCalledTimes(1);
  });

  it("sdk.shouldRenewWebSession only triggers renewal for web sessions past the 24h threshold", async () => {
    const { sdk, WEB_SESSION_MS, WEB_SESSION_RENEW_THRESHOLD_MS } = await import("./sdk");

    // Fresh web session (expires in ~90d): no renewal needed
    expect(
      sdk.shouldRenewWebSession({
        tokenKind: "web-session-v1",
        sessionExpiresAt: new Date(Date.now() + WEB_SESSION_MS - 60_000),
      }),
    ).toBe(false);

    // Older web session (past 24h window): renewal needed
    expect(
      sdk.shouldRenewWebSession({
        tokenKind: "web-session-v1",
        sessionExpiresAt: new Date(Date.now() + WEB_SESSION_MS - WEB_SESSION_RENEW_THRESHOLD_MS - 60_000),
      }),
    ).toBe(true);

    // Native token: never renewed as web session
    expect(
      sdk.shouldRenewWebSession({
        tokenKind: "native-access-v2",
        sessionExpiresAt: new Date(Date.now() + 60_000),
      }),
    ).toBe(false);
  });

  it("createContext avoids duplicate auth on 1st procedure, skips duplicate native device check, and rechecks on 2nd batch procedure", async () => {
    const user = { id: 4, tenantId: 1, role: "admin", openId: "admin-1" };
    const isTrustedMock = vi.fn(async () => true);
    mocks.authenticateRequest.mockResolvedValue({
      openId: user.openId,
      user,
      sessionId: "sess-1",
      sessionExpiresAt: new Date(Date.now() + 60 * 60 * 1000),
      tokenKind: "native-access-v2",
      deviceVerified: true,
    });
    mocks.shouldRenewWebSession.mockReturnValue(false);
    mocks.maybeRenewWebSession.mockResolvedValue(false);
    mocks.ensureTenantAccessOrThrow.mockResolvedValue(undefined);

    vi.doMock("./sdk", () => ({
      sdk: {
        COOKIE_NAME: "app_session_id",
        authenticateRequest: mocks.authenticateRequest,
        shouldRenewWebSession: mocks.shouldRenewWebSession,
        maybeRenewWebSession: mocks.maybeRenewWebSession,
      },
    }));
    vi.doMock("./deviceSecurity", () => ({
      DEVICE_COOKIE_NAME: "nm_trusted_device",
      parseCookies: () => ({}),
      requiresDeviceProtection: (role: string) => ["admin", "owner", "reseller"].includes(role),
      isTrustedDevice: isTrustedMock,
    }));
    vi.doMock("./tenantAccess", () => ({
      ensureTenantAccessOrThrow: mocks.ensureTenantAccessOrThrow,
    }));

    const { createContext } = await import("./context");
    const { router, protectedProcedure } = await import("./trpc");

    const ctx = await createContext({
      req: {
        headers: {
          authorization: "Bearer native.jwt.token",
          "x-native-device": "device-token",
        },
      } as any,
      res: {} as any,
    });

    const testRouter = router({
      ping: protectedProcedure.query(({ ctx: c }) => c.user.id),
    });
    const caller = testRouter.createCaller(ctx);

    // 1st procedure in HTTP request: reuses fresh createContext auth and skips duplicate isTrustedDevice
    await expect(caller.ping()).resolves.toBe(4);
    expect(mocks.authenticateRequest).toHaveBeenCalledTimes(1);
    expect(isTrustedMock).not.toHaveBeenCalled();
    expect(mocks.ensureTenantAccessOrThrow).toHaveBeenCalledTimes(1);

    // 2nd procedure in same HTTP batch: rechecks authenticateRequest fresh from DB
    await expect(caller.ping()).resolves.toBe(4);
    expect(mocks.authenticateRequest).toHaveBeenCalledTimes(2);
    expect(isTrustedMock).not.toHaveBeenCalled();
    expect(mocks.ensureTenantAccessOrThrow).toHaveBeenCalledTimes(2);
  });

  it("createContext surfaces AUTH_UNAVAILABLE on protectedProcedure when initial auth failed with DB outage", async () => {
    mocks.authenticateRequest.mockRejectedValue(new Error("db down"));
    mocks.shouldRenewWebSession.mockReturnValue(false);

    vi.doMock("./sdk", () => ({
      sdk: {
        COOKIE_NAME: "app_session_id",
        authenticateRequest: mocks.authenticateRequest,
        shouldRenewWebSession: mocks.shouldRenewWebSession,
        maybeRenewWebSession: mocks.maybeRenewWebSession,
      },
    }));
    vi.doMock("./deviceSecurity", () => ({
      DEVICE_COOKIE_NAME: "nm_trusted_device",
      parseCookies: () => ({}),
      requiresDeviceProtection: () => true,
      isTrustedDevice: vi.fn(async () => true),
    }));
    vi.doMock("./tenantAccess", () => ({
      ensureTenantAccessOrThrow: vi.fn(async () => undefined),
    }));

    const { createContext } = await import("./context");
    const { router, protectedProcedure } = await import("./trpc");

    const ctx = await createContext({
      req: { headers: { authorization: "Bearer token" } } as any,
      res: {} as any,
    });

    const testRouter = router({
      ping: protectedProcedure.query(() => "ok"),
    });

    await expect(testRouter.createCaller(ctx).ping()).rejects.toMatchObject({
      code: "INTERNAL_SERVER_ERROR",
      cause: { message: "AUTH_UNAVAILABLE" },
    });
  });
});
