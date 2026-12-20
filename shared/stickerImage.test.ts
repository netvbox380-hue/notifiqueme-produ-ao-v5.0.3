import { describe, expect, it } from "vitest";
import { inspectStickerBinary } from "./stickerImage";

function buildPngHeader(width: number, height: number, colorType = 6): Uint8Array {
  const buf = new Uint8Array(32);
  buf.set([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a], 0);
  buf.set([0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52], 8);
  buf[16] = (width >>> 24) & 0xff; buf[17] = (width >>> 16) & 0xff;
  buf[18] = (width >>> 8) & 0xff; buf[19] = width & 0xff;
  buf[20] = (height >>> 24) & 0xff; buf[21] = (height >>> 16) & 0xff;
  buf[22] = (height >>> 8) & 0xff; buf[23] = height & 0xff;
  buf[24] = 8; buf[25] = colorType;
  return buf;
}

function buildWebpVp8lHeader(width: number, height: number, hasAlpha: boolean): Uint8Array {
  const buf = new Uint8Array(32);
  buf.set([0x52, 0x49, 0x46, 0x46], 0); buf.set([0x57, 0x45, 0x42, 0x50], 8);
  buf.set([0x56, 0x50, 0x38, 0x4c], 12); buf[20] = 0x2f;
  const bits = ((width - 1) & 0x3fff) | (((height - 1) & 0x3fff) << 14) | ((hasAlpha ? 1 : 0) << 28);
  buf[21] = bits & 0xff; buf[22] = (bits >>> 8) & 0xff; buf[23] = (bits >>> 16) & 0xff; buf[24] = (bits >>> 24) & 0xff;
  return buf;
}

describe("shared/stickerImage", () => {
  it("validates real PNG and WebP headers and rejects spoofed binaries", () => {
    const png = buildPngHeader(512, 512, 6);
    expect(inspectStickerBinary(png, "image/png")).toEqual({ mimeType: "image/png", width: 512, height: 512, hasAlpha: true });
    expect(inspectStickerBinary(png, "image/webp")).toBeNull();
    const webp = buildWebpVp8lHeader(256, 256, true);
    expect(inspectStickerBinary(webp, "image/webp")).toEqual({ mimeType: "image/webp", width: 256, height: 256, hasAlpha: true });
    expect(inspectStickerBinary(new TextEncoder().encode("<html>not an image</html>"), "image/png")).toBeNull();
  });
});
