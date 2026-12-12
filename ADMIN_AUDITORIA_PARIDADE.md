

## Atualização — upload de logo pelo lifecycle real (2026-12-12)

A auditoria confirmou que `tenant.uploadLogo` é o único contrato ativo para logo: recebe `tenantId` opcional, nome, MIME permitido e base64; verifica perfil, escopo RESELLER, plano white-label e limite de 2 MB; grava via `storagePut` e atualiza `brandLogoFileKey`/`brandLogoUrl`. O commit `249bd69` integrou esse contrato ao editor Android de tenants de OWNER/RESELLER, sem criar endpoint, URL de storage ou bypass de autorização.

Evidências: Android CI `49015168284` e CI geral `49015168326` aprovados. Homologação operacional com storage configurado, contas reais e distribuição assinada permanece pendente.
