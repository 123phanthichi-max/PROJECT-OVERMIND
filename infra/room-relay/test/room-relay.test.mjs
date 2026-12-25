import test from "node:test";
import assert from "node:assert/strict";
import { isValidRoomId, isValidPairingCode, validateMessage, validateMachineCommand } from "../src/index.mjs";

test("validates safe 12-character room and pairing codes",()=>{assert.equal(isValidRoomId("ABCDEFGHJKLM"),true);assert.equal(isValidRoomId("ABCD1234EFGH"),false);assert.equal(isValidPairingCode("ABCDEFGHJKLM"),true);assert.equal(isValidPairingCode("short"),false);});
test("validates bounded room messages",()=>{const m=validateMessage({sender:"Builder",recipient:"All",content:"Build report",clientMessageId:"msg_123"});assert.equal(m.sender,"Builder");assert.throws(()=>validateMessage({sender:"User",recipient:"All",content:"",clientMessageId:"x"}));assert.throws(()=>validateMessage({sender:"User",recipient:"All",content:"x".repeat(4001),clientMessageId:"x"}));});
test("accepts bounded argv commands inside project workspace",()=>{const c=validateMachineCommand({argv:["git","status","--short"],cwd:"/data/home/project",timeout:30});assert.deepEqual(c.argv,["git","status","--short"]);assert.equal(c.timeout,30);});
test("rejects shell, arbitrary executables, path traversal, timeout and oversized stdin",()=>{assert.throws(()=>validateMachineCommand({argv:["sh","-c","rm -rf /"]}));assert.throws(()=>validateMachineCommand({argv:["/usr/bin/ls"]}));assert.throws(()=>validateMachineCommand({argv:["ls"],cwd:"/data/home/project/../../etc"}));assert.throws(()=>validateMachineCommand({argv:["ls"],timeout:9999}));assert.throws(()=>validateMachineCommand({argv:["cat"],stdin:"x".repeat(65537)}));});
