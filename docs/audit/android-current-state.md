# Android native app — current-state audit

Repository revision: `a6f34d5` (2026-12-13). App `versionName 7.0.0`, `versionCode 7`, `compileSdk 36`, `minSdk 26`, `targetSdk 36`, applicationId `work.notifique_me.twa`.

Paths are relative to `android/app/src/main/java/work/notifique_me/nativeapp/` unless stated otherwise (`auth/…`, `api/…` are sub-packages of it). Tests live in `android/app/src/test/…` and `android/app/src/androidTest/…`.

Method: read-only source audit. No code was modified.

---

## 0. Shape of the app in one paragraph

One `ComponentActivity` (`MainActivity.kt:77`) with `enableEdgeToEdge()` and `FLAG_SECURE` (`MainActivity.kt:80-81`), hosting a single Compose tree (`NotifiqueMeApp`, `MainActivity.kt:87`). There is **no Navigation-Compose, no NavHost, no fragments, no deep-link graph, no top app bar**. The whole app is: `NotifiqueMePwaTheme` → `Scaffold` → `NativePwaFrame` (sidebar or mobile header) → one branch selected by `AuthScreenState` and by two `remember { mutableStateOf(...) }` strings (`adminSection`, `managementSection`). Every "page" is a composable rendered inside one scrolling `Column` (admins/owners) or one `LazyColumn` (users). Ten `AndroidViewModel`s are created in `NotifiqueMeApp` (`MainActivity.kt:88-97`) and refreshed by `LaunchedEffect(signedInRole)` blocks (`MainActivity.kt:126-167`).

---

## 1. Screen map

`Roles` column: `user` = tenant end-user, `admin` = tenant admin, `owner`/`reseller` = super-admin/reseller. `All` = every authenticated role.

| # | Composable (file:line) | Reached by | Roles | Root layout |
|---|---|---|---|---|
| 1 | `NotifiqueMeApp` (`MainActivity.kt:87`) | Activity `setContent` (`:82`) | — | none (creates VMs, effects, then `AuthContent`) |
| 2 | `AuthContent` (`MainActivity.kt:321`) | #1 | All | `NotifiqueMePwaTheme { Scaffold { insets -> NativePwaFrame { Box(fillMaxSize().padding(insets).imePadding()) } } }` (`:417-440`) |
| 3 | `LoginForm` (`MainActivity.kt:644`) | state `Login` (`:498`) | unauthenticated | none of its own — children of the legacy `Column` (#9); fields `fillMaxWidth()` |
| 4 | `ChallengeForm` (`MainActivity.kt:659`) | state `Challenge` (`:499`) | unauthenticated | same as #3 |
| 5 | `Blocked` inline block (`MainActivity.kt:629-633`) | state `Blocked` | signed-in-but-blocked | same as #3 |
| 6 | `NativePwaFrame` (`NativePwaFrame.kt:30`) | #2 | All | `BoxWithConstraints(fillMaxSize)`; expanded = `Row(sidebar + Box(weight(1f)))`, compact = `Column(header + Box(weight(1f)))` (`:37-52`) |
| 7 | `NativePwaSidebar` (`NativePwaFrame.kt:56`) | #6 expanded | All | `Column(width 280.dp, fillMaxHeight)` (`:73-75`) |
| 8 | `NativePwaMobileHeader` (`NativePwaFrame.kt:116`) | #6 compact | All | `Row(fillMaxWidth, padding 12.dp)` (`:117`) |
| 9 | Legacy signed-in `Column` (`MainActivity.kt:484-488`) | non-`user` SignedIn (`:483`) | admin, owner, reseller | `Column(align TopCenter, widthIn max 720.dp, fillMaxWidth, verticalScroll, padding 24.dp, spacedBy 16.dp)` |
| 10 | `NativeInboxContent` (`NativeInboxContent.kt:64`) | `role == "user"` (`MainActivity.kt:441-482`) | user | one `LazyColumn` (`:214-218`), `Modifier.align(TopCenter).widthIn(max=720.dp).fillMaxSize().padding(24.dp)` (`MainActivity.kt:461`), `testTag("inbox-list")` |
| 11 | `NativeDashboardContent` (`MainActivity.kt:680`) | admin `"dashboard"` (`:528`); owner/reseller default (`:615`, `:623`) | admin, owner, reseller | `Column(spacedBy 12.dp)`, no scroll of its own |
| 12 | `NativeManagementContent` (`MainActivity.kt:724`) | owner/reseller `managementSection == "management"` (`:600`) | owner, reseller | `Column(fillMaxWidth, heightIn(max = 520.dp), verticalScroll, spacedBy 12.dp)` (`:902-908`) |
| 13 | `NativeMessagesContent` (`MainActivity.kt:1000`) | admin `"messages"` (`:529`), also `"history"` via mapping (`:432`) | admin | `Column(spacedBy 12.dp)`, no scroll of its own (`:1028`) |
| 14 | `NativeSchedulesContent` (`NativeSchedulesContent.kt:37`) | admin `"schedules"` (`MainActivity.kt:541`) | admin | `Column(spacedBy 12.dp)`, `testTag("admin-schedules-section")` (`:51`) |
| 15 | `NativeLogsContent` (`NativeLogsContent.kt:32`) | admin `"logs"` (`MainActivity.kt:551`) | admin | `Column(spacedBy 12.dp)`, `testTag("admin-logs-section")` (`:42-45`) |
| 16 | `NativeSecurityContent` (`NativeSecurityContent.kt:33`) | admin `"security"` (`MainActivity.kt:557`) | admin | `Column(verticalScroll, spacedBy 12.dp)` (`:45-48`) — nested inside #9's scroll |
| 17 | `NativeMarketingContent` (`NativeMarketingContent.kt:34`) | admin `"marketing"` (`MainActivity.kt:565`) | admin | `Column(verticalScroll, spacedBy 12.dp)` (`:45`) — nested inside #9's scroll |
| 18 | `NativeBillingContent` (`NativeBillingContent.kt:23`) | admin `"billing"` (`MainActivity.kt:574`) | admin | `Column(spacedBy 12.dp)` (`:29`) |
| 19 | `NativeAdminContent` (`NativeAdminContent.kt:61`) | admin `"admin"` (`MainActivity.kt:580`) **and every unmapped key** (`else` branch, incl. `"conversations"`) | admin | `Column(spacedBy 12.dp)` (`:88`) |
| 20 | `NativeNotificationSettings` (`NativeNotificationSettings.kt:80`) | inbox `footerContent` (`MainActivity.kt:476-481`); after the section for admin/owner/reseller (`:625`) | All signed-in | no container — emits `Text`/`Button` directly into the parent `Column` (`:111-145`) |
| 21 | `NativeImagePreview` (`NativeMediaPreview.kt:28`) | inside image dialogs | All | `AsyncImage(fillMaxWidth, heightIn max 420.dp)` |
| 22 | `NativeMediaPlayer` (`NativeMediaPreview.kt:47`) | inside media dialogs | All | `Column(spacedBy 8.dp)` with `AndroidView(VideoView)` (`fillMaxWidth, heightIn max 360.dp`, or `1.dp` when audio) |

Sub-composables (all private, rendered inside the screens above): `NativeManagementMetric` (`MainActivity.kt:990`, `width 110.dp`), `NativeSentMessageCard` (`:1264`), `NativeDeliveryCard` (`:1292`), `UsersPanel` (`NativeAdminContent.kt:194`), `GroupsPanel` (`:229`), `SendPanel` (`:263`), `TemplateCard` (`:427`, and a second `TemplateCard` in `NativeMarketingContent.kt:94`), `UserDialog` (`:442`), `GroupDialog` (`:492`), `MembersDialog` (`:522`), `UserGroupsDialog` (`:549`), `PersonalAnnouncementCard` (`NativeInboxContent.kt:530`), `InboxItemCard` (`:549`), `LinkifiedText` (`:635`), `Summary`/`ScheduleCard`/`ScheduleEditor`/`ChoiceRow`/`TimelineDialog` (`NativeSchedulesContent.kt:84/91/103/132/134`), `LogsFilters`/`LogCard`/`LogsPagination` (`NativeLogsContent.kt:92/128/161`), `GeneratedKeyCard`/`SecurityActions`/`DevicesCard`/`EventsCard` (`NativeSecurityContent.kt:118/135/154/174`), `TemplatesPanel`/`FeedbackPanel`/`CreateTemplateDialog` (`NativeMarketingContent.kt:77/119/145`), `BillingLoaded` (`NativeBillingContent.kt:41`).

---

## 2. Navigation

### 2.1 How state is held

| State | Where | Persistence |
|---|---|---|
| `adminSection` (`"dashboard"` default) | `var adminSection by remember { mutableStateOf("dashboard") }` — `MainActivity.kt:420` | `remember` only → lost on configuration change and process death; not in `ViewModel`, not `SavedStateHandle` |
| `managementSection` (`"dashboard"` default) | `remember` — `MainActivity.kt:421` | same |
| Selected section passed to shell | computed per role — `MainActivity.kt:424-428` | derived |
| Navigate handler | `onNavigate` lambda — `MainActivity.kt:429-437` | maps keys, mutates the two `remember`s |
| Inbox tab filter (`"unread"`/`"all"`) | `remember` — `NativeInboxContent.kt:90` | lost on recomposition-scope change |
| Admin content tab (`users`/`groups`/`send`) | `remember` — `NativeAdminContent.kt:79` | lost |
| Marketing tab (`templates`/`feedback`) | `remember` — `NativeMarketingContent.kt:43` | lost |
| Logs filters, schedules search, all dialog flags | `remember` in each screen (`NativeLogsContent.kt:38-40`, `NativeSchedulesContent.kt:47-50`, …) | lost |

There is **no back-stack**: system Back exits the activity from any section; section changes are not recorded anywhere.

### 2.2 Sidebar items (expanded shell, `NativePwaFrame.kt:62-72`)

`owner` (`:63`): 1) `dashboard` → **Dashboard** 2) `management` → **Área do Dono**

`reseller` (`:64`): 1) `dashboard` → **Dashboard** 2) `management` → **Área da Revenda**

`admin` (`:65-70`), in this exact order:

| # | key | label | What it actually renders |
|---|---|---|---|
| 1 | `dashboard` | Dashboard | `NativeDashboardContent` |
| 2 | `admin` | Usuários | `NativeAdminContent` (tab `users`) |
| 3 | `groups` | Grupos | **`NativeMessagesContent`** — `onNavigate` rewrites `groups` → `messages` (`MainActivity.kt:432`); sidebar still highlights item 2 (`NativePwaFrame.kt:93`) |
| 4 | `messages` | Mensagens | `NativeMessagesContent` |
| 5 | `conversations` | Conversas | **`NativeAdminContent`** (falls to `else` at `MainActivity.kt:580`) |
| 6 | `marketing` | Central de Marketing | `NativeMarketingContent` |
| 7 | `schedules` | Agendamentos | `NativeSchedulesContent` |
| 8 | `history` | Histórico | **`NativeMessagesContent`** (rewritten to `messages`, `MainActivity.kt:432`) |
| 9 | `logs` | Logs | `NativeLogsContent` |
| 10 | `billing` | Plano & Cobrança | `NativeBillingContent` |
| 11 | `security` | Segurança | `NativeSecurityContent` |

`user` (`:71`): 1) `inbox` → **Minhas notificações** (the key is never consumed — the user branch is chosen by role, `MainActivity.kt:441`).

Active-item rule: `selectedSection == key || (key == "admin" && selectedSection == "groups")` (`NativePwaFrame.kt:93`). Consequently `"history"` is never highlighted, and `"groups"` highlights "Usuários".

### 2.3 Compact-mode navigation (horizontal button rows inside the content)

Admin row — `Row(horizontalScroll, spacedBy 8.dp)`, `testTag("admin-navigation-row")` (`MainActivity.kt:509-526`). Order and labels:

1. **Dashboard** → `adminSection = "dashboard"`
2. **Mensagens** → `"messages"`
3. **Usuários/Grupos** → `"admin"`
4. **Agendamentos** → `"schedules"` (+ `onAdminSectionChanged("schedules")`), `testTag("admin-schedules-navigation")` (`:516-517`)
5. **Logs** → `"logs"`
6. **Segurança** → `"security"`
7. **Marketing** → `"marketing"`
8. **Cobrança** → `"billing"`

Only item 4 calls `onAdminSectionChanged`; the other seven mutate the local state only (`onAdminSectionChanged` is a default no-op, `MainActivity.kt:399`). The row is rendered in **both** compact and expanded modes (it lives in the legacy column), so expanded admins see sidebar *and* row. It has no Conversas, no Grupos, no Histórico.

Owner/reseller row — `Row(spacedBy 8.dp)` **without** `horizontalScroll` (`MainActivity.kt:616-621`): **Dashboard**, **Gestão**. It is the only way to reach Gestão in compact mode.

Selected/active styling is ad-hoc: active = `Button`, inactive = `OutlinedButton`, repeated per item.

### 2.4 Other navigation controls

- Sidebar footer logout row: `"↪"` + **Sair da conta**, clickable, bordered (`NativePwaFrame.kt:107-110`).
- Mobile header logout: **Sair da conta** text with border, clickable (`NativePwaFrame.kt:123`).
- Legacy column logout: `OutlinedButton { Text("Sair") }` (`MainActivity.kt:627`); also for `Blocked` when no logout is pending (`:632`).
- Inbox toolbar: **Atualizar** and **Menu** (`NativeInboxContent.kt:238-244`); the `Menu` dropdown holds **Marcar todas como lidas** / **Apagar todas as mensagens** / **Sair** (`:245-259`).
- Inbox tabs: **Não lidas (n)** / **Todas (n)** as two weight(1f) buttons (`:344-358`).
- Admin content tabs: **Usuários** / **Grupos** / **Enviar** + **Atualizar** (`NativeAdminContent.kt:89-98`).
- Marketing tabs: **Modelos** / **Reações** + **Atualizar** (`NativeMarketingContent.kt:46-52`).
- Section-level refresh buttons on every screen (see §4).
- Notification tap sets `putExtra("open_inbox", true)` (`NativeNotificationSettings.kt:62`) but `MainActivity` never reads the intent and has no `onNewIntent` (`MainActivity.kt:77-84`) → the deep link is dead.

---

## 3. Shell

| Aspect | Implementation | Evidence |
|---|---|---|
| Sidebar width | fixed `280.dp`, `fillMaxHeight`, background `Color(0xFF0D0D0D)`, `border(2.dp, outline)` | `NativePwaFrame.kt:73-75` |
| Sidebar brand block | `"N"` tile (13/9 dp padding, 20.sp bold), `NOTIFIQUE-ME`, role label (`Super Admin Panel` / `Reseller Panel` / `Admin Panel` / `Área do usuário`), role badge (`♛ OWNER`, `✓ REVENDA`, `ADMIN`, `USER`) | `NativePwaFrame.kt:76-89`, `:127-128` |
| Sidebar list | `Column(weight(1f), padding 8.dp, spacedBy 2.dp)`; each item = `Row(fillMaxWidth, padding 12/11 dp)` with a `"•"` bullet text | `NativePwaFrame.kt:91-102` |
| Sidebar scroll | **none** — 11 admin items in a fixed-height column with no `verticalScroll` (`:91`); short viewports (landscape phones/tablets) clip the last items | `NativePwaFrame.kt:91` |
| Sidebar footer | `user.name` (or `Usuário`), `user.email` (`maxLines = 1`), `user.role.uppercase()`, logout row | `NativePwaFrame.kt:103-111` |
| Breakpoint | `val compact = maxWidth < 700.dp` inside `BoxWithConstraints` — a single hard-coded 700.dp threshold, not WindowSizeClass; nothing else is responsive | `NativePwaFrame.kt:37-38` |
| Unauthenticated | `user == null` → `Box(fillMaxSize, TopCenter)` with the raw content; no sidebar/header | `NativePwaFrame.kt:39-40` |
| Compact layout | `Column { MobileHeader; Box(weight(1f)) { content } }` | `NativePwaFrame.kt:41-45` |
| Expanded layout | `Row { Sidebar; Box(weight(1f), fillMaxHeight) { content } }` | `NativePwaFrame.kt:46-51` |
| Mobile header contents | `"N"` tile, `NOTIFIQUE-ME`, `user.email` (`maxLines = 1`), **Sair da conta**; bordered `Row`, `padding 12.dp` | `NativePwaFrame.kt:116-125` |
| Mobile header nav | **no hamburger, no sheet, no drawer** — compact users have no section list; only the in-content rows | `NativePwaFrame.kt:116-125` |
| Logout placement | 3-4 places: sidebar footer (`:107`), mobile header (`:123`), legacy `Sair` (`MainActivity.kt:627`), inbox `Menu → Sair` (`NativeInboxContent.kt:258`), blocked `Sair` (`MainActivity.kt:632`) | — |
| Insets | `enableEdgeToEdge()` (`MainActivity.kt:81`); `Scaffold { insets -> … }` (`:418`) and the **content** `Box` gets `padding(insets)` + `imePadding()` (`:440`). The sidebar and mobile header are **outside** that padding, so they draw under the status bar while the content below is inset again (double top spacing). No navigation-bar inset on the frame; dialogs use Material defaults | `MainActivity.kt:418-440` |
| Screenshot protection | `FLAG_SECURE` | `MainActivity.kt:80` |
| Theme | dark-only scheme (`PwaBlack` background, red `0xFFFF3A2D` primary, card `0xFF262626`), monospace bold headings, **all corner radii 0.dp** | `NativePwaTheme.kt:23-66` |
| Manifest | single `MainActivity` (exported, launcher), `NativeMessagingService` (not exported), FCM auto-init off, backup off, cleartext off, `supportsRtl="true"` but no RTL-aware layout | `AndroidManifest.xml:6-27` |
| Gradle | Compose BOM 2024.12.01, activity-compose 1.10.0, material3, coil 2.7.0, lifecycle 2.8.7, work 2.10.0, FCM BOM 33.7.0; `API_ORIGIN` buildConfig field validated as HTTPS origin; release signing required from env | `android/app/build.gradle.kts:113-134`, `:48-57` |

---

## 4. Content screens in detail

### 4.1 Inbox (`role == "user"`) — `NativeInboxContent.kt`

Ordered LazyColumn items:

1. `headerContent` (account header, supplied by `MainActivity.kt:462-475`): `N` tile in a `Box(42.dp)`, `NOTIFIQUE-ME`, `Olá, {name}`, `Área do usuário`.
2. `inbox-toolbar` (`:222-264`): title `Seus avisos`; subtitle `1 aviso não lido` / `{n} avisos não lidos`; buttons `Atualizar` (disabled while loading/refreshing) and `Menu` (DropdownMenu: `Marcar todas como lidas`/`Marcando…`, `Apagar todas as mensagens`/`Apagando…`, `Sair`).
3. State: `Loading` → spinner + `Carregando avisos…` (`:268-271`); `SessionExpired` → `Validando novamente sua sessão…` (`:272-274`); `Failed` → message + `Tentar novamente` (`:275-280`); `Hidden` → nothing.
4. `Loaded` items in order: `error`; `Não foi possível atualizar seu aviso pessoal: …`; `Não foi possível carregar os dados da empresa: …`; `PersonalAnnouncementCard` (`Aviso da sua empresa`, body, `Este aviso permanece aqui até a empresa atualizá-lo ou desativá-lo.`); `create-referral` button `🎁  INDIQUE E GANHE` (or 18.dp spinner) `testTag("create-referral")`; `actionError`; `messageActionError`; branding row (44.dp logo, brand name or `Notifique-me`, `Toque na mensagem para marcar como lida automaticamente.`, optional `WhatsApp` button); filter row `Não lidas (n)` / `Todas (n)`; empty `Nenhuma mensagem para mostrar agora.` (`testTag("inbox-empty")`); message cards; `Atualizando…`; `Marcando todas as mensagens como lidas…`; `Apagando mensagens…`; `Carregar mais avisos` (`testTag("inbox-load-more")`, spinner when loading more).
5. `footerContent` (`MainActivity.kt:476-481`): `NativeNotificationSettings` + optional `installationStatus` text.

`InboxItemCard` (`:549-620`): title + `Lida`/`Não lida`; linkified body; media/image control (`Ouvir áudio` / `Reproduzir vídeo` / `Ver imagem`, or inline `AsyncImage` for external HTTPS images); `Ver anexos` (only when `imageUrl != null`); feedback `TextButton`s (`"{emoji} {label}"`, disabled after answering) or `Resposta enviada: {label}`; date `dd/MM/yyyy 'às' HH:mm`.

Dialogs: clear-all confirm (`Apagar todas as mensagens?` / `Esta ação é permanente e não pode ser desfeita.` / `Apagar tudo` / `Cancelar`); image preview (title fallbacks `Imagem`/item title; states spinner, image, error, `Imagem indisponível.`); media playback (`Áudio`/`Vídeo` title fallback; error + `Tentar novamente`; player; spinner); attachments (`Anexos`; spinner; error + `Tentar novamente`; `Nenhum anexo encontrado.`; list of cards with filename and `Ver imagem` / `Ouvir áudio` / `Reproduzir vídeo` / inline image / `A pré-visualização deste formato ainda não está disponível no Android.`).

Behavioural detail: auto-mark-read fires at ≥60 % visibility for 700 ms (`:133-187`); unread tab keeps a stable snapshot (`:97-107`); referral button launches an `ACTION_SEND` chooser with the invite text (`:190-209`).

### 4.2 Login / Challenge / Blocked — `MainActivity.kt`

- Login (`:644-656`): `Entre na sua conta`; fields `Usuário ou e-mail` (`testTag("login-id")`, max 254), `Senha` (`testTag("login-password")`, max 1024, password transform); error text; `Entrar` (enabled only with both fields; clears password on submit).
- Challenge (`:659-676`): `Autorizar aparelho`; if `setupRequired`: `Guarde sua chave em local seguro…` + key or `Chave indisponível`; else `Informe sua chave administrativa para continuar.`; field `Chave de autorização` (`testTag("device-key")`, max 64); error; `Autorizar` (needs ≥8 chars); `Cancelar`.
- Blocked (`:629-633`): message in error colour, `Tentar novamente`, `Sair` unless `logoutPending`.
- Loading (`:496`): spinner + `Verificando sessão…`. Unconfigured (`:497`): `Este APK de desenvolvimento não possui servidor configurado.`

### 4.3 Signed-in legacy header (admins/owners) — `MainActivity.kt:489-507, 625-627`

`N` tile + `NOTIFIQUE-ME`; `Olá, {name}`; role subtitle `Área do proprietário` / `Área do revendedor` / `Área administrativa` / `Área do usuário`; then the section nav row (§2.3); then the section content; then `NativeNotificationSettings`, optional `installationStatus`, and `Sair`.

### 4.4 Dashboard — `NativeDashboardContent` (`MainActivity.kt:680-720`)

`Visão geral`; `Hidden` → nothing; `Loading` → 20.dp spinner + `Carregando indicadores…`; `Failed` → message + `Tentar novamente`; `Loaded` → one `Card` per metric (`Row` SpaceBetween: label + value, `surfaceVariant`) and `Atualizar indicadores` (fillMaxWidth). Metrics come from `AuthViewModel.refreshDashboard` (`auth/AuthViewModel.kt:108-139`): admin 8 metrics (`Usuários`, `Notificações`, `Grupos`, `Agendamentos ativos`, `Entregas`, `Taxa de leitura`, `Usuários sem grupo`, `Usuários sem leitura`), owner 3, reseller 2; `user` → `Hidden`.

### 4.5 Management (owner/reseller) — `NativeManagementContent` (`MainActivity.kt:724-987`)

Header row: `Gestão` + `Novo cliente` + `Novo admin`. Optional `Editar admin` button (first admin row; `heightIn(min=48.dp)`, `testTag("owner-edit-admin")`, `:929-940`). Metrics row: three `NativeManagementMetric` cards `Clientes` / `Usuários` / `Notificações` (110.dp wide, `:941-948`). `state.error`. Sections: section title, then either `Nenhum registro disponível.` or one `Card` per row (title, detail, optional meta). For sections whose title `startsWith("Clientes")` four `OutlinedButton`s: `Editar/branding`, `Vencimento`, `Renovar`, `Remover` (`:964-971`). For rows with `kind` `admin`/`reseller`: `Resetar senha`, `Remover admin` (fillMaxWidth, `:972-977`). Footer: `Atualizar gestão`.

Loading: spinner + `Carregando dados autorizados…`; Failed: message + `Tentar novamente`.

Dialogs (all `AlertDialog`, all `remember` flags `:739-786`):
`Novo cliente` (Nome, Slug, `Plano: basic, pro ou enterprise`, Meses) → `Criar`/`Cancelar`; `Renovar cliente` (Meses) → `Renovar`; `Remover cliente?` (`A remoção rebaixa usuários vinculados…`) → `Remover`; `Editar cliente` (Nome (opcional), Plano, `Status: active, suspended ou expired`, Nome da marca, Cor primária, Telefone de suporte, Chave Pix, Link Mercado Pago HTTPS, `Selecionar logo (PNG/JPG/WebP, até 2 MB)`) → `Salvar`; `Vencimento` (`Data UTC AAAA-MM-DD; vazio remove`); `Novo administrador` (Nome, ID do tenant, Login, Senha, E-mail opcional); `Editar administrador` (Nome, E-mail, `Perfil: admin ou reseller` owner-only, ID do tenant when not reseller); `Redefinir senha`; `Remover administrador?` (`O administrador será rebaixado para usuário…`).

Logo picker: `GetContent("image/*")`, MIME allow-list png/jpeg/webp, ≤2 MB, base64 (`:758-770`).

### 4.6 Messages / History — `NativeMessagesContent` (`MainActivity.kt:1000-1261`)

`Mensagens enviadas`; states (`Carregando mensagens…`, Failed + `Tentar novamente`). Loaded: search field `Buscar em todo o histórico` (`testTag("admin-history-search")`, 300 ms debounce `:1020-1027`); `{total} mensagem(ns)` + `Atualizar` + `Limpar enviadas`; pagination `Anterior` / `Página X de Y` / `Próxima`; `Carregando página…`; `error`; `purgeMessage`.

Detail mode (`state.selectedId != null`): `Voltar à lista`; title; content; `Destinatários: {label}`; `Consultando entregas…`; `Consultando anexos…`; attachments error; `Anexos` cards (filename, media URL in `labelSmall`, `Ver imagem`/`Ouvir áudio`/`Reproduzir vídeo` or `Pré-visualização não disponível para este formato.`, `testTag("admin-history-attachment-open-{id}")`); summary card `Resumo das entregas` with `Total/Sent/Read`, `Falhas/Pendentes`, `Feedback: k: v • …`; `Quem respondeu` list (`"{name}: {feedback} ({email})"`); delivery cards; `Nenhuma entrega registrada para esta mensagem.`.

List mode: cards (`NativeSentMessageCard`) or `Você ainda não enviou mensagens.` / `Nenhuma mensagem corresponde à busca.`.

`NativeSentMessageCard` (`:1264-1289`): title, content (`maxLines = 4`), `Para: …`, `Entregues: n • Lidas: n • Falhas: n`, `Anexos: n`, `Feedback: …`, `createdAt`, `Ver entregas e destinatários`.

`NativeDeliveryCard` (`:1292-1313`): name, email, `Grupos: …`, status label (`Falha no envio` / `Lida` / `Enviada` / raw status), `Feedback: …`, error, `Lida em:` / `Enviada em:`.

Dialogs: purge (`Apagar mensagens enviadas`; permanent-action warning; mode buttons `Todas` / `Período` / `Antigas`; `De (AAAA-MM-DD)`, `Até (AAAA-MM-DD)` or `Manter últimos dias`; `Digite APAGAR para confirmar`; validation `Digite APAGAR para confirmar.` / `Informe as duas datas.` / `Informe entre 1 e 3650 dias.`; `Apagar` / `Cancelar`); attachment preview (`admin-history-attachment-loading`, `NativeImagePreview`, `NativeMediaPlayer`, `admin-history-attachment-error`, `Anexo indisponível.`, `Fechar`).

### 4.7 Schedules — `NativeSchedulesContent.kt`

Header: `Agendamentos` + `Atualizar` + `Novo` (`:52-55`). States: spinner + `Carregando agendamentos…`; Failed + `Tentar novamente`. Loaded: `error`, `successMessage`, `Salvando…`; `Summary` card (`Total N`, `Ativos N`, `Aguardando N`, `Falhas N`); search `Buscar título ou conteúdo`; rows or `Nenhum agendamento criado.` / `Nenhum agendamento encontrado.`; `ScheduleCard`: title + `Ativo`/`Pausado`, content (`maxLines = 3`), `"{scheduledFor ?: "Data não informada"} • {recurrence} • prioridade {priority}"`, `Destinatários: …`, `Última execução: …`, buttons `Editar`, `Pausar`/`Retomar`, `Timeline`, `Excluir` (`:99`, one un-scrollable Row of 4). Dialogs: `Excluir agendamento`; `Novo/Editar agendamento` (Título, Conteúdo minLines 3, `Prioridade` normal/important/urgent, `Destinatários` all/users/groups, checkbox list, `Data e hora (AAAA-MM-DDTHH:MM)`, `Recorrência` none/hourly/daily/weekly/monthly/yearly, `Segmento`); `Timeline do agendamento` (`Carregando timeline…` when empty).

### 4.8 Logs — `NativeLogsContent.kt`

`Logs ADMIN` + `Atualizar`. States: spinner + `Carregando logs…`; Failed + `Tentar novamente`. Loaded: `error`; filters `Buscar nos logs`, `Ação`, `Entidade` (two weight(1f) fields in one Row); rows or `Nenhum log administrativo encontrado.` / `Nenhum log corresponde aos filtros.`; `LogCard`: action + `createdAt ?: "Data não informada"`, `Entidade: {entityType ?: "não informada"} #{id}`, `Log #{id} • usuário relacionado: {userId ?: "não informado"}`, `Mostrar detalhes`/`Ocultar detalhes` toggling a details `Card` with its own `verticalScroll` (`:150`); `LogsPagination`: `Exibindo a–b de N logs` (+ ` (x após filtros)`), `Anterior`, `Próxima`.

### 4.9 Security — `NativeSecurityContent.kt`

`Segurança` (`headlineMedium`) + `Atualizar`. States: spinner + `Carregando dispositivos e eventos…`; Failed + `Tentar novamente`. Loaded: `error`; `Processando…`; `GeneratedKeyCard` (only when `generatedKey != null`: `Nova chave de autorização`, warning, key in monospace `titleLarge`, `Ocultar e limpar`); `SecurityActions` card (`Controles de segurança`, `A chave é mostrada uma única vez nesta sessão de tela.`, `Nova chave`, `Nova chave + revogar`, full-width `Revogar todos os aparelhos`); `DevicesCard` (`Aparelhos autorizados (n)`, empty `Nenhum aparelho autorizado.`, per device: `deviceName ?: "Aparelho sem nome"`, userAgent, `Último acesso: {lastSeenAt ?: "indisponível"}`, `Remover aparelho`); `EventsCard` (`Eventos recentes`, empty `Nenhum evento registrado.`, first 20: eventType + `createdAt ?: "data indisponível"`).

Dialogs: `Remover aparelho?`, `Revogar todos os aparelhos?`, `Regenerar chave?` (two texts depending on revoke flag), each `Cancelar`.

### 4.10 Marketing — `NativeMarketingContent.kt`

Tabs `Modelos` / `Reações` + `Atualizar` (`:46-52`). States: spinner + `Carregando Marketing…`; Failed (message with **no** error colour) + `Tentar novamente`. Loaded: `error`, `successMessage`, `Salvando…` (all without colour).

Templates panel: `{n} modelo(s)` + `Novo modelo`; empty `Nenhum modelo disponível para este administrador.`; cards: title, `"{scope} • {segment} • {category}"`, body, `Duplicar` (hidden for `personal`), `Remover` → `Remover modelo?` dialog (`O modelo ficará inativo…`).

Feedback panel: `Reações por segmento`; segment buttons (active one has `onClick = {}`, `:128`); per-preset row of two fields `Emoji` (weight 0.25) and `Rótulo` (weight 0.75); `Adicionar` (max 8) / `Salvar reações`.

Create dialog: `Novo modelo`; scope `Pessoal`/`Empresa`; `Segmento` with `supportingText` = comma list; `Categoria`; `Título`; `Conteúdo` (minLines 4); `Salvar` (≥2 chars title/body).

### 4.11 Billing — `NativeBillingContent.kt`

`Plano e cobrança`; spinner + `Carregando cobrança…`; Failed + `Tentar novamente`; Loaded: `billing-error`, `billing-success`; card `Status da assinatura` (`"{planName} — R$ {planPrice}/mês"`, `Status: {status} | {days} dia(s) restantes`, `Créditos/dia… | Usuários… | Destinatários/envio…`, `Uso hoje: … — restantes: …`, `Saldo extra: … créditos`, `Vencimento: …`); card `Planos disponíveis` (per plan: name, `R$ … | … créditos/dia | até … usuários`, `Assinar` `testTag("billing-plan-{id}")`) + `Checkout indisponível: Mercado Pago não está configurado no servidor.`; card `Créditos extras` (`+n créditos — R$ x`, `Comprar` `testTag("billing-pack-{id}")`); card `Histórico financeiro` (`Nenhuma movimentação registrada.` or `"{KIND} — R$ 00,00 — status"`); `Atualizar cobrança`.

Checkout opens via `Intent.ACTION_VIEW` validated as https without userInfo (`MainActivity.kt:113-121`).

### 4.12 Admin (Users/Groups/Send) — `NativeAdminContent.kt`

Tabs row: `Usuários` / `Grupos` / `Enviar` + spacer + `Atualizar` (`:89-98`). States: spinner + `Carregando usuários e grupos…`; Failed + `Tentar novamente`. Loaded: `data.error`, `data.successMessage`, `Salvando…`.

Users panel (`:194-226`): `{n} usuário(s) • {m} em grupos` + `Novo usuário`; `Buscar usuário`; cards (name, `email ?: login`, `Grupos: … | Nenhum`, `Leitura: x% • a/b lidas`, `Grupos`/`Editar`/`Remover`); empty `Nenhum usuário encontrado.`

Groups panel (`:229-260`): `{n} grupo(s) • {m} usuário(s) vinculados` + `Novo grupo`; `Buscar grupo`; cards (name, description, `{n} membro(s) • leitura x%`, `Membros`/`Editar`/`Remover`); empty `Nenhum grupo encontrado.`

Send panel (`:263-424`): `Nova mensagem`; server-validation note; `Usar modelo`/`Ocultar modelos`; template search `Buscar modelo` + cards or `Nenhum modelo disponível no seu escopo.`; `Título`; `Mensagem` (minLines 5); `Destinatários` `Todos`/`Usuários`/`Grupos`; `Segmento de reações` (segments from server); checkbox list (or `Nenhum destino disponível no seu escopo.`); `Anexos (n/20)` + `Adicionar arquivos` (`OpenMultipleDocuments`, images/video/audio, MIME allow-list `:46-58`, cap 20); `Enviando anexo…`; attachment cards (`filename`, `"{mime} • {size} bytes"`, `Remover`); `Enviar mensagem` (enabled only with title, content and recipients) → `Confirmar envio` (`Enviar esta mensagem para {label}? O envio consumirá créditos…`).

Dialogs: `Novo/Editar usuário` (Nome, Login, Senha, password notice, `Grupo inicial opcional:` checkboxes, `E-mail opcional`), `Novo/Editar grupo` (Nome, `Descrição opcional`), `Membros — {group}` (checkbox per user, `Nenhum usuário no tenant.`, `Fechar`), `Grupos — {user}` (checkbox per group, `Nenhum grupo criado.`, `Fechar`), `Remover usuário`, `Remover grupo`.

### 4.13 Notification settings block — `NativeNotificationSettings.kt:80-146`

`Notificações` + a status sentence from a 6-branch `when` (`Permissão ainda não concedida.`, `Notificações bloqueadas pelo Android…`, `Canal de notificações desativado…`, `Permissão local concedida…`, `…ainda não foi registrado.`); optional `Serviço de notificações remotas não configurado nesta versão.`; optional revocation notice; `Registrar instalação`/`Atualizar registro`; `Revogar registro`; `Permitir notificações` or `Configurações de notificações`.

### 4.14 Media — `NativeMediaPreview.kt`

`NativeImagePreview`: `AsyncImage(bytes)`, Fit, `fillMaxWidth().heightIn(max = 420.dp)`, `testTag("native-image-preview")`. `NativeMediaPlayer`: `VideoView` bound with in-memory headers (`bindProtectedMedia`, `:42-44`), `fillMaxWidth().heightIn(max = 360.dp)` (video) or `size(1.dp)` (audio), button `Pausar`/`Ouvir`/`Reproduzir` + label `Áudio protegido`/`Vídeo protegido`.

---

## 5. Places where a nullable / JSON-derived value reaches `Text` (candidate "null" leaks)

Legend: **empty** = renders blank, **literal** = can print the four characters `null`, **raw** = prints an untranslated enum/id. `stringOrNull` (`api/TrpcClient.kt:204-205`) is the only null-safe helper; `optString(k)` without a default returns `""` for missing keys.

| # | Render site | Data origin | Risk |
|---|---|---|---|
| 1 | `NativePwaFrame.kt:105` `Text(user.email)` (sidebar footer) | `AuthViewModel.kt:77` `email = user.optString("email")` — no default, no `null`/blank filter (unlike `name` at `:74`) | empty, or **literal** `"null"` when the server serialises the string `"null"`; long emails clipped by `maxLines = 1` |
| 2 | `NativePwaFrame.kt:121` `Text(user.email)` (mobile header) | same | same |
| 3 | `MainActivity.kt:471` `"Olá, ${userScreen.name}"` | `AuthViewModel.kt:74` (guarded: blank and `"null"` filtered, falls back to `openId`) | safe, but `openId` itself has no `null` filter |
| 4 | `MainActivity.kt:1092` `Text(it.content)` (message detail) | `auth/NativeMessagesViewModel.kt:505` `content = json.optString("content")` | empty body |
| 5 | `MainActivity.kt:1272` `Text(message.content, maxLines = 4)` | same | empty card |
| 6 | `MainActivity.kt:1304` `else -> delivery.status` | `NativeMessagesViewModel.kt:555` `status = json.optString("status", "pending")` | **raw** English statuses (`pending`, `processing`, `delivered`) shown to admins |
| 7 | `MainActivity.kt:1142-1143` summary counters | `optInt` defaults 0 | safe (shows 0) |
| 8 | `MainActivity.kt:1309-1310` `Lida em:`/`Enviada em:` | `readAt`/`deliveredAt` via `stringOrNull` | safe |
| 9 | `MainActivity.kt:962` `Text(row.detail)` | `auth/NativeManagementViewModel.kt:237` `"Slug: ${optString("slug","—")}"`; `:244` `email ?: openId ?: "Sem e-mail"` | mostly safe; the `"Sem e-mail"` sentinel is compared back in the View layer (`MainActivity.kt:933`) — string coupling |
| 10 | `MainActivity.kt:963` `row.meta` | `:238` `"Plano: … • Status: …"` with `—` defaults | safe |
| 11 | `NativeAdminContent.kt:214` `Text(user.email ?: user.login)` | `auth/NativeAdminViewModel.kt:379` `login = json.optString("openId")` (no default) | empty line when both `email` is null and `openId` missing; `"null"` literal passes through |
| 12 | `NativeAdminContent.kt:435` `Text(template.body, maxLines = 3)` | `NativeAdminViewModel.kt:400` `body = json.optString("body")` | empty template preview |
| 13 | `NativeAdminContent.kt:396` `"${attachment.mimeType} • ${attachment.fileSize} bytes"` | view-model fields from upload result | safe (non-null), raw MIME shown |
| 14 | `NativeAdminContent.kt:531` `"Membros — ${group?.name ?: "Grupo"}"`, `:558` `"Grupos — ${user?.name ?: "Usuário"}"` | nullable lookups | safe |
| 15 | `NativeMarketingContent.kt:99` `"${template.scope} • ${template.segment}…"` | `NativeMarketingViewModel.kt:174` defaults `personal`/`generic` | safe, raw enum labels (`personal`, `generic`) |
| 16 | `NativeMarketingContent.kt:100` `Text(template.body)` | same parse, `body = optString("body")` | empty card body |
| 17 | `NativeBillingContent.kt:47` `"${data.planName} — R$ ${data.planPrice}/mês"` | `NativeBillingViewModel.kt:123` `planName = optString("planDisplayName", optString("plan"))`; both can be `""` | renders `" — R$ /mês"` |
| 18 | `NativeBillingContent.kt:48` `"Status: ${data.status}…"` | `:124` default `"unknown"` | **raw** `unknown`/`active` |
| 19 | `NativeBillingContent.kt:87` `"${payment.kind.uppercase()} — R$ … — ${payment.status}"` | `:148` `kind`/`status` `optString` with **no** default | blank kind/status (`" — R$ 49,90 — "`), and **raw** English values (asserted verbatim in `AuthContentTest.kt:117`) |
| 20 | `NativeBillingContent.kt:52, 88` `Vencimento:`/`createdAt` | `stringOrNull` | safe |
| 21 | `NativeSchedulesContent.kt:95` `Text(schedule.content, maxLines = 3)` | `auth/NativeSchedulesViewModel.kt:148` `content = optString("content")` | empty preview |
| 22 | `NativeSchedulesContent.kt:96` `scheduledFor ?: "Data não informada"` | `stringOrNull` | safe |
| 23 | `NativeSchedulesContent.kt:134` `Text(item.title)` | `NativeSchedulesViewModel.kt:123` `title = optString("title")` (no default) | empty timeline row |
| 24 | `NativeLogsContent.kt:137,140,143` | `NativeLogsViewModel.kt:115-122` (`createdAt`/`entityType`/`userId` null-safe, `action` default `"Ação não informada"`) | safe |
| 25 | `NativeSecurityContent.kt:181` `Text(event.eventType)` | `auth/NativeSecurityViewModel.kt:142` `eventType = optString("eventType")` | empty event line |
| 26 | `NativeSecurityContent.kt:127` `Text(key)` | ephemeral generated key, null-guarded by `?: let` | safe |
| 27 | `NativeSecurityContent.kt:162-164` | `deviceName ?: …`, `lastSeenAt ?: …` | safe |
| 28 | `NativeInboxContent.kt:330` `branding?.brandName ?: "Notifique-me"` | `auth/NativeInboxViewModel.kt:150-152` triple fallback incl. `"null"` filter | safe |
| 29 | `NativeInboxContent.kt:539` `announcement.body` | `NativeInboxViewModel.kt:137-139` filtered | safe |
| 30 | `NativeInboxContent.kt:566,569` title/content | `auth/NativeInboxPage.kt:92-106` validated (`title.length <= 255`, `content` non-null `getString`) | safe |
| 31 | `NativeInboxContent.kt:613` `options.firstOrNull { … }?.label ?: selected` | `NativeInboxPage.kt:90` | safe |
| 32 | `MainActivity.kt:479, 626` `screen.installationStatus?.let { Text(it) }` | nullable | safe |
| 33 | `MainActivity.kt:1109-1110` `Text(attachment.filename)`, `mediaUrl?.let { Text(it) }` | `NativeMessagesViewModel.kt:457-459` filtered | safe |

Summary: the leaks that matter are **#1/#2 (email)**, **#4/#5 (message content)**, **#11 (login)**, **#12/#16/#21 (template/schedule body)**, **#17/#19 (billing strings)** and the **raw English enums** in **#6, #15, #18, #19**. Everything else is already guarded with a `?:` fallback or `stringOrNull`.

---

## 6. Hard-coded dimensions, scroll directions, wrap/clip risks

### 6.1 Fixed dimensions

| Value | Where | Purpose |
|---|---|---|
| `280.dp` | `NativePwaFrame.kt:74` | sidebar width (not resizable, no collapsed/icon mode) |
| `2.dp` | `NativePwaFrame.kt:74, 90, 107, 117, 123` | borders (sidebar, divider, logout, header) |
| `700.dp` | `NativePwaFrame.kt:38` | compact breakpoint |
| `720.dp` | `MainActivity.kt:461, 485` | content max width (inbox and legacy column) |
| `24.dp` | `MainActivity.kt:461, 486` | content padding |
| `42.dp` | `MainActivity.kt:464` | inbox logo box |
| `110.dp` | `MainActivity.kt:991` | management metric card width (3 × 110 + gaps overflows under ~360 dp of usable width) |
| `520.dp` | `MainActivity.kt:905` | management scroll viewport cap |
| `48.dp` | `MainActivity.kt:938` | owner "Editar admin" min height |
| `560.dp` | `NativeInboxContent.kt:83` | inbox default `heightIn` (overridden by the `fillMaxSize` call site) |
| `420.dp` | `NativeInboxContent.kt:424, 475`; `NativeMediaPreview.kt:33` | image preview caps |
| `320.dp` | `NativeInboxContent.kt:511, 591` | inline image caps |
| `360.dp` | `NativeMediaPreview.kt:70` | video cap |
| `1.dp` | `NativeMediaPreview.kt:70` | audio player placeholder |
| `44.dp`, `18.dp`, `16.dp`, `20.dp` | `NativeInboxContent.kt:326, 304, 584, 269` | branding logo / spinners |
| `12/14/16.dp` paddings, `8/10/12/16.dp` gaps | all cards | card padding scale |
| `0.25f / 0.75f` | `NativeMarketingContent.kt:134-135` | emoji/label field weights |
| `20.sp`, `11.sp` | `NativePwaFrame.kt:78, 87` | sidebar tile and badge font sizes |
| `0.dp` radii | `NativePwaTheme.kt:57-63` | all shapes squared |

### 6.2 Scroll containers

| Screen | Vertical scroll | Horizontal scroll | Notes |
|---|---|---|---|
| Legacy column (admin/owner/reseller) | `verticalScroll` `MainActivity.kt:486` | admin row `horizontalScroll` `:509` | owner row `:616` has **no** horizontal scroll |
| Management | inner `verticalScroll` + `heightIn(max 520)` `MainActivity.kt:902-906` | — | **nested same-axis scroll** inside the legacy column |
| Security | inner `verticalScroll` `NativeSecurityContent.kt:46` | — | nested same-axis scroll |
| Marketing | inner `verticalScroll` `NativeMarketingContent.kt:45` | — | nested same-axis scroll |
| Messages, Schedules, Logs, Billing, Admin, Dashboard | none of their own | — | rely entirely on the legacy column; their long lists are materialised eagerly (`forEach`) |
| Inbox | one `LazyColumn` `NativeInboxContent.kt:214` | — | single scroll surface, pagination button inside the list |
| Log details | `verticalScroll` on a `Text` `NativeLogsContent.kt:150` | — | scroll inside scroll |
| Dialogs | `UserDialog` `:458`, `MembersDialog` `:533`, `UserGroupsDialog` `:560`, `ScheduleEditor` `:114`, `TimelineDialog` `:134` | — | all others (management, marketing, billing) have **no** scroll — long ones (`Editar cliente`, 9 fields) can clip on small screens/landscape |
| Sidebar | **none** `NativePwaFrame.kt:91` | — | 11 admin items can overflow |

### 6.3 Wrap / clip hot spots

- `maxLines` truncation without ellipsis tuning: sidebar email (`NativePwaFrame.kt:105`), header email (`:121`), message content (`MainActivity.kt:1272`), schedule content (`NativeSchedulesContent.kt:95`), template body (`NativeAdminContent.kt:435`).
- Un-scrollable `Row`s that overflow horizontally on phones: schedule card actions (4 buttons, `NativeSchedulesContent.kt:99`), security actions (2 buttons, `NativeSecurityContent.kt:144`), marketing segment chips (`NativeMarketingContent.kt:126-131`), send-panel segment chips (`NativeAdminContent.kt:359-364`), send-panel target chips (`:350-357`), management tenant actions (4 buttons, `MainActivity.kt:965-970`), management metric row (3 × 110.dp, `:941-948`), owner Dashboard/Gestão row (`:616`), schedule editor `ChoiceRow` (6 recurrence values, `NativeSchedulesContent.kt:132`).
- `SpaceBetween` rows with long monospace titles and no `weight`: log header (`NativeLogsContent.kt:135`), billing rows (`NativeBillingContent.kt:59, 74`), summary row (`NativeSchedulesContent.kt:88`), message toolbar (`MainActivity.kt:1050`), inbox toolbar (`NativeInboxContent.kt:223`).
- Dashboard metric `Row(SpaceBetween)` (`MainActivity.kt:704-711`) has no `weight`/`maxLines`, so a long label pushes the value off-screen.
- `Text(..., modifier = Modifier.padding(top = 12.dp))` next to checkboxes (`NativeAdminContent.kt:373, 469, 537, 564`; `NativeSchedulesContent.kt:121`) — long names wrap under the checkbox instead of aligning.
- Linkified text (`NativeInboxContent.kt:635-676`) has no `maxLines`; very long bodies expand the card unboundedly.
- The inbox image preview and attachments list cap at 420.dp, so on landscape phones the dialog body is mostly scrolled content.
- `text` strings are hard-coded Portuguese in Kotlin (no `strings.xml`) → no translation, no plurals framework (e.g. `"{n} mensagem(ns)"`, `"{n} dia(s)"`).

---

## 7. Test inventory

### 7.1 Instrumented (`androidTest`)

| File | Lines | Covers | Tags / selectors used |
|---|---|---|---|
| `AuthContentTest.kt` | 481 | Login form enable/disable + password clearing (`:46`); all four roles + `Sair` (`:59`); marketing template removal dialog (`:72`, direct `NativeMarketingContent`); billing status/catalog/history + checkout callbacks (`:95`, direct `NativeBillingContent`); challenge key (`:120`); blocked state (`:148`); installation registration state (`:162`, `:174`); admin users/groups/send navigation (`:186`); composer template + segment (`:212`); composer attachment + upload pending (`:234`); user registration result (`:254`); unconfigured build (`:263`); history pagination (`:269`); owner management stats + edit admin (`:292`); history purge confirmation (`:316`); history search (`:335`); history detail attachments (`:373`); schedules empty state (`:396`); logs filters/details/pagination (`:423`); security ephemeral key + revocation (`:456`) | `login-id`, `login-password`, `device-key`, `admin-navigation-row`, `admin-schedules-navigation`, `admin-history-search`; mostly `onNodeWithText` |
| `NativeInboxContentTest.kt` | 531 | 18 tests: render + tap-to-read, callbacks, 700 ms auto-read, retry, unread snapshot, empty/failed, announcement, tabs/counts, branding + referral, menu bulk actions/logout, legacy feedback, image preview, attachments, attachment preview, video playback, linkified text, lazy large list | `inbox-list`, `inbox-item-{id}`, `create-referral`, `inbox-load-more`, `inbox-image-load-51`, `inbox-media-open-52`, `inbox-attachments-open-53`, `inbox-attachment-preview-700`, `personal-announcement` |
| `NativeMediaPlaybackTest.kt` | 278 | Protected media playback against a local `PrivateMediaServer` (auth headers + byte ranges), plus a negative test that unauthenticated requests are rejected; exercises `VideoView`/`bindProtectedMedia` | none (network-level assertions) |
| `NativeNotificationChannelsTest.kt` | 40 | Notification channels (MESSAGES etc.) | none |
| `NativeInboxProgressStoreTest.kt` (86), `NativeInboxSyncSchedulerTest.kt` (27), `NativeFcmTokenSyncSchedulerTest.kt` (30), `NativeMessagingAvailabilityTest.kt` (25), `NativeMessagingServiceManifestTest.kt` (22), `auth/KeystoreSessionStoreTest.kt` | | Background/sync/messaging/manifest/storage plumbing — no UI | none |

### 7.2 Unit (`test`)

`NativeFcmTokenSyncPolicyTest` (3), `NativeInboxHintTest` (2), `NativeInboxNotificationGateTest` (4), `NativeInboxSyncCoordinatorTest` (5), `NativeInboxSyncPolicyTest` (2), `NativeInboxSyncRunnerTest` (17), `NotificationPermissionTest` (7), `api/ManagedTrpcSessionsTest` (8), `api/NativeMediaClientTest` (6), `api/TrpcClientTest` (13), `auth/NativeInboxPageTest` (5: page parse, feedback contract + offset pagination, offset advance, oversized content, invalid/oversized rejection), `auth/NativeInboxReadQueueTest` (2), `auth/NativeSchedulesContractTest` (3: LocalDateTime→instant, SuperJSON date meta), `auth/NativeSessionManagerTest` (7), `auth/SessionCipherTest` (4). **No unit tests exist for any ViewModel's JSON parsing except `NativeInboxPage`** — e.g. `parseMessage`, `parseLog`, `parseSchedule`, billing/marketing parsers are untested, which is exactly where the null/empty-string leaks in §5 originate.

### 7.3 Coverage gaps in tests

- `NativePwaFrame` (sidebar, mobile header, 700 dp breakpoint, logout placement): **zero** tests.
- `NativeDashboardContent`: only indirectly (metrics never asserted).
- `NativeManagementContent`: one test (`ownerManagementRendersStatsAndAdminEditAction`); no dialog coverage (create/renew/edit/expiry/logo).
- `NativeSchedulesContent`: empty state only; no editor/timeline/delete.
- `NativeLogsContent`: filters/details/pagination covered; no empty/error state.
- `NativeSecurityContent`: key + revoke covered; no devices/events empty states.
- `NativeMarketingContent`: template removal only; no feedback panel/save.
- `NativeBillingContent`: happy path only; no unconfigured/error state.
- `NativeAdminContent`: users/groups/send happy path; no user/group dialogs, members dialog, delete confirmations.
- `NativeMediaPreview`: playback covered by the instrumented media test; `NativeImagePreview` only via inbox dialog.
- No test asserts the **navigation mapping bugs** (`groups`→Messages, `history`→Messages, `conversations`→Users/Groups).

---

## 8. Gap list versus the PWA (`client/src/App.tsx:175-220`, `client/src/components/DashboardLayout.tsx:256-276`)

PWA routes: `/my-notifications`, `/dashboard`, `/users`, `/groups`, `/messages`, `/conversations`, `/schedule`, `/history`, `/logs`, `/security`, `/marketing`, `/referrals`, `/subscription`, `/superadmin`, plus `/privacy`, `/account-deletion`, `/dica-do-dia`, `/convite/:token`.
PWA admin nav (in order): Dashboard, Usuários, Grupos, Mensagens, Conversas, Central de Marketing, **Indicações**, Agendamentos, Histórico, Logs, Plano & Cobrança, Segurança; owner/reseller additionally "Área do Dono"/"Área da Revenda" + "Admins dos Clientes".

1. **Missing pages**
   - **Conversas** (`/conversations`) — sidebar entry exists (`NativePwaFrame.kt:67`) but renders the Users/Groups screen (`MainActivity.kt:580` `else`). There is no chat/conversation model, no `NativeConversationsViewModel`, no message thread UI.
   - **Indicações** (`/referrals`, admin view of referral codes) — absent from the sidebar and the compact row; only the end-user "Indique e Ganhe" share button exists (`NativeInboxContent.kt:298-307`).
   - **"Admins dos Clientes"** (PWA owner/reseller route `/users`, `DashboardLayout.tsx:276`) — native folds admins into the "Gestão" list rows.
   - Legal/web-only routes (`/privacy`, `/account-deletion`, `/dica-do-dia`, `/convite/:token`) are not native screens (acceptable, but the invite landing is a growth funnel the app does not deep-link to).
2. **Merged pages**
   - Users + Groups are one section (`NativeAdminContent`, tabs `Usuários`/`Grupos`/`Enviar`) and one compact nav item `Usuários/Grupos` (`MainActivity.kt:514`).
   - History is merged into Messages (`history` → `messages`, `MainActivity.kt:432`) — same screen, same search field, same pagination.
   - Dashboard doubles as owner/reseller landing and admin landing (same metric card list).
3. **Broken / lossy navigation**
   - Sidebar `Grupos` opens Messages; sidebar `Histórico` opens Messages; neither is reachable as its own destination from the sidebar.
   - `Conversas` is a dead entry.
   - Compact mode has no sidebar and no drawer; admins get only 8 flat buttons (`MainActivity.kt:509-526`) and lose Conversas/Grupos/Histórico; owners keep a 2-button row that is the only path to Gestão.
   - Section state lives in `remember` (`MainActivity.kt:420-421`) → rotation/process death resets to Dashboard; no `SavedStateHandle`, no back-stack, no deep link (notification `open_inbox` extra is never consumed, `NativeNotificationSettings.kt:62`).
4. **Layout / responsiveness**
   - Single-column everywhere; fixed `720.dp` content cap (`MainActivity.kt:461, 485`) on tablets/landscape; sidebar fixed at `280.dp` with no collapse and no scroll (`NativePwaFrame.kt:73-91`).
   - PWA is multi-column and responsive: Dashboard `grid-cols-1 md:grid-cols-2 lg:grid-cols-4` (`client/src/pages/Dashboard.tsx:156`), Users master-detail `lg:grid-cols-[280px_1fr]` (`Users.tsx:973`) and `md:grid-cols-5` filter bar (`:647`), Subscription `lg:grid-cols-2` (`Subscription.tsx:157`). Native has no equivalent grid, no two-pane list/detail, no filter bar.
   - PWA mobile uses a sticky top bar with a `SidebarTrigger` sheet (`DashboardLayout.tsx:365-397`) and `p-3 md:p-6` padding (`:399`); native mobile header has no trigger and fixed 24.dp padding.
5. **Missing tables / data density**
   - Every collection is a vertical stack of `Card`s with `forEach` (no `LazyColumn` outside the inbox), so 100+ users/logs/schedules compose eagerly inside the outer scroll.
   - No tabular or list-detail presentation anywhere; comparisons (users × read rate, deliveries × status) are per-card rows.
   - No column sorting, no bulk selection, no column filters (only free-text search per screen).
6. **Missing responsive rules**
   - Only one breakpoint (700 dp, `NativePwaFrame.kt:38`); nothing adapts for landscape, foldables, tablets or large text/font scale; `TextUnit` scaling is untested and several fixed `dp` widths (110 dp metrics, 280 dp sidebar, 720 dp cap) will clip at 200 % font scale.
7. **Navigation/UX controls**
   - Horizontal-scroll nav only for the admin row; no nav for marketing segments, schedule recurrence, send-panel segments, schedule card actions, security actions, tenant actions → overflow instead of scroll.
   - Duplicate logout (up to 4 controls) and duplicate nav (sidebar + row) for admins.
   - Inconsistent labels for the same destination: `Plano & Cobrança` (sidebar) vs `Cobrança` (row); `Central de Marketing` vs `Marketing`; `Usuários`+`Grupos` vs `Usuários/Grupos`; `Área do Dono` vs `Gestão`.
8. **Feature gating parity**
   - PWA hides `schedule` unless `subscription.limits.scheduling` and `history` unless `limits.deliveryReports` (`DashboardLayout.tsx:263-264`); native always shows both.
   - PWA has role-scoped referral visibility; native has none.
9. **Consistency/state gaps**
   - Client-side filtering only for users/groups/schedules/logs; messages uses server search — inconsistent paging semantics.
   - Marketing error/state texts render without colour (`NativeMarketingContent.kt:56-60`) unlike every other screen.
   - Loading/empty/error copy is inconsistent in tone and punctuation across screens (`Carregando…` vs `Carregando ……`, `Tentar novamente` vs `Atualizar`), and there is no shared `EmptyState`/`ErrorState` composable.
10. **Accessibility**
    - No `contentDescription` on the sidebar `•` bullets, the `N` tiles, or icon-free text buttons; no `semantics` headings; 11 dp/20 sp fixed text sizes; contrast relies on the dark theme only. No tests exercise TalkBack semantics.

---

## 9. Highest-signal findings (for the next iteration)

1. `groups`, `history` and `conversations` in the sidebar do not open what their labels say (`NativePwaFrame.kt:65-70` + `MainActivity.kt:429-437, 580`).
2. Navigation state is `remember`-only (`MainActivity.kt:420-421`) — lost on rotation, no back-stack, notification deep link ignored.
3. `user.email` is rendered raw from `optString` in two shell locations (`NativePwaFrame.kt:105, 121` ← `auth/AuthViewModel.kt:77`) — the clearest `null`/empty leak.
4. Raw English enums and empty billing/template/schedule strings reach `Text` (§5 #6, #15, #17-19).
5. Nested same-axis scroll containers (legacy column + Management/Security/Marketing) and un-scrollable sidebars/button rows degrade small screens.
6. Compact mode has no drawer; admins lose three destinations and owners depend on a single 2-button row.
7. UI tests cover Inbox thoroughly but leave the shell, dialogs and the JSON parsers (except `NativeInboxPage`) largely untested.
