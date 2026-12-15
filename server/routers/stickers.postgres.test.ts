import { randomBytes, randomUUID } from "node:crypto";
import { deflateSync } from "node:zlib";
import { describe, expect, it } from "vitest";
import { eq, inArray } from "drizzle-orm";
import {
  deliveries,
  files,
  notifications,
  personalStickers,
  resellers,
  tenants,
  trustedDevices,
  users,
} from "../../drizzle/schema";
import { getDb } from "../db";
import { hashToken } from "../_core/deviceSecurity";
import { hashPassword } from "../_core/password";
import { stickersRouter } from "./stickers";
import { notificationsRouter } from "./notifications";
import { uploadRouter } from "./upload";
import { filesRouter } from "./files";
import { storageReadBytes } from "../storage";

const pgDescribe = process.env.NOTIFIQUEME_TEST_PG_URL ? describe : describe.skip;

function crc32(buf: Buffer): number {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) {
    c ^= buf[i];
    for (let k = 0; k < 8; k++) {
      c = (c >>> 1) ^ (c & 1 ? 0xedb88320 : 0);
    }
  }
  return (c ^ 0xffffffff) >>> 0;
}

function pngChunk(type: string, data: Buffer): Buffer {
  const len = Buffer.alloc(4);
  len.writeUInt32BE(data.length, 0);
  const typeBuf = Buffer.from(type, "ascii");
  const crcBuf = Buffer.alloc(4);
  crcBuf.writeUInt32BE(crc32(Buffer.concat([typeBuf, data])), 0);
  return Buffer.concat([len, typeBuf, data, crcBuf]);
}

/** Creates a valid, spec-compliant RGBA PNG with genuine transparency. */
function makeTransparentPng(width = 32, height = 32): Buffer {
  const signature = Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(width, 0);
  ihdr.writeUInt32BE(height, 4);
  ihdr[8] = 8; // 8-bit depth
  ihdr[9] = 6; // RGBA
  ihdr[10] = 0;
  ihdr[11] = 0;
  ihdr[12] = 0;

  const rawRows: Buffer[] = [];
  for (let y = 0; y < height; y++) {
    const row = Buffer.alloc(1 + width * 4);
    row[0] = 0; // filter None
    for (let x = 0; x < width; x++) {
      const off = 1 + x * 4;
      const inside = x >= 4 && x < width - 4 && y >= 4 && y < height - 4;
      row[off] = inside ? 239 : 0;
      row[off + 1] = inside ? 68 : 0;
      row[off + 2] = inside ? 68 : 0;
      row[off + 3] = inside ? 255 : 0; // transparent border
    }
    rawRows.push(row);
  }
  const idat = deflateSync(Buffer.concat(rawRows));
  return Buffer.concat([
    signature,
    pngChunk("IHDR", ihdr),
    pngChunk("IDAT", idat),
    pngChunk("IEND", Buffer.alloc(0)),
  ]);
}

function makeWebpVp8lAlpha(width = 32, height = 32): Buffer {
  const buf = Buffer.alloc(36);
  buf.write("RIFF", 0, "ascii");
  buf.writeUInt32LE(28, 4);
  buf.write("WEBP", 8, "ascii");
  buf.write("VP8L", 12, "ascii");
  buf.writeUInt32LE(16, 16);
  buf[20] = 0x2f;
  const bits = ((width - 1) & 0x3fff) | (((height - 1) & 0x3fff) << 14) | (1 << 28);
  buf.writeUInt32LE(bits >>> 0, 21);
  return buf;
}

function ctxFor(user: typeof users.$inferSelect, deviceToken?: string) {
  return {
    user,
    req: {
      protocol: "https",
      get: (header: string) => (header.toLowerCase() === "host" ? "notifique-me.work" : undefined),
      headers: {
        ...(deviceToken ? { cookie: `nm_trusted_device=${deviceToken}` } : {}),
        "user-agent": "stickers-postgres-test",
        "x-forwarded-for": `stk-${randomBytes(6).toString("hex")}`,
      },
    } as any,
    res: { setHeader() {}, clearCookie() {} } as any,
    sessionCookieName: "test-session",
  } as any;
}

pgDescribe("Personal Stickers sync, cross-platform parity & strict isolation on PostgreSQL", () => {
  it("syncs stickers across Android/PWA, preserves transparency and originals, and blocks all IDOR/cross-user access", async () => {
    if (process.env.NODE_ENV !== "test" || process.env.DATABASE_URL !== process.env.NOTIFIQUEME_TEST_PG_URL) {
      throw new Error("Isolated test database required");
    }

    const db = await getDb();
    const tenantIds: number[] = [];
    const userIds: number[] = [];
    const resellerIds: number[] = [];
    const notificationIds: number[] = [];

    const mkDevice = async (userId: number) => {
      const token = randomBytes(32).toString("base64url");
      await db.insert(trustedDevices).values({
        userId,
        tokenHash: hashToken(token),
        deviceName: "Sticker Parity Test Device",
        userAgent: "stickers-postgres-test",
        createdAt: new Date(),
        lastSeenAt: new Date(),
      } as any);
      return token;
    };

    try {
      const tag = randomUUID().slice(0, 8);
      const pw = hashPassword("StickerTest#2026");

      const [tenantA] = await db.insert(tenants).values({
        name: `Sticker Tenant A ${tag}`,
        slug: `stk-ta-${tag}`,
        status: "active",
        plan: "pro",
      } as any).returning();
      const [tenantB] = await db.insert(tenants).values({
        name: `Sticker Tenant B ${tag}`,
        slug: `stk-tb-${tag}`,
        status: "active",
        plan: "pro",
      } as any).returning();
      tenantIds.push(tenantA.id, tenantB.id);

      const [owner] = await db.insert(users).values({
        openId: `stk-owner-${tag}`,
        name: "Owner Sticker",
        email: `stk-owner-${tag}@example.com`,
        role: "owner",
        tenantId: tenantA.id,
        passwordHash: pw,
      } as any).returning();

      const [resellerUser] = await db.insert(users).values({
        openId: `stk-res-${tag}`,
        name: "Reseller Sticker",
        email: `stk-res-${tag}@example.com`,
        role: "reseller",
        tenantId: null,
        passwordHash: pw,
      } as any).returning();

      const [resellerRow] = await db.insert(resellers).values({
        name: `Reseller ${tag}`,
        slug: `stk-res-${tag}`,
        userId: resellerUser.id,
        status: "active",
      } as any).returning();
      resellerIds.push(resellerRow.id);

      const [adminA1] = await db.insert(users).values({
        openId: `stk-admin-a1-${tag}`,
        name: "Admin A1",
        email: `stk-admin-a1-${tag}@example.com`,
        role: "admin",
        tenantId: tenantA.id,
        passwordHash: pw,
      } as any).returning();

      const [adminA2] = await db.insert(users).values({
        openId: `stk-admin-a2-${tag}`,
        name: "Admin A2",
        email: `stk-admin-a2-${tag}@example.com`,
        role: "admin",
        tenantId: tenantA.id,
        passwordHash: pw,
      } as any).returning();

      const [adminB1] = await db.insert(users).values({
        openId: `stk-admin-b1-${tag}`,
        name: "Admin B1",
        email: `stk-admin-b1-${tag}@example.com`,
        role: "admin",
        tenantId: tenantB.id,
        passwordHash: pw,
      } as any).returning();

      const [userA1] = await db.insert(users).values({
        openId: `stk-user-a1-${tag}`,
        name: "User A1",
        email: `stk-user-a1-${tag}@example.com`,
        role: "user",
        tenantId: tenantA.id,
        createdByAdminId: adminA1.id,
        passwordHash: pw,
      } as any).returning();

      userIds.push(owner.id, resellerUser.id, adminA1.id, adminA2.id, adminB1.id, userA1.id);

      const devOwner = await mkDevice(owner.id);
      const devReseller = await mkDevice(resellerUser.id);
      const devAdminA1 = await mkDevice(adminA1.id);
      const devAdminA2 = await mkDevice(adminA2.id);
      const devAdminB1 = await mkDevice(adminB1.id);

      const stickersOwner = stickersRouter.createCaller(ctxFor(owner, devOwner));
      const stickersReseller = stickersRouter.createCaller(ctxFor(resellerUser, devReseller));
      const stickersAdminA1 = stickersRouter.createCaller(ctxFor(adminA1, devAdminA1));
      const stickersAdminA2 = stickersRouter.createCaller(ctxFor(adminA2, devAdminA2));
      const stickersAdminB1 = stickersRouter.createCaller(ctxFor(adminB1, devAdminB1));
      const stickersUserA1 = stickersRouter.createCaller(ctxFor(userA1));

      const notifAdminA1 = notificationsRouter.createCaller(ctxFor(adminA1, devAdminA1));
      const uploadUserA1 = uploadRouter.createCaller(ctxFor(userA1));
      const uploadAdminA1 = uploadRouter.createCaller(ctxFor(adminA1, devAdminA1));
      const filesUserA1 = filesRouter.createCaller(ctxFor(userA1));

      const pngBytes = makeTransparentPng(64, 64);
      const webpBytes = makeWebpVp8lAlpha(48, 48);

      // 1. Android creates transparent PNG sticker -> synced and visible on PWA
      const createdAndroid = await stickersAdminA1.create({
        name: "Selo VIP Android",
        category: "promocoes",
        mimeType: "image/png",
        fileData: `data:image/png;base64,${pngBytes.toString("base64")}`,
        hasTransparency: true,
        sourcePlatform: "android",
      });
      expect(createdAndroid.success).toBe(true);
      expect(createdAndroid.sticker.width).toBe(64);
      expect(createdAndroid.sticker.height).toBe(64);
      expect(createdAndroid.sticker.hasTransparency).toBe(true);
      expect(createdAndroid.sticker.sourcePlatform).toBe("android");
      expect(createdAndroid.sticker.fileKey).toMatch(new RegExp(`^uploads/${tenantA.id}/${adminA1.id}/stickers/`));

      // 2. PWA creates transparent WebP sticker -> synced and visible on Android
      const createdPwa = await stickersAdminA1.create({
        name: "Figurinha WebP PWA",
        category: "avisos",
        mimeType: "image/webp",
        fileData: `data:image/webp;base64,${webpBytes.toString("base64")}`,
        hasTransparency: true,
        sourcePlatform: "pwa",
      });
      expect(createdPwa.sticker.width).toBe(48);
      expect(createdPwa.sticker.height).toBe(48);
      expect(createdPwa.sticker.mimeType).toBe("image/webp");
      expect(createdPwa.sticker.sourcePlatform).toBe("pwa");

      const listA1 = await stickersAdminA1.list();
      expect(listA1.data.map((s) => s.id)).toEqual(
        expect.arrayContaining([createdAndroid.sticker.id, createdPwa.sticker.id])
      );

      // Filter by category and search
      const filteredPromo = await stickersAdminA1.list({ category: "promocoes" });
      expect(filteredPromo.data).toHaveLength(1);
      expect(filteredPromo.data[0].id).toBe(createdAndroid.sticker.id);

      // 3. Reject spoofed binary / invalid dimensions
      await expect(
        stickersAdminA1.create({
          name: "Spoof",
          mimeType: "image/png",
          fileData: Buffer.from("not-a-valid-png-file-payload-1234567890").toString("base64"),
          sourcePlatform: "pwa",
        })
      ).rejects.toMatchObject({ code: "BAD_REQUEST" });

      await expect(
        stickersAdminA1.create({
          name: "Tiny",
          mimeType: "image/png",
          fileData: makeTransparentPng(8, 8).toString("base64"),
          sourcePlatform: "android",
        })
      ).rejects.toMatchObject({ code: "BAD_REQUEST" });

      // 4. Strict Multi-User, Multi-Tenant & IDOR isolation
      // Same tenant, DIFFERENT admin (Admin A2) cannot see, edit, delete, or attach Admin A1's stickers
      expect((await stickersAdminA2.list()).data).toHaveLength(0);
      await expect(stickersAdminA2.update({ id: createdAndroid.sticker.id, name: "Hacked" })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(stickersAdminA2.delete({ id: createdAndroid.sticker.id })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(stickersAdminA2.prepareAttachment({ id: createdAndroid.sticker.id })).rejects.toMatchObject({ code: "FORBIDDEN" });

      // Different tenant (Admin B1) blocked from spoofing tenantId or touching A1's sticker
      await expect(stickersAdminB1.list({ tenantId: tenantA.id })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(
        stickersAdminB1.create({
          tenantId: tenantA.id,
          name: "CrossTenant",
          mimeType: "image/png",
          fileData: pngBytes.toString("base64"),
          sourcePlatform: "pwa",
        })
      ).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(stickersAdminB1.prepareAttachment({ id: createdAndroid.sticker.id })).rejects.toMatchObject({ code: "FORBIDDEN" });

      // User & Reseller blocked
      await expect(stickersUserA1.list()).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(stickersReseller.list()).rejects.toMatchObject({ code: "FORBIDDEN" });

      // Owner only sees Owner's own personal stickers, not Admin A1's
      expect((await stickersOwner.list({ tenantId: tenantA.id })).data).toHaveLength(0);
      await expect(stickersOwner.delete({ id: createdAndroid.sticker.id })).rejects.toMatchObject({ code: "FORBIDDEN" });
      await expect(stickersOwner.prepareAttachment({ id: createdAndroid.sticker.id })).rejects.toMatchObject({ code: "FORBIDDEN" });

      // 5. Sticker rename/update works for owner of sticker
      const renamed = await stickersAdminA1.update({
        id: createdAndroid.sticker.id,
        name: "Selo VIP Atualizado",
        category: "destaques",
      });
      expect(renamed.sticker.name).toBe("Selo VIP Atualizado");
      expect(renamed.sticker.category).toBe("destaques");

      // 6. Reuse & Original Preservation: prepareAttachment creates independent copy & sends cleanly
      const prep1 = await stickersAdminA1.prepareAttachment({ id: createdAndroid.sticker.id });
      expect(prep1.fileKey).not.toBe(createdAndroid.sticker.fileKey);
      expect(prep1.fileId).not.toBe(createdAndroid.sticker.fileId);
      expect(prep1.mimeType).toBe("image/png");

      const sent1 = await notifAdminA1.send({
        title: "Teste figurinha cross-platform",
        content: "Enviando figurinha criada no Android",
        priority: "normal",
        targetType: "users",
        targetIds: [userA1.id],
        imageUrl: prep1.fileKey,
        attachmentFileKeys: [prep1.fileKey],
      });
      notificationIds.push(Number(sent1.notificationId));

      // Recipient User A1 can access the sent attachment (and byte-for-byte PNG transparency is preserved!)
      const userUrl = await uploadUserA1.getFileUrl({ fileKey: prep1.fileKey });
      expect(userUrl.success).toBe(true);
      expect(userUrl.url).toContain("/api/media?fileKey=");
      const storedAttachmentBytes = await storageReadBytes(prep1.fileKey);
      expect(storedAttachmentBytes.equals(pngBytes)).toBe(true);

      // The SAME sticker can be reused a second time without conflict!
      const prep2 = await stickersAdminA1.prepareAttachment({ id: createdAndroid.sticker.id });
      expect(prep2.fileKey).not.toBe(prep1.fileKey);
      expect(prep2.fileKey).not.toBe(createdAndroid.sticker.fileKey);

      // Deleting the personal sticker does NOT break the already-sent notification attachment
      const deleted = await stickersAdminA1.delete({ id: createdAndroid.sticker.id });
      expect(deleted.success).toBe(true);

      const userAttachmentsAfterDelete = await filesUserA1.listByNotificationId({
        notificationId: Number(sent1.notificationId),
      });
      expect(userAttachmentsAfterDelete.data).toHaveLength(1);
      expect(userAttachmentsAfterDelete.data[0].fileKey).toBe(prep1.fileKey);

      // 7. Edited image uploaded from PWA/Android via upload.upload preserves original PNG bytes & sends
      const editedUpload = await uploadAdminA1.upload({
        filename: "foto-editada.png",
        mimeType: "image/png",
        fileData: `data:image/png;base64,${pngBytes.toString("base64")}`,
      });
      expect(editedUpload.success).toBe(true);
      const sentEdited = await notifAdminA1.send({
        title: "Foto editada no Estúdio",
        content: "Compatibilidade Android <-> PWA",
        priority: "normal",
        targetType: "users",
        targetIds: [userA1.id],
        imageUrl: editedUpload.fileKey,
        attachmentFileKeys: [editedUpload.fileKey],
      });
      notificationIds.push(Number(sentEdited.notificationId));
      const fetchedEditedBytes = await storageReadBytes(editedUpload.fileKey);
      expect(fetchedEditedBytes.equals(pngBytes)).toBe(true);
    } finally {
      if (notificationIds.length) {
        await db.delete(deliveries).where(inArray(deliveries.notificationId, notificationIds));
        await db.delete(notifications).where(inArray(notifications.id, notificationIds));
      }
      if (userIds.length) {
        await db.delete(personalStickers).where(inArray(personalStickers.userId, userIds));
        await db.delete(files).where(inArray(files.uploadedBy, userIds));
        await db.delete(trustedDevices).where(inArray(trustedDevices.userId, userIds));
      }
      if (resellerIds.length) {
        await db.delete(resellers).where(inArray(resellers.id, resellerIds));
      }
      if (userIds.length) {
        await db.delete(users).where(inArray(users.id, userIds));
      }
      if (tenantIds.length) {
        await db.delete(tenants).where(inArray(tenants.id, tenantIds));
      }
    }
  });
});
