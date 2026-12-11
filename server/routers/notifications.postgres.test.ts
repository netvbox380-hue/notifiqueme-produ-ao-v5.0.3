import { randomUUID } from "node:crypto";
import { describe, expect, it } from "vitest";
import { eq, inArray } from "drizzle-orm";
import { getDb } from "../db";
import type { User } from "../../drizzle/schema";
import { deliveries, notifications, tenants, users } from "../../drizzle/schema";
import { notificationsRouter } from "./notifications";

const pgDescribe = process.env.NOTIFIQUEME_TEST_PG_URL ? describe : describe.skip;

function callerFor(user: User) {
  return notificationsRouter.createCaller({
    user,
    req: { protocol: "https", headers: {} } as any,
    res: {} as any,
    sessionCookieName: "test-session",
  });
}

pgDescribe("Notifications Inbox tenant scope on PostgreSQL", () => {
  it("isolates all Inbox reads and mutations by current tenant", async () => {
    if (
      process.env.NODE_ENV !== "test" ||
      process.env.DATABASE_URL !== process.env.NOTIFIQUEME_TEST_PG_URL
    ) {
      throw new Error("Isolated test database required");
    }

    const db = await getDb();
    const tenantIds: number[] = [];
    const userIds: number[] = [];
    const notificationIds: number[] = [];
    const deliveryIds: number[] = [];

    try {
      const [tenantA] = await db.insert(tenants).values({
        name: "CI Inbox tenant A",
        slug: `ci-inbox-a-${randomUUID()}`,
      }).returning();
      tenantIds.push(tenantA.id);
      const [tenantB] = await db.insert(tenants).values({
        name: "CI Inbox tenant B",
        slug: `ci-inbox-b-${randomUUID()}`,
      }).returning();
      tenantIds.push(tenantB.id);

      const [user] = await db.insert(users).values({
        openId: `ci-inbox-${randomUUID()}`,
        role: "user",
        tenantId: tenantA.id,
      }).returning();
      userIds.push(user.id);
      const [unassignedUser] = await db.insert(users).values({
        openId: `ci-inbox-unassigned-${randomUUID()}`,
        role: "user",
        tenantId: null,
      }).returning();
      userIds.push(unassignedUser.id);

      const feedbackOptions = [{ key: "acknowledged", label: "Recebido", emoji: "✓" }];
      const [notificationA1] = await db.insert(notifications).values({
        tenantId: tenantA.id,
        createdBy: user.id,
        title: "Tenant A message 1",
        content: "Visible only in tenant A",
        feedbackOptions,
      }).returning();
      notificationIds.push(notificationA1.id);
      const [notificationA2] = await db.insert(notifications).values({
        tenantId: tenantA.id,
        createdBy: user.id,
        title: "Tenant A message 2",
        content: "Also visible only in tenant A",
        feedbackOptions,
      }).returning();
      notificationIds.push(notificationA2.id);
      const [notificationB] = await db.insert(notifications).values({
        tenantId: tenantB.id,
        createdBy: user.id,
        title: "Tenant B message",
        content: "Must not leak into tenant A",
        feedbackOptions,
      }).returning();
      notificationIds.push(notificationB.id);

      const [deliveryA1] = await db.insert(deliveries).values({
        tenantId: tenantA.id,
        notificationId: notificationA1.id,
        userId: user.id,
      }).returning();
      deliveryIds.push(deliveryA1.id);
      const [deliveryA2] = await db.insert(deliveries).values({
        tenantId: tenantA.id,
        notificationId: notificationA2.id,
        userId: user.id,
      }).returning();
      deliveryIds.push(deliveryA2.id);
      const [deliveryB] = await db.insert(deliveries).values({
        tenantId: tenantB.id,
        notificationId: notificationB.id,
        userId: user.id,
      }).returning();
      deliveryIds.push(deliveryB.id);
      const [unassignedDeliveryA] = await db.insert(deliveries).values({
        tenantId: tenantA.id,
        notificationId: notificationA1.id,
        userId: unassignedUser.id,
      }).returning();
      deliveryIds.push(unassignedDeliveryA.id);
      const [unassignedDeliveryB] = await db.insert(deliveries).values({
        tenantId: tenantB.id,
        notificationId: notificationB.id,
        userId: unassignedUser.id,
      }).returning();
      deliveryIds.push(unassignedDeliveryB.id);

      const caller = callerFor(user);
      const initialList = await caller.inboxList({ limit: 50, offset: 0 });
      expect(initialList.data.map((row) => row.deliveryId)).toEqual(
        expect.arrayContaining([deliveryA1.id, deliveryA2.id]),
      );
      expect(initialList.data.map((row) => row.deliveryId)).not.toContain(deliveryB.id);
      expect(await caller.inboxCount()).toEqual({ count: 2 });

      await caller.markAsRead({ deliveryId: deliveryB.id });
      expect((await db.select().from(deliveries).where(eq(deliveries.id, deliveryB.id)))[0].isRead).toBe(false);

      await caller.markAsRead({ deliveryId: deliveryA1.id });
      expect((await db.select().from(deliveries).where(eq(deliveries.id, deliveryA1.id)))[0].isRead).toBe(true);
      await caller.markAllAsRead();
      const afterMarkAll = await db.select().from(deliveries).where(inArray(deliveries.id, [deliveryA2.id, deliveryB.id]));
      expect(afterMarkAll.find((row) => row.id === deliveryA2.id)?.isRead).toBe(true);
      expect(afterMarkAll.find((row) => row.id === deliveryB.id)?.isRead).toBe(false);

      await expect(caller.setFeedback({ deliveryId: deliveryB.id, feedback: "acknowledged" }))
        .rejects.toMatchObject({ code: "NOT_FOUND" });
      expect((await db.select().from(deliveries).where(eq(deliveries.id, deliveryB.id)))[0].feedback).toBeNull();
      await expect(caller.setFeedback({ deliveryId: deliveryA1.id, feedback: "acknowledged" }))
        .resolves.toEqual({ success: true });
      expect((await db.select().from(deliveries).where(eq(deliveries.id, deliveryA1.id)))[0].feedback).toBe("acknowledged");

      const unassignedCaller = callerFor(unassignedUser);
      expect(await unassignedCaller.inboxList({ limit: 50, offset: 0 })).toEqual({ data: [] });
      expect(await unassignedCaller.inboxCount()).toEqual({ count: 0 });
      await unassignedCaller.markAsRead({ deliveryId: unassignedDeliveryA.id });
      await unassignedCaller.markAllAsRead();
      await expect(unassignedCaller.setFeedback({ deliveryId: unassignedDeliveryA.id, feedback: "acknowledged" }))
        .rejects.toMatchObject({ code: "NOT_FOUND" });
      await unassignedCaller.clearAll();
      const unassignedRows = await db.select().from(deliveries)
        .where(inArray(deliveries.id, [unassignedDeliveryA.id, unassignedDeliveryB.id]));
      expect(unassignedRows).toHaveLength(2);
      expect(unassignedRows.every((row) => !row.isRead)).toBe(true);

      await caller.clearAll();
      const remaining = await db.select().from(deliveries)
        .where(inArray(deliveries.id, [deliveryA1.id, deliveryA2.id, deliveryB.id]));
      expect(remaining.map((row) => row.id)).toEqual([deliveryB.id]);
      expect(await caller.inboxList({ limit: 50, offset: 0 })).toEqual({ data: [] });
      expect(await caller.inboxCount()).toEqual({ count: 0 });
    } finally {
      if (deliveryIds.length) await db.delete(deliveries).where(inArray(deliveries.id, deliveryIds));
      if (notificationIds.length) await db.delete(notifications).where(inArray(notifications.id, notificationIds));
      if (userIds.length) await db.delete(users).where(inArray(users.id, userIds));
      if (tenantIds.length) await db.delete(tenants).where(inArray(tenants.id, tenantIds));
    }
  }, 30000);
});
