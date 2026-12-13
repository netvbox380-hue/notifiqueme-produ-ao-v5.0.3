# PWA → Jetpack Compose UI Inventory — Inbox, Messages, History, Logs

**Repo:** `/home/ubuntu/repo` · branch `main` · audit date 2026-12-13
**Scope (read in full):** `client/src/pages/UserNotifications.tsx` (1234 L), `client/src/pages/Notifications.tsx` (1501 L), `client/src/pages/AdminNotifications.tsx` (4 L), `client/src/pages/History.tsx` (91 L), `client/src/pages/Logs.tsx` (353 L).
**Supporting files inspected only for shared-behavior accuracy:** `client/src/App.tsx` (routes/`ProtectedRoute`), `client/src/contexts/AuthContext.tsx` (role flags), `client/src/components/MediaViewer.tsx`, `AnnouncementCard.tsx`, `InstallAppButton.tsx`, `ui/confirm-danger.tsx`, `MessageComposerLayout.tsx`, `FileUploader.tsx` (labels only), `lib/user-notifications.ts`, `ui/dialog.tsx` (class names).
**No source file was modified.** Only this document was created.

Conventions used below: Tailwind `base` = <640 px, `sm:` = ≥640 px, `md:` = ≥768 px, `lg:` = ≥1024 px. Line refs are `L<n>` in the audited file. All strings are verbatim (Portuguese, accents, ellipsis `…`, `...`, emoji included). “absent” means the element does not exist in code.

---

## 0. Shared conventions (apply to every page)

| Concern | Implementation | Evidence |
|---|---|---|
| Auth guard | `ProtectedRoute` in `App.tsx`; `isAdmin = isOwner \|\| isReseller \|\| (role==="admin" && tenantId)`; `isUser = role==="user"` | App.tsx L36-79, AuthContext L177-197 |
| Guard redirects | `requireAdmin && !isAdmin` → `/my-notifications`; `requireUser && !(isUser \|\| isAdmin)` → `/superadmin` (owner/reseller) else `/dashboard`; unauthenticated → `/login` | App.tsx L70-76 |
| Guard states | loading: “Carregando...”; `restricted`: title “Acesso restrito”, body “Esta conta está temporariamente sem autorização de acesso.”; `unavailable`: “Serviço temporariamente indisponível” + “Não foi possível validar sua sessão. Ela não foi encerrada. Verifique a conexão e tente novamente.”; buttons “Tentar novamente”, “Sair” | App.tsx L49-68 |
| Admin shell | `DashboardLayout` (sidebar + `SidebarInset`), no page-level TopAppBar; page content scrolls inside it | DashboardLayout L283-364 |
| Dialog primitive | `DialogContentScrollable` = fixed header/footer + scrollable body; `DialogBody` = `flex-1 min-h-0 overflow-auto`; `DialogFooterSticky` = sticky footer, stacks on mobile | ui/dialog.tsx L212-285 |
| Media | `MediaViewer` renders `<img>` (click → full-screen lightbox) or `<video>` (play overlay, muted autoplay-on-tap, expand → lightbox). Resolves `uploads/…` keys via `upload.getFileUrl`; videos via `/api/media?fileKey=`; error text “Não foi possível carregar o anexo.”; placeholder `h-28 w-28` skeleton while resolving | MediaViewer L5-151 |
| Destructive confirm | `ConfirmDanger` = AlertDialog + “type to confirm” + destructive action; default cancel “Cancelar”, confirming label “Aguarde...” | confirm-danger.tsx L11-86 |
| Uploader | `FileUploader` compact mode = icon-only attach button, `aria-label="Anexar arquivo"`, max files enforced by caller; over-limit uses `alert("Você pode selecionar no máximo N arquivo(s).")` | FileUploader L72-135 |
| Full-screen composer | `MessageComposerContent` = `h-[100dvh] max-h-[100dvh] w-screen max-w-none rounded-none border-0 p-0`; header `shrink-0 border-b bg-card px-4 py-3 pr-12 text-left`; body `flex-1 min-h-0 overflow-y-auto bg-muted/20 p-4 sm:p-5` | MessageComposerLayout L10-29 |

---

## 1. Page A — `UserNotifications` (customer inbox)

### 1.1 Route and authorized profiles
| Item | Value |
|---|---|
| Route | `/my-notifications` (App.tsx L182-185) |
| Guard | `ProtectedRoute component={UserNotifications} requireUser` |
| Allowed | `role === "user"` and any `isAdmin` profile (owner, reseller, tenant admin), because `requireUser` passes when `isUser \|\| isAdmin`. Everyone else redirects: owner/reseller → `/superadmin`, others → `/dashboard`. |
| Shell | **No `DashboardLayout`** — standalone page (root fragment + own container). This is the customer-facing screen, not the admin sidebar screen. |
| Query gating | Subscription and announcement come from the caller’s own tenant (`tenant.getSubscription`, `tenant.myAnnouncement`). |

### 1.2 Title / subtitle
No `<h1>`, no page title, no subtitle — **absent**. Brand name + helper text live inside the inbox card header (§1.5).

### 1.3 Top-to-bottom section order
| # | Section | Desktop (`sm:`/`md:`/`lg:`) | Mobile (base) | Lines |
|---|---|---|---|---|
| 0 | Page container | `p-4 sm:p-8 max-w-4xl mx-auto` (centered, max 56 rem) | `p-4` | L621 |
| 1 | Toolbar row | `mb-4 flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3` | stacked column | L622 |
| 1a | Filter pills + bulk action (left) | `flex items-center gap-2 flex-wrap` | same | L623 |
| 1b | Menu button (right) | `flex items-center justify-end` | same, full-width row | L672 |
| 2 | Personalized announcement card (conditional) | full width, sky-tinted banner | same | L685-687 |
| 3 | “INDIQUE E GANHE” CTA | `mb-4 w-full min-h-14 h-auto py-3 rounded-2xl font-semibold text-base whitespace-normal shadow-sm` | same (full width) | L689-698 |
| 4 | Inbox card | `rounded-2xl border bg-card shadow-sm overflow-hidden` | same | L700 |
| 4a | Card header | `px-4 py-3 border-b bg-muted/40 flex flex-col sm:flex-row sm:justify-between sm:items-center gap-3` | stacked | L701 |
| 4b | Scrollable message list | `p-4 sm:p-6 space-y-3 max-h-[70vh] overflow-y-auto` | `p-4`, 70 vh cap | L752-754 |
| 4c | Load-more row | `pt-2 flex justify-center` | same | L972-982 |
| 5 | Floating “Novas mensagens ↓” | `fixed bottom-6 right-6 bg-primary text-white px-4 py-2 rounded-full shadow-lg`, shown when list `scrollTop >= 120` | same | L986-993 |
| 6 | Attachments dialog | `max-h-[85vh] overflow-y-auto` | same | L996-1027 |
| 7 | Menu dialog | `max-w-md p-0 gap-0` (scrollable body + sticky footer) | same | L1029-1231 |

There is **no responsive column grid** on this page: every section is single-column at all breakpoints; only paddings, flex direction and label visibility change.

### 1.4 Toolbar details
- Pills (`L624-654`): `inline-flex items-center gap-2 rounded-full border px-3 py-1 text-xs transition`; active = `bg-primary text-primary-foreground`, inactive = `bg-background`. Count chip: `min-w-[1.5rem] text-center rounded-full bg-muted px-2 py-0.5 text-[11px] text-foreground`.
  - “Não lidas” + `{unreadCount}`; “Todas” + `{items.length}`.
  - Semantics: “Não lidas” is a **stable snapshot** — items that were unread when the tab was (re)entered stay listed after being read (badge flips to “lida”) until the user leaves and returns (L378-434). “Todas” count = loaded page size, not server total.
- Bulk read button: visible only when `unreadCount > 0` (`L656-669`).

### 1.5 Inbox card header
| Element | Details |
|---|---|
| Brand logo | `<img>` `h-11 w-11 rounded-xl border object-cover bg-background shrink-0`; `onError` hides image (`display:none`) → no fallback swap. Fallback when no URL: `div` same size, centered uppercase first letter (`text-lg font-bold`). |
| Brand name | `text-sm font-semibold truncate`; source `branding.brandName \|\| name \|\| "Admin"` (L359-362). |
| Helper text | `text-xs text-muted-foreground`: “Toque na mensagem para marcar como lida automaticamente.” |
| Count text | `text-xs text-muted-foreground`: “`{n} não lidas`” when filter=unread, else “`{n} mensagens`”. |
| WhatsApp link | Only if `supportPhone` yields a URL: `inline-flex items-center gap-2 rounded-full border px-3 py-1.5 text-xs hover:bg-secondary`, `MessageCircle` 16 px, label “WhatsApp”, `target="_blank" rel="noreferrer"`; href `https://wa.me/<digits>?text=Olá! Preciso de ajuda com as notificações do app.` |

### 1.6 Message card anatomy (per row, L794-969)
| Part | Content / classes |
|---|---|
| Wrapper | `flex justify-start` → `w-full` → card (chat-style left-aligned bubble) |
| Card | `w-full rounded-2xl px-4 py-4 border shadow-sm transition cursor-pointer`; unread: `border-red-500/40 bg-zinc-900/70 ring-1 ring-red-500/15`; read: `border-border bg-card`. Whole card clickable (`onClick` marks read). |
| Avatar | `h-10 w-10 rounded-full border object-cover bg-background shrink-0`; fallback initial `text-sm font-bold` |
| Sender row | unread dot `inline-block w-2 h-2 rounded-full bg-red-500`; sender `font-medium text-foreground`; sender resolution `senderName \|\| senderEmail \|\| senderOpenId \|\| brandName \|\| "Admin"` (L775-781) |
| Status pill | unread: “não lida”, `border-red-500/30 bg-red-500/10 px-2 py-0.5 text-[10px] text-red-200`; read: “lida”, `bg-muted/40` |
| Title | `mt-1 text-sm font-semibold break-words` |
| Timestamp (top-right) | `shrink-0 text-xs text-muted-foreground`, format `dd/MM/yyyy às HH:mm` (`toLocaleDateString("pt-BR")` + `toLocaleTimeString("pt-BR",{hour:"2-digit",minute:"2-digit"})`) |
| Body | `text-sm whitespace-pre-wrap break-words`, URLs auto-linkified (`linkifyText`) |
| Media block | Only when `imageUrl`: `space-y-2 mt-3`, `MediaViewer` + outline “Ver anexos” button |
| Feedback pills | `mt-4 flex flex-wrap items-center gap-2`; each `inline-flex items-center gap-2 rounded-full border px-3 py-1 text-xs`, active `bg-primary text-primary-foreground`; `disabled={setFeedback.isPending \|\| hasFeedback}`; aria-label “Marcar como {label}” |
| Feedback confirmation | When answered: `mt-3 inline-flex items-center gap-2 rounded-full border border-emerald-500/30 bg-emerald-500/10 px-3 py-1 text-xs text-emerald-300`, `Check` 14 px, “Resposta enviada: {label}” |
| Footer row | `mt-3 flex flex-wrap items-center gap-3 text-xs text-muted-foreground`: timestamp again + “Falar no WhatsApp” link (`MessageCircle` 14 px, `hover:text-foreground`) when `supportUrl` exists |

Default feedback options (used when the backend sends none, L62-68): `👍 Gostei` (`liked`), `👎 Não gostei` (`disliked`), `🔁 Vou renovar` (`renew`), `⛔ Não vou renovar` (`no_renew`), `⚠️ Tive problema` (`problem`). Backend `feedbackOptions[]` (`key`,`emoji`,`label`) overrides the list per message (L901-904). Once a message has feedback, **all** pills become disabled (no change/undo).

Auto-read: an `IntersectionObserver` (threshold `[0,0.6,1]`) starts a 700 ms timer when ≥60 % of an unread card is visible, then calls `markAsRead` silently (L233-261, L215-231). Read state also removes the item from the Android tray via `CLOSE_NOTIFICATIONS`.

### 1.7 Cards inventory
| Card | Title | Metric / value | Icon | Actions |
|---|---|---|---|---|
| Announcement (`AnnouncementCard`) | none (rich body) | — | `Info` 16 px, sky-500 | none; `border-sky-500/30 bg-sky-500/10 px-4 py-3 mb-4`; rendered only if `enabled && body` |
| Referral CTA | button label only | — | `Gift` 20 px | “INDIQUE E GANHE” / pending “GERANDO CONVITE...”; disabled while pending |
| Inbox card | brand name | `{n} não lidas` / `{n} mensagens` | brand logo or initial | “WhatsApp” link, “Ver anexos”, feedback pills, “Carregar mais mensagens” |
| Message card | message title | unread dot + “não lida”/“lida”, timestamp | avatar | click = mark read; feedback pills; WhatsApp |
| Menu → “Monitor de push” | “Monitor de push” | “Ainda não recebemos nenhum push nesta instalação.” / “Último ping: {toLocaleDateString()} {toLocaleTimeString()}” / “Monitor indisponível.” | `Wifi` 16 px | none |
| Menu → “Mensagens” | “Mensagens” | — | `Check`, `Trash2` | “Marcar todas como lidas”, “Apagar todas as mensagens” |
| Menu → “Instalação do aplicativo” | “Instalação do aplicativo” | helper “Instale o PWA para acesso rápido. As notificações são mantidas automaticamente pelo sistema.” | — | `InstallAppButton` |
| Menu → “Canal da empresa” | “Canal da empresa” | phone or “Sem WhatsApp cadastrado.” | brand logo 48 px | phone link (emerald-400) |

### 1.8 Form fields
| Field | Label | Placeholder | Type | Required | Validation / helper |
|---|---|---|---|---|---|
| Sound toggle | “Som ao receber mensagem” | — | checkbox | — | helper “Apenas quando o app está aberto”; default `true`; persists to `localStorage["nm_push_prefs"]` + SW `SET_PUSH_PREFS` |
| Vibration toggle | “Vibração” | — | checkbox | — | helper “App aberto e (quando possível) no push”; default `true` |
| Clear-all confirm | — | “APAGAR” is used only in the admin cleanup (not here) | — | — | this page’s AlertDialog has no type-to-confirm |

No text inputs on the page itself.

### 1.9 Buttons / links
| Label | Icon | Position | Enabled / disabled | Action |
|---|---|---|---|---|
| “Não lidas” | none | toolbar left | always | filter=unread (snapshot rebuild) |
| “Todas” | none | toolbar left | always | filter=all |
| “Marcar todas como lidas” / “Marcando...” | `Check` 16 | toolbar left, only if unread>0 | disabled `markAllAsRead.isPending` | `notifications.markAllAsRead` |
| “Menu” | `Settings` 16 | toolbar right; text `ml-2 hidden sm:inline` → icon only <640 px; aria-label “Abrir menu” | always | opens Menu dialog |
| “INDIQUE E GANHE” / “GERANDO CONVITE...” | `Gift` 20 | under announcement | disabled while `createReferral.isPending` | `referrals.createInvite` → `navigator.share`, else clipboard |
| “WhatsApp” | `MessageCircle` 16 | card header right | always (if URL) | `wa.me` new tab |
| “Ver anexos” | none | inside media block | always | opens attachments dialog |
| Feedback pills | emoji glyph | under body | disabled when answered or pending | `notifications.setFeedback` |
| “Falar no WhatsApp” | `MessageCircle` 14 | card footer | always | `wa.me` new tab |
| “Carregar mais mensagens” | none | list bottom | rendered when `items.length >= pageSize` | `pageSize += 20` (offset stays 0) |
| “Novas mensagens ↓” | none | fixed bottom-right | visible when scrollTop≥120 | smooth scroll to top |
| “Marcar todas como lidas” (menu) | `Check` 16 | Menu → Mensagens | visible only if unread>0 | same mutation |
| “Apagar todas as mensagens” / “Apagando…” | `Trash2` 16 | Menu → Mensagens | disabled `clearAll.isPending` | opens AlertDialog |
| “Cancelar” | — | AlertDialog footer | — | close |
| “Apagar tudo” | — | AlertDialog footer (destructive) | — | `notifications.clearAll` |
| “Sair” | `LogOut` 16 | Menu sticky footer, `w-full h-9 text-xs font-medium` | always | closes dialog then `logout()` + `setNativeBadge(0)` |
| “Instalar aplicativo” | `Download` (iOS: `Info`) | Menu → instalação | hidden when installed / no prompt and not iOS | `beforeinstallprompt` or iOS help dialog |

### 1.10 Dialogs
| Dialog | Title | Body / fields | Buttons |
|---|---|---|---|
| Attachments (`L996-1027`) | message title or “Anexos” | loading “Carregando anexos...”; grid `grid-cols-1 sm:grid-cols-2 gap-3`; each file `rounded-xl border p-2` with `MediaViewer` + filename `mt-2 text-xs text-muted-foreground break-all`; empty “Nenhum anexo encontrado.” | none (close X only) |
| Menu (`L1029-1231`) | “Menu” | install card, “Canal da empresa” card, two toggles, “Monitor de push”, “Mensagens” | “Marcar todas como lidas”, “Apagar todas as mensagens”, “Sair” |
| Delete all (`AlertDialog`) | “Apagar todas as mensagens?” | “Esta ação é permanente e não pode ser desfeita.” | “Cancelar” / “Apagar tudo” |
| iOS install (`InstallAppButton`) | “Instalar no iPhone ou iPad” | “No Safari, toque em Compartilhar e depois em “Adicionar à Tela de Início”.” | “Entendi” |
| Media lightbox (`MediaViewer`) | — | full-screen `fixed inset-0 z-[9999] bg-black/95`; image or video with controls; close X “Fechar”; Esc closes | close X |

### 1.11 List states
| State | Implementation |
|---|---|
| Loading (page) | Early return `<div className="p-4">Carregando…</div>` when `inbox.isLoading && !items.length` (L615-617). No skeleton. |
| Loading (attachments) | “Carregando anexos...” |
| Empty | `rounded-2xl border border-dashed p-8 text-center text-sm text-muted-foreground` → “Nenhuma mensagem para mostrar agora.” |
| Error (inbox) | **absent** — no error surface for `inboxList`/`inboxCount`; stale data stays. |
| Error (mark read) | toast “Não foi possível marcar a mensagem como lida.” |
| Error (clear all) | toast `err.message \|\| "Falha ao apagar mensagens"` |
| Error (attachments) | **absent** — falls through to “Nenhum anexo encontrado.” |
| New-message toast | “Nova mensagem recebida” (only while tab visible; dedupe 2.5 s for sound/vibration) |

### 1.12 Exact strings (loading / empty / error / success / info)
- Loading: “Carregando…”, “Carregando anexos...”
- Empty: “Nenhuma mensagem para mostrar agora.”, “Nenhum anexo encontrado.”
- Errors: “Não foi possível marcar a mensagem como lida.”, “Não foi possível confirmar a saída. Tente novamente.”, “Não foi possível compartilhar o convite.”, “Não foi possível criar o convite.”, “Falha ao apagar mensagens”
- Success: “Todas as mensagens foram marcadas como lidas.”, “Resposta enviada.”, “Convite copiado. Agora é só compartilhar!”, “Mensagens apagadas ✅”
- Info/toasts: “Nova mensagem recebida”, “Ainda não recebemos nenhum push nesta instalação.”, “Último ping: {date} {time}”, “Monitor indisponível.”, “Sem WhatsApp cadastrado.”
- Share text (referral): “Indique e Ganhe 🎁\n\nCrie seu acesso pelo meu convite:\n{inviteUrl}\n\nFunciona em Android e iPhone/iPad.\nAndroid: {playStoreUrl}\niPhone/iPad: abra o convite no Safari e use Compartilhar → Adicionar à Tela de Início.”; share title “Indique e Ganhe”.

### 1.13 tRPC procedures
| Procedure | Input | When |
|---|---|---|
| `tenant.getSubscription` | — | on mount |
| `tenant.myAnnouncement` | — | on mount, `staleTime 60s` |
| `notifications.inboxList` | `{limit: pageSize (20 → +20), offset: 0}` | on mount; poll 15 s while visible and no video playing; invalidated on SW `PUSH_PING`, focus, visibility |
| `notifications.inboxCount` | — | same polling policy |
| `notifications.markAsRead` | `{deliveryId}` | card click and auto-read (≥60 % visible 700 ms) |
| `notifications.markAllAsRead` | — | toolbar + menu button |
| `notifications.setFeedback` | `{deliveryId, feedback}` | feedback pill |
| `referrals.createInvite` | — | CTA |
| `notifications.clearAll` | — | “Apagar tudo” |
| `files.listByNotificationId` | `{notificationId}` | attachments dialog open |
| `upload.getFileUrl` (via `MediaViewer`) | `{fileKey}` | when URL starts with `uploads/` and not a video |

### 1.14 Responsive differences
- Container `p-4` → `sm:p-8`; list `p-4` → `sm:p-6`.
- Toolbar and card header: column → row at `sm:`.
- “Menu” text hidden below `sm:` (icon-only).
- Card-header count/WhatsApp row `justify-between` on mobile → `sm:justify-end`.
- Attachments grid 1 → 2 columns at `sm:`.
- Message list height capped at `70vh` on all sizes; floating button `bottom-6 right-6` all sizes.
- No `md:`/`lg:` breakpoints used anywhere on this page.

### 1.15 Media handling
- One inline media per message: `MediaViewer url={imageUrl} title={title}` → image (tap = full-screen zoom, no zoom gestures, `max-h-[420px] object-contain`) or video (tap = play muted with controls, expand icon = lightbox with sound).
- Attachments dialog: every file from `files.listByNotificationId` rendered as `MediaViewer url={file.fileKey || file.url} title={file.filename || attachmentsTitle}`; no download/share/delete actions; filenames shown verbatim; audio files render as an `<img>` attempt (MediaViewer has **no audio element**) — treat audio as a known gap for Compose.
- Brand logo appears 3× (card header 44 px rounded-xl, message avatar 40 px rounded-circle, menu 48 px rounded-xl).

---

## 2. Page B — `Notifications` (admin messages / conversations)

### 2.1 Route and authorized profiles
| Item | Value |
|---|---|
| Routes | `/messages` and `/conversations` → `ProtectedRoute component={AdminNotifications} requireAdmin` (App.tsx L194-201); `/notifications` → `<Redirect to="/messages" />` (L193); `/admin-messages` → `<Redirect to="/conversations" />` (L202) |
| `AdminNotifications.tsx` | Re-export only: `import Notifications from "./Notifications"; export default Notifications;` (4 lines, no own UI) |
| Allowed | Any `isAdmin` (owner, reseller, tenant admin). Non-admins → `/my-notifications`. |
| Owner-only affordances | tenant `Select` (`min-w-[220px]`) and “Admins específicos” targeting; owners never see “Grupos” or “Reações do segmento”; `audience: "admins"`. Non-owner admins get `audience: "users"`, groups and segments. |
| Entry behavior | Visiting `/messages` auto-opens the composer (`pageLocation === "/messages"` → `setOpen(true)`, L156-159). Closing the composer on `/messages` navigates back to `/conversations` (L161-168). |
| Shell | `DashboardLayout`, root `p-4 sm:p-8 space-y-4` (L678) |

### 2.2 Title / subtitle
**Absent** — no `<h1>`/subtitle. The page identity is carried by the “Enviadas” card header and the dialog title “Nova mensagem”.

### 2.3 Top-to-bottom section order
| # | Section | Desktop | Mobile (base / <768 px) | Lines |
|---|---|---|---|---|
| 0 | Container | `p-4 sm:p-8 space-y-4` | `p-4` | L678 |
| 1 | Top bar | `flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3` | stacked | L680 |
| 1a | Search + quick-destination panel | `flex-1 space-y-2`; input `max-w-xl`; panel `max-w-xl rounded-xl border bg-card p-2` | same widths | L681-716 |
| 1b | Actions | `flex items-center justify-end gap-2`: owner tenant Select (`min-w-[220px]`), “Apagar enviadas”, “Enviar mensagem” | own stacked row (parent is `flex-col`), right-aligned, buttons may overflow/wrap | L718-735 |
| 2 | Main card | `rounded-2xl border bg-card shadow-sm overflow-hidden` | same | L1130 |
| 2a | Card header | `px-4 py-3 border-b bg-muted/40 flex justify-between`: “Enviadas” / “{n} mensagens” | same | L1131-1136 |
| 2b | Two-pane grid | `grid grid-cols-1 md:grid-cols-[340px_1fr]` (fixed 340 px thread rail + fluid detail) | 1 column; list **or** detail shown via `mobileMode` | L1138 |
| 2c | Thread rail | `border-b md:border-b-0 md:border-r` + `hidden md:block` when `isMobile && mobileMode==="detail"` | hidden while reading a thread | L1140 |
| 2d | Detail pane | `min-h-[520px] flex flex-col` + `hidden md:flex` when `isMobile && mobileMode==="list"` | hidden while browsing list | L1236 |
| 3 | Cleanup dialog | `DialogContentScrollable sm:max-w-lg` — centered scrollable modal (`max-h-[90vh]`) | same centered modal, full width minus 2 rem | L737-839 |
| 4 | Composer dialog | full-screen `h-[100dvh] w-screen` | same full-screen | L842-1125 |

`isMobile` = `window.matchMedia("(max-width: 767px)")` (L661-666) — identical boundary to `md:`.

### 2.4 Top bar details
- Search: `Input` `max-w-xl`, placeholder “Buscar por título, conteúdo ou destinatário...”; debounced 300 ms; sent to backend as `search` when `length >= 2` (L110-115, L123); also filters the thread list client-side (L481-490).
- Quick destinations panel (only when search non-empty and matches, max 8, L689-715): header `px-2 pb-1 text-xs text-muted-foreground` “Destinos encontrados para iniciar nova conversa”; rows `flex w-full items-center justify-between rounded-lg px-3 py-2 text-left hover:bg-muted/50` with title `truncate text-sm font-medium`, optional subtitle `text-xs`, trailing type `grupo` / `admin` / `usuário`. Click → sets target, opens composer, `navigate("/messages")`.
- Owner tenant `Select`: placeholder “Selecionar tenant”; items = tenant names; first tenant auto-selected.
- “Apagar enviadas”: `variant="outline" className="gap-2"` + `Trash2`.
- “Enviar mensagem”: default `className="gap-2"` + `Send`; `onClick` also navigates to `/messages`.

### 2.5 Thread rail (list) details
| Part | Spec |
|---|---|
| Rail header | `p-3 flex items-center justify-between`: “Conversas” (`text-sm font-medium`) + count (`text-xs text-muted-foreground`) |
| Scroll | `max-h-[70vh] overflow-auto` |
| Row | `button` `w-full text-left rounded-xl border px-3 py-2 transition relative overflow-hidden`; active `bg-muted/60 border-border`, else `bg-background hover:bg-muted/40`; type accent `border-l-4 border-l-emerald-500` (campaign) / `border-l-sky-500` (group) / `border-l-violet-500` (user) |
| Avatar | `h-9 w-9 rounded-full … text-xs font-semibold`; bg `bg-emerald-500/15 text-emerald-300` / `bg-sky-500/15 text-sky-300` / `bg-violet-500/15 text-violet-300`; initials = first letters of first two words, “•” if empty |
| Title | `font-medium truncate` + type pill `text-[10px] px-2 py-0.5 rounded-full border bg-background text-muted-foreground`: “campanha” / “grupo” / “usuário” |
| Subtitle | `text-xs text-muted-foreground truncate mt-0.5` (group list “a, b, c +N”; campaign “Campanha (N grupos)”; fallback `targetType`) |
| Last message | `text-xs text-muted-foreground truncate mt-1`: last title (`text-foreground/90`) + “ — {lastBody}” |
| Metrics | `text-[11px]`: “{read}/{delivered} lidas”; media “• mídia: N img / N vid / N arq”; failures `text-red-500` “• falhas: N” |
| Timestamp | `text-[11px] text-muted-foreground`, `dd/MM/yyyy, HH:mm` |
| Row click | selects thread; on mobile switches to `mobileMode="detail"` |

Threading rules (L510-603): one row per `singleRecipient` (user), one per single group (`groupNames.length===1 && targetIds.length===1`), else a campaign row (`Campanha (N grupos)` for ≥2 groups, otherwise `recipientLabel || "users"`). Rows sorted by newest `lastAt`. Preview text (`lastTitle`/`lastBody`) is the newest message; media counts are summed across the thread; `delivered`/`read`/`failed` are overwritten by every item processed in the newest→oldest loop, so the **oldest** message's counters end up displayed on the thread row.

### 2.6 Detail pane (top → bottom)
| # | Block | Content / classes | Lines |
|---|---|---|---|
| 0 | Empty state | `p-8 text-sm text-muted-foreground`: “Selecione uma conversa para ver os detalhes.” | L1237-1239 |
| 1 | Mobile back | `Button variant="ghost" className="px-0 h-auto"` + `ChevronLeft`: “Voltar para conversas” (only when `isMobile`) | L1243-1250 |
| 2 | Thread header | avatar 36 px + title `text-base font-semibold truncate` + subtitle `text-sm text-muted-foreground truncate`; right block label “Métricas” (`text-xs`), value “{read}/{delivered} lidas” (`text-sm font-medium`), “{n} falhas” (`text-xs text-red-500`) | L1251-1279 |
| 3 | Counters | `flex flex-wrap … text-xs text-muted-foreground`: “{n} mensagens” + “• anexos: N imagens / N vídeos / N arquivos” | L1281-1292 |
| 4 | Delivery map card | `mt-3 rounded-xl border bg-background/60 p-3`; title “Mapa de envios da última mensagem” + `#{notificationId}`; pills `inline-flex … rounded-full border px-3 py-1`: “Enviado N”, “Lido N”, “Falhou N”, “Total N”; scroll `max-h-[260px] overflow-auto space-y-2 pr-1`, up to 40 recipients: name (`text-sm font-medium truncate`), groups joined or “Sem grupo”, status “LIDO”/uppercased status (emerald when read, red when failed), `errorMessage` in red | L1295-1329 |
| 5 | Interactions grid | `mt-3 grid grid-cols-1 lg:grid-cols-[1fr_360px] gap-3`; left hint `text-xs text-muted-foreground`: “Clique em uma mensagem para ver o conteúdo completo e os anexos. As reações são atualizadas em tempo real.”; right card `rounded-xl border bg-background/60 p-3` | L1332-1418 |
| 5a | Reactions | “Interações” + “{n} envios” / “—”; pills `inline-flex items-center gap-2 rounded-full border px-3 py-1` with emoji + summed count, `title={label}`; trailing “total: {n}” | L1337-1362 |
| 5b | Responders | label “Clientes que responderam”; scroll `max-h-[220px]`; empty “Selecione uma conversa.” or “Ainda sem feedback dos clientes.”; rows `rounded-xl border px-3 py-2`: name, email or `@{openId}`, reaction “{emoji} {label}”, `dd/MM/yyyy, HH:mm:ss` timestamp; max 50, newest first | L1364-1415 |
| 6 | Messages list | `flex-1 overflow-auto p-4 space-y-3`; newest first; card `rounded-xl border bg-background p-4` | L1422-1492 |
| 6a | Message card | avatar 36 px, title (`n.title \|\| "Mensagem"`), body `text-sm text-muted-foreground whitespace-pre-wrap mt-1`; right: timestamp + “{read}/{delivered} lidas” + red “• {n} falhas” | L1433-1460 |
| 6b | Attachments | when `attachments ?? media` non-empty: label “Anexos (N) — N img / N vid / N arq”; grid `grid-cols-2 sm:grid-cols-3 gap-2`, first 6 `MediaViewer`; overflow “+N anexos” | L1462-1488 |

### 2.7 Cards / metrics inventory
| Card | Title | Metric label → value | Icon | Actions |
|---|---|---|---|---|
| Enviadas card | “Enviadas” | right: “{total ?? data.length} mensagens” | — | none (contains both panes) |
| Thread row | thread title | “{read}/{delivered} lidas”, media counts, “falhas: N” | initials avatar | select |
| Detail header | thread title | “Métricas” → “{read}/{delivered} lidas”, “{n} falhas” | avatar | back (mobile) |
| Delivery map | “Mapa de envios da última mensagem” | “Enviado/Lido/Falhou/Total N” pills; per-recipient status | — | none |
| Interactions | “Interações” | “{n} envios”; per-reaction counts; “total: N” | emoji | none |
| Responders | “Clientes que responderam” | count not shown | emoji per row | none |
| Message card | message title | “{read}/{delivered} lidas”, “{n} falhas” | avatar | none |
| Cleanup dialog | “Apagar mensagens enviadas” | — | — | ConfirmDanger |
| Composer | “Nova mensagem” | audience summary | `Send`, `BookOpen` | Modelos, attach, send |

### 2.8 Form fields
| # | Field | Label | Placeholder | Type | Required | Validation / helper | Lines |
|---|---|---|---|---|---|---|---|
| 1 | History search | — | “Buscar por título, conteúdo ou destinatário...” | text | — | 300 ms debounce; ≥2 chars sent to backend | L682-687 |
| 2 | Tenant (owner) | — | “Selecionar tenant” | select | implicit (required for owner data) | first tenant auto-selected | L720-733 |
| 3 | Cleanup mode | — | — (default “all”) | select | — | options “🗑 Apagar todas”, “🗓 Apagar por período”, “🔄 Limpeza automática (cron semanal)” | L751-760 |
| 4 | Cleanup from | “De” | — | `date` | required for `range` | ConfirmDanger disabled if from/to empty; runtime toast “Informe o período” | L765-766, L802, L818 |
| 5 | Cleanup to | “Até” | — | `date` | required for `range` | same | L769-770 |
| 6 | Days to keep | “Manter últimos (dias)” | — | `number` min 1 max 3650 | — | default 30; empty coerces to 30 | L777-784 |
| 7 | Target type | “Destinatários” (section) | “Destino” | select | yes (default “Todos”) | “Todos” / “Admins específicos” (owner) or “Usuários específicos” / “Grupos” (non-owner); changing resets selection and opens picker unless “all” | L935-954 |
| 8 | Feedback segment | “Reações do segmento” (non-owner only) | — | select | — | default `generic`; options from `marketing.segmentsCatalog` | L956-964 |
| 9 | Target search | — | “Buscar usuário específico...” / “Buscar grupo específico...” | text | — | filters by name/loginId/email/openId/description/id | L1001-1009 |
| 10 | Target checkbox list | — | — | checkbox rows | at least 1 when not “all” | labels “{name \|\| loginId \|\| Usuário #id}” / “{name \|\| Grupo #id}” | L1022-1035 |
| 11 | Title | “Título” | “Título da mensagem” | text | yes | required for `canSend()`; toast “Preencha título e mensagem” | L1042-1050, L375-385 |
| 12 | Message | — | “Mensagem” | textarea | yes | same; `max-h-32 min-h-10 resize-none` | L1103-1108 |
| 13 | Attachments | “Anexos (N/20)” | — | file uploader (compact) | — | max 20 → toast “Máximo de 20 arquivos por mensagem.”; success toast “Anexo enviado” | L1052-1076, L1084-1100 |
| 14 | Template search | — | “Buscar modelo...” | text | — | filters title/body/segment/category/scope | L922 |

`canSend()` (L375-379): title and content non-empty (trimmed); if `targetType !== "all"`, `targetIds.length > 0`. Send button is disabled while `!canSend()`.

Pre-send confirmation: `window.confirm("Enviar esta mensagem para: {Todos|N grupo(s)|N admin(s)|N usuário(s)}?")` (L387-393). Send payload (L395-405): `{tenantId (owner), title, content, targetType, audience: owner?"admins":"users", targetIds ([] when all), imageUrl: first attachment fileKey||url, attachmentFileKeys, feedbackSegment}`.

Composer template panel (L913-933, toggled by “Modelos”): `rounded-2xl border bg-card p-3 shadow-sm`; header “Modelos de texto” (`text-xs font-medium uppercase tracking-wide`) + helper “Toque em um modelo para preencher a mensagem.” + icon-only X (`h-8 w-8 rounded-full`, no label); search `Input` “Buscar modelo...” (`rounded-xl pl-9`, Search icon); loading “Carregando modelos...”, empty “Nenhum modelo encontrado.”; each template row is a full-width button `rounded-xl border bg-background p-3 text-left hover:bg-muted/60` with title `font-medium`, scope badge `rounded-full border px-2 py-0.5 text-[10px] uppercase`, body `line-clamp-2 whitespace-pre-wrap text-xs`, footer `text-[10px] uppercase` = `{segment} · {category}`. Applying fills title/body (non-owner: also `feedbackSegment` when the template has one), closes the panel and toasts “Modelo aplicado. Você pode editar antes de enviar.”

Prefill shortcut (L291-326): when the composer opens for a non-owner, `sessionStorage["nm_message_prefill"]` `{userId, createdAt}` (written by the Referrals screen) preselects that user if it is younger than 5 minutes and the id exists in `tenant.listMyUsers`; the key is always removed afterwards, and an unknown id toasts “Este usuário não está disponível no seu escopo.”

### 2.9 Buttons / links
| Label | Icon | Position | Enabled / disabled | Dialog / action |
|---|---|---|---|---|
| “Apagar enviadas” | `Trash2` 16 | top bar | always | cleanup dialog |
| “Enviar mensagem” | `Send` 16 | top bar | always | navigate `/messages` + composer |
| Tenant select | — | top bar (owner) | always | — |
| “Modelos” | `BookOpen` 16 | composer header; `variant` secondary when open | always | toggles template panel |
| Back chevron | `ChevronLeft` 20 | composer header; aria-label “Voltar para conversas” | always | `closeComposer()` |
| “Remover destinatário” (title) | `X` 12 | selected chips | always | removes target id |
| “Selecionar destinatários” / “Alterar destinatários” | — | Destinatários card | `targetType !== "all"` | opens picker |
| “Confirmar limpeza” | `Trash2` 16 | cleanup footer, destructive `w-full gap-2` | disabled while pending or range incomplete | opens ConfirmDanger |
| “Cancelar” | — | ConfirmDanger footer (outline) | disabled while confirming | close |
| “Apagar” / “Aguarde...” | — | ConfirmDanger footer (destructive) | enabled only when typed text = “APAGAR” | `notifications.purgeSent` |
| “Remover” | — | attachment preview tile | always | removes attachment |
| Send (icon only) | `Send` 20 | composer footer, `h-11 w-11 rounded-full` | disabled `send.isPending \|\| !canSend()` | submit form → `handleSend` |
| “Voltar para conversas” | `ChevronLeft` 16 | detail header (mobile) | always | `mobileMode="list"` |
| Template card | — | template panel | always | applies title/body (+segment) |
| “Nenhum modelo…” rows | — | — | — | no action |

### 2.10 Dialogs
| Dialog | Title | Body / fields | Buttons |
|---|---|---|---|
| Cleanup (`L737-839`) | “Apagar mensagens enviadas” | mode select; optional De/Até date grid `grid grid-cols-2 gap-2`; optional days number; footer ConfirmDanger | “Confirmar limpeza” → confirm |
| ConfirmDanger (`L790-836`) | “Confirmar limpeza” | description by mode: all “Isso vai apagar TODAS as mensagens enviadas. Não há lixeira e não dá para desfazer.”; range “Isso vai apagar as mensagens enviadas dentro do período selecionado. Não dá para desfazer.”; days “Isso vai apagar mensagens enviadas mais antigas que {N} dias. Não dá para desfazer.”; input placeholder “APAGAR”, helper “Digite APAGAR para confirmar.” | “Cancelar” / “Apagar” (pending “Aguarde...”) |
| Composer (`L842-1125`) | “Nova mensagem” | full-screen modal (100dvh × 100vw, no radius); header subtitle “Todos” / “{n} grupo(s)” / “{n} admin(s)” / “{n} usuário(s)”; template panel, Destinatários card, Título card, attachments preview, hint, sticky footer | Modelos, back, attach, send |
| Media lightbox | — | shared `MediaViewer` | X “Fechar” |

### 2.11 Tables / lists, states
- No `<table>` on this page. Lists: thread rail, delivery map (≤40 rows), responders (≤50 rows), messages.
- Loading states: composer template panel “Carregando modelos...”; target picker “Carregando usuários...” / “Carregando grupos...”. **No loading state** for the thread rail, detail pane, delivery map or interactions — they render empty/previous data while fetching.
- Empty states: “Nenhuma conversa encontrada com os filtros atuais.”; “Selecione uma conversa para ver os detalhes.”; “Nenhum modelo encontrado.”; “Nenhum usuário encontrado.”; “Nenhum grupo encontrado.”; “Selecione uma conversa.”; “Ainda sem feedback dos clientes.”; “Escreva sua mensagem abaixo. O envio, destinatários e anexos continuam usando a mesma lógica do sistema.”
- Error states: **absent** in the UI; outcomes surface only as toasts — failures: “Falha ao limpar”, “Falha ao enviar”, “Este usuário não está disponível no seu escopo.”, “Máximo de 20 arquivos por mensagem.”, “Preencha título e mensagem”, “Selecione pelo menos um destino”, “Informe o período”; successes/neutral: “Mensagem enviada”, “Limpeza executada”, “Modelo aplicado. Você pode editar antes de enviar.”, “Anexo enviado”.
- Row actions: thread row = select; delivery-map row = none; responder row = none; message card = none; attachment tile = “Remover”.

### 2.12 Exact strings (verbatim, for Android string resources)

| Group | Strings |
|---|---|
| Top bar / card | “Buscar por título, conteúdo ou destinatário...”, “Destinos encontrados para iniciar nova conversa”, “grupo”, “admin”, “usuário”, “Selecionar tenant”, “Apagar enviadas”, “Enviar mensagem”, “Enviadas”, “{n} mensagens”, “Conversas” |
| Thread row | “campanha”, “grupo”, “usuário”, “Mensagem”, “{read}/{delivered} lidas”, “• mídia: {n} img / {n} vid / {n} arq”, “• falhas: {n}” |
| Detail | “Voltar para conversas”, “Métricas”, “{n} mensagens”, “• anexos: {n} imagens / {n} vídeos / {n} arquivos”, “Mapa de envios da última mensagem”, “Enviado {n}”, “Lido {n}”, “Falhou {n}”, “Total {n}”, “Sem grupo”, “LIDO”, “Interações”, “{n} envios”, “—”, “total: {n}”, “Clientes que responderam”, “Selecione uma conversa.”, “Ainda sem feedback dos clientes.”, “Clique em uma mensagem para ver o conteúdo completo e os anexos. As reações são atualizadas em tempo real.”, “Anexos ({n}) — {n} img / {n} vid / {n} arq”, “+{n} anexos” |
| List states | “Nenhuma conversa encontrada com os filtros atuais.”, “Selecione uma conversa para ver os detalhes.” |
| Composer | “Nova mensagem”, “Todos”, “{n} grupo(s)”, “{n} admin(s)”, “{n} usuário(s)”, “Modelos”, “Modelos de texto”, “Toque em um modelo para preencher a mensagem.”, “Buscar modelo...”, “Carregando modelos...”, “Nenhum modelo encontrado.”, “Destinatários”, “Destino”, “Admins específicos”, “Usuários específicos”, “Grupos”, “Reações do segmento”, “Selecionar destinatários”, “Alterar destinatários”, “Buscar usuário específico...”, “Buscar grupo específico...”, “Carregando usuários...”, “Nenhum usuário encontrado.”, “Carregando grupos...”, “Nenhum grupo encontrado.”, “Título”, “Título da mensagem”, “Anexos ({n}/20)”, “Remover”, “Escreva sua mensagem abaixo. O envio, destinatários e anexos continuam usando a mesma lógica do sistema.”, “Mensagem”, “Enviar”, “Enviando...”, “Enviar mensagem”, “Enviando mensagem” |
| Cleanup | “Apagar mensagens enviadas”, “🗑 Apagar todas”, “🗓 Apagar por período”, “🔄 Limpeza automática (cron semanal)”, “De”, “Até”, “Manter últimos (dias)”, “Confirmar limpeza”, “Digite APAGAR para confirmar.”, “APAGAR”, “Cancelar”, “Apagar”, “Aguarde...” |
| Toasts / prompts | “Mensagem enviada”, “Falha ao enviar”, “Preencha título e mensagem”, “Selecione pelo menos um destino”, “Modelo aplicado. Você pode editar antes de enviar.”, “Limpeza executada”, “Falha ao limpar”, “Informe o período”, “Anexo enviado”, “Máximo de 20 arquivos por mensagem.”, “Este usuário não está disponível no seu escopo.”, native confirm “Enviar esta mensagem para: {Todos\|N grupo(s)\|N admin(s)\|N usuário(s)}?” |

### 2.13 tRPC procedures
| Procedure | Input | Notes |
|---|---|---|
| `superadmin.listTenants` | — | owner only; auto-select first |
| `notifications.list` | `{limit:100, offset:0, tenantId (owner), search?}` | enabled with user + owner tenant |
| `notifications.feedbackSummary` | `{notificationIds}` | 4 s poll |
| `notifications.deliveryMap` | `{notificationId}` | 4 s poll |
| `notifications.feedbackResponders` | `{notificationIds, limitPerNotification:50}` | 4 s poll |
| `notifications.send` | payload §2.8 | composer submit |
| `notifications.purgeSent` | `{tenantId, mode:"all" \| "range" (from,to) \| "older_than_days" (days)}` | cleanup |
| `marketing.segmentsCatalog` | — | non-owner segment select |
| `marketing.list` | — | templates, enabled when composer open |
| `superadmin.listAdmins` | — | owner target picker + quick search |
| `superadmin.listGroupsByTenant` | `{tenantId}` | owner groups (picker/quick) |
| `tenant.listMyUsers` | — | non-owner targets |
| `groups.list` | `{limit:200}` | non-owner groups |
| `upload.getFileUrl` (via `MediaViewer`) | `{fileKey}` | media resolution |
| File upload procedures (via `FileUploader`) | — | attachment upload |

### 2.14 Responsive differences
- `p-4` → `sm:p-8`; top bar column → row at `sm:`.
- Two-pane grid collapses at `md:`; mobile uses an explicit `list`/`detail` mode with `hidden md:block` / `hidden md:flex`, so only one pane is visible under 768 px.
- Mobile detail header gains “Voltar para conversas”.
- Composer header title `text-base sm:text-lg`; body `p-4 sm:p-5`; footer `p-3 sm:p-4`.
- Attachments preview `grid-cols-2 sm:grid-cols-3`; message attachments `grid-cols-2 sm:grid-cols-3`.
- Interactions grid `grid-cols-1 lg:grid-cols-[1fr_360px]` (hint above card until 1024 px).
- Cleanup dialog `sm:max-w-lg`.

### 2.15 Media handling
- Composer attachments: `MediaViewer` per file (image preview / video player) + “Remover”; counter “Anexos (N/20)”; first attachment is also sent as `imageUrl`.
- Message attachments: up to 6 previews (`MediaViewer`) + “+N anexos” text; no per-file filename, download or open-in-new-tab.
- No audio player anywhere (audio attachments fall into `fileCount` and are previewed as images — known PWA limitation).

---

## 3. Page C — `History`

### 3.1 Route and authorized profiles
| Item | Value |
|---|---|
| Route | `/history` → `ProtectedRoute component={History} requireAdmin` (App.tsx L205) |
| Allowed | Any `isAdmin` (owner, reseller, tenant admin); non-admin → `/my-notifications` |
| Shell | `DashboardLayout`; root `p-8` (no responsive variant, L25) |
| Tenant scope | Comes from the backend session (`notifications.list` with only `{limit, offset}`); no tenant picker. |

### 3.2 Title / subtitle
- `<h1 className="text-4xl font-bold text-foreground mono mb-2">HISTÓRICO</h1>` (L27) — heading level 1, fixed 36 px, monospace.
- Divider `<div className="h-1 w-32 bg-primary">` (L28).
- Subtitle `<p className="text-muted-foreground mt-4">Últimas notificações enviadas (por tenant).</p>` (L29-31).

### 3.3 Section order
| # | Section | Classes | Lines |
|---|---|---|---|
| 0 | Container | `p-8` | L25 |
| 1 | Header block | `mb-8` (title + divider + subtitle) | L26-32 |
| 2 | Card | `brutalist-card p-6` | L34 |
| 2a | Toolbar | `flex items-center justify-between gap-3 mb-4`; left status text, right pager | L35-59 |
| 2b | List | `space-y-3`; rows `border border-border bg-background/40 p-4` | L61-86 |

Single column at all breakpoints — **no responsive grid/visibility classes**.

### 3.4 Toolbar
| Element | Spec |
|---|---|
| Status text | `text-sm text-muted-foreground`: “Carregando…” while loading, else “Total: {total}”; appends “ • Erro ao carregar” on error |
| “Anterior” | `Button variant="secondary"`, disabled `page <= 0` |
| Page indicator | `text-xs text-muted-foreground`: “Página {page+1} / {totalPages}” (`totalPages = max(1, ceil(total/20))`) |
| “Próxima” | `variant="secondary"`, disabled `page+1 >= totalPages` |

### 3.5 Row (card) anatomy
| Part | Spec |
|---|---|
| Title | `font-bold` (`n.title`) |
| Meta line | `text-xs text-muted-foreground mt-1`: `formatDateTime(createdAt)` + “ • Agendada” if `isScheduled` + “ • {PRIORITY}” uppercased if `priority` |
| ID | `text-xs text-muted-foreground`: “#{n.id}” |
| Body | `text-sm text-muted-foreground mt-3 line-clamp-3` (only if `content`) |

`formatDateTime` = `toLocaleString()` (browser locale, not forced pt-BR), “-” when missing/invalid (L6-11).

### 3.6 Buttons
| Label | Icon | Position | Disabled | Action |
|---|---|---|---|---|
| “Anterior” | none | toolbar right | `page <= 0` | `page-1` |
| “Próxima” | none | toolbar right | `page+1 >= totalPages` | `page+1` |

No row actions, no links, no dialogs, no filters, no search, no export (all **absent**).

### 3.7 Lists / states
| State | Text |
|---|---|
| Loading | “Carregando…” (toolbar only; list stays empty) |
| Empty | `text-muted-foreground text-center py-8` “Nenhuma notificação ainda.” |
| Error | toolbar suffix “ • Erro ao carregar”; no retry control |
| Success | none |

### 3.8 tRPC
`notifications.list` `{limit: 20, offset: page*20}` (L17-18).

### 3.9 Responsive / media
- No responsive classes; `p-8` and `text-4xl` at every width.
- Media/attachments: **absent** (no images, icons or attachment display).
- No metrics beyond `Total:` and page counter.

---

## 4. Page D — `Logs`

### 4.1 Route and authorized profiles
| Item | Value |
|---|---|
| Route | `/logs` → `ProtectedRoute component={Logs} requireAdmin` (App.tsx L206) |
| Allowed | Any `isAdmin`; non-admin → `/my-notifications` |
| Shell | `DashboardLayout`; root `p-4 md:p-8 space-y-6` (L143) |

### 4.2 Title / subtitle
- `<h1 className="text-3xl md:text-4xl font-bold text-foreground mono mb-2">CENTRAL DE LOGS</h1>` (L145), level 1.
- Divider `<div className="h-1 w-32 bg-primary" />` (L146).
- Subtitle `<p className="text-muted-foreground mt-4">Diagnóstico do aplicativo, push, rede e auditoria do tenant. Dados sensíveis são ocultados automaticamente.</p>` (L147-149).

### 4.3 Section order
| # | Section | Classes | Lines |
|---|---|---|---|
| 0 | Container | `p-4 md:p-8 space-y-6` | L143 |
| 1 | Header | title + divider + subtitle | L144-150 |
| 2 | Mode tabs | `flex flex-wrap gap-2` — “Diagnóstico técnico”, “Auditoria do tenant” | L152-159 |
| 3 | Diagnostics: card 1 | `brutalist-card p-5 md:p-6 space-y-4` | L163 |
| 3a | Card 1 header | `flex flex-col md:flex-row md:items-center md:justify-between gap-3` (h2 + paragraph left, 5 action buttons right `flex flex-wrap gap-2`) | L164-198 |
| 3b | Snapshot tiles | `grid sm:grid-cols-2 lg:grid-cols-4 gap-3`, tile `border-2 border-border p-4` | L200-222 |
| 3c | Snapshot empty prompt | `border-2 border-dashed border-border p-5 text-sm text-muted-foreground` | L223-227 |
| 3d | Detail grid | `grid lg:grid-cols-2 gap-4`: “CLIENTE E SERVICE WORKER”, “BACKEND E SUPABASE” | L229-274 |
| 4 | Diagnostics: card 2 | `brutalist-card p-5 md:p-6` | L277 |
| 4a | Card 2 header | `flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3 mb-4` (h2 + count paragraph, 4 filter buttons) | L278-290 |
| 4b | Event list | `space-y-2 max-h-[620px] overflow-auto`; item `border-2 border-border p-3 text-sm` | L292-313 |
| 5 | Audit card (mode=audit) | `brutalist-card p-6` | L317 |
| 5a | Toolbar | `flex items-center justify-between gap-3 mb-4` | L318-329 |
| 5b | Table | `overflow-x-auto` → `table.w-full.text-sm` | L331-347 |

### 4.4 Diagnostics — card 1
- h2 `text-xl font-bold` “Rastreamento do NotifiqueMe”; paragraph `text-sm text-muted-foreground` “Registra erros JavaScript, promessas, tRPC, HTTP, Service Worker, perda de rede e falhas React neste dispositivo.”
- Action buttons (all disabled when `running` except “Copiar”/“Baixar relatório”/“Limpar”):

| Label | Icon | Variant | Disabled | Action |
|---|---|---|---|---|
| “Diagnosticar push” / “Executando...” | `Play` 16 | default | `running` | `runSystemDiagnostics()` + `push.diagnostics` |
| “Testar push real” | `Activity` 16 | secondary | `running` | `push.test` |
| “Copiar” | `Clipboard` 16 | outline | never | clipboard JSON (endpoint redacted) |
| “Baixar relatório” | `Download` 16 | outline | never | `downloadDiagnosticReport(snapshot)` |
| “Limpar” | `Trash2` 16 | destructive | never | `clearDiagnosticLogs()` + reset state + toast “Logs locais apagados” |

Snapshot tiles (`sm:2`, `lg:4` columns):

| Tile label | Value | Sub-line |
|---|---|---|
| “Servidor /healthz” | `OK` / `FALHA` (`font-bold`) | “HTTP {status ?? "-"} • {elapsedMs ?? "-"}ms” |
| “Push” | “ATIVO” if `subscriptions>0` else “SEM SUBSCRIPTION” | “Permissão: {permission}” |
| “Service Worker” | “{activeWorkers} ativo(s)” | “{registrations} registro(s) • controller {sim/não}” |
| “Aplicativo” | “ONLINE” / “OFFLINE” | “PWA: {instalado/navegador}” |

Empty prompt: “Clique em **Executar diagnóstico** após ativar as notificações, após recarregar e também quando ocorrer uma falha.” (`<strong>` on “Executar diagnóstico”; the actual button is named “Diagnosticar push” — label mismatch to preserve or fix in Compose).

Detail cards:

| Card | Rows / content |
|---|---|
| “CLIENTE E SERVICE WORKER” (h3 `font-bold`) | `grid grid-cols-2 gap-2`: Permissão / Subscription local (SIM/NÃO) / Worker ativo (SIM/NÃO) / Controller (SIM/NÃO) / Eventos persistidos (count). Events box `max-h-48 overflow-auto border border-border p-2 text-xs`: time + type per row, newest first; empty “Nenhum evento persistido pelo Service Worker ainda.” |
| “BACKEND E SUPABASE” (h3 `font-bold`) | Autenticado (SIM/NÃO), VAPID configurado (SIM/NÃO), Subscriptions no banco (n), Endpoint deste aparelho (CONFIRMADO/NÃO ENCONTRADO), Tenant (id or “-”), Verificado em (datetime). Empty “Execute o diagnóstico para consultar o backend.”; last test box “Último teste: ENVIADO/FALHOU” + “enviados {sent} / {total} • expirados removidos {expiredRemoved}” |

### 4.5 Diagnostics — card 2 (“Eventos capturados”)
- h2 “Eventos capturados”; paragraph “Últimos {clientLogs.length} eventos armazenados somente neste dispositivo.”
- Filters `Button size="sm"` variant default when active else outline: “Todos”, “ERROR”, “WARN”, “INFO” (values `all|error|warn|info`).
- Event item: `Badge` (`destructive` error / `secondary` warn / `outline` info) with uppercased level; source `font-semibold`; datetime `text-xs text-muted-foreground`; path `text-xs … break-all`; message `mt-2 break-words`; optional `<details>` “Detalhes técnicos” with `pre` JSON (`bg-muted`, whitespace-pre-wrap).
- Empty: “Nenhum evento neste filtro.” (`text-center py-8`).

### 4.6 Audit mode
| Element | Spec |
|---|---|
| Status text | “Carregando…” or “Total: {total}” + “ • Erro ao carregar” |
| Refresh | icon-only `Button size="sm" variant="outline"` with `RefreshCw` 16 (no aria-label) |
| Pager | “Anterior” (disabled `page<=0`), “Página {page+1} / {totalPages}”, “Próxima” (disabled last page); `limit = 50` |
| Table columns | “Quando” · “Ação” · “Entidade” · “IDs” · “Detalhes” (headers `py-2 pr-3`, last no pr) |
| “Quando” | `formatDateTime(l.createdAt)`, `whitespace-nowrap text-muted-foreground` |
| “Ação” | `font-semibold` |
| “Entidade” | `l.entityType ?? "-"` |
| “IDs” | stacked lines “log#{id}”, “ent#{entityId}”, “user#{userId}”, “admin#{createdByAdminId}” (each only if present), `whitespace-nowrap` |
| “Detalhes” | `line-clamp-3`, `l.details ?? "-"` |
| Row actions | none |
| Empty | “Nenhum log ainda.” (`text-center py-8`) |

### 4.7 Form fields
None (no inputs, no selects; only buttons). **absent**

### 4.8 Dialogs
None on this page. **absent** (no modal/sheet; copy/download happen directly).

### 4.9 Exact strings
- Loading: “Carregando…”, “Executando...”
- Empty: “Nenhum evento neste filtro.”, “Nenhum log ainda.”, “Nenhum evento persistido pelo Service Worker ainda.”, “Execute o diagnóstico para consultar o backend.”, “Clique em Executar diagnóstico após ativar as notificações, após recarregar e também quando ocorrer uma falha.”
- Errors: “Falha ao executar diagnóstico”, “Falha ao executar teste push”, “Não foi possível copiar. Use Baixar relatório.”, “Falha no teste de push”
- Success: “Diagnóstico push concluído: cliente e servidor sincronizados”, “Diagnóstico concluído com pontos de atenção” (warning), “Push de teste enviado para {sent}/{total} subscription(s)”, “Relatório copiado”, “Logs locais apagados”
- Persisted log messages: “Subscription local confirmada no backend” / “Subscription local não foi confirmada no backend” (source `push-server`), “Falha ao consultar diagnóstico do backend”, “Teste push enviado pelo backend” / “Teste push falhou no backend” (source `push-test`), “Falha ao executar diagnóstico” (source `diagnostics-ui`), “Falha ao executar teste push”.
- Labels: “OK”/“FALHA”, “ATIVO”/“SEM SUBSCRIPTION”, “ONLINE”/“OFFLINE”, “instalado”/“navegador”, “SIM”/“NÃO”, “CONFIRMADO”/“NÃO ENCONTRADO”, “ENVIADO”/“FALHOU”, “Detalhes técnicos”, “Último teste:”.

### 4.10 tRPC procedures
| Procedure | Input | When |
|---|---|---|
| `tenant.listLogs` | `{limit:50, offset: page*50}` | `enabled: mode === "audit"` |
| `push.diagnostics` | `{endpoint: snapshot.push.rawEndpoint \|\| undefined}` | “Diagnosticar push” |
| `push.test` | — | “Testar push real” |

### 4.11 Responsive differences
- `p-4` → `md:p-8`; h1 `text-3xl` → `md:text-4xl`.
- Card padding `p-5` → `md:p-6`.
- Card 1 header column → `md:flex-row`.
- Snapshot tiles 1 → `sm:2` → `lg:4`.
- Detail grid 1 → `lg:2`.
- Card 2 header column → `sm:flex-row`.
- Audit table scrolls horizontally (`overflow-x-auto`); no card/stacked variant on mobile.

### 4.12 Media handling
**absent** — no images/video/audio/attachments; only lucide icons and a `Badge`.

---

## 5. Cross-page summary for Compose

| Concern | Page A `/my-notifications` | Page B `/messages` + `/conversations` | Page C `/history` | Page D `/logs` |
|---|---|---|---|---|
| Shell | none (own `max-w-4xl`) | DashboardLayout | DashboardLayout | DashboardLayout |
| Visible H1 | absent | absent | “HISTÓRICO” | “CENTRAL DE LOGS” |
| Primary list | message cards | thread rail + detail | flat notification cards | events / audit table |
| Filters | unread/all pills | global search + tenant | none | mode tabs + level pills |
| Mutations | mark read, mark all, feedback, invite, clear all | send, purge sent | none | push diagnostics/test, clear local logs |
| Dialog count | 4 (attachments, menu, delete-all, iOS help) + lightbox | 3 (cleanup, confirm-danger, composer) + lightbox | 0 | 0 |
| Pagination | “Carregar mais mensagens” (+20, offset 0) | fixed 100 (no pager) | page size 20 | page size 50 |
| Polling | inbox 15 s | feedback/delivery 4 s | none | none |
| Media | image/video + attachments grid | image/video previews (≤6) | none | none |
| Error UI | toasts only | toasts only | inline “ • Erro ao carregar” | inline “ • Erro ao carregar” + toasts |

### Compose mapping notes (derived, non-inventive)
- A: `Scaffold` → `Column` with `LazyColumn` (maxHeight `70.dp*…` ≈ 70 vh) → chat-bubble `Card` with `Modifier.clickable` + `LaunchedEffect` visibility (Compose has no IntersectionObserver; replicate the “60 % visible for 700 ms” rule via `LazyListState.layoutInfo`).
- A “Menu” is a `ModalBottomSheet`-style `Dialog` with `max-w-md`; toggles must persist `sound`/`vibrate` (defaults true).
- B: phone layout must implement the two explicit modes (`list` / `detail`) below 768 dp and the two-pane `340 dp + 1fr` grid above; thread color accents and type pills are part of the information design.
- B composer is a full-screen route (`h-100dvh`, no rounded corners) — in Compose use a full-screen `Dialog`/`NavHost` destination, not an `AlertDialog`.
- C/D are simple: header + card + pager; D additionally has a tab switch and a 5-column table (needs horizontal scroll or stacked rows on phones).

### Known PWA gaps to decide before native parity
1. No audio playback component (audio attachments render as broken images in `MediaViewer`).
2. No inbox error state (A), no send/history error state (B/C beyond toasts).
3. `formatDateTime` in C/D uses the browser locale (`toLocaleString()`), while A/B use `pt-BR` explicitly — pick `pt-BR` in Compose.
4. A’s “Carregar mais mensagens” grows `limit` with `offset: 0` (re-fetch, not append) — Compose can paginate properly, but the visible behavior is “load more”.
5. `Logs` empty prompt names a button “Executar diagnóstico” that does not exist (real label “Diagnosticar push”).
