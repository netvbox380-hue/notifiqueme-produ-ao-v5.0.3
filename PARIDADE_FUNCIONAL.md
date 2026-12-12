# Matriz de paridade funcional — Notifique-me

Atualizada em 11/12/2026. A PWA do iPhone é a referência funcional; a coluna Android somente é considerada concluída após implementação real, integração, testes e homologação em CI/API 26/API 36.

## Perfil USER — Inbox

| Tela/comportamento PWA | Contrato/procedure | Estado Android atual | Arquivos e implementação | Testes/homologação | Lacuna ou decisão |
|---|---|---|---|---|---|
| Branding dinâmico: nome, logo e suporte | `tenant.getSubscription` | Integrado | `NativeInboxViewModel.refresh`; `NativeInboxContent` | Testes de Inbox existentes; CI Android aprovado no baseline | Logo aceita apenas origem HTTPS do próprio tenant; fallback textual é parcial em relação ao avatar da PWA |
| Menu de ações | `notifications.markAllAsRead`, `notifications.clearAll` | Integrado | Dropdown nativo, confirmação de exclusão e logout | Instrumentação de Inbox e CI baseline | Sem ações decorativas |
| Indique e Ganhe + compartilhamento nativo | `referrals.createInvite` | Integrado | Intent `ACTION_SEND`, URLs validadas como HTTPS | Testes baseline e CI aprovado | Sem FCM ou permissão adicional |
| Abas Não lidas/Todas e contadores | `notifications.inboxList`, `notifications.inboxCount` | Integrado | Snapshot estável de não lidas, paginação e contadores | `NativeInboxContentTest`, `NativeInboxPageTest`, CI baseline | Comportamento de snapshot alinhado à PWA |
| Carregamento, vazio e erro com retry | Inbox tRPC autenticada | Integrado | Estados `Loading`, `Failed`, `Loaded.error` e retry | Instrumentação existente | Mensagens são nativas, sem tela simulada |
| Auto-leitura por visibilidade | `notifications.markAsRead` | Integrado | 60% visível por 700 ms, fila/deduplicação | Testes instrumentados de limiar, retry e snapshot; CI baseline | Alinhado ao comportamento PWA |
| Suporte WhatsApp | `branding.supportPhone` | Integrado | URI `https://wa.me/...` com mensagem fixa | Coberto por fluxo de UI; CI baseline | Validação de dígitos e fallback de erro |
| Informações da conta e logout | Sessão Keystore; logout existente | Integrado | Header/footer nativo, estado de instalação, `model.logout` | Auth/sessão CI baseline | Área da conta ainda não expõe todas as informações auxiliares da PWA, quando aplicável |
| Texto, quebras de linha e metadados | Dados de `notifications.inboxList` | Integrado e homologado | Conteúdo, quebras preservadas, linkificação `http/https/www` com sanitização e abertura externa segura, status e data local | Android CI `48911011067` aprovado em API 26/API 36, incluindo instrumentação de Inbox | Remetente explícito da PWA não está disponível no modelo nativo atual; não inventar valor |
| Imagens privadas | `/api/media?fileKey=...` autenticado | Integrado | Download limitado e validado, preview em bytes, sem token na URL | `NativeMediaClientTest`, regressões de mídia e CI baseline | Imagens externas HTTPS continuam via Coil sem headers nativos, como política explícita |
| Lista de anexos | `files.listByNotificationId` | Integrado | Consulta autenticada, autorização preservada e diálogo nativo | Testes de anexos e CI baseline | Formatos genéricos ainda só informam indisponibilidade |
| Vídeo privado e externo | `/api/media` com `Range`; URL externa HTTPS | Implementado nesta etapa | `NativeMediaClient.authenticatedPlayback`; `VideoView`/`MediaPlayer` com headers em memória e proxy `/api/media`; botões nos cartões/anexos | Teste unitário de fonte/URL e instrumentação de ação adicionados; aguardando Android CI desta etapa | `VideoView` é player nativo; reprodução inicia por ação no diálogo, sem WebView |
| Áudio privado e externo | Uploads `audio/mpeg`, `audio/wav`, `audio/ogg`; `/api/media` | Implementado nesta etapa | Detecção de extensões, mesma fonte autenticada e player nativo com controles Ouvir/Pausar | Teste unitário de detecção/headers adicionado; aguardando Android CI desta etapa | Não habilita captura, FCM ou novo endpoint |
| Range/streaming | Proxy protegido repassa `Range`, `Content-Range`, `Accept-Ranges` | Integrado no caminho de reprodução | Backend existente em `server/_core/app.ts`; Android delega requisições de faixa ao `MediaPlayer` | Backend Range já coberto por `mediaAccess.postgres.test.ts`; CI geral baseline aprovado | Necessário homologar playback real em API 26 e API 36 |
| Datas e metadados | `createdAt`, remetente, prioridade, feedback | Parcialmente integrado | Data `dd/MM/yyyy às HH:mm`, título/conteúdo/status e feedback nativos | Testes de Inbox baseline | Remetente explícito da PWA não está disponível no modelo nativo atual; não inventar valor |
| Feedback da mensagem | `notifications.setFeedback` | Integrado | Opções do contrato, fallback legado, mutação autenticada | CI geral/baseline | Sem mudança de contrato |
| Paginação e sincronização | `inboxList` limit/offset + scheduler autenticado | Integrado | `NativeInboxViewModel`, scheduler local e deduplicação | CI Android API 26/API 36 baseline | Estratégia sem FCM preservada |

## Evidências de implementação desta etapa

- Checkpoint remoto antes da alteração: `backup/main-pre-user-native-media-20261211`, SHA `837bec7a554c9c7693d431af63e0b5d66b3392fb`.
- Cliente Android de mídia: `NativeMediaClient.authenticatedPlayback`, com `Authorization` e `x-native-device` somente em memória e sem credenciais na URL.
- Player Android: `VideoView`/`MediaPlayer` nativo; o endpoint existente continua responsável por autorização de tenant/entrega e por `Range`.
- Cobertura adicionada: detecção de áudio, headers da fonte autenticada e ação instrumentada de reprodução de vídeo.

## Bloqueios e pendências USER antes de homologação final

1. Executar o Android CI após esta alteração em API 26 e API 36 e corrigir qualquer incompatibilidade de `VideoView`/formato.
2. Homologar playback com arquivos privados reais de vídeo e áudio, incluindo resposta `206 Partial Content`.
3. Completar a matriz ADMIN, OWNER e Reseller após o fechamento do conjunto USER; a auditoria ADMIN é a próxima frente.
4. AAB/APK de produção permanece bloqueado até existir a keystore oficial; nenhuma keystore nova deve ser criada.

## Homologação da linkificação USER

- Commit de correção da fixture: `199365ae38067198e3642d3f3f255c45b47e8742`.
- Checkpoint anterior preservado: `backup/main-pre-linkify-test-fixture-20261211`.
- Android CI: `48911011067`, aprovado em debug/unit/lint/assemble e instrumentação Compose API 26/API 36.
- A linkificação de `http://`, `https://` e `www.` está homologada; a correção do teste apenas revelou o item lido na aba `Todas` antes da asserção.
- Pendência USER remanescente: homologação de playback privado real de áudio/vídeo com `Range` e `206 Partial Content`, além das lacunas parciais já descritas na matriz.

## Auditoria ADMIN, Owner e Reseller

A auditoria comparativa das áreas administrativas está registrada em `ADMIN_AUDITORIA_PARIDADE.md`, com tela PWA, procedures reais, estado Android, lacunas, riscos de segurança, plano de implementação e testes. Ela cobre Usuários, Grupos, composição/envio, Histórico, Agendamentos, Logs, Marketing, Segurança e Assinatura/cobrança.

O resultado atual é: leitura parcial de mensagens enviadas para `admin` está integrada, mas composição/envio e as demais áreas administrativas continuam ausentes ou parciais no Android. Owner e Reseller têm apenas a gestão read-only já homologada anteriormente; isso não equivale à paridade funcional das telas PWA.

Antes de novas telas, a matriz exige corrigir ou confirmar DTOs administrativos sem `passwordHash`/segredos, escopos por role/tenant/creator, divergências PWA/backend e testes de isolamento. Usuários e Grupos do admin de tenant foram implementados e integrados, mas aguardam homologação funcional com mutations reais; o compositor de notificações só deve começar após essa confirmação.

## Correção de contrato administrativo — homologada

| Procedure | Estado | Implementação e evidência | Resultado |
|---|---|---|---|
| `tenant.listMyUsers` | Implementado e homologado no backend | Projeção explícita em `server/routers/tenant.ts`; preserva campos funcionais e exclui `passwordHash` | CI geral `48912993952` aprovado com typecheck, testes, build e regressões PostgreSQL |
| `superadmin.listAdmins` | Implementado e homologado no backend | Projeção explícita em `server/routers/superadmin.ts`; sem `passwordHash` ou campos secretos não necessários | CI geral `48912993952` aprovado |
| `superadmin.listAllUsers` | Implementado e homologado no backend | Projeção explícita em `server/routers/superadmin.ts`; escopo e autorização existentes preservados | CI geral `48912993952` aprovado |

Esta correção não equivale à paridade total das telas ADMIN: Usuários e Grupos já estão implementados/integrados no Android, mas aguardam homologação funcional ponta a ponta; composição/envio e as demais áreas continuam ausentes ou parciais. A próxima implementação nativa deve usar esses contratos seguros sem ampliar permissões. Playback privado real USER continua pendente de homologação ponta a ponta com arquivos reais e `206 Partial Content`.

## Implementação nativa ADMIN — Usuários e Grupos

- Commits: `575bdfc` e `3fa80b3`; checkpoint anterior preservado em `backup/main-pre-admin-users-groups-20261211`.
- Procedures integradas: `tenant.listMyUsers`, `tenant.createUser/updateUser/deleteUser`, `tenant.getUserGroups/setUserGroups`, `groups.list/overview/create/update/delete/getMembers/setMembers`.
- Estado nativo: navegação ADMIN, busca, CRUD de usuários e grupos, membros por grupo e grupos por usuário. O Android não usa WebView, não habilita FCM e não amplia permissões.
- Android CI `48915159109`: aprovado em debug/unit/lint/assemble, APK instrumentado e instrumentação Compose API 26/API 36.
- Status de paridade: **implementado, integrado e validado pelo CI; homologação funcional ponta a ponta pendente** para isolamento entre admins/tenants, mutations reais, atomicidade de membros e efeitos nos destinatários do compositor/agendamento.


## Evidência adicionada — homologação funcional Usuários/Grupos

Foi criada `server/routers/usersGroups.postgres.test.ts` e integrada ao workflow `.github/workflows/ci.yml`. A suíte usa dois tenants e dois admins reais no PostgreSQL isolado, percorre mutations de usuários/grupos, vínculos pelos dois caminhos, métricas, remoções e negativas cross-tenant/cross-admin. Também verifica que `passwordHash` não aparece em `createUser`, `updateUser` ou `listMyUsers`.

O typecheck local passou. A execução local foi necessariamente ignorada por ausência de `DATABASE_URL` e do serviço PostgreSQL; a evidência funcional ainda depende do CI geral. O estado oficial permanece: **Android implementado/integrado/validado no CI Android; homologação funcional PostgreSQL pendente**. Compositor e destinatários ainda não devem ser iniciados como se esta etapa estivesse homologada.


## Resultado da homologação PostgreSQL de Usuários/Grupos

O CI geral `48916173479` aprovou a suíte de isolamento funcional em `server/routers/usersGroups.postgres.test.ts`, com dois tenants/admins, CRUD real, memberships, métricas, remoções, negativas cross-tenant/cross-admin e DTOs sem `passwordHash`. Portanto, os contratos backend estão **homologados no PostgreSQL isolado**.

Isso não equivale, sozinho, a uma sessão Android nativa contra staging/aplicação implantada: esse ambiente autorizado e credenciais não estão disponíveis no sandbox. O estado de paridade do pacote Android permanece implementado/integrado/validado por CI, com homologação operacional nativa ainda pendente; nenhuma lacuna é mascarada por essa evidência backend.

## Atualização — compositor ADMIN: templates e segmentos

Antes desta alteração foi preservado o checkpoint remoto `backup/main-pre-composer-templates-segments-20261212`, apontando para o estado do compositor base no commit `fbd3b67`.

O compositor Android agora consulta `marketing.list` e `marketing.segmentsCatalog` pelo `TrpcClient` autenticado, exibe busca e aplicação editável de modelos reais e permite selecionar o segmento de reações. O envio propaga `feedbackSegment` junto de `notifications.send`; destinatários, escopo, créditos, deliveries e fila continuam decididos pelo backend existente. Foi adicionada cobertura instrumentada para carregamento/aplicação de template e seleção de segmento.

Esta fatia está implementada no código e integrada à navegação, mas permanece aguardando Android CI após a alteração, homologação operacional contra staging autorizado e as lacunas restantes do compositor: picker/upload nativo pelo lifecycle existente, estados ricos de progresso/retry, anexos reais e validação ponta a ponta de créditos/deliveries. Portanto composição/envio ainda não é paridade concluída.

## Atualização — anexos nativos em implementação

Checkpoint remoto preservado antes da validação: `backup/main-pre-native-composer-attachments-20261212`. O Android agora usa picker `OpenMultipleDocuments`, mantém até 20 anexos no estado nativo e processa seleções sequencialmente. O caminho preferencial chama `upload.createPutUrl`, envia por PUT com os `requiredHeaders` devolvidos e confirma por `upload.confirmPutUpload`; quando o backend informa `PRECONDITION_FAILED` por S3 indisponível, arquivos de até 4 MB usam o fallback existente `upload.upload` em base64. O envio passa `attachmentFileKeys` e o primeiro anexo como `imageUrl` para `notifications.send`.

Há estado de upload pendente, erro, remoção local, bloqueio do botão de envio durante upload e limpeza dos bytes em memória após cada operação. A cobertura instrumentada verifica anexo renderizado e bloqueio durante upload, mas esta frente ainda aguarda Android CI desta alteração, testes/homologação de upload contra armazenamento real e validação ponta a ponta de créditos/deliveries; não é paridade concluída.

O retorno de `notifications.send` agora tem confirmação explícita de fila aceita; título, conteúdo e anexos só são limpos depois do sucesso server-side. Em erro, o formulário permanece disponível para correção/reenvio, enquanto `401`, `403`, rate limit e offline continuam sendo exibidos pelos estados existentes.


## Atualização — anexos navegáveis no Histórico ADMIN

Após o checkpoint `backup/main-pre-admin-history-attachment-preview-20261212`, o commit `828deb3` concluiu a abertura nativa de anexos privados no detalhe do Histórico. `files.listByNotificationId` continua sendo a fonte autorizada; o Android valida o `fileKey`, baixa imagens por `NativeMediaClient.downloadImage` e abre áudio/vídeo com `authenticatedPlayback`/`VideoView` nativo, usando Bearer e `x-native-device` somente em memória. Nenhum token é incluído na URL, não há WebView nem endpoint novo.

A implementação reutiliza o player nativo do Inbox, exibe carregamento/erro/fechamento e adiciona teste instrumentado da ação real de abertura. O Android CI `48977410182` passou debug/unit/lint/assemble e instrumentação Compose API 26/API 36; o CI geral `48977410185` passou typecheck, testes, build e homologações PostgreSQL. Formatos genéricos continuam informando indisponibilidade. Playback com arquivos privados reais em staging e resposta `206 Partial Content` ainda requer ambiente autorizado e não é inferido pelo CI.


## Atualização — feedbackSummary no Histórico ADMIN

O commit `f2062b6` passou a consultar `notifications.feedbackSummary` por lote ao carregar a página nativa e exibir os totais por mensagem. O cliente envia somente os IDs da página, interpreta o envelope `byId` de forma defensiva e não substitui a autorização server-side. Android CI `48978028144` e CI geral `48978028189` passaram integralmente; respondentes individuais ainda serão integrados ao detalhe.


## Atualização — feedbackResponders no detalhe ADMIN

O commit `e3d8206` integrou `notifications.feedbackResponders` ao detalhe do Histórico, limitado ao ID selecionado e ao máximo contratual de 100 itens. O Android exibe nome, email e feedback retornados pelo envelope `byId`, mantendo `deliveryMap` para estados de entrega. Android CI `48978514568` e CI geral `48978514637` passaram integralmente. Busca/threads, escopo owner/reseller e homologação operacional contra staging continuam pendentes.


## Atualização — Agendamentos nativos ADMIN em implementação

O Android agora possui a superfície nativa de Agendamentos para o perfil `admin`, integrada à navegação ao lado de Dashboard, Mensagens e Usuários/Grupos. A implementação usa exclusivamente `schedules.list/create/update/toggle/timeline/delete`, além de `tenant.listMyUsers`, `groups.list` e `marketing.segmentsCatalog` para dados auxiliares reais. Inclui estados de carregamento/erro/vazio, busca, resumo, criação/edição de título, conteúdo, prioridade, destinatários, recorrência e data, pausa/retomada, exclusão e timeline.

Datas para `schedules.create/update` são enviadas por `TrpcSuperJsonInput` com `meta.values.scheduledFor = ["Date"]`; não foi criado endpoint fictício, WebView, FCM ou permissão nova. O escopo de tenant, creator, plano e destinatários continua server-side.

A frente está **implementada no working tree e aguardando Android CI**. Foram adicionados testes de contrato/parsing de data SuperJSON e teste instrumentado da navegação/estado vazio. Ainda não há homologação operacional contra staging/API autorizada e não se declara paridade concluída até CI e validação funcional real cobrirem mutations, recorrência, executor, claims, deliveries, timezone e isolamento.

## Atualização — Agendamentos, Logs e Segurança

O commit `dd31ff4` corrigiu a fixture instrumentada da navegação de Agendamentos com rolagem explícita antes do clique, sem mascarar falhas de produção. A implementação nativa continua aguardando o Android CI em API 26/API 36 e validação operacional das mutations, recorrência, timeline, executor, timezone e isolamento.

O commit `f34e3c0` endureceu os contratos administrativos: `tenant.listLogs` usa DTO explícito e sanitização de detalhes; `security.devices` não devolve IP/metadados internos desnecessários; `security.events` não devolve metadata arbitrária. O teste unitário passou localmente e a suíte PostgreSQL de isolamento está condicionada ao banco isolado do CI. Isso reduz exposição de dados, mas não equivale à paridade nativa das telas Logs e Segurança, que ainda precisam de implementação Android real e homologação.

## Homologação — Agendamentos ADMIN

O commit `0940312` foi homologado pelo Android CI `48991192730` em API 26 e API 36; o CI geral `48991192784` também passou. A implementação nativa usa os procedures reais de schedules, transporte SuperJSON para datas, CRUD, recorrência, destinatários, pausa/retomada, exclusão, resumo e timeline.

A barra de navegação ADMIN recebeu rolagem horizontal para telas estreitas. O teste instrumentado verifica o clique no botão real e, na mesma composição Compose, a renderização do estado vazio por `NativeSchedulesContent`. O estado é **implementado, integrado, testado e homologado por CI**; a operação contra staging/serviço autorizado com executor, timezone, claims, deliveries e dados reais continua pendente e não é presumida.


## Atualização — Logs e Segurança nativos ADMIN homologados por CI

O commit `2fc6120` integrou Logs e Segurança à navegação Compose ADMIN; `05f64d7` corrigiu uma asserção da fixture de filtro. Android CI `48995277207` passou em debug/unit/lint/assemble e instrumentação API 26/API 36; CI geral `48995277215` também passou.

- **Logs:** `NativeLogsViewModel` chama somente `tenant.listLogs`, pagina em 50 itens e preserva o DTO minimizado/redacted pelo servidor. `NativeLogsContent` oferece estados loading/erro/vazio, busca por texto/ação/entidade, detalhes expansíveis e paginação. Status: **implementado, integrado, testado e homologado por CI**.
- **Segurança:** `NativeSecurityViewModel` chama somente `security.devices/events/revokeDevice/revokeAllDevices/regenerateKey`; `NativeSecurityContent` mostra dispositivos/eventos, confirma revogações/regeneração e permite ocultar/limpar a chave. A chave fica apenas em memória e não é copiada, persistida ou registrada. Status: **implementado, integrado, testado e homologado por CI**.

Isso não substitui homologação operacional com serviço/staging autorizado, sessão ADMIN real e verificação de invalidação de dispositivos/chaves no ambiente implantado. Marketing, busca/threads do Histórico, cobrança e escopos Owner/Reseller permanecem parciais ou pendentes.


## Etapa 6 — auditoria PWA de mídia privada

A investigação direta da PWA confirmou que o vídeo privado usa `MediaViewer.tsx` com `fileKey` `uploads/...` e `/api/media?fileKey=...` como `src` de `<video>`, com `preload="metadata"`, controles, pausa, retomada, modal e fechamento. O proxy protegido em `server/_core/app.ts` reaplica autenticação/dispositivo/tenant/role/delivery e repassa Range e os cabeçalhos de resposta. `mediaAccess.postgres.test.ts` confirma `206`, `Content-Range: bytes 0-7/12` e corpo de oito bytes.

A mesma investigação não encontrou player de áudio na PWA atual. O `MediaViewer` resolve apenas uploads não-vídeo com `upload.getFileUrl` e os renderiza como imagem. Consequentemente, a capacidade Android adicional para áudio não deve ser apresentada como paridade funcional PWA sem uma decisão de produto que primeiro altere a referência Web. O fluxo Android de vídeo permanece compatível por contrato, mas ainda falta homologação operacional com arquivo privado real, captura de Range/206 no dispositivo e testes de autorização contra serviço implantado.

O relatório completo, com matriz PWA × Android, arquivos, headers, escopos e pendências, está em `ETAPA6_HOMOLOGACAO_MIDIA.md`. Status: **vídeo implementado/CI aprovado, homologação operacional pendente; áudio não é paridade PWA na implementação Web atual**.


## Etapa 6.1 — confirmação exaustiva da referência Web

A auditoria recursiva de `client/src/pages`, `components`, `hooks`, `lib` e demais caminhos Web confirmou que não existe `<audio>` ou player de arquivo de áudio. As ocorrências de `audio/*` pertencem ao upload (`useFileUpload.ts`), e `AudioContext` pertence exclusivamente ao alerta sintético de nova mensagem (`notifySound.ts`). Não há caminho de UI que transforme um áudio enviado em reprodução privada.

O playback efetivamente acessível na PWA continua restrito ao vídeo do `MediaViewer.tsx`, usado em `UserNotifications.tsx` e `Notifications.tsx`, com `/api/media?fileKey=...`, controles, pausa, modal e proxy protegido com Range. O relatório de rastreamento completo está em `ETAPA6_HOMOLOGACAO_MIDIA.md`, atualizado no commit posterior `bb36876`.

Status atual: **vídeo — implementado e CI aprovado, homologação operacional Android pendente; áudio — não oferecido pela PWA, portanto não existe paridade Web a homologar**. O player Android de áudio foi preservado por instrução, mas permanece classificado como funcionalidade exclusiva Android até eventual decisão de produto/Web.


## Auditoria integral 2026-12-12 — status real por perfil

A auditoria atualizada do checkout confirmou a seguinte classificação, sem transformar código existente ou workflows configurados em homologação operacional:

| Perfil | PWA/backend | Android nativo | Estado real |
|---|---|---|---|
| USER | Login, sessão, Inbox, leitura, feedback, mídia, branding, suporte, indicações e conta amplamente implementados | Login, sessão, Inbox, sincronização, push, leitura, feedback, mídia e anexos; faltam ou não estão comprovados conta/indicações/segurança de aparelhos/recuperação/abas equivalentes | **Parcial** |
| ADMIN | Dashboard, usuários/grupos, composição/envio, anexos, deliveries, purge, agendamentos, histórico, logs, segurança, marketing, assinatura e cobrança | Usuários/grupos, composição/envio, histórico, agendamentos, logs e segurança em fatias reais; Marketing, Billing/checkout, busca/threads e homologação de fila/storage permanecem incompletos | **Parcial** |
| OWNER | Área do Dono com métricas, tenants, admins/usuários, CRUD, vencimento, branding, marketing e escopos protegidos | Gestão nativa somente leitura limitada; sem CRUD, branding/logo, planos, cobrança, marketing global e permissões equivalentes | **Parcial, lacuna nativa grande** |
| RESELLER | Escopo por revenda, tenants, admins, contratos, métricas, branding e upload protegidos | Gestão nativa somente leitura; sem mutations, branding/logo, contratos ou superfície equivalente de métricas | **Parcial** |

### Correção específica do fluxo RESELLER

O formulário Web de criação de tenant já coletava uma logo inicial, mas o sucesso de `reseller.createTenant` não acionava `tenant.uploadLogo`. Em `client/src/pages/SuperAdmin.tsx`, o callback agora usa o `id` retornado pelo contrato real, executa o upload autenticado com `uploadLogoForTenant`, informa eventual falha parcial, invalida as consultas e limpa o estado do arquivo. A correção preserva o isolamento server-side e não altera a PWA para acomodar o Android.

Evidência de validação local: `npm run check` aprovado; `npm test -- --reporter=dot` com 18 suítes/146 testes aprovados e 13 suítes PostgreSQL/63 testes ignorados por ausência de banco; `npm run build` client/server aprovado. A logo ainda requer homologação com storage real e tenant reseller real; portanto não é classificada como operacionalmente homologada.

As lacunas de paridade Android, mídia privada real (`Range`/`206`), staging, credenciais, dispositivo físico, storage/FCM, Mercado Pago, assinatura oficial e release permanecem pendentes conforme suas evidências específicas. Áudio continua sendo funcionalidade adicional Android: não há playback de anexo de áudio acessível na PWA atual.


## Atualização — Marketing ADMIN nativo

O commit `d6c1cac` adicionou a superfície nativa `NativeMarketingViewModel`/`NativeMarketingContent` para o ADMIN, integrada à navegação da `MainActivity`. A implementação consulta exclusivamente `marketing.list`, `marketing.segmentsCatalog` e `marketing.feedbackPresets`, e executa `marketing.create`, `marketing.duplicatePersonal`, `marketing.remove` e `marketing.saveFeedbackPresets`. Inclui criação de modelos pessoais/da empresa, catálogo de segmentos, duplicação, remoção com confirmação, edição de reações por segmento, loading, erro, sucesso, retry e refresh. O servidor continua decidindo role, tenant, plano, escopo e limites; não há endpoint fictício, WebView, FCM ou permissão ampliada.

A cobertura instrumentada foi ajustada nos commits `3790dec` e `39512ee` para rolagem de navegação e para testar a tela Marketing diretamente, sem depender de rolagem aninhada. O Android CI `49004009093` passou integralmente: debug/unit/lint/assemble, APK instrumentado e instrumentação Compose API 26/API 36. Estado: **Marketing ADMIN implementado, integrado, testado e homologado por CI**. Ainda não é paridade ADMIN completa: o escopo Owner de segmentos por administrador, templates globais/presets globais, Billing/Checkout, busca/threads e homologação operacional contra staging/credenciais/storage continuam pendentes. A UI ADMIN não oferece operações Owner nem permite alterações de reações para Reseller, conforme os contratos reais.


## Atualização — Billing/Checkout ADMIN nativo

O commit `3ecabf2` adicionou `NativeBillingViewModel` e `NativeBillingContent` exclusivamente à navegação ADMIN. A implementação consulta somente `tenant.getSubscription`, `tenant.getPlanCatalog`, `tenant.getUsageToday`, `billing.status` e `billing.history`, e chama `billing.createPlanCheckout`/`billing.createCreditCheckout` apenas para mutations autorizadas pelo backend. O estado de assinatura, aprovação, refund/chargeback e renovação continua vindo do servidor/webhook Mercado Pago; o Android não confirma pagamento localmente.

Checkout valida URL HTTPS sem credenciais e abre `Intent.ACTION_VIEW` externo; não há WebView, token em URL, endpoint novo, FCM ou permissão ampliada. Estados de loading, vazio, erro, sessão expirada, forbidden, rate limit, offline, URL ausente e servidor sem Mercado Pago configurado são tratados. OWNER/RESELLER não recebem a tela nem permissões financeiras presumidas.

O commit `4ccd9db` tornou a moeda do Histórico determinística em pt-BR após a primeira instrumentação revelar uma expectativa dependente de locale. O Android CI `49008873741` passou integralmente: debug/unit/lint/assemble, APK instrumentado e Compose API 26/API 36. Estado: **Billing ADMIN implementado, integrado, testado e homologado por CI**. Ainda falta homologação operacional com conta ADMIN, Mercado Pago, webhook assinado, refund/chargeback e staging autorizados; CI não substitui essa confirmação.


## Atualização — gestão nativa OWNER/RESELLER: tenants e admins

O commit `29bdfaf` adicionou à gestão nativa de OWNER e RESELLER as operações reais de criação, renovação e remoção de tenants. OWNER usa `superadmin.createTenant`, `tenant.renewSubscription` e `superadmin.deleteTenant`; RESELLER usa `reseller.createTenant`, `reseller.renewSubscription` e `reseller.deleteTenant`. Os formulários validam apenas formato básico antes do envio; slug, plano, meses e escopo continuam validados pelo backend. Remoções exigem confirmação e o aplicativo recarrega a lista após sucesso.

O commit `ab846ff` adicionou criação de admins, reset de senha e remoção/rebaixamento. OWNER chama `superadmin.createAdmin`, `superadmin.resetAdminPassword` e `superadmin.deleteAdmin`; RESELLER chama os equivalentes `reseller.*`. A senha não é persistida pelo cliente; a revogação de sessões/dispositivos permanece server-side. Billing não foi exposto a nenhum desses perfis.

Android CI `49009776012` passou no primeiro commit em debug/unit/lint/assemble e instrumentação API 26/API 36. O commit de admins teve uma falha transitória somente em dois testes preexistentes de `NativeInboxContentTest` no API 36 (`SnapshotStateObserver` multithread); debug e API 26 passaram. O retry do mesmo workflow, `49010432490`, passou integralmente em API 26/API 36. CI geral `49010432531` também passou. Estado: **tenants e admins implementados, integrados e homologados por CI**. Ainda faltam branding/logo, atualização de tenants/status/plano, vencimento direto, métricas e homologação operacional com contas reais/staging; não se declara paridade total nem homologação operacional.


## Atualização — edição e vencimento nativos de tenants

O commit `746c431` adicionou os formulários nativos de edição básica (`name`, `plan`, `status`) e vencimento direto (`AAAA-MM-DD` UTC, inclusive remoção) para tenants Owner/Reseller. OWNER usa `superadmin.updateTenant`/`superadmin.setExpiryDate`; RESELLER usa `reseller.updateTenant`/`reseller.setExpiryDate`. A validação completa e o isolamento permanecem nos routers; o cliente não altera regras de status ou datas por conta própria.

O Android CI `49011627883` passou integralmente em debug/unit/lint/assemble e Compose API 26/API 36. A fatia está **implementada, integrada, testada e homologada por CI**, mas ainda não há homologação operacional contra staging/contas reais. Branding, logo/storage, métricas e edição completa de admins continuam pendentes.


## Atualização — branding textual e suporte Owner/Reseller

O commit `64e5b90` integrou campos nativos para nome de marca, cor primária, telefone de suporte, chave Pix e link Mercado Pago, usando os parâmetros reais já aceitos por `superadmin.updateTenant` e `reseller.updateTenant`. Não foi criado upload de logo fictício: logo/storage permanece pendente até haver fluxo Android validado com storage autorizado.

O Android CI `49012281122` passou integralmente em debug/unit/lint/assemble e instrumentação Compose API 26/API 36. A fatia textual está **implementada, integrada, testada e homologada por CI**; homologação operacional, upload de logo, métricas e demais campos avançados continuam pendentes.

## Atualização — busca local do Histórico ADMIN (2026-12-12)

A auditoria direta de `client/src/pages/Notifications.tsx` e `server/routers/notifications.ts` confirmou que a PWA deriva sua busca/organização localmente sobre os registros carregados; o contrato registrado de `notifications.list` aceita somente `limit`, `offset` e `tenantId`, e não existe procedure de threads ou busca server-side. O Android passou a oferecer busca local por título, conteúdo e destinatário **somente na página já retornada** por `notifications.list`, com campo `admin-history-search` e estado explícito quando não há correspondência.

Foi adicionado teste instrumentado para correspondência, exclusão de registros não correspondentes e estado vazio. Nenhuma procedure fictícia, parâmetro não suportado ou ampliação de escopo foi criada. Threads não foram simuladas: continuam lacuna de paridade porque não há modelo/contrato ativo que permita afirmar agrupamento equivalente com segurança. A busca não é pesquisa global entre páginas; essa limitação permanece explícita até existir contrato real ou decisão funcional para carregar/agrupar o conjunto completo.

## Atualização — métricas e edição de admins OWNER/RESELLER (2026-12-12)

A auditoria comparou `SuperAdmin.tsx`, `Users.tsx`, `superadmin.ts`, `reseller.ts` e a gestão Android. O Android passou a consultar `superadmin.getStats` ou `reseller.getStats` conforme o perfil e exibir os três indicadores reais da PWA: tenants, usuários e notificações. A lista OWNER também consulta `superadmin.listAdmins`, preservando a lista geral de usuários existente.

A gestão nativa agora oferece edição de administradores com nome, e-mail, tenant e role `admin`/`reseller` quando OWNER; RESELLER permanece limitado a admins e aos tenants do próprio escopo. Usa exclusivamente `superadmin.updateAdmin`/`reseller.updateAdmin`, além de manter reset de senha e rebaixamento já existentes. O procedure existente `superadmin.updateAdmin` foi compatibilizado para persistir o e-mail que a PWA já envia, sem criar endpoint novo; as autorizações e limites continuam server-side. Foi adicionada cobertura instrumentada para métricas e abertura do editor. A alteração aguarda o Android CI desta etapa e CI geral antes da classificação final.

## Atualização — upload real de logo OWNER/RESELLER (2026-12-12)

O commit `249bd69` adicionou ao editor nativo de tenants o upload por arquivo para OWNER e RESELLER. O Android usa o seletor nativo, aceita somente PNG/JPEG/WebP, limita o arquivo a 2 MB e envia base64 ao procedure existente `tenant.uploadLogo` com `tenantId`, `filename` e `mimeType`. O backend continua responsável por autorização, escopo da revenda, plano white-label, gravação no storage, `brandLogoFileKey` e URL estável `/api/tenant-logo/:tenantId`; a PWA não foi alterada.

Android CI `49015168284` e CI geral `49015168326` passaram integralmente. Estado: **upload integrado e validado por CI**; falta homologação operacional contra storage e contas reais/staging.
