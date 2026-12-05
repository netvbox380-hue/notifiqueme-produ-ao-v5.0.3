// Explicitly opt-in diagnostic against a dedicated AWS S3 test bucket.
// Never imports application credentials or accesses application file keys.
import { randomUUID } from "node:crypto";
import { S3Client, PutObjectCommand, GetObjectCommand, DeleteObjectCommand } from "@aws-sdk/client-s3";
import { getSignedUrl } from "@aws-sdk/s3-request-presigner";
import assert from "node:assert/strict";

const env = process.env;
const bucket = env.NOTIFIQUEME_S3_TEST_BUCKET;
const region = env.NOTIFIQUEME_S3_TEST_REGION;
const origin = env.NOTIFIQUEME_S3_TEST_ORIGIN;
const accessKeyId = env.NOTIFIQUEME_S3_TEST_ACCESS_KEY_ID;
const secretAccessKey = env.NOTIFIQUEME_S3_TEST_SECRET_ACCESS_KEY;
if (env.NOTIFIQUEME_S3_TEST_ENABLE !== "true" || !bucket || !region || !origin || !accessKeyId || !secretAccessKey ||
    bucket === env.MY_AWS_BUCKET || !bucket.endsWith("-test")) {
  throw new Error("Explicit opt-in, dedicated -test bucket, test-only credentials, region and origin required.");
}
if (new URL(origin).origin !== origin || !/^https?:\/\//.test(origin)) throw new Error("Specify an exact HTTP(S) origin.");
const client = new S3Client({
  region, credentials: { accessKeyId, secretAccessKey, ...(env.NOTIFIQUEME_S3_TEST_SESSION_TOKEN ? { sessionToken: env.NOTIFIQUEME_S3_TEST_SESSION_TOKEN } : {}) },
});
const prefix = "notifiqueme-ci-probes/" + randomUUID();
const keys = [prefix + "/single.txt", prefix + "/race.txt"];
const mime = "text/plain";
const first = "original-probe";
const second = "replacement-probe";
const headers = { "Content-Type": mime, "If-None-Match": "*", Origin: origin };
const timeout = () => AbortSignal.timeout(15000);
async function sign(key) {
  return getSignedUrl(client, new PutObjectCommand({ Bucket: bucket, Key: key, ContentType: mime, IfNoneMatch: "*" }),
    { expiresIn: 60, signableHeaders: new Set(["if-none-match", "content-type"]) });
}
async function put(url, body, requestHeaders = headers) {
  const r = await fetch(url, { method: "PUT", headers: requestHeaders, body, signal: timeout() });
  const result = { status: r.status, origin: r.headers.get("access-control-allow-origin") };
  await r.body?.cancel();
  return result;
}
async function read(key) {
  const r = await client.send(new GetObjectCommand({ Bucket: bucket, Key: key }), { abortSignal: timeout() });
  return r.Body.transformToString();
}
let failed = false;
try {
  const url = await sign(keys[0]);
  const preflight = await fetch(url, { method: "OPTIONS", headers: {
    Origin: origin, "Access-Control-Request-Method": "PUT",
    "Access-Control-Request-Headers": "content-type,if-none-match",
  }, signal: timeout() });
  assert.ok(preflight.ok, "CORS preflight failed: " + preflight.status);
  assert.ok([origin, "*"].includes(preflight.headers.get("access-control-allow-origin")), "Origin not allowed");
  assert.match(preflight.headers.get("access-control-allow-methods") ?? "", /\bPUT\b/i);
  const allowed = (preflight.headers.get("access-control-allow-headers") ?? "").toLowerCase().split(",").map(x => x.trim());
  assert.ok(allowed.includes("*") || (allowed.includes("content-type") && allowed.includes("if-none-match")), "Required headers not allowed");
  await preflight.body?.cancel();
  console.log("PASS CORS preflight");
  const initial = await put(url, first);
  assert.equal(initial.status, 200, "First write");
  assert.ok([origin, "*"].includes(initial.origin), "Missing CORS on successful PUT");
  const overwrite = await put(url, second);
  assert.equal(overwrite.status, 412, "Overwrite must fail");
  const unsigned = await put(url, second, { "Content-Type": mime, Origin: origin });
  assert.ok([400, 403].includes(unsigned.status), "Missing signed condition must fail");
  assert.equal(await read(keys[0]), first);
  console.log("PASS first write, overwrite rejection, omitted condition, original preserved");
  const raceUrl = await sign(keys[1]);
  const race = await Promise.all([put(raceUrl, first), put(raceUrl, second)]);
  assert.equal(race.filter(x => x.status === 200).length, 1);
  assert.ok(race.every(x => [200, 409, 412].includes(x.status)));
  assert.equal(await read(keys[1]), race[0].status === 200 ? first : second);
  console.log("PASS concurrent create-only writes");
} catch (error) {
  failed = true;
  // Avoid logging full SDK request objects or signed URLs.
  console.error("FAIL", error.name, error.code ?? "", error.$metadata?.httpStatusCode ?? "");
} finally {
  // Only delete the exact two generated test keys. No bucket listing or bulk deletion.
  for (const key of keys) {
    try { await client.send(new DeleteObjectCommand({ Bucket: bucket, Key: key }), { abortSignal: timeout() }); }
    catch { failed = true; console.error("Cleanup failed for generated probe key:", key); }
  }
  client.destroy();
}
if (failed) process.exitCode = 1;
