import {
  applyColorMatrixToRgba,
  clampByte,
  composeStudioColorMatrix,
  computeOutputDimensions,
  type StudioCutoutShape,
  type StudioExportMimeType,
} from "@shared/imageStudio";
import type {
  StudioDocumentState,
  StudioImageLayer,
  StudioLayer,
  StudioStickerLayer,
  StudioStroke,
  StudioTextLayer,
} from "./studioTypes";

export function parseHexColor(hex: string): { r: number; g: number; b: number } {
  const clean = hex.replace("#", "").trim();
  if (clean.length === 3) {
    return {
      r: parseInt(clean[0] + clean[0], 16) || 0,
      g: parseInt(clean[1] + clean[1], 16) || 0,
      b: parseInt(clean[2] + clean[2], 16) || 0,
    };
  }
  if (clean.length >= 6) {
    return {
      r: parseInt(clean.slice(0, 2), 16) || 0,
      g: parseInt(clean.slice(2, 4), 16) || 0,
      b: parseInt(clean.slice(4, 6), 16) || 0,
    };
  }
  return { r: 255, g: 255, b: 255 };
}

export function rgbToHex(r: number, g: number, b: number): string {
  const toHex = (n: number) => clampByte(n).toString(16).padStart(2, "0").toUpperCase();
  return `#${toHex(r)}${toHex(g)}${toHex(b)}`;
}

/**
 * Removes background pixels matching targetRgb within Euclidean RGB tolerance (0..100),
 * with soft feathering around the boundary for clean sticker cutouts.
 */
export function applyChromaKeyAlpha(
  data: Uint8ClampedArray,
  targetHex: string,
  tolerance: number
): void {
  if (tolerance <= 0) return;
  const target = parseHexColor(targetHex);
  const maxDist = (tolerance / 100) * 260;
  const feather = Math.max(12, maxDist * 0.25);

  for (let i = 0; i < data.length; i += 4) {
    const a = data[i + 3];
    if (a === 0) continue;
    const dr = data[i] - target.r;
    const dg = data[i + 1] - target.g;
    const db = data[i + 2] - target.b;
    const dist = Math.sqrt(dr * dr + dg * dg + db * db);
    if (dist <= maxDist) {
      data[i + 3] = 0;
    } else if (dist < maxDist + feather) {
      const ratio = (dist - maxDist) / feather;
      data[i + 3] = clampByte(a * ratio);
    }
  }
}

/**
 * Fast 3x3 unsharp mask convolution for crisp sharpening parity with Android.
 */
export function applySharpenFilter(
  data: Uint8ClampedArray,
  width: number,
  height: number,
  amount: number
): void {
  if (amount <= 0 || width < 3 || height < 3) return;
  const strength = (amount / 100) * 1.4;
  const src = new Uint8ClampedArray(data);
  const stride = width * 4;

  for (let y = 1; y < height - 1; y++) {
    for (let x = 1; x < width - 1; x++) {
      const idx = y * stride + x * 4;
      if (src[idx + 3] === 0) continue;
      for (let c = 0; c < 3; c++) {
        const center = src[idx + c];
        const neighbors =
          (src[idx - 4 + c] +
            src[idx + 4 + c] +
            src[idx - stride + c] +
            src[idx + stride + c]) *
          0.25;
        data[idx + c] = clampByte(center + (center - neighbors) * strength);
      }
    }
  }
}

export function buildCutoutPath(
  ctx: CanvasRenderingContext2D,
  shape: StudioCutoutShape,
  width: number,
  height: number,
  inset = 0
): void {
  const x = inset;
  const y = inset;
  const w = Math.max(4, width - inset * 2);
  const h = Math.max(4, height - inset * 2);
  const cx = x + w / 2;
  const cy = y + h / 2;
  const r = Math.min(w, h) / 2;

  ctx.beginPath();
  if (shape === "circle") {
    ctx.arc(cx, cy, r, 0, Math.PI * 2);
  } else if (shape === "rounded") {
    const radius = Math.min(w, h) * 0.22;
    ctx.moveTo(x + radius, y);
    ctx.lineTo(x + w - radius, y);
    ctx.quadraticCurveTo(x + w, y, x + w, y + radius);
    ctx.lineTo(x + w, y + h - radius);
    ctx.quadraticCurveTo(x + w, y + h, x + w - radius, y + h);
    ctx.lineTo(x + radius, y + h);
    ctx.quadraticCurveTo(x, y + h, x, y + h - radius);
    ctx.lineTo(x, y + radius);
    ctx.quadraticCurveTo(x, y, x + radius, y);
  } else if (shape === "heart") {
    const topY = y + h * 0.3;
    ctx.moveTo(cx, y + h * 0.94);
    ctx.bezierCurveTo(x + w * 0.05, y + h * 0.65, x, y + h * 0.34, x + w * 0.26, y + h * 0.14);
    ctx.bezierCurveTo(x + w * 0.42, y + h * 0.02, cx, y + h * 0.14, cx, topY);
    ctx.bezierCurveTo(cx, y + h * 0.14, x + w * 0.58, y + h * 0.02, x + w * 0.74, y + h * 0.14);
    ctx.bezierCurveTo(x + w, y + h * 0.34, x + w * 0.95, y + h * 0.65, cx, y + h * 0.94);
  } else if (shape === "star") {
    const spikes = 5;
    const outerR = r * 0.96;
    const innerR = r * 0.44;
    for (let i = 0; i < spikes * 2; i++) {
      const angle = (Math.PI / spikes) * i - Math.PI / 2;
      const rad = i % 2 === 0 ? outerR : innerR;
      const px = cx + Math.cos(angle) * rad;
      const py = cy + Math.sin(angle) * rad;
      if (i === 0) ctx.moveTo(px, py);
      else ctx.lineTo(px, py);
    }
  } else if (shape === "badge") {
    const teeth = 16;
    const outerR = r * 0.96;
    const innerR = r * 0.84;
    for (let i = 0; i < teeth * 2; i++) {
      const angle = (Math.PI / teeth) * i - Math.PI / 2;
      const rad = i % 2 === 0 ? outerR : innerR;
      const px = cx + Math.cos(angle) * rad;
      const py = cy + Math.sin(angle) * rad;
      if (i === 0) ctx.moveTo(px, py);
      else ctx.lineTo(px, py);
    }
  } else {
    ctx.rect(x, y, w, h);
  }
  ctx.closePath();
}

export function loadHtmlImage(src: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const img = new Image();
    img.crossOrigin = "anonymous";
    img.onload = () => resolve(img);
    img.onerror = () => reject(new Error("Não foi possível carregar a imagem para edição"));
    img.src = src;
  });
}

export function computeStudioCanvasSize(doc: StudioDocumentState): { width: number; height: number } {
  const isSwapped = doc.rotation90 === 90 || doc.rotation90 === 270;
  const rawW = isSwapped ? doc.baseImageHeight : doc.baseImageWidth;
  const rawH = isSwapped ? doc.baseImageWidth : doc.baseImageHeight;
  const croppedW = Math.max(64, Math.round(rawW * doc.crop.width));
  const croppedH = Math.max(64, Math.round(rawH * doc.crop.height));
  return computeOutputDimensions(
    croppedW,
    croppedH,
    doc.mode === "sticker" ? "512" : doc.resizePreset,
    doc.customWidth,
    doc.customHeight
  );
}

function drawStrokesOnContext(
  ctx: CanvasRenderingContext2D,
  strokes: StudioStroke[],
  width: number,
  height: number,
  mode: "eraser" | "paint"
): void {
  const scaleFactor = width / 512;
  for (const stroke of strokes) {
    if (mode === "eraser" && stroke.tool !== "eraser") continue;
    if (mode === "paint" && stroke.tool === "eraser") continue;
    if (!stroke.points.length) continue;

    ctx.save();
    ctx.lineCap = "round";
    ctx.lineJoin = "round";
    ctx.lineWidth = Math.max(2, stroke.size * scaleFactor);

    if (stroke.tool === "eraser") {
      ctx.globalCompositeOperation = "destination-out";
      ctx.strokeStyle = "rgba(0,0,0,1)";
      ctx.globalAlpha = 1;
    } else if (stroke.tool === "highlighter") {
      ctx.globalCompositeOperation = "source-over";
      ctx.strokeStyle = stroke.color;
      ctx.globalAlpha = Math.min(0.45, stroke.opacity);
      ctx.lineWidth = Math.max(6, stroke.size * scaleFactor * 1.8);
    } else {
      ctx.globalCompositeOperation = "source-over";
      ctx.strokeStyle = stroke.color;
      ctx.globalAlpha = stroke.opacity;
    }

    ctx.beginPath();
    const first = stroke.points[0];
    ctx.moveTo(first.x * width, first.y * height);
    if (stroke.points.length === 1) {
      ctx.lineTo(first.x * width + 0.1, first.y * height + 0.1);
    } else {
      for (let i = 1; i < stroke.points.length; i++) {
        const pt = stroke.points[i];
        ctx.lineTo(pt.x * width, pt.y * height);
      }
    }
    ctx.stroke();
    ctx.restore();
  }
}

function drawTextLayer(
  ctx: CanvasRenderingContext2D,
  layer: StudioTextLayer,
  width: number,
  height: number
): void {
  const text = layer.text.trim();
  if (!text) return;
  const scaleFactor = width / 512;
  const fontPx = Math.max(12, Math.round(layer.fontSize * scaleFactor));
  const family =
    layer.fontFamily === "serif"
      ? "Georgia, serif"
      : layer.fontFamily === "mono"
        ? "ui-monospace, SFMono-Regular, Menlo, monospace"
        : "Inter, system-ui, -apple-system, sans-serif";

  ctx.save();
  ctx.translate(layer.x * width, layer.y * height);
  ctx.rotate((layer.rotation * Math.PI) / 180);
  ctx.scale(layer.scale, layer.scale);
  ctx.globalAlpha = layer.opacity;
  ctx.font = `${layer.bold ? "700" : "500"} ${fontPx}px ${family}`;
  ctx.textAlign = layer.align;
  ctx.textBaseline = "middle";

  const lines = text.split("\n");
  const lineHeight = fontPx * 1.25;
  const maxWidth = Math.max(...lines.map((line) => ctx.measureText(line).width), fontPx);
  const boxH = lines.length * lineHeight;
  const padX = fontPx * 0.45;
  const padY = fontPx * 0.25;

  if (layer.bgColor) {
    const boxW = maxWidth + padX * 2;
    const totalH = boxH + padY * 2;
    const bx = layer.align === "left" ? -padX : layer.align === "right" ? -maxWidth - padX : -boxW / 2;
    const by = -totalH / 2;
    const r = Math.min(18 * scaleFactor, totalH / 3);
    ctx.fillStyle = layer.bgColor;
    ctx.beginPath();
    ctx.moveTo(bx + r, by);
    ctx.lineTo(bx + boxW - r, by);
    ctx.quadraticCurveTo(bx + boxW, by, bx + boxW, by + r);
    ctx.lineTo(bx + boxW, by + totalH - r);
    ctx.quadraticCurveTo(bx + boxW, by + totalH, bx + boxW - r, by + totalH);
    ctx.lineTo(bx + r, by + totalH);
    ctx.quadraticCurveTo(bx, by + totalH, bx, by + totalH - r);
    ctx.lineTo(bx, by + r);
    ctx.quadraticCurveTo(bx, by, bx + r, by);
    ctx.closePath();
    ctx.fill();
  }

  lines.forEach((line, index) => {
    const ly = -boxH / 2 + lineHeight * (index + 0.5);
    if (layer.strokeColor) {
      ctx.lineWidth = Math.max(2, fontPx * 0.14);
      ctx.lineJoin = "round";
      ctx.strokeStyle = layer.strokeColor;
      ctx.strokeText(line, 0, ly);
    }
    ctx.fillStyle = layer.color;
    ctx.fillText(line, 0, ly);
  });

  ctx.restore();
}

function drawImageOrStickerLayer(
  ctx: CanvasRenderingContext2D,
  layer: StudioImageLayer | StudioStickerLayer,
  imageMap: Map<string, HTMLImageElement>,
  width: number,
  height: number
): void {
  ctx.save();
  ctx.translate(layer.x * width, layer.y * height);
  ctx.rotate((layer.rotation * Math.PI) / 180);
  const sx = layer.type === "image" && layer.flipH ? -layer.scale : layer.scale;
  const sy = layer.type === "image" && layer.flipV ? -layer.scale : layer.scale;
  ctx.scale(sx, sy);
  ctx.globalAlpha = layer.opacity;

  if (layer.type === "sticker" && layer.emoji && !layer.src) {
    const emojiPx = Math.round(Math.min(width, height) * 0.24);
    ctx.font = `${emojiPx}px "Apple Color Emoji", "Segoe UI Emoji", "Noto Color Emoji", sans-serif`;
    ctx.textAlign = "center";
    ctx.textBaseline = "middle";
    ctx.fillText(layer.emoji, 0, 0);
  } else if (layer.src) {
    const img = imageMap.get(layer.src);
    if (img && img.naturalWidth > 0 && img.naturalHeight > 0) {
      const targetMax = Math.min(width, height) * 0.45;
      const ratio = img.naturalWidth / img.naturalHeight;
      const drawW = ratio >= 1 ? targetMax : targetMax * ratio;
      const drawH = ratio >= 1 ? targetMax / ratio : targetMax;
      ctx.drawImage(img, -drawW / 2, -drawH / 2, drawW, drawH);
    }
  }
  ctx.restore();
}

function renderStickerOutlineAndShadow(
  subjectCanvas: HTMLCanvasElement,
  borderWidth: number,
  borderColor: string,
  shadow: boolean
): HTMLCanvasElement {
  const out = document.createElement("canvas");
  out.width = subjectCanvas.width;
  out.height = subjectCanvas.height;
  const ctx = out.getContext("2d");
  if (!ctx) return subjectCanvas;

  if (borderWidth > 0) {
    // Build a tinted silhouette from subject alpha
    const silhouette = document.createElement("canvas");
    silhouette.width = subjectCanvas.width;
    silhouette.height = subjectCanvas.height;
    const sCtx = silhouette.getContext("2d");
    if (sCtx) {
      sCtx.drawImage(subjectCanvas, 0, 0);
      sCtx.globalCompositeOperation = "source-in";
      sCtx.fillStyle = borderColor;
      sCtx.fillRect(0, 0, silhouette.width, silhouette.height);

      const scale = subjectCanvas.width / 512;
      const r = Math.max(1, Math.round(borderWidth * scale));
      const steps = 16;
      ctx.save();
      if (shadow) {
        ctx.shadowColor = "rgba(0,0,0,0.42)";
        ctx.shadowBlur = Math.max(4, Math.round(10 * scale));
        ctx.shadowOffsetY = Math.max(2, Math.round(4 * scale));
      }
      for (let i = 0; i < steps; i++) {
        const angle = (Math.PI * 2 * i) / steps;
        ctx.drawImage(silhouette, Math.cos(angle) * r, Math.sin(angle) * r);
      }
      ctx.restore();
    }
  } else if (shadow) {
    const scale = subjectCanvas.width / 512;
    ctx.save();
    ctx.shadowColor = "rgba(0,0,0,0.42)";
    ctx.shadowBlur = Math.max(4, Math.round(10 * scale));
    ctx.shadowOffsetY = Math.max(2, Math.round(4 * scale));
    ctx.drawImage(subjectCanvas, 0, 0);
    ctx.restore();
    return out;
  }

  ctx.drawImage(subjectCanvas, 0, 0);
  return out;
}

export async function renderStudioDocumentToCanvas(
  doc: StudioDocumentState,
  targetCanvas: HTMLCanvasElement,
  options?: {
    previewMaxSide?: number;
    selectedLayerId?: string | null;
    forceOpaqueBg?: boolean;
    imageCache?: Map<string, HTMLImageElement>;
  }
): Promise<{ width: number; height: number; hasTransparency: boolean }> {
  const fullSize = computeStudioCanvasSize(doc);
  let width = fullSize.width;
  let height = fullSize.height;

  if (options?.previewMaxSide && Math.max(width, height) > options.previewMaxSide) {
    const scale = options.previewMaxSide / Math.max(width, height);
    width = Math.max(64, Math.round(width * scale));
    height = Math.max(64, Math.round(height * scale));
  }

  targetCanvas.width = width;
  targetCanvas.height = height;
  const ctx = targetCanvas.getContext("2d", { willReadFrequently: true });
  if (!ctx) return { width, height, hasTransparency: false };

  ctx.clearRect(0, 0, width, height);

  const imageMap = options?.imageCache ?? new Map<string, HTMLImageElement>();
  const srcsToLoad = new Set<string>();
  if (doc.baseImageSrc) srcsToLoad.add(doc.baseImageSrc);
  for (const layer of doc.layers) {
    if ((layer.type === "image" || layer.type === "sticker") && layer.src) {
      srcsToLoad.add(layer.src);
    }
  }
  await Promise.all(
    Array.from(srcsToLoad).map(async (src) => {
      if (imageMap.has(src)) return;
      try {
        const img = await loadHtmlImage(src);
        imageMap.set(src, img);
      } catch {
        // Ignore broken secondary image gracefully while rendering other layers
      }
    })
  );

  const opaqueOutput = options?.forceOpaqueBg || doc.canvasBgMode === "solid";
  if (opaqueOutput) {
    ctx.fillStyle = doc.canvasBgColor || "#111827";
    ctx.fillRect(0, 0, width, height);
  }

  // Render base image on an isolated subject canvas so cutout/bg-remove/eraser/border only affect the subject
  if (doc.baseImageSrc) {
    const baseImg = imageMap.get(doc.baseImageSrc);
    if (baseImg && baseImg.naturalWidth > 0 && baseImg.naturalHeight > 0) {
      const subjectCanvas = document.createElement("canvas");
      subjectCanvas.width = width;
      subjectCanvas.height = height;
      const sCtx = subjectCanvas.getContext("2d", { willReadFrequently: true });
      if (sCtx) {
        const borderInset = doc.stickerBorderWidth > 0 ? Math.round((doc.stickerBorderWidth + 4) * (width / 512)) : 0;
        const innerW = Math.max(32, width - borderInset * 2);
        const innerH = Math.max(32, height - borderInset * 2);

        // First orient the image with rotation90 & flips onto an oriented canvas
        const swapped = doc.rotation90 === 90 || doc.rotation90 === 270;
        const orientedW = swapped ? baseImg.naturalHeight : baseImg.naturalWidth;
        const orientedH = swapped ? baseImg.naturalWidth : baseImg.naturalHeight;
        const orientedCanvas = document.createElement("canvas");
        orientedCanvas.width = orientedW;
        orientedCanvas.height = orientedH;
        const oCtx = orientedCanvas.getContext("2d");
        if (oCtx) {
          oCtx.translate(orientedW / 2, orientedH / 2);
          oCtx.rotate((doc.rotation90 * Math.PI) / 180);
          oCtx.scale(doc.flipH ? -1 : 1, doc.flipV ? -1 : 1);
          oCtx.drawImage(baseImg, -baseImg.naturalWidth / 2, -baseImg.naturalHeight / 2);
        }

        // Crop from oriented canvas
        const sx = Math.max(0, Math.floor(doc.crop.x * orientedW));
        const sy = Math.max(0, Math.floor(doc.crop.y * orientedH));
        const sw = Math.max(1, Math.min(orientedW - sx, Math.round(doc.crop.width * orientedW)));
        const sh = Math.max(1, Math.min(orientedH - sy, Math.round(doc.crop.height * orientedH)));

        sCtx.save();
        if (doc.adjustments.blur > 0) {
          const blurPx = (doc.adjustments.blur / 100) * 10 * (width / 512);
          sCtx.filter = `blur(${blurPx.toFixed(2)}px)`;
        }
        sCtx.translate(width / 2, height / 2);
        if (doc.fineRotation !== 0) {
          sCtx.rotate((doc.fineRotation * Math.PI) / 180);
        }
        // Fit cropped image cleanly inside innerW x innerH
        const cropRatio = sw / sh;
        const targetRatio = innerW / innerH;
        let drawW = innerW;
        let drawH = innerH;
        if (doc.mode === "sticker") {
          if (cropRatio > targetRatio) {
            drawH = innerW / cropRatio;
          } else {
            drawW = innerH * cropRatio;
          }
        }
        sCtx.drawImage(orientedCanvas, sx, sy, sw, sh, -drawW / 2, -drawH / 2, drawW, drawH);
        sCtx.restore();

        // Pixel pipeline: color matrix + sharpness + background removal
        const needsPixels =
          doc.filterId !== "original" ||
          doc.adjustments.brightness !== 0 ||
          doc.adjustments.contrast !== 0 ||
          doc.adjustments.saturation !== 0 ||
          doc.adjustments.warmth !== 0 ||
          doc.adjustments.opacity !== 100 ||
          doc.adjustments.sharpness > 0 ||
          doc.bgRemoveEnabled;

        if (needsPixels) {
          const imgData = sCtx.getImageData(0, 0, width, height);
          const matrix = composeStudioColorMatrix(doc.filterId, doc.adjustments);
          applyColorMatrixToRgba(imgData.data, matrix);
          if (doc.adjustments.sharpness > 0) {
            applySharpenFilter(imgData.data, width, height, doc.adjustments.sharpness);
          }
          if (doc.bgRemoveEnabled) {
            applyChromaKeyAlpha(imgData.data, doc.bgRemoveColor, doc.bgRemoveTolerance);
          }
          sCtx.putImageData(imgData, 0, 0);
        }

        // Cutout shape mask
        if (doc.cutoutShape !== "none") {
          sCtx.save();
          sCtx.globalCompositeOperation = "destination-in";
          buildCutoutPath(sCtx, doc.cutoutShape, width, height, borderInset);
          sCtx.fillStyle = "#000000";
          sCtx.fill();
          sCtx.restore();
        }

        // Manual alpha eraser strokes apply directly to the subject cutout
        drawStrokesOnContext(sCtx, doc.strokes, width, height, "eraser");

        const finalSubject =
          doc.stickerBorderWidth > 0 || doc.stickerShadow
            ? renderStickerOutlineAndShadow(
                subjectCanvas,
                doc.stickerBorderWidth,
                doc.stickerBorderColor,
                doc.stickerShadow
              )
            : subjectCanvas;

        ctx.drawImage(finalSubject, 0, 0);
      }
    }
  }

  // Composition layers (z-order)
  for (const layer of doc.layers) {
    if (!layer.visible) continue;
    if (layer.type === "text") {
      drawTextLayer(ctx, layer, width, height);
    } else {
      drawImageOrStickerLayer(ctx, layer, imageMap, width, height);
    }
  }

  // Paint strokes (pen & highlighter)
  drawStrokesOnContext(ctx, doc.strokes, width, height, "paint");

  // Optional selection bounding cue in preview mode only
  if (options?.selectedLayerId) {
    const selected = doc.layers.find((l) => l.id === options.selectedLayerId && l.visible);
    if (selected) {
      ctx.save();
      ctx.translate(selected.x * width, selected.y * height);
      ctx.rotate((selected.rotation * Math.PI) / 180);
      ctx.strokeStyle = "#EF4444";
      ctx.lineWidth = Math.max(2, width / 220);
      ctx.setLineDash([6, 4]);
      const box = Math.round(Math.min(width, height) * 0.28 * selected.scale);
      ctx.strokeRect(-box / 2, -box / 2, box, box);
      ctx.restore();
    }
  }

  const hasTransparency = !opaqueOutput;
  return { width, height, hasTransparency };
}

export interface StudioExportOutput {
  blob: Blob;
  dataUrl: string;
  width: number;
  height: number;
  mimeType: StudioExportMimeType;
  fileSize: number;
  hasTransparency: boolean;
}

export async function exportStudioDocument(
  doc: StudioDocumentState,
  overrideFormat?: StudioExportMimeType,
  imageCache?: Map<string, HTMLImageElement>
): Promise<StudioExportOutput> {
  const mimeType: StudioExportMimeType = overrideFormat ?? doc.exportFormat;
  const exportCanvas = document.createElement("canvas");
  const { width, height, hasTransparency } = await renderStudioDocumentToCanvas(doc, exportCanvas, {
    forceOpaqueBg: mimeType === "image/jpeg",
    imageCache,
  });

  const quality = mimeType === "image/png" ? undefined : Math.max(0.6, Math.min(1, doc.exportQuality / 100));

  const blob: Blob = await new Promise((resolve, reject) => {
    exportCanvas.toBlob(
      (b) => {
        if (b) resolve(b);
        else reject(new Error("Falha ao exportar a imagem do estúdio"));
      },
      mimeType,
      quality
    );
  });

  const dataUrl: string = await new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result || ""));
    reader.onerror = () => reject(new Error("Falha ao codificar a imagem exportada"));
    reader.readAsDataURL(blob);
  });

  return {
    blob,
    dataUrl,
    width,
    height,
    mimeType,
    fileSize: blob.size,
    hasTransparency: mimeType !== "image/jpeg" && hasTransparency,
  };
}

export async function sampleCornerColorFromImage(src: string): Promise<string> {
  const img = await loadHtmlImage(src);
  const canvas = document.createElement("canvas");
  canvas.width = 16;
  canvas.height = 16;
  const ctx = canvas.getContext("2d");
  if (!ctx) return "#FFFFFF";
  ctx.drawImage(img, 0, 0, 16, 16);
  const corners = [
    ctx.getImageData(0, 0, 1, 1).data,
    ctx.getImageData(15, 0, 1, 1).data,
    ctx.getImageData(0, 15, 1, 1).data,
    ctx.getImageData(15, 15, 1, 1).data,
  ];
  let r = 0;
  let g = 0;
  let b = 0;
  for (const c of corners) {
    r += c[0];
    g += c[1];
    b += c[2];
  }
  return rgbToHex(r / 4, g / 4, b / 4);
}
