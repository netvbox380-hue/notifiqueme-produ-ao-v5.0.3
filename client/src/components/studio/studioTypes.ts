import {
  DEFAULT_STUDIO_ADJUSTMENTS,
  FULL_CROP_RECT,
  STUDIO_LIMITS,
  type StudioAdjustments,
  type StudioAspectRatioId,
  type StudioCropRect,
  type StudioCutoutShape,
  type StudioExportMimeType,
  type StudioFilterId,
  type StudioResizePresetId,
} from "@shared/imageStudio";

export type StudioMode = "photo" | "sticker" | "compose";

export interface StudioPoint {
  x: number; // normalized 0..1
  y: number; // normalized 0..1
}

export interface StudioStroke {
  id: string;
  tool: "pen" | "highlighter" | "eraser";
  color: string;
  size: number; // px relative to 512px reference width
  opacity: number; // 0.1..1
  points: StudioPoint[];
}

export interface StudioLayerBase {
  id: string;
  name: string;
  x: number; // center normalized 0..1
  y: number; // center normalized 0..1
  scale: number; // 0.1..3.0
  rotation: number; // degrees -180..180
  opacity: number; // 0.1..1
  visible: boolean;
  locked: boolean;
}

export interface StudioImageLayer extends StudioLayerBase {
  type: "image";
  src: string;
  flipH: boolean;
  flipV: boolean;
}

export interface StudioStickerLayer extends StudioLayerBase {
  type: "sticker";
  src?: string;
  emoji?: string;
  stickerId?: number;
}

export interface StudioTextLayer extends StudioLayerBase {
  type: "text";
  text: string;
  fontFamily: "sans" | "serif" | "mono";
  bold: boolean;
  fontSize: number; // px relative to 512px reference width
  color: string;
  bgColor: string | null;
  strokeColor: string | null;
  align: "left" | "center" | "right";
}

export type StudioLayer = StudioImageLayer | StudioStickerLayer | StudioTextLayer;

export interface StudioDocumentState {
  mode: StudioMode;
  baseImageSrc: string | null;
  baseImageWidth: number;
  baseImageHeight: number;
  originalImageSrc: string | null;
  canvasBgMode: "transparent" | "solid";
  canvasBgColor: string;
  aspectRatio: StudioAspectRatioId;
  crop: StudioCropRect;
  rotation90: 0 | 90 | 180 | 270;
  fineRotation: number;
  flipH: boolean;
  flipV: boolean;
  resizePreset: StudioResizePresetId;
  customWidth: number;
  customHeight: number;
  lockAspect: boolean;
  filterId: StudioFilterId;
  adjustments: StudioAdjustments;
  cutoutShape: StudioCutoutShape;
  bgRemoveEnabled: boolean;
  bgRemoveColor: string;
  bgRemoveTolerance: number; // 0..100
  stickerBorderWidth: number; // 0..24
  stickerBorderColor: string;
  stickerShadow: boolean;
  layers: StudioLayer[];
  strokes: StudioStroke[];
  exportFormat: StudioExportMimeType;
  exportQuality: number; // 60..100
}

export interface StudioHistoryState {
  past: StudioDocumentState[];
  present: StudioDocumentState;
  future: StudioDocumentState[];
}

export function createStudioId(prefix: string): string {
  return `${prefix}-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 7)}`;
}

export function createInitialStudioDocument(mode: StudioMode = "photo"): StudioDocumentState {
  const isSticker = mode === "sticker";
  return {
    mode,
    baseImageSrc: null,
    baseImageWidth: isSticker ? 512 : 1080,
    baseImageHeight: isSticker ? 512 : 1080,
    originalImageSrc: null,
    canvasBgMode: isSticker || mode === "compose" ? "transparent" : "solid",
    canvasBgColor: "#111827",
    aspectRatio: isSticker ? "1:1" : "free",
    crop: { ...FULL_CROP_RECT },
    rotation90: 0,
    fineRotation: 0,
    flipH: false,
    flipV: false,
    resizePreset: isSticker ? "512" : "original",
    customWidth: isSticker ? 512 : 1080,
    customHeight: isSticker ? 512 : 1080,
    lockAspect: true,
    filterId: "original",
    adjustments: { ...DEFAULT_STUDIO_ADJUSTMENTS },
    cutoutShape: "none",
    bgRemoveEnabled: false,
    bgRemoveColor: "#FFFFFF",
    bgRemoveTolerance: 28,
    stickerBorderWidth: isSticker ? 8 : 0,
    stickerBorderColor: "#FFFFFF",
    stickerShadow: isSticker,
    layers: [],
    strokes: [],
    exportFormat: isSticker ? "image/png" : "image/png",
    exportQuality: 92,
  };
}

export function cloneStudioDoc(doc: StudioDocumentState): StudioDocumentState {
  return {
    ...doc,
    crop: { ...doc.crop },
    adjustments: { ...doc.adjustments },
    layers: doc.layers.map((layer) => ({ ...layer })),
    strokes: doc.strokes.map((stroke) => ({
      ...stroke,
      points: stroke.points.map((pt) => ({ ...pt })),
    })),
  };
}

export function createStudioHistory(initial: StudioDocumentState): StudioHistoryState {
  return {
    past: [],
    present: cloneStudioDoc(initial),
    future: [],
  };
}

export function pushStudioHistory(
  history: StudioHistoryState,
  next: StudioDocumentState
): StudioHistoryState {
  const past = [...history.past, cloneStudioDoc(history.present)].slice(-STUDIO_LIMITS.maxHistorySteps);
  return {
    past,
    present: cloneStudioDoc(next),
    future: [],
  };
}

export function undoStudioHistory(history: StudioHistoryState): StudioHistoryState {
  if (!history.past.length) return history;
  const previous = history.past[history.past.length - 1];
  return {
    past: history.past.slice(0, -1),
    present: cloneStudioDoc(previous),
    future: [cloneStudioDoc(history.present), ...history.future].slice(0, STUDIO_LIMITS.maxHistorySteps),
  };
}

export function redoStudioHistory(history: StudioHistoryState): StudioHistoryState {
  if (!history.future.length) return history;
  const [next, ...rest] = history.future;
  return {
    past: [...history.past, cloneStudioDoc(history.present)].slice(-STUDIO_LIMITS.maxHistorySteps),
    present: cloneStudioDoc(next),
    future: rest,
  };
}

export function reorderStudioLayer(
  layers: StudioLayer[],
  layerId: string,
  direction: "up" | "down" | "front" | "back"
): StudioLayer[] {
  const idx = layers.findIndex((l) => l.id === layerId);
  if (idx < 0) return layers;
  const copy = [...layers];
  const [item] = copy.splice(idx, 1);
  if (direction === "front") {
    copy.push(item);
  } else if (direction === "back") {
    copy.unshift(item);
  } else if (direction === "up") {
    copy.splice(Math.min(copy.length, idx + 1), 0, item);
  } else {
    copy.splice(Math.max(0, idx - 1), 0, item);
  }
  return copy;
}

export function duplicateStudioLayer(layers: StudioLayer[], layerId: string): {
  layers: StudioLayer[];
  duplicatedId: string | null;
} {
  if (layers.length >= STUDIO_LIMITS.maxLayers) {
    return { layers, duplicatedId: null };
  }
  const source = layers.find((l) => l.id === layerId);
  if (!source) return { layers, duplicatedId: null };
  const newId = createStudioId(source.type);
  const copy: StudioLayer = {
    ...source,
    id: newId,
    name: `${source.name} (cópia)`,
    x: Math.min(0.92, source.x + 0.05),
    y: Math.min(0.92, source.y + 0.05),
    locked: false,
  };
  return {
    layers: [...layers, copy],
    duplicatedId: newId,
  };
}
