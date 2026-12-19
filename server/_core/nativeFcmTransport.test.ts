import { generateKeyPairSync, randomUUID, verify } from "node:crypto";
import { describe, expect, it, vi } from "vitest";
import { NativeFcmTransport, readNativeFcmConfig } from "./nativeFcmTransport";

const pair = generateKeyPairSync("rsa", { modulusLength: 2048 });
const privateKey = pair.privateKey.export({ type: "pkcs8", format: "pem" }).toString();
const config = { projectId: "ci-project", clientEmail: "ci@ci-project.iam.gserviceaccount.com", privateKey };
const id = randomUUID();
const token = "test:opaque";
const oauth = () => Response.json({ access_token: "test-access", token_type: "Bearer", expires_in: 3600 });
const accepted = () => Response.json({ name: "projects/ci-project/messages/test" });

describe("Native FCM HTTP v1 transport", () => {
  it("defaults to disabled, rejects invalid enabled configuration", async () => {
    expect(readNativeFcmConfig({})).toBeNull();
    expect(() => readNativeFcmConfig({ NATIVE_FCM_ENABLED: "true" })).toThrow();
    expect(readNativeFcmConfig({ NATIVE_FCM_ENABLED: "true", NATIVE_FCM_PROJECT_ID: config.projectId,
      NATIVE_FCM_SERVICE_ACCOUNT_JSON: JSON.stringify({ type: "service_account", client_email: config.clientEmail, private_key: privateKey }) })).toEqual(config);
    const request = vi.fn<typeof fetch>();
    expect(await new NativeFcmTransport(null, request).sendHint(token, id)).toBe("disabled");
    expect(request).not.toHaveBeenCalled();
  });
  it("signs OAuth assertion, coalesces token exchanges and sends only generic data", async () => {
    const request = vi.fn<typeof fetch>().mockImplementation(async (url, options) => {
      if (url === "https://oauth2.googleapis.com/token") {
        const assertion = (options!.body as URLSearchParams).get("assertion")!;
        const [head, payload, signature] = assertion.split(".");
        expect(verify("RSA-SHA256", Buffer.from(head + "." + payload), pair.publicKey, Buffer.from(signature, "base64url"))).toBe(true);
        const claims = JSON.parse(Buffer.from(payload, "base64url").toString());
        expect(claims.scope).toBe("https://www.googleapis.com/auth/firebase.messaging");
        expect(claims.aud).toBe(url);
        expect(claims.exp - claims.iat).toBe(3600);
        return oauth();
      }
      expect(url).toBe("https://fcm.googleapis.com/v1/projects/ci-project/messages:send");
      expect(options!.redirect).toBe("error");
      expect(JSON.parse(String(options!.body))).toEqual({ message: { token,
        notification: { title: "Notifique-me", body: "Você tem um novo aviso. Abra o aplicativo para consultar." },
        data: { kind: "inbox_changed", installationId: id },
        android: { ttl: "300s", priority: "HIGH", collapse_key: "inbox_changed" } } });
      return accepted();
    });
    const transport = new NativeFcmTransport(config, request);
    expect(await Promise.all([transport.sendHint(token, id), transport.sendHint(token, id)])).toEqual(["accepted", "accepted"]);
    expect(request).toHaveBeenCalledTimes(3);
  });
  it("invalidates rejected OAuth cache and does not automatically resend", async () => {
    const request = vi.fn<typeof fetch>().mockResolvedValueOnce(oauth())
      .mockResolvedValueOnce(new Response(null, { status: 401 })).mockResolvedValueOnce(oauth()).mockResolvedValueOnce(accepted());
    const transport = new NativeFcmTransport(config, request);
    expect(await transport.sendHint(token, id)).toBe("retryable");
    expect(request).toHaveBeenCalledTimes(2);
    expect(await transport.sendHint(token, id)).toBe("accepted");
    expect(request).toHaveBeenCalledTimes(4);
  });
  it("classifies only explicit UNREGISTERED as removable", async () => {
    const request = vi.fn<typeof fetch>().mockResolvedValueOnce(oauth())
      .mockResolvedValueOnce(Response.json({ error: { details: [{ "@type": "type.googleapis.com/google.firebase.fcm.v1.FcmError", errorCode: "UNREGISTERED" }] } }, { status: 404 }))
      .mockResolvedValueOnce(Response.json({ error: {} }, { status: 404 }))
      .mockResolvedValueOnce(new Response(null, { status: 429 }))
      .mockRejectedValueOnce(new Error("secret test error"));
    const transport = new NativeFcmTransport(config, request);
    expect(await transport.sendHint(token, id)).toBe("unregistered");
    expect(await transport.sendHint(token, id)).toBe("rejected");
    expect(await transport.sendHint(token, id)).toBe("retryable");
    expect(await transport.sendHint(token, id)).toBe("retryable");
    expect(await transport.sendHint("bad token", id)).toBe("rejected");
    expect(request).toHaveBeenCalledTimes(5);
  });
});
