import { randomBytes, randomUUID } from "node:crypto";
import { describe, expect, it, vi } from "vitest";
import { dispatchNativeHints } from "./nativeFcmDispatch";
import { encryptFcmToken, fcmTokenHash } from "./nativeFcmVault";
import type { FcmResult } from "./nativeFcmTransport";

describe("Native FCM distributor", () => {
  const key = randomBytes(32);
  const scope = { tenantId: 1, notificationId: 2, userIds: [3] };
  function row() {
    const installationId = randomUUID();
    const token = "ci:" + randomUUID();
    return { installationId, userId: 3, tokenHash: fcmTokenHash(token),
      encryptedToken: encryptFcmToken(token, installationId, key), token };
  }
  it("revalidates candidates, deduplicates installations and prunes only explicit unregistration", async () => {
    const a = row(), b = row(), c = row(), d = row();
    const admit = vi.fn(async (_scope: typeof scope, id: string) =>
      id === a.installationId ? a : id === b.installationId ? b : id === c.installationId ? c : null);
    const send = vi.fn(async (_token: unknown, id: string): Promise<FcmResult> =>
      id === a.installationId ? "accepted" : id === b.installationId ? "unregistered" : "retryable");
    const prune = vi.fn(async () => true);
    const result = await dispatchNativeHints(scope, key, {
      list: async () => [a, a, b, c, d], admit, send, prune, retryDelayMs: 0,
    });
    expect(result).toEqual({ accepted: 1, rejected: 1, unavailable: 1, skipped: 1, pruned: 1, retried: 1 });
    expect(admit).toHaveBeenCalledTimes(5);
    expect(send).toHaveBeenCalledTimes(4);
    expect(send).toHaveBeenCalledWith(a.token, a.installationId);
    expect(prune).toHaveBeenCalledTimes(1);
    expect(prune).toHaveBeenCalledWith(b);
  });
  it("retries once on transient failure and re-verifies live admission before retrying", async () => {
    const a = row(), b = row();
    let aAttempts = 0;
    let bAdmitCount = 0;
    const send = vi.fn(async (_token: unknown, id: string): Promise<FcmResult> => {
      if (id === a.installationId) {
        aAttempts++;
        return aAttempts === 1 ? "retryable" : "accepted";
      }
      return "retryable";
    });
    const result = await dispatchNativeHints(scope, key, {
      list: async () => [a, b],
      admit: async (_scope, id) => {
        if (id === a.installationId) return a;
        bAdmitCount++;
        // Installation b revoked between attempt 1 and retry 2: must skip, never resend.
        return bAdmitCount === 1 ? b : null;
      },
      send,
      prune: async () => false,
      retryDelayMs: 0,
    });
    expect(result).toEqual({ accepted: 1, rejected: 0, unavailable: 0, skipped: 1, pruned: 0, retried: 2 });
    expect(send).toHaveBeenCalledTimes(3);
  });
  it("contains individual failures and never sends a mismatched fingerprint", async () => {
    const a = row(), b = row(), c = row();
    const send = vi.fn(async (): Promise<FcmResult> => "accepted");
    const result = await dispatchNativeHints(scope, key, {
      list: async () => [a,b,c],
      admit: async (_,id) => {
        if (id === a.installationId) throw new Error("test");
        return id === b.installationId ? { ...b, tokenHash: "0".repeat(64) } : c;
      },
      send, prune: async () => false, retryDelayMs: 0,
    });
    expect(result).toEqual({ accepted: 1, rejected: 1, unavailable: 1, skipped: 0, pruned: 0, retried: 0 });
    expect(send).toHaveBeenCalledTimes(1);
    expect(send).toHaveBeenCalledWith(c.token, c.installationId);
  });
});
