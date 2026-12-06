import { describe, expect, it } from "vitest";
import { newRefreshToken, refreshHash, validRefreshToken, NATIVE_ACCESS_SECONDS, NATIVE_SESSION_MS } from "./nativeRefresh";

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
  it("uses a short access lifetime and fixed session lifetime", () => {
    expect(NATIVE_ACCESS_SECONDS).toBe(900);
    expect(NATIVE_SESSION_MS).toBe(2592000000);
  });
});
