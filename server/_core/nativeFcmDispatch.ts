import { admitNativeDispatch, listNativeDispatchCandidates, pruneNativeDispatchCredential, type NativeDispatchScope } from "./nativeFcmAdmission";
import { decryptFcmToken, fcmTokenHash, loadFcmVaultKey } from "./nativeFcmVault";
import { NativeFcmTransport, readNativeFcmConfig } from "./nativeFcmTransport";

type Dependencies = {
  list: typeof listNativeDispatchCandidates;
  admit: typeof admitNativeDispatch;
  prune: typeof pruneNativeDispatchCredential;
  send: NativeFcmTransport["sendHint"];
};
export type NativeDispatchSummary = {
  accepted: number; rejected: number; unavailable: number; skipped: number; pruned: number;
};

/** Isolated best-effort hints. No change to deliveries, credits or Web Push accounting. */
export async function dispatchNativeHints(scope: NativeDispatchScope, key: Buffer, deps: Dependencies): Promise<NativeDispatchSummary> {
  const result = { accepted: 0, rejected: 0, unavailable: 0, skipped: 0, pruned: 0 };
  const candidates = await deps.list(scope);
  const unique = [...new Set(candidates.map(row => row.installationId))];
  // Bounded concurrency; no unbounded burst of DB or provider calls.
  let cursor = 0;
  async function worker() {
    while (cursor < unique.length) {
      const id = unique[cursor++];
      try {
        const credential = await deps.admit(scope, id);
        if (!credential || credential.installationId !== id || !scope.userIds.includes(credential.userId)) {
          result.skipped++; continue;
        }
        const token = decryptFcmToken(credential.encryptedToken, id, key);
        if (fcmTokenHash(token) !== credential.tokenHash) { result.rejected++; continue; }
        const outcome = await deps.send(token, id);
        if (outcome === "accepted") result.accepted++;
        else if (outcome === "unregistered") {
          result.rejected++;
          if (await deps.prune(credential)) result.pruned++;
        } else if (outcome === "retryable") result.unavailable++;
        else if (outcome === "disabled") result.skipped++;
        else result.rejected++;
      } catch { result.unavailable++; }
    }
  }
  await Promise.all(Array.from({ length: Math.min(4, unique.length) }, worker));
  return result;
}

let transport: NativeFcmTransport | undefined;

/** Off by default. Failure is contained and reported separately from web delivery. */
export async function dispatchNativeHintsIfEnabled(scope: NativeDispatchScope): Promise<void> {
  if (process.env.NATIVE_FCM_ENABLED !== "true" || !scope.userIds.length) return;
  let key: Buffer | null = null;
  try {
    const config = readNativeFcmConfig();
    key = loadFcmVaultKey();
    if (!config || !key) { console.warn("[Native FCM] configuration unavailable"); return; }
    transport ??= new NativeFcmTransport(config);
    const sender = transport;
    const result = await dispatchNativeHints(scope, key, {
      list: listNativeDispatchCandidates, admit: admitNativeDispatch,
      prune: pruneNativeDispatchCredential, send: (token, id) => sender.sendHint(token, id),
    });
    console.info("[Native FCM] provider outcomes", result);
  } catch {
    console.warn("[Native FCM] dispatch unavailable");
  } finally { key?.fill(0); }
}
