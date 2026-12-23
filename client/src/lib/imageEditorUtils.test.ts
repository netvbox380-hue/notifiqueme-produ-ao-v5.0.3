import { describe, expect, it } from "vitest";
import {
  addWhiteContourRGBA,
  computeCropRectForRatio,
  removeBackgroundRGBA,
  rotateArrowPoints,
  validateImageFiles,
  type WebShapeLayer,
} from "./imageEditorUtils";

function makeFakeFile(name: string, type: string, sizeBytes: number): File {
  const bytes = new Uint8Array(Math.max(0, sizeBytes));
  return new File([bytes], name, { type });
}

describe("imageEditorUtils", () => {
  it("validates multiple image files respecting remaining slots, type, and size", () => {
    const valid1 = makeFakeFile("a.png", "image/png", 1024);
    const valid2 = makeFakeFile("b.jpg", "image/jpeg", 2048);
    const notImage = makeFakeFile("doc.pdf", "application/pdf", 1024);
    const empty = makeFakeFile("empty.png", "image/png", 0);
    const valid3 = makeFakeFile("c.webp", "image/webp", 1024);

    const result = validateImageFiles([valid1, notImage, empty, valid2, valid3], 18, 20, 20 * 1024 * 1024);
    expect(result.accepted.map((f) => f.name)).toEqual(["a.png", "b.jpg"]);
    expect(result.errors.length).toBe(3);
  });

  it("computes centered aspect-ratio crop rectangles within [0, 1]", () => {
    const square = computeCropRectForRatio(1600, 900, "1:1");
    const realAspect = ((square.right - square.left) * 1600) / ((square.bottom - square.top) * 900);
    expect(realAspect).toBeCloseTo(1, 2);
    expect(square.left).toBeGreaterThanOrEqual(0);
    expect(square.right).toBeLessThanOrEqual(1);
    expect(square.top).toBeGreaterThanOrEqual(0);
    expect(square.bottom).toBeLessThanOrEqual(1);

    const story = computeCropRectForRatio(1200, 1200, "9:16");
    const storyAspect = ((story.right - story.left) * 1200) / ((story.bottom - story.top) * 1200);
    expect(storyAspect).toBeCloseTo(9 / 16, 2);
  });

  it("removes connected border background while keeping opaque center subject", () => {
    const w = 12;
    const h = 12;
    const data = new Uint8ClampedArray(w * h * 4);

    for (let y = 0; y < h; y++) {
      for (let x = 0; x < w; x++) {
        const i = (y * w + x) * 4;
        const isCenter = x >= 4 && x <= 7 && y >= 4 && y <= 7;
        if (isCenter) {
          // Bright red subject
          data[i] = 220;
          data[i + 1] = 20;
          data[i + 2] = 20;
          data[i + 3] = 255;
        } else {
          // Solid white background
          data[i] = 250;
          data[i + 1] = 250;
          data[i + 2] = 250;
          data[i + 3] = 255;
        }
      }
    }

    const cleaned = removeBackgroundRGBA(data, w, h, 30);
    // Border pixel should be transparent
    expect(cleaned[3]).toBe(0);
    // Center subject pixel should stay opaque
    const centerIdx = (6 * w + 6) * 4;
    expect(cleaned[centerIdx + 3]).toBe(255);
    expect(cleaned[centerIdx]).toBe(220);
  });

  it("adds white contour around non-transparent pixels", () => {
    const w = 10;
    const h = 10;
    const data = new Uint8ClampedArray(w * h * 4);
    const centerIdx = (5 * w + 5) * 4;
    data[centerIdx] = 255;
    data[centerIdx + 1] = 0;
    data[centerIdx + 2] = 0;
    data[centerIdx + 3] = 255;

    const outlined = addWhiteContourRGBA(data, w, h, 2);
    const neighborIdx = (5 * w + 6) * 4;
    expect(outlined[neighborIdx]).toBe(255);
    expect(outlined[neighborIdx + 1]).toBe(255);
    expect(outlined[neighborIdx + 2]).toBe(255);
    expect(outlined[neighborIdx + 3]).toBe(255);

    // Far corner remains transparent
    expect(outlined[3]).toBe(0);
  });

  it("rotates arrow shapes accurately", () => {
    const arrow: WebShapeLayer = {
      id: "a1",
      kind: "arrow",
      startX: 0.2,
      startY: 0.5,
      endX: 0.8,
      endY: 0.5,
      color: "#00E676",
      isFilled: true,
      strokeWidth: 5,
    };
    const rotated = rotateArrowPoints(arrow, 90, 1);
    expect(rotated.startX).toBeCloseTo(0.5, 2);
    expect(rotated.endX).toBeCloseTo(0.5, 2);
    expect(rotated.startY).toBeCloseTo(0.2, 2);
    expect(rotated.endY).toBeCloseTo(0.8, 2);
  });
});
