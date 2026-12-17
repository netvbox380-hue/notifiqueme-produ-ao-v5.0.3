import { randomUUID } from "node:crypto";
import type { Server } from "node:http";
import type { Request } from "express";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { eq, inArray } from "drizzle-orm";
import { getDb } from "../db";
import { users, tenants, authSessions, trustedDevices, adminSecurity, securityEvents, nativeDeviceChallenges, notifications, deliveries } from "../../drizzle/schema";
import { createApp } from "./app";
import { sdk } from "./sdk";
import { hashPassword } from "./password";
import { newRefreshToken, refreshHash } from "./nativeRefresh";
import { ensureSecurityKey } from "./deviceSecurity";

const pgDescribe = process.env.NOTIFIQUEME_TEST_PG_URL ? describe : describe.skip;
pgDescribe("Native authentication HTTP on PostgreSQL", () => {
  let server: Server | undefined;
  let base = "";
  let tenantId = 0;
  const accounts: { id: number; openId: string }[] = [];
  const password = "Ci-password_123";
  const call = async (path: string, body?: object, access?: string, device?: string) => {
    const headers: Record<string,string> = { "Content-Type": "application/json" };
    if (access) headers.Authorization = `Bearer ${access}`;
    if (device) headers["x-native-device"] = device;
    const response = await fetch(base + "/api/native/auth/" + path, {
      method: body === undefined ? "GET" : "POST", headers,
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
    return { status: response.status, cache: response.headers.get("cache-control"), body: await response.json() };
  };
  const login = (index: number) => call("login", { loginId: accounts[index].openId, password });
  beforeAll(async () => {
    if (process.env.NODE_ENV !== "test" || process.env.DATABASE_URL !== process.env.NOTIFIQUEME_TEST_PG_URL) throw new Error("Isolated test database required");
    const db = await getDb();
    const [tenant] = await db.insert(tenants).values({ name: "CI native HTTP", slug: randomUUID() }).returning();
    tenantId = tenant.id;
    for (const role of ["user", "admin", "admin", "owner", "reseller", "user"] as const) {
      const [user] = await db.insert(users).values({ openId: "ci-" + randomUUID(), tenantId: role === "owner" || role === "reseller" ? null : tenantId, role, passwordHash: hashPassword(password) }).returning();
      accounts.push(user);
    }
    const app = await createApp();
    server = app.listen(0, "127.0.0.1");
    await new Promise<void>((resolve, reject) => { server!.once("listening", resolve); server!.once("error", reject); });
    const address = server.address();
    if (!address || typeof address === "string") throw new Error("HTTP port unavailable");
    base = `http://127.0.0.1:${address.port}`;
  }, 30000);
  afterAll(async () => {
    if (server) await new Promise<void>(resolve => server!.close(() => resolve()));
    if (!tenantId) return;
    const db = await getDb();
    const ids = accounts.map(a => a.id);
    if (ids.length) {
      await db.delete(securityEvents).where(inArray(securityEvents.userId, ids));
      await db.delete(authSessions).where(inArray(authSessions.userId, ids));
      await db.delete(users).where(inArray(users.id, ids));
    }
    await db.delete(tenants).where(eq(tenants.id, tenantId));
  }, 30000);

  it("logs in, rotates, revokes on replay, and preserves the web session", async () => {
    const web = await sdk.createSessionToken(accounts[0].openId);
    const first = await login(0);
    expect(first.status).toBe(200);
    expect(first.cache).toContain("no-store");
    expect(first.body.expiresIn).toBe(900);
    const me = await call("me", undefined, first.body.accessToken);
    expect(me.status).toBe(200);
    expect(me.body.user.id).toBe(accounts[0].id);
    expect(me.body.user).not.toHaveProperty("passwordHash");
    expect((await call("me", undefined, web)).status).toBe(401);
    const next = await call("refresh", { refreshToken: first.body.refreshToken });
    expect(next.status).toBe(200);
    expect(next.body.refreshToken).not.toBe(first.body.refreshToken);
    expect((await call("refresh", { refreshToken: first.body.refreshToken })).status).toBe(401);
    expect((await call("me", undefined, next.body.accessToken)).status).toBe(401);
    expect(await sdk.authenticateRequest({ headers: { cookie: `${sdk.COOKIE_NAME}=${web}` } } as Request)).not.toBeNull();
  });

  it("isolates native inbox by authenticated user and tenant", async () => {
    const db = await getDb();
    const tenantTwo = (await db.insert(tenants).values({ name: "CI native inbox isolated", slug: randomUUID() }).returning())[0];
    const first = await login(0);
    const second = await login(5);
    const n1 = (await db.insert(notifications).values({ tenantId, createdBy: accounts[1].id, title: "Private inbox", content: "Only account zero" }).returning())[0];
    const n2 = (await db.insert(notifications).values({ tenantId: tenantTwo.id, createdBy: accounts[1].id, title: "Other tenant", content: "Must not leak" }).returning())[0];
    const d1 = (await db.insert(deliveries).values({ tenantId, notificationId: n1.id, userId: accounts[0].id }).returning())[0];
    const d2 = (await db.insert(deliveries).values({ tenantId, notificationId: n1.id, userId: accounts[5].id }).returning())[0];
    const d3 = (await db.insert(deliveries).values({ tenantId: tenantTwo.id, notificationId: n2.id, userId: accounts[0].id }).returning())[0];
    try {
      const inbox = await call("inbox?limit=10", undefined, first.body.accessToken);
      expect(inbox.status).toBe(200);
      expect(inbox.body.data.map((row: any) => row.deliveryId)).toContain(d1.id);
      expect(inbox.body.data.map((row: any) => row.deliveryId)).not.toContain(d2.id);
      expect(inbox.body.data.map((row: any) => row.deliveryId)).not.toContain(d3.id);
      expect(inbox.body.data[0]).not.toHaveProperty("tenantId");
      expect((await call("inbox?limit=10", undefined, second.body.accessToken)).body.data.map((row: any) => row.deliveryId)).toContain(d2.id);
      expect((await call("inbox?limit=0", undefined, first.body.accessToken)).status).toBe(400);
      expect((await call("inbox", undefined)).status).toBe(401);
      await call("inbox/read", { deliveryId: d2.id }, first.body.accessToken);
      expect((await db.select().from(deliveries).where(eq(deliveries.id, d2.id)))[0].isRead).toBe(false);
      await call("inbox/read", { deliveryId: d1.id }, first.body.accessToken);
      expect((await db.select().from(deliveries).where(eq(deliveries.id, d1.id)))[0].isRead).toBe(true);
      expect((await call("inbox", undefined, first.body.accessToken)).body.unreadCount).toBe(0);
    } finally {
      await db.delete(deliveries).where(inArray(deliveries.id, [d1.id, d2.id, d3.id]));
      await db.delete(notifications).where(inArray(notifications.id, [n1.id, n2.id]));
      await db.delete(tenants).where(eq(tenants.id, tenantTwo.id));
    }
  }, 30000);
  it("supports refresh-only logout and denies a suspended tenant", async () => {
    const issued = await login(0);
    expect(issued.status).toBe(200);
    const db = await getDb();
    await db.update(tenants).set({ status: "suspended" }).where(eq(tenants.id, tenantId));
    try {
      expect((await call("refresh", { refreshToken: issued.body.refreshToken })).status).toBe(403);
      expect((await call("me", undefined, issued.body.accessToken)).status).toBe(403);
    } finally {
      await db.update(tenants).set({ status: "active" }).where(eq(tenants.id, tenantId));
    }
    expect((await call("logout", { refreshToken: issued.body.refreshToken })).status).toBe(200);
    expect((await call("me", undefined, issued.body.accessToken)).status).toBe(401);
  });

  it("consumes an administrative challenge only once under concurrent requests", async () => {
    const challenge = await login(1);
    expect(challenge.status).toBe(200);
    expect(challenge.body.requiresDeviceAuthorization).toBe(true);
    expect(challenge.body.accessToken).toBeUndefined();
    const input = { challengeToken: challenge.body.challengeToken, authorizationKey: challenge.body.authorizationKey };
    const attempts = await Promise.all([call("authorize-device", input), call("authorize-device", input)]);
    expect(attempts.map(x => x.status).sort()).toEqual([200, 401]);
    const issued = attempts.find(x => x.status === 200)!.body;
    const db = await getDb();
    const devices = await db.select().from(trustedDevices).where(eq(trustedDevices.userId, accounts[1].id));
    expect(devices).toHaveLength(1);
    expect(devices[0].tokenHash).toBe(refreshHash(issued.deviceToken));
    expect((await call("me", undefined, issued.accessToken)).status).toBe(401);
    expect((await call("me", undefined, issued.accessToken, issued.deviceToken)).status).toBe(200);
    const anotherChallenge = await login(1);
    const another = await call("authorize-device", { challengeToken: anotherChallenge.body.challengeToken, authorizationKey: input.authorizationKey });
    expect(another.status).toBe(200);
    expect((await call("me", undefined, issued.accessToken, another.body.deviceToken)).status).toBe(401);
    expect((await call("refresh", { refreshToken: issued.refreshToken }, undefined, another.body.deviceToken)).status).toBe(403);
    const rotated = await call("refresh", { refreshToken: issued.refreshToken }, undefined, issued.deviceToken);
    expect(rotated.status).toBe(200);
    await db.update(trustedDevices).set({ revokedAt: new Date() }).where(eq(trustedDevices.id, devices[0].id));
    expect((await call("me", undefined, rotated.body.accessToken, issued.deviceToken)).status).toBe(401);
    expect((await call("refresh", { refreshToken: rotated.body.refreshToken }, undefined, issued.deviceToken)).status).toBe(403);
    expect((await call("me", undefined, another.body.accessToken, another.body.deviceToken)).status).toBe(200);
    await db.update(users).set({ role: "user" }).where(eq(users.id, accounts[1].id));
    try {
      expect((await call("refresh", { refreshToken: rotated.body.refreshToken }, undefined, issued.deviceToken)).status).toBe(403);
      expect((await call("me", undefined, rotated.body.accessToken, issued.deviceToken)).status).toBe(401);
      expect((await call("refresh", { refreshToken: another.body.refreshToken }, undefined, another.body.deviceToken)).status).toBe(200);
    } finally {
      await db.update(users).set({ role: "admin" }).where(eq(users.id, accounts[1].id));
    }
  }, 30000);

  it("preserves the first administrative key under concurrent initialization", async () => {
    const results = await Promise.all(Array.from({ length: 4 }, () => ensureSecurityKey(accounts[2].id)));
    expect(results.filter(x => x.created)).toHaveLength(1);
    const db = await getDb();
    const rows = await db.select().from(adminSecurity).where(eq(adminSecurity.userId, accounts[2].id));
    expect(rows).toHaveLength(1);
    const challenge = await login(2);
    expect(challenge.body.setupRequired).toBe(false);
    await db.update(nativeDeviceChallenges).set({ expiresAt: new Date(Date.now() - 60000) }).where(eq(nativeDeviceChallenges.id, challenge.body.challengeToken));
    expect((await call("authorize-device", { challengeToken: challenge.body.challengeToken, authorizationKey: results.find(x => x.created)!.key })).status).toBe(401);
  }, 30000);

  it("requires device authorization for owner and reseller", async () => {
    for (const index of [3, 4]) {
      const challenge = await login(index);
      expect(challenge.status).toBe(200);
      expect(challenge.body.requiresDeviceAuthorization).toBe(true);
      expect(challenge.body.accessToken).toBeUndefined();
      const issued = await call("authorize-device", { challengeToken: challenge.body.challengeToken, authorizationKey: challenge.body.authorizationKey });
      expect(issued.status).toBe(200);
      expect((await call("me", undefined, issued.body.accessToken)).status).toBe(401);
      const me = await call("me", undefined, issued.body.accessToken, issued.body.deviceToken);
      expect(me.status).toBe(200);
      expect(me.body.user.role).toBe(index === 3 ? "owner" : "reseller");

      // Registration must use the same trusted-device binding and survive token rotation.
      expect((await call("installation/register", {}, issued.body.accessToken)).status).toBe(401);
      const first = await call("installation/register", {}, issued.body.accessToken, issued.body.deviceToken);
      expect(first.status).toBe(200);
      expect(first.body.transportEnabled).toBe(false);
      const rotated = await call("refresh", { refreshToken: issued.body.refreshToken }, undefined, issued.body.deviceToken);
      expect(rotated.status).toBe(200);
      const second = await call("installation/register", {}, rotated.body.accessToken, issued.body.deviceToken);
      expect(second.status).toBe(200);
      expect(second.body.installationId).toBe(first.body.installationId);
      expect((await call("logout", { refreshToken: rotated.body.refreshToken })).status).toBe(200);
      expect((await call("installation/register", {}, rotated.body.accessToken, issued.body.deviceToken)).status).toBe(401);
    }
  }, 30000);

  it("does not promote an unbound session into administrative access", async () => {
    const issued = await login(5);
    expect(issued.status).toBe(200);
    const db = await getDb();
    await db.update(users).set({ role: "admin" }).where(eq(users.id, accounts[5].id));
    try {
      expect((await call("me", undefined, issued.body.accessToken)).status).toBe(401);
      expect((await call("refresh", { refreshToken: issued.body.refreshToken })).status).toBe(403);
    } finally {
      await db.update(users).set({ role: "user" }).where(eq(users.id, accounts[5].id));
    }
  });

  it("serializes logout against concurrent refresh", async () => {
    const issued = await login(0);
    expect(issued.status).toBe(200);
    const [renew, logout] = await Promise.all([
      call("refresh", { refreshToken: issued.body.refreshToken }),
      call("logout", { refreshToken: issued.body.refreshToken }),
    ]);
    expect(logout.status).toBe(200);
    expect([200, 401]).toContain(renew.status);
    expect((await call("me", undefined, issued.body.accessToken)).status).toBe(401);
    if (renew.status === 200) {
      expect((await call("me", undefined, renew.body.accessToken)).status).toBe(401);
      expect((await call("refresh", { refreshToken: renew.body.refreshToken })).status).toBe(401);
    }
  });

  it("registers only the authenticated native session and revokes its registration", async () => {
    const issued = await login(0);
    expect(issued.status).toBe(200);
    const web = await sdk.createSessionToken(accounts[0].openId);
    expect((await call("installation/register", {})).status).toBe(401);
    expect((await call("installation/register", {}, web)).status).toBe(401);
    const registrations = await Promise.all(Array.from({ length: 4 }, () =>
      call("installation/register", { userId: accounts[5].id }, issued.body.accessToken)));
    expect(registrations.every(x => x.status === 200)).toBe(true);
    expect(new Set(registrations.map(x => x.body.installationId)).size).toBe(1);
    expect(registrations[0].body.transportEnabled).toBe(false);
    expect(registrations[0].cache).toContain("no-store");
    const other = await login(5);
    expect(other.status).toBe(200);
    const second = await call("installation/register", {}, other.body.accessToken);
    expect(second.status).toBe(200);
    expect(second.body.installationId).not.toBe(registrations[0].body.installationId);
    const db = await getDb();
    await db.update(tenants).set({ status: "suspended" }).where(eq(tenants.id, tenantId));
    try {
      expect((await call("installation/register", {}, issued.body.accessToken)).status).toBe(403);
      expect((await call("installation/revoke", {}, issued.body.accessToken)).status).toBe(200);
    } finally {
      await db.update(tenants).set({ status: "active" }).where(eq(tenants.id, tenantId));
    }
    expect((await call("installation/register", {}, issued.body.accessToken)).status).toBe(403);
    expect((await call("installation/register", {}, other.body.accessToken)).body.installationId).toBe(second.body.installationId);
    expect((await call("logout", { refreshToken: other.body.refreshToken })).status).toBe(200);
    expect((await call("installation/register", {}, other.body.accessToken)).status).toBe(401);
  }, 30000);

  it("rate limits repeated invalid login attempts", async () => {
    const loginId = "ci-invalid-" + randomUUID();
    for (let i = 0; i < 8; i++) {
      expect((await call("login", { loginId, password })).status).toBe(401);
    }
    const limited = await call("login", { loginId, password });
    expect(limited.status).toBe(429);
    expect(limited.cache).toContain("no-store");
  }, 30000);

  it("recovers refresh over HTTP when client retries same clientRequestId after lost response", async () => {
    const first = await login(0);
    expect(first.status).toBe(200);
    const attemptId = newRefreshToken();

    const rotated = await call("refresh", {
      refreshToken: first.body.refreshToken,
      clientRequestId: attemptId,
    });
    expect(rotated.status).toBe(200);
    expect(rotated.body.refreshToken).not.toBe(first.body.refreshToken);

    // Simulate mobile client never receiving `rotated` and retrying with the exact same pair.
    const retried = await call("refresh", {
      refreshToken: first.body.refreshToken,
      clientRequestId: attemptId,
    });
    expect(retried.status).toBe(200);
    expect(retried.body.refreshToken).toBe(rotated.body.refreshToken);
    expect((await call("me", undefined, retried.body.accessToken)).status).toBe(200);

    // Replay with a wrong/missing clientRequestId must still return 401 and revoke session.
    const replay = await call("refresh", { refreshToken: first.body.refreshToken });
    expect(replay.status).toBe(401);
    expect((await call("me", undefined, retried.body.accessToken)).status).toBe(401);
  }, 30000);
});
