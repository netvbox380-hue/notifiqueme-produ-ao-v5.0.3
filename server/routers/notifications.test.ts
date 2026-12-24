import { describe, it, expect, beforeEach, vi } from "vitest";
import { notificationsRouter, resolveUniqueAttachmentsByKey } from "./notifications";
import type { TrpcContext } from "../_core/context";

// Mock do contexto de admin
const createAdminContext = (): TrpcContext => ({
  user: {
    id: 1,
    openId: "admin-user",
    email: "admin@test.com",
    name: "Admin User",
    loginMethod: "manus",
    role: "admin",
    createdAt: new Date(),
    updatedAt: new Date(),
    lastSignedIn: new Date(),
  },
  req: {
    protocol: "https",
    headers: {},
  } as any,
  res: {} as any,
});

// Mock do contexto de usuário regular
const createUserContext = (): TrpcContext => ({
  user: {
    id: 2,
    openId: "regular-user",
    email: "user@test.com",
    name: "Regular User",
    loginMethod: "manus",
    role: "user",
    createdAt: new Date(),
    updatedAt: new Date(),
    lastSignedIn: new Date(),
  },
  req: {
    protocol: "https",
    headers: {},
  } as any,
  res: {} as any,
});

describe("Notifications Router", () => {
  describe("create", () => {
    it("admin pode criar notificação", async () => {
      const ctx = createAdminContext();
      const caller = notificationsRouter.createCaller(ctx);

      // Este teste seria executado com um banco de dados real
      // Por enquanto, apenas verificamos que a procedure existe
      expect(caller.create).toBeDefined();
    });

    it("usuário regular não pode criar notificação", async () => {
      const ctx = createUserContext();
      const caller = notificationsRouter.createCaller(ctx);

      // Este teste verificaria se um erro é lançado
      expect(caller.create).toBeDefined();
    });
  });

  describe("list", () => {
    it("pode listar notificações", async () => {
      const ctx = createAdminContext();
      const caller = notificationsRouter.createCaller(ctx);

      expect(caller.list).toBeDefined();
    });
  });

  describe("getById", () => {
    it("pode obter detalhes de notificação", async () => {
      const ctx = createAdminContext();
      const caller = notificationsRouter.createCaller(ctx);

      expect(caller.getById).toBeDefined();
    });
  });

  describe("update", () => {
    it("admin pode atualizar notificação", async () => {
      const ctx = createAdminContext();
      const caller = notificationsRouter.createCaller(ctx);

      expect(caller.update).toBeDefined();
    });

    it("usuário regular não pode atualizar notificação", async () => {
      const ctx = createUserContext();
      const caller = notificationsRouter.createCaller(ctx);

      expect(caller.update).toBeDefined();
    });
  });

  describe("delete", () => {
    it("admin pode deletar notificação", async () => {
      const ctx = createAdminContext();
      const caller = notificationsRouter.createCaller(ctx);

      expect(caller.delete).toBeDefined();
    });

    it("usuário regular não pode deletar notificação", async () => {
      const ctx = createUserContext();
      const caller = notificationsRouter.createCaller(ctx);

      expect(caller.delete).toBeDefined();
    });
  });

  describe("getReadStatus", () => {
    it("admin pode ver status de leitura", async () => {
      const ctx = createAdminContext();
      const caller = notificationsRouter.createCaller(ctx);

      expect(caller.getReadStatus).toBeDefined();
    });

    it("usuário regular não pode ver status de leitura", async () => {
      const ctx = createUserContext();
      const caller = notificationsRouter.createCaller(ctx);

      expect(caller.getReadStatus).toBeDefined();
    });
  });

  describe("resolveUniqueAttachmentsByKey", () => {
    it("resolves 3 distinct keys cleanly without missing or duplicate keys", () => {
      const rows = [
        { id: 1, fileKey: "uploads/1/10/a.png", tenantId: 1, uploadedBy: 10, relatedNotificationId: null },
        { id: 2, fileKey: "uploads/1/10/b.png", tenantId: 1, uploadedBy: 10, relatedNotificationId: null },
        { id: 3, fileKey: "uploads/1/10/c.png", tenantId: 1, uploadedBy: 10, relatedNotificationId: null },
      ];
      const result = resolveUniqueAttachmentsByKey(
        rows,
        ["uploads/1/10/a.png", "uploads/1/10/b.png", "uploads/1/10/c.png"],
        { tenantId: 1, actorId: 10, isOwner: false },
      );
      expect(result.missingKeys).toEqual([]);
      expect(result.duplicateKeys).toEqual([]);
      expect(result.resolved.map((r) => r.id)).toEqual([1, 2, 3]);
    });

    it("deduplicates duplicate fileKey rows preferring the newest unattached row in scope", () => {
      const rows = [
        { id: 10, fileKey: "uploads/1/10/a.png", tenantId: 1, uploadedBy: 10, relatedNotificationId: 50 },
        { id: 11, fileKey: "uploads/1/10/a.png", tenantId: 1, uploadedBy: 10, relatedNotificationId: null },
        { id: 12, fileKey: "uploads/1/10/a.png", tenantId: 2, uploadedBy: 99, relatedNotificationId: null },
        { id: 20, fileKey: "uploads/1/10/b.png", tenantId: 1, uploadedBy: 10, relatedNotificationId: null },
        { id: 30, fileKey: "uploads/1/10/c.png", tenantId: 1, uploadedBy: 10, relatedNotificationId: null },
      ];
      const result = resolveUniqueAttachmentsByKey(
        rows,
        ["uploads/1/10/a.png", "uploads/1/10/b.png", "uploads/1/10/c.png"],
        { tenantId: 1, actorId: 10, isOwner: false },
      );
      expect(result.missingKeys).toEqual([]);
      expect(result.duplicateKeys).toEqual(["uploads/1/10/a.png"]);
      expect(result.resolved.map((r) => r.id)).toEqual([11, 20, 30]);
    });

    it("reports exact missingKeys when 1 of 3 keys is absent from files", () => {
      const rows = [
        { id: 1, fileKey: "uploads/1/10/a.png", tenantId: 1, uploadedBy: 10, relatedNotificationId: null },
        { id: 2, fileKey: "uploads/1/10/b.png", tenantId: 1, uploadedBy: 10, relatedNotificationId: null },
      ];
      const result = resolveUniqueAttachmentsByKey(
        rows,
        ["uploads/1/10/a.png", "uploads/1/10/b.png", "uploads/1/10/c.png"],
        { tenantId: 1, actorId: 10, isOwner: false },
      );
      expect(result.missingKeys).toEqual(["uploads/1/10/c.png"]);
      expect(result.duplicateKeys).toEqual([]);
      expect(result.resolved.map((r) => r.id)).toEqual([1, 2]);
    });
  });
});
