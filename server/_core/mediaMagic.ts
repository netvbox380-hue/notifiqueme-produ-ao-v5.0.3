/**
 * Validates binary magic bytes against the declared MIME type so spoofed
 * payloads (e.g., HTML/JS disguised as PNG/JPEG) are rejected before storage.
 */
export function matchesDeclaredMime(buffer: Buffer, mimeType: string): boolean {
  if (!Buffer.isBuffer(buffer) || buffer.length < 4) return false;
  const normalized = mimeType.split(";")[0].trim().toLowerCase();

  switch (normalized) {
    case "image/png":
      return (
        buffer.length >= 8 &&
        buffer[0] === 0x89 &&
        buffer[1] === 0x50 &&
        buffer[2] === 0x4e &&
        buffer[3] === 0x47 &&
        buffer[4] === 0x0d &&
        buffer[5] === 0x0a &&
        buffer[6] === 0x1a &&
        buffer[7] === 0x0a
      );
    case "image/jpeg":
      return (
        buffer.length >= 3 &&
        buffer[0] === 0xff &&
        buffer[1] === 0xd8 &&
        buffer[2] === 0xff
      );
    case "image/gif": {
      if (buffer.length < 6) return false;
      const header = buffer.subarray(0, 6).toString("ascii");
      return header === "GIF87a" || header === "GIF89a";
    }
    case "image/webp":
      return (
        buffer.length >= 12 &&
        buffer.subarray(0, 4).toString("ascii") === "RIFF" &&
        buffer.subarray(8, 12).toString("ascii") === "WEBP"
      );
    case "video/mp4":
    case "video/quicktime": {
      if (buffer.length < 8) return false;
      const box = buffer.subarray(4, 8).toString("ascii");
      return (
        box === "ftyp" ||
        (normalized === "video/quicktime" &&
          (box === "moov" || box === "mdat" || box === "wide" || box === "free"))
      );
    }
    case "video/webm":
      return (
        buffer[0] === 0x1a &&
        buffer[1] === 0x45 &&
        buffer[2] === 0xdf &&
        buffer[3] === 0xa3
      );
    case "audio/mpeg":
      return (
        buffer.subarray(0, 3).toString("ascii") === "ID3" ||
        (buffer[0] === 0xff && (buffer[1] & 0xe0) === 0xe0)
      );
    case "audio/wav":
      return (
        buffer.length >= 12 &&
        buffer.subarray(0, 4).toString("ascii") === "RIFF" &&
        buffer.subarray(8, 12).toString("ascii") === "WAVE"
      );
    case "audio/ogg":
      return buffer.subarray(0, 4).toString("ascii") === "OggS";
    default:
      return false;
  }
}
