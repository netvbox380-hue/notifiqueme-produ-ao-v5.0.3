# Notas de trabalho — paridade PWA → Android (sessão 13/12/2026)

## Estado inicial
- HEAD a6f34d5ae6e40303d25152b367142bb111258a03 (main).
- Checkpoint remoto: backup/main-pre-full-pwa-parity-20261213 = a6f34d5ae6e40303d25152b367142bb111258a03.
- Auditorias: docs/audit/pwa-dashboard-login-security-billing.md, pwa-inbox-messages-history-logs.md, pwa-users-groups-owner-schedule.md, android-current-state.md.

## Ambiente local (descoberta importante)
- Sandbox aarch64 COM emulação x86_64 funcional: aapt2 do build-tools 36 roda.
- SDK em /home/ubuntu/android-sdk (platform 36, build-tools 36.0.0/35.0.0), Gradle /home/ubuntu/tools/gradle-8.11.1, JDK 17 em /usr/lib/jvm/java-17-openjdk-arm64.
- Compilar: `cd android && ANDROID_HOME=/home/ubuntu/android-sdk JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64 ~/tools/gradle-8.11.1/bin/gradle --no-daemon :app:compileDebugKotlin`.
- local.properties criado com sdk.dir (não versionar).

## Decisões de arquitetura
- NativePage enum com rotas idênticas à PWA (NativeNavigation.kt).
- NativePwaFrame: sidebar 256dp (md+), drawer 288dp (<768dp), topo móvel com menu/logo/marca/e-mail/Sair; rodapé com nome, e-mail, papel, suporte e Sair.
- Tokens: Pwa object (NativeUi.kt), fontes JetBrains Mono + Inter empacotadas, cartão brutalista (borda 2dp + sombra dura 4dp).
- AuthViewModel ganhou refreshShell() (tenant.getSubscription → NativeShellInfo) para marca, plano e gating de Agendamentos/Histórico.
- MainActivity: AuthContent agora roteia; usuário (role=user) fica fora do shell (igual PWA /my-notifications).
- NativeAppActions + NativeSignedInContent/NativeSignedOutContent/NativeDashboardPage ainda a criar em NativePages.kt / NativeDashboardPage.kt.

## Pendências de implementação
1. Criar NativePages.kt (SignedOut, SignedIn router, wrappers de páginas com cabeçalho PWA e scroll responsivo).
2. Dashboard exato (4 cards, banner owner, faixa plano, ações rápidas, informações da conta).
3. Usuários/Grupos separados (sem abas), Mensagens/Conversas com composer, Histórico simples.
4. Demais páginas: cabeçalho PWA + layout fluido (sem maxWidth 720).
5. Corrigir vazamentos de "null" (optString/stringOrNull em todos os ViewModels) e textos de enum em inglês.
6. Atualizar testes AuthContentTest para o novo roteador (mesmas asserções funcionais).
7. Rodar gradle test/lint/assemble, depois CI Android (instrumentação API 26/36).
8. Relatório final + evidências.
