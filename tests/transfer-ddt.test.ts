import { inflateRawSync } from "node:zlib";
import { describe, expect, it } from "vitest";
import { DDT_HEAD, ddtRows, mergeDdtRows, withMainEans } from "@/lib/store/transfers";
import { xlsx } from "@/lib/xlsx";

/** The files of a stored (not compressed) ZIP, by name. */
function unzip(buf: Buffer): Record<string, string> {
  const out: Record<string, string> = {};
  let p = 0;
  while (buf.readUInt32LE(p) === 0x04034b50) {
    const method = buf.readUInt16LE(p + 8);
    const size = buf.readUInt32LE(p + 18);
    const n = buf.readUInt16LE(p + 26);
    const x = buf.readUInt16LE(p + 28);
    const name = buf.subarray(p + 30, p + 30 + n).toString("utf8");
    const data = buf.subarray(p + 30 + n + x, p + 30 + n + x + size);
    out[name] = (method === 8 ? inflateRawSync(data) : data).toString("utf8");
    p += 30 + n + x + size;
  }
  return out;
}

const lines = [
  { ean: "8057018594245", code: "184722", name: "BARAT. VETRO", dept: "CASA", qty: 12, sup: "301", supCode: "A-12", stock: 40 },
  { ean: "0800494400520", code: "173783", name: "TELO TNT", dept: "GIARDINO", qty: 12 },
  { ean: "8004360074208", code: "59047", name: "DOTS C/6", dept: "CASA", qty: 6 },
];

describe("DDT list of a transfer", () => {
  it("takes what was picked (not picked yet: what was asked) and leaves out lines with 0 pieces", () => {
    expect(ddtRows({ lines, picked: null }).map((r) => r[5])).toEqual([12, 12, 6]);
    const rows = ddtRows({ lines, picked: [{ i: 0, qty: 5, reason: "not_found" }, { i: 1, qty: 0, reason: "not_found" }, { i: 2, qty: 6, reason: null }] });
    expect(rows).toEqual([
      ["184722", "8057018594245", " BARAT. VETRO", 301, "A-12", 5, 40],
      ["59047", "8004360074208", " DOTS C/6", "", "", 6, ""],
    ]);
  });

  it("writes an .xlsx with the ERP columns, codes and barcodes as text", () => {
    const f = unzip(xlsx("TR-S.FILIPPO-S.CONCORDIO", [DDT_HEAD, ...ddtRows({ lines, picked: null })], { textCols: [0, 1, 4] }));
    expect(Object.keys(f)).toEqual(
      expect.arrayContaining(["[Content_Types].xml", "xl/workbook.xml", "xl/worksheets/sheet1.xml", "xl/styles.xml", "_rels/.rels"]),
    );
    expect(f["xl/workbook.xml"]).toContain('name="TR-S.FILIPPO-S.CONCORDIO"');
    const sheet = f["xl/worksheets/sheet1.xml"];
    expect(sheet).toContain("<t xml:space=\"preserve\">商品编号</t>");
    // leading zero kept: the barcode is a text cell
    expect(sheet).toContain('<c r="B3" t="inlineStr" s="1"><is><t xml:space="preserve">0800494400520</t></is></c>');
    expect(sheet).toContain('<c r="F2"><v>12</v></c>');
  });

  it("merges several lists into one: the same product once with the pieces added up, first-seen order (2026-12-17)", () => {
    const a = ddtRows({ lines, picked: null });
    const b = ddtRows({
      lines: [
        { ean: "8004360074208", code: "59047", name: "DOTS C/6", dept: "CASA", qty: 4, sup: "77", supCode: "D-6", stock: 9 },
        { ean: "8000000000001", code: "", name: "SENZA CODICE", dept: "CASA", qty: 2 },
        { ean: "08000000000001", code: "", name: "SENZA CODICE", dept: "CASA", qty: 1 },
      ],
      picked: null,
    });
    expect(mergeDdtRows([a, b])).toEqual([
      ["184722", "8057018594245", " BARAT. VETRO", 301, "A-12", 12, 40],
      ["173783", "0800494400520", " TELO TNT", "", "", 12, ""],
      ["59047", "8004360074208", " DOTS C/6", 77, "D-6", 10, 9], // 6 + 4; supplier filled in from the second list
      ["", "8000000000001", " SENZA CODICE", "", "", 3, ""], // no code: by barcode (leading zeros ignored)
    ]);
    expect(mergeDdtRows([a])).toEqual(a);
    expect(a[2][5]).toBe(6); // the lists themselves are not changed
  });

  it("writes the product's main barcode, not the one scanned: ITO imports only the main one (2026-12-18)", () => {
    const t = withMainEans({ lines }, new Map([["184722", ["8000000000999"]], ["173783", ["800494400520"]]]));
    expect(ddtRows({ ...t, picked: null }).map((r) => [r[0], r[1]])).toEqual([
      ["184722", "8000000000999"], // another barcode of the product → the main one
      ["173783", "0800494400520"], // same barcode (leading zero only): kept as it is
      ["59047", "8004360074208"], // not in the product table: kept
    ]);
    expect(lines[0].ean).toBe("8057018594245"); // the stored lines are not changed
  });
});
