/** Use only Express-resolved IP or the direct socket peer. */
export function requestIp(req: any): string {
  return String(req?.ip || req?.socket?.remoteAddress || "unknown");
}
