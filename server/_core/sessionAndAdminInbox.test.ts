import { describe, expect, it, vi, beforeEach } from "vitest";
import express from "express";
import type { Server } from "node:http";

const mocks = vi.hoisted(() => ({
  authenticateRequest: vi.fn(),
  assertAuthenticatedAccess: vi.fn(),
  assertRateLimit: vi.fn(),
  selectRows: [] as any[],
  countRows: [{ count: 1 }],
  updateWhereCalls: 0,
}));

vi.mock("./sdk", () => ({
  sdk: {
    authenticateRequest: mocks.authenticateRequest,
    signNativeAccessToken: vi.fn(),
    verifySessionToken: vi.fn(),
    revokeRequestSession: vi.fn(),
    createSessionToken: vi.fn(),
    createNativeSessionToken: vi.fn(),
    COOKIE_NAME: "app_session_id",
  },
  getAuthFailureDiagnostic: vi.fn(),
}));

vi.mock("./trpc", () => ({
  assertAuthenticatedAccess: mocks.assertAuthenticatedAccess,
}));

vi.mock("./rateLimit", () => ({
  assertRateLimit: mocks.assertRateLimit,
}));

vi.mock("./nativeRefresh", () => ({
  NATIVE_SESSION_MS: 90 * 24 * 60 * 60 * 1000,
  NATIVE_ACCESS_SECONDS: 900,
  validRefreshToken: () => true,
  refreshHash: (t: string) => t,
  createNativeRefreshSessionInTransaction: vi.fn(),
  rotateNativeRefreshToken: vi.fn(),
  revokeNativeRefreshSession: vi.fn(),
}));

vi.mock("../db", () => ({
  getDb: vi.fn(async () => ({
    select: (fields: any) => ({
      from: () => ({
        innerJoin: () => ({
          where: () => {
            if ("count" in fields) {
              return Promise.resolve(mocks.countRows);
            }
            return {
              orderBy: () => ({
                limit: () => Promise.resolve(mocks.selectRows),
              }),
            };
          },
        }),
      }),
    }),
    update: () => ({
      set: () => ({
        where: () => {
          mocks.updateWhereCalls++;
          return Promise.resolve([]);
        },
      }),
    }),
  })),
}));

import { registerNativeAuthRoutes } from "./nativeAuth";

describe("native inbox role access (user + admin allowed, owner/reseller rejected)", () => {
  let server: Server;
  let baseUrl = "";

  beforeEach(async () => {
    vi.clearAllMocks();
    mocks.assertAuthenticatedAccess.mockResolvedValue(undefined);
    mocks.assertRateLimit.mockResolvedValue(undefined);
    mocks.selectRows = [
      {
        deliveryId: 99,
        notificationId: 50,
        title: "Agendamento enviado: Cobrança",
        content: "O agendamento \"Cobrança\" foi enviado com sucesso.",
        imageUrl: null,
        priority: "normal",
        createdAt: new Date("2026-12-22T12:00:00Z"),
        isRead: false,
        readAt: null,
      },
    ];
    mocks.countRows = [{ count: 1 }];
    mocks.updateWhereCalls = 0;

    if (!server) {
      const app = express();
      app.use(express.json());
      registerNativeAuthRoutes(app);
      server = app.listen(0, "127.0.0.1");
      await new Promise<void>((resolve) => server.once("listening", resolve));
      const addr = server.address();
      baseUrl = `http://127.0.0.1:${typeof addr === "object" && addr ? addr.port : 0}`;
    }
  });

  it("allows admin with valid tenantId to list and mark their own schedule alerts as read", async () => {
    mocks.authenticateRequest.mockResolvedValue({
      openId: "admin@empresa.com",
      sessionId: "11111111-2222-4333-8444-555555555555",
      user: { id: 7, tenantId: 10, role: "admin" },
    });

    const listRes = await fetch(`${baseUrl}/api/native/auth/inbox?limit=10`, {
      headers: { Authorization: "Bearer valid.token.value" },
    });
    expect(listRes.status).toBe(200);
    const listBody = await listRes.json();
    expect(listBody.unreadCount).toBe(1);
    expect(listBody.data[0].title).toBe("Agendamento enviado: Cobrança");

    const readRes = await fetch(`${baseUrl}/api/native/auth/inbox/read`, {
      method: "POST",
      headers: {
        Authorization: "Bearer valid.token.value",
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ deliveryId: 99 }),
    });
    expect(readRes.status).toBe(200);
    expect(mocks.updateWhereCalls).toBe(1);
  });

  it("allows user with valid tenantId and rejects owner, reseller, and tenantless admin", async () => {
    mocks.authenticateRequest.mockResolvedValue({
      openId: "user@empresa.com",
      sessionId: "11111111-2222-4333-8444-555555555555",
      user: { id: 8, tenantId: 10, role: "user" },
    });
    const userRes = await fetch(`${baseUrl}/api/native/auth/inbox`, {
      headers: { Authorization: "Bearer valid.token.value" },
    });
    expect(userRes.status).toBe(200);

    for (const user of [
      { id: 1, tenantId: null, role: "owner" },
      { id: 2, tenantId: null, role: "reseller" },
      { id: 3, tenantId: null, role: "admin" },
    ]) {
      mocks.authenticateRequest.mockResolvedValue({
        openId: `${user.role}@empresa.com`,
        sessionId: "11111111-2222-4333-8444-555555555555",
        user,
      });
      const listRes = await fetch(`${baseUrl}/api/native/auth/inbox`, {
        headers: { Authorization: "Bearer valid.token.value" },
      });
      expect(listRes.status).toBe(403);

      const readRes = await fetch(`${baseUrl}/api/native/auth/inbox/read`, {
        method: "POST",
        headers: {
          Authorization: "Bearer valid.token.value",
          "Content-Type": "application/json",
        },
        body: JSON.stringify({ deliveryId: 99 }),
      });
      expect(readRes.status).toBe(403);
    }
  });
});
