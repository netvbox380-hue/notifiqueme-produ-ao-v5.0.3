import { randomBytes, randomUUID } from "node:crypto";
import { describe, expect, it } from "vitest";
import { decryptFcmToken, encryptFcmToken, fcmTokenHash, loadFcmVaultKey, validFcmToken } from "./nativeFcmVault";

describe("Native FCM credential vault", () => {
  const id = randomUUID();
  const key = randomBytes(32);
  const token = "test-only:opaque-routing-credential";
  it("requires a dedicated canonical key and never falls back", () => {
    expect(loadFcmVaultKey({})).toBeNull();
    expect(loadFcmVaultKey({ NATIVE_FCM_TOKEN_KEY: key.toString("base64url") })).toEqual(key);
    for (const invalid of ["short", key.toString("base64url") + "=", " ".repeat(43)])
      expect(() => loadFcmVaultKey({ NATIVE_FCM_TOKEN_KEY: invalid })).toThrow();
  });
  it("round-trips opaque credentials with random nonces and stable fingerprints", () => {
    const a = encryptFcmToken(token, id, key);
    const b = encryptFcmToken(token, id, key);
    expect(a).not.toBe(b);
    expect(a).not.toContain(token);
    expect(decryptFcmToken(a, id, key)).toBe(token);
    expect(decryptFcmToken(b, id, key)).toBe(token);
    expect(fcmTokenHash(token)).toMatch(/^[a-f0-9]{64}$/);
    expect(fcmTokenHash(token)).not.toBe(fcmTokenHash(token + "x"));
    const max = "x".repeat(4096);
    expect(decryptFcmToken(encryptFcmToken(max, id, key), id, key)).toBe(max);
  });
  it("rejects tampering, substitution, incorrect keys and malformed envelopes", () => {
    const encrypted = encryptFcmToken(token, id, key);
    const bytes = Buffer.from(encrypted, "base64url");
    bytes[bytes.length - 1] ^= 1;
    for (const invalid of [bytes.toString("base64url"), encrypted + "=", "", "AA"])
      expect(() => decryptFcmToken(invalid, id, key)).toThrow("FCM vault authentication failed");
    expect(() => decryptFcmToken(encrypted, randomUUID(), key)).toThrow();
    expect(() => decryptFcmToken(encrypted, id, randomBytes(32))).toThrow();
  });
  it("rejects unsafe or oversized input", () => {
    for (const invalid of ["", "a b", "a\n", "é", "a".repeat(4097), null, 1])
      expect(validFcmToken(invalid)).toBe(false);
    expect(() => encryptFcmToken("a b", id, key)).toThrow();
  });
});
