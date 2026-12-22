// server/storage.ts
import { ENV } from "./_core/env";
import { getSanitizedRequestMeta } from "./_core/requestContext";
import {
  S3Client,
  PutObjectCommand,
  GetObjectCommand,
  DeleteObjectCommand,
  HeadObjectCommand,
} from "@aws-sdk/client-s3";
import { getSignedUrl } from "@aws-sdk/s3-request-presigner";
import fs from "fs";
import path from "path";

/* ============================
   NETLIFY
============================ */
const isNetlify =
  Boolean(process.env.NETLIFY) || Boolean(process.env.AWS_LAMBDA_FUNCTION_NAME);
const isRender =
  Boolean(process.env.RENDER) ||
  Boolean(process.env.RENDER_SERVICE_ID) ||
  Boolean(process.env.RENDER_EXTERNAL_URL);

// somente /tmp é gravável no Netlify
const publicDir = path.resolve(process.cwd(), "dist", "public");
const configuredUploadsDir = (process.env.UPLOADS_DIR || "").trim();

const uploadsDir = configuredUploadsDir
  ? path.resolve(configuredUploadsDir)
  : isNetlify
    ? path.join("/tmp", "uploads")
    : path.join(publicDir, "uploads");

/* ============================
   🔥 AWS (SOMENTE MY_AWS_*)
============================ */
const ACCESS_KEY_ID = (process.env.MY_AWS_ACCESS_KEY_ID || "").trim();
const SECRET_ACCESS_KEY = (process.env.MY_AWS_SECRET_ACCESS_KEY || "").trim();
const REGION = (process.env.MY_AWS_REGION || "").trim();
const BUCKET = (process.env.MY_AWS_BUCKET || "").trim();
// Optional endpoint for S3-compatible providers (R2, MinIO, Backblaze, Wasabi...).
// Empty means the standard AWS endpoint for REGION.
const S3_ENDPOINT = (process.env.MY_AWS_S3_ENDPOINT || "").trim();

/* ============================
   LOG BOOT (diagnóstico)
============================ */
console.log("[STORAGE BOOT]", {
  isNetlify,
  isRender,
  uploadsDir,
  nodeEnv: ENV.nodeEnv,
  aws: {
    hasKey: Boolean(ACCESS_KEY_ID),
    hasSecret: Boolean(SECRET_ACCESS_KEY),
    hasRegion: Boolean(REGION),
    hasBucket: Boolean(BUCKET),
    customEndpoint: Boolean(S3_ENDPOINT),
  },
});

/* ============================
   CONFIG
============================ */
export function getStorageMode(): "local" | "s3" {
  if (ACCESS_KEY_ID && SECRET_ACCESS_KEY && REGION && BUCKET) return "s3";
  return "local";
}

let cachedS3Client: S3Client | null = null;
let cachedS3Signature: string | null = null;

function getS3Client(): S3Client {
  const signature = `${REGION}\0${BUCKET}\0${S3_ENDPOINT}\0${ACCESS_KEY_ID}`;
  if (!cachedS3Client || cachedS3Signature !== signature) {
    cachedS3Client = new S3Client({
      region: REGION,
      ...(S3_ENDPOINT
        ? {
            endpoint: S3_ENDPOINT,
            // Custom endpoints (R2/MinIO/etc.) are addressed path-style; AWS keeps virtual-hosted
            // style when no endpoint is configured.
            forcePathStyle: true,
          }
        : {}),
      credentials: {
        accessKeyId: ACCESS_KEY_ID,
        secretAccessKey: SECRET_ACCESS_KEY,
      },
    });
    cachedS3Signature = signature;
  }
  return cachedS3Client;
}

/** Resolves a local upload path without signing an S3 URL (used by /api/media in local mode). */
export function resolveLocalUploadUrl(relKey: string): string {
  return localPublicUrlForKey(normalizeKey(relKey));
}

/* ============================
   HELPERS
============================ */
function ensureDir(dir: string) {
  if (!fs.existsSync(dir)) fs.mkdirSync(dir, { recursive: true });
}

function normalizeKey(relKey: string): string {
  const key = relKey.replace(/^\/+/, "");
  if (!key || key.includes("..") || key.includes("\\") || key.includes("\0")) {
    throw new Error("Invalid storage key");
  }
  return key;
}

function localAbsolutePathForKey(key: string): string {
  return path.join(uploadsDir, key.replace(/^uploads\//, ""));
}

function localPublicUrlForKey(key: string): string {
  if (isNetlify) return `/uploads-unavailable/${encodeURIComponent(key)}`;

  const clean = key.startsWith("uploads/") ? key.slice("uploads/".length) : key;
  return `/uploads/${clean}`;
}

function toBuffer(data: Buffer | Uint8Array | string): Buffer {
  return data instanceof Buffer
    ? data
    : data instanceof Uint8Array
      ? Buffer.from(data)
      : Buffer.from(data, "utf8");
}

/* ============================
   PUT
============================ */
export async function storagePut(
  relKey: string,
  data: Buffer | Uint8Array | string,
  contentType = "application/octet-stream"
): Promise<{ key: string; url: string }> {
  const key = normalizeKey(relKey);
  const mode = getStorageMode();
  const payload = toBuffer(data);
  const startedAt = Date.now();

  if (mode === "local") {
    ensureDir(uploadsDir);
    const abs = localAbsolutePathForKey(key);
    ensureDir(path.dirname(abs));
    fs.writeFileSync(abs, payload);
    console.info("[STORAGE S3_PUT]", {
      key,
      mode,
      bytes: payload.length,
      ...getSanitizedRequestMeta({ durationMs: Date.now() - startedAt }),
    });
    return { key, url: localPublicUrlForKey(key) };
  }

  const s3 = getS3Client();
  await s3.send(
    new PutObjectCommand({
      Bucket: BUCKET,
      Key: key,
      Body: payload,
      ContentType: contentType,
    })
  );

  console.info("[STORAGE S3_PUT]", {
    key,
    mode,
    bytes: payload.length,
    ...getSanitizedRequestMeta({ durationMs: Date.now() - startedAt }),
  });

  const signStartedAt = Date.now();
  const url = await getSignedUrl(
    s3,
    new GetObjectCommand({ Bucket: BUCKET, Key: key }),
    { expiresIn: 3600 }
  );

  console.info("[STORAGE SIGN]", {
    key,
    mode,
    operation: "get",
    ...getSanitizedRequestMeta({ durationMs: Date.now() - signStartedAt }),
  });

  return { key, url };
}

/* ============================
   PRESIGNED PUT (direct upload)
   - Evita limites de payload do Netlify/Express/Netlify CLI
============================ */
export async function storageCreatePutUrl(
  relKey: string,
  contentType = "application/octet-stream",
  expiresInSeconds = 900,
  createOnly = false,
  contentLength?: number,
): Promise<{ key: string; putUrl: string }> {
  const key = normalizeKey(relKey);
  const mode = getStorageMode();

  if (mode === "local") {
    // No modo local, o upload é feito via filesystem em storagePut().
    throw new Error("Presigned PUT não suportado no modo local");
  }

  const hasContentLength =
    typeof contentLength === "number" &&
    Number.isSafeInteger(contentLength) &&
    contentLength > 0;

  const startedAt = Date.now();
  const s3 = getS3Client();
  const putUrl = await getSignedUrl(
    s3,
    new PutObjectCommand({
      Bucket: BUCKET,
      Key: key,
      ContentType: contentType,
      ...(hasContentLength ? { ContentLength: contentLength } : {}),
      ...(createOnly ? { IfNoneMatch: "*" } : {}),
    }),
    createOnly
      ? {
          expiresIn: expiresInSeconds,
          signableHeaders: new Set(
            hasContentLength
              ? ["if-none-match", "content-type", "content-length"]
              : ["if-none-match", "content-type"],
          ),
        }
      : { expiresIn: expiresInSeconds }
  );

  console.info("[STORAGE SIGN]", {
    key,
    mode,
    operation: "put",
    createOnly,
    ...getSanitizedRequestMeta({ durationMs: Date.now() - startedAt }),
  });

  return { key, putUrl };
}

/* ============================
   GET (local presigned URL signing only — no S3 network GET)
============================ */
export async function storageGet(
  relKey: string
): Promise<{ key: string; url: string }> {
  const key = normalizeKey(relKey);
  const mode = getStorageMode();

  if (mode === "local") {
    return { key, url: localPublicUrlForKey(key) };
  }

  const startedAt = Date.now();
  const s3 = getS3Client();
  const url = await getSignedUrl(
    s3,
    new GetObjectCommand({ Bucket: BUCKET, Key: key }),
    { expiresIn: 3600 }
  );

  console.info("[STORAGE SIGN]", {
    key,
    mode,
    operation: "get",
    ...getSanitizedRequestMeta({ durationMs: Date.now() - startedAt }),
  });

  return { key, url };
}

/* ============================
   HEAD (real S3 HeadObject metadata lookup)
============================ */
export async function storageHead(
  relKey: string
): Promise<{ key: string; size: number | null; contentType: string | null }> {
  const key = normalizeKey(relKey);
  if (getStorageMode() !== "s3") {
    throw new Error("Object metadata verification requires S3 storage");
  }

  const startedAt = Date.now();
  const s3 = getS3Client();
  const result = await s3.send(
    new HeadObjectCommand({ Bucket: BUCKET, Key: key })
  );
  const size = typeof result.ContentLength === "number" ? result.ContentLength : null;
  const contentType = typeof result.ContentType === "string" ? result.ContentType : null;

  console.info("[STORAGE S3_HEAD]", {
    key,
    mode: "s3",
    size,
    ...getSanitizedRequestMeta({ durationMs: Date.now() - startedAt }),
  });

  return { key, size, contentType };
}

/* ============================
   READ BYTES (internal server-side real GetObject reuse e.g. sticker -> message attachment)
============================ */
export async function storageReadBytes(relKey: string): Promise<Buffer> {
  const key = normalizeKey(relKey);
  const mode = getStorageMode();
  const startedAt = Date.now();

  if (mode === "local") {
    const abs = localAbsolutePathForKey(key);
    const buffer = await fs.promises.readFile(abs);
    console.info("[STORAGE S3_GET]", {
      key,
      mode,
      bytes: buffer.length,
      ...getSanitizedRequestMeta({ durationMs: Date.now() - startedAt }),
    });
    return buffer;
  }

  const s3 = getS3Client();
  const res = await s3.send(new GetObjectCommand({ Bucket: BUCKET, Key: key }));
  if (!res.Body) {
    throw new Error("Objeto vazio no armazenamento");
  }
  const body: any = res.Body;
  let buffer: Buffer;
  if (typeof body.transformToByteArray === "function") {
    buffer = Buffer.from(await body.transformToByteArray());
  } else {
    const chunks: Buffer[] = [];
    for await (const chunk of body as AsyncIterable<Uint8Array | Buffer | string>) {
      chunks.push(Buffer.isBuffer(chunk) ? chunk : Buffer.from(chunk));
    }
    buffer = Buffer.concat(chunks);
  }
  console.info("[STORAGE S3_GET]", {
    key,
    mode,
    bytes: buffer.length,
    ...getSanitizedRequestMeta({ durationMs: Date.now() - startedAt }),
  });
  return buffer;
}

/* ============================
   DELETE
============================ */
export async function storageDelete(relKey: string): Promise<void> {
  const key = normalizeKey(relKey);
  const mode = getStorageMode();
  const startedAt = Date.now();

  if (mode === "local") {
    const abs = localAbsolutePathForKey(key);
    if (fs.existsSync(abs)) fs.unlinkSync(abs);
    console.info("[STORAGE S3_DELETE]", {
      key,
      mode,
      ...getSanitizedRequestMeta({ durationMs: Date.now() - startedAt }),
    });
    return;
  }

  const s3 = getS3Client();
  await s3.send(
    new DeleteObjectCommand({
      Bucket: BUCKET,
      Key: key,
    })
  );

  console.info("[STORAGE S3_DELETE]", {
    key,
    mode,
    ...getSanitizedRequestMeta({ durationMs: Date.now() - startedAt }),
  });
}

export const LOCAL_UPLOADS_DIR = uploadsDir;
export const STORAGE_PUBLIC_DIR = publicDir;
