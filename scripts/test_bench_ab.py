#!/usr/bin/env python3
"""Prove del confronto prima/dopo nella stessa corsa di scripts/bench.py.

python3 -I -m unittest discover -s scripts -p 'test_*.py'
"""
import argparse
import contextlib
import io
import json
import os
import pathlib
import random
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import bench  # noqa: E402


def noisy(center, spread, n, seed):
    rng = random.Random(seed)
    return [center + rng.uniform(-spread, spread) for _ in range(n)]


class ConfrontoPrimaDopo(unittest.TestCase):
    def test_latenza_con_gli_stessi_scenari_in_ordine_diverso(self):
        complete = {segment: [1, 2] for segment in bench.AB_LATENCY}
        data = {"pr": {"vuota": complete, "piena": complete},
                "riferimento": {"piena": complete, "vuota": complete}}
        self.assertIsNone(bench.check_ab_latency(data, 2))

    def test_latenza_senza_righe_non_passa(self):
        self.assertIn("nessuno scenario", bench.check_ab_latency({"pr": {}, "riferimento": {}}, 3))

    def test_scenari_diversi_anche_a_parita_di_campioni(self):
        complete = {segment: [1] for segment in bench.AB_LATENCY}
        data = {"pr": {"vuota": complete}, "riferimento": {"piena": complete}}
        self.assertIn("pr: scenari mancanti: piena", bench.check_ab_latency(data, 1))

    def test_un_tratto_assente_incompleto_o_duplicato_impedisce_il_confronto(self):
        complete = {segment: [1, 2] for segment in bench.AB_LATENCY}
        for count in (0, 1, 3):
            with self.subTest(count=count):
                partial = dict(complete)
                del partial["rendering"]
                if count:
                    partial["rendering"] = [1] * count
                data = {"pr": {"vuota": complete}, "riferimento": {"vuota": partial}}
                self.assertIn(f"riferimento, vuota, rendering: {count} campioni", bench.check_ab_latency(data, 2))

    def test_trenta_ms_in_piu_prima_dell_invio_fanno_fallire(self):
        # Il criterio della issue: 30 ms artificiali prima dell'invio. La prova di latenza corta
        # dà 3 misure per ognuno dei 46 scenari, cioè 138 campioni per parte.
        before = {"latenza.prima_dell_invio_ms": noisy(0.4, 0.2, 138, 1)}
        after = {"latenza.prima_dell_invio_ms": [v + 30 for v in noisy(0.4, 0.2, 138, 2)]}
        rows, worse = bench.compare_ab(after, before)
        self.assertEqual(["latenza.prima_dell_invio_ms"], worse)
        self.assertEqual("PEGGIORATA", rows[0]["esito"])

    def test_un_peggioramento_grande_dell_interfaccia_si_vede_con_cinque_prove(self):
        before = {"navigator.tabelle_ms": noisy(170, 25, 5, 3)}
        after = {"navigator.tabelle_ms": [v * 1.6 for v in noisy(170, 25, 5, 4)]}
        _, worse = bench.compare_ab(after, before)
        self.assertEqual(["navigator.tabelle_ms"], worse)

    def test_trenta_ms_su_una_misura_da_170_ms_con_cinque_prove_non_bastano(self):
        # Il limite di questa statistica, scritto in BUILD.md: con 5 prove per parte e
        # ±25 ms di rumore, +30 ms su 170 non si distinguono dal caso.
        before = {"navigator.tabelle_ms": noisy(170, 25, 5, 1)}
        after = {"navigator.tabelle_ms": [v + 30 for v in noisy(170, 25, 5, 2)]}
        _, worse = bench.compare_ab(after, before)
        self.assertEqual([], worse)

    def test_nessun_cambiamento_passa_quasi_sempre(self):
        # Una pull request che non cambia nulla: 20 corse con rumore diverso, al più una fallisce.
        failures = 0
        for k in range(20):
            before = {"navigator.tabelle_ms": noisy(170, 25, 5, 100 + k),
                      "avvio.finestra_ms": noisy(2900, 150, 5, 200 + k),
                      "completamento.tabelle_ms": noisy(0.9, 0.5, 300, 300 + k),
                      "latenza.prima_dell_invio_ms": noisy(0.4, 0.2, 138, 700 + k),
                      "latenza.totale_ms": noisy(30, 8, 138, 800 + k)}
            after = {"navigator.tabelle_ms": noisy(170, 25, 5, 400 + k),
                     "avvio.finestra_ms": noisy(2900, 150, 5, 500 + k),
                     "completamento.tabelle_ms": noisy(0.9, 0.5, 300, 600 + k),
                     "latenza.prima_dell_invio_ms": noisy(0.4, 0.2, 138, 900 + k),
                     "latenza.totale_ms": noisy(30, 8, 138, 1000 + k)}
            _, worse = bench.compare_ab(after, before)
            failures += bool(worse)
        self.assertLessEqual(failures, 1)

    def test_nessun_cambiamento_passa_in_19_corse_su_20_con_tutte_le_misure_brevi(self):
        # Il criterio della issue con le misure che hanno solo 4 campioni per parte (--prove 4),
        # tutte insieme: più misure, più occasioni di un falso allarme. Centro e rumore relativo
        # vengono da corse vere; una prova su dieci ha un picco del 50%, come su una
        # macchina condivisa. Cento corse: ne possono fallire al più cinque.
        small = {"avvio.finestra_ms": (2800, .08), "memoria.riposo_rss_mb": (320, .04),
                 "navigator.tabelle_ms": (165, .20), "tabella.prima_pagina_ms": (500, .12),
                 "griglia.prima_pagina_ms": (550, .25), "griglia.pagine_ms": (1050, .12),
                 "memoria.carico_rss_mb": (550, .08), "export.csv_ms": (1350, .08),
                 "import.csv_ms": (1500, .10), "completamento.catalogo_ms": (1060, .10),
                 "scorrimento.fotogrammi_lenti": (1, 1.0)}
        self.assertTrue(set(small) <= set(bench.CHECKS))

        def draw(rng, center, spread):
            return [center * (1 + rng.uniform(-spread, spread)) * (1.5 if rng.random() < 0.1 else 1)
                    for _ in range(4)]

        failures = 0
        for k in range(100):
            rng = random.Random(1260 + k)
            after = {m: draw(rng, c, s) for m, (c, s) in small.items()}
            before = {m: draw(rng, c, s) for m, (c, s) in small.items()}
            failures += bool(bench.compare_ab(after, before)[1])
        self.assertLessEqual(failures, 5)

    def test_il_riferimento_porta_il_suo_commit(self):
        rows, _ = bench.compare_ab({"navigator.tabelle_ms": [100, 101]}, {"navigator.tabelle_ms": [100, 101]})
        self.assertIn("(commit fed9876)", bench.ab_markdown(rows, {"commit": "fed9876"}, 2))

    def test_sotto_il_minimo_pratico_non_fallisce(self):
        # +1 ms certo su una misura breve: sotto i 2 ms di margine non è un peggioramento.
        before = {"completamento.tabelle_ms": noisy(0.9, 0.05, 300, 7)}
        after = {"completamento.tabelle_ms": noisy(1.9, 0.05, 300, 8)}
        _, worse = bench.compare_ab(after, before)
        self.assertEqual([], worse)

    def test_un_miglioramento_si_vede(self):
        before = {"griglia.pagine_ms": noisy(1050, 30, 5, 9)}
        after = {"griglia.pagine_ms": noisy(600, 30, 5, 10)}
        rows, worse = bench.compare_ab(after, before)
        self.assertEqual([], worse)
        self.assertEqual("migliorata", rows[0]["esito"])

    def test_le_misure_senza_soglia_o_senza_campioni_si_saltano(self):
        rows, worse = bench.compare_ab({"export.mb_s": [1, 2]}, {"export.mb_s": [1, 2]})
        self.assertEqual(([], []), (rows, worse))

    def test_chi_parte_per_primo_si_alterna(self):
        self.assertEqual(("pr", "riferimento"), bench.order(1))
        self.assertEqual(("riferimento", "pr"), bench.order(2))

    def test_il_bootstrap_e_ripetibile(self):
        a, b = noisy(100, 10, 5, 1), noisy(100, 10, 5, 2)
        self.assertEqual(bench.bootstrap_diff(a, b, "mediana"), bench.bootstrap_diff(a, b, "mediana"))

    def test_il_rapporto_ha_una_riga_per_misura(self):
        rows, _ = bench.compare_ab({"navigator.tabelle_ms": [200, 210, 205]},
                                   {"navigator.tabelle_ms": [100, 110, 105]})
        text = bench.ab_markdown(rows, {"commit": "abc1234"}, 3)
        self.assertIn("abc1234", text)
        self.assertIn("| `navigator.tabelle_ms` (mediana) |", text)
        self.assertIn("PEGGIORATA", text)

    def test_su_una_pull_request_il_rapporto_parla_della_pull_request(self):
        text = bench.ab_markdown([], {"commit": "abc1234"}, 4)
        self.assertIn("Le prove della pull request e del riferimento (commit abc1234)", text)
        self.assertIn("| Misura | Riferimento | Pull request |", text)

    def test_su_main_il_rapporto_parla_di_main(self):
        text = bench.ab_markdown([], {"commit": "abc1234"}, 4, "main")
        self.assertIn("Le prove di main e del riferimento (commit abc1234)", text)
        self.assertIn("| Misura | Riferimento | Main |", text)
        self.assertNotIn("ull request", text)


UI_OUTPUT = "BENCH-INFO jdk 25\nBENCH navigator.tabelle_ms {ms}\nesito=OK\n"
ENGINE_OUTPUT = "BENCH-INFO righe_csv 10\nBENCH export.csv_ms 1000\nBENCH export.mb_s 30\n"
def latency_output(ms=1.5, samples=3):
    return "LATENZA-INFO motore sqlite\nLATENZA-INFO misure 3\n" + "".join(
        f"LATENZA editor/riuso/vuota {segment} {ms}\n" * samples for segment in bench.AB_LATENCY) + "esito=OK\n"


class RapportoDiMain(unittest.TestCase):
    """--su-main: le prove del confronto danno anche il rapporto per lo storico."""

    def run_alternate(self, tmp, now_ms, on_main, confirmed_ms=None, latency_ms=(), latency_samples=()):
        """latency_ms e latency_samples: valore e numero di campioni delle prove di latenza, nell'ordine
        in cui partono (la prima coppia è pr, riferimento; la conferma riferimento, pr)."""
        other = pathlib.Path(tmp) / "riferimento"
        smoke = other / "app-desktop/src/test/java/deer/client/app/editor/LatenzaSmoke.java"
        smoke.parent.mkdir(parents=True)
        smoke.touch()
        (other / "gradlew").touch()
        out = pathlib.Path(tmp) / "uscita"
        out.mkdir()
        calls = []
        latency_ms, latency_samples = list(latency_ms), list(latency_samples)

        def fake_gradle(task_args, _env, root=bench.ROOT):
            calls.append((task_args[0], root))
            if task_args[0] == ":app-desktop:bench":
                return ENGINE_OUTPUT
            if "perf-latenza" in task_args[1]:
                return latency_output(latency_ms.pop(0) if latency_ms else 1.5,
                                      latency_samples.pop(0) if latency_samples else 3)
            if root == other.resolve():
                return UI_OUTPUT.format(ms=100)
            done = calls.count((task_args[0], root))
            return UI_OUTPUT.format(ms=now_ms if confirmed_ms is None or done <= 4 else confirmed_ms)

        args = argparse.Namespace(alterna=str(other), solo=None, con_latenza=True, misure=3, riscaldamenti=1,
                                  profilo="ci", su_main=on_main)
        done = subprocess.CompletedProcess([], 0, stdout=str(out), stderr="")
        with mock.patch.object(bench, "gradle", fake_gradle), \
                mock.patch.object(bench.subprocess, "run", return_value=done), \
                mock.patch.dict(os.environ, {"GITHUB_STEP_SUMMARY": ""}), \
                contextlib.redirect_stdout(io.StringIO()):
            code = bench.alternate(args, dict(bench.PROFILES["ci"]), 4, out, out / "dati")
        return code, out, calls

    def test_il_rapporto_di_main_ha_il_formato_dello_storico_e_nessuna_prova_in_piu(self):
        with tempfile.TemporaryDirectory() as tmp:
            code, out, calls = self.run_alternate(tmp, 100, True)
            report = json.loads((out / "bench.json").read_text(encoding="utf-8"))
            back = bench.report_from_markdown((out / "bench.md").read_text(encoding="utf-8"))
        self.assertEqual(0, code)
        # 4 prove per 2 copie di interfaccia e motore, una latenza per copia: nient'altro.
        self.assertEqual(4 * 2 * 2 + 2, len(calls))
        self.assertEqual(["navigator.tabelle_ms", "export.csv_ms", "export.mb_s"], list(report["metriche"]))
        self.assertEqual(4, report["metriche"]["navigator.tabelle_ms"]["campioni"])
        self.assertNotIn("campioni", report)
        self.assertEqual(set(report["metriche"]), set(back["metriche"]))

    def test_il_rapporto_di_main_resta_anche_se_una_misura_peggiora(self):
        with tempfile.TemporaryDirectory() as tmp:
            code, out, _ = self.run_alternate(tmp, 300, True)
            report = json.loads((out / "bench.json").read_text(encoding="utf-8"))
        self.assertEqual(1, code)
        self.assertEqual(300, report["metriche"]["navigator.tabelle_ms"]["mediana"])

    def test_un_peggioramento_che_si_ripete_nella_conferma_fa_fallire(self):
        with tempfile.TemporaryDirectory() as tmp:
            code, out, calls = self.run_alternate(tmp, 300, True)
            table = (out / "confronto.md").read_text(encoding="utf-8")
        self.assertEqual(1, code)
        self.assertEqual(2, table.count("PEGGIORATA"))
        # Si rimisura solo la parte sospetta: l'interfaccia due volte, il motore una.
        # Le chiamate a uiSmoke comprendono la latenza, una per copia.
        tasks = [task for task, _ in calls]
        self.assertEqual(4 * 2 * 2 + 2, tasks.count(":app-desktop:uiSmoke"))
        self.assertEqual(4 * 2, tasks.count(":app-desktop:bench"))

    def test_un_sospetto_che_non_si_ripete_non_fa_fallire_e_resta_scritto(self):
        with tempfile.TemporaryDirectory() as tmp:
            code, out, _ = self.run_alternate(tmp, 300, True, confirmed_ms=100)
            table = (out / "confronto.md").read_text(encoding="utf-8")
        self.assertEqual(0, code)
        self.assertEqual(1, table.count("PEGGIORATA"))
        self.assertIn("## Conferma delle misure sospette", table)

    def test_un_sospetto_che_non_si_puo_rimisurare_resta_peggiorato(self):
        info = {"pr": {}, "riferimento": {}}
        worse, _ = bench.confirm(["latenza.totale_ms"], {}, {}, 4, info, {})
        self.assertEqual(["latenza.totale_ms"], worse)

    def test_una_conferma_interrotta_e_un_errore(self):
        def broken(_name):
            raise bench.TrialFailed("si è fermata")
        measured = {"Interfaccia": {"pr": {"navigator.tabelle_ms": [1]}}}
        worse, _ = bench.confirm(["navigator.tabelle_ms"], {"Interfaccia": broken}, measured, 4,
                                 {"pr": {}, "riferimento": {}}, {})
        self.assertEqual("si è fermata", worse)

    def test_su_una_pull_request_un_peggioramento_che_si_ripete_fa_fallire(self):
        with tempfile.TemporaryDirectory() as tmp:
            code, out, calls = self.run_alternate(tmp, 300, False)
            table = (out / "confronto.md").read_text(encoding="utf-8")
        self.assertEqual(1, code)
        self.assertEqual(2, table.count("PEGGIORATA"))
        self.assertIn("| Misura | Riferimento | Pull request |", table.split("## Conferma")[1])
        self.assertEqual(4 * 2 * 2 + 2 + 4 * 2, len(calls))

    def test_su_una_pull_request_un_sospetto_che_non_si_ripete_passa(self):
        with tempfile.TemporaryDirectory() as tmp:
            code, out, _ = self.run_alternate(tmp, 300, False, confirmed_ms=100)
            table = (out / "confronto.md").read_text(encoding="utf-8")
        self.assertEqual(0, code)
        self.assertEqual(1, table.count("PEGGIORATA"))
        self.assertNotIn("di main", table)

    def test_una_latenza_sospetta_si_rimisura_e_un_rosso_falso_passa(self):
        # Il caso della issue: rendering peggiorato una volta sola, con lo stesso commit.
        with tempfile.TemporaryDirectory() as tmp:
            code, out, calls = self.run_alternate(tmp, 100, False, latency_ms=[30, 1.5, 1.5, 1.5])
            table = (out / "confronto.md").read_text(encoding="utf-8")
        self.assertEqual(0, code)
        first, second = table.split("## Conferma")
        self.assertIn("| `latenza.rendering_ms` (mediana) | 1.50 ms | 30.0 ms |", first)
        self.assertIn("| `latenza.rendering_ms` (mediana) | 1.50 ms | 1.50 ms |", second)
        # Si rimisura solo la latenza: due prove in più, e nella conferma parte il riferimento.
        self.assertEqual(4 * 2 * 2 + 2 + 2, len(calls))
        self.assertEqual(["riferimento", "pr"],
                         ["pr" if root == bench.ROOT else "riferimento" for _, root in calls[-2:]])
        self.assertNotIn("navigator", second)

    def test_una_latenza_che_peggiora_due_volte_fa_fallire(self):
        # 30 ms in più in tutti gli scenari, sia alla prima misura sia nella conferma.
        with tempfile.TemporaryDirectory() as tmp:
            code, out, _ = self.run_alternate(tmp, 100, False, latency_ms=[31.5, 1.5, 1.5, 31.5])
            table = (out / "confronto.md").read_text(encoding="utf-8")
        self.assertEqual(1, code)
        self.assertEqual(2, table.count("| `latenza.prima_dell_invio_ms` (mediana) | 1.50 ms | 31.5 ms |"))

    def test_una_prova_di_latenza_incompleta_ferma_il_confronto(self):
        with tempfile.TemporaryDirectory() as tmp:
            code, out, _ = self.run_alternate(tmp, 100, False, latency_samples=[3, 2])
        self.assertIn("confronto di latenza incompleto: riferimento", code)
        self.assertFalse((out / "confronto.md").exists())

    def test_su_una_pull_request_i_file_sono_quelli_di_prima(self):
        with tempfile.TemporaryDirectory() as tmp:
            _, out, _ = self.run_alternate(tmp, 100, False)
            files = {path.name for path in out.iterdir() if path.is_file()}
        self.assertEqual({"bench-pr.json", "bench-riferimento.json", "confronto.md"}, files)


if __name__ == "__main__":
    unittest.main()
