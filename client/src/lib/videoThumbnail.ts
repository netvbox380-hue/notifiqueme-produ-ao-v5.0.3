export interface ExtractedVideoPreview {
  localVideoUrl: string;
  thumbnailDataUrl?: string;
  durationSeconds?: number;
}

export function clampLightboxOffset(
  x: number,
  y: number,
  scale: number,
  width: number,
  height: number
) {
  if (scale <= 1 || width <= 0 || height <= 0) return { x: 0, y: 0 };
  const maxX = Math.max(0, (width * (scale - 1)) / 2);
  const maxY = Math.max(0, (height * (scale - 1)) / 2);
  return {
    x: Math.min(maxX, Math.max(-maxX, x)),
    y: Math.min(maxY, Math.max(-maxY, y)),
  };
}

export function formatMediaDuration(seconds?: number | null): string | null {
  if (typeof seconds !== "number" || !Number.isFinite(seconds) || seconds <= 0) {
    return null;
  }
  const total = Math.round(seconds);
  const hours = Math.floor(total / 3600);
  const minutes = Math.floor((total % 3600) / 60);
  const secs = total % 60;
  if (hours > 0) {
    return `${hours}:${String(minutes).padStart(2, "0")}:${String(secs).padStart(2, "0")}`;
  }
  return `${minutes}:${String(secs).padStart(2, "0")}`;
}

/**
 * Extracts a real frame thumbnail + duration from a browser-selected video File.
 * Never returns a fake or stock image: if the browser cannot decode the codec,
 * thumbnailDataUrl is omitted cleanly while preserving localVideoUrl.
 */
export async function extractVideoPreview(
  file: File,
  maxEdge = 480
): Promise<ExtractedVideoPreview> {
  const localVideoUrl = URL.createObjectURL(file);

  if (typeof document === "undefined") {
    return { localVideoUrl };
  }

  return new Promise<ExtractedVideoPreview>((resolve) => {
    const video = document.createElement("video");
    video.muted = true;
    video.playsInline = true;
    video.preload = "auto";
    video.src = localVideoUrl;

    let finished = false;
    let durationSeconds: number | undefined;

    const cleanup = () => {
      video.onloadedmetadata = null;
      video.onseeked = null;
      video.onloadeddata = null;
      video.onerror = null;
      try {
        video.pause();
        video.removeAttribute("src");
        video.load();
      } catch {}
    };

    const done = (thumbnailDataUrl?: string) => {
      if (finished) return;
      finished = true;
      window.clearTimeout(timeoutId);
      cleanup();
      resolve({ localVideoUrl, thumbnailDataUrl, durationSeconds });
    };

    const captureFrame = () => {
      try {
        const vw = video.videoWidth;
        const vh = video.videoHeight;
        if (!vw || !vh) {
          done(undefined);
          return;
        }
        const scale = Math.min(1, maxEdge / Math.max(vw, vh));
        const width = Math.max(1, Math.round(vw * scale));
        const height = Math.max(1, Math.round(vh * scale));
        const canvas = document.createElement("canvas");
        canvas.width = width;
        canvas.height = height;
        const ctx = canvas.getContext("2d");
        if (!ctx) {
          done(undefined);
          return;
        }
        ctx.drawImage(video, 0, 0, width, height);
        const dataUrl = canvas.toDataURL("image/jpeg", 0.82);
        done(dataUrl && dataUrl.startsWith("data:image/") ? dataUrl : undefined);
      } catch {
        done(undefined);
      }
    };

    const timeoutId = window.setTimeout(() => done(undefined), 6000);

    video.onerror = () => done(undefined);

    video.onloadedmetadata = () => {
      if (Number.isFinite(video.duration) && video.duration > 0) {
        durationSeconds = video.duration;
      }
      const targetTime =
        durationSeconds && durationSeconds > 0.2
          ? Math.min(0.6, durationSeconds / 4)
          : 0.05;
      try {
        video.currentTime = targetTime;
      } catch {
        // Some browsers disallow seeking before loadeddata; fallback handled below.
      }
    };

    video.onseeked = () => captureFrame();

    video.onloadeddata = () => {
      if (video.readyState >= 2 && video.currentTime === 0) {
        captureFrame();
      }
    };
  });
}
