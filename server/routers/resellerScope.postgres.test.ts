import { randomBytes, randomUUID } from "node:crypto";
import { describe, expect, it } from "vitest";
import { inArray } from "drizzle-orm";
import { getDb } from "../db";
import type { User } from "../../drizzle/schema";
import { resellers, tenants, trustedDevices, users } from "../../drizzle/schema";
import { hashToken } from "../_core/deviceSecurity";
import { billingRouter } from "./billing";
import { notificationsRouter } from "./notifications";
import { resellerRouter } from "./reseller";
import { superAdminRouter } from "./superadmin";
import { tenantRouter } from "./tenant";

const pgDescribe = process.env.NOTIFIQUEME_TEST_PG_URL ? describe : describe.skip;

function callerFor<T extends { createCaller: (ctx: any) => any }>(router: T, user: User, deviceToken: string) {
  return router.createCaller({
    user,
    req: {
      protocol: "https",
      headers: { cookie: `nm_trusted_device=${deviceToken}` },
    } as any,
    res: { setHeader() {} } as any,
    sessionCookieName: "test-session",
  });
}

pgDescribe("OWNER and RESELLER scope isolation on PostgreSQL", () => {
  it("keeps reseller tenants, admins, billing and outbox inside the authorized scope", async () => {
    if (
      process.env.NODE_ENV !== "test" ||
      process.env.DATABASE_URL !== process.env.NOTIFIQUEME_TEST_PG_URL
    ) {
      throw new Error("Isolated test database required");
    }

    const db = await getDb();
    const tenantIds: number[] = [];
    const userIds: number[] = [];
    const resellerIds: number[] = [];

    const trusted = async (userId: number) => {
      const token = randomBytes(32).toString("base64url");
      await db.insert(trustedDevices).values({
        userId,
        tokenHash: hashToken(token),
        deviceName: "CI scope authorized device",
      });
      return token;
    };

    try {
      const [owner] = await db.insert(users).values({
        openId: `ci-scope-owner-${randomUUID()}`,
        role: "owner",
        tenantId: null,
        name: "Owner CI",
      }).returning();
      userIds.push(owner.id);

      const [resellerUserA] = await db.insert(users).values({
        openId: `ci-scope-reseller-a-${randomUUID()}`,
        role: "reseller",
        tenantId: null,
        name: "Revenda A",
      }).returning();
      userIds.push(resellerUserA.id);
      const [resellerUserB] = await db.insert(users).values({
        openId: `ci-scope-reseller-b-${randomUUID()}`,
        role: "reseller",
        tenantId: null,
        name: "Revenda B",
      }).returning();
      userIds.push(resellerUserB.id);

      const [resellerA] = await db.insert(resellers).values({
        name: "Revenda A",
        slug: `ci-scope-a-${randomUUID()}`,
        userId: resellerUserA.id,
      }).returning();
      resellerIds.push(resellerA.id);
      const [resellerB] = await db.insert(resellers).values({
        name: "Revenda B",
        slug: `ci-scope-b-${randomUUID()}`,
        userId: resellerUserB.id,
      }).returning();
      resellerIds.push(resellerB.id);

      const [tenantA1] = await db.insert(tenants).values({
        name: "Tenant A1",
        slug: `ci-scope-tenant-a1-${randomUUID()}`,
        resellerId: resellerA.id,
        status: "active",
      }).returning();
      const [tenantA2] = await db.insert(tenants).values({
        name: "Tenant A2",
        slug: `ci-scope-tenant-a2-${randomUUID()}`,
        resellerId: resellerA.id,
        status: "active",
      }).returning();
      const [tenantB1] = await db.insert(tenants).values({
        name: "Tenant B1",
        slug: `ci-scope-tenant-b1-${randomUUID()}`,
        resellerId: resellerB.id,
        status: "active",
      }).returning();
      tenantIds.push(tenantA1.id, tenantA2.id, tenantB1.id);

      const [adminB1] = await db.insert(users).values({
        openId: `ci-scope-admin-b1-${randomUUID()}`,
        role: "admin",
        tenantId: tenantB1.id,
        name: "Admin B1",
      }).returning();
      userIds.push(adminB1.id);

      const deviceOwner = await trusted(owner.id);
      const deviceA = await trusted(resellerUserA.id);
      const deviceB = await trusted(resellerUserB.id);
      const deviceAdminB = await trusted(adminB1.id);

      const ownerApi = callerFor(superAdminRouter, owner, deviceOwner);
      const resellerApiA = callerFor(resellerRouter, resellerUserA, deviceA);
      const resellerApiB = callerFor(resellerRouter, resellerUserB, deviceB);
      const billingB = callerFor(billingRouter, adminB1, deviceAdminB);
      const notificationsA = callerFor(notificationsRouter, resellerUserA, deviceA);

      // Listing and metrics never cross the reseller boundary.
      const listedA = await resellerApiA.listTenants();
      expect(listedA.map((row) => row.id).sort()).toEqual([tenantA1.id, tenantA2.id].sort());
      const listedB = await resellerApiB.listTenants();
      expect(listedB.map((row) => row.id)).toEqual([tenantB1.id]);
      expect((await resellerApiA.getStats()).totalTenants).toBe(2);
      expect((await resellerApiB.getStats()).totalTenants).toBe(1);

      // Every mutation on a foreign tenant is rejected before writing.
      await expect(resellerApiA.updateTenant({ id: tenantB1.id, name: "Invadido" })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(resellerApiA.setExpiryDate({ id: tenantB1.id, expiresAt: null })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(resellerApiA.deleteTenant(tenantB1.id)).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(resellerApiA.renewSubscription({ tenantId: tenantB1.id, months: 1 })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(resellerApiA.createAdmin({
        name: "Invasor",
        tenantId: tenantB1.id,
        loginId: `ci-scope-invader-${randomUUID().slice(0, 8)}`,
        password: "AdminPassword-42",
      })).rejects.toMatchObject({ code: "FORBIDDEN" });

      // A reseller cannot operate admins of another reseller either.
      const createdAdmin = await resellerApiA.createAdmin({
        name: "Admin A1",
        tenantId: tenantA1.id,
        loginId: `ci-scope-admin-a1-${randomUUID().slice(0, 8)}`,
        password: "AdminPassword-42",
        email: `admin-a1-${randomUUID()}@example.com`,
      });
      expect(createdAdmin.success).toBe(true);
      expect(createdAdmin.authorizationKey).toBeTruthy();
      const adminA1Id = createdAdmin.userId;
      userIds.push(adminA1Id);
      expect((await resellerApiA.listAdmins()).map((row) => row.id)).toContain(adminA1Id);
      expect((await resellerApiB.listAdmins()).map((row) => row.id)).not.toContain(adminA1Id);

      await expect(resellerApiB.updateAdmin({ id: adminA1Id, name: "Sequestrado" })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(resellerApiB.resetAdminPassword({ id: adminA1Id, password: "OtherPassword-42" })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(resellerApiB.deleteAdmin(adminA1Id)).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(resellerApiA.updateAdmin({ id: adminB1.id, name: "Sequestrado" })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(resellerApiA.deleteAdmin(adminB1.id)).rejects.toMatchObject({ code: "FORBIDDEN" });

      // Tenant creation keeps slug integrity and normalization.
      await expect(resellerApiA.createTenant({
        name: "Duplicado",
        slug: tenantB1.slug,
        plan: "basic",
        months: 1,
      })).rejects.toMatchObject({ code: "CONFLICT" });
      await expect(resellerApiA.createTenant({
        name: "Inválido",
        slug: "###",
        plan: "basic",
        months: 1,
      })).rejects.toMatchObject({ code: "BAD_REQUEST" });
      const createdTenant = await resellerApiA.createTenant({
        name: "Nova Loja",
        slug: `  Nova Loja ${randomUUID().slice(0, 6)}  `,
        plan: "pro",
        months: 2,
      });
      expect(createdTenant.success).toBe(true);
      const createdTenantId = Number(createdTenant.id);
      tenantIds.push(createdTenantId);
      const [storedTenant] = await db.select().from(tenants).where(inArray(tenants.id, [createdTenantId]));
      expect(storedTenant.slug).toMatch(/^nova-loja-[a-z0-9]+$/);
      expect(Number(storedTenant.resellerId)).toBe(resellerA.id);
      expect(storedTenant.plan).toBe("pro");
      expect(storedTenant.status).toBe("active");

      // Editing keeps validation parity with the owner flow.
      await expect(resellerApiA.updateTenant({ id: tenantA1.id, name: "   " })).rejects.toMatchObject({ code: "BAD_REQUEST" });
      await expect(resellerApiA.setExpiryDate({ id: tenantA1.id, expiresAt: "não-é-data" })).rejects.toMatchObject({ code: "BAD_REQUEST" });
      const future = new Date(Date.now() + 86_400_000).toISOString();
      await resellerApiA.setExpiryDate({ id: tenantA1.id, expiresAt: future });
      const [reactivated] = await db.select().from(tenants).where(inArray(tenants.id, [tenantA1.id]));
      expect(reactivated.status).toBe("active");
      expect(reactivated.subscriptionExpiresAt?.toISOString()).toBe(future);

      // Profile boundaries: reseller is not admin, admin is not reseller, owner is not reseller.
      await expect(billingB.status()).resolves.toBeTruthy();
      await expect(callerFor(billingRouter, resellerUserA, deviceA).status()).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(notificationsA.list({ limit: 10, offset: 0 })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(callerFor(tenantRouter, adminB1, deviceAdminB).listMyUsers()).resolves.toEqual(expect.any(Array));
      await expect(callerFor(superAdminRouter, resellerUserA, deviceA).listTenants()).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(callerFor(resellerRouter, adminB1, deviceAdminB).listTenants()).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(callerFor(resellerRouter, owner, deviceOwner).listTenants()).rejects.toMatchObject({ code: "FORBIDDEN" });

      // Owner keeps global visibility, but a tenant admin cannot reach another tenant user.
      const ownerTenants = await ownerApi.listTenants();
      expect(ownerTenants.map((row) => row.id)).toEqual(expect.arrayContaining(tenantIds));
      await expect(callerFor(tenantRouter, adminB1, deviceAdminB).updateUser({
        id: adminA1Id,
        name: "Vazamento",
      })).rejects.toMatchObject({ code: "NOT_FOUND" });
    } finally {
      if (tenantIds.length) await db.delete(tenants).where(inArray(tenants.id, tenantIds));
      if (resellerIds.length) await db.delete(resellers).where(inArray(resellers.id, resellerIds));
      if (userIds.length) await db.delete(trustedDevices).where(inArray(trustedDevices.userId, userIds));
      if (userIds.length) await db.delete(users).where(inArray(users.id, userIds));
    }
  }, 60000);
});
