import { randomUUID } from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import type { Server } from "node:http";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { and, eq, inArray } from "drizzle-orm";
import { createApp } from "./app";
import { getDb } from "../db";
import { authSessions, files, tenants, users, fileUploadLifecycle, schedules, notifications } from "../../drizzle/schema";
import { LOCAL_UPLOADS_DIR } from "../storage";
import { sdk } from "./sdk";
import { revokeAuthSession } from "./authSessions";
import { findAbandonedUploadCandidates, reserveAbandonedUpload, recoverStaleUploadReservations, lockConfirmedUploadReferences, lockMetadataRegistration } from "./uploadLifecycle";

const enabled = Boolean(process.env.NOTIFIQUEME_TEST_PG_URL);
const pgDescribe = enabled ? describe : describe.skip;

pgDescribe("HTTP media authorization with PostgreSQL", () => {
  let server: Server | undefined;
  let baseUrl = "";
  let tenantId = 0;
  let userId = 0;
  let otherUserId = 0;
  let otherTenantId = 0;
  let crossTenantUserId = 0;
  let fileId = 0;
  let fileKey = "";
  let absoluteFile = "";
  let sessionToken = "";
  let otherSessionToken = "";
  let crossTenantSessionToken = "";

  beforeAll(async () => {
    const db = await getDb();
    const suffix = randomUUID();
    const [tenant] = await db.insert(tenants).values({
      name: "CI media tenant",
      slug: `ci-media-${suffix.slice(0, 12)}`,
      status: "active",
    }).returning({ id: tenants.id });
    tenantId = tenant.id;

    const [user] = await db.insert(users).values({
      openId: `ci-media-user-${suffix.slice(0, 20)}`,
      role: "user",
      tenantId,
      name: "CI Media User",
    }).returning({ id: users.id });
    userId = user.id;

    const [otherUser] = await db.insert(users).values({
      openId: `ci-media-other-${suffix.slice(0, 18)}`,
      role: "user",
      tenantId,
      name: "CI Other User",
    }).returning({ id: users.id });
    otherUserId = otherUser.id;

    const [otherTenant] = await db.insert(tenants).values({
      name: "CI isolated tenant",
      slug: `ci-media-other-${suffix.slice(0, 10)}`,
      status: "active",
    }).returning({ id: tenants.id });
    otherTenantId = otherTenant.id;
    const [crossTenantUser] = await db.insert(users).values({
      openId: `ci-media-cross-${suffix.slice(0, 16)}`,
      role: "user",
      tenantId: otherTenantId,
      name: "CI Cross Tenant User",
    }).returning({ id: users.id });
    crossTenantUserId = crossTenantUser.id;

    const fileName = `${suffix}.png`;
    fileKey = `uploads/${tenantId}/${userId}/${fileName}`;
    const relativePath = `${tenantId}/${userId}/${fileName}`;
    absoluteFile = path.join(LOCAL_UPLOADS_DIR, relativePath);
    fs.mkdirSync(path.dirname(absoluteFile), { recursive: true });
    // Small valid PNG signature payload is sufficient to test protected file delivery.
    fs.writeFileSync(absoluteFile, Buffer.from([
      0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a,
      0x00, 0x00, 0x00, 0x00,
    ]));

    const [file] = await db.insert(files).values({
      tenantId,
      filename: fileName,
      fileKey,
      url: `/uploads/${relativePath}`,
      mimeType: "image/png",
      fileSize: fs.statSync(absoluteFile).size,
      uploadedBy: userId,
      isPublic: false,
    }).returning({ id: files.id });
    fileId = file.id;

    sessionToken = await sdk.createSessionToken(
      `ci-media-user-${suffix.slice(0, 20)}`,
      { expectedUserId: userId },
    );
    otherSessionToken = await sdk.createSessionToken(
      `ci-media-other-${suffix.slice(0, 18)}`,
      { expectedUserId: otherUserId },
    );
    crossTenantSessionToken = await sdk.createSessionToken(
      `ci-media-cross-${suffix.slice(0, 16)}`,
      { expectedUserId: crossTenantUserId },
    );

    const app = await createApp();
    server = app.listen(0);
    await new Promise<void>((resolve, reject) => {
      server!.once("error", reject);
      server!.once("listening", resolve);
    });
    const address = server.address();
    if (!address || typeof address === "string") throw new Error("Could not resolve ephemeral HTTP port");
    baseUrl = `http://127.0.0.1:${address.port}`;
  }, 30_000);

  afterAll(async () => {
    if (server) await new Promise<void>((resolve) => server!.close(() => resolve()));
    if (enabled) {
      const db = await getDb();
      if (fileId) await db.delete(files).where(eq(files.id, fileId));
      const ids = [userId, otherUserId, crossTenantUserId].filter(Boolean);
      if (ids.length) {
        await db.delete(authSessions).where(inArray(authSessions.userId, ids));
        await db.delete(users).where(inArray(users.id, ids));
      }
      if (tenantId) await db.delete(tenants).where(eq(tenants.id, tenantId));
      if (otherTenantId) await db.delete(tenants).where(eq(tenants.id, otherTenantId));
    }
    if (absoluteFile && fs.existsSync(absoluteFile)) fs.unlinkSync(absoluteFile);
  }, 30_000);

  const cookie = (token: string) => `${sdk.COOKIE_NAME}=${encodeURIComponent(token)}`;

  it("rejects direct /uploads access without an authenticated session", async () => {
    const response = await fetch(`${baseUrl}/uploads/${tenantId}/${userId}/${path.basename(fileKey)}`);
    expect(response.status).toBe(401);
  });

  it("serves a private local file only to its owning user", async () => {
    const allowed = await fetch(`${baseUrl}/uploads/${tenantId}/${userId}/${path.basename(fileKey)}`, {
      headers: { Cookie: cookie(sessionToken) },
    });
    expect(allowed.status).toBe(200);
    expect(allowed.headers.get("cache-control")).toContain("private");
    expect(Buffer.from(await allowed.arrayBuffer()).subarray(0, 8)).toEqual(
      Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    );

    const denied = await fetch(`${baseUrl}/api/media?fileKey=${encodeURIComponent(fileKey)}`, {
      headers: { Cookie: cookie(otherSessionToken) },
    });
    expect(denied.status).toBe(403);
  });

  it("does not expose a tracked upload before persistent confirmation", async () => {
    const db = await getDb();
    await db.insert(fileUploadLifecycle).values({
      fileId,
      state: "PENDING",
      createdAt: new Date(),
      expiresAt: new Date(Date.now() + 15 * 60_000),
    });
    try {
      const response = await fetch(`${baseUrl}/api/media?fileKey=${encodeURIComponent(fileKey)}`, {
        headers: { Cookie: cookie(sessionToken) },
      });
      expect(response.status).toBe(404);
    } finally {
      await db.delete(fileUploadLifecycle).where(eq(fileUploadLifecycle.fileId, fileId));
    }
  });

  it("finds only old unreferenced pending uploads without mutating any records", async () => {
    const db = await getDb();
    const createdAt = new Date(Date.now() - 72 * 60 * 60_000);
    const expiredAt = new Date(Date.now() - 48 * 60 * 60_000);
    const ids: number[] = [];
    const scheduleIds: number[] = [];
    const notificationIds: number[] = [];
    async function fixture(label: string, state: string | null, options: { recent?: boolean; isPublic?: boolean; key?: string } = {}) {
      const key = options.key ?? `uploads/${tenantId}/${userId}/${randomUUID()}-${label}.png`;
      const [file] = await db.insert(files).values({
        tenantId, uploadedBy: userId, filename: label + ".png", fileKey: key,
        url: "", mimeType: "image/png", fileSize: 12, isPublic: options.isPublic ?? false,
      }).returning({ id: files.id });
      ids.push(file.id);
      if (state) await db.insert(fileUploadLifecycle).values({
        fileId: file.id, state, createdAt,
        expiresAt: options.recent ? new Date(Date.now() + 60_000) : expiredAt,
        confirmedAt: state === "CONFIRMED" ? createdAt : null,
      });
      return { id: file.id, key };
    }
    try {
      const abandoned = await fixture("abandoned", "PENDING");
      await fixture("legacy", null);
      await fixture("confirmed", "CONFIRMED");
      await fixture("recent", "PENDING", { recent: true });
      await fixture("public", "PENDING", { isPublic: true });
      await fixture("rejected", "REJECTED");
      const duplicate = await fixture("duplicate", "PENDING");
      await fixture("duplicate-alias", null, { key: duplicate.key });
      const scheduled = await fixture("scheduled", "PENDING");
      const [schedule] = await db.insert(schedules).values({
        tenantId, createdBy: userId, title: "CI only", content: "CI only",
        imageUrl: scheduled.key, scheduledFor: new Date(), isActive: false,
      }).returning({ id: schedules.id });
      scheduleIds.push(schedule.id);
      const referenced = await fixture("notification", "PENDING");
      const [notification] = await db.insert(notifications).values({
        tenantId, createdBy: userId, title: "CI only", content: "CI only",
        imageUrl: referenced.key,
      }).returning({ id: notifications.id });
      notificationIds.push(notification.id);
      const logo = await fixture("logo", "PENDING");
      await db.update(tenants).set({ brandLogoFileKey: logo.key }).where(eq(tenants.id, tenantId));

      const proxyReferenced = await fixture("proxy-reference", "PENDING");
      const [proxySchedule] = await db.insert(schedules).values({
        tenantId, createdBy: userId, title: "CI proxy reference", content: "CI only",
        imageUrl: "/api/media?fileKey=" + encodeURIComponent(proxyReferenced.key),
        scheduledFor: new Date(), isActive: false,
      }).returning({ id: schedules.id });
      scheduleIds.push(proxySchedule.id);
      const signedReferenced = await fixture("signed-reference", "PENDING");
      const [signedNotification] = await db.insert(notifications).values({
        tenantId, createdBy: userId, title: "CI signed reference", content: "CI only",
        imageUrl: "https://example.invalid/" + signedReferenced.key + "?X-Amz-Signature=test",
      }).returning({ id: notifications.id });
      notificationIds.push(signedNotification.id);
      const logoUrlReferenced = await fixture("logo-url-reference", "PENDING");
      await db.update(tenants).set({
        brandLogoUrl: "/api/media?fileKey=" + encodeURIComponent(logoUrlReferenced.key),
      }).where(eq(tenants.id, tenantId));
      const aliasReferenced = await fixture("metadata-url-reference", "PENDING");
      const aliasRow = await fixture("metadata-url-alias", null);
      await db.update(files).set({
        url: "/uploads/" + aliasReferenced.key.slice("uploads/".length),
      }).where(eq(files.id, aliasRow.id));
      const candidates = await findAbandonedUploadCandidates(db, 500);
      expect(candidates.filter((r: { fileId: number }) => ids.includes(r.fileId))
        .map((r: { fileId: number }) => r.fileId)).toEqual([abandoned.id]);
      const [unchanged] = await db.select().from(fileUploadLifecycle).where(eq(fileUploadLifecycle.fileId, abandoned.id));
      expect(unchanged.state).toBe("PENDING");
      const retained = await db.select({ id: files.id }).from(files).where(inArray(files.id, ids));
      expect(retained).toHaveLength(ids.length);
      await expect(findAbandonedUploadCandidates(db, 501)).rejects.toThrow(RangeError);

      // A known reference introduced after inventory must block reservation.
      const lateReference = await fixture("late-reference", "PENDING");
      await db.update(tenants).set({ brandLogoFileKey: lateReference.key }).where(eq(tenants.id, tenantId));
      expect(await reserveAbandonedUpload(db, lateReference.id)).toBeNull();
      for (const referenced of [proxyReferenced, signedReferenced, logoUrlReferenced, aliasReferenced]) {
        expect(await reserveAbandonedUpload(db, referenced.id)).toBeNull();
      }

      const results = await Promise.all(Array.from({ length: 12 }, () => reserveAbandonedUpload(db, abandoned.id)));
      expect(results.filter(Boolean)).toHaveLength(1);
      expect(results.find(Boolean)?.fileId).toBe(abandoned.id);
      expect(await reserveAbandonedUpload(db, abandoned.id)).toBeNull();
      const [reserved] = await db.select().from(fileUploadLifecycle).where(eq(fileUploadLifecycle.fileId, abandoned.id));
      expect(reserved.state).toBe("CLEANUP_PENDING");
      await expect(db.transaction(tx => lockConfirmedUploadReferences(tx, [abandoned.key])))
        .rejects.toMatchObject({ code: "PRECONDITION_FAILED" });
      await db.transaction(tx => lockConfirmedUploadReferences(tx, [fileKey]));
      await expect(db.transaction(tx => lockMetadataRegistration(tx, abandoned.key, tenantId, userId)))
        .rejects.toMatchObject({ code: "PRECONDITION_FAILED" });
      await expect(db.transaction(tx => lockMetadataRegistration(tx, fileKey, otherTenantId, crossTenantUserId)))
        .rejects.toMatchObject({ code: "FORBIDDEN" });
      await db.transaction(tx => lockMetadataRegistration(tx, fileKey, tenantId, userId));
      await db.transaction(tx => lockMetadataRegistration(tx, "uploads/new-" + randomUUID(), tenantId, userId));
      const [stillExists] = await db.select().from(files).where(eq(files.id, abandoned.id));
      expect(stillExists.fileKey).toBe(abandoned.key);

      // Confirmation and reservation compete on the same persisted row.
      const race = await fixture("confirmation-race", "PENDING");
      const [reservation, confirmation] = await Promise.all([
        reserveAbandonedUpload(db, race.id),
        db.update(fileUploadLifecycle).set({ state: "CONFIRMED", confirmedAt: new Date() })
          .where(and(eq(fileUploadLifecycle.fileId, race.id), eq(fileUploadLifecycle.state, "PENDING")))
          .returning({ fileId: fileUploadLifecycle.fileId }),
      ]);
      expect(Number(Boolean(reservation)) + confirmation.length).toBe(1);
      const [winner] = await db.select().from(fileUploadLifecycle).where(eq(fileUploadLifecycle.fileId, race.id));
      expect(winner.state).toBe(reservation ? "CLEANUP_PENDING" : "CONFIRMED");

      // Stale reservations are recoverable; recent reservations remain leased.
      const staleRecovery = await fixture("stale-recovery", "CLEANUP_PENDING");
      const recentRecovery = await fixture("recent-recovery", "CLEANUP_PENDING");
      await db.update(fileUploadLifecycle).set({
        updatedAt: new Date(Date.now() - 30 * 60_000),
      }).where(eq(fileUploadLifecycle.fileId, staleRecovery.id));
      const recovered = await recoverStaleUploadReservations(db, 15 * 60_000, 100);
      expect(recovered.recovered).toContain(staleRecovery.id);
      expect(recovered.recovered).not.toContain(recentRecovery.id);
      const [staleState] = await db.select().from(fileUploadLifecycle)
        .where(eq(fileUploadLifecycle.fileId, staleRecovery.id));
      const [recentState] = await db.select().from(fileUploadLifecycle)
        .where(eq(fileUploadLifecycle.fileId, recentRecovery.id));
      expect(staleState.state).toBe("PENDING");
      expect(recentState.state).toBe("CLEANUP_PENDING");
      await expect(recoverStaleUploadReservations(db, 30_000, 100)).rejects.toThrow(RangeError);
    } finally {
      await db.update(tenants).set({ brandLogoFileKey: null, brandLogoUrl: null }).where(eq(tenants.id, tenantId));
      if (scheduleIds.length) await db.delete(schedules).where(inArray(schedules.id, scheduleIds));
      if (notificationIds.length) await db.delete(notifications).where(inArray(notifications.id, notificationIds));
      if (ids.length) await db.delete(files).where(inArray(files.id, ids));
    }
  });

  it("denies a valid user from a different tenant even when given the exact file key", async () => {
    const response = await fetch(`${baseUrl}/api/media?fileKey=${encodeURIComponent(fileKey)}`, {
      headers: { Cookie: cookie(crossTenantSessionToken) },
    });
    expect(response.status).toBe(403);
  });

  it("denies media access when the authenticated user's tenant is suspended", async () => {
    const db = await getDb();
    await db.update(tenants).set({ status: "suspended" }).where(eq(tenants.id, tenantId));
    try {
      const response = await fetch(`${baseUrl}/api/media?fileKey=${encodeURIComponent(fileKey)}`, {
        headers: { Cookie: cookie(sessionToken) },
      });
      expect(response.status).toBe(403);
    } finally {
      await db.update(tenants).set({ status: "active" }).where(eq(tenants.id, tenantId));
    }
  });

  it("rejects encoded traversal and malformed file keys before storage access", async () => {
    const traversal = await fetch(`${baseUrl}/api/media?fileKey=${encodeURIComponent("uploads/../secrets.txt")}`, {
      headers: { Cookie: cookie(sessionToken) },
    });
    expect(traversal.status).toBe(400);
    const wrongPrefix = await fetch(`${baseUrl}/api/media?fileKey=${encodeURIComponent("private/secrets.txt")}`, {
      headers: { Cookie: cookie(sessionToken) },
    });
    expect(wrongPrefix.status).toBe(400);
  });

  it("preserves byte-range delivery through the protected local endpoint", async () => {
    const response = await fetch(`${baseUrl}/uploads/${tenantId}/${userId}/${path.basename(fileKey)}`, {
      headers: { Cookie: cookie(sessionToken), Range: "bytes=0-7" },
    });
    expect(response.status).toBe(206);
    expect(response.headers.get("content-range")).toBe("bytes 0-7/12");
    expect((await response.arrayBuffer()).byteLength).toBe(8);

    const headAllowed = await fetch(`${baseUrl}/api/media?fileKey=${encodeURIComponent(fileKey)}`, {
      method: "HEAD",
      headers: { Cookie: cookie(sessionToken) },
    });
    expect(headAllowed.status).toBe(200);
    expect((await headAllowed.arrayBuffer()).byteLength).toBe(0);

    const headDenied = await fetch(`${baseUrl}/api/media?fileKey=${encodeURIComponent(fileKey)}`, {
      method: "HEAD",
      headers: { Cookie: cookie(crossTenantSessionToken) },
    });
    expect(headDenied.status).toBe(403);
  });

  it("does not serve the file after the persistent session is revoked", async () => {
    const verified = await sdk.verifySessionToken(sessionToken);
    await revokeAuthSession(String(verified.payload.jti), userId);
    const response = await fetch(`${baseUrl}/uploads/${tenantId}/${userId}/${path.basename(fileKey)}`, {
      headers: { Cookie: cookie(sessionToken) },
    });
    expect(response.status).toBe(401);
  });

  it("keeps the explicitly designated tenant logo route public", async () => {
    const db = await getDb();
    await db.update(tenants).set({ brandLogoFileKey: fileKey }).where(eq(tenants.id, tenantId));
    const response = await fetch(`${baseUrl}/api/tenant-logo/${tenantId}`);
    expect(response.status).toBe(200);
    expect(response.headers.get("cache-control")).toContain("public");
  });
});
