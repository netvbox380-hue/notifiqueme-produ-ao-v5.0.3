import { describe, expect, it } from "vitest";
import {
  createInitialStudioDocument,
  createStudioHistory,
  duplicateStudioLayer,
  pushStudioHistory,
  redoStudioHistory,
  reorderStudioLayer,
  undoStudioHistory,
  type StudioTextLayer,
} from "./studioTypes";
import { applyChromaKeyAlpha, applySharpenFilter, parseHexColor, rgbToHex } from "./studioRenderer";

describe("PWA Image Studio state, history and pixel processing", () => {
  it("supports full undo and redo history snapshots without mutating past states", () => {
    const initial = createInitialStudioDocument("photo");
    let history = createStudioHistory(initial);

    const step1 = { ...history.present, rotation90: 90 as const, filterId: "vivid" as const };
    history = pushStudioHistory(history, step1);

    const step2 = { ...history.present, flipH: true, cutoutShape: "circle" as const };
    history = pushStudioHistory(history, step2);

    expect(history.present.rotation90).toBe(90);
    expect(history.present.flipH).toBe(true);
    expect(history.past).toHaveLength(2);

    history = undoStudioHistory(history);
    expect(history.present.flipH).toBe(false);
    expect(history.present.filterId).toBe("vivid");
    expect(history.future).toHaveLength(1);

    history = undoStudioHistory(history);
    expect(history.present.rotation90).toBe(0);
    expect(history.present.filterId).toBe("original");

    history = redoStudioHistory(history);
    expect(history.present.filterId).toBe("vivid");
  });

  it("reorders and duplicates composition layers cleanly", () => {
    const makeText = (id: string, name: string): StudioTextLayer => ({
      id,
      type: "text",
      name,
      text: name,
      fontFamily: "sans",
      bold: true,
      fontSize: 32,
      color: "#FFFFFF",
      bgColor: null,
      strokeColor: "#000000",
      align: "center",
      x: 0.5,
      y: 0.5,
      scale: 1,
      rotation: 0,
      opacity: 1,
      visible: true,
      locked: false,
    });

    const layers = [makeText("a", "A"), makeText("b", "B"), makeText("c", "C")];
    expect(reorderStudioLayer(layers, "a", "up").map((l) => l.id)).toEqual(["b", "a", "c"]);
    expect(reorderStudioLayer(layers, "c", "back").map((l) => l.id)).toEqual(["c", "a", "b"]);
    expect(reorderStudioLayer(layers, "a", "front").map((l) => l.id)).toEqual(["b", "c", "a"]);

    const dup = duplicateStudioLayer(layers, "b");
    expect(dup.duplicatedId).toBeTruthy();
    expect(dup.layers).toHaveLength(4);
    expect(dup.layers[3].name).toContain("B");
  });

  it("removes chroma background color cleanly while preserving foreground pixels", () => {
    const rgba = new Uint8ClampedArray([
      255, 255, 255, 255, // pure white background -> alpha becomes 0
      250, 252, 255, 255, // near-white background -> alpha becomes 0
      220, 30, 30, 255,   // red foreground -> preserved at 255
    ]);
    applyChromaKeyAlpha(rgba, "#FFFFFF", 30);
    expect(rgba[3]).toBe(0);
    expect(rgba[7]).toBe(0);
    expect(rgba[11]).toBe(255);
  });

  it("converts hex colors accurately and sharpens non-transparent center pixels", () => {
    expect(parseHexColor("#EF4444")).toEqual({ r: 239, g: 68, b: 68 });
    expect(rgbToHex(239, 68, 68)).toBe("#EF4444");

    const img = new Uint8ClampedArray(3 * 3 * 4);
    for (let i = 0; i < 9; i++) {
      const val = i === 4 ? 180 : 100;
      img[i * 4] = val;
      img[i * 4 + 1] = val;
      img[i * 4 + 2] = val;
      img[i * 4 + 3] = 255;
    }
    applySharpenFilter(img, 3, 3, 50);
    expect(img[4 * 4]).toBeGreaterThan(180);
  });
});
