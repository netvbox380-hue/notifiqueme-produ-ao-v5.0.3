# PWA UI Inventory — Users, Groups, Owner/Reseller Area, Schedule

Audit date: 2026-12-13 · Branch: `main` · Read-only audit, no code changed.
Source of truth: the four page files only (read in full). Everything below is quoted from those files; anything not present is marked **absent**.

| Page | File | Lines |
|---|---|---|
| Users | `client/src/pages/Users.tsx` | 1–1259 |
| Groups | `client/src/pages/Groups.tsx` | 1–393 |
| Owner/Reseller area | `client/src/pages/SuperAdmin.tsx` | 1–788 |
| Schedule | `client/src/pages/Schedule.tsx` | 1–829 |

## 0. Scope, conventions, out-of-scope dependencies

- **Routes are not declared in these files** (no `wouter` route, no `Route path=`). Each file only default-exports a component (`Users`, `Groups`, `SuperAdmin`, `SchedulePage`). Route paths and the route-level role guard live in the router, which is outside the audited scope → reported as **absent (not in audited files)**.
- Every page renders inside `<DashboardLayout>` (app shell: sidebar/header/nav — not audited). Each page's own content root is a `<div className="p-…">`.
- Dialog primitives (`Dialog`, `DialogContent`, `DialogContentScrollable`, `DialogBody`, `DialogFooterSticky`, `DialogHeader`, `DialogTitle`) and their base classes are not audited; only the classes **passed at the call site** are quoted. Same for `Button` variants, `Select`, `Checkbox`, `Switch`, `Badge`, `Card`, `Input`, `Textarea`, `Label`, `SimpleRichTextEditor`, `MessageComposerContent`/`MESSAGE_COMPOSER_*`, `AuthContext`, and the `brutalist-card` / `mono` design tokens.
- `md:` = ≥768 px, `lg:` = ≥1024 px, `sm:` = ≥640 px, `xl:` = ≥1280 px (Tailwind defaults).
- Icon-only buttons on the Users page carry **only a `title` tooltip, no `aria-label`** → native needs an explicit `contentDescription`; labels below give the `title` text.
- No page implements a tRPC error UI. Query errors are silently rendered as loading/empty states. Error surfaces exist only as `toast.error(...)` after mutations.
- Toast library is `sonner` (`toast.success` / `toast.error`), top-level, not part of layout.

---

# 1. Users (`client/src/pages/Users.tsx`)

## 1.1 Route and authorized profiles

| Mode | Condition (L52–56) | Users source | Subtitle | Table columns | Create dialog |
|---|---|---|---|---|---|
| Owner | `isOwner` | `superadmin.listAdmins` (L59) | "Admins e revendas do sistema" | ROLE, NOME, EMAIL/LOGIN, **TENANT**, ÚLTIMO ACESSO, AÇÕES (6) | "CRIAR ADMIN / REVENDA", button "Novo Admin/Revenda" |
| Reseller (revenda) | `isReseller` | `reseller.listAdmins` (L60) | "Admins dos tenants da sua revenda" | ROLE, NOME, EMAIL/LOGIN, ÚLTIMO ACESSO, AÇÕES (5) | "CRIAR ADMIN", button "Novo Admin" |
| Tenant admin | `isTenantAdmin = !isOwner && !isReseller` (L56) | `tenant.listMyUsers` (L61) | "Usuários do seu tenant" | ROLE, NOME, EMAIL/LOGIN, **GRUPOS**, **LEITURA**, ÚLTIMO ACESSO, AÇÕES (7) | "CRIAR USUÁRIO", button "Novo Usuário" |

- `isManager = isOwner || isReseller` (L55) switches mutation families (superadmin/reseller vs tenant).
- No redirect, no "Acesso negado" screen in this file. Guarding must happen in the router/layout (**not audited**).
- Role values in the client type: `"user" | "admin" | "reseller" | "owner"` (L49). Role options offered by the form: `Admin`, `Revenda` (Revenda only for owner) — never `owner`.

## 1.2 Title / subtitle

```
L490  <div className="p-4 sm:p-8">
L492  <div className="mb-8 flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
L494  <h1 className="text-3xl sm:text-4xl font-bold text-foreground mono mb-2">USUÁRIOS</h1>
L495  <div className="h-1 w-32 bg-primary"></div>
L496  <p className="text-muted-foreground mt-2">{subtitle per mode}</p>
```

Heading level: `h1`. Title case: **all caps, static** ("USUÁRIOS"). Accent bar: 32 px × 4 px (`w-32` × `h-1`) primary, directly under the title. Subtitle varies by profile (table above). No page-level subtitle for mobile/desktop differences.

## 1.3 Top-to-bottom section order

| # | Section | Desktop (`md`/`lg`) | Mobile (base) | Key classes |
|---|---|---|---|---|
| 1 | Header: title block + primary button | Row, button right, vertically centered | Column, button full width | `mb-8 flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between`; button `w-full sm:w-auto` |
| 2 | KPI + search band (5 cells) | 5 equal columns | 1 column (stacked), same order | `mb-6 grid gap-3 md:grid-cols-5`; each card `rounded-2xl border-2 border-border bg-card p-4` |
| 3 | Hint line (tenant admin only, when list non-empty) | visible | visible | `px-4 pt-4 text-xs sm:text-sm text-muted-foreground` |
| 4 | Users table card | table, horizontal scroll if narrow | table, horizontal scroll | outer `brutalist-card overflow-hidden`; inner `overflow-x-auto`; `table className="w-full"` |
| 5 | Legend box ("Roles: …") | visible | visible | `mt-6 p-4 bg-secondary border-2 border-border` |

Overlays (not in flow): create dialog, diagnostic dialog, edit dialog, groups dialog.

Card order in band #2 (L647–686): 1 `Total exibido` → 2 `Participando de grupos` (tenant admin only) → 3 `Usuários sem grupo` (tenant admin) → 4 `Nunca abriram mensagem` (tenant admin) **or** `Resultados filtrados` (owner/reseller, occupies cell 2 only, cells 3–4 left empty) → last cell `Busca global` (search input).

## 1.4 Cards (KPI band)

| # | Title (label) | Value | Sub-line | Icon | Action |
|---|---|---|---|---|---|
| 1 | Total exibido | `totalUsers` = tenant admin: `tenant.adminOverview.totalUsers ?? filteredUsers.length`; else `filteredUsers.length` (L353) | — | none | none |
| 2a | Participando de grupos (tenant admin) | count of `filteredUsers` with non-empty `groupNames` (L354–357) | — | none | none |
| 2b | Usuários sem grupo (tenant admin) | `tenant.adminOverview.usersWithoutGroup` (default 0) | — | none | none |
| 2c | Nunca abriram mensagem (tenant admin) | `tenant.adminOverview.usersNeverRead` | `Inativos há 30+ dias: {inactiveUsers30Days}` (`mt-1 text-xs text-muted-foreground`) | none | none |
| 2d | Resultados filtrados (owner/reseller) | `filteredUsers.length` | — | none | none |
| 5 | Busca global | live `<Input>` bound to `search` | placeholder varies (see 1.5) | `Search` 16 px, absolute left, `text-muted-foreground` | typing filters immediately |

Value styling: label `text-xs uppercase tracking-wide text-muted-foreground`; value `mt-2 text-3xl font-bold mono`; raw integers, no thousands separator, no units. Cards are plain divs (no Card component, no header/footer, no click).

## 1.5 Form fields

### Create dialog — `Nome…` fields (L516–642)

| Field | Label | Input | Placeholder | Required | Helper / validation | Visibility |
|---|---|---|---|---|---|---|
| name | `Nome Completo` | text, `border-2` | owner/reseller: `Nome do responsável`; tenant admin: `Nome do usuário` | yes (`required`) | none | always |
| loginId | `Usuário (login)` | text | `usuario;56dt68` | yes | `Pode conter letras, números e ; . _ -` (`text-xs text-muted-foreground`) | always |
| password | `Senha` | `type="password"` | `7h57d7` | yes | none (no strength rule, no show/hide toggle) | always |
| email | `Email (opcional)` | `type="email"` | `email@exemplo.com` | no | browser e-mail format only | always |
| groupId | `Grupo (opcional)` | Select | trigger placeholder `Adicionar a um grupo`; first item `Sem grupo` (value `0`), then each `g.name` | no | `Você pode mudar depois em “Grupos”.` (curly quotes) | `!isOwner && groupsList.data.length > 0` (L563) — also shown to **reseller**, but the reseller payload never sends `groupId` |
| role | `Role` | Select | current value | no `required` attr; default `admin` | items: `Admin`; `Revenda` only when `isOwner` | `isManager` (L590) |
| tenantId | `Tenant (Cliente)` | Select | `Selecione um tenant`; items `{tenant.name} ({tenant.slug})` | effectively yes | client check: manager + role ≠ reseller + `tenantId === 0` → `toast.error("Selecione um tenant para o admin")` (L376–379) | `isManager && formData.role !== "reseller"` |

Submit button: `CRIANDO...` while pending; otherwise owner → `CRIAR ADMIN`, reseller/tenant admin → `CRIAR USUÁRIO`. Disabled: `isOwner ? createAdmin.isPending : createUser.isPending` (L634) — **reseller never disables** (it uses the tenant mutation's pending flag) and the reseller button reads "CRIAR USUÁRIO" although it creates an Admin. No cancel button.

### Edit dialog (L1046–1163)

| Field | Label | Input | Placeholder | Required | Helper | Visibility |
|---|---|---|---|---|---|---|
| name | `Nome` | text `border-2` | none | no | — | always |
| email | `Email` | `type="email"` | `email@exemplo.com` | no | — | always |
| announcementEnabled | `Card informativo persistente` | `Switch`, right-aligned in a row | — | no | block helper (3 lines, see strings) | `!isManager` (tenant admin) |
| announcementBody | (editor) | `SimpleRichTextEditor` | `Ex: Seu carro tem que trocar o óleo dia 12/07/2027` | no | — | `!isManager` |
| role | `Role` | Select | — | no `required` attr; default `admin` | `Admin`, `Revenda` (owner only) | `isManager` |
| tenantId | `Tenant` | Select | `Selecione um tenant`; first item `Nenhum (Sistema)` (`0`), then tenant names | no | — | `isManager && role !== "reseller"` |

Edit dialog never edits login/password/group. Submit `SALVAR` / `SALVANDO...`, disabled `isOwner ? updateAdmin.isPending : updateUser.isPending` (L1159, same reseller caveat). Extra button `Compartilhar credenciais` when `isOwner || isTenantAdmin` (hidden for reseller) — resets password with a generated 10-char password then opens share.

Password generator (L89–94): alphabet `ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789;._-`, length 10.

### Search field (KPI card 5)

`<Input className="pl-9 border-2">`, icon left; placeholder owner/reseller: `Buscar por nome, login, email, role ou tenant...`; tenant admin: `Buscar por nome, login, email ou grupo...`. No clear button, no debounce, no submit.

## 1.6 Buttons / links

| Label (visible or `title`) | Icon | Position | Enabled/disabled | Opens / action |
|---|---|---|---|---|
| `Novo Admin/Revenda` / `Novo Admin` / `Novo Usuário` | `Plus` 16 px, left (`gap-2`) | Header right; full width on mobile | always | create dialog |
| (icon only) `Editar / Role` | `Edit` 16 px | Row actions, owner/reseller, rows with `role !== "owner"` | always | edit dialog |
| (icon only) `Compartilhar credenciais` | `Share2` 16 px | Row actions, manager | always | `confirm("Isso vai redefinir a senha e gerar novas credenciais para compartilhar. Continuar?")` → reset + share |
| (icon only) `Excluir` | `Trash2` 16 px, `text-destructive hover:bg-destructive/10` | Row actions, manager | always | `confirm("Remover {name\|\|openId}?")` → delete |
| (icon only) `Gravar diagnóstico` | `Activity` 16 px | Row actions, tenant admin, all rows | always | diagnostic dialog |
| (icon only, **no title**) | `Edit` 16 px | Row actions, tenant admin, all rows | always | edit dialog |
| (icon only) `Grupos` | `Users` 16 px | Row actions, tenant admin, only `role === "user"` | always | groups dialog |
| (icon only) `Compartilhar credenciais` | `Share2` 16 px | Row actions, tenant admin, only `role === "user"` | always | `confirm("Isso vai redefinir a senha deste usuário e gerar novas credenciais para compartilhar. Continuar?")` |
| (icon only) `Remover` | `Trash2` 16 px, destructive | Row actions, tenant admin, only `role === "user"` | always | `confirm("Tem certeza que deseja REMOVER este usuário?")` |
| `CRIAR ADMIN` / `CRIAR USUÁRIO` / `CRIANDO...` | none | Create dialog, bottom, full width | see 1.5 | submit |
| `Compartilhar credenciais` | `Share2` + `mr-2` | Edit dialog, full width outline | always | confirm + reset + share |
| `SALVAR` / `SALVANDO...` | none | Edit dialog, full width primary | see 1.5 | submit |
| `INICIAR GRAVAÇÃO` / `INICIANDO...` | `Activity` | Diagnostic dialog, shown when no active capture | disabled while `startDiagnosticCapture.isPending` | start capture |
| `ENCERRAR GRAVAÇÃO` / `ENCERRANDO...` | `Square`, destructive | Diagnostic dialog, shown when an active capture exists | disabled while `stopDiagnosticCapture.isPending` | stop capture |
| `EXPORTAR JSON` | `Download`, outline `border-2` | Diagnostic dialog, only when report data loaded | always | downloads `diagnostico-{openId\|\|id}-{captureId}.json` |
| `#{id}` capture tiles | — | Diagnostic dialog, left column | selected tile `border-primary bg-primary/10` | selects capture |
| `Cancelar` | none | Groups dialog footer, outline | always | closes |
| `Salvar grupos` / `SALVANDO...` | none | Groups dialog footer, primary | disabled `setUserGroups.isPending` | saves |

All row-action buttons: `size="sm" variant="outline" className="border-2"` (delete variants add destructive colours); container `flex items-center justify-end gap-2`. No links/anchors on the page.

## 1.7 Dialogs

### D1 — Create (L501–644)
- Trigger: header button. Title: `CRIAR ADMIN / REVENDA` (owner) / `CRIAR ADMIN` (reseller) / `CRIAR USUÁRIO` (tenant admin), `text-2xl mono`. Container `bg-card border-2 border-border`.
- Body: fields from 1.5 in order (name, login, password, email, group, role, tenant) each in `space-y-2` inside `form className="space-y-4"`.
- Confirm: full-width primary submit. **Cancel: absent** (only X / overlay / Esc via primitive).

### D2 — Diagnostic (L919–1038)
- Title `DIAGNÓSTICO — {name || openId}` (`text-2xl mono`), container `max-w-5xl bg-card border-2 border-border`.
- Body top box (`rounded-lg border-2 border-border p-4`): paragraph "A gravação acontece somente enquanto estiver ativa. Depois de encerrada, fica disponível por 7 dias e é apagada automaticamente."; button row (`flex flex-wrap gap-2`) start/stop/export; live line `Gravando agora — {n} evento(s) recebido(s).` (`text-sm text-emerald-400`).
- Body bottom `grid gap-4 lg:grid-cols-[280px_1fr]`:
  - Left: `h3` `GRAVAÇÕES` (`font-bold mono`); loading `Carregando...`; empty `Nenhuma gravação disponível.`; capture tiles (`w-full rounded-lg border-2 p-3 text-left`) with `#{id}`, status badge `GRAVANDO` (default) / `ENCERRADA` (outline), started-at, `{n} evento(s)`, `Expira: {datetime}`.
  - Right: `h3` `LINHA DO TEMPO`; hints `Selecione uma gravação.` / `Montando relatório...`; stats `grid gap-2 sm:grid-cols-3`: `Eventos: n`, `Dispositivos push: n`, `Entregas: n`; event list `max-h-[420px] overflow-y-auto` with level badge (`error` destructive), source, date, `instalação: {id.slice(0,12)}…`, message, optional path; empty events `Aguardando o usuário abrir ou utilizar o aplicativo durante a gravação.`
- Confirm/cancel: **absent** (close via X/overlay; closing clears `diagnosticUser` and `selectedCaptureId`).

### D3 — Edit (L1040–1165)
- Title `EDITAR USUÁRIO` (`text-2xl mono`). Fields per 1.5. Switch block for tenant admin: `space-y-3 rounded-lg border-2 p-3` with `flex items-center justify-between` label+switch, helper paragraph, rich-text editor.
- Buttons: `Compartilhar credenciais` (conditional), `SALVAR`/`SALVANDO...`. Cancel **absent**.

### D4 — User groups (tenant admin, L1168–1239)
- Title `GRUPOS DO USUÁRIO` (`text-xl sm:text-2xl mono pr-10`), container `bg-card border-2 border-border max-w-xl p-0 max-h-[92vh]`.
- Body: `Usuário: {name||openId}`; list box `border-2 border-border p-3 bg-secondary/30 max-h-[52vh] overflow-auto`; each row `label flex items-start gap-3 p-2.5 border border-border bg-card hover:bg-secondary/40 cursor-pointer rounded-md` with checkbox, name, optional description, `#{id}` badge (outline). Empty: `Nenhum grupo encontrado. Crie grupos na tela “Groups”.`
- Footer (`DialogFooterSticky` with negative margins): `Cancelar` (outline) + `Salvar grupos`/`SALVANDO...` (primary); both `w-full sm:w-auto`.

## 1.8 Table

Container `brutalist-card overflow-hidden` → `overflow-x-auto` → `table w-full`. Header `bg-secondary border-b-2 border-border`; `th` `text-left p-4 font-bold mono text-sm`, last `text-right`. Body rows `border-b border-border hover:bg-secondary/50`.

| # | Column | Cell content | Conditional |
|---|---|---|---|
| 1 | `ROLE` | role icon + role badge (`gap-2`) | always |
| 2 | `NOME` | `user.name \|\| "Sem nome"` (`p-4 font-medium`) | always |
| 3 | `EMAIL/LOGIN` | `user.email \|\| user.openId` (`mono text-sm text-muted-foreground`) | always |
| 4 | `TENANT` | `Badge variant="outline"` `ID: {tenantId}` or `-` | `isOwner` |
| 5 | `GRUPOS` | outline badges of `groupNames` (`flex flex-wrap gap-1.5 max-w-[220px]`, badge `max-w-full truncate`) or `Sem grupo` | tenant admin |
| 6 | `LEITURA` | `{readRate}%` (`font-medium`); `{readCount}/{deliveredCount} lidas` + ` • {failedCount} falha(s)` when >0; `Nunca abriu mensagem` (`text-[11px] text-amber-400`) | tenant admin |
| 7 | `ÚLTIMO ACESSO` | `lastSignedIn` formatted `toLocaleDateString("pt-BR",{day:"2-digit",month:"2-digit",year:"numeric",hour:"2-digit",minute:"2-digit"})` else `N/A`; `{daysSinceLastSignIn} dia(s) sem entrar` (`text-[11px]`) | always (sub-line tenant admin only) |
| 8 | `AÇÕES` | see 1.6 | always |

Role visuals (L462–486): `owner` → `Crown` primary + badge `OWNER` (`bg-primary text-primary-foreground`); `admin` → `Shield` `text-chart-2` + `ADMIN` (`bg-chart-2 text-white`); `reseller` → `Shield` `text-chart-4` + `REVENDA` (`bg-chart-4 text-white`); default → `User` `text-muted-foreground` + `USER` (outline).

States:
- Loading (row spanning the table, `text-center p-8 text-muted-foreground`): `Carregando usuários...`
- Empty / no match: `Nenhum usuário cadastrado` (same string for "no data" and "search returned nothing").
- `colSpan` = owner 6 / tenant admin 7 / reseller 5.
- Error state: **absent**. Empty-table hint above table (tenant admin, non-empty source list): `Toque no botão de grupos para ver ou editar a participação de cada usuário.`

## 1.9 Exact strings

| Kind | String | Line |
|---|---|---|
| title | `USUÁRIOS` | 494 |
| subtitle | `Admins e revendas do sistema` / `Admins dos tenants da sua revenda` / `Usuários do seu tenant` | 497 |
| button | `Novo Admin/Revenda` / `Novo Admin` / `Novo Usuário` | 505 |
| dialog title | `CRIAR ADMIN / REVENDA` / `CRIAR ADMIN` / `CRIAR USUÁRIO` | 512 |
| placeholder | `Nome do responsável` / `Nome do usuário` / `usuario;56dt68` / `7h57d7` / `email@exemplo.com` / `Adicionar a um grupo` / `Selecione um tenant` | 524,535,548,559,573,618 |
| helper | `Pode conter letras, números e ; . _ -` / `Você pode mudar depois em “Grupos”.` | 537,585 |
| submit | `CRIANDO...` / `CRIAR ADMIN` / `CRIAR USUÁRIO` | 636–640 |
| validation toast | `Selecione um tenant para o admin` | 377 |
| success toasts | `Admin criado com sucesso` (151/164); `Usuário atualizado com sucesso` (177/187/248); `Senha redefinida. Credenciais prontas para compartilhar.` (199/207/266); `Admin removido com sucesso` (217/225); `Usuário criado com sucesso` (236); `Usuário removido` (258); `Grupos atualizados` (317) | — |
| error toasts | `Erro ao criar admin` / `Erro ao criar usuário` / `Erro ao atualizar usuário` / `Erro ao redefinir senha` / `Erro ao remover admin` / `Erro ao remover usuário` / `Erro ao atualizar grupos` (each after `error.message \|\| `) | — |
| share | `Credenciais compartilhadas` / `Credenciais copiadas` / `Copie as credenciais:` | 102,111,113 |
| share body | `Acesso Notifique-me\nUsuário: {login}\nSenha: {pwd}` + optional `\nChave de aparelho: {key}` | 118 |
| loading | `Carregando usuários...` | 714 |
| empty | `Nenhum usuário cadastrado` | 720 |
| hint | `Toque no botão de grupos para ver ou editar a participação de cada usuário.` | 692 |
| table cells | `Sem nome` / `Sem grupo` / `Nunca abriu mensagem` / `{n} dia(s) sem entrar` / `{n} falha(s)` / `N/A` | 733,760,773,789,770,787 |
| search placeholder | `Buscar por nome, login, email, role ou tenant...` / `Buscar por nome, login, email ou grupo...` | 681 |
| confirms | `Remover {name}?` / `Tem certeza que deseja REMOVER este usuário?` / `Isso vai redefinir a senha e gerar novas credenciais para compartilhar. Continuar?` / `Isso vai redefinir a senha deste usuário e gerar novas credenciais para compartilhar. Continuar?` | 830,427,814,883 |
| diagnostic | `Gravação iniciada para {name}` / `Gravação encerrada. O relatório ficará disponível por 7 dias.` / `Falha ao iniciar gravação` / `Falha ao encerrar gravação` / `INICIANDO...` / `INICIAR GRAVAÇÃO` / `ENCERRANDO...` / `ENCERRAR GRAVAÇÃO` / `EXPORTAR JSON` / `Gravando agora — {n} evento(s) recebido(s).` / `GRAVAÇÕES` / `LINHA DO TEMPO` / `Selecione uma gravação.` / `Montando relatório...` / `Nenhuma gravação disponível.` / `GRAVANDO` / `ENCERRADA` / `Expira: {date}` / `{n} evento(s)` / `instalação: {…}…` / `Aguardando o usuário abrir ou utilizar o aplicativo durante a gravação.` | 281–1029 |
| edit dialog | `EDITAR USUÁRIO` / `Card informativo persistente` / `Mensagem fixa mostrada só pra esse usuário na tela de notificações (ex: "Troque o óleo em 12/07/2027"). Não some sozinha — fica até você desligar ou apagar o texto.` / `Nenhum (Sistema)` / `Compartilhar credenciais` / `SALVANDO...` / `SALVAR` | 1043–1161 |
| groups dialog | `GRUPOS DO USUÁRIO` / `Usuário:` / `Nenhum grupo encontrado. Crie grupos na tela “Groups”.` / `Cancelar` / `Salvar grupos` / `SALVANDO...` | 1179–1234 |
| legend | `Roles:` / `Owner = Super Admin do sistema` / `Admin = Administrador de um tenant` / `User = Usuário comum` | 1244–1252 |

## 1.10 tRPC procedures

| Procedure | Type | Params | Enabled when |
|---|---|---|---|
| `superadmin.listAdmins` | query | none | `isOwner` |
| `reseller.listAdmins` | query | none | `isReseller` |
| `tenant.listMyUsers` | query | none | tenant admin |
| `tenant.adminOverview` | query | none | tenant admin |
| `superadmin.listTenants` / `reseller.listTenants` | query | none | owner / reseller |
| `groups.list` | query | `{limit:200}` | tenant admin |
| `superadmin.createAdmin` / `reseller.createAdmin` | mutation | `{name, tenantId?, loginId, password, email?, role}` | — |
| `superadmin.updateAdmin` / `reseller.updateAdmin` | mutation | `{id, name, email?, tenantId?, role}` | — |
| `superadmin.resetAdminPassword` / `reseller.resetAdminPassword` | mutation | `{id, password}` | — |
| `superadmin.deleteAdmin` / `reseller.deleteAdmin` | mutation | `id` | — |
| `tenant.createUser` | mutation | `{name, loginId, password, email?, groupId?}` | — |
| `tenant.updateUser` | mutation | `{id, name, email?, announcementEnabled, announcementBody?}` | — |
| `tenant.deleteUser` | mutation | `{id}` | — |
| `tenant.resetUserPassword` | mutation | `{id, password}` | — |
| `tenant.getUserGroups` | query | `{id}` | groups dialog open |
| `tenant.setUserGroups` | mutation | `{userId, groupIds}` | — |
| `diagnosticCaptures.list` | query | `{userId}`, `refetchInterval 5000` | tenant admin + selected diagnostic user |
| `diagnosticCaptures.report` | query | `{captureId}`, `refetchInterval 5000` | tenant admin + selected capture |
| `diagnosticCaptures.start` / `.stop` | mutation | `{userId}` / `{captureId}` | — |

Invalidations after success: `superadmin.listAdmins`/`reseller.listAdmins`, `tenant.listMyUsers`, `tenant.getUserGroups`, `groups.list`.

## 1.11 Responsive differences

- Padding: `p-4` → `sm:p-8`.
- Header: stacked with `gap-4` → row at `sm`, button `w-full` → `sm:w-auto`.
- KPI band: 1 column → `md:grid-cols-5`.
- Table: always horizontal scroll (`overflow-x-auto`), no card/stacked variant, no column hiding.
- Row action buttons: never collapse into an overflow menu (up to 5 icon buttons side-by-side per row).
- Groups dialog footer: buttons `w-full` → `sm:w-auto`.
- Title `text-3xl` → `sm:text-4xl`.

## 1.12 Tabs / filters / search / pagination

- Tabs: **absent**. Filters: **absent** (role/tenant filtering not offered).
- Search: one input, client-side over `name, email, openId, loginId, role, groupNames[], tenantId` (L334–351), case-insensitive `includes`, instant, no debounce.
- Pagination: **absent** (`groups.list` limit 200 is a hard cap; user lists are unpaginated).

---

# 2. Groups (`client/src/pages/Groups.tsx`)

## 2.1 Route and authorized profiles

- Route: **absent** (not declared in file). Component `Groups`.
- **No `useAuth`, no role check in the page.** It unconditionally calls tenant-scoped `tenant.listMyUsers` and `groups.*` and always shows the tenant variant (no owner/reseller branch). Access control therefore lives outside the audited files. Any non-tenant role would receive tenant procedures' errors, which are not rendered (see 2.8).

## 2.2 Title / subtitle

```
L144  <div className="p-4 sm:p-8">
L145  <div className="mb-6 flex items-start justify-between gap-3">
L147  <h1 className="text-2xl sm:text-3xl font-semibold">Grupos</h1>
L148  <p className="text-sm text-muted-foreground">Crie grupos e gerencie membros.</p>
```

`h1`, sentence case "Grupos", **no accent bar**, no uppercase, `font-semibold` (lighter than Users/Schedule). Subtitle always the same.

## 2.3 Top-to-bottom section order

| # | Section | Desktop | Mobile | Classes |
|---|---|---|---|---|
| 1 | Header (title block + `Novo grupo`) | row, `items-start`, button right | row, button stays on the right (may squeeze) | `mb-6 flex items-start justify-between gap-3`; button has no `w-full` |
| 2 | KPI + search band (4 cells) | 4 columns | 1 column | `grid gap-3 mb-4 sm:grid-cols-4` |
| 3 | Counter line | two ends | two ends, same row | `mb-3 flex items-center justify-between text-sm text-muted-foreground` |
| 4 | Group list | vertical stack of cards (`grid gap-3`, one column at every breakpoint) | same | `grid gap-3` |
| 5 | Members dialog | centered, `sm:max-w-xl`, `sm:max-h-[90vh]` | full-height sheet | see 2.7 |

There is **no table** on this page; groups are cards. Card internals: `rounded-2xl border border-border bg-card p-4 flex flex-col sm:flex-row sm:items-center justify-between gap-3`; buttons `flex flex-wrap gap-2`.

## 2.4 Cards

KPI cards: `rounded-2xl border border-border bg-card p-4` (1 px border, unlike Users' 2 px); label `text-xs uppercase tracking-wide text-muted-foreground`; value `mt-2 text-2xl font-semibold` (not mono, not 3xl).

| # | Label | Value |
|---|---|---|
| 1 | `Total de grupos` | `groups.overview.totalGroups ?? groups.list.total ?? groups.length ?? 0` |
| 2 | `Participações em grupos` | `groups.overview.totalParticipations ?? Σ memberCount`; sub-line `{groupedUsers} usuário(s) vinculados` |
| 3 | `Taxa média de leitura` | client-computed `round(Σ readCount / Σ deliveredCount × 100)` or 0, rendered `{n}%` |
| 4 | `Busca global` | search input (icon `Search` absolute left, `pl-9`, placeholder `Buscar grupo por nome, descrição ou ID...`) |

Group cards (one per group, L229–316):
- Name row: `Users` icon 16 px `text-muted-foreground` + `g.name` (`font-medium truncate`, `min-w-0` container).
- Description: `text-sm text-muted-foreground mt-1 line-clamp-2` (hidden when empty).
- Meta: `{memberCount} membro(s) neste grupo • leitura {readRate}%` (`mt-2 text-xs text-muted-foreground`).
- Buttons: `Membros` (secondary, `Users` icon), `Editar` (outline, `Edit2` icon), `Remover` (destructive, `Trash2` icon); all `gap-2`, `flex flex-wrap gap-2` container, right side on `sm`.

## 2.5 Form fields

### Create dialog (L161–189)

| Field | Label | Input | Placeholder | Required | Validation |
|---|---|---|---|---|---|
| name | `Nome` | text, no `border-2` | **absent** | no HTML `required` | JS: `!form.name.trim()` → `toast.error("Informe o nome")` |
| description | `Descrição (opcional)` | `Textarea` | **absent** | no | trimmed; empty → `undefined` |

Submit `Criar` / `Salvando...`, `w-full`, disabled `createMutation.isPending`. No cancel.

### Edit dialog (L271–301)

| Field | Label | Input | Placeholder | Required |
|---|---|---|---|---|
| name | `Nome` | text | absent | no (trimmed; empty → `undefined`, i.e. field not sent) |
| description | `Descrição` (no "(opcional)") | Textarea | absent | no |

Submit `Salvar` / `Salvando...`, `w-full`, disabled `updateMutation.isPending`. No cancel.

### Members dialog
No text fields. Search: **absent** (full user list rendered). Rows are `<label>` with `Checkbox` (`mt-1 shrink-0`) + name `{u.name || u.email || u.openId}` (`font-medium leading-tight break-words`) + `{u.email || u.openId}` (`text-xs break-all`).

## 2.6 Buttons / links

| Label | Icon | Position | Enabled | Action |
|---|---|---|---|---|
| `Novo grupo` | `Plus` 16 px | Header right | always | create dialog |
| `Membros` | `Users` 16 px | Group card, first | always | members dialog |
| `Editar` | `Edit2` 16 px | Group card | always | edit dialog (per card) |
| `Remover` | `Trash2` 16 px, destructive | Group card, last | always (no pending disable) | `confirm("Remover este grupo?")` → delete |
| `Criar` / `Salvando...` | — | Create dialog | pending | submit |
| `Salvar` / `Salvando...` | — | Edit dialog | pending | submit |
| `Fechar` | — | Members footer, secondary, `h-11 w-full` | always | close |
| `Salvar membros` / `Salvando...` | — | Members footer, primary, `h-11 w-full` | `setMembersMutation.isPending` | save |

No links. No icons on dialog buttons.

## 2.7 Dialogs

### D1 — New group (L151–191)
`DialogContent className="sm:max-w-lg"`. Title `Novo grupo` (plain, not mono, no caps). Body: Nome, Descrição (opcional). Confirm `Criar`. Cancel **absent**.

### D2 — Edit group (L251–302), one Dialog instance per card, controlled by `editing?.id === g.id`
Title `Editar grupo`. Body: Nome, Descrição. Confirm `Salvar`. Cancel **absent**.

### D3 — Members (L331–389)
- Container classes (exact, L332): `w-[calc(100vw-0.75rem)] max-w-[96vw] sm:max-w-xl p-0 gap-0 rounded-2xl overflow-hidden border border-border bg-card shadow-2xl top-[max(0.5rem,env(safe-area-inset-top))] bottom-[max(0.5rem,env(safe-area-inset-bottom))] h-auto max-h-none translate-y-0 sm:top-[50%] sm:bottom-auto sm:h-auto sm:max-h-[90vh] sm:translate-y-[-50%]`.
- Header: `Membros — {group.name}` (`pr-8 text-left`) + subtitle `Selecione os usuários que farão parte do grupo.`
- Body: scroll area `h-full rounded-2xl border border-border bg-background/60 overflow-y-auto overscroll-contain sm:h-auto sm:max-h-[58vh]`; rows `flex items-start gap-3 rounded-xl px-2 py-3 sm:px-3 hover:bg-muted/40`.
- Footer: `grid grid-cols-1 sm:grid-cols-2 gap-2 … pb-[max(0.9rem,calc(env(safe-area-inset-bottom)+0.75rem))] border-t border-border bg-card/95 backdrop-blur supports-[backdrop-filter]:bg-card/90 shadow-[0_-10px_30px_-24px_rgba(0,0,0,0.85)]`.
- Confirm `Salvar membros`, cancel `Fechar`.

## 2.8 List, states, strings

- Rendering: cards, not a table; **no loading state** (`groupsQuery.isLoading` only gates the "empty created" box), **no error state**, no skeleton.
- Empty search result (`!filteredGroups.length`, always rendered): `rounded-2xl border border-dashed border-border bg-card p-8 text-center text-sm text-muted-foreground` → `Nenhum grupo encontrado para a busca atual.` (this also shows when there are zero groups at all).
- Empty database (`!groups.length && !isLoading`): `rounded-2xl border border-dashed border-border p-10 text-center text-sm text-muted-foreground` → `Nenhum grupo criado.`
- Members loading: `Carregando membros...` (`p-6 text-center text-sm`); members empty: `Nenhum usuário no tenant.`

| Kind | String |
|---|---|
| title/subtitle | `Grupos` / `Crie grupos e gerencie membros.` |
| toasts | `Grupo criado`, `Grupo atualizado`, `Grupo removido`, `Membros atualizados`, `Informe o nome`, plus raw `e.message` on error |
| counters | `{n} grupo(s) exibido(s)` / `{n} usuário(s) disponíveis para vínculo` |
| confirm | `Remover este grupo?` |
| dialog titles | `Novo grupo` / `Editar grupo` / `Membros — {name}` |
| meta | `{n} membro(s) neste grupo • leitura {n}%` |

## 2.9 tRPC procedures

`groups.list({limit:200})`, `groups.overview()`, `tenant.listMyUsers()`, `groups.create({name, description?})`, `groups.update({id, name?, description?})`, `groups.delete({id})`, `groups.getMembers({groupId})` (enabled when a group is selected), `groups.setMembers({groupId, memberUserIds})`.
Invalidations: `groups.list` after every mutation; `groups.getMembers` after save.

## 2.10 Responsive

- `p-4 sm:p-8`; `h1 text-2xl sm:text-3xl`.
- KPI band 1 col → `sm:grid-cols-4`.
- Group card column → row at `sm` (`flex-col sm:flex-row sm:items-center`); buttons `flex-wrap`.
- Members dialog: mobile full-height sheet with safe-area insets; desktop centered, `sm:max-w-xl`, `sm:max-h-[90vh]`, list `sm:max-h-[58vh]`; footer 1 col → `sm:grid-cols-2`.
- Header button does not go full-width on mobile (unlike Users/Schedule).

## 2.11 Tabs / filters / search / pagination

Search only (name, description, `String(id)`), instant, no debounce; no clear button; no pagination (limit 200); no sorting controls (backend order).

---

# 3. Owner/Reseller area (`client/src/pages/SuperAdmin.tsx`)

## 3.1 Route and authorized profiles

- Route: **absent** in file. Component `SuperAdmin`.
- Allowed: `isOwner` **or** `isReseller` (L65). Others: `useEffect` fires `toast.error("Acesso negado.")` and `setLocation("/dashboard")` (L64–69) — the only explicit redirect string found.
- Three render states:
  1. `loading` → `<div className="p-8 flex items-center justify-center"><p className="text-muted-foreground">Carregando...</p></div>` (L358–366).
  2. not owner/reseller → denied card: `brutalist-card p-8 text-center`, `AlertCircle` 64 px destructive, `h1 text-2xl font-bold text-destructive` `Acesso Negado`, `Esta página é exclusiva para o Owner e Revendas.`, `Seu role atual: {role || 'desconhecido'}` (L368–385).
  3. normal.
- Owner vs reseller differences: title/subtitle, mutation family (`superadmin.*` vs `reseller.*`), and the owner-only renewal call `tenant.renewSubscription` (reseller uses `reseller.renewSubscription`).

## 3.2 Title / subtitle

```
L389  <div className="p-8">
L390  <div className="mb-8 flex items-center justify-between">
L392  <h1 className="text-4xl font-bold text-foreground mono mb-2 flex items-center gap-3">
L393    <Crown className="w-10 h-10 text-primary" />
L394    {isOwner ? "ÁREA DO DONO" : "ÁREA DA REVENDA"}
L396  <div className="h-1 w-32 bg-primary"></div>
L397  <p className="text-muted-foreground mt-2">…</p>
```

Subtitle owner `Gerencie todos os clientes e licenças do sistema.`; reseller `Gerencie apenas os clientes da sua revenda.`. Title fixed at `text-4xl` (no `sm:` step), Crown 40 px inline before the text.

## 3.3 Top-to-bottom section order

| # | Section | Desktop | Mobile | Classes |
|---|---|---|---|---|
| 1 | Header (title + `Novo Cliente`) | row, `justify-between` | **stays a row** (no `flex-col`), title + button share the width | `mb-8 flex items-center justify-between` |
| 2 | KPI band (3 cards) | 3 columns | 1 column | `grid grid-cols-1 md:grid-cols-3 gap-6 mb-8` |
| 3 | "Gerenciamento de Licenças" + tenant list | heading row, list `grid gap-4` | same, cards stack | `space-y-4`; heading `text-xl font-bold uppercase flex items-center gap-2` |
| 4 | Tenant cards | row layout (`sm:flex-row sm:items-center sm:justify-between`) | column, actions row right-aligned | `brutalist-card p-6 bg-card border-4 border-border flex flex-col gap-4 …` |

Dialogs (create, branding, renew, expiry) are overlays after the list.

## 3.4 Cards

KPI cards use the `Card` primitive: `border-4 border-border brutalist-card`; `CardHeader flex flex-row items-center justify-between pb-2`; `CardTitle text-sm font-bold uppercase`; icon 16 px `text-primary`; value `text-3xl font-bold mono`, `stats?.field || 0`.

| # | Label | Field | Icon |
|---|---|---|---|
| 1 | `Total de Clientes` | `stats.totalTenants` | `Building2` |
| 2 | `Usuários Totais` | `stats.totalUsers` | `Users` |
| 3 | `Notificações Enviadas` | `stats.totalNotifications` | `Bell` |

Tenant card (L534–636): icon tile `p-4 bg-secondary border-2 border-border` with `Building2` 32 px; `h3 text-xl font-bold uppercase` tenant name; `p text-sm text-muted-foreground mono` `slug: {slug}`; badge row `flex gap-3 mt-2 flex-wrap`: plan badge (`uppercase`; `bg-purple-500` for `enterprise`, `bg-blue-500` for `pro`, default otherwise), status badge (`variant={active ? "default" : "destructive"}`, uppercase), expiry text `text-xs flex items-center gap-1 text-muted-foreground` with `Calendar` 12 px → `Expira em: dd/MM/yyyy` (date-fns `format(...,"dd/MM/yyyy")`) or `N/A`, or `Data Inválida` on parse error.
Actions container `flex gap-2 w-full sm:w-auto justify-end` (**no `flex-wrap`**; each button `w-full sm:w-auto` → on mobile five buttons squeeze into one row).

## 3.5 Form fields

### Create tenant dialog (L412–483)

| Field | Label | Input | Placeholder | Required | Helper |
|---|---|---|---|---|---|
| name | `Nome da Empresa` | text `border-2` | `Ex: Academia Fit` | yes | — |
| slug | `Slug (Identificador único)` | text; `onChange` lowercases and replaces whitespace with `-` | `ex: academia-fit` | yes | `Será usado como identificador único. Use apenas letras minúsculas e hífens.` |
| plan | `Plano` | Select (`grid grid-cols-2 gap-4` with months) | — | yes (default `basic`) | items `Basic` / `Pro` / `Enterprise` |
| months | `Meses de Licença` | `type="number"` `min={1}` | none | yes | `parseInt(...) \|\| 1`, default 1, no max |
| logo | `Logo inicial (opcional)` | `type="file" accept="image/png,image/jpeg,image/webp"` | — | no | `PNG, JPG ou WebP, até 2 MB.` |

Client checks on logo (L83–84): type must be png/jpeg/webp → `Use PNG, JPG ou WebP`; size > 2 MB → `Logo acima de 2 MB`.

### Branding dialog (L648–706)

| Field | Label | Placeholder | Type | Notes |
|---|---|---|---|---|
| brandName | `Nome da marca` | `Ex: NATV de Sua Casa` | text | trimmed, empty → `null` |
| logo | `Logo da empresa` | — | file (png/jpeg/webp) | helper `PNG, JPG ou WebP, até 2 MB.`; current logo `<img>` `h-20 w-20 object-contain border-2 border-border` alt `Logo atual` |
| brandPrimaryColor | `Cor principal` | `#e11d48` | text (free text, no color picker) | trimmed → `null` |
| supportPhone | `Telefone de suporte` | `83999999999` | text | no mask/validation |
| pixKey | `Chave PIX` | `Sua chave PIX` | text | — |
| mercadoPagoLink | `Link Mercado Pago` | `https://link.mercadopago.com.br/suaempresa` | text/url | helper `Cole o link de pagamento com ou sem https://.`; normalized: prepend `https://` if no scheme; invalid → toast `Link Mercado Pago inválido. Informe um endereço válido.` |

### Renew dialog (L723–752)

| Field | Label | Type | Placeholder | Required | Constraints | Helper |
|---|---|---|---|---|---|---|
| months | `Quantos meses deseja adicionar?` | `type="number"` | `Ex: 12` | yes | `min={1} max={36}`, default 1 | `A nova data de vencimento será calculada a partir da data atual de expiração.` |

### Expiry dialog (L762–782)

| Field | Label | Type | Required | Helper |
|---|---|---|---|---|
| expiresAt | `Data de vencimento` | `type="date"` (value `yyyy-mm-dd`, prefilled from current expiry) | no | `Você pode deixar vazio para remover a data de expiração.` |

Sent as `new Date(v + "T00:00:00.000Z").toISOString()` or `null`.

## 3.6 Buttons

| Label | Icon | Position | Enabled | Action |
|---|---|---|---|---|
| `Novo Cliente` | `Plus` 16 px, `bg-primary gap-2` | Header right (no responsive width) | always | create dialog |
| `Renovar` | `RefreshCw` 16 px | Tenant card actions | always | sets tenant + months=1, opens renew dialog |
| `Vencimento` | `Calendar` 16 px | Tenant card actions | always | prefills date, opens expiry dialog |
| `Editar` | `Palette` 16 px | Tenant card actions | always | **branding** dialog (not name/slug edit) |
| `Limpar` | `Eraser` 16 px, `text-amber-300 hover:text-amber-200` | Tenant card actions | disabled `clearTenantBranding.isPending` | `confirm("Remover todo o branding deste tenant?")` → nulls all branding fields |
| (icon only) | `Trash2` 20 px, ghost destructive `w-[52px] shrink-0` | Tenant card actions, last | always | `confirm("Tem certeza que deseja remover este cliente? Todos os usuários serão desassociados.")` → delete |
| `CADASTRAR CLIENTE` / `CADASTRANDO...` | — | Create dialog sticky footer, `w-full bg-primary` | `createTenant.isPending` | submit |
| `SALVAR BRANDING` / `SALVANDO...` | — | Branding footer, `w-full bg-primary` | `updateTenantBranding.isPending` | submit |
| `CONFIRMAR RENOVAÇÃO` / `RENOVANDO...` | — | Renew footer, `w-full bg-primary` | `renewSubscription.isPending` | submit |
| `SALVAR` / `SALVANDO...` | — | Expiry footer, `w-full bg-primary` | `setExpiryDate.isPending` | submit |

Tenant action buttons are `variant="outline" size="sm" className="border-2 gap-2 w-full sm:w-auto"`. No cancel buttons in any dialog; no links.

## 3.7 Dialogs

| Dialog | Title | Container | Fields | Confirm | Cancel |
|---|---|---|---|---|---|
| Create tenant | `CADASTRAR NOVO CLIENTE` (`text-2xl mono`) | `DialogContentScrollable bg-card border-4 border-border` | name, slug, plan+months (2-col grid), logo | `CADASTRAR CLIENTE` | absent |
| Branding | `EDITAR BRANDING` (`text-2xl mono`) | `bg-card border-4 border-border` | brandName, logo+preview, color, phone, pix, MP link | `SALVAR BRANDING` | absent |
| Renew | `RENOVAR ASSINATURA` (`text-2xl mono`) | same | months | `CONFIRMAR RENOVAÇÃO` | absent |
| Expiry | `DEFINIR VENCIMENTO` (`text-2xl mono`) | same | date | `SALVAR` | absent |

Create/branding/renew/expiry bodies are wrapped in `DialogBody className="space-y-4"`, footers in `DialogFooterSticky`.

## 3.8 List states (tenant list)

- Loading: `div className="p-12 text-center animate-pulse"` → `Carregando clientes...`
- Empty (`tenants?.length === 0`): `div className="p-12 border-4 border-dashed border-border text-center text-muted-foreground"` → `Nenhum cliente cadastrado ainda. Clique em "Novo Cliente" para começar.` (straight double quotes).
- Error: **absent**. `tenants === undefined` (non-loading) falls into the list branch and renders an empty grid.
- No table, no pagination, no search, no per-tenant user list.

## 3.9 Exact strings

| Kind | String |
|---|---|
| access | `Acesso negado.` / `Carregando...` / `Acesso Negado` / `Esta página é exclusiva para o Owner e Revendas.` / `Seu role atual:` / `desconhecido` |
| titles | `ÁREA DO DONO` / `ÁREA DA REVENDA` |
| subtitles | `Gerencie todos os clientes e licenças do sistema.` / `Gerencie apenas os clientes da sua revenda.` |
| section | `Gerenciamento de Licenças` |
| badges | plan raw value (`basic`/`pro`/`enterprise`, uppercased by CSS), status raw value (`active`, …) |
| expiry | `Expira em: {date}` / `N/A` / `Data Inválida` |
| success | `Cliente cadastrado com sucesso!` / `Cliente removido.` / `Assinatura renovada até {dd/mm/yyyy}` / `Vencimento atualizado!` / `Branding atualizado!` / `Branding removido!` |
| errors | `Erro ao criar cliente` / `Erro ao remover cliente` / `Erro ao renovar: {msg}` / `Erro ao atualizar vencimento` / `Erro ao salvar branding` / `Erro ao remover branding` / `Erro ao enviar logo` / `Cliente criado, mas a logo falhou` / `Falha ao enviar logo` / `Use PNG, JPG ou WebP` / `Logo acima de 2 MB` / `Link Mercado Pago inválido. Informe um endereço válido.` |
| loading/empty | `Carregando clientes...` / `Nenhum cliente cadastrado ainda. Clique em "Novo Cliente" para começar.` |
| dialog labels | see 3.5 / 3.7 |

## 3.10 tRPC procedures

| Procedure | Type | Notes |
|---|---|---|
| `superadmin.getStats` / `reseller.getStats` | query | KPI band |
| `superadmin.listTenants` / `reseller.listTenants` | query | tenant list |
| `superadmin.createTenant` / `reseller.createTenant` | mutation | `{name, slug, plan, months}`; owner response uses `data.tenantId`, reseller uses `data.id` |
| `superadmin.deleteTenant` / `reseller.deleteTenant` | mutation | `tenant.id` |
| `tenant.renewSubscription` | mutation (owner path) | `{tenantId, months}` → `{newExpiry}` |
| `reseller.renewSubscription` | mutation (reseller path) | `{tenantId, months}` |
| `superadmin.setExpiryDate` / `reseller.setExpiryDate` | mutation | `{id, expiresAt}` |
| `superadmin.updateTenant` / `reseller.updateTenant` | mutation | `{id, brandName, brandPrimaryColor, supportPhone, pixKey, mercadoPagoLink}` (+ `null`s for clear; `brandLogoUrl` only in clear payload) |
| `tenant.uploadLogo` | mutation | `{tenantId, filename, mimeType, fileData(dataURL)}` → `{url}` |

## 3.11 Responsive

- `p-8` at all sizes (no `p-4` step).
- Header: no stacking; title `text-4xl` + button on one row on phones.
- KPI band 1 → 3 columns at `md`; `gap-6`.
- Tenant card column → row at `sm`; action row `justify-end` with five `w-full sm:w-auto` buttons and no wrap.
- Dialogs: only `border-4`/`mono` overrides; width from primitive.

## 3.12 Tabs / filters / search / pagination

All **absent** (no tenant search, filter by status/plan, or paging).

---

# 4. Schedule (`client/src/pages/Schedule.tsx`)

## 4.1 Route and authorized profiles

- Route: **absent** in file. Component `SchedulePage`.
- `const { isOwner } = useAuth()` (L47). Two modes, no redirect/denied screen in this file (guard outside audited scope).
- Owner vs tenant admin differences:

| Aspect | Owner | Non-owner (admin tenant) |
|---|---|---|
| Tenant selector in header | yes, `w-full sm:w-[280px]`, auto-selects first tenant | absent |
| `schedules.list` args | `{limit:100, tenantId}` | `{limit:100}` |
| Credits card | absent | `Créditos de hoje` |
| Failure banner | yes | yes |
| Users source in composer | `superadmin.listAdmins`, client-filtered by `tenantId`, label `Admins específicos` | `tenant.listMyUsers`, label `Usuários específicos` |
| Target option `Grupos` | hidden | shown |
| `Reações do segmento` field | hidden | shown |
| Timeline args | `{id, tenantId}` | `{id}` |
| Mutations | all receive `tenantId` | `tenantId: undefined` |
| Template apply | does not overwrite `feedbackSegment` | overwrites with `template.segment` |

## 4.2 Title / subtitle

```
L470  <div className="p-4 sm:p-8">
L471  <div className="mb-6 sm:mb-8 flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
L473  <h1 className="text-3xl sm:text-4xl font-bold text-foreground mono mb-2">AGENDAMENTOS</h1>
L474  <div className="h-1 w-32 bg-primary"></div>
```

`h1`, uppercase, accent bar; **subtitle absent**.

## 4.3 Top-to-bottom section order

| # | Section | Desktop | Mobile | Classes |
|---|---|---|---|---|
| 1 | Header: title / tenant select (owner) / failure banner / credits card (non-owner) / `Novo Agendamento` | one row, centered, space-between | column, `gap-4`; order = title, tenant select, banner, credits, button | `mb-6 sm:mb-8 flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between`; button `w-full sm:w-auto` |
| 2 | Search bar | left-aligned, capped | full width up to cap | `mb-5`; input `max-w-xl` |
| 3 | KPI band (5 cells) | 5 columns at `xl`, 2 at `sm` | 1 column | `grid gap-3 sm:grid-cols-2 xl:grid-cols-5 mb-5` |
| 4 | Schedule list | stacked cards, row layout | stacked cards, column layout | `grid gap-4`; card `brutalist-card p-4 sm:p-6 flex flex-col gap-4 sm:flex-row sm:items-start sm:justify-between` |
| 5 | Timeline dialog | overlay | overlay | `max-w-2xl` |

Header sub-blocks:
- Failure banner (L494–499): `rounded-2xl border border-red-500/40 bg-red-500/10 p-4 text-sm`, `font-semibold text-red-300` `Atenção: há agendamentos com falha`, body `text-red-100/80 mt-1`.
- Credits card (L501–512): `rounded-2xl border border-border bg-card p-4 text-sm min-w-[280px]`; `Créditos de hoje`; value `text-2xl font-bold text-primary` + `restantes`; `Usados: {creditsUsed} de {limit}`; refetch every 30 s.

## 4.4 Cards

KPI cells: `rounded-2xl border border-border bg-card p-4`; label `text-xs text-muted-foreground` (no uppercase, unlike Users/Groups); value `mt-1 text-2xl font-bold`.

| # | Label | Value | Colour |
|---|---|---|---|
| 1 | `Total` | `schedules.length` | default |
| 2 | `Ativos` | `isActive` count | `text-emerald-400` |
| 3 | `Aguardando` | active with empty `lastRunStatus` | `text-amber-300` |
| 4 | `Concluídos` | `lastRunStatus === "sent"` | `text-primary` |
| 5 | `Com alerta` | `lastRunStatus ∈ {failed, partial}` | `text-red-400` |

Schedule card content:
- Icon tile `p-3 bg-secondary border-2 border-border shrink-0` + `Clock` 24 px.
- `h3 font-bold text-lg break-words` = title.
- Meta row `flex flex-col sm:flex-row sm:flex-wrap sm:gap-x-4 mt-1 text-sm text-muted-foreground`: `Calendar` 12 px + `new Date(scheduledFor).toLocaleString(undefined, { timeZone: 'America/Fortaleza' })`; recurrence badge when ≠ `none`: `RefreshCw` 12 px + `{RECURRENCE.toUpperCase()}` (`text-primary font-bold mono`).
- Target row: `Users` 12 px + `{target.label}` (`font-medium text-foreground/90`), then `{target.detail}` truncated.
- Badges `mt-3 flex flex-wrap gap-2`: active `ATIVO` (`border-chart-2 text-chart-2`) / `PAUSADO` (`border-muted text-muted-foreground`) — `px-2.5 py-1 text-[10px] font-bold border-2`; run badge `px-2.5 py-1 text-[10px] font-bold border` with status colours: `ENVIADO` emerald, `FALHOU` red, `PROCESSANDO` amber, `PARCIAL` amber-200, `AGUARDANDO`/`PAUSADO` muted.
- Last-run box `mt-3 rounded-xl border border-border/70 bg-secondary/20 p-3 text-sm space-y-1.5`: heading `Última execução`; `formatDateTime(lastRunAt)` or `Ainda não executado`; `Sucesso: n • Falha: n • Alvos: n`; optional `Motivo da falha: {msg}` (failed) or `Detalhe: {msg}`; when never run: `O status deste agendamento também gera aviso na caixa de entrada administrativa quando houver execução, falha ou envio parcial.`
- Actions `flex items-center justify-between sm:justify-end gap-2 shrink-0`.

Target summary formatting (L436–453): `all` → `Todos`; `users` → `Usuários ({n})` + first 3 names `, `-joined and ` +{rest}`; groups: 1 group → **`users grupo {name}`** (literal, likely a bug), otherwise `Grupos ({n})` + same detail pattern.

## 4.5 Form fields (composer modal)

Order inside `MessageComposerContent` → header → form → `DialogBody` (`max-w-2xl` column, `gap-4`):

1. Template picker (toggle).
2. `Destinatários` card.
3. `Agendamento` card (`grid grid-cols-1 gap-3 sm:grid-cols-2`).
4. Title bubble (`ml-auto w-[92%] max-w-xl rounded-2xl rounded-br-md`).
5. Hint text (centered, muted).
6. Sticky footer: message textarea + submit.

| Field | Label | Control | Placeholder | Required | Options / notes |
|---|---|---|---|---|---|
| targetType | `Destinatários` | Select | — | no `required` attr; default `all` | `Todos`; `Grupos` (non-owner); `Admins específicos` (owner) / `Usuários específicos` |
| targetIds | (chips/picker) | Checkboxes | — | no | picker opens when targetType ≠ `all`; chips show first 8 + `+n` + `Alterar` |
| scheduledFor | `Data e hora` | `datetime-local` | none | yes | stored local `yyyy-MM-ddTHH:mm` |
| recurrence | `Recorrência` | Select | — | no `required` attr; default `none` | `Uma vez`, `Hora`, `Diária`, `Semanal`, `Mensal`, `Anual` |
| priority | `Prioridade` | Select | — | no `required` attr; default `normal` | `Normal`, `Importante`, `Urgente` |
| feedbackSegment | `Reações do segmento` | Select | — | no `required` attr; default `generic` | options from `marketing.segmentsCatalog` (raw strings); non-owner only |
| title | `Título` (small uppercase caption, not `Label`) | Input, borderless | `Título da mensagem` | yes | — |
| content | (none) | Textarea, borderless, `max-h-32 min-h-10 resize-none` | `Mensagem` | yes | — |
| templateSearch | (none) | Input in picker | `Buscar modelo...` | no | — |
| qGroups | (none) | Input in picker | `Buscar grupo...` | no | — |
| qUsers | (none) | Input in picker | `Buscar usuário (nome, email ou login)...` | no | — |

Validation: `if (!title || !content || !scheduledFor) toast.error("Preencha todos os campos obrigatórios")` (L281–284) plus HTML `required`. No inline field errors.

Template picker block: caption `Modelos de texto`, hint `Toque em um modelo para preencher o agendamento.`, close `X`; loading `Carregando modelos...`; empty `Nenhum modelo encontrado.`; each template: title, scope pill (`text-[10px] uppercase`), 2-line body preview, footer `{segment} · {category}`.

## 4.6 Buttons

| Label | Icon | Position | Enabled | Action |
|---|---|---|---|---|
| `Novo Agendamento` | `Plus` 16 px | Header, last; `w-full sm:w-auto` | always | opens composer in create mode (resets form) |
| back arrow (icon, `aria-label="Voltar"`) | `ChevronLeft` 20 px, ghost circle 40 px | Composer header, first | always | closes composer |
| `Modelos` | `BookOpen` 16 px | Composer header, right; variant toggles secondary/ghost | always | toggles template picker |
| close template picker (icon) | `X` 16 px, ghost 32 px | Template picker header | always | closes picker |
| template row (whole card) | — | Template list | always | applies template + toast |
| `Alterar` | — | Chips row, ghost `h-7 rounded-full text-xs` | shown when picker closed and chips exist | reopens picker |
| chip remove (icon) | `X` 12 px | Each chip | always | unchecks id |
| `Mostrar mais grupos` | — | Group picker, outline full width | when `availableGroups.length > visibleGroupsCount` | +50 |
| `Mostrar mais usuários` | — | User picker, outline full width | when more than visible | +50 |
| submit (icon, `aria-label` `Salvar agendamento`/`Confirmar agendamento`, `title` `Salvar`/`Agendar`) | `Calendar` 20 px, or `RefreshCw` spinning while loading; 44 px circle | Sticky footer, right of textarea | `loading` | save/create |
| `Timeline` (text) | — | Card actions, first, outline | always | opens timeline dialog |
| pause/play (icon, `title` `Pausar`/`Ativar`) | `Pause`/`Play` 20 px | Card actions | always | toggle |
| edit (icon, `title` `Editar`) | `Pencil` 20 px | Card actions | always | opens composer prefilled |
| delete (icon, **no title**) | `Trash2` 20 px destructive | Card actions, last | always | `confirm("Excluir este agendamento?")` |

## 4.7 Dialogs

### D1 — Composer (`Programar mensagem` / `Editar agendamento`), L514–661
- Container `MessageComposerContent` (full-screen composer on mobile; classes not audited). Header: back button, `Calendar` icon in `bg-primary/10` circle, `DialogTitle text-base sm:text-lg`, subtitle target summary (`Todos` or `{n} grupo(s)` / `{n} admin(s)` / `{n} usuário(s)`), `Modelos` button.
- Body: blocks listed in 4.5, each `rounded-2xl border bg-card p-3 shadow-sm`; closing pickers on outside pointer-down (`pointerdown` capture listener).
- Footer: `shrink-0 border-t bg-background p-3 sm:p-4`, textarea in `rounded-2xl border bg-card px-3 py-1.5`, circular submit.
- Confirm: icon submit. Cancel: back arrow / overlay / Esc; closing resets the form.

### D2 — Timeline (L800–825)
- Title `Timeline do agendamento`, `max-w-2xl`. Loading `Carregando timeline...`; empty `Nenhum evento encontrado.`; items `rounded-xl border border-border p-3` with `item.title`, optional `item.description`, right-aligned `formatDateTime(item.at)` (`whitespace-nowrap`). No confirm/cancel.

## 4.8 List states

- Loading: **absent** (`listSchedules.isLoading` not used → empty-state text shows while first load is in flight).
- Empty: `brutalist-card p-12 text-center text-muted-foreground` → `Nenhum agendamento programado.` (no schedules) or `Nenhum agendamento encontrado para a busca atual.` (search no match).
- Error: **absent**.
- Order: client-side ascending by `scheduledFor` (L704).
- No table; no pagination.

## 4.9 Exact strings

| Kind | String |
|---|---|
| title | `AGENDAMENTOS` |
| header | `Selecionar tenant` (select placeholder) / `Créditos de hoje` / `restantes` / `Usados: {n} de {n}` / `Atenção: há agendamentos com falha` / `Verifique os cartões abaixo. Quando um agendamento falhar, o admin verá o motivo e a última tentativa.` |
| button | `Novo Agendamento` |
| composer | `Programar mensagem` / `Editar agendamento` / `Modelos` / `Modelos de texto` / `Toque em um modelo para preencher o agendamento.` / `Buscar modelo...` / `Carregando modelos...` / `Nenhum modelo encontrado.` / `Modelo aplicado. Você pode editar antes de agendar.` / `Destinatários` / `Todos` / `Grupos` / `Admins específicos` / `Usuários específicos` / `Alterar` / `Buscar grupo...` / `Buscar usuário (nome, email ou login)...` / `Nenhum grupo encontrado.` / `Nenhum usuário encontrado.` / `Carregando usuários...` / `Mostrar mais grupos` / `Mostrar mais usuários` / `Agendamento` / `Data e hora` / `Recorrência` / `Prioridade` / `Reações do segmento` / `Título` / `Título da mensagem` / `Defina quando a mensagem será enviada e escreva o conteúdo abaixo.` / `Mensagem` / `Uma vez`, `Hora`, `Diária`, `Semanal`, `Mensal`, `Anual` / `Normal`, `Importante`, `Urgente` |
| aria | `Voltar`, `Salvar agendamento`, `Confirmar agendamento`; titles `Salvar`, `Agendar` |
| validation | `Preencha todos os campos obrigatórios` |
| success | `Agendamento criado com sucesso!` / `Agendamento atualizado!` / `Agendamento removido` |
| errors | `Erro ao agendar: {msg}` / `Erro desconhecido` / `Erro ao remover` / `Erro ao alterar status` |
| confirm | `Excluir este agendamento?` |
| search | `Buscar agendamento por título, conteúdo ou destinatário...` |
| KPI | `Total` / `Ativos` / `Aguardando` / `Concluídos` / `Com alerta` |
| empty | `Nenhum agendamento programado.` / `Nenhum agendamento encontrado para a busca atual.` |
| card | `ATIVO` / `PAUSADO` / `ENVIADO` / `FALHOU` / `PROCESSANDO` / `PARCIAL` / `AGUARDANDO` / `Última execução` / `Ainda não executado` / `Sucesso:` / `Falha:` / `Alvos:` / `Motivo da falha: ` / `Detalhe: ` / `O status deste agendamento também gera aviso na caixa de entrada administrativa quando houver execução, falha ou envio parcial.` / `Todos` / `Usuários ({n})` / `Grupos ({n})` / `users grupo {name}` / `Usuário #{id}` / `Admin #{id}` / `Grupo #{id}` |
| timeline | `Timeline do agendamento` / `Carregando timeline...` / `Nenhum evento encontrado.` |

## 4.10 tRPC procedures

| Procedure | Type | Args | Enabled |
|---|---|---|---|
| `superadmin.listTenants` | query | — | owner |
| `tenant.getUsageToday` | query | — | non-owner; refetch 30 s |
| `marketing.segmentsCatalog` | query | — | always |
| `marketing.list` | query | — | composer open |
| `schedules.list` | query | `{limit:100, tenantId?}`; refetch 15 s | owner has tenant / always for admin |
| `tenant.listMyUsers` | query | — | non-owner (labels + picker) |
| `groups.list` | query | `{limit:200}` labels, `{limit:100}` picker | non-owner; picker only when targetType = groups |
| `superadmin.listGroupsByTenant` | query | `{tenantId}` | owner + composer + targetType = groups |
| `schedules.timeline` | query | `{id, tenantId?}` | timeline open |
| `superadmin.listAdmins` | query | — | owner + composer + targetType = users |
| `schedules.create` / `schedules.update` | mutation | `{tenantId?, title, content, priority, targetType, targetIds, feedbackSegment, scheduledFor, recurrence}` (+ `id` for update) | — |
| `schedules.delete` | mutation | `{tenantId?, id}` | — |
| `schedules.toggle` | mutation | `{tenantId?, id, isActive}` | — |

## 4.11 Responsive

- `p-4 sm:p-8`; `mb-6 sm:mb-8`; `h1 text-3xl sm:text-4xl`.
- Header stacks until `sm`, button full width below.
- Tenant select full width → `sm:w-[280px]`; credits card `min-w-[280px]`.
- KPI band 1 → `sm:grid-cols-2` → `xl:grid-cols-5`.
- Card column → row at `sm`; meta rows `flex-col sm:flex-row`; actions `justify-between sm:justify-end`.
- Composer: `grid-cols-1 sm:grid-cols-2` for the four scheduling fields; title bubble `w-[92%] max-w-xl`; sticky footer `p-3 sm:p-4`.

## 4.12 Tabs / filters / search / pagination

- Tabs: **absent**. Filter by status/priority/tenant (non-owner): **absent**.
- Search: single client-side input over title, content, target label and target detail.
- Pagination: **absent** for schedules; pickers use progressive reveal (`visibleUsersCount`/`visibleGroupsCount`, +50 per click, reset to 50 on query change).

---

# 5. Cross-page consistency matrix

| Aspect | Users | Groups | SuperAdmin | Schedule |
|---|---|---|---|---|
| Content padding | `p-4 sm:p-8` | `p-4 sm:p-8` | `p-8` | `p-4 sm:p-8` |
| `h1` | `text-3xl sm:text-4xl font-bold mono`, UPPER | `text-2xl sm:text-3xl font-semibold`, sentence case | `text-4xl font-bold mono` + Crown, UPPER | `text-3xl sm:text-4xl font-bold mono`, UPPER |
| Accent bar `h-1 w-32 bg-primary` | yes | no | yes | yes |
| Subtitle | yes (3 variants) | yes | yes (2 variants) | **absent** |
| Header layout | col → row `sm` | row always (`items-start`) | row always | col → row `sm` |
| Primary button mobile width | `w-full sm:w-auto` | auto | auto | `w-full sm:w-auto` |
| KPI grid | `md:grid-cols-5`, `gap-3` | `sm:grid-cols-4`, `gap-3` | `grid-cols-1 md:grid-cols-3`, `gap-6` | `sm:grid-cols-2 xl:grid-cols-5`, `gap-3` |
| KPI card border | `border-2` | `border` | `border-4` + Card primitive | `border` |
| KPI label case | uppercase tracking-wide | uppercase tracking-wide | uppercase (CardTitle) | normal (`text-xs`) |
| KPI value | `text-3xl font-bold mono` | `text-2xl font-semibold` | `text-3xl font-bold mono` | `text-2xl font-bold` |
| Data display | table (`overflow-x-auto`) | cards | cards | cards |
| Empty state | inside table row | dashed box | dashed box | `brutalist-card` |
| Loading state | row text | absent (dialog only) | `animate-pulse` | absent |
| Error state | absent | absent | absent | absent |
| Pagination | absent | absent | absent | absent |
| Dialog cancel button | only groups dialog (`Cancelar`) | only members dialog (`Fechar`) | absent | back arrow |
| Uppercase dialog titles | yes (`text-2xl mono`) | no | yes (`text-2xl mono`) | no (`text-base sm:text-lg`) |
| Icon-only buttons w/ `title` | yes (5 row actions) | no | delete only | pause/edit/delete/toggle |

# 6. Consolidated gaps / hazards for the native port

1. **No routes or route guards in scope** — paths and role gating must be taken from the router (not audited). Only SuperAdmin contains an in-page guard (`/dashboard` redirect + `Acesso negado.`).
2. **No error UI anywhere**; failed queries render as loading or empty. Native should not silently reuse the empty strings for failures unless matching the PWA 1:1 is required.
3. **Users, reseller mode**: create/edit submit disabled flags and button labels read from `isOwner`/`createUser`/`updateUser` — reseller buttons never disable and read "CRIAR USUÁRIO"/"SALVANDO..." while calling `reseller.createAdmin`/`updateAdmin`.
4. **Users, reseller mode**: "Grupo (opcional)" field is rendered but `groupId` is never sent.
5. **Users, reseller mode**: "Compartilhar credenciais" in the edit dialog is hidden (`isOwner || isTenantAdmin`), though row-level share exists.
6. **Users**: empty state conflates "no users" and "no search matches".
7. **Groups**: "Nenhum grupo encontrado para a busca atual." renders even when zero groups exist, together with "Nenhum grupo criado."; no loading state.
8. **Groups**: page has no role check and always uses tenant procedures.
9. **SuperAdmin**: mobile header never stacks; five tenant action buttons are `w-full` inside a non-wrapping `flex gap-2`.
10. **SuperAdmin**: "Editar" opens branding, not tenant identity; no tenant rename/plan change UI; slug is auto-lowercased on typing.
11. **SuperAdmin**: owner renewal calls `tenant.renewSubscription` while reseller calls `reseller.renewSubscription`.
12. **Schedule**: card target label `users grupo {name}` for a single group target (literal string, likely a bug); "Com alerta" counts `failed + partial` while the banner counts only `failed`.
13. **Schedule**: no list loading state; empty text appears during first fetch.
14. **Schedule**: card datetime always rendered in `America/Fortaleza` regardless of device; last-run date uses device locale via `toLocaleString("pt-BR")`.
15. **Schedule**: owner templates do not overwrite `feedbackSegment`; non-owner templates do.
16. **Schedule**: pickers cap at 50 rows with "Mostrar mais" (+50); label lookups use separate queries (`limit:200` groups, `limit:100` picker groups).
17. **A11y**: icon-only actions in Users and Schedule rely on `title`; Users' tenant-admin edit button and Schedule's delete button have no label at all.
