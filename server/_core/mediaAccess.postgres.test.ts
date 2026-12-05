import { randomUUID } from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import type { Server } from "node:http";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { and, eq, inArray } from "drizzle-orm";
import { createApp } from "./app";
import { getDb } from "../db";
import { authSessions, files, tenants, users, fileUploadLifecycle } from "../../drizzle/schema";
import { LOCAL_UPLOADS_DIR } from "../storage";
import { sdk } from "./sdk";
import { revokeAuthSession } from "./authSessions";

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
