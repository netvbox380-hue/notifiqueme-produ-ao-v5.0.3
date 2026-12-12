# Auditoria ADMIN — PWA versus Android nativo

Atualizada em 11/12/2026, após auditoria paralela das telas PWA e dos arquivos Android no commit `b6199e32de7073865b852866eea9cecb0d2cdf10`. A PWA permanece a referência funcional. Nenhuma conclusão abaixo considera card de dashboard, botão sem procedure real ou tela demonstrativa como paridade.

## Resumo executivo

O Android atual possui autenticação nativa protegida, dashboard por perfil e uma fatia real de leitura de mensagens enviadas para `admin`, usando `notifications.list` e `notifications.deliveryMap`. Owner e reseller possuem somente gestão read-only genérica de tenants/usuários/admins (`NativeManagementViewModel`). Não há, ainda, CRUD administrativo nativo completo, composição/envio, grupos, agendamentos, logs, marketing, segurança ou assinatura/cobrança.

A prioridade imediata é fechar segurança de contratos e escopos antes de ampliar a superfície nativa: DTOs explícitos sem `passwordHash`/segredos, confirmação dos papéis aplicáveis, correção de divergências PWA/backend observadas e testes de isolamento. A implementação Android deve continuar usando `TrpcClient`, `ManagedTrpcSessions`, Bearer, `x-native-device`, HTTPS e Keystore, sem WebView e sem FCM.

## Matriz comparativa

| Área PWA | Procedures principais | Estado Android | Lacuna funcional principal | Prioridade | Homologação exigida |
|---|---|---|---|---|---|
| Usuários | `tenant.listMyUsers`, `tenant.createUser/updateUser/deleteUser/resetUserPassword`, `tenant.getUserGroups/setUserGroups`, `superadmin.listAdmins/listTenants` e mutations equivalentes, `reseller.listAdmins/listTenants` e mutations | Owner/reseller têm consulta genérica parcial; admin tenant não tem área nativa | Falta lista detalhada, busca, métricas, CRUD, grupos, anúncio persistente e diagnóstico | P0 segurança/DTO; P1 feature | Matriz owner/reseller/admin/user, isolamento por tenant e `createdByAdminId`, mutations reais e regressão de sessão |
| Grupos | `groups.list/overview/create/update/delete/getMembers/setMembers`, `tenant.listMyUsers` | Ausente; card de dashboard não conta | Falta CRUD, membros, métricas e integração com destinatários | P0 | Testes de escopo, atomicidade de membros, CRUD Compose e impacto em Notifications/Schedule |
| Composição/envio | `notifications.send`, `notifications.list/deliveryMap/purgeSent`, uploads, `marketing.list/segmentsCatalog`, usuários/grupos | Somente leitura parcial de outbox para admin | Falta compositor, audiência, templates, segmentos, anexos, confirmação, envio e limpeza | P0 | Admin envia para usuários/grupos; owner troca tenant; créditos, deliveries, anexos e reseller bloqueado corretamente |
| Histórico | `notifications.list`, `deliveryMap`, `feedbackSummary`, `feedbackResponders`, `purgeSent` | Mensagens enviadas admin: leitura real, limitada a 100/offset 0 | Falta paginação equivalente, threads/busca, feedback, anexos, purge e escopo owner definido | Alta | Paginação, escopo por creator/tenant, delivery, feedback, volume >100 e purge |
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
2. Implementar Usuários e Grupos para o admin de tenant, pois essas áreas são dependências reais de destinatários e do compositor.
3. Implementar composição/envio para admin de tenant, com anexos somente pelo lifecycle existente e homologação de deliveries/créditos.
4. Completar Histórico, Agendamentos e Logs, preservando as operações reais e seus escopos.
5. Implementar Segurança nativa, incluindo revogação e chave de visualização única.
6. Implementar Marketing e, depois de definir escopo financeiro, Assinatura/white-label/checkout para admin.
7. Reauditar Owner e Reseller contra as áreas aplicáveis, executar CI completo e homologação cross-platform em cada pacote.

Cada item só pode mudar de “ausente/parcial” para “integrado” após implementação nativa real, integração com procedures existentes, unit tests, lint/build, instrumentação API 26/API 36 e homologação funcional com dados isolados. APK/AAB de produção continua bloqueado até a conclusão integral e disponibilidade da keystore oficial.

## Atualização de segurança e validação do backend

O commit `173b58e59448d30fcf95058c02acc0bcd9c8f843` minimizou os DTOs de `tenant.listMyUsers`, `superadmin.listAdmins` e `superadmin.listAllUsers`. Foram preservados os campos funcionais usados pela gestão, sem ampliar escopo, role, tenant ou creator; `passwordHash` foi excluído das respostas. A alteração passou no CI geral `48912993952`, incluindo typecheck, testes unitários/integrados, build de produção e regressões PostgreSQL de isolamento, autenticação, sessões, mídia, rate limit e recuperação.

O risco específico dessas três listagens está corrigido e homologado no backend. Isso não conclui a área ADMIN: criação/edição/remoção, Usuários/Grupos nativos, composição/envio, agendamentos, logs, marketing, segurança e cobrança continuam pendentes conforme a matriz acima.
