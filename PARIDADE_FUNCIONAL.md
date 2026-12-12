

## Atualização — Agendamentos, Logs e Segurança

O commit `dd31ff4` corrigiu a fixture instrumentada da navegação de Agendamentos com rolagem explícita antes do clique, sem mascarar falhas de produção. A implementação nativa continua aguardando o Android CI em API 26/API 36 e validação operacional das mutations, recorrência, timeline, executor, timezone e isolamento.

O commit `f34e3c0` endureceu os contratos administrativos: `tenant.listLogs` usa DTO explícito e sanitização de detalhes; `security.devices` não devolve IP/metadados internos desnecessários; `security.events` não devolve metadata arbitrária. O teste unitário passou localmente e a suíte PostgreSQL de isolamento está condicionada ao banco isolado do CI. Isso reduz exposição de dados, mas não equivale à paridade nativa das telas Logs e Segurança, que ainda precisam de implementação Android real e homologação.
