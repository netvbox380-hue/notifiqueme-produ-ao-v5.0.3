import { afterEach, describe, expect, it, vi } from "vitest";
import type { Server } from "node:http";
import type { AddressInfo } from "node:net";
import { isPersonalStickerFileKey } from "../../shared/stickerImage";
import { resolveRecipientIds } from "../_core/recipientScope";
import { redactDiagnosticDetails, redactDiagnosticPath } from "./diagnosticCaptures";

describe("isolation hardening", () => {
  describe("isPersonalStickerFileKey", () => {
    it("matches personal sticker paths strictly", () => {
      expect(isPersonalStickerFileKey("uploads/1/4/stickers/1700000-abc123.png")).toBe(true);
      expect(isPersonalStickerFileKey("uploads/12/99/stickers/test.webp")).toBe(true);
      expect(isPersonalStickerFileKey("uploads/1/4/1700000-abc123.png")).toBe(false);
      expect(isPersonalStickerFileKey("uploads/tenant-logos/1/logo.png")).toBe(false);
      expect(isPersonalStickerFileKey("")).toBe(false);
      expect(isPersonalStickerFileKey(null)).toBe(false);
    });
  });

  describe("resolveRecipientIds tenant & deleted-group hardening", () => {
    it("blocks or empties dispatch when an admin was reassigned to another tenant", async () => {
      const fakeDb = { select: vi.fn() };
      await expect(
        resolveRecipientIds({
          db: fakeDb,
          actor: { id: 10, role: "admin", tenantId: 2 },
          tenantId: 1,
          targetType: "all",
          audience: "users",
          strictExplicit: true,
        }),
      ).rejects.toMatchObject({ code: "FORBIDDEN" });

      const nonStrict = await resolveRecipientIds({
        db: fakeDb,
        actor: { id: 10, role: "admin", tenantId: 2 },
        tenantId: 1,
        targetType: "all",
        audience: "users",
        strictExplicit: false,
      });
      expect(nonStrict).toEqual([]);
      expect(fakeDb.select).not.toHaveBeenCalled();
    });

    it("returns [] instead of throwing when strictExplicit=false and target group was deleted", async () => {
      const fakeDb = {
        select: vi.fn().mockReturnValueOnce({
          from: () => ({
            where: async () => [],
          }),
        }),
      };

      const resolved = await resolveRecipientIds({
        db: fakeDb,
        actor: { id: 10, role: "admin", tenantId: 1 },
        tenantId: 1,
        targetType: "groups",
        targetIds: [999],
        audience: "users",
        strictExplicit: false,
      });
      expect(resolved).toEqual([]);

      fakeDb.select.mockReturnValueOnce({
        from: () => ({
          where: async () => [],
        }),
      });
      await expect(
        resolveRecipientIds({
          db: fakeDb,
          actor: { id: 10, role: "admin", tenantId: 1 },
          tenantId: 1,
          targetType: "groups",
          targetIds: [999],
          audience: "users",
          strictExplicit: true,
        }),
      ).rejects.toMatchObject({ code: "FORBIDDEN" });
    });
  });

  describe("diagnostic capture server-side redaction", () => {
    it("redacts rawEndpoint, tokens, passwords, and query/invite tokens", () => {
      const raw = {
        push: {
          rawEndpoint: "https://fcm.googleapis.com/fcm/send/abcdefghijklmnopqrstuvwxyz0123456789ABCDEFGH",
          p256dh: "secret-p256dh",
          auth: "secret-auth",
        },
        nested: {
          password: "my-password",
          authorization: "Bearer secret.jwt.token",
          note: "visited /convite/supersecret1234567890",
        },
      };
      const redacted = redactDiagnosticDetails(raw) as any;
      expect(redacted.push.rawEndpoint).toContain("…");
      expect(redacted.push.rawEndpoint).not.toContain("abcdefghijklmnopqrstuvwxyz0123456789ABCDEFGH");
      expect(redacted.push.p256dh).toBe("[redacted]");
      expect(redacted.push.auth).toBe("[redacted]");
      expect(redacted.nested.password).toBe("[redacted]");
      expect(redacted.nested.authorization).toBe("[redacted]");
      expect(redacted.nested.note).toBe("visited /convite/[redacted]");

      expect(redactDiagnosticPath("/convite/abcdef123456?foo=bar#baz")).toBe("/convite/[redacted]");
      expect(redactDiagnosticPath("/messages?fileKey=uploads/1/2/a.png")).toBe("/messages");
    });
  });

  describe("/api/media cross-site Referer guard with CORS_ALLOWED_ORIGINS", () => {
    let server: Server | undefined;

    afterEach(async () => {
      if (server) {
        await new Promise<void>((resolve) => server!.close(() => resolve()));
        server = undefined;
      }
      vi.resetModules();
      vi.unstubAllEnvs();
    });

    it("rejects cross-site subresource request with no Origin and untrusted/missing Referer", async () => {
      vi.resetModules();
      vi.stubEnv("NODE_ENV", "production");
      vi.stubEnv("COOKIE_SECRET", "test-cookie-secret");
      vi.stubEnv("JWT_SECRET", "test-jwt-secret");
      vi.stubEnv("SESSION_SECRET", "test-session-secret");
      vi.stubEnv("VAPID_PUBLIC_KEY", "test-vapid-pub");
      vi.stubEnv("VAPID_PRIVATE_KEY", "test-vapid-priv");
      vi.stubEnv("VAPID_SUBJECT", "mailto:test@example.com");
      vi.stubEnv("APP_URL", "https://api.example.com");
      vi.stubEnv("CORS_ALLOWED_ORIGINS", "https://app.example.com");

      const { createApp } = await import("../_core/app");
      const app = await createApp();
      server = await new Promise<Server>((resolve) => {
        const s = app.listen(0, "127.0.0.1", () => resolve(s));
      });
      const baseUrl = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;

      const noOriginNoReferer = await fetch(`${baseUrl}/api/media?fileKey=uploads/1/1/a.png`, {
        headers: {
          Cookie: "app_session_id=abc",
          "Sec-Fetch-Site": "cross-site",
        },
      });
      expect(noOriginNoReferer.status).toBe(403);

      const evilReferer = await fetch(`${baseUrl}/api/media?fileKey=uploads/1/1/a.png`, {
        headers: {
          Cookie: "app_session_id=abc",
          "Sec-Fetch-Site": "cross-site",
          Referer: "https://evil.example.com/page",
        },
      });
      expect(evilReferer.status).toBe(403);
    }, 60_000);
  });
});
