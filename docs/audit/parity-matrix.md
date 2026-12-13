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
| /messages | `NativeConversationsContent` | Página única como `Notifications.tsx`: busca, seletor de tenant (owner), card "Enviadas", rail 340dp com threads e painel de detalhe; modo lista/detalhe no compacto | notifications.list (+ tenantId do owner), purgeSent | buscar, paginar, apagar enviadas, nova mensagem, abrir detalhe/anexos | Reproduzida (mesma página para /messages e /conversations) |
| /conversations | `NativeConversationsContent` | Rail de conversas agrupado por destinatário/grupo/campanha + detalhe com mapa de entregas, anexos, quem respondeu e feedback | notifications.list, notifications.purgeSent | buscar, paginar, detalhe, anexos, limpeza confirmada | Reproduzida |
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

## Perfis

| Perfil | Rotas PWA | Android | Status |
| --- | --- | --- | --- |
| admin | base + Indicações (sem Área do Dono) | `nativeNavItems` | Reproduzido |
| owner | base + Área do Dono; Mensagens/Conversas/Agendamentos usam seletor de tenant (`superadmin.listTenants`); Usuários lista admins de clientes; Grupos/Logs explicam a restrição `requireTenantAdmin` do servidor | `NativeOwnerTenantsViewModel`, `NativeTenantSelector`, `NativeManagementPage(onlyAdmins=true)` | Reproduzido sem ampliar permissões |
| reseller | Área da Revenda + Admins dos Clientes | `nativeNavItems` | Reproduzido |
| user | Central de notificações sem shell | `NativeInboxContent` | Reproduzido |

## Limitações registradas

- O sandbox de desenvolvimento (aarch64) não executa emulador; as capturas reais do Android são
  produzidas no emulador API 36 do GitHub Actions e publicadas como artefato.
- As páginas autenticadas da PWA não podem ser capturadas sem uma conta de homologação; a
  comparação visual autenticada continua pendente de credenciais.
