# Matriz de paridade PWA ↔ Android — 13/12/2026

Referência: https://notifique-me.work (PWA) e `client/src/App.tsx`, `DashboardLayout.tsx`,
`Dashboard.tsx`, `Login.tsx` do repositório. Android: `android/app/src/main/java/work/notifique_me/nativeapp`.

## Shell

| Elemento PWA | Android | Status |
| --- | --- | --- |
| Sidebar fixa 16rem a partir de md (768px) | `NativePwaFrame`, 256dp a partir de 768dp | Reproduzido |
| Drawer 18rem abaixo de md | `ModalDrawerSheet` 288dp | Reproduzido |
| Barra de cor da marca (h-1.5 w-20) | `BrandBar` 80×6dp com cor validada | Reproduzido |
| Logo 48dp + nome text-xl mono + painel + badge | `SidebarPanel` (logo/AsyncImage, `Pwa.H3`, `nativePanelLabel`, `PwaBadge`) | Reproduzido |
| Nav h-11, ícone 20dp, item ativo accent | `SidebarItem` 44dp, ícone 20dp | Reproduzido |
| Rodapé: nome, e-mail, perfil, suporte, Sair | `SidebarFooter` | Reproduzido |
| Top bar móvel: menu, logo 32dp, marca, e-mail, Sair | `MobileTopBar` | Reproduzido |
| Main p-3 md:p-6 | `pwaMainPadding` (12/24dp) | Reproduzido |

## Navegação por perfil

Ordem idêntica a `DashboardLayout.tsx`: Dashboard, Usuários, Grupos, Mensagens, Conversas,
Central de Marketing, Indicações (oculta para owner), Agendamentos (se `limits.scheduling`),
Histórico (se `limits.deliveryReports`), Logs, Plano & Cobrança, Segurança; owner acrescenta
Área do Dono; reseller vê Área da Revenda e Admins dos Clientes. Implementado em `nativeNavItems`.

## Páginas

| Rota | Tela Android | Estrutura | Dados reais | Ações | Status |
| --- | --- | --- | --- | --- | --- |
| /login | `NativeSignedOutContent` | Cartão 28rem no topo, campos rotulados com ícone, botão vermelho | auth.login/authorize | login, desafio, cancelar | Reproduzida (comparada com capturas 320–1920) |
| /dashboard | `NativeDashboardPage` | h1 + barra, banner owner, faixa de plano, grid 1/2/4, ações rápidas 1/3, informações da conta 2/4 | tenant.getStats, tenant.adminOverview, superadmin.getStats, tenant.getSubscription | atualizar, navegar pelas ações | Reproduzida |
| /users | `NativeAdminContent(initialTab=users)` | Cabeçalho + busca + cartões de usuário + diálogos | tenant.listUsers/listGroups | criar, editar, remover, grupos | Reproduzida |
| /groups | `NativeAdminContent(initialTab=groups)` | Cabeçalho + busca + cartões de grupo + membros | tenant.listGroups | criar, editar, remover, membros | Reproduzida |
| /messages | `NativeComposerPage` | Cabeçalho + painel de composição (título, conteúdo, destino, anexos, confirmação) | tenant.listMyUsers/listGroups/templates | enviar, anexar, usar modelo | Parcial: sem o rail de conversas e o painel de detalhe da PWA |
| /conversations | `NativeMessagesContent` | Cabeçalho + busca + lista de envios com detalhes | tenant.listSentMessages | buscar, paginar, detalhes, anexos | Parcial: lista de envios, não agrupada por conversa |
| /marketing | `NativeMarketingContent` | Cabeçalho + segmentos, templates e feedbacks | tenant marketing | criar, duplicar, remover, salvar | Estrutura legada com cabeçalho PWA |
| /referrals | `NativeReferralsPage` | Cabeçalho + cartões de convite com status e assinatura | referrals.adminList | atualizar | Reproduzida (leitura) |
| /schedule | `NativeSchedulesContent` | Cabeçalho + lista, novo agendamento, linha do tempo | tenant schedules | criar, editar, ativar, remover | Estrutura legada com cabeçalho PWA |
| /history | `NativeMessagesContent` | Cabeçalho + busca global + paginação + limpeza confirmada | tenant.listSentMessages | buscar, paginar, detalhes, limpar | Reproduzida |
| /logs | `NativeLogsContent` | Cabeçalho + filtro + detalhes + paginação | tenant.listLogs | filtrar, expandir, paginar | Estrutura legada com cabeçalho PWA |
| /subscription | `NativeBillingContent` | Cabeçalho + plano, créditos, catálogo, histórico | billing procedures | assinar, comprar créditos | Estrutura legada com cabeçalho PWA |
| /security | `NativeSecurityContent` | Cabeçalho + dispositivos, eventos, chave | security procedures | revogar, regenerar | Estrutura legada com cabeçalho PWA |
| /superadmin | `NativeManagementPage` | Cabeçalho + estatísticas + seções de clientes/admins | management procedures | criar, renovar, editar, remover, logo, validade, senha | Reproduzida (owner e revenda) |
| /my-notifications | `NativeInboxContent` sem shell | Cabeçalho próprio, lista, anexos, feedback | inbox procedures | ler, marcar, limpar, indicar | Reproduzida (sem alteração) |

## Correção do "null"

Origem: `AuthViewModel.profile()` usava `optString("email")`, que devolve o literal `"null"`
quando a coluna é NULL no JSON; esse valor era exibido sob o nome da marca no topo móvel.
Correção na fonte: `stringOrNull("email")`/`stringOrNull("name")`; o mesmo tratamento foi
aplicado em `NativeManagementViewModel` (nome, e-mail, slug, plano, status). `nativeDisplay()`
permanece apenas como rede de segurança para textos livres vindos do servidor.

## Limitações registradas

- Sem emulador Android local (sandbox aarch64 sem KVM): a homologação visual Android depende do
  CI (API 26 e 36) e de capturas instrumentadas; as telas Android não foram fotografadas aqui.
- /messages e /conversations ainda não reproduzem o rail + detalhe da PWA.
