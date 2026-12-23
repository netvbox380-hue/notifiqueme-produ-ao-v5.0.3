import type { Express, Request, Response } from "express";
import { sdk, getAuthFailureDiagnostic } from "./sdk";
import { getUserByOpenId } from "../db";
import { ensureTenantAccessOrThrow } from "./tenantAccess";
import { isValidLoginIdOrEmail, isValidPassword, verifyPassword } from "./password";
import { assertRateLimit } from "./rateLimit";
import { requestIp } from "./requestIp";
import {
  ensureSecurityKey, generateDeviceToken, requiresDeviceProtection,
} from "./deviceSecurity";
import { revokeAuthSession } from "./authSessions";
import { registerNativeInstallation, revokeNativeInstallation, bindNativeFcmToken, unbindNativeFcmToken, type BindNativeFcmDiagnostic } from "./nativeInstallations";
import { loadFcmVaultKey, validFcmToken } from "./nativeFcmVault";
import { isNativeFcmTransportConfigured } from "./nativeFcmTransport";
import { assertAuthenticatedAccess } from "./trpc";
import { getDb } from "../db";
import { createNativeDeviceChallenge, lockNativeDeviceChallenge, consumeNativeDeviceChallenge } from "./nativeDeviceChallenge";
import { and, desc, eq, isNull, lt, sql } from "drizzle-orm";
import { users, tenants, resellers, trustedDevices, adminSecurity, securityEvents, deliveries, notifications } from "../../drizzle/schema";
import { createNativeRefreshSessionInTransaction, rotateNativeRefreshToken, revokeNativeRefreshSession, validRefreshToken, refreshHash, type RefreshTransaction, type NativeRefreshRejectDiagnostic } from "./nativeRefresh";
import { getSanitizedRequestMeta, updateRequestContext } from "./requestContext";

const sendUnavailable = (res: Response) => res.status(503).json({ error: "Autenticação temporariamente indisponível" });

function nativeFcmAvailable() {
  if (!isNativeFcmTransportConfigured()) return false;
  let key: Buffer | null = null;
  try {
    key = loadFcmVaultKey();
  } catch {
    return false;
  }
  if (!key) return false;
  key.fill(0);
  return true;
}

function bearer(req: Request) {
  const value = req.headers.authorization || "";
  return /^Bearer ([A-Za-z0-9._~-]+)$/.exec(value)?.[1] || null;
}

async function issueNativeSession(user: typeof users.$inferSelect) {
  const db = await getDb();
  return db.transaction(async tx => {
    const current = await refreshAuthorization(user.id, tx, undefined, false);
    if (!current || current.openId !== user.openId || current.passwordHash !== user.passwordHash ||
        requiresDeviceProtection(current.role)) {
      throw Object.assign(new Error("Login mudou durante a autenticação"), { code: "UNAUTHORIZED" });
    }
    const issued = await createNativeRefreshSessionInTransaction(current.id, tx);
    const access = await sdk.signNativeAccessToken(current.openId, issued.session);
    await tx.update(users).set({ lastSignedIn: new Date() }).where(eq(users.id, current.id));
    return { success: true, ...access, refreshToken: issued.refreshToken };
  });
}

function authError(res: Response, error: any) {
  if (error?.code === "TOO_MANY_REQUESTS") return res.status(429).json({ error: error.message });
  if (error?.code === "UNAUTHORIZED") return res.status(401).json({ error: "Autenticação inválida" });
  if (error?.code === "FORBIDDEN") return res.status(403).json({ error: "Acesso não autorizado" });
  return sendUnavailable(res);
}

type RefreshAuthzDenyReason =
  | "user_not_found"
  | "tenant_not_found"
  | "tenant_inactive"
  | "tenant_subscription_expired"
  | "device_token_invalid"
  | "trusted_device_not_found_or_revoked"
  | "device_hash_mismatch"
  | "device_protection_required";

async function refreshAuthorization(
  userId: number,
  tx: RefreshTransaction,
  device: unknown,
  requireTrusted = true,
  boundDevice = false,
  onDeny?: (reason: RefreshAuthzDenyReason) => void,
) {
  const [user] = await tx.select().from(users).where(eq(users.id, userId)).for(requireTrusted ? "share" : "update");
  if (!user) {
    onDeny?.("user_not_found");
    return null;
  }
  if (user.role === "reseller") {
    const [reseller] = await tx
      .select({ id: resellers.id, status: resellers.status })
      .from(resellers)
      .where(eq(resellers.userId, user.id))
      .for("share");
    if (reseller && reseller.status && reseller.status !== "active") {
      onDeny?.("tenant_inactive");
      return null;
    }
  } else if ((user.role === "user" || user.role === "admin") && user.tenantId === null) {
    onDeny?.("tenant_not_found");
    return null;
  } else if (user.role !== "owner" && user.tenantId) {
    const [tenant] = await tx.select({ status: tenants.status,
      expired: sql<boolean>`coalesce(${tenants.subscriptionExpiresAt} < (clock_timestamp() AT TIME ZONE 'UTC'), false)`
    }).from(tenants).where(eq(tenants.id, user.tenantId)).for("share");
    if (!tenant) {
      onDeny?.("tenant_not_found");
      return null;
    }
    if (tenant.status !== "active") {
      onDeny?.("tenant_inactive");
      return null;
    }
    if (tenant.expired) {
      onDeny?.("tenant_subscription_expired");
      return null;
    }
  }
  if (requireTrusted && (requiresDeviceProtection(user.role) || boundDevice)) {
    if (!validRefreshToken(device)) {
      onDeny?.("device_token_invalid");
      return null;
    }
    const [trusted] = await tx.select({ id: trustedDevices.id }).from(trustedDevices)
      .where(and(eq(trustedDevices.userId, user.id), eq(trustedDevices.tokenHash, refreshHash(device)),
        isNull(trustedDevices.revokedAt))).for("share");
    if (!trusted) {
      onDeny?.("trusted_device_not_found_or_revoked");
      return null;
    }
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
      const challengeToken = await createNativeDeviceChallenge(user.id, user.passwordHash!);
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
      if (error?.code === "FORBIDDEN" || error?.code === "UNAUTHORIZED") return authError(res, error);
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
      const db = await getDb();
      const result = await db.transaction(async tx => {
        const challenge = await lockNativeDeviceChallenge(challengeToken, tx);
        if (!challenge) return { status: 401 as const };
        const user = await refreshAuthorization(challenge.userId, tx, undefined, false);
        if (!user || !requiresDeviceProtection(user.role)) return { status: 403 as const };
        const [security] = await tx.select().from(adminSecurity).where(eq(adminSecurity.userId, user.id)).for("update");
        if (!security?.authorizationKeyHash) return { status: 401 as const };
        if (security.lockedUntil && security.lockedUntil > new Date()) return { status: 429 as const };
        if (!verifyPassword(authorizationKey.trim().toUpperCase(), security.authorizationKeyHash)) {
          const failures = (security.failedAttempts || 0) + 1;
          await tx.update(adminSecurity).set({ failedAttempts: failures,
            lockedUntil: failures >= 5 ? new Date(Date.now() + 30 * 60_000) : null })
            .where(eq(adminSecurity.userId, user.id));
          return { status: 401 as const };
        }
        if (!(await consumeNativeDeviceChallenge(challenge.id, tx))) return { status: 401 as const };
        await tx.update(adminSecurity).set({ failedAttempts: 0, lockedUntil: null }).where(eq(adminSecurity.userId, user.id));
        const deviceToken = generateDeviceToken();
        const ip = requestIp(req);
        const userAgent = String(req.headers["user-agent"] || "Notifique-me Android");
        await tx.insert(trustedDevices).values({ userId: user.id, tokenHash: refreshHash(deviceToken),
          deviceName, ipAddress: ip || null, userAgent, lastSeenAt: new Date() });
        await tx.insert(securityEvents).values({ userId: user.id, eventType: "device_authorized",
          ipAddress: ip || null, userAgent });
        const issued = await createNativeRefreshSessionInTransaction(user.id, tx, refreshHash(deviceToken));
        const access = await sdk.signNativeAccessToken(user.openId, issued.session, refreshHash(deviceToken));
        await tx.update(users).set({ lastSignedIn: new Date() }).where(eq(users.id, user.id));
        return { status: 200 as const, body: { success: true, ...access, refreshToken: issued.refreshToken, deviceToken } };
      });
      if (result.status !== 200) return res.status(result.status).json({ error: "Autorização não concluída" });
      return res.status(200).json(result.body);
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
      let authzReason: RefreshAuthzDenyReason | undefined;
      let rejectDiag: NativeRefreshRejectDiagnostic | undefined;
      const rotated = await rotateNativeRefreshToken(req.body?.refreshToken, async (id, tx, boundHash) => {
        const presented = req.headers["x-native-device"];
        if (boundHash && (!validRefreshToken(presented) || refreshHash(presented) !== boundHash)) {
          denied = true;
          authzReason = validRefreshToken(presented) ? "device_hash_mismatch" : "device_token_invalid";
          return false;
        }
        const user = await refreshAuthorization(id, tx, presented, true, Boolean(boundHash), (r) => {
          authzReason = r;
        });
        if (user && requiresDeviceProtection(user.role) && !boundHash) {
          denied = true;
          return false;
        }
        if (!user) { denied = true; return false; }
        openId = user.openId;
        updateRequestContext({ userId: user.id, tenantId: user.tenantId ?? null });
        return true;
      }, {
        clientRequestId: req.body?.clientRequestId,
        onReject: (diag) => { rejectDiag = diag; },
      });
      if (!rotated) {
        if (rejectDiag?.userId !== undefined) {
          updateRequestContext({ userId: rejectDiag.userId });
        }
        console.warn("[NativeAuth] refresh rejected", {
          status: denied ? 403 : 401,
          reason: rejectDiag?.reason ?? (denied ? "authz_denied" : "unknown"),
          ...(authzReason ? { authzReason } : {}),
          ...(rejectDiag?.userId !== undefined ? { userId: rejectDiag.userId } : {}),
          ...(rejectDiag?.sessionRef ? { sessionRef: rejectDiag.sessionRef } : {}),
          hasClientRequestId: Boolean(req.body?.clientRequestId),
          hasDeviceHeader: Boolean(req.headers["x-native-device"]),
          serverUptimeSec: rejectDiag?.serverUptimeSec ?? Math.floor(process.uptime()),
          ...getSanitizedRequestMeta(),
        });
        return res.status(denied ? 403 : 401).json({ error: "Renovação não autorizada" });
      }
      if (rotated.recovered) {
        console.info("[NativeAuth] refresh recovered idempotently after lost response", {
          userId: rotated.session.userId,
          ...getSanitizedRequestMeta(),
        });
      }
      try {
        return res.status(200).json({ success: true,
          ...await sdk.signNativeAccessToken(openId, rotated.session, rotated.deviceHash), refreshToken: rotated.refreshToken });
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
      if (!auth) {
        const authDiag = getAuthFailureDiagnostic(req);
        console.warn("[NativeAuth] bearer rejected", {
          route: "/api/native/auth/me",
          reason: authDiag?.reason ?? "unknown",
          ...(authDiag?.userId !== undefined ? { userId: authDiag.userId } : {}),
          ...getSanitizedRequestMeta(),
        });
        return res.status(401).json({ error: "Sessão inválida ou revogada" });
      }
      updateRequestContext({ userId: auth.user.id, tenantId: auth.user.tenantId ?? null });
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

  // Session-bound metadata only; no provider subscription or delivery is activated.
  app.post("/api/native/auth/installation/register", async (req: Request, res: Response) => {
    try {
      await assertRateLimit({ req, key: "native.installation.register", limit: 60, windowMs: 60000 });
      if (!bearer(req)) return res.status(401).json({ error: "Não autenticado" });
      const auth = await sdk.authenticateRequest(req);
      if (!auth) {
        const authDiag = getAuthFailureDiagnostic(req);
        console.warn("[NativeAuth] bearer rejected", {
          route: "/api/native/auth/installation/register",
          reason: authDiag?.reason ?? "unknown",
          ...(authDiag?.userId !== undefined ? { userId: authDiag.userId } : {}),
          ...getSanitizedRequestMeta(),
        });
        return res.status(401).json({ error: "Sessão inválida ou revogada" });
      }
      updateRequestContext({ userId: auth.user.id, tenantId: auth.user.tenantId ?? null });
      let authzReason: RefreshAuthzDenyReason | undefined;
      const registration = await registerNativeInstallation(auth.sessionId, auth.user.id, async (tx, boundHash) => {
        const device = req.headers["x-native-device"];
        if (boundHash && (!validRefreshToken(device) || refreshHash(device) !== boundHash)) {
          return false;
        }
        const current = await refreshAuthorization(auth.user.id, tx, device, true, Boolean(boundHash), (r) => {
          authzReason = r;
        });
        if (current && requiresDeviceProtection(current.role) && !boundHash) {
          authzReason = "device_protection_required";
          return false;
        }
        return Boolean(current);
      });
      if (!registration) {
        console.warn("[Native FCM] installation register denied", {
          userId: auth.user.id,
          role: auth.user.role,
          tenantId: auth.user.tenantId ?? null,
          ...(authzReason ? { authzReason } : {}),
          ...getSanitizedRequestMeta(),
        });
        return res.status(403).json({ error: "Registro não autorizado" });
      }
      return res.status(200).json({ success: true, installationId: registration.id, transportEnabled: nativeFcmAvailable() });
    } catch (error) { return authError(res, error); }
  });

  app.post("/api/native/auth/installation/fcm-token", async (req: Request, res: Response) => {
    try {
      await assertRateLimit({ req, key: "native.installation.fcm", limit: 30, windowMs: 60000 });
      if (!bearer(req)) return res.status(401).json({ error: "Não autenticado" });
      const auth = await sdk.authenticateRequest(req);
      if (!auth) {
        const authDiag = getAuthFailureDiagnostic(req);
        console.warn("[NativeAuth] bearer rejected", {
          route: "/api/native/auth/installation/fcm-token",
          reason: authDiag?.reason ?? "unknown",
          ...(authDiag?.userId !== undefined ? { userId: authDiag.userId } : {}),
          ...getSanitizedRequestMeta(),
        });
        return res.status(401).json({ error: "Sessão inválida ou revogada" });
      }
      updateRequestContext({ userId: auth.user.id, tenantId: auth.user.tenantId ?? null });
      if (!validFcmToken(req.body?.token)) {
        console.warn("[Native FCM] token bind rejected", {
          userId: auth.user.id,
          reason: "invalid_fcm_token_format",
          ...getSanitizedRequestMeta(),
        });
        return res.status(400).json({ error: "Token inválido" });
      }
      const key = loadFcmVaultKey();
      if (!key) {
        console.warn("[Native FCM] token bind unavailable", {
          userId: auth.user.id,
          reason: "vault_key_unavailable",
          ...getSanitizedRequestMeta(),
        });
        return sendUnavailable(res);
      }
      try {
        let authzReason: RefreshAuthzDenyReason | undefined;
        let bindDiag: BindNativeFcmDiagnostic | undefined;
        const result = await bindNativeFcmToken(auth.sessionId, auth.user.id, req.body.token, key, async (tx, boundHash) => {
          const device = req.headers["x-native-device"];
          if (boundHash && (!validRefreshToken(device) || refreshHash(device) !== boundHash)) {
            authzReason = validRefreshToken(device) ? "device_hash_mismatch" : "device_token_invalid";
            return false;
          }
          const current = await refreshAuthorization(auth.user.id, tx, device, true, Boolean(boundHash), (r) => {
            authzReason = r;
          });
          if (current && requiresDeviceProtection(current.role) && !boundHash) {
            authzReason = "device_protection_required";
            return false;
          }
          return Boolean(current);
        }, (diag) => { bindDiag = diag; });
        if (result === "conflict") {
          console.info("[Native FCM] token bind conflict", {
            userId: auth.user.id,
            reason: bindDiag?.reason ?? "token_conflict",
            ...getSanitizedRequestMeta(),
          });
          return res.status(409).json({ error: "Renove a inscrição de notificações" });
        }
        if (result !== "bound") {
          console.warn("[Native FCM] token bind denied", {
            userId: auth.user.id,
            role: auth.user.role,
            tenantId: bindDiag?.tenantId ?? auth.user.tenantId ?? null,
            result,
            reason: bindDiag?.reason ?? "unknown",
            ...(authzReason ? { authzReason } : {}),
            hasDeviceHeader: Boolean(req.headers["x-native-device"]),
            ...getSanitizedRequestMeta(),
          });
          return res.status(403).json({ error: "Registro não autorizado" });
        }
        const transportEnabled = nativeFcmAvailable();
        console.info("[Native FCM] token bound", {
          userId: auth.user.id,
          tenantId: bindDiag?.tenantId ?? auth.user.tenantId ?? null,
          transportEnabled,
          ...getSanitizedRequestMeta(),
        });
        return res.status(200).json({ success: true, transportEnabled });
      } finally { key.fill(0); }
    } catch (error) { return authError(res, error); }
  });

  // Authenticated inbox sync; FCM is only a wake-up hint.
  app.get("/api/native/auth/inbox", async (req: Request, res: Response) => {
    try {
      await assertRateLimit({ req, key: "native.inbox.list", limit: 120, windowMs: 60000 });
      if (!bearer(req)) return res.status(401).json({ error: "Não autenticado" });
      const auth = await sdk.authenticateRequest(req);
      if (!auth) return res.status(401).json({ error: "Sessão inválida ou revogada" });
      await assertAuthenticatedAccess(auth.user as any, req as any);
      if ((auth.user.role !== "user" && auth.user.role !== "admin") || !Number.isSafeInteger(auth.user.tenantId) || Number(auth.user.tenantId) <= 0) return res.status(403).json({ error: "Acesso não autorizado" });
      const limit = req.query.limit === undefined ? 50 : Number(req.query.limit);
      const beforeId = req.query.beforeDeliveryId === undefined ? null : Number(req.query.beforeDeliveryId);
      if (!Number.isSafeInteger(limit) || limit < 1 || limit > 100 || (beforeId !== null && (!Number.isSafeInteger(beforeId) || beforeId <= 0))) return res.status(400).json({ error: "Parâmetros inválidos" });
      const db = await getDb();
      const conditions = [eq(deliveries.userId, auth.user.id), eq(deliveries.tenantId, Number(auth.user.tenantId)), eq(notifications.tenantId, Number(auth.user.tenantId))];
      if (beforeId !== null) conditions.push(lt(deliveries.id, beforeId));
      const [rows, counts] = await Promise.all([
        db.select({ deliveryId: deliveries.id, notificationId: notifications.id, title: notifications.title, content: notifications.content, imageUrl: notifications.imageUrl, priority: notifications.priority, createdAt: notifications.createdAt, isRead: deliveries.isRead, readAt: deliveries.readAt }).from(deliveries).innerJoin(notifications, eq(deliveries.notificationId, notifications.id)).where(and(...conditions)).orderBy(desc(deliveries.id)).limit(limit),
        db.select({ count: sql<number>`count(*)::int` }).from(deliveries).innerJoin(notifications, eq(deliveries.notificationId, notifications.id)).where(and(eq(deliveries.userId, auth.user.id), eq(deliveries.tenantId, Number(auth.user.tenantId)), eq(notifications.tenantId, Number(auth.user.tenantId)), eq(deliveries.isRead, false))),
      ]);
      return res.status(200).json({ data: rows, unreadCount: Number(counts[0]?.count ?? 0), nextBeforeDeliveryId: rows.length === limit ? rows[rows.length - 1].deliveryId : null });
    } catch (error) { return authError(res, error); }
  });

  app.post("/api/native/auth/inbox/read", async (req: Request, res: Response) => {
    try {
      await assertRateLimit({ req, key: "native.inbox.read", limit: 120, windowMs: 60000 });
      if (!bearer(req)) return res.status(401).json({ error: "Não autenticado" });
      const auth = await sdk.authenticateRequest(req);
      if (!auth) return res.status(401).json({ error: "Sessão inválida ou revogada" });
      await assertAuthenticatedAccess(auth.user as any, req as any);
      if ((auth.user.role !== "user" && auth.user.role !== "admin") || !Number.isSafeInteger(auth.user.tenantId) || Number(auth.user.tenantId) <= 0) return res.status(403).json({ error: "Acesso não autorizado" });
      const deliveryId = req.body?.deliveryId;
      if (!Number.isSafeInteger(deliveryId) || deliveryId <= 0) return res.status(400).json({ error: "Parâmetros inválidos" });
      const db = await getDb();
      await db.update(deliveries).set({ isRead: true, readAt: new Date() }).where(and(eq(deliveries.id, deliveryId), eq(deliveries.userId, auth.user.id), eq(deliveries.tenantId, Number(auth.user.tenantId))));
      return res.status(200).json({ success: true });
    } catch (error) { return authError(res, error); }
  });
  app.post("/api/native/auth/installation/fcm-token/unbind", async (req: Request, res: Response) => {
    try {
      await assertRateLimit({ req, key: "native.installation.fcm.unbind", limit: 30, windowMs: 60000 });
      if (!bearer(req)) return res.status(401).json({ error: "Não autenticado" });
      const auth = await sdk.authenticateRequest(req);
      if (!auth) return res.status(401).json({ error: "Sessão inválida ou revogada" });
      updateRequestContext({ userId: auth.user.id, tenantId: auth.user.tenantId ?? null });
      let authzReason: RefreshAuthzDenyReason | undefined;
      const result = await unbindNativeFcmToken(auth.sessionId, auth.user.id, async (tx, boundHash) => {
        const device = req.headers["x-native-device"];
        if (boundHash && (!validRefreshToken(device) || refreshHash(device) !== boundHash)) {
          authzReason = validRefreshToken(device) ? "device_hash_mismatch" : "device_token_invalid";
          return false;
        }
        const current = await refreshAuthorization(auth.user.id, tx, device, true, Boolean(boundHash), (reason) => { authzReason = reason; });
        if (current && requiresDeviceProtection(current.role) && !boundHash) {
          authzReason = "device_protection_required";
          return false;
        }
        return Boolean(current);
      });
      if (result !== "unbound") {
        console.warn("[Native FCM] token unbind denied", { userId: auth.user.id, reason: authzReason ?? result, ...getSanitizedRequestMeta() });
        return res.status(403).json({ error: "Registro não autorizado" });
      }
      return res.status(200).json({ success: true });
    } catch (error) { return authError(res, error); }
  });
  app.post("/api/native/auth/installation/revoke", async (req: Request, res: Response) => {
    try {
      await assertRateLimit({ req, key: "native.installation.revoke", limit: 60, windowMs: 60000 });
      if (!bearer(req)) return res.status(401).json({ error: "Não autenticado" });
      const auth = await sdk.authenticateRequest(req);
      if (!auth) return res.status(401).json({ error: "Sessão inválida ou revogada" });
      // Revocation is allowed even during tenant suspension; no new access is granted.
      await revokeNativeInstallation(auth.sessionId, auth.user.id);
      return res.status(200).json({ success: true });
    } catch (error) { return authError(res, error); }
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
