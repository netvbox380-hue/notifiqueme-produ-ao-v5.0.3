# Notifique-me — relatório cumulativo de finalização

Atualizado em 11/12/2026.

## Ponto de partida verificado

- Repositório: `netvbox380-hue/notifiqueme-produ-ao-v5.0.3`.
- Branch de trabalho: `main`.
- SHA inicial remoto e local: `fb0b16d5f1012a9561d190e99c768ce4e69de06a`.
- Estado inicial: branch sincronizada e working tree limpo.
- Checkpoint remoto preservado: `backup/main-pre-finalization-audit-20261211` no SHA inicial.
- CI do SHA inicial: workflows Web e Android aprovados.
- Baseline local Web: `npm run check` aprovado; Vitest aprovado com 145 testes, 59 skips e 0 falhas.
- Primeiro checkpoint pós-validação: `backup/main-pre-management-ci-approved-20261211` em `0536b82f672b40dbe4be15e343e71099736ccea9`.
- Checkpoint pré-operações administrativas nativas: `backup/main-pre-admin-native-operations-20261211` em `b4ecb47a8129f8c2b5365f431b30669d8fdb1685`.

## Ambiente

Disponíveis: Git, GitHub CLI autenticado, Node.js 22.23.4, npm 10.9.9, Java runtime 21.

Não disponíveis neste sandbox: `javac`, Gradle, Android SDK, Build Tools, ADB e emulador. A validação Android permanece delegada ao GitHub Actions, que instala JDK 17, Gradle 8.11.1, SDK e emuladores API 26/36.

## Inventário funcional inicial

### Web

Rotas verificadas: login, Inbox do usuário, dashboard, usuários, grupos, mensagens/conversas, agendamentos, histórico, logs, segurança, marketing, indicações, assinatura e área Owner/SuperAdmin.

Procedures backend verificadas incluem operações de tenant, usuários, grupos, notificações, uploads, schedules, marketing, segurança, reseller e superadmin.

### Android existente

Implementado e homologado no ponto de partida: autenticação nativa com sessão protegida, Inbox autenticada com paginação/auto-leitura, sincronização autenticada, notificações locais, preview de imagens/anexos, dashboard por perfil e consulta de mensagens enviadas/detalhes para admin.

Lacuna principal confirmada: owner e reseller exibiam apenas um dashboard genérico, apesar de existirem consultas backend autorizadas para gestão. Não foi ativado FCM nem alterada a estratégia de entrega.

## Alterações realizadas nesta etapa

### Owner e reseller — gestão nativa

Classificação: **Implementado / Integrado**; aguardando compilação Android no CI.

Arquivos:

- `android/app/src/main/java/work/notifique_me/nativeapp/auth/NativeManagementViewModel.kt`
- `android/app/src/main/java/work/notifique_me/nativeapp/MainActivity.kt`
- `FINALIZACAO_PROGRESSO.md`

Implementação:

- Owner consulta `superadmin.listTenants` e `superadmin.listAllUsers`.
- Reseller consulta `reseller.listTenants` e `reseller.listAdmins`.
- A Activity agora apresenta navegação nativa entre Dashboard e Gestão para esses perfis.
- A UI possui estados de carregamento, erro, vazio e atualização explícita.
- Nenhuma permissão foi ampliada; escopo, sessão e dispositivo continuam sendo validados pelo backend e pelo cliente tRPC existente.

Testes desta etapa: Android CI `48896627051` aprovado. O job debug aprovou `testDebugUnitTest`, lint, assembleDebug, APK de instrumentação e verificação do applicationId; os testes instrumentados passaram em API 26 e API 36. A verificação local continua limitada pela ausência de Gradle/SDK neste sandbox.

## Pendências prioritárias

1. Adicionar operações de criação/edição/remoção e formulários nativos para tenant, usuários e admins, respeitando os contratos já existentes.
2. Completar a experiência admin: usuários, grupos, composição/envio, agendamento, histórico, logs, marketing, segurança e assinatura.
3. Implementar mídias de áudio/vídeo com streaming/Range e autenticação.
4. Auditar e corrigir a divergência de logo no fluxo de criação de tenant por reseller.
5. Investigar `reseller.getStats.totalNotifications` e a regra correta de contagem.
6. Corrigir ou documentar a visibilidade Web de menus owner para handlers que exigem escopo de tenant.
7. Executar CI Android e homologação ponta a ponta; gerar APK/AAB somente com keystore oficial disponível e autorização de distribuição.

Nenhuma pendência acima deve ser apresentada como concluída antes de integração e validação.

## Atualização — estatística do reseller

Classificação: **Implementado / Integrado / Testado localmente**.

O procedimento `reseller.getStats` deixou de retornar `totalNotifications: 0`. A contagem agora usa `notifications INNER JOIN tenants` e filtra pelo `resellerId` da revenda autenticada, preservando isolamento entre revendas e tenants. A alteração foi validada com `npm run check` e Vitest: 145 testes aprovados e 59 ignorados, sem falhas. O CI geral `48897516546` também foi aprovado, incluindo typecheck, build, bootstrap/idempotência PostgreSQL e regressões de segurança, Inbox e mídia.


## Atualização — auditoria e mídia nativa do perfil USER

Checkpoint remoto criado antes das alterações: `backup/main-pre-user-native-media-20261211`, apontando para o SHA `837bec7a554c9c7693d431af63e0b5d66b3392fb`.

A matriz comparativa oficial foi criada em `PARIDADE_FUNCIONAL.md`, baseada diretamente em `client/src/pages/UserNotifications.tsx`, `client/src/components/MediaViewer.tsx`, `NativeInboxContent.kt`, `NativeInboxViewModel.kt`, `NativeMediaClient.kt` e nos contratos do backend. Ela registra comportamento PWA, procedure, estado Android, arquivos, testes, homologação e lacunas, sem considerar botões decorativos como paridade.

### Mídia autenticada Android

Classificação: **Implementado / Integrado; aguardando Android CI e homologação de playback real**.

Arquivos alterados: `NativeMediaClient.kt`, `NativeInboxViewModel.kt`, `NativeInboxContent.kt`, `MainActivity.kt`, `NativeMediaClientTest.kt` e `NativeInboxContentTest.kt`.

Vídeo e áudio protegidos usam o endpoint já existente `/api/media?fileKey=...`, mantendo `Authorization` e `x-native-device` somente em memória. O `VideoView`/`MediaPlayer` nativo recebe headers sem token na URL e pode emitir requisições `Range`; o backend já preserva autorização de tenant/entrega e `206 Partial Content`. Mensagens e anexos agora oferecem `Reproduzir vídeo` ou `Ouvir áudio`; o diálogo tem carregamento, erro, retry e fechamento, sem WebView e sem endpoint novo. Formatos genéricos continuam explicitamente indisponíveis; não foram criadas operações simuladas.

Testes unitários cobrem classificação de áudio e não exposição do token na URL; teste instrumentado cobre a ação real de vídeo e garante que não seja tratado como imagem. `git diff --check` foi aprovado. A compilação Android local não é possível neste sandbox porque `javac`, Gradle, Android SDK, Build Tools, ADB e emulador não estão disponíveis; o workflow oficial permanece obrigatório.

O Android CI `48908642875` foi aprovado integralmente: testes unitários, lint, `assembleDebug`, APK de instrumentação e instrumentação Compose em API 26 e API 36. As advertências do GitHub Actions sobre versões Node 20/setup-java v4 são avisos da infraestrutura e não falhas do produto.

### Linkificação segura do conteúdo USER

Após o checkpoint `backup/main-post-user-media-pre-linkify-20261211` no SHA `abd58cccece46c320cec33a53b856261269519a0`, o cartão Android passou a reproduzir a regra da PWA para URLs `http://`, `https://` e `www.`. A implementação preserva texto e pontuação, remove pontuação final comum da âncora, aceita somente esquemas HTTP(S) ao abrir o navegador e mantém o clique do link separado da ação de marcar a mensagem como lida.

Esta alteração aguardava um novo Android CI antes de ser considerada homologada. Depois dela, as pendências USER ficam restritas à homologação de playback real com arquivos privados e `206 Partial Content`; a matriz ADMIN, OWNER e Reseller só deve avançar após essa confirmação.

## Atualização — homologação da linkificação USER

O checkpoint `backup/main-pre-linkify-test-fixture-20261211` preserva o estado anterior à correção da fixture instrumentada. O commit `199365ae38067198e3642d3f3f255c45b47e8742` tornou explícita a seleção da aba `Todas` e a rolagem até o cartão lido antes da asserção de URL; não houve alteração de produção nessa correção.

O Android CI `48911011067` foi aprovado integralmente no commit `199365a`: compilação, testes unitários, lint, `assembleDebug`, APK instrumentado e testes Compose em API 26 e API 36. A linkificação segura do conteúdo USER está, portanto, **implementada, integrada, testada e homologada**. Os avisos de depreciação Node 20/setup-java v4 pertencem à infraestrutura do workflow e não reprovaram o produto.

Com o conjunto USER fechado, permanecem como pendências funcionais reais: homologar playback de vídeo e áudio privados com arquivos reais e resposta `206 Partial Content`; confirmar essa reprodução em ambiente autenticado de homologação; e as lacunas explicitamente parciais da matriz, como remetente que não existe no modelo nativo atual, formatos genéricos de anexo e informações auxiliares de conta. A auditoria ADMIN passa a ser a próxima frente; OWNER e Reseller seguem depois da conclusão das operações administrativas aplicáveis.

## Atualização — auditoria comparativa ADMIN

Foi concluída a auditoria paralela das nove áreas administrativas da PWA: Usuários, Grupos, composição/envio, Histórico, Agendamentos, Logs, Marketing, Segurança e Assinatura/cobrança. O registro detalhado está em `ADMIN_AUDITORIA_PARIDADE.md`.

Resultado: o Android possui somente uma fatia real de leitura de mensagens enviadas para `admin`, usando `notifications.list` e `notifications.deliveryMap`; owner/reseller possuem gestão read-only genérica. Não há paridade nativa completa nas demais áreas. Cards de dashboard, `getSubscription` incidental do Inbox e consultas genéricas de gestão não foram contados como telas equivalentes.

A auditoria também identificou riscos que devem preceder novas telas: DTOs administrativos amplos potencialmente expondo `passwordHash`/segredos, divergências de escopo PWA/backend, procedures órfãs em `server/routers/users.ts`, validação de segmentos de Marketing, diferenças de escopo em schedules owner e inconsistências de UI para reseller. A ordem aprovada é corrigir contratos/DTOs e testes de isolamento, depois Usuários/Grupos, composição/envio e as demais áreas. O Android continuará sem WebView, sem FCM e usando a sessão protegida existente.

## Atualização — minimização dos DTOs administrativos e CI geral

O commit `173b58e59448d30fcf95058c02acc0bcd9c8f843` corrigiu os contratos de `tenant.listMyUsers`, `superadmin.listAdmins` e `superadmin.listAllUsers` para projeções explícitas. Os campos funcionais necessários foram preservados — IDs, tenant/creator IDs, login, nome, email, role, dados de anúncio e datas — e `passwordHash` deixou de fazer parte das três respostas. Nenhuma permissão, autenticação, sessão, estratégia de entrega ou contrato da PWA foi ampliado.

O CI geral `48912993952` foi aprovado integralmente: typecheck, testes unitários/integrados, build de produção e regressões PostgreSQL de bootstrap/idempotência, rate limit, refresh nativo, autenticação HTTP, isolamento do Inbox, reset/revogação de sessão, controle de acesso de mídia e recuperação após indisponibilidade. O aviso de depreciação de Node 20 pertence à infraestrutura do workflow e não é falha do produto.

Esta correção de segurança está implementada, integrada, testada e homologada no backend. A próxima frente funcional continua sendo Usuários e Grupos nativos para admin de tenant; playback privado real de áudio/vídeo com arquivos reais e `206 Partial Content` permanece uma pendência USER separada. As áreas administrativas ainda não implementadas não são consideradas concluídas.

## Atualização — Usuários e Grupos nativos para ADMIN

Checkpoint remoto preservado antes desta frente: `backup/main-pre-admin-users-groups-20261211`, apontando para o SHA `399ed081fe5343487544acf61adadedb6c95c05b`.

O pacote nativo foi implementado e integrado nos commits `575bdfc` e `3fa80b3`. O Android agora possui navegação ADMIN entre Dashboard, Mensagens e Usuários/Grupos; lista, busca, criação, edição e remoção de usuários; criação, edição e remoção de grupos; vínculo de membros por grupo; e edição dos grupos de cada usuário. Todas as operações usam procedures existentes (`tenant.listMyUsers`, `tenant.createUser/updateUser/deleteUser`, `tenant.getUserGroups/setUserGroups`, `groups.list/overview/create/update/delete/getMembers/setMembers`), com sessão tRPC/Keystore e autorização/isolamento mantidos no backend.

Não foi usado WebView, FCM, endpoint fictício ou permissão ampliada. Senhas de criação são enviadas somente na chamada autenticada e não são copiadas, exibidas novamente nem persistidas pelo Android. Uma revisão corrigiu o primeiro wiring do botão de grupos do usuário, que passou a usar os contratos `tenant.*` corretos, separado de `groups.*` para membros do grupo.

O Android CI `48915159109` foi aprovado integralmente: debug/unit tests, lint, assembleDebug, APK instrumentado e instrumentação Compose em API 26 e API 36. O pacote está **implementado, integrado e validado pelo CI**; ainda não deve ser declarado paridade ADMIN concluída até a homologação funcional ponta a ponta com tenant/admin autenticados, dados isolados e mutations reais. Playback privado USER continua pendente separadamente.


## Atualização — homologação automatizada de Usuários e Grupos

Antes da alteração foram preservados os checkpoints remotos `backup/main-pre-users-groups-functional-homologation-20261212015506` e `backup/main-pre-users-groups-ci-integration-20261212015701`. Foi adicionada a suíte `server/routers/usersGroups.postgres.test.ts`, integrada ao job PostgreSQL oficial em `.github/workflows/ci.yml`.

A suíte usa PostgreSQL isolado, dois tenants, dois admins, dispositivos confiáveis e mutations reais. Ela percorre criação/listagem/edição/remoção de usuários, criação/edição/remoção de grupos, vínculos pelos dois procedimentos (`tenant.setUserGroups` e `groups.setMembers`), leitura de membros, métricas e tentativas cruzadas entre tenants/admins, esperando `NOT_FOUND`/`BAD_REQUEST` sem vazamento.

Durante essa frente também foi corrigido o retorno de `tenant.createUser` e `tenant.updateUser`: `passwordHash` é removido antes da resposta, mantendo os campos funcionais. `npm run check` passou localmente; a suíte foi coletada pelo Vitest, mas ficou skip no sandbox porque não há `DATABASE_URL`/PostgreSQL isolado. Portanto, Usuários/Grupos continuam **implementados, integrados e aguardando homologação funcional CI**, não concluídos para paridade total até o CI PostgreSQL executar essa suíte com sucesso.


## Atualização — homologação PostgreSQL de Usuários e Grupos concluída

O CI geral `48916173479` foi aprovado no commit `3c1d908`. O job PostgreSQL executou com sucesso a suíte `server/routers/usersGroups.postgres.test.ts`, cobrindo dois tenants, dois admins, CRUD real, memberships pelos dois caminhos, métricas, remoções, negativas cross-tenant/cross-admin e ausência de `passwordHash` nos retornos. Typecheck, testes unitários/integrados e build também passaram.

Com isso, os contratos e procedures de Usuários/Grupos estão **implementados, integrados, testados e homologados no backend PostgreSQL isolado**. A homologação de uma sessão Android nativa contra um ambiente de aplicação real continua separada e não é inferida pelo CI de caller; não há credenciais/staging autorizados disponíveis no sandbox. O pacote Android segue sem declaração de paridade total até essa confirmação operacional, quando disponível.

O próximo conjunto funcional é o compositor/envio ADMIN, mantendo procedures existentes, anexos pelo lifecycle, créditos/deliveries e isolamento.

## Atualização — compositor ADMIN: templates e segmentos

Checkpoint remoto preservado antes da alteração: `backup/main-pre-composer-templates-segments-20261212`, no estado do commit `fbd3b67`.

Foi integrada a segunda fatia nativa do compositor ADMIN. `NativeAdminViewModel` consulta `marketing.list` e `marketing.segmentsCatalog` usando a sessão protegida existente; `NativeAdminContent` oferece busca/aplicação editável de templates e seleção do segmento de reações; `notifications.send` recebe o `feedbackSegment` real sem mudança de contrato backend. Foi adicionada cobertura instrumentada para a renderização e aplicação desses dados.

O Android CI anterior do compositor, `48916522991`, foi reexecutado de forma controlada após a falha transitória do teste preexistente `NativeInboxContentTest.largeInboxComposesRowsLazilyAndCanReachOlderItems`, que apresentou acesso multithread ao `SnapshotStateObserver`; o retry passou integralmente em API 26/API 36, debug, unit, lint, assemble e instrumentação. Esse resultado homologa o commit anterior `fbd3b67`, não esta nova alteração ainda.

O pacote atual continua não concluído: ainda faltam anexos pelo picker/lifecycle `upload.createPutUrl`/PUT/`confirmPutUpload` ou fallback existente, progresso/retry/retorno de sucesso mais ricos e homologação operacional Android contra staging autorizado. FCM permanece desativado, nenhum endpoint fictício foi criado e nenhuma keystore/distribuição foi gerada.

## Atualização — anexos nativos do compositor

Checkpoint remoto preservado antes da frente: `backup/main-pre-native-composer-attachments-20261212`. O compositor passou a usar o picker Android `OpenMultipleDocuments`, com até 20 itens, fila sequencial, estado de progresso, erro e remoção. O lifecycle preferencial é `upload.createPutUrl` → PUT na URL presignada com os headers exigidos → `upload.confirmPutUpload`; o fallback é a procedure existente `upload.upload` em base64 somente para erro `PRECONDITION_FAILED` e arquivos até 4 MB. Nenhum token é persistido fora da memória e os bytes são zerados após cada tentativa.

`notifications.send` recebe as `attachmentFileKeys` reais e o primeiro arquivo em `imageUrl`, preservando validação server-side de tenant, tamanho, autoria, créditos e deliveries. Foi adicionado teste instrumentado para anexo visível e bloqueio durante upload. A implementação ainda aguarda o Android CI desta alteração e homologação contra armazenamento/staging autorizados; não deve ser declarada concluída antes dessas evidências.

O estado de envio também foi endurecido: a UI mantém título, mensagem e anexos enquanto a mutation está pendente ou falha e só limpa o formulário após o backend confirmar que a mensagem foi aceita e encaminhada para a fila. A confirmação é visível no painel; não há alegação de entrega remota instantânea.


## Atualização — CI final do compositor e detalhe de feedback no Histórico

O commit `e7fd0b2` preservou o formulário até a aceitação explícita de `notifications.send`. Os workflows finais desse estado passaram integralmente: Android `48920134151` (debug/unit/lint/assemble, APK de instrumentação e Compose API 26/API 36) e CI geral `48920134155` (typecheck, testes, build, PostgreSQL, isolamento e recuperação). Os avisos de depreciação do GitHub Actions não são falhas do produto.

Antes da próxima alteração relevante foi criado o checkpoint remoto `backup/main-pre-admin-history-20261212`. A leitura do `notifications.deliveryMap` nativo foi ampliada para exibir o `feedback` de cada destinatário, agrupar suas contagens no resumo e mostrar os grupos resolvidos pelo backend. A alteração reutiliza o contrato e o escopo existentes, sem ampliar permissões ou introduzir procedure fictícia. O purge permanece pendente porque o contrato exige `z.date` e o cliente nativo ainda não possui transporte de datas coberto por teste.


Os CIs do commit `e454d89` também passaram integralmente: geral `48920899148` e Android `48920899156`, com typecheck/testes/build/PostgreSQL e debug/unit/lint/assemble/instrumentação API 26/API 36. Portanto, a exposição de feedback/grupos no detalhe do Histórico está compilada e homologada por CI; a homologação operacional com serviço/credenciais autorizados continua pendente.

## Atualização — homologação PostgreSQL do compositor ADMIN

Foi criada a suíte `server/routers/notificationsSend.postgres.test.ts` e integrada ao job PostgreSQL do workflow. Ela usa admins autenticados por `trusted_devices`, dois tenants, grupos e destinatários reais do banco isolado; valida `notifications.send` com `feedbackSegment`, anexo autorizado, `imageUrl`/`attachmentFileKeys`, consumo de dois créditos, vínculo do arquivo, dois deliveries, processamento durável para `delivered`, job `dispatch_notification` e rejeição `FORBIDDEN` ao tentar usar grupo de outro tenant.

A primeira execução revelou e corrigiu somente problemas da fixture: ausência de cookie de dispositivo confiável, falta de `imageUrl` no payload de teste e expectativa incorreta de `BAD_REQUEST` em uma negativa que o contrato rejeita com `FORBIDDEN`. O CI geral `48972501030` passou integralmente, incluindo a nova suíte, typecheck, testes, build e todas as regressões PostgreSQL. O Android CI manual `48971620185` também passou em debug/unit/lint/assemble e instrumentação API 26/API 36 no mesmo estado de produção.

Esta evidência confirma o caminho backend e a distinção operacional: `notifications.send` aceita e enfileira; o worker pode processar a Inbox para `delivered`; isso não é uma alegação de push remoto instantâneo. A homologação Android nativa contra staging/serviço implantado com credenciais autorizadas e armazenamento real continua pendente. FCM permanece desativado e nenhuma distribuição foi realizada.


## Atualização — paginação nativa do Histórico ADMIN

A frente foi implementada nos commits `5183819` e `72e2507`, após o checkpoint remoto `backup/main-pre-admin-history-pagination-20261212`. `NativeMessagesViewModel` passou a consultar `notifications.list` com `limit`/`offset`, preservar a página atual, oferecer `previousPage`/`nextPage` e expor carregamento de página para bloquear chamadas concorrentes. `MainActivity` conecta essas ações ao Histórico e renderiza `Anterior`, `Próxima`, página atual/total e estado de carregamento, desabilitando corretamente os limites. O detalhe de deliveries, feedback, grupos e a estratégia de entrega sem FCM foram preservados.

Foi adicionado teste instrumentado em `AuthContentTest` cobrindo a navegação ADMIN, indicador `Página 1 de 2`, botão anterior desabilitado no primeiro offset e acionamento real do próximo callback. A primeira execução revelou apenas uma fragilidade do teste por elemento fora do viewport; a correção limitou-se a usar `performScrollTo`, sem mudar produção.

O Android CI `48973346740` passou integralmente: debug/unit tests, lint, `assembleDebug`, APK de instrumentação e instrumentação Compose em API 26 e API 36. O CI geral `48973346811` também passou. Assim, a paginação nativa está **implementada, integrada, testada e homologada por CI**. A homologação operacional contra um serviço/staging autorizado e o uso de dados reais de volume >100 continuam dependentes de ambiente autorizado; não são inferidos apenas pelo CI. Permanecem no Histórico: busca/threads, anexos navegáveis, `purgeSent`, consultas dedicadas de resumo/responders e definição de escopo owner.


## Atualização — purgeSent nativo do Histórico ADMIN

Após o checkpoint `backup/main-pre-admin-history-purge-20261212`, o Android passou a oferecer a operação real `notifications.purgeSent` no Histórico ADMIN, sem endpoint novo e sem ampliar permissões. O diálogo reproduz os modos do PWA — todas, período e mensagens anteriores a N dias —, exige digitação explícita de `APAGAR`, valida datas `AAAA-MM-DD` e limites de 1–3650 dias, bloqueia concorrência e exibe a contagem de mensagens/lotes retornada pelo servidor. A lista é recarregada depois da operação; a mensagem de aceite não é apresentada como entrega remota.

Para o contrato existente `z.date()`, o cliente tRPC nativo passou a suportar envelope SuperJSON com `meta.values` para datas, coberto por teste unitário. Datas de intervalo são normalizadas em UTC, com início do dia e fim inclusivo do dia final. A primeira homologação PostgreSQL revelou uma falha real no backend: o predicado SQL interpolava `Date` diretamente no driver. O commit `8fd4f6d` corrigiu somente a serialização interna para ISO UTC com cast `timestamptz`, preservando o contrato Web e `z.date()`.

A suíte `server/routers/notificationsSend.postgres.test.ts` agora valida com PostgreSQL real que o purge por período remove a mensagem e delivery do admin autenticado, preserva mensagem recente, outro criador e outro tenant. O workflow passou a executar essa suíte no job PostgreSQL. O CI geral `48974990208` passou typecheck, testes, build, todas as regressões e a homologação PostgreSQL de compositor/purge; o Android `48974333013` já havia passado debug/unit/lint/assemble e instrumentação API 26/API 36 para o código nativo. O purge está **implementado, integrado, testado e homologado por CI/backend isolado**.

A homologação operacional contra serviço/staging autorizado, especialmente com volume real e dados autorizados, continua pendente e não é inferida do CI. No Histórico ainda faltam busca/threads, anexos navegáveis, escopo owner e consultas dedicadas `feedbackSummary`/`feedbackResponders`.


## Atualização — preview autenticado de anexos no Histórico ADMIN

Antes desta frente foi preservado o checkpoint remoto `backup/main-pre-admin-history-attachment-preview-20261212`, apontando para o estado do commit `7daff4c`. O commit `828deb3` concluiu a ação nativa de abrir anexos listados no detalhe do Histórico: imagens são baixadas pelo `NativeMediaClient.downloadImage`; áudio e vídeo usam `authenticatedPlayback` com `VideoView` nativo e headers em memória. O player foi extraído para componente compartilhado com o Inbox. Não foi usado WebView, FCM, token em URL, endpoint fictício ou permissão ampliada.

O teste instrumentado valida o callback real de abertura; os estados nativos cobrem carregamento, erro, preview e fechamento. Android CI `48977410182` passou integralmente com API 26/API 36; CI geral `48977410185` passou typecheck, testes, build e PostgreSQL. A frente está implementada, integrada, testada e homologada por CI. Ainda não se afirma homologação operacional Android contra staging: falta exercitar arquivos privados reais de áudio/vídeo e `206 Partial Content` em ambiente autorizado. Formatos genéricos seguem explicitamente indisponíveis.


## Atualização — feedbackSummary dedicado no Histórico ADMIN

O commit `f2062b6`, após o checkpoint `backup/main-pre-admin-history-feedback-dedicated-20261212`, integrou `notifications.feedbackSummary` ao carregamento paginado do Histórico. Cada página consulta os IDs reais retornados por `notifications.list`, e os cartões exibem somente os totais autorizados no envelope `byId`.

Android CI `48978028144` passou debug/unit/lint/assemble e instrumentação Compose API 26/API 36; CI geral `48978028189` passou typecheck, testes, build e PostgreSQL. A fatia está implementada, integrada, testada e homologada por CI. Ainda falta integrar `feedbackResponders` ao detalhe e continuam pendentes busca/threads e homologação operacional contra staging.


## Atualização — feedbackResponders no detalhe do Histórico ADMIN

O commit `e3d8206`, protegido pelo checkpoint `backup/main-pre-admin-history-feedback-responders-20261212`, integrou a consulta real `notifications.feedbackResponders` ao detalhe nativo. O Android envia somente o ID selecionado, interpreta `byId`, limita a resposta a 100 itens e exibe nome, email e feedback; `deliveryMap` continua sendo a fonte de entregas e status.

Android CI `48978514568` passou debug/unit/lint/assemble e instrumentação API 26/API 36; CI geral `48978514637` passou typecheck, testes, build e PostgreSQL. Esta fatia está implementada, integrada, testada e homologada por CI. O Histórico ainda não tem busca/threads e não há homologação Android operacional contra staging autorizado.


## Atualização — Agendamentos nativos ADMIN em implementação

Foi implementada no working tree a próxima frente funcional do perfil `admin`: navegação nativa e `NativeSchedulesViewModel`/`NativeSchedulesContent` para agendamentos. O Android usa somente `schedules.list/create/update/toggle/timeline/delete`, com consultas reais de usuários, grupos e catálogo de segmentos quando necessários. A UI oferece loading, erro, vazio, busca, resumo, criar/editar título, conteúdo, prioridade, destinatários, recorrência/data, pausar/retomar, excluir e abrir timeline. Datas de criação/edição são transportadas com `TrpcSuperJsonInput` e `meta.values.scheduledFor = ["Date"]`.

Foram adicionados testes unitários de parsing/contrato e teste instrumentado de navegação/estado vazio. O status honesto desta etapa é **implementação aguardando CI**: a compilação Android local continua indisponível neste sandbox por ausência de Gradle/SDK/ADB/emulador. Não há homologação operacional declarada; ainda é necessária validação CI e, depois, sessão Android contra staging/API autorizada para mutations, recorrência, executor/claims, timezone, deliveries e isolamento. Nenhum push ou release foi feito.

## Atualização — teste de navegação de Agendamentos e DTOs de Logs/Segurança

Antes da integração dos DTOs de segurança foi preservado o checkpoint remoto `backup/main-pre-security-dtos-20261212`, apontando para `dd31ff478855e42f9f2559f9b4dd5c846bc43fa1`. O commit `dd31ff4` corrigiu somente a fixture instrumentada de Agendamentos para rolar até o item antes do clique (`performScrollTo().performClick()`); nenhuma lógica de produção foi alterada.

O commit `f34e3c0` integrou duas correções server-side. `tenant.listLogs` passou a usar projeção explícita, mantendo apenas campos funcionais, aplicando sanitização recursiva de JSON e redigindo formas textuais comuns de credenciais. `security.devices` deixou de devolver IP, criação e outros metadados não necessários; `security.events` passou a devolver somente ID, tipo e data. A autorização existente, o isolamento por tenant/administrador e os contratos funcionais foram preservados.

Foi adicionada `server/routers/tenant.listLogs.security.test.ts`, com teste unitário de redaction e suíte PostgreSQL condicionada a banco isolado para paginação, isolamento entre tenants/admins e ausência de segredos. `npm run check` e o teste unitário passaram localmente; a suíte PostgreSQL foi ignorada no sandbox por ausência de `NOTIFIQUEME_TEST_PG_URL`. O CI Android de `dd31ff4` está em execução e o CI geral de `f34e3c0` está enfileirado; portanto Agendamentos e os DTOs de segurança aguardam a evidência oficial correspondente antes de serem classificados como homologados.

## Atualização — Agendamentos ADMIN homologados por CI

O Android CI `48991192730` passou integralmente no commit `0940312`: compilação debug, testes unitários, lint, assemble, APK de instrumentação e testes Compose em API 26 e API 36. O CI geral `48991192784` também passou.

A falha inicial era composta por dois problemas de teste/UI: a barra com quatro ações excedia a largura de emuladores estreitos e o teste tentou chamar `setContent` duas vezes na mesma regra Compose. A navegação ADMIN agora permite rolagem horizontal; o teste aciona o botão real, verifica a transição observável e renderiza o `NativeSchedulesContent` carregado na mesma composição. Não houve mascaramento de falha de backend ou uso de dados simulados como prova.

Agendamentos nativos ADMIN estão **implementados, integrados, testados e homologados por CI**. A homologação operacional contra serviço/staging autorizado — mutations reais, executor, recorrência, timezone, claims, deliveries e isolamento em dados reais — continua uma dependência externa e não é inferida apenas do CI. O próximo conjunto funcional permanece Logs/Security nativos e as frentes Owner/Reseller ainda parciais.


## Atualização — Logs e Segurança nativos ADMIN

O checkpoint `48b1193` foi preservado antes desta frente. O commit `2fc6120` integrou à navegação ADMIN as telas nativas Compose de Logs e Segurança, com ViewModels independentes e sessão tRPC protegida. Logs usa `tenant.listLogs` com paginação real de 50 itens, busca/filtros locais, detalhes expansíveis, estados de erro/vazio e redaction já aplicado no backend. Segurança usa `security.devices/events/revokeDevice/revokeAllDevices/regenerateKey`, confirmação para ações destrutivas e chave regenerada mantida somente em memória, sem Logcat, arquivo ou clipboard persistente; logout/troca de role limpa o estado.

Foram adicionados testes instrumentados para filtros, detalhe e paginação de Logs, além de dispositivos/eventos, chave efêmera e confirmação de revogação em Segurança. A primeira execução falhou somente porque a asserção contava simultaneamente o texto do campo de busca e o card filtrado; o commit `05f64d7` corrigiu a fixture do teste, sem alteração de produção.

O Android CI `48995277207` passou integralmente: debug/unit/lint/assemble, APK de instrumentação e Compose API 26/API 36. O CI geral `48995277215` também passou. Logs e Segurança estão **implementados, integrados, testados e homologados por CI**; homologação operacional contra staging/serviço autorizado e dados reais permanece separada. Marketing, busca/threads do Histórico, cobrança e auditoria Owner/Reseller continuam pendentes. A validação Android local segue bloqueada pela ausência de Gradle/SDK/ADB no sandbox.


## Etapa 6 — homologação de mídia privada: resultado da investigação

A investigação obrigatória da PWA foi concluída e está detalhada em `ETAPA6_HOMOLOGACAO_MIDIA.md`. Foram inspecionados `MediaViewer.tsx`, `UserNotifications.tsx`, `Notifications.tsx`, `useFileUpload.ts`, `server/_core/app.ts`, `server/_core/trpc.ts`, `server/routers/files.ts` e `mediaAccess.postgres.test.ts`, antes de qualquer alteração Android.

A PWA usa `fileKey` `uploads/...` e `/api/media?fileKey=...` para vídeo privado. O proxy reaplica autenticação, dispositivo confiável, tenant/role/delivery, confirmação de upload e repassa `Range`, `Content-Range`, `Content-Length`, `Content-Type` e `Accept-Ranges`. O teste PostgreSQL existente confirma `206`, `bytes 0-7/12` e oito bytes no endpoint protegido.

A PWA atual não possui player de áudio: o `MediaViewer` só diferencia vídeo; arquivos não-vídeo são resolvidos por `upload.getFileUrl` e renderizados como imagem. O Android possui um caminho nativo adicional para áudio, mas isso não pode ser chamado de paridade PWA sem decisão funcional explícita. Também não há staging, credenciais, dispositivo ou arquivos privados reais autorizados nesta sessão para capturar `206` e reprodução efetiva no Android.

Resultado da etapa: **APROVADO COM PENDÊNCIAS / não homologado integralmente**. A pendência é operacional para vídeo e de definição de produto para áudio; nenhuma alteração de produção foi feita nesta etapa.


## Etapa 6.1 — auditoria Web exaustiva da mídia

A PWA inteira foi pesquisada recursivamente por `<audio>`, `<video>`, `MediaSource`, `AudioContext`, `HTMLMediaElement`, MIME types, extensões, `fileKey`, `getFileUrl`, `/api/media` e `uploads/`, incluindo todas as páginas, componentes, hooks e libs efetivamente presentes. A conclusão anterior foi confirmada: o único playback de arquivo é vídeo em `MediaViewer.tsx`, acessível pela Inbox do usuário e pelas telas de notificações/anexos. O upload aceita `audio/mpeg`, `audio/wav` e `audio/ogg`, mas não há `<audio>` nem ação de reprodução posterior.

`client/src/lib/notifySound.ts` usa `AudioContext` somente para dois tons sintéticos de alerta de nova mensagem; não é mídia de anexo, não usa `fileKey` e não acessa `/api/media`. `FileUploader.tsx` exibe áudio como arquivo genérico, enquanto `useFileUpload.ts` somente armazena e retorna a chave.

O relatório foi ampliado em `ETAPA6_HOMOLOGACAO_MIDIA.md`. Estado do repositório verificado: `bb36876f0b45e95e75f3dc44836a7c25e5ca4653`, working tree limpo, CI geral `48997590924` aprovado e sem alterações de produção posteriores à investigação anterior. Nenhum código foi modificado nesta etapa. A conclusão permanece **APROVADO COM PENDÊNCIAS** para vídeo operacional; áudio Android é funcionalidade exclusiva da plataforma e não paridade PWA na implementação Web atual.


## Auditoria integral de paridade — baseline d398963

Antes desta frente, o SHA `d39896306e09e9d14881b4b6389e61e0559ffe88` estava sincronizado com `origin/main` e foi preservado no checkpoint remoto `backup/main-pre-finalization-20261212`. A auditoria atualizada cobriu USER, ADMIN, OWNER, RESELLER, segurança/contratos e release/testes, comparando a PWA, procedures registradas e Android nativo. O resultado consolidado permanece **parcial**: a PWA/backend têm cobertura ampla; Android ainda não possui paridade integral de conta USER, Marketing/Billing ADMIN, CRUD/branding OWNER e mutations/branding/contratos RESELLER.

A auditoria confirmou uma falha objetiva no fluxo Web de criação de tenant por RESELLER: o formulário capturava `newTenantLogo`, mas o callback de `reseller.createTenant` não chamava `tenant.uploadLogo`. Essa correção foi implementada em `client/src/pages/SuperAdmin.tsx`: após o retorno real de `reseller.createTenant`, o cliente chama `uploadLogoForTenant(data.id, newTenantLogo)`, reporta falha parcial sem mascará-la, invalida as listas/estatísticas e limpa o arquivo pendente. Nenhum endpoint, procedure, permissão ou regra server-side foi criado ou ampliado.

Validação local desta correção: `npm ci --ignore-scripts` concluído; `npm run check` aprovado; `npm test -- --reporter=dot` aprovado com 18 suítes e 146 testes, com 13 suítes/63 testes PostgreSQL ignorados por ausência de banco isolado; `npm run build` client/server aprovado. O build produziu apenas avisos não bloqueantes de chunk grande e importação dinâmica. A execução Android local continua bloqueada por ausência de Gradle/SDK/emulador; CI Android e homologação operacional ainda são necessários.

O working tree de produção deve conter somente a correção Web e esta documentação após a limpeza dos artefatos de validação. A correção do logo passa a ser classificada como **implementada e validada por typecheck/testes/build Web**, não como homologada operacionalmente em storage real.


### CI da correção RESELLER

O workflow geral `49000313113`, executado no commit `845cbe5`, foi aprovado integralmente. O job Web passou typecheck, testes unitários/integrados e build de produção; o job PostgreSQL passou bootstrap/idempotência, autenticação nativa, isolamento do Inbox, composição/purge, Usuários/Grupos, reset/revogação, mídia protegida, fila/agendamentos, recuperação e índices críticos. O Android CI não foi disparado porque este commit não alterou `android/**`. A anotação do workflow limita-se à obsolescência de ações que usam Node 20 e não é falha do produto. Esse resultado valida o código Web/backend no CI, mas não substitui storage real, tenant reseller real, dispositivo Android ou homologação operacional.


## Atualização — Marketing ADMIN nativo concluído no CI

O checkpoint anterior `backup/main-pre-marketing-android-20261212` preservou o SHA `ae84a31` antes da frente. A auditoria da PWA `MarketingCenter.tsx` e do router `server/routers/marketing.ts` foi seguida pela implementação nos commits `d6c1cac`, `3790dec` e `39512ee`.

O Android agora possui `NativeMarketingViewModel` e `NativeMarketingContent` próprios, integrados à navegação ADMIN. A tela lista modelos e segmentos reais, cria modelos `personal`/`company`, duplica modelos acessíveis via `marketing.duplicatePersonal`, remove com confirmação via `marketing.remove` e edita presets de feedback por segmento via `marketing.saveFeedbackPresets`. Consultas e mutations são autenticadas pelo cliente tRPC existente; os bytes/credenciais não são persistidos; autorização, tenant, plano, escopo, limites e validação de segmentos continuam no backend. Não foram criados endpoints, permissões, mocks, WebView ou FCM.

A primeira execução `49002858467` compilou completamente, mas encontrou fragilidade nos testes de rolagem Compose. A segunda `49003518180` confirmou que a fragilidade estava no teste novo e na largura da navegação, não no compile ou backend. A correção isolou a tela Marketing no teste e preservou a rolagem explícita da navegação. O Android CI final `49004009093` foi aprovado integralmente em debug/unit/lint/assemble, APK de instrumentação e emuladores Compose API 26/API 36. Marketing ADMIN está **implementado, integrado, testado e homologado por CI**.

O resultado não declara paridade administrativa integral nem homologação operacional: permanecem Billing/Checkout, busca/threads, escopos Owner/Reseller, staging/credenciais/storage/fila reais e playback privado real com `Range`/`206`. A PWA/iPhone foi preservada. Não foi criado APK/AAB de produção, não foi criada keystore substituta e não houve publicação na Play Store.


## Atualização — Billing/Checkout ADMIN nativo

Após a auditoria direta de `Subscription.tsx`, `server/routers/billing.ts`, `server/routers/tenant.ts`, `server/_core/mercadoPago.ts`, schema Drizzle e router principal, foi implementada a menor fatia nativa compatível para Billing ADMIN nos commits `3ecabf2` e `4ccd9db`.

`NativeBillingViewModel` usa os contratos reais de assinatura, catálogo, uso, status, histórico e checkout. A UI Compose exibe plano, status, vencimento, limites, uso diário, carteira de créditos, catálogo e histórico. As mutations financeiras permanecem restritas pelo servidor a `admin` com tenant. URLs retornadas pelo Mercado Pago são validadas como HTTPS e abertas externamente por `Intent.ACTION_VIEW`; nenhum pagamento é confirmado pelo aplicativo.

O primeiro CI `49008243459` passou debug/compile/lint, mas encontrou uma falha real na expectativa de locale da nova fixture de histórico em API 26/API 36. A correção `4ccd9db` usa formatação pt-BR determinística. O Android CI final `49008873741` passou: debug/unit/lint/assemble, APK instrumentado e instrumentação Compose API 26/API 36. Backend local: `npm run check` aprovado e Vitest `146 passed`, `63 skipped` por ausência de PostgreSQL no sandbox. Não há homologação operacional Mercado Pago/staging autorizada nesta sessão; APK/AAB de produção seguem dependentes da keystore oficial e das demais fases.


## Atualização — operações nativas OWNER/RESELLER para tenants e admins

Após a reconciliação em `ab846ff1359a1c6a9c9e51cc2f085aa97fdcfaf6`, com `origin/main` no mesmo SHA e checkpoint remoto `origin/backup/main-pre-reconciliation-20261212` preservado em `2e7f44835d4f4297596ff72aaca791b040696814`, foram implementadas duas fatias pequenas e rastreáveis.

No commit `29bdfaf`, `NativeManagementViewModel` passou a usar os contratos reais de criação, renovação e exclusão de tenant para OWNER/RESELLER; `MainActivity` recebeu formulários nativos com confirmação de exclusão. No commit `ab846ff`, foram adicionados criação de admin, reset de senha e remoção/rebaixamento, usando `superadmin.*` para OWNER e `reseller.*` para RESELLER. O cliente não inventa escopo: o backend continua decidindo role, tenant, revenda, limite de admins, validação de senha, revogação de dispositivos e sessões.

O Android CI `49009776012` aprovou o commit `29bdfaf` em debug/unit/lint/assemble e instrumentação API 26/API 36. No commit `ab846ff`, debug e API 26 passaram, mas dois testes preexistentes de Inbox falharam transitoriamente no API 36 com `SnapshotStateObserver` multithread. O retry dos jobs falhos no mesmo workflow (`49010432490`, job API 36 `150749769876`) passou, assim como API 26/debug; o CI geral `49010432531` passou. A falha transitória não apontou para a alteração de gestão e não motivou mudança de teste/produção.

Estado: tenants e admins OWNER/RESELLER estão **implementados, integrados e homologados por CI**. Continuam pendentes branding/logo, atualização completa de tenant (status/plano/nome), vencimento direto, métricas e homologação operacional com contas, staging e dados autorizados. O Android local continua sem Gradle/SDK/ADB/emulador; APK/AAB release segue bloqueado pela keystore oficial.


## Atualização — edição e vencimento de tenants Owner/Reseller

O commit `746c431` completou a fatia de edição básica e vencimento direto na gestão nativa. `NativeManagementViewModel` chama apenas `superadmin.updateTenant`/`superadmin.setExpiryDate` para OWNER e `reseller.updateTenant`/`reseller.setExpiryDate` para RESELLER; a UI valida formato básico de plano/status/data, sem substituir as validações server-side.

O Android CI `49011627883` passou em debug/unit/lint/assemble, APK instrumentado e Compose API 26/API 36. O CI geral disparado para o estado de documentação anterior também permaneceu aprovado. Ainda faltam branding/logo e suporte, métricas equivalentes, atualização completa de admins e homologação operacional contra staging/contas autorizadas.


## Atualização — branding textual e suporte Owner/Reseller

O commit `64e5b90` ampliou a edição nativa de tenant com `brandName`, `brandPrimaryColor`, `supportPhone`, `pixKey` e `mercadoPagoLink`, todos encaminhados por `superadmin.updateTenant` ou `reseller.updateTenant` conforme o perfil. O upload de logo não foi simulado nem substituído por URL inventada; permanece dependente do lifecycle de storage real e de homologação autorizada.

Android CI `49012281122` passou integralmente em debug/unit/lint/assemble e instrumentação API 26/API 36. Estado: branding textual implementado/integrado/homologado por CI; operação contra staging, logo/storage e métricas Owner/Reseller ainda pendentes.

## Atualização — busca local do Histórico ADMIN (2026-12-12)

Antes desta alteração foram confirmados `main`, HEAD local/remoto `0950fd515af2171d822d79b2acffa9d1c0f3b3b1`, checkpoint `backup/main-pre-reconciliation-20261212` em `2e7f44835d4f4297596ff72aaca791b040696814` e árvore com apenas artefatos não rastreados de `node_modules`.

A auditoria direta da PWA e do router confirmou que `notifications.list` não aceita busca nem threads e que não existe procedure ativa para esse agrupamento. O Android agora filtra localmente título, conteúdo e destinatário dos registros da página carregada no Histórico ADMIN, com estado vazio específico e teste instrumentado em `AuthContentTest`. A mudança não cria endpoint, não altera backend e não amplia permissões. Threads e busca global entre páginas continuam pendentes por falta de contrato/modelo seguro; não foram declaradas como concluídas.

## Atualização — métricas e edição de admins OWNER/RESELLER (2026-12-12)

O Android agora consulta `superadmin.getStats`/`reseller.getStats` e exibe tenants, usuários e notificações na gestão nativa, reproduzindo os três cartões da PWA. OWNER também consulta `superadmin.listAdmins` e pode editar nome, e-mail, tenant e role `admin`/`reseller` através de `superadmin.updateAdmin`; RESELLER usa `reseller.updateAdmin` somente para admins no escopo da própria revenda. Reset de senha, remoção/rebaixamento, criação, branding e vencimento anteriores foram preservados.

O router existente `superadmin.updateAdmin` foi corrigido para aceitar e persistir e-mail normalizado, compatível com o payload já enviado pela PWA. Não houve procedure nova, ampliação de permissões ou bypass de escopo. Foi adicionada cobertura instrumentada de métricas/editor e a suíte local Web passou `npm run check` e Vitest: 18 suítes/146 testes aprovados, 13 suítes/63 testes PostgreSQL ignorados por ausência de banco. A etapa aguarda os workflows Android e CI geral antes da classificação por CI.

## Atualização — métricas, edição de admins e upload real de logo (2026-12-12)

O commit `967a8ff` concluiu a fatia de métricas e edição de administradores OWNER/RESELLER. O commit `249bd69` conectou o editor nativo de tenants ao procedure existente `tenant.uploadLogo`, usando seletor de arquivo Android, validação local de PNG/JPEG/WebP e limite de 2 MB, base64 no payload tRPC e URL estável retornada pelo backend. O upload continua sujeito ao escopo server-side do router e ao lifecycle real de storage; não foi criada URL de storage, procedure fictícia ou permissão adicional.

Evidências: Android CI `49014522603` e CI geral `49014522526` passaram para `967a8ff`; Android CI `49015168284` e CI geral `49015168326` passaram para `249bd69`. Os workflows cobriram debug, lint, unit, assemble, instrumentação Compose API 26/API 36, typecheck, testes, build de produção e suítes PostgreSQL. O upload está integrado e validado por CI; homologação operacional com storage/contas reais continua pendente.

## Atualização — conclusão final: busca global, validações, vídeo real e release (2026-12-12)

Checkpoint remoto criado antes das alterações: `backup/main-pre-final-conclusion-20261212` = `240cda919079ffaef4930c38b33867941b93454a`. Commits desta etapa: `6980c6f` (busca global de outbox na PWA e no Android), `9ef7083` (validações de criação/vencimento de tenant de revenda), `c60bb65` (homologação de vídeo privado com Range/206), `5ab753f` (guardrails Mercado Pago), `c0dc082`/`c2204cb`/`be609fe` (Activity de homologação em `src/debug` e lançamento síncrono do player), `fd8f3fe`/`422604d` (validação de compilação do variant release e manifesto produzido), `ab83887` (repetição restrita à corrida do harness Compose em duas asserções do inbox).

Evidências: CI geral `49023081839` (typecheck, testes, build de produção, PostgreSQL 18 com as suítes `notificationsSearch` e `resellerScope`) e Android CI `49023081792` (debug/unit/lint/assemble, instrumentação Compose API 26 e API 36 com 55 testes cada, compilação release + manifesto de produção) aprovados. APK debug de validação: 12.462.888 bytes, SHA-256 `99ab9b6e52298c64b3d7ae24d67eff002903a4bed4701b0122c00140c1f88227`. Manifesto release mesclado: `package="work.notifique_me.twa"`, versionCode 5, versionName 5.0.0, minSdk 26, targetSdk 36, `usesCleartextTraffic="false"`, `allowBackup="false"`, sem a Activity de homologação.

Pendências mantidas e justificadas: threads do Histórico sem modelo/contrato (proposta de schema no relatório final), Mercado Pago sem credenciais de teste autorizadas, APK/AAB de produção dependentes da keystore oficial (`NOTIFIQUE_RELEASE_*`), homologação operacional com storage/contas reais.
