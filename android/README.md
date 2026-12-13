# Notifique-me — Android / PWA em TWA

O launcher de produção usa Trusted Web Activity (TWA) para abrir a PWA oficial em modo standalone. Dessa forma, a interface Android é a mesma interface publicada em `https://notifique-me.work`, incluindo layout, navegação, estados, upload e Service Worker, sem uma segunda implementação visual divergente em Compose.
Os componentes Kotlin/Jetpack Compose e o canal FCM nativo permanecem no projeto como suporte compatível, mas não substituem a PWA como camada visual principal.

## Toolchain Android

- JDK 17
- Gradle 8.11.1
- Android Gradle Plugin 8.9.1
- Kotlin 2.0.21
- compileSdk / targetSdk 36 (Android 16)
- minSdk 26 (Android 8.0)

O CI instala explicitamente o Gradle 8.11.1. Até que o Gradle Wrapper oficial seja incorporado ao repositório, execute na pasta `android` usando Gradle 8.11.1 instalado:

```powershell
gradle --no-daemon :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Para habilitar login no APK debug, forneça a origem HTTPS verificada do backend por `-PnotifiqueMeApiOrigin=https://SEU-DOMINIO` (sem caminho). Sem essa configuração o APK fica bloqueado para login. Nunca aceitar origem digitada pelo usuário. O CI padrão não usa credenciais ou servidor de produção.

O APK debug usa `work.notifique_me.twa.native.debug`, distinto do pacote de produção reservado `work.notifique_me.twa`. Pode coexistir com o aplicativo existente. Não é uma atualização de produção.

## Release Android

A configuração de produção está alinhada à versão publicada 7.0.0:

- applicationId: `work.notifique_me.twa`
- versionCode: `7`
- versionName: `7.0.0`
- minSdk: `26`
- targetSdk: `36`

O build Release está habilitado. A assinatura oficial é obrigatória e deve ser fornecida somente por variáveis de ambiente na máquina de build. Configure as quatro variáveis abaixo em ambiente protegido:

- `NOTIFIQUE_RELEASE_STORE_FILE`: caminho local para o arquivo da keystore oficial.
- `NOTIFIQUE_RELEASE_STORE_PASSWORD`: senha da keystore.
- `NOTIFIQUE_RELEASE_KEY_ALIAS`: alias oficial.
- `NOTIFIQUE_RELEASE_KEY_PASSWORD`: senha da chave.

As quatro variáveis precisam estar definidas em conjunto. O build falha se a configuração estiver incompleta ou se o arquivo da keystore não existir. Nunca grave senhas, keystore ou propriedades contendo segredos no repositório.

Com as variáveis de assinatura configuradas, execute na pasta `android`:

```powershell
gradle --no-daemon :app:assembleRelease :app:bundleRelease
```

Os artefatos são gerados em:

- `app/build/outputs/apk/release/app-release.apk`
- `app/build/outputs/bundle/release/app-release.aab`

Antes de enviar uma nova versão à Play Console, confirme que o versionCode ainda não foi utilizado na ficha do aplicativo e valide a assinatura com o certificado de upload oficial. A build de conclusão desta etapa usa versionCode 7 / versionName 7.0.0.

## Configuração Firebase Android (FCM)

A configuração Firebase é opcional para compilar e executar os testes sem credenciais. Os dois apps Android devem ser registrados no mesmo projeto Firebase, mas **cada applicationId usa seu próprio arquivo**:

1. Para homologação, coloque o JSON baixado do app `work.notifique_me.twa.native.debug` em `android/app/src/debug/google-services.json`.
2. Para produção, coloque o JSON baixado do app `work.notifique_me.twa` em `android/app/src/release/google-services.json`.
3. Não misture, renomeie ou combine os conteúdos dos dois arquivos. O Gradle Google Services seleciona o arquivo pelo source set da variante; o build debug não pode consumir o registro de produção.
4. Os dois caminhos são ignorados pelo Git. Nunca envie os arquivos ao repositório.
5. Para CI com Firebase debug, armazene o JSON de homologação codificado em Base64 no secret do GitHub `ANDROID_GOOGLE_SERVICES_JSON_BASE64`. O workflow valida que ele pertence a `work.notifique_me.twa.native.debug` e cria o arquivo apenas durante o job. O workflow atual valida apenas a variante debug.
6. A configuração de cliente Firebase não substitui as credenciais privadas do servidor. A conta de serviço FCM e `NATIVE_FCM_TOKEN_KEY` devem existir somente nos segredos do ambiente de backend. Nunca colocar esses segredos no Android ou no GitHub Actions do app.

O plugin Google Services é aplicado quando pelo menos um arquivo de variante existe. O BuildConfig `FIREBASE_CONFIGURED` informa separadamente se a configuração da variante está presente. O backend permanece com `NATIVE_FCM_ENABLED=false` até a configuração server-side e os testes reais de entrega serem aprovados.

## Segurança e publicação

- Sessão protegida pelo Android Keystore; dados de Inbox não são persistidos pelo Worker.
- FCM não deve transportar conteúdo privado e não está habilitado nesta versão de desenvolvimento.
- Não versionar credenciais Firebase ou arquivos de assinatura.
- A geração Release está habilitada, mas não substitui homologação de produção nem validação dos requisitos atuais da Play Console.
- Manter PWA iOS e Web Push/VAPID existentes.
