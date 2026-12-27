#!/usr/bin/env python3
"""Riassume in Markdown i risultati delle prove su un motore vero.

    python3 -I scripts/live-results.py <motore> [cartella dei risultati]

Legge i file XML di JUnit scritti da `:drivers:live-tests:serviceTest` e
stampa una tabella con le prove passate, fallite e saltate, e il motivo di
ogni prova saltata o fallita. Da lì vengono le
righe di PLATFORM-COMPATIBILITY.md.
"""
import glob
import os
import sys
import xml.etree.ElementTree as ET

AREAS = {
    "LiveConformanceTest": "Conformità (metadati, DDL, piano, editor dati, ricerca, migrazione, analisi)",
    "LiveNavigatorTest": "Connessione, pagine e navigator",
    "LiveAdminTest": "Amministrazione",
    "LiveTransferTest": "Export e import",
    "LiveTypesTest": "Editor dei tipi speciali",
}


def main() -> int:
    engine = sys.argv[1] if len(sys.argv) > 1 else "?"
    root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
    default = os.path.join(root, "drivers", "live-tests", "build", "test-results", "serviceTest")
    folder = sys.argv[2] if len(sys.argv) > 2 else default
    files = sorted(glob.glob(os.path.join(folder, "TEST-*.xml")))
    if not files:
        print(f"### {engine}\n\nNessun risultato in `{folder}`: le prove non sono partite.")
        return 1
    rows, notes, failed_total = [], [], 0
    for path in files:
        suite = ET.parse(path).getroot()
        name = suite.get("name", "").rsplit(".", 1)[-1]
        tests = int(suite.get("tests", "0"))
        failed = int(suite.get("failures", "0")) + int(suite.get("errors", "0"))
        skipped = int(suite.get("skipped", "0"))
        failed_total += failed
        rows.append((AREAS.get(name, name), tests - failed - skipped, failed, skipped))
        for case in suite.findall("testcase"):
            for kind, label in (("failure", "fallita"), ("error", "fallita"), ("skipped", "saltata")):
                node = case.find(kind)
                if node is None:
                    continue
                reason = (node.get("message") or node.text or "").strip().splitlines()
                reason = reason[0] if reason else ""
                reason = reason.replace("org.opentest4j.TestAbortedException: ", "").replace("Assumption failed: ", "")
                notes.append(f"- {label}: `{case.get('name', '').split('(')[0]}`: {reason[:300]}")
    print(f"### {engine}\n")
    print("| Area | Passate | Fallite | Saltate |")
    print("| --- | ---: | ---: | ---: |")
    for area, passed, failed, skipped in rows:
        print(f"| {area} | {passed} | {failed} | {skipped} |")
    print(f"| **Totale** | **{sum(r[1] for r in rows)}** | **{sum(r[2] for r in rows)}** | **{sum(r[3] for r in rows)}** |")
    if notes:
        print("\n" + "\n".join(notes))
    if not any(row[1] > 0 for row in rows):
        print("\nNessuna prova del motore superata. Verificare filtri e disponibilità del servizio.")
        return 1
    return 1 if failed_total else 0


if __name__ == "__main__":
    sys.exit(main())
