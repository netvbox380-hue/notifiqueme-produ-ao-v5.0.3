import { createCipheriv, createDecipheriv, createHash, randomBytes } from "node:crypto";

/** A dedicated 256-bit key, never a JWT/session/VAPID secret.
 * Disabled or misconfigured environments must not fall back to plaintext.
 */
export function loadFcmVaultKey(env: NodeJS.ProcessEnv = process.env): Buffer | null {
  const encoded = env.NATIVE_FCM_TOKEN_KEY;
  if (!encoded) return null;
  if (!/^[A-Za-z0-9_-]{43}$/.test(encoded)) throw new Error("Invalid native FCM vault configuration");
  const key = Buffer.from(encoded, "base64url");
  if (key.length !== 32 || key.toString("base64url") !== encoded)
    throw new Error("Invalid native FCM vault configuration");
  return key;
}

// FCM tokens are opaque. Bound size and reject whitespace/control characters
// without assuming a provider-specific prefix or exact token length.
export function validFcmToken(value: unknown): value is string {
  return typeof value === "string" && /^[!-~]{1,4096}$/.test(value);
}
export function fcmTokenHash(token: string) {
  if (!validFcmToken(token)) throw new Error("Invalid FCM registration token");
  return createHash("sha256").update(token, "utf8").digest("hex");
}

function aad(installationId: string): Buffer {
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/.test(installationId))
    throw new Error("Invalid installation identifier");
  return Buffer.from("notifique-me/fcm-token/v1/" + installationId, "utf8");
}

export function encryptFcmToken(token: string, installationId: string, key: Buffer): string {
  if (!validFcmToken(token) || key.length !== 32) throw new Error("Invalid FCM vault input");
  const nonce = randomBytes(12);
  const cipher = createCipheriv("aes-256-gcm", key, nonce, { authTagLength: 16 });
  cipher.setAAD(aad(installationId));
  const encrypted = Buffer.concat([cipher.update(token, "utf8"), cipher.final()]);
  return Buffer.concat([Buffer.from([1]), nonce, cipher.getAuthTag(), encrypted]).toString("base64url");
}

export function decryptFcmToken(envelope: string, installationId: string, key: Buffer): string {
  try {
    if (key.length !== 32 || envelope.length > 5500 || !/^[A-Za-z0-9_-]+$/.test(envelope))
      throw new Error();
    const bytes = Buffer.from(envelope, "base64url");
    if (bytes.toString("base64url") !== envelope || bytes.length < 30 || bytes.length > 4125 || bytes[0] !== 1)
      throw new Error();
    const decipher = createDecipheriv("aes-256-gcm", key, bytes.subarray(1, 13), { authTagLength: 16 });
    decipher.setAAD(aad(installationId));
    decipher.setAuthTag(bytes.subarray(13, 29));
    const plaintext = Buffer.concat([decipher.update(bytes.subarray(29)), decipher.final()]);
    try {
      const token = plaintext.toString("utf8");
      if (!validFcmToken(token)) throw new Error();
      return token;
    } finally { plaintext.fill(0); }
  } catch {
    // Never include a credential, ciphertext or provider response in an error.
    throw new Error("FCM vault authentication failed");
  }
}
