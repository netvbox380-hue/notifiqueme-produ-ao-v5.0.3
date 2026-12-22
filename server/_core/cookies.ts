import type { CookieOptions, Request } from "express";

const LOCAL_HOSTS = new Set(["localhost", "127.0.0.1", "::1"]);

function isIpAddress(host: string) {
  // Basic IPv4 check and IPv6 presence detection.
  if (/^\d{1,3}(\.\d{1,3}){3}$/.test(host)) return true;
  return host.includes(":");
}

function isSecureRequest(req: Request) {
  if (req.protocol === "https") return true;

  const forwardedProto = req.headers["x-forwarded-proto"];
  if (!forwardedProto) return false;

  const protoList = Array.isArray(forwardedProto)
    ? forwardedProto
    : forwardedProto.split(",");

  return protoList.some(proto => proto.trim().toLowerCase() === "https");
}

export function shouldUseCrossSiteCookies(): boolean {
  if (String(process.env.COOKIE_SAME_SITE || "").trim().toLowerCase() === "none") {
    return true;
  }
  return Boolean(
    String(process.env.CORS_ALLOWED_ORIGINS || process.env.ALLOWED_ORIGINS || "").trim()
  );
}

export function getSessionCookieOptions(
  req: Request
): Pick<CookieOptions, "domain" | "httpOnly" | "path" | "sameSite" | "secure"> {
  const secure = isSecureRequest(req);
  const crossSite = shouldUseCrossSiteCookies();

  return {
    httpOnly: true,
    path: "/",
    // Same-origin production uses SameSite=Lax; opt into None only for cross-site deployments.
    sameSite: secure && crossSite ? "none" : "lax",
    secure,
  };
}
