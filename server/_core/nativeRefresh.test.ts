import { describe, expect, it } from "vitest";
import {
  newRefreshToken,
  refreshHash,
  validRefreshToken,
  NATIVE_ACCESS_SECONDS,
  NATIVE_SESSION_MS,
  buildRefreshRecoveryKey,
  sealRecoveryToken,
  unsealRecoveryToken,
  serializeSealedRecovery,
  deserializeSealedRecovery,
  clearNativeRefreshRecoveryMemoryForTests,
} from "./nativeRefresh";

describe("native refresh credential format", () => {
  it("generates distinct 256-bit opaque credentials", () => {
    const tokens = Array.from({ length: 100 }, newRefreshToken);
    expect(new Set(tokens).size).toBe(100);
    expect(tokens.every(validRefreshToken)).toBe(true);
    expect(Buffer.from(tokens[0], "base64url").length).toBe(32);
  });
  it("stores deterministic SHA-256 hashes rather than raw credentials", () => {
    const token = newRefreshToken();
    expect(refreshHash(token)).toMatch(/^[a-f0-9]{64}$/);
    expect(refreshHash(token)).not.toBe(token);
    expect(refreshHash(token)).toBe(refreshHash(token));
  });
  it("rejects malformed input", () => {
    for (const value of [null, {}, "", "a".repeat(42), "a".repeat(44), "+".repeat(43)]) expect(validRefreshToken(value)).toBe(false);
  });
  it("uses a short access lifetime and 90-day sliding session lifetime", () => {
    expect(NATIVE_ACCESS_SECONDS).toBe(900);
    expect(NATIVE_SESSION_MS).toBe(90 * 24 * 60 * 60 * 1000);
  });
  it("seals, serializes, and unseals recovery tokens surviving RAM wipe", () => {
    const sessionId = "11111111-2222-4333-8444-555555555555";
    const consumedHash = refreshHash(newRefreshToken());
    const nextRefreshToken = newRefreshToken();
    const clientRequestId = newRefreshToken();

    const key1 = buildRefreshRecoveryKey(consumedHash, clientRequestId);
    const key2 = buildRefreshRecoveryKey(consumedHash, clientRequestId);
    expect(key1).toBe(key2);
    expect(key1).toMatch(/^[a-f0-9]{64}$/);

    const sealed = sealRecoveryToken(sessionId, consumedHash, nextRefreshToken);
    const serialized = serializeSealedRecovery(sealed);
    expect(serialized.startsWith("v1.")).toBe(true);
    expect(serialized).not.toContain(nextRefreshToken);

    // Simulate Render Free restart wiping RAM L1 cache.
    clearNativeRefreshRecoveryMemoryForTests();

    const deserialized = deserializeSealedRecovery(serialized);
    expect(deserialized).not.toBeNull();
    expect(unsealRecoveryToken({ sessionId, ...deserialized! }, consumedHash)).toBe(nextRefreshToken);
    // Reject tampered AAD (different sessionId or consumedHash)
    expect(unsealRecoveryToken({ sessionId: "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee", ...deserialized! }, consumedHash)).toBeNull();
    expect(unsealRecoveryToken({ sessionId, ...deserialized! }, refreshHash(newRefreshToken()))).toBeNull();
    expect(deserializeSealedRecovery("v2.bad")).toBeNull();
    expect(deserializeSealedRecovery("not-a-sealed-value")).toBeNull();
  });
});
