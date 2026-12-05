import { describe, expect, it, vi } from "vitest";
import { TRPCError } from "@trpc/server";
import { assertUploadsConfirmed } from "./uploadLifecycle";

function dbReturning(rows: Array<{ fileKey: string; state: string | null }>) {
  const where = vi.fn().mockResolvedValue(rows);
  const leftJoin = vi.fn(() => ({ where }));
  const from = vi.fn(() => ({ leftJoin }));
  const select = vi.fn(() => ({ from }));
  return { db: { select }, select, from, leftJoin, where };
}

describe("assertUploadsConfirmed", () => {
  it("allows confirmed tracked uploads", async () => {
    const mock = dbReturning([{ fileKey: "uploads/a.jpg", state: "CONFIRMED" }]);
    await expect(assertUploadsConfirmed(mock.db, ["uploads/a.jpg"])).resolves.toBeUndefined();
    expect(mock.where).toHaveBeenCalledOnce();
  });

  it.each(["PENDING", "REJECTED", "EXPIRED", "CLEANUP_PENDING", "DELETED"])(
    "blocks tracked uploads in %s state",
    async (state) => {
      const mock = dbReturning([{ fileKey: "uploads/a.jpg", state }]);
      await expect(assertUploadsConfirmed(mock.db, ["uploads/a.jpg"])).rejects.toMatchObject({
        code: "PRECONDITION_FAILED",
      });
    },
  );

  it("preserves legacy files without a lifecycle row", async () => {
    const mock = dbReturning([{ fileKey: "uploads/legacy.jpg", state: null }]);
    await expect(assertUploadsConfirmed(mock.db, ["uploads/legacy.jpg"])).resolves.toBeUndefined();
  });

  it("fails closed when an uploads key has no matching file record", async () => {
    const mock = dbReturning([]);
    await expect(assertUploadsConfirmed(mock.db, ["uploads/missing.jpg"])).rejects.toMatchObject({
      code: "PRECONDITION_FAILED",
    });
  });

  it("ignores external URLs and avoids a database query when there are no stored uploads", async () => {
    const mock = dbReturning([]);
    await expect(assertUploadsConfirmed(mock.db, ["https://cdn.example/a.jpg"])).resolves.toBeUndefined();
    expect(mock.select).not.toHaveBeenCalled();
  });

  it("deduplicates stored keys before querying", async () => {
    const mock = dbReturning([{ fileKey: "uploads/a.jpg", state: "CONFIRMED" }]);
    await assertUploadsConfirmed(mock.db, ["uploads/a.jpg", "uploads/a.jpg"]);
    expect(mock.where).toHaveBeenCalledOnce();
  });
});
