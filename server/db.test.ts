import { describe, expect, it, vi } from "vitest";

const DATABASE_URL =
  "postgresql://user:pass@aws-0-sa-east-1.pooler.supabase.com:6543/postgres";

const mocks = vi.hoisted(() => {
  const executeMock = vi.fn(async () => []);
  const txMock = { execute: executeMock };
  const dbMock = {
    transaction: vi.fn(async (fn: (tx: typeof txMock) => Promise<unknown>) => fn(txMock)),
  };
  const endMock = vi.fn(async () => undefined);
  const postgresMock = vi.fn(() => ({ end: endMock }));
  const drizzleMock = vi.fn(() => dbMock);
  const ensureSchemaMock = vi.fn(async () => undefined);
  return { executeMock, txMock, dbMock, endMock, postgresMock, drizzleMock, ensureSchemaMock };
});

vi.mock("postgres", () => ({
  default: mocks.postgresMock,
}));

vi.mock("drizzle-orm/postgres-js", () => ({
  drizzle: mocks.drizzleMock,
}));

vi.mock("./_core/ensureSchema", () => ({
  ensureSchema: mocks.ensureSchemaMock,
}));

vi.mock("./_core/env", () => ({
  ENV: {
    databaseUrl: DATABASE_URL,
    isProduction: true,
    ownerOpenId: "",
  },
}));

describe("getDb postgres-js pooler compatibility", () => {
  it("disables prepared statements and runs ensureSchema inside the startup transaction", async () => {
    const { getDb } = await import("./db");
    const db = await getDb();

    expect(db).toBe(mocks.dbMock);
    expect(mocks.postgresMock).toHaveBeenCalledTimes(1);
    expect(mocks.postgresMock).toHaveBeenCalledWith(
      DATABASE_URL,
      expect.objectContaining({ prepare: false }),
    );
    expect(mocks.dbMock.transaction).toHaveBeenCalledTimes(1);
    expect(mocks.executeMock).toHaveBeenCalledTimes(1);
    expect(mocks.ensureSchemaMock).toHaveBeenCalledTimes(1);
    expect(mocks.ensureSchemaMock).toHaveBeenCalledWith(mocks.txMock);
  });
});
