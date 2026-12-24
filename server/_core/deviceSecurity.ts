import crypto from "node:crypto";
import { SignJWT, jwtVerify } from "jose";
import { and, eq, isNull } from "drizzle-orm";
import { getDb } from "../db";
import { adminSecurity, trustedDevices, securityEvents, users } from "../../drizzle/schema";
import { ENV } from "./env";
import { hashPassword, verifyPassword } from "./password";
import type { RefreshTransaction } from "./nativeRefresh";

export const DEVICE_COOKIE_NAME = "nm_trusted_device";
export const TRUSTED_DEVICE_TOUCH_INTERVAL_MS = 5 * 60 * 1000;
const ADMIN_ROLES = new Set(["admin", "reseller", "owner"]);
export const requiresDeviceProtection = (role: string) => ADMIN_ROLES.has(role);
export const hashToken = (value: string) => crypto.createHash("sha256").update(value).digest("hex");
export const generateAuthorizationKey = () => {
  const raw = crypto.randomBytes(12).toString("base64url").toUpperCase();
  return `${raw.slice(0,4)}-${raw.slice(4,8)}-${raw.slice(8,12)}-${raw.slice(12,16)}`;
};
export const generateDeviceToken = () => crypto.randomBytes(32).toString("base64url");

function jwtKey() {
  const secret = ENV.sessionSecret || ENV.jwtSecret || ENV.cookieSecret;
  if (!secret) throw new Error("SESSION_SECRET ausente");
  return new TextEncoder().encode(secret);
}
function deviceCredentialFingerprint(passwordHash: string) {
  return crypto.createHmac("sha256", jwtKey()).update("notifiqueme:device-challenge:password:v1\0").update(passwordHash).digest("base64url");
}
export type DeviceChallenge = { userId: number; purpose: "authorize"|"setup"; credentialFingerprint: string | null };
export async function createDeviceChallenge(userId: number, purpose: "authorize"|"setup", passwordHash: string) {
  return new SignJWT({ userId, purpose, credentialFingerprint: deviceCredentialFingerprint(passwordHash) })
    .setProtectedHeader({ alg: "HS256" }).setIssuedAt().setExpirationTime("10m").sign(jwtKey());
}
export async function readDeviceChallenge(token: string) {
  const { payload } = await jwtVerify(token, jwtKey());
  const userId = Number(payload.userId);
  const purpose = payload.purpose;
  if (!Number.isSafeInteger(userId) || userId <= 0 || (purpose !== "authorize" && purpose !== "setup")) throw new Error("Invalid device challenge");
  return {
    userId,
    purpose,
    credentialFingerprint: typeof payload.credentialFingerprint === "string" ? payload.credentialFingerprint : null,
  } satisfies DeviceChallenge;
}
export function matchesDeviceChallengePassword(challenge: DeviceChallenge, passwordHash: string | null | undefined) {
  if (!passwordHash || !challenge.credentialFingerprint) return false;
  const actual = Buffer.from(deviceCredentialFingerprint(passwordHash), "base64url");
  const expected = Buffer.from(challenge.credentialFingerprint, "base64url");
  return actual.length === expected.length && crypto.timingSafeEqual(actual, expected);
}
export function parseCookies(header?: string) {
  const out: Record<string,string> = {};
  for (const item of String(header||"").split(";")) {
    const i=item.indexOf("="); if(i<0) continue;
    const key = item.slice(0,i).trim();
    const rawVal = item.slice(i+1).trim();
    if (!key) continue;
    try {
      out[key] = decodeURIComponent(rawVal);
    } catch {
      out[key] = rawVal;
    }
  }
  return out;
}
export async function isTrustedDevice(userId: number, rawToken?: string) {
  if (!rawToken) return false;
  const db=await getDb();
  const rows=await db
    .select({id:trustedDevices.id,lastSeenAt:trustedDevices.lastSeenAt})
    .from(trustedDevices)
    .where(and(eq(trustedDevices.userId,userId),eq(trustedDevices.tokenHash,hashToken(rawToken)),isNull(trustedDevices.revokedAt)))
    .limit(1);
  if (!rows[0]) return false;
  const now=new Date();
  const lastSeenMs=rows[0].lastSeenAt ? new Date(rows[0].lastSeenAt).getTime() : 0;
  if (!Number.isFinite(lastSeenMs) || now.getTime()-lastSeenMs>=TRUSTED_DEVICE_TOUCH_INTERVAL_MS) {
    await db.update(trustedDevices).set({lastSeenAt:now}).where(eq(trustedDevices.id,rows[0].id));
  }
  return true;
}
export async function ensureSecurityKey(userId:number) {
  const db=await getDb();
  const current=await db.select().from(adminSecurity).where(eq(adminSecurity.userId,userId)).limit(1);
  if(current[0]?.authorizationKeyHash) return {created:false,key:null};
  const key=generateAuthorizationKey();
  const inserted = await db.insert(adminSecurity).values({userId,authorizationKeyHash:hashPassword(key)}).onConflictDoNothing({target:adminSecurity.userId}).returning({userId:adminSecurity.userId});
  return inserted.length ? {created:true,key} : {created:false,key:null};
}
export async function verifyAuthorizationKey(userId:number,key:string) {
  const db=await getDb();
  const row=(await db.select().from(adminSecurity).where(eq(adminSecurity.userId,userId)).limit(1))[0];
  if(!row?.authorizationKeyHash) return false;
  if(row.lockedUntil && new Date(row.lockedUntil)>new Date()) throw new Error("Chave temporariamente bloqueada. Tente novamente mais tarde.");
  const ok=verifyPassword(key.trim().toUpperCase(),row.authorizationKeyHash);
  if(!ok){ const n=(row.failedAttempts||0)+1; await db.update(adminSecurity).set({failedAttempts:n,lockedUntil:n>=5?new Date(Date.now()+30*60_000):null}).where(eq(adminSecurity.userId,userId)); return false; }
  await db.update(adminSecurity).set({failedAttempts:0,lockedUntil:null}).where(eq(adminSecurity.userId,userId)); return true;
}
export async function trustDeviceInTransaction(tx: RefreshTransaction,userId:number,rawToken:string,meta:{name?:string;userAgent?:string;ip?:string}) {
  await tx.insert(trustedDevices).values({userId,tokenHash:hashToken(rawToken),deviceName:meta.name||"Aparelho autorizado",userAgent:meta.userAgent||null,ipAddress:meta.ip||null,lastSeenAt:new Date()});
  await tx.insert(securityEvents).values({userId,eventType:"device_authorized",ipAddress:meta.ip||null,userAgent:meta.userAgent||null});
}
export async function trustDevice(userId:number,rawToken:string,meta:{name?:string;userAgent?:string;ip?:string}) {
  const db=await getDb();
  await db.transaction(tx=>trustDeviceInTransaction(tx,userId,rawToken,meta));
}
export async function getUserById(id:number){ const db=await getDb(); return (await db.select().from(users).where(eq(users.id,id)).limit(1))[0]||null; }
