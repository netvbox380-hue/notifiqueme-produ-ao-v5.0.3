import { createHash, randomBytes } from "node:crypto";
import { z } from "zod";
import { and, count, desc, eq, gt, inArray } from "drizzle-orm";
import { TRPCError } from "@trpc/server";
import { adminProcedure, protectedProcedure, publicProcedure, router } from "../_core/trpc";
import { getDb } from "../db";
import { payments, referralInvites, referralSubscriptionConfirmations, referralSubscriptionEvents, tenants, users } from "../../drizzle/schema";
import { hashPassword, isValidLoginIdOrEmail, isValidPassword } from "../_core/password";
import { assertRateLimit } from "../_core/rateLimit";
import { requestIp } from "../_core/requestIp";
import { ENV } from "../_core/env";
import { getTenantStatusInfo } from "../_core/tenantAccess";
import { getTenantPlanLimits } from "../_core/credits";
import { optionalEmailSchema } from "../_core/mediaUrl";

const PLAY_STORE_URL = "https://play.google.com/store/apps/details?id=work.notifique_me.twa";
const tokenHash = (value: string) => createHash("sha256").update(value).digest("hex");

export const referralsRouter = router({
  createInvite: protectedProcedure.mutation(async ({ ctx }) => {
    if (ctx.user.role !== "user") throw new TRPCError({ code: "FORBIDDEN", message: "Apenas usuários comuns podem indicar." });
    if (!ctx.user.tenantId || !ctx.user.createdByAdminId) throw new TRPCError({ code: "BAD_REQUEST", message: "Conta sem empresa responsável." });
    await assertRateLimit({ req: ctx.req, key: "referral.create", scope: String(ctx.user.id), limit: 10, windowMs: 24 * 60 * 60_000 });
    const db = await getDb();
    if (!db) throw new TRPCError({ code: "INTERNAL_SERVER_ERROR" });

    // Defesa em profundidade: o usuário que indica precisa continuar vinculado
    // ao mesmo admin/tenant da sessão no momento em que o convite é criado.
    const [ownerAdmin] = await db.select({ id: users.id, tenantId: users.tenantId, role: users.role })
      .from(users)
      .where(and(
        eq(users.id, ctx.user.createdByAdminId),
        eq(users.tenantId, ctx.user.tenantId),
        eq(users.role, "admin"),
      ))
      .limit(1);
    if (!ownerAdmin) throw new TRPCError({ code: "FORBIDDEN", message: "Administrador responsável inválido." });

    const [openInvites] = await db
      .select({ value: count() })
      .from(referralInvites)
      .where(and(
        eq(referralInvites.inviterUserId, ctx.user.id),
        inArray(referralInvites.status, ["pending", "opened"]),
        gt(referralInvites.expiresAt, new Date()),
      ));
    if (Number(openInvites?.value ?? 0) >= 20) {
      throw new TRPCError({
        code: "TOO_MANY_REQUESTS",
        message: "Você já possui muitos convites pendentes. Aguarde a utilização ou expiração antes de gerar novos.",
      });
    }

    const rawToken = randomBytes(32).toString("base64url");
    const expiresAt = new Date(Date.now() + 7 * 24 * 60 * 60_000);
    const [row] = await db.insert(referralInvites).values({
      tenantId: ctx.user.tenantId,
      adminId: ctx.user.createdByAdminId,
      inviterUserId: ctx.user.id,
      tokenHash: tokenHash(rawToken),
      status: "pending",
      expiresAt,
      createdAt: new Date(),
      updatedAt: new Date(),
    }).returning({ id: referralInvites.id });
    const base = (ENV.appUrl || `${ctx.req.protocol || "https"}://${ctx.req.get?.("host") || ""}`).replace(/\/$/, "");
    const inviteUrl = `${base}/convite/${rawToken}`;
    return { id: row.id, inviteUrl, playStoreUrl: PLAY_STORE_URL, iphoneUrl: inviteUrl, expiresAt };
  }),

  preview: publicProcedure.input(z.object({ token: z.string().min(20).max(200) })).query(async ({ ctx, input }) => {
    await assertRateLimit({ req: ctx.req, key: "referral.preview", scope: requestIp(ctx.req) || "unknown", limit: 60, windowMs: 60 * 60_000 });
    const db = await getDb(); if (!db) throw new TRPCError({ code: "INTERNAL_SERVER_ERROR" });
    const [invite] = await db.select().from(referralInvites).where(eq(referralInvites.tokenHash, tokenHash(input.token))).limit(1);
    if (!invite || invite.status === "revoked" || invite.status === "accepted" || invite.expiresAt < new Date()) throw new TRPCError({ code: "NOT_FOUND", message: "Convite inválido ou expirado." });
    const tenantStatus = await getTenantStatusInfo(invite.tenantId);
    if (tenantStatus.effectiveStatus !== "active") throw new TRPCError({ code: "NOT_FOUND", message: "Convite inválido ou expirado." });
    if (!invite.openedAt) await db.update(referralInvites).set({ openedAt: new Date(), status: "opened", updatedAt: new Date() }).where(eq(referralInvites.id, invite.id));
    const [tenant] = await db.select({ name: tenants.name, brandName: tenants.brandName, brandLogoUrl: tenants.brandLogoUrl }).from(tenants).where(eq(tenants.id, invite.tenantId)).limit(1);
    const [inviter] = await db.select({ name: users.name }).from(users).where(eq(users.id, invite.inviterUserId)).limit(1);
    return { companyName: tenant?.brandName || tenant?.name || "Notifique-me", companyLogo: tenant?.brandLogoUrl || null, inviterName: inviter?.name || "um cliente", expiresAt: invite.expiresAt, playStoreUrl: PLAY_STORE_URL };
  }),

  accept: publicProcedure.input(z.object({ token: z.string().min(20).max(200), name: z.string().min(2).max(255), loginId: z.string().min(3).max(64), password: z.string().min(4).max(128), email: optionalEmailSchema })).mutation(async ({ ctx, input }) => {
    await assertRateLimit({ req: ctx.req, key: "referral.accept", scope: requestIp(ctx.req) || "unknown", limit: 8, windowMs: 60 * 60_000 });
    const openId = input.loginId.trim().toLowerCase();
    if (!isValidLoginIdOrEmail(openId) || !isValidPassword(input.password)) throw new TRPCError({ code: "BAD_REQUEST", message: "Usuário ou senha inválidos." });
    const db = await getDb(); if (!db) throw new TRPCError({ code: "INTERNAL_SERVER_ERROR" });
    return db.transaction(async (tx) => {
      const [invite] = await tx.select().from(referralInvites).where(eq(referralInvites.tokenHash, tokenHash(input.token))).for("update").limit(1);
      if (!invite || invite.status === "accepted" || invite.status === "revoked" || invite.expiresAt < new Date()) throw new TRPCError({ code: "NOT_FOUND", message: "Convite inválido ou expirado." });

      const tenantStatus = await getTenantStatusInfo(invite.tenantId);
      if (tenantStatus.effectiveStatus !== "active") {
        throw new TRPCError({ code: "FORBIDDEN", message: "Esta empresa não está ativa para aceitar convites no momento." });
      }

      // O convite não pode mudar de escopo por dados antigos ou inconsistentes.
      const [inviter] = await tx.select({ id: users.id })
        .from(users)
        .where(and(
          eq(users.id, invite.inviterUserId),
          eq(users.tenantId, invite.tenantId),
          eq(users.createdByAdminId, invite.adminId),
          eq(users.role, "user"),
        ))
        .limit(1);
      const [admin] = await tx.select({ id: users.id })
        .from(users)
        .where(and(
          eq(users.id, invite.adminId),
          eq(users.tenantId, invite.tenantId),
          eq(users.role, "admin"),
        ))
        .limit(1);
      if (!inviter || !admin) throw new TRPCError({ code: "FORBIDDEN", message: "Convite sem vínculo válido." });

      // Lock tenant row to serialize concurrent creations against the plan's maxUsers limit.
      await tx.select({ id: tenants.id }).from(tenants).where(eq(tenants.id, invite.tenantId)).for("update");
      const { limits } = await getTenantPlanLimits(invite.tenantId, tx as any);
      const [currentUsersCount] = await tx
        .select({ value: count() })
        .from(users)
        .where(and(eq(users.tenantId, invite.tenantId), eq(users.role, "user")));
      if (Number(currentUsersCount?.value ?? 0) >= limits.maxUsers) {
        throw new TRPCError({
          code: "FORBIDDEN",
          message: "Esta empresa atingiu o limite de usuários do plano atual.",
        });
      }

      const exists = await tx.select({ id: users.id }).from(users).where(eq(users.openId, openId)).limit(1);
      if (exists.length) throw new TRPCError({ code: "CONFLICT", message: "Esse usuário já existe." });
      const [created] = await tx.insert(users).values({ tenantId: invite.tenantId, createdByAdminId: invite.adminId, openId, name: input.name.trim(), email: input.email?.trim().toLowerCase() || null, role: "user", loginMethod: "local", passwordHash: hashPassword(input.password), createdAt: new Date(), updatedAt: new Date(), lastSignedIn: new Date() } as any).returning({ id: users.id });
      await tx.update(referralInvites).set({ invitedUserId: created.id, recipientName: input.name.trim(), recipientEmail: input.email?.trim().toLowerCase() || null, status: "accepted", acceptedAt: new Date(), updatedAt: new Date() }).where(eq(referralInvites.id, invite.id));
      return { success: true, loginId: openId };
    });
  }),

  adminList: adminProcedure.query(async ({ ctx }) => {
    const db = await getDb();
    if (!db || !ctx.user.tenantId) return [];
    const tenantId = Number(ctx.user.tenantId);
    const adminId = Number(ctx.user.id);

    // O isolamento é duplo: tenant atual + admin responsável pela indicação.
    const rows = await db
      .select({ invite: referralInvites, inviterName: users.name, inviterOpenId: users.openId })
      .from(referralInvites)
      .leftJoin(users, eq(users.id, referralInvites.inviterUserId))
      .where(and(eq(referralInvites.tenantId, tenantId), eq(referralInvites.adminId, adminId)))
      .orderBy(desc(referralInvites.createdAt));

    const inviteIds = rows.map(({ invite }) => invite.id);
    const invitedIds = rows
      .map(({ invite }) => invite.invitedUserId)
      .filter((id): id is number => typeof id === "number" && id > 0);

    const invitedUsers = invitedIds.length
      ? await db
          .select({ id: users.id, name: users.name, openId: users.openId, email: users.email, createdAt: users.createdAt })
          .from(users)
          .where(and(inArray(users.id, invitedIds), eq(users.tenantId, tenantId), eq(users.createdByAdminId, adminId), eq(users.role, "user")))
      : [];

    // Mercado Pago só confirma quando o pagamento aprovado estiver explicitamente
    // vinculado ao usuário indicado e ao mesmo tenant.
    const approvedPayments = invitedIds.length
      ? await db
          .select({
            id: payments.id,
            userId: payments.userId,
            kind: payments.kind,
            plan: payments.plan,
            amountCents: payments.amountCents,
            currency: payments.currency,
            status: payments.status,
            paidAt: payments.paidAt,
            createdAt: payments.createdAt,
          })
          .from(payments)
          .where(and(eq(payments.tenantId, tenantId), inArray(payments.userId, invitedIds), eq(payments.status, "approved")))
          .orderBy(desc(payments.paidAt), desc(payments.createdAt))
      : [];

    const manualRows = inviteIds.length
      ? await db
          .select()
          .from(referralSubscriptionConfirmations)
          .where(and(
            inArray(referralSubscriptionConfirmations.referralInviteId, inviteIds),
            eq(referralSubscriptionConfirmations.tenantId, tenantId),
            eq(referralSubscriptionConfirmations.adminId, adminId)
          ))
      : [];

    const actorIds = Array.from(new Set(manualRows.flatMap((row) => [row.confirmedByAdminId, row.canceledByAdminId, row.rewardUpdatedByAdminId]).filter((id): id is number => Boolean(id))));
    const actorRows = actorIds.length
      ? await db.select({ id: users.id, name: users.name, openId: users.openId }).from(users).where(inArray(users.id, actorIds))
      : [];

    const events = inviteIds.length
      ? await db
          .select()
          .from(referralSubscriptionEvents)
          .where(and(
            inArray(referralSubscriptionEvents.referralInviteId, inviteIds),
            eq(referralSubscriptionEvents.tenantId, tenantId),
            eq(referralSubscriptionEvents.adminId, adminId)
          ))
          .orderBy(desc(referralSubscriptionEvents.createdAt))
      : [];

    const userById = new Map(invitedUsers.map((user) => [user.id, user]));
    const actorById = new Map(actorRows.map((user) => [user.id, user]));
    const paymentByUserId = new Map<number, (typeof approvedPayments)[number]>();
    for (const payment of approvedPayments) {
      if (payment.userId && !paymentByUserId.has(payment.userId)) paymentByUserId.set(payment.userId, payment);
    }
    const manualByInviteId = new Map(manualRows.map((row) => [row.referralInviteId, row]));
    const eventsByInviteId = new Map<number, typeof events>();
    for (const event of events) {
      const current = eventsByInviteId.get(event.referralInviteId) ?? [];
      current.push(event);
      eventsByInviteId.set(event.referralInviteId, current);
    }

    return rows.map(({ invite, inviterName, inviterOpenId }) => {
      const invitedUser = invite.invitedUserId ? userById.get(invite.invitedUserId) ?? null : null;
      const payment = invite.invitedUserId ? paymentByUserId.get(invite.invitedUserId) ?? null : null;
      const confirmationRecord = manualByInviteId.get(invite.id) ?? null;
      const activeConfirmation = confirmationRecord && !confirmationRecord.canceledAt ? confirmationRecord : null;
      const activeManual = activeConfirmation?.source === "manual" ? activeConfirmation : null;
      const confirmedBy = activeManual ? actorById.get(activeManual.confirmedByAdminId) ?? null : null;

      const subscription = payment
        ? {
            confirmed: true,
            source: "mercado_pago" as const,
            paymentId: payment.id,
            kind: payment.kind,
            plan: payment.plan,
            amountCents: payment.amountCents,
            currency: payment.currency,
            paidAt: payment.paidAt ?? payment.createdAt,
            rewardStatus: confirmationRecord?.rewardStatus ?? "pending",
          }
        : activeManual
          ? {
              confirmed: true,
              source: "manual" as const,
              confirmationId: activeManual.id,
              paymentMethod: activeManual.paymentMethod,
              amountCents: activeManual.amountCents,
              currency: activeManual.currency,
              note: activeManual.note,
              paidAt: activeManual.confirmedAt,
              confirmedBy,
              rewardStatus: activeManual.rewardStatus,
              rewardUpdatedAt: activeManual.rewardUpdatedAt,
            }
          : { confirmed: false, rewardStatus: confirmationRecord?.rewardStatus ?? "pending" };

      const { tokenHash: _omitTokenHash, ...safeInvite } = invite;
      return {
        ...safeInvite,
        inviterName,
        inviterOpenId,
        invitedUser,
        subscription,
        manualConfirmation: confirmationRecord
          ? {
              ...confirmationRecord,
              confirmedBy: actorById.get(confirmationRecord.confirmedByAdminId) ?? null,
              canceledBy: confirmationRecord.canceledByAdminId ? actorById.get(confirmationRecord.canceledByAdminId) ?? null : null,
              rewardUpdatedBy: confirmationRecord.rewardUpdatedByAdminId ? actorById.get(confirmationRecord.rewardUpdatedByAdminId) ?? null : null,
            }
          : null,
        events: eventsByInviteId.get(invite.id) ?? [],
      };
    });
  }),

  confirmSubscriptionManual: adminProcedure
    .input(z.object({
      inviteId: z.number().int().positive(),
      paymentMethod: z.enum(["pix", "cash", "card", "transfer", "other"]),
      amountCents: z.number().int().min(0).max(100_000_000).optional(),
      note: z.string().trim().max(500).optional(),
    }))
    .mutation(async ({ ctx, input }) => {
      const db = await getDb();
      if (!db || !ctx.user.tenantId) throw new TRPCError({ code: "UNAUTHORIZED" });
      const tenantId = Number(ctx.user.tenantId);
      const adminId = Number(ctx.user.id);

      return db.transaction(async (tx) => {
        const [invite] = await tx
          .select()
          .from(referralInvites)
          .where(and(eq(referralInvites.id, input.inviteId), eq(referralInvites.tenantId, tenantId), eq(referralInvites.adminId, adminId)))
          .for("update")
          .limit(1);
        if (!invite) throw new TRPCError({ code: "NOT_FOUND", message: "Indicação não encontrada." });
        if (invite.status !== "accepted" || !invite.invitedUserId) throw new TRPCError({ code: "BAD_REQUEST", message: "A conta indicada ainda não foi criada." });

        const [invitedUser] = await tx.select({ id: users.id }).from(users).where(and(
          eq(users.id, invite.invitedUserId), eq(users.tenantId, tenantId), eq(users.createdByAdminId, adminId), eq(users.role, "user")
        )).limit(1);
        if (!invitedUser) throw new TRPCError({ code: "FORBIDDEN", message: "Usuário indicado fora do seu escopo." });

        const [approved] = await tx.select({ id: payments.id }).from(payments).where(and(
          eq(payments.tenantId, tenantId), eq(payments.userId, invite.invitedUserId), eq(payments.status, "approved")
        )).limit(1);
        if (approved) throw new TRPCError({ code: "CONFLICT", message: "A assinatura já foi confirmada automaticamente pelo Mercado Pago." });

        const [existing] = await tx.select().from(referralSubscriptionConfirmations)
          .where(and(eq(referralSubscriptionConfirmations.referralInviteId, invite.id), eq(referralSubscriptionConfirmations.tenantId, tenantId), eq(referralSubscriptionConfirmations.adminId, adminId)))
          .for("update").limit(1);
        if (existing && !existing.canceledAt) throw new TRPCError({ code: "CONFLICT", message: "Esta assinatura já foi confirmada manualmente." });

        const now = new Date();
        const values = {
          tenantId,
          adminId,
          invitedUserId: invite.invitedUserId,
          source: "manual",
          paymentMethod: input.paymentMethod,
          amountCents: input.amountCents ?? null,
          currency: "BRL",
          note: input.note?.trim() || null,
          confirmedAt: now,
          confirmedByAdminId: adminId,
          canceledAt: null,
          canceledByAdminId: null,
          cancelReason: null,
          rewardStatus: existing?.rewardStatus ?? "pending",
          updatedAt: now,
        } as const;

        const [confirmation] = existing
          ? await tx.update(referralSubscriptionConfirmations).set(values).where(eq(referralSubscriptionConfirmations.id, existing.id)).returning()
          : await tx.insert(referralSubscriptionConfirmations).values({ referralInviteId: invite.id, ...values, createdAt: now }).returning();

        await tx.insert(referralSubscriptionEvents).values({
          confirmationId: confirmation.id,
          referralInviteId: invite.id,
          tenantId,
          adminId,
          actorAdminId: adminId,
          eventType: "confirmed_manual",
          metadata: { paymentMethod: input.paymentMethod, amountCents: input.amountCents ?? null, note: input.note?.trim() || null },
          createdAt: now,
        });
        return { success: true };
      });
    }),

  cancelManualSubscription: adminProcedure
    .input(z.object({ inviteId: z.number().int().positive(), reason: z.string().trim().max(500).optional() }))
    .mutation(async ({ ctx, input }) => {
      const db = await getDb();
      if (!db || !ctx.user.tenantId) throw new TRPCError({ code: "UNAUTHORIZED" });
      const tenantId = Number(ctx.user.tenantId);
      const adminId = Number(ctx.user.id);
      return db.transaction(async (tx) => {
        const [invite] = await tx.select({ id: referralInvites.id }).from(referralInvites).where(and(
          eq(referralInvites.id, input.inviteId), eq(referralInvites.tenantId, tenantId), eq(referralInvites.adminId, adminId)
        )).limit(1);
        if (!invite) throw new TRPCError({ code: "NOT_FOUND", message: "Indicação não encontrada." });
        const [confirmation] = await tx.select().from(referralSubscriptionConfirmations).where(and(
          eq(referralSubscriptionConfirmations.referralInviteId, input.inviteId),
          eq(referralSubscriptionConfirmations.tenantId, tenantId),
          eq(referralSubscriptionConfirmations.adminId, adminId)
        )).for("update").limit(1);
        if (!confirmation || confirmation.canceledAt) throw new TRPCError({ code: "BAD_REQUEST", message: "Não existe confirmação manual ativa para cancelar." });
        if (confirmation.source !== "manual") throw new TRPCError({ code: "BAD_REQUEST", message: "Apenas confirmações manuais podem ser canceladas por esta ação." });
        const now = new Date();
        await tx.update(referralSubscriptionConfirmations).set({
          canceledAt: now,
          canceledByAdminId: adminId,
          cancelReason: input.reason?.trim() || null,
          updatedAt: now,
        }).where(eq(referralSubscriptionConfirmations.id, confirmation.id));
        await tx.insert(referralSubscriptionEvents).values({
          confirmationId: confirmation.id,
          referralInviteId: input.inviteId,
          tenantId,
          adminId,
          actorAdminId: adminId,
          eventType: "canceled_manual",
          metadata: { reason: input.reason?.trim() || null },
          createdAt: now,
        });
        return { success: true };
      });
    }),

  setRewardStatus: adminProcedure
    .input(z.object({ inviteId: z.number().int().positive(), status: z.enum(["pending", "delivered"]), note: z.string().trim().max(500).optional() }))
    .mutation(async ({ ctx, input }) => {
      const db = await getDb();
      if (!db || !ctx.user.tenantId) throw new TRPCError({ code: "UNAUTHORIZED" });
      const tenantId = Number(ctx.user.tenantId);
      const adminId = Number(ctx.user.id);
      return db.transaction(async (tx) => {
        const [invite] = await tx.select().from(referralInvites).where(and(
          eq(referralInvites.id, input.inviteId), eq(referralInvites.tenantId, tenantId), eq(referralInvites.adminId, adminId)
        )).limit(1);
        if (!invite || !invite.invitedUserId) throw new TRPCError({ code: "NOT_FOUND", message: "Indicação convertida não encontrada." });

        const [payment] = await tx.select({ id: payments.id }).from(payments).where(and(
          eq(payments.tenantId, tenantId), eq(payments.userId, invite.invitedUserId), eq(payments.status, "approved")
        )).limit(1);
        const [existing] = await tx.select().from(referralSubscriptionConfirmations).where(and(
          eq(referralSubscriptionConfirmations.referralInviteId, invite.id),
          eq(referralSubscriptionConfirmations.tenantId, tenantId),
          eq(referralSubscriptionConfirmations.adminId, adminId)
        )).for("update").limit(1);
        if (!payment && (!existing || existing.canceledAt)) throw new TRPCError({ code: "BAD_REQUEST", message: "Confirme a assinatura antes de registrar a recompensa." });

        const now = new Date();
        let confirmation = existing;
        if (!confirmation) {
          [confirmation] = await tx.insert(referralSubscriptionConfirmations).values({
            referralInviteId: invite.id,
            tenantId,
            adminId,
            invitedUserId: invite.invitedUserId,
            source: "mercado_pago",
            paymentMethod: "mercado_pago",
            amountCents: null,
            currency: "BRL",
            note: null,
            confirmedAt: now,
            confirmedByAdminId: adminId,
            rewardStatus: input.status,
            rewardUpdatedAt: now,
            rewardUpdatedByAdminId: adminId,
            createdAt: now,
            updatedAt: now,
          }).returning();
        } else {
          [confirmation] = await tx.update(referralSubscriptionConfirmations).set({
            rewardStatus: input.status,
            rewardUpdatedAt: now,
            rewardUpdatedByAdminId: adminId,
            updatedAt: now,
          }).where(eq(referralSubscriptionConfirmations.id, confirmation.id)).returning();
        }
        await tx.insert(referralSubscriptionEvents).values({
          confirmationId: confirmation.id,
          referralInviteId: invite.id,
          tenantId,
          adminId,
          actorAdminId: adminId,
          eventType: input.status === "delivered" ? "reward_delivered" : "reward_pending",
          metadata: { note: input.note?.trim() || null },
          createdAt: now,
        });
        return { success: true };
      });
    }),
});
