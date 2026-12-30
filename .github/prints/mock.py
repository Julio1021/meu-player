import json,os,re
from http.server import *
V='/tmp/aula_720p_x.mp4'
class H(BaseHTTPRequestHandler):
    protocol_version='HTTP/1.1'
    def do_GET(s):
        p=s.path.split('?')[0]
        if p.endswith('.mp4'):
            n=os.path.getsize(V); m=re.match(r'bytes=(\d+)-(\d*)',s.headers.get('Range','')); a=int(m[1]) if m else 0; b=int(m[2]) if m and m[2] else n-1
            s.send_response(206 if m else 200); s.send_header('Content-Type','video/mp4'); s.send_header('Accept-Ranges','bytes'); s.send_header('Content-Length',str(b-a+1))
            if m: s.send_header('Content-Range',f'bytes {a}-{b}/{n}')
            s.end_headers()
            with open(V,'rb') as f:
                f.seek(a); r=b-a+1
                try:
                    while r>0:
                        d=f.read(min(65536,r)); s.wfile.write(d); r-=len(d)
                except Exception: pass
            return
        if '/aula/' in p: b={"data":{"id":1,"nome":"Aula 01","videos":[{"id":i,"titulo":t,"duracao":"00:04:00","resolucoes":{"720p":f"http://10.0.2.2:8000/video/{i}/720p/aula{i}.mp4"}} for i,t in ((1,"Princípios da licitação"),(2,"Modalidades"))]}}
        elif '/curso/' in p: b={"data":{"id":101,"nome":"Direito Administrativo","aulas":[{"id":1,"nome":"Aula 01","conteudo":"Princípios","is_disponivel":True}]}}
        else: b={}
        b=json.dumps(b).encode(); s.send_response(200); s.send_header('Content-Type','application/json'); s.send_header('Content-Length',str(len(b))); s.end_headers(); s.wfile.write(b)
    def log_message(s,*a): pass
ThreadingHTTPServer(('0.0.0.0',8000),H).serve_forever()
