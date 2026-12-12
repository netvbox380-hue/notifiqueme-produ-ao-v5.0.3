import { randomBytes, randomUUID } from "node:crypto";
import { describe, expect, it } from "vitest";
import { eq, inArray } from "drizzle-orm";
import { groups, tenants, trustedDevices, userGroups, users } from "../../drizzle/schema";
import { getDb } from "../db";
import { hashToken } from "../_core/deviceSecurity";
import { hashPassword } from "../_core/password";
import { tenantRouter } from "./tenant";
import { groupsRouter } from "./groups";

const pgDescribe = process.env.NOTIFIQUEME_TEST_PG_URL ? describe : describe.skip;

type TestIds = { tenantIds: number[]; userIds: number[]; groupIds: number[]; deviceUserIds: number[] };

function callerContext(user: typeof users.$inferSelect, deviceToken: string) {
  return {
    user,
    req: {
      protocol: "https",
      headers: {
        cookie: `nm_trusted_device=${deviceToken}`,
        "user-agent": "users-groups-postgres-homologation",
        "x-forwarded-for": randomBytes(4).toString("hex"),
      },
    } as any,
    res: { setHeader() {} } as any,
    sessionCookieName: "test-session",
  } as any;
}

async function createAdmin(
  db: Awaited<ReturnType<typeof getDb>>,
  ids: TestIds,
  tenantId: number,
  label: string,
) {
  const [admin] = await db.insert(users).values({
    openId: `ci-users-groups-admin-${label}-${randomUUID()}`,
    tenantId,
    name: `Admin ${label}`,
    email: `admin-${label}-${randomUUID()}@example.com`,
    role: "admin",
    loginMethod: "local",
    passwordHash: hashPassword("AdminPassword-42"),
  }).returning();
  ids.userIds.push(admin.id);
  ids.deviceUserIds.push(admin.id);
  const deviceToken = randomBytes(32).toString("base64url");
  await db.insert(trustedDevices).values({
    userId: admin.id,
    tokenHash: hashToken(deviceToken),
    deviceName: "CI authorized device",
  });
  return { admin, deviceToken };
}

pgDescribe("Users/Groups functional homologation on PostgreSQL", () => {
  it("executes real CRUD, memberships, metrics and cross-tenant/admin isolation", async () => {
    if (process.env.NODE_ENV !== "test" || process.env.DATABASE_URL !== process.env.NOTIFIQUEME_TEST_PG_URL) {
      throw new Error("Isolated test database required");
    }

    const db = await getDb();
    const ids: TestIds = { tenantIds: [], userIds: [], groupIds: [], deviceUserIds: [] };

    try {
      const [tenantA] = await db.insert(tenants).values({
        name: "CI users groups tenant A",
        slug: `ci-users-groups-a-${randomUUID()}`,
      }).returning();
      const [tenantB] = await db.insert(tenants).values({
        name: "CI users groups tenant B",
        slug: `ci-users-groups-b-${randomUUID()}`,
      }).returning();
      ids.tenantIds.push(tenantA.id, tenantB.id);

      const actorA = await createAdmin(db, ids, tenantA.id, "a");
      const actorB = await createAdmin(db, ids, tenantB.id, "b");
      const usersA = tenantRouter.createCaller(callerContext(actorA.admin, actorA.deviceToken));
      const groupsA = groupsRouter.createCaller(callerContext(actorA.admin, actorA.deviceToken));
      const usersB = tenantRouter.createCaller(callerContext(actorB.admin, actorB.deviceToken));
      const groupsB = groupsRouter.createCaller(callerContext(actorB.admin, actorB.deviceToken));

      const createdGroupA = await groupsA.create({ name: "Equipe A", description: "Grupo inicial" });
      const groupAId = createdGroupA.group.id;
      ids.groupIds.push(groupAId);
      const createdGroupB = await groupsB.create({ name: "Equipe B", description: "Grupo isolado" });
      const groupBId = createdGroupB.group.id;
      ids.groupIds.push(groupBId);

      const createdUserA = await usersA.createUser({
        name: "Usuário A",
        loginId: `ci-user-a-${randomUUID().slice(0, 8)}`,
        password: "UserPassword-42",
        email: `user-a-${randomUUID()}@example.com`,
        groupId: groupAId,
      });
      const userAId = createdUserA.user.id;
      ids.userIds.push(userAId);
      expect(createdUserA.user).not.toHaveProperty("passwordHash");
      const createdUserB = await usersB.createUser({
        name: "Usuário B",
        loginId: `ci-user-b-${randomUUID().slice(0, 8)}`,
        password: "UserPassword-42",
      });
      const userBId = createdUserB.user.id;
      ids.userIds.push(userBId);

      const listedA = await usersA.listMyUsers();
      expect(listedA.map((row) => row.id)).toContain(userAId);
      expect(listedA.find((row) => row.id === userAId)).not.toHaveProperty("passwordHash");
      expect(listedA.find((row) => row.id === userBId)).toBeUndefined();

      const initialUserGroups = await usersA.getUserGroups({ id: userAId });
      expect(initialUserGroups.groupIds).toEqual([groupAId]);
      expect((await groupsA.getMembers({ groupId: groupAId })).userIds).toEqual([userAId]);

      const updatedUser = await usersA.updateUser({
        id: userAId,
        name: "Usuário A atualizado",
        announcementEnabled: true,
        announcementBody: "Aviso real do CI",
      });
      expect(updatedUser.user.name).toBe("Usuário A atualizado");
      expect(updatedUser.user.announcementEnabled).toBe(true);
      expect(updatedUser.user.announcementBody).toBe("Aviso real do CI");
      expect(updatedUser.user).not.toHaveProperty("passwordHash");

      const secondGroup = await groupsA.create({ name: "Equipe A 2", description: "Grupo adicional" });
      const secondGroupId = secondGroup.group.id;
      ids.groupIds.push(secondGroupId);
      await usersA.setUserGroups({ userId: userAId, groupIds: [secondGroupId] });
      expect(await usersA.getUserGroups({ id: userAId })).toEqual({ groupIds: [secondGroupId] });
      expect(await groupsA.getMembers({ groupId: groupAId })).toEqual({ userIds: [] });

      await groupsA.setMembers({ groupId: secondGroupId, memberUserIds: [userAId] });
      expect(await groupsA.getMembers({ groupId: secondGroupId })).toEqual({ userIds: [userAId] });
      expect((await groupsA.list()).data.find((row) => row.id === secondGroupId)?.memberCount).toBe(1);
      expect((await groupsA.overview()).groupedUsers).toBe(1);

      await expect(usersA.getUserGroups({ id: userBId })).rejects.toMatchObject({ code: "NOT_FOUND" });
      await expect(usersA.updateUser({ id: userBId, name: "Vazamento" })).rejects.toMatchObject({ code: "NOT_FOUND" });
      await expect(usersA.deleteUser({ id: userBId })).rejects.toMatchObject({ code: "NOT_FOUND" });
      await expect(groupsA.getMembers({ groupId: groupBId })).rejects.toMatchObject({ code: "NOT_FOUND" });
      await expect(groupsA.update({ id: groupBId, name: "Vazamento" })).rejects.toMatchObject({ code: "NOT_FOUND" });
      await expect(groupsA.setMembers({ groupId: groupBId, memberUserIds: [userAId] })).rejects.toMatchObject({ code: "NOT_FOUND" });
      await expect(usersA.setUserGroups({ userId: userAId, groupIds: [groupBId] })).rejects.toMatchObject({ code: "BAD_REQUEST" });
      await expect(usersA.createUser({
        name: "Usuário inválido",
        loginId: `ci-cross-${randomUUID().slice(0, 8)}`,
        password: "UserPassword-42",
        groupId: groupBId,
      })).rejects.toMatchObject({ code: "BAD_REQUEST" });
      await expect(groupsA.setMembers({ groupId: secondGroupId, memberUserIds: [userBId] })).rejects.toMatchObject({ code: "BAD_REQUEST" });

      await usersA.setUserGroups({ userId: userAId, groupIds: [] });
      expect(await usersA.getUserGroups({ id: userAId })).toEqual({ groupIds: [] });
      await groupsA.delete({ id: secondGroupId });
      expect((await groupsA.list()).data.some((row) => row.id === secondGroupId)).toBe(false);
      await usersA.deleteUser({ id: userAId });
      expect((await usersA.listMyUsers()).some((row) => row.id === userAId)).toBe(false);
    } finally {
      if (ids.userIds.length) await db.delete(userGroups).where(inArray(userGroups.userId, ids.userIds));
      if (ids.groupIds.length) await db.delete(userGroups).where(inArray(userGroups.groupId, ids.groupIds));
      if (ids.groupIds.length) await db.delete(groups).where(inArray(groups.id, ids.groupIds));
      if (ids.deviceUserIds.length) await db.delete(trustedDevices).where(inArray(trustedDevices.userId, ids.deviceUserIds));
      if (ids.userIds.length) await db.delete(users).where(inArray(users.id, ids.userIds));
      if (ids.tenantIds.length) await db.delete(tenants).where(inArray(tenants.id, ids.tenantIds));
    }
  }, 60000);
});
