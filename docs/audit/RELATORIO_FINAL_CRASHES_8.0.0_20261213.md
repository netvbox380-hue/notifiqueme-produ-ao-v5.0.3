# Relatório final — correção do fechamento inesperado, Nova mensagem, mídias e paridade visual (8.0.0)

Data: 13/12/2026 · Repositório: `netvbox380-hue/notifiqueme-produ-ao-v5.0.3` · Branch: `main`
Aplicativo Android: nativo Kotlin/Compose (`work.notifique_me.twa`) · PWA: mantida funcionando e instalável no iPhone.

Escopo de evidência: testes automatizados (unitários Android/Robolectric, instrumentados em emulador API 26 e API 36, PWA/Vitest, backend/Vitest, lint) e validação manual da PWA na sessão pessoal do navegador do usuário. **Não houve homologação em aparelho físico** — ver item 17.

---

## 1. HEAD inicial e final

| Momento | SHA | Observação |
|---|---|---|
| Inicial | `12d5b1b` | HEAD ao iniciar a missão, `main` sincronizado com `origin` |
| Código final | `e4215f5` | `e4215f5a6ea8a6882cf225c4ada2ba151cf4c70a`, enviado para `origin/main` |
| HEAD final do repositório | `0c81c61` | `0c81c610e4f390904c004157ecc39d265e3be816`, inclui este relatório |

## 2. Checkpoint remoto

- Branch: `backup/main-pre-crash-fixes-20261213`
- SHA: `12d5b1b` (mesmo ponto do HEAD inicial)
- Nenhum force push foi feito; histórico preservado (fast-forward apenas).

## 3. Commits realizados

| SHA | Título | Conteúdo |
|---|---|---|
| `ed9b26c` | fix(android): stop the nested-scroll crash on Security and Marketing | Remoção do scroll aninhado, smoke test de layout (54 casos), `.gitignore`, versionCode 8 / 8.0.0 |
| `14d43d0` | feat(android): owner-aware composer and PWA-like Super Admin layout | "Nova mensagem" para owner, Super Admin no visual da PWA |
| `9aa65d3` | fix(server): honor MY_AWS_S3_ENDPOINT for S3-compatible providers | Endpoint S3 personalizado + `forcePathStyle` + testes |
| `adacaab` | fix(ci): expect versionCode 8 / 8.0.0 and compose Security inside PwaPage | Workflows de CI/release alinhados à versão 8; teste instrumentado de Segurança composto dentro do `PwaPage` |
| `e4215f5` | fix(android): run Robolectric offline from Gradle-resolved android-all jars | Robolectric passa a resolver o runtime Android pelo Gradle e roda offline (a rede do runner bloqueava o download em tempo de teste) |

## 4. Arquivos modificados (`git diff --stat 12d5b1b..e4215f5`)

```
.github/workflows/android-ci.yml                    |   4 +-
.github/workflows/android-release.yml               |   2 +-
.gitignore                                          |   9 +
android/app/build.gradle.kts                        |  38 ++-
.../nativeapp/AuthContentTest.kt                    |  30 ++-
.../nativeapp/MainActivity.kt                       | 262 +++++++++++++++-----
.../nativeapp/NativeAdminContent.kt                 |  18 +-
.../nativeapp/NativeMarketingContent.kt             |   3 +-
.../nativeapp/NativePages.kt                        |  13 +-
.../nativeapp/NativeSecurityContent.kt              |  10 +-
.../nativeapp/auth/NativeAdminViewModel.kt          |  62 ++++-
.../nativeapp/auth/NativeManagementViewModel.kt     |   6 +
.../nativeapp/NativePageLayoutSmokeTest.kt          | 270 +++++++++++++++++++++
docs/audit/SESSION_NOTES_20261213_PART3.md          |  65 +++++
server/storage.s3.test.ts                           |  21 ++
server/storage.ts                                   |  12 +
16 files changed, 717 insertions(+), 108 deletions(-)
```

## 5. Problemas encontrados

1. **Fechamento inesperado do app** ao abrir Segurança e Central de Marketing em qualquer perfil.
2. **"Nova mensagem" não funcionava para o owner** — o compositor ficava em "Carregando destinatários…".
3. **Super Admin com layout diferente da PWA** (linhas de texto corrido em vez de cards; scroll aninhado de 520 dp).
4. **Uploads de mídia** com risco de falha quando o bucket é S3-compatível fora da AWS, porque o endpoint personalizado era ignorado.
5. **CI vermelho**: workflows ainda exigiam versionCode 7 / versionName 7.0.0; testes Robolectric falhavam na rede do runner; teste instrumentado de Segurança usava `performScrollTo` sem contêiner rolável.

## 6. Causas identificadas

1. **Crash**: `NativeSecurityContent` e `NativeMarketingContent` tinham `Modifier.verticalScroll` interno e eram renderizados dentro do `PwaPage`, que já rola. O Compose mede filho rolável com altura infinita dentro de pai rolável → `IllegalStateException: Vertically scrollable component was measured with an infinity maximum height constraints`. Reproduzido localmente com Robolectric em modo LEGACY antes da correção.
2. **Nova mensagem**: `NativeAdminViewModel` só carregava destinatários no modo admin (`superadmin.listAdmins` sem tenant); o owner caía no estado de carregamento permanente. Faltava o modo owner no view model e o carregamento do compositor para esse perfil em `MainActivity`.
3. **Visual do Super Admin**: a página empilhava texto e usava um bloco com `verticalScroll` de 520 dp, além de não exibir plano, status e vencimento como a PWA.
4. **S3**: `server/storage.ts` criava o cliente apenas com `region`, ignorando `MY_AWS_S3_ENDPOINT`; provedores S3-compatíveis (ex.: MinIO, R2, Wasabi) exigem endpoint e path-style.
5. **CI**: valores fixos de versão nos workflows e dependência de download externo em tempo de execução (Robolectric) ou de contêiner rolável implícito (teste instrumentado).

## 7. Correções implementadas

- **Scroll**: removido o scroll interno das duas telas; a rolagem fica só no `PwaPage` (shell único). O diálogo de Marketing mantém scroll limitado, que é correto por ser janela modal.
- **Smoke test de layout**: `NativePageLayoutSmokeTest` cobre 54 combinações página × perfil × largura (admin 12 páginas, owner 12, revendedor 2, usuário 1, em 320 dp e 1024 dp), falhando se qualquer tela voltar a aninhar scroll.
- **Nova mensagem**: `NativeAdminViewModel.refresh(tenantId)` ganhou modo owner (`superadmin.listAdmins` filtrado por tenant, `superadmin.listGroupsByTenant`, `notifications.send` com `tenantId` + `audience = "admins"`, `upload.createPutUrl`/`upload` com `tenantId`). `MainActivity` carrega o compositor para owner; a página Mensagens tem seletor de tenant e o rótulo "Admins" no lugar de "Grupos".
- **Super Admin**: cards de estatística em 3 colunas com ícones, cabeçalho "GERENCIAMENTO DE LICENÇAS", `NativeTenantCard` (ícone, nome, slug monoespaçado, badges de plano/status, vencimento dd/MM/yyyy, ações) e `NativeAdminCard` com "Editar admin" por linha, seguindo o visual da PWA.
- **S3**: `MY_AWS_S3_ENDPOINT` passa a definir `endpoint` e `forcePathStyle: true`; log informa `customEndpoint`. Dois testes novos cobrem endpoint padrão e personalizado.
- **Versão**: versionCode 8 / versionName 8.0.0 (versionCode 7 já publicado, não reutilizado).
- **CI**: workflows atualizados para 8/8.0.0; Robolectric roda offline com jars resolvidos pelo Gradle (uma configuração por SDK, 34 e 35, para não colapsar em conflito de versão); teste instrumentado de Segurança composto dentro do `PwaPage`.

## 8. Auditoria global de navegação

- 54 casos de layout executados localmente (Robolectric) sem crash: todas as páginas de admin, owner, revendedor e usuário nas larguras 320 dp e 1024 dp.
- 57 testes instrumentados em emulador, executados nas APIs 26 e 36: navegação entre abas, Segurança, Marketing, Conversas, compositor, histórico, logs, assinatura, grupos e usuários — **0 falhas** em ambas.
- Auditoria manual da PWA na sessão pessoal do navegador do usuário: Super Admin com contadores 3/193/96 e cards de clientes; Conversas do owner com busca, seletor de tenant, "Apagar enviadas" e "Enviar mensagem"; diálogo "Nova mensagem" com Modelos/Destinatários/Título/Mensagem/anexo.
- Nenhuma rota, botão ou funcionalidade foi removida, ocultada ou redirecionada para tela vazia.

## 9. Resultado por perfil administrativo

| Perfil | Navegação | Segurança | Marketing | Conversas / Nova mensagem |
|---|---|---|---|---|
| Super Admin | OK (12 páginas × 2 larguras) | OK | OK | OK (seletor de tenant) |
| Owner | OK (12 páginas × 2 larguras) | OK | OK | OK — compositor carrega admins do tenant e envia com `tenantId` + `audience = "admins"` |
| Admin | OK (12 páginas × 2 larguras) | OK | OK | OK — compositor com grupos e destinatários |
| Revendedor | OK (2 páginas × 2 larguras) | — | — | — |
| Usuário | OK (1 página × 2 larguras) | — | — | — |

Matriz de permissões existente foi preservada: nenhum perfil ganhou acesso novo; o owner continua com a mesma paridade da PWA, conforme decisão do usuário ("3) Manter como na PWA").

## 10. Segurança e Central de Marketing

- Ambas abrem sem encerrar o app em todos os perfis, nas duas larguras testadas e nos emuladores API 26/36.
- Segurança: chave efêmera exibida e ocultável, revogação de aparelho e "Revogar todos" com confirmação — teste instrumentado passa nas duas APIs.
- Marketing: modelos, destinatários e envio continuam funcionando; o diálogo mantém seu scroll próprio limitado.

## 11. Conversas e Nova mensagem

- Conversas do owner e do admin abrem com busca e listagem.
- "Nova mensagem" deixou de ficar em "Carregando destinatários…": o owner vê os admins do tenant selecionado e envia com `tenantId` e `audience = "admins"`; o admin mantém destinatários e grupos.
- O backend continua exigindo `tenantId` do owner e validando anexos (`assertAttachmentPolicy` / `confirmAuthorizedUploadBatch`), sem alteração de contrato.

## 12. Testes de upload de mídias

- Android: o fluxo `upload.createPutUrl` → PUT direto no storage → `confirmPutUpload` → envio da notificação com anexo está coberto pelos testes instrumentados do compositor (anexo, remoção e envio).
- Backend: `upload.ts` restringe tipos permitidos a imagem/vídeo/áudio e exige `tenantId` do owner; os testes de contrato S3 verificam URL pré-assinada privada vinculada à chave e ao MIME, pré-condição create-only, GET assinado de curta duração, escrita dos bytes exatos, leitura do tamanho/MIME reais, propagação de 404 e exclusão apenas da chave pedida.
- Limitação: não houve upload real contra um bucket de produção (sem credenciais nesta sessão); a validação é de contrato com SDK mockado.

## 13. Integração S3/AWS/Render

- `server/storage.ts` agora respeita `MY_AWS_S3_ENDPOINT` (endpoint + `forcePathStyle`), mantendo o comportamento padrão AWS quando a variável não existe.
- 12 testes de contrato S3 passam, incluindo os dois novos (endpoint padrão e personalizado).
- Variáveis do Render envolvidas (apenas nomes e finalidade; nenhum valor registrado):
  - `MY_AWS_S3_ENDPOINT` — endpoint do provedor S3-compatível (vazio para AWS padrão).
  - `MY_AWS_S3_REGION` — região usada na assinatura SigV4.
  - `MY_AWS_S3_BUCKET` — bucket privado de mídias.
  - `MY_AWS_ACCESS_KEY_ID` / `MY_AWS_SECRET_ACCESS_KEY` — credenciais de acesso ao bucket.
- Nenhuma variável de produção foi alterada por esta missão.

## 14. Testes Android

- Unitários (Robolectric): **151 testes, 0 falhas, 0 erros** (`tests=151 skipped=0 failures=0 errors=0`), incluindo os 54 casos de layout.
- Lint: **0 erros**, 26 avisos.
- Instrumentados em emulador: **57 testes × 2 APIs (26 e 36), 0 falhas** (`tests="57" failures="0" errors="0"`).
- CI: run **49184518400** (`Notifique-me Android CI`) verde nos três jobs: `android-debug`, `android-instrumentation-api-26`, `android-instrumentation-api-36`.

## 15. Testes PWA

- `tsc`: sem erros.
- Vitest: **151 passaram, 65 ignorados** (os ignorados exigem Postgres/ambiente externo).
- Build de produção: concluído.
- CI: run **49184518499** (`Notifique-me CI`) verde no commit final `e4215f5`.
- Validação manual na sessão pessoal do navegador: Super Admin com 3/193/96 e cards; Conversas e "Nova mensagem" do owner com admins do tenant "teste meu" (fabio neto, fabio_neto) e sem a opção "Grupos".

## 16. Testes de backend

- Vitest: **46 passaram, 4 ignorados** (os ignorados dependem de Postgres, indisponível nesta sessão).
- Inclui 12 testes de contrato S3 e os testes de política de anexos/notificações.

## 17. Pendências e limitações

1. **Homologação em aparelho físico não executada.** Toda a validação foi automatizada (Robolectric e emuladores API 26/36) ou manual na PWA. Não é possível afirmar homologação em dispositivo real.
2. **Testes de backend que exigem Postgres** ficaram ignorados (4) por falta de banco nesta sessão.
3. **Upload real em bucket de produção** não foi exercitado (sem credenciais); coberto por testes de contrato.
4. **Publicação na Play Store** não foi feita — o AAB está gerado e validado, aguardando autorização expressa.
5. APK assinado apenas com esquema v2 (v1 ausente), o que é válido para minSdk 26 e aceito pelo Google Play.
6. O navegador pessoal do usuário oscilou entre disponível e offline durante a sessão; as validações manuais foram feitas quando estava online.

## 18. Versão e versionCode gerados

- `versionCode = 8`, `versionName = 8.0.0` (não reutiliza o 7 já publicado).
- `applicationId = work.notifique_me.twa`, `minSdk 26`, `targetSdk 36`, `compileSdk 36`.
- Assinatura: alias `android`, certificado `CN=fabio aquino, OU=notifiqueme, O=fabio aquino, C=br`.
  - SHA-1: `B5:1E:35:99:B6:88:AC:F9:45:C2:8E:EC:70:E7:FB:4F:12:D9:49:63`
  - SHA-256: `54:59:AA:99:E5:7F:27:21:8E:0D:CD:7A:2B:0F:AA:E2:8C:25:33:BE:C1:EE:16:D2:6F:BA:36:AA:EE:E9:35:E1`
- `apksigner verify`: **Verifies** (v2), 1 signer, certificado acima; `jarsigner -verify` no AAB: **jar verified**.

## 19. SHA-256 do APK e AAB

```
c9ca1ee60a0a3b9fd626a028c1a8f884ede96311f53076240e113707210d7c62  notifique-me-8.0.0-release.apk
5bc2561c7c2b517062dbbf25f9fc43ece0c15c1a9714140dace89ab4449371fe  notifique-me-8.0.0-release.aab
```

## 20. Links diretos

- Release no GitHub (run 49188527137, artefato `notifique-me-release-7`): <https://github.com/netvbox380-hue/notifiqueme-produ-ao-v5.0.3/actions/runs/49188527137>
- APK: <https://files.manuscdn.com/user_upload_by_module/session_file/310519664148328216/KCmHHLBkcABekHhr.apk>
- AAB: <https://files.manuscdn.com/user_upload_by_module/session_file/310519664148328216/YIETbfquPMmFMGRm.aab>
- SHA-256 (arquivo): <https://files.manuscdn.com/user_upload_by_module/session_file/310519664148328216/UxUCJxFXYxaAxsjn.txt>
- Android CI (verde): <https://github.com/netvbox380-hue/notifiqueme-produ-ao-v5.0.3/actions/runs/49184518400>
- PWA CI (verde): <https://github.com/netvbox380-hue/notifiqueme-produ-ao-v5.0.3/actions/runs/49184518499>
