"""Gera os dados de exemplo (playlists do YouTube e progresso) com datas de hoje."""
import json, os, sys, time, random

saida = sys.argv[1]
os.makedirs(saida, exist_ok=True)
random.seed(7)
agora = int(time.time() * 1000)
dia = 86_400_000

listas = [
    ("PLlic14133", "Lei 14.133/2021: licitações e contratos", [
        "Princípios da licitação", "Agentes públicos e agente de contratação", "Fase preparatória e ETP",
        "Termo de referência", "Modalidades: pregão e concorrência", "Critérios de julgamento",
        "Dispensa e inexigibilidade", "Habilitação", "Recursos administrativos", "Sistema de registro de preços",
        "Contratos: cláusulas e garantias", "Alteração e extinção dos contratos", "Sanções administrativas",
        "Controle das contratações"]),
    ("PLadmatos", "Direito Administrativo: atos administrativos", [
        "Conceito e atributos", "Elementos do ato", "Classificação", "Espécies", "Anulação e revogação",
        "Convalidação", "Exercícios comentados"]),
    ("PLconstcc", "Direito Constitucional: controle de constitucionalidade", [
        "Introdução", "Controle difuso", "ADI e ADC", "ADPF", "Súmula vinculante", "Revisão"]),
    ("PLportcrase", "Português: crase e regência", [
        "Regra geral da crase", "Casos proibidos", "Casos facultativos", "Regência verbal", "Regência nominal"]),
]

def vid(i, j):
    return ("v%02d%02dxQ7aBc" % (i, j))[:11]

yt = []
for i, (lid, nome, aulas) in enumerate(listas):
    vs = [{"id": vid(i, j), "t": "Aula %02d - %s" % (j + 1, a), "d": random.randint(9, 58) * 60} for j, a in enumerate(aulas)]
    yt.append({"id": lid, "nome": nome, "quando": agora - dia, "videos": vs})

v = {}
# primeira lista: 6 aulas vistas, a 7ª pela metade; segunda: 2 vistas
for j in range(6):
    d = yt[0]["videos"][j]["d"] * 1000
    v["yt:" + yt[0]["videos"][j]["id"]] = {"p": d, "d": d, "ok": True, "t": agora - (6 - j) * dia // 2}
d7 = yt[0]["videos"][6]["d"] * 1000
v["yt:" + yt[0]["videos"][6]["id"]] = {"p": d7 * 45 // 100, "d": d7, "ok": False, "t": agora - 3600_000}
for j in range(2):
    d = yt[1]["videos"][j]["d"] * 1000
    v["yt:" + yt[1]["videos"][j]["id"]] = {"p": d, "d": d, "ok": True, "t": agora - (4 + j) * dia}
prog = {"v": v, "ultimo_yt-minhas": {"cap": "PLlic14133", "video": "yt:" + yt[0]["videos"][6]["id"], "t": agora - 3600_000}}

json.dump(yt, open(os.path.join(saida, "youtube.json"), "w"), ensure_ascii=False)
json.dump(prog, open(os.path.join(saida, "progresso.json"), "w"), ensure_ascii=False)
