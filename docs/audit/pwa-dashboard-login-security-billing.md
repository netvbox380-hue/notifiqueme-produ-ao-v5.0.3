# PWA UI Inventory — Dashboard, Login, Security, Subscription

Audit date: 2026-12-13 · Branch: `main` · Purpose: exact UI/behavior spec for a native Android Jetpack Compose port.

## 0. Scope, sources and conventions

Full reads (line references are to these files unless stated otherwise):

| File | Lines | Role |
|---|---|---|
| `client/src/pages/Login.tsx` | 1–23 | Public login + device-authorization screen |
| `client/src/pages/Dashboard.tsx` | 1–279 | Admin/owner dashboard |
| `client/src/pages/Security.tsx` | 1–28 | Device/key management |
| `client/src/pages/Subscription.tsx` | 1–332 | Plan, billing, white-label |
| `client/src/components/DashboardLayout.tsx` | 1–406 | Shell (already known, summarized in §1 for completeness) |

Supplementary minimal lookups (not full reads): route table and `ProtectedRoute` guard in `client/src/App.tsx` (lines 36–79, 175, 188, 208, 214) and the two custom utility classes in `client/src/index.css` (lines 83–85, 128–132).

Conventions used below:

- Tailwind breakpoints referenced by class only: `sm` ≥640dp, `md` ≥768dp, `lg` ≥1024dp. Base classes = phone.
- `mono` = `.mono { font-family: 'JetBrains Mono', monospace; }` (`index.css:83`).
- `brutalist-card` = `background: var(--card); border: 2px solid var(--border); box-shadow: 4px 4px 0 0 oklch(0.2 0 0);` (`index.css:128`). In Compose: 2dp border + hard offset shadow (no blur), zero corner radius.
- The app is entirely square-cornered except `Login` (`rounded-2xl`) and a few `rounded-md`/`rounded-sm` shell elements.
- No page in scope uses a Dialog/Modal/Sheet, a confirmation prompt, or a `<table>`. All lists are `<div>` rows. "absent" below means the element genuinely does not exist in code.

### Authorization model (as observable in code)

`ProtectedRoute` (`App.tsx:36–79`) behavior:

1. `status === "unavailable"` or `"restricted"` → full-screen status panel (title "Acesso restrito" / "Serviço temporariamente indisponível", buttons "Tentar novamente", "Sair").
2. `loading` → centered text "Carregando...".
3. not authenticated → `<Redirect to="/login" />`.
4. `requireAdmin && !isAdmin` → `<Redirect to="/my-notifications" />`.
5. `requireOwner && !isOwner` → `<Redirect to="/dashboard" />`; `requireUser` → `/superadmin` for owner/reseller, else `/dashboard`.

| Page | Route | Guard | Authorized profiles (as rendered) |
|---|---|---|---|
| Login | `/login` | none (public) | anonymous; authenticated users are pushed away by an effect (§2.1) |
| Dashboard | `/dashboard` | `requireAdmin` (`App.tsx:188`) | `isAdmin` incl. `isOwner`; owner gets the owner variant (`isOwner` branch, `Dashboard.tsx:26,38`) |
| Security | `/security` | `requireAdmin` (`App.tsx:208`) | `isAdmin` (owner included); no role-specific branch |
| Subscription | `/subscription` | `requireAdmin` (`App.tsx:214`) | `isAdmin`; `subscription.isSuperAdmin` toggles the owner view |

Exact role→landing mapping after login (`Login.tsx:16`): `user` → `/my-notifications`; `owner`/`reseller` → `/superadmin`; `admin` → `/my-notifications` if `notifications.inboxCount.count > 0`, else `/dashboard`.

---

## 1. Shared shell — `DashboardLayout.tsx` (reference)

Used by Dashboard, Security, Subscription. **Not** used by Login.

### 1.1 Structure (lines 281–404)

`SidebarProvider defaultOpen className="w-full"` → `Sidebar` → `SidebarInset` → mobile header (`md:hidden`) → `<main className="w-full flex-1 overflow-x-hidden p-3 md:p-6">`.

| Region | Classes | Content |
|---|---|---|
| Sidebar (l.284) | `bg-sidebar border-sidebar-border h-dvh md:h-auto` | off-canvas drawer on mobile (Sheet), fixed panel on desktop |
| Sidebar header (l.285–314) | `border-b-2 border-sidebar-border p-4`; inner `px-2 py-2` | optional brand color bar `mb-3 h-1.5 w-20 rounded-sm` (inline `backgroundColor`); logo `h-12 w-12 rounded-md border-2 border-border object-cover bg-background` (`/icon-512.png` fallback, hides itself `onError`); brand `h1 truncate text-xl font-bold mono`; panel label `text-xs text-muted-foreground mt-1` = "Super Admin Panel" / "Reseller Panel" / "Admin Panel"; RoleBadge |
| RoleBadge (l.53–80) | OWNER: `mt-2 px-2 py-0.5 text-xs bg-primary text-primary-foreground font-bold` + Crown `w-3 h-3`; REVENDA: `bg-muted text-muted-foreground border border-border` + ShieldCheck; ADMIN: `bg-secondary text-secondary-foreground border border-border`; USER: `bg-muted` | texts "OWNER", "REVENDA", "ADMIN", "USER" |
| Nav (l.316–318, 93–130) | content `min-h-0 flex-1 overflow-y-auto p-2`; menu `p-2`; item `h-11 border-2 border-transparent`; active `bg-sidebar-primary text-sidebar-primary-foreground border-sidebar-primary`; idle `hover:border-sidebar-border hover:bg-sidebar-accent`; owner-only adds `font-semibold text-primary` + Crown `w-3 h-3 ml-auto` | icon `w-5 h-5`, label `font-medium` |
| Footer (l.320–361) | `shrink-0 border-t-2 border-sidebar-border p-4 pb-[max(1rem,env(safe-area-inset-bottom))]` | name `text-sm font-medium mono` (fallback "Usuário"); email `text-xs truncate`; role `text-xs text-primary font-bold uppercase mt-1` (fallback "user"); support box `rounded-md border-2 border-border p-3` with caption `text-[11px] font-bold uppercase tracking-wide` "Suporte" and `wa.me/<digits>` link `Phone h-4 w-4` + number + `ExternalLink h-3.5 w-3.5 opacity-70`; `InstallAppButton`; logout `Button variant=outline w-full justify-start gap-3 border-2` "Sair" + `LogOut w-4 h-4` |
| Mobile top bar (l.365–397) | `sticky top-0 z-20 flex items-center gap-2 border-b bg-background/80 backdrop-blur p-3 md:hidden` | `SidebarTrigger`; logo `h-8 w-8 rounded-md border`; brand `text-sm font-bold truncate`; email `text-[11px] truncate`; "Sair" `variant=outline size=sm border-2 border-border` |

### 1.2 Nav items (l.255–279)

Base: Dashboard `/dashboard` (LayoutDashboard) · Usuários `/users` (Users) · Grupos `/groups` (UsersRound) · Mensagens `/messages` (Send) · Conversas `/conversations` (MessageCircle) · Central de Marketing `/marketing` (Megaphone) · Indicações `/referrals` (Gift; hidden for owner/reseller) · Agendamentos `/schedule` (Calendar; only if `subscription.limits.scheduling`) · Histórico `/history` (Clock; only if `subscription.limits.deliveryReports`) · Logs `/logs` (FileText) · Plano & Cobrança `/subscription` (ShieldCheck) · Segurança `/security` (ShieldAlert).

Owner appends "Área do Dono" `/superadmin` (ShieldAlert, Crown). Reseller replaces everything with "Área da Revenda" `/superadmin` + "Admins dos Clientes" `/users`.

### 1.3 Shell-side behavior

- `tenant.getSubscription` query enabled when `userData` (l.176–179); brand fallback "NOTIFIQUE-ME" (l.180).
- `notifications.inboxCount` polled every 30 s, `refetchOnWindowFocus`, `staleTime 10_000`; drives OS app badge (`navigator.setAppBadge` / SW message `SET_BADGE`) (l.137–171, 192–210).
- Non-owner admin with unread inbox is force-redirected to `/my-notifications` once per session (`sessionStorage nm_admin_inbox_redirected`) (l.217–239).
- Logout: toast "Logout realizado com sucesso" then `window.location.href = "/login"`; failure toast "Erro ao fazer logout" (l.241–253).

---

## 2. Login — `/login`

File: `client/src/pages/Login.tsx` (23 lines, one JSX expression, l.19–22). No shell, no sidebar, no footer.

### 2.1 Route / profile / behavior

- Route `/login`, public (`App.tsx:175`). Two mutually exclusive modes in the **same card**, switched by state `challenge` (l.20): `challenge === null` → credentials form; `challenge !== null` → device authorization form. This is not a dialog; the card content is replaced.
- Redirect effect (l.16) — runs while on Login: `role === "user"` → `/my-notifications`; `owner|reseller` → `/superadmin`; `admin` → waits for `inboxCount` to finish, then `/my-notifications` if `count > 0` else `/dashboard`.
- Background query: `notifications.inboxCount` — `enabled: isAuthenticated && userData?.role === "admin"`, `retry: false` (l.13).
- `loginId` is normalized on submit: `loginId.trim().toLowerCase()` (l.15).

### 2.2 Layout

| Level | Element | Classes (exact) |
|---|---|---|
| 1 | Page root (l.19) | `min-h-screen flex items-center justify-center p-6 bg-background` |
| 2 | Card (l.19) | `w-full max-w-md border border-border rounded-2xl p-6 sm:p-8 bg-card shadow-sm` |

Single column at every breakpoint; only the card padding changes (`p-6` → `sm:p-8`). No scroll container, no grid, no max-height.

### 2.3 Mode A — credentials (`!challenge`, l.20)

| Element | Text / classes | Notes |
|---|---|---|
| Title | `h1` "Entrar" — `text-2xl font-semibold mb-1` | heading level 1 |
| Subtitle | `p` "Use seu usuário e senha." — `text-sm text-muted-foreground mb-6` | |
| Form | `form` `space-y-4` | |

| # | Label | Icon | Input type | Placeholder | Required | autocomplete | Validation / helper |
|---|---|---|---|---|---|---|---|
| 1 | "Usuário ou e-mail" (`Label htmlFor="loginId" className="flex gap-2"`) | `UserIcon w-4 h-4` | text (default) | absent | absent (no `required`) | `username` | absent |
| 2 | "Senha" (`htmlFor="password"`, `flex gap-2`) | `KeyRound w-4 h-4` | `password` | absent | absent | `current-password` | absent |

Buttons: one — `Button className="w-full"`, label `Entrando...` while `loading` else `Entrar`, `disabled={loading}`. No "forgot password" link, no sign-up link, no "remember me": absent.

Submit (l.17): `login({ loginId, password })`.
- `requiresDeviceAuthorization` truthy → `setChallenge(r.challengeToken)`, `setIssuedKey(r.authorizationKey || null)`, prefills key field with `r.authorizationKey`, toast **info** `r.message` (server-supplied string).
- else → toast success "Login realizado".
- catch → toast error `err.message || err.data.message || "Erro ao entrar"` (l.10), then clears the password field.

### 2.4 Mode B — device authorization (`challenge`, l.21)

| Element | Exact text | Classes |
|---|---|---|
| Title | "Autorizar aparelho" + `ShieldCheck` icon | `h1 text-2xl font-semibold flex gap-2` |
| Subtitle | "Este aparelho ainda não foi autorizado." | `text-sm text-muted-foreground mt-2 mb-4` |
| Issued-key panel (only if `authorizationKey` returned) | caption "Sua chave de autorização" | outer `p-4 border-2 border-primary mb-4`; caption `text-xs uppercase font-bold` |
| | key value | `text-xl font-mono font-bold mt-1` |
| | button "Copiar" + `Copy w-4 h-4 mr-2` | `Button type="button" variant="outline" mt-2`; clipboard write + toast "Chave copiada" |
| | helper "Guarde esta chave. Ela será pedida em cada aparelho novo." | `text-xs mt-2` |

Form fields (`form` `space-y-4`):

| # | Label | Input | Behavior | Helper |
|---|---|---|---|---|
| 1 | "Chave de autorização" (no `htmlFor`) | text, `autoComplete="one-time-code"` | every keystroke upper-cased (`toUpperCase()`); prefilled with issued key | absent |
| 2 | "Nome deste aparelho (opcional)" | text, placeholder "Celular pessoal" | optional; empty → `undefined` sent | absent |

Button: `Button className="w-full"`, label "Autorizar e entrar", `disabled={loading}`. No back/cancel button — the user cannot return to the credentials form without reloading (absent).

Submit (l.18): `authorizeDevice({ challengeToken, authorizationKey: key, deviceName: deviceName || undefined })` → success toast "Aparelho autorizado"; failure toast via `msg()`.

`login` / `authorizeDevice` come from `useAuth()` (AuthContext), not direct tRPC calls.

### 2.5 Login strings

| Type | String |
|---|---|
| Loading | "Entrando..." (button label) |
| Empty | absent |
| Error | "Erro ao entrar" (fallback), otherwise backend message |
| Success | "Login realizado", "Aparelho autorizado", "Chave copiada" |
| Info | `r.message` from server (challenge created) |

---

## 3. Dashboard — `/dashboard`

File: `client/src/pages/Dashboard.tsx`. Wrapped in `DashboardLayout` (l.103).

### 3.1 Route / profile

`requireAdmin` (`App.tsx:188`). Owner (`isOwner`) renders a 4-card owner set and an extra banner; any other admin (and reseller, since `isOwner === false`) renders the tenant set. `userData` from `useAuth()`.

### 3.2 Layout & section order (l.104–276)

| # | Section | Line | Desktop (md/lg) | Mobile (base) |
|---|---|---|---|---|
| 0 | Page container | 104 | `p-8` — **no** responsive variant, so it stacks on shell `p-3 md:p-6` (24dp + 32dp inset) | same `p-8` |
| 1 | Header | 106–123 | `mb-8`; h1 `text-4xl` | identical |
| 2 | Owner banner (owner only) | 126–133 | `mb-6 p-4 bg-primary/10 border-2 border-primary` | identical, full width |
| 3 | Subscription strip (non-owner + subscription loaded) | 136–153 | `mb-6 p-4 bg-secondary border-2 border-border`; inner `flex justify-between items-center` | same flex, may squeeze on narrow screens (no wrap class) |
| 4 | Stats grid | 156–177 | `grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-6` | 1 column |
| 5 | Quick actions | 180–248 | wrapper `mt-8`; grid `grid-cols-1 md:grid-cols-3 gap-4` | 1 column |
| 6 | Account info | 251–275 | wrapper `mt-8`; card `brutalist-card p-6`; grid `grid-cols-2 md:grid-cols-4 gap-4` | **2 columns** |

No max-width constraint anywhere (content stretches full width).

### 3.3 Header (l.106–123)

- `h1` "DASHBOARD" — `text-4xl font-bold text-foreground mono mb-2` (uppercase comes from the literal string, not a class).
- Accent bar: `div h-1 w-32 bg-primary` (l.108).
- Subtitle `p text-muted-foreground mt-4`:
  - owner: `Bem-vindo, ` + `span text-primary font-bold` "Super Admin" + `! Você tem acesso total ao sistema.`
  - non-owner: `Bem-vindo, ` + `span text-primary font-bold` `{userData?.name || "Admin"}` + `! Marca/Tenant: {displayBrandName}` where `displayBrandName = subscription.branding.brandName || subscription.name || "N/A"` (l.17).

### 3.4 Owner banner (l.126–133)

`p text-sm` containing `span font-bold` "👑 Modo Super Admin:" then " Você pode gerenciar todos os tenants, criar novos clientes e administradores."

### 3.5 Subscription strip — non-owner only (l.136–153)

| Element | Text | Classes |
|---|---|---|
| Plan | "Plano: " + `span text-primary uppercase` `{subscription.plan}` | `p text-sm font-bold` |
| Status | "Status: {subscription.status}" | `p text-xs text-muted-foreground` |
| Support (conditional) | "Suporte: {displaySupportPhone}" where `= branding.supportPhone || ""` | `p text-xs text-muted-foreground` |
| Expiry warning (only `daysRemaining !== undefined && < 30`) | "⚠️ {daysRemaining} dias restantes" | `p text-sm text-destructive font-bold`, right-aligned by the parent flex |

### 3.6 Stat cards (l.38–100, 156–177)

Card: `brutalist-card p-6 hover:translate-x-1 hover:translate-y-1 transition-transform duration-150`. Icon row `flex items-start justify-between mb-4`; icon box `p-3 bg-background border-2 border-border {color}`; icon `w-6 h-6`. Title `p text-sm text-muted-foreground mb-1`; value `p text-3xl font-bold text-foreground mono`; subtitle `p text-xs text-muted-foreground mt-2`. No buttons, no links, no drill-down.

Owner set (`isOwner`), values from `superadmin.getStats` with `|| 0` fallback:

| Order | Title | Icon | Color | Value | Subtitle |
|---|---|---|---|---|---|
| 1 | Total de Clientes | Building2 | `text-chart-1` | `totalTenants` | Tenants ativos |
| 2 | Total de Usuários | Users | `text-chart-2` | `totalUsers` | Em todos os tenants |
| 3 | Notificações Enviadas | **Bell and Send** (both rendered; `Dashboard.tsx:57–59`) | `text-primary` | `totalNotifications` | Total no sistema |
| 4 | Seu Papel | ShieldCheck | `text-chart-3` | literal "OWNER" | Super Administrador |

Tenant set (non-owner), from `tenant.getStats`:

| Order | Title | Icon | Color | Value | Subtitle |
|---|---|---|---|---|---|
| 1 | Usuários do Tenant | Users | `text-chart-2` | `tenantStats.users \|\| 0` | Usuários ativos |
| 2 | Notificações Enviadas | **Bell and Send** | `text-primary` | `tenantStats.notifications \|\| 0` | Total enviadas |
| 3 | Agendamentos | Clock | `text-chart-3` | `tenantStats.pendingSchedules \|\| 0` | Pendentes de envio |
| 4 | Taxa de Leitura | CheckCircle2 | `text-chart-2` | `` `${tenantStats.readRate \|\| 0}%` `` | Mensagens lidas |

Value formatting: raw integers, no thousands separators; percentage appended for the read rate. No loading skeleton, no error text — unloaded values simply render `0` (or `"N/A"` in the header).

### 3.7 Quick actions (l.180–248)

`h2` "AÇÕES RÁPIDAS" — `text-2xl font-bold text-foreground mono mb-4`. Each item is a wouter `<Link>` styled as `brutalist-card p-4 hover:bg-secondary transition-colors cursor-pointer`, icon `w-6 h-6 mb-2 text-primary`, title `p font-bold`, caption `p text-xs text-muted-foreground`.

| Profile | Order | Target | Icon | Title | Caption |
|---|---|---|---|---|---|
| owner | 1 | `/superadmin` | Building2 | Gerenciar Clientes | Criar e administrar tenants |
| owner | 2 | `/subscription` | Clock | Assinaturas | Renovar e gerenciar planos |
| owner | 3 | `/users` | Users | Usuários | Ver todos os usuários |
| non-owner | 1 | `/messages` | Send | Enviar mensagem | Abrir nova conversa com seus usuários |
| non-owner | 2 | `/users` | Users | Gerenciar Usuários | Adicionar e remover |
| non-owner | 3 | `/schedule` | Clock | Agendar Envio | Programar notificações |

Note: the non-owner "Agendar Envio" tile is shown unconditionally even when the sidebar hides `/schedule` (plan without `limits.scheduling`).

### 3.8 Account info (l.251–275)

`h2` "INFORMAÇÕES DA CONTA" — `text-2xl font-bold text-foreground mono mb-4`; card `brutalist-card p-6`; inner `grid grid-cols-2 md:grid-cols-4 gap-4` (two per row on phones). Label `text-xs text-muted-foreground`, value `font-bold`.

| Order | Label | Value | Extra classes |
|---|---|---|---|
| 1 | Nome | `userData?.name \|\| "N/A"` | — |
| 2 | Email | `userData?.email \|\| "N/A"` | — |
| 3 | Papel | `userData?.role \|\| "N/A"` | `uppercase text-primary` |
| 4 | Tenant ID | `userData?.tenantId \|\| "Sistema"` | — |

### 3.9 Data / tRPC

| Procedure | Type | Input | Options | Used for |
|---|---|---|---|---|
| `tenant.getStats` | query | none | default | tenant cards (users, notifications, pendingSchedules, readRate) |
| `tenant.getSubscription` | query | none | default | brand name, plan, status, support phone, daysRemaining |
| `superadmin.getStats` | query | `undefined` | `enabled: isOwner` | owner cards (totalUsers, totalTenants, totalNotifications) |

Tables: absent. Lists: absent. Dialogs: absent. Empty/error/loading strings: absent (no such UI). Actions: navigation only.

---

## 4. Security — `/security`

File: `client/src/pages/Security.tsx` (l.15–28). Wrapped in `DashboardLayout`.

### 4.1 Route / profile

`requireAdmin` (`App.tsx:208`). No owner-specific branch. Single-column page, no grid at any breakpoint.

### 4.2 Layout & section order

| # | Section | Line | Classes |
|---|---|---|---|
| 0 | Container | 23 | `p-4 md:p-8 space-y-6` (gap between sections 24dp) |
| 1 | Header | 23 | `div` → `h1 text-4xl font-bold uppercase` "Segurança"; accent bar `h-1 w-32 bg-primary mt-2` |
| 2 | New key reveal card (conditional) | 24 | `Card border-4 border-primary` |
| 3 | Key management card | 25 | `Card border-4 border-border` |
| 4 | Devices card | 26 | `Card border-4 border-border` |
| 5 | Recent events card | 27 | `Card border-4 border-border` |

Subtitle: absent. Max-width: absent. Cards are 4dp-bordered here (not the 2dp `brutalist-card` default).

### 4.3 Card 1 — "Nova chave de autorização" (l.24, `newKey` state)

| Element | Exact text | Classes |
|---|---|---|
| Title | Nova chave de autorização | `CardTitle` |
| Description | Copie e guarde agora. Ela não ficará visível depois. | `CardDescription` |
| Value | `{newKey}` | `text-2xl font-mono font-bold` |
| Action | "Copiar chave" + `Copy w-4 h-4 mr-2` | `Button mt-3`, clipboard + toast "Chave copiada" |

No dismiss/"hide" control — the card disappears only when replaced by a new key or on unmount (absent).

### 4.4 Card 2 — "Chave de autorização" (l.25)

Title `CardTitle flex items-center gap-2` with `ShieldCheck` icon; description "Solicitada somente quando um aparelho novo tenta entrar."; content `CardContent flex flex-wrap gap-3`.

| # | Label | Icon | Variant | Enabled | Action |
|---|---|---|---|---|---|
| 1 | Gerar nova chave | `RefreshCw w-4 h-4 mr-2` | outline | always | `security.regenerateKey({ revokeDevices: false })` |
| 2 | Nova chave e revogar aparelhos | none | destructive | always | `security.regenerateKey({ revokeDevices: true })` |
| 3 | Desconectar todos | `Trash2 w-4 h-4 mr-2` | destructive | always | `security.revokeAllDevices()` (no input) |

No confirmation dialog for any destructive action (absent); no pending/disabled state (`isPending` not bound).

### 4.5 Card 3 — "Aparelhos autorizados" (l.26)

- Title "Aparelhos autorizados"; description is the counter: `{devices.data?.length || 0} aparelho(s) ativo(s)` (literal `aparelho(s)`, no pluralization logic).
- Content `CardContent space-y-3`.

| State | Exact rendering |
|---|---|
| Loading (`devices.isLoading`) | `<p>Carregando...</p>` — plain text, no spinner/skeleton |
| Empty (`length === 0`) | `<p className="text-muted-foreground">Nenhum aparelho autorizado.</p>` |
| Error | absent — an errored query renders the empty state (description shows "0 aparelho(s) ativo(s)") |
| Row | `div border-2 border-border p-4 flex items-center justify-between gap-4` |

Row anatomy:

| Column | Content | Classes |
|---|---|---|
| Device type icon | `Smartphone` if `/Android\|iPhone\|iPad/i.test(userAgent)`, else `Laptop` (default lucide size 24) | `flex gap-3 items-center` |
| Primary line | `d.deviceName \|\| labelFromAgent(d.userAgent)` | `font-bold` |
| Secondary line | `{labelFromAgent} • último acesso {new Date(lastSeenAt).toLocaleString("pt-BR")}` | `text-sm text-muted-foreground` |
| Action (right) | "Remover" | `Button variant="outline"` → `security.revokeDevice({ id: d.id })`, toast "Aparelho removido", then `utils.security.devices.invalidate()` |

`labelFromAgent(agent)` (l.9–14): OS = `iPhone|iPad`→"iOS", `Android`→"Android", `Windows`→"Windows", `Mac OS`→"macOS", else "Dispositivo"; browser = `Edg/`→"Edge", `Chrome/`→"Chrome", `Safari/`→"Safari", `Firefox/`→"Firefox", else "Navegador"; returns `"${os} • ${browser}"` (bullet U+2022).

### 4.6 Card 4 — "Eventos recentes" (l.27)

- Title "Eventos recentes"; description absent.
- Content `space-y-2`; renders `events.data?.slice(0, 20)` (max 20, no "show more").
- Row: `div border-b py-2 text-sm` → `<b>{e.eventType}</b> — {new Date(e.createdAt).toLocaleString("pt-BR")}` (em dash, raw enum-ish type string).
- Loading, empty and error states: absent (nothing renders).
- Row actions: absent.

### 4.7 Strings & tRPC

| Type | String |
|---|---|
| Loading | "Carregando..." |
| Empty | "Nenhum aparelho autorizado." |
| Error | absent |
| Success | "Aparelho removido", "Todos os aparelhos foram revogados", "Nova chave criada", "Chave copiada" |

| Procedure | Type | Input | Returns / side effect |
|---|---|---|---|
| `security.devices` | query | none | `[{ id, deviceName, userAgent, lastSeenAt }]` (fields as consumed) |
| `security.events` | query | none | `[{ id, eventType, createdAt }]` |
| `security.revokeDevice` | mutation | `{ id }` | invalidates `security.devices` |
| `security.revokeAllDevices` | mutation | none | invalidates `security.devices` |
| `security.regenerateKey` | mutation | `{ revokeDevices: boolean }` | returns `{ authorizationKey }` → shown in Card 1 |

---

## 5. Subscription — `/subscription`

File: `client/src/pages/Subscription.tsx`. Wrapped in `DashboardLayout`. Three top-level render states: loading (l.108–117), error (l.119–135), content (l.140–331).

### 5.1 Route / profile

`requireAdmin` (`App.tsx:214`). `subscription.isSuperAdmin` switches title, banner, and hides every billing block. `canWhiteLabelByPlan = Boolean(subscription?.limits?.whiteLabel)`; `canEditWhiteLabel = canWhiteLabelByPlan && !isOwner && !isSuperAdmin` (l.137–138).

### 5.2 State A — Loading (l.108–117)

`div p-8 flex flex-col items-center justify-center min-h-[50vh]` containing spinner `div w-12 h-12 border-4 border-primary border-t-transparent rounded-full animate-spin mb-4` and `p animate-pulse font-bold mono` **"CARREGANDO DETALHES DO PLANO..."**.

### 5.3 State B — Error / no subscription (l.119–135)

`div p-8` → box `p-6 border-4 border-destructive bg-destructive/10 text-destructive brutalist-card`:

- `h2 text-2xl font-bold mb-2 flex items-center gap-2 uppercase` with `AlertTriangle` (default size) → "Erro de Conexão"
- `p mb-4` → `{error?.message || "Não foi possível carregar o plano."}`
- `Button variant="outline" className="border-2 border-destructive hover:bg-destructive hover:text-white gap-2"` with `RefreshCw w-4 h-4` → "Tentar Novamente" → `refetch()`

### 5.4 State C — Content layout (l.142–329)

| # | Section | Line | Classes / columns |
|---|---|---|---|
| 0 | Container | 142 | `p-4 md:p-8 space-y-6` |
| 1 | Header | 143–148 | h1 + accent bar |
| 2 | Super-admin banner (if `isSuperAdmin`) | 150–155 | `p-4 bg-primary/10 border-2 border-primary flex items-center gap-3` |
| 3 | Two-card row: "Status do Plano" \| "Cobrança" | 157–268 | `grid gap-6 lg:grid-cols-2` → stacked below 1024dp, 2 columns at lg |
| 4 | "Histórico financeiro" (if `!isSuperAdmin`) | 270–285 | full-width card |
| 5 | "White-label" (always) | 287–328 | full-width card |

Header: `h1 text-4xl font-bold text-foreground mono mb-2 uppercase` → "Planos & Cobrança" if super admin, else "Plano, Cobrança e White-label"; accent bar `h-1 w-40 bg-primary` (wider than other pages). Subtitle: absent.

Super-admin banner: `Crown w-6 h-6 text-primary` + `span font-bold uppercase` "Owner com acesso global irrestrito."

All cards: `Card className="border-4 border-border brutalist-card"`; title pattern `CardTitle flex items-center gap-2 uppercase` with a `w-6 h-6 text-primary` icon.

### 5.5 Card "Status do Plano" (l.158–208)

Title `ShieldCheck` "Status do Plano"; description "Resumo comercial e operacional do tenant"; content `space-y-4`.

Sub-grid 1 — `grid gap-3 sm:grid-cols-2`:

| Box | Label (`text-xs uppercase text-muted-foreground`) | Value |
|---|---|---|
| A (`p-4 bg-secondary border-2 border-border`) | Plano atual | `text-2xl font-bold uppercase` `{planDisplayName \|\| plan}`; then `text-sm text-primary font-semibold` **"R$ {monthlyPrice}/mês"** |
| B (`p-4 bg-secondary border-2 border-border`) | Status | `Badge` `variant="default"` when `status === "active"`, else `"destructive"`, `mt-2 uppercase`, label = raw `status`; then `text-sm mt-2` = "Acesso bloqueado até renovação" if `isExpired`, else `{daysRemaining} dia(s) restantes` |

Sub-grid 2 — `grid gap-3 sm:grid-cols-3`, boxes `p-4 border-2 border-border`:

| # | Label (with icon `w-4 h-4`) | Value (`text-xl font-bold`) |
|---|---|---|
| 1 | CreditCard · Créditos/dia | `{limits.dailyCredits ?? 0}` |
| 2 | Send · Limite por envio | `{limits.maxRecipientsPerSend ?? 0}` |
| 3 | Users · Usuários no plano | `até {limits.maxUsers ?? 0}` |

Usage block (`!isSuperAdmin`, l.192–198), `p-4 border-2 border-border`:

- Label `CreditCard w-4 h-4` · "Uso de créditos hoje"
- Value `mt-2 text-2xl font-bold` → `{usageToday.creditsUsed ?? 0} / {usageToday.limit ?? subscription.limits.dailyCredits ?? 0}`
- `text-sm text-primary font-semibold mt-1` → `Restantes: {usageToday.remaining ?? subscription.limits.dailyCredits ?? 0}`

Expiry block (l.200–206), `p-4 border-2 border-dashed border-border`:

- Header `flex items-center gap-2 text-sm font-bold uppercase mb-2` `Calendar w-4 h-4` · "Vencimento"
- Value: `format(new Date(subscriptionExpiresAt), "dd 'de' MMMM 'de' yyyy", { locale: ptBR })` or "Sem vencimento"
- Note `text-xs text-muted-foreground mt-2`: "Quando expira, o tenant passa automaticamente para status expirado e o acesso administrativo é bloqueado até renovação."

### 5.6 Card "Cobrança" (l.210–267)

Title `CreditCard` "Cobrança"; description "Valores sugeridos para venda com Mercado Pago e PIX"; content `space-y-4`.

Plans (`catalog.plans || []`, `grid gap-3 md:grid-cols-3`, item `border-2 border-border p-4`):

| Line | Content | Classes |
|---|---|---|
| 1 | `{plan.displayName}` | `font-bold uppercase` |
| 2 | `R$ {plan.monthlyPrice}` | `text-2xl font-black mt-1` |
| 3 | `{plan.dailyCredits} créditos/dia` | `text-xs text-muted-foreground mt-1` |
| 4 | `até {plan.maxUsers} usuários` | `text-xs text-muted-foreground` |
| 5 | `até {plan.maxRecipientsPerSend} por envio` | `text-xs text-muted-foreground` |
| 6 (if `!isSuperAdmin`) | Button "Assinar" | `size="sm" className="w-full mt-3"`, `disabled={!billingStatus.data?.configured \|\| createPlanCheckout.isPending}`; no loading label |

Extra credits (`catalog.extraCredits || []`), wrapper `p-4 border-2 border-border`, heading `font-bold uppercase mb-2` "Créditos extras", grid `gap-2 sm:grid-cols-3 text-sm`, pack `bg-secondary p-3 border border-border`: text `+{credits} créditos — ` + `span font-bold` `R$ {price}`; if `!isSuperAdmin`, `Button size="sm" variant="outline" className="w-full mt-2"` "Comprar", `disabled={!billingStatus.data?.configured || createCreditCheckout.isPending}`.

Wallet block (`!isSuperAdmin`, l.259–264), `mt-3 space-y-1 text-sm`: `Saldo extra: {billingStatus.data?.wallet?.balance ?? 0} créditos`; if not configured, `p text-xs text-yellow-600` "Configure MERCADO_PAGO_ACCESS_TOKEN e APP_URL no servidor para ativar os botões."

Checkout behavior: on success, if `result.checkoutUrl` → `window.location.href = checkoutUrl` (leaves the PWA); otherwise toast "Mercado Pago não retornou o endereço de pagamento".

### 5.7 Card "Histórico financeiro" (l.270–285, `!isSuperAdmin` only)

Title `CreditCard` "Histórico financeiro"; description "Pagamentos, assinaturas e compras de créditos"; content `space-y-2`.

| State | Exact rendering |
|---|---|
| Empty | `<p className="text-sm text-muted-foreground">Nenhuma movimentação registrada.</p>` |
| Loading | absent (empty state flashes while loading) |
| Error | absent |
| Row | `div border-2 border-border p-3 flex flex-wrap justify-between gap-3 text-sm` |

Row columns in order:

1. Left: `div font-bold uppercase` `{payment.kind}`; below `div text-muted-foreground` `new Date(createdAt).toLocaleString("pt-BR")`.
2. Right (`text-right`): `div font-bold` `R$ {(Number(amountCents || 0) / 100).toFixed(2).replace(".", ",")}` (Brazilian comma decimal); `Badge variant={status === "approved" ? "default" : "secondary"}` with raw `{payment.status}`.

No row actions, no pagination, no table headers (absent).

### 5.8 Card "White-label" (l.287–328)

Title `Palette` "White-label"; description "Personalize nome da marca, suporte e cobrança do tenant"; content `space-y-4`.

Notices (mutually exclusive by branch, both can be absent):

| Condition | Text | Classes |
|---|---|---|
| `!canWhiteLabelByPlan` | White-label liberado automaticamente a partir do plano Pro. | `p-4 border-2 border-yellow-500 bg-yellow-500/10 text-sm` |
| plan OK and (`isOwner` or `isSuperAdmin`) | Como owner, altere o branding na Área do Dono, pela gestão de tenants. | `p-4 border-2 border-primary bg-primary/10 text-sm` |

Fields — `grid gap-4 md:grid-cols-2` (stacked on phones, 2 columns ≥768dp). All are placeholder-only inputs: **no visible labels**.

| # | Placeholder | Type | State var | Disabled when | Helper |
|---|---|---|---|---|---|
| 1 | "Nome da marca" | text | `brandName` | `!canEditWhiteLabel` | absent |
| 2 | (file picker, no placeholder) | `file`, `accept="image/png,image/jpeg,image/webp"` | — | `!canEditWhiteLabel \|\| uploadLogo.isPending` | `text-xs text-muted-foreground` "PNG, JPG ou WebP, até 2 MB. Disponível no Pro e Business."; below it preview `img h-20 w-20 object-contain border-2 border-border alt="Logo atual"` with `?v={revision}` cache-bust, only when a URL exists |
| 3 | "Cor principal (#e11d48)" | text | `brandPrimaryColor` | `!canEditWhiteLabel` | absent |
| 4 | "WhatsApp/suporte" | text | `supportPhone` | `!canEditWhiteLabel` | absent |
| 5 | "Chave PIX" | text | `pixKey` | `!canEditWhiteLabel` | absent |
| 6 | "https://link.mercadopago.com.br/suaempresa" | text | `mercadoPagoLink` | `!canEditWhiteLabel` | `text-xs text-muted-foreground` "Link de pagamento Mercado Pago. Você pode colar com ou sem https://." |

Client-side validation (no inline error text; toasts only):

- Logo MIME not in `image/png|image/jpeg|image/webp` → toast error "Use PNG, JPG ou WebP"; file `> 2 * 1024 * 1024` bytes → "A logo deve ter no máximo 2 MB".
- Mercado Pago link: `normalizeOptionalHttpUrl` (l.13–24) prefixes `https://` when no scheme, accepts only `http:`/`https:` with a hostname; invalid → toast error "Link Mercado Pago inválido. Informe um endereço válido." and no request is sent.
- No `required` attributes, no HTML validation messages, no field-level error styling (absent).

Actions — `div flex flex-wrap gap-3`:

| # | Label | Icon | Classes | Enabled | Action |
|---|---|---|---|---|---|
| 1 | "Salvar white-label" / "Salvando..." while pending | none | default Button | `!canEditWhiteLabel \|\| saveBranding.isPending` disables | `tenant.updateBranding({ brandName, brandPrimaryColor, supportPhone, pixKey, mercadoPagoLink: normalized \|\| null })` — logo URL is **not** part of this payload |
| 2 | "Copiar PIX" (only if `pixKey`) | `Copy w-4 h-4 mr-2` | `variant="outline"` | always | clipboard + toast "Chave PIX copiada" |
| 3 | "Abrir checkout Mercado Pago" (only if link normalizes) | none | `<a>` `inline-flex items-center px-4 py-2 border-2 border-border hover:bg-secondary`, `target="_blank" rel="noreferrer"` | always | opens external URL |

### 5.9 Strings & tRPC

| Type | String |
|---|---|
| Loading | "CARREGANDO DETALHES DO PLANO..." |
| Empty | "Nenhuma movimentação registrada." |
| Error | "Erro de Conexão"; "Não foi possível carregar o plano."; "Link Mercado Pago inválido. Informe um endereço válido."; "Use PNG, JPG ou WebP"; "A logo deve ter no máximo 2 MB"; "Mercado Pago não retornou o endereço de pagamento"; "Falha ao salvar branding"; "Falha ao enviar logo"; "Falha ao iniciar assinatura"; "Falha ao comprar créditos" |
| Success | "White-label salvo com sucesso"; "Logo enviada e aplicada"; "Chave PIX copiada" |
| Other | "Sem vencimento"; "Acesso bloqueado até renovação"; "Configure MERCADO_PAGO_ACCESS_TOKEN e APP_URL no servidor para ativar os botões." |

| Procedure | Type | Input | Options / notes |
|---|---|---|---|
| `tenant.getSubscription` | query | none | `retry: 1`, `refetchOnWindowFocus: false`; drives loading/error states |
| `tenant.getPlanCatalog` | query | none | `plans[]`, `extraCredits[]` |
| `tenant.getUsageToday` | query | none | `enabled: !!subscription && !isSuperAdmin`, `refetchInterval: 30000`, `refetchOnWindowFocus: true` |
| `billing.status` | query | none | `enabled: !!subscription && !isSuperAdmin`, no focus refetch |
| `billing.history` | query | none | same enabled rule |
| `tenant.updateBranding` | mutation | `{ brandName, brandPrimaryColor, supportPhone, pixKey, mercadoPagoLink }` | success → refetch subscription |
| `tenant.uploadLogo` | mutation | `{ filename, mimeType, fileData }` (base64 data URL) | returns `{ url }` → local preview |
| `billing.createPlanCheckout` | mutation | `{ plan, recurring: true, payerEmail: undefined }` | returns `{ checkoutUrl }` |
| `billing.createCreditCheckout` | mutation | `{ packId }` | returns `{ checkoutUrl }` |

### 5.10 Responsive summary (Subscription)

- Page padding `p-4` → `md:p-8`.
- Two-card row: 1 column → 2 at `lg`.
- Plan/status boxes: 1 column → 2 at `sm`; limits: 1 → 3 at `sm`.
- Catalog plans: 1 → 3 at `md`; credit packs: 1 → 3 at `sm`.
- White-label form: 1 → 2 at `md`.
- Action rows use `flex-wrap` (buttons wrap, never scroll horizontally).
- History rows use `flex-wrap` (amount block drops below on narrow widths).

---

## 6. Cross-page comparison

| Aspect | Login | Dashboard | Security | Subscription |
|---|---|---|---|---|
| Shell | none | DashboardLayout | DashboardLayout | DashboardLayout |
| Page padding | `p-6` on root | `p-8` (fixed) | `p-4 md:p-8` | `p-4 md:p-8` |
| Title classes | `text-2xl font-semibold` | `text-4xl font-bold mono` | `text-4xl font-bold uppercase` (no `mono`) | `text-4xl font-bold mono uppercase` |
| Accent bar | absent | `h-1 w-32` | `h-1 w-32 mt-2` | `h-1 w-40` |
| Card border | `border rounded-2xl` | `brutalist-card` (2dp) | `border-4` | `border-4 brutalist-card` |
| Grid | none | 1/2/4, 1/3, 2/4 | none | lg:2, sm:2/3, md:3/2 |
| Loading UI | button label only | absent | text "Carregando..." | spinner + pulsing text |
| Error UI | toast | absent | absent | full card + retry |
| Empty UI | absent | absent | "Nenhum aparelho autorizado." | "Nenhuma movimentação registrada." |
| Dialogs | none (inline challenge) | none | none | none |

### Implementation notes / inconsistencies to preserve or normalize

1. **No confirmation dialogs anywhere** in scope — destructive actions ("Desconectar todos", "Nova chave e revogar aparelhos", "Remover") fire immediately. A Compose port should either mirror this or add Material confirmations deliberately.
2. **Two icons on "Notificações Enviadas"** (`Dashboard.tsx:57–59, 82–84`): the JSX lists `Bell,` then `Send,` inside the array literal — both render, stacked in the icon box. This is a code defect; decide whether to reproduce or fix.
3. Dashboard double padding: page `p-8` inside shell `main p-3 md:p-6` (≈44dp sides on phone, 56dp on desktop).
4. Account grid stays 2-up on phones (`grid-cols-2`), unlike every other grid that starts at 1.
5. Dashboard has **no** loading, empty or error affordances; missing data silently renders `0` / "N/A".
6. Security events card silently renders nothing when empty or loading; the devices counter never pluralizes ("1 aparelho(s)").
7. Login uses rounded, non-brutalist styling (`rounded-2xl`, 1px border, `shadow-sm`) — the only page that does.
8. Subscription is the only page with a real error boundary-style state and a retry button.
9. Subscription title width/typography differ from Dashboard/Security (w-40 bar, explicit `uppercase` class).
10. White-label inputs rely solely on placeholders — no accessible labels; Compose should supply `label`/`supportingText` equivalents without adding visible new labels if pixel parity is required.
11. Brand logo upload is a separate mutation from branding save; the logo preview is cache-busted by a client timestamp.
12. `pt-BR` locale formatting is used for device `lastSeenAt`, billing `createdAt`, and the expiry date (`dd 'de' MMMM 'de' yyyy`); currency is rendered manually as `R$` with comma decimals, not `Intl.NumberFormat`.

### Global toast channel

All feedback uses `sonner` toasts (no inline banners except the owner/subscription strips). Toasts observed in scope: Login (§2.5), Security (§4.7), Subscription (§5.9), plus shell "Logout realizado com sucesso" / "Erro ao fazer logout".
