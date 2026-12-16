import { describe, expect, it } from "vitest";
import { clampLightboxOffset, formatMediaDuration } from "./videoThumbnail";

describe("PWA media zoom & video thumbnail helpers", () => {
  it("formats video durations consistently for seconds, minutes, and hours", () => {
    expect(formatMediaDuration(null)).toBeNull();
    expect(formatMediaDuration(undefined)).toBeNull();
    expect(formatMediaDuration(0)).toBeNull();
    expect(formatMediaDuration(-5)).toBeNull();
    expect(formatMediaDuration(9)).toBe("0:09");
    expect(formatMediaDuration(74)).toBe("1:14");
    expect(formatMediaDuration(3665)).toBe("1:01:05");
  });

  it("clamps zoom pan offsets cleanly to viewport bounds", () => {
    expect(clampLightboxOffset(120, -80, 1, 1000, 800)).toEqual({ x: 0, y: 0 });
    // At 2.5x on 1000x800, max pan is +/- 750 on X and +/- 600 on Y.
    expect(clampLightboxOffset(999, -999, 2.5, 1000, 800)).toEqual({ x: 750, y: -600 });
    expect(clampLightboxOffset(200, -150, 2.5, 1000, 800)).toEqual({ x: 200, y: -150 });
  });
});
