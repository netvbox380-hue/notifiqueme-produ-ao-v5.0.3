# Compatibilidade iOS — v14

Correção aplicada sobre a v13.

## Alterações

- O `PushSubscriptionManager` agora verifica, antes de qualquer leitura de `Notification.permission`, se o contexto possui `Notification`, Service Worker e `PushManager`.
- Em Safari comum, navegador interno do WhatsApp ou iOS sem Web Push disponível, o aplicativo degrada para "push indisponível" sem derrubar a interface.
- A consulta da chave pública VAPID não é executada quando o navegador não oferece suporte a push.
- Eventos de foco, pageshow, reconexão, visibilidade e troca do Service Worker também ficaram protegidos.
- A tela de erro passou a exibir nome, mensagem, rota e navegador, além da stack, para facilitar diagnóstico futuro.

## Preservado

Nenhuma alteração em banco, AWS/S3, mensagens, agendamentos, usuários, indicações, isolamento, branding, pagamentos ou segurança de dispositivos.
