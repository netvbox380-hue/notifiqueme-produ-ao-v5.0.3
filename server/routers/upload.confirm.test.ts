import { beforeEach, describe, expect, it, vi } from "vitest";
import { uploadRouter } from "./upload";
import { files, fileUploadLifecycle, notifications } from "../../drizzle/schema";
import type { TrpcContext } from "../_core/context";

const mocks = vi.hoisted(() => ({
  getDb: vi.fn(),
  head: vi.fn(),
  remove: vi.fn(),
  removeRow: vi.fn(),
  find: vi.fn(),
  scope: vi.fn(),
  planLimits: vi.fn(),
  lifecycle: vi.fn(),
  notification: vi.fn(),
  transition: vi.fn(),
  set: vi.fn(),
}));

vi.mock("../db", () => ({ getDb: mocks.getDb }));
vi.mock("../storage", () => ({
  storageHead: mocks.head,
  storageDelete: mocks.remove,
  storageCreatePutUrl: vi.fn(),
  storagePut: vi.fn(),
  storageGet: vi.fn(),
}));
vi.mock("../_core/tenantAccess", () => ({
  ensureTenantAccessOrThrow: vi.fn(async () => undefined),
}));
vi.mock("../_core/deviceSecurity", () => ({
  DEVICE_COOKIE_NAME: "nm_trusted_device",
  parseCookies: () => ({ nm_trusted_device: "test" }),
  requiresDeviceProtection: () => true,
  isTrustedDevice: vi.fn(async () => true),
}));
vi.mock("../_core/ownership", () => ({
  assertTenantInScopeOrThrow: mocks.scope,
}));
vi.mock("../_core/credits", () => ({
  getTenantPlanLimits: mocks.planLimits,
}));
vi.mock("../_core/rateLimit", () => ({
  assertRateLimit: vi.fn(),
}));

const record = {
  id: 12, tenantId: 41, uploadedBy: 902,
  fileKey: "uploads/41/902/image.png", fileSize: 4096,
  mimeType: "image/png",
};
function caller(role = "admin", id = 902) {
  return uploadRouter.createCaller({
    user: { id, tenantId: 41, role },
    req: { headers: { cookie: "nm_trusted_device=test" } },
    res: {}, sessionCookieName: "app_session_id",
  } as TrpcContext);
}

describe("confirmPutUpload authorization and storage verification", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    for (const mock of Object.values(mocks)) mock.mockReset();
    mocks.find.mockResolvedValue([record]);
    mocks.head.mockResolvedValue({ size: 4096, contentType: "image/png", key: record.fileKey });
    mocks.scope.mockResolvedValue(undefined);
    mocks.planLimits.mockResolvedValue({ plan: "basic", limits: { maxFileSizeBytes: 40 * 1024 * 1024 } });
    mocks.lifecycle.mockResolvedValue([]);
    mocks.notification.mockResolvedValue([{ id: 77 }]);
    mocks.transition.mockResolvedValue([{ fileId: 12 }]);
    mocks.set.mockReturnValue({ where: () => ({ returning: mocks.transition }) });
    mocks.remove.mockResolvedValue(undefined);
    mocks.removeRow.mockResolvedValue(undefined);
    mocks.getDb.mockResolvedValue({
      select: () => ({ from: (table: unknown) => ({ where: () => ({ limit: table === files ? mocks.find : table === notifications ? mocks.notification : mocks.lifecycle }) }) }),
      update: (table: unknown) => { expect(table).toBe(fileUploadLifecycle); return { set: mocks.set }; },
      delete: () => ({ where: mocks.removeRow }),
    });
  });

  it("confirms the matching object and permits repeated verification without deletion", async () => {
    const api = caller();
    const expected = { success: true, fileId: 12, fileKey: record.fileKey, fileSize: 4096 };
    expect(await api.confirmPutUpload({ fileId: 12 })).toEqual(expected);
    expect(await api.confirmPutUpload({ fileId: 12 })).toEqual(expected);
    expect(mocks.head).toHaveBeenCalledTimes(2);
    expect(mocks.head).toHaveBeenCalledWith(record.fileKey);
    expect(mocks.remove).not.toHaveBeenCalled();
    expect(mocks.removeRow).not.toHaveBeenCalled();
  });

  it("persists confirmation for tracked uploads", async () => {
    mocks.lifecycle.mockResolvedValue([{ state: "PENDING" }]);
    await expect(caller().confirmPutUpload({ fileId: 12 })).resolves.toMatchObject({ success: true });
    expect(mocks.set).toHaveBeenCalledWith({ state: "CONFIRMED", confirmedAt: expect.any(Date), updatedAt: expect.any(Date) });
    expect(mocks.transition).toHaveBeenCalledTimes(1);
  });

  it("accepts a concurrent confirmation without replacing the original timestamp", async () => {
    mocks.lifecycle.mockResolvedValueOnce([{ state: "PENDING" }]).mockResolvedValueOnce([{ state: "CONFIRMED" }]);
    mocks.transition.mockResolvedValueOnce([]);
    await expect(caller().confirmPutUpload({ fileId: 12 })).resolves.toMatchObject({ success: true });
  });

  it("rejects an incompatible tracked upload without deleting its object or metadata", async () => {
    mocks.lifecycle.mockResolvedValue([{ state: "PENDING" }]);
    mocks.head.mockResolvedValueOnce({ size: 4097, contentType: "image/png" });
    await expect(caller().confirmPutUpload({ fileId: 12 })).rejects.toMatchObject({ code: "BAD_REQUEST" });
    expect(mocks.remove).not.toHaveBeenCalled();
    expect(mocks.removeRow).not.toHaveBeenCalled();
    expect(mocks.transition).not.toHaveBeenCalled();
  });

  it("rejects a terminal state before storage access", async () => {
    mocks.lifecycle.mockResolvedValue([{ state: "EXPIRED" }]);
    await expect(caller().confirmPutUpload({ fileId: 12 })).rejects.toMatchObject({ code: "PRECONDITION_FAILED" });
    expect(mocks.head).not.toHaveBeenCalled();
  });

  it("rejects a conflicting state change during confirmation", async () => {
    mocks.lifecycle.mockResolvedValueOnce([{ state: "PENDING" }]).mockResolvedValueOnce([{ state: "EXPIRED" }]);
    mocks.transition.mockResolvedValueOnce([]);
    await expect(caller().confirmPutUpload({ fileId: 12 })).rejects.toMatchObject({ code: "PRECONDITION_FAILED" });
  });

  it("rejects another uploader before querying storage", async () => {
    await expect(caller("admin", 903).confirmPutUpload({ fileId: 12 })).rejects.toMatchObject({ code: "FORBIDDEN" });
    expect(mocks.head).not.toHaveBeenCalled();
  });

  it("rejects an ordinary user before querying storage", async () => {
    await expect(caller("user").confirmPutUpload({ fileId: 12 })).rejects.toMatchObject({ code: "FORBIDDEN" });
    expect(mocks.head).not.toHaveBeenCalled();
  });

  it("rejects an inconsistent object key before querying storage", async () => {
    mocks.find.mockResolvedValueOnce([{ ...record, fileKey: "uploads/42/902/image.png" }]);
    await expect(caller().confirmPutUpload({ fileId: 12 })).rejects.toMatchObject({ code: "FORBIDDEN" });
    expect(mocks.head).not.toHaveBeenCalled();
  });

  it("keeps metadata when the object has not arrived", async () => {
    mocks.head.mockRejectedValueOnce({ name: "NotFound", $metadata: { httpStatusCode: 404 } });
    await expect(caller().confirmPutUpload({ fileId: 12 })).rejects.toMatchObject({ code: "PRECONDITION_FAILED" });
    expect(mocks.remove).not.toHaveBeenCalled();
    expect(mocks.removeRow).not.toHaveBeenCalled();
  });

  it("keeps metadata on transient storage failure", async () => {
    mocks.head.mockRejectedValueOnce(new Error("network unavailable"));
    await expect(caller().confirmPutUpload({ fileId: 12 })).rejects.toMatchObject({ code: "INTERNAL_SERVER_ERROR" });
    expect(mocks.remove).not.toHaveBeenCalled();
    expect(mocks.removeRow).not.toHaveBeenCalled();
  });

  it("recovers missing upload metadata only after verifying the scoped S3 object", async () => {
    const recoveredRecord = {
      ...record,
      id: 99,
      filename: "image.png",
      url: "",
      relatedNotificationId: null,
      isPublic: false,
    };
    mocks.find.mockResolvedValue([]);
    mocks.lifecycle.mockResolvedValue([{ state: "CONFIRMED" }]);
    let recoveredValues: Record<string, unknown> | null = null;
    let recoveredLifecycleValues: Record<string, unknown> | null = null;
    const tx = {
      execute: vi.fn().mockResolvedValue(undefined),
      select: () => ({
        from: () => ({
          where: () => ({ limit: vi.fn().mockResolvedValue([]) }),
        }),
      }),
      insert: (table: unknown) => ({
        values: vi.fn((values: Record<string, unknown>) => {
          if (table === files) recoveredValues = values;
          if (table === fileUploadLifecycle) recoveredLifecycleValues = values;
          return { returning: vi.fn().mockResolvedValue(table === files ? [recoveredRecord] : []) };
        }),
      }),
    };
    const db = {
      select: () => ({
        from: (table: unknown) => ({
          where: () => ({
            limit: table === files ? mocks.find : mocks.lifecycle,
          }),
        }),
      }),
      transaction: async (work: (transaction: any) => Promise<unknown>) => work(tx),
      update: () => ({
        set: () => ({
          where: () => ({
            returning: vi.fn().mockResolvedValue([]),
          }),
        }),
      }),
    };
    mocks.getDb.mockResolvedValue(db);

    await expect(caller().confirmPutUpload({
      fileId: 12,
      fileKey: record.fileKey,
      filename: "image.png",
      mimeType: "image/png",
      fileSize: 4096,
      relatedNotificationId: 77,
    })).resolves.toMatchObject({ success: true, fileId: 99, fileKey: record.fileKey });

    expect(recoveredValues).toMatchObject({ relatedNotificationId: 77 });
    expect(recoveredLifecycleValues).toMatchObject({
      fileId: 99,
      state: "CONFIRMED",
      createdAt: expect.any(Date),
      expiresAt: expect.any(Date),
      confirmedAt: expect.any(Date),
    });
    expect((recoveredLifecycleValues!.expiresAt as Date).getTime()).toBeGreaterThan(
      (recoveredLifecycleValues!.createdAt as Date).getTime(),
    );
    expect(tx.execute).toHaveBeenCalledOnce();
    expect(mocks.head).toHaveBeenCalledTimes(2);
    expect(mocks.scope).toHaveBeenCalledWith(db, expect.anything(), 41);
  });

  it("refuses metadata recovery for another uploader's key before storage access", async () => {
    mocks.find.mockResolvedValue([]);
    await expect(caller("admin", 903).confirmPutUpload({
      fileId: 12,
      fileKey: record.fileKey,
      filename: "image.png",
      mimeType: "image/png",
      fileSize: 4096,
    })).rejects.toMatchObject({ code: "FORBIDDEN" });
    expect(mocks.head).not.toHaveBeenCalled();
  });

  it("does not recreate metadata until the object exists in storage", async () => {
    mocks.find.mockResolvedValue([]);
    mocks.head.mockRejectedValueOnce({ name: "NotFound", $metadata: { httpStatusCode: 404 } });
    await expect(caller().confirmPutUpload({
      fileId: 12,
      fileKey: record.fileKey,
      filename: "image.png",
      mimeType: "image/png",
      fileSize: 4096,
    })).rejects.toMatchObject({ code: "PRECONDITION_FAILED" });
    expect(mocks.head).toHaveBeenCalledOnce();
  });

  it("rejects metadata recovery when file size exceeds tenant plan maxFileSizeBytes", async () => {
    mocks.find.mockResolvedValue([]);
    mocks.planLimits.mockResolvedValueOnce({ plan: "basic", limits: { maxFileSizeBytes: 1024 } });
    await expect(caller().confirmPutUpload({
      fileId: 12,
      fileKey: record.fileKey,
      filename: "huge.png",
      mimeType: "image/png",
      fileSize: 4096,
    })).rejects.toMatchObject({ code: "BAD_REQUEST" });
    expect(mocks.head).not.toHaveBeenCalled();
  });

  it("rejects nonexistent metadata without querying storage", async () => {
    mocks.find.mockResolvedValueOnce([]);
    await expect(caller().confirmPutUpload({ fileId: 12 })).rejects.toMatchObject({ code: "NOT_FOUND" });
    expect(mocks.head).not.toHaveBeenCalled();
  });

  it.each([{ size: 4097, contentType: "image/png" }, { size: 4096, contentType: "image/jpeg" }])(
    "rejects mismatching size or MIME without reporting success: %j", async (actual) => {
      mocks.head.mockResolvedValueOnce({ ...actual, key: record.fileKey });
      await expect(caller().confirmPutUpload({ fileId: 12 })).rejects.toMatchObject({ code: "BAD_REQUEST" });
    }
  );

  it("does not discard the only metadata reference when object deletion fails", async () => {
    mocks.head.mockResolvedValueOnce({ size: 4097, contentType: "image/png", key: record.fileKey });
    mocks.remove.mockRejectedValueOnce(new Error("storage unavailable"));
    await expect(caller().confirmPutUpload({ fileId: 12 })).rejects.toMatchObject({ code: "INTERNAL_SERVER_ERROR" });
    expect(mocks.removeRow).not.toHaveBeenCalled();
  });
});
