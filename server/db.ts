import { eq, sql } from "drizzle-orm";
import { drizzle } from "drizzle-orm/postgres-js";
import postgres from "postgres";
import type { User, InsertUser } from "../drizzle/schema";
import { users } from "../drizzle/schema";
import { ENV } from "./_core/env";
import { ensureSchema } from "./_core/ensureSchema";

let _db: ReturnType<typeof drizzle> | null = null;
let _dbInitPromise: Promise<ReturnType<typeof drizzle>> | null = null;

async function initializeDb() {
  const client = postgres(ENV.databaseUrl, {
    ssl: { rejectUnauthorized: false },
    max: 10,
    idle_timeout: 20,
    connect_timeout: 10,
  });
  try {
    const candidate = drizzle(client);
    // Serialize schema changes across web/worker processes on one transaction.
    await candidate.transaction(async (tx) => {
      await tx.execute(sql`SELECT pg_advisory_xact_lock(726418031)`);
      await ensureSchema(tx as unknown as Parameters<typeof ensureSchema>[0]);
    });
    _db = candidate;
    return candidate;
  } catch (error) {
    await client.end({ timeout: 5 }).catch(() => undefined);
    throw error;
  }
}

export async function getDb(): Promise<NonNullable<typeof _db>> {
  if (_db) return _db;
  if (!ENV.databaseUrl) throw new Error("[Database] DATABASE_URL ausente.");
  if (!_dbInitPromise) {
    _dbInitPromise = initializeDb().finally(() => {
      _dbInitPromise = null;
    });
  }
  return _dbInitPromise;
}

// Função para verificar se é o owner do sistema
function isSystemOwner(openId: string): boolean {
  const ownerOpenId = ENV.ownerOpenId;
  if (!ownerOpenId) return false;
  return openId.toLowerCase() === ownerOpenId.toLowerCase();
}

export async function upsertUser(user: InsertUser): Promise<void> {
  if (!user.openId) {
    throw new Error("User openId is required for upsert");
  }

  const db = await getDb();
  if (!db) {
    console.warn("[Database] Cannot upsert user: database not available");
    return;
  }

  try {
    const isOwner = isSystemOwner(user.openId);

    const values: Partial<InsertUser> = {
      openId: user.openId,
    };

    const updateSet: Record<string, unknown> = {};

    const textFields = ["name", "email", "loginMethod", "passwordHash"] as const;
    type TextField = (typeof textFields)[number];

    const assignNullable = (field: TextField) => {
      const value = user[field];
      if (value === undefined) return;
      const normalized = value ?? null;
      (values as any)[field] = normalized;
      (updateSet as any)[field] = normalized;
    };

    textFields.forEach(assignNullable);

    if (user.lastSignedIn !== undefined) {
      values.lastSignedIn = user.lastSignedIn;
      updateSet.lastSignedIn = user.lastSignedIn;
    }

    if (isOwner) {
      values.role = "owner";
      updateSet.role = "owner";
      values.tenantId = null;
      updateSet.tenantId = null;
      values.createdByAdminId = null;
      updateSet.createdByAdminId = null;

      console.log(
        `[Database] 👑 Usuário ${user.openId} identificado como OWNER do sistema`
      );
    } else if (user.role !== undefined) {
      values.role = user.role;
      updateSet.role = user.role;
    }

    if (user.tenantId !== undefined && !isOwner) {
      values.tenantId = user.tenantId;
      updateSet.tenantId = user.tenantId;
    }

    if (user.createdByAdminId !== undefined && !isOwner) {
      values.createdByAdminId = user.createdByAdminId;
      updateSet.createdByAdminId = user.createdByAdminId;
    }

    if (!values.lastSignedIn) {
      values.lastSignedIn = new Date();
    }
    if (!updateSet.lastSignedIn) {
      updateSet.lastSignedIn = values.lastSignedIn;
    }

    // 🛡️ TRAVA FINAL: nunca permitir coluna "undefined"
    delete (updateSet as any)["undefined"];
    delete (values as any)["undefined"];

    await db
      .insert(users)
      .values(values as any)
      .onConflictDoUpdate({
        target: users.openId,
        set: updateSet as any,
      });

    console.log(
      `[Database] ✅ Usuário ${user.openId} upserted com role: ${
        (values as any).role || "user"
      }`
    );
  } catch (error) {
    console.error("[Database] ❌ Failed to upsert user:", error);
    throw error;
  }
}

export async function getUserByOpenId(openId: string): Promise<User | null> {
  const db = await getDb();
  if (!db) return null;

  let retries = 3;
  while (retries > 0) {
    try {
      const result = await db
        .select()
        .from(users)
        .where(eq(users.openId, openId))
        .limit(1);

      return result.length > 0 ? (result[0] as User) : null;
    } catch (error) {
      retries--;
      if (retries > 0) {
        await new Promise((resolve) => setTimeout(resolve, 500));
      } else {
        console.error("[Database] ❌ Failed to get user after retries:", error);
        throw error;
      }
    }
  }

  return null;
}

// Função para atualizar role de um usuário
export async function updateUserRole(
  userId: number,
  role: "user" | "admin" | "reseller" | "owner",
  tenantId?: number | null
) {
  const db = await getDb();
  if (!db) throw new Error("Database not available");

  const updateData: Record<string, unknown> = { role };
  if (tenantId !== undefined) updateData.tenantId = tenantId;

  await db.update(users).set(updateData).where(eq(users.id, userId));
}

// Execução SQL arbitrária foi desabilitada por segurança.
export async function executeRawSQL(_sqlQuery: string) {
  throw new Error("executeRawSQL desabilitado por segurança");
}
