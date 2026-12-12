

## Atualização — upload real de logo OWNER/RESELLER (2026-12-12)

O commit `249bd69` adicionou ao editor nativo de tenants o upload por arquivo para OWNER e RESELLER. O Android usa o seletor nativo, aceita somente PNG/JPEG/WebP, limita o arquivo a 2 MB e envia base64 ao procedure existente `tenant.uploadLogo` com `tenantId`, `filename` e `mimeType`. O backend continua responsável por autorização, escopo da revenda, plano white-label, gravação no storage, `brandLogoFileKey` e URL estável `/api/tenant-logo/:tenantId`; a PWA não foi alterada.

Android CI `49015168284` e CI geral `49015168326` passaram integralmente. Estado: **upload integrado e validado por CI**; falta homologação operacional contra storage e contas reais/staging.
