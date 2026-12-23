import React, { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  Brush,
  Check,
  Circle,
  Crop,
  FlipHorizontal2,
  FlipVertical2,
  Minus,
  MoveRight,
  Plus,
  Redo2,
  RotateCcw,
  RotateCw,
  Shapes,
  Smile,
  Sparkles,
  Square,
  Trash2,
  Type,
  Undo2,
  X,
} from "lucide-react";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import {
  EDITOR_COLORS,
  FULL_RECT,
  QUICK_EMOJIS,
  clampRect,
  computeCropRectForRatio,
  createInitialWebEditorState,
  exportEditedImageFile,
  isFullRect,
  isWebEditorStateModified,
  makeLayerId,
  renderEditedCanvas,
  renderStickerPngData,
  rotateArrowPoints,
  type CropRatio,
  type DrawMode,
  type NormalizedRect,
  type ShapeKind,
  type StickerCutoutMode,
  type WebEditorState,
  type WebShapeLayer,
  type WebStampLayer,
  type WebStrokeLayer,
  type WebTextLayer,
} from "@/lib/imageEditorUtils";

export type SimpleImageEditOptions = {
  replaceIndex?: number;
  isEdited?: boolean;
  originalUrl?: string;
};

export interface SimplePersonalStickerRef {
  id: number;
  name: string;
  category: string;
  mediaUrl: string;
}

export interface SaveStickerPayload {
  name: string;
  category: string;
  mimeType: "image/png";
  fileData: string;
  hasTransparency: boolean;
}

type ToolTab = "select" | "crop" | "transform" | "text" | "shapes" | "draw" | "stickers" | "make-sticker";

type HistoryEntry = {
  past: WebEditorState[];
  present: WebEditorState;
  future: WebEditorState[];
};

const MAX_HISTORY = 30;

function makeHistory(initial?: WebEditorState): HistoryEntry {
  return {
    past: [],
    present: initial ?? createInitialWebEditorState(),
    future: [],
  };
}

function pushHistory(entry: HistoryEntry, next: WebEditorState): HistoryEntry {
  return {
    past: [...entry.past.slice(-(MAX_HISTORY - 1)), entry.present],
    present: next,
    future: [],
  };
}

function undoHistory(entry: HistoryEntry): HistoryEntry {
  if (entry.past.length === 0) return entry;
  const previous = entry.past[entry.past.length - 1];
  return {
    past: entry.past.slice(0, -1),
    present: previous,
    future: [entry.present, ...entry.future].slice(0, MAX_HISTORY),
  };
}

function redoHistory(entry: HistoryEntry): HistoryEntry {
  if (entry.future.length === 0) return entry;
  const next = entry.future[0];
  return {
    past: [...entry.past, entry.present].slice(-MAX_HISTORY),
    present: next,
    future: entry.future.slice(1),
  };
}

type CropHandle =
  | "none"
  | "center"
  | "tl"
  | "tr"
  | "bl"
  | "br"
  | "top"
  | "bottom"
  | "left"
  | "right";

type DragState =
  | { kind: "none" }
  | { kind: "text"; id: string; startX: number; startY: number; origX: number; origY: number }
  | { kind: "stamp"; id: string; startX: number; startY: number; origX: number; origY: number }
  | {
      kind: "shape";
      id: string;
      part: "body" | "start" | "end";
      startX: number;
      startY: number;
      orig: WebShapeLayer;
    }
  | { kind: "crop"; handle: CropHandle; startX: number; startY: number; orig: NormalizedRect }
  | { kind: "draw"; stroke: WebStrokeLayer };

const CHECKERBOARD_STYLE: React.CSSProperties = {
  backgroundImage:
    "linear-gradient(45deg, rgba(148,163,184,0.22) 25%, transparent 25%), linear-gradient(-45deg, rgba(148,163,184,0.22) 25%, transparent 25%), linear-gradient(45deg, transparent 75%, rgba(148,163,184,0.22) 75%), linear-gradient(-45deg, transparent 75%, rgba(148,163,184,0.22) 75%)",
  backgroundSize: "14px 14px",
  backgroundPosition: "0 0, 0 7px, 7px -7px, -7px 0px",
};

const CROP_PRESETS: Array<{ id: CropRatio; label: string }> = [
  { id: "free", label: "Livre" },
  { id: "1:1", label: "1:1" },
  { id: "4:5", label: "4:5" },
  { id: "4:3", label: "4:3" },
  { id: "16:9", label: "16:9" },
  { id: "9:16", label: "9:16" },
];

function hitTestCropHandle(
  px: number,
  py: number,
  crop: NormalizedRect,
  w: number,
  h: number
): CropHandle {
  const lx = crop.left * w;
  const rx = crop.right * w;
  const ty = crop.top * h;
  const by = crop.bottom * h;
  const r = 20;

  if (Math.hypot(px - lx, py - ty) <= r) return "tl";
  if (Math.hypot(px - rx, py - ty) <= r) return "tr";
  if (Math.hypot(px - lx, py - by) <= r) return "bl";
  if (Math.hypot(px - rx, py - by) <= r) return "br";
  if (px >= lx && px <= rx && Math.abs(py - ty) <= r * 0.7) return "top";
  if (px >= lx && px <= rx && Math.abs(py - by) <= r * 0.7) return "bottom";
  if (py >= ty && py <= by && Math.abs(px - lx) <= r * 0.7) return "left";
  if (py >= ty && py <= by && Math.abs(px - rx) <= r * 0.7) return "right";
  if (px >= lx && px <= rx && py >= ty && py <= by) return "center";
  return "none";
}

function dragCropRect(
  orig: NormalizedRect,
  handle: CropHandle,
  dx: number,
  dy: number
): NormalizedRect {
  const minSize = 0.1;
  let { left, top, right, bottom } = orig;
  if (handle === "center") {
    const w = right - left;
    const h = bottom - top;
    left = Math.max(0, Math.min(1 - w, left + dx));
    top = Math.max(0, Math.min(1 - h, top + dy));
    return { left, top, right: left + w, bottom: top + h };
  }
  if (handle === "tl" || handle === "left" || handle === "bl") {
    left = Math.max(0, Math.min(right - minSize, left + dx));
  }
  if (handle === "tr" || handle === "right" || handle === "br") {
    right = Math.min(1, Math.max(left + minSize, right + dx));
  }
  if (handle === "tl" || handle === "top" || handle === "tr") {
    top = Math.max(0, Math.min(bottom - minSize, top + dy));
  }
  if (handle === "bl" || handle === "bottom" || handle === "br") {
    bottom = Math.min(1, Math.max(top + minSize, bottom + dy));
  }
  return clampRect({ left, top, right, bottom });
}

function distToSegment(px: number, py: number, ax: number, ay: number, bx: number, by: number) {
  const abx = bx - ax;
  const aby = by - ay;
  const l2 = abx * abx + aby * aby;
  if (l2 <= 1e-6) return Math.hypot(px - ax, py - ay);
  const t = Math.max(0, Math.min(1, ((px - ax) * abx + (py - ay) * aby) / l2));
  return Math.hypot(px - (ax + t * abx), py - (ay + t * aby));
}

function loadHtmlImage(src: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const img = new Image();
    img.crossOrigin = "anonymous";
    img.onload = () => resolve(img);
    img.onerror = () => reject(new Error("Não foi possível carregar a imagem."));
    img.src = src;
  });
}

export function SimpleImageEditorModal({
  file,
  files,
  onOpenChange,
  onConfirm,
  onConfirmBatch,
  replaceIndex,
  personalStickers = [],
  onSaveAsSticker,
  initialMode = "editor",
}: {
  file?: File | null;
  files?: File[];
  onOpenChange: (open: boolean) => void;
  onConfirm: (file: File, options: SimpleImageEditOptions) => Promise<void> | void;
  onConfirmBatch?: (items: Array<{ file: File; options: SimpleImageEditOptions }>) => Promise<void> | void;
  replaceIndex?: number;
  personalStickers?: SimplePersonalStickerRef[];
  onSaveAsSticker?: (input: SaveStickerPayload) => Promise<void> | void;
  initialMode?: "editor" | "sticker";
}) {
  const sourceList = useMemo(() => {
    if (files && files.length > 0) return files;
    if (file) return [file];
    return [];
  }, [file, files]);

  const isOpen = sourceList.length > 0;

  const [queue, setQueue] = useState<File[]>([]);
  const [thumbUrls, setThumbUrls] = useState<string[]>([]);
  const [activeIndex, setActiveIndex] = useState(0);
  const [historyByIndex, setHistoryByIndex] = useState<Record<number, HistoryEntry>>({});
  const [activeTool, setActiveTool] = useState<ToolTab>("select");

  // Drawing / style controls
  const [activeColor, setActiveColor] = useState<string>("#00E676");
  const [drawMode, setDrawMode] = useState<DrawMode>("pen");
  const [strokeWidth, setStrokeWidth] = useState<number>(6);
  const [shapeFilled, setShapeFilled] = useState<boolean>(true);

  // Selection controls
  const [selectedTextId, setSelectedTextId] = useState<string | null>(null);
  const [selectedShapeId, setSelectedShapeId] = useState<string | null>(null);
  const [selectedStampId, setSelectedStampId] = useState<string | null>(null);
  const [textDraft, setTextDraft] = useState("");

  // Working crop rect while in crop tab
  const [draftCropRect, setDraftCropRect] = useState<NormalizedRect>({ ...FULL_RECT });
  const [draftCropRatio, setDraftCropRatio] = useState<CropRatio>("free");

  // Sticker creator controls
  const [stickerMode, setStickerMode] = useState<StickerCutoutMode>("auto");
  const [stickerTolerance, setStickerTolerance] = useState(36);
  const [stickerWhiteBorder, setStickerWhiteBorder] = useState(true);
  const [stickerName, setStickerName] = useState("");
  const [stickerCategory, setStickerCategory] = useState("geral");
  const [stickerPreviewUrl, setStickerPreviewUrl] = useState("");
  const [stickerBusy, setStickerBusy] = useState(false);

  // Async image loading & canvas rendering
  const [loadedImg, setLoadedImg] = useState<HTMLImageElement | null>(null);
  const [stickerImgMap, setStickerImgMap] = useState<Map<string, HTMLImageElement>>(() => new Map());
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const containerRef = useRef<HTMLDivElement | null>(null);
  const dragRef = useRef<DragState>({ kind: "none" });
  const stickerBlobUrlsRef = useRef<string[]>([]);
  const [liveStroke, setLiveStroke] = useState<WebStrokeLayer | null>(null);
  const [canvasSize, setCanvasSize] = useState<{ w: number; h: number }>({ w: 0, h: 0 });

  // Reset queue when modal opens with a new list
  const queueSignature = useMemo(
    () => sourceList.map((f) => `${f.name}:${f.size}:${f.lastModified}`).join("|"),
    [sourceList]
  );

  useEffect(() => {
    if (!isOpen) {
      setQueue([]);
      setActiveIndex(0);
      setHistoryByIndex({});
      setLoadedImg(null);
      setError("");
      setBusy(false);
      setStickerPreviewUrl("");
      return;
    }
    setQueue(sourceList);
    setActiveIndex(0);
    const initialMap: Record<number, HistoryEntry> = {};
    sourceList.forEach((_, idx) => {
      initialMap[idx] = makeHistory();
    });
    setHistoryByIndex(initialMap);
    setActiveTool(initialMode === "sticker" ? "make-sticker" : "select");
    setSelectedTextId(null);
    setSelectedShapeId(null);
    setSelectedStampId(null);
    setTextDraft("");
    setError("");
    setBusy(false);
    setStickerName(
      (sourceList[0]?.name || "figurinha").replace(/\.[^.]+$/, "").slice(0, 60) || "Figurinha"
    );
  }, [queueSignature, isOpen, initialMode]);

  // Manage object URLs for thumbnails and revoke properly on change/unmount
  useEffect(() => {
    if (!queue.length) {
      setThumbUrls([]);
      return;
    }
    const urls = queue.map((f) => URL.createObjectURL(f));
    setThumbUrls(urls);
    return () => {
      urls.forEach((u) => {
        try {
          URL.revokeObjectURL(u);
        } catch {}
      });
    };
  }, [queue]);

  // Load active image into HTMLImageElement
  const activeUrl = thumbUrls[activeIndex] || "";
  useEffect(() => {
    if (!activeUrl) {
      setLoadedImg(null);
      return;
    }
    let cancelled = false;
    loadHtmlImage(activeUrl)
      .then((img) => {
        if (!cancelled) {
          setLoadedImg(img);
          setError("");
        }
      })
      .catch(() => {
        if (!cancelled) setError("Não foi possível carregar a imagem selecionada.");
      });
    return () => {
      cancelled = true;
    };
  }, [activeUrl]);

  const activeHistory = historyByIndex[activeIndex] ?? makeHistory();
  const state = activeHistory.present;

  const commitState = useCallback(
    (next: WebEditorState) => {
      setHistoryByIndex((prev) => ({
        ...prev,
        [activeIndex]: pushHistory(prev[activeIndex] ?? makeHistory(), next),
      }));
    },
    [activeIndex]
  );

  // Sync draft crop rect when switching to crop tab or changing photo
  useEffect(() => {
    if (activeTool === "crop") {
      setDraftCropRatio(state.cropRatio);
      setDraftCropRect(
        isFullRect(state.cropRect)
          ? { left: 0.04, top: 0.04, right: 0.96, bottom: 0.96 }
          : { ...state.cropRect }
      );
    }
  }, [activeTool, activeIndex]);

  // Update sticker name suggestion when switching active photo
  useEffect(() => {
    const f = queue[activeIndex];
    if (f) {
      setStickerName(f.name.replace(/\.[^.]+$/, "").slice(0, 60) || "Figurinha");
    }
  }, [activeIndex, queue]);

  const clearStickerCache = useCallback(() => {
    for (const u of stickerBlobUrlsRef.current) {
      try {
        URL.revokeObjectURL(u);
      } catch {}
    }
    stickerBlobUrlsRef.current = [];
    setStickerImgMap(new Map());
  }, []);

  useEffect(() => {
    if (!isOpen) clearStickerCache();
  }, [isOpen, clearStickerCache]);

  useEffect(() => () => clearStickerCache(), [clearStickerCache]);

  // Preload personal sticker HTMLImageElement instances used as stamps or shown in preview
  const ensureStickerLoaded = useCallback(
    async (url: string) => {
      if (stickerImgMap.has(url)) return stickerImgMap.get(url);
      try {
        const res = await fetch(url, { credentials: "include" });
        if (!res.ok) return undefined;
        const blob = await res.blob();
        const objUrl = URL.createObjectURL(blob);
        stickerBlobUrlsRef.current.push(objUrl);
        const img = await loadHtmlImage(objUrl);
        setStickerImgMap((prev) => {
          const next = new Map(prev);
          next.set(url, img);
          return next;
        });
        return img;
      } catch {
        return undefined;
      }
    },
    [stickerImgMap]
  );

  // Compute rendered base preview canvas (image with rotation, flips, crop applied)
  const effectiveStateForPreview = useMemo<WebEditorState>(() => {
    // While actively inside Crop tab, display the full rotated+flipped image so user sees handles
    if (activeTool === "crop") {
      return {
        ...state,
        cropRect: { ...FULL_RECT },
        strokes: liveStroke ? [...state.strokes, liveStroke] : state.strokes,
      };
    }
    return {
      ...state,
      strokes: liveStroke ? [...state.strokes, liveStroke] : state.strokes,
    };
  }, [state, activeTool, liveStroke]);

  // Render preview onto the interactive canvas whenever state / image / selection changes
  useEffect(() => {
    const canvas = canvasRef.current;
    const container = containerRef.current;
    if (!canvas || !container || !loadedImg || activeTool === "make-sticker") return;

    const maxW = Math.max(240, container.clientWidth - 16);
    const maxH = Math.max(200, container.clientHeight - 16);

    const rendered = renderEditedCanvas(loadedImg, effectiveStateForPreview, stickerImgMap);
    const imgAspect = rendered.width / Math.max(1, rendered.height);
    let dw = maxW;
    let dh = dw / imgAspect;
    if (dh > maxH) {
      dh = maxH;
      dw = dh * imgAspect;
    }
    dw = Math.max(1, Math.round(dw));
    dh = Math.max(1, Math.round(dh));

    const dpr = Math.min(2, window.devicePixelRatio || 1);
    canvas.width = Math.round(dw * dpr);
    canvas.height = Math.round(dh * dpr);
    canvas.style.width = `${dw}px`;
    canvas.style.height = `${dh}px`;
    setCanvasSize({ w: dw, h: dh });

    const ctx = canvas.getContext("2d");
    if (!ctx) return;
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, dw, dh);
    ctx.drawImage(rendered, 0, 0, dw, dh);

    // Selection visual indicators (preview only, never exported)
    if (activeTool === "crop") {
      const lx = draftCropRect.left * dw;
      const ty = draftCropRect.top * dh;
      const rx = draftCropRect.right * dw;
      const by = draftCropRect.bottom * dh;

      ctx.save();
      ctx.fillStyle = "rgba(0,0,0,0.55)";
      ctx.fillRect(0, 0, dw, ty);
      ctx.fillRect(0, by, dw, dh - by);
      ctx.fillRect(0, ty, lx, by - ty);
      ctx.fillRect(rx, ty, dw - rx, by - ty);

      ctx.strokeStyle = "#FFFFFF";
      ctx.lineWidth = 2;
      ctx.strokeRect(lx, ty, rx - lx, by - ty);

      // Rule of thirds
      ctx.strokeStyle = "rgba(255,255,255,0.35)";
      ctx.lineWidth = 1;
      for (let i = 1; i <= 2; i++) {
        const gx = lx + ((rx - lx) * i) / 3;
        const gy = ty + ((by - ty) * i) / 3;
        ctx.beginPath();
        ctx.moveTo(gx, ty);
        ctx.lineTo(gx, by);
        ctx.moveTo(lx, gy);
        ctx.lineTo(rx, gy);
        ctx.stroke();
      }

      // Corner handles
      const handleSize = 10;
      ctx.fillStyle = "#00E5FF";
      [
        [lx, ty],
        [rx, ty],
        [lx, by],
        [rx, by],
      ].forEach(([hx, hy]) => {
        ctx.beginPath();
        ctx.arc(hx, hy, handleSize / 1.4, 0, Math.PI * 2);
        ctx.fill();
      });
      ctx.restore();
    } else {
      if (selectedTextId) {
        const t = state.texts.find((item) => item.id === selectedTextId);
        if (t) {
          ctx.save();
          ctx.strokeStyle = "#00E5FF";
          ctx.setLineDash([5, 4]);
          ctx.lineWidth = 1.5;
          ctx.beginPath();
          ctx.arc(t.x * dw, t.y * dh, 20, 0, Math.PI * 2);
          ctx.stroke();
          ctx.restore();
        }
      }
      if (selectedStampId) {
        const s = state.stamps.find((item) => item.id === selectedStampId);
        if (s) {
          const rad = (Math.min(dw, dh) * s.sizeFraction * s.scale) / 2 + 6;
          ctx.save();
          ctx.strokeStyle = "#00E5FF";
          ctx.setLineDash([5, 4]);
          ctx.lineWidth = 1.5;
          ctx.strokeRect(s.x * dw - rad, s.y * dh - rad, rad * 2, rad * 2);
          ctx.restore();
        }
      }
      if (selectedShapeId) {
        const sh = state.shapes.find((item) => item.id === selectedShapeId);
        if (sh) {
          ctx.save();
          ctx.fillStyle = "#00E5FF";
          ctx.strokeStyle = "#000000";
          ctx.lineWidth = 1.5;
          [
            [sh.startX * dw, sh.startY * dh],
            [sh.endX * dw, sh.endY * dh],
          ].forEach(([hx, hy]) => {
            ctx.beginPath();
            ctx.arc(hx, hy, 7, 0, Math.PI * 2);
            ctx.fill();
            ctx.stroke();
          });
          ctx.restore();
        }
      }
    }
  }, [
    loadedImg,
    effectiveStateForPreview,
    stickerImgMap,
    activeTool,
    draftCropRect,
    selectedTextId,
    selectedShapeId,
    selectedStampId,
    state.texts,
    state.shapes,
    state.stamps,
  ]);

  // Re-render live canvas on container resize
  useEffect(() => {
    const el = containerRef.current;
    if (!el || typeof ResizeObserver === "undefined") return;
    const obs = new ResizeObserver(() => {
      setCanvasSize((prev) => ({ w: prev.w === el.clientWidth ? prev.w : el.clientWidth, h: el.clientHeight }));
    });
    obs.observe(el);
    return () => obs.disconnect();
  }, [isOpen]);

  // Live 512x512 sticker cutout preview whenever in make-sticker tab
  useEffect(() => {
    if (activeTool !== "make-sticker" || !loadedImg) return;
    let cancelled = false;
    const timer = window.setTimeout(async () => {
      try {
        const baseCanvas = renderEditedCanvas(loadedImg, state, stickerImgMap);
        const result = await renderStickerPngData(baseCanvas, {
          mode: stickerMode,
          whiteBorder: stickerWhiteBorder,
          tolerance: stickerTolerance,
          outputSize: 512,
        });
        if (!cancelled) setStickerPreviewUrl(result.dataUrl);
      } catch (err) {
        if (!cancelled) {
          setError(err instanceof Error ? err.message : "Erro ao gerar prévia da figurinha.");
        }
      }
    }, 120);
    return () => {
      cancelled = true;
      window.clearTimeout(timer);
    };
  }, [activeTool, loadedImg, state, stickerImgMap, stickerMode, stickerTolerance, stickerWhiteBorder]);

  const getPointerCoords = (e: React.PointerEvent<HTMLCanvasElement>) => {
    const rect = e.currentTarget.getBoundingClientRect();
    const px = e.clientX - rect.left;
    const py = e.clientY - rect.top;
    const nx = Math.max(0, Math.min(1, px / Math.max(1, rect.width)));
    const ny = Math.max(0, Math.min(1, py / Math.max(1, rect.height)));
    return { px, py, nx, ny, w: Math.max(1, rect.width), h: Math.max(1, rect.height) };
  };

  const handlePointerDown = (e: React.PointerEvent<HTMLCanvasElement>) => {
    const { px, py, nx, ny, w, h } = getPointerCoords(e);
    e.currentTarget.setPointerCapture(e.pointerId);

    if (activeTool === "crop") {
      const handle = hitTestCropHandle(px, py, draftCropRect, w, h);
      if (handle !== "none") {
        dragRef.current = { kind: "crop", handle, startX: nx, startY: ny, orig: { ...draftCropRect } };
      }
      return;
    }

    if (activeTool === "draw") {
      const newStroke: WebStrokeLayer = {
        id: makeLayerId("stroke"),
        mode: drawMode,
        points: [{ x: nx, y: ny }],
        color: activeColor,
        strokeWidth,
      };
      dragRef.current = { kind: "draw", stroke: newStroke };
      setLiveStroke(newStroke);
      return;
    }

    // Hit-test text overlays (top-most first)
    for (let i = state.texts.length - 1; i >= 0; i--) {
      const t = state.texts[i];
      if (Math.hypot(px - t.x * w, py - t.y * h) <= 44) {
        setSelectedTextId(t.id);
        setSelectedShapeId(null);
        setSelectedStampId(null);
        setTextDraft(t.text);
        dragRef.current = { kind: "text", id: t.id, startX: nx, startY: ny, origX: t.x, origY: t.y };
        return;
      }
    }

    // Hit-test stamps (emojis & stickers)
    const minDim = Math.min(w, h);
    for (let i = state.stamps.length - 1; i >= 0; i--) {
      const s = state.stamps[i];
      const hitR = Math.max(28, (minDim * s.sizeFraction * s.scale) / 2);
      if (Math.hypot(px - s.x * w, py - s.y * h) <= hitR) {
        setSelectedStampId(s.id);
        setSelectedTextId(null);
        setSelectedShapeId(null);
        dragRef.current = { kind: "stamp", id: s.id, startX: nx, startY: ny, origX: s.x, origY: s.y };
        return;
      }
    }

    // Hit-test shapes (endpoints first, then body)
    for (let i = state.shapes.length - 1; i >= 0; i--) {
      const sh = state.shapes[i];
      if (Math.hypot(px - sh.endX * w, py - sh.endY * h) <= 20) {
        setSelectedShapeId(sh.id);
        setSelectedTextId(null);
        setSelectedStampId(null);
        dragRef.current = { kind: "shape", id: sh.id, part: "end", startX: nx, startY: ny, orig: { ...sh } };
        return;
      }
      if (Math.hypot(px - sh.startX * w, py - sh.startY * h) <= 20) {
        setSelectedShapeId(sh.id);
        setSelectedTextId(null);
        setSelectedStampId(null);
        dragRef.current = { kind: "shape", id: sh.id, part: "start", startX: nx, startY: ny, orig: { ...sh } };
        return;
      }
      const hitBody =
        sh.kind === "arrow"
          ? distToSegment(px, py, sh.startX * w, sh.startY * h, sh.endX * w, sh.endY * h) <= 18
          : sh.kind === "circle"
            ? Math.hypot(px - sh.startX * w, py - sh.startY * h) <=
              Math.hypot((sh.endX - sh.startX) * w, (sh.endY - sh.startY) * h) + 12
            : px >= Math.min(sh.startX, sh.endX) * w - 10 &&
              px <= Math.max(sh.startX, sh.endX) * w + 10 &&
              py >= Math.min(sh.startY, sh.endY) * h - 10 &&
              py <= Math.max(sh.startY, sh.endY) * h + 10;
      if (hitBody) {
        setSelectedShapeId(sh.id);
        setSelectedTextId(null);
        setSelectedStampId(null);
        dragRef.current = { kind: "shape", id: sh.id, part: "body", startX: nx, startY: ny, orig: { ...sh } };
        return;
      }
    }

    setSelectedTextId(null);
    setSelectedShapeId(null);
    setSelectedStampId(null);
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLCanvasElement>) => {
    const drag = dragRef.current;
    if (drag.kind === "none") return;
    const { nx, ny } = getPointerCoords(e);

    if (drag.kind === "crop") {
      setDraftCropRect(dragCropRect(drag.orig, drag.handle, nx - drag.startX, ny - drag.startY));
      return;
    }

    if (drag.kind === "draw") {
      const updated: WebStrokeLayer = {
        ...drag.stroke,
        points: [...drag.stroke.points, { x: nx, y: ny }],
      };
      drag.stroke = updated;
      setLiveStroke(updated);
      return;
    }

    const dx = nx - drag.startX;
    const dy = ny - drag.startY;
    setHistoryByIndex((prev) => {
      const cur = prev[activeIndex] ?? makeHistory();
      let nextPresent = cur.present;
      if (drag.kind === "text") {
        nextPresent = {
          ...cur.present,
          texts: cur.present.texts.map((t) =>
            t.id === drag.id
              ? {
                  ...t,
                  x: Math.max(0.02, Math.min(0.98, drag.origX + dx)),
                  y: Math.max(0.02, Math.min(0.98, drag.origY + dy)),
                }
              : t
          ),
        };
      } else if (drag.kind === "stamp") {
        nextPresent = {
          ...cur.present,
          stamps: cur.present.stamps.map((s) =>
            s.id === drag.id
              ? {
                  ...s,
                  x: Math.max(0.02, Math.min(0.98, drag.origX + dx)),
                  y: Math.max(0.02, Math.min(0.98, drag.origY + dy)),
                }
              : s
          ),
        };
      } else if (drag.kind === "shape") {
        nextPresent = {
          ...cur.present,
          shapes: cur.present.shapes.map((sh) => {
            if (sh.id !== drag.id) return sh;
            if (drag.part === "start") {
              return { ...sh, startX: drag.orig.startX + dx, startY: drag.orig.startY + dy };
            }
            if (drag.part === "end") {
              return { ...sh, endX: drag.orig.endX + dx, endY: drag.orig.endY + dy };
            }
            return {
              ...sh,
              startX: drag.orig.startX + dx,
              startY: drag.orig.startY + dy,
              endX: drag.orig.endX + dx,
              endY: drag.orig.endY + dy,
            };
          }),
        };
      }
      return { ...prev, [activeIndex]: { ...cur, present: nextPresent } };
    });
  };

  const handlePointerUp = () => {
    const drag = dragRef.current;
    dragRef.current = { kind: "none" };
    if (drag.kind === "draw") {
      setLiveStroke(null);
      if (drag.stroke.points.length > 0) {
        commitState({ ...state, strokes: [...state.strokes, drag.stroke] });
      }
    }
  };

  // Actions
  const handleAddOrUpdateText = (val: string) => {
    setTextDraft(val);
    if (selectedTextId && state.texts.some((t) => t.id === selectedTextId)) {
      if (!val.trim()) {
        commitState({ ...state, texts: state.texts.filter((t) => t.id !== selectedTextId) });
        setSelectedTextId(null);
      } else {
        commitState({
          ...state,
          texts: state.texts.map((t) => (t.id === selectedTextId ? { ...t, text: val } : t)),
        });
      }
    } else if (val.trim()) {
      const layer: WebTextLayer = {
        id: makeLayerId("text"),
        text: val,
        x: 0.5,
        y: 0.5,
        fontSize: 28,
        color: activeColor === "#121212" ? "#121212" : "#FFFFFF",
        outlineColor: activeColor === "#121212" ? "#FFFFFF" : "#000000",
        backgroundColor: null,
        bold: true,
        scale: 1,
        rotationDeg: 0,
      };
      commitState({ ...state, texts: [...state.texts, layer] });
      setSelectedTextId(layer.id);
    }
  };

  const handleAddNewText = () => {
    const content = textDraft.trim() || "Texto";
    const offset = (state.texts.length % 4) * 0.04;
    const layer: WebTextLayer = {
      id: makeLayerId("text"),
      text: content,
      x: Math.min(0.85, 0.5 + offset),
      y: Math.max(0.15, 0.5 - offset),
      fontSize: 28,
      color: activeColor,
      outlineColor: activeColor === "#121212" ? "#FFFFFF" : "#000000",
      backgroundColor: null,
      bold: true,
      scale: 1,
      rotationDeg: 0,
    };
    commitState({ ...state, texts: [...state.texts, layer] });
    setSelectedTextId(layer.id);
    setSelectedShapeId(null);
    setSelectedStampId(null);
    setTextDraft(content);
  };

  const handleAddShape = (kind: ShapeKind) => {
    const aspect = loadedImg ? loadedImg.width / Math.max(1, loadedImg.height) : 1;
    const layer: WebShapeLayer =
      kind === "circle"
        ? {
            id: makeLayerId("shape"),
            kind,
            startX: 0.5,
            startY: 0.5,
            endX: 0.5 + Math.max(0.06, Math.min(0.28, 0.14 / aspect)),
            endY: 0.5,
            color: activeColor,
            isFilled: shapeFilled,
            strokeWidth,
          }
        : kind === "rectangle"
          ? {
              id: makeLayerId("shape"),
              kind,
              startX: 0.34,
              startY: 0.36,
              endX: 0.66,
              endY: 0.64,
              color: activeColor,
              isFilled: shapeFilled,
              strokeWidth,
            }
          : {
              id: makeLayerId("shape"),
              kind,
              startX: 0.32,
              startY: 0.5,
              endX: 0.68,
              endY: 0.5,
              color: activeColor,
              isFilled: true,
              strokeWidth,
            };
    commitState({ ...state, shapes: [...state.shapes, layer] });
    setSelectedShapeId(layer.id);
    setSelectedTextId(null);
    setSelectedStampId(null);
  };

  const handleAddEmoji = (emoji: string) => {
    const offset = (state.stamps.length % 4) * 0.04;
    const stamp: WebStampLayer = {
      id: makeLayerId("emoji"),
      kind: "emoji",
      emoji,
      x: Math.min(0.85, 0.5 + offset),
      y: Math.max(0.15, 0.5 - offset),
      scale: 1,
      rotationDeg: 0,
      sizeFraction: 0.18,
    };
    commitState({ ...state, stamps: [...state.stamps, stamp] });
    setSelectedStampId(stamp.id);
    setSelectedTextId(null);
    setSelectedShapeId(null);
  };

  const handleAddStickerStamp = async (sticker: SimplePersonalStickerRef) => {
    await ensureStickerLoaded(sticker.mediaUrl);
    const offset = (state.stamps.length % 4) * 0.04;
    const stamp: WebStampLayer = {
      id: makeLayerId("sticker"),
      kind: "sticker",
      stickerUrl: sticker.mediaUrl,
      stickerLabel: sticker.name,
      x: Math.min(0.85, 0.5 + offset),
      y: Math.max(0.15, 0.5 - offset),
      scale: 1,
      rotationDeg: 0,
      sizeFraction: 0.28,
    };
    commitState({ ...state, stamps: [...state.stamps, stamp] });
    setSelectedStampId(stamp.id);
    setSelectedTextId(null);
    setSelectedShapeId(null);
  };

  const handleRemoveFromQueue = (idx: number) => {
    if (queue.length <= 1) {
      onOpenChange(false);
      return;
    }
    const nextQueue = queue.filter((_, i) => i !== idx);
    const nextHistory: Record<number, HistoryEntry> = {};
    let newI = 0;
    queue.forEach((_, oldI) => {
      if (oldI === idx) return;
      nextHistory[newI++] = historyByIndex[oldI] ?? makeHistory();
    });
    setQueue(nextQueue);
    setHistoryByIndex(nextHistory);
    setActiveIndex((cur) => Math.max(0, Math.min(nextQueue.length - 1, cur >= idx ? cur - 1 : cur)));
  };

  const handleConfirmAll = async (useOriginals: boolean) => {
    if (!queue.length || busy) return;
    setBusy(true);
    setError("");
    try {
      const outputs: Array<{ file: File; options: SimpleImageEditOptions }> = [];
      for (let idx = 0; idx < queue.length; idx++) {
        const origFile = queue[idx];
        const entryState = historyByIndex[idx]?.present ?? createInitialWebEditorState();
        if (useOriginals || !isWebEditorStateModified(entryState)) {
          outputs.push({
            file: origFile,
            options: { isEdited: false, replaceIndex: queue.length === 1 ? replaceIndex : undefined },
          });
        } else {
          const objUrl = URL.createObjectURL(origFile);
          try {
            const img = await loadHtmlImage(objUrl);
            const exported = await exportEditedImageFile(img, entryState, origFile, stickerImgMap);
            outputs.push({
              file: exported,
              options: {
                isEdited: exported !== origFile,
                replaceIndex: queue.length === 1 ? replaceIndex : undefined,
              },
            });
          } finally {
            URL.revokeObjectURL(objUrl);
          }
        }
      }

      if (outputs.length > 1 && onConfirmBatch) {
        await onConfirmBatch(outputs);
      } else {
        for (const item of outputs) {
          await onConfirm(item.file, item.options);
        }
      }
      onOpenChange(false);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Não foi possível preparar as imagens.");
    } finally {
      setBusy(false);
    }
  };

  const handleSaveSticker = async () => {
    if (!loadedImg || !onSaveAsSticker || stickerBusy) return;
    setStickerBusy(true);
    setError("");
    try {
      const baseCanvas = renderEditedCanvas(loadedImg, state, stickerImgMap);
      const rendered = await renderStickerPngData(baseCanvas, {
        mode: stickerMode,
        whiteBorder: stickerWhiteBorder,
        tolerance: stickerTolerance,
        outputSize: 512,
      });
      await onSaveAsSticker({
        name: stickerName.trim() || "Figurinha",
        category: stickerCategory.trim() || "geral",
        mimeType: "image/png",
        fileData: rendered.dataUrl,
        hasTransparency: rendered.hasTransparency,
      });
      onOpenChange(false);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Não foi possível salvar a figurinha.");
    } finally {
      setStickerBusy(false);
    }
  };

  const selectedText = state.texts.find((t) => t.id === selectedTextId) ?? null;
  const selectedShape = state.shapes.find((s) => s.id === selectedShapeId) ?? null;
  const selectedStamp = state.stamps.find((s) => s.id === selectedStampId) ?? null;

  const toolButtons: Array<{ id: ToolTab; label: string; icon: React.ReactNode }> = [
    { id: "crop", label: "Recortar", icon: <Crop className="h-4 w-4" /> },
    { id: "transform", label: "Girar", icon: <RotateCw className="h-4 w-4" /> },
    { id: "text", label: "Texto", icon: <Type className="h-4 w-4" /> },
    { id: "shapes", label: "Formas", icon: <Shapes className="h-4 w-4" /> },
    { id: "draw", label: "Desenhar", icon: <Brush className="h-4 w-4" /> },
    { id: "stickers", label: "Emojis", icon: <Smile className="h-4 w-4" /> },
  ];
  if (onSaveAsSticker) {
    toolButtons.push({ id: "make-sticker", label: "Figurinha", icon: <Sparkles className="h-4 w-4" /> });
  }

  const imageAspect =
    loadedImg && canvasSize.w > 0
      ? ((state.rotation % 180 !== 0 ? loadedImg.height : loadedImg.width) /
          Math.max(1, state.rotation % 180 !== 0 ? loadedImg.width : loadedImg.height))
      : 1;

  return (
    <Dialog open={isOpen} onOpenChange={onOpenChange}>
      <DialogContent className="flex h-[min(96dvh,920px)] w-[min(98vw,860px)] max-w-none flex-col gap-2.5 p-3 sm:p-4">
        <DialogHeader className="shrink-0 text-left">
          <div className="flex items-center justify-between gap-2">
            <div className="min-w-0">
              <DialogTitle className="truncate text-base sm:text-lg">
                {activeTool === "make-sticker"
                  ? "Transformar em figurinha"
                  : queue.length > 1
                    ? `Editor de imagens (${activeIndex + 1}/${queue.length})`
                    : "Editor de imagem"}
              </DialogTitle>
              <DialogDescription className="truncate text-xs">
                {activeTool === "make-sticker"
                  ? "Remova o fundo automaticamente ou escolha um recorte e salve na sua coleção."
                  : "Recorte, desenhe, desfoque, adicione formas, textos, emojis ou figurinhas."}
              </DialogDescription>
            </div>
            <div className="flex shrink-0 items-center gap-1">
              <Button
                type="button"
                variant="ghost"
                size="icon"
                aria-label="Desfazer"
                title="Desfazer"
                disabled={activeHistory.past.length === 0 || busy}
                onClick={() => {
                  setHistoryByIndex((prev) => ({
                    ...prev,
                    [activeIndex]: undoHistory(prev[activeIndex] ?? makeHistory()),
                  }));
                  setSelectedTextId(null);
                  setSelectedShapeId(null);
                  setSelectedStampId(null);
                }}
              >
                <Undo2 className="h-4 w-4" />
              </Button>
              <Button
                type="button"
                variant="ghost"
                size="icon"
                aria-label="Refazer"
                title="Refazer"
                disabled={activeHistory.future.length === 0 || busy}
                onClick={() => {
                  setHistoryByIndex((prev) => ({
                    ...prev,
                    [activeIndex]: redoHistory(prev[activeIndex] ?? makeHistory()),
                  }));
                  setSelectedTextId(null);
                  setSelectedShapeId(null);
                  setSelectedStampId(null);
                }}
              >
                <Redo2 className="h-4 w-4" />
              </Button>
              <Button
                type="button"
                variant="ghost"
                size="icon"
                aria-label="Restaurar original"
                title="Restaurar original"
                disabled={!isWebEditorStateModified(state) || busy}
                onClick={() => {
                  commitState(createInitialWebEditorState());
                  setSelectedTextId(null);
                  setSelectedShapeId(null);
                  setSelectedStampId(null);
                  setTextDraft("");
                }}
              >
                <RotateCcw className="h-4 w-4" />
              </Button>
              <Button
                type="button"
                variant="ghost"
                size="icon"
                aria-label="Fechar pré-visualização"
                onClick={() => onOpenChange(false)}
              >
                <X className="h-4 w-4" />
              </Button>
            </div>
          </div>
        </DialogHeader>

        {/* Central Preview / Canvas */}
        <div
          ref={containerRef}
          className="relative flex min-h-0 flex-1 items-center justify-center overflow-hidden rounded-xl bg-black/95 p-2"
          data-testid="simple-image-preview"
        >
          {activeTool === "make-sticker" ? (
            <div className="flex flex-col items-center justify-center gap-2">
              <div
                className="flex h-64 w-64 items-center justify-center overflow-hidden rounded-2xl border border-white/20 p-2 sm:h-72 sm:w-72"
                style={CHECKERBOARD_STYLE}
              >
                {stickerPreviewUrl ? (
                  <img
                    src={stickerPreviewUrl}
                    alt="Prévia da figurinha"
                    className="h-full w-full object-contain"
                  />
                ) : (
                  <span className="text-xs text-white/80">Gerando prévia…</span>
                )}
              </div>
              <span className="text-[11px] text-white/75">PNG 512×512 com transparência</span>
            </div>
          ) : (
            <canvas
              ref={canvasRef}
              onPointerDown={handlePointerDown}
              onPointerMove={handlePointerMove}
              onPointerUp={handlePointerUp}
              onPointerCancel={handlePointerUp}
              style={{ touchAction: "none" }}
              className="max-h-full max-w-full cursor-crosshair select-none rounded-md shadow-lg"
            />
          )}
        </div>

        {/* Contextual tool panel */}
        <div className="shrink-0 space-y-2 rounded-xl border bg-muted/40 p-2.5">
          {activeTool === "crop" ? (
            <div className="space-y-2">
              <div className="flex flex-wrap gap-1.5">
                {CROP_PRESETS.map((preset) => (
                  <Button
                    key={preset.id}
                    type="button"
                    size="sm"
                    variant={draftCropRatio === preset.id ? "default" : "outline"}
                    onClick={() => {
                      setDraftCropRatio(preset.id);
                      if (loadedImg) {
                        const swap = state.rotation % 180 !== 0;
                        const w = swap ? loadedImg.height : loadedImg.width;
                        const h = swap ? loadedImg.width : loadedImg.height;
                        setDraftCropRect(computeCropRectForRatio(w, h, preset.id));
                      }
                    }}
                  >
                    {preset.label}
                  </Button>
                ))}
              </div>
              <div className="flex justify-between gap-2">
                <Button
                  type="button"
                  size="sm"
                  variant="ghost"
                  onClick={() => {
                    commitState({ ...state, cropRatio: "free", cropRect: { ...FULL_RECT } });
                    setActiveTool("select");
                  }}
                >
                  Remover recorte
                </Button>
                <Button
                  type="button"
                  size="sm"
                  onClick={() => {
                    commitState({ ...state, cropRatio: draftCropRatio, cropRect: { ...draftCropRect } });
                    setActiveTool("select");
                  }}
                >
                  <Check className="mr-1.5 h-3.5 w-3.5" /> Aplicar recorte
                </Button>
              </div>
            </div>
          ) : null}

          {activeTool === "transform" ? (
            <div className="flex flex-wrap gap-1.5">
              <Button
                type="button"
                size="sm"
                variant="outline"
                onClick={() => commitState({ ...state, rotation: (state.rotation + 270) % 360 })}
              >
                <RotateCcw className="mr-1.5 h-3.5 w-3.5" /> -90°
              </Button>
              <Button
                type="button"
                size="sm"
                variant="outline"
                onClick={() => commitState({ ...state, rotation: (state.rotation + 90) % 360 })}
              >
                <RotateCw className="mr-1.5 h-3.5 w-3.5" /> +90°
              </Button>
              <Button
                type="button"
                size="sm"
                variant={state.flipH ? "secondary" : "outline"}
                onClick={() => commitState({ ...state, flipH: !state.flipH })}
              >
                <FlipHorizontal2 className="mr-1.5 h-3.5 w-3.5" /> Espelhar H
              </Button>
              <Button
                type="button"
                size="sm"
                variant={state.flipV ? "secondary" : "outline"}
                onClick={() => commitState({ ...state, flipV: !state.flipV })}
              >
                <FlipVertical2 className="mr-1.5 h-3.5 w-3.5" /> Espelhar V
              </Button>
            </div>
          ) : null}

          {activeTool === "text" ? (
            <div className="space-y-2">
              <div className="flex gap-2">
                <Input
                  value={textDraft}
                  onChange={(e) => handleAddOrUpdateText(e.target.value.slice(0, 120))}
                  placeholder="Digite o texto e arraste na imagem"
                  className="h-9"
                />
                <Button type="button" size="sm" variant="outline" onClick={handleAddNewText}>
                  <Plus className="mr-1 h-3.5 w-3.5" /> Novo
                </Button>
              </div>
              <div className="flex flex-wrap items-center gap-1.5">
                {selectedText ? (
                  <>
                    <Button
                      type="button"
                      size="sm"
                      variant={selectedText.bold ? "secondary" : "outline"}
                      onClick={() =>
                        commitState({
                          ...state,
                          texts: state.texts.map((t) =>
                            t.id === selectedText.id ? { ...t, bold: !t.bold } : t
                          ),
                        })
                      }
                    >
                      Negrito
                    </Button>
                    <Button
                      type="button"
                      size="sm"
                      variant={selectedText.outlineColor ? "secondary" : "outline"}
                      onClick={() =>
                        commitState({
                          ...state,
                          texts: state.texts.map((t) =>
                            t.id === selectedText.id
                              ? { ...t, outlineColor: t.outlineColor ? null : "#000000" }
                              : t
                          ),
                        })
                      }
                    >
                      Contorno
                    </Button>
                    <Button
                      type="button"
                      size="sm"
                      variant={selectedText.backgroundColor ? "secondary" : "outline"}
                      onClick={() =>
                        commitState({
                          ...state,
                          texts: state.texts.map((t) =>
                            t.id === selectedText.id
                              ? { ...t, backgroundColor: t.backgroundColor ? null : "rgba(0,0,0,0.78)" }
                              : t
                          ),
                        })
                      }
                    >
                      Fundo
                    </Button>
                    <Button
                      type="button"
                      size="sm"
                      variant="outline"
                      onClick={() =>
                        commitState({
                          ...state,
                          texts: state.texts.map((t) =>
                            t.id === selectedText.id
                              ? { ...t, fontSize: Math.max(14, t.fontSize - 4) }
                              : t
                          ),
                        })
                      }
                    >
                      A-
                    </Button>
                    <Button
                      type="button"
                      size="sm"
                      variant="outline"
                      onClick={() =>
                        commitState({
                          ...state,
                          texts: state.texts.map((t) =>
                            t.id === selectedText.id
                              ? { ...t, fontSize: Math.min(72, t.fontSize + 4) }
                              : t
                          ),
                        })
                      }
                    >
                      A+
                    </Button>
                    <Button
                      type="button"
                      size="sm"
                      variant="ghost"
                      className="text-destructive"
                      onClick={() => {
                        commitState({
                          ...state,
                          texts: state.texts.filter((t) => t.id !== selectedText.id),
                        });
                        setSelectedTextId(null);
                        setTextDraft("");
                      }}
                    >
                      <Trash2 className="h-3.5 w-3.5" />
                    </Button>
                  </>
                ) : null}
                <ColorSwatches
                  selected={selectedText?.color ?? activeColor}
                  onPick={(c) => {
                    setActiveColor(c);
                    if (selectedText) {
                      commitState({
                        ...state,
                        texts: state.texts.map((t) =>
                          t.id === selectedText.id ? { ...t, color: c } : t
                        ),
                      });
                    }
                  }}
                />
              </div>
            </div>
          ) : null}

          {activeTool === "shapes" ? (
            <div className="space-y-2">
              <div className="flex flex-wrap items-center gap-1.5">
                <Button type="button" size="sm" variant="outline" onClick={() => handleAddShape("circle")}>
                  <Circle className="mr-1.5 h-3.5 w-3.5" /> Círculo
                </Button>
                <Button type="button" size="sm" variant="outline" onClick={() => handleAddShape("rectangle")}>
                  <Square className="mr-1.5 h-3.5 w-3.5" /> Retângulo
                </Button>
                <Button type="button" size="sm" variant="outline" onClick={() => handleAddShape("arrow")}>
                  <MoveRight className="mr-1.5 h-3.5 w-3.5" /> Seta
                </Button>
                <Button
                  type="button"
                  size="sm"
                  variant={shapeFilled ? "secondary" : "outline"}
                  onClick={() => {
                    const next = !shapeFilled;
                    setShapeFilled(next);
                    if (selectedShape) {
                      commitState({
                        ...state,
                        shapes: state.shapes.map((s) =>
                          s.id === selectedShape.id ? { ...s, isFilled: next } : s
                        ),
                      });
                    }
                  }}
                >
                  {shapeFilled ? "Preenchido" : "Contorno"}
                </Button>
                {selectedShape?.kind === "arrow" ? (
                  <>
                    <Button
                      type="button"
                      size="sm"
                      variant="outline"
                      onClick={() =>
                        commitState({
                          ...state,
                          shapes: state.shapes.map((s) =>
                            s.id === selectedShape.id ? rotateArrowPoints(s, -15, imageAspect) : s
                          ),
                        })
                      }
                    >
                      -15°
                    </Button>
                    <Button
                      type="button"
                      size="sm"
                      variant="outline"
                      onClick={() =>
                        commitState({
                          ...state,
                          shapes: state.shapes.map((s) =>
                            s.id === selectedShape.id ? rotateArrowPoints(s, 15, imageAspect) : s
                          ),
                        })
                      }
                    >
                      +15°
                    </Button>
                    <Button
                      type="button"
                      size="sm"
                      variant="outline"
                      onClick={() =>
                        commitState({
                          ...state,
                          shapes: state.shapes.map((s) =>
                            s.id === selectedShape.id ? rotateArrowPoints(s, 180, imageAspect) : s
                          ),
                        })
                      }
                    >
                      180°
                    </Button>
                  </>
                ) : null}
                {selectedShape ? (
                  <Button
                    type="button"
                    size="sm"
                    variant="ghost"
                    className="text-destructive"
                    onClick={() => {
                      commitState({
                        ...state,
                        shapes: state.shapes.filter((s) => s.id !== selectedShape.id),
                      });
                      setSelectedShapeId(null);
                    }}
                  >
                    <Trash2 className="h-3.5 w-3.5" />
                  </Button>
                ) : null}
              </div>
              <ColorSwatches
                selected={selectedShape?.color ?? activeColor}
                onPick={(c) => {
                  setActiveColor(c);
                  if (selectedShape) {
                    commitState({
                      ...state,
                      shapes: state.shapes.map((s) =>
                        s.id === selectedShape.id ? { ...s, color: c } : s
                      ),
                    });
                  }
                }}
              />
            </div>
          ) : null}

          {activeTool === "draw" ? (
            <div className="space-y-2">
              <div className="flex flex-wrap items-center gap-1.5">
                <Button
                  type="button"
                  size="sm"
                  variant={drawMode === "pen" ? "default" : "outline"}
                  onClick={() => setDrawMode("pen")}
                >
                  Caneta
                </Button>
                <Button
                  type="button"
                  size="sm"
                  variant={drawMode === "highlighter" ? "default" : "outline"}
                  onClick={() => setDrawMode("highlighter")}
                >
                  Marca-texto
                </Button>
                <Button
                  type="button"
                  size="sm"
                  variant={drawMode === "blur" ? "default" : "outline"}
                  onClick={() => setDrawMode("blur")}
                >
                  Desfoque (Blur)
                </Button>
                {[
                  { w: 3, label: "Fino" },
                  { w: 6, label: "Médio" },
                  { w: 12, label: "Grosso" },
                ].map((opt) => (
                  <Button
                    key={opt.w}
                    type="button"
                    size="sm"
                    variant={strokeWidth === opt.w ? "secondary" : "outline"}
                    onClick={() => setStrokeWidth(opt.w)}
                  >
                    {opt.label}
                  </Button>
                ))}
                {state.strokes.length > 0 ? (
                  <Button
                    type="button"
                    size="sm"
                    variant="ghost"
                    className="text-destructive"
                    onClick={() => commitState({ ...state, strokes: state.strokes.slice(0, -1) })}
                  >
                    Apagar último
                  </Button>
                ) : null}
              </div>
              {drawMode !== "blur" ? (
                <ColorSwatches selected={activeColor} onPick={setActiveColor} />
              ) : (
                <p className="text-[11px] text-muted-foreground">
                  Arraste o dedo ou mouse sobre rostos, placas ou dados sensíveis para pixelizar.
                </p>
              )}
            </div>
          ) : null}

          {activeTool === "stickers" ? (
            <div className="space-y-2">
              <div className="flex flex-wrap gap-1">
                {QUICK_EMOJIS.map((emoji) => (
                  <button
                    key={emoji}
                    type="button"
                    onClick={() => handleAddEmoji(emoji)}
                    className="flex h-8 w-8 items-center justify-center rounded-md border bg-background text-lg transition hover:scale-110 hover:bg-muted"
                    title={`Inserir ${emoji}`}
                  >
                    {emoji}
                  </button>
                ))}
              </div>
              {personalStickers.length > 0 ? (
                <div className="flex gap-1.5 overflow-x-auto pb-1">
                  {personalStickers.map((st) => (
                    <button
                      key={st.id}
                      type="button"
                      onClick={() => void handleAddStickerStamp(st)}
                      className="flex h-12 w-12 shrink-0 items-center justify-center overflow-hidden rounded-lg border bg-background p-1 hover:ring-2 hover:ring-primary"
                      style={CHECKERBOARD_STYLE}
                      title={`Inserir figurinha ${st.name}`}
                    >
                      <img src={st.mediaUrl} alt={st.name} className="h-full w-full object-contain" />
                    </button>
                  ))}
                </div>
              ) : null}
              {selectedStamp ? (
                <div className="flex flex-wrap items-center gap-1.5 border-t pt-1.5">
                  <span className="text-[11px] text-muted-foreground">Selecionado:</span>
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    onClick={() =>
                      commitState({
                        ...state,
                        stamps: state.stamps.map((s) =>
                          s.id === selectedStamp.id
                            ? { ...s, scale: Math.max(0.4, s.scale - 0.15) }
                            : s
                        ),
                      })
                    }
                  >
                    <Minus className="mr-1 h-3 w-3" /> Menor
                  </Button>
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    onClick={() =>
                      commitState({
                        ...state,
                        stamps: state.stamps.map((s) =>
                          s.id === selectedStamp.id
                            ? { ...s, scale: Math.min(3, s.scale + 0.15) }
                            : s
                        ),
                      })
                    }
                  >
                    <Plus className="mr-1 h-3 w-3" /> Maior
                  </Button>
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    onClick={() =>
                      commitState({
                        ...state,
                        stamps: state.stamps.map((s) =>
                          s.id === selectedStamp.id
                            ? { ...s, rotationDeg: s.rotationDeg - 15 }
                            : s
                        ),
                      })
                    }
                  >
                    -15°
                  </Button>
                  <Button
                    type="button"
                    size="sm"
                    variant="outline"
                    onClick={() =>
                      commitState({
                        ...state,
                        stamps: state.stamps.map((s) =>
                          s.id === selectedStamp.id
                            ? { ...s, rotationDeg: s.rotationDeg + 15 }
                            : s
                        ),
                      })
                    }
                  >
                    +15°
                  </Button>
                  <Button
                    type="button"
                    size="sm"
                    variant="ghost"
                    className="text-destructive"
                    onClick={() => {
                      commitState({
                        ...state,
                        stamps: state.stamps.filter((s) => s.id !== selectedStamp.id),
                      });
                      setSelectedStampId(null);
                    }}
                  >
                    <Trash2 className="h-3.5 w-3.5" />
                  </Button>
                </div>
              ) : null}
            </div>
          ) : null}

          {activeTool === "make-sticker" ? (
            <div className="space-y-2">
              <div className="flex flex-wrap gap-1.5">
                {(
                  [
                    { id: "auto", label: "Auto-fundo" },
                    { id: "rounded", label: "Arredondado" },
                    { id: "circle", label: "Circular" },
                    { id: "square", label: "Quadrado" },
                    { id: "none", label: "Sem recorte" },
                  ] as const
                ).map((m) => (
                  <Button
                    key={m.id}
                    type="button"
                    size="sm"
                    variant={stickerMode === m.id ? "default" : "outline"}
                    onClick={() => setStickerMode(m.id)}
                  >
                    {m.label}
                  </Button>
                ))}
                <Button
                  type="button"
                  size="sm"
                  variant={stickerWhiteBorder ? "secondary" : "outline"}
                  onClick={() => setStickerWhiteBorder((v) => !v)}
                >
                  Borda branca
                </Button>
              </div>
              {stickerMode === "auto" ? (
                <div className="flex items-center gap-3 text-xs">
                  <span className="shrink-0 text-muted-foreground">
                    Sensibilidade do fundo: <strong>{stickerTolerance}</strong>
                  </span>
                  <input
                    type="range"
                    min={10}
                    max={110}
                    value={stickerTolerance}
                    onChange={(e) => setStickerTolerance(Number(e.target.value))}
                    className="flex-1 accent-primary"
                  />
                </div>
              ) : null}
              <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
                <Input
                  value={stickerName}
                  onChange={(e) => setStickerName(e.target.value.slice(0, 80))}
                  placeholder="Nome da figurinha"
                  className="h-9"
                />
                <Input
                  value={stickerCategory}
                  onChange={(e) => setStickerCategory(e.target.value.slice(0, 40))}
                  placeholder="Categoria (ex.: geral, ofertas)"
                  className="h-9"
                />
              </div>
            </div>
          ) : null}

          {activeTool === "select" ? (
            <p className="text-xs text-muted-foreground">
              Escolha uma ferramenta abaixo. Você também pode arrastar textos, formas, emojis ou figurinhas diretamente na imagem.
            </p>
          ) : null}
        </div>

        {/* Main tool tabs */}
        <div className="flex shrink-0 gap-1.5 overflow-x-auto pb-0.5">
          {toolButtons.map((tool) => (
            <Button
              key={tool.id}
              type="button"
              size="sm"
              variant={activeTool === tool.id ? "default" : "outline"}
              className="shrink-0 gap-1.5"
              onClick={() => setActiveTool((cur) => (cur === tool.id ? "select" : tool.id))}
            >
              {tool.icon}
              <span>{tool.label}</span>
            </Button>
          ))}
        </div>

        {/* Multi-image carousel thumbnail strip */}
        {queue.length > 1 ? (
          <div className="flex shrink-0 gap-2 overflow-x-auto rounded-lg border bg-background p-1.5">
            {queue.map((item, idx) => {
              const entryState = historyByIndex[idx]?.present;
              const edited = entryState ? isWebEditorStateModified(entryState) : false;
              const selected = idx === activeIndex;
              return (
                <div
                  key={`${item.name}-${item.size}-${idx}`}
                  className={`relative h-14 w-14 shrink-0 overflow-hidden rounded-lg border-2 transition ${
                    selected ? "border-primary ring-2 ring-primary/30" : "border-transparent"
                  }`}
                >
                  <button
                    type="button"
                    onClick={() => {
                      setActiveIndex(idx);
                      setSelectedTextId(null);
                      setSelectedShapeId(null);
                      setSelectedStampId(null);
                    }}
                    className="h-full w-full"
                    title={item.name}
                  >
                    {thumbUrls[idx] ? (
                      <img
                        src={thumbUrls[idx]}
                        alt={item.name}
                        className="h-full w-full object-cover"
                      />
                    ) : null}
                  </button>
                  {edited ? (
                    <span className="pointer-events-none absolute bottom-0.5 left-0.5 rounded bg-black/75 px-1 text-[9px] font-semibold text-white">
                      Edit.
                    </span>
                  ) : null}
                  <button
                    type="button"
                    onClick={() => handleRemoveFromQueue(idx)}
                    aria-label={`Remover ${item.name}`}
                    className="absolute right-0.5 top-0.5 flex h-4 w-4 items-center justify-center rounded-full bg-black/75 text-white hover:bg-destructive"
                  >
                    <X className="h-2.5 w-2.5" />
                  </button>
                </div>
              );
            })}
          </div>
        ) : null}

        {error ? (
          <p role="alert" className="shrink-0 text-xs font-medium text-destructive">
            {error}
          </p>
        ) : null}

        <DialogFooter className="shrink-0 gap-2 sm:justify-between">
          {activeTool === "make-sticker" && onSaveAsSticker ? (
            <>
              <Button
                type="button"
                variant="outline"
                disabled={stickerBusy}
                onClick={() => setActiveTool("select")}
              >
                Voltar ao editor
              </Button>
              <Button
                type="button"
                disabled={!loadedImg || stickerBusy}
                onClick={() => void handleSaveSticker()}
              >
                <Sparkles className="mr-1.5 h-4 w-4" />
                {stickerBusy ? "Salvando figurinha…" : "Salvar figurinha"}
              </Button>
            </>
          ) : (
            <>
              <Button
                type="button"
                variant="outline"
                disabled={!queue.length || busy}
                onClick={() => void handleConfirmAll(true)}
              >
                {queue.length > 1 ? `Usar originais (${queue.length})` : "Usar original"}
              </Button>
              <Button
                type="button"
                disabled={!queue.length || busy}
                onClick={() => void handleConfirmAll(false)}
              >
                {busy
                  ? "Preparando…"
                  : queue.length > 1
                    ? `Confirmar todas (${queue.length})`
                    : "Confirmar imagem"}
              </Button>
            </>
          )}
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

function ColorSwatches({
  selected,
  onPick,
}: {
  selected: string;
  onPick: (color: string) => void;
}) {
  return (
    <div className="flex flex-wrap items-center gap-1.5">
      {EDITOR_COLORS.map((color) => {
        const active = color.toLowerCase() === selected.toLowerCase();
        return (
          <button
            key={color}
            type="button"
            onClick={() => onPick(color)}
            aria-label={`Cor ${color}`}
            className={`h-6 w-6 rounded-full border transition ${
              active ? "scale-110 ring-2 ring-primary ring-offset-1" : "border-black/20"
            }`}
            style={{ backgroundColor: color }}
          />
        );
      })}
    </div>
  );
}
