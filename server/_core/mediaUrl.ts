import { z } from "zod";

const MAX_MEDIA_URL_LENGTH = 500;
const INVALID_MEDIA_MESSAGE =
  "URL de mídia inválida. Use um anexo enviado ou endereço http:// / https:// válido.";

/**
 * Validates optional media/image references used by notifications and schedules.
 * - `undefined`, `null`, or blank string -> `undefined` (no image attached).
 * - Literal `"null"` / `"undefined"` -> rejected explicitly.
 * - Stored keys (`uploads/...`) -> rejected if traversal/control characters exist.
 * - External URLs -> must be valid `http://` or `https://` with non-empty hostname.
 */
export function isValidMediaReference(raw: string): boolean {
  if (!raw || raw.length > MAX_MEDIA_URL_LENGTH) return false;
  const lower = raw.toLowerCase();
  if (lower === "null" || lower === "undefined") return false;
  if (raw.startsWith("uploads/")) {
    return (
      raw.length > "uploads/".length &&
      !raw.includes("..") &&
      !raw.includes("\\") &&
      !raw.includes("\0") &&
      !/\s/.test(raw)
    );
  }
  try {
    const parsed = new URL(raw);
    return (
      (parsed.protocol === "http:" || parsed.protocol === "https:") &&
      Boolean(parsed.hostname)
    );
  } catch {
    return false;
  }
}

export const optionalMediaUrlSchema = z.preprocess(
  (value) => {
    if (value === undefined || value === null) return undefined;
    if (typeof value === "string") {
      const trimmed = value.trim();
      return trimmed.length === 0 ? undefined : trimmed;
    }
    return value;
  },
  z
    .string()
    .max(MAX_MEDIA_URL_LENGTH, "URL de mídia excede o limite permitido.")
    .refine(isValidMediaReference, { message: INVALID_MEDIA_MESSAGE })
    .optional(),
);

export const optionalEmailSchema = z.preprocess(
  (value) => {
    if (value === undefined || value === null) return undefined;
    if (typeof value === "string") {
      const trimmed = value.trim();
      return trimmed.length === 0 ? undefined : trimmed;
    }
    return value;
  },
  z.string().email("E-mail inválido").optional(),
);

export const optionalTrimmedStringSchema = (max?: number) =>
  z.preprocess(
    (value) => {
      if (value === undefined || value === null) return undefined;
      if (typeof value === "string") {
        const trimmed = value.trim();
        return trimmed.length === 0 ? undefined : trimmed;
      }
      return value;
    },
    max ? z.string().max(max).optional() : z.string().optional(),
  );
