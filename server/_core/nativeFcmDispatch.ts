import { admitNativeDispatch, listNativeDispatchCandidates, pruneNativeDispatchCredential, type NativeDispatchScope } from "./nativeFcmAdmission";
import { decryptFcmToken, fcmTokenHash, loadFcmVaultKey } from "./nativeFcmVault";
import { NativeFcmTransport, readNativeFcmConfig } from "./nativeFcmTransport";

type Dependencies = {
  list: typeof listNativeDispatchCandidates;
  admit: typeof admitNativeDispatch;
  prune: typeof pruneNativeDispatchCredential;
  send: NativeFcmTransport["sendHint"];
  retryDelayMs?: number;
  onAcceptedUser?: (userId: number) => void;
};
export type NativeDispatchSummary = {
  accepted: number; rejected: number; unavailable: number; skipped: number; pruned: number; retried: number;
};

const sleep = (ms: number) => ms > 0 ? new Promise<void>(resolve => setTimeout(resolve, ms)) : Promise.resolve();

/** Isolated best-effort hints. No change to deliveries, credits or Web Push accounting. */
export async function dispatchNativeHints(scope: NativeDispatchScope, key: Buffer, deps: Dependencies): Promise<NativeDispatchSummary> {
  const result = { accepted: 0, rejected: 0, unavailable: 0, skipped: 0, pruned: 0, retried: 0 };
  const candidates = await deps.list(scope);
  const unique = [...new Set(candidates.map(row => row.installationId))];
  const retryDelayMs = deps.retryDelayMs ?? 150;
  // Bounded concurrency; no unbounded burst of DB or provider calls.
  let cursor = 0;
  async function worker() {
    while (cursor < unique.length) {
      const id = unique[cursor++];
      try {
        let attempt = 0;
        while (attempt < 2) {
          const credential = await deps.admit(scope, id);
          if (!credential || credential.installationId !== id || !scope.userIds.includes(credential.userId)) {
            result.skipped++; break;
          }
          const token = decryptFcmToken(credential.encryptedToken, id, key);
          if (fcmTokenHash(token) !== credential.tokenHash) { result.rejected++; break; }
          const outcome = await deps.send(token, id);
          if (outcome === "accepted") {
            result.accepted++;
            deps.onAcceptedUser?.(credential.userId);
            break;
          }
          if (outcome === "unregistered") {
            result.rejected++;
            if (await deps.prune(credential)) result.pruned++;
            break;
          }
          if (outcome === "disabled") { result.skipped++; break; }
          if (outcome === "retryable") {
            // Bounded single retry re-checking live admission (recovers expired OAuth 401 or transient 429/503).
            if (attempt === 0) {
              attempt++;
              result.retried++;
              await sleep(retryDelayMs);
              continue;
            }
            result.unavailable++;
            break;
          }
          result.rejected++;
          break;
        }
      } catch { result.unavailable++; }
    }
  }
  await Promise.all(Array.from({ length: Math.min(8, unique.length) }, worker));
  return result;
}

let transport: NativeFcmTransport | undefined;

/** Off by default. Failure is contained and returns accepted user IDs for accurate accounting. */
export async function dispatchNativeHintsIfEnabled(scope: NativeDispatchScope): Promise<number[]> {
  if (process.env.NATIVE_FCM_ENABLED !== "true" || !scope.userIds.length) return [];
  let key: Buffer | null = null;
  const acceptedUserIds = new Set<number>();
  try {
    const config = readNativeFcmConfig();
    key = loadFcmVaultKey();
    if (!config || !key) {
      console.warn("[Native FCM] configuration unavailable", {
        tenantId: scope.tenantId,
        notificationId: scope.notificationId,
        hasConfig: Boolean(config),
        hasVaultKey: Boolean(key),
      });
      return [];
    }
    transport ??= new NativeFcmTransport(config);
    const sender = transport;
    let candidateCount = 0;
    const result = await dispatchNativeHints(scope, key, {
      list: async (s) => {
        const rows = await listNativeDispatchCandidates(s);
        candidateCount = new Set(rows.map(r => r.installationId)).size;
        return rows;
      },
      admit: admitNativeDispatch,
      prune: pruneNativeDispatchCredential,
      send: (token, id) => sender.sendHint(token, id),
      onAcceptedUser: (userId) => { acceptedUserIds.add(userId); },
    });
    console.info("[Native FCM] provider outcomes", {
      tenantId: scope.tenantId,
      notificationId: scope.notificationId,
      recipients: scope.userIds.length,
      candidates: candidateCount,
      ...result,
    });
    return Array.from(acceptedUserIds);
  } catch (error) {
    console.warn("[Native FCM] dispatch unavailable", {
      tenantId: scope.tenantId,
      notificationId: scope.notificationId,
      errorName: error instanceof Error ? error.name : "Error",
    });
    return [];
  } finally { key?.fill(0); }
}
