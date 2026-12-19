import { randomBytes, randomUUID } from "node:crypto";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { eq, inArray } from "drizzle-orm";
import { authSessions, nativeInstallations, nativeFcmTokens, users, tenants, deliveries, notifications } from "../../drizzle/schema";
import { getDb } from "../db";
import { createAuthSession, revokeAuthSession } from "./authSessions";
import { createNativeRefreshSession, revokeNativeRefreshSession, rotateNativeRefreshToken } from "./nativeRefresh";
import { registerNativeInstallation, revokeNativeInstallation, bindNativeFcmToken, unbindNativeFcmToken } from "./nativeInstallations";
import { decryptFcmToken, fcmTokenHash } from "./nativeFcmVault";
import { listNativeDispatchCandidates, admitNativeDispatch, pruneNativeDispatchCredential } from "./nativeFcmAdmission";

const pgDescribe = process.env.NOTIFIQUEME_TEST_PG_URL ? describe : describe.skip;
pgDescribe("Native installation persistence on PostgreSQL", () => {
  const ids: number[] = [];
  const tenantIds: number[] = [];
  beforeAll(async () => {
    if (process.env.NODE_ENV !== "test" || process.env.DATABASE_URL !== process.env.NOTIFIQUEME_TEST_PG_URL)
      throw new Error("Isolated test database required");
    const db = await getDb();
    for (let i = 0; i < 2; i++) {
      const [tenant] = await db.insert(tenants).values({ name: "CI installation", slug: randomUUID() }).returning();
      tenantIds.push(tenant.id);
      const [user] = await db.insert(users).values({ openId: randomUUID(), tenantId: tenant.id, role: "user" }).returning();
      ids.push(user.id);
    }
  }, 30000);
  afterAll(async () => {
    const db = await getDb();
    if (ids.length) {
      await db.delete(authSessions).where(inArray(authSessions.userId, ids));
      await db.delete(users).where(inArray(users.id, ids));
    }
    if (tenantIds.length) await db.delete(tenants).where(inArray(tenants.id, tenantIds));
  }, 30000);

  it("serializes eight registrations for one session into one row", async () => {
    const { session } = await createNativeRefreshSession(ids[0]);
    const rows = await Promise.all(Array.from({ length: 8 }, () => registerNativeInstallation(session.id, ids[0])));
    expect(rows.every(Boolean)).toBe(true);
    expect(new Set(rows.map(row => row?.id)).size).toBe(1);
    const db = await getDb();
    expect(await db.select().from(nativeInstallations).where(eq(nativeInstallations.sessionId, session.id))).toHaveLength(1);
  }, 30000);

  it("rejects another account, web sessions, expired sessions and revoked sessions", async () => {
    const { session } = await createNativeRefreshSession(ids[0]);
    expect(await registerNativeInstallation(session.id, ids[1])).toBeNull();
    expect(await revokeNativeInstallation(session.id, ids[1])).toBe(false);
    const web = await createAuthSession(ids[0], new Date(Date.now() + 600000));
    expect(await registerNativeInstallation(web.id, ids[0])).toBeNull();
    const expired = await createNativeRefreshSession(ids[0]);
    const db = await getDb();
    await db.update(authSessions).set({ expiresAt: new Date(Date.now() - 60000) }).where(eq(authSessions.id, expired.session.id));
    expect(await registerNativeInstallation(expired.session.id, ids[0])).toBeNull();
    await revokeAuthSession(session.id, ids[0]);
    expect(await registerNativeInstallation(session.id, ids[0])).toBeNull();
  });

  it("does not reactivate revoked registrations and cascades session deletion", async () => {
    const { session } = await createNativeRefreshSession(ids[0]);
    const first = await registerNativeInstallation(session.id, ids[0]);
    expect(first).not.toBeNull();
    expect(await revokeNativeInstallation(session.id, ids[0])).toBe(true);
    expect(await revokeNativeInstallation(session.id, ids[0])).toBe(true);
    expect(await registerNativeInstallation(session.id, ids[0])).toBeNull();
    const next = await createNativeRefreshSession(ids[0]);
    const second = await registerNativeInstallation(next.session.id, ids[0]);
    expect(second?.id).toBeDefined();
    expect(second?.id).not.toBe(first?.id);
    const db = await getDb();
    await db.delete(authSessions).where(eq(authSessions.id, session.id));
    expect(await db.select().from(nativeInstallations).where(eq(nativeInstallations.sessionId, session.id))).toHaveLength(0);
    expect(await registerNativeInstallation(next.session.id, ids[0])).not.toBeNull();
  });
  it("binds encrypted tokens uniquely, rotates and removes credentials on revocation", async () => {
    const key = randomBytes(32);
    const token = "ci:" + randomUUID();
    const first = await createNativeRefreshSession(ids[0]);
    const second = await createNativeRefreshSession(ids[1]);
    const allow = async () => true;
    expect(await bindNativeFcmToken(first.session.id, ids[0], token, key, allow)).toBe("denied");
    const a = (await registerNativeInstallation(first.session.id, ids[0]))!;
    const b = (await registerNativeInstallation(second.session.id, ids[1]))!;
    expect(await bindNativeFcmToken(first.session.id, ids[1], token, key, allow)).toBe("denied");
    expect(await bindNativeFcmToken(first.session.id, ids[0], token, key, async () => false)).toBe("denied");
    const results = await Promise.all([
      bindNativeFcmToken(first.session.id, ids[0], token, key, allow),
      bindNativeFcmToken(second.session.id, ids[1], token, key, allow),
    ]);
    expect(results.sort()).toEqual(["bound", "conflict"]);
    const db = await getDb();
    const [row] = await db.select().from(nativeFcmTokens).where(eq(nativeFcmTokens.tokenHash, fcmTokenHash(token)));
    expect(row.encryptedToken).not.toContain(token);
    expect(decryptFcmToken(row.encryptedToken, row.installationId, key)).toBe(token);
    expect(row.tenantId).toBe(row.installationId === a.id ? tenantIds[0] : tenantIds[1]);
    const winner = row.installationId === a.id ? first.session : second.session;
    const loser = row.installationId === a.id ? b : a;
    const replacement = "ci:" + randomUUID();
    expect(await bindNativeFcmToken(winner.id, winner.userId, replacement, key, allow)).toBe("bound");
    expect(await db.select().from(nativeFcmTokens).where(eq(nativeFcmTokens.tokenHash, fcmTokenHash(token)))).toHaveLength(0);
    expect(await db.select().from(nativeFcmTokens).where(eq(nativeFcmTokens.installationId, loser.id))).toHaveLength(0);
    expect(await revokeNativeInstallation(winner.id, winner.userId)).toBe(true);
    expect(await db.select().from(nativeFcmTokens).where(eq(nativeFcmTokens.tokenHash, fcmTokenHash(replacement)))).toHaveLength(0);
    expect(await bindNativeFcmToken(winner.id, winner.userId, replacement, key, allow)).toBe("denied");
  }, 30000);


  it("unbinds the provider token without revoking the installation and permits later rebind", async () => {
    const db = await getDb();
    const key = randomBytes(32);
    const { session } = await createNativeRefreshSession(ids[0]);
    const installation = (await registerNativeInstallation(session.id, ids[0]))!;
    const token = "ci-unbind:" + randomUUID();
    expect(await bindNativeFcmToken(session.id, ids[0], token, key, async () => true)).toBe("bound");
    expect(await unbindNativeFcmToken(session.id, ids[0], async () => false)).toBe("denied");
    expect(await db.select().from(nativeFcmTokens).where(eq(nativeFcmTokens.installationId, installation.id))).toHaveLength(1);
    expect(await unbindNativeFcmToken(session.id, ids[0], async () => true)).toBe("unbound");
    const [stillActive] = await db.select().from(nativeInstallations).where(eq(nativeInstallations.id, installation.id));
    expect(stillActive.revokedAt).toBeNull();
    expect(await db.select().from(nativeFcmTokens).where(eq(nativeFcmTokens.installationId, installation.id))).toHaveLength(0);
    expect(await bindNativeFcmToken(session.id, ids[0], "ci-rebind:" + randomUUID(), key, async () => true)).toBe("bound");
  }, 30000);
  it("releases the FCM token claim atomically on native logout and general session revocation", async () => {
    const db = await getDb();
    const key = randomBytes(32);
    const firstToken = "ci:" + randomUUID();
    const first = await createNativeRefreshSession(ids[0]);
    const firstInstallation = (await registerNativeInstallation(first.session.id, ids[0]))!;
    expect(await bindNativeFcmToken(first.session.id, ids[0], firstToken, key, async () => true)).toBe("bound");

    expect(await revokeNativeRefreshSession(first.refreshToken)).toBe(true);
    const [revokedInstallation] = await db.select().from(nativeInstallations)
      .where(eq(nativeInstallations.id, firstInstallation.id));
    expect(revokedInstallation.revokedAt).toBeInstanceOf(Date);
    expect(await db.select().from(nativeFcmTokens)
      .where(eq(nativeFcmTokens.tokenHash, fcmTokenHash(firstToken)))).toHaveLength(0);

    const secondToken = "ci:" + randomUUID();
    const second = await createNativeRefreshSession(ids[0]);
    const secondInstallation = (await registerNativeInstallation(second.session.id, ids[0]))!;
    expect(await bindNativeFcmToken(second.session.id, ids[0], firstToken, key, async () => true)).toBe("bound");
    expect(await bindNativeFcmToken(second.session.id, ids[0], secondToken, key, async () => true)).toBe("bound");

    expect(await revokeAuthSession(second.session.id, ids[0])).toBe(true);
    const [secondRevoked] = await db.select().from(nativeInstallations)
      .where(eq(nativeInstallations.id, secondInstallation.id));
    expect(secondRevoked.revokedAt).toBeInstanceOf(Date);
    expect(await db.select().from(nativeFcmTokens)
      .where(eq(nativeFcmTokens.installationId, secondInstallation.id))).toHaveLength(0);
  }, 30000);


  it("releases the FCM token claim when refresh-token replay revokes a native session", async () => {
    const db = await getDb();
    const key = randomBytes(32);
    const token = "ci:" + randomUUID();
    const issued = await createNativeRefreshSession(ids[0]);
    const installation = (await registerNativeInstallation(issued.session.id, ids[0]))!;
    expect(await bindNativeFcmToken(issued.session.id, ids[0], token, key, async () => true)).toBe("bound");
    const rotated = await rotateNativeRefreshToken(issued.refreshToken, async () => true);
    expect(rotated).not.toBeNull();
    expect(await rotateNativeRefreshToken(issued.refreshToken, async () => true)).toBeNull();
    const [revoked] = await db.select().from(nativeInstallations)
      .where(eq(nativeInstallations.id, installation.id));
    expect(revoked.revokedAt).toBeInstanceOf(Date);
    expect(await db.select().from(nativeFcmTokens)
      .where(eq(nativeFcmTokens.installationId, installation.id))).toHaveLength(0);
  }, 30000);

  it("pins the token to its original tenant and rejects legacy unscoped credentials", async () => {
    const key = randomBytes(32);
    const { session } = await createNativeRefreshSession(ids[0]);
    const registration = (await registerNativeInstallation(session.id, ids[0]))!;
    const token = "ci:" + randomUUID();
    const allow = async () => true;
    const db = await getDb();
    expect(await bindNativeFcmToken(session.id, ids[0], token, key, allow)).toBe("bound");
    try {
      await db.update(users).set({ tenantId: tenantIds[1] }).where(eq(users.id, ids[0]));
      expect(await bindNativeFcmToken(session.id, ids[0], "ci:" + randomUUID(), key, allow)).toBe("denied");
      const [row] = await db.select().from(nativeFcmTokens).where(eq(nativeFcmTokens.installationId, registration.id));
      expect(row.tenantId).toBe(tenantIds[0]);
      expect(row.tokenHash).toBe(fcmTokenHash(token));
      await db.update(users).set({ tenantId: tenantIds[0] }).where(eq(users.id, ids[0]));
      await db.update(nativeFcmTokens).set({ tenantId: null }).where(eq(nativeFcmTokens.installationId, registration.id));
      expect(await bindNativeFcmToken(session.id, ids[0], token, key, allow)).toBe("denied");
      await revokeNativeInstallation(session.id, ids[0]);
      const next = await createNativeRefreshSession(ids[0]);
      await registerNativeInstallation(next.session.id, ids[0]);
      expect(await bindNativeFcmToken(next.session.id, ids[0], "ci:" + randomUUID(), key, allow)).toBe("bound");
    } finally {
      await db.update(users).set({ tenantId: tenantIds[0] }).where(eq(users.id, ids[0]));
    }
  }, 30000);

  it("admits only current unread deliveries and prunes only the exact rejected credential", async () => {
    const db = await getDb();
    const key = randomBytes(32);
    const { session } = await createNativeRefreshSession(ids[0]);
    const installation = (await registerNativeInstallation(session.id, ids[0]))!;
    const [notification] = await db.insert(notifications).values({
      tenantId: tenantIds[0], createdBy: ids[0], title: "CI admission", content: "CI admission",
    }).returning();
    const scope = { tenantId: tenantIds[0], notificationId: notification.id, userIds: [ids[0], ids[1]] };
    const allow = async () => true;
    const token = "ci:" + randomUUID();
    try {
      expect(await bindNativeFcmToken(session.id, ids[0], token, key, allow)).toBe("bound");
      expect(await admitNativeDispatch(scope, installation.id)).toBeNull();
      const [delivery] = await db.insert(deliveries).values({
        tenantId: scope.tenantId, notificationId: scope.notificationId, userId: ids[0], isRead: false,
      }).returning();
      expect(await listNativeDispatchCandidates(scope)).toContainEqual({ installationId: installation.id, userId: ids[0] });
      const initial = (await admitNativeDispatch(scope, installation.id))!;
      expect(initial.tokenHash).toBe(fcmTokenHash(token));
      expect(await admitNativeDispatch({ ...scope, tenantId: tenantIds[1] }, installation.id)).toBeNull();
      await db.update(deliveries).set({ isRead: true }).where(eq(deliveries.id, delivery.id));
      expect(await admitNativeDispatch(scope, installation.id)).toBeNull();
      await db.update(deliveries).set({ isRead: false }).where(eq(deliveries.id, delivery.id));
      await db.update(tenants).set({ status: "suspended" }).where(eq(tenants.id, scope.tenantId));
      expect(await admitNativeDispatch(scope, installation.id)).toBeNull();
      await db.update(tenants).set({ status: "active" }).where(eq(tenants.id, scope.tenantId));
      await db.update(users).set({ role: "admin" }).where(eq(users.id, ids[0]));
      expect(await admitNativeDispatch(scope, installation.id)).toBeNull();
      await db.update(users).set({ role: "user", tenantId: tenantIds[1] }).where(eq(users.id, ids[0]));
      expect(await admitNativeDispatch(scope, installation.id)).toBeNull();
      await db.update(users).set({ tenantId: tenantIds[0] }).where(eq(users.id, ids[0]));
      expect(await bindNativeFcmToken(session.id, ids[0], token, key, allow)).toBe("bound");
      expect(await pruneNativeDispatchCredential(initial)).toBe(false);
      const current = (await admitNativeDispatch(scope, installation.id))!;
      expect(current.encryptedToken).not.toBe(initial.encryptedToken);
      await revokeAuthSession(session.id, ids[0]);
      expect(await admitNativeDispatch(scope, installation.id)).toBeNull();
      // Session revocation already removed the credential atomically; a delayed prune is a no-op.
      expect(await pruneNativeDispatchCredential(current)).toBe(false);
    } finally {
      await db.update(users).set({ role: "user", tenantId: tenantIds[0] }).where(eq(users.id, ids[0]));
      await db.update(tenants).set({ status: "active" }).where(eq(tenants.id, scope.tenantId));
      await db.delete(deliveries).where(eq(deliveries.notificationId, notification.id));
      await db.delete(notifications).where(eq(notifications.id, notification.id));
    }
  }, 30000);


  it("serializes token binding against concurrent installation revocation and logout", async () => {
    const db = await getDb();
    const key = randomBytes(32);

    // Either binding commits first and revocation removes its token, or
    // revocation commits first and binding is denied. No credential may survive.
    const explicit = await createNativeRefreshSession(ids[0]);
    const explicitInstallation = (await registerNativeInstallation(explicit.session.id, ids[0]))!;
    const explicitRace = await Promise.all([
      bindNativeFcmToken(explicit.session.id, ids[0], "ci:" + randomUUID(), key, async () => true),
      revokeNativeInstallation(explicit.session.id, ids[0]),
    ]);
    expect(explicitRace[1]).toBe(true);
    expect(["bound", "denied"]).toContain(explicitRace[0]);
    const [explicitRow] = await db.select().from(nativeInstallations)
      .where(eq(nativeInstallations.id, explicitInstallation.id));
    expect(explicitRow.revokedAt).toBeInstanceOf(Date);
    expect(await db.select().from(nativeFcmTokens)
      .where(eq(nativeFcmTokens.installationId, explicitInstallation.id))).toHaveLength(0);

    const logout = await createNativeRefreshSession(ids[0]);
    const logoutInstallation = (await registerNativeInstallation(logout.session.id, ids[0]))!;
    const logoutRace = await Promise.all([
      bindNativeFcmToken(logout.session.id, ids[0], "ci:" + randomUUID(), key, async () => true),
      revokeAuthSession(logout.session.id, ids[0]),
    ]);
    expect(logoutRace[1]).toBe(true);
    expect(["bound", "denied"]).toContain(logoutRace[0]);
    const [logoutRow] = await db.select().from(nativeInstallations)
      .where(eq(nativeInstallations.id, logoutInstallation.id));
    expect(logoutRow.revokedAt).toBeInstanceOf(Date);
    expect(await db.select().from(nativeFcmTokens)
      .where(eq(nativeFcmTokens.installationId, logoutInstallation.id))).toHaveLength(0);
  }, 30000);

  it("reports exact sanitized bindNativeFcmToken diagnostic reasons without leaking FCM tokens", async () => {
    const db = await getDb();
    const key = randomBytes(32);
    const token = "ci-diag:" + randomUUID();
    const diags: Array<{ reason: string; userId: number; tenantId?: number | null }> = [];
    const onDiag = (d: any) => diags.push(d);

    const s1 = await createNativeRefreshSession(ids[0]);
    expect(await bindNativeFcmToken(s1.session.id, ids[0], token, key, async () => true, onDiag)).toBe("denied");
    expect(diags.at(-1)).toMatchObject({ reason: "installation_not_found", userId: ids[0] });

    await registerNativeInstallation(s1.session.id, ids[0]);
    expect(await bindNativeFcmToken(s1.session.id, ids[0], token, key, async () => false, onDiag)).toBe("denied");
    expect(diags.at(-1)).toMatchObject({ reason: "authorize_denied", userId: ids[0] });

    // Tenant suspended -> tenant_inactive_or_expired
    await db.update(tenants).set({ status: "suspended" }).where(eq(tenants.id, tenantIds[0]));
    try {
      expect(await bindNativeFcmToken(s1.session.id, ids[0], token, key, async () => true, onDiag)).toBe("denied");
      expect(diags.at(-1)).toMatchObject({ reason: "tenant_inactive_or_expired", userId: ids[0], tenantId: tenantIds[0] });
    } finally {
      await db.update(tenants).set({ status: "active" }).where(eq(tenants.id, tenantIds[0]));
    }

    // User without tenant -> user_without_tenant
    const [tenantless] = await db.insert(users).values({
      openId: `ci-notenant-${randomUUID()}`,
      role: "owner",
      tenantId: null,
    }).returning();
    try {
      const sOwner = await createNativeRefreshSession(tenantless.id);
      await registerNativeInstallation(sOwner.session.id, tenantless.id);
      expect(await bindNativeFcmToken(sOwner.session.id, tenantless.id, token, key, async () => true, onDiag)).toBe("denied");
      expect(diags.at(-1)).toMatchObject({ reason: "user_without_tenant", userId: tenantless.id, tenantId: null });
      await db.delete(authSessions).where(eq(authSessions.userId, tenantless.id));
    } finally {
      await db.delete(users).where(eq(users.id, tenantless.id));
    }

    // Bound -> installation_revoked
    expect(await bindNativeFcmToken(s1.session.id, ids[0], token, key, async () => true, onDiag)).toBe("bound");
    expect(diags.at(-1)).toMatchObject({ reason: "bound", userId: ids[0], tenantId: tenantIds[0] });
    await revokeNativeInstallation(s1.session.id, ids[0]);
    expect(await bindNativeFcmToken(s1.session.id, ids[0], token, key, async () => true, onDiag)).toBe("denied");
    expect(diags.at(-1)).toMatchObject({ reason: "installation_revoked", userId: ids[0] });

    expect(JSON.stringify(diags)).not.toContain(token);
  }, 30000);

});
