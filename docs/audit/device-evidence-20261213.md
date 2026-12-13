# Evidências de aparelho real (13/12/2026)

Fotos enviadas pelo proprietário, guardadas em `docs/audit/screens/`. Servem como primeira
homologação visual Android real, substituindo parcialmente a ausência de emulador no sandbox.

## Foto 1 — Agendamentos, 14:19 (`android-agendamentos-20261213.jpg`)

Build atual (pós-correções). Confirma o que o relatório declarava como pendência:

- Topo móvel correto: menu, logo, nome "teste meu" (sem "null") e botão "Sair".
- Cabeçalho PWA correto: "AGENDAMENTOS", barra vermelha, subtítulo "Programe notificações para envio automático.".
- **Defeito D1**: o botão "Novo" foi esmagado numa pílula amarela estreita e o texto quebra letra por letra ("N O V O").
- **Defeito D2**: a barra de resumo virou um retângulo cinza com rótulos colados ("Total 0Ativos 0Aguardando 0Falhas 0"), sem espaçamento nem hierarquia de número/rótulo.
- **Defeito D3**: "Agendamentos" + "Atualizar" repetem o título já exibido pelo cabeçalho PWA; no layout React essa repetição não existe.
- **Defeito D4**: o campo de busca é um OutlinedTextField Material padrão, sem o estilo PWA (fundo preto, borda #333, tipografia mono).

## Foto 2 — Mensagens, 11:39 (`android-mensagens-20261213-1139.jpg`)

Build anterior às correções (horário anterior ao APK 14:19). Registra os problemas originais:

- **Defeito D5**: "null" sob o nome "NOTIQUE-ME" no topo (já corrigido na fonte no build atual).
- **Defeito D6**: abas "Usuários / Grupos / Broadcast" em linha, com "Broadcast" esmagado na mesma pílula amarela com texto quebrado — mesmo defeito de layout do D1.
- **Defeito D7**: ausência do cabeçalho PWA "MENSAGENS" (título + barra + subtítulo) e da estrutura de composição da PWA; a tela abre direto no formulário legado "Nova mensagem".

## Foto 3 — Dashboard no navegador móvel, 11:37 (`pwa-dashboard-mobile-20261213.jpg`)

Captura da PWA em Chrome Android (barra de endereço/controles do navegador visíveis), portanto
referência visual da PWA, não evidência da interface Android nativa. Em largura móvel estreita,
confirma título com barra vermelha, texto de boas-vindas e tenant, cartão cinza de plano e cartões
de métricas em coluna única. Útil como baseline de comparação para o dashboard nativo.

## Foto 4 — Conversas, 14:18 (`android-conversas-20261213.jpg`)

Build atual no aparelho. O shell móvel e o cabeçalho PWA aparecem corretos (CONVERSAS, barra e
descrição), mas a área de ações apresenta o mesmo problema de largura observado em Agendamentos:

- **Defeito D8**: o botão "Limpar enviadas" foi comprimido verticalmente e cada trecho/letra fica
  em uma linha estreita. O botão Atualizar e a busca também parecem desalinhados da composição
  esperada. É necessário reorganizar a barra de ações para telas estreitas e impor largura mínima;
  confirmar o fluxo de limpar com diálogo e manter a operação funcional.
- A tela mostra 0 mensagens e estado vazio/paginação; isso é dado observado no aparelho, não se
  assume que represente outros tenants.

## Causa provável (D1/D6)

Botões dentro de `Row` com `Arrangement.SpaceBetween` e largura não negociada: o texto recebe uma
restrição estreita e quebra por caractere. Correção prevista: largura mínima, `maxLines = 1`,
`softWrap = false` e reorganização responsiva (título e ações em linhas separadas abaixo de 600dp,
como na PWA), usando os botões PWA (`PwaOutlineButton`/`PwaPrimaryButton`) em vez de `Button` Material.

## Status

Registrado para correção após o recebimento das demais fotos. Ainda não implementado.
