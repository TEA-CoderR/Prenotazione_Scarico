import { describe, expect, it } from "vitest";
import { partSchema } from "@/lib/scanner";

describe("catalog part schema", () => {
  const part = (row: unknown[]) => ({ upload: "abcdefgh12", part: 1, parts: 1, store: 3, items: [row] });

  it("takes the store rows of the new app (18 items: sold 60/90 days, same months last year)", () => {
    const row = ["8001", ...Array(15).fill(null), [5, 7], Array(12).fill(1)];
    expect(row).toHaveLength(18);
    expect(partSchema.safeParse(part(row)).success).toBe(true);
  });

  it("still refuses rows that are far too long", () => {
    expect(partSchema.safeParse(part(Array(25).fill(1))).success).toBe(false);
  });
});
