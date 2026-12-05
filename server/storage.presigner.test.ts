import { describe, expect, it } from "vitest";
import { S3Client, PutObjectCommand } from "@aws-sdk/client-s3";
import { getSignedUrl } from "@aws-sdk/s3-request-presigner";

// Real SDK serialization and SigV4 signing, with synthetic credentials.
// No network requests or real S3 bucket are used.
describe("S3 conditional upload signing", () => {
  it("signs the create-only precondition so a caller cannot omit it", async () => {
    const client = new S3Client({
      region: "us-east-1",
      credentials: { accessKeyId: "ci-test-access", secretAccessKey: "ci-test-secret" },
    });
    try {
      const key = "uploads/41/902/conditional.png";
      const command = new PutObjectCommand({
        Bucket: "notifiqueme-ci-private",
        Key: key,
        ContentType: "image/png",
        IfNoneMatch: "*",
      });
      const options = {
        expiresIn: 900,
        signableHeaders: new Set(["if-none-match", "content-type"]),
        signingDate: new Date("2026-01-01T00:00:00Z"),
      };
      const url = new URL(await getSignedUrl(client, command, options));
      const signed = url.searchParams.get("X-Amz-SignedHeaders")?.split(";") ?? [];
      expect(signed).toContain("if-none-match");
      expect(signed).toContain("content-type");
      expect(signed).toContain("host");
      expect(url.searchParams.get("X-Amz-Expires")).toBe("900");
      expect(url.pathname).toContain(key);
      const signature = url.searchParams.get("X-Amz-Signature");
      expect(signature).toMatch(/^[a-f0-9]{64}$/);
      const withoutCondition = new URL(await getSignedUrl(client, new PutObjectCommand({
        Bucket: "notifiqueme-ci-private", Key: key, ContentType: "image/png",
      }), options));
      expect(withoutCondition.searchParams.get("X-Amz-SignedHeaders")?.split(";")).not.toContain("if-none-match");
      expect(withoutCondition.searchParams.get("X-Amz-Signature")).not.toBe(signature);
    } finally {
      client.destroy();
    }
  });
});
