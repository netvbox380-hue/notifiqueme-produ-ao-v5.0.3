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

## Configuração Firebase Android (FCM)

A configuração é opcional para compilar e executar os testes sem Firebase. Para homologar FCM:

1. No Firebase Console, registre dois apps Android no mesmo projeto: `work.notifique_me.twa.native.debug` (homologação) e `work.notifique_me.twa` (pacote reservado para produção).
2. Baixe o `google-services.json` que contenha os dois registros e coloque-o em `android/app/google-services.json`. O arquivo é ignorado pelo Git e não deve ser enviado ao repositório.
3. Compile novamente. O plugin Google Services só é aplicado quando esse arquivo existe; sem ele, o APK continua sem Firebase e o teste verifica explicitamente esse estado.
4. Para CI com Firebase configurado, armazene o conteúdo do arquivo codificado em Base64 no secret do GitHub `ANDROID_GOOGLE_SERVICES_JSON_BASE64`. O workflow valida os dois application IDs e cria o arquivo apenas durante o job.
5. O Firebase client config não substitui as credenciais privadas do servidor. A conta de serviço FCM e `NATIVE_FCM_TOKEN_KEY` devem existir somente nos segredos do ambiente de backend. Nunca colocar esses segredos no Android ou no GitHub Actions do app.

A configuração Firebase no cliente apenas habilita a obtenção/renovação de token e o recebimento do hint. O backend permanece com `NATIVE_FCM_ENABLED=false` até a configuração server-side e os testes reais de entrega serem aprovados.

## Segurança e publicação

- Sessão protegida pelo Android Keystore; dados de Inbox não são persistidos pelo Worker.
- FCM não deve transportar conteúdo privado e não está habilitado nesta versão de desenvolvimento.
- Não versionar credenciais Firebase ou arquivos de assinatura.
- Release permanece desabilitada até confirmar versionCode da Play Console, assinatura oficial, configuração Firebase segura, requisitos de SDK e homologação em dispositivos.
- Manter PWA iOS e Web Push/VAPID existentes.
