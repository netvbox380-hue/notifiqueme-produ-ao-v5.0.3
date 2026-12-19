import React, { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  Check,
  Copy,
  Crop,
  Download,
  Eraser,
  Eye,
  EyeOff,
  FlipHorizontal2,
  FlipVertical2,
  ImagePlus,
  Layers,
  Lock,
  MoveDown,
  MoveUp,
  Paintbrush,
  Pencil,
  Pipette,
  Redo2,
  RotateCcw,
  RotateCw,
  Save,
  Send,
  SlidersHorizontal,
  Sparkles,
  Sticker,
  Trash2,
  Type,
  Undo2,
  Unlock,
  Wand2,
  X,
} from "lucide-react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { trpc } from "@/lib/trpc";
import {
  computeCropBoundsForAspect,
  DEFAULT_STUDIO_ADJUSTMENTS,
  FULL_CROP_RECT,
  STUDIO_ASPECT_RATIOS,
  STUDIO_BUILTIN_BADGES,
  STUDIO_COLOR_SWATCHES,
  STUDIO_CUTOUT_SHAPES,
  STUDIO_EXPORT_FORMATS,
  STUDIO_FILTERS,
  STUDIO_LIMITS,
  STUDIO_RESIZE_PRESETS,
  type StudioAspectRatioId,
  type StudioExportMimeType,
  type StudioResizePresetId,
} from "@shared/imageStudio";
import {
  computeStudioCanvasSize,
  exportStudioDocument,
  loadHtmlImage,
  renderStudioDocumentToCanvas,
  rgbToHex,
  sampleCornerColorFromImage,
} from "./studioRenderer";
import {
  createInitialStudioDocument,
  createStudioHistory,
  createStudioId,
  duplicateStudioLayer,
  pushStudioHistory,
  redoStudioHistory,
  reorderStudioLayer,
  undoStudioHistory,
  type StudioDocumentState,
  type StudioImageLayer,
  type StudioLayer,
  type StudioMode,
  type StudioStickerLayer,
  type StudioStroke,
  type StudioTextLayer,
} from "./studioTypes";

export interface ImageStudioInitialSource {
  url: string;
  filename?: string;
  mimeType?: string;
  attachmentIndex?: number;
  originalUrl?: string;
}

export interface PreparedStickerAttachment {
  fileId: number;
  fileKey: string;
  filename: string;
  mimeType: string;
  fileSize: number;
  url: string;
}

interface ImageStudioModalProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  tenantId?: number;
  initialSource?: ImageStudioInitialSource | null;
  initialMode?: StudioMode;
  onAttachExported: (
    file: File,
    opts: {
      replaceIndex?: number;
      isSticker?: boolean;
      isEdited?: boolean;
      originalUrl?: string;
    }
  ) => Promise<void>;
  onAttachPreparedSticker: (attachment: PreparedStickerAttachment) => void;
}

type StudioTab =
  | "base"
  | "crop"
  | "adjust"
  | "text"
  | "draw"
  | "stickers"
  | "layers"
  | "export";

const CHECKERBOARD_STYLE: React.CSSProperties = {
  backgroundImage:
    "linear-gradient(45deg, rgba(148,163,184,0.22) 25%, transparent 25%), linear-gradient(-45deg, rgba(148,163,184,0.22) 25%, transparent 25%), linear-gradient(45deg, transparent 75%, rgba(148,163,184,0.22) 75%), linear-gradient(-45deg, transparent 75%, rgba(148,163,184,0.22) 75%)",
  backgroundSize: "16px 16px",
  backgroundPosition: "0 0, 0 8px, 8px -8px, -8px 0px",
};

function fileToDataUrl(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result || ""));
    reader.onerror = () => reject(new Error("Falha ao ler o arquivo selecionado"));
    reader.readAsDataURL(file);
  });
}

function formatBytes(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

export function ImageStudioModal({
  open,
  onOpenChange,
  tenantId,
  initialSource,
  initialMode = "photo",
  onAttachExported,
  onAttachPreparedSticker,
}: ImageStudioModalProps) {
  const [history, setHistory] = useState(() =>
    createStudioHistory(createInitialStudioDocument(initialMode))
  );
  const doc = history.present;

  const [activeTab, setActiveTab] = useState<StudioTab>("base");
  const [selectedLayerId, setSelectedLayerId] = useState<string | null>(null);
  const [drawTool, setDrawTool] = useState<"pen" | "highlighter" | "eraser">("pen");
  const [drawColor, setDrawColor] = useState("#EF4444");
  const [drawSize, setDrawSize] = useState(8);
  const [drawOpacity, setDrawOpacity] = useState(1);
  const [drawActive, setDrawActive] = useState(false);
  const [eyedropperActive, setEyedropperActive] = useState(false);

  const [newTextValue, setNewTextValue] = useState("Oferta especial");
  const [stickerName, setStickerName] = useState("Minha figurinha");
  const [stickerCategory, setStickerCategory] = useState("geral");
  const [stickerSearch, setStickerSearch] = useState("");
  const [editingStickerId, setEditingStickerId] = useState<number | null>(null);
  const [editingStickerName, setEditingStickerName] = useState("");
  const [replaceExistingAttachment, setReplaceExistingAttachment] = useState(true);

  const [previewModalOpen, setPreviewModalOpen] = useState(false);
  const [previewCompareBefore, setPreviewCompareBefore] = useState(false);
  const [previewMeta, setPreviewMeta] = useState<{
    dataUrl: string;
    width: number;
    height: number;
    fileSize: number;
    mimeType: StudioExportMimeType;
    hasTransparency: boolean;
  } | null>(null);
  const [busyAction, setBusyAction] = useState<string | null>(null);

  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const imageCacheRef = useRef<Map<string, HTMLImageElement>>(new Map());
  const baseInputRef = useRef<HTMLInputElement | null>(null);
  const layerInputRef = useRef<HTMLInputElement | null>(null);

  // Interactive pointer drag/draw refs
  const activeStrokeRef = useRef<StudioStroke | null>(null);
  const draggingLayerRef = useRef<{
    id: string;
    startX: number;
    startY: number;
    origX: number;
    origY: number;
    docSnapshot: StudioDocumentState;
  } | null>(null);
  const [liveDocOverride, setLiveDocOverride] = useState<StudioDocumentState | null>(null);

  const effectiveDoc = liveDocOverride ?? doc;

  const utils = trpc.useUtils();
  const stickersQuery = trpc.stickers.list.useQuery(
    { tenantId: tenantId ?? undefined },
    { enabled: open, refetchOnWindowFocus: false }
  );
  const createStickerMutation = trpc.stickers.create.useMutation({
    onSuccess: async () => {
      await utils.stickers.list.invalidate();
      toast.success("Figurinha salva na sua coleção pessoal!");
    },
    onError: (err) => toast.error(err.message || "Falha ao salvar figurinha"),
  });
  const updateStickerMutation = trpc.stickers.update.useMutation({
    onSuccess: async () => {
      await utils.stickers.list.invalidate();
      setEditingStickerId(null);
      toast.success("Figurinha atualizada");
    },
    onError: (err) => toast.error(err.message || "Falha ao atualizar figurinha"),
  });
  const deleteStickerMutation = trpc.stickers.delete.useMutation({
    onSuccess: async () => {
      await utils.stickers.list.invalidate();
      toast.success("Figurinha removida da coleção");
    },
    onError: (err) => toast.error(err.message || "Falha ao excluir figurinha"),
  });
  const prepareStickerMutation = trpc.stickers.prepareAttachment.useMutation({
    onError: (err) => toast.error(err.message || "Falha ao preparar figurinha para envio"),
  });

  const commitDoc = useCallback((updater: (prev: StudioDocumentState) => StudioDocumentState) => {
    setHistory((prev) => pushStudioHistory(prev, updater(prev.present)));
  }, []);

  const handleUndo = useCallback(() => {
    setHistory((prev) => undoStudioHistory(prev));
  }, []);

  const handleRedo = useCallback(() => {
    setHistory((prev) => redoStudioHistory(prev));
  }, []);

  // Initialize studio when opened with initialSource or initialMode
  useEffect(() => {
    if (!open) return;
    let cancelled = false;

    const init = async () => {
      const baseDoc = createInitialStudioDocument(initialMode);
      setSelectedLayerId(null);
      setDrawActive(false);
      setEyedropperActive(false);
      setPreviewModalOpen(false);
      setPreviewMeta(null);
      setReplaceExistingAttachment(initialSource?.attachmentIndex != null);
      setActiveTab(initialMode === "sticker" ? "stickers" : initialSource ? "adjust" : "base");

      if (initialSource?.url) {
        try {
          const img = await loadHtmlImage(initialSource.url);
          if (cancelled) return;
          imageCacheRef.current.set(initialSource.url, img);
          const originalSrc = initialSource.originalUrl || initialSource.url;
          const loadedDoc: StudioDocumentState = {
            ...baseDoc,
            baseImageSrc: initialSource.url,
            originalImageSrc: originalSrc,
            baseImageWidth: img.naturalWidth || 1080,
            baseImageHeight: img.naturalHeight || 1080,
            customWidth: initialMode === "sticker" ? 512 : img.naturalWidth || 1080,
            customHeight: initialMode === "sticker" ? 512 : img.naturalHeight || 1080,
            canvasBgMode: initialMode === "sticker" ? "transparent" : "transparent",
          };
          setHistory(createStudioHistory(loadedDoc));
          if (initialSource.filename) {
            setStickerName(initialSource.filename.replace(/\.[^.]+$/, "").slice(0, 80) || "Figurinha");
          }
          return;
        } catch {
          if (!cancelled) {
            toast.error("Não foi possível carregar a imagem inicial no estúdio.");
          }
        }
      }
      if (!cancelled) {
        setHistory(createStudioHistory(baseDoc));
      }
    };

    void init();
    return () => {
      cancelled = true;
    };
  }, [open, initialMode, initialSource]);

  // Keyboard shortcuts for Undo / Redo inside the Studio
  useEffect(() => {
    if (!open) return;
    const onKeyDown = (e: KeyboardEvent) => {
      const target = e.target as HTMLElement | null;
      if (target && (target.tagName === "INPUT" || target.tagName === "TEXTAREA")) return;
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "z") {
        e.preventDefault();
        if (e.shiftKey) handleRedo();
        else handleUndo();
      } else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "y") {
        e.preventDefault();
        handleRedo();
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [open, handleUndo, handleRedo]);

  // Live Canvas preview render
  useEffect(() => {
    if (!open || !canvasRef.current) return;
    let cancelled = false;
    const run = async () => {
      if (!canvasRef.current || cancelled) return;
      await renderStudioDocumentToCanvas(effectiveDoc, canvasRef.current, {
        previewMaxSide: 640,
        selectedLayerId: drawActive ? null : selectedLayerId,
        imageCache: imageCacheRef.current,
      });
    };
    void run();
    return () => {
      cancelled = true;
    };
  }, [open, effectiveDoc, selectedLayerId, drawActive]);

  const outputDimensions = useMemo(() => computeStudioCanvasSize(doc), [doc]);
  const selectedLayer = useMemo(
    () => doc.layers.find((l) => l.id === selectedLayerId) ?? null,
    [doc.layers, selectedLayerId]
  );

  const handleSwitchMode = (nextMode: StudioMode) => {
    commitDoc((prev) => ({
      ...prev,
      mode: nextMode,
      canvasBgMode: nextMode === "sticker" || nextMode === "compose" ? "transparent" : prev.canvasBgMode,
      resizePreset: nextMode === "sticker" ? "512" : prev.resizePreset === "512" ? "original" : prev.resizePreset,
      aspectRatio: nextMode === "sticker" ? "1:1" : prev.aspectRatio,
      crop:
        nextMode === "sticker" && prev.baseImageSrc
          ? computeCropBoundsForAspect(prev.baseImageWidth, prev.baseImageHeight, "1:1")
          : prev.crop,
      stickerBorderWidth: nextMode === "sticker" && prev.stickerBorderWidth === 0 ? 8 : prev.stickerBorderWidth,
      stickerShadow: nextMode === "sticker" ? true : prev.stickerShadow,
      exportFormat: nextMode === "sticker" ? "image/png" : prev.exportFormat,
    }));
    if (nextMode === "sticker") setActiveTab("stickers");
    else if (nextMode === "compose") setActiveTab("layers");
  };

  const handleImportBaseFile = async (file?: File | null) => {
    if (!file) return;
    if (!file.type.startsWith("image/")) {
      toast.error("Selecione um arquivo de imagem (PNG, JPG, WebP ou GIF).");
      return;
    }
    try {
      const dataUrl = await fileToDataUrl(file);
      const img = await loadHtmlImage(dataUrl);
      imageCacheRef.current.set(dataUrl, img);
      commitDoc((prev) => {
        const nextCrop =
          prev.mode === "sticker"
            ? computeCropBoundsForAspect(img.naturalWidth, img.naturalHeight, "1:1")
            : { ...FULL_CROP_RECT };
        return {
          ...prev,
          baseImageSrc: dataUrl,
          originalImageSrc: prev.originalImageSrc || dataUrl,
          baseImageWidth: img.naturalWidth || 1080,
          baseImageHeight: img.naturalHeight || 1080,
          customWidth: prev.mode === "sticker" ? 512 : img.naturalWidth || 1080,
          customHeight: prev.mode === "sticker" ? 512 : img.naturalHeight || 1080,
          crop: nextCrop,
          rotation90: 0,
          fineRotation: 0,
          flipH: false,
          flipV: false,
        };
      });
      setStickerName(file.name.replace(/\.[^.]+$/, "").slice(0, 80) || "Figurinha");
      toast.success("Imagem importada para o estúdio");
    } catch (e: any) {
      toast.error(e?.message || "Falha ao importar imagem");
    }
  };

  const handleImportOverlayFile = async (file?: File | null) => {
    if (!file) return;
    if (!file.type.startsWith("image/")) {
      toast.error("Selecione uma imagem válida para adicionar como camada.");
      return;
    }
    if (doc.layers.length >= STUDIO_LIMITS.maxLayers) {
      toast.error(`Limite máximo de ${STUDIO_LIMITS.maxLayers} camadas atingido.`);
      return;
    }
    try {
      const dataUrl = await fileToDataUrl(file);
      const img = await loadHtmlImage(dataUrl);
      imageCacheRef.current.set(dataUrl, img);
      const newLayer: StudioImageLayer = {
        id: createStudioId("img"),
        type: "image",
        name: file.name.slice(0, 40) || "Imagem",
        src: dataUrl,
        x: 0.5,
        y: 0.5,
        scale: 1,
        rotation: 0,
        opacity: 1,
        flipH: false,
        flipV: false,
        visible: true,
        locked: false,
      };
      commitDoc((prev) => ({ ...prev, layers: [...prev.layers, newLayer] }));
      setSelectedLayerId(newLayer.id);
      setActiveTab("layers");
      toast.success("Camada de imagem adicionada");
    } catch (e: any) {
      toast.error(e?.message || "Falha ao carregar camada");
    }
  };

  const handleRestoreOriginal = () => {
    if (!doc.originalImageSrc) return;
    commitDoc((prev) => ({
      ...prev,
      baseImageSrc: prev.originalImageSrc,
      crop: { ...FULL_CROP_RECT },
      aspectRatio: "free",
      rotation90: 0,
      fineRotation: 0,
      flipH: false,
      flipV: false,
      filterId: "original",
      adjustments: { ...DEFAULT_STUDIO_ADJUSTMENTS },
      cutoutShape: "none",
      bgRemoveEnabled: false,
      stickerBorderWidth: 0,
      stickerShadow: false,
      layers: [],
      strokes: [],
    }));
    setSelectedLayerId(null);
    toast.success("Imagem restaurada para o original preservado");
  };

  const handleAddTextLayer = () => {
    if (doc.layers.length >= STUDIO_LIMITS.maxLayers) {
      toast.error(`Limite de ${STUDIO_LIMITS.maxLayers} camadas atingido.`);
      return;
    }
    const content = newTextValue.trim() || "Novo texto";
    const layer: StudioTextLayer = {
      id: createStudioId("txt"),
      type: "text",
      name: content.slice(0, 24),
      text: content,
      fontFamily: "sans",
      bold: true,
      fontSize: 38,
      color: "#FFFFFF",
      bgColor: "#EF4444",
      strokeColor: "#000000",
      align: "center",
      x: 0.5,
      y: 0.5,
      scale: 1,
      rotation: 0,
      opacity: 1,
      visible: true,
      locked: false,
    };
    commitDoc((prev) => ({ ...prev, layers: [...prev.layers, layer] }));
    setSelectedLayerId(layer.id);
    setDrawActive(false);
  };

  const handleAddStickerLayer = (opts: { name: string; src?: string; emoji?: string; stickerId?: number }) => {
    if (doc.layers.length >= STUDIO_LIMITS.maxLayers) {
      toast.error(`Limite de ${STUDIO_LIMITS.maxLayers} camadas atingido.`);
      return;
    }
    const layer: StudioStickerLayer = {
      id: createStudioId("stk"),
      type: "sticker",
      name: opts.name.slice(0, 32),
      src: opts.src,
      emoji: opts.emoji,
      stickerId: opts.stickerId,
      x: 0.5,
      y: 0.5,
      scale: 0.9,
      rotation: 0,
      opacity: 1,
      visible: true,
      locked: false,
    };
    commitDoc((prev) => ({ ...prev, layers: [...prev.layers, layer] }));
    setSelectedLayerId(layer.id);
    setDrawActive(false);
    toast.success(`Figurinha "${opts.name}" inserida na composição`);
  };

  const updateSelectedLayer = (updater: (layer: StudioLayer) => StudioLayer) => {
    if (!selectedLayerId) return;
    commitDoc((prev) => ({
      ...prev,
      layers: prev.layers.map((layer) => (layer.id === selectedLayerId ? updater(layer) : layer)),
    }));
  };

  // Pointer coordinates normalized 0..1 on preview canvas
  const getNormalizedCanvasPoint = (e: React.PointerEvent<HTMLCanvasElement>) => {
    const canvas = canvasRef.current;
    if (!canvas) return { x: 0.5, y: 0.5 };
    const rect = canvas.getBoundingClientRect();
    const x = Math.max(0, Math.min(1, (e.clientX - rect.left) / Math.max(1, rect.width)));
    const y = Math.max(0, Math.min(1, (e.clientY - rect.top) / Math.max(1, rect.height)));
    return { x, y };
  };

  const handleCanvasPointerDown = (e: React.PointerEvent<HTMLCanvasElement>) => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const pt = getNormalizedCanvasPoint(e);

    // Eyedropper picks exact pixel color for background removal
    if (eyedropperActive) {
      const ctx = canvas.getContext("2d", { willReadFrequently: true });
      if (ctx) {
        const px = Math.min(canvas.width - 1, Math.max(0, Math.floor(pt.x * canvas.width)));
        const py = Math.min(canvas.height - 1, Math.max(0, Math.floor(pt.y * canvas.height)));
        const pixel = ctx.getImageData(px, py, 1, 1).data;
        const hex = rgbToHex(pixel[0], pixel[1], pixel[2]);
        commitDoc((prev) => ({ ...prev, bgRemoveEnabled: true, bgRemoveColor: hex }));
        setEyedropperActive(false);
        toast.success(`Cor de fundo capturada: ${hex}`);
      }
      return;
    }

    canvas.setPointerCapture(e.pointerId);

    if (drawActive) {
      const stroke: StudioStroke = {
        id: createStudioId("str"),
        tool: drawTool,
        color: drawColor,
        size: drawSize,
        opacity: drawOpacity,
        points: [pt],
      };
      activeStrokeRef.current = stroke;
      setLiveDocOverride({ ...doc, strokes: [...doc.strokes, stroke] });
      return;
    }

    // Find topmost unlocked visible layer near tap point
    let hitLayer: StudioLayer | null = null;
    for (let i = doc.layers.length - 1; i >= 0; i--) {
      const l = doc.layers[i];
      if (!l.visible || l.locked) continue;
      const dist = Math.hypot(pt.x - l.x, pt.y - l.y);
      if (dist <= 0.18 * Math.max(0.6, l.scale)) {
        hitLayer = l;
        break;
      }
    }
    if (!hitLayer && selectedLayer && selectedLayer.visible && !selectedLayer.locked) {
      hitLayer = selectedLayer;
    }
    if (hitLayer) {
      setSelectedLayerId(hitLayer.id);
      draggingLayerRef.current = {
        id: hitLayer.id,
        startX: pt.x,
        startY: pt.y,
        origX: hitLayer.x,
        origY: hitLayer.y,
        docSnapshot: doc,
      };
    }
  };

  const handleCanvasPointerMove = (e: React.PointerEvent<HTMLCanvasElement>) => {
    const pt = getNormalizedCanvasPoint(e);
    if (activeStrokeRef.current) {
      const updatedStroke: StudioStroke = {
        ...activeStrokeRef.current,
        points: [...activeStrokeRef.current.points, pt],
      };
      activeStrokeRef.current = updatedStroke;
      setLiveDocOverride({
        ...doc,
        strokes: [...doc.strokes, updatedStroke],
      });
      return;
    }

    if (draggingLayerRef.current) {
      const drag = draggingLayerRef.current;
      const dx = pt.x - drag.startX;
      const dy = pt.y - drag.startY;
      const nextX = Math.max(0.02, Math.min(0.98, drag.origX + dx));
      const nextY = Math.max(0.02, Math.min(0.98, drag.origY + dy));
      setLiveDocOverride({
        ...drag.docSnapshot,
        layers: drag.docSnapshot.layers.map((l) =>
          l.id === drag.id ? { ...l, x: nextX, y: nextY } : l
        ),
      });
    }
  };

  const handleCanvasPointerUp = () => {
    if (activeStrokeRef.current) {
      const finished = activeStrokeRef.current;
      activeStrokeRef.current = null;
      setLiveDocOverride(null);
      commitDoc((prev) => ({
        ...prev,
        strokes: [...prev.strokes.slice(-(STUDIO_LIMITS.maxStrokes - 1)), finished],
      }));
      return;
    }
    if (draggingLayerRef.current) {
      const finalDoc = liveDocOverride;
      draggingLayerRef.current = null;
      setLiveDocOverride(null);
      if (finalDoc) {
        commitDoc(() => finalDoc);
      }
    }
  };

  const handleOpenPreview = async () => {
    setBusyAction("preview");
    try {
      const out = await exportStudioDocument(doc, doc.exportFormat, imageCacheRef.current);
      setPreviewMeta({
        dataUrl: out.dataUrl,
        width: out.width,
        height: out.height,
        fileSize: out.fileSize,
        mimeType: out.mimeType,
        hasTransparency: out.hasTransparency,
      });
      setPreviewCompareBefore(false);
      setPreviewModalOpen(true);
    } catch (e: any) {
      toast.error(e?.message || "Falha ao gerar pré-visualização");
    } finally {
      setBusyAction(null);
    }
  };

  const handleSaveAsPersonalSticker = async () => {
    if (!doc.baseImageSrc && doc.layers.length === 0 && doc.strokes.length === 0) {
      toast.error("Adicione uma imagem, figurinha, texto ou desenho antes de salvar.");
      return;
    }
    setBusyAction("save-sticker");
    try {
      const stickerDoc: StudioDocumentState = {
        ...doc,
        mode: "sticker",
        resizePreset: "512",
        canvasBgMode: "transparent",
        exportFormat: doc.exportFormat === "image/webp" ? "image/webp" : "image/png",
      };
      const out = await exportStudioDocument(
        stickerDoc,
        stickerDoc.exportFormat,
        imageCacheRef.current
      );
      await createStickerMutation.mutateAsync({
        tenantId: tenantId ?? undefined,
        name: stickerName.trim() || "Figurinha",
        category: stickerCategory.trim() || "geral",
        mimeType: out.mimeType === "image/webp" ? "image/webp" : "image/png",
        fileData: out.dataUrl,
        hasTransparency: out.hasTransparency,
        sourcePlatform: "pwa",
      });
    } catch (e: any) {
      if (!createStickerMutation.isError) {
        toast.error(e?.message || "Falha ao salvar figurinha");
      }
    } finally {
      setBusyAction(null);
    }
  };

  const handleAttachToComposer = async () => {
    if (!doc.baseImageSrc && doc.layers.length === 0 && doc.strokes.length === 0) {
      toast.error("Crie ou importe uma imagem antes de anexar ao compositor.");
      return;
    }
    setBusyAction("attach");
    try {
      const out = await exportStudioDocument(doc, doc.exportFormat, imageCacheRef.current);
      const ext =
        out.mimeType === "image/jpeg" ? "jpg" : out.mimeType === "image/webp" ? "webp" : "png";
      const baseName =
        doc.mode === "sticker"
          ? (stickerName.trim() || "figurinha")
          : (initialSource?.filename?.replace(/\.[^.]+$/, "") || "estudio-imagem") + "-editada";
      const safeFilename = `${baseName.replace(/[^a-zA-Z0-9._-]/g, "_").slice(0, 80)}.${ext}`;
      const file = new File([out.blob], safeFilename, { type: out.mimeType });
      await onAttachExported(file, {
        replaceIndex:
          replaceExistingAttachment && initialSource?.attachmentIndex != null
            ? initialSource.attachmentIndex
            : undefined,
        isSticker: doc.mode === "sticker",
        isEdited: Boolean(initialSource),
        originalUrl: doc.originalImageSrc ?? initialSource?.originalUrl ?? initialSource?.url,
      });
      onOpenChange(false);
    } catch (e: any) {
      toast.error(e?.message || "Falha ao anexar imagem ao compositor");
    } finally {
      setBusyAction(null);
    }
  };

  const handleDownloadExport = async () => {
    setBusyAction("download");
    try {
      const out = await exportStudioDocument(doc, doc.exportFormat, imageCacheRef.current);
      const ext =
        out.mimeType === "image/jpeg" ? "jpg" : out.mimeType === "image/webp" ? "webp" : "png";
      const link = document.createElement("a");
      link.href = out.dataUrl;
      link.download = `${(stickerName.trim() || "notifique-me-estudio").replace(/[^a-zA-Z0-9._-]/g, "_")}.${ext}`;
      document.body.appendChild(link);
      link.click();
      document.body.removeChild(link);
      toast.success("Imagem exportada com sucesso");
    } catch (e: any) {
      toast.error(e?.message || "Falha ao exportar arquivo");
    } finally {
      setBusyAction(null);
    }
  };

  const handleSendStickerDirect = async (id: number) => {
    setBusyAction(`send-sticker-${id}`);
    try {
      const prepared = await prepareStickerMutation.mutateAsync({
        id,
        tenantId: tenantId ?? undefined,
      });
      onAttachPreparedSticker(prepared);
      toast.success("Figurinha anexada ao compositor (original preservada na coleção)");
      onOpenChange(false);
    } finally {
      setBusyAction(null);
    }
  };

  const handleEditPersonalSticker = async (sticker: any) => {
    try {
      const img = await loadHtmlImage(sticker.mediaUrl);
      imageCacheRef.current.set(sticker.mediaUrl, img);
      setStickerName(sticker.name || "Figurinha");
      setStickerCategory(sticker.category || "geral");
      commitDoc((prev) => ({
        ...prev,
        mode: "sticker",
        baseImageSrc: sticker.mediaUrl,
        originalImageSrc: sticker.mediaUrl,
        baseImageWidth: img.naturalWidth || sticker.width || 512,
        baseImageHeight: img.naturalHeight || sticker.height || 512,
        canvasBgMode: "transparent",
        resizePreset: "512",
        crop: { ...FULL_CROP_RECT },
        rotation90: 0,
        fineRotation: 0,
        flipH: false,
        flipV: false,
        filterId: "original",
        adjustments: { ...DEFAULT_STUDIO_ADJUSTMENTS },
        cutoutShape: "none",
        bgRemoveEnabled: false,
        stickerBorderWidth: 0,
        stickerShadow: false,
      }));
      toast.success(`Editando figurinha "${sticker.name}"`);
    } catch {
      toast.error("Não foi possível abrir a figurinha para edição.");
    }
  };

  const personalStickersList = useMemo(() => {
    const items = stickersQuery.data?.data ?? [];
    const q = stickerSearch.trim().toLowerCase();
    if (!q) return items;
    return items.filter(
      (s) => s.name.toLowerCase().includes(q) || s.category.toLowerCase().includes(q)
    );
  }, [stickersQuery.data?.data, stickerSearch]);

  const tabItems: Array<{ id: StudioTab; label: string; icon: React.ReactNode }> = [
    { id: "base", label: "Base", icon: <ImagePlus className="h-3.5 w-3.5" /> },
    { id: "crop", label: "Recorte", icon: <Crop className="h-3.5 w-3.5" /> },
    { id: "adjust", label: "Filtros", icon: <SlidersHorizontal className="h-3.5 w-3.5" /> },
    { id: "text", label: "Texto", icon: <Type className="h-3.5 w-3.5" /> },
    { id: "draw", label: "Desenho", icon: <Paintbrush className="h-3.5 w-3.5" /> },
    { id: "stickers", label: "Figurinhas", icon: <Sticker className="h-3.5 w-3.5" /> },
    { id: "layers", label: "Camadas", icon: <Layers className="h-3.5 w-3.5" /> },
    { id: "export", label: "Exportar", icon: <Send className="h-3.5 w-3.5" /> },
  ];

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="flex h-[100dvh] w-screen max-w-none flex-col gap-0 overflow-hidden rounded-none p-0 sm:h-[96dvh] sm:w-[96vw] sm:max-w-[1600px] sm:rounded-xl">
        {/* Top bar */}
        <DialogHeader className="shrink-0 border-b px-4 py-3">
          <div className="flex flex-wrap items-center justify-between gap-2 pr-8">
            <div className="flex items-center gap-2">
              <Sparkles className="h-5 w-5 text-primary" />
              <DialogTitle className="text-base font-bold">Estúdio Visual</DialogTitle>
              <div className="ml-2 flex rounded-lg border bg-muted/40 p-0.5 text-xs">
                {(
                  [
                    ["photo", "Foto"],
                    ["sticker", "Figurinha"],
                    ["compose", "Composição"],
                  ] as const
                ).map(([id, label]) => (
                  <button
                    key={id}
                    type="button"
                    onClick={() => handleSwitchMode(id)}
                    className={`rounded-md px-2.5 py-1 font-medium transition ${
                      doc.mode === id
                        ? "bg-primary text-primary-foreground"
                        : "text-muted-foreground hover:text-foreground"
                    }`}
                  >
                    {label}
                  </button>
                ))}
              </div>
            </div>

            <div className="flex flex-wrap items-center gap-1.5">
              <Button
                type="button"
                size="sm"
                variant="outline"
                onClick={handleUndo}
                disabled={history.past.length === 0}
                title="Desfazer (Ctrl+Z)"
              >
                <Undo2 className="h-4 w-4" />
              </Button>
              <Button
                type="button"
                size="sm"
                variant="outline"
                onClick={handleRedo}
                disabled={history.future.length === 0}
                title="Refazer (Ctrl+Y)"
              >
                <Redo2 className="h-4 w-4" />
              </Button>
              <Button
                type="button"
                size="sm"
                variant="outline"
                onClick={handleOpenPreview}
                disabled={busyAction !== null}
              >
                <Eye className="mr-1 h-4 w-4" />
                Prévia
              </Button>
              <Button
                type="button"
                size="sm"
                onClick={handleAttachToComposer}
                disabled={busyAction !== null}
              >
                <Send className="mr-1 h-4 w-4" />
                {busyAction === "attach" ? "Processando..." : "Anexar"}
              </Button>
            </div>
          </div>
        </DialogHeader>

        {/* Main workspace: Canvas + Tool Panel */}
        <div className="grid min-h-0 flex-1 grid-cols-1 grid-rows-[minmax(0,1.1fr)_minmax(0,0.9fr)] overflow-hidden lg:grid-rows-1 lg:grid-cols-[minmax(0,1fr)_400px]">
          {/* Stage */}
          <div className="relative flex min-h-0 flex-col items-center justify-center overflow-hidden bg-zinc-950/90 p-2 sm:p-3">
            <div
              className="relative flex max-h-full max-w-full items-center justify-center overflow-hidden rounded-xl border border-white/15 shadow-2xl"
              style={CHECKERBOARD_STYLE}
            >
              <canvas
                ref={canvasRef}
                onPointerDown={handleCanvasPointerDown}
                onPointerMove={handleCanvasPointerMove}
                onPointerUp={handleCanvasPointerUp}
                onPointerCancel={handleCanvasPointerUp}
                className={`max-h-[52dvh] max-w-full touch-none object-contain sm:max-h-[64dvh] lg:max-h-[78dvh] ${
                  eyedropperActive
                    ? "cursor-crosshair"
                    : drawActive
                      ? "cursor-crosshair"
                      : "cursor-grab active:cursor-grabbing"
                }`}
              />
            </div>

            <div className="mt-2 flex flex-wrap items-center justify-center gap-2 text-[11px] text-zinc-300">
              <span>
                {outputDimensions.width} × {outputDimensions.height}px
              </span>
              <span>•</span>
              <span>{doc.exportFormat.replace("image/", "").toUpperCase()}</span>
              <span>•</span>
              <span>
                {doc.canvasBgMode === "transparent" && doc.exportFormat !== "image/jpeg"
                  ? "Fundo transparente"
                  : "Fundo opaco"}
              </span>
              {eyedropperActive ? (
                <span className="rounded bg-amber-500/20 px-2 py-0.5 text-amber-300">
                  Toque na imagem para capturar a cor do fundo
                </span>
              ) : drawActive ? (
                <span className="rounded bg-primary/20 px-2 py-0.5 text-primary">
                  Desenho ativo ({drawTool === "eraser" ? "Borracha" : drawTool === "highlighter" ? "Marca-texto" : "Caneta"})
                </span>
              ) : selectedLayer ? (
                <span className="rounded bg-white/10 px-2 py-0.5">
                  Arraste no canvas para mover: {selectedLayer.name}
                </span>
              ) : null}
            </div>
          </div>

          {/* Controls */}
          <div className="flex min-h-0 flex-col border-t bg-background lg:border-l lg:border-t-0">
            {/* Tool tabs */}
            <div className="flex shrink-0 gap-1 overflow-x-auto border-b p-2">
              {tabItems.map((tab) => (
                <button
                  key={tab.id}
                  type="button"
                  onClick={() => {
                    setActiveTab(tab.id);
                    if (tab.id === "draw") setDrawActive(true);
                    else if (drawActive && tab.id !== "stickers") setDrawActive(false);
                  }}
                  className={`inline-flex shrink-0 items-center gap-1 rounded-lg px-2.5 py-1.5 text-xs font-medium transition ${
                    activeTab === tab.id
                      ? "bg-primary text-primary-foreground"
                      : "bg-muted/50 text-muted-foreground hover:bg-muted hover:text-foreground"
                  }`}
                >
                  {tab.icon}
                  {tab.label}
                </button>
              ))}
            </div>

            {/* Active tool content */}
            <div className="min-h-0 flex-1 space-y-4 overflow-y-auto p-3.5 text-xs">
              <input
                ref={baseInputRef}
                type="file"
                accept="image/png,image/jpeg,image/webp,image/gif"
                className="hidden"
                onChange={(e) => {
                  void handleImportBaseFile(e.target.files?.[0]);
                  e.target.value = "";
                }}
              />
              <input
                ref={layerInputRef}
                type="file"
                accept="image/png,image/jpeg,image/webp,image/gif"
                className="hidden"
                onChange={(e) => {
                  void handleImportOverlayFile(e.target.files?.[0]);
                  e.target.value = "";
                }}
              />

              {/* TAB: BASE / IMPORT */}
              {activeTab === "base" && (
                <div className="space-y-3">
                  <div className="grid grid-cols-2 gap-2">
                    <Button
                      type="button"
                      variant="default"
                      size="sm"
                      onClick={() => baseInputRef.current?.click()}
                    >
                      <ImagePlus className="mr-1.5 h-4 w-4" />
                      Importar foto
                    </Button>
                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      onClick={() => layerInputRef.current?.click()}
                    >
                      <Layers className="mr-1.5 h-4 w-4" />
                      Adicionar camada
                    </Button>
                  </div>

                  {doc.originalImageSrc && (
                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      className="w-full"
                      onClick={handleRestoreOriginal}
                    >
                      <RotateCcw className="mr-1.5 h-3.5 w-3.5" />
                      Restaurar imagem original (preservada)
                    </Button>
                  )}

                  <div className="space-y-2 rounded-xl border p-3">
                    <Label className="text-xs font-semibold">Fundo da composição</Label>
                    <div className="flex gap-2">
                      <Button
                        type="button"
                        size="sm"
                        variant={doc.canvasBgMode === "transparent" ? "default" : "outline"}
                        onClick={() =>
                          commitDoc((p) => ({ ...p, canvasBgMode: "transparent", exportFormat: p.exportFormat === "image/jpeg" ? "image/png" : p.exportFormat }))
                        }
                      >
                        Transparente
                      </Button>
                      <Button
                        type="button"
                        size="sm"
                        variant={doc.canvasBgMode === "solid" ? "default" : "outline"}
                        onClick={() => commitDoc((p) => ({ ...p, canvasBgMode: "solid" }))}
                      >
                        Cor sólida
                      </Button>
                    </div>
                    {doc.canvasBgMode === "solid" && (
                      <div className="flex flex-wrap items-center gap-1.5 pt-1">
                        {STUDIO_COLOR_SWATCHES.map((hex) => (
                          <button
                            key={hex}
                            type="button"
                            onClick={() => commitDoc((p) => ({ ...p, canvasBgColor: hex }))}
                            className={`h-6 w-6 rounded-full border-2 ${
                              doc.canvasBgColor === hex ? "border-primary scale-110" : "border-white/30"
                            }`}
                            style={{ backgroundColor: hex }}
                            title={hex}
                          />
                        ))}
                        <input
                          type="color"
                          value={doc.canvasBgColor}
                          onChange={(e) => commitDoc((p) => ({ ...p, canvasBgColor: e.target.value }))}
                          className="h-6 w-8 cursor-pointer rounded border bg-transparent"
                        />
                      </div>
                    )}
                  </div>

                  {doc.baseImageSrc && (
                    <Button
                      type="button"
                      variant="ghost"
                      size="sm"
                      className="w-full text-destructive"
                      onClick={() => commitDoc((p) => ({ ...p, baseImageSrc: null }))}
                    >
                      Remover imagem de fundo (tela em branco)
                    </Button>
                  )}
                </div>
              )}

              {/* TAB: CROP & TRANSFORM */}
              {activeTab === "crop" && (
                <div className="space-y-4">
                  <div className="space-y-2 rounded-xl border p-3">
                    <Label className="text-xs font-semibold">Rotação e espelhamento</Label>
                    <div className="grid grid-cols-4 gap-1.5">
                      <Button
                        type="button"
                        size="sm"
                        variant="outline"
                        onClick={() =>
                          commitDoc((p) => ({
                            ...p,
                            rotation90: (((p.rotation90 - 90) % 360 + 360) % 360) as 0 | 90 | 180 | 270,
                          }))
                        }
                      >
                        <RotateCcw className="h-3.5 w-3.5" />
                      </Button>
                      <Button
                        type="button"
                        size="sm"
                        variant="outline"
                        onClick={() =>
                          commitDoc((p) => ({
                            ...p,
                            rotation90: (((p.rotation90 + 90) % 360) as 0 | 90 | 180 | 270),
                          }))
                        }
                      >
                        <RotateCw className="h-3.5 w-3.5" />
                      </Button>
                      <Button
                        type="button"
                        size="sm"
                        variant={doc.flipH ? "default" : "outline"}
                        onClick={() => commitDoc((p) => ({ ...p, flipH: !p.flipH }))}
                      >
                        <FlipHorizontal2 className="h-3.5 w-3.5" />
                      </Button>
                      <Button
                        type="button"
                        size="sm"
                        variant={doc.flipV ? "default" : "outline"}
                        onClick={() => commitDoc((p) => ({ ...p, flipV: !p.flipV }))}
                      >
                        <FlipVertical2 className="h-3.5 w-3.5" />
                      </Button>
                    </div>
                    <div className="space-y-1 pt-1">
                      <div className="flex justify-between">
                        <span>Ângulo livre</span>
                        <span>{doc.fineRotation}°</span>
                      </div>
                      <input
                        type="range"
                        min={-180}
                        max={180}
                        value={doc.fineRotation}
                        onChange={(e) => commitDoc((p) => ({ ...p, fineRotation: Number(e.target.value) }))}
                        className="w-full accent-primary"
                      />
                    </div>
                  </div>

                  <div className="space-y-2 rounded-xl border p-3">
                    <Label className="text-xs font-semibold">Proporção e recorte</Label>
                    <div className="flex flex-wrap gap-1.5">
                      {STUDIO_ASPECT_RATIOS.map((ar) => (
                        <Button
                          key={ar.id}
                          type="button"
                          size="sm"
                          variant={doc.aspectRatio === ar.id ? "default" : "outline"}
                          onClick={() => {
                            const swapped = doc.rotation90 === 90 || doc.rotation90 === 270;
                            const w = swapped ? doc.baseImageHeight : doc.baseImageWidth;
                            const h = swapped ? doc.baseImageWidth : doc.baseImageHeight;
                            commitDoc((p) => ({
                              ...p,
                              aspectRatio: ar.id as StudioAspectRatioId,
                              crop: computeCropBoundsForAspect(w, h, ar.id as StudioAspectRatioId),
                            }));
                          }}
                        >
                          {ar.label}
                        </Button>
                      ))}
                    </div>

                    <div className="grid grid-cols-2 gap-2 pt-1">
                      <div>
                        <div className="flex justify-between"><span>Esquerda</span><span>{Math.round(doc.crop.x * 100)}%</span></div>
                        <input
                          type="range"
                          min={0}
                          max={Math.round((1 - doc.crop.width) * 100)}
                          value={Math.round(doc.crop.x * 100)}
                          onChange={(e) => commitDoc((p) => ({ ...p, crop: { ...p.crop, x: Number(e.target.value) / 100 } }))}
                          className="w-full accent-primary"
                        />
                      </div>
                      <div>
                        <div className="flex justify-between"><span>Topo</span><span>{Math.round(doc.crop.y * 100)}%</span></div>
                        <input
                          type="range"
                          min={0}
                          max={Math.round((1 - doc.crop.height) * 100)}
                          value={Math.round(doc.crop.y * 100)}
                          onChange={(e) => commitDoc((p) => ({ ...p, crop: { ...p.crop, y: Number(e.target.value) / 100 } }))}
                          className="w-full accent-primary"
                        />
                      </div>
                      <div>
                        <div className="flex justify-between"><span>Largura</span><span>{Math.round(doc.crop.width * 100)}%</span></div>
                        <input
                          type="range"
                          min={15}
                          max={100}
                          value={Math.round(doc.crop.width * 100)}
                          onChange={(e) => {
                            const w = Number(e.target.value) / 100;
                            commitDoc((p) => ({
                              ...p,
                              aspectRatio: "free",
                              crop: { ...p.crop, width: w, x: Math.min(p.crop.x, 1 - w) },
                            }));
                          }}
                          className="w-full accent-primary"
                        />
                      </div>
                      <div>
                        <div className="flex justify-between"><span>Altura</span><span>{Math.round(doc.crop.height * 100)}%</span></div>
                        <input
                          type="range"
                          min={15}
                          max={100}
                          value={Math.round(doc.crop.height * 100)}
                          onChange={(e) => {
                            const h = Number(e.target.value) / 100;
                            commitDoc((p) => ({
                              ...p,
                              aspectRatio: "free",
                              crop: { ...p.crop, height: h, y: Math.min(p.crop.y, 1 - h) },
                            }));
                          }}
                          className="w-full accent-primary"
                        />
                      </div>
                    </div>
                  </div>

                  <div className="space-y-2 rounded-xl border p-3">
                    <Label className="text-xs font-semibold">Redimensionamento</Label>
                    <div className="flex flex-wrap gap-1.5">
                      {STUDIO_RESIZE_PRESETS.map((preset) => (
                        <Button
                          key={preset.id}
                          type="button"
                          size="sm"
                          variant={doc.resizePreset === preset.id ? "default" : "outline"}
                          onClick={() =>
                            commitDoc((p) => ({
                              ...p,
                              resizePreset: preset.id as StudioResizePresetId,
                            }))
                          }
                        >
                          {preset.label}
                        </Button>
                      ))}
                    </div>
                    {doc.resizePreset === "custom" && (
                      <div className="grid grid-cols-2 gap-2 pt-1">
                        <div>
                          <Label className="text-[11px]">Largura (px)</Label>
                          <Input
                            type="number"
                            min={64}
                            max={2048}
                            value={doc.customWidth}
                            onChange={(e) => {
                              const nextW = Math.max(64, Math.min(2048, Number(e.target.value) || 512));
                              commitDoc((p) => ({
                                ...p,
                                customWidth: nextW,
                                customHeight: p.lockAspect
                                  ? Math.max(64, Math.min(2048, Math.round((nextW * p.baseImageHeight) / Math.max(1, p.baseImageWidth))))
                                  : p.customHeight,
                              }));
                            }}
                          />
                        </div>
                        <div>
                          <Label className="text-[11px]">Altura (px)</Label>
                          <Input
                            type="number"
                            min={64}
                            max={2048}
                            value={doc.customHeight}
                            onChange={(e) =>
                              commitDoc((p) => ({
                                ...p,
                                customHeight: Math.max(64, Math.min(2048, Number(e.target.value) || 512)),
                              }))
                            }
                          />
                        </div>
                      </div>
                    )}
                  </div>
                </div>
              )}

              {/* TAB: FILTERS & ADJUSTMENTS */}
              {activeTab === "adjust" && (
                <div className="space-y-4">
                  <div className="space-y-2 rounded-xl border p-3">
                    <Label className="text-xs font-semibold">Filtros</Label>
                    <div className="grid grid-cols-3 gap-1.5">
                      {STUDIO_FILTERS.map((f) => (
                        <Button
                          key={f.id}
                          type="button"
                          size="sm"
                          variant={doc.filterId === f.id ? "default" : "outline"}
                          onClick={() => commitDoc((p) => ({ ...p, filterId: f.id }))}
                        >
                          {f.label}
                        </Button>
                      ))}
                    </div>
                  </div>

                  <div className="space-y-2.5 rounded-xl border p-3">
                    <div className="flex items-center justify-between">
                      <Label className="text-xs font-semibold">Ajustes de imagem</Label>
                      <Button
                        type="button"
                        variant="ghost"
                        size="sm"
                        className="h-6 px-2 text-[11px]"
                        onClick={() =>
                          commitDoc((p) => ({
                            ...p,
                            filterId: "original",
                            adjustments: { ...DEFAULT_STUDIO_ADJUSTMENTS },
                          }))
                        }
                      >
                        Resetar
                      </Button>
                    </div>
                    {(
                      [
                        ["brightness", "Brilho", -100, 100],
                        ["contrast", "Contraste", -100, 100],
                        ["saturation", "Saturação", -100, 100],
                        ["warmth", "Temperatura", -100, 100],
                        ["sharpness", "Nitidez", 0, 100],
                        ["blur", "Desfoque", 0, 100],
                        ["opacity", "Opacidade", 10, 100],
                      ] as const
                    ).map(([key, label, min, max]) => (
                      <div key={key} className="space-y-0.5">
                        <div className="flex justify-between">
                          <span>{label}</span>
                          <span>{doc.adjustments[key]}</span>
                        </div>
                        <input
                          type="range"
                          min={min}
                          max={max}
                          value={doc.adjustments[key]}
                          onChange={(e) =>
                            commitDoc((p) => ({
                              ...p,
                              adjustments: { ...p.adjustments, [key]: Number(e.target.value) },
                            }))
                          }
                          className="w-full accent-primary"
                        />
                      </div>
                    ))}
                  </div>
                </div>
              )}

              {/* TAB: TEXT */}
              {activeTab === "text" && (
                <div className="space-y-3">
                  <div className="space-y-2 rounded-xl border p-3">
                    <Label className="text-xs font-semibold">Adicionar texto</Label>
                    <div className="flex gap-2">
                      <Input
                        value={newTextValue}
                        onChange={(e) => setNewTextValue(e.target.value)}
                        placeholder="Digite o texto..."
                      />
                      <Button type="button" size="sm" onClick={handleAddTextLayer}>
                        Adicionar
                      </Button>
                    </div>
                  </div>

                  {selectedLayer?.type === "text" ? (
                    <div className="space-y-3 rounded-xl border p-3">
                      <Label className="text-xs font-semibold">Editar texto selecionado</Label>
                      <Input
                        value={selectedLayer.text}
                        onChange={(e) =>
                          updateSelectedLayer((l) =>
                            l.type === "text"
                              ? { ...l, text: e.target.value, name: e.target.value.slice(0, 24) || "Texto" }
                              : l
                          )
                        }
                      />
                      <div className="flex flex-wrap gap-1.5">
                        {(["sans", "serif", "mono"] as const).map((font) => (
                          <Button
                            key={font}
                            type="button"
                            size="sm"
                            variant={selectedLayer.fontFamily === font ? "default" : "outline"}
                            onClick={() =>
                              updateSelectedLayer((l) => (l.type === "text" ? { ...l, fontFamily: font } : l))
                            }
                          >
                            {font.toUpperCase()}
                          </Button>
                        ))}
                        <Button
                          type="button"
                          size="sm"
                          variant={selectedLayer.bold ? "default" : "outline"}
                          onClick={() =>
                            updateSelectedLayer((l) => (l.type === "text" ? { ...l, bold: !l.bold } : l))
                          }
                        >
                          Negrito
                        </Button>
                      </div>

                      <div>
                        <div className="flex justify-between"><span>Tamanho</span><span>{selectedLayer.fontSize}px</span></div>
                        <input
                          type="range"
                          min={16}
                          max={96}
                          value={selectedLayer.fontSize}
                          onChange={(e) =>
                            updateSelectedLayer((l) => (l.type === "text" ? { ...l, fontSize: Number(e.target.value) } : l))
                          }
                          className="w-full accent-primary"
                        />
                      </div>

                      <div>
                        <Label className="text-[11px]">Cor do texto</Label>
                        <div className="mt-1 flex flex-wrap gap-1.5">
                          {STUDIO_COLOR_SWATCHES.map((hex) => (
                            <button
                              key={hex}
                              type="button"
                              onClick={() =>
                                updateSelectedLayer((l) => (l.type === "text" ? { ...l, color: hex } : l))
                              }
                              className={`h-5 w-5 rounded-full border ${
                                selectedLayer.color === hex ? "ring-2 ring-primary" : "border-white/30"
                              }`}
                              style={{ backgroundColor: hex }}
                            />
                          ))}
                        </div>
                      </div>

                      <div>
                        <div className="flex items-center justify-between">
                          <Label className="text-[11px]">Fundo do texto</Label>
                          <button
                            type="button"
                            className="text-[11px] underline"
                            onClick={() =>
                              updateSelectedLayer((l) =>
                                l.type === "text" ? { ...l, bgColor: l.bgColor ? null : "#EF4444" } : l
                              )
                            }
                          >
                            {selectedLayer.bgColor ? "Sem fundo" : "Ativar fundo"}
                          </button>
                        </div>
                        {selectedLayer.bgColor && (
                          <div className="mt-1 flex flex-wrap gap-1.5">
                            {STUDIO_COLOR_SWATCHES.map((hex) => (
                              <button
                                key={hex}
                                type="button"
                                onClick={() =>
                                  updateSelectedLayer((l) => (l.type === "text" ? { ...l, bgColor: hex } : l))
                                }
                                className={`h-5 w-5 rounded-full border ${
                                  selectedLayer.bgColor === hex ? "ring-2 ring-primary" : "border-white/30"
                                }`}
                                style={{ backgroundColor: hex }}
                              />
                            ))}
                          </div>
                        )}
                      </div>

                      <div>
                        <div className="flex items-center justify-between">
                          <Label className="text-[11px]">Contorno</Label>
                          <button
                            type="button"
                            className="text-[11px] underline"
                            onClick={() =>
                              updateSelectedLayer((l) =>
                                l.type === "text" ? { ...l, strokeColor: l.strokeColor ? null : "#000000" } : l
                              )
                            }
                          >
                            {selectedLayer.strokeColor ? "Remover contorno" : "Ativar contorno"}
                          </button>
                        </div>
                      </div>
                    </div>
                  ) : (
                    <p className="text-muted-foreground">
                      Adicione um texto acima ou selecione uma camada de texto no canvas para personalizar.
                    </p>
                  )}
                </div>
              )}

              {/* TAB: DRAW */}
              {activeTab === "draw" && (
                <div className="space-y-3 rounded-xl border p-3">
                  <div className="flex items-center justify-between">
                    <Label className="text-xs font-semibold">Desenho livre e borracha</Label>
                    <Button
                      type="button"
                      size="sm"
                      variant={drawActive ? "default" : "outline"}
                      onClick={() => setDrawActive((v) => !v)}
                    >
                      {drawActive ? "Pincel ativo" : "Ativar pincel"}
                    </Button>
                  </div>

                  <div className="grid grid-cols-3 gap-1.5">
                    <Button
                      type="button"
                      size="sm"
                      variant={drawTool === "pen" ? "default" : "outline"}
                      onClick={() => {
                        setDrawTool("pen");
                        setDrawActive(true);
                      }}
                    >
                      <Pencil className="mr-1 h-3.5 w-3.5" />
                      Caneta
                    </Button>
                    <Button
                      type="button"
                      size="sm"
                      variant={drawTool === "highlighter" ? "default" : "outline"}
                      onClick={() => {
                        setDrawTool("highlighter");
                        setDrawActive(true);
                      }}
                    >
                      <Paintbrush className="mr-1 h-3.5 w-3.5" />
                      Marca
                    </Button>
                    <Button
                      type="button"
                      size="sm"
                      variant={drawTool === "eraser" ? "default" : "outline"}
                      onClick={() => {
                        setDrawTool("eraser");
                        setDrawActive(true);
                      }}
                    >
                      <Eraser className="mr-1 h-3.5 w-3.5" />
                      Borracha
                    </Button>
                  </div>

                  {drawTool !== "eraser" && (
                    <div className="flex flex-wrap gap-1.5">
                      {STUDIO_COLOR_SWATCHES.map((hex) => (
                        <button
                          key={hex}
                          type="button"
                          onClick={() => setDrawColor(hex)}
                          className={`h-6 w-6 rounded-full border-2 ${
                            drawColor === hex ? "border-primary scale-110" : "border-white/30"
                          }`}
                          style={{ backgroundColor: hex }}
                        />
                      ))}
                    </div>
                  )}

                  <div>
                    <div className="flex justify-between"><span>Espessura</span><span>{drawSize}px</span></div>
                    <input
                      type="range"
                      min={2}
                      max={40}
                      value={drawSize}
                      onChange={(e) => setDrawSize(Number(e.target.value))}
                      className="w-full accent-primary"
                    />
                  </div>

                  <div>
                    <div className="flex justify-between"><span>Opacidade</span><span>{Math.round(drawOpacity * 100)}%</span></div>
                    <input
                      type="range"
                      min={15}
                      max={100}
                      value={Math.round(drawOpacity * 100)}
                      onChange={(e) => setDrawOpacity(Number(e.target.value) / 100)}
                      className="w-full accent-primary"
                    />
                  </div>

                  <div className="flex gap-2">
                    <Button
                      type="button"
                      size="sm"
                      variant="outline"
                      className="flex-1"
                      disabled={doc.strokes.length === 0}
                      onClick={() => commitDoc((p) => ({ ...p, strokes: p.strokes.slice(0, -1) }))}
                    >
                      Apagar último traço
                    </Button>
                    <Button
                      type="button"
                      size="sm"
                      variant="ghost"
                      disabled={doc.strokes.length === 0}
                      onClick={() => commitDoc((p) => ({ ...p, strokes: [] }))}
                    >
                      Limpar ({doc.strokes.length})
                    </Button>
                  </div>
                </div>
              )}

              {/* TAB: STICKERS (MAKER + PERSONAL COLLECTION) */}
              {activeTab === "stickers" && (
                <div className="space-y-4">
                  {/* Sticker Maker tools */}
                  <div className="space-y-2.5 rounded-xl border p-3">
                    <Label className="text-xs font-semibold">Criar / Editar figurinha (512×512)</Label>

                    <div>
                      <span className="text-[11px] text-muted-foreground">Recorte / Máscara</span>
                      <div className="mt-1 flex flex-wrap gap-1">
                        {STUDIO_CUTOUT_SHAPES.map((shape) => (
                          <Button
                            key={shape.id}
                            type="button"
                            size="sm"
                            variant={doc.cutoutShape === shape.id ? "default" : "outline"}
                            onClick={() =>
                              commitDoc((p) => ({
                                ...p,
                                cutoutShape: shape.id,
                                canvasBgMode: "transparent",
                              }))
                            }
                          >
                            {shape.label}
                          </Button>
                        ))}
                      </div>
                    </div>

                    <div className="space-y-2 rounded-lg bg-muted/40 p-2">
                      <div className="flex items-center justify-between gap-2">
                        <span className="font-medium">Remover fundo por cor</span>
                        <Button
                          type="button"
                          size="sm"
                          variant={doc.bgRemoveEnabled ? "default" : "outline"}
                          onClick={async () => {
                            if (!doc.bgRemoveEnabled && doc.baseImageSrc) {
                              const sampled = await sampleCornerColorFromImage(doc.baseImageSrc).catch(() => "#FFFFFF");
                              commitDoc((p) => ({
                                ...p,
                                bgRemoveEnabled: true,
                                bgRemoveColor: sampled,
                                canvasBgMode: "transparent",
                              }));
                            } else {
                              commitDoc((p) => ({ ...p, bgRemoveEnabled: !p.bgRemoveEnabled }));
                            }
                          }}
                        >
                          <Wand2 className="mr-1 h-3.5 w-3.5" />
                          {doc.bgRemoveEnabled ? "Ativo" : "Ativar"}
                        </Button>
                      </div>
                      {doc.bgRemoveEnabled && (
                        <>
                          <div className="flex items-center gap-2">
                            <span
                              className="h-5 w-5 rounded border"
                              style={{ backgroundColor: doc.bgRemoveColor }}
                            />
                            <Button
                              type="button"
                              size="sm"
                              variant={eyedropperActive ? "default" : "outline"}
                              onClick={() => setEyedropperActive((v) => !v)}
                            >
                              <Pipette className="mr-1 h-3.5 w-3.5" />
                              Capturar cor na foto
                            </Button>
                            <Button
                              type="button"
                              size="sm"
                              variant={drawActive && drawTool === "eraser" ? "default" : "outline"}
                              onClick={() => {
                                setDrawTool("eraser");
                                setDrawActive(true);
                              }}
                            >
                              <Eraser className="mr-1 h-3.5 w-3.5" />
                              Borracha
                            </Button>
                          </div>
                          <div>
                            <div className="flex justify-between">
                              <span>Tolerância</span>
                              <span>{doc.bgRemoveTolerance}%</span>
                            </div>
                            <input
                              type="range"
                              min={5}
                              max={85}
                              value={doc.bgRemoveTolerance}
                              onChange={(e) =>
                                commitDoc((p) => ({ ...p, bgRemoveTolerance: Number(e.target.value) }))
                              }
                              className="w-full accent-primary"
                            />
                          </div>
                        </>
                      )}
                    </div>

                    <div className="space-y-1.5">
                      <div className="flex justify-between">
                        <span>Borda da figurinha</span>
                        <span>{doc.stickerBorderWidth}px</span>
                      </div>
                      <input
                        type="range"
                        min={0}
                        max={24}
                        value={doc.stickerBorderWidth}
                        onChange={(e) =>
                          commitDoc((p) => ({ ...p, stickerBorderWidth: Number(e.target.value) }))
                        }
                        className="w-full accent-primary"
                      />
                      <div className="flex flex-wrap items-center gap-1.5">
                        {STUDIO_COLOR_SWATCHES.slice(0, 7).map((hex) => (
                          <button
                            key={hex}
                            type="button"
                            onClick={() => commitDoc((p) => ({ ...p, stickerBorderColor: hex }))}
                            className={`h-5 w-5 rounded-full border ${
                              doc.stickerBorderColor === hex ? "ring-2 ring-primary" : "border-white/30"
                            }`}
                            style={{ backgroundColor: hex }}
                          />
                        ))}
                        <Button
                          type="button"
                          size="sm"
                          variant={doc.stickerShadow ? "default" : "outline"}
                          onClick={() => commitDoc((p) => ({ ...p, stickerShadow: !p.stickerShadow }))}
                        >
                          Sombra
                        </Button>
                      </div>
                    </div>

                    <div className="grid grid-cols-2 gap-2 pt-1">
                      <Input
                        value={stickerName}
                        onChange={(e) => setStickerName(e.target.value)}
                        placeholder="Nome da figurinha"
                      />
                      <Input
                        value={stickerCategory}
                        onChange={(e) => setStickerCategory(e.target.value)}
                        placeholder="Categoria (ex: promo)"
                      />
                    </div>
                    <Button
                      type="button"
                      size="sm"
                      className="w-full"
                      disabled={busyAction !== null || createStickerMutation.isPending}
                      onClick={handleSaveAsPersonalSticker}
                    >
                      <Save className="mr-1.5 h-4 w-4" />
                      {busyAction === "save-sticker" ? "Salvando..." : "Salvar na minha coleção"}
                    </Button>
                  </div>

                  {/* Quick built-in badges */}
                  <div className="space-y-1.5 rounded-xl border p-3">
                    <Label className="text-xs font-semibold">Selos rápidos</Label>
                    <div className="grid grid-cols-4 gap-1.5">
                      {STUDIO_BUILTIN_BADGES.map((badge) => (
                        <button
                          key={badge.id}
                          type="button"
                          onClick={() =>
                            handleAddStickerLayer({ name: badge.label, emoji: badge.emoji })
                          }
                          className="flex flex-col items-center rounded-lg border p-1.5 hover:bg-muted"
                        >
                          <span className="text-lg">{badge.emoji}</span>
                          <span className="text-[10px] text-muted-foreground">{badge.label}</span>
                        </button>
                      ))}
                    </div>
                  </div>

                  {/* Personal synced sticker collection */}
                  <div className="space-y-2 rounded-xl border p-3">
                    <div className="flex items-center justify-between">
                      <Label className="text-xs font-semibold">
                        Minha coleção ({personalStickersList.length})
                      </Label>
                      <span className="text-[10px] text-muted-foreground">Sincronizada Android + PWA</span>
                    </div>
                    <Input
                      value={stickerSearch}
                      onChange={(e) => setStickerSearch(e.target.value)}
                      placeholder="Buscar figurinha..."
                    />
                    {stickersQuery.isLoading ? (
                      <p className="py-3 text-center text-muted-foreground">Carregando coleção...</p>
                    ) : personalStickersList.length === 0 ? (
                      <p className="py-3 text-center text-muted-foreground">
                        Nenhuma figurinha pessoal salva ainda. Crie uma acima!
                      </p>
                    ) : (
                      <div className="grid grid-cols-2 gap-2">
                        {personalStickersList.map((sticker) => (
                          <div
                            key={sticker.id}
                            className="flex flex-col justify-between rounded-xl border p-2"
                          >
                            <div
                              className="flex h-24 items-center justify-center overflow-hidden rounded-lg border"
                              style={CHECKERBOARD_STYLE}
                            >
                              <img
                                src={sticker.mediaUrl}
                                alt={sticker.name}
                                className="max-h-full max-w-full object-contain"
                                loading="lazy"
                              />
                            </div>
                            <div className="mt-1.5">
                              {editingStickerId === sticker.id ? (
                                <div className="flex gap-1">
                                  <Input
                                    value={editingStickerName}
                                    onChange={(e) => setEditingStickerName(e.target.value)}
                                    className="h-7 text-xs"
                                  />
                                  <Button
                                    type="button"
                                    size="sm"
                                    className="h-7 px-2"
                                    onClick={() =>
                                      updateStickerMutation.mutate({
                                        id: sticker.id,
                                        name: editingStickerName.trim() || sticker.name,
                                      })
                                    }
                                  >
                                    <Check className="h-3.5 w-3.5" />
                                  </Button>
                                </div>
                              ) : (
                                <div className="truncate font-medium" title={sticker.name}>
                                  {sticker.name}
                                </div>
                              )}
                              <div className="text-[10px] text-muted-foreground">
                                {sticker.width}×{sticker.height} • {sticker.sourcePlatform.toUpperCase()}
                              </div>
                            </div>
                            <div className="mt-2 grid grid-cols-2 gap-1">
                              <Button
                                type="button"
                                size="sm"
                                variant="secondary"
                                className="h-7 px-1.5 text-[11px]"
                                onClick={() =>
                                  handleAddStickerLayer({
                                    name: sticker.name,
                                    src: sticker.mediaUrl,
                                    stickerId: sticker.id,
                                  })
                                }
                              >
                                Inserir
                              </Button>
                              <Button
                                type="button"
                                size="sm"
                                variant="default"
                                className="h-7 px-1.5 text-[11px]"
                                disabled={busyAction !== null}
                                onClick={() => handleSendStickerDirect(sticker.id)}
                              >
                                Enviar
                              </Button>
                              <Button
                                type="button"
                                size="sm"
                                variant="outline"
                                className="h-7 px-1.5 text-[11px]"
                                onClick={() => handleEditPersonalSticker(sticker)}
                              >
                                Editar
                              </Button>
                              <div className="flex gap-1">
                                <Button
                                  type="button"
                                  size="sm"
                                  variant="ghost"
                                  className="h-7 flex-1 px-1"
                                  title="Renomear"
                                  onClick={() => {
                                    setEditingStickerId(sticker.id);
                                    setEditingStickerName(sticker.name);
                                  }}
                                >
                                  <Pencil className="h-3 w-3" />
                                </Button>
                                <Button
                                  type="button"
                                  size="sm"
                                  variant="ghost"
                                  className="h-7 flex-1 px-1 text-destructive"
                                  title="Excluir"
                                  onClick={() => deleteStickerMutation.mutate({ id: sticker.id })}
                                >
                                  <Trash2 className="h-3 w-3" />
                                </Button>
                              </div>
                            </div>
                          </div>
                        ))}
                      </div>
                    )}
                  </div>
                </div>
              )}

              {/* TAB: LAYERS / COMPOSITION */}
              {activeTab === "layers" && (
                <div className="space-y-3">
                  <div className="flex gap-2">
                    <Button
                      type="button"
                      size="sm"
                      variant="outline"
                      className="flex-1"
                      onClick={() => layerInputRef.current?.click()}
                    >
                      <ImagePlus className="mr-1 h-3.5 w-3.5" />
                      + Imagem
                    </Button>
                    <Button
                      type="button"
                      size="sm"
                      variant="outline"
                      className="flex-1"
                      onClick={handleAddTextLayer}
                    >
                      <Type className="mr-1 h-3.5 w-3.5" />
                      + Texto
                    </Button>
                    <Button
                      type="button"
                      size="sm"
                      variant="outline"
                      className="flex-1"
                      onClick={() => setActiveTab("stickers")}
                    >
                      <Sticker className="mr-1 h-3.5 w-3.5" />
                      + Figurinha
                    </Button>
                  </div>

                  {selectedLayer && (
                    <div className="space-y-2 rounded-xl border bg-muted/30 p-3">
                      <div className="flex items-center justify-between">
                        <span className="font-semibold">Camada ativa: {selectedLayer.name}</span>
                        <div className="flex gap-1">
                          <Button
                            type="button"
                            size="sm"
                            variant="outline"
                            className="h-6 px-1.5"
                            title="Duplicar"
                            onClick={() => {
                              const res = duplicateStudioLayer(doc.layers, selectedLayer.id);
                              if (res.duplicatedId) {
                                commitDoc((p) => ({ ...p, layers: res.layers }));
                                setSelectedLayerId(res.duplicatedId);
                              }
                            }}
                          >
                            <Copy className="h-3 w-3" />
                          </Button>
                          <Button
                            type="button"
                            size="sm"
                            variant="ghost"
                            className="h-6 px-1.5 text-destructive"
                            title="Excluir camada"
                            onClick={() => {
                              commitDoc((p) => ({
                                ...p,
                                layers: p.layers.filter((l) => l.id !== selectedLayer.id),
                              }));
                              setSelectedLayerId(null);
                            }}
                          >
                            <Trash2 className="h-3 w-3" />
                          </Button>
                        </div>
                      </div>
                      <div>
                        <div className="flex justify-between"><span>Escala</span><span>{Math.round(selectedLayer.scale * 100)}%</span></div>
                        <input
                          type="range"
                          min={20}
                          max={250}
                          value={Math.round(selectedLayer.scale * 100)}
                          onChange={(e) =>
                            updateSelectedLayer((l) => ({ ...l, scale: Number(e.target.value) / 100 }))
                          }
                          className="w-full accent-primary"
                        />
                      </div>
                      <div>
                        <div className="flex justify-between"><span>Rotação</span><span>{selectedLayer.rotation}°</span></div>
                        <input
                          type="range"
                          min={-180}
                          max={180}
                          value={selectedLayer.rotation}
                          onChange={(e) =>
                            updateSelectedLayer((l) => ({ ...l, rotation: Number(e.target.value) }))
                          }
                          className="w-full accent-primary"
                        />
                      </div>
                      <div>
                        <div className="flex justify-between"><span>Opacidade</span><span>{Math.round(selectedLayer.opacity * 100)}%</span></div>
                        <input
                          type="range"
                          min={10}
                          max={100}
                          value={Math.round(selectedLayer.opacity * 100)}
                          onChange={(e) =>
                            updateSelectedLayer((l) => ({ ...l, opacity: Number(e.target.value) / 100 }))
                          }
                          className="w-full accent-primary"
                        />
                      </div>
                    </div>
                  )}

                  <div className="space-y-1.5">
                    {doc.layers.length === 0 ? (
                      <p className="rounded-xl border border-dashed p-4 text-center text-muted-foreground">
                        Nenhuma camada extra adicionada. Use os botões acima para compor múltiplos elementos.
                      </p>
                    ) : (
                      [...doc.layers].reverse().map((layer) => (
                        <div
                          key={layer.id}
                          onClick={() => setSelectedLayerId(layer.id)}
                          className={`flex cursor-pointer items-center justify-between gap-2 rounded-lg border px-2.5 py-2 ${
                            selectedLayerId === layer.id ? "border-primary bg-primary/10" : "hover:bg-muted/40"
                          }`}
                        >
                          <div className="min-w-0 flex-1">
                            <div className="truncate font-medium">{layer.name}</div>
                            <div className="text-[10px] uppercase text-muted-foreground">{layer.type}</div>
                          </div>
                          <div className="flex items-center gap-0.5" onClick={(e) => e.stopPropagation()}>
                            <Button
                              type="button"
                              size="sm"
                              variant="ghost"
                              className="h-7 w-7 p-0"
                              title="Subir camada"
                              onClick={() =>
                                commitDoc((p) => ({
                                  ...p,
                                  layers: reorderStudioLayer(p.layers, layer.id, "up"),
                                }))
                              }
                            >
                              <MoveUp className="h-3.5 w-3.5" />
                            </Button>
                            <Button
                              type="button"
                              size="sm"
                              variant="ghost"
                              className="h-7 w-7 p-0"
                              title="Descer camada"
                              onClick={() =>
                                commitDoc((p) => ({
                                  ...p,
                                  layers: reorderStudioLayer(p.layers, layer.id, "down"),
                                }))
                              }
                            >
                              <MoveDown className="h-3.5 w-3.5" />
                            </Button>
                            <Button
                              type="button"
                              size="sm"
                              variant="ghost"
                              className="h-7 w-7 p-0"
                              title={layer.visible ? "Ocultar" : "Mostrar"}
                              onClick={() =>
                                commitDoc((p) => ({
                                  ...p,
                                  layers: p.layers.map((l) =>
                                    l.id === layer.id ? { ...l, visible: !l.visible } : l
                                  ),
                                }))
                              }
                            >
                              {layer.visible ? <Eye className="h-3.5 w-3.5" /> : <EyeOff className="h-3.5 w-3.5" />}
                            </Button>
                            <Button
                              type="button"
                              size="sm"
                              variant="ghost"
                              className="h-7 w-7 p-0"
                              title={layer.locked ? "Desbloquear" : "Bloquear"}
                              onClick={() =>
                                commitDoc((p) => ({
                                  ...p,
                                  layers: p.layers.map((l) =>
                                    l.id === layer.id ? { ...l, locked: !l.locked } : l
                                  ),
                                }))
                              }
                            >
                              {layer.locked ? <Lock className="h-3.5 w-3.5" /> : <Unlock className="h-3.5 w-3.5" />}
                            </Button>
                          </div>
                        </div>
                      ))
                    )}
                  </div>
                </div>
              )}

              {/* TAB: EXPORT & SEND */}
              {activeTab === "export" && (
                <div className="space-y-3">
                  <div className="space-y-2 rounded-xl border p-3">
                    <Label className="text-xs font-semibold">Formato de exportação</Label>
                    <div className="grid grid-cols-3 gap-1.5">
                      {STUDIO_EXPORT_FORMATS.map((mime) => (
                        <Button
                          key={mime}
                          type="button"
                          size="sm"
                          variant={doc.exportFormat === mime ? "default" : "outline"}
                          onClick={() => commitDoc((p) => ({ ...p, exportFormat: mime }))}
                        >
                          {mime === "image/png" ? "PNG (Alpha)" : mime === "image/webp" ? "WebP" : "JPEG"}
                        </Button>
                      ))}
                    </div>
                    {doc.exportFormat !== "image/png" && (
                      <div className="pt-1">
                        <div className="flex justify-between">
                          <span>Qualidade</span>
                          <span>{doc.exportQuality}%</span>
                        </div>
                        <input
                          type="range"
                          min={60}
                          max={100}
                          value={doc.exportQuality}
                          onChange={(e) => commitDoc((p) => ({ ...p, exportQuality: Number(e.target.value) }))}
                          className="w-full accent-primary"
                        />
                      </div>
                    )}
                    <p className="text-[11px] text-muted-foreground">
                      Saída: {outputDimensions.width} × {outputDimensions.height}px •{" "}
                      {doc.exportFormat === "image/jpeg" ? "Fundo opaco" : "Suporta transparência"}
                    </p>
                  </div>

                  {initialSource?.attachmentIndex != null && (
                    <div className="space-y-2 rounded-xl border p-3">
                      <Label className="text-xs font-semibold">Preservação da imagem original</Label>
                      <div className="flex flex-col gap-1.5">
                        <label className="flex cursor-pointer items-center gap-2">
                          <input
                            type="radio"
                            checked={replaceExistingAttachment}
                            onChange={() => setReplaceExistingAttachment(true)}
                          />
                          <span>Substituir no compositor (original preservado para restauração)</span>
                        </label>
                        <label className="flex cursor-pointer items-center gap-2">
                          <input
                            type="radio"
                            checked={!replaceExistingAttachment}
                            onChange={() => setReplaceExistingAttachment(false)}
                          />
                          <span>Manter original anexada e adicionar versão editada</span>
                        </label>
                      </div>
                    </div>
                  )}

                  <div className="space-y-2">
                    <Button
                      type="button"
                      className="w-full"
                      disabled={busyAction !== null}
                      onClick={handleAttachToComposer}
                    >
                      <Send className="mr-1.5 h-4 w-4" />
                      {busyAction === "attach" ? "Enviando anexo..." : "Anexar ao compositor"}
                    </Button>
                    <Button
                      type="button"
                      variant="secondary"
                      className="w-full"
                      disabled={busyAction !== null}
                      onClick={handleSaveAsPersonalSticker}
                    >
                      <Save className="mr-1.5 h-4 w-4" />
                      Salvar como figurinha pessoal
                    </Button>
                    <Button
                      type="button"
                      variant="outline"
                      className="w-full"
                      disabled={busyAction !== null}
                      onClick={handleDownloadExport}
                    >
                      <Download className="mr-1.5 h-4 w-4" />
                      Baixar arquivo no aparelho
                    </Button>
                  </div>
                </div>
              )}
            </div>
          </div>
        </div>

        {/* Fullscreen Preview + Before/After Comparison Overlay */}
        {previewModalOpen && previewMeta && (
          <div className="fixed inset-0 z-50 flex flex-col bg-black/95 p-4 text-white">
            <div className="flex items-center justify-between gap-2 pb-3">
              <div>
                <div className="text-sm font-bold">Pré-visualização final</div>
                <div className="text-xs text-zinc-400">
                  {previewMeta.width}×{previewMeta.height}px •{" "}
                  {previewMeta.mimeType.replace("image/", "").toUpperCase()} •{" "}
                  {formatBytes(previewMeta.fileSize)} •{" "}
                  {previewMeta.hasTransparency ? "Transparente" : "Opaca"}
                </div>
              </div>
              <div className="flex items-center gap-2">
                {doc.originalImageSrc && (
                  <Button
                    type="button"
                    size="sm"
                    variant={previewCompareBefore ? "default" : "outline"}
                    onClick={() => setPreviewCompareBefore((v) => !v)}
                  >
                    {previewCompareBefore ? "Vendo Original" : "Comparar Antes/Depois"}
                  </Button>
                )}
                <Button
                  type="button"
                  size="sm"
                  variant="ghost"
                  onClick={() => setPreviewModalOpen(false)}
                >
                  <X className="h-5 w-5" />
                </Button>
              </div>
            </div>
            <div className="flex min-h-0 flex-1 items-center justify-center">
              <div
                className="flex max-h-full max-w-full items-center justify-center overflow-hidden rounded-xl border border-white/20"
                style={CHECKERBOARD_STYLE}
              >
                <img
                  src={previewCompareBefore && doc.originalImageSrc ? doc.originalImageSrc : previewMeta.dataUrl}
                  alt="Pré-visualização"
                  className="max-h-[75dvh] max-w-[90vw] object-contain"
                />
              </div>
            </div>
          </div>
        )}
      </DialogContent>
    </Dialog>
  );
}
