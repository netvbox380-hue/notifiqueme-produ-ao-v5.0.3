import { TRPCError } from "@trpc/server";
import { sql } from "drizzle-orm";
import { getDb } from "../db";

function getIp(req: any) {
  const forwarded = req?.headers?.["x-forwarded-for"];
  if (typeof forwarded === "string" && forwarded.trim()) return forwarded.split(",")[0].trim();
  return String(req?.ip || req?.socket?.remoteAddress || req?.connection?.remoteAddress || "unknown");
}

function buildKey(params: { req: any; key: string; scope?: string | number | null }) {
  const scope = String(params.scope ?? "").trim();
  const ip = getIp(params.req);
  return scope ? `${params.key}:${ip}:${scope}` : `${params.key}:${ip}`;
}

export async function assertRateLimit(params: {
  req: any;
  key: string;
  limit: number;
  windowMs: number;
  scope?: string | number | null;
}) {
  if (!Number.isSafeInteger(params.limit) || params.limit < 1 ||
      !Number.isSafeInteger(params.windowMs) || params.windowMs < 1) {
    throw new Error("Invalid rate limit policy");
  }

  const key = buildKey(params);
  try {
    const db = await getDb();
    if (!db) throw new Error("Database unavailable");

    const result: any = await db.execute(sql`
      INSERT INTO "rate_limits" ("key", "count", "resetAt", "updatedAt")
      VALUES (
        ${key},
        1,
        (statement_timestamp() AT TIME ZONE 'UTC') + (${params.windowMs} * INTERVAL '1 millisecond'),
        statement_timestamp() AT TIME ZONE 'UTC'
      )
      ON CONFLICT ("key") DO UPDATE SET
        "count" = CASE
          WHEN "rate_limits"."resetAt" <= (statement_timestamp() AT TIME ZONE 'UTC') THEN 1
          ELSE LEAST("rate_limits"."count"::bigint + 1, 2147483647)::integer
        END,
        "resetAt" = CASE
          WHEN "rate_limits"."resetAt" <= (statement_timestamp() AT TIME ZONE 'UTC') THEN EXCLUDED."resetAt"
          ELSE "rate_limits"."resetAt"
        END,
        "updatedAt" = statement_timestamp() AT TIME ZONE 'UTC'
      RETURNING "count",
        GREATEST(1, CEIL(EXTRACT(EPOCH FROM ("resetAt" - (statement_timestamp() AT TIME ZONE 'UTC')))))::integer AS "retryAfter"
    `);

    const rows = result?.rows ?? result;
    const row = rows?.[0];
    if (!row || !Number.isFinite(Number(row.count))) throw new Error("Rate limit database response invalid");

    if (Number(row.count) > params.limit) {
      const seconds = Math.max(1, Number(row.retryAfter) || 1);
      throw new TRPCError({
        code: "TOO_MANY_REQUESTS",
        message: `Muitas requisições. Tente novamente em ${seconds}s.`,
      });
    }
  } catch (error) {
    if (error instanceof TRPCError) throw error;
    throw new TRPCError({
      code: "INTERNAL_SERVER_ERROR",
      message: "Controle de segurança temporariamente indisponível",
      cause: new Error("AUTH_UNAVAILABLE"),
    });
  }
}
