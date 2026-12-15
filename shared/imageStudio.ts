/**
 * Shared contract for the Notifique-me Visual Studio (Image Editor, Sticker Maker & Composition).
 * Consumed by Backend, PWA (Canvas 2D), and mirrored identically on Android Native (Kotlin/Compose).
 */

export const STUDIO_FILTER_IDS = [
  "original",
  "vivid",
  "bw",
  "sepia",
  "warm",
  "cool",
  "vintage",
  "dramatic",
  "soft",
] as const;

export type StudioFilterId = (typeof STUDIO_FILTER_IDS)[number];

export interface StudioFilterPreset {
  id: StudioFilterId;
  label: string;
  /** 4x5 RGBA color matrix matching Android ColorMatrix and Canvas pixel pipeline. */
  matrix: readonly [
    number, number, number, number, number,
    number, number, number, number, number,
    number, number, number, number, number,
    number, number, number, number, number,
  ];
}

export const STUDIO_FILTERS: readonly StudioFilterPreset[] = [
  {
    id: "original",
    label: "Original",
    matrix: [
      1, 0, 0, 0, 0,
      0, 1, 0, 0, 0,
      0, 0, 1, 0, 0,
      0, 0, 0, 1, 0,
    ],
  },
  {
    id: "vivid",
    label: "Vívido",
    matrix: [
      1.26, -0.09, -0.09, 0, 4,
      -0.09, 1.26, -0.09, 0, 4,
      -0.09, -0.09, 1.26, 0, 4,
      0, 0, 0, 1, 0,
    ],
  },
  {
    id: "bw",
    label: "P&B",
    matrix: [
      0.299, 0.587, 0.114, 0, 0,
      0.299, 0.587, 0.114, 0, 0,
      0.299, 0.587, 0.114, 0, 0,
      0, 0, 0, 1, 0,
    ],
  },
  {
    id: "sepia",
    label: "Sépia",
    matrix: [
      0.393, 0.769, 0.189, 0, 0,
      0.349, 0.686, 0.168, 0, 0,
      0.272, 0.534, 0.131, 0, 0,
      0, 0, 0, 1, 0,
    ],
  },
  {
    id: "warm",
    label: "Quente",
    matrix: [
      1.12, 0, 0, 0, 10,
      0, 1.03, 0, 0, 4,
      0, 0, 0.88, 0, -6,
      0, 0, 0, 1, 0,
    ],
  },
  {
    id: "cool",
    label: "Frio",
    matrix: [
      0.88, 0, 0, 0, -6,
      0, 1.02, 0, 0, 2,
      0, 0, 1.16, 0, 12,
      0, 0, 0, 1, 0,
    ],
  },
  {
    id: "vintage",
    label: "Vintage",
    matrix: [
      0.92, 0.18, 0.06, 0, 14,
      0.08, 0.88, 0.08, 0, 10,
      0.04, 0.12, 0.72, 0, 16,
      0, 0, 0, 1, 0,
    ],
  },
  {
    id: "dramatic",
    label: "Dramático",
    matrix: [
      1.35, -0.1, -0.1, 0, -18,
      -0.1, 1.35, -0.1, 0, -18,
      -0.1, -0.1, 1.35, 0, -18,
      0, 0, 0, 1, 0,
    ],
  },
  {
    id: "soft",
    label: "Suave",
    matrix: [
      0.92, 0.04, 0.04, 0, 18,
      0.04, 0.92, 0.04, 0, 18,
      0.04, 0.04, 0.92, 0, 20,
      0, 0, 0, 1, 0,
    ],
  },
] as const;

export const STUDIO_ASPECT_RATIOS = [
  { id: "free", label: "Livre", ratio: null },
  { id: "1:1", label: "1:1", ratio: 1 },
  { id: "4:3", label: "4:3", ratio: 4 / 3 },
  { id: "16:9", label: "16:9", ratio: 16 / 9 },
  { id: "9:16", label: "9:16", ratio: 9 / 16 },
  { id: "4:5", label: "4:5", ratio: 4 / 5 },
] as const;

export type StudioAspectRatioId = (typeof STUDIO_ASPECT_RATIOS)[number]["id"];

export const STUDIO_CUTOUT_SHAPES = [
  { id: "none", label: "Livre" },
  { id: "circle", label: "Círculo" },
  { id: "rounded", label: "Arredondado" },
  { id: "heart", label: "Coração" },
  { id: "star", label: "Estrela" },
  { id: "badge", label: "Selo" },
] as const;

export type StudioCutoutShape = (typeof STUDIO_CUTOUT_SHAPES)[number]["id"];

export const STUDIO_RESIZE_PRESETS = [
  { id: "original", label: "Original", maxSide: null },
  { id: "1920", label: "Full HD (1920px)", maxSide: 1920 },
  { id: "1080", label: "HD (1080px)", maxSide: 1080 },
  { id: "720", label: "Compacta (720px)", maxSide: 720 },
  { id: "512", label: "Figurinha (512×512)", maxSide: 512 },
  { id: "custom", label: "Personalizado", maxSide: null },
] as const;

export type StudioResizePresetId = (typeof STUDIO_RESIZE_PRESETS)[number]["id"];

export const STUDIO_EXPORT_FORMATS = ["image/png", "image/webp", "image/jpeg"] as const;
export type StudioExportMimeType = (typeof STUDIO_EXPORT_FORMATS)[number];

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

export const STUDIO_LIMITS = {
  maxHistorySteps: 30,
  maxLayers: 24,
  maxStrokes: 200,
  maxCanvasDimension: 2048,
  minCanvasDimension: 64,
} as const;

export interface StudioAdjustments {
  brightness: number; // -100..100
  contrast: number;   // -100..100
  saturation: number; // -100..100
  warmth: number;     // -100..100
  sharpness: number;  // 0..100
  blur: number;       // 0..100
  opacity: number;    // 10..100
}

export const DEFAULT_STUDIO_ADJUSTMENTS: StudioAdjustments = {
  brightness: 0,
  contrast: 0,
  saturation: 0,
  warmth: 0,
  sharpness: 0,
  blur: 0,
  opacity: 100,
};

export interface StudioCropRect {
  x: number;      // 0..1
  y: number;      // 0..1
  width: number;  // 0.05..1
  height: number; // 0.05..1
}

export const FULL_CROP_RECT: StudioCropRect = { x: 0, y: 0, width: 1, height: 1 };

export const STUDIO_BUILTIN_BADGES = [
  { id: "promo", emoji: "🔥", label: "Promo" },
  { id: "ok", emoji: "✅", label: "Confirmado" },
  { id: "star", emoji: "⭐", label: "Destaque" },
  { id: "gift", emoji: "🎁", label: "Brinde" },
  { id: "alert", emoji: "⚡", label: "Urgente" },
  { id: "heart", emoji: "❤️", label: "Favorito" },
  { id: "bell", emoji: "🔔", label: "Aviso" },
  { id: "crown", emoji: "👑", label: "VIP" },
] as const;

export const STUDIO_COLOR_SWATCHES = [
  "#FFFFFF",
  "#000000",
  "#EF4444",
  "#F97316",
  "#FACC15",
  "#22C55E",
  "#06B6D4",
  "#3B82F6",
  "#A855F7",
  "#EC4899",
] as const;

export function multiplyColorMatrices(a: readonly number[], b: readonly number[]): number[] {
  const out = new Array<number>(20).fill(0);
  for (let row = 0; row < 4; row++) {
    const r = row * 5;
    for (let col = 0; col < 4; col++) {
      out[r + col] =
        a[r] * b[col] +
        a[r + 1] * b[5 + col] +
        a[r + 2] * b[10 + col] +
        a[r + 3] * b[15 + col];
    }
    out[r + 4] =
      a[r] * b[4] +
      a[r + 1] * b[9] +
      a[r + 2] * b[14] +
      a[r + 3] * b[19] +
      a[r + 4];
  }
  return out;
}

/**
 * Composes filter + brightness + contrast + saturation + warmth + opacity into one 4x5 RGBA color matrix.
 * Identical math is implemented in Android `NativeImageStudioEngine.composeColorMatrix`.
 */
export function composeStudioColorMatrix(
  filterId: StudioFilterId,
  adj: StudioAdjustments
): number[] {
  const preset = STUDIO_FILTERS.find((f) => f.id === filterId) ?? STUDIO_FILTERS[0];
  let m: number[] = [...preset.matrix];

  // Brightness (-100..100 -> -128..128 offset)
  if (adj.brightness !== 0) {
    const shift = (adj.brightness / 100) * 128;
    m = multiplyColorMatrices(
      [
        1, 0, 0, 0, shift,
        0, 1, 0, 0, shift,
        0, 0, 1, 0, shift,
        0, 0, 0, 1, 0,
      ],
      m
    );
  }

  // Contrast (-100..100 -> scale 0.25..2.0)
  if (adj.contrast !== 0) {
    const scale = adj.contrast >= 0 ? 1 + adj.contrast / 100 : 1 + (adj.contrast / 100) * 0.75;
    const translate = 128 * (1 - scale);
    m = multiplyColorMatrices(
      [
        scale, 0, 0, 0, translate,
        0, scale, 0, 0, translate,
        0, 0, scale, 0, translate,
        0, 0, 0, 1, 0,
      ],
      m
    );
  }

  // Saturation (-100..100 -> 0..2)
  if (adj.saturation !== 0) {
    const s = Math.max(0, 1 + adj.saturation / 100);
    const inv = 1 - s;
    const r = 0.299 * inv;
    const g = 0.587 * inv;
    const b = 0.114 * inv;
    m = multiplyColorMatrices(
      [
        r + s, g, b, 0, 0,
        r, g + s, b, 0, 0,
        r, g, b + s, 0, 0,
        0, 0, 0, 1, 0,
      ],
      m
    );
  }

  // Warmth (-100..100 -> red/blue temperature shift)
  if (adj.warmth !== 0) {
    const w = adj.warmth / 100;
    const rScale = 1 + w * 0.16;
    const bScale = 1 - w * 0.16;
    const rShift = w * 14;
    const bShift = -w * 14;
    m = multiplyColorMatrices(
      [
        rScale, 0, 0, 0, rShift,
        0, 1, 0, 0, w * 4,
        0, 0, bScale, 0, bShift,
        0, 0, 0, 1, 0,
      ],
      m
    );
  }

  // Opacity (10..100)
  const alpha = Math.max(0.1, Math.min(1, adj.opacity / 100));
  if (alpha < 1) {
    m = multiplyColorMatrices(
      [
        1, 0, 0, 0, 0,
        0, 1, 0, 0, 0,
        0, 0, 1, 0, 0,
        0, 0, 0, alpha, 0,
      ],
      m
    );
  }

  return m;
}

export function clampByte(v: number): number {
  return v <= 0 ? 0 : v >= 255 ? 255 : Math.round(v);
}

export function applyColorMatrixToRgba(data: Uint8ClampedArray, matrix: readonly number[]): void {
  const [
    m0, m1, m2, m3, m4,
    m5, m6, m7, m8, m9,
    m10, m11, m12, m13, m14,
    m15, m16, m17, m18, m19,
  ] = matrix;
  for (let i = 0; i < data.length; i += 4) {
    const r = data[i];
    const g = data[i + 1];
    const b = data[i + 2];
    const a = data[i + 3];
    if (a === 0) continue;
    data[i] = clampByte(m0 * r + m1 * g + m2 * b + m3 * a + m4);
    data[i + 1] = clampByte(m5 * r + m6 * g + m7 * b + m8 * a + m9);
    data[i + 2] = clampByte(m10 * r + m11 * g + m12 * b + m13 * a + m14);
    data[i + 3] = clampByte(m15 * r + m16 * g + m17 * b + m18 * a + m19);
  }
}

export function computeCropBoundsForAspect(
  imageWidth: number,
  imageHeight: number,
  aspectId: StudioAspectRatioId
): StudioCropRect {
  const preset = STUDIO_ASPECT_RATIOS.find((item) => item.id === aspectId);
  if (!preset || preset.ratio == null || imageWidth <= 0 || imageHeight <= 0) {
    return { ...FULL_CROP_RECT };
  }
  const currentRatio = imageWidth / imageHeight;
  const targetRatio = preset.ratio;
  if (Math.abs(currentRatio - targetRatio) < 0.001) {
    return { ...FULL_CROP_RECT };
  }
  if (currentRatio > targetRatio) {
    const newWidth = targetRatio / currentRatio;
    return { x: (1 - newWidth) / 2, y: 0, width: newWidth, height: 1 };
  }
  const newHeight = currentRatio / targetRatio;
  return { x: 0, y: (1 - newHeight) / 2, width: 1, height: newHeight };
}

export function computeOutputDimensions(
  croppedWidth: number,
  croppedHeight: number,
  presetId: StudioResizePresetId,
  customWidth?: number | null,
  customHeight?: number | null
): { width: number; height: number } {
  const safeW = Math.max(STUDIO_LIMITS.minCanvasDimension, Math.round(croppedWidth || 512));
  const safeH = Math.max(STUDIO_LIMITS.minCanvasDimension, Math.round(croppedHeight || 512));

  if (presetId === "512") {
    return { width: 512, height: 512 };
  }

  if (presetId === "custom") {
    const w = Math.max(
      STUDIO_LIMITS.minCanvasDimension,
      Math.min(STUDIO_LIMITS.maxCanvasDimension, Math.round(customWidth || safeW))
    );
    const h = Math.max(
      STUDIO_LIMITS.minCanvasDimension,
      Math.min(STUDIO_LIMITS.maxCanvasDimension, Math.round(customHeight || safeH))
    );
    return { width: w, height: h };
  }

  const preset = STUDIO_RESIZE_PRESETS.find((item) => item.id === presetId);
  const maxSide = preset?.maxSide ?? STUDIO_LIMITS.maxCanvasDimension;
  const longest = Math.max(safeW, safeH);
  if (longest <= maxSide) {
    return { width: safeW, height: safeH };
  }
  const scale = maxSide / longest;
  return {
    width: Math.max(STUDIO_LIMITS.minCanvasDimension, Math.round(safeW * scale)),
    height: Math.max(STUDIO_LIMITS.minCanvasDimension, Math.round(safeH * scale)),
  };
}

export interface ParsedImageBinaryMeta {
  mimeType: StickerMimeType;
  width: number;
  height: number;
  hasAlpha: boolean;
}

/**
 * Validates real PNG or WebP binary headers and extracts pixel dimensions + alpha channel info.
 * Rejects spoofed MIME types or malformed buffers on the server.
 */
export function inspectStickerBinary(buffer: Uint8Array, declaredMime: string): ParsedImageBinaryMeta | null {
  if (buffer.length < 24) return null;

  // PNG: 89 50 4E 47 0D 0A 1A 0A + IHDR chunk (width @ 16..19, height @ 20..23, colorType @ 25)
  const isPng =
    buffer[0] === 0x89 &&
    buffer[1] === 0x50 &&
    buffer[2] === 0x4e &&
    buffer[3] === 0x47 &&
    buffer[4] === 0x0d &&
    buffer[5] === 0x0a &&
    buffer[6] === 0x1a &&
    buffer[7] === 0x0a;

  if (isPng) {
    if (declaredMime !== "image/png" || buffer.length < 26) return null;
    const width = ((buffer[16] << 24) | (buffer[17] << 16) | (buffer[18] << 8) | buffer[19]) >>> 0;
    const height = ((buffer[20] << 24) | (buffer[21] << 16) | (buffer[22] << 8) | buffer[23]) >>> 0;
    const colorType = buffer[25];
    const hasAlpha = colorType === 4 || colorType === 6;
    if (!width || !height) return null;
    return { mimeType: "image/png", width, height, hasAlpha };
  }

  // WebP: "RIFF" (0..3) + size (4..7) + "WEBP" (8..11) + chunk ("VP8 ", "VP8L", "VP8X")
  const isWebp =
    buffer[0] === 0x52 &&
    buffer[1] === 0x49 &&
    buffer[2] === 0x46 &&
    buffer[3] === 0x46 &&
    buffer[8] === 0x57 &&
    buffer[9] === 0x45 &&
    buffer[10] === 0x42 &&
    buffer[11] === 0x50;

  if (isWebp) {
    if (declaredMime !== "image/webp" || buffer.length < 30) return null;
    const tag = String.fromCharCode(buffer[12], buffer[13], buffer[14], buffer[15]);
    if (tag === "VP8X") {
      const flags = buffer[20];
      const hasAlpha = Boolean(flags & 0x10);
      const width = 1 + (buffer[24] | (buffer[25] << 8) | (buffer[26] << 16));
      const height = 1 + (buffer[27] | (buffer[28] << 8) | (buffer[29] << 16));
      return { mimeType: "image/webp", width, height, hasAlpha };
    }
    if (tag === "VP8L" && buffer[20] === 0x2f) {
      const bits = buffer[21] | (buffer[22] << 8) | (buffer[23] << 16) | (buffer[24] << 24);
      const width = (bits & 0x3fff) + 1;
      const height = ((bits >>> 14) & 0x3fff) + 1;
      const hasAlpha = Boolean((bits >>> 28) & 1);
      return { mimeType: "image/webp", width, height, hasAlpha };
    }
    if (tag === "VP8 " && buffer[23] === 0x9d && buffer[24] === 0x01 && buffer[25] === 0x2a) {
      const width = (buffer[26] | (buffer[27] << 8)) & 0x3fff;
      const height = (buffer[28] | (buffer[29] << 8)) & 0x3fff;
      return { mimeType: "image/webp", width, height, hasAlpha: false };
    }
    return null;
  }

  return null;
}
