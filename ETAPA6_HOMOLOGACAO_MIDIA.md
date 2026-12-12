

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
- `client/src/lib/notifySound.ts` (AudioContext de alerta, não anexo)
- todos os demais arquivos de `client/src/pages`, `client/src/components`, `client/src/hooks` e `client/src/lib` foram abrangidos pela busca recursiva.

### Resultado específico de áudio

Foram encontradas referências a áudio em três contextos distintos, nenhum deles constitui reprodução de anexo privado:

1. `client/src/lib/notifySound.ts` usa `AudioContext`, osciladores e dois tons sintéticos para alertar sobre nova mensagem. Não recebe `fileKey`, não solicita arquivo, não usa `/api/media` e não é um player de anexo.
2. `client/src/hooks/useFileUpload.ts` aceita `audio/mpeg`, `audio/wav` e `audio/ogg` para upload, com PUT assinado ou fallback base64 conforme o tamanho/ambiente. O retorno guarda `fileKey`, mas não existe componente posterior que reproduza esses arquivos.
3. `client/src/components/FileUploader.tsx` exibe áudio como arquivo genérico (`FileIcon`) e aceita o texto geral “Imagens, vídeos e áudios”; não renderiza `<audio>` nem oferece ação de reprodução.

Não foi encontrado `<audio>`, `MediaSource`, `HTMLMediaElement` de áudio ou player de arquivo em nenhuma tela Web. A presença de `AudioContext` é exclusivamente o som de notificação e não altera a conclusão.

### Resultado específico de vídeo

O único fluxo de reprodução de arquivo encontrado é `MediaViewer.tsx`, usado de forma acessível em:

- `UserNotifications.tsx`, no cartão da Inbox e no diálogo “Ver anexos”; o anexo vem de `files.listByNotificationId` ou `message.imageUrl`;
- `Notifications.tsx`, no compositor após upload e nos cartões do histórico de notificações; os anexos vêm do retorno de `notifications.list`/estado do compositor.

Vídeos são identificados pelas extensões `.mp4`, `.webm`, `.ogg`, `.mov` e `.m4v`, enviados ao `/api/media` quando o valor é um `fileKey`. O componente oferece reprodução inline iniciada pelo usuário, pausa, controles, expansão, modal, tentativa de autoplay no modal, pausa ao fechar e tratamento visual de URL assinada/erro. Imagens e demais tipos usam `upload.getFileUrl` e `<img>`.

### Upload não equivale a reprodução

O fato de o upload Web aceitar alguns tipos de áudio não cria paridade de playback. O arquivo pode ser armazenado e referenciado por `fileKey`, mas não há caminho de UI que o apresente com controles de áudio. Não foi encontrado fluxo alternativo em Anexos, Histórico, AdminNotifications, MarketingCenter, Subscription ou SuperAdmin.

## Estado do repositório verificado

- `HEAD`/`origin/main`: `bb36876f0b45e95e75f3dc44836a7c25e5ca4653` (`docs: audit private media parity against PWA`);
- working tree: limpo;
- único commit posterior ao checkpoint `23e141f`: `bb36876`, documentação desta auditoria;
- CI geral do SHA atual: `48997590924`, sucesso;
- último Android CI aprovado para código: `48995277207`, SHA `05f64d7`, sucesso em API 26/API 36;
- não existem alterações posteriores de produção de mídia desde a investigação anterior.

## Conclusão 6.1

A conclusão “a PWA não oferece reprodução de áudio privado” foi confirmada após busca abrangente e rastreamento dos caminhos reais de upload, mensagens, notificações, anexos, histórico e componentes compartilhados. O Android não deve remover seu player de áudio, conforme instrução, mas ele é funcionalidade exclusiva Android e não paridade PWA. Vídeo é a única mídia de arquivo reproduzida efetivamente na Web; a paridade de contrato Android é plausível e testada por CI, mas a homologação operacional com arquivo privado real, captura de Range/206 e negativos de autorização continua pendente.
