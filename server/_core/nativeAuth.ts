import type { Express, Request, Response } from "express";
import { sdk } from "./sdk";
import { getUserByOpenId } from "../db";
import { ensureTenantAccessOrThrow } from "./tenantAccess";
import { isValidLoginIdOrEmail, isValidPassword, verifyPassword } from "./password";
import { assertRateLimit } from "./rateLimit";
import { requestIp } from "./requestIp";
import {
  createDeviceChallenge, ensureSecurityKey, generateDeviceToken,
  getUserById, readDeviceChallenge, requiresDeviceProtection,
  trustDevice, verifyAuthorizationKey,
} from "./deviceSecurity";
import { revokeAuthSession } from "./authSessions";
import { assertAuthenticatedAccess } from "./trpc";
import { upsertUser } from "../db";
import { and, eq, isNull, sql } from "drizzle-orm";
import { users, tenants, trustedDevices } from "../../drizzle/schema";
import { createNativeRefreshSession, rotateNativeRefreshToken, revokeNativeRefreshSession, validRefreshToken, refreshHash, type RefreshTransaction } from "./nativeRefresh";

const sendUnavailable = (res: Response) => res.status(503).json({ error: "Autenticação temporariamente indisponível" });

function bearer(req: Request) {
  const value = req.headers.authorization || "";
  return /^Bearer ([A-Za-z0-9._~-]+)$/.exec(value)?.[1] || null;
}

async function issueNativeSession(user: any) {
  await ensureTenantAccessOrThrow(user);
  await upsertUser({
    openId: user.openId, name: user.name, email: user.email,
    loginMethod: user.loginMethod || "local", lastSignedIn: new Date(),
  } as any);
  const issued = await createNativeRefreshSession(user.id);
  try {
    return { success: true, ...await sdk.signNativeAccessToken(user.openId, issued.session), refreshToken: issued.refreshToken };
  } catch (error) {
    await revokeAuthSession(issued.session.id, user.id);
    throw error;
  }
}

function authError(res: Response, error: any) {
  if (error?.code === "TOO_MANY_REQUESTS") return res.status(429).json({ error: error.message });
  if (error?.code === "UNAUTHORIZED") return res.status(401).json({ error: "Autenticação inválida" });
  if (error?.code === "FORBIDDEN") return res.status(403).json({ error: "Acesso não autorizado" });
  return sendUnavailable(res);
}

async function refreshAuthorization(userId: number, tx: RefreshTransaction, device: unknown) {
  const [user] = await tx.select().from(users).where(eq(users.id, userId)).for("share");
  if (!user) return null;
  if (user.role !== "owner" && user.role !== "reseller" && user.tenantId) {
    const [tenant] = await tx.select({ status: tenants.status,
      expired: sql<boolean>`coalesce(${tenants.subscriptionExpiresAt} < (clock_timestamp() AT TIME ZONE 'UTC'), false)`
    }).from(tenants).where(eq(tenants.id, user.tenantId)).for("share");
    if (!tenant || tenant.status !== "active" || tenant.expired) return null;
  }
  if (requiresDeviceProtection(user.role)) {
    if (!validRefreshToken(device)) return null;
    const [trusted] = await tx.select({ id: trustedDevices.id }).from(trustedDevices)
      .where(and(eq(trustedDevices.userId, user.id), eq(trustedDevices.tokenHash, refreshHash(device)),
        isNull(trustedDevices.revokedAt))).for("share");
    if (!trusted) return null;
  }
  return user;
}

export function registerNativeAuthRoutes(app: Express) {
  app.use("/api/native/auth", (_req, res, next) => {
    res.setHeader("Cache-Control", "no-store, private");
    res.setHeader("Pragma", "no-cache");
    next();
  });
  app.post("/api/native/auth/login", async (req: Request, res: Response) => {
    try {
      const loginId = typeof req.body?.loginId === "string" ? req.body.loginId.trim().toLowerCase() : "";
      const password = typeof req.body?.password === "string" ? req.body.password : "";
      await assertRateLimit({ req, key: "native.auth.login", scope: loginId || "invalid", limit: 8, windowMs: 15 * 60_000 });
      if (!isValidLoginIdOrEmail(loginId) || !isValidPassword(password)) {
        return res.status(401).json({ error: "Usuário ou senha incorretos" });
      }
      const user = await getUserByOpenId(loginId);
      if (!user?.passwordHash || !verifyPassword(password, user.passwordHash)) {
        return res.status(401).json({ error: "Usuário ou senha incorretos" });
      }
      await ensureTenantAccessOrThrow(user as any);
      if (!requiresDeviceProtection(user.role)) {
        return res.status(200).json(await issueNativeSession(user));
      }
      const keyState = await ensureSecurityKey(user.id);
      const challengeToken = await createDeviceChallenge(user.id, keyState.created ? "setup" : "authorize");
      return res.status(200).json({
        success: false, requiresDeviceAuthorization: true,
        setupRequired: keyState.created, authorizationKey: keyState.key,
        challengeToken,
        message: keyState.created
          ? "Guarde sua chave de autorização e confirme para autorizar este primeiro aparelho."
          : "Aparelho novo. Informe sua chave de autorização.",
      });
    } catch (error: any) {
      if (error?.code === "TOO_MANY_REQUESTS") return res.status(429).json({ error: error.message });
      if (error?.code === "FORBIDDEN" || error?.code === "UNAUTHORIZED") return res.status(403).json({ error: error.message });
      console.error("[NativeAuth] login unavailable", { name: error?.name || "Error" });
      return sendUnavailable(res);
    }
  });

  app.post("/api/native/auth/authorize-device", async (req: Request, res: Response) => {
    try {
      const challengeToken = typeof req.body?.challengeToken === "string" ? req.body.challengeToken : "";
      const authorizationKey = typeof req.body?.authorizationKey === "string" ? req.body.authorizationKey : "";
      const deviceName = typeof req.body?.deviceName === "string" ? req.body.deviceName.slice(0, 160) : "Android";
      await assertRateLimit({ req, key: "native.auth.device", scope: requestIp(req) || "unknown", limit: 10, windowMs: 30 * 60_000 });
      if (challengeToken.length < 20 || authorizationKey.length < 8 || authorizationKey.length > 64) {
        return res.status(401).json({ error: "Autorização inválida ou expirada" });
      }
      let challenge;
      try { challenge = await readDeviceChallenge(challengeToken); }
      catch { return res.status(401).json({ error: "Solicitação expirada. Faça login novamente." }); }
      const user = await getUserById(challenge.userId);
      if (!user || !requiresDeviceProtection(user.role)) return res.status(401).json({ error: "Solicitação inválida" });
      await ensureTenantAccessOrThrow(user as any);
      let authorized = false;
      try { authorized = await verifyAuthorizationKey(user.id, authorizationKey); }
      catch (error: any) { return res.status(429).json({ error: error.message }); }
      if (!authorized) return res.status(401).json({ error: "Chave de autorização incorreta" });
      const deviceToken = generateDeviceToken();
      await trustDevice(user.id, deviceToken, {
        name: deviceName, userAgent: String(req.headers["user-agent"] || "Notifique-me Android"),
        ip: requestIp(req),
      });
      const session = await issueNativeSession(user);
      return res.status(200).json({ ...session, deviceToken });
    } catch (error: any) {
      if (error?.code === "TOO_MANY_REQUESTS") return res.status(429).json({ error: error.message });
      console.error("[NativeAuth] device authorization unavailable", { name: error?.name || "Error" });
      return sendUnavailable(res);
    }
  });

  app.post("/api/native/auth/refresh", async (req: Request, res: Response) => {
    try {
      await assertRateLimit({ req, key: "native.auth.refresh", limit: 60, windowMs: 60000 });
      let openId = "";
      let denied = false;
      const rotated = await rotateNativeRefreshToken(req.body?.refreshToken, async (id, tx) => {
        const user = await refreshAuthorization(id, tx, req.headers["x-native-device"]);
        if (!user) { denied = true; return false; }
        openId = user.openId;
        return true;
      });
      if (!rotated) return res.status(denied ? 403 : 401).json({ error: "Renovação não autorizada" });
      try {
        return res.status(200).json({ success: true,
          ...await sdk.signNativeAccessToken(openId, rotated.session), refreshToken: rotated.refreshToken });
      } catch (error) {
        await revokeAuthSession(rotated.session.id, rotated.session.userId);
        throw error;
      }
    } catch (error) { return authError(res, error); }
  });

  app.get("/api/native/auth/me", async (req: Request, res: Response) => {
    try {
      const token = bearer(req);
      if (!token) return res.status(401).json({ error: "Não autenticado" });
      const auth = await sdk.authenticateRequest(req);
      if (!auth) return res.status(401).json({ error: "Sessão inválida ou revogada" });
      await assertAuthenticatedAccess(auth.user as any, req as any);
      return res.status(200).json({ user: {
        id: auth.user.id, tenantId: auth.user.tenantId,
        createdByAdminId: auth.user.createdByAdminId, openId: auth.user.openId,
        name: auth.user.name, email: auth.user.email, loginMethod: auth.user.loginMethod,
        role: auth.user.role, announcementEnabled: auth.user.announcementEnabled,
        announcementBody: auth.user.announcementBody,
      }});
    } catch (error) {
      return authError(res, error);
    }
  });

  app.post("/api/native/auth/logout", async (req: Request, res: Response) => {
    try {
      await assertRateLimit({ req, key: "native.auth.logout", limit: 60, windowMs: 60000 });
      if (req.body?.refreshToken !== undefined) {
        if (!(await revokeNativeRefreshSession(req.body.refreshToken))) return res.status(401).json({ error: "Sessão inválida" });
        return res.status(200).json({ success: true });
      }
      const token = bearer(req);
      if (!token) return res.status(401).json({ error: "Não autenticado" });
      const auth = await sdk.authenticateRequest(req);
      if (!auth) return res.status(401).json({ error: "Sessão inválida ou revogada" });
      await revokeAuthSession(auth.sessionId, auth.user.id);
      return res.status(200).json({ success: true });
    } catch (error) {
      return authError(res, error);
    }
  });
}
