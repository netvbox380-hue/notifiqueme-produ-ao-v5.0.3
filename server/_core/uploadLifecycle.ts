import { and, eq, inArray } from "drizzle-orm";
import { TRPCError } from "@trpc/server";
import { files, fileUploadLifecycle } from "../../drizzle/schema";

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
