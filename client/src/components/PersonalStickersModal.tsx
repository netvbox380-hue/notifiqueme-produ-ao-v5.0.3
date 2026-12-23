import React, { useMemo, useRef, useState } from "react";
import { Pencil, Plus, Search, Sparkles, Trash2, X } from "lucide-react";
import { toast } from "sonner";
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
import { trpc } from "@/lib/trpc";

export interface PreparedStickerAttachment {
  fileId: number;
  fileKey: string;
  filename: string;
  mimeType: string;
  fileSize: number;
  url: string;
}

const CHECKERBOARD_STYLE: React.CSSProperties = {
  backgroundImage:
    "linear-gradient(45deg, rgba(148,163,184,0.22) 25%, transparent 25%), linear-gradient(-45deg, rgba(148,163,184,0.22) 25%, transparent 25%), linear-gradient(45deg, transparent 75%, rgba(148,163,184,0.22) 75%), linear-gradient(-45deg, transparent 75%, rgba(148,163,184,0.22) 75%)",
  backgroundSize: "12px 12px",
  backgroundPosition: "0 0, 0 6px, 6px -6px, -6px 0px",
};

export function PersonalStickersModal({
  open,
  onOpenChange,
  tenantId,
  isOwner = false,
  onAttachSticker,
  onCreateFromPhoto,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  tenantId?: number;
  isOwner?: boolean;
  onAttachSticker: (attachment: PreparedStickerAttachment) => void;
  onCreateFromPhoto: (file: File) => void;
}) {
  const [search, setSearch] = useState("");
  const [selectedCategory, setSelectedCategory] = useState("todas");
  const [renamingId, setRenamingId] = useState<number | null>(null);
  const [renameDraft, setRenameDraft] = useState("");
  const [busyId, setBusyId] = useState<number | null>(null);
  const pickerRef = useRef<HTMLInputElement | null>(null);

  const utils = trpc.useUtils();
  const listQuery = trpc.stickers.list.useQuery(
    tenantId ? { tenantId } : undefined,
    { enabled: open && (!isOwner || Boolean(tenantId)) }
  );

  const updateMutation = trpc.stickers.update.useMutation({
    onSuccess: async () => {
      toast.success("Figurinha renomeada");
      setRenamingId(null);
      setRenameDraft("");
      await utils.stickers.list.invalidate();
    },
    onError: (err) => toast.error(err.message || "Falha ao renomear figurinha"),
  });

  const deleteMutation = trpc.stickers.delete.useMutation({
    onSuccess: async () => {
      toast.success("Figurinha removida");
      await utils.stickers.list.invalidate();
    },
    onError: (err) => toast.error(err.message || "Falha ao remover figurinha"),
  });

  const prepareMutation = trpc.stickers.prepareAttachment.useMutation({
    onError: (err) => toast.error(err.message || "Falha ao preparar figurinha para envio"),
  });

  const stickers = listQuery.data?.data ?? [];

  const categories = useMemo(() => {
    const set = new Set<string>();
    stickers.forEach((s) => {
      if (s.category) set.add(s.category);
    });
    return ["todas", ...Array.from(set).sort((a, b) => a.localeCompare(b))];
  }, [stickers]);

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    return stickers.filter((s) => {
      if (selectedCategory !== "todas" && s.category.toLowerCase() !== selectedCategory.toLowerCase()) {
        return false;
      }
      if (q && !s.name.toLowerCase().includes(q) && !s.category.toLowerCase().includes(q)) {
        return false;
      }
      return true;
    });
  }, [stickers, search, selectedCategory]);

  const handleSelectSticker = async (id: number) => {
    if (busyId != null) return;
    setBusyId(id);
    try {
      const res = await prepareMutation.mutateAsync({
        id,
        ...(tenantId ? { tenantId } : {}),
      });
      if (res.success && res.fileId && res.fileKey) {
        onAttachSticker({
          fileId: res.fileId,
          fileKey: res.fileKey,
          filename: res.filename,
          mimeType: res.mimeType,
          fileSize: res.fileSize,
          url: res.url,
        });
        onOpenChange(false);
      }
    } finally {
      setBusyId(null);
    }
  };

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="flex max-h-[90dvh] w-[min(96vw,680px)] max-w-none flex-col gap-3 p-4 sm:p-5">
        <DialogHeader className="shrink-0 text-left">
          <div className="flex items-start justify-between gap-2">
            <div>
              <DialogTitle className="flex items-center gap-2">
                <Sparkles className="h-4 w-4 text-primary" />
                Minhas figurinhas
              </DialogTitle>
              <DialogDescription>
                Toque em uma figurinha para anexar à mensagem ou crie uma nova a partir de uma foto.
              </DialogDescription>
            </div>
            <Button
              type="button"
              variant="ghost"
              size="icon"
              aria-label="Fechar figurinhas"
              onClick={() => onOpenChange(false)}
            >
              <X className="h-4 w-4" />
            </Button>
          </div>
        </DialogHeader>

        <div className="flex shrink-0 flex-col gap-2 sm:flex-row">
          <div className="relative flex-1">
            <Search className="pointer-events-none absolute left-2.5 top-2.5 h-4 w-4 text-muted-foreground" />
            <Input
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Buscar figurinha..."
              className="pl-8"
            />
          </div>
          <input
            ref={pickerRef}
            type="file"
            accept="image/*"
            className="hidden"
            onChange={(e) => {
              const selected = e.currentTarget.files?.[0] ?? null;
              e.currentTarget.value = "";
              if (!selected) return;
              if (!selected.type.startsWith("image/")) {
                toast.error("Selecione um arquivo de imagem.");
                return;
              }
              if (selected.size > 20 * 1024 * 1024) {
                toast.error("A imagem não pode exceder 20 MB.");
                return;
              }
              onOpenChange(false);
              onCreateFromPhoto(selected);
            }}
          />
          <Button
            type="button"
            onClick={() => pickerRef.current?.click()}
            className="shrink-0"
          >
            <Plus className="mr-1.5 h-4 w-4" />
            Criar figurinha de foto
          </Button>
        </div>

        {categories.length > 1 ? (
          <div className="flex shrink-0 flex-wrap gap-1.5">
            {categories.map((cat) => (
              <Button
                key={cat}
                type="button"
                size="sm"
                variant={selectedCategory === cat ? "default" : "outline"}
                className="h-7 rounded-full text-xs capitalize"
                onClick={() => setSelectedCategory(cat)}
              >
                {cat === "todas" ? "Todas" : cat}
              </Button>
            ))}
          </div>
        ) : null}

        <div className="min-h-[180px] flex-1 overflow-y-auto pr-1">
          {listQuery.isLoading ? (
            <div className="flex h-40 items-center justify-center text-sm text-muted-foreground">
              Carregando figurinhas…
            </div>
          ) : filtered.length === 0 ? (
            <div className="flex h-40 flex-col items-center justify-center gap-2 rounded-xl border border-dashed text-center text-sm text-muted-foreground">
              <Sparkles className="h-6 w-6 opacity-60" />
              <p>
                {stickers.length === 0
                  ? "Você ainda não tem figurinhas salvas."
                  : "Nenhuma figurinha encontrada para esse filtro."}
              </p>
            </div>
          ) : (
            <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-3 md:grid-cols-4">
              {filtered.map((s) => (
                <div
                  key={s.id}
                  className="flex flex-col overflow-hidden rounded-xl border bg-background p-2"
                >
                  <button
                    type="button"
                    disabled={busyId != null}
                    onClick={() => void handleSelectSticker(s.id)}
                    className="relative flex h-24 w-full items-center justify-center overflow-hidden rounded-lg border transition hover:ring-2 hover:ring-primary disabled:opacity-60"
                    style={CHECKERBOARD_STYLE}
                    title={`Anexar ${s.name}`}
                  >
                    <img
                      src={s.mediaUrl}
                      alt={s.name}
                      className="h-full w-full object-contain p-1"
                    />
                    {busyId === s.id ? (
                      <div className="absolute inset-0 flex items-center justify-center bg-black/45 text-[11px] font-medium text-white">
                        Anexando…
                      </div>
                    ) : null}
                  </button>

                  {renamingId === s.id ? (
                    <div className="mt-1.5 flex gap-1">
                      <Input
                        value={renameDraft}
                        onChange={(e) => setRenameDraft(e.target.value.slice(0, 80))}
                        className="h-7 px-1.5 text-xs"
                        autoFocus
                        onKeyDown={(e) => {
                          if (e.key === "Enter" && renameDraft.trim()) {
                            updateMutation.mutate({ id: s.id, name: renameDraft.trim() });
                          } else if (e.key === "Escape") {
                            setRenamingId(null);
                          }
                        }}
                      />
                      <Button
                        type="button"
                        size="sm"
                        className="h-7 px-2 text-xs"
                        disabled={!renameDraft.trim() || updateMutation.isPending}
                        onClick={() => updateMutation.mutate({ id: s.id, name: renameDraft.trim() })}
                      >
                        OK
                      </Button>
                    </div>
                  ) : (
                    <>
                      <div className="mt-1.5 truncate text-xs font-medium" title={s.name}>
                        {s.name}
                      </div>
                      <div className="truncate text-[10px] text-muted-foreground">{s.category}</div>
                      <div className="mt-1 flex items-center justify-end gap-1">
                        <Button
                          type="button"
                          variant="ghost"
                          size="icon"
                          className="h-6 w-6"
                          aria-label={`Renomear ${s.name}`}
                          onClick={() => {
                            setRenamingId(s.id);
                            setRenameDraft(s.name);
                          }}
                        >
                          <Pencil className="h-3 w-3" />
                        </Button>
                        <Button
                          type="button"
                          variant="ghost"
                          size="icon"
                          className="h-6 w-6 text-destructive"
                          aria-label={`Excluir ${s.name}`}
                          disabled={deleteMutation.isPending}
                          onClick={() => {
                            if (window.confirm(`Remover a figurinha "${s.name}"?`)) {
                              deleteMutation.mutate({ id: s.id });
                            }
                          }}
                        >
                          <Trash2 className="h-3 w-3" />
                        </Button>
                      </div>
                    </>
                  )}
                </div>
              ))}
            </div>
          )}
        </div>

        <DialogFooter className="shrink-0">
          <Button type="button" variant="outline" onClick={() => onOpenChange(false)}>
            Fechar
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
