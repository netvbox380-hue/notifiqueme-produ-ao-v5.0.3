# Notifique-me — Relatório Final de Conclusão

**Repositório:** `netvbox380-hue/notifiqueme-produ-ao-v5.0.3` · **Branch:** `main`
**Data:** 12/12/2026 · **Escopo:** USER, ADMIN, OWNER/RESELLER, homologação e preparação de release Android, preservando a PWA e o iOS.

---

## 1. Sumário executivo

Esta etapa concluiu três frentes funcionais que estavam abertas e fechou o ciclo de evidências por CI:

1. **Busca global no Histórico/outbox** — antes o Histórico ADMIN filtrava apenas a página já carregada no Android e a PWA não tinha busca. Agora `notifications.list` aceita `search`, com escopo de tenant garantido no servidor, e as duas interfaces enviam o termo (debounce de 300 ms, mínimo de 2 caracteres) recarregando a partir da primeira página.
2. **Validações de tenant de revenda** — criação/edição de tenant e vencimento passaram a validar nome, slug (normalização única compartilhada) e data, com `CONFLICT`/`BAD_REQUEST` corretos e sem afrouxar o isolamento entre revendas.
3. **Homologação real de vídeo privado no Android** — o teste instrumentado agora reproduz um MP4 real dentro de uma janela real (Activity exclusiva de debug), usando o mesmo helper de produção `bindProtectedMedia`, e comprova cabeçalho `Authorization`, `Accept-Ranges`, `206` + `Content-Range` e avanço de posição por seek. O teste anterior não preparava a mídia porque um `VideoView` desanexado nunca cria `Surface` — falha real detectada e corrigida, não contornada.

Além disso: guardrails automatizados de configuração/assinatura do Mercado Pago, validação de compilação do variant **release** com inspeção do manifesto de produção mesclado (sem keystore e sem publicar nada) e estabilização de duas asserções Compose afetadas por uma corrida conhecida do próprio harness na API 36.

**Estado final dos workflows:** CI geral `49023081839` ✅ e Android CI `49023081792` ✅ (debug/lint/unit/assemble, instrumentação Compose nas APIs 26 e 36 com 55 testes cada, compilação release + manifesto).

**Bloqueios externos mantidos (não contornados):** keystore oficial ausente (AAB/APK de produção), credenciais de teste do Mercado Pago ausentes (homologação de checkout/webhook), ausência de modelo/contrato de threads (decisão de produto — proposta técnica na seção 9).

---

## 2. Método, ambiente e segurança de branch

Antes de qualquer alteração foram confirmados: branch `main`, HEAD local/remoto, árvore limpa (apenas artefatos não rastreados), checkpoints existentes e workflows recentes. Foi criado o checkpoint remoto **`backup/main-pre-final-conclusion-20261212` = `240cda919079ffaef4930c38b33867941b93454a`**, sem sobrescrever nenhum checkpoint anterior e sem `force push`, `reset` ou operação destrutiva.

Ambiente de execução: Manus Sandbox (Linux aarch64), Node 22, PostgreSQL 16 local (base `notifiqueme_ci`, schema por `npm run db:init`), JDK 17. Não há Android SDK nem Gradle no sandbox (aarch64 não executa `aapt2`), portanto **toda validação Android foi feita no GitHub Actions**, com emuladores reais (API 26 e 36) — não por simulação local.

Os testes PostgreSQL locais rodaram suíte a suíte (execução paralela gera deadlock de schema) com as variáveis `NODE_ENV=test`, `DATABASE_URL`/`NOTIFIQUE_TEST_PG_URL`, `SESSION_SECRET`, `JWT_SECRET`, `COOKIE_SECRET`.

---

## 3. Checkpoints e commits

| Item | SHA | Observação |
|---|---|---|
| Base da etapa | `240cda9` | HEAD de `main` no início |
| Checkpoint pré-alterações | `backup/main-pre-final-conclusion-20261212` = `240cda919079ffaef4930c38b33867941b93454a` | criado e enviado ao remoto |
| Checkpoint pós-conclusão | `backup/main-post-final-conclusion-20261212` | criado ao final, aponta para o HEAD final desta etapa |

Commits publicados em `main` nesta etapa:

| Commit | Título | Conteúdo |
|---|---|---|
| `6980c6f` | feat: add global outbox search across PWA and Android | `search` em `notifications.list` (ILIKE escapado + EXISTS de destinatários/grupos), correção de encoding JSONB, debounce na PWA e busca server-side no Android |
| `9ef7083` | fix: validate reseller tenant creation and expiry dates | `normalizeSlug` compartilhado, validação de nome/slug/data, `CONFLICT`/`BAD_REQUEST`, reativação por vencimento futuro |
| `c60bb65` | test(android): homologate private video playback over HTTP byte ranges | servidor HTTP loopback real, asset MP4 real, helper de produção extraído, cleartext restrito a 127.0.0.1/localhost em debug |
| `5ab753f` | test(billing): guard Mercado Pago config and webhook signature | falha explícita sem credenciais, webhook sem segredo recusado em produção, HMAC válido/adulterado |
| `c0dc082` | test(android): host protected video playback in a real window | Activity de homologação em `src/debug` + probe de estado |
| `c2204cb` | test(android): close playback scenario deterministically | ajuste de ciclo de vida do cenário |
| `be609fe` | test(android): launch playback host synchronously on the instrumentation thread | lançamento síncrono do host (elimina ambiguidade do harness) |
| `fd8f3fe` | ci(android): validate release compilation and merged production manifest | compila `compileReleaseKotlin` e inspeciona manifesto mesclado |
| `422604d` | ci(android): isolate debug Firebase client from the release variant check | impede que o `google-services.json` de debug dirija o variant release |
| `ab83887` | test(android): retry only the Compose snapshot race in inbox assertions | repetição restrita à exceção de harness, nunca a falhas de produto |
| `36e9779` | docs: record final conclusion evidence | atualização de `FINALIZACAO_PROGRESSO.md` |

---

## 4. Alterações técnicas em detalhe

### 4.1 Busca global do outbox (PWA + Android + backend)

- `server/routers/notifications.ts`: `notifications.list` aceita `search` (máx. 120 caracteres), com `ILIKE ... ESCAPE '\'` em título e conteúdo, `EXISTS` em usuários (nome, e-mail, `openId`) e em grupos via `jsonb_array_elements_text`. `total` respeita o filtro; o escopo de tenant é aplicado antes do filtro. A cláusula foi exportada (`notificationSearchClause`) para reutilização testada.
- `server/_core/jsonb.ts` (novo): `jsonbParam` grava JSON com `::text::jsonb` e `jsonbArrayExpr` normaliza linhas legadas gravadas como string JSON. Aplicado em `notifications.send`, `systemRouter` (agendados), `schedules.create/update` e `adminAlerts`.
- PWA (`client/src/pages/Notifications.tsx`): campo “Buscar em todo o histórico”, debounce de 300 ms, envia `search` quando o termo tem 2+ caracteres e volta à primeira página.
- Android: `NativeMessagesViewModel` ganhou `search(query)` que recarrega a página 0 com o termo; `MainActivity` expõe o campo via `LaunchedEffect` + `delay(300)`; o filtro local da página foi removido (o resultado agora é global e vem do servidor).

### 4.2 Validação de tenant de revenda

- `server/_core/slug.ts` (novo): `normalizeSlug` compartilhado por superadmin/tenant/reseller (minúsculas, sem acentos, hífens únicos, corte de hífens nas pontas).
- `reseller.createTenant`: nome com `trim` (1–255), slug normalizado, `CONFLICT` em duplicado e em violação `23505` de corrida, `BAD_REQUEST` para slug vazio; `updateTenant` exige nome não vazio; `setExpiryDate` valida data (`BAD_REQUEST`) e reativa o tenant quando o vencimento é futuro.
- Nenhuma permissão foi ampliada: o escopo do revendedor continua restrito aos próprios tenants.

### 4.3 Homologação real de vídeo privado no Android

O teste anterior criava um `VideoView` solto. Um `VideoView` só chama `MediaPlayer.prepareAsync` quando seu `SurfaceHolder` recebe `surfaceCreated`, o que exige uma janela — por isso o player nunca preparava e o teste falhava (confirmado pela ausência total de logs de `MediaPlayer`/`NuPlayer` no emulador).

Correção estrutural, sem enfraquecer a prova:

- `MediaPlaybackHostActivity` (em `app/src/debug`, **nunca presente no release**) hospeda o player e o vincula pelo helper de produção `bindProtectedMedia`, com o mesmo `Authorization` mantido em memória pelo cliente nativo.
- O teste sobe um servidor HTTP real em `127.0.0.1` que exige `Authorization`, anuncia `Accept-Ranges: bytes`, responde `206` + `Content-Range` e registra todos os acessos.
- O teste agora comprova: preparação dentro de janela real, duração decodificada > 0, estado `isPlaying`, avanço de posição por `seekTo`, **todas** as requisições do player com `Authorization` e zero requisições sem autorização; e, no mesmo recurso, requisição explícita `Range: bytes=100-199` devolvendo `206`, `Content-Range` exato, `Content-Length: 100` e bytes idênticos ao asset.
- A permissão de cleartext continua restrita a debug e apenas para `127.0.0.1`/`localhost` (`network_security_config_debug.xml`); o release mantém `usesCleartextTraffic="false"`.

### 4.4 Guardrails de billing (Mercado Pago)

`server/_core/mercadoPago.guard.test.ts` (3 testes) comprova que: `createPreference` lança erro mencionando `MERCADO_PAGO_ACCESS_TOKEN` quando não configurado (sem inventar checkout); webhook sem segredo em produção retorna `false`; o manifest HMAC calculado é aceito e um manifest adulterado é rejeitado. Nenhum pagamento foi simulado nem declarado como pago.

### 4.5 CI e release

- `ci.yml`: as suítes `notificationsSearch.postgres.test.ts` e `resellerScope.postgres.test.ts` entraram no job `PostgreSQL 18 schema bootstrap and idempotency`.
- `android-ci.yml`: novo passo compila `compileReleaseKotlin` + `processReleaseMainManifest`, verifica `package="work.notifique_me.twa"`, `versionCode="5"`, `versionName="5.0.0"` e **falha se a Activity de homologação vazar para o release**; publica o manifesto mesclado como artefato.

---

## 5. Testes: o que foi executado e resultado

### 5.1 Backend/Web (CI geral `49023081839`, commit `ab83887`)

| Etapa | Resultado |
|---|---|
| Typecheck, testes e build de produção | ✅ 19 arquivos de teste, **149 testes aprovados**; 65 ignorados (suítes PostgreSQL puladas nesse job, executadas no job dedicado); build Vite de produção OK |
| PostgreSQL 18 — 15 suítes | ✅ **64 testes aprovados**, incluindo rate-limit, refresh/autenticação nativa, instalações, fila e falha de agendamento, claims, isolamento de Inbox, composer/purge/entrega, **busca global**, **escopo owner/reseller**, usuários/grupos, reset de senha/revogação de sessão, acesso a mídia e recuperação de indisponibilidade |
| Local (sandbox, PostgreSQL 16) | ✅ `notificationsSearch.postgres.test.ts`, `resellerScope.postgres.test.ts` e `mercadoPago.guard.test.ts` aprovados antes do push |

Destaques de cobertura nova (testes negativos obrigatórios):

- Busca: título, conteúdo, destinatário, grupo, `%`/`_` tratados como literais, linha legada gravada como string JSON, paginação e **isolamento entre tenants**.
- Revenda: isolamento A/B, `FORBIDDEN` em update/expiry/delete/renew/createAdmin/updateAdmin/reset/deleteAdmin cruzados, `CONFLICT`/`BAD_REQUEST` de slug, normalização, `FORBIDDEN` de billing e de outbox para reseller, `FORBIDDEN` de superadmin para reseller/admin, `NOT_FOUND` cross-tenant para admin e visão global do owner.

### 5.2 Android (Android CI `49023081792`, commit `ab83887`)

| Job | Resultado |
|---|---|
| `android-debug` | ✅ unit, lint, assemble, APK de instrumentação, verificação de `applicationId` de debug, compilação release e manifesto de produção |
| `android-instrumentation-api-26` | ✅ **55 testes** Compose + mídia |
| `android-instrumentation-api-36` | ✅ **55 testes** Compose + mídia |

O teste de mídia é o que prova reprodução real: servidor HTTP loopback, `VideoView` em janela real, `206`/`Content-Range`, `Authorization` em todas as requisições e seek funcional. A repetição introduzida em duas asserções do inbox aplica-se **somente** à exceção `IllegalArgumentException: Detected multithreaded access to SnapshotStateObserver` (corrida do harness Compose, que também aparecia durante a montagem de mensagens de falha); qualquer `AssertionError` de produto falha imediatamente na primeira tentativa.

---

## 6. Evidências e artefatos

| Evidência | Valor |
|---|---|
| APK debug de validação | `notifique-me-5.0.0-debug.apk` — 12.462.888 bytes |
| SHA-256 do APK | `99ab9b6e52298c64b3d7ae24d67eff002903a4bed4701b0122c00140c1f88227` |
| Pacote/versão do APK debug | `work.notifique_me.twa.native.debug`, versionCode 5, versionName 5.0.0-debug, minSdk 26, targetSdk 36 |
| Permissões efetivas (debug) | INTERNET, ACCESS_NETWORK_STATE, POST_NOTIFICATIONS, WAKE_LOCK, RECEIVE_BOOT_COMPLETED, FOREGROUND_SERVICE, C2DM RECEIVE, permissão dinâmica do próprio pacote |
| Manifesto release mesclado | `package="work.notifique_me.twa"`, versionCode 5, versionName 5.0.0, minSdk 26, targetSdk 36, `usesCleartextTraffic="false"`, `allowBackup="false"` |
| SHA-256 do manifesto release | `7439915b834a85b1bcc1d69e567057a4ca7e1558a12bb754a0de881a853c443b` |
| Activity de homologação no release | **0 ocorrências** (verificado no CI e no artefato) |
| CI geral | https://github.com/netvbox380-hue/notifiqueme-produ-ao-v5.0.3/actions/runs/49023081839 |
| Android CI | https://github.com/netvbox380-hue/notifiqueme-produ-ao-v5.0.3/actions/runs/49023081792 |

O APK acima é o **artefato de validação** (debug, assinado pela chave de debug do runner). Ele não é, e não substitui, o APK/AAB de produção.

---

## 7. Situação por pilar

### USER (PWA como referência, Android nativo sem WebView)

- Inbox, detalhes, mídias privadas com `Range`/`206`/`Content-Range`, proteção cross-tenant, leitura/auto-leitura e anexos seguem cobertos por testes de servidor e de instrumentação; a reprodução de vídeo foi **comprovada em emulador real**, não apenas por teste de HTTP.
- A PWA foi preservada: a única mudança de cliente é o campo de busca no Histórico, e o build de produção continua aprovado. Nada foi movido para WebView nem desativado.
- Pendências declaradas (sem invenção de procedimento): remetente visível no cartão do usuário e anexos genéricos dependem de decisão de produto/contrato; recuperação de conta segue exatamente o fluxo existente (reset por e-mail), sem procedimentos inventados.

### ADMIN

- **Histórico/busca:** concluído e homologado (busca global no servidor, PWA e Android).
- **Threads/conversas agrupadas:** não implementadas — ver seção 9 (dependência real de modelo/contrato, com proposta técnica). Não foram simuladas com agrupamento por título, o que criaria semântica falsa.
- **Envio/fila/worker/créditos/anexos:** cobertos pelas suítes PostgreSQL de composer/purge/entrega, fila, falha de agendamento e claims; sem regressão nos jobs.
- **Agendamentos:** CRUD, recorrência (`none/hourly/daily/weekly/monthly/yearly`), reativação e timeline já existentes permanecem cobertos; a data é convertida do fuso local do dispositivo para instante UTC (`new Date("YYYY-MM-DDTHH:mm")`), tanto na PWA quanto no Android.
- **Logs/segurança:** redação, revogação e regeneração de chaves seguem cobertas por reset de senha/revogação de sessão e refresh nativo.
- **Billing/Mercado Pago:** implementação existente + guardrails novos; homologação ponta a ponta **bloqueada por credenciais** (seção 10).

### OWNER/RESELLER

- Gestão de tenants, admins, permissões e escopos: reforçada nesta etapa com validações e com a suíte de isolamento `resellerScope` (incluindo operações cruzadas negadas).
- Branding/logo: upload passa por `tenant.uploadLogo` com validação de MIME/tamanho e escopo server-side (admin no próprio tenant, reseller apenas dentro da revenda); nenhuma permissão financeira foi exposta a perfis sem autorização.
- Isolamento entre tenants e entre revendas: verificado por testes negativos no CI PostgreSQL 18.

---

## 8. Release Android

### O que foi executado

1. Conferência de configuração: `applicationId` de produção `work.notifique_me.twa`, `versionCode 5`, `versionName 5.0.0`, `minSdk 26`, `targetSdk 36`, `compileSdk 36`.
2. Permissões conferidas no manifesto mesclado de produção (lista da seção 6) — nenhuma permissão excessiva.
3. Compilação do variant **release** validada no CI, com manifesto mesclado inspecionado e verificação de que a Activity de homologação não vaza.
4. Assinatura: o build **falha deliberadamente** se `NOTIFIQUE_RELEASE_STORE_FILE`, `NOTIFIQUE_RELEASE_STORE_PASSWORD`, `NOTIFIQUE_RELEASE_KEY_ALIAS` e `NOTIFIQUE_RELEASE_KEY_PASSWORD` não estiverem completos juntos, para nunca gerar artefato não assinado silenciosamente.
5. APK debug de validação gerado, com SHA-256 registrado (seção 6).

### O que depende da keystore oficial (não executado, por bloqueio legítimo)

Não existe keystore oficial nem impressão digital neste ambiente, e é **proibido** criar ou substituir a chave de produção. Portanto **não foram gerados AAB nem APK de produção**, e nada foi publicado na Play Store.

Para concluir o release, com a keystore oficial disponível:

```bash
export NOTIFIQUE_RELEASE_STORE_FILE=/caminho/keystore.jks
export NOTIFIQUE_RELEASE_STORE_PASSWORD='...'
export NOTIFIQUE_RELEASE_KEY_ALIAS='...'
export NOTIFIQUE_RELEASE_KEY_PASSWORD='...'
cd android && gradle :app:bundleRelease :app:assembleRelease
# saídas: app/build/outputs/bundle/release/app-release.aab
#         app/build/outputs/apk/release/app-release.apk
keytool -list -v -keystore "$NOTIFIQUE_RELEASE_STORE_FILE" -alias "$NOTIFIQUE_RELEASE_KEY_ALIAS"
apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```

Conferir que a impressão digital (SHA-256) do certificado é a mesma registrada na Play Console; o `versionCode 5` deve ser maior que o do último artefato publicado na trilha. A publicação exige autorização expressa.

---

## 9. Pendência de produto: threads no Histórico

O banco não possui modelo de conversa e nenhuma procedure ativa expõe agrupamento; a PWA e o Android listam notificações isoladas. Agrupar por título ou por destinatário seria uma semântica inventada — poderia unir mensagens não relacionadas e vazar conteúdo entre conversas. Por isso a funcionalidade **não foi declarada concluída**.

Proposta técnica mínima (para aprovação de produto):

- `threads(id uuid pk, tenant_id int not null, subject varchar(255), created_by int, last_message_at timestamptz, status varchar(24))` com índice `(tenant_id, last_message_at desc)`.
- `notifications.thread_id uuid null` + `notifications.parent_id int null` (resposta), com FK e índice parcial.
- Contratos: `notifications.threads.list({ cursor })` (uma linha por thread, contagem de não lidas), `notifications.threads.get({ id })` (mensagens ordenadas, respeitando o mesmo escopo de `notifications.list`) e `notifications.reply({ threadId, content })` restrito a admin do tenant dono e ao usuário destinatário.
- Regras: toda leitura passa pelo mesmo `tenantScope` já usado em `notifications.list`; resposta de usuário só é aceita se ele for destinatário da notificação raiz; exclusão lógica por thread.
- Migração compatível: threads existentes são criadas apenas para novas mensagens; histórico antigo permanece como “sem thread”, sem backfill inventado.

Com o modelo aprovado, a implementação segue o mesmo padrão das demais fatias: router + suíte PostgreSQL de isolamento + telas PWA/Android + testes instrumentados.

---

## 10. Pendência externa: Mercado Pago

O código de checkout e webhook existe e está protegido por guardrails (falha explícita sem `MERCADO_PAGO_ACCESS_TOKEN`, recusa de webhook sem segredo em produção, HMAC verificado). A homologação ponta a ponta exige, obrigatoriamente:

- `MERCADO_PAGO_ACCESS_TOKEN` de uma conta de **teste** autorizada;
- segredo de assinatura do webhook correspondente;
- URL pública de callback (staging/túnel) para receber a notificação.

Sem esses itens, nenhum checkout foi aberto, nenhum pagamento foi simulado e nenhum status foi marcado como pago. O procedimento de validação, quando as credenciais existirem, é: criar preferência com valor mínimo, pagar com o usuário de teste do Mercado Pago, confirmar o recebimento do webhook com assinatura válida e verificar a transição de status no banco (nunca por “checkout aberto”).

---

## 11. Pendências remanescentes e riscos

| Item | Situação | Dependência |
|---|---|---|
| AAB/APK de produção assinados | Bloqueado | keystore oficial + impressão digital |
| Publicação na Play Store | Não executada (proibida sem autorização) | decisão do responsável |
| Homologação de billing ponta a ponta | Bloqueada | credenciais de teste do Mercado Pago |
| Threads do Histórico | Bloqueada | aprovação do modelo/contrato (seção 9) |
| Homologação operacional com storage/contas reais | Pendente | ambiente de staging autorizado |
| Remetente/anexos genéricos no cartão do usuário | Pendente | decisão de produto/contrato |
| Firebase/FCM | Estratégia preservada (configs por variant, ausentes no repositório) | secrets do projeto Firebase |

Riscos residuais: as asserções Compose do inbox continuam sensíveis à corrida do harness na API 36 (mitigada por repetição restrita e registrada); a instrumentação depende do emulador do GitHub Actions e pode apresentar variação de tempo, mas nunca é “aprovada” por retry de falha de produto.

---

## 12. Reprodução

```bash
# Web/backend
npm ci
npm run check
npx vitest run                      # 149 testes aprovados, 65 ignorados (PG)
# PostgreSQL (uma suíte por vez)
NODE_ENV=test DATABASE_URL=... NOTIFIQUE_TEST_PG_URL=... \
SESSION_SECRET=... JWT_SECRET=... COOKIE_SECRET=... \
npx vitest run server/routers/notificationsSearch.postgres.test.ts
npx vitest run server/routers/resellerScope.postgres.test.ts

# Android (CI)
gh workflow run "Notifique-me Android CI" --ref main
```

---

## 13. Conclusão

O trabalho solicitado foi executado e comprovado: busca global de outbox nos três níveis (servidor, PWA e Android) com isolamento testado; validações de tenant de revenda sem afrouxar escopo; reprodução real de vídeo privado em Android com `Authorization`, `Range` e `206`; guardrails de billing; validação de release com manifesto de produção limpo. Os workflows finais estão verdes nas duas plataformas, com checkpoints remotos antes e depois das alterações.

O que resta não é implementação pendente, e sim dependência externa ou decisão de produto: keystore oficial (artefatos de produção), credenciais de teste do Mercado Pago (billing ponta a ponta), aprovação do modelo de threads e homologação operacional com contas/storage reais. Nenhuma dessas pendências foi mascarada, simulada ou declarada concluída.

---

## 14. Etapa final — release assinado 7.0.0 (12/12/2026)

Esta seção complementa e substitui a seção 8: os artefatos de produção **foram gerados e verificados** com a keystore oficial fornecida pelo proprietário via GitHub Actions Secrets.

### 14.1 Estado preservado antes da alteração

| Item | Valor |
|---|---|
| HEAD/origin/main | `d0247be8d649feb6277ab94f8649ed17b2f9d42f` |
| Checkpoint de homologação | `backup/main-post-final-conclusion-20261212` = `d0247be8d649feb6277ab94f8649ed17b2f9d42f` |
| Checkpoint pré-release | `backup/main-pre-release-v7-20261212` = `d0247be8d649feb6277ab94f8649ed17b2f9d42f` (criado sem sobrescrever os anteriores) |

### 14.2 Alterações desta etapa (somente versionamento e CI)

- `android/app/build.gradle.kts`: `versionCode = 7` e `versionName = "7.0.0"` (a versão 6 está publicada; 7 é a próxima, e o nome comercial segue a mesma sequência).
- `.github/workflows/android-ci.yml`: verificação do manifesto release atualizada para versionCode 7 / versionName 7.0.0.
- `.github/workflows/android-release.yml` (novo): workflow manual de release que confere presença dos quatro Secrets sem imprimir valores, decodifica o keystore em `$RUNNER_TEMP` com permissão `600`, valida integridade/alias `android`, compara SHA-1/SHA-256 com a chave oficial, compila `assembleRelease` + `bundleRelease`, verifica assinatura/versão/pacote/manifesto, apaga o keystore ao final e publica os artefatos.
- Nenhuma funcionalidade homologada foi alterada; a integração Mercado Pago não foi tocada.

Commits: `7ce89b9` (versão 7.0.0 + workflow), `a9c41af` (escopo de `runner.temp`), `ccedea8` (comparação do digest do `apksigner`).

### 14.3 Assinatura — validação do certificado oficial

O keystore foi decodificado apenas no runner, nunca versionado nem impresso. Resultado da checagem:

| Verificação | Resultado |
|---|---|
| Alias `android` | presente |
| Integridade do keystore | OK (`keytool -list`) |
| Owner | `CN=fabio aquino, OU=notifiqueme, O=fabio aquino, C=br` |
| SHA-1 | `B5:1E:35:99:B6:88:AC:F9:45:C2:8E:EC:70:E7:FB:4F:12:D9:49:63` — confere |
| SHA-256 | `54:59:AA:99:E5:7F:27:21:8E:0D:CD:7A:2B:0F:AA:E2:8C:25:33:BE:C1:EE:16:D2:6F:BA:36:AA:EE:E9:35:E1` — confere |
| Keystore removido do runner | sim (`shred`/`rm`, verificado) |

### 14.4 Artefatos gerados (workflow `android-release.yml`, run `49039819060` ✅)

| Artefato | Tamanho | SHA-256 |
|---|---|---|
| `notifique-me-7.0.0-release.apk` | 8.684.121 bytes | `ee332ddda32d2457a2d7921e34f447d9e7529c09e8148b4c19562b40da8fb9eb` |
| `notifique-me-7.0.0-release.aab` | 8.285.107 bytes | `13bf3551bfb1f7874caada8589e424173e5c118961d25db6d4ece60222f804d9` |

### 14.5 Verificações executadas (CI e conferência independente)

- **APK:** `apksigner verify` → `Verifies`; esquema v2 ativo; 1 signatário; SHA-256 do certificado igual à chave oficial; `aapt dump badging` → `package: name='work.notifique_me.twa' versionCode='7' versionName='7.0.0'`; minSdk 26, targetSdk 36, compileSdk 36.
- **Manifesto:** `usesCleartextTraffic=false`, `allowBackup=false`, sem `MediaPlaybackHostActivity`; permissões apenas INTERNET, ACCESS_NETWORK_STATE, POST_NOTIFICATIONS, WAKE_LOCK, RECEIVE_BOOT_COMPLETED, FOREGROUND_SERVICE, C2DM RECEIVE e a permissão dinâmica do próprio pacote.
- **AAB:** `jarsigner -verify` → `jar verified.`; `keytool -printcert -jarfile` → SHA-1/SHA-256 oficiais; `bundletool validate` sem erros; `bundletool dump manifest` → versionCode 7, versionName 7.0.0, package `work.notifique_me.twa`.
- **Legibilidade:** APK e AAB baixados, hashes recalculados localmente e idênticos aos do CI.

### 14.6 Instalação e envio (sem publicação)

- APK para instalação manual: `adb install -r notifique-me-7.0.0-release.apk` (aparelho com “instalar de fontes desconhecidas” habilitado para o gerenciador de arquivos) ou cópia direta ao aparelho e toque no arquivo.
- AAB para a Play Console: upload manual do `.aab` na trilha desejada (produção só com autorização expressa). Nada foi publicado nesta etapa.

### 14.7 Verificações recomendadas em aparelhos Android (a cargo do proprietário)

1. Instalação limpa e atualização sobre a versão 6 (mesma assinatura).
2. Login, sessão persistente e logout; bloqueio/desbloqueio sem perder sessão.
3. Inbox: lista, detalhes, marcação de leitura, auto-leitura ao visualizar.
4. Imagem e vídeo privados: reprodução, pausa, seek e proteção contra acesso sem autenticação.
5. Anexos: download/abertura e rejeição de acesso cruzado entre tenants.
6. ADMIN: envio imediato, fila/entrega, créditos, agendamento (data/fuso/recorrência) e histórico com busca global.
7. OWNER/RESELLER: troca de tenant, admins, branding/logo e isolamento entre revendas.
8. Notificações: permissão POST_NOTIFICATIONS, comportamento com app aberto/fechado.
9. Verificação de que o APK instalado mostra versão 7.0.0 e package `work.notifique_me.twa`.

### 14.8 Pendências reais desta etapa

| Item | Situação |
|---|---|
| Homologação física em aparelhos | não executada aqui; será feita pelo proprietário |
| Publicação na Play Store | não executada (fora da autorização) |
| Config Firebase de release (`google-services.json`) | não existe secret de release no repositório; o build saiu com `FIREBASE_CONFIGURED=false`, coerente com `NATIVE_FCM_ENABLED=false` no backend. Se a versão publicada usar FCM, cadastrar `ANDROID_GOOGLE_SERVICES_JSON_RELEASE_BASE64` e reexecutar o workflow. |
| Mercado Pago | integração inalterada; homologação ponta a ponta segue dependente de credenciais de teste |

**Critério de conclusão atendido:** APK e AAB assinados com a chave oficial, `versionCode 7`, assinaturas verificadas por `apksigner`/`jarsigner`/`keytool`/`bundletool`.

---

## 15. Complemento — Firebase/FCM e origem oficial no Release 7.0.0 (13/12/2026)

### 15.1 Proteção e alterações

Antes desta configuração: `main` em `9493b47fd93a10ba3fa4e35c5985d2e6b4cc7abc`; checkpoint pré-configuração criado sem sobrescrever anteriores: `backup/main-pre-production-config-20261212` apontando para esse SHA. O checkpoint anterior `backup/main-post-release-7-20261212` permaneceu intacto em `67364b882a4b679df49242a8fe07458f294fe54b`.

Arquivos alterados nesta complementação: somente `.github/workflows/android-release.yml` e este relatório. O workflow passou a:

- usar a URL oficial `https://notifique-me.work` via `-PnotifiqueMeApiOrigin=https://notifique-me.work`;
- consumir o Secret existente `ANDROID_GOOGLE_SERVICES_JSON_BASE64` sem imprimir seu valor;
- aceitar a codificação Base64 corrigida pelo proprietário, remover apenas whitespace de empacotamento, decodificar no runner e validar o JSON;
- criar temporariamente `android/app/src/release/google-services.json`, aplicar o plugin Google Services à variante release e removê-lo mesmo em falha;
- confirmar os clientes `work.notifique_me.twa` e `work.notifique_me.twa.native.debug`, além de `project_info`, `api_key` e `appinvite_service`, sem imprimir identificadores sensíveis;
- verificar os outputs reais `processReleaseGoogleServices/values/values.xml` e `BuildConfig` da variante release.

O Secret havia sido inicialmente colocado como JSON puro; isso foi diagnosticado por `base64: invalid input`. O proprietário corrigiu o Secret para Base64. A execução seguinte validou ambos os clientes e concluiu com sucesso. Nenhum Secret foi substituído ou duplicado.

### 15.2 Evidências da variante Release

Workflow `android-release.yml`, run **`49045472720`** ✅:

- `Firebase JSON válido: projeto e clientes debug/produção presentes; dados sensíveis não foram impressos.`
- `FIREBASE_CONFIGURED = true` no `BuildConfig` release.
- `API_ORIGIN = "https://notifique-me.work"` no `BuildConfig` release.
- `Firebase Release: recursos gerados e FIREBASE_CONFIGURED=true.`
- package `work.notifique_me.twa`, versionCode 7, versionName 7.0.0.
- manifesto sem componentes de debug e com `usesCleartextTraffic=false`.
- certificado oficial novamente confirmado: SHA-1 `B5:1E:35:99:B6:88:AC:F9:45:C2:8E:EC:70:E7:FB:4F:12:D9:49:63`; SHA-256 `54:59:AA:99:E5:7F:27:21:8E:0D:CD:7A:2B:0F:AA:E2:8C:25:33:BE:C1:EE:16:D2:6F:BA:36:AA:EE:E9:35:E1`.
- o endpoint oficial respondeu HTTPS `200` durante a verificação, com Cloudflare/Express/Render na infraestrutura observada; o APK usa a origem indicada pelo proprietário, sem caminho `/api`.

### 15.3 Novos artefatos

| Artefato | Tamanho | SHA-256 |
|---|---:|---|
| `notifique-me-7.0.0-firebase-release.apk` | 8.687.093 bytes | `9f5c1e17418de5a9ee1b2ad5f15415438d1cd3d83c4f01254c67ce8548467d05` |
| `notifique-me-7.0.0-firebase-release.aab` | 8.285.448 bytes | `21fe7d0af1d55ef607f73afcbab2443b7d718792276008ba43362fccffe503b7` |

O APK foi verificado independentemente com `apksigner`: assinatura v2 válida, package `work.notifique_me.twa`, versionCode 7, versionName 7.0.0, minSdk 26, targetSdk 36, sem `MediaPlaybackHostActivity`. O AAB foi validado com `jarsigner`/`bundletool` no workflow; a assinatura oficial e os mesmos fingerprints foram confirmados.

### 15.4 Auditoria FCM: resultado e limites

O fluxo nativo foi inspecionado: `FirebaseMessagingService.onNewToken`, `FirebaseMessaging.getInstance().token`, WorkManager com trabalho único `native-fcm-token-rebind`, `NativeFcmTokenBinder`, autenticação/sessão, associação por `installationId`, criptografia AES-256-GCM do token no backend, hash do token e tratamento de renovação/falhas. Testes backend afetados: **3 arquivos, 10 testes aprovados** (`nativeFcmTransport`, `nativeFcmDispatch`, `nativeFcmVault`).

A política permanece intencionalmente segura e explícita: `NativeFcmTransportPolicy.ENABLED=false` no Android e o backend só envia quando `NATIVE_FCM_ENABLED=true`. O backend exige, além dessa flag, `NATIVE_FCM_PROJECT_ID`, `NATIVE_FCM_SERVICE_ACCOUNT_JSON` e `NATIVE_FCM_TOKEN_KEY`; não há evidência autorizada neste ambiente de que essas credenciais de produção estejam configuradas. Portanto, esta etapa comprova inicialização/configuração do Firebase no Release e o código de registro seguro, mas **não declara recebimento de notificações FCM homologado**. A validação de entrega real exige habilitar conscientemente o transporte no backend, conferir essas credenciais no ambiente de produção e realizar teste físico com conta/instalação autorizadas.

Não houve alteração de funcionalidades homologadas, Mercado Pago, histórico, vídeo, busca ou isolamento. Não houve publicação na Play Store. O APK/AAB abaixo são os novos artefatos com Firebase Release configurado e origem oficial.

---

## 16. Correção Android — upload, capacidade de entrega e aproximação visual (13/12/2026)

### 16.1 Preservação e commits

- SHA inicial desta etapa: `66b6407327fc0c4058b3601e9d491a16aa788274`.
- Checkpoint pré-alterações: `backup/main-pre-android-pwa-parity-upload-20261212`, apontando para o SHA inicial.
- Commit funcional: `02718b24f677056b2937d3c655b56b0c1f920ac6`.
- Correção de compilação: `f034ca421df3e3b9f40563192d8d9073bcd52968`.
- Não houve reset destrutivo, force push, alteração de package, troca de assinatura ou publicação na Play Store.

### 16.2 Causas identificadas e correções

A mensagem de entrega remota não era um falso erro de interface: o Android continha `NativeFcmTransportPolicy.ENABLED=false`, desligava o auto-init do Firebase e o backend devolvia `transportEnabled=false` fixo. Isso foi substituído por uma capacidade dinâmica e segura: o backend só informa `transportEnabled=true` quando a flag, a conta de serviço e o cofre de tokens estão disponíveis; o Android habilita o Firebase e agenda a sincronização apenas nesse caso. O registro continua funcionando mesmo quando o transporte não está configurado, mas informa corretamente que ele está indisponível no servidor.

A causa encontrada para parte das falhas de upload era o descarte silencioso de URIs Android cujo `ContentResolver.getType()` retornava nulo. O seletor passou a inferir o MIME pela extensão da URI, mantendo os tipos aceitos pelo contrato existente (imagens, vídeos e áudios). O fluxo nativo continua usando `createPutUrl`, PUT com os headers exigidos, `confirmPutUpload`, autenticação Bearer/sessão nativa e os mesmos endpoints da PWA; não foram criados endpoints duplicados nem removidas validações de tenant, tamanho, MIME ou ciclo de vida.

Arquivos funcionais alterados: `server/_core/nativeAuth.ts`, `server/_core/nativeFcmTransport.ts`, `android/app/src/main/java/work/notifique_me/nativeapp/auth/AuthViewModel.kt`, `NativeAuthApi.kt`, `NativeFcmTokenSyncWorker.kt`, `NativeAdminContent.kt`, `NativeNotificationSettings.kt`, `MainActivity.kt` e o teste Android correspondente.

### 16.3 Paridade visual

A identidade visual Android foi aproximada à PWA: preto como fundo, vermelho primário, superfícies/cartões escuros, cabeçalho com marca Notifique-me e hierarquia visual semelhante. A interface Android permanece uma implementação nativa Compose e **não é declarada idêntica à PWA/Web**. A sidebar/drawer, alguns formulários, diálogos, espaçamentos, ícones e navegação ainda possuem adaptações próprias do Android. Essa decisão foi mantida conforme orientação do proprietário; não houve ampliação do escopo para uma conversão pixel a pixel.

### 16.4 Validação

- `npm run check`: aprovado.
- Build PWA/servidor: aprovado.
- Testes diretamente relacionados: 4 arquivos, 25 testes aprovados (`nativeFcmTransport`, `nativeFcmDispatch`, `nativeFcmVault`, `upload.confirm`).
- Primeiro Android CI/Release após a alteração detectou referência de import ausente; corrigida no commit `f034ca4`.
- Android Release final `49052913877`: aprovado; Firebase Release, BuildConfig, assinatura, package, versão e artefatos validados.
- O Android SDK não estava disponível no Sandbox local; o CI GitHub provisionou SDK/Gradle e executou o build Release. A validação física em aparelho não foi afirmada.

### 16.5 Artefatos finais desta etapa

| Artefato | Tamanho | SHA-256 |
|---|---:|---|
| `notifique-me-7.0.0-android-parity-release.apk` | 8.687.093 bytes | `ad4cc140aa73d43bf4918ac23f69404dc15e4c816983b7b35b383468787461e7` |
| `notifique-me-7.0.0-android-parity-release.aab` | 8.287.233 bytes | `32dd872033c3820db8cf8f21575d6dbfddd7c96d22beb051261a20c2bcbbac10` |

O Release manteve package `work.notifique_me.twa`, versionCode `7`, versionName `7.0.0`, origem `https://notifique-me.work`, Firebase Release configurado e a assinatura oficial. A homologação física e o envio FCM real continuam dependentes da configuração autorizada do transporte no ambiente de produção e do teste pelo proprietário.


## 17. Complemento — paridade nativa PWA/Web e resultado final do CI (13/12/2026)

Esta etapa preservou a interface Android nativa em Kotlin/Jetpack Compose e adicionou um shell visual inspirado na PWA: tema preto/vermelho, tipografia monoespaciada para títulos, marca Notifique-me, sidebar responsiva para desktop, cabeçalho móvel, badges por perfil, navegação separada para USER, ADMIN, OWNER e RESELLER, e adaptação responsiva das métricas e ações de gestão. Não foi usado WebView ou TWA como substituição da interface.

O fluxo de upload Android existente foi preservado nos contratos reais (`upload.createPutUrl`, PUT com headers exigidos e `upload.confirmPutUpload`, com fallback base64 quando aplicável). Os testes automatizados de backend cobrem confirmação, integridade, MIME/tamanho, storage e isolamento; não foi declarada homologação operacional com storage de produção porque este ambiente não possui credenciais autorizadas de produção/staging.

### Evidência de validação

- SHA inicial desta etapa: `ec81fbfd6ae070fa9767fdae6fa656890e71e0e7`.
- Checkpoint pré-implementação: `backup/main-pre-native-parity-upload-20261213` apontando para o SHA inicial.
- Correções finais de Compose: `f5f14c8`, `cc54c98`, `bb5afca`, `3dfbcea` e `1edcfd0`.
- SHA de código validado pelo CI final: `1edcfd071ca07e0df5703b9e4350cd58a6a9c962`.
- SHA final de `main` após a documentação: `19852cbc7bea70977a8d6c7740d035d7ad539f3c`.
- PWA/backend: `npm run check` aprovado; `npm test` aprovado com 149 testes e 65 suítes PostgreSQL puladas por ausência de banco no ambiente local.
- Android CI final: workflow `49107497599`, concluído com sucesso no SHA `1edcfd071ca07e0df5703b9e4350cd58a6a9c962`.
- `android-debug`: aprovado, incluindo compile, testes unitários, lint, assemble debug, APK de instrumentação, verificação de application ID, compilação release e inspeção do manifesto `work.notifique_me.twa`, `versionCode 7`, `versionName 7.0.0`.
- `android-instrumentation-api-26`: aprovado com os 55 testes.
- `android-instrumentation-api-36`: aprovado com os 55 testes.
- `AuthContentTest.ownerManagementRendersStatsAndAdminEditAction`: aprovado nas APIs 26 e 36. A causa encontrada foi a posição das métricas no viewport após a navegação; a tela de gestão foi reordenada e as três métricas passaram a formar uma linha responsiva, mantendo `Editar admin` como ação única e nativa.

### Pendências reais

1. A homologação operacional autorizada de upload de imagem, vídeo e documento até storage/backend e disponibilidade no fluxo de envio continua pendente neste ambiente, pois faltam credenciais de produção/staging e não se deve inventá-las. Os testes locais validam os contratos e as políticas, mas não substituem a prova com storage real.
2. A entrega FCM real continua dependente das credenciais e da habilitação consciente do transporte no ambiente de produção, conforme documentado nas seções anteriores.
3. A equivalência visual foi implementada nos componentes nativos cobertos, mas não é declarada como equivalência pixel a pixel sem uma sessão visual comparativa em dispositivo autorizado.

Checkpoint remoto pós-conclusão: `backup/main-post-native-parity-upload-20261213-ci-green`, apontando para o SHA final de `main`. Não foi publicado na Play Store, não houve alteração de assinatura, package ou versionamento (`7.0.0`/`versionCode 7`) e não foi usado WebView/TWA como solução de interface.

## 18. Missão das três pendências — verificação e correção adicional (13/12/2026)

### A. Paridade visual Android/PWA

O estado visual nativo previamente implementado foi preservado: tema preto/vermelho, branding Notifique-me, navegação por perfil, sidebar/cabeçalho responsivos e gestão com métricas visíveis. A equivalência pixel a pixel continua **IMPLEMENTADA, MAS NÃO HOMOLOGADA**, pois não houve sessão comparativa autorizada com a mesma conta, dados e largura entre PWA e dispositivo Android.

### B. Upload Android

Na auditoria ponta a ponta foi encontrada uma divergência concreta fora do seletor de anexos de mensagens: o seletor de logo em `MainActivity.kt` rejeitava silenciosamente provedores Android que retornavam `ContentResolver.getType() == null`, embora a extensão permitisse inferir `image/png`, `image/jpeg` ou `image/webp`. A correção adicionou `resolveLogoMime`, com inferência restrita por extensão e preservação do limite de 2 MB, MIME permitido e contrato existente de upload.

Commit: `09da062ef415fc5e7b67f458543690487525f811` (`fix(android): infer logo MIME from document extension`). Arquivo alterado: `android/app/src/main/java/work/notifique_me/nativeapp/MainActivity.kt`.

O Android CI `49112406444` foi concluído com sucesso no commit `09da062`: compilação debug, lint, testes, APK de instrumentação, compilação release/manifesto e instrumentação API 26/API 36. Isso comprova a correção de compilação e regressão automatizada, mas não substitui a homologação operacional com storage autorizado.

O quadro permanece **IMPLEMENTADO, MAS NÃO HOMOLOGADO**: ainda faltam conta autorizada, arquivos reais, evidência do objeto no storage, confirmação persistida, integridade e disponibilidade posterior no fluxo de envio.

### C. FCM

O código Android mantém o registro, sincronização, renovação e armazenamento protegido do token. A auditoria confirmou que o ambiente desta sessão não possui `NATIVE_FCM_ENABLED`, `NATIVE_FCM_PROJECT_ID`, `NATIVE_FCM_SERVICE_ACCOUNT_JSON`, `NATIVE_FCM_TOKEN_KEY` nem `ANDROID_GOOGLE_SERVICES_JSON_BASE64` disponíveis como variáveis locais; nenhum valor foi impresso ou inventado. A habilitação efetiva exige configuração server-side autorizada e correspondência com o projeto Firebase Release.

O quadro permanece **BLOQUEADO POR CONFIGURAÇÃO OU ACESSO**. Não foi declarada entrega real porque não há evidência de mensagem aceita pelo Firebase e recebida em dispositivo de teste nos estados aberto, segundo plano e encerrado.

### Integridade e checkpoints desta missão

- HEAD inicial verificado: `7ff275dd3eabf43d7068f906d9c3c83e2dce3db9`.
- Checkpoint pré-alteração: `backup/main-pre-3-pendencias-20261213`, apontando para esse SHA.
- Correção publicada: `09da062ef415fc5e7b67f458543690487525f811`.
- Checkpoint pós-correção: `backup/main-post-3-pendencias-20261213`, apontando para `5ed2039dfed12b686745a80f839a1672d52e2ee2`, sem sobrescrever checkpoints anteriores.
- Package `work.notifique_me.twa`, `versionCode 7`, `versionName 7.0.0`, assinatura oficial, origem oficial, PWA e compatibilidade iOS foram preservados.

## 19. Geração oficial dos artefatos Release 7.0.0 (13/12/2026)

### Ponto de partida e workflow

- Commit utilizado: `3f5c71068d47f4c0a025e3d2b6dff6eabc5f26b2` (`main`), posterior apenas documentalmente ao checkpoint `backup/main-post-3-pendencias-20261213` (`5ed2039dfed12b686745a80f839a1672d52e2ee2`); nenhum código funcional foi alterado após o checkpoint.
- Workflow oficial: [Notifique-me Android Release 49114346326](https://github.com/netvbox380-hue/notifiqueme-produ-ao-v5.0.3/actions/runs/49114346326), disparado manualmente em `main`.
- Resultado: **success**. O workflow confirmou secrets de assinatura presentes sem imprimir valores, decodificou e validou o keystore oficial, validou Firebase Release, compilou APK/AAB, verificou assinatura/manifesto e removeu keystore e arquivos Firebase temporários do runner.
- O workflow `49113015542` anteriormente cancelado era o **Notifique-me CI**, não o release. Seu cancelamento foi causado por `cancel-in-progress: true` no grupo `notifiqueme-ci-refs/heads/main`, quando o commit documental seguinte iniciou uma nova execução. Não houve falha de assinatura ou de compilação de release.

### APK Release

- Nome: `notifique-me-7.0.0-release.apk`.
- Tamanho: `8.703.477 bytes`.
- SHA-256: `27bd1858c32220fa2ffa16139ebccd08de630fad9d7824ba66c2f4c84ed5c91f`.
- Assinatura: `apksigner verify` aprovado; v2 `true`, 1 signatário.
- Certificado SHA-1: `B5:1E:35:99:B6:88:AC:F9:45:C2:8E:EC:70:E7:FB:4F:12:D9:49:63`.
- Certificado SHA-256: `54:59:AA:99:E5:7F:27:21:8E:0D:CD:7A:2B:0F:AA:E2:8C:25:33:BE:C1:EE:16:D2:6F:BA:36:AA:EE:E9:35:E1`.
- Package/versão: `work.notifique_me.twa`, versionCode `7`, versionName `7.0.0`.
- SDK: min `26`, target `36`; origem oficial `https://notifique-me.work` validada no BuildConfig Release.
- [Download direto do APK](https://github.com/netvbox380-hue/notifiqueme-produ-ao-v5.0.3/releases/download/untagged-f2b92a9f2b0ce21b099c/notifique-me-7.0.0-release.apk).

### AAB Release

- Nome: `notifique-me-7.0.0-release.aab`.
- Tamanho: `8.299.889 bytes`.
- SHA-256: `2d8a2d914b3e8cb8b711876baae2b14eaa079eb3f70f8477c7a7e5f9990cff18`.
- Assinatura: `jarsigner -verify` aprovado (`jar verified.`); certificado oficial confirmado.
- Estrutura: `BundleConfig.pb` e `base/manifest/AndroidManifest.xml` presentes; `unzip -t` sem erros.
- Package/versão: `work.notifique_me.twa`, versionCode `7`, versionName `7.0.0`.
- [Download direto do AAB](https://github.com/netvbox380-hue/notifiqueme-produ-ao-v5.0.3/releases/download/untagged-f2b92a9f2b0ce21b099c/notifique-me-7.0.0-release.aab).

Os arquivos também permanecem disponíveis no [GitHub Draft Release](https://github.com/netvbox380-hue/notifiqueme-produ-ao-v5.0.3/releases/tag/untagged-f2b92a9f2b0ce21b099c), que não foi publicado na Google Play Store. A geração e validação dos artefatos não homologam FCM, upload/storage ou paridade visual pixel a pixel em aparelhos reais; essas pendências continuam separadas.
