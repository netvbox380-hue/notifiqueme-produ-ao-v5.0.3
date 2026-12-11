import { randomBytes, randomUUID } from "node:crypto";
import { describe, expect, it } from "vitest";
import { eq, inArray } from "drizzle-orm";
import {
  authSessions,
  nativeDeviceChallenges,
  nativeFcmTokens,
  nativeInstallations,
  nativeRefreshTokens,
  resellers,
  tenants,
  trustedDevices,
  users,
} from "../../drizzle/schema";
import { getDb } from "../db";
import { createAuthSession, resetPasswordAndRevokeSessionsInTransaction } from "../_core/authSessions";
import { createNativeRefreshSession } from "../_core/nativeRefresh";
import { createDeviceChallenge, hashToken, matchesDeviceChallengePassword, readDeviceChallenge } from "../_core/deviceSecurity";
import { hashPassword, verifyPassword } from "../_core/password";
import { sdk } from "../_core/sdk";
import { tenantRouter } from "./tenant";
import { resellerRouter } from "./reseller";
import { superAdminRouter } from "./superadmin";
import { authRouter } from "./auth";

const pgDescribe = process.env.NOTIFIQUEME_TEST_PG_URL ? describe : describe.skip;
const expiresAt = () => new Date(Date.now() + 24 * 60 * 60 * 1000);

function callerContext(user: typeof users.$inferSelect, deviceToken: string) {
  return {
    user,
    req: { protocol: "https", headers: {
      cookie: `nm_trusted_device=${deviceToken}`,
      "user-agent": "password-reset-postgres-test",
      "x-forwarded-for": randomBytes(4).toString("hex"),
    } } as any,
    res: { setHeader() {} } as any,
    sessionCookieName: "test-session",
  } as any;
}

async function createTestUser(db: Awaited<ReturnType<typeof getDb>>, ids: { users: number[] }, options: {
  role: "user" | "admin" | "reseller" | "owner";
  tenantId?: number | null;
  createdByAdminId?: number | null;
  loginMethod?: string;
}) {
  const [user] = await db.insert(users).values({
    openId: `ci-password-reset-${randomUUID()}`,
    role: options.role,
    tenantId: options.tenantId ?? null,
    createdByAdminId: options.createdByAdminId ?? null,
    loginMethod: options.loginMethod ?? "external",
    passwordHash: hashPassword("OldPassword-42"),
  }).returning();
  ids.users.push(user.id);
  return user;
}

async function addTrustedDevice(db: Awaited<ReturnType<typeof getDb>>, userId: number) {
  const rawToken = randomBytes(32).toString("base64url");
  await db.insert(trustedDevices).values({
    userId,
    tokenHash: hashToken(rawToken),
    deviceName: "CI authorized device",
  });
  return rawToken;
}

async function seedSessionBundle(db: Awaited<ReturnType<typeof getDb>>, userId: number, tenantId: number | null) {
  const webOne = await createAuthSession(userId, expiresAt());
  const webTwo = await createAuthSession(userId, expiresAt());
  const native = await createNativeRefreshSession(userId);
  const installationId = randomUUID();
  const fcmHash = randomBytes(32).toString("hex");
  await db.insert(nativeInstallations).values({ id: installationId, sessionId: native.session.id });
  await db.insert(nativeFcmTokens).values({
    installationId,
    tokenHash: fcmHash,
    encryptedToken: `ci-encrypted-${randomUUID()}`,
    tenantId,
  });
  return {
    sessionIds: [webOne.id, webTwo.id, native.session.id],
    nativeSessionId: native.session.id,
    installationId,
    fcmHash,
  };
}

async function seedPendingChallenge(db: Awaited<ReturnType<typeof getDb>>, userId: number) {
  const id = randomUUID();
  await db.insert(nativeDeviceChallenges).values({ id, userId, expiresAt: new Date(Date.now() + 600_000) });
  return id;
}

async function expectRevokedBundle(db: Awaited<ReturnType<typeof getDb>>, userId: number, bundle: Awaited<ReturnType<typeof seedSessionBundle>>, challengeId: string) {
  const sessions = await db.select().from(authSessions).where(inArray(authSessions.id, bundle.sessionIds));
  expect(sessions).toHaveLength(3);
  expect(sessions.every(row => row.revokedAt instanceof Date)).toBe(true);

  const [installation] = await db.select().from(nativeInstallations).where(eq(nativeInstallations.id, bundle.installationId));
  expect(installation?.revokedAt).toBeInstanceOf(Date);
  expect(await db.select().from(nativeFcmTokens).where(eq(nativeFcmTokens.tokenHash, bundle.fcmHash))).toHaveLength(0);
  expect(await db.select().from(nativeRefreshTokens).where(eq(nativeRefreshTokens.sessionId, bundle.nativeSessionId))).toHaveLength(1);

  const [challenge] = await db.select().from(nativeDeviceChallenges).where(eq(nativeDeviceChallenges.id, challengeId));
  expect(challenge?.consumedAt).toBeInstanceOf(Date);
  expect(await db.select().from(authSessions).where(eq(authSessions.userId, userId))).toHaveLength(3);
}

pgDescribe("Password resets and session revocation on PostgreSQL", () => {
  it("tenant reset revokes web/native sessions and preserves trusted devices", async () => {
    if (process.env.NODE_ENV !== "test" || process.env.DATABASE_URL !== process.env.NOTIFIQUEME_TEST_PG_URL) {
      throw new Error("Isolated test database required");
    }
    const db = await getDb();
    const ids = { users: [] as number[], tenants: [] as number[], resellers: [] as number[] };
    try {
      const [tenant] = await db.insert(tenants).values({ name: "CI reset tenant", slug: `ci-reset-${randomUUID()}` }).returning();
      ids.tenants.push(tenant.id);
      const admin = await createTestUser(db, ids, { role: "admin", tenantId: tenant.id });
      const target = await createTestUser(db, ids, { role: "user", tenantId: tenant.id, createdByAdminId: admin.id });
      const adminDevice = await addTrustedDevice(db, admin.id);
      await addTrustedDevice(db, target.id);
      const bundle = await seedSessionBundle(db, target.id, tenant.id);
      const challengeId = await seedPendingChallenge(db, target.id);
      const caller = tenantRouter.createCaller(callerContext(admin, adminDevice));

      await expect(caller.resetUserPassword({ id: target.id, password: "NewPassword-42" })).resolves.toEqual({ success: true });

      const [updated] = await db.select().from(users).where(eq(users.id, target.id));
      expect(verifyPassword("NewPassword-42", updated.passwordHash!)).toBe(true);
      expect(updated.loginMethod).toBe("local");
      await expectRevokedBundle(db, target.id, bundle, challengeId);
      expect(await db.select().from(trustedDevices).where(eq(trustedDevices.userId, target.id))).toHaveLength(1);
    } finally {
      if (ids.resellers.length) await db.delete(resellers).where(inArray(resellers.id, ids.resellers));
      if (ids.users.length) await db.delete(users).where(inArray(users.id, ids.users));
      if (ids.tenants.length) await db.delete(tenants).where(inArray(tenants.id, ids.tenants));
    }
  }, 30000);

  it("reseller reset preserves scope and response while revoking sessions and trusted devices", async () => {
    if (process.env.NODE_ENV !== "test" || process.env.DATABASE_URL !== process.env.NOTIFIQUEME_TEST_PG_URL) {
      throw new Error("Isolated test database required");
    }
    const db = await getDb();
    const ids = { users: [] as number[], tenants: [] as number[], resellers: [] as number[] };
    try {
      const actor = await createTestUser(db, ids, { role: "reseller" });
      const [reseller] = await db.insert(resellers).values({ name: "CI reset reseller", slug: `ci-reseller-${randomUUID()}`, userId: actor.id }).returning();
      ids.resellers.push(reseller.id);
      const [tenant] = await db.insert(tenants).values({
        name: "CI reseller reset tenant", slug: `ci-reseller-tenant-${randomUUID()}`, resellerId: reseller.id,
      }).returning();
      ids.tenants.push(tenant.id);
      const target = await createTestUser(db, ids, { role: "admin", tenantId: tenant.id, loginMethod: "external" });
      const actorDevice = await addTrustedDevice(db, actor.id);
      await addTrustedDevice(db, target.id);
      const bundle = await seedSessionBundle(db, target.id, tenant.id);
      const challengeId = await seedPendingChallenge(db, target.id);
      const webChallenge = await createDeviceChallenge(target.id, "authorize", target.passwordHash!);
      const parsedChallenge = await readDeviceChallenge(webChallenge);
      expect(matchesDeviceChallengePassword(parsedChallenge, target.passwordHash)).toBe(true);
      const caller = resellerRouter.createCaller(callerContext(actor, actorDevice));

      await expect(caller.resetAdminPassword({ id: target.id, password: "NewPassword-42" }))
        .resolves.toEqual({ success: true, devicesRevoked: true });

      const [updated] = await db.select().from(users).where(eq(users.id, target.id));
      expect(verifyPassword("NewPassword-42", updated.passwordHash!)).toBe(true);
      expect(updated.loginMethod).toBe("external");
      await expectRevokedBundle(db, target.id, bundle, challengeId);
      expect(await db.select().from(trustedDevices).where(eq(trustedDevices.userId, target.id))).toHaveLength(0);
      expect(matchesDeviceChallengePassword(parsedChallenge, updated.passwordHash)).toBe(false);

      const authCaller = authRouter.createCaller({
        req: { protocol: "https", headers: { "x-forwarded-for": randomBytes(4).toString("hex") } } as any,
        res: { setHeader() {} } as any,
      } as any);
      await expect(authCaller.authorizeDevice({
        challengeToken: webChallenge,
        authorizationKey: "AAAA-BBBB-CCCC-DDDD",
      })).rejects.toMatchObject({ code: "UNAUTHORIZED" });
      expect(await db.select().from(authSessions).where(eq(authSessions.userId, target.id))).toHaveLength(3);
      expect(await db.select().from(trustedDevices).where(eq(trustedDevices.userId, target.id))).toHaveLength(0);
    } finally {
      if (ids.resellers.length) await db.delete(resellers).where(inArray(resellers.id, ids.resellers));
      if (ids.users.length) await db.delete(users).where(inArray(users.id, ids.users));
      if (ids.tenants.length) await db.delete(tenants).where(inArray(tenants.id, ids.tenants));
    }
  }, 30000);

  it("owner reset retains role guard and return contract while supporting reseller targets", async () => {
    if (process.env.NODE_ENV !== "test" || process.env.DATABASE_URL !== process.env.NOTIFIQUEME_TEST_PG_URL) {
      throw new Error("Isolated test database required");
    }
    const db = await getDb();
    const ids = { users: [] as number[], tenants: [] as number[], resellers: [] as number[] };
    try {
      const owner = await createTestUser(db, ids, { role: "owner" });
      const target = await createTestUser(db, ids, { role: "reseller" });
      const ownerDevice = await addTrustedDevice(db, owner.id);
      await addTrustedDevice(db, target.id);
      const bundle = await seedSessionBundle(db, target.id, null);
      const challengeId = await seedPendingChallenge(db, target.id);
      const caller = superAdminRouter.createCaller(callerContext(owner, ownerDevice));

      await expect(caller.resetAdminPassword({ id: target.id, password: "NewPassword-42" }))
        .resolves.toEqual({ success: true, devicesRevoked: true });

      const [updated] = await db.select().from(users).where(eq(users.id, target.id));
      expect(verifyPassword("NewPassword-42", updated.passwordHash!)).toBe(true);
      expect(updated.loginMethod).toBe("external");
      await expectRevokedBundle(db, target.id, bundle, challengeId);
      expect(await db.select().from(trustedDevices).where(eq(trustedDevices.userId, target.id))).toHaveLength(0);
      await expect(caller.resetAdminPassword({ id: owner.id, password: "NewPassword-42" }))
        .rejects.toMatchObject({ code: "NOT_FOUND" });
    } finally {
      if (ids.resellers.length) await db.delete(resellers).where(inArray(resellers.id, ids.resellers));
      if (ids.users.length) await db.delete(users).where(inArray(users.id, ids.users));
      if (ids.tenants.length) await db.delete(tenants).where(inArray(tenants.id, ids.tenants));
    }
  }, 30000);

  it("rolls back password, sessions, refresh, installation, FCM, challenges and devices on failure", async () => {
    if (process.env.NODE_ENV !== "test" || process.env.DATABASE_URL !== process.env.NOTIFIQUEME_TEST_PG_URL) {
      throw new Error("Isolated test database required");
    }
    const db = await getDb();
    const ids = { users: [] as number[], tenants: [] as number[], resellers: [] as number[] };
    try {
      const [tenant] = await db.insert(tenants).values({ name: "CI rollback tenant", slug: `ci-rollback-${randomUUID()}` }).returning();
      ids.tenants.push(tenant.id);
      const target = await createTestUser(db, ids, { role: "admin", tenantId: tenant.id });
      await addTrustedDevice(db, target.id);
      const bundle = await seedSessionBundle(db, target.id, tenant.id);
      const challengeId = await seedPendingChallenge(db, target.id);
      const oldPasswordHash = target.passwordHash;

      await expect(db.transaction(async tx => {
        await resetPasswordAndRevokeSessionsInTransaction(tx, target.id, async sessionTx => {
          await sessionTx.update(users).set({ passwordHash: hashPassword("NewPassword-42") })
            .where(eq(users.id, target.id));
        });
        await tx.delete(trustedDevices).where(eq(trustedDevices.userId, target.id));
        throw new Error("forced rollback after reset writes");
      })).rejects.toThrow("forced rollback after reset writes");

      const [restored] = await db.select().from(users).where(eq(users.id, target.id));
      expect(restored.passwordHash).toBe(oldPasswordHash);
      const sessions = await db.select().from(authSessions).where(inArray(authSessions.id, bundle.sessionIds));
      expect(sessions.every(row => row.revokedAt === null)).toBe(true);
      const [installation] = await db.select().from(nativeInstallations).where(eq(nativeInstallations.id, bundle.installationId));
      expect(installation?.revokedAt).toBeNull();
      expect(await db.select().from(nativeFcmTokens).where(eq(nativeFcmTokens.tokenHash, bundle.fcmHash))).toHaveLength(1);
      expect(await db.select().from(nativeRefreshTokens).where(eq(nativeRefreshTokens.sessionId, bundle.nativeSessionId))).toHaveLength(1);
      const [challenge] = await db.select().from(nativeDeviceChallenges).where(eq(nativeDeviceChallenges.id, challengeId));
      expect(challenge?.consumedAt).toBeNull();
      expect(await db.select().from(trustedDevices).where(eq(trustedDevices.userId, target.id))).toHaveLength(1);
    } finally {
      if (ids.resellers.length) await db.delete(resellers).where(inArray(resellers.id, ids.resellers));
      if (ids.users.length) await db.delete(users).where(inArray(users.id, ids.users));
      if (ids.tenants.length) await db.delete(tenants).where(inArray(tenants.id, ids.tenants));
    }
  }, 30000);

  it("admits web sessions only for the exact validated password version and rolls back pre-session device writes", async () => {
    if (process.env.NODE_ENV !== "test" || process.env.DATABASE_URL !== process.env.NOTIFIQUEME_TEST_PG_URL) {
      throw new Error("Isolated test database required");
    }
    const db = await getDb();
    const ids = { users: [] as number[], tenants: [] as number[], resellers: [] as number[] };
    try {
      const [tenant] = await db.insert(tenants).values({ name: "CI login admission tenant", slug: `ci-login-${randomUUID()}` }).returning();
      ids.tenants.push(tenant.id);
      const target = await createTestUser(db, ids, { role: "admin", tenantId: tenant.id });
      const oldPasswordHash = target.passwordHash!;
      const tokenHashBeforeCreate = randomBytes(32).toString("hex");

      await expect(sdk.createSessionToken(target.openId, {
        expectedUserId: target.id,
        expectedPasswordHash: oldPasswordHash,
        beforeCreate: async tx => {
          await tx.insert(trustedDevices).values({ userId: target.id, tokenHash: tokenHashBeforeCreate, deviceName: "must rollback" });
          throw new Error("forced admission rollback");
        },
      })).rejects.toThrow("forced admission rollback");
      expect(await db.select().from(authSessions).where(eq(authSessions.userId, target.id))).toHaveLength(0);
      expect(await db.select().from(trustedDevices).where(eq(trustedDevices.tokenHash, tokenHashBeforeCreate))).toHaveLength(0);

      await db.update(users).set({ passwordHash: hashPassword("NewPassword-42") }).where(eq(users.id, target.id));
      await expect(sdk.createSessionToken(target.openId, {
        expectedUserId: target.id,
        expectedPasswordHash: oldPasswordHash,
      })).rejects.toMatchObject({ code: "SESSION_CREDENTIAL_MISMATCH" });
      expect(await db.select().from(authSessions).where(eq(authSessions.userId, target.id))).toHaveLength(0);
    } finally {
      if (ids.resellers.length) await db.delete(resellers).where(inArray(resellers.id, ids.resellers));
      if (ids.users.length) await db.delete(users).where(inArray(users.id, ids.users));
      if (ids.tenants.length) await db.delete(tenants).where(inArray(tenants.id, ids.tenants));
    }
  }, 30000);
});
