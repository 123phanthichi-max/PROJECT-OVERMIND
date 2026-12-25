const ROOM_TTL_MS = 24 * 60 * 60 * 1000;
const MAX_MESSAGES = 300, MAX_BODY_BYTES = 8192;
const ROOM_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
const PAIRING_TTL_MS = 5 * 60 * 1000, SESSION_TTL_MS = 7 * 24 * 60 * 60 * 1000;
const MAX_PENDING_COMMANDS = 8, MAX_COMMAND_BYTES = 64 * 1024, MAX_RESULT_BYTES = 256 * 1024, COMMAND_QUEUE_TTL_MS = 15 * 60 * 1000;
const WORKSPACE_ROOT = "/data/home/project";
const ALLOWED_EXECUTABLES = new Set(["pwd","ls","find","cat","head","tail","grep","git","python3","python","node","npm","gradle","java","cmake","ninja","make","pytest","pip","pip3","uname","df","free","du","mkdir","cp","mv","touch","sed","awk","tar"]);

export function isValidRoomId(value) { return typeof value === "string" && /^[A-HJ-NP-Z2-9]{12}$/.test(value); }
export function isValidPairingCode(value) { return isValidRoomId(value); }

export function validateMessage(value) {
  if (!value || typeof value !== "object" || Array.isArray(value)) throw new Error("invalid_message");
  const sender = typeof value.sender === "string" ? value.sender.trim() : "";
  const recipient = typeof value.recipient === "string" ? value.recipient.trim() : "";
  const content = typeof value.content === "string" ? value.content.trim() : "";
  const clientMessageId = typeof value.clientMessageId === "string" ? value.clientMessageId.trim() : "";
  if (!sender || sender.length > 40 || !/^[\p{L}\p{N} _.-]+$/u.test(sender)) throw new Error("invalid_sender");
  if (!recipient || recipient.length > 40 || !/^[\p{L}\p{N} _.-]+$/u.test(recipient)) throw new Error("invalid_recipient");
  if (!content || content.length > 4000) throw new Error("invalid_content");
  if (!clientMessageId || clientMessageId.length > 80 || !/^[A-Za-z0-9_-]+$/.test(clientMessageId)) throw new Error("invalid_client_message_id");
  return { sender, recipient, content, clientMessageId };
}

export function validateMachineCommand(value) {
  if (!value || typeof value !== "object" || Array.isArray(value)) throw new Error("invalid_command");
  const argv = value.argv;
  if (!Array.isArray(argv) || argv.length < 1 || argv.length > 32 || argv.some(arg => typeof arg !== "string" || arg.length > 8192 || arg.includes("\u0000"))) throw new Error("invalid_argv");
  if (!ALLOWED_EXECUTABLES.has(argv[0]) || argv[0].includes("/")) throw new Error("executable_not_allowed");
  const cwd = typeof value.cwd === "string" ? value.cwd : WORKSPACE_ROOT;
  if (!cwd.startsWith(WORKSPACE_ROOT) || (cwd !== WORKSPACE_ROOT && !cwd.startsWith(WORKSPACE_ROOT + "/")) || cwd.split("/").some(part => part === ".." || part === ".")) throw new Error("cwd_outside_workspace");
  const timeout = Number(value.timeout ?? 60);
  if (!Number.isInteger(timeout) || timeout < 1 || timeout > 600) throw new Error("invalid_timeout");
  const stdin = value.stdin == null ? null : value.stdin;
  if (stdin !== null && (typeof stdin !== "string" || stdin.length > 65536 || stdin.includes("\u0000"))) throw new Error("invalid_stdin");
  return { argv, cwd, timeout, stdin };
}

function json(data, status = 200) {
  return new Response(JSON.stringify(data), { status, headers: {
    "content-type":"application/json; charset=utf-8","cache-control":"no-store",
    "access-control-allow-origin":"*","access-control-allow-methods":"GET,POST,OPTIONS",
    "access-control-allow-headers":"authorization,content-type"
  }});
}
function randomBytes(length) { return crypto.getRandomValues(new Uint8Array(length)); }
function randomToken() { return Array.from(randomBytes(32), b => b.toString(16).padStart(2,"0")).join(""); }
function randomRoomId() { return Array.from(randomBytes(12), b => ROOM_ALPHABET[b & 31]).join(""); }
async function sha256(value) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(value));
  return Array.from(new Uint8Array(digest), b => b.toString(16).padStart(2,"0")).join("");
}
function bearer(request) { const h=request.headers.get("authorization")||""; return h.startsWith("Bearer ")?h.slice(7):""; }
async function readJson(request, maxBytes) {
  const raw=await request.text();
  if(new TextEncoder().encode(raw).byteLength>maxBytes) throw new Error("body_too_large");
  try{return JSON.parse(raw);}catch{throw new Error("invalid_json");}
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "OPTIONS") return json({ok:true});
    if (url.pathname === "/health" && request.method === "GET") return json({service:"overmind-room-relay",version:2,status:"ok",machinePairing:true});

    if (url.pathname === "/rooms" && request.method === "POST") {
      const roomId = randomRoomId();
      const stub = env.ROOMS.get(env.ROOMS.idFromName(roomId));
      const initialized = await stub.fetch("https://room.internal/init", { method: "POST" });
      if (!initialized.ok) return json({ error: "room_initialization_failed" }, 503);
      const room = await initialized.json();
      return json({ roomId, expiresAt: room.expiresAt }, 201);
    }

    if (url.pathname === "/pairings" && request.method === "POST") {
      const code=randomRoomId(), appToken=randomToken();
      const stub=env.MACHINES.get(env.MACHINES.idFromName("pair:"+code));
      const response=await stub.fetch("https://machine.internal/create",{method:"POST",headers:{"content-type":"application/json"},body:JSON.stringify({appTokenHash:await sha256(appToken),expiresAt:Date.now()+PAIRING_TTL_MS})});
      if(!response.ok)return json({error:"pairing_create_failed"},503);
      const data=await response.json();
      return json({pairingCode:code,appToken,expiresAt:data.expiresAt},201);
    }

    const claim=url.pathname.match(/^\/pairings\/([A-HJ-NP-Z2-9]{12})\/claim$/);
    if(claim && request.method==="POST"){
      const stub=env.MACHINES.get(env.MACHINES.idFromName("pair:"+claim[1]));
      const response=await stub.fetch("https://machine.internal/claim",{method:"POST"});
      return new Response(response.body,{status:response.status,headers:{"content-type":"application/json","cache-control":"no-store"}});
    }

    const machine=url.pathname.match(/^\/machines\/([A-HJ-NP-Z2-9]{12})(?:\/(.*))?$/);
    if(machine){
      const stub=env.MACHINES.get(env.MACHINES.idFromName("pair:"+machine[1]));
      const path=machine[2]||"status";
      const internalUrl="https://machine.internal/"+path+url.search;
      const init={method:request.method,headers:request.headers};
      if(request.method!=="GET"&&request.method!=="HEAD") init.body=await request.arrayBuffer();
      return stub.fetch(new Request(internalUrl,init));
    }

    const match=url.pathname.match(/^\/rooms\/([A-HJ-NP-Z2-9]{12})\/messages$/);
    if(!match)return json({error:"not_found"},404);
    const roomId=match[1], stub=env.ROOMS.get(env.ROOMS.idFromName(roomId));
    if(request.method==="GET"){
      const after=Number(url.searchParams.get("after")||"0");
      if(!Number.isSafeInteger(after)||after<0)return json({error:"invalid_cursor"},400);
      return stub.fetch("https://room.internal/messages?after="+after,{method:"GET"});
    }
    if(request.method==="POST"){
      const raw=await request.text();
      if(new TextEncoder().encode(raw).byteLength>MAX_BODY_BYTES)return json({error:"body_too_large"},413);
      let body;try{body=JSON.parse(raw);}catch{return json({error:"invalid_json"},400);}
      let message;try{message=validateMessage(body);}catch(error){return json({error:String(error.message||"invalid_message")},400);}
      return stub.fetch("https://room.internal/messages",{method:"POST",headers:{"content-type":"application/json"},body:JSON.stringify(message)});
    }
    return json({error:"method_not_allowed"},405);
  }
};

export class RoomHub {
  constructor(state){this.state=state;}
  async fetch(request){
    const url=new URL(request.url);
    return this.state.blockConcurrencyWhile(async()=>{
      const now=Date.now();let meta=await this.state.storage.get("meta");
      if(url.pathname==="/init"&&request.method==="POST"){
        if(!meta||meta.expiresAt<=now){await this.state.storage.deleteAll();meta={createdAt:now,expiresAt:now+ROOM_TTL_MS,nextSequence:1};await this.state.storage.put("meta",meta);await this.state.storage.put("messages",[]);}
        return json({expiresAt:meta.expiresAt});
      }
      if(!meta||meta.expiresAt<=now){await this.state.storage.deleteAll();return json({error:"room_expired"},410);}
      if(url.pathname==="/messages"&&request.method==="GET"){
        const after=Number(url.searchParams.get("after")||"0"),messages=(await this.state.storage.get("messages"))||[],filtered=messages.filter(x=>x.sequence>after);
        return json({messages:filtered,cursor:messages.length?messages[messages.length-1].sequence:after,expiresAt:meta.expiresAt});
      }
      if(url.pathname==="/messages"&&request.method==="POST"){
        let body;try{body=validateMessage(await request.json());}catch(error){return json({error:String(error.message||"invalid_message")},400);}
        const rateKey="rate:"+body.sender.toLowerCase(),rate=await this.state.storage.get(rateKey)||{startedAt:now,count:0};
        const activeRate=now-rate.startedAt>=60000?{startedAt:now,count:0}:rate;
        if(activeRate.count>=40)return json({error:"rate_limited"},429);
        const messages=(await this.state.storage.get("messages"))||[];
        const duplicate=messages.find(x=>x.clientMessageId===body.clientMessageId&&x.sender===body.sender);
        if(duplicate)return json({message:duplicate,duplicate:true});
        const message={sequence:meta.nextSequence,clientMessageId:body.clientMessageId,sender:body.sender,recipient:body.recipient,content:body.content,createdAt:now};
        messages.push(message);await this.state.storage.put("messages",messages.slice(-MAX_MESSAGES));
        await this.state.storage.put(rateKey,{startedAt:activeRate.startedAt,count:activeRate.count+1});
        meta={...meta,nextSequence:meta.nextSequence+1};await this.state.storage.put("meta",meta);
        return json({message});
      }
      return json({error:"not_found"},404);
    });
  }
}

export class MachineHub {
  constructor(state){this.state=state;}
  async fetch(request){
    const url=new URL(request.url);
    return this.state.blockConcurrencyWhile(async()=>{
      const now=Date.now();
      if(url.pathname==="/create"&&request.method==="POST"){
        const body=await request.json();
        if(typeof body.appTokenHash!=="string"||!/^[a-f0-9]{64}$/.test(body.appTokenHash))return json({error:"invalid_app_token"},400);
        await this.state.storage.deleteAll();await this.state.storage.put("appTokenHash",body.appTokenHash);
        await this.state.storage.put("pairExpiresAt",Number(body.expiresAt));await this.state.storage.put("claimed",false);
        await this.state.storage.put("pending",[]);await this.state.storage.put("active",{});
        return json({expiresAt:Number(body.expiresAt)},201);
      }
      const appHash=await this.state.storage.get("appTokenHash"),pairExpiry=await this.state.storage.get("pairExpiresAt")||0;
      const claimed=await this.state.storage.get("claimed")||false;
      if(!appHash||(!claimed&&pairExpiry<=now)){await this.state.storage.deleteAll();return json({error:"pairing_expired"},410);}
      if(url.pathname==="/claim"&&request.method==="POST"){
        if(claimed)return json({error:"pairing_already_used"},409);
        const deviceToken=randomToken();await this.state.storage.put("deviceTokenHash",await sha256(deviceToken));
        await this.state.storage.put("claimed",true);await this.state.storage.put("claimedAt",now);
        await this.state.storage.put("sessionExpiresAt",now+SESSION_TTL_MS);
        return json({deviceToken,claimedAt:now});
      }
      if(url.pathname==="/status"&&request.method==="GET"){
        if(!await this.authorize(request,"app"))return json({error:"unauthorized"},401);
        const lastSeenAt = await this.state.storage.get("lastSeenAt") || null;
        return json({paired:true,claimed:Boolean(claimed),online:Boolean(claimed && lastSeenAt && now-lastSeenAt<=15000),claimedAt:await this.state.storage.get("claimedAt")||null,lastSeenAt,expiresAt:claimed?await this.state.storage.get("sessionExpiresAt"):pairExpiry});
      }
      if(claimed&&(await this.state.storage.get("sessionExpiresAt")||0)<=now){await this.state.storage.deleteAll();return json({error:"session_expired"},410);}
      if(url.pathname==="/commands"&&request.method==="POST"){
        if(!await this.authorize(request,"app"))return json({error:"unauthorized"},401);
        let body;try{body=validateMachineCommand(await readJson(request,MAX_COMMAND_BYTES));}catch(error){return json({error:String(error.message||"invalid_command")},400);}
        const pending=(await this.state.storage.get("pending")||[]).filter(item=>now-item.createdAt<=COMMAND_QUEUE_TTL_MS);if(pending.length>=MAX_PENDING_COMMANDS)return json({error:"queue_full"},429);
        const id=randomToken().slice(0,24);pending.push({id,...body,createdAt:now});await this.state.storage.put("pending",pending);
        return json({commandId:id,queued:true},202);
      }
      if(url.pathname==="/commands/next"&&request.method==="GET"){
        if(!await this.authorize(request,"device"))return json({error:"unauthorized"},401);
        await this.state.storage.put("lastSeenAt",now);await this.state.storage.put("sessionExpiresAt",now+SESSION_TTL_MS);
        const pending=(await this.state.storage.get("pending")||[]).filter(item=>now-item.createdAt<=COMMAND_QUEUE_TTL_MS);
        const command=pending.shift()||null;
        const active=await this.state.storage.get("active")||{};
        for(const [id,entry] of Object.entries(active)){
          const startedAt=typeof entry==="number"?entry:entry.startedAt;
          const timeout=typeof entry==="number"?600:entry.timeout;
          if(now-startedAt>timeout*1000+30000)delete active[id];
        }
        if(command)active[command.id]={startedAt:now,timeout:command.timeout};
        await this.state.storage.put("pending",pending);
        await this.state.storage.put("active",active);
        return json({command});
      }
      const resultMatch=url.pathname.match(/^\/results\/([a-f0-9]{24})$/);
      if(resultMatch&&request.method==="POST"){
        if(!await this.authorize(request,"device"))return json({error:"unauthorized"},401);
        const id=resultMatch[1],active=await this.state.storage.get("active")||{};if(!(id in active))return json({error:"unknown_command"},404);
        let body;try{body=await readJson(request,MAX_RESULT_BYTES+8192);}catch(error){return json({error:String(error.message||"invalid_result")},400);}
        const result={exitCode:Number.isInteger(body.exitCode)?body.exitCode:-1,timedOut:Boolean(body.timedOut),stdout:typeof body.stdout==="string"?body.stdout.slice(0,MAX_RESULT_BYTES):"",stderr:typeof body.stderr==="string"?body.stderr.slice(0,MAX_RESULT_BYTES):"",completedAt:now};
        await this.state.storage.put("result:"+id,result);delete active[id];await this.state.storage.put("active",active);return json({accepted:true});
      }
      const commandMatch=url.pathname.match(/^\/commands\/([a-f0-9]{24})$/);
      if(commandMatch&&request.method==="GET"){
        if(!await this.authorize(request,"app"))return json({error:"unauthorized"},401);
        const id=commandMatch[1],result=await this.state.storage.get("result:"+id);
        if(result)return json({pending:false,result});
        const pending=(await this.state.storage.get("pending")||[]).filter(item=>now-item.createdAt<=COMMAND_QUEUE_TTL_MS);
        const active=await this.state.storage.get("active")||{};
        for(const [activeId,entry] of Object.entries(active)){
          const startedAt=typeof entry==="number"?entry:entry.startedAt;
          const timeout=typeof entry==="number"?600:entry.timeout;
          if(now-startedAt>timeout*1000+30000)delete active[activeId];
        }
        await this.state.storage.put("pending",pending);
        await this.state.storage.put("active",active);
        return json(pending.some(x=>x.id===id)||id in active?{pending:true}:{pending:false,error:"result_expired_or_unknown"});
      }
      if(url.pathname==="/disconnect"&&request.method==="POST"){
        if(!await this.authorize(request,"app"))return json({error:"unauthorized"},401);
        await this.state.storage.deleteAll();return json({disconnected:true});
      }
      return json({error:"not_found"},404);
    });
  }
  async authorize(request,role){
    const token=bearer(request);if(!token||token.length!==64)return false;
    const expected=await this.state.storage.get(role==="app"?"appTokenHash":"deviceTokenHash");
    return Boolean(expected)&&(await sha256(token))===expected;
  }
}
