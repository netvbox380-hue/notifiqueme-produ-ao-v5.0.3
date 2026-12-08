import { describe, expect, it, vi } from "vitest";
import { dispatchQueuedNotificationPushes } from "./queue";

describe("queued notification push channels", () => {
  const input = {
    tenantId: 12,
    notificationId: 34,
    userIds: [5, 6],
    title: "Aviso reservado",
    content: "Conteúdo que não pode seguir pelo FCM",
  };
  const pushResult = {
    sentUserIds: [5],
    failedUserIds: [],
    skippedUserIds: [6],
    errorsByUserId: {},
    pushConfigured: true,
  };

  it("sends Web Push and only the generic native inbox hint for the same committed recipients", async () => {
    const sendWebPush = vi.fn(async () => pushResult);
    const sendNativeHints = vi.fn(async () => undefined);

    const result = await dispatchQueuedNotificationPushes(input, { sendWebPush, sendNativeHints });

    expect(result).toEqual(pushResult);
    expect(sendWebPush).toHaveBeenCalledWith(input);
    expect(sendNativeHints).toHaveBeenCalledWith({
      tenantId: input.tenantId,
      notificationId: input.notificationId,
      userIds: input.userIds,
    });
  });

  it("does not let a native FCM failure break the authenticated inbox or Web Push job", async () => {
    const sendWebPush = vi.fn(async () => pushResult);
    const sendNativeHints = vi.fn(async () => { throw new Error("provider unavailable"); });

    await expect(dispatchQueuedNotificationPushes(input, { sendWebPush, sendNativeHints }))
      .resolves.toEqual(pushResult);
    expect(sendWebPush).toHaveBeenCalledTimes(1);
    expect(sendNativeHints).toHaveBeenCalledTimes(1);
  });

  it("does not suppress Web Push failures that the queue must retry", async () => {
    const sendWebPush = vi.fn(async () => { throw new Error("web push failed"); });
    const sendNativeHints = vi.fn(async () => undefined);

    await expect(dispatchQueuedNotificationPushes(input, { sendWebPush, sendNativeHints }))
      .rejects.toThrow("web push failed");
    expect(sendNativeHints).toHaveBeenCalledTimes(1);
  });
});
