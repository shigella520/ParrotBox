import { test } from "node:test";
import assert from "node:assert/strict";
import { formatTime, splitText } from "../../main/resources/static/share/page.js";

test("formatTime renders minutes and zero-padded seconds", () => {
    assert.equal(formatTime(0), "0:00");
    assert.equal(formatTime(65.9), "1:05");
    assert.equal(formatTime(Number.NaN), "0:00");
});

test("splitText keeps sentences together and caps chunk length for speech synthesis", () => {
    const chunks = splitText("第一句。第二句！" + "很长".repeat(100) + "。");
    assert.equal(chunks[0], "第一句。 第二句！");
    assert.ok(chunks.every((chunk) => chunk.length <= 160));
    assert.equal(chunks.join("").replace(/ /g, ""), ("第一句。第二句！" + "很长".repeat(100) + "。"));
    assert.deepEqual(splitText("   "), []);
});
