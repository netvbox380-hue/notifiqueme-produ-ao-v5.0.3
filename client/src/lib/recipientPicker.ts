/**
 * Pure, deduplicated state helpers for the collapsible multi-select recipient picker
 * shared across the PWA Message Composer and Schedule Editor (mirrors Android NativeRecipientPicker).
 */
export function dedupeRecipientIds(ids: readonly number[]): number[] {
  const seen = new Set<number>();
  const out: number[] = [];
  for (const raw of ids) {
    const id = Number(raw);
    if (Number.isInteger(id) && id > 0 && !seen.has(id)) {
      seen.add(id);
      out.push(id);
    }
  }
  return out;
}

export function toggleRecipientSelection(
  currentIds: readonly number[],
  targetId: number,
  multiSelectMode: boolean,
): { nextIds: number[]; shouldCollapse: boolean } {
  const id = Number(targetId);
  const clean = dedupeRecipientIds(currentIds);
  if (!Number.isInteger(id) || id <= 0) {
    return { nextIds: clean, shouldCollapse: false };
  }
  const exists = clean.includes(id);
  const nextIds = exists ? clean.filter((item) => item !== id) : [...clean, id];
  // Auto-collapse when adding a recipient in normal mode; keep open during explicit multi-select
  // or when unchecking an item so the user can pick a replacement without reopening.
  const shouldCollapse = !multiSelectMode && !exists;
  return { nextIds, shouldCollapse };
}

export function addAllRecipientIds(
  currentIds: readonly number[],
  visibleIds: readonly number[],
): number[] {
  return dedupeRecipientIds([...currentIds, ...visibleIds]);
}

export function removeRecipientId(
  currentIds: readonly number[],
  targetId: number,
): number[] {
  const id = Number(targetId);
  return dedupeRecipientIds(currentIds).filter((item) => item !== id);
}
