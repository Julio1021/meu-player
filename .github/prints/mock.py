import json,sys,time
from http.server import *
N=["Português para TRT (Analista) - Teoria e Questões","Direito do Trabalho p/ TRT 2ª Região","Direito Processual do Trabalho","Direito Administrativo","Raciocínio Lógico","Informática","Direito Constitucional","Administração Pública","Lei 14.133/2021 - Licitações e Contratos Administrativos para Tribunais","Discursivas","AFO","Regimento Interno"]
class H(BaseHTTPRequestHandler):
    def do_GET(s):
        p=s.path.split('?')[0]; sys.stderr.write("PEDIDO "+p+"\n"); t='application/json'; c=200
        if p in('/app/dashboard/pacote/224242','/app/dashboard/pacote/300'):
            t='text/html; charset=utf-8'; api='pacote/224242' if '224242' in p else 'outra'
            b='''<!doctype html><title>Estratégia Concursos</title><meta name=viewport content="width=device-width"><nav><a href="/app/dashboard/cursos/9">Último curso</a></nav><main><h1>Olá, Aluno</h1><h2>Pacote TRT 2 Região - Analista</h2><div id=l>Carregando</div></main><script>
var N=%s,i=0,l=document.getElementById('l');
var x=new XMLHttpRequest();x.open('GET','/api/aluno/%s');x.onload=function(){l.innerHTML='';var t=setInterval(function(){if(i>=N.length)return clearInterval(t);var d=document.createElement('div');d.innerHTML='<p>'+N[i]+'</p><small>12 aulas</small><a href="/app/dashboard/cursos/'+(101+i)+'/aulas">Acessar</a>';l.appendChild(d);i++},400)};setTimeout(function(){x.send()},3000)</script>'''%(json.dumps(N),api)
        elif p=='/api/aluno/pacote/224242': b=json.dumps({"data":{"id":224242,"nome":"TRT 2ª Região (Analista Judiciário) - Pacote Completo","cursos":[{"id":101+i,"nome":n} for i,n in enumerate(N)]}})
        elif p=='/api/aluno/outra': b=json.dumps({"data":{"id":1}})
        elif p.startswith('/api/aluno/curso/'): 
            k=int(p.split('/')[-1]); b=json.dumps({"data":{"id":k,"nome":N[k-101],"aulas":[{"id":k*100+j,"nome":"Aula %02d"%j,"conteudo":"Assunto %d"%j,"is_disponivel":True} for j in range(8)]}})
        else: c=404;b='{}'
        b=b.encode(); s.send_response(c); s.send_header('Content-Type',t); s.send_header('Content-Length',str(len(b))); s.end_headers(); s.wfile.write(b)
    def log_message(s,*a): pass
ThreadingHTTPServer(('0.0.0.0',8000),H).serve_forever()
