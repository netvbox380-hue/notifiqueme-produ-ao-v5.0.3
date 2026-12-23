import type { Server } from "node:http";
import type { AddressInfo } from "node:net";
import { afterEach, describe, expect, it, vi } from "vitest";
import { matchesDeclaredMime } from "../_core/mediaMagic";
import { shouldUseCrossSiteCookies } from "../_core/cookies";
import { parseCookies } from "../_core/deviceSecurity";
import { assertSafePushEndpoint } from "./push";

describe("Security & Reliability Hardening", () => {
  describe("matchesDeclaredMime (binary magic byte validation)", () => {
    it("accepts genuine signatures for allowed image, video and audio types", () => {
      expect(
        matchesDeclaredMime(
          Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x00]),
          "image/png",
        ),
      ).toBe(true);
      expect(
        matchesDeclaredMime(Buffer.from([0xff, 0xd8, 0xff, 0xe0, 0x00]), "image/jpeg"),
      ).toBe(true);
      expect(matchesDeclaredMime(Buffer.from("GIF89a\x01\x00", "binary"), "image/gif")).toBe(true);
      expect(
        matchesDeclaredMime(Buffer.from("RIFF\x24\x00\x00\x00WEBP", "binary"), "image/webp"),
      ).toBe(true);
      expect(
        matchesDeclaredMime(Buffer.from("\x00\x00\x00\x18ftypmp42", "binary"), "video/mp4"),
      ).toBe(true);
      expect(
        matchesDeclaredMime(Buffer.from([0x1a, 0x45, 0xdf, 0xa3, 0x9f]), "video/webm"),
      ).toBe(true);
      expect(matchesDeclaredMime(Buffer.from("ID3\x04\x00\x00", "binary"), "audio/mpeg")).toBe(true);
      expect(
        matchesDeclaredMime(Buffer.from("RIFF\x24\x00\x00\x00WAVE", "binary"), "audio/wav"),
      ).toBe(true);
      expect(matchesDeclaredMime(Buffer.from("OggS\x00\x02", "binary"), "audio/ogg")).toBe(true);
    });

    it("rejects spoofed HTML/text payloads claiming to be images or media", () => {
      const html = Buffer.from("<script>alert(1)</script>", "utf8");
      expect(matchesDeclaredMime(html, "image/png")).toBe(false);
      expect(matchesDeclaredMime(html, "image/jpeg")).toBe(false);
      expect(matchesDeclaredMime(html, "image/webp")).toBe(false);
      expect(matchesDeclaredMime(html, "video/mp4")).toBe(false);
      expect(matchesDeclaredMime(Buffer.from("ab"), "image/png")).toBe(false);
      expect(matchesDeclaredMime(Buffer.from("OggS\x00"), "image/png")).toBe(false);
    });
  });

  describe("assertSafePushEndpoint (official Web Push allowlist)", () => {
    it("allows official Web Push service providers", () => {
      expect(assertSafePushEndpoint("https://fcm.googleapis.com/fcm/send/abc")).toContain(
        "fcm.googleapis.com",
      );
      expect(
        assertSafePushEndpoint("https://updates.push.services.mozilla.com/wpush/v2/abc"),
      ).toContain("updates.push.services.mozilla.com");
      expect(
        assertSafePushEndpoint("https://web.push.apple.com/QHz0123"),
      ).toContain("web.push.apple.com");
      expect(
        assertSafePushEndpoint("https://wns2-bl2p.notify.windows.com/w/?token=xyz"),
      ).toContain("notify.windows.com");
      expect(
        assertSafePushEndpoint("https://sgp1.push.samsungosp.com/v1/push/abc"),
      ).toContain("push.samsungosp.com");
    });

    it("blocks arbitrary third-party domains, http, credentials, and private/local hosts", () => {
      for (const bad of [
        "https://evil.example.com/hook",
        "https://169.254.169.254/latest/meta-data",
        "https://localhost/push",
        "https://127.0.0.1/push",
        "http://fcm.googleapis.com/fcm/send/abc",
        "https://user:pass@fcm.googleapis.com/fcm/send/abc",
        "https://fcm.googleapis.com.evil.com/abc",
      ]) {
        expect(() => assertSafePushEndpoint(bad), bad).toThrow();
      }
    });
  });

  describe("shouldUseCrossSiteCookies", () => {
    afterEach(() => {
      vi.unstubAllEnvs();
    });

    it("defaults to same-site (Lax) when no cross-site origin is configured", () => {
      vi.stubEnv("COOKIE_SAME_SITE", "");
      vi.stubEnv("CORS_ALLOWED_ORIGINS", "");
      vi.stubEnv("ALLOWED_ORIGINS", "");
      expect(shouldUseCrossSiteCookies()).toBe(false);
    });

    it("opts into cross-site (None) only when explicitly configured", () => {
      vi.stubEnv("COOKIE_SAME_SITE", "none");
      expect(shouldUseCrossSiteCookies()).toBe(true);

      vi.stubEnv("COOKIE_SAME_SITE", "");
      vi.stubEnv("CORS_ALLOWED_ORIGINS", "https://app.example.com");
      expect(shouldUseCrossSiteCookies()).toBe(true);
    });
  });

  describe("parseCookies", () => {
    it("handles malformed percent-encoding without throwing URIError", () => {
      const parsed = parseCookies("bad=%E0%A4%A; ok=hello%20world; empty");
      expect(parsed.bad).toBe("%E0%A4%A");
      expect(parsed.ok).toBe("hello world");
    });
  });

  describe("app.ts security headers, production CORS, and /api/media cross-site guard", () => {
    let server: Server | undefined;

    afterEach(async () => {
      if (server) {
        await new Promise<void>((resolve) => server!.close(() => resolve()));
        server = undefined;
      }
      vi.resetModules();
      vi.unstubAllEnvs();
    });

    it("sets security headers, disables x-powered-by, blocks cross-site cookie /api/media, and blocks localhost CORS in production", async () => {
      vi.resetModules();
      vi.stubEnv("NODE_ENV", "production");
      vi.stubEnv("COOKIE_SECRET", "test-cookie-secret");
      vi.stubEnv("JWT_SECRET", "test-jwt-secret");
      vi.stubEnv("SESSION_SECRET", "test-session-secret");
      vi.stubEnv("VAPID_PUBLIC_KEY", "test-vapid-pub");
      vi.stubEnv("VAPID_PRIVATE_KEY", "test-vapid-priv");
      vi.stubEnv("VAPID_SUBJECT", "mailto:test@example.com");
      vi.stubEnv("APP_URL", "https://notifique-me.work");
      vi.stubEnv("CORS_ALLOWED_ORIGINS", "");
      vi.stubEnv("ALLOWED_ORIGINS", "");

      const { createApp } = await import("../_core/app");
      const app = await createApp();
      server = await new Promise<Server>((resolve) => {
        const s = app.listen(0, "127.0.0.1", () => resolve(s));
      });
      const baseUrl = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;

      const health = await fetch(`${baseUrl}/healthz`);
      expect(health.status).toBe(200);
      expect(health.headers.get("x-powered-by")).toBeNull();
      expect(health.headers.get("x-content-type-options")).toBe("nosniff");
      expect(health.headers.get("x-frame-options")).toBe("DENY");
      expect(health.headers.get("referrer-policy")).toBe("strict-origin-when-cross-origin");
      expect(health.headers.get("strict-transport-security")).toContain("max-age=31536000");

      const crossSiteMedia = await fetch(`${baseUrl}/api/media?fileKey=uploads/1/1/a.png`, {
        headers: {
          Cookie: "app_session_id=abc",
          Origin: "https://evil.example.com",
          "Sec-Fetch-Site": "cross-site",
        },
      });
      expect(crossSiteMedia.status).toBe(403);

      const localhostCors = await fetch(`${baseUrl}/api/trpc`, {
        method: "OPTIONS",
        headers: {
          Origin: "http://localhost:5173",
          "Access-Control-Request-Method": "POST",
        },
      });
      expect(localhostCors.headers.get("access-control-allow-origin")).toBeNull();
    }, 60_000);
  });

  describe("referrals.accept enforces maxUsers and createInvite caps pending invites", () => {
    it("rejects referral acceptance when tenant reaches limits.maxUsers", async () => {
      vi.resetModules();
      const tx = {
        select: vi.fn()
          // 1. invite FOR UPDATE
          .mockReturnValueOnce({
            from: () => ({
              where: () => ({
                for: () => ({
                  limit: async () => [{
                    id: 1,
                    tenantId: 10,
                    adminId: 2,
                    inviterUserId: 3,
                    status: "pending",
                    expiresAt: new Date(Date.now() + 60_000),
                  }],
                }),
              }),
            }),
          })
          // 2. inviter
          .mockReturnValueOnce({
            from: () => ({
              where: () => ({
                limit: async () => [{ id: 3 }],
              }),
            }),
          })
          // 3. admin
          .mockReturnValueOnce({
            from: () => ({
              where: () => ({
                limit: async () => [{ id: 2 }],
              }),
            }),
          })
          // 4. tenant FOR UPDATE
          .mockReturnValueOnce({
            from: () => ({
              where: () => ({
                for: async () => [{ id: 10 }],
              }),
            }),
          })
          // 5. users count
          .mockReturnValueOnce({
            from: () => ({
              where: async () => [{ value: 1000 }],
            }),
          }),
      };

      vi.doMock("../db", () => ({
        getDb: async () => ({
          transaction: async (fn: any) => fn(tx),
        }),
      }));
      vi.doMock("../_core/rateLimit", () => ({ assertRateLimit: async () => undefined }));
      vi.doMock("../_core/tenantAccess", () => ({
        getTenantStatusInfo: async () => ({ effectiveStatus: "active" }),
      }));
      vi.doMock("../_core/credits", () => ({
        getTenantPlanLimits: async () => ({ plan: "basic", limits: { maxUsers: 1000 } }),
      }));

      const { referralsRouter } = await import("./referrals");
      const caller = referralsRouter.createCaller({
        user: null,
        req: { headers: {}, ip: "127.0.0.1" } as any,
        res: {} as any,
        sessionCookieName: "app_session_id",
      });

      await expect(
        caller.accept({
          token: "a".repeat(32),
          name: "Novo Usuário",
          loginId: "novo_usuario_1",
          password: "password123",
        }),
      ).rejects.toMatchObject({ code: "FORBIDDEN" });
    }, 20_000);

    it("caps open pending invites per user in createInvite", async () => {
      vi.resetModules();
      const db = {
        select: vi.fn()
          .mockReturnValueOnce({
            from: () => ({
              where: () => ({
                limit: async () => [{ id: 2, tenantId: 10, role: "admin" }],
              }),
            }),
          })
          .mockReturnValueOnce({
            from: () => ({
              where: async () => [{ value: 20 }],
            }),
          }),
      };
      vi.doMock("../db", () => ({ getDb: async () => db }));
      vi.doMock("../_core/rateLimit", () => ({ assertRateLimit: async () => undefined }));
      vi.doMock("../_core/tenantAccess", () => ({
        ensureTenantAccessOrThrow: async () => undefined,
      }));
      vi.doMock("../_core/deviceSecurity", () => ({
        DEVICE_COOKIE_NAME: "nm_trusted_device",
        parseCookies: () => ({}),
        requiresDeviceProtection: () => false,
        isTrustedDevice: async () => true,
      }));

      const { referralsRouter } = await import("./referrals");
      const caller = referralsRouter.createCaller({
        user: { id: 3, role: "user", tenantId: 10, createdByAdminId: 2 } as any,
        req: { headers: {}, ip: "127.0.0.1" } as any,
        res: {} as any,
        sessionCookieName: "app_session_id",
      });

      await expect(caller.createInvite()).rejects.toMatchObject({ code: "TOO_MANY_REQUESTS" });
    });
  });

  describe("sendPushToUsers credits Android FCM accepted users", () => {
    it("counts FCM-accepted recipients as sent instead of skipped", async () => {
      vi.resetModules();
      vi.doMock("web-push", () => ({
        default: { setVapidDetails: vi.fn(), sendNotification: vi.fn() },
      }));
      vi.doMock("../_core/nativeFcmDispatch", () => ({
        dispatchNativeHintsIfEnabled: async () => [42],
      }));
      vi.doMock("../db", () => ({
        getDb: async () => ({
          select: vi.fn()
            .mockReturnValueOnce({
              from: () => ({ where: async () => [{ id: 42 }] }),
            })
            .mockReturnValueOnce({
              from: () => ({ where: async () => [] }),
            })
            .mockReturnValueOnce({
              from: () => ({ where: () => ({ groupBy: async () => [] }) }),
            })
            .mockReturnValueOnce({
              from: () => ({ where: async () => [{ id: 99, userId: 42 }] }),
            }),
        }),
      }));

      const { sendPushToUsers } = await import("../_core/push");
      const result = await sendPushToUsers({
        tenantId: 1,
        userIds: [42],
        title: "Teste",
        content: "Olá",
        notificationId: 10,
      });
      expect(result.sentUserIds).toEqual([42]);
      expect(result.skippedUserIds).toEqual([]);
      expect(result.failedUserIds).toEqual([]);
    });
  });

  describe("superadmin.createAdmin refuses silent overwrite", () => {
    it("throws CONFLICT when loginId already exists", async () => {
      vi.resetModules();
      vi.doMock("../db", () => ({
        getDb: async () => ({
          select: () => ({
            from: () => ({
              where: () => ({
                limit: async () => [{ id: 55, openId: "existing", role: "user" }],
              }),
            }),
          }),
        }),
      }));

      const { superAdminRouter } = await import("./superadmin");
      const caller = superAdminRouter.createCaller({
        user: { id: 1, role: "owner", tenantId: null } as any,
        req: { headers: {} } as any,
        res: {} as any,
        sessionCookieName: "app_session_id",
      });

      await expect(
        caller.createAdmin({
          name: "Duplicate",
          tenantId: 10,
          loginId: "existing",
          password: "password123",
          role: "admin",
        }),
      ).rejects.toMatchObject({ code: "CONFLICT" });
    });
  });
});
