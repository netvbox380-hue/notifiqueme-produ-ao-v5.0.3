# Notas da sessão de finalização (13/12/2026, parte 2)

## Estado inicial verificado
- Repo `netvbox380-hue/notifiqueme-produ-ao-v5.0.3`, clone limpo.
- HEAD `b4d4d1c32d04deee11a20f7512de60be2c75ab06` (main), igual ao informado.
- CI `49145061479` verde (Android CI). PWA CI também verde.
- Checkpoints remotos `backup/main-*` preservados.

## Ambiente de build
- Sem KVM/emulador (aarch64). SDK em /home/ubuntu/android-sdk (platform 36, build-tools 36.0.0).
- JDK 17 Temurin em /home/ubuntu/tools/jdk-17.0.21.1+2; Gradle 8.11.1 em /home/ubuntu/tools/gradle-8.11.1.
- Compilar: `cd android && ANDROID_HOME=/home/ubuntu/android-sdk JAVA_HOME=/home/ubuntu/tools/jdk-17.0.21.1+2 ~/tools/gradle-8.11.1/bin/gradle --no-daemon -q :app:compileDebugKotlin`.

## Descobertas de paridade
- PWA `/messages` e `/conversations` renderizam a MESMA página `Notifications.tsx` (AdminNotifications reexporta Notifications).
  - Layout: busca global (max-w-xl), seletor de tenant (owner), botão apagar enviadas, "Nova mensagem";
    card "Enviadas" + "N mensagens"; grid `md:grid-cols-[340px_1fr]` com rail de conversas e detalhe;
    mobile alterna lista/detalhe com "Voltar para conversas".
  - Threads agrupadas por destinatário único (user), grupo único (group) e campanha (campaign:<id>).
  - Owner: `superadmin.listTenants` + tenantId em notifications.list/send; default = primeiro tenant.
- Schedule PWA: owner seleciona tenant; schedules.list exige tenantId para owner; usuários via superadmin.listAdmins (filtro tenant), grupos via superadmin.listGroupsByTenant.
- Backend:
  - `notifications.list` aceita tenantId para owner (filtra createdBy=owner).
  - `schedules.*` exige tenantId para owner.
  - `tenant.listMyUsers`, `groups.list`, `tenant.listLogs`, `billing.*`, `tenant.getUsageToday` exigem admin de tenant (requireTenantAdmin/tenantUser) -> owner recebe FORBIDDEN; a PWA mostra erro nessas rotas.
  - `marketing.list` suporta owner (templates globais); `tenant.getSubscription` retorna isSuperAdmin para owner.
  - `security` permite admin/reseller/owner via ADMIN_ROLES, mas devices/events usam tenant do admin.
- Dashboard PWA para owner usa superadmin.getStats (3 cards) + banner owner.
- Nav PWA: owner = baseNavItems + "Área do Dono"; reseller = ["Área da Revenda", "Admins dos Clientes"].
  Indicações só aparece para admin (não owner/reseller).

## Implementado nesta sessão
- `NativeThreads.kt`: agregação pura de threads (mesma regra da PWA), + testes `NativeThreadsTest` (9 casos).
- `NativeConversationsContent.kt`: tela de Conversas com busca, seletor de tenant do owner, rail 340dp,
  detalhe com itens, mapa de entregas, anexos, feedback, paginação, diálogo de limpeza, mobile lista/detalhe.
- `NativeSentMessage` estendido (singleRecipient, groupNames, targetIds, targetType, mídias).
- `NativeMessagesViewModel.refresh(ownerTenantId)` e purge com tenantId.
- `NativeSchedulesViewModel.refresh(ownerTenantId)` + tenantId em create/update/toggle/delete/timeline;
  listAdmins/listGroupsByTenant para owner.
- `NativeOwnerTenantsViewModel` (superadmin.listTenants).
- MainActivity: ownerTenantId (rememberSaveable), cargas por perfil, ações com tenant.
- Users do owner -> página "Admins dos Clientes" (management onlyAdmins).
- Groups/Logs do owner -> página explicativa de restrição do backend (mesmo comportamento da PWA).
- Billing: owner carrega getSubscription (isSuperAdmin), pula billing.status/history/usage e mostra banner.
- Marketing: carrega também para owner.
- Teste de capturas JVM via Robolectric (`NativeScreenshotTest`).
