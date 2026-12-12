# Auditoria ADMIN — PWA versus Android nativo

Atualizada em 11/12/2026, após auditoria paralela das telas PWA e dos arquivos Android no commit `b6199e32de7073865b852866eea9cecb0d2cdf10`. A PWA permanece a referência funcional. Nenhuma conclusão abaixo considera card de dashboard, botão sem procedure real ou tela demonstrativa como paridade.

## Resumo executivo

O Android atual possui autenticação nativa protegida, dashboard por perfil, leitura real de mensagens enviadas para `admin` e a primeira superfície nativa de Usuários/Grupos do admin de tenant. Owner e reseller possuem somente gestão read-only genérica de tenants/usuários/admins (`NativeManagementViewModel`). Composição/envio, agendamentos, logs, marketing, segurança e assinatura/cobrança continuam ausentes; Usuários/Grupos aguardam homologação funcional ponta a ponta.

A prioridade imediata é homologar Usuários/Grupos com mutations reais e dados isolados antes de conectá-los ao compositor, mantendo a segurança de contratos e escopos: DTOs explícitos sem `passwordHash`/segredos, confirmação dos papéis aplicáveis, correção das divergências PWA/backend observadas e testes de isolamento. A implementação Android deve continuar usando `TrpcClient`, `ManagedTrpcSessions`, Bearer, `x-native-device`, HTTPS e Keystore, sem WebView e sem FCM.

## Matriz comparativa

| Área PWA | Procedures principais | Estado Android | Lacuna funcional principal | Prioridade | Homologação exigida |
|---|---|---|---|---|---|
| Usuários | `tenant.listMyUsers`, `tenant.createUser/updateUser/deleteUser/resetUserPassword`, `tenant.getUserGroups/setUserGroups`, `superadmin.listAdmins/listTenants` e mutations equivalentes, `reseller.listAdmins/listTenants` e mutations | Admin tenant: implementado/integrado; owner/reseller continuam consulta genérica parcial | Lista, busca, métricas, CRUD e edição de grupos nativos integrados; reset de senha, anúncio e diagnóstico ainda não expostos nesta tela | P0 segurança/DTO concluído; P1 homologação funcional | Android CI `48915159109` API 26/API 36; falta homologar mutations reais com isolamento |
| Grupos | `groups.list/overview/create/update/delete/getMembers/setMembers`, `tenant.listMyUsers`, `tenant.getUserGroups/setUserGroups` | Admin tenant: implementado/integrado | CRUD, métricas, membros e grupos por usuário nativos; impacto em destinatários ainda precisa de homologação ponta a ponta | P0 contrato concluído; P1 homologação funcional | Android CI `48915159109` API 26/API 36; testes de escopo/atomicidade com dados reais ainda pendentes |
| Composição/envio | `notifications.send`, `notifications.list/deliveryMap/purgeSent`, uploads, `marketing.list/segmentsCatalog`, usuários/grupos | Compositor nativo admin implementado/integrado; outbox e detalhe de deliveries reais; backend PostgreSQL homologado | Falta homologação Android operacional contra staging/storage autorizados, limpeza, owner/reseller aplicáveis e distinção visual mais rica entre fila/processamento/push | P0 | CI PostgreSQL `48972501030` cobre grupo, anexo, créditos, deliveries, fila e `FORBIDDEN` cross-tenant; Android CI `48971620185`; falta sessão Android/staging real |
| Histórico | `notifications.list`, `deliveryMap`, `feedbackSummary`, `feedbackResponders`, `purgeSent` | Mensagens enviadas admin: leitura real paginada por `limit/offset`, detalhe de deliveries/grupos/feedback e purge por modo | Faltam threads/busca, anexos navegáveis, escopo owner definido; `feedbackSummary`/`feedbackResponders` ainda não são consultas separadas | Alta | Paginação (>100), escopo por creator/tenant, delivery, feedback, purge por datas/dias e volume real |
| Agendamentos | `schedules.list/create/update/toggle/timeline/delete/remove` e executor real | Ausente; dashboard mostra apenas métrica | Falta CRUD, destinatários, recorrência, pausa, timeline e estados | P0 contrato; P1 feature | Execução one-shot/recorrente, claims, deliveries, timezone, owner e isolamento |
| Logs | `tenant.listLogs`, `push.diagnostics/test`, `diagnosticCaptures.*` | Ausente; `deliveryMap` não é auditoria | Falta auditoria paginada, diagnóstico local/nativo e escopo admin | Alta | Logs por admin/tenant, 401/403, paginação, redaction e sem vazamento |
| Marketing | `marketing.segmentsCatalog/list/feedbackPresets`, `create/remove/duplicatePersonal`, `setAdminSegments/saveFeedbackPresets` | Ausente | Falta templates, segmentos, presets, CRUD e integração com envio/agendamento | P0 segurança/contrato; P1 feature | Matriz de roles/planos, validação de segmentos, snapshot no envio e limpeza de estado |
| Segurança | `security.devices/events/revokeDevice/revokeAllDevices/regenerateKey` | Ausente; auth/challenge existentes não substituem a área | Falta aparelhos, eventos, revogação e chave de visualização única | P0 | Revogação real, eventos, key one-time, ausência de Logcat/clipboard persistente e sessão invalidada |
| Assinatura/cobrança | `tenant.getSubscription/getPlanCatalog/getUsageToday`, `billing.status/history/createPlanCheckout/createCreditCheckout`, branding/upload | Ausente; dashboard e `getSubscription` incidental do Inbox não contam | Falta plano, uso, checkout externo, carteira, histórico, white-label e webhook | P0 financeira; P1 feature | Sandbox Mercado Pago, webhook, refund/chargeback, checkout sem WebView e confirmação server-side |

## Riscos e correções de contrato identificados

- Listagens administrativas precisam de DTOs explícitos. A auditoria encontrou uso de `select()` amplo em procedimentos de usuários/admins, com risco de expor `passwordHash`, tokens, chaves de autorização ou campos internos. As três listagens identificadas nesta etapa (`tenant.listMyUsers`, `superadmin.listAdmins` e `superadmin.listAllUsers`) já foram corrigidas com projeções explícitas no commit `173b58e`; `passwordHash` não é mais retornado por elas. Outras divergências de contrato ainda exigem investigação antes de novas superfícies.
- `server/routers/users.ts` não está registrado no router principal; suas procedures não são contratos ativos e não podem ser usadas para criar uma falsa camada nativa.
- Há divergências PWA/backend a confirmar: edição de email do owner, `lastSignedIn` definido na criação de usuário, pending incorreto no fluxo reseller, `schedules.delete` com escopo diferente das demais ações owner, item de grupos/rotas visível para roles que o backend rejeita e billing visualmente acessível ao reseller sem contrato faturável.
- Marketing aceita segmentos como strings em algumas mutations e a duplicação de template precisa reutilizar o mesmo predicado de leitura; essas regras devem ser endurecidas antes da superfície nativa.
- A senha gerada pela PWA usa `Math.random()` e a cópia/clipboard expõe credencial em claro. O Android não deve copiar esse padrão; deve preferir convite/credencial de uso único ou CSPRNG e limpeza explícita, conforme o contrato existente.
- Não ampliar escopo para fazer telas funcionarem: `tenantId`, `role`, destinatários, grupos, schedules e IDs são apenas entradas sujeitas à autorização server-side. O Android deve tratar `401`, `403`, rate limit, sessão revogada e offline sem fallback permissivo.

## Ordem de execução aprovada para a continuidade

1. Corrigir/confirmar DTOs e divergências de segurança/contrato no backend, com testes de isolamento; não expor novas telas antes disso.
2. Homologar funcionalmente Usuários e Grupos para o admin de tenant com mutations reais e, em seguida, integrar seus efeitos aos destinatários do compositor.
3. Implementar composição/envio para admin de tenant, com anexos somente pelo lifecycle existente e homologação de deliveries/créditos.
4. Completar Histórico, Agendamentos e Logs, preservando as operações reais e seus escopos.
5. Implementar Segurança nativa, incluindo revogação e chave de visualização única.
6. Implementar Marketing e, depois de definir escopo financeiro, Assinatura/white-label/checkout para admin.
7. Reauditar Owner e Reseller contra as áreas aplicáveis, executar CI completo e homologação cross-platform em cada pacote.

Cada item só pode mudar de “ausente/parcial” para “integrado” após implementação nativa real, integração com procedures existentes, unit tests, lint/build, instrumentação API 26/API 36 e homologação funcional com dados isolados. APK/AAB de produção continua bloqueado até a conclusão integral e disponibilidade da keystore oficial.

## Atualização de segurança e validação do backend

O commit `173b58e59448d30fcf95058c02acc0bcd9c8f843` minimizou os DTOs de `tenant.listMyUsers`, `superadmin.listAdmins` e `superadmin.listAllUsers`. Foram preservados os campos funcionais usados pela gestão, sem ampliar escopo, role, tenant ou creator; `passwordHash` foi excluído das respostas. A alteração passou no CI geral `48912993952`, incluindo typecheck, testes unitários/integrados, build de produção e regressões PostgreSQL de isolamento, autenticação, sessões, mídia, rate limit e recuperação.

O risco específico dessas três listagens está corrigido e homologado no backend. Usuários/Grupos já possuem implementação nativa e CI aprovado, mas sua homologação funcional ponta a ponta ainda está pendente; composição/envio, agendamentos, logs, marketing, segurança e cobrança continuam pendentes conforme a matriz acima.

## Atualização — Usuários e Grupos nativos

Os commits `575bdfc` e `3fa80b3` implementaram a primeira superfície nativa real do admin de tenant: navegação, listagem/busca, CRUD de usuários, CRUD de grupos, membros por grupo e grupos por usuário. O Android chama os contratos existentes com sessão protegida; `tenant.getUserGroups/setUserGroups` e `groups.getMembers/setMembers` permanecem separados para evitar troca de identificadores e preservar o escopo `tenantId` + `createdByAdminId` do backend.

O Android CI `48915159109` passou integralmente em debug/unit/lint/assemble e instrumentação API 26/API 36, incluindo o teste instrumentado da navegação ADMIN. Isso valida compilação, estados e renderização nativa, mas não substitui a homologação funcional com admin autenticado, mutations reais, isolamento entre admins/tenants, atomicidade de membros e efeitos nos destinatários de Notifications/Schedule. Portanto Usuários/Grupos estão implementados e integrados, mas permanecem **não concluídos para paridade total** até essa homologação.


## Atualização — suíte de homologação funcional adicionada

A lacuna de harness específico foi tratada com `server/routers/usersGroups.postgres.test.ts`, executado no PostgreSQL isolado do CI. O teste cobre admin autenticado por dispositivo confiável, CRUD real de usuários e grupos, composição de memberships, leitura de `tenant.getUserGroups`/`groups.getMembers`, métricas, limpeza e negativas entre tenants/admins. A nova etapa foi integrada ao job `postgres-schema` em `.github/workflows/ci.yml`.

Também foi endurecido o contrato de `tenant.createUser` e `tenant.updateUser` para não retornar `passwordHash`. A validação local de typecheck passou; sem um PostgreSQL autorizado no sandbox, a suíte ficou skip localmente. Assim, a auditoria registra a homologação como **instrumentada e aguardando execução bem-sucedida no CI**, sem elevar Usuários/Grupos a paridade concluída antes da evidência real.


## Resultado — Usuários/Grupos homologados no backend

O CI `48916173479` executou com sucesso a suíte PostgreSQL de Usuários/Grupos no commit `3c1d908`, incluindo mutations reais, memberships, métricas, remoção, isolamento entre tenants/admins e ausência de `passwordHash` nos DTOs de criação/edição/listagem. A integração ao workflow e a correção de retorno seguro estão, portanto, validadas.

A fronteira restante é operacional: sem staging/credenciais autorizados no sandbox, ainda não há evidência de uma sessão Android nativa instalada contra o serviço real. Essa confirmação permanece pendente antes de declarar paridade nativa total. A ordem seguinte é o compositor/envio ADMIN, com audiência, anexos, créditos e deliveries reais.

## Atualização — compositor ADMIN em implementação incremental

O compositor base foi integrado no commit `fbd3b67` com audiência `all/users/groups`, seleção de usuários/grupos reais e `notifications.send`. Nesta continuação, o Android passou a consultar `marketing.list` e `marketing.segmentsCatalog`, aplicar templates editáveis e transmitir `feedbackSegment` no payload existente. O teste instrumentado cobre a navegação, abertura da biblioteca e aplicação de modelo; o retry do Android CI `48916522991` também passou integralmente após uma falha transitória de teste preexistente.

O estado permanece **parcial**: anexos nativos e lifecycle de upload, progresso/retry, retorno de sucesso mais rico e homologação operacional ainda estão pendentes. A linha da matriz de composição/envio não deve ser elevada a implementada/homologada até essas lacunas e a validação real de créditos, deliveries, escopos e isolamento.

O lifecycle de anexos começou a ser integrado sem endpoint novo: picker nativo, fila de até 20 itens, `upload.createPutUrl` + PUT + `upload.confirmPutUpload`, fallback existente `upload.upload` limitado a 4 MB quando S3 retorna `PRECONDITION_FAILED`, remoção local e bloqueio durante upload. O payload usa `attachmentFileKeys`/`imageUrl` já aceitos por `notifications.send`. CI Android e homologação operacional contra storage/staging ainda são obrigatórios antes de alterar o status da área.

Após a aceitação server-side de `notifications.send`, o Android exibe confirmação de que a mensagem foi encaminhada para a fila e limpa o formulário/anexos; em falha, preserva os dados para retry. Isso melhora o estado operacional sem afirmar entrega remota e não substitui homologação real de créditos, deliveries e armazenamento.


## Atualização — paginação do Histórico ADMIN

Nos commits `5183819` e `72e2507`, o Histórico nativo passou a usar `notifications.list` com `limit/offset`, navegação anterior/próxima, indicador de página e bloqueio durante carregamento. O teste instrumentado cobre os limites e o callback real de próxima página; a segunda execução corrigiu somente a rolagem do teste para elementos fora do viewport.

O Android CI `48973346740` aprovou debug/unit/lint/assemble e instrumentação API 26/API 36. O CI geral `48973346811` também passou. A paginação está implementada, integrada e homologada por CI; ainda não se declara homologação operacional contra staging/serviço autorizado nem paridade total do Histórico. Restam busca/threads, anexos navegáveis, `purgeSent`, escopo owner e consultas dedicadas `feedbackSummary`/`feedbackResponders`.


## Atualização — Histórico ADMIN: anexos navegáveis

O commit `828deb3`, precedido pelo checkpoint `backup/main-pre-admin-history-attachment-preview-20261212`, ampliou o Histórico nativo de listagem para abertura real de anexos. A consulta continua em `files.listByNotificationId`, com autorização server-side por tenant e criador; o cliente não aceita origem externa para mídia privada e não expõe tokens em URLs. Imagens usam download autenticado limitado; áudio e vídeo usam a fonte `/api/media` com headers em memória e player nativo compartilhado com o Inbox.

A ação está integrada ao detalhe, com estados de carregamento/erro e teste instrumentado. Android CI `48977410182` passou API 26 e API 36; CI geral `48977410185` passou typecheck, testes, build e PostgreSQL. O Histórico ainda permanece parcial por busca/threads, consultas dedicadas `feedbackSummary`/`feedbackResponders` e escopos owner/reseller não definidos. A homologação operacional com arquivos reais em serviço/staging autorizado continua pendente.


## Atualização — feedbackSummary dedicado

O Histórico nativo passou a consumir `notifications.feedbackSummary` por lote e exibir o resumo real de feedback nos cartões. O contrato limita IDs e aplica o escopo de admin/tenant no backend; o Android não infere nem amplia resultados. O commit `f2062b6` foi aprovado no Android CI `48978028144` (API 26/API 36) e no CI geral `48978028189`. `feedbackResponders` no detalhe continua pendente nesta etapa.


## Atualização — feedbackResponders dedicado

O detalhe do Histórico nativo agora consulta `notifications.feedbackResponders` ao abrir uma mensagem e renderiza os respondentes autorizados, sem ampliar o escopo de tenant/criador. A implementação preserva `notifications.deliveryMap` e a listagem de anexos. O commit `e3d8206` passou no Android CI `48978514568` (API 26/API 36) e no CI geral `48978514637`. Restam busca/threads e definição de escopo para owner/reseller.


## Atualização — Agendamentos nativos ADMIN em implementação

A superfície Android nativa de Agendamentos foi adicionada para `admin`, com navegação própria e operações reais `schedules.list/create/update/toggle/timeline/delete`. O conteúdo Compose cobre loading, erro, vazio, busca, resumo, criação/edição, prioridade, destinatários por usuários/grupos, recorrência, data, pausa/retomada, exclusão e timeline. Os dados auxiliares vêm de `tenant.listMyUsers`, `groups.list` e `marketing.segmentsCatalog`; a autorização de tenant/creator/plano/destinatários permanece no servidor.

O transporte de datas usa `TrpcSuperJsonInput` com metadado `Date`, sem endpoint fictício, WebView, FCM ou ampliação de permissões. A implementação e os testes foram adicionados ao working tree, mas **aguardam Android CI**. A auditoria não declara homologação operacional nem paridade concluída: faltam CI e validação com serviço/staging autorizado para mutations, executor one-shot/recorrente, claims, timezone, deliveries e isolamento.

## Atualização — estado após homologação de Agendamentos e auditoria de DTOs

Agendamentos nativos ADMIN deixou de estar pendente de CI: o commit `0940312` passou no Android CI `48991192730` em API 26/API 36 e no CI geral `48991192784`. A navegação usa barra horizontal acessível em telas estreitas; o CRUD/timeline/recorrência/destinatários continua apoiado nos procedures reais e no transporte SuperJSON existente. Homologação operacional contra serviço autorizado permanece separada.

A auditoria de contratos de Logs/Security foi integrada no commit `f34e3c0`: `tenant.listLogs` agora projeta DTO explícito e redige detalhes sensíveis; `security.devices` e `security.events` não retornam IP, metadata arbitrária ou campos internos desnecessários. O teste unitário passou e a suíte PostgreSQL está pronta para execução no CI isolado. As telas nativas Logs e Segurança continuam ausentes; a próxima implementação deve usar exclusivamente esses contratos minimizados e as mutations existentes.


## Atualização — superfícies nativas de Logs e Segurança

A auditoria anterior classificava Logs e Segurança como ausentes. O commit `2fc6120` adicionou as superfícies nativas reais à navegação ADMIN, usando exclusivamente os contratos minimizados e autorizados. Logs possui paginação real, filtros locais, detalhes e redaction; Segurança possui dispositivos/eventos, revogação individual/global, regeneração e chave efêmera em memória, com confirmações destrutivas e limpeza no logout/troca de role.

A cobertura instrumentada foi adicionada para filtros/detalhe/paginação e para dispositivos/eventos/chave/revogação. Após correção da asserção de filtro no commit `05f64d7`, o Android CI `48995277207` passou em API 26/API 36 e o CI geral `48995277215` passou. Portanto, essas duas áreas estão **implementadas, integradas, testadas e homologadas por CI**. A validação operacional com ADMIN real, revogação observável de sessões/dispositivos e regeneração de chave no serviço implantado ainda depende de staging/credenciais autorizados.

A matriz não deve ser elevada a paridade ADMIN integral: Marketing, cobrança, lacunas de busca/threads e escopos Owner/Reseller continuam exigindo implementação ou auditoria específica.


## Atualização — Marketing ADMIN nativo homologado por CI

A frente de Marketing ADMIN foi implementada nos commits `d6c1cac`, `3790dec` e `39512ee`, após a auditoria direta de `MarketingCenter.tsx` e `server/routers/marketing.ts`. `NativeMarketingViewModel` usa sessão `ManagedTrpcSessions`, Bearer, `x-native-device` e HTTPS pelo `TrpcClient`; `NativeMarketingContent` oferece modelos pessoais/da empresa, catálogo de segmentos, feedback presets, criação, duplicação, remoção confirmada, estados de erro/loading/sucesso e refresh.

Os contratos utilizados são somente os registrados: `marketing.list`, `marketing.segmentsCatalog`, `marketing.feedbackPresets`, `marketing.create`, `marketing.duplicatePersonal`, `marketing.remove` e `marketing.saveFeedbackPresets`. A tela não expõe `global`, `listAdmins`, `getAdminSegments`, `setAdminSegments` ou `installDefaultFeedbackPresets` ao ADMIN: essas operações dependem de Owner/escopo global ou são explicitamente incompatíveis com Reseller. Plano, tenant, role, segmentos válidos, limites e autorização permanecem server-side.

O Android CI `49004009093` passou em debug/unit/lint/assemble, APK de instrumentação e Compose API 26/API 36. Portanto, Marketing ADMIN está **implementado, integrado, testado e homologado por CI**. Isso não equivale à homologação operacional com ADMIN real em staging, mutations contra dados autorizados, plano white-label, armazenamento/fila/deliveries reais ou validação de snapshot no envio. Billing/Checkout, busca/threads e superfícies Owner/Reseller continuam pendentes; a matriz ADMIN permanece parcial.


## Atualização — Billing/Checkout ADMIN nativo homologado por CI

A superfície nativa de cobrança foi adicionada nos commits `3ecabf2` e `4ccd9db`, usando exclusivamente `tenant.getSubscription`, `tenant.getPlanCatalog`, `tenant.getUsageToday`, `billing.status`, `billing.history`, `billing.createPlanCheckout` e `billing.createCreditCheckout`. A autorização continua server-side: `billing.tenantUser` exige `role=admin` e `tenantId`; OWNER/RESELLER não foram autorizados por inferência.

A UI mostra assinatura, limites, uso, saldo extra, catálogo e histórico. Checkout recorrente ou de créditos usa a URL real retornada por Mercado Pago e `Intent.ACTION_VIEW` externo HTTPS, sem WebView. Webhook assinado, idempotência, confirmação server-side e estados de refund/chargeback permanecem no backend; o Android só representa o estado consultado.

O Android CI `49008873741` passou integralmente em debug/unit/lint/assemble e instrumentação API 26/API 36. Billing ADMIN está **implementado, integrado, testado e homologado por CI**. Homologação operacional com credenciais Mercado Pago, conta ADMIN real, webhook, refund/chargeback e staging permanece pendente e não é declarada pelo CI.


## Atualização — OWNER/RESELLER: tenants e administradores nativos

A auditoria de `server/routers/superadmin.ts`, `server/routers/reseller.ts`, `server/routers/tenant.ts`, `server/routers.ts`, `client/src/pages/SuperAdmin.tsx` e `NativeManagementViewModel.kt` foi aplicada nos commits `29bdfaf` e `ab846ff`.

A tela nativa agora oferece criação, renovação e remoção de tenants para OWNER e RESELLER, além de criação de admin, reset de senha e remoção/rebaixamento. O mapeamento é explícito: OWNER usa `superadmin.createTenant`, `tenant.renewSubscription`, `superadmin.deleteTenant`, `superadmin.createAdmin`, `superadmin.resetAdminPassword` e `superadmin.deleteAdmin`; RESELLER usa `reseller.createTenant`, `reseller.renewSubscription`, `reseller.deleteTenant`, `reseller.createAdmin`, `reseller.resetAdminPassword` e `reseller.deleteAdmin`. Não foi adicionado Billing para esses perfis, porque os procedures financeiros são restritos a `admin` com tenant.

A autorização de escopo não é replicada como segurança no Android: `assertTenantBelongsToReseller`, `assertUserInScopeOrThrow`, `ownerProcedure`, limites de admins, validação de slug/senha, revogação de sessões e trusted devices continuam server-side. O Android apenas bloqueia entradas obviamente vazias, exige confirmação visual de exclusão e limpa senha de formulário após o envio por não persistir o segredo.

Evidência: Android CI `49009776012` passou no commit de tenants; o CI de admins `49010432490` passou após retry controlado da falha transitória de `SnapshotStateObserver` em dois testes preexistentes de Inbox API 36; CI geral `49010432531` também passou. Estado: **implementado/integrado/homologado por CI**, não homologado operacionalmente.

Pendências OWNER/RESELLER: editar tenant completo (nome, plano, status), vencimento direto, branding/logo e campos de suporte, métricas/superfície equivalente, atualização de admins/email/tenant, e sessão contra staging com contas reais. A PWA continua preservada; nenhum endpoint fictício, WebView, FCM, token em URL ou permissão nova foi introduzido.


## Atualização — edição básica e vencimento de tenants

O commit `746c431` integrou à tela nativa de OWNER/RESELLER os contratos existentes `superadmin.updateTenant`, `reseller.updateTenant`, `superadmin.setExpiryDate` e `reseller.setExpiryDate`. A UI permite nome/plano/status e data UTC `AAAA-MM-DD`, inclusive limpar vencimento; não há regra de autorização duplicada no Android.

O Android CI `49011627883` passou debug/unit/lint/assemble e instrumentação Compose API 26/API 36. Estado: **implementado, integrado, testado e homologado por CI**. Branding/logo, campos de suporte, métricas e homologação operacional real continuam pendentes.


## Atualização — branding textual Owner/Reseller

O commit `64e5b90` integrou nome de marca, cor primária, telefone de suporte, Pix e link Mercado Pago à edição nativa de tenants, por meio dos parâmetros existentes de `superadmin.updateTenant` e `reseller.updateTenant`. O link continua sujeito à sanitização e validação server-side; Billing não foi liberado para Owner/Reseller. Upload de logo não foi mascarado com URL manual e continua pendente por depender do storage/upload real.

Android CI `49012281122` passou debug/unit/lint/assemble e instrumentação API 26/API 36. Estado: **branding textual implementado, integrado e homologado por CI**; faltam logo, métricas, edição completa de admins e homologação operacional com serviço implantado.

## Atualização — Histórico: busca local e threads (2026-12-12)

A comparação direta entre `Notifications.tsx`, `notifications.list` e o cliente Android confirmou que não há parâmetro server-side de busca nem procedure registrada para threads. A implementação nativa adicionou filtragem local por título, conteúdo e destinatário sobre a página efetivamente carregada, sem alterar contrato, autorização ou escopo; o teste instrumentado cobre correspondência e estado sem resultados.

O status correto é **busca local por página implementada e testada; threads não implementadas por ausência de contrato/modelo ativo**. A solução não afirma busca global entre páginas nem inventa agrupamento. Homologação operacional com sessão ADMIN real/staging continua pendente, assim como qualquer decisão de produto necessária para threads globais.

## Atualização — métricas e edição de administradores nativas (2026-12-12)

A auditoria final da superfície PWA confirmou que `SuperAdmin.tsx` usa `superadmin.getStats`/`reseller.getStats` e que `Users.tsx` usa `listAdmins`, `updateAdmin`, `resetAdminPassword` e `deleteAdmin`. A gestão Android foi ampliada para consultar as métricas reais de cada perfil, listar admins OWNER via `superadmin.listAdmins` e permitir edição de nome, e-mail, tenant e role compatível.

OWNER usa `superadmin.updateAdmin` e pode alternar `admin`/`reseller`; RESELLER usa `reseller.updateAdmin` e permanece restrito a `admin`. O backend mantém validação de tenant, limite de admins, escopo da revenda e revogação server-side. Como correção compatível do contrato existente, `superadmin.updateAdmin` passou a aceitar e persistir o campo `email`, que a PWA já enviava mas o router descartava. Cobertura instrumentada foi adicionada para indicadores e abertura do editor; CI Android e CI geral desta fatia ainda são necessários.

## Atualização — upload de logo pelo lifecycle real (2026-12-12)

A auditoria confirmou que `tenant.uploadLogo` é o único contrato ativo para logo: recebe `tenantId` opcional, nome, MIME permitido e base64; verifica perfil, escopo RESELLER, plano white-label e limite de 2 MB; grava via `storagePut` e atualiza `brandLogoFileKey`/`brandLogoUrl`. O commit `249bd69` integrou esse contrato ao editor Android de tenants de OWNER/RESELLER, sem criar endpoint, URL de storage ou bypass de autorização.

Evidências: Android CI `49015168284` e CI geral `49015168326` aprovados. Homologação operacional com storage configurado, contas reais e distribuição assinada permanece pendente.
