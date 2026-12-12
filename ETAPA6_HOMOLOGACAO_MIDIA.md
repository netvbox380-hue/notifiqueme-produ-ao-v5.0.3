# Etapa 6 — homologação de áudio e vídeo privados

Atualizado em 12/12/2026. Repositório `netvbox380-hue/notifiqueme-produ-ao-v5.0.3`, branch `main`, SHA investigado `23e141f`. Não houve alteração de produção nesta investigação; portanto não foi necessário criar novo checkpoint antes de alteração.

## Situação final

**APROVADO COM PENDÊNCIAS — não homologado integralmente.**

O fluxo de vídeo privado da PWA está documentado e possui evidência automatizada de resposta `206 Partial Content` no endpoint protegido. A PWA atual, entretanto, não contém um player de áudio: o componente `MediaViewer.tsx` distingue vídeo de não-vídeo e renderiza o segundo caso como `<img>` após resolver `upload.getFileUrl`. Assim, não existe comportamento PWA de reprodução de áudio que possa ser usado como referência de paridade nesta etapa. O Android possui um caminho nativo adicional para áudio, mas isso não pode ser declarado como paridade PWA sem uma decisão funcional explícita e homologação de produto.

Também não há neste sandbox dispositivo, staging, credenciais operacionais ou arquivos privados reais autorizados para executar a reprodução Android e observar tráfego real. Os testes automatizados existentes não substituem essa homologação.

## Fase A — investigação direta da PWA

Arquivos investigados:

- `client/src/components/MediaViewer.tsx`
- `client/src/pages/UserNotifications.tsx`
- `client/src/pages/Notifications.tsx`
- `client/src/hooks/useFileUpload.ts`
- `server/_core/app.ts`
- `server/_core/trpc.ts`
- `server/routers/files.ts`
- `server/_core/mediaAccess.postgres.test.ts`

### Identificação dos arquivos

A PWA prioriza `fileKey` permanente no formato `uploads/...`. `UserNotifications.tsx` passa `file.fileKey || file.url` ao `MediaViewer`; `Notifications.tsx` faz o mesmo para anexos e mensagens. O componente reconhece vídeo pela extensão `.mp4`, `.webm`, `.ogg`, `.mov` ou `.m4v`.

### Vídeo privado

Para upload identificado como vídeo, `MediaViewer.tsx` constrói exatamente:

```text
/api/media?fileKey=<encodeURIComponent(fileKey)>
```

Esse URL é usado como `src` de `<video>`, tanto inline quanto no modal. O vídeo inline usa `preload="metadata"`, `playsInline`, controles ativados após ação do usuário, reprodução/pausa pelo elemento HTML5 e expansão para modal. O modal usa controles nativos, pausa ao fechar e tenta iniciar do tempo zero ao abrir.

A PWA não injeta Bearer manualmente no elemento `<video>`; a autenticação ocorre pelo contexto web/cookie do navegador. O proxy server-side é quem aplica a autorização e repassa Range ao storage.

### Áudio

Não foi localizado `<audio>`, `MediaSource`, `MediaPlayer`, player de áudio ou tratamento de `audio/*` no `MediaViewer.tsx`, `UserNotifications.tsx` ou `Notifications.tsx`. Para qualquer upload não classificado como vídeo, o componente consulta `upload.getFileUrl` e renderiza o resultado em `<img>`. Portanto, a PWA atual não oferece reprodução de áudio privado.

## Endpoint e autorização reais

`server/_core/app.ts` registra `GET /api/media` e também `GET /uploads/*`, usando o mesmo `mediaHandler`.

O handler:

1. cria o contexto autenticado;
2. rejeita autenticação ausente com `401`;
3. chama `assertAuthenticatedAccess`, que reaplica tenant e dispositivo confiável;
4. aceita somente `uploads/...`, rejeitando traversal, barras invertidas e chaves inválidas;
5. procura o registro em `files`;
6. aplica escopo por role:
   - `owner`: acesso permitido após autenticação;
   - `reseller`: tenant precisa estar no escopo da revenda;
   - `admin`: mesmo tenant e arquivo enviado pelo próprio admin;
   - `user`: mesmo tenant, arquivo próprio ou arquivo relacionado a uma notificação com delivery para o usuário;
7. chama `confirmLegacyPendingUpload`, impedindo servir upload não confirmado ou expirado;
8. obtém o objeto local/S3 e envia a resposta autorizada.

`server/_core/trpc.ts` mostra que, para dispositivo protegido, o acesso nativo usa `Authorization: Bearer ...` e `x-native-device`; o navegador usa o cookie de dispositivo confiável. Sessão revogada ou dispositivo revogado falha antes da entrega.

## Range e resposta 206

Para storage remoto, `server/_core/app.ts` lê `req.headers.range`, repassa o mesmo valor ao `fetch` upstream e copia os cabeçalhos `content-type`, `content-length`, `content-range`, `accept-ranges`, `etag` e `last-modified`. O status upstream é preservado. Para entrega local, `res.sendFile` permanece dentro do endpoint autorizado e o teste de integração confirma Range.

Evidência automatizada existente em `server/_core/mediaAccess.postgres.test.ts`:

- requisição: `Range: bytes=0-7`;
- endpoint protegido: `/uploads/<tenant>/<user>/<arquivo>`;
- resposta esperada: `206`;
- `Content-Range`: `bytes 0-7/12`;
- corpo: exatamente 8 bytes.

Essa é evidência de backend/local fixture, não evidência de reprodução Android com arquivo privado real em staging.

## Fase B — comparação PWA × Android

| Comportamento | PWA Web | Android atual | Resultado |
|---|---|---|---|
| Identificação | `fileKey` `uploads/...` vindo de arquivos/notificações | `NativeMediaClient.fileKeyFromImageUrl` aceita apenas chave/origem da API | Equivalente e mais restritivo no Android |
| URL privada de vídeo | `/api/media?fileKey=...` | Mesmo endpoint em `authenticatedPlayback` | Equivalente |
| Autenticação | Cookie/contexto web + dispositivo confiável | Bearer em memória + `x-native-device` | Equivalente por mecanismo de plataforma |
| Autorização | `assertAuthenticatedAccess` + role/tenant/delivery | Reutiliza o mesmo endpoint server-side | Equivalente |
| Range | Elemento `<video>` solicita progressivamente; proxy repassa Range | `VideoView`/`MediaPlayer` recebe URL e headers e delega Range ao player | Contrato compatível; falta observação operacional Android |
| HTTP 206 | Confirmado no teste PostgreSQL/local protegido | Não observado em dispositivo real nesta etapa | Pendente |
| `Content-Range` etc. | Proxy repassa os cabeçalhos upstream | Player nativo recebe resposta HTTP; não há instrumentação de headers no app | Pendente de captura operacional |
| Reprodução de vídeo | `<video>` inline/modal, pausa, retomada e fechamento | Player nativo, callbacks de loading/erro/pausa/fechamento | Implementação existente; falta arquivo real/staging |
| Reprodução de áudio | Não existe na PWA atual | Caminho Android adicional reconhece áudio | Não é paridade PWA; decisão funcional pendente |
| Isolamento | tenant/role/delivery no proxy | Mesmo proxy | Equivalente por contrato |
| Falhas | loading, erro de URL/player e fechamento | estados nativos e retry existentes | Compatível, pendente teste operacional |
| Tokens em URL | Não aplicável: cookie web | token não entra na URL; headers em memória | Seguro |

## Fase C — cenários não executados

Não foram executados, por ausência de ambiente autorizado:

- reprodução Android de áudio privado real;
- reprodução Android de vídeo privado real;
- pausa/retomada e seek em arquivo real;
- captura de requisição Android com Range;
- observação de `206`, `Content-Range`, `Content-Length`, `Content-Type` e `Accept-Ranges` no dispositivo;
- negativos com usuário, tenant, sessão ou dispositivo revogado em serviço implantado.

Não há autorização nem credenciais/staging disponíveis nesta sessão para fabricar essa evidência. Arquivos públicos, mocks ou testes unitários não serão apresentados como substitutos.

## Android investigado

- `android/app/src/main/java/work/notifique_me/nativeapp/api/NativeMediaClient.kt`
- `android/app/src/test/java/work/notifique_me/nativeapp/api/NativeMediaClientTest.kt`
- `NativeInboxContent.kt`, `NativeInboxViewModel.kt` e componentes compartilhados de player

`NativeMediaClient.authenticatedPlayback` constrói o mesmo proxy, envia Bearer, `x-native-device`, `Cache-Control: no-store` e `Accept: audio/*,video/*`, sem inserir tokens na URL. `downloadImage` mantém retry único após `401`, valida MIME/tamanho e desconecta a conexão. Os testes cobrem origem, chaves, headers, retry de sessão, classificação de extensão e ausência de token na URL, mas não comprovam 206 em dispositivo.

## Correções realizadas nesta etapa

Nenhuma. A regra da etapa exige corrigir somente divergências concretas; a investigação não encontrou divergência comprovada no fluxo de vídeo que pudesse ser corrigida sem staging/dispositivo. A ausência de áudio na PWA é uma divergência de escopo/produto, não deve ser escondida adicionando comportamento Android silenciosamente.

## Evidências CI relacionadas

- Android CI `48995277207`: aprovado em API 26/API 36, incluindo regressões de Inbox, player e abertura de anexos já existentes.
- CI geral `48995277215`: aprovado, incluindo testes backend disponíveis.
- Esses CIs validam build e testes automatizados; não equivalem à homologação operacional com mídia privada real.

## Pendências e decisão

1. Disponibilizar staging/serviço implantado, credenciais autorizadas, dois tenants/roles e arquivos privados reais de áudio/vídeo.
2. Capturar no Android as requisições/respostas reais e validar `206` e todos os cabeçalhos exigidos.
3. Executar os cenários de vídeo e os negativos de autorização/revogação.
4. Decidir explicitamente se áudio deve ser adicionado à PWA primeiro. Se a referência continuar sendo a PWA atual, áudio Android não pode ser chamado de paridade.
5. Somente após essas evidências alterar o status para **APROVADO**.

## Auditoria exaustiva — Etapa 6.1

A busca foi repetida em todo `client/src` e no diretório `client`, não apenas nos componentes inicialmente suspeitos. A busca abrangente por `<audio`, `<video`, `MediaSource`, `AudioContext`, `HTMLMediaElement`, `MediaPlayer`, `audio/*`, `video/*`, extensões de áudio/vídeo, `fileKey`, `getFileUrl`, `/api/media` e `uploads/` retornou 132 linhas quando executada sobre `client/src client` (duplicação esperada pela sobreposição dos diretórios). A busca normalizada identifica os arquivos efetivamente relevantes abaixo.

### Arquivos Web examinados

- `client/src/components/MediaViewer.tsx`
- `client/src/components/FileUploader.tsx`
- `client/src/hooks/useFileUpload.ts`
- `client/src/lib/notifySound.ts`
- `client/src/pages/UserNotifications.tsx`
- `client/src/pages/Notifications.tsx`
- `client/src/pages/AdminNotifications.tsx` (busca de referências de anexos/mídia)
- `client/src/pages/History.tsx`
- `client/src/pages/Subscription.tsx` e `client/src/pages/SuperAdmin.tsx` (uploads de logo, sem reprodução)
- `client/src/pages/MarketingCenter.tsx` (busca de referências, sem reprodução)
- `client/src/lib/trpc.ts`, `client/src/lib/trpcClient.ts` e `client/src/lib/user-notifications.ts` (busca de chamadas/estado)
- todos os demais arquivos de `client/src/pages`, `client/src/components`, `client/src/hooks` e `client/src/lib` foram abrangidos pela busca recursiva.

### Resultado específico de áudio

Foram encontradas referências a áudio em três contextos distintos, nenhum deles constitui reprodução de anexo privado:

1. `client/src/lib/notifySound.ts` usa `AudioContext`, osciladores e dois tons sintéticos para alertar sobre nova mensagem. Não recebe `fileKey`, não solicita arquivo, não usa `/api/media` e não é um player de anexo.
2. `client/src/hooks/useFileUpload.ts` aceita `audio/mpeg`, `audio/wav` e `audio/ogg` para upload, com PUT assinado ou fallback base64 conforme o tamanho/ambiente. O retorno guarda `fileKey`, mas não existe componente posterior que reproduza esses arquivos.
3. `client/src/components/FileUploader.tsx` exibe áudio como arquivo genérico (`FileIcon`) e aceita o texto geral “Imagens, vídeos e áudios”; não renderiza `<audio>` nem oferece ação de reprodução.

Não foi encontrado `<audio>`, `MediaSource`, `HTMLMediaElement` de áudio ou player de arquivo em nenhuma tela Web. A presença de `AudioContext` é exclusivamente o som de notificação e não altera a conclusão.

### Resultado específico de vídeo

O único fluxo de reprodução de arquivo encontrado é `MediaViewer.tsx`, usado de forma acessível em `UserNotifications.tsx`, no cartão da Inbox do usuário e no diálogo “Ver anexos”, e em `Notifications.tsx`, no compositor após upload e nos cartões do histórico de notificações. Os anexos vêm de `files.listByNotificationId`, `notifications.list` ou do estado do compositor.

Vídeos são identificados pelas extensões `.mp4`, `.webm`, `.ogg`, `.mov` e `.m4v`, enviados ao `/api/media` quando o valor é um `fileKey`. O componente oferece reprodução inline iniciada pelo usuário, pausa, controles, expansão, modal, tentativa de autoplay no modal, pausa ao fechar e tratamento visual de URL assinada/erro. Imagens e demais tipos usam `upload.getFileUrl` e `<img>`.

### Upload não equivale a reprodução

O fato de o upload Web aceitar alguns tipos de áudio não cria paridade de playback. O arquivo pode ser armazenado e referenciado por `fileKey`, mas não há caminho de UI que o apresente com controles de áudio. Não foi encontrado fluxo alternativo em Anexos, Histórico, AdminNotifications, MarketingCenter, Subscription ou SuperAdmin.

## Estado do repositório verificado

- `HEAD`/`origin/main`: `bb36876f0b45e95e75f3dc44836a7c25e5ca4653` antes deste commit corretivo;
- working tree antes da correção: limpo;
- único commit posterior ao checkpoint `23e141f`: `bb36876`, documentação da investigação anterior;
- CI geral do SHA investigado: `48997590924`, sucesso;
- último Android CI aprovado para código: `48995277207`, SHA `05f64d7`, sucesso em API 26/API 36;
- não existem alterações posteriores de produção de mídia desde a investigação anterior.

## Conclusão 6.1

A conclusão “a PWA não oferece reprodução de áudio privado” foi confirmada após busca abrangente e rastreamento dos caminhos reais de upload, mensagens, notificações, anexos, histórico e componentes compartilhados. O Android não deve remover seu player de áudio, conforme instrução, mas ele é funcionalidade exclusiva Android e não paridade PWA. Vídeo é a única mídia de arquivo reproduzida efetivamente na Web; a paridade de contrato Android é plausível e testada por CI, mas a homologação operacional com arquivo privado real, captura de Range/206 e negativos de autorização continua pendente.
