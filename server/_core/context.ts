import type { CreateExpressContextOptions } from "@trpc/server/adapters/express";
import type { User } from "../../drizzle/schema";
import { sdk } from "./sdk";
import { ENV } from "./env";
import { updateRequestContext } from "./requestContext";
import { DEVICE_COOKIE_NAME, isTrustedDevice, parseCookies, requiresDeviceProtection } from "./deviceSecurity";


export type TrpcContext = {
  req: CreateExpressContextOptions["req"];
  res: CreateExpressContextOptions["res"];
  user: User | null;
  // Present only in real HTTP contexts; each protected procedure rechecks admission.
  refreshAuth?: () => Promise<User | null>;
  authUnavailable?: boolean;

  // ✅ Nome do cookie de sessão (debug/consistência)
  sessionCookieName: string;
};

export async function createContext(
  opts: CreateExpressContextOptions
): Promise<TrpcContext> {
  let user: User | null = null;
  let authUnavailable = false;
  const refreshAuth = async () => (await sdk.authenticateRequest(opts.req))?.user ?? null;

  // ✅ fonte única (mantém compatibilidade)
  const sessionCookieName =
    (ENV.sessionCookieName || (sdk as any).COOKIE_NAME || "app_session_id").trim();

  // 🔎 Evita chamadas desnecessárias
  const hasCookieHeader = Boolean(opts.req.headers.cookie || opts.req.headers.authorization);

  if (hasCookieHeader) {
    try {
      const auth = await sdk.authenticateRequest(opts.req);

      if (auth?.openId) {
        // ✅ buscar usuário real no DB
        user = auth.user;
        updateRequestContext({
          userId: auth.user.id,
          tenantId: auth.user.tenantId ?? null,
        });
        const canRenewWebSession =
          auth.tokenKind !== "web-session-v1" ||
          !requiresDeviceProtection(auth.user.role) ||
          (await isTrustedDevice(auth.user.id, parseCookies(opts.req.headers.cookie)[DEVICE_COOKIE_NAME]));
        if (canRenewWebSession) {
          await sdk.maybeRenewWebSession(opts.req, opts.res, auth);
        }
      }
    } catch (error) {
      user = null;
      authUnavailable = true;

      if (!ENV.isProduction) {
        console.warn("[Auth] Context auth failed:", {
          message: String(error),
          hasCookieHeader: true,
          sessionCookieName,
        });
      }
    }
  }

  return {
    req: opts.req,
    res: opts.res,
    user,
    refreshAuth,
    authUnavailable,
    sessionCookieName,
  };
}
