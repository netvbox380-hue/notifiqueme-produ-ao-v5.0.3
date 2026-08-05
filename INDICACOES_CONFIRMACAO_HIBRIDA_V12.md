# Indicações — confirmação híbrida de assinatura

Implementado sobre a v11 de forma aditiva.

## Fluxos

- Mercado Pago: continua automático por `payments.status = approved` e `payments.userId`.
- PIX, dinheiro, cartão, transferência e outros: confirmação manual pelo admin.
- Cancelamento manual preserva o histórico.
- Recompensa pode ser marcada como pendente ou entregue.

## Isolamento

Toda ação exige simultaneamente:

- `tenantId` da sessão;
- `adminId` do admin logado;
- indicação pertencente ao mesmo escopo;
- usuário indicado com `createdByAdminId` igual ao admin logado.

## Banco

A alteração é aditiva. Foram criadas:

- `referral_subscription_confirmations`;
- `referral_subscription_events`.

Nenhuma coluna existente foi removida ou alterada.
