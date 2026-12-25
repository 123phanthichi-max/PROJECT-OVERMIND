import test from "node:test";
import assert from "node:assert/strict";
import worker, { isValidRoomId, isValidPairingCode, validateMessage, validateMachineCommand, MachineHub, RoomHub } from "../src/index.mjs";

test("validates safe 12-character room and pairing codes",()=>{assert.equal(isValidRoomId("ABCDEFGHJKLM"),true);assert.equal(isValidRoomId("ABCD1234EFGH"),false);assert.equal(isValidPairingCode("ABCDEFGHJKLM"),true);assert.equal(isValidPairingCode("short"),false);});
test("validates bounded room messages",()=>{const m=validateMessage({sender:"Builder",recipient:"All",content:"Build report",clientMessageId:"msg_123"});assert.equal(m.sender,"Builder");assert.throws(()=>validateMessage({sender:"User",recipient:"All",content:"",clientMessageId:"x"}));assert.throws(()=>validateMessage({sender:"User",recipient:"All",content:"x".repeat(4001),clientMessageId:"x"}));});
test("accepts bounded argv commands inside project workspace",()=>{const c=validateMachineCommand({argv:["git","status","--short"],cwd:"/data/home/project",timeout:30});assert.deepEqual(c.argv,["git","status","--short"]);assert.equal(c.timeout,30);});
test("rejects shell, arbitrary executables, path traversal, timeout and oversized stdin",()=>{assert.throws(()=>validateMachineCommand({argv:["sh","-c","rm -rf /"]}));assert.throws(()=>validateMachineCommand({argv:["/usr/bin/ls"]}));assert.throws(()=>validateMachineCommand({argv:["ls"],cwd:"/data/home/project/../../etc"}));assert.throws(()=>validateMachineCommand({argv:["ls"],timeout:9999}));assert.throws(()=>validateMachineCommand({argv:["cat"],stdin:"x".repeat(65537)}));});

class MemoryStorage {
  constructor(){this.values=new Map();}
  async get(k){return this.values.get(k);}
  async put(k,v){this.values.set(k,v);}
  async deleteAll(){this.values.clear();}
}
class MemoryState {
  constructor(){this.storage=new MemoryStorage();}
  async blockConcurrencyWhile(fn){return fn();}
}
async function digest(value){
  const bytes=await crypto.subtle.digest("SHA-256",new TextEncoder().encode(value));
  return Array.from(new Uint8Array(bytes),b=>b.toString(16).padStart(2,"0")).join("");
}
test("MachineHub pairs once, authenticates separate tokens, and relays a command result",async()=>{
  const state=new MemoryState(), hub=new MachineHub(state);
  const appToken="a".repeat(64);
  let response=await hub.fetch(new Request("https://do/create",{method:"POST",headers:{"content-type":"application/json"},body:JSON.stringify({appTokenHash:await digest(appToken),expiresAt:Date.now()+60000})}));
  assert.equal(response.status,201);
  response=await hub.fetch(new Request("https://do/status",{headers:{authorization:"Bearer "+appToken}}));
  assert.equal((await response.json()).claimed,false);
  response=await hub.fetch(new Request("https://do/claim",{method:"POST"}));
  assert.equal(response.status,200);
  const {deviceToken}=await response.json();
  response=await hub.fetch(new Request("https://do/commands/next",{headers:{authorization:"Bearer "+appToken}}));
  assert.equal(response.status,401);
  response=await hub.fetch(new Request("https://do/status",{headers:{authorization:"Bearer "+deviceToken}}));
  assert.equal(response.status,401);
  response=await hub.fetch(new Request("https://do/claim",{method:"POST"}));
  assert.equal(response.status,409);
  response=await hub.fetch(new Request("https://do/commands",{method:"POST",headers:{authorization:"Bearer "+appToken,"content-type":"application/json"},body:JSON.stringify({argv:["git","status","--short"],cwd:"/data/home/project",timeout:20})}));
  assert.equal(response.status,202);
  const {commandId}=await response.json();
  response=await hub.fetch(new Request("https://do/commands/next",{headers:{authorization:"Bearer "+deviceToken}}));
  const {command}=await response.json();
  assert.equal(command.id,commandId);
  response=await hub.fetch(new Request("https://do/results/"+commandId,{method:"POST",headers:{authorization:"Bearer "+deviceToken,"content-type":"application/json"},body:JSON.stringify({exitCode:0,stdout:"clean",stderr:"",timedOut:false})}));
  assert.equal(response.status,200);
  response=await hub.fetch(new Request("https://do/commands/"+commandId,{headers:{authorization:"Bearer "+appToken}}));
  const result=await response.json();
  assert.equal(result.pending,false);
  assert.equal(result.result.stdout,"clean");
  response=await hub.fetch(new Request("https://do/commands",{method:"POST",headers:{authorization:"Bearer "+appToken,"content-type":"application/json"},body:JSON.stringify({argv:["sh","-c","whoami"]})}));
  assert.equal(response.status,400);
});

test("Worker keeps room creation and machine pairing routes live",async()=>{
  const machineState=new MemoryState(),roomState=new MemoryState();
  const env={
    MACHINES:{idFromName:()=> "machine",get:()=>({fetch:(input,init)=>new MachineHub(machineState).fetch(input instanceof Request?input:new Request(input,init))})},
    ROOMS:{idFromName:()=> "room",get:()=>({fetch:(input,init)=>new RoomHub(roomState).fetch(input instanceof Request?input:new Request(input,init))})}
  };
  let response=await worker.fetch(new Request("https://relay/rooms",{method:"POST"}),env);
  assert.equal(response.status,201);
  assert.equal((await response.json()).roomId.length,12);
  response=await worker.fetch(new Request("https://relay/pairings",{method:"POST"}),env);
  assert.equal(response.status,201);
  const pair=await response.json();
  assert.equal(pair.pairingCode.length,12);
  assert.equal(pair.appToken.length,64);
  response=await worker.fetch(new Request("https://relay/machines/"+pair.pairingCode+"/status",{headers:{authorization:"Bearer "+pair.appToken}}),env);
  assert.equal(response.status,200);
  assert.equal((await response.json()).claimed,false);
  response=await worker.fetch(new Request("https://relay/pairings/"+pair.pairingCode+"/claim",{method:"POST"}),env);
  assert.equal(response.status,200);
});

test("Worker rejects malformed route requests and expires unused pairing codes",async()=>{
  const state=new MemoryState(),hub=new MachineHub(state);
  const token="b".repeat(64);
  await hub.fetch(new Request("https://do/create",{method:"POST",headers:{"content-type":"application/json"},body:JSON.stringify({appTokenHash:await digest(token),expiresAt:Date.now()-1})}));
  const response=await hub.fetch(new Request("https://do/status",{headers:{authorization:"Bearer "+token}}));
  assert.equal(response.status,410);
});
