import { sql, type SQL } from "drizzle-orm";

/**
 * Builds an explicitly typed JSONB parameter.
 *
 * The postgres.js driver can receive an already-stringified JSON value from
 * Drizzle and store it as a JSON *string* instead of an array/object when the
 * same statement carries more than one JSON parameter. Casting through text
 * makes PostgreSQL parse the value deterministically.
 */
export function jsonbParam(value: unknown): SQL {
  return sql`${JSON.stringify(value ?? null)}::text::jsonb`;
}

/** Normalizes legacy rows that were stored as JSON strings (for example "[1,2]"). */
export function jsonbArrayExpr(column: SQL | unknown): SQL {
  const value = sql`COALESCE(${column}, '[]'::jsonb)`;
  return sql`(
    CASE
      WHEN jsonb_typeof(${value}) = 'array' THEN ${value}
      WHEN jsonb_typeof(${value}) = 'string'
        AND (${value} #>> '{}') ~ '^\[[0-9,[:space:]]*\]$'
      THEN (${value} #>> '{}')::jsonb
      ELSE '[]'::jsonb
    END
  )`;
}
