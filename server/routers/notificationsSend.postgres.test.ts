import { randomBytes, randomUUID } from "node:crypto";
import { describe, expect, it } from "vitest";
import { and, eq, inArray } from "drizzle-orm";
import { getDb } from "../db";
import {
  deliveries,
  files,
  groups,
  jobQueue,
  notifications,
  tenantDailyUsage,
  tenants,
  trustedDevices,
  userGroups,
  users,
} from "../../drizzle/schema";
import { hashToken } from "../_core/deviceSecurity";
import { notificationsRouter } from "./notifications";

const pgDescribe = process.env.NOTIFIQUEME_TEST_PG_URL ? describe : describe.skip;

function callerFor(user: typeof users.$inferSelect, deviceToken: string) {
  return notificationsRouter.createCaller({
    user,
    req: {
      protocol: "https",
      headers: {
        cookie: `nm_trusted_device=${deviceToken}`,
        "x-forwarded-for": `ci-${randomBytes(8).toString("hex")}`,
      },
    } as any,
    res: {} as any,
    sessionCookieName: "test-session",
  });
}

pgDescribe("Notifications send functional homologation on PostgreSQL", () => {
  it("creates scoped deliveries, links authorized attachments, consumes credits and queues dispatch", async () => {
    if (process.env.NODE_ENV !== "test" || process.env.DATABASE_URL !== process.env.NOTIFIQUEME_TEST_PG_URL) {
      throw new Error("Isolated test database required");
    }

    const db = await getDb();
    const tenantIds: number[] = [];
    const userIds: number[] = [];
    const deviceUserIds: number[] = [];
    const groupIds: number[] = [];
    const notificationIds: number[] = [];
    const deliveryIds: number[] = [];
    const fileIds: number[] = [];
    const jobIds: number[] = [];

    try {
      const [tenantA] = await db.insert(tenants).values({
        name: "CI send tenant A",
        slug: `ci-send-a-${randomUUID()}`,
      }).returning();
      const [tenantB] = await db.insert(tenants).values({
        name: "CI send tenant B",
        slug: `ci-send-b-${randomUUID()}`,
      }).returning();
      tenantIds.push(tenantA.id, tenantB.id);

      const [adminA] = await db.insert(users).values({
        tenantId: tenantA.id,
        openId: `ci-send-admin-a-${randomUUID()}`,
        name: "Admin Send A",
        role: "admin",
      }).returning();
      const [adminB] = await db.insert(users).values({
        tenantId: tenantB.id,
        openId: `ci-send-admin-b-${randomUUID()}`,
        name: "Admin Send B",
        role: "admin",
      }).returning();
      userIds.push(adminA.id, adminB.id);
      const adminADeviceToken = randomBytes(32).toString("base64url");
      const adminBDeviceToken = randomBytes(32).toString("base64url");
      await db.insert(trustedDevices).values([
        { userId: adminA.id, tokenHash: hashToken(adminADeviceToken), deviceName: "CI authorized device A" },
        { userId: adminB.id, tokenHash: hashToken(adminBDeviceToken), deviceName: "CI authorized device B" },
      ]);
      deviceUserIds.push(adminA.id, adminB.id);

      const [recipientA1] = await db.insert(users).values({
        tenantId: tenantA.id,
        createdByAdminId: adminA.id,
        openId: `ci-send-user-a1-${randomUUID()}`,
        name: "Destinatário A1",
        role: "user",
      }).returning();
      const [recipientA2] = await db.insert(users).values({
        tenantId: tenantA.id,
        createdByAdminId: adminA.id,
        openId: `ci-send-user-a2-${randomUUID()}`,
        name: "Destinatário A2",
        role: "user",
      }).returning();
      const [recipientB] = await db.insert(users).values({
        tenantId: tenantB.id,
        createdByAdminId: adminB.id,
        openId: `ci-send-user-b-${randomUUID()}`,
        name: "Destinatário B",
        role: "user",
      }).returning();
      userIds.push(recipientA1.id, recipientA2.id, recipientB.id);

      const [groupA] = await db.insert(groups).values({
        tenantId: tenantA.id,
        createdByAdminId: adminA.id,
        name: "Grupo A",
      }).returning();
      const [groupB] = await db.insert(groups).values({
        tenantId: tenantB.id,
        createdByAdminId: adminB.id,
        name: "Grupo B",
      }).returning();
      groupIds.push(groupA.id, groupB.id);

      await db.insert(userGroups).values([
        { userId: recipientA1.id, groupId: groupA.id },
        { userId: recipientA2.id, groupId: groupA.id },
        { userId: recipientB.id, groupId: groupB.id },
      ]);

      const [attachment] = await db.insert(files).values({
        tenantId: tenantA.id,
        filename: "ci-send.png",
        fileKey: `uploads/ci-send-${randomUUID()}.png`,
        url: "uploads/ci-send.png",
        mimeType: "image/png",
        fileSize: 128,
        uploadedBy: adminA.id,
        isPublic: false,
      }).returning();
      fileIds.push(attachment.id);

      const callerA = callerFor(adminA, adminADeviceToken);
      const result = await callerA.send({
        title: "Envio homologado",
        content: "Mensagem criada no teste PostgreSQL do compositor.",
        priority: "important",
        targetType: "groups",
        targetIds: [groupA.id],
        imageUrl: attachment.fileKey,
        attachmentFileKeys: [attachment.fileKey],
        feedbackSegment: "generic",
      });

      expect(result.success).toBe(true);
      expect(result.queued).toBe(2);
      expect(result.push).toEqual({ queued: true });
      notificationIds.push(result.notificationId);

      const [notification] = await db.select().from(notifications)
        .where(eq(notifications.id, result.notificationId));
      expect(notification).toMatchObject({
        tenantId: tenantA.id,
        createdBy: adminA.id,
        targetType: "groups",
        targetIds: [groupA.id],
        imageUrl: attachment.fileKey,
        feedbackSegment: "generic",
      });

      const createdDeliveries = await db.select().from(deliveries)
        .where(eq(deliveries.notificationId, result.notificationId));
      deliveryIds.push(...createdDeliveries.map((row) => row.id));
      expect(createdDeliveries).toHaveLength(2);
      expect(createdDeliveries.map((row) => row.userId).sort()).toEqual(
        [recipientA1.id, recipientA2.id].sort(),
      );
      // send() commits the Inbox rows as sent; the immediate durable worker may
      // already have processed them before the caller returns, yielding delivered.
      expect(createdDeliveries.every((row) => row.tenantId === tenantA.id && row.status === "delivered")).toBe(true);
      expect(createdDeliveries.map((row) => row.userId)).not.toContain(recipientB.id);

      const [linkedFile] = await db.select().from(files).where(eq(files.id, attachment.id));
      expect(linkedFile.relatedNotificationId).toBe(result.notificationId);

      const usage = await db.select().from(tenantDailyUsage)
        .where(and(eq(tenantDailyUsage.tenantId, tenantA.id), eq(tenantDailyUsage.creditsUsed, 2)));
      expect(usage).toHaveLength(1);

      const jobs = await db.select().from(jobQueue)
        .where(eq(jobQueue.dedupeKey, `notification:${result.notificationId}:dispatch`));
      jobIds.push(...jobs.map((row) => row.id));
      expect(jobs).toHaveLength(1);
      expect(jobs[0].type).toBe("dispatch_notification");
      expect(JSON.parse(jobs[0].payload)).toMatchObject({ notificationId: result.notificationId });

      await expect(callerFor(adminB, adminBDeviceToken).send({
        title: "Tentativa fora do escopo",
        content: "Não deve alcançar grupo de outro tenant.",
        targetType: "groups",
        targetIds: [groupA.id],
      })).rejects.toMatchObject({ code: "FORBIDDEN" });

      const foreignAfter = await db.select().from(deliveries)
        .where(inArray(deliveries.userId, [recipientB.id]));
      expect(foreignAfter).toHaveLength(0);

      // Verify targetType="all" reaches ALL scoped recipients of Admin A and zero of Admin B,
      // and reports "Todos os usuários" in list().
      const allResult = await callerA.send({
        title: "Comunicado para todos",
        content: "Aviso geral para todos os usuários do admin A.",
        priority: "urgent",
        targetType: "all",
        targetIds: [],
        feedbackSegment: "generic",
      });
      expect(allResult.success).toBe(true);
      expect(allResult.queued).toBe(2);
      notificationIds.push(allResult.notificationId);

      const allDeliveries = await db.select().from(deliveries)
        .where(eq(deliveries.notificationId, allResult.notificationId));
      deliveryIds.push(...allDeliveries.map((row) => row.id));
      expect(allDeliveries.map((row) => row.userId).sort()).toEqual(
        [recipientA1.id, recipientA2.id].sort(),
      );
      expect(allDeliveries.every((row) => row.status === "delivered")).toBe(true);
      expect(allDeliveries.map((row) => row.userId)).not.toContain(recipientB.id);

      const allJobs = await db.select().from(jobQueue)
        .where(eq(jobQueue.dedupeKey, `notification:${allResult.notificationId}:dispatch`));
      jobIds.push(...allJobs.map((row) => row.id));
      expect(allJobs).toHaveLength(1);
      expect(allJobs[0].status).toBe("done");

      const listed = await callerA.list({ limit: 20, offset: 0 });
      const allEntry = (listed.data as any[]).find((item) => Number(item.id) === allResult.notificationId);
      expect(allEntry?.recipientLabel).toBe("Todos os usuários");
      expect(allEntry?.delivered).toBe(2);
    } finally {
      if (jobIds.length) await db.delete(jobQueue).where(inArray(jobQueue.id, jobIds));
      if (deliveryIds.length) await db.delete(deliveries).where(inArray(deliveries.id, deliveryIds));
      if (notificationIds.length) await db.delete(notifications).where(inArray(notifications.id, notificationIds));
      if (fileIds.length) await db.delete(files).where(inArray(files.id, fileIds));
      if (groupIds.length) await db.delete(userGroups).where(inArray(userGroups.groupId, groupIds));
      if (groupIds.length) await db.delete(groups).where(inArray(groups.id, groupIds));
      if (deviceUserIds.length) await db.delete(trustedDevices).where(inArray(trustedDevices.userId, deviceUserIds));
      if (userIds.length) await db.delete(users).where(inArray(users.id, userIds));
      if (tenantIds.length) await db.delete(tenantDailyUsage).where(inArray(tenantDailyUsage.tenantId, tenantIds));
      if (tenantIds.length) await db.delete(tenants).where(inArray(tenants.id, tenantIds));
    }
  }, 30000);

  it("purges only the authenticated admin messages and their deliveries by date range", async () => {
    if (process.env.NODE_ENV !== "test" || process.env.DATABASE_URL !== process.env.NOTIFIQUEME_TEST_PG_URL) {
      throw new Error("Isolated test database required");
    }

    const db = await getDb();
    const tenantIds: number[] = [];
    const userIds: number[] = [];
    const notificationIds: number[] = [];
    const deliveryIds: number[] = [];
    try {
      const [tenantA] = await db.insert(tenants).values({ name: "CI purge tenant A", slug: `ci-purge-a-${randomUUID()}` }).returning();
      const [tenantB] = await db.insert(tenants).values({ name: "CI purge tenant B", slug: `ci-purge-b-${randomUUID()}` }).returning();
      tenantIds.push(tenantA.id, tenantB.id);
      const [adminA] = await db.insert(users).values({ tenantId: tenantA.id, openId: `ci-purge-admin-a-${randomUUID()}`, name: "Admin Purge A", role: "admin" }).returning();
      const [adminB] = await db.insert(users).values({ tenantId: tenantB.id, openId: `ci-purge-admin-b-${randomUUID()}`, name: "Admin Purge B", role: "admin" }).returning();
      userIds.push(adminA.id, adminB.id);
      const deviceToken = randomBytes(32).toString("base64url");
      await db.insert(trustedDevices).values({ userId: adminA.id, tokenHash: hashToken(deviceToken), deviceName: "CI purge device" });

      const old = new Date("2026-12-01T12:00:00.000Z");
      const recent = new Date("2026-12-10T12:00:00.000Z");
      const [ownOld, ownRecent, foreignTenant, otherCreator] = await db.insert(notifications).values([
        { tenantId: tenantA.id, title: "própria antiga", content: "apagar", createdBy: adminA.id, createdAt: old },
        { tenantId: tenantA.id, title: "própria recente", content: "preservar", createdBy: adminA.id, createdAt: recent },
        { tenantId: tenantB.id, title: "outro tenant", content: "preservar", createdBy: adminA.id, createdAt: old },
        { tenantId: tenantA.id, title: "outro criador", content: "preservar", createdBy: adminB.id, createdAt: old },
      ]).returning();
      notificationIds.push(ownOld.id, ownRecent.id, foreignTenant.id, otherCreator.id);
      const insertedDeliveries = await db.insert(deliveries).values(notificationIds.map((notificationId) => ({
        tenantId: notificationId === foreignTenant.id ? tenantB.id : tenantA.id,
        notificationId,
        userId: adminA.id,
      }))).returning();
      deliveryIds.push(...insertedDeliveries.map((row) => row.id));

      const result = await callerFor(adminA, deviceToken).purgeSent({
        mode: "range",
        from: new Date("2026-11-30T00:00:00.000Z"),
        to: new Date("2026-12-02T23:59:59.999Z"),
      });
      expect(result).toMatchObject({ success: true, deletedNotifications: 1, done: true });

      const remaining = await db.select({ id: notifications.id }).from(notifications)
        .where(inArray(notifications.id, notificationIds));
      expect(remaining.map((row) => row.id).sort()).toEqual([ownRecent.id, foreignTenant.id, otherCreator.id].sort());
      const remainingDeliveries = await db.select({ notificationId: deliveries.notificationId }).from(deliveries)
        .where(inArray(deliveries.id, deliveryIds));
      expect(remainingDeliveries.map((row) => row.notificationId).sort()).toEqual([ownRecent.id, foreignTenant.id, otherCreator.id].sort());
    } finally {
      if (deliveryIds.length) await db.delete(deliveries).where(inArray(deliveries.id, deliveryIds));
      if (notificationIds.length) await db.delete(notifications).where(inArray(notifications.id, notificationIds));
      if (userIds.length) await db.delete(trustedDevices).where(inArray(trustedDevices.userId, userIds));
      if (userIds.length) await db.delete(users).where(inArray(users.id, userIds));
      if (tenantIds.length) await db.delete(tenants).where(inArray(tenants.id, tenantIds));
    }
  }, 30000);
});
