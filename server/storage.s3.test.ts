import { beforeEach, describe, expect, it, vi } from "vitest";

const { clients, getSignedUrlMock, sendMock } = vi.hoisted(() => ({
  clients: [] as Array<{ instance: any; config: any }>,
  getSignedUrlMock: vi.fn(),
  sendMock: vi.fn(),
}));

vi.mock("@aws-sdk/client-s3", () => ({
  S3Client: class {
    send = sendMock;
    destroy = vi.fn();
    config: any;
    constructor(config: any) {
      this.config = config;
      clients.push({ instance: this, config });
    }
  },
  PutObjectCommand: class {
    input: any;
    constructor(input: any) { this.input = input; }
  },
  GetObjectCommand: class {
    input: any;
    constructor(input: any) { this.input = input; }
  },
  HeadObjectCommand: class {
    input: any;
    constructor(input: any) { this.input = input; }
  },
  DeleteObjectCommand: class {
    input: any;
    constructor(input: any) { this.input = input; }
  },
}));

vi.mock("@aws-sdk/s3-request-presigner", () => ({
  getSignedUrl: getSignedUrlMock,
}));

describe("S3 storage contract (AWS SDK mocked; no external bucket)", () => {
  let storage: typeof import("./storage");
  let requestContext: typeof import("./_core/requestContext");

  beforeEach(async () => {
    vi.resetModules();
    vi.stubEnv("MY_AWS_ACCESS_KEY_ID", "ci-access-key");
    vi.stubEnv("MY_AWS_SECRET_ACCESS_KEY", "ci-secret-key");
    vi.stubEnv("MY_AWS_REGION", "us-east-1");
    vi.stubEnv("MY_AWS_BUCKET", "notifiqueme-ci-private");
    vi.stubEnv("MY_AWS_S3_ENDPOINT", "");
    vi.stubEnv("NETLIFY", "");
    vi.stubEnv("AWS_LAMBDA_FUNCTION_NAME", "");
    clients.length = 0;
    getSignedUrlMock.mockReset();
    sendMock.mockReset();
    sendMock.mockResolvedValue({});
    getSignedUrlMock.mockResolvedValue("https://s3.invalid/presigned-test");
    requestContext = await import("./_core/requestContext");
    storage = await import("./storage");
  });

  it("creates a private presigned PUT bound to the requested key and MIME type", async () => {
    const result = await storage.storageCreatePutUrl(
      "uploads/41/902/image-1.png",
      "image/png",
      900,
    );

    expect(storage.getStorageMode()).toBe("s3");
    expect(result).toEqual({
      key: "uploads/41/902/image-1.png",
      putUrl: "https://s3.invalid/presigned-test",
    });
    expect(getSignedUrlMock).toHaveBeenCalledTimes(1);
    const command = getSignedUrlMock.mock.calls[0][1];
    expect(command.input).toMatchObject({
      Bucket: "notifiqueme-ci-private",
      Key: "uploads/41/902/image-1.png",
      ContentType: "image/png",
    });
    expect(command.input.ACL).toBeUndefined();
    expect(getSignedUrlMock.mock.calls[0][2]).toEqual({ expiresIn: 900 });
    expect(clients).toHaveLength(1);
    expect(clients[0].instance.destroy).not.toHaveBeenCalled();
  });

  it("signs the create-only precondition when explicitly requested", async () => {
    await storage.storageCreatePutUrl("uploads/41/902/immutable.png", "image/png", 900, true);
    expect(getSignedUrlMock.mock.calls[0][1].input).toMatchObject({
      Key: "uploads/41/902/immutable.png", ContentType: "image/png", IfNoneMatch: "*",
    });
    expect(getSignedUrlMock.mock.calls[0][2]).toEqual({
      expiresIn: 900, signableHeaders: new Set(["if-none-match", "content-type"]),
    });
  });

  it("binds ContentLength into the presigned PUT command when supplied", async () => {
    await storage.storageCreatePutUrl("uploads/41/902/sized.png", "image/png", 900, false, 2048);
    expect(getSignedUrlMock.mock.calls[0][1].input).toMatchObject({
      Key: "uploads/41/902/sized.png",
      ContentType: "image/png",
      ContentLength: 2048,
    });
  });

  it("creates a short-lived signed GET for the exact object key", async () => {
    const result = await storage.storageGet("uploads/41/902/video-1.mp4");

    expect(result).toEqual({
      key: "uploads/41/902/video-1.mp4",
      url: "https://s3.invalid/presigned-test",
    });
    expect(getSignedUrlMock).toHaveBeenCalledTimes(1);
    expect(getSignedUrlMock.mock.calls[0][1].input).toEqual({
      Bucket: "notifiqueme-ci-private",
      Key: "uploads/41/902/video-1.mp4",
    });
    expect(getSignedUrlMock.mock.calls[0][2]).toEqual({ expiresIn: 3600 });
    expect(clients).toHaveLength(1);
    expect(clients[0].instance.destroy).not.toHaveBeenCalled();
  });

  it("reuses a single S3Client singleton across multiple storage operations and logs unambiguously without leaking signed URLs", async () => {
    const infoSpy = vi.spyOn(console, "info").mockImplementation(() => {});
    try {
      sendMock
        .mockResolvedValueOnce({ ContentLength: 512, ContentType: "image/jpeg" })
        .mockResolvedValueOnce({ Body: { transformToByteArray: async () => new Uint8Array([1, 2, 3, 4]) } })
        .mockResolvedValueOnce({});

      await requestContext.runWithRequestContext(
        {
          requestId: "req-s3-singleton",
          method: "GET",
          route: "/api/media",
          client: "android-native",
          clientSurface: "android-native",
          userId: 42,
          tenantId: 7,
          startedAtMs: Date.now(),
        },
        async () => {
          await storage.storageGet("uploads/7/42/photo.jpg");
          await storage.storageCreatePutUrl("uploads/7/42/upload.png", "image/png", 900);
          await storage.storageHead("uploads/7/42/photo.jpg");
          const bytes = await storage.storageReadBytes("uploads/7/42/photo.jpg");
          expect(bytes.byteLength).toBe(4);
          await storage.storageDelete("uploads/7/42/old.jpg");
        },
      );

      expect(clients).toHaveLength(1);
      expect(clients[0].instance.destroy).not.toHaveBeenCalled();

      const tags = infoSpy.mock.calls.map((args) => args[0]);
      expect(tags).toEqual([
        "[STORAGE SIGN]",
        "[STORAGE SIGN]",
        "[STORAGE S3_HEAD]",
        "[STORAGE S3_GET]",
        "[STORAGE S3_DELETE]",
      ]);
      for (const [, payload] of infoSpy.mock.calls) {
        expect(payload).toMatchObject({
          requestId: "req-s3-singleton",
          route: "/api/media",
          client: "android-native",
          userId: 42,
          tenantId: 7,
        });
        const serialized = JSON.stringify(payload);
        expect(serialized).not.toContain("presigned-test");
        expect(serialized).not.toContain("ci-access-key");
        expect(serialized).not.toContain("ci-secret-key");
      }
    } finally {
      infoSpy.mockRestore();
    }
  });

  it("writes the exact bytes and content type without making objects public", async () => {
    const bytes = Buffer.from([0, 1, 2, 255]);
    const result = await storage.storagePut(
      "uploads/41/902/file.bin",
      bytes,
      "application/octet-stream",
    );

    expect(result.key).toBe("uploads/41/902/file.bin");
    expect(result.url).toBe("https://s3.invalid/presigned-test");
    const client = clients[0].instance;
    expect(client.send).toHaveBeenCalledTimes(1);
    const command = client.send.mock.calls[0][0];
    expect(command.input).toMatchObject({
      Bucket: "notifiqueme-ci-private",
      Key: "uploads/41/902/file.bin",
      Body: bytes,
      ContentType: "application/octet-stream",
    });
    expect(command.input.ACL).toBeUndefined();
    expect(getSignedUrlMock).toHaveBeenCalledTimes(1);
    expect(clients).toHaveLength(1);
    expect(client.destroy).not.toHaveBeenCalled();
  });

  it("reads the exact S3 object's actual size and MIME type", async () => {
    sendMock.mockResolvedValueOnce({ ContentLength: 4096, ContentType: "image/png" });
    const result = await storage.storageHead("uploads/41/902/confirmed.png");
    expect(result).toEqual({
      key: "uploads/41/902/confirmed.png",
      size: 4096,
      contentType: "image/png",
    });
    expect(clients[0].instance.send).toHaveBeenCalledTimes(1);
    expect(clients[0].instance.send.mock.calls[0][0].input).toEqual({
      Bucket: "notifiqueme-ci-private",
      Key: "uploads/41/902/confirmed.png",
    });
    expect(clients).toHaveLength(1);
    expect(clients[0].instance.destroy).not.toHaveBeenCalled();
  });

  it("propagates S3 not-found responses so the API cannot confirm a missing object", async () => {
    const missing = Object.assign(new Error("Not Found"), {
      name: "NotFound",
      $metadata: { httpStatusCode: 404 },
    });
    sendMock.mockRejectedValueOnce(missing);
    await expect(storage.storageHead("uploads/41/902/missing.png")).rejects.toMatchObject({
      name: "NotFound",
      $metadata: { httpStatusCode: 404 },
    });
    expect(clients).toHaveLength(1);
    expect(clients[0].instance.destroy).not.toHaveBeenCalled();
  });

  it("deletes only the exact object key requested", async () => {
    await storage.storageDelete("uploads/41/902/old-file.png");

    const client = clients[0].instance;
    expect(client.send).toHaveBeenCalledTimes(1);
    expect(client.send.mock.calls[0][0].input).toEqual({
      Bucket: "notifiqueme-ci-private",
      Key: "uploads/41/902/old-file.png",
    });
    expect(clients).toHaveLength(1);
    expect(client.destroy).not.toHaveBeenCalled();
  });

  it("uses the standard AWS endpoint when no custom endpoint is configured", async () => {
    await storage.storageGet("uploads/41/902/default-endpoint.png");
    expect(clients[0].config.endpoint).toBeUndefined();
    expect(clients[0].config.forcePathStyle).toBeUndefined();
    expect(clients[0].config.region).toBe("us-east-1");
  });

  it("honors MY_AWS_S3_ENDPOINT for S3-compatible providers", async () => {
    vi.resetModules();
    vi.stubEnv("MY_AWS_S3_ENDPOINT", "https://account.r2.cloudflarestorage.com");
    const custom = await import("./storage");

    await custom.storageCreatePutUrl("uploads/41/902/compat.png", "image/png", 900);

    const client = clients[clients.length - 1];
    expect(client.config.endpoint).toBe("https://account.r2.cloudflarestorage.com");
    expect(client.config.forcePathStyle).toBe(true);
    expect(client.instance.destroy).not.toHaveBeenCalled();
  });

  it.each([
    "../secret.txt",
    "uploads/41/../secret.txt",
    "uploads/41/902\\secret.txt",
  ])("rejects unsafe storage key %s before creating an S3 client", async (key) => {
    await expect(storage.storageGet(key)).rejects.toThrow("Invalid storage key");
    expect(clients).toHaveLength(0);
    expect(getSignedUrlMock).not.toHaveBeenCalled();
  });
});
