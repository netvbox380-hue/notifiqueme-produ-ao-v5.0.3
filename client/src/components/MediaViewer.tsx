import React, { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Expand, Loader2, Play, RotateCcw, X, ZoomIn, ZoomOut } from "lucide-react";
import { trpc } from "@/lib/trpc";
import { clampLightboxOffset, formatMediaDuration } from "@/lib/videoThumbnail";

export { clampLightboxOffset };

function isUploadKey(value?: string) {
  return Boolean(value && value.startsWith("uploads/"));
}

function isVideo(url?: string) {
  if (!url) return false;
  const u = url.toLowerCase();
  return (
    u.includes(".mp4") ||
    u.includes(".webm") ||
    u.includes(".ogg") ||
    u.includes(".mov") ||
    u.includes(".m4v")
  );
}

function buildMediaProxyUrl(fileKey: string) {
  return `/api/media?fileKey=${encodeURIComponent(fileKey)}`;
}

function appendVideoFirstFrameHint(url: string) {
  if (!url || url.startsWith("blob:") || url.includes("#t=")) return url;
  return `${url}#t=0.1`;
}

/**
 * Fullscreen WhatsApp-style zoomable image viewer for PWA:
 * - 2-finger pinch-to-zoom (1x to 5x)
 * - Mouse wheel zoom + toolbar +/-/reset controls
 * - Pan / drag when zoomed in
 * - Double-tap / double-click to toggle 1x <-> 2.5x
 * - Vertical swipe-down to dismiss when at 1x
 * - Escape key & close button
 */
export function ZoomableImageLightbox({
  src,
  title,
  onClose,
}: {
  src: string;
  title?: string;
  onClose: () => void;
}) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const [scale, setScale] = useState(1);
  const [offset, setOffset] = useState({ x: 0, y: 0 });
  const [dismissY, setDismissY] = useState(0);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState(false);

  const scaleRef = useRef(1);
  const offsetRef = useRef({ x: 0, y: 0 });
  scaleRef.current = scale;
  offsetRef.current = offset;

  const pinchStartDistRef = useRef<number | null>(null);
  const pinchStartScaleRef = useRef(1);
  const dragStartRef = useRef<{ x: number; y: number; ox: number; oy: number } | null>(null);
  const swipeStartYRef = useRef<number | null>(null);
  const lastTapRef = useRef<{ time: number; x: number; y: number } | null>(null);

  const applyTransform = useCallback((nextScale: number, nextX: number, nextY: number) => {
    const clampedScale = Math.min(5, Math.max(1, nextScale));
    if (clampedScale <= 1.01) {
      setScale(1);
      setOffset({ x: 0, y: 0 });
      return;
    }
    const rect = containerRef.current?.getBoundingClientRect();
    const clamped = clampLightboxOffset(
      nextX,
      nextY,
      clampedScale,
      rect?.width ?? window.innerWidth,
      rect?.height ?? window.innerHeight
    );
    setScale(clampedScale);
    setOffset(clamped);
  }, []);

  const toggleDoubleTapZoom = useCallback(
    (clientX: number, clientY: number) => {
      if (scaleRef.current > 1.05) {
        applyTransform(1, 0, 0);
        return;
      }
      const rect = containerRef.current?.getBoundingClientRect();
      const cx = rect ? rect.left + rect.width / 2 : window.innerWidth / 2;
      const cy = rect ? rect.top + rect.height / 2 : window.innerHeight / 2;
      const targetScale = 2.5;
      const dx = (cx - clientX) * (targetScale - 1);
      const dy = (cy - clientY) * (targetScale - 1);
      applyTransform(targetScale, dx, dy);
    },
    [applyTransform]
  );

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
      if (e.key === "+" || e.key === "=") applyTransform(scaleRef.current + 0.5, offsetRef.current.x, offsetRef.current.y);
      if (e.key === "-") applyTransform(scaleRef.current - 0.5, offsetRef.current.x, offsetRef.current.y);
      if (e.key === "0") applyTransform(1, 0, 0);
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [applyTransform, onClose]);

  const handleTouchStart = (e: React.TouchEvent) => {
    if (e.touches.length === 2) {
      const dx = e.touches[0].clientX - e.touches[1].clientX;
      const dy = e.touches[0].clientY - e.touches[1].clientY;
      pinchStartDistRef.current = Math.hypot(dx, dy);
      pinchStartScaleRef.current = scaleRef.current;
      swipeStartYRef.current = null;
      dragStartRef.current = null;
    } else if (e.touches.length === 1) {
      const t = e.touches[0];
      const now = Date.now();
      const prev = lastTapRef.current;
      if (prev && now - prev.time < 300 && Math.hypot(t.clientX - prev.x, t.clientY - prev.y) < 40) {
        lastTapRef.current = null;
        toggleDoubleTapZoom(t.clientX, t.clientY);
        return;
      }
      lastTapRef.current = { time: now, x: t.clientX, y: t.clientY };

      if (scaleRef.current > 1.02) {
        dragStartRef.current = {
          x: t.clientX,
          y: t.clientY,
          ox: offsetRef.current.x,
          oy: offsetRef.current.y,
        };
      } else {
        swipeStartYRef.current = t.clientY;
      }
    }
  };

  const handleTouchMove = (e: React.TouchEvent) => {
    if (e.touches.length === 2 && pinchStartDistRef.current) {
      const dx = e.touches[0].clientX - e.touches[1].clientX;
      const dy = e.touches[0].clientY - e.touches[1].clientY;
      const dist = Math.hypot(dx, dy);
      if (pinchStartDistRef.current > 0) {
        const nextScale = pinchStartScaleRef.current * (dist / pinchStartDistRef.current);
        applyTransform(nextScale, offsetRef.current.x, offsetRef.current.y);
      }
    } else if (e.touches.length === 1) {
      const t = e.touches[0];
      if (dragStartRef.current && scaleRef.current > 1.02) {
        const dx = t.clientX - dragStartRef.current.x;
        const dy = t.clientY - dragStartRef.current.y;
        applyTransform(scaleRef.current, dragStartRef.current.ox + dx, dragStartRef.current.oy + dy);
      } else if (swipeStartYRef.current !== null && scaleRef.current <= 1.02) {
        const dy = Math.max(0, t.clientY - swipeStartYRef.current);
        setDismissY(dy);
      }
    }
  };

  const handleTouchEnd = () => {
    pinchStartDistRef.current = null;
    dragStartRef.current = null;
    if (swipeStartYRef.current !== null) {
      swipeStartYRef.current = null;
      if (dismissY > 120) {
        setDismissY(0);
        onClose();
      } else {
        setDismissY(0);
      }
    }
  };

  const handleMouseDown = (e: React.MouseEvent) => {
    if (scaleRef.current <= 1.02) return;
    e.preventDefault();
    dragStartRef.current = {
      x: e.clientX,
      y: e.clientY,
      ox: offsetRef.current.x,
      oy: offsetRef.current.y,
    };
  };

  const handleMouseMove = (e: React.MouseEvent) => {
    if (!dragStartRef.current) return;
    const dx = e.clientX - dragStartRef.current.x;
    const dy = e.clientY - dragStartRef.current.y;
    applyTransform(scaleRef.current, dragStartRef.current.ox + dx, dragStartRef.current.oy + dy);
  };

  const handleMouseUp = () => {
    dragStartRef.current = null;
  };

  const handleWheel = (e: React.WheelEvent) => {
    e.preventDefault();
    const delta = e.deltaY < 0 ? 0.35 : -0.35;
    applyTransform(scaleRef.current + delta, offsetRef.current.x, offsetRef.current.y);
  };

  const backdropOpacity = Math.max(0.45, 0.95 - dismissY / 350);

  return (
    <div
      className="fixed inset-0 z-[9999] flex flex-col select-none text-white"
      style={{ backgroundColor: `rgba(0, 0, 0, ${backdropOpacity})`, touchAction: "none" }}
      onClick={() => {
        if (scale <= 1.02) onClose();
      }}
      role="dialog"
      aria-modal="true"
      aria-label={title || "Visualização de imagem"}
    >
      {/* Top toolbar */}
      <div
        className="z-10 flex items-center justify-between gap-2 bg-black/65 px-4 py-3 backdrop-blur-sm"
        onClick={(e) => e.stopPropagation()}
      >
        <div className="min-w-0 flex-1 truncate text-sm font-medium">
          {title || "Imagem"}
        </div>
        <div className="flex items-center gap-1">
          <button
            type="button"
            className="rounded-full p-2 text-white/90 hover:bg-white/15"
            onClick={() => applyTransform(scale - 0.5, offset.x, offset.y)}
            aria-label="Reduzir zoom"
            title="Reduzir zoom"
          >
            <ZoomOut className="h-4 w-4" />
          </button>
          <button
            type="button"
            className="rounded-full px-2 py-1 text-xs font-mono text-white/90 hover:bg-white/15"
            onClick={() => applyTransform(1, 0, 0)}
            aria-label="Redefinir zoom"
            title="Redefinir zoom"
          >
            {scale.toFixed(1)}x
          </button>
          <button
            type="button"
            className="rounded-full p-2 text-white/90 hover:bg-white/15"
            onClick={() => applyTransform(scale + 0.5, offset.x, offset.y)}
            aria-label="Ampliar zoom"
            title="Ampliar zoom"
          >
            <ZoomIn className="h-4 w-4" />
          </button>
          {scale > 1.05 ? (
            <button
              type="button"
              className="rounded-full p-2 text-white/90 hover:bg-white/15"
              onClick={() => applyTransform(1, 0, 0)}
              aria-label="Tamanho original"
              title="Tamanho original"
            >
              <RotateCcw className="h-4 w-4" />
            </button>
          ) : null}
          <button
            type="button"
            className="ml-1 rounded-full bg-white/10 p-2 text-white hover:bg-white/20"
            onClick={onClose}
            aria-label="Fechar"
            title="Fechar"
          >
            <X className="h-5 w-5" />
          </button>
        </div>
      </div>

      {/* Zoom viewport */}
      <div
        ref={containerRef}
        className="relative flex flex-1 items-center justify-center overflow-hidden p-3 sm:p-6"
        onClick={(e) => e.stopPropagation()}
        onDoubleClick={(e) => toggleDoubleTapZoom(e.clientX, e.clientY)}
        onWheel={handleWheel}
        onTouchStart={handleTouchStart}
        onTouchMove={handleTouchMove}
        onTouchEnd={handleTouchEnd}
        onMouseDown={handleMouseDown}
        onMouseMove={handleMouseMove}
        onMouseUp={handleMouseUp}
        onMouseLeave={handleMouseUp}
      >
        {loading && !loadError ? (
          <div className="pointer-events-none absolute inset-0 flex items-center justify-center">
            <Loader2 className="h-8 w-8 animate-spin text-white/80" />
          </div>
        ) : null}
        {loadError ? (
          <div className="text-center text-sm text-red-400">
            Não foi possível carregar esta imagem.
          </div>
        ) : (
          <img
            src={src}
            alt={title || "Anexo"}
            draggable={false}
            onLoad={() => {
              setLoading(false);
              setLoadError(false);
            }}
            onError={() => {
              setLoading(false);
              setLoadError(true);
            }}
            className="max-h-full max-w-full object-contain transition-transform duration-75"
            style={{
              transform: `translate3d(${offset.x}px, ${offset.y + dismissY}px, 0) scale(${scale})`,
              cursor: scale > 1.02 ? "grab" : "zoom-in",
            }}
          />
        )}
      </div>

      {scale <= 1.05 && !loadError ? (
        <div className="pointer-events-none pb-4 text-center text-xs text-white/65">
          Use pinça, scroll ou toque duplo para ampliar • Arraste para baixo ou pressione ESC para fechar
        </div>
      ) : null}
    </div>
  );
}

export default function MediaViewer({
  url,
  title,
  className,
  posterUrl,
  durationSeconds,
}: {
  url?: string;
  title?: string;
  className?: string;
  posterUrl?: string;
  durationSeconds?: number;
}) {
  const [open, setOpen] = useState(false);
  const [inlineControls, setInlineControls] = useState(false);
  const [isInlinePlaying, setIsInlinePlaying] = useState(false);
  const [isInlineMuted] = useState(true);
  const [videoDuration, setVideoDuration] = useState<number | undefined>(durationSeconds);
  const [videoLoading, setVideoLoading] = useState(false);
  const [videoError, setVideoError] = useState<string | null>(null);
  const [videoRetryKey, setVideoRetryKey] = useState(0);

  const inlineVideoRef = useRef<HTMLVideoElement | null>(null);
  const modalVideoRef = useRef<HTMLVideoElement | null>(null);

  const fileKey = isUploadKey(url) ? (url as string) : undefined;
  const isUploadMedia = Boolean(fileKey);
  const isUploadVideo = Boolean(fileKey && isVideo(fileKey));

  const signedUrlQuery = trpc.upload.getFileUrl.useQuery(
    { fileKey: fileKey ?? "uploads/__invalid__" },
    {
      enabled: Boolean(fileKey) && !isUploadVideo,
      staleTime: 1000 * 60 * 5,
      refetchOnWindowFocus: false,
    }
  );

  const resolvedUrl = useMemo(() => {
    if (isUploadVideo && fileKey) {
      return buildMediaProxyUrl(fileKey);
    }

    if (isUploadMedia && fileKey) {
      return signedUrlQuery.data?.url;
    }

    return url;
  }, [fileKey, isUploadMedia, isUploadVideo, signedUrlQuery.data?.url, url]);

  const video = isUploadVideo || isVideo(resolvedUrl);
  const inlineVideoSrc = useMemo(
    () => (resolvedUrl ? appendVideoFirstFrameHint(resolvedUrl) : undefined),
    [resolvedUrl]
  );

  useEffect(() => {
    if (durationSeconds && durationSeconds > 0) {
      setVideoDuration(durationSeconds);
    }
  }, [durationSeconds]);

  const playInlineVideo = () => {
    const el = inlineVideoRef.current;
    if (!el) return;

    setInlineControls(true);
    setVideoError(null);
    el.muted = isInlineMuted;

    const playPromise = el.play();
    if (playPromise && typeof playPromise.catch === "function") {
      playPromise.catch(() => {
        setInlineControls(true);
      });
    }
  };

  const pauseInlineVideo = () => {
    const el = inlineVideoRef.current;
    if (!el) return;
    el.pause();
  };

  const toggleInlineVideo = () => {
    const el = inlineVideoRef.current;
    if (!el) return;

    if (el.paused || el.ended) {
      playInlineVideo();
    } else {
      pauseInlineVideo();
    }
  };

  useEffect(() => {
    if (!open || !video) return;
    const el = modalVideoRef.current;
    if (!el) return;

    el.currentTime = 0;
    el.muted = false;

    const p = el.play();
    if (p && typeof p.catch === "function") {
      p.catch(() => {
        // autoplay com som pode ser bloqueado pelo navegador
      });
    }
  }, [open, video]);

  useEffect(() => {
    if (!open || !video) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") setOpen(false);
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [open, video]);

  useEffect(() => {
    if (open) return;
    const el = modalVideoRef.current;
    if (el) {
      try {
        el.pause();
      } catch {}
    }
  }, [open]);

  if (isUploadMedia && !resolvedUrl) {
    if (signedUrlQuery.isError) {
      return (
        <div className="mt-3 text-sm text-muted-foreground">
          Não foi possível carregar o anexo.
        </div>
      );
    }

    return <div className="h-28 w-28 animate-pulse rounded-md bg-white/5" />;
  }

  if (!resolvedUrl) return null;

  const formattedDuration = formatMediaDuration(videoDuration);

  return (
    <>
      <div
        className={[
          "mt-3 w-full rounded-xl overflow-hidden bg-black/20 relative",
          className ?? "",
        ].join(" ")}
      >
        {video ? (
          videoError ? (
            <div className="flex flex-col items-center justify-center gap-2 bg-black/80 p-4 text-center text-xs text-red-300">
              <span>{videoError}</span>
              <button
                type="button"
                className="rounded-md border border-white/30 px-3 py-1 text-white hover:bg-white/10"
                onClick={(e) => {
                  e.stopPropagation();
                  setVideoError(null);
                  setVideoRetryKey((k) => k + 1);
                }}
              >
                Tentar novamente
              </button>
            </div>
          ) : (
            <div className="relative w-full flex items-center justify-center bg-black">
              <video
                key={videoRetryKey}
                ref={inlineVideoRef}
                src={inlineVideoSrc}
                poster={posterUrl}
                className="w-full max-h-[420px] object-contain bg-black"
                preload="metadata"
                playsInline
                muted={isInlineMuted}
                controls={inlineControls}
                onClick={(e) => {
                  e.stopPropagation();
                  toggleInlineVideo();
                }}
                onLoadStart={() => setVideoLoading(true)}
                onLoadedMetadata={(e) => {
                  const d = e.currentTarget.duration;
                  if (Number.isFinite(d) && d > 0) setVideoDuration(d);
                  setVideoLoading(false);
                }}
                onLoadedData={() => setVideoLoading(false)}
                onWaiting={() => setVideoLoading(true)}
                onPlaying={() => {
                  setVideoLoading(false);
                  setIsInlinePlaying(true);
                }}
                onPlay={() => setIsInlinePlaying(true)}
                onPause={() => setIsInlinePlaying(false)}
                onEnded={() => setIsInlinePlaying(false)}
                onError={() => {
                  setVideoLoading(false);
                  setIsInlinePlaying(false);
                  setVideoError("Não foi possível carregar ou reproduzir este vídeo.");
                }}
              />

              {videoLoading && !isInlinePlaying ? (
                <div className="pointer-events-none absolute inset-0 flex items-center justify-center bg-black/30">
                  <Loader2 className="h-7 w-7 animate-spin text-white" />
                </div>
              ) : null}

              {!inlineControls && !isInlinePlaying && (
                <button
                  type="button"
                  className="absolute inset-0 flex items-center justify-center"
                  onClick={(e) => {
                    e.stopPropagation();
                    playInlineVideo();
                  }}
                  aria-label="Reproduzir vídeo"
                >
                  <div className="rounded-full bg-black/60 p-3 ring-1 ring-white/40 transition hover:scale-105">
                    <Play className="w-8 h-8 text-white" />
                  </div>
                </button>
              )}

              {formattedDuration && !inlineControls ? (
                <span className="pointer-events-none absolute bottom-2 right-2 rounded bg-black/75 px-1.5 py-0.5 font-mono text-[11px] font-medium text-white">
                  {formattedDuration}
                </span>
              ) : null}

              <button
                type="button"
                className="absolute top-2 right-2 rounded-full bg-black/60 p-2 text-white hover:bg-black/75"
                onClick={(e) => {
                  e.stopPropagation();
                  pauseInlineVideo();
                  setOpen(true);
                }}
                aria-label="Expandir vídeo"
              >
                <Expand className="w-4 h-4" />
              </button>
            </div>
          )
        ) : (
          <button
            type="button"
            className="group relative block w-full cursor-zoom-in"
            onClick={(e) => {
              e.stopPropagation();
              setOpen(true);
            }}
            aria-label={title ? `Abrir imagem: ${title}` : "Abrir imagem"}
          >
            <img
              src={resolvedUrl}
              alt={title || "Anexo"}
              className="w-full max-h-[420px] object-contain"
              loading="lazy"
            />
            <span className="pointer-events-none absolute bottom-2 right-2 inline-flex items-center gap-1 rounded-full bg-black/65 px-2.5 py-1 text-[11px] text-white opacity-90">
              <ZoomIn className="h-3.5 w-3.5" />
              Ampliar
            </span>
          </button>
        )}
      </div>

      {open && !video ? (
        <ZoomableImageLightbox
          src={resolvedUrl}
          title={title || "Anexo"}
          onClose={() => setOpen(false)}
        />
      ) : null}

      {open && video ? (
        <div
          className="fixed inset-0 z-[9999] bg-black/95 flex flex-col items-center justify-center"
          onClick={() => setOpen(false)}
          role="dialog"
          aria-modal="true"
          aria-label={title || "Vídeo"}
        >
          <div
            className="flex w-full items-center justify-between bg-black/70 px-4 py-3 text-white"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="truncate text-sm font-medium">{title || "Vídeo"}</div>
            <button
              type="button"
              className="rounded-full bg-white/10 p-2 text-white hover:bg-white/20"
              onClick={() => setOpen(false)}
              aria-label="Fechar"
            >
              <X className="w-5 h-5" />
            </button>
          </div>

          <div
            className="flex-1 w-full flex items-center justify-center p-3 sm:p-6 overflow-hidden"
            onClick={(e) => e.stopPropagation()}
          >
            <video
              ref={modalVideoRef}
              src={resolvedUrl}
              poster={posterUrl}
              className="max-w-full max-h-full object-contain bg-black rounded-lg"
              controls
              playsInline
            />
          </div>
        </div>
      ) : null}
    </>
  );
}
