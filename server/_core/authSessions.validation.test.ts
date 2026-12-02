import { describe, expect, it, vi } from "vitest";
vi.mock("../db", () => ({ getDb: vi.fn() }));
import { getDb } from "../db";
import { createAuthSession, findActiveAuthSession, revokeAuthSession } from "./authSessions";

describe("session input validation", () => {
  it.each(["", "invalid", "00000000-0000-0000-0000-00000000000g"])("rejects invalid UUID %s before DB access", async (id) => {
    expect(await findActiveAuthSession(id, 1)).toBeNull();
    expect(await revokeAuthSession(id, 1)).toBe(false);
    expect(getDb).not.toHaveBeenCalled();
  });
  it.each([0, -1, 1.5, NaN, 2147483648])("rejects invalid user ID %s before DB access", async (id) => {
    const uuid = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee";
    await expect(createAuthSession(id, new Date(Date.now() + 60000))).rejects.toThrow("Invalid session parameters");
    expect(await findActiveAuthSession(uuid, id)).toBeNull();
    expect(await revokeAuthSession(uuid, id)).toBe(false);
    expect(getDb).not.toHaveBeenCalled();
  });
  it("rejects invalid expiration before DB access", async () => {
    await expect(createAuthSession(1, new Date(NaN))).rejects.toThrow("Invalid session parameters");
    await expect(createAuthSession(1, new Date(0))).rejects.toThrow("Invalid session parameters");
    expect(getDb).not.toHaveBeenCalled();
  });
});
