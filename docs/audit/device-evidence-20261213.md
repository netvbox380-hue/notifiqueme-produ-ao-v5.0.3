# Evidências de aparelho e auditoria adaptativa Android (13/12/2026)

Fotos enviadas pelo proprietário, guardadas em `docs/audit/screens/`. O checkpoint remoto criado
antes deste ciclo de correções é `backup/main-pre-native-layout-fixes-20261213` =
`e2070d42aa61b64aa7367e664a13c09f94bc3e87`. O trabalho mantém o repositório em `main`; nenhuma
funcionalidade foi removida ou trocada por dados simulados.

## Evidências recebidas

### Foto 1 — Agendamentos, 14:19 (`screens/android-agendamentos-20261213.jpg`)

Build anterior às correções deste ciclo. O topo móvel (menu, marca/nome e Sair) e o cabeçalho
PWA (título, barra e subtítulo) são visíveis. Problemas observados:

- **D1**: botão “Novo” esmagado; cada letra quebra numa linha.
- **D2**: métricas renderizadas juntas como “Total 0Ativos 0Aguardando 0Falhas 0”, sem hierarquia.
- **D4**: busca ainda usava o campo Material padrão, não o componente/tokens PWA.

**Correção não aplicada:** a segunda ocorrência de “Agendamentos” (abaixo do cabeçalho) não deve
ser removida — a própria referência PWA mostra o título de seção “Agendamentos” com as ações
Atualizar/Novo após o cabeçalho global. Preservar essa hierarquia evita regredir a referência.

### Foto 2 — Mensagens, 11:39 (`screens/android-mensagens-20261213-1139.jpg`)

Captura de uma build anterior à correção já entregue do literal `null` na marca. Também mostra a
composição/abas legadas desse build e o botão “Broadcast” comprimido. O checkout atual não contém
o rótulo “Broadcast”: ele usa o seletor “Todos / Usuários / Grupos” no compositor nativo. A foto é
evidência histórica, não representa por si só a build atual. O cabeçalho PWA “MENSAGENS” já existe
no roteador atual (`NativePages.kt`).

### Foto 3 — Dashboard no navegador móvel, 11:37 (`screens/pwa-dashboard-mobile-20261213.jpg`)

Captura da PWA em Chrome Android (barra de endereço/controles do navegador visíveis), não do app
nativo. Referência para dashboard estreito: título + barra vermelha, boas-vindas/tenant, cartão de
plano e métricas em coluna única.

### Foto 4 — Conversas, 14:18 (`screens/android-conversas-20261213.jpg`)

Build anterior às correções deste ciclo. Shell e cabeçalho “CONVERSAS” estão visíveis; “Limpar
enviadas” está comprimido numa coluna vertical. Busca, Atualizar e paginação precisam preservar
seu espaço em telefone. O estado vazio e o total zero são dados observados nesse tenant, não são
valores assumidos para outros usuários.

## Varredura nativa e base técnica

Foram revisados shell/navegação/dashboard, compositor, mensagens/conversas/histórico, agendamentos,
entrada do usuário, Marketing, Logs, Segurança, Billing, diálogos e ViewModels relacionados. O
checkpoint está documentado acima. Também foi consultada a documentação oficial Android:

- [Window size classes](https://developer.android.com/develop/ui/compose/layouts/adaptive/use-window-size-classes): classes são baseadas no espaço disponível para a janela do app, não no tipo de aparelho; podem mudar com rotação, multi-window e dobra. O guia recomenda testar larguras compacta, média e expandida.
- [Flow layouts in Compose](https://developer.android.com/develop/ui/compose/layouts/flow): `FlowRow` passa itens inteiros para a próxima linha quando falta largura, evitando cortar conteúdo.

O app preserva os breakpoints PWA já existentes e deixa que as restrições reais do Compose definam
as quebras locais; não fixa o layout pelo modelo físico do aparelho. Uma mudança de janela, rotação
ou multi-window volta a medir as constraints e reorganiza as ações.

## Correções desta rodada

- Criado `PwaFlowRow` com espaçamento horizontal/vertical para ações e seletores em largura variável.
- Helpers de botões PWA passaram a manter rótulos em uma linha, com reticências como proteção
  final; os grupos são colocados em novas linhas antes de perder legibilidade.
- Agendamentos: ações em fluxo adaptável, métricas em grid (2 colunas em largura curta e 4 quando
a área interna passa de 640dp), busca com `PwaTextField`; ações da ficha e escolhas de diálogos
  também quebram para linhas adicionais sem mudar os callbacks.
- Conversas/Histórico: contador separado da barra de ações; Atualizar/Limpar enviadas e paginação
  em fluxos adaptáveis. Os mesmos callbacks e a confirmação obrigatória “APAGAR” foram mantidos.
- Compositor: destinatários e segmentos em fluxo; adicionar anexos não divide mais o título/ação
  na mesma linha; envio continua condicionado e confirmado como antes.
- Caixa de entrada, Marketing, Logs e Segurança: barras, filtros, reações e ações com mais de uma
  opção reorganizados; filtros de log em coluna em telefones; diálogo de modelo tem rolagem limitada;
  segmento atual de Marketing agora é indicador não clicável (eliminado botão com callback vazio).
- Novo arquivo de testes Compose `NativeResponsiveLayoutTest.kt`: cobre ações de criação/refresh em
  Agendamentos e confirmação/refresh do Histórico em larguras compactas, mantendo callbacks reais.
- Associações: a PWA invalida as consultas depois de salvar; no Android, as mutações existentes já
  atualizavam o backend, mas o refresh preservava a seleção anterior. A seleção agora é atualizada
  somente após a mutação real retornar sucesso. Endpoints e regras de acesso não mudaram.

## Estado de verificação

A primeira compilação reprovou somente pela anotação experimental exigida por `FlowRow`; a anotação
foi aplicada nos arquivos consumidores. Depois disso passaram `:app:compileDebugKotlin`,
`:app:testDebugUnitTest`, `:app:lintDebug` e `:app:assembleDebug`. O lint manteve avisos preexistentes
de condição constante e `ClickableText` depreciado.

`:app:compileDebugAndroidTestKotlin` também passou. A primeira CI (`49143036326`) aprovou o job de
build, mas falhou em instrumentação nas APIs 26 e 36: em cada API, três assertions
`assertIsDisplayed` dos testes de Segurança e responsividade não consideravam a rolagem da página.
Os testes agora usam `PwaPage` e rolam até os controles; compilação, unit tests, lint e APK debug
passaram novamente localmente. A CI após esse ajuste ainda está pendente. `adb` não está instalado
no sandbox e não há emulador local disponível. Também não recebemos captura do app atualizado em
aparelho; a homologação visual continua pendente.

A varredura confirmou que o menu OWNER inclui rotas-base, mas os ViewModels de conteúdo ADMIN são
limpos para esse perfil no Android. O código PWA mostra as mesmas rotas para OWNER; habilitar consultas
nativas requer confirmar as permissões dos procedimentos correspondentes. Esse acesso não foi
alterado nesta rodada. O conteúdo dessas rotas OWNER permanece pendente de verificação funcional.

## Adendo — capturas reais de emulador no CI (13/12/2026)

Até aqui a homologação visual Android não tinha captura de tela. O pipeline passou a produzi-las
no job `android-instrumentation-api-36` de `.github/workflows/android-ci.yml`, executado em
`ubuntu-24.04` com emulador x86_64 (API 36, `-gpu swiftshader_indirect`). Depois dos 57 testes
instrumentados, `android/scripts/capture-device-screenshots.sh` redimensiona o display com
`wm size <largura>x900` e `wm density 160`, abre `MainActivity` e grava `screencap` em cada uma das
onze larguras exigidas: 320, 360, 390, 412, 480, 600, 768, 1024, 1280, 1440 e 1920 dp.

Duas correções foram necessárias para que a evidência existisse de fato. O APK de debug agora é
compilado com `-PnotifiqueMeApiOrigin=https://notifique-me.work` (antes a tela capturada era o
aviso "Servidor não configurado"), e `MainActivity` mantém `FLAG_SECURE` somente no release — em
debug a flag bloqueava toda captura e os PNGs saíam pretos. A proteção de produção não foi
alterada.

As capturas ficam em `docs/audit/screens/android-device-login-<largura>dp.png` e os pares lado a
lado com a PWA em `docs/audit/screens/pairs/pair-login-<largura>dp.png`. As capturas da PWA foram
refeitas com Chromium/Playwright contra `https://notifique-me.work` em 13/12/2026, 900 px de
altura, incluindo 412 e 480 que faltavam.

Comparação observada no login: cartão centrado com 28rem, fundo `#0a0a0a`, borda arredondada,
"Entrar" em 2xl, subtítulo, campos com rótulo e ícone e botão vermelho de largura total estão
iguais nas duas plataformas. O botão Android estava cinza porque ficava desabilitado com campos
vazios; a PWA só o desabilita durante o envio, e o botão foi alinhado (commit `ea07b6c`). A
diferença restante é de espaçamento vertical entre campos (16dp no Android contra 16px na PWA) e a
ausência de barra de status/navegação na captura da PWA.

**Limitação mantida:** as telas autenticadas (dashboard, conversas, agendamentos, cobrança etc.)
continuam sem captura lado a lado porque dependem de uma conta de tenant real, que não está no
repositório. O proprietário precisa fornecer credenciais de homologação para fechar essa etapa.
