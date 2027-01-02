import json,re,sys
from http.server import ThreadingHTTPServer,BaseHTTPRequestHandler
V=open(sys.argv[2],'rb').read()
def ep(i,s,n,t): return {"id":i,"title":f"EN - Test Show - S0{s}E0{n} - {t}","episode_num":n,"season":s,"container_extension":"mp4","info":{}}
SER={"info":{"plot":"A test."},"episodes":{"1":[ep("901",1,1,"The Beginning"),ep("902",1,2,"The Long Road Home")],"2":[ep("903",2,1,"A New Start")]}}
class H(BaseHTTPRequestHandler):
    protocol_version="HTTP/1.1"
    def log_message(s,*a): pass
    def do_GET(s):
        print("GET",s.path,s.headers.get("Range"),flush=True)
        code,extra=200,{}
        if "/series/" in s.path:
            b=V; r=re.match(r"bytes=(\d+)-(\d*)",s.headers.get("Range") or "")
            extra["Accept-Ranges"]="bytes"
            if r:
                a=int(r[1]); z=int(r[2] or len(V)-1); b=V[a:z+1]; code=206; extra["Content-Range"]=f"bytes {a}-{z}/{len(V)}"
        elif "get_series_info" in s.path: b=json.dumps(SER).encode()
        elif "action=" in s.path: b=b"[]"
        else: b=b'{"user_info":{"auth":1,"status":"Active","max_connections":"1"}}'
        s.send_response(code)
        for k,v in {**extra,"Content-Type":"video/mp4" if "/series/" in s.path else "application/json","Content-Length":len(b)}.items(): s.send_header(k,str(v))
        s.end_headers()
        try: s.wfile.write(b)
        except Exception: pass
ThreadingHTTPServer(("127.0.0.1",int(sys.argv[1])),H).serve_forever()
