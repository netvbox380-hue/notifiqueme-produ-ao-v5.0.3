import { describe, expect, it } from "vitest";
import {
  classifyClientSurface,
  classifyRequestClient,
  getRequestContext,
  getSanitizedRequestMeta,
  requestContextMiddleware,
  runWithRequestContext,
  updateRequestContext,
} from "./requestContext";

describe("requestContext correlation helpers", () => {
  it("classifies android-native, web, cron, webhook and unknown clients safely", () => {
    expect(classifyRequestClient({ headers: { "x-native-device": "tok" }, path: "/api/trpc" })).toBe("android-native");
    expect(classifyRequestClient({ headers: { authorization: "Bearer abc" }, path: "/api/media" })).toBe("android-native");
    expect(classifyRequestClient({ headers: { "user-agent": "Notifique-me-Android" }, path: "/api/trpc" })).toBe("android-native");
    expect(classifyRequestClient({ headers: { "x-cron-secret": "sec" }, path: "/api/trpc" })).toBe("cron");
    expect(classifyRequestClient({ headers: {}, path: "/api/webhooks/mercado-pago" })).toBe("webhook");
    expect(classifyRequestClient({ headers: { "user-agent": "Mozilla/5.0" }, path: "/api/trpc" })).toBe("web");
    expect(classifyRequestClient({ headers: {}, path: "/healthz" })).toBe("unknown");
  });

  it("distinguishes PWA surfaces from referer pathname without leaking query params", () => {
    expect(classifyClientSurface({ headers: { referer: "https://notifique-me.work/notifications?secret=123" } }, "web")).toBe("pwa-messages");
    expect(classifyClientSurface({ headers: { referer: "https://notifique-me.work/history?page=2" } }, "web")).toBe("pwa-history");
    expect(classifyClientSurface({ headers: { referer: "https://notifique-me.work/my-notifications?deliveryId=9" } }, "web")).toBe("pwa-inbox");
    expect(classifyClientSurface({ headers: { referer: "https://notifique-me.work/schedule" } }, "web")).toBe("pwa-schedules");
    expect(classifyClientSurface({ headers: {} }, "android-native")).toBe("android-native");
  });

  it("propagates sanitized request metadata through AsyncLocalStorage", () => {
    let headersSet: Record<string, string> = {};
    const req: any = {
      method: "POST",
      path: "/api/trpc/notifications.list",
      headers: {
        "x-request-id": "req_valid_12345",
        "user-agent": "Mozilla/5.0 Chrome/130",
        referer: "https://notifique-me.work/notifications?token=should-never-appear",
      },
    };
    const res: any = {
      setHeader(name: string, value: string) {
        headersSet[name.toLowerCase()] = value;
      },
    };

    requestContextMiddleware(req, res, () => {
      updateRequestContext({ procedure: "notifications.list", userId: 4, tenantId: 1 });
      const ctx = getRequestContext();
      expect(ctx?.requestId).toBe("req_valid_12345");
      expect(headersSet["x-request-id"]).toBe("req_valid_12345");

      const meta = getSanitizedRequestMeta({ durationMs: 14.4 });
      expect(meta).toEqual({
        requestId: "req_valid_12345",
        route: "/api/trpc/notifications.list",
        procedure: "notifications.list",
        client: "web",
        clientSurface: "pwa-messages",
        userId: 4,
        tenantId: 1,
        durationMs: 14,
      });
      expect(JSON.stringify(meta)).not.toContain("should-never-appear");
    });

    expect(getRequestContext()).toBeUndefined();
  });

  it("replaces malformed x-request-id headers with a generated safe id", () => {
    let generatedId = "";
    const req: any = {
      method: "GET",
      path: "/api/media",
      headers: { "x-request-id": "bad id with spaces / injection\n" },
    };
    const res: any = {
      setHeader(_name: string, value: string) {
        generatedId = value;
      },
    };
    requestContextMiddleware(req, res, () => {
      expect(generatedId).toMatch(/^[a-f0-9-]{12}$/);
    });
  });

  it("supports isolated test contexts via runWithRequestContext", () => {
    const out = runWithRequestContext(
      {
        requestId: "test-ctx-01",
        method: "GET",
        route: "/api/media",
        client: "android-native",
        clientSurface: "android-native",
        startedAtMs: Date.now(),
      },
      () => getSanitizedRequestMeta(),
    );
    expect(out).toMatchObject({ requestId: "test-ctx-01", client: "android-native" });
  });
});
