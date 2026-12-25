import test from "node:test";
import assert from "node:assert/strict";
import { isValidRoomId, validateMessage } from "../src/index.mjs";

test("accepts only 12-character room codes from the safe alphabet", () => {
  assert.equal(isValidRoomId("ABCDEFGHJKLM"), true);
  assert.equal(isValidRoomId("ABCD1234EFGH"), false);
  assert.equal(isValidRoomId("short"), false);
});

test("validates bounded messages", () => {
  const result = validateMessage({ sender: "Builder", recipient: "All", content: "Build report", clientMessageId: "msg_123" });
  assert.equal(result.sender, "Builder");
  assert.throws(() => validateMessage({ sender: "User", recipient: "All", content: "", clientMessageId: "x" }));
  assert.throws(() => validateMessage({ sender: "User", recipient: "All", content: "x".repeat(4001), clientMessageId: "x" }));
  assert.throws(() => validateMessage({ sender: "User;drop", recipient: "All", content: "x", clientMessageId: "x" }));
});
