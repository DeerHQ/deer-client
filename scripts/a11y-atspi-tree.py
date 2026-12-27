#!/usr/bin/env python3
"""Stampa l'albero di accessibilità che le applicazioni espongono su AT-SPI.

Serve a vedere che cosa Orca può leggere di Deer Client su Linux: ruolo e
nome di ogni nodo, per ogni applicazione sul bus. Vuole `python3-pyatspi` e
`at-spi2-core`, e una sessione con il bus di accessibilità acceso:

    python3 scripts/a11y-atspi-tree.py

Come è stato usato e che cosa ha mostrato: docs/ACCESSIBILITA.md.
"""
import pyatspi


def walk(acc, depth, out, limit):
    """Aggiunge a `out` una riga per il nodo e per i suoi figli, fino a `limit` righe."""
    if len(out) >= limit:
        return
    try:
        out.append("  " * depth + "%s «%s»" % (acc.getRoleName(), acc.name))
        for i in range(acc.childCount):
            walk(acc.getChildAtIndex(i), depth + 1, out, limit)
    except Exception as e:  # un nodo sparito mentre lo si legge
        out.append("  " * depth + "ERR %s" % e)


desktop = pyatspi.Registry.getDesktop(0)
print("applicazioni sul bus AT-SPI:", desktop.childCount)
for i in range(desktop.childCount):
    app = desktop.getChildAtIndex(i)
    lines = []
    walk(app, 1, lines, 400)
    print("APP «%s» toolkit=%s nodi=%d" % (app.name, app.get_toolkit_name(), len(lines)))
    print("\n".join(lines))
