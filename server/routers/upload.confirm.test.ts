import { beforeEach, describe, expect, it, vi } from "vitest";
import { uploadRouter } from "./upload";
import type { TrpcContext } from "../_core/context";

const mocks = vi.hoisted(() => ({
  getDb: vi.fn(),
  head: vi.fn(),
  remove: vi.fn(),
  removeRow: vi.fn(),
  find: vi.fn(),
  scope: vi.fn(),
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
  getTenantPlanLimits: vi.fn(),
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
    mocks.remove.mockResolvedValue(undefined);
    mocks.removeRow.mockResolvedValue(undefined);
    mocks.getDb.mockResolvedValue({
      select: () => ({ from: () => ({ where: () => ({ limit: mocks.find }) }) }),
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
