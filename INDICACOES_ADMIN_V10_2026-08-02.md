# Indicações no painel administrativo

A versão adiciona a rota `/referrals` e o item **Indicações** no menu do admin.

## Dados exibidos

- usuário que gerou o convite;
- data de criação do convite;
- data em que o link foi aberto;
- usuário criado pelo convite;
- data da criação da conta;
- pagamento aprovado, somente quando `payments.userId` estiver explicitamente ligado ao usuário indicado.

## Isolamento

A listagem exige simultaneamente o `tenantId` da sessão e o `adminId` da sessão. O convidado também é revalidado como usuário do mesmo tenant e criado pelo mesmo admin.

## Observação sobre assinatura

O cadastro pelo convite não é tratado como pagamento. A indicação só aparece como assinatura confirmada quando existe um registro `payments` aprovado e vinculado diretamente ao usuário indicado. Cobranças do tenant ou do administrador não são usadas para marcar o cliente final como assinante.
