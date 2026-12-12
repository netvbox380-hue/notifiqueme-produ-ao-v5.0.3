

## Atualização — teste de navegação de Agendamentos e DTOs de Logs/Segurança

Antes da integração dos DTOs de segurança foi preservado o checkpoint remoto `backup/main-pre-security-dtos-20261212`, apontando para `dd31ff478855e42f9f2559f9b4dd5c846bc43fa1`. O commit `dd31ff4` corrigiu somente a fixture instrumentada de Agendamentos para rolar até o item antes do clique (`performScrollTo().performClick()`); nenhuma lógica de produção foi alterada.

O commit `f34e3c0` integrou duas correções server-side. `tenant.listLogs` passou a usar projeção explícita, mantendo apenas campos funcionais, aplicando sanitização recursiva de JSON e redigindo formas textuais comuns de credenciais. `security.devices` deixou de devolver IP, criação e outros metadados não necessários; `security.events` passou a devolver somente ID, tipo e data. A autorização existente, o isolamento por tenant/administrador e os contratos funcionais foram preservados.

Foi adicionada `server/routers/tenant.listLogs.security.test.ts`, com teste unitário de redaction e suíte PostgreSQL condicionada a banco isolado para paginação, isolamento entre tenants/admins e ausência de segredos. `npm run check` e o teste unitário passaram localmente; a suíte PostgreSQL foi ignorada no sandbox por ausência de `NOTIFIQUEME_TEST_PG_URL`. O CI Android de `dd31ff4` está em execução e o CI geral de `f34e3c0` está enfileirado; portanto Agendamentos e os DTOs de segurança aguardam a evidência oficial correspondente antes de serem classificados como homologados.
