"""Compara ambos catálogos declarativos HTTP. Ejecutar con Python 3 desde cualquier ruta."""
from collections import defaultdict
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
METHODS = {"LECTURA": {"GET"}, "ESCRITURA": {"POST"}, "LECTURA_Y_POST": {"GET", "POST"}}
# Plantillas MVC de las tres expresiones públicas. PoliticaRutasFilterTest prueba su ejecución.
CALLBACKS = {
    ("GET", "/api/payments/public/{id}"),
    ("GET", "/api/payments/public/{id}/webpay"),
    ("POST", "/api/payments/public/{id}/confirm"),
    ("POST", "/api/payments/public/{id}/verificar"),
    ("POST", "/api/payments/public/{id}/cancelar"),
    ("POST", "/api/payments/webhooks/{gateway}"),
}


def controladores():
    resultado = set()
    for modulo in ("ms-auth", "ms-debt", "ms-payments", "ms-ai"):
        for ruta in (ROOT / modulo / "src/main/java").rglob("*Controller.java"):
            texto = ruta.read_text(encoding="utf-8")
            prefijo = ""
            for m in re.finditer(r"^\s*@(Request|Get|Post|Patch|Delete|Put|Head|Options)Mapping\b(?:\s*\(([^)]*)\))?",
                                 texto, re.M):
                tipo, args = m[1], m[2] or ""
                metodos = re.findall(r"RequestMethod\.(\w+)", args)
                paths = re.findall(r'"(/[^"]*)"', args)
                if len(paths) > 1 or ("{" in args and not paths and not metodos):
                    raise ValueError(f"Declaración MVC no reconocida: {ruta.name}")
                path = paths[0] if paths else ""
                if tipo == "Request" and not metodos:
                    if m.start() > texto.index("class " + ruta.stem):
                        raise ValueError(f"Método MVC sin restricción declarada: {ruta.name}")
                    prefijo = path
                    continue
                path = prefijo + path
                if path.startswith("/api/"):
                    for metodo in metodos or [tipo.upper()]:
                        resultado.add((metodo, path))
    return resultado


def gateway():
    filtro = ROOT / "gateway/src/main/java/com/tbridge/gateway/filter/PoliticaRutasFilter.java"
    texto = filtro.read_text(encoding="utf-8")
    declarado = set(CALLBACKS)
    operaciones = re.findall(r'Map\.entry\("(/api/[^"]+)", (LECTURA_Y_POST|LECTURA|ESCRITURA|Set\.of\([^)]*\))\)', texto)
    for metodos, paths in re.findall(r'registrar\(rutas, (LECTURA_Y_POST|LECTURA|ESCRITURA|Set\.of\([^)]*\)),\s*([^;]+)\);', texto):
        operaciones.extend((ruta, metodos) for ruta in re.findall(r'"(/api/[^"]+)"', paths))
    for ruta, metodos in operaciones:
        plantilla = re.sub(r"\{(\w+):[^}]+\}", r"{\1}", ruta)
        for metodo in METHODS.get(metodos, set(re.findall(r"HttpMethod\.(\w+)", metodos))) - {"HEAD"}:
            declarado.add((metodo, plantilla))
    return declarado


if __name__ == "__main__":
    mvc, gw = controladores(), gateway()
    if mvc != gw:
        for etiqueta, rutas in (("Falta en Gateway", mvc - gw), ("Falta en MVC", gw - mvc)):
            for metodo, ruta in sorted(rutas):
                print(f"{etiqueta}: {metodo} {ruta}")
        raise SystemExit(1)
    print(f"PASS: {len(mvc)} operaciones HTTP MVC coinciden con Gateway")

