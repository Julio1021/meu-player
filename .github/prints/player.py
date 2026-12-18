"""Curso de exemplo (formato Estratégia Concursos, já salvo no aparelho) para abrir o player."""
import json, os, sys
saida = sys.argv[1]
os.makedirs(os.path.join(saida, "itens2"), exist_ok=True)
json.dump({"data": {"nome": "Curso de teste", "aulas": [{"id": "501", "nome": "Aula 00 - Licitações", "conteudo": "Lei 14.133"}]}},
          open(os.path.join(saida, "indice.json"), "w"), ensure_ascii=False)
temas = ["Princípios", "Agente de contratação", "Fase preparatória", "ETP", "Termo de referência", "Pregão", "Concorrência",
         "Julgamento", "Dispensa", "Inexigibilidade", "Habilitação", "Recursos", "Registro de preços", "Contratos",
         "Garantias", "Alterações", "Extinção", "Sanções", "Controle", "Revisão I", "Revisão II", "Questões I", "Questões II", "Resumo"]
vids = [{"id": 9000 + i, "titulo": "Parte %02d - %s" % (i + 1, t), "duracao": str(600 + i * 37),
         "resolucoes": {"720p": "https://example.com/video/%d/aula_720p.mp4" % (9000 + i),
                        "360p": "https://example.com/video/%d/aula_360p.mp4" % (9000 + i)}} for i, t in enumerate(temas)]
json.dump({"data": {"nome": "Aula 00", "videos": vids}}, open(os.path.join(saida, "itens2", "501.json"), "w"), ensure_ascii=False)
