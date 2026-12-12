

## Atualização — homologação PostgreSQL do compositor ADMIN

Foi criada a suíte `server/routers/notificationsSend.postgres.test.ts` e integrada ao job PostgreSQL do workflow. Ela usa admins autenticados por `trusted_devices`, dois tenants, grupos e destinatários reais do banco isolado; valida `notifications.send` com `feedbackSegment`, anexo autorizado, `imageUrl`/`attachmentFileKeys`, consumo de dois créditos, vínculo do arquivo, dois deliveries, processamento durável para `delivered`, job `dispatch_notification` e rejeição `FORBIDDEN` ao tentar usar grupo de outro tenant.

A primeira execução revelou e corrigiu somente problemas da fixture: ausência de cookie de dispositivo confiável, falta de `imageUrl` no payload de teste e expectativa incorreta de `BAD_REQUEST` em uma negativa que o contrato rejeita com `FORBIDDEN`. O CI geral `48972501030` passou integralmente, incluindo a nova suíte, typecheck, testes, build e todas as regressões PostgreSQL. O Android CI manual `48971620185` também passou em debug/unit/lint/assemble e instrumentação API 26/API 36 no mesmo estado de produção.

Esta evidência confirma o caminho backend e a distinção operacional: `notifications.send` aceita e enfileira; o worker pode processar a Inbox para `delivered`; isso não é uma alegação de push remoto instantâneo. A homologação Android nativa contra staging/serviço implantado com credenciais autorizadas e armazenamento real continua pendente. FCM permanece desativado e nenhuma distribuição foi realizada.
