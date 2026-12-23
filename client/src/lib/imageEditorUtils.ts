export const EDITOR_COLORS = [
  "#FFFFFF",
  "#121212",
  "#FF1744",
  "#00E676",
  "#00E5FF",
  "#FFD600",
  "#FF9100",
  "#2979FF",
  "#BB86FC",
  "#FF4081",
] as const;

export const QUICK_EMOJIS = [
  "😀",
  "😂",
  "😍",
  "🔥",
  "❤️",
  "👍",
  "👏",
  "🎉",
  "⭐",
  "✅",
  "⚠️",
  "🚨",
  "📢",
  "💰",
  "🎁",
  "📍",
  "⏰",
  "👇",
  "👉",
  "💯",
  "🙌",
  "🚀",
  "💥",
  "✨",
] as const;

export type CropRatio = "free" | "1:1" | "4:5" | "4:3" | "16:9" | "9:16";
export type ShapeKind = "circle" | "rectangle" | "arrow";
export type DrawMode = "pen" | "highlighter" | "blur";
export type StickerCutoutMode = "auto" | "rounded" | "circle" | "square" | "none";

export interface NormalizedPoint {
  x: number;
  y: number;
}

export interface NormalizedRect {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

export interface WebTextLayer {
  id: string;
  text: string;
  x: number;
  y: number;
  fontSize: number; // relative base px at 360px min dimension
  color: string;
  outlineColor: string | null;
  backgroundColor: string | null;
  bold: boolean;
  scale: number;
  rotationDeg: number;
}

export interface WebShapeLayer {
  id: string;
  kind: ShapeKind;
  startX: number;
  startY: number;
  endX: number;
  endY: number;
  color: string;
  isFilled: boolean;
  strokeWidth: number;
}

export interface WebStrokeLayer {
  id: string;
  mode: DrawMode;
  points: NormalizedPoint[];
  color: string;
  strokeWidth: number;
}

export interface WebStampLayer {
  id: string;
  kind: "emoji" | "sticker";
  emoji?: string;
  stickerUrl?: string;
  stickerLabel?: string;
  x: number;
  y: number;
  scale: number;
  rotationDeg: number;
  sizeFraction: number;
}

export interface WebEditorState {
  rotation: number; // 0, 90, 180, 270
  flipH: boolean;
  flipV: boolean;
  cropRatio: CropRatio;
  cropRect: NormalizedRect;
  texts: WebTextLayer[];
  shapes: WebShapeLayer[];
  strokes: WebStrokeLayer[];
  stamps: WebStampLayer[];
}

export const FULL_RECT: NormalizedRect = { left: 0, top: 0, right: 1, bottom: 1 };

export function createInitialWebEditorState(): WebEditorState {
  return {
    rotation: 0,
    flipH: false,
    flipV: false,
    cropRatio: "free",
    cropRect: { ...FULL_RECT },
    texts: [],
    shapes: [],
    strokes: [],
    stamps: [],
  };
}

export function isFullRect(rect: NormalizedRect, eps = 0.002): boolean {
  return (
    Math.abs(rect.left) <= eps &&
    Math.abs(rect.top) <= eps &&
    Math.abs(rect.right - 1) <= eps &&
    Math.abs(rect.bottom - 1) <= eps
  );
}

export function isWebEditorStateModified(state: WebEditorState): boolean {
  return (
    ((state.rotation % 360) + 360) % 360 !== 0 ||
    state.flipH ||
    state.flipV ||
    !isFullRect(state.cropRect) ||
    state.texts.length > 0 ||
    state.shapes.length > 0 ||
    state.strokes.length > 0 ||
    state.stamps.length > 0
  );
}

export function makeLayerId(prefix = "layer"): string {
  return `${prefix}-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`;
}

export function clampRect(rect: NormalizedRect): NormalizedRect {
  const left = Math.max(0, Math.min(1, rect.left));
  const top = Math.max(0, Math.min(1, rect.top));
  const right = Math.max(left, Math.min(1, rect.right));
  const bottom = Math.max(top, Math.min(1, rect.bottom));
  return { left, top, right, bottom };
}

export function validateImageFiles(
  files: File[],
  currentAttachmentCount: number,
  maxAttachments = 20,
  maxBytes = 20 * 1024 * 1024
): { accepted: File[]; errors: string[] } {
  const accepted: File[] = [];
  const errors: string[] = [];
  let remainingSlots = Math.max(0, maxAttachments - currentAttachmentCount);

  if (remainingSlots === 0 && files.length > 0) {
    errors.push(`Máximo de ${maxAttachments} arquivos por mensagem.`);
    return { accepted, errors };
  }

  for (const file of files) {
    if (!file.type.startsWith("image/")) {
      errors.push(`"${file.name}" não é uma imagem compatível.`);
      continue;
    }
    if (file.size <= 0) {
      errors.push(`"${file.name}" está vazio.`);
      continue;
    }
    if (file.size > maxBytes) {
      const maxMb = Math.round(maxBytes / (1024 * 1024));
      errors.push(`"${file.name}" excede o limite de ${maxMb} MB.`);
      continue;
    }
    if (remainingSlots <= 0) {
      errors.push(`Limite de ${maxAttachments} anexos atingido. Alguns arquivos foram ignorados.`);
      break;
    }
    accepted.push(file);
    remainingSlots -= 1;
  }

  return { accepted, errors };
}

const CROP_RATIO_VALUES: Record<CropRatio, number | null> = {
  free: null,
  "1:1": 1,
  "4:5": 4 / 5,
  "4:3": 4 / 3,
  "16:9": 16 / 9,
  "9:16": 9 / 16,
};

export function getCropRatioValue(ratio: CropRatio): number | null {
  return CROP_RATIO_VALUES[ratio] ?? null;
}

export function computeCropRectForRatio(
  imgW: number,
  imgH: number,
  ratio: CropRatio
): NormalizedRect {
  const target = getCropRatioValue(ratio);
  if (!target || imgW <= 0 || imgH <= 0) {
    return { left: 0.04, top: 0.04, right: 0.96, bottom: 0.96 };
  }

  const imgAspect = imgW / imgH;
  const maxFrac = 0.96;
  let wNorm: number;
  let hNorm: number;

  if (target > imgAspect) {
    wNorm = maxFrac;
    hNorm = (wNorm * imgAspect) / target;
  } else {
    hNorm = maxFrac;
    wNorm = (hNorm * target) / imgAspect;
  }

  wNorm = Math.max(0.1, Math.min(1, wNorm));
  hNorm = Math.max(0.1, Math.min(1, hNorm));

  const left = (1 - wNorm) / 2;
  const top = (1 - hNorm) / 2;
  return clampRect({
    left,
    top,
    right: left + wNorm,
    bottom: top + hNorm,
  });
}

export function rotateArrowPoints(
  shape: WebShapeLayer,
  deltaDegrees: number,
  imageAspect: number
): WebShapeLayer {
  if (shape.kind !== "arrow") return shape;
  const safeAspect = imageAspect > 0 ? imageAspect : 1;
  const midX = (shape.startX + shape.endX) / 2;
  const midY = (shape.startY + shape.endY) / 2;
  const rad = (deltaDegrees * Math.PI) / 180;
  const cosA = Math.cos(rad);
  const sinA = Math.sin(rad);

  const rotatePt = (px: number, py: number) => {
    const dx = (px - midX) * safeAspect;
    const dy = py - midY;
    const rx = (dx * cosA - dy * sinA) / safeAspect;
    const ry = dx * sinA + dy * cosA;
    return { x: midX + rx, y: midY + ry };
  };

  const s = rotatePt(shape.startX, shape.startY);
  const e = rotatePt(shape.endX, shape.endY);
  return { ...shape, startX: s.x, startY: s.y, endX: e.x, endY: e.y };
}

/**
 * Estimates border background color (median-ish robust average of border pixels)
 * and removes connected background pixels from all four borders using BFS flood-fill
 * with a soft alpha feather near the tolerance boundary.
 */
export function removeBackgroundRGBA(
  data: Uint8ClampedArray,
  width: number,
  height: number,
  tolerance = 36
): Uint8ClampedArray {
  const out = new Uint8ClampedArray(data);
  if (width <= 0 || height <= 0 || out.length < width * height * 4) return out;

  const pixelCount = width * height;
  const samplesR: number[] = [];
  const samplesG: number[] = [];
  const samplesB: number[] = [];
  const stepX = Math.max(1, Math.floor(width / 24));
  const stepY = Math.max(1, Math.floor(height / 24));

  const pushSample = (x: number, y: number) => {
    const i = (y * width + x) * 4;
    if (out[i + 3] < 16) return;
    samplesR.push(out[i]);
    samplesG.push(out[i + 1]);
    samplesB.push(out[i + 2]);
  };

  for (let x = 0; x < width; x += stepX) {
    pushSample(x, 0);
    pushSample(x, height - 1);
  }
  for (let y = 0; y < height; y += stepY) {
    pushSample(0, y);
    pushSample(width - 1, y);
  }

  if (samplesR.length === 0) return out;

  const median = (arr: number[]) => {
    const sorted = [...arr].sort((a, b) => a - b);
    return sorted[Math.floor(sorted.length / 2)] ?? 0;
  };

  const bgR = median(samplesR);
  const bgG = median(samplesG);
  const bgB = median(samplesB);

  const clampedTol = Math.max(8, Math.min(180, tolerance));
  const hardDistSq = clampedTol * clampedTol;
  const featherTol = clampedTol * 1.45;
  const softDistSq = featherTol * featherTol;

  const colorDistSq = (idx: number) => {
    const dr = out[idx] - bgR;
    const dg = out[idx + 1] - bgG;
    const db = out[idx + 2] - bgB;
    return dr * dr + dg * dg + db * db;
  };

  const visited = new Uint8Array(pixelCount);
  const queue = new Int32Array(pixelCount);
  let head = 0;
  let tail = 0;

  const trySeed = (x: number, y: number) => {
    const p = y * width + x;
    if (visited[p]) return;
    const i = p * 4;
    if (out[i + 3] === 0 || colorDistSq(i) <= softDistSq) {
      visited[p] = 1;
      queue[tail++] = p;
    }
  };

  for (let x = 0; x < width; x++) {
    trySeed(x, 0);
    trySeed(x, height - 1);
  }
  for (let y = 0; y < height; y++) {
    trySeed(0, y);
    trySeed(width - 1, y);
  }

  while (head < tail) {
    const p = queue[head++];
    const i = p * 4;
    const distSq = colorDistSq(i);

    if (out[i + 3] > 0) {
      if (distSq <= hardDistSq) {
        out[i + 3] = 0;
      } else {
        const dist = Math.sqrt(distSq);
        const factor = Math.max(0, Math.min(1, (dist - clampedTol) / Math.max(1, featherTol - clampedTol)));
        out[i + 3] = Math.min(out[i + 3], Math.round(out[i + 3] * factor));
      }
    }

    const x = p % width;
    const y = (p - x) / width;

    const tryPush = (nx: number, ny: number) => {
      const np = ny * width + nx;
      if (visited[np]) return;
      const ni = np * 4;
      if (out[ni + 3] === 0 || colorDistSq(ni) <= softDistSq) {
        visited[np] = 1;
        queue[tail++] = np;
      }
    };

    if (x > 0) tryPush(x - 1, y);
    if (x < width - 1) tryPush(x + 1, y);
    if (y > 0) tryPush(x, y - 1);
    if (y < height - 1) tryPush(x, y + 1);
  }

  // Secondary slight feathering on pixels directly adjacent to newly cleared background
  const alphaCopy = new Uint8Array(pixelCount);
  for (let p = 0; p < pixelCount; p++) alphaCopy[p] = out[p * 4 + 3];
  for (let y = 1; y < height - 1; y++) {
    for (let x = 1; x < width - 1; x++) {
      const p = y * width + x;
      const a = alphaCopy[p];
      if (a <= 20) continue;
      if (
        alphaCopy[p - 1] === 0 ||
        alphaCopy[p + 1] === 0 ||
        alphaCopy[p - width] === 0 ||
        alphaCopy[p + width] === 0
      ) {
        const i = p * 4;
        const dist = Math.sqrt(colorDistSq(i));
        if (dist < featherTol * 1.15) {
          out[i + 3] = Math.min(a, Math.round(a * 0.55));
        }
      }
    }
  }

  return out;
}

/**
 * Adds a smooth white sticker contour around all non-transparent pixels.
 */
export function addWhiteContourRGBA(
  data: Uint8ClampedArray,
  width: number,
  height: number,
  radiusPx = 10
): Uint8ClampedArray {
  const out = new Uint8ClampedArray(data);
  if (width <= 0 || height <= 0 || radiusPx <= 0 || out.length < width * height * 4) {
    return out;
  }

  const r = Math.max(1, Math.min(24, Math.round(radiusPx)));
  const rSq = r * r;
  const pixelCount = width * height;
  const mask = new Uint8Array(pixelCount);
  for (let p = 0; p < pixelCount; p++) {
    if (data[p * 4 + 3] > 28) mask[p] = 1;
  }

  // Precompute circle offsets
  const offsets: Array<[number, number]> = [];
  for (let dy = -r; dy <= r; dy++) {
    for (let dx = -r; dx <= r; dx++) {
      if (dx * dx + dy * dy <= rSq) {
        offsets.push([dx, dy]);
      }
    }
  }

  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      const p = y * width + x;
      const i = p * 4;
      const origA = data[i + 3];
      if (origA >= 245) continue;

      let nearOpaque = false;
      for (let k = 0; k < offsets.length; k++) {
        const nx = x + offsets[k][0];
        const ny = y + offsets[k][1];
        if (nx >= 0 && nx < width && ny >= 0 && ny < height && mask[ny * width + nx]) {
          nearOpaque = true;
          break;
        }
      }

      if (nearOpaque) {
        if (origA === 0) {
          out[i] = 255;
          out[i + 1] = 255;
          out[i + 2] = 255;
          out[i + 3] = 255;
        } else {
          // Composite foreground over white contour
          const a = origA / 255;
          out[i] = Math.round(data[i] * a + 255 * (1 - a));
          out[i + 1] = Math.round(data[i + 1] * a + 255 * (1 - a));
          out[i + 2] = Math.round(data[i + 2] * a + 255 * (1 - a));
          out[i + 3] = 255;
        }
      }
    }
  }

  return out;
}

function applyMosaicAlongStroke(
  ctx: CanvasRenderingContext2D,
  width: number,
  height: number,
  stroke: WebStrokeLayer,
  unitScale: number
) {
  if (!stroke.points.length) return;
  const brushRadius = Math.max(8, stroke.strokeWidth * unitScale * 2.1);
  const blockSize = Math.max(6, Math.round(Math.min(width, height) / 42));
  const imageData = ctx.getImageData(0, 0, width, height);
  const src = imageData.data;

  // Interpolate points so fast drags produce continuous mosaic coverage
  const sampled: Array<{ x: number; y: number }> = [];
  for (let i = 0; i < stroke.points.length; i++) {
    const p = stroke.points[i];
    const px = p.x * width;
    const py = p.y * height;
    if (i === 0) {
      sampled.push({ x: px, y: py });
    } else {
      const prev = stroke.points[i - 1];
      const prevX = prev.x * width;
      const prevY = prev.y * height;
      const dist = Math.hypot(px - prevX, py - prevY);
      const steps = Math.max(1, Math.ceil(dist / Math.max(2, brushRadius * 0.45)));
      for (let s = 1; s <= steps; s++) {
        const t = s / steps;
        sampled.push({ x: prevX + (px - prevX) * t, y: prevY + (py - prevY) * t });
      }
    }
  }

  const visitedBlocks = new Set<number>();
  const cols = Math.ceil(width / blockSize);
  const rSq = brushRadius * brushRadius;

  for (const pt of sampled) {
    const minBx = Math.max(0, Math.floor((pt.x - brushRadius) / blockSize));
    const maxBx = Math.min(cols - 1, Math.floor((pt.x + brushRadius) / blockSize));
    const minBy = Math.max(0, Math.floor((pt.y - brushRadius) / blockSize));
    const maxBy = Math.min(Math.ceil(height / blockSize) - 1, Math.floor((pt.y + brushRadius) / blockSize));

    for (let by = minBy; by <= maxBy; by++) {
      for (let bx = minBx; bx <= maxBx; bx++) {
        const key = by * cols + bx;
        if (visitedBlocks.has(key)) continue;
        const cx = bx * blockSize + blockSize / 2;
        const cy = by * blockSize + blockSize / 2;
        const dx = cx - pt.x;
        const dy = cy - pt.y;
        if (dx * dx + dy * dy > rSq) continue;
        visitedBlocks.add(key);

        const x0 = bx * blockSize;
        const y0 = by * blockSize;
        const x1 = Math.min(width, x0 + blockSize);
        const y1 = Math.min(height, y0 + blockSize);
        let sumR = 0;
        let sumG = 0;
        let sumB = 0;
        let sumA = 0;
        let count = 0;

        for (let y = y0; y < y1; y++) {
          for (let x = x0; x < x1; x++) {
            const idx = (y * width + x) * 4;
            sumR += src[idx];
            sumG += src[idx + 1];
            sumB += src[idx + 2];
            sumA += src[idx + 3];
            count++;
          }
        }
        if (count === 0) continue;
        const avgR = Math.round(sumR / count);
        const avgG = Math.round(sumG / count);
        const avgB = Math.round(sumB / count);
        const avgA = Math.round(sumA / count);

        for (let y = y0; y < y1; y++) {
          for (let x = x0; x < x1; x++) {
            const idx = (y * width + x) * 4;
            src[idx] = avgR;
            src[idx + 1] = avgG;
            src[idx + 2] = avgB;
            src[idx + 3] = avgA;
          }
        }
      }
    }
  }

  ctx.putImageData(imageData, 0, 0);
}

/**
 * Renders the full edited image onto a fresh canvas:
 * rotation & flips -> crop -> blur/mosaic strokes -> pen/highlighter strokes ->
 * shapes/arrows -> emoji & sticker stamps -> styled movable texts.
 */
export function renderEditedCanvas(
  source: CanvasImageSource & { width: number; height: number },
  state: WebEditorState,
  stickerImages?: Map<string, HTMLImageElement>
): HTMLCanvasElement {
  const rot = ((state.rotation % 360) + 360) % 360;
  const swapDims = rot === 90 || rot === 270;
  const srcW = Math.max(1, source.width);
  const srcH = Math.max(1, source.height);
  const transW = swapDims ? srcH : srcW;
  const transH = swapDims ? srcW : srcH;

  // 1. Rotation + flips
  const transCanvas = document.createElement("canvas");
  transCanvas.width = transW;
  transCanvas.height = transH;
  const tCtx = transCanvas.getContext("2d");
  if (!tCtx) throw new Error("Não foi possível preparar o canvas da imagem.");

  tCtx.save();
  tCtx.translate(transW / 2, transH / 2);
  if (rot !== 0) tCtx.rotate((rot * Math.PI) / 180);
  tCtx.scale(state.flipH ? -1 : 1, state.flipV ? -1 : 1);
  tCtx.drawImage(source, -srcW / 2, -srcH / 2, srcW, srcH);
  tCtx.restore();

  // 2. Crop
  const crop = clampRect(state.cropRect);
  const cropX = Math.max(0, Math.round(crop.left * transW));
  const cropY = Math.max(0, Math.round(crop.top * transH));
  const cropW = Math.max(1, Math.min(transW - cropX, Math.round((crop.right - crop.left) * transW)));
  const cropH = Math.max(1, Math.min(transH - cropY, Math.round((crop.bottom - crop.top) * transH)));

  const outCanvas = document.createElement("canvas");
  outCanvas.width = cropW;
  outCanvas.height = cropH;
  const ctx = outCanvas.getContext("2d");
  if (!ctx) throw new Error("Não foi possível renderizar a imagem.");

  ctx.drawImage(transCanvas, cropX, cropY, cropW, cropH, 0, 0, cropW, cropH);
  renderOverlaysOnCanvas(ctx, cropW, cropH, state, stickerImages);
  return outCanvas;
}

export function renderOverlaysOnCanvas(
  ctx: CanvasRenderingContext2D,
  w: number,
  h: number,
  state: Pick<WebEditorState, "strokes" | "shapes" | "stamps" | "texts">,
  stickerImages?: Map<string, HTMLImageElement>
) {
  const minDim = Math.min(w, h);
  const unitScale = Math.max(1, minDim / 360);

  // 3. Blur / mosaic strokes first (so drawings/texts remain crisp over blurred areas)
  for (const stroke of state.strokes) {
    if (stroke.mode !== "blur" || stroke.points.length === 0) continue;
    applyMosaicAlongStroke(ctx, w, h, stroke, unitScale);
  }

  // 4. Pen & highlighter strokes
  for (const stroke of state.strokes) {
    if (stroke.mode === "blur" || stroke.points.length === 0) continue;
    ctx.save();
    ctx.strokeStyle = stroke.color;
    ctx.lineCap = "round";
    ctx.lineJoin = "round";
    ctx.lineWidth = Math.max(
      2,
      stroke.strokeWidth * unitScale * (stroke.mode === "highlighter" ? 2.2 : 1)
    );
    ctx.globalAlpha = stroke.mode === "highlighter" ? 0.42 : 1;
    ctx.beginPath();
    const first = stroke.points[0];
    ctx.moveTo(first.x * w, first.y * h);
    if (stroke.points.length === 1) {
      ctx.lineTo(first.x * w + 0.5, first.y * h + 0.5);
    } else {
      for (let i = 1; i < stroke.points.length; i++) {
        ctx.lineTo(stroke.points[i].x * w, stroke.points[i].y * h);
      }
    }
    ctx.stroke();
    ctx.restore();
  }

  // 5. Shapes & arrows
  for (const shape of state.shapes) {
    const strokePx = Math.max(2, shape.strokeWidth * unitScale);
    ctx.save();
    ctx.strokeStyle = shape.color;
    ctx.fillStyle = shape.color;
    ctx.lineWidth = strokePx;
    ctx.lineCap = "round";
    ctx.lineJoin = "round";

    if (shape.kind === "circle") {
      const cx = shape.startX * w;
      const cy = shape.startY * h;
      const rad = Math.max(
        strokePx * 2,
        Math.hypot((shape.endX - shape.startX) * w, (shape.endY - shape.startY) * h)
      );
      ctx.beginPath();
      ctx.arc(cx, cy, rad, 0, Math.PI * 2);
      if (shape.isFilled) ctx.fill();
      else ctx.stroke();
    } else if (shape.kind === "rectangle") {
      const x = Math.min(shape.startX, shape.endX) * w;
      const y = Math.min(shape.startY, shape.endY) * h;
      const rw = Math.abs(shape.endX - shape.startX) * w;
      const rh = Math.abs(shape.endY - shape.startY) * h;
      if (shape.isFilled) ctx.fillRect(x, y, rw, rh);
      else ctx.strokeRect(x, y, rw, rh);
    } else if (shape.kind === "arrow") {
      const sx = shape.startX * w;
      const sy = shape.startY * h;
      const ex = shape.endX * w;
      const ey = shape.endY * h;
      ctx.lineWidth = strokePx * 1.25;
      ctx.beginPath();
      ctx.moveTo(sx, sy);
      ctx.lineTo(ex, ey);
      ctx.stroke();

      const angle = Math.atan2(ey - sy, ex - sx);
      const headLen = Math.max(16, strokePx * 4.2);
      ctx.beginPath();
      ctx.moveTo(ex, ey);
      ctx.lineTo(
        ex - headLen * Math.cos(angle - Math.PI / 6),
        ey - headLen * Math.sin(angle - Math.PI / 6)
      );
      ctx.lineTo(
        ex - headLen * Math.cos(angle + Math.PI / 6),
        ey - headLen * Math.sin(angle + Math.PI / 6)
      );
      ctx.closePath();
      ctx.fill();
    }
    ctx.restore();
  }

  // 6. Emoji & sticker stamps
  for (const stamp of state.stamps) {
    const basePx = Math.max(24, minDim * stamp.sizeFraction);
    ctx.save();
    ctx.translate(stamp.x * w, stamp.y * h);
    if (stamp.rotationDeg !== 0) ctx.rotate((stamp.rotationDeg * Math.PI) / 180);
    if (stamp.scale !== 1) ctx.scale(stamp.scale, stamp.scale);

    if (stamp.kind === "emoji" && stamp.emoji) {
      ctx.font = `${Math.round(basePx)}px "Apple Color Emoji", "Segoe UI Emoji", "Noto Color Emoji", system-ui, sans-serif`;
      ctx.textAlign = "center";
      ctx.textBaseline = "middle";
      ctx.fillText(stamp.emoji, 0, 0);
    } else if (stamp.kind === "sticker" && stamp.stickerUrl) {
      const img = stickerImages?.get(stamp.stickerUrl);
      if (img && img.complete && img.naturalWidth > 0) {
        const aspect = img.naturalWidth / Math.max(1, img.naturalHeight);
        const dw = aspect >= 1 ? basePx : basePx * aspect;
        const dh = aspect >= 1 ? basePx / aspect : basePx;
        ctx.drawImage(img, -dw / 2, -dh / 2, dw, dh);
      }
    }
    ctx.restore();
  }

  // 7. Text layers
  for (const item of state.texts) {
    const content = item.text.trim();
    if (!content) continue;
    const fontPx = Math.max(14, item.fontSize * unitScale);
    ctx.save();
    ctx.translate(item.x * w, item.y * h);
    if (item.rotationDeg !== 0) ctx.rotate((item.rotationDeg * Math.PI) / 180);
    if (item.scale !== 1) ctx.scale(item.scale, item.scale);

    ctx.font = `${item.bold ? "700" : "500"} ${Math.round(fontPx)}px system-ui, -apple-system, sans-serif`;
    ctx.textAlign = "center";
    ctx.textBaseline = "middle";

    const lines = content.split("\n").slice(0, 6);
    const lineHeight = fontPx * 1.22;
    const maxLineW = Math.max(fontPx, ...lines.map((line) => ctx.measureText(line).width));
    const boxH = lines.length * lineHeight;
    const padX = fontPx * 0.42;
    const padY = fontPx * 0.22;

    if (item.backgroundColor) {
      const rx = -maxLineW / 2 - padX;
      const ry = -boxH / 2 - padY;
      const rw = maxLineW + padX * 2;
      const rh = boxH + padY * 2;
      const rad = Math.min(14 * unitScale, rh / 3);
      ctx.fillStyle = item.backgroundColor;
      ctx.beginPath();
      ctx.roundRect(rx, ry, rw, rh, rad);
      ctx.fill();
    }

    lines.forEach((line, idx) => {
      const ly = -boxH / 2 + lineHeight * (idx + 0.5);
      if (item.outlineColor) {
        ctx.strokeStyle = item.outlineColor;
        ctx.lineWidth = Math.max(2, fontPx * 0.14);
        ctx.lineJoin = "round";
        ctx.strokeText(line, 0, ly);
      }
      ctx.fillStyle = item.color;
      ctx.fillText(line, 0, ly);
    });

    ctx.restore();
  }
}

export async function exportEditedImageFile(
  source: CanvasImageSource & { width: number; height: number },
  state: WebEditorState,
  originalFile: File,
  stickerImages?: Map<string, HTMLImageElement>
): Promise<File> {
  if (!isWebEditorStateModified(state)) return originalFile;

  const canvas = renderEditedCanvas(source, state, stickerImages);
  const mime =
    originalFile.type === "image/png" || originalFile.type === "image/webp"
      ? originalFile.type
      : "image/jpeg";
  const blob = await new Promise<Blob>((resolve, reject) =>
    canvas.toBlob(
      (result) => (result ? resolve(result) : reject(new Error("Não foi possível exportar a imagem."))),
      mime,
      0.94
    )
  );
  const ext = mime === "image/png" ? ".png" : mime === "image/webp" ? ".webp" : ".jpg";
  const name = originalFile.name.replace(/\.[^.]+$/, "") + ext;
  return new File([blob], name, { type: mime, lastModified: Date.now() });
}

export async function renderStickerPngData(
  sourceCanvas: HTMLCanvasElement,
  options: {
    mode: StickerCutoutMode;
    whiteBorder: boolean;
    tolerance?: number;
    outputSize?: number;
  }
): Promise<{
  blob: Blob;
  dataUrl: string;
  width: number;
  height: number;
  hasTransparency: boolean;
}> {
  const size = Math.max(64, Math.min(1024, Math.round(options.outputSize ?? 512)));
  const outCanvas = document.createElement("canvas");
  outCanvas.width = size;
  outCanvas.height = size;
  const ctx = outCanvas.getContext("2d");
  if (!ctx) throw new Error("Não foi possível preparar a figurinha.");

  const srcW = Math.max(1, sourceCanvas.width);
  const srcH = Math.max(1, sourceCanvas.height);

  if (options.mode === "auto") {
    // Fit-contain with margin so white contour never clips
    const margin = options.whiteBorder ? size * 0.06 : size * 0.02;
    const avail = size - margin * 2;
    const scale = Math.min(avail / srcW, avail / srcH);
    const dw = srcW * scale;
    const dh = srcH * scale;
    ctx.drawImage(sourceCanvas, (size - dw) / 2, (size - dh) / 2, dw, dh);

    const imgData = ctx.getImageData(0, 0, size, size);
    const bgRemoved = removeBackgroundRGBA(imgData.data, size, size, options.tolerance ?? 36);
    const finalRgba = options.whiteBorder
      ? addWhiteContourRGBA(bgRemoved, size, size, Math.max(6, Math.round(size * 0.022)))
      : bgRemoved;
    ctx.putImageData(new ImageData(new Uint8ClampedArray(finalRgba), size, size), 0, 0);
  } else {
    // Fit-cover for geometric shapes (circle, rounded, square) or fit-contain for none
    const scale =
      options.mode === "none"
        ? Math.min(size / srcW, size / srcH)
        : Math.max(size / srcW, size / srcH);
    const dw = srcW * scale;
    const dh = srcH * scale;
    ctx.drawImage(sourceCanvas, (size - dw) / 2, (size - dh) / 2, dw, dh);

    if (options.mode !== "none") {
      const inset = options.whiteBorder ? size * 0.032 : size * 0.008;
      const shapeSize = size - inset * 2;
      const maskCanvas = document.createElement("canvas");
      maskCanvas.width = size;
      maskCanvas.height = size;
      const mCtx = maskCanvas.getContext("2d");
      if (mCtx) {
        mCtx.fillStyle = "#000000";
        mCtx.beginPath();
        if (options.mode === "circle") {
          mCtx.ellipse(size / 2, size / 2, shapeSize / 2, shapeSize / 2, 0, 0, Math.PI * 2);
        } else if (options.mode === "rounded") {
          mCtx.roundRect(inset, inset, shapeSize, shapeSize, size * 0.1);
        } else {
          mCtx.rect(inset, inset, shapeSize, shapeSize);
        }
        mCtx.fill();
        ctx.save();
        ctx.globalCompositeOperation = "destination-in";
        ctx.drawImage(maskCanvas, 0, 0);
        ctx.restore();
      }

      if (options.whiteBorder) {
        ctx.save();
        ctx.strokeStyle = "#FFFFFF";
        ctx.lineWidth = Math.max(4, size * 0.028);
        ctx.beginPath();
        if (options.mode === "circle") {
          ctx.ellipse(size / 2, size / 2, shapeSize / 2, shapeSize / 2, 0, 0, Math.PI * 2);
        } else if (options.mode === "rounded") {
          ctx.roundRect(inset, inset, shapeSize, shapeSize, size * 0.1);
        } else {
          ctx.rect(inset, inset, shapeSize, shapeSize);
        }
        ctx.stroke();
        ctx.restore();
      }
    }
  }

  const blob = await new Promise<Blob>((resolve, reject) =>
    outCanvas.toBlob(
      (result) => (result ? resolve(result) : reject(new Error("Falha ao exportar PNG da figurinha."))),
      "image/png",
      1
    )
  );
  const dataUrl = outCanvas.toDataURL("image/png");
  return {
    blob,
    dataUrl,
    width: size,
    height: size,
    hasTransparency: options.mode !== "none",
  };
}
