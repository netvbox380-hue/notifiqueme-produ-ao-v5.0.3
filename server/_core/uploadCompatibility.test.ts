import { beforeEach, describe, expect, it, vi } from "vitest";
import { confirmLegacyPendingUpload, confirmAuthorizedUploadBatch } from "./uploadLifecycle";
import { storageHead, getStorageMode } from "../storage";

vi.mock("../storage", () => ({ storageHead: vi.fn(), getStorageMode: vi.fn() }));
const row = { id: 7, fileKey: "uploads/1/2/test.png", fileSize: 12, mimeType: "image/png" };
function fixture(state: string | null, changed = true, nextState = "CONFIRMED") {
  const limit = vi.fn().mockResolvedValueOnce(state === null ? [] : [{ state }]).mockResolvedValue([{ state: nextState }]);
  const select = vi.fn(() => ({ from: () => ({ where: () => ({ limit }) }) }));
  const returning = vi.fn().mockResolvedValue(changed ? [{ fileId: 7 }] : []);
  const update = vi.fn(() => ({ set: () => ({ where: () => ({ returning }) }) }));
  return { db: { select, update }, update };
}
describe("cached PWA direct upload compatibility", () => {
  beforeEach(() => {
    vi.resetAllMocks();
    vi.mocked(getStorageMode).mockReturnValue("s3");
    vi.mocked(storageHead).mockResolvedValue({ key: row.fileKey, size: 12, contentType: "image/png" });
  });
  it.each([null, "CONFIRMED"])("preserves %s without storage requests", async state => {
    const f = fixture(state);
    expect(await confirmLegacyPendingUpload(f.db, row)).toBe(true);
    expect(storageHead).not.toHaveBeenCalled();
    expect(f.update).not.toHaveBeenCalled();
  });
  it("confirms a completed legacy PUT after verifying actual size and MIME", async () => {
    const f = fixture("PENDING");
    expect(await confirmLegacyPendingUpload(f.db, row)).toBe(true);
    expect(storageHead).toHaveBeenCalledWith(row.fileKey);
    expect(f.update).toHaveBeenCalledOnce();
  });
  it.each(["EXPIRED", "REJECTED", "CLEANUP_PENDING", "DELETED"])("never revives %s", async state => {
    const f = fixture(state);
    expect(await confirmLegacyPendingUpload(f.db, row)).toBe(false);
    expect(storageHead).not.toHaveBeenCalled();
    expect(f.update).not.toHaveBeenCalled();
  });
  it.each([{ size: 11, contentType: "image/png" }, { size: 12, contentType: "image/jpeg" }])("rejects incompatible metadata %j", async actual => {
    const f = fixture("PENDING");
    vi.mocked(storageHead).mockResolvedValue({ key: row.fileKey, ...actual });
    expect(await confirmLegacyPendingUpload(f.db, row)).toBe(false);
    expect(f.update).not.toHaveBeenCalled();
  });
  it("rejects missing objects without mutating metadata", async () => {
    const f = fixture("PENDING");
    vi.mocked(storageHead).mockRejectedValue({ name: "NotFound" });
    expect(await confirmLegacyPendingUpload(f.db, row)).toBe(false);
    expect(f.update).not.toHaveBeenCalled();
  });
  it("fails closed on storage outage", async () => {
    const f = fixture("PENDING");
    vi.mocked(storageHead).mockRejectedValue(new Error("unavailable"));
    await expect(confirmLegacyPendingUpload(f.db, row)).rejects.toMatchObject({ code: "INTERNAL_SERVER_ERROR" });
    expect(f.update).not.toHaveBeenCalled();
  });
  it.each(["CONFIRMED", "CLEANUP_PENDING"])("honors concurrent winner %s", async state => {
    const f = fixture("PENDING", false, state);
    expect(await confirmLegacyPendingUpload(f.db, row)).toBe(state === "CONFIRMED");
  });
  it("does not treat a local pending upload as an S3 upload", async () => {
    const f = fixture("PENDING");
    vi.mocked(getStorageMode).mockReturnValue("local");
    expect(await confirmLegacyPendingUpload(f.db, row)).toBe(false);
    expect(storageHead).not.toHaveBeenCalled();
  });
});

describe("direct notification compatibility", () => {
  beforeEach(() => {
    vi.resetAllMocks();
    vi.mocked(getStorageMode).mockReturnValue("s3");
    vi.mocked(storageHead).mockResolvedValue({ key: row.fileKey, size: 12, contentType: "image/png" });
  });
  it("authorizes the entire batch before confirming any upload", async () => {
    const f = fixture("PENDING");
    const authorize = vi.fn().mockResolvedValueOnce(undefined).mockRejectedValueOnce(new Error("forbidden"));
    await expect(confirmAuthorizedUploadBatch(f.db, [row, { ...row, id: 8 }], authorize)).rejects.toThrow("forbidden");
    expect(authorize).toHaveBeenCalledTimes(2);
    expect(f.db.select).not.toHaveBeenCalled();
    expect(storageHead).not.toHaveBeenCalled();
    expect(f.update).not.toHaveBeenCalled();
  });
  it("confirms an authorized cached-client upload before sending", async () => {
    const f = fixture("PENDING");
    const authorize = vi.fn().mockResolvedValue(undefined);
    await expect(confirmAuthorizedUploadBatch(f.db, [row], authorize)).resolves.toBeUndefined();
    expect(authorize).toHaveBeenCalledWith(row);
    expect(f.update).toHaveBeenCalledOnce();
  });
  it("blocks a missing object before notification creation", async () => {
    const f = fixture("PENDING");
    vi.mocked(storageHead).mockRejectedValue({ name: "NotFound" });
    await expect(confirmAuthorizedUploadBatch(f.db, [row], async () => {})).rejects.toMatchObject({ code: "PRECONDITION_FAILED" });
    expect(f.update).not.toHaveBeenCalled();
  });
  it("preserves an empty attachment batch", async () => {
    const f = fixture("PENDING");
    const authorize = vi.fn().mockResolvedValue(undefined);
    await confirmAuthorizedUploadBatch(f.db, [], authorize);
    expect(authorize).not.toHaveBeenCalled();
    expect(f.db.select).not.toHaveBeenCalled();
  });
});
