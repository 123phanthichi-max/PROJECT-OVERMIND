#!/usr/bin/env python3
"""Foreground outbound-only terminal bridge for PROJECT-OVERMIND. No third-party dependencies."""
from __future__ import annotations
import argparse, json, os, signal, subprocess, sys, time, urllib.error, urllib.request
from pathlib import Path

ALLOWED={"pwd","ls","find","cat","head","tail","grep","git","python3","python","node","npm","gradle","java","cmake","ninja","make","pytest","pip","pip3","uname","df","free","du","mkdir","cp","mv","touch","sed","awk","tar"}
ROOT=Path("/data/home/project")
MAX_OUTPUT=512*1024
RUNNING=True

def stop(_sig,_frame):
    global RUNNING
    RUNNING=False

def api(relay,path,method="GET",token=None,payload=None,timeout=25):
    data=json.dumps(payload).encode() if payload is not None else None
    headers={"Accept":"application/json","User-Agent":"PROJECT-OVERMIND-Bridge/1"}
    if data is not None: headers["Content-Type"]="application/json"
    if token: headers["Authorization"]="Bearer "+token
    req=urllib.request.Request(relay.rstrip("/")+path,data=data,headers=headers,method=method)
    try:
        with urllib.request.urlopen(req,timeout=timeout) as response:
            raw=response.read(2*1024*1024+1)
            if len(raw)>2*1024*1024: raise RuntimeError("Relay response exceeded limit")
            return json.loads(raw.decode("utf-8"))
    except urllib.error.HTTPError as exc:
        detail=exc.read(1024).decode("utf-8","replace")
        raise RuntimeError(f"Relay HTTP {exc.code}: {detail}") from exc

def token_file(code):
    folder=Path.home()/".config"/"project-overmind"
    folder.mkdir(mode=0o700,parents=True,exist_ok=True)
    return folder/(code+".json")

def claim_or_resume(relay,code):
    path=token_file(code)
    if path.is_file():
        try:
            token=json.loads(path.read_text(encoding="utf-8")).get("deviceToken","")
            if isinstance(token,str) and len(token)==64: return token
        except Exception: pass
    result=api(relay,f"/pairings/{code}/claim",method="POST",payload={"bridgeVersion":1})
    token=result.get("deviceToken","")
    if not isinstance(token,str) or len(token)!=64: raise RuntimeError("Invalid device token in pairing response")
    tmp=path.with_suffix(".tmp")
    tmp.write_text(json.dumps({"deviceToken":token}),encoding="utf-8")
    os.chmod(tmp,0o600);tmp.replace(path)
    return token

def execute(command,workspace):
    argv=command.get("argv")
    if not isinstance(argv,list) or not 1<=len(argv)<=32: raise ValueError("Invalid argv")
    if any(not isinstance(x,str) or len(x)>8192 or "\x00" in x for x in argv): raise ValueError("Invalid argument")
    if argv[0] not in ALLOWED: raise ValueError("Executable not allowed")
    cwd=Path(command.get("cwd",str(workspace))).resolve(strict=True)
    if not cwd.is_dir() or (cwd!=workspace and workspace not in cwd.parents): raise ValueError("cwd outside workspace")
    timeout=command.get("timeout",60)
    if not isinstance(timeout,int) or not 1<=timeout<=600: raise ValueError("Invalid timeout")
    stdin=command.get("stdin")
    if stdin is not None and (not isinstance(stdin,str) or len(stdin)>65536 or "\x00" in stdin): raise ValueError("Invalid stdin")
    try:
        result=subprocess.run(argv,cwd=str(cwd),input=stdin,text=True,encoding="utf-8",errors="replace",capture_output=True,timeout=timeout,shell=False,env={**os.environ,"PWD":str(cwd),"OVERMIND_WORKSPACE":str(workspace)})
        return {"exitCode":result.returncode,"timedOut":False,"stdout":result.stdout[:MAX_OUTPUT],"stderr":result.stderr[:MAX_OUTPUT]}
    except subprocess.TimeoutExpired as exc:
        out=exc.stdout.decode("utf-8","replace") if isinstance(exc.stdout,bytes) else (exc.stdout or "")
        err=exc.stderr.decode("utf-8","replace") if isinstance(exc.stderr,bytes) else (exc.stderr or "")
        return {"exitCode":-1,"timedOut":True,"stdout":out[:MAX_OUTPUT],"stderr":err[:MAX_OUTPUT]}

def main():
    parser=argparse.ArgumentParser(description="Connect InstaBox terminal to PROJECT-OVERMIND")
    parser.add_argument("--relay",required=True)
    parser.add_argument("--pair",required=True)
    parser.add_argument("--workspace",default=str(ROOT))
    parser.add_argument("--poll-interval",type=float,default=2.0)
    args=parser.parse_args()
    if not args.relay.startswith("https://") or len(args.relay)>300: parser.error("--relay must be public HTTPS")
    if len(args.pair)!=12 or not args.pair.isalnum() or args.pair.upper()!=args.pair: parser.error("--pair must be the 12-character app code")
    if not 1<=args.poll_interval<=10: parser.error("--poll-interval must be 1..10 seconds")
    workspace=Path(args.workspace).resolve(strict=True)
    if not workspace.is_dir(): parser.error("workspace must exist")
    token=claim_or_resume(args.relay,args.pair)
    signal.signal(signal.SIGINT,stop);signal.signal(signal.SIGTERM,stop)
    print("OVERMIND bridge connected. Keep this terminal open; Ctrl+C stops it.",flush=True)
    while RUNNING:
        try:
            command=api(args.relay,f"/machines/{args.pair}/commands/next",token=token).get("command")
            if not command:
                time.sleep(args.poll_interval);continue
            try: result=execute(command,workspace)
            except Exception as exc: result={"exitCode":-1,"timedOut":False,"stdout":"","stderr":str(exc)[:2000]}
            api(args.relay,f"/machines/{args.pair}/results/{command.get('id','')}",method="POST",token=token,payload=result,timeout=20)
        except Exception as exc:
            print(f"Bridge warning: {str(exc)[:250]}",file=sys.stderr,flush=True)
            time.sleep(min(10,args.poll_interval*2))
    print("OVERMIND bridge stopped.",flush=True)
    return 0

if __name__=="__main__": raise SystemExit(main())
