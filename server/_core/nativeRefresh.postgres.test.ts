import { randomUUID } from "node:crypto";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { eq, inArray, sql } from "drizzle-orm";
import { authSessions, nativeRefreshTokens, users, tenants } from "../../drizzle/schema";
import { getDb } from "../db";
import { createAuthSession, findActiveAuthSession, revokeAuthSession } from "./authSessions";
import { createNativeRefreshSession, newRefreshToken, rotateNativeRefreshToken, refreshHash } from "./nativeRefresh";

const enabled = Boolean(process.env.NOTIFIQUEME_TEST_PG_URL);
const pgDescribe = enabled ? describe : describe.skip;

pgDescribe("Native refresh transactions on PostgreSQL", () => {
  const ids: number[] = [];
  let tenantId = 0;
  const allow = async () => true;
  beforeAll(async () => {
    if (process.env.DATABASE_URL !== process.env.NOTIFIQUEME_TEST_PG_URL ||
        process.env.NODE_ENV !== "test") throw new Error("Isolated test database required");
    const db = await getDb();
    const [tenant] = await db.insert(tenants).values({ name: "CI refresh", slug: randomUUID() }).returning();
    tenantId = tenant.id;
    for (let i = 0; i < 2; i++) {
      const [user] = await db.insert(users).values({ openId: randomUUID(), tenantId, role: "user" }).returning();
      ids.push(user.id);
    }
  }, 30000);
  afterAll(async () => {
    if (!tenantId) return;
    const db = await getDb();
    if (ids.length) {
      await db.delete(authSessions).where(inArray(authSessions.userId, ids));
      await db.delete(users).where(inArray(users.id, ids));
    }
    await db.delete(tenants).where(eq(tenants.id, tenantId));
  }, 30000);

  it("creates a persistent session with only the credential hash", async () => {
    const issued = await createNativeRefreshSession(ids[0]);
    const db = await getDb();
    const rows = await db.select().from(nativeRefreshTokens).where(eq(nativeRefreshTokens.sessionId, issued.session.id));
    expect(rows).toHaveLength(1);
    expect(rows[0].tokenHash).toBe(refreshHash(issued.refreshToken));
    expect(rows[0].consumedAt).toBeNull();
    expect(await findActiveAuthSession(issued.session.id, ids[0])).not.toBeNull();
  });
  it("rotates with sliding 90d session expiry and revokes persistently on replay", async () => {
    const issued = await createNativeRefreshSession(ids[0]);
    const next = await rotateNativeRefreshToken(issued.refreshToken, allow);
    expect(next).not.toBeNull();
    expect(next!.refreshToken).not.toBe(issued.refreshToken);
    expect(next!.session.expiresAt.getTime()).toBeGreaterThanOrEqual(issued.session.expiresAt.getTime());
    const db = await getDb();
    const rows = await db.select().from(nativeRefreshTokens).where(eq(nativeRefreshTokens.sessionId, issued.session.id));
    expect(rows).toHaveLength(2);
    expect(rows.find(row => row.tokenHash === refreshHash(issued.refreshToken))?.consumedAt).toBeInstanceOf(Date);
    expect(await rotateNativeRefreshToken(issued.refreshToken, allow)).toBeNull();
    expect(await findActiveAuthSession(issued.session.id, ids[0])).toBeNull();
    expect(await rotateNativeRefreshToken(next!.refreshToken, allow)).toBeNull();
  });
  it("rejects expired and explicitly revoked sessions", async () => {
    const expired = await createNativeRefreshSession(ids[0]);
    const db = await getDb();
    await db.update(authSessions).set({ expiresAt: new Date(Date.now() - 60000) }).where(eq(authSessions.id, expired.session.id));
    expect(await rotateNativeRefreshToken(expired.refreshToken, allow)).toBeNull();
    const revoked = await createNativeRefreshSession(ids[0]);
    await revokeAuthSession(revoked.session.id, ids[0]);
    expect(await rotateNativeRefreshToken(revoked.refreshToken, allow)).toBeNull();
  });
  it("serializes concurrent reuse and leaves no active session", async () => {
    const issued = await createNativeRefreshSession(ids[0]);
    const results = await Promise.all(Array.from({ length: 8 }, () => rotateNativeRefreshToken(issued.refreshToken, allow)));
    expect(results.filter(Boolean)).toHaveLength(1);
    expect(await findActiveAuthSession(issued.session.id, ids[0])).toBeNull();
  }, 20000);
  it("isolates accounts and preserves web sessions during replay", async () => {
    const web = await createAuthSession(ids[0], new Date(Date.now() + 600000));
    const other = await createNativeRefreshSession(ids[1]);
    const issued = await createNativeRefreshSession(ids[0]);
    expect(await rotateNativeRefreshToken(issued.refreshToken, async id => id === ids[1])).toBeNull();
    expect(await rotateNativeRefreshToken(issued.refreshToken, allow)).not.toBeNull();
    expect(await rotateNativeRefreshToken(issued.refreshToken, allow)).toBeNull();
    expect(await findActiveAuthSession(web.id, ids[0])).not.toBeNull();
    expect(await findActiveAuthSession(other.session.id, ids[1])).not.toBeNull();
  });
  it("does not consume a credential when authorization fails with an exception", async () => {
    const issued = await createNativeRefreshSession(ids[0]);
    await expect(rotateNativeRefreshToken(issued.refreshToken, async () => { throw new Error("test outage"); })).rejects.toThrow("test outage");
    expect(await rotateNativeRefreshToken(issued.refreshToken, allow)).not.toBeNull();
  });

  it("revokes replay even when authorization would deny it", async () => {
    const issued = await createNativeRefreshSession(ids[0]);
    expect(await rotateNativeRefreshToken(issued.refreshToken, allow)).not.toBeNull();
    expect(await rotateNativeRefreshToken(issued.refreshToken, async () => false)).toBeNull();
    expect(await findActiveAuthSession(issued.session.id, ids[0])).toBeNull();
  });

  it("rolls back database writes when authorization fails inside the transaction", async () => {
    const issued = await createNativeRefreshSession(ids[0]);
    await expect(rotateNativeRefreshToken(issued.refreshToken, async (_id, tx) => {
      await tx.update(nativeRefreshTokens).set({ consumedAt: new Date() })
        .where(eq(nativeRefreshTokens.tokenHash, refreshHash(issued.refreshToken)));
      await tx.execute(sql`SELECT 1 / 0`);
      return true;
    })).rejects.toThrow();
    const db = await getDb();
    const [row] = await db.select().from(nativeRefreshTokens)
      .where(eq(nativeRefreshTokens.tokenHash, refreshHash(issued.refreshToken)));
    expect(row.consumedAt).toBeNull();
    expect(await rotateNativeRefreshToken(issued.refreshToken, allow)).not.toBeNull();
  });

  it("rejects expiry during transactional authorization", async () => {
    const issued = await createNativeRefreshSession(ids[0]);
    const db = await getDb();
    await db.update(authSessions).set({ expiresAt: new Date(Date.now() + 1200) })
      .where(eq(authSessions.id, issued.session.id));
    expect(await rotateNativeRefreshToken(issued.refreshToken, async (_id, tx) => {
      await tx.execute(sql`SELECT pg_sleep(1.4)`);
      return true;
    })).toBeNull();
    const [row] = await db.select().from(nativeRefreshTokens)
      .where(eq(nativeRefreshTokens.tokenHash, refreshHash(issued.refreshToken)));
    expect(row.consumedAt).toBeNull();
  }, 10000);

  it("recovers idempotently on matching clientRequestId retry and still revokes forged or post-use replay", async () => {
    const issued = await createNativeRefreshSession(ids[0]);
    const attempt1 = newRefreshToken();
    const first = await rotateNativeRefreshToken(issued.refreshToken, allow, { clientRequestId: attempt1 });
    expect(first).not.toBeNull();
    expect(first!.recovered).toBe(false);

    // Lost HTTP response: client retries with the exact same (consumedToken, clientRequestId).
    const recovered = await rotateNativeRefreshToken(issued.refreshToken, allow, { clientRequestId: attempt1 });
    expect(recovered).not.toBeNull();
    expect(recovered!.recovered).toBe(true);
    expect(recovered!.refreshToken).toBe(first!.refreshToken);
    expect(await findActiveAuthSession(issued.session.id, ids[0])).not.toBeNull();

    // Once client uses the replacement token, the previous recovery entry is evicted and replay revokes.
    const attempt2 = newRefreshToken();
    const third = await rotateNativeRefreshToken(recovered!.refreshToken, allow, { clientRequestId: attempt2 });
    expect(third).not.toBeNull();
    expect(third!.recovered).toBe(false);
    expect(await rotateNativeRefreshToken(issued.refreshToken, allow, { clientRequestId: attempt1 })).toBeNull();
    expect(await findActiveAuthSession(issued.session.id, ids[0])).toBeNull();

    // Forged replay with a different clientRequestId must still revoke immediately.
    const secondSession = await createNativeRefreshSession(ids[0]);
    const validAttempt = newRefreshToken();
    const forgedAttempt = newRefreshToken();
    expect(await rotateNativeRefreshToken(secondSession.refreshToken, allow, { clientRequestId: validAttempt })).not.toBeNull();
    expect(await rotateNativeRefreshToken(secondSession.refreshToken, allow, { clientRequestId: forgedAttempt })).toBeNull();
    expect(await findActiveAuthSession(secondSession.session.id, ids[0])).toBeNull();

    // Explicit revocation must block recovery even with the matching clientRequestId.
    const thirdSession = await createNativeRefreshSession(ids[0]);
    const thirdAttempt = newRefreshToken();
    expect(await rotateNativeRefreshToken(thirdSession.refreshToken, allow, { clientRequestId: thirdAttempt })).not.toBeNull();
    await revokeAuthSession(thirdSession.session.id, ids[0]);
    expect(await rotateNativeRefreshToken(thirdSession.refreshToken, allow, { clientRequestId: thirdAttempt })).toBeNull();
  }, 20000);

  it("emits categorized, sanitized rejection reasons without leaking refresh tokens", async () => {
    const db = await getDb();
    const reasons: Array<{ reason: string; userId?: number; sessionRef?: string; hasClientRequestId: boolean; serverUptimeSec: number }> = [];
    const onReject = (diag: any) => reasons.push(diag);

    await rotateNativeRefreshToken("bad-short-token", allow, { onReject });
    expect(reasons.at(-1)?.reason).toBe("invalid_token_format");

    const unknownToken = newRefreshToken();
    await rotateNativeRefreshToken(unknownToken, allow, { onReject });
    expect(reasons.at(-1)?.reason).toBe("unknown_token");
    expect(JSON.stringify(reasons.at(-1))).not.toContain(unknownToken);

    const revoked = await createNativeRefreshSession(ids[0]);
    await revokeAuthSession(revoked.session.id, ids[0]);
    await rotateNativeRefreshToken(revoked.refreshToken, allow, { onReject });
    expect(reasons.at(-1)).toMatchObject({ reason: "session_revoked", userId: ids[0] });
    expect(JSON.stringify(reasons.at(-1))).not.toContain(revoked.refreshToken);
    expect(JSON.stringify(reasons.at(-1))).not.toContain(revoked.session.id);

    const expired = await createNativeRefreshSession(ids[0]);
    await db.update(authSessions).set({ expiresAt: new Date(Date.now() - 60_000) }).where(eq(authSessions.id, expired.session.id));
    await rotateNativeRefreshToken(expired.refreshToken, allow, { onReject });
    expect(reasons.at(-1)).toMatchObject({ reason: "session_expired", userId: ids[0] });

    const denied = await createNativeRefreshSession(ids[0]);
    await rotateNativeRefreshToken(denied.refreshToken, async () => false, { onReject });
    expect(reasons.at(-1)).toMatchObject({ reason: "authz_denied", userId: ids[0] });

    const replayMiss = await createNativeRefreshSession(ids[0]);
    const attemptA = newRefreshToken();
    const attemptB = newRefreshToken();
    expect(await rotateNativeRefreshToken(replayMiss.refreshToken, allow, { clientRequestId: attemptA })).not.toBeNull();
    await rotateNativeRefreshToken(replayMiss.refreshToken, allow, { clientRequestId: attemptB, onReject });
    expect(reasons.at(-1)).toMatchObject({
      reason: "replay_recovery_miss",
      userId: ids[0],
      hasClientRequestId: true,
    });
    expect(typeof reasons.at(-1)?.serverUptimeSec).toBe("number");
    expect(JSON.stringify(reasons.at(-1))).not.toContain(replayMiss.refreshToken);
    expect(JSON.stringify(reasons.at(-1))).not.toContain(attemptB);

    const replayNoId = await createNativeRefreshSession(ids[0]);
    expect(await rotateNativeRefreshToken(replayNoId.refreshToken, allow)).not.toBeNull();
    await rotateNativeRefreshToken(replayNoId.refreshToken, allow, { onReject });
    expect(reasons.at(-1)).toMatchObject({
      reason: "replay_no_client_request_id",
      userId: ids[0],
      hasClientRequestId: false,
    });
  }, 20000);
});
