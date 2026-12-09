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

A configuração Firebase é opcional para compilar e executar os testes sem credenciais. Os dois apps Android devem ser registrados no mesmo projeto Firebase, mas **cada applicationId usa seu próprio arquivo**:

1. Para homologação, coloque o JSON baixado do app `work.notifique_me.twa.native.debug` em `android/app/src/debug/google-services.json`.
2. Para produção, coloque o JSON baixado do app `work.notifique_me.twa` em `android/app/src/release/google-services.json`.
3. Não misture, renomeie ou combine os conteúdos dos dois arquivos. O Gradle Google Services seleciona o arquivo pelo source set da variante; o build debug não pode consumir o registro de produção.
4. Os dois caminhos são ignorados pelo Git. Nunca envie os arquivos ao repositório.
5. Para CI com Firebase debug, armazene o JSON de homologação codificado em Base64 no secret do GitHub `ANDROID_GOOGLE_SERVICES_JSON_BASE64`. O workflow valida que ele pertence a `work.notifique_me.twa.native.debug` e cria o arquivo apenas durante o job. O workflow atual não compila release.
6. A configuração de cliente Firebase não substitui as credenciais privadas do servidor. A conta de serviço FCM e `NATIVE_FCM_TOKEN_KEY` devem existir somente nos segredos do ambiente de backend. Nunca colocar esses segredos no Android ou no GitHub Actions do app.

O plugin Google Services é aplicado quando pelo menos um arquivo de variante existe. O BuildConfig `FIREBASE_CONFIGURED` informa separadamente se a configuração da variante está presente. O backend permanece com `NATIVE_FCM_ENABLED=false` até a configuração server-side e os testes reais de entrega serem aprovados.

## Segurança e publicação

- Sessão protegida pelo Android Keystore; dados de Inbox não são persistidos pelo Worker.
- FCM não deve transportar conteúdo privado e não está habilitado nesta versão de desenvolvimento.
- Não versionar credenciais Firebase ou arquivos de assinatura.
- Release permanece desabilitada até confirmar versionCode da Play Console, assinatura oficial, configuração Firebase segura, requisitos de SDK e homologação em dispositivos.
- Manter PWA iOS e Web Push/VAPID existentes.
