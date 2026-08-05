# V13 — Atalho de mensagem nas indicações

- Adicionado botão **Enviar mensagem** para indicações com conta criada.
- O botão abre `/messages` com o usuário indicado pré-selecionado como destinatário específico.
- A tela de mensagens confirma o destinatário usando a lista já isolada retornada pelo backend para o admin logado.
- O atalho expira em 5 minutos e é removido após o primeiro uso.
- Nenhuma rota, tabela, mutation, AWS/S3, push ou regra de envio foi alterada.
