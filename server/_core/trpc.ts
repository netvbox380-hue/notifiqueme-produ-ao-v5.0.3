import { initTRPC, TRPCError } from "@trpc/server";
import type { inferAsyncReturnType } from "@trpc/server";
import superjson from "superjson";

import { createContext } from "./context";
import { ensureTenantAccessOrThrow } from "./tenantAccess";
import { DEVICE_COOKIE_NAME, isTrustedDevice, parseCookies, requiresDeviceProtection } from "./deviceSecurity";

export type TrpcContext = inferAsyncReturnType<typeof createContext>;

const t = initTRPC.context<TrpcContext>().create({
  transformer: superjson,
  errorFormatter({ shape, error }) {
    if (error.cause?.message === "AUTH_UNAVAILABLE") {
      return { ...shape, data: { ...shape.data, httpStatus: 503 } };
    }
    return shape;
  },
});

export const router = t.router;
export const publicProcedure = t.procedure;
export const createCallerFactory = t.createCallerFactory;

/**
 * Fonte única de autenticação:
 * - ctx.user (setado no createContext via sdk.authenticateRequest)
 */
function requireUser(ctx: TrpcContext) {
  const user = ctx.user;
  if (!user) {
    throw new TRPCError({ code: "UNAUTHORIZED", message: "Não autenticado" });
  }
  return user;
}

export async function assertAuthenticatedAccess(user: NonNullable<TrpcContext["user"]>, req: TrpcContext["req"]) {
  try {
    await assertAuthenticatedAccess(user, ctx.req);

  return next({ ctx: { ...ctx, user } });
});

export const adminOnlyProcedure = protectedProcedure.use(({ ctx, next }) => {
  const user = requireUser(ctx);

  // ✅ owner normalmente pode tudo que admin pode
  if (user.role !== "admin" && user.role !== "owner" && user.role !== "reseller") {
    throw new TRPCError({ code: "FORBIDDEN", message: "Apenas admin/owner" });
  }

  return next({ ctx });
});

export const ownerOnlyProcedure = protectedProcedure.use(({ ctx, next }) => {
  const user = requireUser(ctx);

  if (user.role !== "owner") {
    throw new TRPCError({ code: "FORBIDDEN", message: "Apenas owner" });
  }

  return next({ ctx });
});

// Aliases de compatibilidade (seu projeto importa esses nomes)
export const adminProcedure = adminOnlyProcedure;
export const ownerProcedure = ownerOnlyProcedure;
