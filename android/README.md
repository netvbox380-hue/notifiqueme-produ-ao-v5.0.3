# Notifique-me — Android nativo

Aplicativo Android nativo em Kotlin / Jetpack Compose, sem WebView, TWA ou dependência do Chrome como interface principal.
O app Android é separado da PWA: esta atualização não altera a PWA, o backend, o banco, o Service Worker ou o Web Push do iPhone.

## Toolchain Android

- JDK 17
- Gradle 8.11.1 (instalado explicitamente pelo CI; wrapper ainda não incluído)
- Android Gradle Plugin 8.9.1
- Kotlin 2.0.21
- compileSdk / targetSdk 36 (Android 16)
- minSdk 26 (Android 8.0)

Execute na pasta android: `gradle --no-daemon :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`.
Para habilitar login no APK debug, forneça a origem HTTPS verificada do backend por `-PnotifiqueMeApiOrigin=https://SEU-DOMINIO` (sem caminho). Sem essa configuração o APK fica bloqueado para login. Nunca aceitar origem digitada pelo usuário. O CI padrão não usa credenciais ou servidor de produção.

O APK debug usa `work.notifique_me.twa.native.debug`, distinto do pacote de produção reservado `work.notifique_me.twa`. Pode coexistir com o aplicativo existente. Não é uma atualização de produção.

## Segurança e publicação

- Sessão protegida pelo Android Keystore; dados de Inbox não são persistidos pelo Worker.
- FCM não deve transportar conteúdo privado e não está habilitado nesta versão de desenvolvimento.
- Não configurar credenciais Firebase ou segredos em arquivos do repositório.
- Release permanece desabilitada até confirmar versionCode da Play Console, assinatura oficial, configuração Firebase segura, requisitos de SDK e homologação em dispositivos.
- Manter PWA iOS e Web Push/VAPID existentes.
