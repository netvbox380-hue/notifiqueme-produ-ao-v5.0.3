import { and, asc, eq, inArray, isNull, lte, sql, notExists } from "drizzle-orm";
import { TRPCError } from "@trpc/server";
import { storageDelete, storageHead, getStorageMode } from "../storage";
import { alias } from "drizzle-orm/pg-core";
import { files, fileUploadLifecycle, notifications, personalStickers, schedules, tenants } from "../../drizzle/schema";
import { isPersonalStickerFileKey } from "../../shared/stickerImage";

/**
 * Tracked uploads must be confirmed before being attached to a notification
 * or schedule. Files predating lifecycle tracking (no lifecycle row) remain
 * compatible and are treated as legacy.
 */
export async function assertUploadsConfirmed(db: any, fileKeys: string[]): Promise<void> {
  const keys = [...new Set(fileKeys.filter((key) => typeof key === "string" && key.startsWith("uploads/")))];
  if (!keys.length) return;

  const rows = await db
    .select({ fileKey: files.fileKey, state: fileUploadLifecycle.state })
    .from(files)
    .leftJoin(fileUploadLifecycle, eq(fileUploadLifecycle.fileId, files.id))
    .where(inArray(files.fileKey, keys));

  const foundKeys = new Set(rows.map((row: { fileKey: string }) => row.fileKey));
  const missingKeys = keys.filter((key) => !foundKeys.has(key));
  if (missingKeys.length) {
    throw new TRPCError({
      code: "PRECONDITION_FAILED",
      message: "Um ou mais anexos não estão disponíveis. Selecione os arquivos novamente.",
    });
  }

  for (const row of rows) {
    if (row.state !== null && row.state !== "CONFIRMED") {
      throw new TRPCError({
        code: "PRECONDITION_FAILED",
        message: "Um anexo ainda não foi confirmado pelo armazenamento. Aguarde a conclusão do upload.",
      });
    }
  }
}

// Inventory deliberately errs on the side of retention. URLs can contain the
// key in their path, or encode slashes in a proxy query parameter. A substring
// match is sufficient for preservation, not for granting access or deletion.
// Unknown encodings are not evidence of absence; cleanup stays disabled.
function mayReferenceUpload(value: any) {
  return sql`position(lower(${files.fileKey}) in lower(coalesce(${value}, ''))) > 0
    OR position(lower(replace(${files.fileKey}, '/', '%2F')) in lower(coalesce(${value}, ''))) > 0`;
}

// Read-only candidate discovery. A candidate is NOT authorization to delete.
// Keep the signing grace period, legacy files, active/confirmed uploads and
// known references intact. The caller must revalidate before any future cleanup.
function abandonedUploadQuery(db: any, limit: number, fileId?: number) {
  if (!Number.isInteger(limit) || limit < 1 || limit > 500) {
    throw new RangeError("Upload candidate limit must be between 1 and 500");
  }
  const otherFile = alias(files, "other_file");
  return db.select({
    fileId: files.id,
    fileKey: files.fileKey,
    tenantId: files.tenantId,
    expiresAt: fileUploadLifecycle.expiresAt,
  })
    .from(fileUploadLifecycle)
    .innerJoin(files, eq(files.id, fileUploadLifecycle.fileId))
    .where(and(
      fileId === undefined ? undefined : eq(files.id, fileId),
      eq(fileUploadLifecycle.state, "PENDING"),
      isNull(fileUploadLifecycle.confirmedAt),
      lte(fileUploadLifecycle.expiresAt, sql`statement_timestamp() - interval '24 hours'`),
      isNull(files.relatedNotificationId),
      eq(files.isPublic, false),
      notExists(db.select({ id: otherFile.id }).from(otherFile).where(and(
        sql`(${eq(otherFile.fileKey, files.fileKey)} OR ${mayReferenceUpload(otherFile.url)})`,
        sql`${otherFile.id} <> ${files.id}`,
      ))),
      notExists(db.select({ id: notifications.id }).from(notifications).where(
        mayReferenceUpload(notifications.imageUrl),
      )),
      notExists(db.select({ id: schedules.id }).from(schedules).where(
        mayReferenceUpload(schedules.imageUrl),
      )),
      notExists(db.select({ id: tenants.id }).from(tenants).where(
        sql`(${mayReferenceUpload(tenants.brandLogoFileKey)} OR ${mayReferenceUpload(tenants.brandLogoUrl)})`,
      )),
      notExists(db.select({ id: personalStickers.id }).from(personalStickers).where(
        sql`(${eq(personalStickers.fileId, files.id)} OR ${mayReferenceUpload(personalStickers.fileKey)})`,
      )),
    ))
    .orderBy(asc(fileUploadLifecycle.expiresAt), asc(files.id))
    .limit(limit);
}

// Inventory remains read-only; no caller automatically reserves or deletes.
export async function findAbandonedUploadCandidates(db: any, limit = 100) {
  return abandonedUploadQuery(db, limit);
}

/**
 * Explicit, single-file reservation primitive. Not wired into any production
 * scheduler or API. Serializes reservations and confirmation on the lifecycle
 * row, then checks known references in a new statement after acquiring locks.
 * CLEANUP_PENDING is durable, not permission to delete: references can still
 * be introduced by independent writers until all writers share a lock protocol.
 */
export async function reserveAbandonedUpload(db: any, fileId: number) {
  if (!Number.isSafeInteger(fileId) || fileId <= 0) throw new RangeError("Invalid file ID");
  return db.transaction(async (tx: any) => {
    const locked = await tx.select({ fileId: fileUploadLifecycle.fileId })
      .from(fileUploadLifecycle)
      .innerJoin(files, eq(files.id, fileUploadLifecycle.fileId))
      .where(and(eq(fileUploadLifecycle.fileId, fileId), eq(fileUploadLifecycle.state, "PENDING")))
      .for("update", { skipLocked: true });
    if (locked.length !== 1) return null;
    const candidates = await abandonedUploadQuery(tx, 1, fileId);
    if (candidates.length !== 1) return null;
    const changed = await tx.update(fileUploadLifecycle)
      .set({ state: "CLEANUP_PENDING", updatedAt: sql`statement_timestamp()` })
      .where(and(eq(fileUploadLifecycle.fileId, fileId), eq(fileUploadLifecycle.state, "PENDING")))
      .returning({ fileId: fileUploadLifecycle.fileId });
    return changed.length === 1 ? candidates[0] : null;
  });
}

/**
 * Recover reservations left behind by a crashed inventory worker.
 *
 * This only returns CLEANUP_PENDING -> PENDING. It does not delete storage
 * objects or file rows. Keep it disabled until physical deletion has a separate
 * verified protocol; resetting to PENDING keeps downloads and new references
 * blocked by the existing lifecycle gates.
 */
export async function recoverStaleUploadReservations(db: any, staleAfterMs = 15 * 60_000, limit = 100) {
  if (!Number.isSafeInteger(staleAfterMs) || staleAfterMs < 60_000 || staleAfterMs > 24 * 60 * 60_000) {
    throw new RangeError("Reservation recovery age must be between 1 minute and 24 hours");
  }
  if (!Number.isInteger(limit) || limit < 1 || limit > 500) {
    throw new RangeError("Reservation recovery limit must be between 1 and 500");
  }
  const staleBefore = new Date(Date.now() - staleAfterMs);
  return db.transaction(async (tx: any) => {
    const stale = await tx.select({ fileId: fileUploadLifecycle.fileId })
      .from(fileUploadLifecycle)
      .innerJoin(files, eq(files.id, fileUploadLifecycle.fileId))
      .where(and(
        eq(fileUploadLifecycle.state, "CLEANUP_PENDING"),
        lte(fileUploadLifecycle.updatedAt, staleBefore),
      ))
      .orderBy(asc(fileUploadLifecycle.updatedAt), asc(fileUploadLifecycle.fileId))
      .limit(limit)
      .for("update", { skipLocked: true });
    if (!stale.length) return { recovered: [] as number[] };
    const recovered = await tx.update(fileUploadLifecycle)
      .set({ state: "PENDING", updatedAt: sql`statement_timestamp()` })
      .where(and(
        inArray(fileUploadLifecycle.fileId, stale.map((row: { fileId: number }) => row.fileId)),
        eq(fileUploadLifecycle.state, "CLEANUP_PENDING"),
        lte(fileUploadLifecycle.updatedAt, staleBefore),
      ))
      .returning({ fileId: fileUploadLifecycle.fileId });
    return { recovered: recovered.map((row: { fileId: number }) => row.fileId) };
  });
}

// Call only within a transaction that also persists the reference.
// Lock file rows in a consistent order, including legacy rows, and re-read
// lifecycle state after locking. Reservation locks these same file rows.
export async function lockConfirmedUploadReferences(tx: any, fileKeys: string[]) {
  const keys = [...new Set(fileKeys.filter(key => key.startsWith("uploads/")))].sort();
  if (!keys.length) return;
  await tx.select({ id: files.id }).from(files)
    .where(inArray(files.fileKey, keys))
    .orderBy(asc(files.id))
    .for("update");
  await assertUploadsConfirmed(tx, keys);
}

// Metadata registration may introduce a NEW key (no existing file row).
// Existing keys must belong to the same actor and tenant and may not bypass
// a tracked upload's lifecycle. Retain the legacy new-key registration path.
export async function lockMetadataRegistration(tx: any, fileKey: string, tenantId: number, actorId: number) {
  const existing = await tx.select({ id: files.id, tenantId: files.tenantId, uploadedBy: files.uploadedBy })
    .from(files).where(eq(files.fileKey, fileKey)).orderBy(asc(files.id)).for("update");
  if (existing.some((row: { tenantId: number; uploadedBy: number }) =>
    row.tenantId !== tenantId || row.uploadedBy !== actorId)) {
    throw new TRPCError({ code: "FORBIDDEN", message: "Chave de arquivo fora do seu escopo" });
  }
  if (existing.length) {
    const states = await tx.select({ state: fileUploadLifecycle.state }).from(fileUploadLifecycle)
      .where(inArray(fileUploadLifecycle.fileId, existing.map((row: { id: number }) => row.id)));
    if (states.some((row: { state: string }) => row.state !== "CONFIRMED")) {
      throw new TRPCError({ code: "PRECONDITION_FAILED", message: "Upload ainda não confirmado" });
    }
    if (states.length) {
      throw new TRPCError({ code: "CONFLICT", message: "O arquivo já possui cadastro de upload" });
    }
  }
}

// Compatibility for cached PWA clients which PUT successfully but never call
// confirmPutUpload. Invoke only AFTER authorization of the selected file.
// Never delete on mismatch, never resurrect terminal states, and never trust
// client declarations without checking the actual S3 object.
export async function confirmLegacyPendingUpload(db: any, row: Pick<typeof files.$inferSelect, "id" | "fileKey" | "fileSize" | "mimeType">): Promise<boolean> {
  const [lifecycle] = await db.select({ state: fileUploadLifecycle.state })
    .from(fileUploadLifecycle).where(eq(fileUploadLifecycle.fileId, row.id)).limit(1);
  if (!lifecycle || lifecycle.state === "CONFIRMED") return true;
  if (lifecycle.state !== "PENDING" || getStorageMode() !== "s3") return false;
  if (!row.fileKey.startsWith("uploads/") || row.fileKey.includes("..") ||
      row.fileKey.includes("\\") || row.fileKey.includes("\0") ||
      !Number.isSafeInteger(row.fileSize) || Number(row.fileSize) <= 0 || !row.mimeType) return false;
  let actual: Awaited<ReturnType<typeof storageHead>>;
  try {
    actual = await storageHead(row.fileKey);
  } catch (error: any) {
    if (error?.name === "NotFound" || error?.name === "NoSuchKey" || error?.$metadata?.httpStatusCode === 404) return false;
    throw new TRPCError({ code: "INTERNAL_SERVER_ERROR", message: "Não foi possível verificar o arquivo no armazenamento" });
  }
  const mime = (value: string | null) => (value ?? "").split(";")[0].trim().toLowerCase();
  if (actual.size !== row.fileSize || !mime(actual.contentType) || mime(actual.contentType) !== mime(row.mimeType)) return false;
  const changed = await db.update(fileUploadLifecycle)
    .set({ state: "CONFIRMED", confirmedAt: sql`statement_timestamp()`, updatedAt: sql`statement_timestamp()` })
    .where(and(eq(fileUploadLifecycle.fileId, row.id), eq(fileUploadLifecycle.state, "PENDING")))
    .returning({ fileId: fileUploadLifecycle.fileId });
  if (changed.length === 1) return true;
  const [current] = await db.select({ state: fileUploadLifecycle.state })
    .from(fileUploadLifecycle).where(eq(fileUploadLifecycle.fileId, row.id)).limit(1);
  return current?.state === "CONFIRMED";
}

// Authorize the complete batch before any storage request or lifecycle write.
// Do not hold a database transaction open while waiting on S3.
export async function confirmAuthorizedUploadBatch<T extends Pick<typeof files.$inferSelect, "id" | "fileKey" | "fileSize" | "mimeType">>(
  db: any, rows: readonly T[], authorize: (row: T) => Promise<void>
): Promise<void> {
  for (const row of rows) await authorize(row);
  for (const row of rows) {
    if (!(await confirmLegacyPendingUpload(db, row))) {
      throw new TRPCError({
        code: "PRECONDITION_FAILED",
        message: "Um ou mais anexos ainda não estão disponíveis no armazenamento",
      });
    }
  }
}

// Schedule creation/editing accepts a reusable image, unlike the one-time
// notification attachment policy. Preserve reuse and external URLs, but
// validate ownership before verifying any pending stored upload.
export async function confirmScheduleUpload(db: any, imageUrl: string | undefined, tenantId: number, actorId: number, isOwner: boolean): Promise<void> {
  if (!imageUrl?.startsWith("uploads/")) return;
  const rows: Array<Pick<typeof files.$inferSelect, "id" | "fileKey" | "fileSize" | "mimeType" | "tenantId" | "uploadedBy">> =
    await db.select({
      id: files.id, fileKey: files.fileKey, fileSize: files.fileSize,
      mimeType: files.mimeType, tenantId: files.tenantId, uploadedBy: files.uploadedBy,
    }).from(files).where(eq(files.fileKey, imageUrl));
  if (!rows.length) throw new TRPCError({ code: "PRECONDITION_FAILED", message: "Imagem do agendamento não encontrada" });
  await confirmAuthorizedUploadBatch(db, rows, async row => {
    if (isPersonalStickerFileKey(row.fileKey) && row.uploadedBy !== actorId) {
      throw new TRPCError({ code: "FORBIDDEN", message: "Figurinha pessoal fora do escopo do agendamento" });
    }
    if (row.tenantId !== tenantId || (!isOwner && row.uploadedBy !== actorId)) {
      throw new TRPCError({ code: "FORBIDDEN", message: "Imagem fora do escopo do agendamento" });
    }
  });
}

/**
 * Deletes file metadata rows and best-effort removes backing storage objects
 * linked to purged notifications, skipping any file still referenced by
 * personal stickers, active/inactive schedules, or tenant branding logos.
 */
export async function deleteUnreferencedNotificationFiles(db: any, notificationIds: number[]): Promise<number> {
  const ids = Array.from(new Set(notificationIds.map(Number).filter((id) => Number.isSafeInteger(id) && id > 0)));
  if (!ids.length) return 0;

  const candidateFiles = await db
    .select({ id: files.id, fileKey: files.fileKey })
    .from(files)
    .where(inArray(files.relatedNotificationId, ids));
  if (!candidateFiles.length) return 0;

  const candidateIds = candidateFiles.map((f: { id: number }) => Number(f.id));
  const candidateKeys = candidateFiles.map((f: { fileKey: string }) => String(f.fileKey)).filter(Boolean);

  const [stickerRefs, scheduleRefs, logoRefs] = await Promise.all([
    db
      .select({ fileId: personalStickers.fileId, fileKey: personalStickers.fileKey })
      .from(personalStickers)
      .where(sql`(${inArray(personalStickers.fileId, candidateIds)} OR ${inArray(personalStickers.fileKey, candidateKeys)})`),
    db
      .select({ imageUrl: schedules.imageUrl })
      .from(schedules)
      .where(inArray(schedules.imageUrl, candidateKeys)),
    db
      .select({ brandLogoFileKey: tenants.brandLogoFileKey })
      .from(tenants)
      .where(inArray(tenants.brandLogoFileKey, candidateKeys)),
  ]);

  const protectedIds = new Set(stickerRefs.map((r: { fileId: number }) => Number(r.fileId)));
  const protectedKeys = new Set<string>([
    ...stickerRefs.map((r: { fileKey: string }) => String(r.fileKey)),
    ...scheduleRefs.map((r: { imageUrl: string | null }) => String(r.imageUrl || "")),
    ...logoRefs.map((r: { brandLogoFileKey: string | null }) => String(r.brandLogoFileKey || "")),
  ]);

  const deletable = candidateFiles.filter(
    (f: { id: number; fileKey: string }) =>
      !protectedIds.has(Number(f.id)) && !protectedKeys.has(String(f.fileKey)),
  );
  if (!deletable.length) return 0;

  await db.delete(files).where(inArray(files.id, deletable.map((f: { id: number }) => f.id)));
  for (const file of deletable) {
    if (typeof file.fileKey === "string" && file.fileKey.startsWith("uploads/")) {
      await storageDelete(file.fileKey).catch(() => undefined);
    }
  }
  return deletable.length;
}
