import { randomBytes, randomUUID } from "node:crypto";
import { describe, expect, it, vi } from "vitest";
import { inArray, sql } from "drizzle-orm";
import { getDb } from "../db";
import type { User } from "../../drizzle/schema";
import { deliveries, files, groups, notifications, tenants, trustedDevices, users } from "../../drizzle/schema";
import { hashToken } from "../_core/deviceSecurity";
import { jsonbParam } from "../_core/jsonb";
import * as storageModule from "../storage";
import { notificationsRouter } from "./notifications";

const pgDescribe = process.env.NOTIFIQUEME_TEST_PG_URL ? describe : describe.skip;

function callerFor(user: User, deviceToken: string) {
  return notificationsRouter.createCaller({
    user,
    req: {
      protocol: "https",
      headers: { cookie: `nm_trusted_device=${deviceToken}` },
    } as any,
    res: {} as any,
    sessionCookieName: "test-session",
  });
}

async function trustedDeviceFor(db: Awaited<ReturnType<typeof getDb>>, userId: number) {
  const token = randomBytes(32).toString("base64url");
  await db.insert(trustedDevices).values({
    userId,
    tokenHash: hashToken(token),
    deviceName: "CI search authorized device",
  });
  return token;
}

pgDescribe("Notifications outbox global search on PostgreSQL", () => {
  it("searches title, content, recipients and groups inside the caller tenant only", async () => {
    if (
      process.env.NODE_ENV !== "test" ||
      process.env.DATABASE_URL !== process.env.NOTIFIQUEME_TEST_PG_URL
    ) {
      throw new Error("Isolated test database required");
    }

    const db = await getDb();
    const tenantIds: number[] = [];
    const userIds: number[] = [];
    const groupIds: number[] = [];
    const notificationIds: number[] = [];
    const deliveryIds: number[] = [];

    try {
      const [tenantA] = await db.insert(tenants).values({
        name: "CI search tenant A",
        slug: `ci-search-a-${randomUUID()}`,
      }).returning();
      tenantIds.push(tenantA.id);
      const [tenantB] = await db.insert(tenants).values({
        name: "CI search tenant B",
        slug: `ci-search-b-${randomUUID()}`,
      }).returning();
      tenantIds.push(tenantB.id);

      const [adminA] = await db.insert(users).values({
        openId: `ci-search-admin-a-${randomUUID()}`,
        role: "admin",
        tenantId: tenantA.id,
        name: "Admin Busca A",
      }).returning();
      userIds.push(adminA.id);
      const [adminB] = await db.insert(users).values({
        openId: `ci-search-admin-b-${randomUUID()}`,
        role: "admin",
        tenantId: tenantB.id,
        name: "Admin Busca B",
      }).returning();
      userIds.push(adminB.id);
      const [joana] = await db.insert(users).values({
        openId: `ci-search-joana-${randomUUID()}`,
        role: "user",
        tenantId: tenantA.id,
        name: "Joana Pesquisa",
        email: `joana-${randomUUID()}@example.com`,
        createdByAdminId: adminA.id,
      }).returning();
      userIds.push(joana.id);

      const [salesGroup] = await db.insert(groups).values({
        tenantId: tenantA.id,
        name: "Equipe Vendas",
        createdByAdminId: adminA.id,
      }).returning();
      groupIds.push(salesGroup.id);

      const feedbackOptions = jsonbParam([{ key: "acknowledged", label: "Recebido", emoji: "✓" }]) as any;
      const [promotion] = await db.insert(notifications).values({
        tenantId: tenantA.id,
        createdBy: adminA.id,
        title: "Promoção relâmpago",
        content: "Desconto de 50% hoje",
        targetType: "users",
        targetIds: jsonbParam([joana.id]) as any,
        feedbackOptions,
      }).returning();
      const [maintenance] = await db.insert(notifications).values({
        tenantId: tenantA.id,
        createdBy: adminA.id,
        title: "Manutenção programada",
        content: "Janela noturna",
        targetType: "all",
        targetIds: jsonbParam([]) as any,
        feedbackOptions,
      }).returning();
      const [literalWildcards] = await db.insert(notifications).values({
        tenantId: tenantA.id,
        createdBy: adminA.id,
        title: "Aviso 100%_teste",
        content: "Termos literais",
        targetType: "all",
        targetIds: jsonbParam([]) as any,
        feedbackOptions,
      }).returning();
      const [groupMessage] = await db.insert(notifications).values({
        tenantId: tenantA.id,
        createdBy: adminA.id,
        title: "Grupo alvo",
        content: "Mensagem para a equipe",
        targetType: "groups",
        targetIds: jsonbParam([salesGroup.id]) as any,
        feedbackOptions,
      }).returning();
      // Rows written before the explicit JSONB cast kept targetIds as a JSON string.
      const [legacy] = await db.insert(notifications).values({
        tenantId: tenantA.id,
        createdBy: adminA.id,
        title: "Mensagem legada",
        content: "Registro gravado como string JSON",
        targetType: "users",
        targetIds: sql`${JSON.stringify(JSON.stringify([joana.id]))}::text::jsonb` as any,
        feedbackOptions,
      }).returning();
      const [promotionB] = await db.insert(notifications).values({
        tenantId: tenantB.id,
        createdBy: adminB.id,
        title: "Promoção relâmpago B",
        content: "Outro tenant",
        targetType: "all",
        targetIds: jsonbParam([]) as any,
        feedbackOptions,
      }).returning();
      notificationIds.push(
        promotion.id,
        maintenance.id,
        literalWildcards.id,
        groupMessage.id,
        legacy.id,
        promotionB.id,
      );

      const [delivery] = await db.insert(deliveries).values({
        tenantId: tenantA.id,
        notificationId: promotion.id,
        userId: joana.id,
      }).returning();
      deliveryIds.push(delivery.id);

      const storedTypes = await db.execute(
        sql`select id, jsonb_typeof("targetIds") as kind from notifications where id in (${promotion.id}, ${legacy.id})`,
      );
      expect(storedTypes.map((row: any) => row.kind).sort()).toEqual(["array", "string"]);

      const deviceA = await trustedDeviceFor(db, adminA.id);
      const deviceB = await trustedDeviceFor(db, adminB.id);
      const apiA = callerFor(adminA, deviceA);
      const apiB = callerFor(adminB, deviceB);

      const byTitle = await apiA.list({ search: "relâmpago" });
      expect(byTitle.data.map((row: any) => row.id)).toEqual([promotion.id]);
      expect(byTitle.total).toBe(1);

      const byContent = await apiA.list({ search: "desconto" });
      expect(byContent.data.map((row: any) => row.id)).toEqual([promotion.id]);

      const byRecipient = await apiA.list({ search: "joana" });
      expect(byRecipient.data.map((row: any) => row.id).sort()).toEqual([promotion.id, legacy.id].sort());
      expect(byRecipient.total).toBe(2);

      const byGroup = await apiA.list({ search: "equipe vendas" });
      expect(byGroup.data.map((row: any) => row.id)).toEqual([groupMessage.id]);

      const literalPercent = await apiA.list({ search: "%" });
      expect(literalPercent.data.map((row: any) => row.id).sort()).toEqual([promotion.id, literalWildcards.id].sort());
      expect(literalPercent.total).toBe(2);

      const literalUnderscore = await apiA.list({ search: "_" });
      expect(literalUnderscore.data.map((row: any) => row.id)).toEqual([literalWildcards.id]);

      const noMatch = await apiA.list({ search: "inexistente" });
      expect(noMatch.data).toEqual([]);
      expect(noMatch.total).toBe(0);

      const blank = await apiA.list({ search: "   " });
      expect(blank.total).toBe(5);

      const pagedFirst = await apiA.list({ search: "a", limit: 1, offset: 0 });
      const pagedSecond = await apiA.list({ search: "a", limit: 1, offset: 1 });
      expect(pagedFirst.total).toBe(pagedSecond.total);
      expect(pagedFirst.total).toBeGreaterThan(1);
      expect(pagedFirst.data).toHaveLength(1);
      expect(pagedSecond.data).toHaveLength(1);
      expect(pagedFirst.data[0].id).not.toBe(pagedSecond.data[0].id);

      const tenantBResults = await apiB.list({ search: "relâmpago" });
      expect(tenantBResults.data.map((row: any) => row.id)).toEqual([promotionB.id]);
      expect(tenantBResults.total).toBe(1);
    } finally {
      if (deliveryIds.length) await db.delete(deliveries).where(inArray(deliveries.id, deliveryIds));
      if (notificationIds.length) await db.delete(notifications).where(inArray(notifications.id, notificationIds));
      if (groupIds.length) await db.delete(groups).where(inArray(groups.id, groupIds));
      if (userIds.length) await db.delete(trustedDevices).where(inArray(trustedDevices.userId, userIds));
      if (userIds.length) await db.delete(users).where(inArray(users.id, userIds));
      if (tenantIds.length) await db.delete(tenants).where(inArray(tenants.id, tenantIds));
    }
  }, 60000);

  it("returns raw imageUrl, attachments, delivery metrics and recipientLabel without invoking storageGet", async () => {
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
    const fileIds: number[] = [];

    try {
      const [tenant] = await db.insert(tenants).values({
        name: "CI List NoSign",
        slug: `ci-list-nosign-${randomUUID()}`,
      }).returning();
      tenantIds.push(tenant.id);

      const [admin] = await db.insert(users).values({
        openId: `ci-list-admin-${randomUUID()}`,
        name: "Admin List",
        role: "admin",
        tenantId: tenant.id,
      }).returning();
      userIds.push(admin.id);

      const [recipient1] = await db.insert(users).values({
        openId: `ci-list-u1-${randomUUID()}`,
        name: "Maria Silva",
        role: "user",
        tenantId: tenant.id,
        createdByAdminId: admin.id,
      }).returning();
      userIds.push(recipient1.id);

      const [recipient2] = await db.insert(users).values({
        openId: `ci-list-u2-${randomUUID()}`,
        name: "Carlos Lima",
        role: "user",
        tenantId: tenant.id,
        createdByAdminId: admin.id,
      }).returning();
      userIds.push(recipient2.id);

      const fileKey = `uploads/${tenant.id}/${admin.id}/list-check-${randomUUID()}.jpg`;
      const [notif] = await db.insert(notifications).values({
        tenantId: tenant.id,
        createdBy: admin.id,
        title: "Aviso com mídia",
        content: "Conteúdo com imagem",
        targetType: "users",
        targetIds: jsonbParam([recipient1.id, recipient2.id]),
        imageUrl: fileKey,
      }).returning();
      notificationIds.push(notif.id);

      const [fileRow] = await db.insert(files).values({
        tenantId: tenant.id,
        filename: "foto.jpg",
        fileKey,
        url: "",
        mimeType: "image/jpeg",
        fileSize: 2048,
        uploadedBy: admin.id,
        relatedNotificationId: notif.id,
        isPublic: false,
      }).returning();
      fileIds.push(fileRow.id);

      const insertedDeliveries = await db.insert(deliveries).values([
        { tenantId: tenant.id, notificationId: notif.id, userId: recipient1.id, status: "delivered", isRead: true },
        { tenantId: tenant.id, notificationId: notif.id, userId: recipient2.id, status: "failed", isRead: false },
      ]).returning({ id: deliveries.id });
      deliveryIds.push(...insertedDeliveries.map((d) => d.id));

      const device = await trustedDeviceFor(db, admin.id);
      const api = callerFor(admin, device);

      const storageGetSpy = vi.spyOn(storageModule, "storageGet");
      try {
        const result = await api.list({ limit: 20, offset: 0 });
        expect(storageGetSpy).not.toHaveBeenCalled();
        expect(result.total).toBe(1);
        expect(result.data).toHaveLength(1);
        const item: any = result.data[0];
        expect(item.id).toBe(notif.id);
        expect(item.imageUrl).toBe(fileKey);
        expect(item.delivered).toBe(2);
        expect(item.read).toBe(1);
        expect(item.failed).toBe(1);
        expect(item.recipientLabel).toBe("2 destinatário(s)");
        expect(item.attachments).toHaveLength(1);
        expect(item.attachments[0]).toMatchObject({
          id: fileRow.id,
          fileKey,
          url: fileKey,
          mimeType: "image/jpeg",
        });
      } finally {
        storageGetSpy.mockRestore();
      }
    } finally {
      if (fileIds.length) await db.delete(files).where(inArray(files.id, fileIds));
      if (deliveryIds.length) await db.delete(deliveries).where(inArray(deliveries.id, deliveryIds));
      if (notificationIds.length) await db.delete(notifications).where(inArray(notifications.id, notificationIds));
      if (userIds.length) await db.delete(trustedDevices).where(inArray(trustedDevices.userId, userIds));
      if (userIds.length) await db.delete(users).where(inArray(users.id, userIds));
      if (tenantIds.length) await db.delete(tenants).where(inArray(tenants.id, tenantIds));
    }
  }, 60000);
});
