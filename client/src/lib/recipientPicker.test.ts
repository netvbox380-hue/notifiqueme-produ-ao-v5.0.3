import { describe, expect, it } from "vitest";
import {
  addAllRecipientIds,
  dedupeRecipientIds,
  removeRecipientId,
  toggleRecipientSelection,
} from "./recipientPicker";

describe("recipientPicker state helpers", () => {
  it("deduplicates and preserves insertion order", () => {
    expect(dedupeRecipientIds([3, 1, 3, 2, -1, 0, 2])).toEqual([3, 1, 2]);
  });

  it("auto-collapses on single-tap add while preserving prior selections when reopened", () => {
    const first = toggleRecipientSelection([], 10, false);
    expect(first).toEqual({ nextIds: [10], shouldCollapse: true });

    // Reopen list and add second recipient without losing first selection
    const second = toggleRecipientSelection(first.nextIds, 20, false);
    expect(second).toEqual({ nextIds: [10, 20], shouldCollapse: true });

    // Unchecking does not unexpectedly collapse so user can immediately pick another
    const unchecked = toggleRecipientSelection(second.nextIds, 10, false);
    expect(unchecked).toEqual({ nextIds: [20], shouldCollapse: false });
  });

  it("keeps picker open during explicit multi-select mode and never duplicates", () => {
    const step1 = toggleRecipientSelection([], 5, true);
    expect(step1).toEqual({ nextIds: [5], shouldCollapse: false });
    const step2 = toggleRecipientSelection(step1.nextIds, 6, true);
    expect(step2).toEqual({ nextIds: [5, 6], shouldCollapse: false });

    expect(addAllRecipientIds(step2.nextIds, [6, 7, 8])).toEqual([5, 6, 7, 8]);
    expect(removeRecipientId([5, 6, 7], 6)).toEqual([5, 7]);
  });
});
