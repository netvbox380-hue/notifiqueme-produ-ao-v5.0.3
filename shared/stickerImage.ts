export const STICKER_ALLOWED_MIME_TYPES = ["image/png", "image/webp"] as const;
export type StickerMimeType = (typeof STICKER_ALLOWED_MIME_TYPES)[number];

export const STICKER_LIMITS = {
  maxBytes: 2 * 1024 * 1024,
  minDimension: 16,
  maxDimension: 1024,
  recommendedDimension: 512,
  maxPerUser: 200,
  maxNameLength: 120,
  maxCategoryLength: 60,
} as const;

export interface ParsedImageBinaryMeta {
  mimeType: StickerMimeType;
  width: number;
  height: number;
  hasAlpha: boolean;
}

/** Valida assinaturas binárias de PNG/WebP e extrai dimensões reais para validação no servidor. */
export function inspectStickerBinary(buffer: Uint8Array, declaredMime: string): ParsedImageBinaryMeta | null {
  if (buffer.length < 24) return null;
  const isPng = buffer[0] === 0x89 && buffer[1] === 0x50 && buffer[2] === 0x4e && buffer[3] === 0x47 &&
    buffer[4] === 0x0d && buffer[5] === 0x0a && buffer[6] === 0x1a && buffer[7] === 0x0a;
  if (isPng) {
    if (declaredMime !== "image/png" || buffer.length < 26) return null;
    const width = ((buffer[16] << 24) | (buffer[17] << 16) | (buffer[18] << 8) | buffer[19]) >>> 0;
    const height = ((buffer[20] << 24) | (buffer[21] << 16) | (buffer[22] << 8) | buffer[23]) >>> 0;
    const colorType = buffer[25];
    if (!width || !height) return null;
    return { mimeType: "image/png", width, height, hasAlpha: colorType === 4 || colorType === 6 };
  }
  const isWebp = buffer[0] === 0x52 && buffer[1] === 0x49 && buffer[2] === 0x46 && buffer[3] === 0x46 &&
    buffer[8] === 0x57 && buffer[9] === 0x45 && buffer[10] === 0x42 && buffer[11] === 0x50;
  if (!isWebp || declaredMime !== "image/webp" || buffer.length < 30) return null;
  const tag = String.fromCharCode(buffer[12], buffer[13], buffer[14], buffer[15]);
  if (tag === "VP8X") {
    return {
      mimeType: "image/webp", width: 1 + (buffer[24] | (buffer[25] << 8) | (buffer[26] << 16)),
      height: 1 + (buffer[27] | (buffer[28] << 8) | (buffer[29] << 16)), hasAlpha: Boolean(buffer[20] & 0x10),
    };
  }
  if (tag === "VP8L" && buffer[20] === 0x2f) {
    const bits = buffer[21] | (buffer[22] << 8) | (buffer[23] << 16) | (buffer[24] << 24);
    return { mimeType: "image/webp", width: (bits & 0x3fff) + 1, height: ((bits >>> 14) & 0x3fff) + 1, hasAlpha: Boolean((bits >>> 28) & 1) };
  }
  if (tag === "VP8 " && buffer[23] === 0x9d && buffer[24] === 0x01 && buffer[25] === 0x2a) {
    return { mimeType: "image/webp", width: (buffer[26] | (buffer[27] << 8)) & 0x3fff, height: (buffer[28] | (buffer[29] << 8)) & 0x3fff, hasAlpha: false };
  }
  return null;
}

/** Identifies private personal sticker storage keys (`uploads/<tenantId>/<userId>/stickers/...`). */
export function isPersonalStickerFileKey(fileKey?: string | null): boolean {
  return Boolean(fileKey && /^uploads\/\d+\/\d+\/stickers\//.test(String(fileKey)));
}
