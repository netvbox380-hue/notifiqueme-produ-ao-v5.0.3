import { describe, expect, it } from "vitest";
import {
  isValidMediaReference,
  optionalEmailSchema,
  optionalMediaUrlSchema,
  optionalTrimmedStringSchema,
} from "../_core/mediaUrl";

describe("imageUrl & optional field validation contract", () => {
  it("normalizes undefined, null, and whitespace-only imageUrl to undefined", () => {
    expect(optionalMediaUrlSchema.parse(undefined)).toBeUndefined();
    expect(optionalMediaUrlSchema.parse(null)).toBeUndefined();
    expect(optionalMediaUrlSchema.parse("")).toBeUndefined();
    expect(optionalMediaUrlSchema.parse("   ")).toBeUndefined();
  });

  it("accepts valid internal upload fileKeys and external http/https URLs", () => {
    expect(optionalMediaUrlSchema.parse("uploads/1/42/foto.png")).toBe("uploads/1/42/foto.png");
    expect(optionalMediaUrlSchema.parse("  uploads/1/42/video.mp4  ")).toBe("uploads/1/42/video.mp4");
    expect(optionalMediaUrlSchema.parse("https://cdn.example.com/media/banner.webp")).toBe(
      "https://cdn.example.com/media/banner.webp",
    );
    expect(optionalMediaUrlSchema.parse("http://assets.example.org/img.jpg")).toBe(
      "http://assets.example.org/img.jpg",
    );
  });

  it("rejects literal 'null', 'undefined', dangerous schemes, path traversal and oversized URLs", () => {
    const invalidInputs = [
      "null",
      "NULL",
      "undefined",
      "javascript:alert(1)",
      "data:image/png;base64,AAAA",
      "ftp://example.com/a.png",
      "uploads/",
      "uploads/../etc/passwd",
      "uploads/1\\2\\file.png",
      "uploads/1/2/has space.png",
      "not-a-url",
      `https://example.com/${"a".repeat(500)}`,
    ];

    for (const candidate of invalidInputs) {
      expect(isValidMediaReference(candidate), `Expected '${candidate}' to be invalid`).toBe(false);
      expect(() => optionalMediaUrlSchema.parse(candidate)).toThrow();
    }
  });

  it("rejects non-string non-null values for imageUrl", () => {
    expect(() => optionalMediaUrlSchema.parse(12345)).toThrow();
    expect(() => optionalMediaUrlSchema.parse({ url: "https://example.com/a.png" })).toThrow();
  });

  it("normalizes optional emails cleanly and rejects malformed emails", () => {
    expect(optionalEmailSchema.parse(undefined)).toBeUndefined();
    expect(optionalEmailSchema.parse(null)).toBeUndefined();
    expect(optionalEmailSchema.parse("")).toBeUndefined();
    expect(optionalEmailSchema.parse("   ")).toBeUndefined();
    expect(optionalEmailSchema.parse("  user@example.com ")).toBe("user@example.com");
    expect(() => optionalEmailSchema.parse("not-an-email")).toThrow();
    expect(() => optionalEmailSchema.parse("null")).toThrow();
  });

  it("normalizes optional trimmed strings cleanly", () => {
    const schema = optionalTrimmedStringSchema(10);
    expect(schema.parse(undefined)).toBeUndefined();
    expect(schema.parse(null)).toBeUndefined();
    expect(schema.parse("   ")).toBeUndefined();
    expect(schema.parse("  ok  ")).toBe("ok");
    expect(() => schema.parse("12345678901")).toThrow();
  });
});
