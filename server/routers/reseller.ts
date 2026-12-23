import { z } from "zod";
import { assertAdminLimit } from "../_core/adminLimits";
import { ensureSecurityKey } from "../_core/deviceSecurity";
import { router, protectedProcedure } from "../_core/trpc";
import { getDb } from "../db";
import { tenants, users, notifications, groups, userGroups, deliveries, schedules, files, logs, resellers, trustedDevices, adminSecurity } from "../../drizzle/schema";
import { and, eq, inArray, sql, or, desc } from "drizzle-orm";
import { TRPCError } from "@trpc/server";
import { sanitizeBrandingInput } from "../_core/branding";
import { hashPassword, isValidLoginIdOrEmail, isValidPassword } from "../_core/password";
import { assertUserInScopeOrThrow } from "../_core/ownership";
import { resetPasswordAndRevokeSessionsInTransaction, revokeAllUserSessionsInTransaction } from "../_core/authSessions";
import { normalizeSlug } from "../_core/slug";
import { optionalEmailSchema } from "../_core/mediaUrl";
import { storageDelete } from "../storage";

async function getCurrentResellerOrThrow(ctx: any) {
  if (!ctx.user) throw new TRPCError({ code: "UNAUTHORIZED" });
  if (ctx.user.role !== "reseller") throw new TRPCError({ code: "FORBIDDEN", message: "RESELLER_ONLY" });
  const db = await getDb();
  if (!db) throw new TRPCError({ code: "INTERNAL_SERVER_ERROR", message: "DB indisponível" });
  const found = await db.select().from(resellers).where(eq(resellers.userId, ctx.user.id)).limit(1);
  if (!found.length) throw new TRPCError({ code: "FORBIDDEN", message: "Revenda não encontrada" });
  if (found[0].status && found[0].status !== "active") {
    throw new TRPCError({ code: "FORBIDDEN", message: "Revenda suspensa ou inativa" });
  }
  return { db, reseller: found[0] };
}

async function assertTenantBelongsToReseller(db: any, resellerId: number, tenantId: number) {
  const found = await db
    .select({ id: tenants.id })
    .from(tenants)
    .where(and(eq(tenants.id, tenantId), eq(tenants.resellerId as any, resellerId)))
    .limit(1);
  if (!found.length) throw new TRPCError({ code: "FORBIDDEN", message: "Tenant não pertence à sua revenda" });
}

export const resellerRouter = router({
  me: protectedProcedure.query(async ({ ctx }) => {
    if (ctx.user?.role !== "reseller") return null;
    const { reseller } = await getCurrentResellerOrThrow(ctx);
    return reseller;
  }),

  getStats: protectedProcedure.query(async ({ ctx }) => {
    const { db, reseller } = await getCurrentResellerOrThrow(ctx);
    const tenantCount = await db.select({ count: sql<number>`count(*)` }).from(tenants).where(eq(tenants.resellerId as any, reseller.id));
    const userCount = await db.select({ count: sql<number>`count(*)` }).from(users).leftJoin(tenants, eq(users.tenantId, tenants.id)).where(and(or(eq(users.role, "admin"), eq(users.role, "user")), eq(tenants.resellerId as any, reseller.id)));
    const notificationCount = await db
      .select({ count: sql<number>`count(${notifications.id})` })
      .from(notifications)
      .innerJoin(tenants, eq(notifications.tenantId, tenants.id))
      .where(eq(tenants.resellerId as any, reseller.id));
    return {
      totalTenants: Number(tenantCount?.[0]?.count ?? 0),
      totalUsers: Number(userCount?.[0]?.count ?? 0),
      totalNotifications: Number(notificationCount?.[0]?.count ?? 0),
    };
  }),

  listTenants: protectedProcedure.query(async ({ ctx }) => {
    const { db, reseller } = await getCurrentResellerOrThrow(ctx);
    return db.select().from(tenants).where(eq(tenants.resellerId as any, reseller.id)).orderBy(desc(tenants.createdAt));
  }),

  createTenant: protectedProcedure.input(z.object({ name: z.string().trim().min(1, "Nome é obrigatório").max(255), slug: z.string().min(1), plan: z.enum(["basic","pro","enterprise"]).default("basic"), months: z.number().min(1).max(60).default(1) })).mutation(async ({ ctx, input }) => {
    const { db, reseller } = await getCurrentResellerOrThrow(ctx);
    const slug = normalizeSlug(input.slug);
    if (!slug) throw new TRPCError({ code: "BAD_REQUEST", message: "Slug inválido. Use letras/números e hífen." });
    const existing = await db.select({ id: tenants.id }).from(tenants).where(eq(tenants.slug, slug)).limit(1);
    if (existing.length) throw new TRPCError({ code: "CONFLICT", message: "Slug já existe. Escolha outro identificador." });
    const expiry = new Date(); expiry.setMonth(expiry.getMonth() + input.months);
    try {
      const created = await db.insert(tenants).values({ name: input.name, slug, plan: input.plan, resellerId: reseller.id as any, status: "active", subscriptionExpiresAt: expiry }).returning({ id: tenants.id });
      return { success: true, id: created[0]?.id };
    } catch (error: any) {
      if (error?.code === "23505") throw new TRPCError({ code: "CONFLICT", message: "Slug já existe. Escolha outro identificador." });
      throw error;
    }
  }),

  updateTenant: protectedProcedure.input(z.object({ id: z.number(), name: z.string().trim().min(1, "Nome é obrigatório").max(255).optional(), plan: z.enum(["basic","pro","enterprise"]).optional(), status: z.enum(["active","suspended","expired"]).optional(), brandName: z.string().max(255).nullable().optional(), brandLogoUrl: z.string().max(500).nullable().optional(), brandPrimaryColor: z.string().max(32).nullable().optional(), supportPhone: z.string().max(64).nullable().optional(), pixKey: z.string().max(255).nullable().optional(), mercadoPagoLink: z.string().max(500).nullable().optional() })).mutation(async ({ ctx, input }) => {
    const { db, reseller } = await getCurrentResellerOrThrow(ctx);
    await assertTenantBelongsToReseller(db, reseller.id, input.id);
    const patch: any = { updatedAt: new Date() };
    const branding = sanitizeBrandingInput(input);
    if (input.name !== undefined) patch.name = input.name;
    if (input.plan !== undefined) patch.plan = input.plan;
    if (input.status !== undefined) patch.status = input.status;
    if (input.brandName !== undefined) patch.brandName = branding.brandName ?? null;
    if (input.brandLogoUrl !== undefined) {
      patch.brandLogoUrl = branding.brandLogoUrl ?? null;
      if (branding.brandLogoUrl !== `/api/tenant-logo/${input.id}`) {
        patch.brandLogoFileKey = null;
      }
    }
    if (input.brandPrimaryColor !== undefined) patch.brandPrimaryColor = branding.brandPrimaryColor ?? null;
    if (input.supportPhone !== undefined) patch.supportPhone = branding.supportPhone ?? null;
    if (input.pixKey !== undefined) patch.pixKey = branding.pixKey ?? null;
    if (input.mercadoPagoLink !== undefined) patch.mercadoPagoLink = branding.mercadoPagoLink ?? null;
    await db.update(tenants).set(patch).where(and(eq(tenants.id, input.id), eq(tenants.resellerId as any, reseller.id)));
    return { success: true };
  }),

  deleteTenant: protectedProcedure.input(z.number()).mutation(async ({ ctx, input }) => {
    const { db, reseller } = await getCurrentResellerOrThrow(ctx);
    const fileKeysToDelete: string[] = [];
    await db.transaction(async (tx) => {
      const [tenantRow] = await tx
        .select({ id: tenants.id, brandLogoFileKey: tenants.brandLogoFileKey })
        .from(tenants)
        .where(and(eq(tenants.id, input), eq(tenants.resellerId as any, reseller.id)))
        .for("update");
      if (!tenantRow) {
        throw new TRPCError({ code: "FORBIDDEN", message: "Tenant fora do escopo da revenda" });
      }
      if (tenantRow.brandLogoFileKey && tenantRow.brandLogoFileKey.startsWith("uploads/")) {
        fileKeysToDelete.push(tenantRow.brandLogoFileKey);
      }
      const tenantUsers = await tx
        .select({ id: users.id, role: users.role })
        .from(users)
        .where(eq(users.tenantId, input));
      const tenantFiles = await tx
        .select({ fileKey: files.fileKey })
        .from(files)
        .where(eq(files.tenantId, input));
      for (const f of tenantFiles) {
        if (f.fileKey && f.fileKey.startsWith("uploads/")) fileKeysToDelete.push(f.fileKey);
      }
      const tenantGroups = await tx
        .select({ id: groups.id })
        .from(groups)
        .where(eq(groups.tenantId, input));
      const tenantGroupIds = tenantGroups.map((g) => g.id);
      if (tenantGroupIds.length) {
        await tx.delete(userGroups).where(inArray(userGroups.groupId, tenantGroupIds));
      }
      await tx.delete(groups).where(eq(groups.tenantId, input));
      await tx.delete(deliveries).where(eq(deliveries.tenantId, input));
      await tx.delete(notifications).where(eq(notifications.tenantId, input));
      await tx.delete(schedules).where(eq(schedules.tenantId, input));
      await tx.delete(files).where(eq(files.tenantId, input));
      await tx.delete(logs).where(eq(logs.tenantId, input));
      await tx.update(users).set({ tenantId: null, role: "user", updatedAt: new Date() }).where(and(eq(users.tenantId, input), sql`${users.role} <> 'owner'`));
      for (const u of tenantUsers) {
        if (u.role !== "owner") {
          await revokeAllUserSessionsInTransaction(tx, u.id);
          await tx.delete(trustedDevices).where(eq(trustedDevices.userId, u.id));
          await tx.delete(adminSecurity).where(eq(adminSecurity.userId, u.id));
        }
      }
      const deleted = await tx.delete(tenants).where(and(eq(tenants.id, input), eq(tenants.resellerId as any, reseller.id))).returning({ id: tenants.id });
      if (!deleted.length) {
        throw new TRPCError({ code: "FORBIDDEN", message: "Tenant fora do escopo da revenda" });
      }
    });
    for (const fileKey of new Set(fileKeysToDelete)) {
      await storageDelete(fileKey).catch(() => undefined);
    }
    return { success: true };
  }),

  setExpiryDate: protectedProcedure.input(z.object({ id: z.number(), expiresAt: z.string().nullable() })).mutation(async ({ ctx, input }) => {
    const { db, reseller } = await getCurrentResellerOrThrow(ctx);
    await assertTenantBelongsToReseller(db, reseller.id, input.id);
    const expiresAt = input.expiresAt ? new Date(input.expiresAt) : null;
    if (expiresAt && Number.isNaN(expiresAt.getTime())) {
      throw new TRPCError({ code: "BAD_REQUEST", message: "Data de vencimento inválida" });
    }
    const status = expiresAt && expiresAt > new Date() ? "active" : undefined;
    await db.update(tenants).set({ subscriptionExpiresAt: expiresAt, ...(status ? { status } : {}), updatedAt: new Date() }).where(and(eq(tenants.id, input.id), eq(tenants.resellerId as any, reseller.id)));
    return { success: true };
  }),

  renewSubscription: protectedProcedure
    .input(z.object({ tenantId: z.number(), months: z.number().min(1).max(60) }))
    .mutation(async ({ ctx, input }) => {
      const { db, reseller } = await getCurrentResellerOrThrow(ctx);
      await assertTenantBelongsToReseller(db, reseller.id, input.tenantId);
      const result = await db.select().from(tenants).where(eq(tenants.id, input.tenantId)).limit(1);
      if (!result.length) throw new TRPCError({ code: "NOT_FOUND", message: "Tenant não encontrado" });
      const tenant = result[0];
      const currentExpiry = tenant.subscriptionExpiresAt ? new Date(tenant.subscriptionExpiresAt) : new Date();
      const baseDate = currentExpiry > new Date() ? currentExpiry : new Date();
      const newExpiry = new Date(baseDate);
      newExpiry.setMonth(newExpiry.getMonth() + input.months);
      await db.update(tenants).set({ subscriptionExpiresAt: newExpiry, status: "active", updatedAt: new Date() }).where(and(eq(tenants.id, input.tenantId), eq(tenants.resellerId as any, reseller.id)));
      return { success: true, newExpiry };
    }),


  listAdmins: protectedProcedure.query(async ({ ctx }) => {
    const { db, reseller } = await getCurrentResellerOrThrow(ctx);
    return db.select({ id: users.id, openId: users.openId, name: users.name, email: users.email, role: users.role, tenantId: users.tenantId, createdAt: users.createdAt, updatedAt: users.updatedAt, lastSignedIn: users.lastSignedIn }).from(users).leftJoin(tenants, eq(users.tenantId, tenants.id)).where(and(eq(users.role, "admin"), eq(tenants.resellerId as any, reseller.id))).orderBy(desc(users.createdAt));
  }),

  createAdmin: protectedProcedure.input(z.object({ name: z.string().min(1), tenantId: z.number().optional(), loginId: z.string().min(3).max(64), password: z.string().min(4).max(128), email: optionalEmailSchema, role: z.enum(["admin"]).optional() })).mutation(async ({ ctx, input }) => {
    const { db, reseller } = await getCurrentResellerOrThrow(ctx);
    if (!input.tenantId) throw new TRPCError({ code: "BAD_REQUEST", message: "Selecione um tenant" });
    await assertTenantBelongsToReseller(db, reseller.id, input.tenantId);
    const openId = input.loginId.trim().toLowerCase();
    if (!isValidLoginIdOrEmail(openId)) throw new TRPCError({ code: "BAD_REQUEST", message: "Login inválido" });
    if (!isValidPassword(input.password)) throw new TRPCError({ code: "BAD_REQUEST", message: "Senha inválida" });
    const existing = await db.select().from(users).where(eq(users.openId, openId)).limit(1);
    if (existing.length) throw new TRPCError({ code: "CONFLICT", message: "Usuário já existe" });
    const result = await db.transaction(async (tx) => {
      await assertAdminLimit(tx, input.tenantId!);
      return tx.insert(users).values({ openId, email: input.email ? input.email.trim().toLowerCase() : null, name: input.name, role: "admin", tenantId: input.tenantId, loginMethod: "local", passwordHash: hashPassword(input.password) }).returning({ id: users.id });
    });
    const security = await ensureSecurityKey(result[0]?.id || 0);
    return { success: true, userId: result[0]?.id || 0, authorizationKey: security.key };
  }),

  updateAdmin: protectedProcedure.input(z.object({ id: z.number().int().positive(), name: z.string().optional(), email: optionalEmailSchema, tenantId: z.number().int().positive().optional(), role: z.enum(["admin"]).optional() })).mutation(async ({ ctx, input }) => {
    const { db, reseller } = await getCurrentResellerOrThrow(ctx);
    const patch: any = { updatedAt: new Date() };
    if (input.name !== undefined) patch.name = input.name;
    if (input.email !== undefined) patch.email = input.email.trim().toLowerCase();
    if (input.tenantId !== undefined) patch.tenantId = input.tenantId;
    await db.transaction(async (tx) => {
      const target = await assertUserInScopeOrThrow(tx, ctx.user, input.id, ["admin"]);
      if (!target.tenantId) throw new TRPCError({ code: "FORBIDDEN", message: "Usuário sem tenant fora do seu escopo" });
      await assertTenantBelongsToReseller(tx, reseller.id, target.tenantId as number);
      if (input.tenantId !== undefined) {
        await assertTenantBelongsToReseller(tx, reseller.id, input.tenantId);
        await assertAdminLimit(tx, input.tenantId, input.id);
      }
      const tenantChanged = input.tenantId !== undefined && Number(input.tenantId) !== Number(target.tenantId);
      const updated = await tx.update(users).set(patch)
        .where(and(
          eq(users.id, input.id),
          eq(users.role, "admin"),
          eq(users.tenantId, target.tenantId),
          sql`exists (select 1 from ${tenants} where ${tenants.id} = ${users.tenantId} and ${tenants.resellerId} = ${reseller.id})`,
        ))
        .returning({ id: users.id });
      if (!updated.length) {
        throw new TRPCError({ code: "FORBIDDEN", message: "Usuário fora do escopo da revenda" });
      }
      if (tenantChanged) {
        await tx.update(schedules)
          .set({ isActive: false, nextRunAt: null })
          .where(and(eq(schedules.createdBy, input.id), eq(schedules.tenantId, target.tenantId as number), eq(schedules.isActive, true)));
        await revokeAllUserSessionsInTransaction(tx, input.id);
      }
    });
    return { success: true };
  }),

  resetAdminPassword: protectedProcedure.input(z.object({ id: z.number(), password: z.string().min(4).max(128) })).mutation(async ({ ctx, input }) => {
    const { db, reseller } = await getCurrentResellerOrThrow(ctx);
    if (!isValidPassword(input.password)) {
      throw new TRPCError({ code: "BAD_REQUEST", message: "Senha inválida. Use apenas letras, números e ; . _ -" });
    }
    const passwordHash = hashPassword(input.password);
    await db.transaction(async tx => {
      const target = await assertUserInScopeOrThrow(tx, ctx.user, input.id, ["admin"]);
      if (target.tenantId) await assertTenantBelongsToReseller(tx, reseller.id, target.tenantId as number);
      if (!target.tenantId) throw new TRPCError({ code: "FORBIDDEN", message: "Usuário sem tenant fora do seu escopo" });

      await resetPasswordAndRevokeSessionsInTransaction(tx, input.id, async sessionTx => {
        const updated = await sessionTx.update(users).set({ passwordHash, updatedAt: new Date() })
          .where(and(eq(users.id, input.id), eq(users.role, "admin"), eq(users.tenantId, target.tenantId),
            sql`exists (select 1 from ${tenants} where ${tenants.id} = ${users.tenantId} and ${tenants.resellerId} = ${reseller.id})`))
          .returning({ id: users.id });
        if (!updated.length) throw new TRPCError({ code: "FORBIDDEN", message: "Usuário fora do escopo da revenda" });
      });
      await tx.delete(trustedDevices).where(eq(trustedDevices.userId, input.id));
    });
    return { success: true, devicesRevoked: true };
  }),

  deleteAdmin: protectedProcedure.input(z.number().int().positive()).mutation(async ({ ctx, input }) => {
    const { db, reseller } = await getCurrentResellerOrThrow(ctx);
    await db.transaction(async (tx) => {
      const target = await assertUserInScopeOrThrow(tx, ctx.user, input, ["admin"]);
      if (!target.tenantId) throw new TRPCError({ code: "FORBIDDEN", message: "Usuário sem tenant fora do seu escopo" });
      await assertTenantBelongsToReseller(tx, reseller.id, target.tenantId as number);
      const updated = await tx.update(users)
        .set({ role: "user", tenantId: null, updatedAt: new Date() })
        .where(and(
          eq(users.id, input),
          eq(users.role, "admin"),
          eq(users.tenantId, target.tenantId),
          sql`exists (select 1 from ${tenants} where ${tenants.id} = ${users.tenantId} and ${tenants.resellerId} = ${reseller.id})`,
        ))
        .returning({ id: users.id });
      if (!updated.length) {
        throw new TRPCError({ code: "FORBIDDEN", message: "Usuário fora do escopo da revenda" });
      }
      await tx.update(schedules)
        .set({ isActive: false, nextRunAt: null })
        .where(and(eq(schedules.createdBy, input), eq(schedules.tenantId, target.tenantId as number), eq(schedules.isActive, true)));
      await revokeAllUserSessionsInTransaction(tx, input);
      await tx.delete(trustedDevices).where(eq(trustedDevices.userId, input));
      await tx.delete(adminSecurity).where(eq(adminSecurity.userId, input));
    });
    return { success: true };
  }),
});
