import { and, eq, inArray, isNull, sql } from "drizzle-orm";
import { authSessions, deliveries, nativeFcmTokens, nativeInstallations, nativeRefreshTokens, tenants, trustedDevices, users } from "../../drizzle/schema";
import { getDb } from "../db";

export type NativeDispatchScope = { tenantId: number; notificationId: number; userIds: number[] };

function eligible(scope: NativeDispatchScope) {
  return and(
    eq(users.tenantId, scope.tenantId),
    eq(nativeFcmTokens.tenantId, scope.tenantId),
    inArray(users.id, scope.userIds),
    eq(tenants.status, "active"),
    sql`coalesce(${tenants.subscriptionExpiresAt} > (clock_timestamp() AT TIME ZONE 'UTC'), true)`,
    isNull(authSessions.revokedAt),
    sql`${authSessions.expiresAt} > clock_timestamp()`,
    isNull(nativeInstallations.revokedAt),
    sql`exists (select 1 from ${deliveries}
      where ${deliveries.userId} = ${users.id}
        and ${deliveries.tenantId} = ${scope.tenantId}
        and ${deliveries.notificationId} = ${scope.notificationId}
        and ${deliveries.isRead} = false)`,
    sql`exists (select 1 from ${nativeRefreshTokens}
      where ${nativeRefreshTokens.sessionId} = ${authSessions.id}
        and ${nativeRefreshTokens.consumedAt} is null
        and ((${nativeRefreshTokens.deviceHash} is null and ${users.role} = 'user')
          or exists (select 1 from ${trustedDevices}
            where ${trustedDevices.userId} = ${users.id}
              and ${trustedDevices.tokenHash} = ${nativeRefreshTokens.deviceHash}
              and ${trustedDevices.revokedAt} is null)))`,
  );
}

async function query(scope: NativeDispatchScope, installationId?: string) {
  if (!Number.isSafeInteger(scope.tenantId) || scope.tenantId <= 0 ||
      !Number.isSafeInteger(scope.notificationId) || scope.notificationId <= 0 ||
      !scope.userIds.length || scope.userIds.some(id => !Number.isSafeInteger(id) || id <= 0)) return [];
  const db = await getDb();
  return db.select({
    installationId: nativeInstallations.id,
    userId: users.id,
    tokenHash: nativeFcmTokens.tokenHash,
    encryptedToken: nativeFcmTokens.encryptedToken,
  }).from(nativeFcmTokens)
    .innerJoin(nativeInstallations, eq(nativeInstallations.id, nativeFcmTokens.installationId))
    .innerJoin(authSessions, eq(authSessions.id, nativeInstallations.sessionId))
    .innerJoin(users, eq(users.id, authSessions.userId))
    .innerJoin(tenants, eq(tenants.id, users.tenantId))
    .where(and(eligible(scope), installationId === undefined ? undefined : eq(nativeInstallations.id, installationId)));
}

/** Internal only: candidates are not authorization to send later. */
export async function listNativeDispatchCandidates(scope: NativeDispatchScope) {
  return (await query(scope)).map(({ installationId, userId }) => ({ installationId, userId }));
}

/** Re-read current admission and current ciphertext immediately before network I/O. */
export async function admitNativeDispatch(scope: NativeDispatchScope, installationId: string) {
  return (await query(scope, installationId))[0] ?? null;
}

/** A delayed provider error must not delete a refreshed or rebound credential. */
export async function pruneNativeDispatchCredential(credential: {
  installationId: string; tokenHash: string; encryptedToken: string;
}) {
  const db = await getDb();
  const removed = await db.delete(nativeFcmTokens).where(and(
    eq(nativeFcmTokens.installationId, credential.installationId),
    eq(nativeFcmTokens.tokenHash, credential.tokenHash),
    eq(nativeFcmTokens.encryptedToken, credential.encryptedToken),
  )).returning({ id: nativeFcmTokens.installationId });
  return removed.length === 1;
}
