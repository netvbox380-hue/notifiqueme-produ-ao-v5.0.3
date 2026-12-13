# Notas — missão 2 (auditoria global, crashes, mídia, S3) — 13/12/2026

## Estado
- HEAD inicial e atual: 12d5b1b9f1483197e5aebbf6b8d62c41d3b524dc (main, limpo).
- Checkpoint criado: backup/main-pre-crash-fixes-20261213 = 12d5b1b.
- Checkpoints antigos: backup/main-pre-owner-conversations-20261213 (b4d4d1c), backup/main-post-owner-conversations-20261213 (12d5b1b).

## Causa raiz do crash (Segurança e Central de Marketing)
Reproduzido localmente com Robolectric LEGACY:
`IllegalStateException: Vertically scrollable component was measured with an infinity maximum height constraints`
NativeSecurityContent e NativeMarketingContent declaravam `verticalScroll` dentro de `PwaPage` (já scrollable).
Corrigido removendo o scroll interno. Teste: NativePageLayoutSmokeTest (54 casos: 4 perfis x páginas x 320/1024dp) — todos passam.
Para o Robolectric foi necessário readicionar ao build.gradle.kts: robolectric 4.14.1, androidx.test.ext:junit,
compose bom e ui-test-junit4 (testImplementation).

## Outros scrolls verificados (ok)
NativeSchedulesContent:136/163 (dialogs), NativeMarketingContent:163 (dialog), NativeAdminContent:487/562/589 (dialogs),
NativeLogsContent:152 (item), NativeConversationsContent:451 (painel em PwaFillPage), NativePages:681 (dashboard),
NativePwaFrame:185 (drawer).

## Correções aplicadas nesta missão (pendentes de commit)
1. Crash: scrolls aninhados removidos em NativeSecurityContent.kt / NativeMarketingContent.kt.
2. Nova mensagem: NativeAdminViewModel ganhou modo OWNER (refresh(tenantId)): carrega superadmin.listAdmins
   filtrado pelo tenant + superadmin.listGroupsByTenant; envia notifications.send com tenantId + audience "admins";
   upload.createPutUrl/upload com tenantId. MainActivity carrega o compositor para owner; página Mensagens
   ganhou seletor de tenant (paridade PWA Notifications.tsx) e esconde "Grupos" para owner ("Admins").
3. Super Admin visual: removido Column(heightIn(520).verticalScroll) aninhado; cards de estatística em 3 colunas
   com ícones, cabeçalho "GERENCIAMENTO DE LICENÇAS", cards de cliente (ícone, nome, slug mono, badges plano/status,
   vencimento dd/MM/yyyy, ações Renovar/Vencimento/Editar/Remover), cards de admin com "Editar admin" por linha.
   NativeManagementRow ganhou plan/status/expiresAt.
4. S3: server/storage.ts agora usa MY_AWS_S3_ENDPOINT (endpoint + forcePathStyle quando definido) e loga
   customEndpoint. Testes novos em storage.s3.test.ts (12 passam).
5. Versão: versionCode 8 / versionName 8.0.0.

## Evidências PWA (sessão pessoal do usuário, My Browser)
- Super Admin (owner): stats 3/193/96, cards de cliente com badges ENTERPRISE/BASIC, vencimentos, ações.
- Conversas owner: busca, combobox de tenant, "Apagar enviadas", "Enviar mensagem"; /messages abre diálogo
  "Nova mensagem" com Modelos, Destinatários, Título, Mensagem, anexo e FAB de envio.
- Destinatários do owner = "Todos" ou "Admins específicos" (sem Grupos), listando só admins do tenant
  selecionado (teste meu → fabio neto, fabio_neto).
- Decisão do usuário (19:02): manter paridade com a PWA (não restringir o owner além dela).

## Testes executados
- Android unit: 151 testes, 0 falhas (inclui smoke 54). Lint: 0 erros, 26 avisos.
- Backend vitest: storage.s3 12/12; notifications/upload/tenant security 46 passam, 4 skipped (Postgres sem DB local).

## Pendências
- Commit, push, CI (android-debug + instrumentação API 26/36), release workflow, baixar APK/AAB, validar assinatura
  (apksigner/aapt, SHA-256) e relatório final com 20 itens.

## Commits e CI (13/12 ~19:20)
- ed9b26c fix(android): nested-scroll crash + smoke test + .gitignore (versionCode 8/8.0.0 entrou aqui)
- 14d43d0 feat(android): owner-aware composer + Super Admin layout
- 9aa65d3 fix(server): MY_AWS_S3_ENDPOINT
- Push main: 12d5b1b..9aa65d3.
- PWA CI (49171642368): success.
- Android CI (49171642359): failed (3 jobs):
  1) android-debug: workflow ainda exigia versionCode 7/versionName 7.0.0 no manifesto release -> corrigido para 8/8.0.0.
  2) instrumentação: AuthContentTest.adminSecurityShowsEphemeralKeyAndConfirmsRevocation falhou
     ("Semantic Node has no parent layout with a Scroll SemanticsAction") porque a tela não tem mais scroll
     próprio; corrigido envolvendo NativeSecurityContent em PwaPage.
- Release (49171667707): gerou APK/AAB assinados e falhou só na verificação hardcoded de versão 7 -> corrigido
  android-release.yml para versionCode='8' versionName='8.0.0'. Hashes do build falho (NÃO usar):
  APK eadb6c7d..., AAB 5bc2561c...
- Local browser (My Browser): alternou online/offline; PWA validada quando online (owner Super Admin e /messages).
