

## Atualização — Marketing ADMIN nativo concluído no CI

O checkpoint anterior `backup/main-pre-marketing-android-20261212` preservou o SHA `ae84a31` antes da frente. A auditoria da PWA `MarketingCenter.tsx` e do router `server/routers/marketing.ts` foi seguida pela implementação nos commits `d6c1cac`, `3790dec` e `39512ee`.

O Android agora possui `NativeMarketingViewModel` e `NativeMarketingContent` próprios, integrados à navegação ADMIN. A tela lista modelos e segmentos reais, cria modelos `personal`/`company`, duplica modelos acessíveis via `marketing.duplicatePersonal`, remove com confirmação via `marketing.remove` e edita presets de feedback por segmento via `marketing.saveFeedbackPresets`. Consultas e mutations são autenticadas pelo cliente tRPC existente; os bytes/credenciais não são persistidos; autorização, tenant, plano, escopo, limites e validação de segmentos continuam no backend. Não foram criados endpoints, permissões, mocks, WebView ou FCM.

A primeira execução `49002858467` compilou completamente, mas encontrou fragilidade nos testes de rolagem Compose. A segunda `49003518180` confirmou que a fragilidade estava no teste novo e na largura da navegação, não no compile ou backend. A correção isolou a tela Marketing no teste e preservou a rolagem explícita da navegação. O Android CI final `49004009093` foi aprovado integralmente em debug/unit/lint/assemble, APK de instrumentação e emuladores Compose API 26/API 36. Marketing ADMIN está **implementado, integrado, testado e homologado por CI**.

O resultado não declara paridade administrativa integral nem homologação operacional: permanecem Billing/Checkout, busca/threads, escopos Owner/Reseller, staging/credenciais/storage/fila reais e playback privado real com `Range`/`206`. A PWA/iPhone foi preservada. Não foi criado APK/AAB de produção, não foi criada keystore substituta e não houve publicação na Play Store.
