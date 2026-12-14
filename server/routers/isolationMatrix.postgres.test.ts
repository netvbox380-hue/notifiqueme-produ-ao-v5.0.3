import { randomBytes, randomUUID } from "node:crypto";
import { describe, expect, it } from "vitest";
import { eq, inArray } from "drizzle-orm";
import {
  adminSecurity,
  authSessions,
  deliveries,
  files,
  groups,
  jobQueue,
  marketingTemplates,
  nativeFcmTokens,
  nativeInstallations,
  nativeRefreshTokens,
  notifications,
  pushSubscriptions,
  referralInvites,
  resellers,
  schedules,
  securityEvents,
  tenantDailyUsage,
  tenants,
  trustedDevices,
  userGroups,
  users,
} from "../../drizzle/schema";
import { getDb } from "../db";
import { hashToken } from "../_core/deviceSecurity";
import { hashPassword } from "../_core/password";
import { notificationsRouter } from "./notifications";
import { schedulesRouter } from "./schedules";
import { filesRouter } from "./files";
import { uploadRouter } from "./upload";
import { tenantRouter } from "./tenant";
import { groupsRouter } from "./groups";
import { superAdminRouter } from "./superadmin";
import { resellerRouter } from "./reseller";
import { marketingRouter } from "./marketing";
import { securityRouter } from "./security";
import { pushRouter } from "./push";
import { referralsRouter } from "./referrals";

const pgDescribe = process.env.NOTIFIQUEME_TEST_PG_URL ? describe : describe.skip;

function ctxFor(user: typeof users.$inferSelect, deviceToken?: string) {
  return {
    user,
    req: {
      protocol: "https",
      get: (header: string) => (header.toLowerCase() === "host" ? "notifique-me.work" : undefined),
      headers: {
        ...(deviceToken ? { cookie: `nm_trusted_device=${deviceToken}` } : {}),
        "user-agent": "isolation-matrix-postgres-test",
        "x-forwarded-for": `iso-${randomBytes(6).toString("hex")}`,
      },
    } as any,
    res: { setHeader() {}, clearCookie() {} } as any,
    sessionCookieName: "test-session",
  } as any;
}

pgDescribe("Full multi-user / multi-tenant / IDOR / imageUrl / FCM isolation matrix on PostgreSQL", () => {
  it("enforces authorship, tenant scope, IDOR blocks, imageUrl semantics, reseller suspension and session revocation", async () => {
    if (process.env.NODE_ENV !== "test" || process.env.DATABASE_URL !== process.env.NOTIFIQUEME_TEST_PG_URL) {
      throw new Error("Isolated test database required");
    }

    const db = await getDb();
    const tenantIds: number[] = [];
    const userIds: number[] = [];
    const resellerIds: number[] = [];
    const groupIds: number[] = [];
    const notificationIds: number[] = [];
    const scheduleIds: number[] = [];
    const fileIds: number[] = [];
    const templateIds: number[] = [];
    const inviteIds: number[] = [];

    const mkDevice = async (userId: number) => {
      const token = randomBytes(32).toString("base64url");
      const tokenHash = hashToken(token);
      const [row] = await db.insert(trustedDevices).values({
        userId,
        tokenHash,
        deviceName: "Isolation Test Device",
      }).returning();
      return { token, tokenHash, deviceId: row.id };
    };

    try {
      const future = new Date(Date.now() + 30 * 24 * 60 * 60_000);
      const [tenantA] = await db.insert(tenants).values({
        name: "ISO Tenant A",
        slug: `iso-a-${randomUUID().slice(0, 8)}`,
        plan: "pro",
        status: "active",
        subscriptionExpiresAt: future,
      }).returning();
      const [tenantB] = await db.insert(tenants).values({
        name: "ISO Tenant B",
        slug: `iso-b-${randomUUID().slice(0, 8)}`,
        plan: "pro",
        status: "active",
        subscriptionExpiresAt: future,
      }).returning();
      tenantIds.push(tenantA.id, tenantB.id);

      const [owner] = await db.insert(users).values({
        openId: `iso-owner-${randomUUID().slice(0, 8)}`,
        name: "Owner ISO",
        role: "owner",
        passwordHash: hashPassword("OwnerPass-1"),
      }).returning();
      const [adminA1] = await db.insert(users).values({
        openId: `iso-admin-a1-${randomUUID().slice(0, 8)}`,
        tenantId: tenantA.id,
        name: "Admin A1",
        role: "admin",
        passwordHash: hashPassword("AdminPass-1"),
      }).returning();
      const [adminA2] = await db.insert(users).values({
        openId: `iso-admin-a2-${randomUUID().slice(0, 8)}`,
        tenantId: tenantA.id,
        name: "Admin A2",
        role: "admin",
        passwordHash: hashPassword("AdminPass-2"),
      }).returning();
      const [adminB1] = await db.insert(users).values({
        openId: `iso-admin-b1-${randomUUID().slice(0, 8)}`,
        tenantId: tenantB.id,
        name: "Admin B1",
        role: "admin",
        passwordHash: hashPassword("AdminPass-3"),
      }).returning();
      const [resellerUserA] = await db.insert(users).values({
        openId: `iso-res-a-${randomUUID().slice(0, 8)}`,
        name: "Reseller A",
        role: "reseller",
        passwordHash: hashPassword("ResPass-1"),
      }).returning();
      const [resellerUserB] = await db.insert(users).values({
        openId: `iso-res-b-${randomUUID().slice(0, 8)}`,
        name: "Reseller B",
        role: "reseller",
        passwordHash: hashPassword("ResPass-2"),
      }).returning();
      userIds.push(owner.id, adminA1.id, adminA2.id, adminB1.id, resellerUserA.id, resellerUserB.id);

      const [resellerA] = await db.insert(resellers).values({
        name: "Revenda A",
        slug: `rev-a-${randomUUID().slice(0, 8)}`,
        userId: resellerUserA.id,
        status: "active",
      }).returning();
      const [resellerB] = await db.insert(resellers).values({
        name: "Revenda B",
        slug: `rev-b-${randomUUID().slice(0, 8)}`,
        userId: resellerUserB.id,
        status: "active",
      }).returning();
      resellerIds.push(resellerA.id, resellerB.id);

      const [tenantRA] = await db.insert(tenants).values({
        name: "ISO Reseller A Tenant",
        slug: `iso-ra-${randomUUID().slice(0, 8)}`,
        plan: "pro",
        status: "active",
        resellerId: resellerA.id,
        subscriptionExpiresAt: future,
      }).returning();
      const [tenantRB] = await db.insert(tenants).values({
        name: "ISO Reseller B Tenant",
        slug: `iso-rb-${randomUUID().slice(0, 8)}`,
        plan: "pro",
        status: "active",
        resellerId: resellerB.id,
        subscriptionExpiresAt: future,
      }).returning();
      tenantIds.push(tenantRA.id, tenantRB.id);

      const devOwner = await mkDevice(owner.id);
      const devA1 = await mkDevice(adminA1.id);
      const devA2 = await mkDevice(adminA2.id);
      const devB1 = await mkDevice(adminB1.id);
      const devResA = await mkDevice(resellerUserA.id);
      const devResB = await mkDevice(resellerUserB.id);

      // Admin A1 creates User A1 & Group A1; Admin A2 creates User A2; Admin B1 creates User B1
      const tenantA1 = tenantRouter.createCaller(ctxFor(adminA1, devA1.token));
      const tenantA2 = tenantRouter.createCaller(ctxFor(adminA2, devA2.token));
      const tenantB1 = tenantRouter.createCaller(ctxFor(adminB1, devB1.token));
      const groupsA1 = groupsRouter.createCaller(ctxFor(adminA1, devA1.token));
      const groupsA2 = groupsRouter.createCaller(ctxFor(adminA2, devA2.token));

      const gA1 = await groupsA1.create({ name: "SegredoGrupoA1", description: null });
      groupIds.push(gA1.group.id);
      const uA1 = await tenantA1.createUser({
        name: "ClienteSecretoA1",
        loginId: `iso-ua1-${randomUUID().slice(0, 6)}`,
        password: "UserPass-1",
        email: null as any,
        groupId: gA1.group.id,
      });
      const uA2 = await tenantA2.createUser({
        name: "ClienteA2",
        loginId: `iso-ua2-${randomUUID().slice(0, 6)}`,
        password: "UserPass-2",
      });
      const uB1 = await tenantB1.createUser({
        name: "ClienteB1",
        loginId: `iso-ub1-${randomUUID().slice(0, 6)}`,
        password: "UserPass-3",
      });
      userIds.push(uA1.user.id, uA2.user.id, uB1.user.id);

      // 1. Same-tenant cross-admin isolation (A1 vs A2)
      expect((await tenantA2.listMyUsers()).some((u) => u.id === uA1.user.id)).toBe(false);
      await expect(tenantA2.updateUser({ id: uA1.user.id, name: "Hack" })).rejects.toMatchObject({ code: "NOT_FOUND" });
      await expect(tenantA2.deleteUser({ id: uA1.user.id })).rejects.toMatchObject({ code: "NOT_FOUND" });
      await expect(tenantA2.resetUserPassword({ id: uA1.user.id, password: "NewPass-1" })).rejects.toMatchObject({ code: "NOT_FOUND" });
      await expect(groupsA2.update({ id: gA1.group.id, name: "Hack" })).rejects.toMatchObject({ code: "NOT_FOUND" });
      await expect(groupsA2.delete({ id: gA1.group.id })).rejects.toMatchObject({ code: "NOT_FOUND" });

      // 2. imageUrl null / undefined / empty / invalid + real attachment on notifications.send
      const notifA1 = notificationsRouter.createCaller(ctxFor(adminA1, devA1.token));
      const notifA2 = notificationsRouter.createCaller(ctxFor(adminA2, devA2.token));
      const notifB1 = notificationsRouter.createCaller(ctxFor(adminB1, devB1.token));
      const notifOwner = notificationsRouter.createCaller(ctxFor(owner, devOwner.token));

      const sendNull = await notifA1.send({
        title: "Texto com imageUrl null",
        content: "Deve funcionar perfeitamente",
        targetType: "users",
        targetIds: [uA1.user.id],
        imageUrl: null as any,
      });
      notificationIds.push(sendNull.notificationId);
      expect(sendNull.success).toBe(true);
      const [rowNull] = await db.select().from(notifications).where(eq(notifications.id, sendNull.notificationId));
      expect(rowNull.imageUrl).toBeNull();

      const sendOmitted = await notifA1.send({
        title: "Texto sem imageUrl",
        content: "Campo omitido",
        targetType: "all",
      });
      notificationIds.push(sendOmitted.notificationId);
      expect(sendOmitted.success).toBe(true);

      await expect(notifA1.send({
        title: "Literal null",
        content: "Deve ser rejeitado",
        targetType: "all",
        imageUrl: "null",
      })).rejects.toThrow();

      await expect(notifA1.send({
        title: "Scheme perigoso",
        content: "Deve ser rejeitado",
        targetType: "all",
        imageUrl: "javascript:alert(1)",
      })).rejects.toThrow();

      // 3. Blind search oracle protection across same-tenant admins
      const a2SearchBySecretUser = await notifA2.list({ search: "ClienteSecretoA1", limit: 50, offset: 0 });
      expect(a2SearchBySecretUser.total).toBe(0);
      const a2SearchBySecretGroup = await notifA2.list({ search: "SegredoGrupoA1", limit: 50, offset: 0 });
      expect(a2SearchBySecretGroup.total).toBe(0);

      // 4. Schedules imageUrl: null + targetIds cleared on "all" + cross-admin isolation
      const schedA1 = schedulesRouter.createCaller(ctxFor(adminA1, devA1.token));
      const schedA2 = schedulesRouter.createCaller(ctxFor(adminA2, devA2.token));
      const createdSched = await schedA1.create({
        title: "Agendamento A1",
        content: "Conteúdo agendado",
        priority: "normal",
        targetType: "all",
        targetIds: [99999],
        scheduledFor: new Date(Date.now() + 3_600_000),
        recurrence: "none",
        imageUrl: null as any,
      });
      scheduleIds.push(createdSched.id);
      const [createdSchedRow] = await db.select().from(schedules).where(eq(schedules.id, createdSched.id));
      expect(createdSchedRow.targetIds).toEqual([]);
      expect(createdSchedRow.imageUrl).toBeNull();
      await expect(schedA2.toggle({ id: createdSched.id, isActive: false })).rejects.toMatchObject({ code: "NOT_FOUND" });
      await expect(schedA2.delete({ id: createdSched.id })).rejects.toMatchObject({ code: "NOT_FOUND" });

      // 5. IDOR fileKey claim protection & file access isolation
      const filesA1 = filesRouter.createCaller(ctxFor(adminA1, devA1.token));
      const filesA2 = filesRouter.createCaller(ctxFor(adminA2, devA2.token));
      const filesB1 = filesRouter.createCaller(ctxFor(adminB1, devB1.token));
      const uploadA1 = uploadRouter.createCaller(ctxFor(adminA1, devA1.token));
      const uploadA2 = uploadRouter.createCaller(ctxFor(adminA2, devA2.token));
      const uploadB1 = uploadRouter.createCaller(ctxFor(adminB1, devB1.token));
      const uploadUserA1 = uploadRouter.createCaller(ctxFor(uA1.user as any));
      const uploadUserB1 = uploadRouter.createCaller(ctxFor(uB1.user as any));
      const uploadResA = uploadRouter.createCaller(ctxFor(resellerUserA, devResA.token));

      // Cannot claim foreign tenant logo or another admin's prefix
      await expect(filesB1.createMetadata({
        filename: "logo.png",
        fileKey: `uploads/tenant-logos/${tenantA.id}/logo-real.png`,
        url: `/api/tenant-logo/${tenantA.id}`,
        mimeType: "image/png",
        fileSize: 100,
      })).rejects.toMatchObject({ code: "FORBIDDEN" });

      await expect(filesA2.createMetadata({
        filename: "stolen.png",
        fileKey: `uploads/${tenantA.id}/${adminA1.id}/secret.png`,
        url: `/api/media/uploads/${tenantA.id}/${adminA1.id}/secret.png`,
        mimeType: "image/png",
        fileSize: 100,
      })).rejects.toMatchObject({ code: "FORBIDDEN" });

      // Non-admin/owner roles blocked from uploading
      await expect(uploadUserA1.createPutUrl({ filename: "x.png", mimeType: "image/png", fileSize: 10 })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(uploadResA.createPutUrl({ filename: "x.png", mimeType: "image/png", fileSize: 10 })).rejects.toMatchObject({ code: "FORBIDDEN" });

      // Valid file owned by Admin A1 & attached to notification delivered to User A1
      const fileKeyA1 = `uploads/${tenantA.id}/${adminA1.id}/iso-${randomUUID()}.png`;
      const [fileA1] = await db.insert(files).values({
        tenantId: tenantA.id,
        filename: "anexo-a1.png",
        fileKey: fileKeyA1,
        url: fileKeyA1,
        mimeType: "image/png",
        fileSize: 256,
        uploadedBy: adminA1.id,
        isPublic: false,
      }).returning();
      fileIds.push(fileA1.id);

      const sendWithFile = await notifA1.send({
        title: "Com anexo privado",
        content: "Somente User A1 pode abrir",
        targetType: "users",
        targetIds: [uA1.user.id],
        imageUrl: fileKeyA1,
        attachmentFileKeys: [fileKeyA1],
      });
      notificationIds.push(sendWithFile.notificationId);

      // User A1 (recipient) can view attachments; User B1, Admin A2, Admin B1 CANNOT!
      const filesUserA1 = filesRouter.createCaller(ctxFor(uA1.user as any));
      const filesUserB1 = filesRouter.createCaller(ctxFor(uB1.user as any));
      expect((await filesUserA1.listByNotificationId({ notificationId: sendWithFile.notificationId })).data).toHaveLength(1);
      await expect(filesUserB1.listByNotificationId({ notificationId: sendWithFile.notificationId })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(filesA2.listByNotificationId({ notificationId: sendWithFile.notificationId })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(uploadUserB1.getFileUrl({ fileKey: fileKeyA1 })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(uploadA2.getFileUrl({ fileKey: fileKeyA1 })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(uploadB1.getFileUrl({ fileKey: fileKeyA1 })).rejects.toMatchObject({ code: "FORBIDDEN" });

      // Owner -> Admin A1 message with attachment: Admin A1 can read attachment, Admin A2 cannot!
      const ownerFileKey = `uploads/${tenantA.id}/${owner.id}/owner-${randomUUID()}.png`;
      const [ownerFile] = await db.insert(files).values({
        tenantId: tenantA.id,
        filename: "owner-msg.png",
        fileKey: ownerFileKey,
        url: ownerFileKey,
        mimeType: "image/png",
        fileSize: 128,
        uploadedBy: owner.id,
        isPublic: false,
      }).returning();
      fileIds.push(ownerFile.id);

      const ownerSend = await notifOwner.send({
        tenantId: tenantA.id,
        audience: "admins",
        title: "Aviso do Owner",
        content: "Exclusivo Admin A1",
        targetType: "users",
        targetIds: [adminA1.id],
        imageUrl: ownerFileKey,
        attachmentFileKeys: [ownerFileKey],
      });
      notificationIds.push(ownerSend.notificationId);
      expect((await filesA1.listByNotificationId({ notificationId: ownerSend.notificationId })).data).toHaveLength(1);
      expect((await uploadA1.getFileUrl({ fileKey: ownerFileKey })).url).toBeTruthy();
      await expect(filesA2.listByNotificationId({ notificationId: ownerSend.notificationId })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(uploadA2.getFileUrl({ fileKey: ownerFileKey })).rejects.toMatchObject({ code: "FORBIDDEN" });

      // 6. User A1 vs User B1 delivery IDOR
      const inboxUserA1 = notificationsRouter.createCaller(ctxFor(uA1.user as any));
      const inboxUserB1 = notificationsRouter.createCaller(ctxFor(uB1.user as any));
      const listA1 = await inboxUserA1.inboxList({ limit: 20, offset: 0 });
      expect(listA1.data.length).toBeGreaterThanOrEqual(2);
      const deliveryIdA1 = listA1.data[0].deliveryId;
      await inboxUserB1.markAsRead({ deliveryId: deliveryIdA1 });
      const [deliveryAfterCrossRead] = await db.select().from(deliveries).where(eq(deliveries.id, deliveryIdA1));
      expect(deliveryAfterCrossRead.isRead).toBe(false);
      await expect(inboxUserB1.setFeedback({ deliveryId: deliveryIdA1, feedback: "liked" })).rejects.toMatchObject({ code: "NOT_FOUND" });

      // 7. Marketing cross-admin isolation
      const mktA1 = marketingRouter.createCaller(ctxFor(adminA1, devA1.token));
      const mktA2 = marketingRouter.createCaller(ctxFor(adminA2, devA2.token));
      const tplA1 = await mktA1.create({ scope: "personal", segment: "generic", title: "Tpl A1", body: "Corpo exclusivo A1" });
      templateIds.push(tplA1.id);
      await expect(mktA2.duplicatePersonal({ id: tplA1.id })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(mktA2.remove({ id: tplA1.id })).rejects.toMatchObject({ code: "FORBIDDEN" });

      // 8. Reseller A vs Reseller B isolation + Reseller suspension enforcement
      const resCallerA = resellerRouter.createCaller(ctxFor(resellerUserA, devResA.token));
      const resCallerB = resellerRouter.createCaller(ctxFor(resellerUserB, devResB.token));
      expect((await resCallerA.listTenants()).map((t) => t.id)).toEqual([tenantRA.id]);
      expect((await resCallerB.listTenants()).map((t) => t.id)).toEqual([tenantRB.id]);
      await expect(resCallerA.updateTenant({ id: tenantRB.id, name: "Hack" })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(resCallerA.deleteTenant(tenantRB.id)).rejects.toMatchObject({ code: "FORBIDDEN" });

      await db.update(resellers).set({ status: "suspended" }).where(eq(resellers.id, resellerA.id));
      await expect(resCallerA.listTenants()).rejects.toMatchObject({ code: "FORBIDDEN" });
      await db.update(resellers).set({ status: "active" }).where(eq(resellers.id, resellerA.id));

      // 9. Owner self-protection against demotion/deletion
      const superCaller = superAdminRouter.createCaller(ctxFor(owner, devOwner.token));
      await expect(superCaller.deleteAdmin(owner.id)).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(superCaller.updateAdmin({ id: owner.id, role: "admin", tenantId: tenantA.id })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(superCaller.promoteToAdmin({ userId: owner.id, tenantId: tenantA.id })).rejects.toMatchObject({ code: "FORBIDDEN" });

      // Referrals isolation + suspended tenant guard (checked while adminA2 still has valid trusted device)
      const refUserA1 = referralsRouter.createCaller(ctxFor(uA1.user as any));
      const inviteA1 = await refUserA1.createInvite();
      inviteIds.push(inviteA1.id);
      const tokenA1 = inviteA1.inviteUrl.split("/convite/")[1];
      const refA2 = referralsRouter.createCaller(ctxFor(adminA2, devA2.token));
      await expect(refA2.confirmSubscriptionManual({ inviteId: inviteA1.id, paymentMethod: "pix" })).rejects.toMatchObject({ code: "NOT_FOUND" });

      await db.update(tenants).set({ status: "suspended" }).where(eq(tenants.id, tenantA.id));
      const refPublic = referralsRouter.createCaller(ctxFor(null as any));
      await expect(refPublic.accept({
        token: tokenA1,
        name: "Convidado Bloqueado",
        loginId: `iso-inv-${randomUUID().slice(0, 6)}`,
        password: "UserPass-9",
      })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await db.update(tenants).set({ status: "active" }).where(eq(tenants.id, tenantA.id));

      // 10. Session + FCM revocation on security.revokeDevice and tenant.deleteUser
      const sessionId = randomUUID();
      const installId = randomUUID();
      const refreshHash = hashToken(randomBytes(24).toString("hex"));
      await db.insert(authSessions).values({ id: sessionId, userId: adminA2.id, expiresAt: future });
      await db.insert(nativeRefreshTokens).values({ tokenHash: refreshHash, sessionId, deviceHash: devA2.tokenHash });
      await db.insert(nativeInstallations).values({ id: installId, sessionId });
      await db.insert(nativeFcmTokens).values({
        installationId: installId,
        tokenHash: hashToken(`fcm-${randomUUID()}`),
        encryptedToken: "enc-placeholder",
        tenantId: tenantA.id,
      });

      const secA2 = securityRouter.createCaller(ctxFor(adminA2, devA2.token));
      await secA2.revokeDevice({ id: devA2.deviceId });
      const [revokedSession] = await db.select().from(authSessions).where(eq(authSessions.id, sessionId));
      expect(revokedSession.revokedAt).not.toBeNull();
      const remainingFcm = await db.select().from(nativeFcmTokens).where(eq(nativeFcmTokens.installationId, installId));
      expect(remainingFcm).toHaveLength(0);

      // Push SSRF protection
      const pushUserA1 = pushRouter.createCaller(ctxFor(uA1.user as any));
      await expect(pushUserA1.subscribe({
        endpoint: "http://127.0.0.1:8080/internal",
        keys: { p256dh: "k1", auth: "a1" },
      })).rejects.toMatchObject({ code: "BAD_REQUEST" });
      await expect(pushUserA1.subscribe({
        endpoint: "https://169.254.169.254/latest/meta-data",
        keys: { p256dh: "k1", auth: "a1" },
      })).rejects.toMatchObject({ code: "BAD_REQUEST" });

      // Delete User A1 revokes user's sessions & push subscriptions atomically
      const userSessionId = randomUUID();
      await db.insert(authSessions).values({ id: userSessionId, userId: uA1.user.id, expiresAt: future });
      await db.insert(pushSubscriptions).values({
        userId: uA1.user.id,
        tenantId: tenantA.id,
        endpoint: `https://fcm.googleapis.com/fcm/send/${randomUUID()}`,
        p256dh: "key-p256",
        auth: "key-auth",
      });
      await tenantA1.deleteUser({ id: uA1.user.id });
      expect(await db.select().from(pushSubscriptions).where(eq(pushSubscriptions.userId, uA1.user.id))).toHaveLength(0);
      const userSessionsAfter = await db.select().from(authSessions).where(eq(authSessions.id, userSessionId));
      expect(userSessionsAfter.filter((row) => !row.revokedAt)).toHaveLength(0);
    } finally {
      if (inviteIds.length) await db.delete(referralInvites).where(inArray(referralInvites.id, inviteIds));
      if (templateIds.length) await db.delete(marketingTemplates).where(inArray(marketingTemplates.id, templateIds));
      if (scheduleIds.length) await db.delete(schedules).where(inArray(schedules.id, scheduleIds));
      if (userIds.length) await db.delete(schedules).where(inArray(schedules.createdBy, userIds));
      if (notificationIds.length) {
        await db.delete(jobQueue).where(inArray(jobQueue.dedupeKey, notificationIds.map((id) => `notification:${id}:dispatch`)));
        await db.delete(deliveries).where(inArray(deliveries.notificationId, notificationIds));
        await db.delete(notifications).where(inArray(notifications.id, notificationIds));
      }
      if (fileIds.length) await db.delete(files).where(inArray(files.id, fileIds));
      if (groupIds.length) {
        await db.delete(userGroups).where(inArray(userGroups.groupId, groupIds));
        await db.delete(groups).where(inArray(groups.id, groupIds));
      }
      if (userIds.length) {
        await db.delete(securityEvents).where(inArray(securityEvents.userId, userIds));
        await db.delete(adminSecurity).where(inArray(adminSecurity.userId, userIds));
        await db.delete(trustedDevices).where(inArray(trustedDevices.userId, userIds));
        await db.delete(pushSubscriptions).where(inArray(pushSubscriptions.userId, userIds));
        await db.delete(authSessions).where(inArray(authSessions.userId, userIds));
      }
      if (resellerIds.length) await db.delete(resellers).where(inArray(resellers.id, resellerIds));
      if (userIds.length) await db.delete(users).where(inArray(users.id, userIds));
      if (tenantIds.length) {
        await db.delete(tenantDailyUsage).where(inArray(tenantDailyUsage.tenantId, tenantIds));
        await db.delete(tenants).where(inArray(tenants.id, tenantIds));
      }
    }
  }, 60000);
});
