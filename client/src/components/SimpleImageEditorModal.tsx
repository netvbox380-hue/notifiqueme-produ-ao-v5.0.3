import { useEffect, useMemo, useState } from "react";
import { Crop, RotateCw, X } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { Textarea } from "@/components/ui/textarea";

export type SimpleImageEditOptions = {
  replaceIndex?: number;
  isEdited?: boolean;
  originalUrl?: string;
};

async function renderImage(file: File, rotation: number, cropSquare: boolean, text: string): Promise<File> {
  if (!rotation && !cropSquare && !text.trim()) return file;
  const image = await createImageBitmap(file);
  const rotated = rotation % 180 !== 0;
  const sourceWidth = rotated ? image.height : image.width;
  const sourceHeight = rotated ? image.width : image.height;
  const side = cropSquare ? Math.min(sourceWidth, sourceHeight) : 0;
  const cropX = cropSquare ? (sourceWidth - side) / 2 : 0;
  const cropY = cropSquare ? (sourceHeight - side) / 2 : 0;
  const width = cropSquare ? side : sourceWidth;
  const height = cropSquare ? side : sourceHeight;
  const rotatedCanvas = document.createElement("canvas");
  rotatedCanvas.width = sourceWidth;
  rotatedCanvas.height = sourceHeight;
  const rotatedContext = rotatedCanvas.getContext("2d");
  if (!rotatedContext) throw new Error("Não foi possível preparar a imagem.");
  if (rotation === 90) { rotatedContext.translate(image.height, 0); rotatedContext.rotate(Math.PI / 2); }
  else if (rotation === 180) { rotatedContext.translate(image.width, image.height); rotatedContext.rotate(Math.PI); }
  else if (rotation === 270) { rotatedContext.translate(0, image.width); rotatedContext.rotate(-Math.PI / 2); }
  rotatedContext.drawImage(image, 0, 0);
  const canvas = document.createElement("canvas");
  canvas.width = width;
  canvas.height = height;
  const ctx = canvas.getContext("2d");
  if (!ctx) throw new Error("Não foi possível preparar a imagem.");
  ctx.drawImage(rotatedCanvas, cropX, cropY, width, height, 0, 0, width, height);
  if (text.trim()) {
    const size = Math.max(18, Math.round(width * 0.055));
    ctx.font = `700 ${size}px system-ui, sans-serif`;
    ctx.textAlign = "center";
    ctx.textBaseline = "bottom";
    ctx.lineWidth = Math.max(3, size * 0.12);
    ctx.strokeStyle = "rgba(0,0,0,.72)";
    ctx.fillStyle = "white";
    const lines = text.trim().split("\n").slice(0, 4);
    const lineHeight = size * 1.2;
    lines.forEach((line, i) => {
      const y = height - size * 0.5 - (lines.length - 1 - i) * lineHeight;
      ctx.strokeText(line.slice(0, 80), width / 2, y, width * 0.9);
      ctx.fillText(line.slice(0, 80), width / 2, y, width * 0.9);
    });
  }
  image.close();
  const mime = file.type === "image/png" || file.type === "image/webp" ? file.type : "image/jpeg";
  const blob = await new Promise<Blob>((resolve, reject) =>
    canvas.toBlob((result) => result ? resolve(result) : reject(new Error("Não foi possível exportar a imagem.")), mime, 0.94)
  );
  const name = file.name.replace(/\.[^.]+$/, "") + (mime === "image/png" ? ".png" : mime === "image/webp" ? ".webp" : ".jpg");
  return new File([blob], name, { type: mime, lastModified: Date.now() });
}

export function SimpleImageEditorModal({
  file,
  onOpenChange,
  onConfirm,
}: {
  file: File | null;
  onOpenChange: (open: boolean) => void;
  onConfirm: (file: File, options: SimpleImageEditOptions) => Promise<void> | void;
}) {
  const [rotation, setRotation] = useState(0);
  const [cropSquare, setCropSquare] = useState(false);
  const [text, setText] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [previewUrl, setPreviewUrl] = useState("");
  useEffect(() => {
    if (!file) { setPreviewUrl(""); return; }
    const url = URL.createObjectURL(file);
    setPreviewUrl(url);
    return () => URL.revokeObjectURL(url);
  }, [file]);
  useEffect(() => {
    setRotation(0); setCropSquare(false); setText(""); setBusy(false); setError("");
  }, [file]);
  const imageStyle = useMemo(() => ({ transform: `rotate(${rotation}deg)`, transition: "transform 160ms ease" }), [rotation]);

  const confirm = async () => {
    if (!file || busy) return;
    setBusy(true); setError("");
    try {
      const output = await renderImage(file, rotation, cropSquare, text);
      await onConfirm(output, { isEdited: output !== file });
      onOpenChange(false);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Não foi possível usar esta imagem.");
    } finally { setBusy(false); }
  };

  const confirmOriginal = async () => {
    if (!file || busy) return;
    setBusy(true); setError("");
    try {
      await onConfirm(file, { isEdited: false });
      onOpenChange(false);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Não foi possível anexar a imagem original.");
    } finally { setBusy(false); }
  };

  return (
    <Dialog open={Boolean(file)} onOpenChange={onOpenChange}>
      <DialogContent className="flex h-[min(94dvh,900px)] w-[min(96vw,760px)] max-w-none flex-col gap-3 p-3 sm:p-5">
        <DialogHeader className="shrink-0 text-left">
          <div className="flex items-start justify-between gap-2">
            <div><DialogTitle>Pré-visualizar imagem</DialogTitle><DialogDescription>Edite se quiser ou use a imagem original.</DialogDescription></div>
            <Button variant="ghost" size="icon" aria-label="Fechar pré-visualização" onClick={() => onOpenChange(false)}><X className="h-4 w-4" /></Button>
          </div>
        </DialogHeader>
        <div className="relative flex min-h-0 flex-1 items-center justify-center overflow-hidden rounded-xl bg-black/95 p-2" data-testid="simple-image-preview">
          {previewUrl ? <img src={previewUrl} alt={file?.name || "Imagem selecionada"} className="max-h-full max-w-full object-contain" style={imageStyle} /> : null}
          {text.trim() ? <div className="pointer-events-none absolute bottom-8 left-4 right-4 whitespace-pre-wrap text-center text-2xl font-bold text-white [text-shadow:0_2px_5px_black,0_0_3px_black]">{text}</div> : null}
          {cropSquare ? <div className="pointer-events-none absolute aspect-square h-auto max-h-[85%] w-auto max-w-[85%] border-2 border-dashed border-white/90" /> : null}
        </div>
        <div className="flex shrink-0 flex-wrap gap-2">
          <Button variant="outline" onClick={() => setRotation((value) => (value + 90) % 360)}><RotateCw className="mr-2 h-4 w-4" />Girar</Button>
          <Button variant={cropSquare ? "secondary" : "outline"} onClick={() => setCropSquare((value) => !value)}><Crop className="mr-2 h-4 w-4" />{cropSquare ? "Remover recorte" : "Recorte quadrado"}</Button>
        </div>
        <Textarea value={text} onChange={(event) => setText(event.target.value.slice(0, 180))} placeholder="Adicionar texto à imagem (opcional)" rows={2} className="max-h-24 shrink-0" />
        {error ? <p role="alert" className="text-sm text-destructive">{error}</p> : null}
        <DialogFooter className="shrink-0 gap-2 sm:justify-between">
          <Button variant="outline" disabled={!file || busy} onClick={() => void confirmOriginal()}>Usar original</Button>
          <Button disabled={!file || busy} onClick={() => void confirm()}>{busy ? "Preparando…" : "Confirmar imagem"}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
