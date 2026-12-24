import { initTRPC, TRPCError } from "@trpc/server";
import type { inferAsyncReturnType } from "@trpc/server";
import superjson from "superjson";

import { createContext } from "./context";
import { ensureTenantAccessOrThrow } from "./tenantAccess";
import { DEVICE_COOKIE_NAME, isTrustedDevice, parseCookies, requiresDeviceProtection } from "./deviceSecurity";
import { updateRequestContext } from "./requestContext";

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

const withRequestContext = t.middleware(({ path, ctx, next }) => {
  updateRequestContext({
    procedure: path,
    ...(ctx.user ? { userId: ctx.user.id, tenantId: ctx.user.tenantId ?? null } : {}),
  });
  return next();
});

export const router = t.router;
export const publicProcedure = t.procedure.use(withRequestContext);
export const createCallerFactory = t.createCallerFactory;

function requireUser(ctx: TrpcContext) {
  const user = ctx.user;
  if (!user) throw new TRPCError({ code: "UNAUTHORIZED", message: "Não autenticado" });
  return user;
}

/** Reapplies tenant and trusted-device authorization to both tRPC and direct HTTP media routes. */
export async function assertAuthenticatedAccess(
  user: NonNullable<TrpcContext["user"]>,
  req: TrpcContext["req"],
  options?: { skipDeviceCheck?: boolean },
) {
  try {
    if (!options?.skipDeviceCheck && requiresDeviceProtection(user.role)) {
      const authorization = String((req as any)?.headers?.authorization || "");
      const isNative = /^Bearer [A-Za-z0-9._~-]+$/.test(authorization);
      const rawDevice = isNative
        ? String((req as any)?.headers?.["x-native-device"] || "")
        : parseCookies((req as any)?.headers?.cookie)[DEVICE_COOKIE_NAME];
      const [tenantResult, deviceResult] = await Promise.allSettled([
        ensureTenantAccessOrThrow(user as any),
        isTrustedDevice(user.id, rawDevice),
      ]);
      if (tenantResult.status === "rejected") throw tenantResult.reason;
      if (deviceResult.status === "rejected") throw deviceResult.reason;
      if (!deviceResult.value) {
        throw new TRPCError({ code: "UNAUTHORIZED", message: "Aparelho não autorizado ou revogado" });
      }
    } else {
      await ensureTenantAccessOrThrow(user as any);
    }
  } catch (error) {
    if (error instanceof TRPCError && error.code !== "INTERNAL_SERVER_ERROR") throw error;
    throw new TRPCError({
      code: "INTERNAL_SERVER_ERROR",
      message: "Autorização temporariamente indisponível",
      cause: new Error("AUTH_UNAVAILABLE"),
    });
  }
}

export const protectedProcedure = publicProcedure.use(async ({ ctx, next }) => {
  let user;
  try {
    user = ctx.refreshAuth ? await ctx.refreshAuth() : ctx.user;
  } catch {
    throw new TRPCError({
      code: "INTERNAL_SERVER_ERROR",
      message: "Autenticação temporariamente indisponível",
      cause: new Error("AUTH_UNAVAILABLE"),
    });
  }
  if (!user) throw new TRPCError({ code: "UNAUTHORIZED", message: "Não autenticado" });
  updateRequestContext({ userId: user.id, tenantId: user.tenantId ?? null });
  const skipDeviceCheck = Boolean(ctx.consumeNativeDeviceVerified?.());
  await assertAuthenticatedAccess(user, ctx.req, { skipDeviceCheck });
  return next({ ctx: { ...ctx, user } });
});

export const adminOnlyProcedure = protectedProcedure.use(({ ctx, next }) => {
  const user = requireUser(ctx);
  if (user.role !== "admin" && user.role !== "owner" && user.role !== "reseller") {
    throw new TRPCError({ code: "FORBIDDEN", message: "Apenas admin/owner" });
  }
  return next({ ctx });
});

export const ownerOnlyProcedure = protectedProcedure.use(({ ctx, next }) => {
  const user = requireUser(ctx);
  if (user.role !== "owner") throw new TRPCError({ code: "FORBIDDEN", message: "Apenas owner" });
  return next({ ctx });
});

export const adminProcedure = adminOnlyProcedure;
export const ownerProcedure = ownerOnlyProcedure;
