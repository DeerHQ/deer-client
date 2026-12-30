#!/usr/bin/env python3
"""Prove di scripts/milione.py: statistiche, tabella, motori che falliscono. Senza docker.

python3 -I -m unittest discover -s scripts -p 'test_*.py'
"""
import argparse
import json
import pathlib
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import milione  # noqa: E402


def scenario(**changes):
    x = {"tabella": "dc_milione", "colonne": 5, "righe": 1_000_000, "autocommit": True, "rtt_ms": 0, "lettura": "ritmo",
         "prima_pagina_ms": [30.0, 10.0, 20.0], "attese_ms": [0.0, 0.0, 1.5, 4.0], "attese_al_limite_ms": [],
         "pagine_lente": [], "righe_lette": 1_000_000, "righe_perse": 0, "righe_doppie": 0, "righe_fuori_ordine": 0,
         "limite_a_righe": [], "memoria_stimata_mb": 1.5, "heap_dopo_prima_pagina_mb": 0.5,
         "heap_alla_fine_mb": 2.0, "heap_massimo_usato_mb": 9.0}
    return {**x, **changes}


def report(*scenarios, **changes):
    return {"motore": "mysql", "lettura_a_blocchi": "NEVER", "durata_s": 90, "caricamenti": [],
            "scenari": list(scenarios), **changes}


class MilioneTest(unittest.TestCase):
    def test_le_attese_a_zero_contano_e_la_soglia_e_oltre_cento(self):
        s = milione.summary([0.0] * 98 + [100.0, 100.1])
        self.assertEqual((s["mediana"], s["p95"], s["p99"], s["max"]), (0.0, 0.0, 100.0, 100.1))
        self.assertEqual((s["pagine"], s["oltre_soglia"], s["senza_attesa"]), (100, 1, 98))
        self.assertIsNone(milione.summary([]))

    def test_il_criterio_distingue_ritmo_e_fondo(self):
        slow = [1.0, 140.0]
        self.assertEqual(milione.verdict(report(scenario())), "raggiunto")
        self.assertEqual(milione.verdict(report(scenario(), scenario(lettura="fondo", attese_ms=slow))),
                         "raggiunto a ritmo; oltre saltando in fondo, auto-commit acceso: 1 su 2, massima 140,0 ms")
        self.assertTrue(milione.verdict(report(scenario(attese_ms=slow))).startswith("**non raggiunto**"))
        # Con la latenza o sulle tabelle larghe non è il criterio del milione.
        self.assertEqual(milione.verdict(report(scenario(), scenario(rtt_ms=20, attese_ms=slow))), "raggiunto")

    def test_un_criterio_non_misurato_per_intero_non_e_raggiunto(self):
        for r in (report(), report(scenario(righe_lette=800)), report(scenario(errore="caduta")),
                  report(scenario(righe=100_000, righe_lette=100_000)),
                  report(scenario(), caricamenti=[{"tabella": "dc_milione", "colonne": 5, "errore": "memoria"}])):
            self.assertEqual(milione.verdict(r), "non misurato per intero")
        self.assertEqual(milione.verdict(report(scenario(), errore="fermato")), "non finito")
        self.assertEqual(milione.verdict(report(scenario(righe_doppie=1))), "**righe sbagliate**")

    def test_la_tabella_tiene_i_motori_falliti_e_dice_perche(self):
        text = milione.markdown([
            report(scenario(), scenario(lettura="fondo", limite_a_righe=[700], attese_al_limite_ms=[3.25])),
            report(motore="oracle", errore="oracle non risponde | dopo 600 secondi"),
            report(motore="trino", caricamenti=[{"tabella": "dc_larga_500", "colonne": 500,
                                                 "errore": "troppe colonne"}])])
        self.assertIn("| mysql | acceso | 0 | ritmo | 1.000.000 | 20,0 | 0,75 | 4,0 | 4,0 | 4,0 | 0 |", text)
        self.assertIn("| mysql | acceso | 0,5 | 700 | 3,2 | 1,5 | 2,0 | 9,0 |", text)
        self.assertIn("| oracle | non finito |", text)
        self.assertIn("oracle non risponde \\| dopo 600 secondi", text)
        self.assertIn("`dc_larga_500` (500 colonne) non caricata: troppe colonne", text)

    def test_le_righe_perse_si_vedono_nella_tabella(self):
        text = milione.markdown([report(scenario(righe_lette=998, righe_perse=2, righe_fuori_ordine=1))])
        self.assertIn("**2 perse, 0 doppie, 1 fuori ordine**", text)

    def test_la_tabella_entra_solo_tra_i_segni(self):
        doc = f"prima\n{milione.BEGIN}\nvecchia\n{milione.END}\ndopo\n"
        new = milione.insert(doc, "| nuova |\n")
        self.assertEqual(new, f"prima\n{milione.BEGIN}\n\n| nuova |\n\n{milione.END}\ndopo\n")
        self.assertEqual(milione.insert(new, "| nuova |\n"), new)
        with self.assertRaises(ValueError):
            milione.insert("senza segni", "x")

    def test_un_motore_fallito_lascia_un_json_con_l_errore_e_il_429_si_riprova(self):
        args = argparse.Namespace(blocchi=1, righe_larghe=1, ritmo=1, rtt=0, righe_rtt=1, prove=1, minuti=1,
                                  tentativi=3, pausa=0)
        calls = []

        def fake(command, log, engine, attempt, timeout):
            calls.append(attempt)
            log.write_text("docker: Error response from daemon: toomanyrequests: rate limit\n", encoding="utf-8")
            return 125, None

        with tempfile.TemporaryDirectory() as folder, mock.patch.object(milione, "run_once", fake), \
                mock.patch("builtins.print"):
            out = pathlib.Path(folder)
            result, ok = milione.run_engine("oracle", args, out)
            saved = json.loads((out / "oracle.json").read_text(encoding="utf-8"))
        self.assertFalse(ok)
        self.assertEqual(calls, [1, 2, 3])
        self.assertIn("toomanyrequests", saved["errore"])
        self.assertEqual(milione.verdict(result), "non finito")


if __name__ == "__main__":
    unittest.main()
