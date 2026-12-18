import { AsyncLocalStorage } from "node:async_hooks";
import { randomUUID } from "node:crypto";
import type { NextFunction, Request, Response } from "express";

export type RequestClientKind = "android-native" | "web" | "cron" | "webhook" | "unknown";

export type RequestLogContext = {
  requestId: string;
  method: string;
  route: string;
  procedure?: string;
  client: RequestClientKind;
  clientSurface?: string;
  userId?: number;
  tenantId?: number | null;
  startedAtMs: number;
};

const storage = new AsyncLocalStorage<RequestLogContext>();

function sanitizeRequestId(raw: unknown): string {
  if (typeof raw === "string") {
    const trimmed = raw.trim();
    if (/^[A-Za-z0-9._-]{8,64}$/.test(trimmed)) return trimmed;
  }
  return randomUUID().slice(0, 12);
}

export function classifyRequestClient(req: Pick<Request, "headers" | "path">): RequestClientKind {
  const headers = req.headers || {};
  const authorization = String(headers.authorization || "");
  const userAgent = String(headers["user-agent"] || "");
  if (
    Boolean(headers["x-native-device"]) ||
    /^Bearer\s+/i.test(authorization) ||
    /notifique-me[- ]android|dalvik|okhttp/i.test(userAgent)
  ) {
    return "android-native";
  }
  if (Boolean(headers["x-cron-secret"])) {
    return "cron";
  }
  if (typeof req.path === "string" && req.path.includes("/webhooks/")) {
    return "webhook";
  }
  if (userAgent.trim().length > 0) {
    return "web";
  }
  return "unknown";
}

export function classifyClientSurface(
  req: Pick<Request, "headers">,
  client: RequestClientKind,
): string | undefined {
  if (client === "android-native") return "android-native";
  if (client !== "web") return undefined;
  const referer = String(req.headers?.referer || "").trim();
  if (!referer) return undefined;
  try {
    const pathname = new URL(referer).pathname.toLowerCase();
    if (pathname === "/notifications" || pathname.startsWith("/notifications/")) return "pwa-messages";
    if (pathname === "/history" || pathname.startsWith("/history/")) return "pwa-history";
    if (pathname === "/my-notifications" || pathname.startsWith("/my-notifications/")) return "pwa-inbox";
    if (pathname === "/schedule" || pathname === "/schedules" || pathname.startsWith("/schedule/")) return "pwa-schedules";
    if (pathname === "/marketing" || pathname.startsWith("/marketing/")) return "pwa-marketing";
    if (pathname === "/security" || pathname.startsWith("/security/")) return "pwa-security";
    if (pathname === "/owner" || pathname.startsWith("/owner/") || pathname.startsWith("/superadmin")) return "pwa-owner";
    if (pathname === "/reseller" || pathname.startsWith("/reseller/")) return "pwa-reseller";
    if (pathname === "/" || pathname === "/dashboard") return "pwa-dashboard";
    return "pwa-other";
  } catch {
    return undefined;
  }
}

export function requestContextMiddleware(req: Request, res: Response, next: NextFunction) {
  const requestId = sanitizeRequestId(req.headers["x-request-id"]);
  const client = classifyRequestClient(req);
  const clientSurface = classifyClientSurface(req, client);
  res.setHeader("x-request-id", requestId);
  const ctx: RequestLogContext = {
    requestId,
    method: req.method,
    route: req.path || "/",
    client,
    clientSurface,
    startedAtMs: Date.now(),
  };
  storage.run(ctx, () => next());
}

export function runWithRequestContext<T>(ctx: RequestLogContext, fn: () => T): T {
  return storage.run(ctx, fn);
}

export function getRequestContext(): RequestLogContext | undefined {
  return storage.getStore();
}

export function updateRequestContext(
  patch: Partial<Pick<RequestLogContext, "procedure" | "route" | "userId" | "tenantId" | "client" | "clientSurface">>,
) {
  const current = storage.getStore();
  if (!current) return;
  if (patch.procedure !== undefined) current.procedure = patch.procedure;
  if (patch.route !== undefined) current.route = patch.route;
  if (patch.userId !== undefined) current.userId = patch.userId;
  if (patch.tenantId !== undefined) current.tenantId = patch.tenantId;
  if (patch.client !== undefined) current.client = patch.client;
  if (patch.clientSurface !== undefined) current.clientSurface = patch.clientSurface;
}

export function getSanitizedRequestMeta(extra?: { durationMs?: number }): Record<string, unknown> {
  const ctx = storage.getStore();
  const meta: Record<string, unknown> = {};
  if (ctx) {
    meta.requestId = ctx.requestId;
    meta.route = ctx.route;
    if (ctx.procedure) meta.procedure = ctx.procedure;
    meta.client = ctx.client;
    if (ctx.clientSurface) meta.clientSurface = ctx.clientSurface;
    if (ctx.userId !== undefined) meta.userId = ctx.userId;
    if (ctx.tenantId !== undefined) meta.tenantId = ctx.tenantId;
  }
  if (typeof extra?.durationMs === "number" && Number.isFinite(extra.durationMs)) {
    meta.durationMs = Math.max(0, Math.round(extra.durationMs));
  }
  return meta;
}
