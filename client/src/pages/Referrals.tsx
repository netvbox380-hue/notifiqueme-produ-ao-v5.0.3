import DashboardLayout from "@/components/DashboardLayout";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import {
  Dialog,
  DialogContentScrollable,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import { trpc } from "@/lib/trpc";
import {
  Banknote,
  CheckCircle2,
  Clock3,
  Gift,
  History,
  Link2,
  RotateCcw,
  Search,
  UserCheck,
  UserPlus,
  WalletCards,
  Send,
} from "lucide-react";
import { useMemo, useState } from "react";
import { useLocation } from "wouter";
import { toast } from "sonner";

type Filter = "all" | "pending" | "opened" | "accepted" | "subscribed";
type PaymentMethod = "pix" | "cash" | "card" | "transfer" | "other";

function dateTime(value?: string | Date | null) {
  if (!value) return "—";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return "—";
  return new Intl.DateTimeFormat("pt-BR", { dateStyle: "short", timeStyle: "short" }).format(date);
}

function money(cents?: number | null, currency = "BRL") {
  if (typeof cents !== "number") return "—";
  return new Intl.NumberFormat("pt-BR", { style: "currency", currency }).format(cents / 100);
}

function methodLabel(method?: string | null) {
  return ({ pix: "PIX", cash: "Dinheiro", card: "Cartão", transfer: "Transferência", other: "Outro", mercado_pago: "Mercado Pago" } as Record<string, string>)[method || ""] || method || "—";
}

function eventLabel(type: string) {
  return ({
    confirmed_manual: "Assinatura confirmada manualmente",
    canceled_manual: "Confirmação manual cancelada",
    reward_delivered: "Recompensa marcada como entregue",
    reward_pending: "Recompensa voltou para pendente",
  } as Record<string, string>)[type] || type;
}

function StatusBadge({ status, subscribed }: { status: string; subscribed: boolean }) {
  if (subscribed) return <Badge className="bg-emerald-600 text-white">Assinatura confirmada</Badge>;
  if (status === "accepted") return <Badge className="bg-blue-600 text-white">Conta criada</Badge>;
  if (status === "opened") return <Badge variant="secondary">Link aberto</Badge>;
  if (status === "revoked") return <Badge variant="destructive">Revogado</Badge>;
  return <Badge variant="outline">Pendente</Badge>;
}

export default function Referrals() {
  const utils = trpc.useUtils();
  const [, navigate] = useLocation();
  const { data = [], isLoading, error } = trpc.referrals.adminList.useQuery(undefined, { refetchOnWindowFocus: true });
  const [filter, setFilter] = useState<Filter>("all");
  const [search, setSearch] = useState("");
  const [confirmItem, setConfirmItem] = useState<any | null>(null);
  const [cancelItem, setCancelItem] = useState<any | null>(null);
  const [paymentMethod, setPaymentMethod] = useState<PaymentMethod>("pix");
  const [amount, setAmount] = useState("");
  const [note, setNote] = useState("");
  const [cancelReason, setCancelReason] = useState("");

  const refresh = async () => { await utils.referrals.adminList.invalidate(); };
  const confirmManual = trpc.referrals.confirmSubscriptionManual.useMutation({
    onSuccess: async () => {
      toast.success("Assinatura confirmada manualmente");
      setConfirmItem(null); setAmount(""); setNote(""); setPaymentMethod("pix");
      await refresh();
    },
    onError: (e) => toast.error(e.message),
  });
  const cancelManual = trpc.referrals.cancelManualSubscription.useMutation({
    onSuccess: async () => {
      toast.success("Confirmação manual cancelada");
      setCancelItem(null); setCancelReason("");
      await refresh();
    },
    onError: (e) => toast.error(e.message),
  });
  const rewardMutation = trpc.referrals.setRewardStatus.useMutation({
    onSuccess: async (_, variables) => {
      toast.success(variables.status === "delivered" ? "Recompensa marcada como entregue" : "Recompensa marcada como pendente");
      await refresh();
    },
    onError: (e) => toast.error(e.message),
  });

  const stats = useMemo(() => {
    const total = data.length;
    const opened = data.filter((item: any) => Boolean(item.openedAt)).length;
    const accepted = data.filter((item: any) => item.status === "accepted").length;
    const subscribed = data.filter((item: any) => Boolean(item.subscription?.confirmed)).length;
    return { total, opened, accepted, subscribed };
  }, [data]);

  const filtered = useMemo(() => {
    const term = search.trim().toLowerCase();
    return data.filter((item: any) => {
      const subscribed = Boolean(item.subscription?.confirmed);
      const matchesFilter = filter === "all" ||
        (filter === "pending" && item.status === "pending") ||
        (filter === "opened" && item.status === "opened") ||
        (filter === "accepted" && item.status === "accepted" && !subscribed) ||
        (filter === "subscribed" && subscribed);
      if (!matchesFilter) return false;
      if (!term) return true;
      return [item.inviterName, item.inviterOpenId, item.recipientName, item.recipientEmail, item.invitedUser?.name, item.invitedUser?.openId, item.invitedUser?.email]
        .filter(Boolean).join(" ").toLowerCase().includes(term);
    });
  }, [data, filter, search]);

  const submitManualConfirmation = () => {
    if (!confirmItem) return;
    const normalized = amount.trim().replace(",", ".");
    const amountCents = normalized ? Math.round(Number(normalized) * 100) : undefined;
    if (normalized && (!Number.isFinite(amountCents) || (amountCents ?? 0) < 0)) {
      toast.error("Informe um valor válido"); return;
    }
    confirmManual.mutate({ inviteId: confirmItem.id, paymentMethod, amountCents, note: note.trim() || undefined });
  };

  const filters: Array<{ key: Filter; label: string }> = [
    { key: "all", label: "Todos" }, { key: "pending", label: "Pendentes" },
    { key: "opened", label: "Abertos" }, { key: "accepted", label: "Contas criadas" },
    { key: "subscribed", label: "Assinaturas" },
  ];

  const openMessageForInvitedUser = (item: any) => {
    const invitedUserId = Number(item?.invitedUser?.id ?? item?.invitedUserId);
    if (!Number.isFinite(invitedUserId) || invitedUserId <= 0) {
      toast.error("O convidado ainda não possui uma conta válida para receber mensagens.");
      return;
    }

    sessionStorage.setItem(
      "nm_message_prefill",
      JSON.stringify({
        userId: invitedUserId,
        userName: item?.invitedUser?.name || item?.recipientName || "Usuário indicado",
        createdAt: Date.now(),
      })
    );
    navigate("/messages");
  };

  return (
    <DashboardLayout>
      <div className="mx-auto w-full max-w-7xl space-y-6 p-4 md:p-6">
        <div className="flex items-center gap-3">
          <div className="flex h-11 w-11 shrink-0 items-center justify-center rounded-xl border-2 border-border bg-card shadow-sm"><Gift className="h-5 w-5" /></div>
          <div className="min-w-0">
            <h1 className="break-words text-2xl font-black tracking-tight mono">Indicações</h1>
            <p className="break-words text-sm text-muted-foreground">Acompanhe convites, contas criadas, pagamentos automáticos e confirmações manuais.</p>
          </div>
        </div>

        <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-4">
          {[
            { label: "Convites", value: stats.total, icon: Link2 }, { label: "Links abertos", value: stats.opened, icon: Clock3 },
            { label: "Contas criadas", value: stats.accepted, icon: UserPlus }, { label: "Assinaturas", value: stats.subscribed, icon: UserCheck },
          ].map(({ label, value, icon: Icon }) => (
            <Card key={label} className="border-2"><CardContent className="flex items-center justify-between gap-3 p-4"><div className="min-w-0"><p className="break-words text-xs font-bold uppercase tracking-wide text-muted-foreground">{label}</p><p className="mt-1 text-3xl font-black mono">{value}</p></div><Icon className="h-7 w-7 shrink-0 text-muted-foreground" /></CardContent></Card>
          ))}
        </div>

        <Card className="border-2">
          <CardHeader className="gap-4 border-b-2">
            <CardTitle className="break-words text-lg mono">Histórico de indicações</CardTitle>
            <div className="flex flex-col gap-3 lg:flex-row lg:items-center lg:justify-between">
              <div className="flex flex-wrap gap-2">{filters.map((item) => <button key={item.key} type="button" onClick={() => setFilter(item.key)} className={`min-h-10 rounded-lg border-2 px-3 py-2 text-sm font-bold transition-colors ${filter === item.key ? "border-primary bg-primary text-primary-foreground" : "border-border bg-background hover:bg-muted"}`}>{item.label}</button>)}</div>
              <div className="relative w-full lg:max-w-sm"><Search className="absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-muted-foreground" /><Input value={search} onChange={(e) => setSearch(e.target.value)} placeholder="Buscar indicador ou convidado" className="min-h-11 pl-9" /></div>
            </div>
          </CardHeader>
          <CardContent className="p-0">
            {isLoading ? <div className="p-8 text-center text-sm text-muted-foreground">Carregando indicações...</div> :
             error ? <div className="p-8 text-center text-sm text-destructive">Não foi possível carregar as indicações: {error.message}</div> :
             filtered.length === 0 ? <div className="p-10 text-center"><Gift className="mx-auto mb-3 h-9 w-9 text-muted-foreground" /><p className="font-bold">Nenhuma indicação encontrada</p><p className="mt-1 text-sm text-muted-foreground">Os convites criados pelos seus clientes aparecerão aqui.</p></div> :
             <div className="divide-y-2 divide-border">{filtered.map((item: any) => {
               const invited = item.invitedUser;
               const subscribed = Boolean(item.subscription?.confirmed);
               const manual = item.subscription?.source === "manual";
               const rewardDelivered = item.subscription?.rewardStatus === "delivered";
               return <article key={item.id} className="space-y-4 p-4 md:p-5">
                 <div className="grid gap-4 xl:grid-cols-[1fr_1fr_1.35fr_auto] xl:items-start">
                   <div className="min-w-0"><p className="text-xs font-bold uppercase tracking-wide text-muted-foreground">Quem indicou</p><p className="mt-1 break-words font-black">{item.inviterName || "Usuário não identificado"}</p><p className="break-all text-xs text-muted-foreground">{item.inviterOpenId || `ID ${item.inviterUserId}`}</p><p className="mt-2 text-xs text-muted-foreground">Convite: {dateTime(item.createdAt)}</p></div>
                   <div className="min-w-0"><p className="text-xs font-bold uppercase tracking-wide text-muted-foreground">Convidado</p><p className="mt-1 break-words font-black">{invited?.name || item.recipientName || "Ainda não cadastrado"}</p><p className="break-all text-xs text-muted-foreground">{invited?.openId || invited?.email || item.recipientEmail || "Aguardando criação da conta"}</p><p className="mt-2 text-xs text-muted-foreground">Conta criada: {dateTime(item.acceptedAt)}</p></div>
                   <div className="grid gap-2 sm:grid-cols-2 xl:grid-cols-1">
                     <div className="rounded-lg border bg-muted/30 p-3"><p className="text-xs font-bold uppercase text-muted-foreground">Abertura do link</p><p className="mt-1 font-semibold">{dateTime(item.openedAt)}</p></div>
                     <div className="rounded-lg border bg-muted/30 p-3"><p className="text-xs font-bold uppercase text-muted-foreground">Assinatura/pagamento</p>{subscribed ? <div className="mt-1 space-y-1"><p className="flex items-center gap-1.5 font-semibold text-emerald-700 dark:text-emerald-400"><CheckCircle2 className="h-4 w-4 shrink-0" /> Confirmada em {dateTime(item.subscription.paidAt)}</p><p className="text-xs text-muted-foreground">Origem: {manual ? `Manual · ${methodLabel(item.subscription.paymentMethod)}` : "Automática · Mercado Pago"}{typeof item.subscription.amountCents === "number" ? ` · ${money(item.subscription.amountCents, item.subscription.currency || "BRL")}` : ""}</p>{manual && item.subscription.confirmedBy && <p className="text-xs text-muted-foreground">Confirmado por {item.subscription.confirmedBy.name || item.subscription.confirmedBy.openId}</p>}</div> : <p className="mt-1 text-sm text-muted-foreground">Aguardando confirmação de pagamento.</p>}</div>
                   </div>
                   <div className="flex flex-col items-start gap-2 xl:items-end"><StatusBadge status={item.status} subscribed={subscribed} />{subscribed && <Badge variant={rewardDelivered ? "default" : "outline"}>{rewardDelivered ? "Recompensa entregue" : "Recompensa pendente"}</Badge>}</div>
                 </div>

                 <div className="flex flex-wrap gap-2 border-t pt-3">
                   {invited?.id && item.status === "accepted" && <Button size="sm" variant="outline" onClick={() => openMessageForInvitedUser(item)}><Send className="mr-2 h-4 w-4" />Enviar mensagem</Button>}
                   {!subscribed && item.status === "accepted" && <Button size="sm" onClick={() => setConfirmItem(item)}><Banknote className="mr-2 h-4 w-4" />Confirmar assinatura</Button>}
                   {manual && <Button size="sm" variant="outline" onClick={() => setCancelItem(item)}><RotateCcw className="mr-2 h-4 w-4" />Cancelar confirmação</Button>}
                   {subscribed && <Button size="sm" variant={rewardDelivered ? "outline" : "secondary"} disabled={rewardMutation.isPending} onClick={() => rewardMutation.mutate({ inviteId: item.id, status: rewardDelivered ? "pending" : "delivered" })}><Gift className="mr-2 h-4 w-4" />{rewardDelivered ? "Voltar recompensa para pendente" : "Marcar recompensa entregue"}</Button>}
                 </div>

                 {(item.events?.length > 0 || item.manualConfirmation?.canceledAt) && <details className="rounded-lg border bg-muted/20 p-3"><summary className="flex cursor-pointer items-center gap-2 text-sm font-bold"><History className="h-4 w-4" />Histórico de auditoria</summary><div className="mt-3 space-y-2">{item.events?.map((event: any) => <div key={event.id} className="rounded-md border bg-background p-2 text-xs"><p className="font-semibold">{eventLabel(event.eventType)}</p><p className="text-muted-foreground">{dateTime(event.createdAt)}</p>{event.metadata?.reason && <p className="mt-1 break-words">Motivo: {String(event.metadata.reason)}</p>}{event.metadata?.note && <p className="mt-1 break-words">Observação: {String(event.metadata.note)}</p>}</div>)}</div></details>}
               </article>;
             })}</div>}
          </CardContent>
        </Card>
        <p className="break-words text-xs text-muted-foreground">Mercado Pago confirma automaticamente quando há pagamento aprovado ligado ao usuário indicado. PIX, dinheiro, cartão presencial, transferência ou outro meio podem ser confirmados manualmente pelo admin, com histórico de auditoria.</p>
      </div>

      <Dialog open={Boolean(confirmItem)} onOpenChange={(open) => !open && setConfirmItem(null)}>
        <DialogContentScrollable className="sm:max-w-lg">
          <DialogHeader><DialogTitle>Confirmar assinatura</DialogTitle><DialogDescription>Use para pagamentos recebidos fora do Mercado Pago. A ação ficará registrada no histórico.</DialogDescription></DialogHeader>
          <div className="space-y-4 overflow-y-auto">
            <div><Label htmlFor="payment-method">Forma de pagamento</Label><select id="payment-method" value={paymentMethod} onChange={(e) => setPaymentMethod(e.target.value as PaymentMethod)} className="mt-1 min-h-11 w-full rounded-md border bg-background px-3 text-sm"><option value="pix">PIX</option><option value="cash">Dinheiro</option><option value="card">Cartão</option><option value="transfer">Transferência</option><option value="other">Outro</option></select></div>
            <div><Label htmlFor="amount">Valor recebido (opcional)</Label><Input id="amount" inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} placeholder="Ex.: 30,00" className="mt-1" /></div>
            <div><Label htmlFor="confirmation-note">Observação (opcional)</Label><Textarea id="confirmation-note" value={note} onChange={(e) => setNote(e.target.value)} maxLength={500} placeholder="Ex.: PIX recebido e conferido" className="mt-1" /></div>
          </div>
          <DialogFooter><Button variant="outline" onClick={() => setConfirmItem(null)}>Cancelar</Button><Button onClick={submitManualConfirmation} disabled={confirmManual.isPending}><WalletCards className="mr-2 h-4 w-4" />{confirmManual.isPending ? "Confirmando..." : "Confirmar assinatura"}</Button></DialogFooter>
        </DialogContentScrollable>
      </Dialog>

      <Dialog open={Boolean(cancelItem)} onOpenChange={(open) => !open && setCancelItem(null)}>
        <DialogContentScrollable className="sm:max-w-lg">
          <DialogHeader><DialogTitle>Cancelar confirmação manual</DialogTitle><DialogDescription>O cancelamento não apaga o histórico. Use quando a confirmação tiver sido feita por engano ou o pagamento tiver sido estornado.</DialogDescription></DialogHeader>
          <div><Label htmlFor="cancel-reason">Motivo (opcional)</Label><Textarea id="cancel-reason" value={cancelReason} onChange={(e) => setCancelReason(e.target.value)} maxLength={500} placeholder="Descreva o motivo" className="mt-1" /></div>
          <DialogFooter><Button variant="outline" onClick={() => setCancelItem(null)}>Voltar</Button><Button variant="destructive" disabled={cancelManual.isPending} onClick={() => cancelItem && cancelManual.mutate({ inviteId: cancelItem.id, reason: cancelReason.trim() || undefined })}>{cancelManual.isPending ? "Cancelando..." : "Cancelar confirmação"}</Button></DialogFooter>
        </DialogContentScrollable>
      </Dialog>
    </DashboardLayout>
  );
}
