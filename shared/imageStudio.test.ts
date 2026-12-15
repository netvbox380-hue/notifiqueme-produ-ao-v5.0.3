import { describe, expect, it } from "vitest";
import {
  applyColorMatrixToRgba,
  composeStudioColorMatrix,
  computeCropBoundsForAspect,
  computeOutputDimensions,
  DEFAULT_STUDIO_ADJUSTMENTS,
  inspectStickerBinary,
  STUDIO_FILTERS,
} from "./imageStudio";

function buildPngHeader(width: number, height: number, colorType = 6): Uint8Array {
  const buf = new Uint8Array(32);
  // PNG signature
  buf.set([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a], 0);
  // IHDR length (13) + "IHDR"
  buf.set([0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52], 8);
  buf[16] = (width >>> 24) & 0xff;
  buf[17] = (width >>> 16) & 0xff;
  buf[18] = (width >>> 8) & 0xff;
  buf[19] = width & 0xff;
  buf[20] = (height >>> 24) & 0xff;
  buf[21] = (height >>> 16) & 0xff;
  buf[22] = (height >>> 8) & 0xff;
  buf[23] = height & 0xff;
  buf[24] = 8; // bit depth
  buf[25] = colorType; // 6 = RGBA, 2 = RGB
  return buf;
}

function buildWebpVp8lHeader(width: number, height: number, hasAlpha: boolean): Uint8Array {
  const buf = new Uint8Array(32);
  buf.set([0x52, 0x49, 0x46, 0x46], 0); // RIFF
  buf.set([0x57, 0x45, 0x42, 0x50], 8); // WEBP
  buf.set([0x56, 0x50, 0x38, 0x4c], 12); // VP8L
  buf[20] = 0x2f; // VP8L signature byte
  const bits = ((width - 1) & 0x3fff) | (((height - 1) & 0x3fff) << 14) | ((hasAlpha ? 1 : 0) << 28);
  buf[21] = bits & 0xff;
  buf[22] = (bits >>> 8) & 0xff;
  buf[23] = (bits >>> 16) & 0xff;
  buf[24] = (bits >>> 24) & 0xff;
  return buf;
}

describe("shared/imageStudio parity contract", () => {
  it("defines 9 distinct filter presets with valid 4x5 RGBA matrices", () => {
    expect(STUDIO_FILTERS).toHaveLength(9);
    const ids = new Set(STUDIO_FILTERS.map((f) => f.id));
    expect(ids.size).toBe(9);
    for (const f of STUDIO_FILTERS) {
      expect(f.matrix).toHaveLength(20);
    }
  });

  it("composes color matrix deterministically and preserves transparent pixels", () => {
    const bwMatrix = composeStudioColorMatrix("bw", DEFAULT_STUDIO_ADJUSTMENTS);
    const pixels = new Uint8ClampedArray([
      200, 100, 50, 255,
      10, 20, 30, 0, // fully transparent pixel must remain untouched
    ]);
    applyColorMatrixToRgba(pixels, bwMatrix);
    expect(pixels[0]).toBe(pixels[1]);
    expect(pixels[1]).toBe(pixels[2]);
    expect(pixels[3]).toBe(255);
    expect(pixels[4]).toBe(10);
    expect(pixels[7]).toBe(0);
  });

  it("applies brightness, contrast, saturation, warmth and opacity adjustments", () => {
    const brightened = composeStudioColorMatrix("original", {
      ...DEFAULT_STUDIO_ADJUSTMENTS,
      brightness: 50,
      opacity: 50,
    });
    const pixels = new Uint8ClampedArray([100, 100, 100, 200]);
    applyColorMatrixToRgba(pixels, brightened);
    expect(pixels[0]).toBeGreaterThan(150);
    expect(pixels[3]).toBe(100);
  });

  it("computes aspect ratio crop rectangles accurately", () => {
    const squareFromWide = computeCropBoundsForAspect(1600, 800, "1:1");
    expect(squareFromWide.width).toBeCloseTo(0.5, 4);
    expect(squareFromWide.height).toBeCloseTo(1, 4);
    expect(squareFromWide.x).toBeCloseTo(0.25, 4);

    const wideFromTall = computeCropBoundsForAspect(600, 1200, "16:9");
    expect(wideFromTall.width).toBeCloseTo(1, 4);
    expect(wideFromTall.height).toBeLessThan(0.5);
  });

  it("computes output dimensions for resize presets and sticker 512x512 mode", () => {
    expect(computeOutputDimensions(2400, 1200, "1080")).toEqual({ width: 1080, height: 540 });
    expect(computeOutputDimensions(800, 600, "512")).toEqual({ width: 512, height: 512 });
    expect(computeOutputDimensions(800, 600, "custom", 640, 480)).toEqual({ width: 640, height: 480 });
    expect(computeOutputDimensions(400, 300, "1920")).toEqual({ width: 400, height: 300 });
  });

  it("validates PNG and WebP headers, dimensions, alpha flags and rejects spoofed binaries", () => {
    const pngAlpha = buildPngHeader(512, 512, 6);
    expect(inspectStickerBinary(pngAlpha, "image/png")).toEqual({
      mimeType: "image/png",
      width: 512,
      height: 512,
      hasAlpha: true,
    });
    expect(inspectStickerBinary(pngAlpha, "image/webp")).toBeNull();

    const webpAlpha = buildWebpVp8lHeader(256, 256, true);
    expect(inspectStickerBinary(webpAlpha, "image/webp")).toEqual({
      mimeType: "image/webp",
      width: 256,
      height: 256,
      hasAlpha: true,
    });

    const fake = new TextEncoder().encode("<html>not an image at all, spoofed mime</html>");
    expect(inspectStickerBinary(fake, "image/png")).toBeNull();
  });
});
