import { randomBytes, randomUUID } from "node:crypto";
import { describe, expect, it } from "vitest";
import { inArray } from "drizzle-orm";
import { getDb } from "../db";
import { logs, tenants, trustedDevices, users } from "../../drizzle/schema";
import { hashToken } from "../_core/deviceSecurity";
import { tenantRouter, sanitizeAuditLogDetails } from "./tenant";

const pgDescribe = process.env.NOTIFIQUEME_TEST_PG_URL ? describe : describe.skip;

describe("tenant.listLogs DTO security", () => {
  it("redacts structured and plain-text secrets while preserving safe details", () => {
    expect(sanitizeAuditLogDetails(JSON.stringify({
      message: "created",
      passwordHash: "hash",
      nested: { accessToken: "token", safe: "kept" },
      headers: { authorization: "Bearer secret" },
    }))).toBe(JSON.stringify({
      message: "created",
      passwordHash: "[REDACTED]",
      nested: { accessToken: "[REDACTED]", safe: "kept" },
      headers: "[REDACTED]",
    }));

    expect(sanitizeAuditLogDetails("ok token=abc authorization: Bearer xyz safe=yes"))
      .toBe("ok token=[REDACTED] authorization: [REDACTED] safe=yes");
    expect(sanitizeAuditLogDetails(null)).toBeNull();
  });
});

pgDescribe("tenant.listLogs PostgreSQL isolation", () => {
  it("returns only the admin/tenant scope, keeps pagination, and never returns secret fields", async () => {
    if (process.env.NODE_ENV !== "test" || process.env.DATABASE_URL !== process.env.NOTIFIQUEME_TEST_PG_URL) {
      throw new Error("Isolated test database required");
    }

    const db = await getDb();
    const tenantIds: number[] = [];
    const userIds: number[] = [];
    const logIds: number[] = [];
    try {
      const [tenantA] = await db.insert(tenants).values({ name: "CI logs A", slug: `ci-logs-a-${randomUUID()}` }).returning();
      const [tenantB] = await db.insert(tenants).values({ name: "CI logs B", slug: `ci-logs-b-${randomUUID()}` }).returning();
      tenantIds.push(tenantA.id, tenantB.id);
      const [adminA] = await db.insert(users).values({ tenantId: tenantA.id, openId: `ci-logs-admin-a-${randomUUID()}`, name: "Logs admin A", role: "admin" }).returning();
      const [adminOther] = await db.insert(users).values({ tenantId: tenantA.id, openId: `ci-logs-admin-other-${randomUUID()}`, name: "Logs admin other", role: "admin" }).returning();
      const [adminB] = await db.insert(users).values({ tenantId: tenantB.id, openId: `ci-logs-admin-b-${randomUUID()}`, name: "Logs admin B", role: "admin" }).returning();
      userIds.push(adminA.id, adminOther.id, adminB.id);
      const deviceToken = randomBytes(32).toString("base64url");
      await db.insert(trustedDevices).values({ userId: adminA.id, tokenHash: hashToken(deviceToken), deviceName: "CI logs" });

      const created = await db.insert(logs).values([
        { tenantId: tenantA.id, createdByAdminId: adminA.id, action: "a1", entityType: "user", entityId: 1, details: JSON.stringify({ safe: "one", passwordHash: "must-not-leak" }) },
        { tenantId: tenantA.id, createdByAdminId: adminA.id, action: "a2", entityType: "user", entityId: 2, details: "token=must-not-leak" },
        { tenantId: tenantA.id, createdByAdminId: adminOther.id, action: "other-admin", details: "wrong admin" },
        { tenantId: tenantB.id, createdByAdminId: adminB.id, action: "other-tenant", details: "wrong tenant" },
      ]).returning({ id: logs.id });
      logIds.push(...created.map((row) => row.id));

      const caller = tenantRouter.createCaller({
        user: adminA,
        req: { protocol: "https", headers: { cookie: `nm_trusted_device=${deviceToken}` } } as any,
        res: {} as any,
        sessionCookieName: "test-session",
      });
      const page = await caller.listLogs({ limit: 1, offset: 1 });
      expect(page.total).toBe(2);
      expect(page.data).toHaveLength(1);
      expect(page.data[0].action).toBe("a1");
      expect(page.data[0]).toMatchObject({ tenantId: tenantA.id, createdByAdminId: adminA.id });
      expect(page.data[0]).not.toHaveProperty("passwordHash");
      expect(page.data[0]).not.toHaveProperty("token");
      expect(page.data[0].details).not.toContain("must-not-leak");
      expect(page.data.map((row) => row.action)).not.toEqual(expect.arrayContaining(["other-admin", "other-tenant"]));
    } finally {
      if (logIds.length) await db.delete(logs).where(inArray(logs.id, logIds));
      if (userIds.length) await db.delete(trustedDevices).where(inArray(trustedDevices.userId, userIds));
      if (userIds.length) await db.delete(users).where(inArray(users.id, userIds));
      if (tenantIds.length) await db.delete(tenants).where(inArray(tenants.id, tenantIds));
    }
  });
});
