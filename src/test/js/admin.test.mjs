import { test } from "node:test";
import assert from "node:assert/strict";
import { channelRanks } from "../../main/resources/static/admin/admin.js";

test("the first enabled channel is in use and later enabled channels are numbered fallbacks", () => {
    assert.deepEqual(channelRanks([false, true, false, true, true]).map((rank) => rank.label),
        ["未启用", "当前使用", "未启用", "备用 1", "备用 2"]);
    assert.deepEqual(channelRanks([false, false]).map((rank) => rank.kind), ["off", "off"]);
    assert.deepEqual(channelRanks([]), []);
});
