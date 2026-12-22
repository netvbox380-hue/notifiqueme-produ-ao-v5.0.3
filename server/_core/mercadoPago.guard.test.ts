import crypto from "node:crypto";
import { describe, expect, it } from "vitest";
import { ENV } from "./env";
import { createPreference, mercadoPagoConfigured, verifyWebhookSignature } from "./mercadoPago";

describe("Mercado Pago guardrails", () => {
  it.skipIf(mercadoPagoConfigured())(
    "never fabricates a checkout when credentials are absent",
    async () => {
      await expect(
        createPreference({ tenantId: 1, userId: 1, kind: "plan", plan: "pro" }),
      ).rejects.toThrow(/MERCADO_PAGO_ACCESS_TOKEN/);
      await expect(
        createPreference({ tenantId: 1, userId: 1, kind: "credits", creditPackId: "extra-1000" }),
      ).rejects.toThrow(/MERCADO_PAGO_ACCESS_TOKEN/);
    },
  );

  it("rejects webhooks without a configured secret in production", () => {
    const env = ENV as any;
    const original = {
      secret: env.mercadoPagoWebhookSecret,
      isProduction: env.isProduction,
    };
    try {
      env.mercadoPagoWebhookSecret = "";
      env.isProduction = true;
      expect(verifyWebhookSignature({}, "123456")).toBe(false);

      env.isProduction = false;
      env.mercadoPagoWebhookSecret = "";
      expect(verifyWebhookSignature({}, "123456")).toBe(true);
    } finally {
      env.mercadoPagoWebhookSecret = original.secret;
      env.isProduction = original.isProduction;
    }
  });

  it("validates the Mercado Pago HMAC manifest and rejects tampered ids", () => {
    const env = ENV as any;
    const original = { secret: env.mercadoPagoWebhookSecret, isProduction: env.isProduction };
    try {
      env.mercadoPagoWebhookSecret = "ci-webhook-secret";
      env.isProduction = true;

      const dataId = "PAY-123";
      const requestId = "req-abc";
      const nowSec = Math.floor(Date.now() / 1000);
      const ts = String(nowSec);
      const manifest = `id:${dataId.toLowerCase()};request-id:${requestId};ts:${ts};`;
      const v1 = crypto.createHmac("sha256", "ci-webhook-secret").update(manifest).digest("hex");

      expect(
        verifyWebhookSignature({ "x-signature": `ts=${ts},v1=${v1}`, "x-request-id": requestId }, dataId),
      ).toBe(true);
      expect(
        verifyWebhookSignature({ "x-signature": `ts=${ts},v1=${v1}`, "x-request-id": "req-other" }, dataId),
      ).toBe(false);
      expect(
        verifyWebhookSignature({ "x-signature": `ts=${ts},v1=${v1}`, "x-request-id": requestId }, "PAY-999"),
      ).toBe(false);
      expect(verifyWebhookSignature({}, dataId)).toBe(false);
      expect(
        verifyWebhookSignature({ "x-signature": `ts=${ts},v1=00`, "x-request-id": requestId }, dataId),
      ).toBe(false);

      // Expired timestamp (replay protection window = 15 minutes)
      const oldTs = "1700000000";
      const oldManifest = `id:${dataId.toLowerCase()};request-id:${requestId};ts:${oldTs};`;
      const oldV1 = crypto.createHmac("sha256", "ci-webhook-secret").update(oldManifest).digest("hex");
      expect(
        verifyWebhookSignature({ "x-signature": `ts=${oldTs},v1=${oldV1}`, "x-request-id": requestId }, dataId),
      ).toBe(false);
    } finally {
      env.mercadoPagoWebhookSecret = original.secret;
      env.isProduction = original.isProduction;
    }
  });
});
