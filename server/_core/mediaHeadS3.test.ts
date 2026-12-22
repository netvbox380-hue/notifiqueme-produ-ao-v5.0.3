import type { Server } from "node:http";
import type { AddressInfo } from "node:net";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const {
  storageModeMock,
  storageGetMock,
  storageHeadMock,
  confirmLegacyPendingUploadMock,
  authenticateRequestMock,
  assertAuthenticatedAccessMock,
  fileRowRef,
  deliveryHitRef,
} = vi.hoisted(() => ({
  storageModeMock: vi.fn<() => "local" | "s3">(() => "s3"),
  storageGetMock: vi.fn(),
  storageHeadMock: vi.fn(),
  confirmLegacyPendingUploadMock: vi.fn(async () => true),
  authenticateRequestMock: vi.fn(),
  assertAuthenticatedAccessMock: vi.fn(async () => undefined),
  fileRowRef: { current: null as any },
  deliveryHitRef: { current: false },
}));

vi.mock("../storage", () => ({
  getStorageMode: storageModeMock,
  resolveLocalUploadUrl: (key: string) => `/uploads/${key.replace(/^uploads\//, "")}`,
  storageGet: storageGetMock,
  storageHead: storageHeadMock,
  LOCAL_UPLOADS_DIR: "/tmp/uploads",
}));

vi.mock("./uploadLifecycle", () => ({
  confirmLegacyPendingUpload: confirmLegacyPendingUploadMock,
  assertUploadsConfirmed: vi.fn(async () => undefined),
  confirmAuthorizedUploadBatch: vi.fn(async () => undefined),
  lockConfirmedUploadReferences: vi.fn(async () => undefined),
  confirmScheduleUpload: vi.fn(async () => undefined),
  lockMetadataRegistration: vi.fn(async () => undefined),
}));

vi.mock("./sdk", () => ({
  sdk: {
    COOKIE_NAME: "app_session_id",
    WEB_SESSION_MS: 90 * 24 * 60 * 60 * 1000,
    authenticateRequest: authenticateRequestMock,
    verifySessionToken: vi.fn(),
    createSessionToken: vi.fn(),
    createNativeSessionToken: vi.fn(),
    signNativeAccessToken: vi.fn(),
    signWebSessionToken: vi.fn(),
    maybeRenewWebSession: vi.fn(async () => false),
    revokeRequestSession: vi.fn(),
  },
  getAuthFailureDiagnostic: vi.fn(() => undefined),
}));

vi.mock("./trpc", async () => {
  const actual = await vi.importActual<typeof import("./trpc")>("./trpc");
  return {
    ...actual,
    assertAuthenticatedAccess: assertAuthenticatedAccessMock,
  };
});

vi.mock("../db", async () => {
  const actual = await vi.importActual<typeof import("../db")>("../db");
  const mockDb = {
    select: () => ({
      from: (table: any) => ({
        where: () => ({
          limit: async () => {
            if (table?.fileKey) {
              return fileRowRef.current ? [fileRowRef.current] : [];
            }
            return deliveryHitRef.current ? [{ id: 99 }] : [];
          },
        }),
        innerJoin: () => ({
          where: () => ({
            limit: async () => (deliveryHitRef.current ? [{ id: 99 }] : []),
          }),
        }),
      }),
    }),
  };
  return {
    ...actual,
    getDb: vi.fn(async () => mockDb),
  };
});

describe("HEAD and GET /api/media in S3 mode (HEAD must never call storageGet)", () => {
  let server: Server;
  let baseUrl: string;
  const originalFetch = globalThis.fetch;

  beforeEach(async () => {
    vi.clearAllMocks();
    storageModeMock.mockReturnValue("s3");
    confirmLegacyPendingUploadMock.mockResolvedValue(true);
    assertAuthenticatedAccessMock.mockResolvedValue(undefined);
    fileRowRef.current = {
      id: 77,
      tenantId: 1,
      fileKey: "uploads/1/4/sample-video.mp4",
      mimeType: "video/mp4",
      fileSize: 12345,
      uploadedBy: 4,
      relatedNotificationId: 501,
    };
    deliveryHitRef.current = true;
    authenticateRequestMock.mockResolvedValue({
      openId: "admin-4",
      sessionId: "sess-1",
      user: { id: 4, role: "admin", tenantId: 1, openId: "admin-4" },
    });
    storageHeadMock.mockResolvedValue({
      key: "uploads/1/4/sample-video.mp4",
      size: 12345,
      contentType: "video/mp4",
    });
    storageGetMock.mockResolvedValue({
      key: "uploads/1/4/sample-video.mp4",
      url: "https://s3.invalid/signed-video?X-Amz-Signature=secret-sig",
    });

    const { createApp } = await import("./app");
    const app = await createApp();
    server = await new Promise<Server>((resolve) => {
      const s = app.listen(0, "127.0.0.1", () => resolve(s));
    });
    baseUrl = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
  });

  afterEach(async () => {
    globalThis.fetch = originalFetch;
    await new Promise<void>((resolve) => server.close(() => resolve()));
  });

  it("handles authorized HEAD /api/media using storageHead only (zero storageGet, zero body download)", async () => {
    const fetchSpy = vi.fn(originalFetch);
    globalThis.fetch = fetchSpy as any;

    const response = await originalFetch(
      `${baseUrl}/api/media?fileKey=${encodeURIComponent("uploads/1/4/sample-video.mp4")}`,
      { method: "HEAD", headers: { Cookie: "app_session_id=ok" } },
    );

    expect(response.status).toBe(200);
    expect(response.headers.get("cache-control")).toBe("private, no-store");
    expect(response.headers.get("x-content-type-options")).toBe("nosniff");
    expect(response.headers.get("accept-ranges")).toBe("bytes");
    expect(response.headers.get("content-type")).toBe("video/mp4");
    expect(response.headers.get("content-length")).toBe("12345");
    expect((await response.arrayBuffer()).byteLength).toBe(0);

    expect(storageHeadMock).toHaveBeenCalledOnce();
    expect(storageHeadMock).toHaveBeenCalledWith("uploads/1/4/sample-video.mp4");
    expect(storageGetMock).not.toHaveBeenCalled();
    expect(fetchSpy).not.toHaveBeenCalled();
  });

  it("denies unauthorized (401) and cross-tenant (403) HEAD /api/media before touching S3", async () => {
    const noHeader = await originalFetch(
      `${baseUrl}/api/media?fileKey=${encodeURIComponent("uploads/1/4/sample-video.mp4")}`,
      { method: "HEAD" },
    );
    expect(noHeader.status).toBe(401);
    expect(storageHeadMock).not.toHaveBeenCalled();
    expect(storageGetMock).not.toHaveBeenCalled();

    authenticateRequestMock.mockResolvedValueOnce(null);
    const unauth = await originalFetch(
      `${baseUrl}/api/media?fileKey=${encodeURIComponent("uploads/1/4/sample-video.mp4")}`,
      { method: "HEAD", headers: { Cookie: "app_session_id=invalid" } },
    );
    expect(unauth.status).toBe(401);
    expect(storageHeadMock).not.toHaveBeenCalled();
    expect(storageGetMock).not.toHaveBeenCalled();

    authenticateRequestMock.mockResolvedValueOnce({
      openId: "other-tenant-user",
      sessionId: "sess-2",
      user: { id: 99, role: "user", tenantId: 2, openId: "other-tenant-user" },
    });
    const crossTenant = await originalFetch(
      `${baseUrl}/api/media?fileKey=${encodeURIComponent("uploads/1/4/sample-video.mp4")}`,
      { method: "HEAD", headers: { Cookie: "app_session_id=other" } },
    );
    expect(crossTenant.status).toBe(403);
    expect(storageHeadMock).not.toHaveBeenCalled();
    expect(storageGetMock).not.toHaveBeenCalled();
  });

  it("preserves GET /api/media Range 206 streaming, security headers, and sanitized S3_GET log", async () => {
    const infoSpy = vi.spyOn(console, "info").mockImplementation(() => {});
    globalThis.fetch = vi.fn(async (input: any, init?: any) => {
      expect(String(input)).toContain("https://s3.invalid/signed-video");
      expect(init?.headers?.Range).toBe("bytes=0-3");
      return new Response(new Uint8Array([10, 20, 30, 40]), {
        status: 206,
        headers: {
          "content-type": "video/mp4",
          "content-length": "4",
          "content-range": "bytes 0-3/12345",
          "accept-ranges": "bytes",
        },
      });
    }) as any;

    try {
      const response = await originalFetch(
        `${baseUrl}/api/media?fileKey=${encodeURIComponent("uploads/1/4/sample-video.mp4")}`,
        {
          method: "GET",
          headers: {
            Cookie: "app_session_id=ok",
            Range: "bytes=0-3",
            "User-Agent": "Notifique-me-Android",
          },
        },
      );

      expect(response.status).toBe(206);
      expect(response.headers.get("cache-control")).toBe("private, no-store");
      expect(response.headers.get("x-content-type-options")).toBe("nosniff");
      expect(response.headers.get("content-range")).toBe("bytes 0-3/12345");
      expect(response.headers.get("accept-ranges")).toBe("bytes");
      expect(new Uint8Array(await response.arrayBuffer())).toEqual(new Uint8Array([10, 20, 30, 40]));

      expect(storageGetMock).toHaveBeenCalledOnce();
      expect(storageHeadMock).not.toHaveBeenCalled();

      const s3GetCall = infoSpy.mock.calls.find(([tag]) => tag === "[STORAGE S3_GET]");
      expect(s3GetCall).toBeDefined();
      expect(s3GetCall?.[1]).toMatchObject({
        key: "uploads/1/4/sample-video.mp4",
        mode: "s3",
        status: 206,
        ranged: true,
        client: "android-native",
        userId: 4,
        tenantId: 1,
      });
      expect(JSON.stringify(s3GetCall?.[1])).not.toContain("secret-sig");
    } finally {
      infoSpy.mockRestore();
    }
  });
});
