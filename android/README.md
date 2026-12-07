# Notifique-me — Android nativo (fundação)

Projeto isolado Kotlin / Jetpack Compose, sem WebView, TWA ou Chrome.
Não altera a PWA, o backend, o banco, o Service Worker ou o Web Push.
A interface de login nativo está integrada; inbox e entrega de notificações ainda não estão implementados.
Para habilitar login no APK debug, fornecer a origem HTTPS verificada do backend por -PnotifiqueMeApiOrigin=https://SEU-DOMINIO (sem caminho). Sem essa configuração o APK fica bloqueado para login. Nunca aceitar origem digitada pelo usuário. O CI padrão não usa credenciais ou servidor de produção.

## Build de desenvolvimento
JDK 17, Gradle 8.9, AGP 8.7.3, Kotlin 2.0.21, SDK 35.
O CI instala a versão explícita do Gradle (wrapper ainda não incluído).
Execute na pasta android: gradle --no-daemon :app:testDebugUnitTest :app:lintDebug :app:assembleDebug.

O APK debug usa work.notifique_me.twa.native.debug, distinto do pacote publicado.
Pode coexistir com o aplicativo existente. Não é uma atualização de produção.
A variante release está desabilitada de propósito. O applicationId definitivo
reservado é work.notifique_me.twa, conforme o manifest da PWA. Antes da release,
confirmar o versionCode da Play Console, assinatura, SDK exigido e migração de dados.

## Próximas integrações
1. API de sessão Android própria, revogável, credenciais protegidas pelo Keystore.
2. UI e navegação Compose para todos os perfis, com autorização pelo servidor.
3. Transporte de push nativo independente do Web Push; permissões não significam
   que o dispositivo está inscrito ou que uma mensagem foi entregue.
4. Testes em emulador e aparelhos físicos, incluindo segundo plano.
5. Release assinada somente após homologação e verificação da chave.

Não configurar credenciais Firebase ou segredos em arquivos do repositório.
Manter PWA iOS e Web Push/VAPID existentes.

## Firebase Messaging foundation
The pinned Firebase BoM 33.7.0 adds Messaging only. No Google Services Gradle plugin,
Firebase project configuration, or Analytics SDK is required for the default CI build.
Messaging auto-init and analytics collection are disabled in the manifest. This stage
never requests a provider token and does not receive or display remote notifications.
Explicit enrollment and an optional verified project configuration will be implemented
before transport activation. Do not add a service-account private key to the APK.
