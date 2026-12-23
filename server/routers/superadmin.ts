import { z } from "zod";
import { assertAdminLimit } from "../_core/adminLimits";
import { ensureSecurityKey } from "../_core/deviceSecurity";
import { router, ownerProcedure } from "../_core/trpc";
import { getDb } from "../db";
import { tenants, users, notifications, groups, userGroups, deliveries, schedules, files, logs, resellers, trustedDevices, adminSecurity } from "../../drizzle/schema";
import { eq, sql, count, or, and, inArray } from "drizzle-orm";
import { TRPCError } from "@trpc/server";
import { sanitizeBrandingInput } from "../_core/branding";
import { isValidLoginIdOrEmail, isValidPassword, hashPassword } from "../_core/password";
import { resetPasswordAndRevokeSessionsInTransaction, revokeAllUserSessionsInTransaction } from "../_core/authSessions";
import { normalizeSlug } from "../_core/slug";
import { optionalEmailSchema } from "../_core/mediaUrl";
import { storageDelete } from "../storage";



export const superAdminRouter = router({
  /**
   * Estatísticas globais do sistema
   */
  getStats: ownerProcedure.query(async () => {
    const db = await getDb();
    if (!db) {
      throw new TRPCError({
        code: "INTERNAL_SERVER_ERROR",
        message: "Banco de dados não disponível",
      });
    }

    try {
      const [tenantCount] = await db.select({ value: count() }).from(tenants);
      const [userCount] = await db.select({ value: count() }).from(users);
      const [notifCount] = await db.select({ value: count() }).from(notifications);

      return {
        totalTenants: tenantCount?.value || 0,
        totalUsers: userCount?.value || 0,
        totalNotifications: notifCount?.value || 0,
      };
    } catch (error) {
      console.error("[SuperAdmin] Erro ao obter stats:", error);
      return {
        totalTenants: 0,
        totalUsers: 0,
        totalNotifications: 0,
      };
    }
  }),

  /**
   * Listar todos os tenants
   */
  listTenants: ownerProcedure.query(async () => {
    const db = await getDb();
    if (!db) return [];

    try {
      return await db.select().from(tenants).orderBy(sql`${tenants.createdAt} DESC`);
    } catch (error) {
      console.error("[SuperAdmin] Erro ao listar tenants:", error);
      return [];
    }
  }),

  /**
   * Criar novo tenant
   */
  createTenant: ownerProcedure
    .input(
      z.object({
        name: z.string().min(1, "Nome é obrigatório"),
        slug: z.string().min(1, "Slug é obrigatório"),
        plan: z.enum(["basic", "pro", "enterprise"]),
        months: z.number().min(1, "Mínimo 1 mês"),
      })
    )
    .mutation(async ({ input }) => {
      const db = await getDb();
      if (!db) {
        throw new TRPCError({
          code: "INTERNAL_SERVER_ERROR",
          message: "Banco de dados não disponível",
        });
      }

      const slug = normalizeSlug(input.slug);
      if (!slug) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: "Slug inválido. Use letras/números e hífen.",
        });
      }

      const existing = await db.select().from(tenants).where(eq(tenants.slug, slug)).limit(1);

      if (existing.length > 0) {
        throw new TRPCError({
          code: "CONFLICT",
          message: "Slug já existe. Escolha outro identificador.",
        });
      }

      const expiresAt = new Date();
      expiresAt.setMonth(expiresAt.getMonth() + input.months);

      const result = await db
        .insert(tenants)
        .values({
          name: input.name,
          slug,
          plan: input.plan,
          subscriptionExpiresAt: expiresAt,
          status: "active",
        })
        .returning({ id: tenants.id });

      return { success: true, tenantId: result[0]?.id || 0 };
    }),

  /**
   * Atualizar tenant
   */
  updateTenant: ownerProcedure
    .input(
      z.object({
        id: z.number(),
        name: z.string().optional(),
        status: z.enum(["active", "suspended", "expired"]).optional(),
        plan: z.enum(["basic", "pro", "enterprise"]).optional(),
        months: z.number().int().positive("Número de meses deve ser positivo").max(60).optional(),
        brandName: z.string().max(255).nullable().optional(),
        brandLogoUrl: z.string().max(500).nullable().optional(),
        brandPrimaryColor: z.string().max(32).nullable().optional(),
        supportPhone: z.string().max(64).nullable().optional(),
        pixKey: z.string().max(255).nullable().optional(),
        mercadoPagoLink: z.string().max(500).nullable().optional(),
      })
    )
    .mutation(async ({ input }) => {
      const db = await getDb();
      if (!db) {
        throw new TRPCError({
          code: "INTERNAL_SERVER_ERROR",
          message: "Banco de dados não disponível",
        });
      }

      const updateData: Record<string, unknown> = { updatedAt: new Date() };
      const branding = sanitizeBrandingInput(input);

      if (input.name !== undefined) updateData.name = input.name;
      if (input.status !== undefined) updateData.status = input.status;
      if (input.plan !== undefined) updateData.plan = input.plan;
      if (input.brandName !== undefined) updateData.brandName = branding.brandName ?? null;
      if (input.brandLogoUrl !== undefined) {
        updateData.brandLogoUrl = branding.brandLogoUrl ?? null;
        if (branding.brandLogoUrl !== `/api/tenant-logo/${input.id}`) {
          updateData.brandLogoFileKey = null;
        }
      }
      if (input.brandPrimaryColor !== undefined) updateData.brandPrimaryColor = branding.brandPrimaryColor ?? null;
      if (input.supportPhone !== undefined) updateData.supportPhone = branding.supportPhone ?? null;
      if (input.pixKey !== undefined) updateData.pixKey = branding.pixKey ?? null;
      if (input.mercadoPagoLink !== undefined) updateData.mercadoPagoLink = branding.mercadoPagoLink ?? null;

      if (input.months) {
        const tenant = await db.select().from(tenants).where(eq(tenants.id, input.id)).limit(1);

        if (tenant.length > 0) {
          const currentExpiry = tenant[0].subscriptionExpiresAt
            ? new Date(tenant[0].subscriptionExpiresAt)
            : new Date();
          const baseDate = currentExpiry > new Date() ? currentExpiry : new Date();
          const newExpiry = new Date(baseDate);
          newExpiry.setMonth(newExpiry.getMonth() + input.months);
          updateData.subscriptionExpiresAt = newExpiry;
        }
      }

      await db.update(tenants).set(updateData).where(eq(tenants.id, input.id));
      return { success: true };
    }),

  /**
   * Deletar tenant
   */
  deleteTenant: ownerProcedure
    .input(z.number())
    .mutation(async ({ input }) => {
      const db = await getDb();
      if (!db) {
        throw new TRPCError({
          code: "INTERNAL_SERVER_ERROR",
          message: "Banco de dados não disponível",
        });
      }

      const fileKeysToDelete: string[] = [];
      await db.transaction(async (tx) => {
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
        const [tenantRow] = await tx
          .select({ brandLogoFileKey: tenants.brandLogoFileKey })
          .from(tenants)
          .where(eq(tenants.id, input))
          .limit(1);
        if (tenantRow?.brandLogoFileKey && tenantRow.brandLogoFileKey.startsWith("uploads/")) {
          fileKeysToDelete.push(tenantRow.brandLogoFileKey);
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
        await tx
          .update(users)
          .set({ tenantId: null, role: "user", updatedAt: new Date() })
          .where(and(eq(users.tenantId, input), sql`${users.role} <> 'owner'`));
        for (const u of tenantUsers) {
          if (u.role !== "owner") {
            await revokeAllUserSessionsInTransaction(tx, u.id);
            await tx.delete(trustedDevices).where(eq(trustedDevices.userId, u.id));
            await tx.delete(adminSecurity).where(eq(adminSecurity.userId, u.id));
          }
        }
        await tx.delete(tenants).where(eq(tenants.id, input));
      });
      for (const fileKey of new Set(fileKeysToDelete)) {
        await storageDelete(fileKey).catch(() => undefined);
      }

      return { success: true };
    }),

  /**
   * Definir data de vencimento (campo direto)
   */
  setExpiryDate: ownerProcedure
    .input(
      z.object({
        id: z.number(),
        expiresAt: z.string().nullable(),
      })
    )
    .mutation(async ({ input }) => {
      const db = await getDb();
      if (!db) {
        throw new TRPCError({
          code: "INTERNAL_SERVER_ERROR",
          message: "Banco de dados não disponível",
        });
      }

      const expiresAt = input.expiresAt ? new Date(input.expiresAt) : null;
      if (expiresAt && Number.isNaN(expiresAt.getTime())) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: "Data de vencimento inválida",
        });
      }

      const now = new Date();
      const status = expiresAt && expiresAt > now ? "active" : undefined;

      await db
        .update(tenants)
        .set({
          subscriptionExpiresAt: expiresAt,
          ...(status ? { status } : {}),
          updatedAt: new Date(),
        })
        .where(eq(tenants.id, input.id));

      return { success: true };
    }),

  /**
   * Listar admins e revendas
   */
  listAdmins: ownerProcedure.query(async () => {
    const db = await getDb();
    if (!db) return [];

    try {
      return await db
        .select({
          id: users.id,
          tenantId: users.tenantId,
          createdByAdminId: users.createdByAdminId,
          openId: users.openId,
          name: users.name,
          email: users.email,
          loginMethod: users.loginMethod,
          role: users.role,
          announcementEnabled: users.announcementEnabled,
          announcementBody: users.announcementBody,
          createdAt: users.createdAt,
          updatedAt: users.updatedAt,
          lastSignedIn: users.lastSignedIn,
        })
        .from(users)
        .where(or(eq(users.role, "admin"), eq(users.role, "reseller")))
        .orderBy(sql`${users.createdAt} DESC`);
    } catch (error) {
      console.error("[SuperAdmin] Erro ao listar admins:", error);
      return [];
    }
  }),

  /**
   * Listar todos os usuários
   */
  listAllUsers: ownerProcedure.query(async () => {
    const db = await getDb();
    if (!db) return [];

    try {
      return await db
        .select({
          id: users.id,
          tenantId: users.tenantId,
          createdByAdminId: users.createdByAdminId,
          openId: users.openId,
          name: users.name,
          email: users.email,
          loginMethod: users.loginMethod,
          role: users.role,
          announcementEnabled: users.announcementEnabled,
          announcementBody: users.announcementBody,
          createdAt: users.createdAt,
          updatedAt: users.updatedAt,
          lastSignedIn: users.lastSignedIn,
        })
        .from(users)
        .orderBy(sql`${users.createdAt} DESC`);
    } catch (error) {
      console.error("[SuperAdmin] Erro ao listar usuários:", error);
      return [];
    }
  }),

  /**
   * Criar admin/revenda
   */
  createAdmin: ownerProcedure
    .input(
      z.object({
        name: z.string().min(1, "Nome é obrigatório"),
        tenantId: z.number().positive("Tenant é obrigatório").optional(),
        loginId: z.string().min(3).max(64),
        password: z.string().min(4).max(128),
        email: optionalEmailSchema,
        role: z.enum(["admin", "reseller"]).optional(),
      })
    )
    .mutation(async ({ input }) => {
      const db = await getDb();
      if (!db) {
        throw new TRPCError({
          code: "INTERNAL_SERVER_ERROR",
          message: "Banco de dados não disponível",
        });
      }

      const targetRole = input.role || "admin";

      if (targetRole !== "reseller") {
        if (!input.tenantId) {
          throw new TRPCError({
            code: "BAD_REQUEST",
            message: "Tenant é obrigatório",
          });
        }

        const tenant = await db.select().from(tenants).where(eq(tenants.id, input.tenantId)).limit(1);
        if (tenant.length === 0) {
          throw new TRPCError({
            code: "NOT_FOUND",
            message: "Tenant não encontrado",
          });
        }
      }

      const openId = input.loginId.trim().toLowerCase();
      const email = input.email ? input.email.trim().toLowerCase() : null;

      if (!isValidLoginIdOrEmail(openId)) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: "Usuário inválido. Use um login (letras/números e ; . _ -) ou um e-mail válido",
        });
      }

      if (!isValidPassword(input.password)) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: "Senha inválida. Use apenas letras, números e ; . _ -",
        });
      }

      const existing = await db.select().from(users).where(eq(users.openId, openId)).limit(1);
      if (existing[0]?.role === "owner") {
        throw new TRPCError({
          code: "FORBIDDEN",
          message: "Não é permitido sobrescrever ou rebaixar a conta Owner",
        });
      }
      if (existing.length > 0) {
        throw new TRPCError({
          code: "CONFLICT",
          message: "Usuário já existe. Use a edição de administrador para alterar o perfil ou empresa.",
        });
      }

      const createdId = await db.transaction(async (tx) => {
        if (targetRole === "admin" && input.tenantId) {
          await assertAdminLimit(tx, input.tenantId);
        }
        const inserted = await tx
          .insert(users)
          .values({
            openId,
            email,
            name: input.name,
            role: targetRole as any,
            tenantId: targetRole === "reseller" ? null : input.tenantId!,
            loginMethod: "local",
            passwordHash: hashPassword(input.password),
          })
          .returning({ id: users.id });
        const userId = inserted[0]?.id || 0;
        if (targetRole === "reseller") {
          await tx.insert(resellers).values({
            name: input.name,
            slug: openId.replace(/[^a-z0-9-_.]/g, "-").slice(0, 100),
            userId,
          });
        }
        return userId;
      });

      const security = await ensureSecurityKey(createdId);
      return { success: true, userId: createdId, updated: false, authorizationKey: security.key };
    }),

  /**
   * Atualizar admin/revenda
   */
  updateAdmin: ownerProcedure
    .input(
      z.object({
        id: z.number(),
        name: z.string().optional(),
        email: optionalEmailSchema,
        tenantId: z.number().nullable().optional(),
        role: z.enum(["user", "admin", "reseller"]).optional(),
      })
    )
    .mutation(async ({ input }) => {
      const db = await getDb();
      if (!db) {
        throw new TRPCError({
          code: "INTERNAL_SERVER_ERROR",
          message: "Banco de dados não disponível",
        });
      }

      const current = await db.select().from(users).where(eq(users.id, input.id)).limit(1);
      if (!current.length) {
        throw new TRPCError({
          code: "NOT_FOUND",
          message: "Usuário não encontrado",
        });
      }
      if (current[0].role === "owner") {
        throw new TRPCError({
          code: "FORBIDDEN",
          message: "Não é permitido alterar ou rebaixar a conta Owner",
        });
      }

      const nextRole = input.role ?? current[0].role;
      const nextTenantId =
        nextRole === "reseller"
          ? null
          : input.tenantId !== undefined
            ? input.tenantId
            : current[0].tenantId;

      if (nextRole !== "reseller" && !nextTenantId) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: "Tenant é obrigatório para admin",
        });
      }

      if (nextRole !== "reseller" && nextTenantId !== null) {
        const tenant = await db.select().from(tenants).where(eq(tenants.id, nextTenantId)).limit(1);
        if (tenant.length === 0) {
          throw new TRPCError({
            code: "NOT_FOUND",
            message: "Tenant não encontrado",
          });
        }
      }
      const updateData: Record<string, unknown> = {
        updatedAt: new Date(),
        role: nextRole,
        tenantId: nextRole === "reseller" ? null : nextTenantId,
      };

      if (input.name) updateData.name = input.name;
      if (input.email !== undefined) updateData.email = input.email.trim().toLowerCase();

      const scopeChanged = nextRole !== current[0].role || (nextRole === "reseller" ? null : nextTenantId) !== current[0].tenantId;

      await db.transaction(async (tx) => {
        if (nextRole === "admin" && nextTenantId !== null) {
          await assertAdminLimit(tx, Number(nextTenantId), input.id);
        }
        await tx.update(users).set(updateData).where(eq(users.id, input.id));

        if (nextRole === "reseller") {
          const existingReseller = await tx
            .select()
            .from(resellers)
            .where(eq(resellers.userId, input.id))
            .limit(1);

          if (!existingReseller.length) {
            await tx.insert(resellers).values({
              userId: input.id,
              name: input.name || current[0].name || current[0].openId,
              slug: String(current[0].openId || `reseller-${input.id}`)
                .replace(/[^a-z0-9-_.]/g, "-")
                .slice(0, 100),
            });
          }
        } else {
          await tx.delete(resellers).where(eq(resellers.userId, input.id));
        }

        if (scopeChanged) {
          if (current[0].tenantId != null) {
            await tx.update(schedules)
              .set({ isActive: false, nextRunAt: null })
              .where(and(eq(schedules.createdBy, input.id), eq(schedules.tenantId, Number(current[0].tenantId)), eq(schedules.isActive, true)));
          }
          await revokeAllUserSessionsInTransaction(tx, input.id);
          if (nextRole === "user") {
            await tx.delete(trustedDevices).where(eq(trustedDevices.userId, input.id));
            await tx.delete(adminSecurity).where(eq(adminSecurity.userId, input.id));
          }
        }
      });

      const security = nextRole === "admin" || nextRole === "reseller" ? await ensureSecurityKey(input.id) : { key: null };
      return { success: true, authorizationKey: security.key };
    }),

  /**
   * Deletar admin/revenda (rebaixa para user)
   */
  deleteAdmin: ownerProcedure
    .input(z.number())
    .mutation(async ({ input }) => {
      const db = await getDb();
      if (!db) {
        throw new TRPCError({
          code: "INTERNAL_SERVER_ERROR",
          message: "Banco de dados não disponível",
        });
      }

      const [target] = await db.select({ id: users.id, role: users.role }).from(users).where(eq(users.id, input)).limit(1);
      if (!target) {
        throw new TRPCError({ code: "NOT_FOUND", message: "Usuário não encontrado" });
      }
      if (target.role === "owner") {
        throw new TRPCError({ code: "FORBIDDEN", message: "Não é permitido remover a conta Owner" });
      }

      await db.transaction(async (tx) => {
        await tx
          .update(users)
          .set({ role: "user", tenantId: null, updatedAt: new Date() })
          .where(and(eq(users.id, input), sql`${users.role} <> 'owner'`));
        await tx.update(schedules)
          .set({ isActive: false, nextRunAt: null })
          .where(and(eq(schedules.createdBy, input), eq(schedules.isActive, true)));
        await revokeAllUserSessionsInTransaction(tx, input);

        await tx.delete(resellers).where(eq(resellers.userId, input));
        await tx.delete(trustedDevices).where(eq(trustedDevices.userId, input));
        await tx.delete(adminSecurity).where(eq(adminSecurity.userId, input));
      });

      return { success: true };
    }),

  /**
   * Promover usuário a admin de um tenant
   */
  promoteToAdmin: ownerProcedure
    .input(
      z.object({
        userId: z.number(),
        tenantId: z.number(),
      })
    )
    .mutation(async ({ input }) => {
      const db = await getDb();
      if (!db) {
        throw new TRPCError({
          code: "INTERNAL_SERVER_ERROR",
          message: "Banco de dados não disponível",
        });
      }

      const [target] = await db.select({ id: users.id, role: users.role }).from(users).where(eq(users.id, input.userId)).limit(1);
      if (!target) {
        throw new TRPCError({ code: "NOT_FOUND", message: "Usuário não encontrado" });
      }
      if (target.role === "owner") {
        throw new TRPCError({ code: "FORBIDDEN", message: "Não é permitido alterar o perfil do Owner" });
      }

      const tenant = await db.select().from(tenants).where(eq(tenants.id, input.tenantId)).limit(1);
      if (tenant.length === 0) {
        throw new TRPCError({
          code: "NOT_FOUND",
          message: "Tenant não encontrado",
        });
      }

      await db.transaction(async (tx) => {
        await assertAdminLimit(tx, input.tenantId, input.userId);
        await tx
          .update(users)
          .set({ role: "admin", tenantId: input.tenantId, updatedAt: new Date() })
          .where(eq(users.id, input.userId));

        await tx.delete(resellers).where(eq(resellers.userId, input.userId));
        await revokeAllUserSessionsInTransaction(tx, input.userId);
      });
      const security = await ensureSecurityKey(input.userId);

      return { success: true, authorizationKey: security.key };
    }),

  /**
   * Owner: listar users por tenant
   */
  listUsersByTenant: ownerProcedure
    .input(z.object({ tenantId: z.number() }))
    .query(async ({ input }) => {
      const db = await getDb();
      if (!db) {
        throw new TRPCError({
          code: "INTERNAL_SERVER_ERROR",
          message: "Banco de dados não disponível",
        });
      }

      const data = await db
        .select({
          id: users.id,
          name: users.name,
          email: users.email,
          role: users.role,
          tenantId: users.tenantId,
          createdByAdminId: users.createdByAdminId,
          createdAt: users.createdAt,
        })
        .from(users)
        .where(eq(users.tenantId, input.tenantId))
        .orderBy(sql`${users.createdAt} DESC`);

      return { data };
    }),

  /**
   * Owner: listar grupos por tenant
   */
  listGroupsByTenant: ownerProcedure
    .input(z.object({ tenantId: z.number() }))
    .query(async ({ input }) => {
      const db = await getDb();
      if (!db) {
        throw new TRPCError({
          code: "INTERNAL_SERVER_ERROR",
          message: "Banco de dados não disponível",
        });
      }

      const data = await db
        .select()
        .from(groups)
        .where(eq(groups.tenantId, input.tenantId))
        .orderBy(sql`${groups.createdAt} DESC`);

      return { data };
    }),
  resetAdminPassword: ownerProcedure
    .input(z.object({ id: z.number(), password: z.string().min(4).max(128) }))
    .mutation(async ({ input }) => {
      if (!isValidPassword(input.password)) {
        throw new TRPCError({
          code: "BAD_REQUEST",
          message: "Senha inválida. Use apenas letras, números e ; . _ -",
        });
      }
      const db = await getDb();
      const passwordHash = hashPassword(input.password);
      await db.transaction(async tx => {
        const target = await tx.select({ id: users.id, role: users.role }).from(users).where(eq(users.id, input.id)).limit(1);
        if (!target[0] || !["admin", "reseller"].includes(target[0].role)) {
          throw new TRPCError({ code: "NOT_FOUND", message: "Administrador não encontrado" });
        }
        await resetPasswordAndRevokeSessionsInTransaction(tx, input.id, async sessionTx => {
          const updated = await sessionTx.update(users).set({ passwordHash, updatedAt: new Date() })
            .where(and(eq(users.id, input.id), inArray(users.role, ["admin", "reseller"])))
            .returning({ id: users.id });
          if (!updated.length) throw new TRPCError({ code: "NOT_FOUND", message: "Administrador não encontrado" });
        });
        await tx.delete(trustedDevices).where(eq(trustedDevices.userId, input.id));
      });
      return { success: true, devicesRevoked: true };
    }),

});
