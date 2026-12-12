

## Atualização — Marketing ADMIN nativo homologado por CI

A frente de Marketing ADMIN foi implementada nos commits `d6c1cac`, `3790dec` e `39512ee`, após a auditoria direta de `MarketingCenter.tsx` e `server/routers/marketing.ts`. `NativeMarketingViewModel` usa sessão `ManagedTrpcSessions`, Bearer, `x-native-device` e HTTPS pelo `TrpcClient`; `NativeMarketingContent` oferece modelos pessoais/da empresa, catálogo de segmentos, feedback presets, criação, duplicação, remoção confirmada, estados de erro/loading/sucesso e refresh.

Os contratos utilizados são somente os registrados: `marketing.list`, `marketing.segmentsCatalog`, `marketing.feedbackPresets`, `marketing.create`, `marketing.duplicatePersonal`, `marketing.remove` e `marketing.saveFeedbackPresets`. A tela não expõe `global`, `listAdmins`, `getAdminSegments`, `setAdminSegments` ou `installDefaultFeedbackPresets` ao ADMIN: essas operações dependem de Owner/escopo global ou são explicitamente incompatíveis com Reseller. Plano, tenant, role, segmentos válidos, limites e autorização permanecem server-side.

O Android CI `49004009093` passou em debug/unit/lint/assemble, APK de instrumentação e Compose API 26/API 36. Portanto, Marketing ADMIN está **implementado, integrado, testado e homologado por CI**. Isso não equivale à homologação operacional com ADMIN real em staging, mutations contra dados autorizados, plano white-label, armazenamento/fila/deliveries reais ou validação de snapshot no envio. Billing/Checkout, busca/threads e superfícies Owner/Reseller continuam pendentes; a matriz ADMIN permanece parcial.
