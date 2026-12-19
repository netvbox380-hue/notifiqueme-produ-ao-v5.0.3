import { createPrivateKey, sign } from "node:crypto";
import { validFcmToken } from "./nativeFcmVault";

const OAUTH = "https://oauth2.googleapis.com/token";
const SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
type Config = { projectId: string; clientEmail: string; privateKey: string };
export type FcmResult = "accepted" | "unregistered" | "retryable" | "rejected" | "disabled";
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

export function readNativeFcmConfig(env: NodeJS.ProcessEnv = process.env): Config | null {
  if (env.NATIVE_FCM_ENABLED !== "true") return null;
  try {
    const projectId = env.NATIVE_FCM_PROJECT_ID || "";
    const raw = JSON.parse(env.NATIVE_FCM_SERVICE_ACCOUNT_JSON || "");
    if (!/^[a-z][a-z0-9-]{4,29}$/.test(projectId) ||
        raw.type !== "service_account" || typeof raw.client_email !== "string" ||
        !/^[^\s@]+@[^\s@]+\.gserviceaccount\.com$/.test(raw.client_email) ||
        typeof raw.private_key !== "string") throw new Error();
    const key = createPrivateKey(raw.private_key);
    if (key.asymmetricKeyType !== "rsa" || (key.asymmetricKeyDetails?.modulusLength || 0) < 2048)
      throw new Error();
    return { projectId, clientEmail: raw.client_email, privateKey: raw.private_key };
  } catch { throw new Error("Invalid native FCM configuration"); }
}

/** Runtime capability exposed only as a boolean to the native installation API. */
export function isNativeFcmTransportConfigured(env: NodeJS.ProcessEnv = process.env): boolean {
  try { return readNativeFcmConfig(env) !== null; } catch { return false; }
}

function encode(value: unknown) { return Buffer.from(JSON.stringify(value)).toString("base64url"); }

async function readJson(response: Response): Promise<any> {
  // Bound response size even when no Content-Length header is supplied.
  const reader = response.body?.getReader();
  if (!reader) throw new Error("FCM response missing");
  const chunks: Uint8Array[] = [];
  let size = 0;
  try {
    while (true) {
      const part = await reader.read();
      if (part.done) break;
      size += part.value.length;
      if (size > 65536) { await reader.cancel(); throw new Error("FCM response oversized"); }
      chunks.push(part.value);
    }
    return JSON.parse(Buffer.concat(chunks).toString("utf8"));
  } finally { reader.releaseLock(); }
}

/** Transport only. Never receives message content, user IDs or tenant IDs.
 * Callers must authorize the installation immediately before sending.
 * "accepted" means provider acceptance, not device receipt.
 */
export class NativeFcmTransport {
  private cached: { value: string; expiresAt: number } | undefined;
  private pending: Promise<string> | undefined;
  constructor(private readonly config: Config | null, private readonly request: typeof fetch = fetch,
    private readonly now: () => number = Date.now) {}

  private async exchange(): Promise<string> {
    const cfg = this.config!;
    const start = this.now();
    const iat = Math.floor(start / 1000);
    const unsigned = encode({ alg: "RS256", typ: "JWT" }) + "." +
      encode({ iss: cfg.clientEmail, scope: SCOPE, aud: OAUTH, iat, exp: iat + 3600 });
    const assertion = unsigned + "." + sign("RSA-SHA256", Buffer.from(unsigned), cfg.privateKey).toString("base64url");
    const response = await this.request(OAUTH, {
      method: "POST", redirect: "error", signal: AbortSignal.timeout(10000),
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion }),
    });
    if (!response.ok) {
      await response.body?.cancel();
      console.warn("[Native FCM] oauth failed", { status: response.status });
      throw new Error("FCM OAuth rejected");
    }
    const json = await readJson(response);
    if (typeof json.access_token !== "string" || !/^[!-~]{1,8192}$/.test(json.access_token) ||
        typeof json.token_type !== "string" || json.token_type.toLowerCase() !== "bearer" ||
        !Number.isInteger(json.expires_in) || json.expires_in <= 60 || json.expires_in > 3600)
      throw new Error("FCM OAuth response invalid");
    this.cached = { value: json.access_token, expiresAt: start + (json.expires_in - 60) * 1000 };
    return json.access_token;
  }

  private async accessToken() {
    if (this.cached && this.cached.expiresAt > this.now()) return this.cached.value;
    if (!this.pending) this.pending = this.exchange().finally(() => { this.pending = undefined; });
    return this.pending;
  }

  async sendHint(token: unknown, installationId: string): Promise<FcmResult> {
    if (!this.config) return "disabled";
    if (!validFcmToken(token) || !uuid.test(installationId)) return "rejected";
    try {
      const access = await this.accessToken();
      const response = await this.request("https://fcm.googleapis.com/v1/projects/" + this.config.projectId + "/messages:send", {
        method: "POST", redirect: "error", signal: AbortSignal.timeout(10000),
        headers: { Authorization: "Bearer " + access, "Content-Type": "application/json" },
        body: JSON.stringify({ message: { token,
          // Generic notification payload lets Android display a user-visible alert directly
          // while the app is backgrounded; no message or tenant content leaves the Inbox API.
          notification: { title: "Notifique-me", body: "Você tem um novo aviso. Abra o aplicativo para consultar." },
          data: { kind: "inbox_changed", installationId },
          android: { ttl: "300s", priority: "HIGH", collapse_key: "inbox_changed" } } }),
      });
      if (response.status === 401) {
        if (this.cached?.value === access) this.cached = undefined;
        await response.body?.cancel();
        return "retryable";
      }
      if (response.status === 429 || response.status >= 500) {
        await response.body?.cancel(); return "retryable";
      }
      const json = await readJson(response);
      if (response.ok) return typeof json.name === "string" && json.name.length > 0 ? "accepted" : "retryable";
      if (response.status === 404 && Array.isArray(json.error?.details) &&
          json.error.details.some((d: any) => d?.["@type"] === "type.googleapis.com/google.firebase.fcm.v1.FcmError" &&
            d.errorCode === "UNREGISTERED")) {
        console.warn("[Native FCM] provider error", { status: response.status, errorCode: "UNREGISTERED" });
        return "unregistered";
      }
      const fcmDetail = Array.isArray(json.error?.details)
        ? json.error.details.find((d: any) => d?.["@type"] === "type.googleapis.com/google.firebase.fcm.v1.FcmError")
        : undefined;
      console.warn("[Native FCM] provider error", {
        status: response.status,
        errorCode: typeof fcmDetail?.errorCode === "string" ? fcmDetail.errorCode : String(json.error?.status || "REJECTED"),
      });
      return "rejected";
    } catch {
      // No automatic retry: the provider may have accepted an ambiguous request.
      // Never expose raw errors, credential values or provider response bodies.
      return "retryable";
    }
  }
}
