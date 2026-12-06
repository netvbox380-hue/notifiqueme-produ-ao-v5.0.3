import { execFileSync } from "node:child_process";
import { randomUUID } from "node:crypto";
import { performance } from "node:perf_hooks";
import { describe, expect, it } from "vitest";
import { sql } from "drizzle-orm";
import { getDb, withDbDeadline } from "../db";
import { assertRateLimit } from "./rateLimit";
import express from "express";
import { registerNativeAuthRoutes } from "./nativeAuth";
import type { Server } from "node:http";

const container = process.env.NOTIFIQUEME_TEST_PG_CONTAINER;
const url = process.env.NOTIFIQUEME_TEST_PG_URL;
const enabled = Boolean(container && url);
const suite = enabled ? describe : describe.skip;
const pause = () => execFileSync("docker", ["pause", container!], { timeout: 15000 });
const resume = () => execFileSync("docker", ["unpause", container!], { timeout: 15000 });
const request = { ip: "198.51.100.77", headers: {} };

suite("PostgreSQL warm pool outage and recovery", () => {
  it("fails closed for 100 requests during a frozen database and recovers in the same process", async () => {
    // Never pause a non-CI database or a container supplied by a production environment.
    if (process.env.GITHUB_ACTIONS !== "true" || process.env.NODE_ENV !== "test" ||
        process.env.DATABASE_URL !== url || !/^[a-f0-9]{12,64}$/.test(container!)) {
      throw new Error("Outage test requires the isolated GitHub Actions PostgreSQL service");
    }
    const parsed = new URL(url!);
    if (parsed.hostname !== "127.0.0.1" || parsed.pathname !== "/notifiqueme_ci") {
      throw new Error("Unexpected database for outage test");
    }
    const key = `ci.outage.${randomUUID()}`;
    const admit = () => assertRateLimit({ req: request, key, limit: 1000, windowMs: 60000 });
    await admit();
    const old = await getDb();
    pause();
    try {
      const start = performance.now();
      const results = await Promise.allSettled(Array.from({ length: 100 }, () => admit()));
      const elapsed = performance.now() - start;
      expect(results.every(r => r.status === "rejected")).toBe(true);
      for (const r of results) {
        if (r.status === "rejected") expect(r.reason).toMatchObject({ code: "INTERNAL_SERVER_ERROR", cause: { message: "AUTH_UNAVAILABLE" } });
      }
      expect(elapsed).toBeLessThan(10000);
      console.info("Frozen PostgreSQL: 100 rejected; elapsed ms:", Math.round(elapsed));
    } finally {
      resume();
    }
    const recovered = await withDbDeadline(async () => {
      const db = await getDb();
      await db.execute(sql`SELECT 1`);
      return db;
    });
    expect(recovered).not.toBe(old);
    await expect(admit()).resolves.toBeUndefined();
    await recovered.execute(sql`DELETE FROM rate_limits WHERE "key" = ${key + ":198.51.100.77"}`);
  }, 45000);

  it("returns HTTP 503 during database outage and recovers without restarting HTTP", async () => {
    if (process.env.GITHUB_ACTIONS !== "true" || process.env.NODE_ENV !== "test" ||
        process.env.DATABASE_URL !== url || !/^[a-f0-9]{12,64}$/.test(container!)) {
      throw new Error("Outage test requires isolated GitHub Actions PostgreSQL");
    }
    const parsed = new URL(url!);
    if (parsed.hostname !== "127.0.0.1" || parsed.pathname !== "/notifiqueme_ci") throw new Error("Unexpected database");
    const app = express();
    app.use(express.json());
    registerNativeAuthRoutes(app);
    let server: Server | undefined;
    const loginId = "ci-outage-" + randomUUID();
    try {
      server = app.listen(0, "127.0.0.1");
      await new Promise<void>((resolve, reject) => { server!.once("listening", resolve); server!.once("error", reject); });
      const address = server.address();
      if (!address || typeof address === "string") throw new Error("HTTP port unavailable");
      const call = (route: string, body: object) => fetch(`http://127.0.0.1:${address.port}/api/native/auth/${route}`, {
        method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body), signal: AbortSignal.timeout(12000)
      });
      const login = () => call("login", { loginId, password: "invalid-password" });
      expect((await login()).status).toBe(401);
      pause();
      try {
        const responses = await Promise.all([login(), call("refresh", { refreshToken: "invalid" }), call("logout", { refreshToken: "invalid" })]);
        for (const response of responses) {
          expect(response.status).toBe(503);
          expect(response.headers.get("cache-control")).toContain("no-store");
          const body = await response.json();
          expect(body).not.toHaveProperty("accessToken");
          expect(body).not.toHaveProperty("refreshToken");
        }
      } finally { resume(); }
      await withDbDeadline(async () => { const db = await getDb(); await db.execute(sql`SELECT 1`); });
      expect((await login()).status).toBe(401);
    } finally {
      if (server) await new Promise<void>(resolve => server!.close(() => resolve()));
    }
  }, 60000);
});
