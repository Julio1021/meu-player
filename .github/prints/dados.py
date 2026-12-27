"""Gera os dados de exemplo: cursos (pasta do pCloud), playlists do YouTube, downloads e progresso."""
import json, os, sys, time, random
from xml.sax.saxutils import escape
saida = sys.argv[1]; os.makedirs(saida, exist_ok=True); random.seed(7)
agora = int(time.time() * 1000); dia = 86_400_000

# ---------------- curso no pCloud: capítulos com seções e PDFs
caps = [
    ("Brasil Colônia", [("Expansão marítima", ["Grandes navegações", "Tratado de Tordesilhas", "Capitanias hereditárias"]), ("Economia", ["Ciclo do açúcar", "Bandeirantismo e mineração"])]),
    ("Período Joanino e Independência", [("Vídeos", ["Antecedentes e bloqueio continental", "Vinda da Corte para o Brasil", "Abertura dos portos e tratados de 1810", "Revolução Pernambucana", "Revisão do período"])]),
    ("Primeiro Reinado", [("Vídeos", ["Constituição de 1824", "Confederação do Equador", "Guerra da Cisplatina", "Abdicação de D. Pedro I"])]),
    ("Período Regencial", [("Regências", ["Regência Trina", "Regência Una de Feijó", "Regência de Araújo Lima"]), ("Revoltas", ["Cabanagem", "Farroupilha", "Sabinada", "Balaiada", "Malês"])]),
    ("Segundo Reinado", [("Vídeos", ["Golpe da Maioridade", "Parlamentarismo às avessas", "Guerra do Paraguai", "Abolicionismo", "Queda da monarquia"])]),
    ("República da Espada", [("Vídeos", ["Deodoro da Fonseca", "Floriano Peixoto", "Constituição de 1891"])]),
    ("República Oligárquica", [("Vídeos", ["Política dos governadores", "Café com leite", "Guerra de Canudos", "Contestado", "Revolta da Vacina", "Tenentismo"])]),
    ("Era Vargas", [("Vídeos", ["Revolução de 1930", "Governo constitucional", "Estado Novo", "Leis trabalhistas"])]),
]
n = 5000; lista = []; ids = []
for i, (nome, secs) in enumerate(caps):
    s = []
    for j, (t, vs) in enumerate(secs):
        v = []
        for a in vs:
            n += 1; v.append({"id": n, "t": a, "d": random.randint(24, 62) * 60 + random.randint(0, 59), "b": 400_000_000, "w": 1280, "h": 720})
        s.append({"id": "f%d%d" % (i, j), "t": t, "v": v}); ids.append((i, v))
    lista.append({"id": "f%d" % i, "t": nome, "de": "", "s": s, "m": [{"id": 90 + i, "t": "Resumo - " + nome, "b": 2_400_000}] if i < 3 else []})
json.dump({"nome": "História do Brasil", "caps": lista}, open(f"{saida}/indice_pc.json", "w"), ensure_ascii=False)
for i, c in enumerate(lista):
    todos = [x for s in c["s"] for x in s["v"]]
    json.dump({"videos": len(todos), "duracao": sum(x["d"] for x in todos), "ids": ["pc-%d" % x["id"] for x in todos]}, open(f"{saida}/resumo2_{c['id']}.json", "w"))
de = lambda i: [x for s in lista[i]["s"] for x in s["v"]]

v = {}
def visto(x, quando): v["pc-%d" % x["id"]] = {"p": x["d"] * 1000, "d": x["d"] * 1000, "ok": True, "t": agora - quando}
for k, x in enumerate(de(0)): visto(x, 4 * dia - k * 3600_000)
visto(de(1)[0], dia); m = de(1)[1]
v["pc-%d" % m["id"]] = {"p": m["d"] * 440, "d": m["d"] * 1000, "ok": False, "t": agora - 1800_000}
for x in de(2)[:1]: visto(x, 2 * dia)

# ---------------- YouTube
listas = [
    ("PLlic14133", "Lei 14.133/2021: licitações e contratos", ["Princípios da licitação", "Agente de contratação", "Fase preparatória e ETP", "Termo de referência", "Modalidades", "Critérios de julgamento", "Dispensa e inexigibilidade", "Habilitação"]),
    ("PLadmatos", "Direito Administrativo: atos administrativos", ["Conceito e atributos", "Elementos do ato", "Classificação", "Anulação e revogação"]),
    ("PLportcrase", "Português: crase e regência", ["Regra geral da crase", "Casos proibidos", "Casos facultativos"]),
]
vid = lambda i, j: ("v%02d%02dxQ7aBc" % (i, j))[:11]
yt = []
for i, (lid, nome, aulas) in enumerate(listas):
    yt.append({"id": lid, "nome": nome, "quando": agora - dia, "videos": [{"id": vid(i, j), "t": "Aula %02d - %s" % (j + 1, a), "d": random.randint(9, 58) * 60} for j, a in enumerate(aulas)]})
for j in range(3):
    d = yt[0]["videos"][j]["d"] * 1000; v["yt:" + yt[0]["videos"][j]["id"]] = {"p": d, "d": d, "ok": True, "t": agora - (3 + j) * dia}
json.dump(yt, open(f"{saida}/youtube.json", "w"), ensure_ascii=False)
json.dump({"v": v, "ultimo_pc-100": {"cap": "f1", "video": "pc-%d" % m["id"], "t": agora - 1800_000}}, open(f"{saida}/progresso.json", "w"), ensure_ascii=False)

# ---------------- downloads
def item(i, t, **k):
    x = {"id": "d%d" % i, "titulo": t, "status": "concluido", "progresso": 100, "uri": "content://media/external/video/media/%d" % i, "tamanho": 380_000_000 + i * 21_000_000,
         "criado": agora - i * 5400_000, "atualizado": agora - i * 5400_000, "duracaoMs": 2_700_000 + i * 61_000, "posicao": 0}
    x.update(k); return x
json.dump([
    item(1, "Período Joanino e Independência - 01 - Antecedentes e bloqueio continental", nuvem="ok", posicao=1_900_000),
    item(2, "Período Joanino e Independência - 02 - Vinda da Corte para o Brasil", vk="ok"),
    item(3, "Lei 14.133 - Habilitação", nuvem="falhou"),
    item(4, "Primeiro Reinado - Constituição de 1824", status="wifi", progresso=0, uri=""),
    item(5, "Regência Una de Feijó", status="falhou", progresso=0, uri="", erro="Sem internet"),
], open(f"{saida}/downloads.json", "w"), ensure_ascii=False)

cursos = [{"slug": "pc-100", "nome": "História do Brasil", "t": agora}, {"slug": "yt-minhas", "nome": "Minhas playlists", "t": agora - dia}]
open(f"{saida}/curso.xml", "w").write("<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"cursos\">" +
    escape(json.dumps(cursos, ensure_ascii=False)).replace('"', "&quot;") + "</string><string name=\"selecionado\">pc-100</string></map>")

# ---------------- lista do VK (só para ver as janelas de renomear)
nomes = ["001 - Conceito, fontes e princípios", "002 - Regime jurídico administrativo", "003 - Organização administrativa - Parte 01", "004 - Organização administrativa - Parte 02",
         "006 - Atos administrativos", "Agentes públicos - Parte 01", "008 - Agentes públicos - Parte 02", "009 - Licitações: Lei 14.133", "010 - Contratos administrativos"]
json.dump({"listas": [{"id": "7", "t": "DA - Direito Administrativo", "n": len(nomes)}]}, open(f"{saida}/vk_indice.json", "w"), ensure_ascii=False)
json.dump({"v": [{"k": "555_%d" % (100 + i), "t": t, "d": 1500 + i * 217, "q": ["mp4_240", "mp4_480"]} for i, t in enumerate(nomes)]}, open(f"{saida}/vk_lista_7.json", "w"), ensure_ascii=False)
open(f"{saida}/vk.xml", "w").write("<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"uid\">555</string><boolean name=\"avisou_conta\" value=\"true\" /></map>")
