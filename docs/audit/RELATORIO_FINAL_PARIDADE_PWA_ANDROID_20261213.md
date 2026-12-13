# Relatório final — paridade PWA ↔ aplicativo Android nativo

Data: 13/12/2026 · Repositório: `netvbox380-hue/notifiqueme-produ-ao-v5.0.3` · Branch: `main`
PWA de referência: https://notifique-me.work

## 1. HEAD inicial

`a6f34d5ae6e40303d25152b367142bb111258a03` (`main`), conferido no clone local e em
`git ls-remote`. O worktree estava limpo; não havia commits locais não publicados nem
commits remotos posteriores ao HEAD conhecido.

## 2. Checkpoint remoto anterior à implementação

Branch `backup/main-pre-full-pwa-parity-20261213` apontando para
`a6f34d5ae6e40303d25152b367142bb111258a03`. Nenhum checkpoint anterior foi sobrescrito
(as branches `backup/main-pre-*` existentes permanecem intactas; não houve force push,
reset --hard nem exclusão de histórico).

## 3. Arquivos alterados

34 arquivos, +4.637 / −368 linhas (`git diff --stat a6f34d5..0143ad4`). Principais:

- `android/app/src/main/java/work/notifique_me/nativeapp/NativeUi.kt` (novo): tokens PWA, tipografia, `BrutalistCard`, `PwaPageHeader`, botões, campos, grid responsivo.
- `NativeNavigation.kt` (novo): rotas idênticas à PWA, itens por perfil, `NativeShellInfo`, `nativeDisplay`.
- `NativePwaFrame.kt` (novo/reescrito): sidebar 256dp ≥768dp, drawer 288dp, barra da marca, logo, painel, badge, rodapé com suporte (WhatsApp) e Sair, top bar móvel.
- `NativePages.kt` (novo): login/desafio/bloqueio, roteador por `NativePage`, `NativeAppActions`, dashboard completo, páginas e cabeçalhos.
- `NativePwaTheme.kt`: tema Material3 com JetBrains Mono/Inter empacotadas.
- `MainActivity.kt`: roteador com `rememberSaveable` + `BackHandler`, shell conectado, ações rápidas, limpeza de estado.
- `auth/AuthViewModel.kt`: estatísticas tipadas do dashboard e `refreshShell()` via `tenant.getSubscription`.
- `auth/NativeReferralsViewModel.kt` (novo): indicações reais via `referrals.adminList`.
- `NativeAdminContent.kt`: abas configuráveis e página de composição isolada.
- `auth/NativeManagementViewModel.kt`: correção da origem de "null".
- `AuthContentTest.kt`: navegação pelos itens reais com testTags de rota.
- `res/font/*`, `res/drawable-nodpi/pwa_logo.png`, `styles.xml` (fundo preto), `build.gradle.kts` (ícones estendidos).
- `docs/audit/*`: auditorias, matriz de paridade, notas e capturas da PWA.

## 4. Commits

```
b5c554d feat(android): roteador e shell fiéis à PWA, dashboard com cards, ações rápidas e informações da conta
53d431f feat(android): indicações com dados reais, correção da origem de 'null' e testes alinhados à navegação da PWA
d40681a fix(android): login idêntico à captura real da PWA (cartão no topo, campos rotulados com ícones, botão Entrar)
771a4c5 feat(android): suporte do rodapé abre o WhatsApp como na PWA e matriz de paridade documentada
01867c6 test(android): navegar pelo drawer móvel com testTags de rota e botão de login por tag
fc042ad test(android): login sem performScrollTo e logout exercitado no drawer aberto
20fe629 test(android): sair pela sidebar com testTag e desafio sem scroll
464edc3 test(android): remover performScrollTo dos campos do desafio (cartão não é rolável)
0143ad4 fix(android): campos de login com ImeAction.Done (Enter conclui, como na PWA)
```

## 5. Arquitetura implementada

- **Tokens centralizados** em `Pwa` (cores, tipografia mono/sans, alturas) e `PwaWindowInfo` (sm/md/lg).
- **Componentes reutilizáveis**: `BrutalistCard`, `PwaSurface`, `PwaPageHeader`, `PwaGrid`, `PwaField`, `PwaBadge`, `PwaPrimaryButton`, `PwaOutlineButton`, `PwaTextField`, estados de carregamento/erro/vazio.
- **Navegação única**: enum `NativePage` com as mesmas rotas da PWA; `nativeNavItems(role, shellInfo)` reproduz ordem e gating por plano; `nativeLandingPage` reproduz o destino pós-login.
- **Shell único**: `NativePwaFrame` (sidebar/drawer/top bar/rodapé) usado por todas as páginas administrativas; o perfil USER permanece sem shell, como `/my-notifications`.
- **ViewModels por domínio** preservados; o app só consome procedimentos tRPC existentes (nenhum endpoint novo, nenhuma regra de autorização alterada).
- **Testabilidade**: testTags estáveis por rota (`nav-<rota>`), login (`login-id`, `login-password`, `login-submit`, `device-key`) e saída (`sidebar-logout`).

## 6. Inventários consultados

`docs/audit/pwa-dashboard-login-security-billing.md`, `pwa-inbox-messages-history-logs.md`,
`pwa-users-groups-owner-schedule.md`, `android-current-state.md`.

## 7. Matrizes de comparação

`docs/audit/parity-matrix.md` — shell, navegação por perfil e 15 rotas, com estrutura, dados,
ações e status (reproduzida / parcial / estrutura legada com cabeçalho PWA).

## 8. Homologação visual comparativa

- PWA: capturas reais em navegador headless (Chromium) para 320, 360, 390, 430, 600, 768, 1024, 1280, 1440 e 1920 px, em `docs/audit/screens/pwa-login-*.png`.
- A comparação da tela de login revelou divergência estrutural (cartão ancorado no topo, 28rem, sem bloco de logo, campos com rótulo e ícone, botão vermelho de largura total). O login Android foi refeito a partir dessa evidência (commit d40681a).
- **Limitação declarada**: não há emulador Android executável neste sandbox (aarch64 sem KVM); as telas Android não foram fotografadas aqui. A verificação Android foi feita por testes instrumentados no CI (API 26 e 36), não por comparação visual pixel a pixel.
- **Limitação declarada**: as páginas autenticadas da PWA exigem credenciais de um tenant real que não estão no repositório; por isso não foram capturadas lado a lado com o Android. O proprietário deve fornecer uma conta de homologação para fechar essa etapa.

## 9. Problemas encontrados

1. Identificação "null" sob o nome do aplicativo: `AuthViewModel.profile()` usava `optString("email")`/`optString("name")`; o org.json devolve o literal `"null"` quando a coluna é NULL, e o topo móvel exibe o e-mail sob a marca.
2. Navegação diferente da PWA: telas agregadas ("Usuários/Grupos", "Gestão"), sem ordem de menus nem gating por plano.
3. Dashboard distinto: "Visão geral" com métricas em lista, sem cards, banner de owner, faixa de assinatura, ações rápidas e informações da conta.
4. Login distinto da PWA real.
5. Compose 1.7.6 não expõe `RectangleShape`.
6. Testes instrumentados assumiam rótulos antigos e não abriam o drawer em telas compactas.

## 10. Correções aplicadas

- Origem do "null" corrigida na fonte com `stringOrNull` em nome, e-mail, slug, plano e status (AuthViewModel e NativeManagementViewModel); `nativeDisplay()` ficou apenas como proteção de textos livres.
- Rotas, ordem de menus, rótulos de painel e badges idênticos à PWA; itens condicionados por `limits.scheduling`/`limits.deliveryReports` vindos de `tenant.getSubscription`.
- Dashboard reproduzido linha a linha de `Dashboard.tsx` (título 4xl, barra, subtítulo com marca, banner owner, faixa de plano com aviso <30 dias, grid 1/2/4, ações rápidas 1/3, informações da conta 2/4), com valores reais de `tenant.getStats`, `tenant.adminOverview` e `superadmin.getStats`.
- Login refeito conforme captura real; suporte do rodapé abre `wa.me` como na PWA.
- Indicações com dados reais (`referrals.adminList`), status e confirmação de assinatura.
- `PwaRect` (RoundedCornerShape(0.dp)) substitui o símbolo inexistente.

## 11. Testes executados

| Verificação | Resultado |
| --- | --- |
| `npm ci` | OK |
| `npm run check` (tsc --noEmit) | OK |
| `npm test` (vitest) | 149 aprovados, 65 ignorados, 0 falhas (19 arquivos) |
| `npm run build` (client + server) | OK |
| `gradle :app:compileDebugKotlin` | OK |
| `gradle :app:testDebugUnitTest` | 88 testes, 0 falhas |
| `gradle :app:lintDebug` | OK |
| `gradle :app:assembleDebug` | OK |
| CI "Notifique-me CI" PWA (run 49131146623) | sucesso |
| CI "Notifique-me Android CI" (run 49131146608) | sucesso: 55 testes instrumentados em API 26 e API 36 + job android-debug |
| Workflow "Notifique-me Android Release" (run 49131825973) | sucesso |

Execuções intermediárias de instrumentação falharam durante a troca de navegação (fc042ad, 20fe629,
464edc3) e foram corrigidas até a execução verde final em 0143ad4; as falhas ficaram registradas no histórico do CI.

Observação: os 65 testes ignorados do vitest são suítes que exigem PostgreSQL/serviços externos; não foram contados como aprovados.

## 12. Testes não executados e causas

- Suítes de integração com PostgreSQL: o sandbox não tem banco configurado; o CI oficial da PWA executa apenas a etapa que passou (check/test/build). Não foram declaradas aprovadas.
- Homologação visual Android em aparelho/emulador local: ausência de KVM no sandbox aarch64.
- Comparação autenticada PWA ↔ Android com a mesma conta/tenant: sem credenciais no repositório; bloqueio externo registrado.

## 13. Regressões

Nenhuma regressão observada nos testes executados. As asserções existentes foram mantidas em intenção
(login, desafio, bloqueio, marketing, cobrança, histórico com paginação/limpeza/busca, anexos,
agendamentos, logs, segurança, gestão do dono); mudou apenas o caminho de navegação, agora pelos
itens reais da PWA com testTags. Nenhum recurso foi desabilitado para passar em teste.

## 14. Pendências conhecidas

1. `/messages` e `/conversations` ainda não reproduzem o rail de conversas + painel de detalhe da PWA; hoje são composição e lista de envios com cabeçalho PWA.
2. Marketing, Agendamentos, Logs, Plano & Cobrança e Segurança usam o conteúdo interno legado sob o cabeçalho PWA; a estrutura interna ainda não é idêntica à das páginas React.
3. Homologação visual Android e comparação autenticada dependem de emulador/dispositivo e de uma conta de homologação.

## 15. Checkpoint final

Branch `backup/main-post-full-pwa-parity-20261213` = `0143ad48e23376f3ec753880626f265ff4e5010f`.

## 16. SHA final

`0143ad48e23376f3ec753880626f265ff4e5010f` (`main`, publicado no GitHub).

## 17. APK/AAB assinados (não publicados na Play Store)

- APK: https://files.manuscdn.com/user_upload_by_module/session_file/310519664147732745/BiawcGTRnolcITlt.apk (13.795.823 bytes)
- AAB: https://files.manuscdn.com/user_upload_by_module/session_file/310519664147732745/pAwsFTelhxLnEMSm.aab (13.399.661 bytes)
- Artifacts do workflow: https://github.com/netvbox380-hue/notifiqueme-produ-ao-v5.0.3/actions/runs/49131825973

## 18. SHA-256, assinatura e versão

- APK SHA-256: `af114442e7c173d09833463dbc3f282e139fe0010e7771eade71803549a09836`
- AAB SHA-256: `c859c0f7bd20c36f54aed748b8abe543d9da50698f93451104053aa526000e98`
- Certificado (apksigner): CN=fabio aquino, OU=notifiqueme, O=fabio aquino, C=br
- SHA-256 do certificado: `5459aa99e57f27218e0dcd7a2b0faae28c2533bec1ee16d26fba36aaeee935e1` (igual ao esperado `54:59:AA:99:E5:7F:27:21:8E:0D:CD:7A:2B:0F:AA:E2:8C:25:33:BE:C1:EE:16:D2:6F:BA:36:AA:EE:E9:35:E1`)
- SHA-1: `b51e3599b688acf945c28eec70e7fb4f12d94963` · esquema v2 verificado
- Pacote `work.notifique_me.twa`, versionCode 7, versionName 7.0.0, minSdk 26, targetSdk 36 (versão não alterada)

## 19. Links de referência

- Repositório: https://github.com/netvbox380-hue/notifiqueme-produ-ao-v5.0.3
- CI Android (sucesso): https://github.com/netvbox380-hue/notifiqueme-produ-ao-v5.0.3/actions/runs/49131146608
- CI PWA (sucesso): https://github.com/netvbox380-hue/notifiqueme-produ-ao-v5.0.3/actions/runs/49131146623
- Release assinado: https://github.com/netvbox380-hue/notifiqueme-produ-ao-v5.0.3/actions/runs/49131825973
- Capturas da PWA: `docs/audit/screens/`

## 20. Conclusão

O shell, a navegação por perfil, o dashboard e o login passaram a reproduzir a estrutura real da PWA,
com os mesmos dados e operações por perfil, e a origem do "null" foi corrigida na fonte. O build
Android compila, passa em 88 testes unitários, no lint, em 55 testes instrumentados nas APIs 26 e 36,
e o APK/AAB assinados foram gerados e verificados com o certificado oficial.

A paridade **não está homologada como integral**: as telas `/messages` e `/conversations` e a
estrutura interna de Marketing, Agendamentos, Logs, Cobrança e Segurança ainda são parciais, e não
houve comparação visual autenticada PWA ↔ Android por falta de emulador local e de credenciais de
homologação. Essas pendências estão registradas acima e devem ser fechadas antes de declarar a
missão concluída.

## 21. Adendo — correções responsivas e varredura (13/12/2026)

Depois do relatório anterior, a branch `main` recebeu correções locais para evitar compressão de
ações em telas estreitas. A rodada reorganiza ações e filtros em fluxos adaptativos, rearranja as
métricas de Agendamentos em grid e mantém os callbacks existentes. Os testes Compose adicionados
cobrem 320–1920 dp em Agendamentos e Histórico.

A comparação do código confirmou que as telas PWA de Grupos e Usuários invalidam as consultas de
associação após salvar. No Android, o estado da seleção agora é atualizado somente depois do sucesso
real das mutações existentes, evitando que o próximo toque envie a seleção anterior. Nenhum endpoint,
escopo de tenant ou regra de autorização foi alterado.

A varredura também confirmou que o menu OWNER mostra rotas-base cujos ViewModels nativos são limpos
para esse perfil. O PWA mostra as mesmas rotas, mas os procedimentos usados pelo Android ainda
precisam de validação de acesso antes de habilitar os carregamentos; por isso essa pendência não foi
alterada nesta rodada.

No estado final, passaram localmente `:app:compileDebugKotlin`, `:app:testDebugUnitTest`,
`:app:lintDebug`, `:app:assembleDebug` e `:app:compileDebugAndroidTestKotlin`. Os testes instrumentados
foram compilados, mas não executados no sandbox, que não dispõe de `adb` nem emulador. A primeira
execução da CI ([49143036326](https://github.com/netvbox380-hue/notifiqueme-produ-ao-v5.0.3/actions/runs/49143036326))
aprovou o build, mas falhou em instrumentação nas APIs 26 e 36: os testes de Segurança e responsividade
esperavam controles visíveis sem rolar a página. Os testes foram ajustados para usar o wrapper real
`PwaPage` e rolar até os controles; uma nova CI ainda deve validar essa alteração. O APK/AAB assinado
listado neste relatório antecede essas correções e não contém o novo layout; nenhum release novo foi
gerado nem publicado na Play Store.

## 22. Adendo final — Conversas, escopo do OWNER e evidências de emulador (13/12/2026)

Esta rodada partiu do HEAD `b4d4d1c32d04deee11a20f7512de60be2c75ab06` e criou, antes de qualquer
alteração, o checkpoint remoto `backup/main-pre-owner-conversations-20261213` apontando para esse
commit. Nenhum checkpoint anterior foi sobrescrito.

### 22.1 O que foi implementado

A PWA serve `/messages` e `/conversations` com a mesma página `Notifications.tsx`. O Android tinha
um compositor e uma lista de envios separados, então a tela foi reescrita como
`NativeConversationsContent`: busca, seletor de tenant para o owner, botões "Apagar enviadas" e
"Nova mensagem", card "Enviadas", rail de conversas de 340dp e painel de detalhe com itens, mapa de
entregas, anexos, quem respondeu e feedback; no compacto há alternância lista/detalhe com
`BackHandler`. A agregação ficou em `NativeThreads.kt` e segue a mesma regra da PWA: um thread por
destinatário único, por grupo único ou por campanha, com as métricas sobrescritas pela mensagem
mais antiga do lote.

Para o perfil OWNER, os ViewModels de mensagens, agendamentos e marketing passaram a receber o
tenant escolhido em `superadmin.listTenants` (`NativeOwnerTenantsViewModel`), com o primeiro tenant
como padrão, exatamente como a PWA. `tenant.listMyUsers`, `groups.list` e `tenant.listLogs`
continuam exigindo `requireTenantAdmin`; o app não ampliou permissões e mostra uma página
explicativa nessas rotas, igual ao erro que a PWA exibe. A Cobrança do owner carrega
`tenant.getSubscription`, pula `billing.status`/`billing.history`/`getUsageToday` e exibe o banner
de super-admin. Usuários do owner lista os administradores dos clientes.

### 22.2 Commits

`ed5d31e` telas de conversas e escopo do owner; `f1a9cba` testes de threads; `11594d2` e `8816703`
CI de capturas; `aff8f1f` FLAG_SECURE só no release; `5b52a57` captura sem Gradle extra;
`51b9ba9` capturas da PWA nas onze larguras; `bcefe2c` substituição dos renders JVM por capturas
reais; `ea07b6c` botão "Entrar" sempre habilitado como em `Login.tsx`.

### 22.3 Testes

| Verificação | Resultado |
| --- | --- |
| `:app:testDebugUnitTest` | 97 testes, 0 falhas (inclui 9 de `NativeThreadsTest`) |
| `:app:lintDebug` | OK |
| `:app:compileDebugAndroidTestKotlin` | OK |
| `:app:assembleDebug` | OK |
| CI Android run 49152487991 | sucesso: 57 testes instrumentados na API 26 e 57 na API 36, mais o job de build |
| CI PWA run 49152488076 | sucesso |
| Release run 49153271022 | sucesso, com verificação de keystore e artefatos |

Os renders JVM chegaram a ser implementados, mas o runtime nativo do Robolectric não tem build para
linux-aarch64 (o sandbox) e, no runner x86_64, `captureToImage` estourava timeout porque a
composição nunca ficava ociosa; eles foram removidos e substituídos por capturas reais.

### 22.4 Homologação visual

O job da API 36 agora instala o APK de debug apontando para `https://notifique-me.work`,
redimensiona o display para 320, 360, 390, 412, 480, 600, 768, 1024, 1280, 1440 e 1920 dp
(`wm size` com 160 dpi) e grava `screencap` em cada largura. As capturas estão em
`docs/audit/screens/android-device-login-<largura>dp.png` e os pares com a PWA em
`docs/audit/screens/pairs/`. A comparação do login mostra a mesma estrutura nas onze larguras; o
único desvio encontrado (botão cinza com campos vazios) foi corrigido em `ea07b6c`.

**Pendência externa:** as telas autenticadas não foram comparadas lado a lado porque exigem uma
conta de tenant real, que não está no repositório. Sem essas credenciais a homologação visual
completa continua aberta.

### 22.5 APK e AAB assinados

- APK: https://files.manuscdn.com/user_upload_by_module/session_file/310519664148328216/DAVcptZvRuXkULLL.apk (13.844.975 bytes)
- AAB: https://files.manuscdn.com/user_upload_by_module/session_file/310519664148328216/CixlmhAUemQUdbYG.aab (13.450.228 bytes)
- APK SHA-256: `e4adae8d7b34dc46bd855577a293f2fd472606cd8d6f2765097081e269833715`
- AAB SHA-256: `e8f24ca5bbe18741087b8892013cd2ca425800608eee89b710fa53895110dfcc`
- Pacote `work.notifique_me.twa`, versionCode 7, versionName 7.0.0, minSdk 26, targetSdk 36
- Certificado verificado com `apksigner`: SHA-1 `b51e3599b688acf945c28eec70e7fb4f12d94963`,
  SHA-256 `5459aa99e57f27218e0dcd7a2b0faae28c2533bec1ee16d26fba36aaeee935e1`, esquema v2
- Evidência bruta: `docs/audit/release-verification-7.0.0-20261213.txt` e
  `docs/audit/apk-certs-7.0.0-20261213.txt`

### 22.6 Pendências restantes

1. Homologação visual das telas autenticadas depende de credenciais de homologação.
2. As suítes de integração da PWA que exigem PostgreSQL continuam fora do alcance do sandbox.
3. A entrega de FCM foi validada por código e configuração; não há prova de push recebido em
   aparelho físico nesta rodada.
