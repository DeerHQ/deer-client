#!/usr/bin/env python3
"""Prove del formato dei rapporti di scripts/bench.py.

python3 -I -m unittest discover -s scripts -p 'test_*.py'
"""
import pathlib
import sys
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import bench  # noqa: E402

OUTPUT = """\
> Task :app-desktop:uiSmoke
LATENZA-INFO motore postgresql
LATENZA-INFO misure 3
LATENZA-INFO riscaldamenti 1
LATENZA-INFO pagina 200
LATENZA-INFO righe-misurate 200
LATENZA-INFO jdk 25.0.1
LATENZA-INFO javafx 25.0.1
LATENZA editor/auto-condivisa/200 prima_dell_invio 1.0000
LATENZA editor/auto-condivisa/200 prima_dell_invio 3.0000
LATENZA editor/auto-condivisa/200 prima_dell_invio 2.0000
LATENZA editor/auto-condivisa/200 totale 60.0
LATENZA editor/auto-condivisa/200 totale 70.0
LATENZA editor/auto-condivisa/200 totale 65.0
LATENZA dati/auto-condivisa/200 prima_dell_invio 55.0
LATENZA dati/auto-condivisa/200 prima_dell_invio 57.0
LATENZA dati/auto-condivisa/200 prima_dell_invio 56.0
LATENZA-INFO durata-s 12
LATENZA-RIEPILOGO editor/auto-condivisa/200 n=3 mediana-prima-dell-invio=2.00 ms mediana-totale=65.00 ms
SMOKE chiusura=true esito=OK
"""


def report():
    info, samples = bench.parse_latency(OUTPUT)
    return bench.latency_report(info, samples, [0.5, 0.4, 0.3], [0.6, 0.5, 0.3])


class LatenzaTest(unittest.TestCase):
    def test_le_righe_latenza_diventano_campioni_per_scenario_e_tratto(self):
        info, samples = bench.parse_latency(OUTPUT)
        self.assertEqual(info["motore"], "postgresql")
        self.assertEqual(sorted(samples), ["dati/auto-condivisa/200", "editor/auto-condivisa/200"])
        self.assertEqual(samples["editor/auto-condivisa/200"]["prima_dell_invio"], [1.0, 3.0, 2.0])
        # Il riepilogo e le altre righe non sono campioni.
        self.assertNotIn("LATENZA-RIEPILOGO", samples)

    def test_il_rapporto_ha_mediana_percentili_deviazione_e_campioni(self):
        x = report()["scenari"]["editor/auto-condivisa/200"]["prima_dell_invio"]
        self.assertEqual(x, {"mediana": 2.0, "p95": 3.0, "p99": 3.0, "min": 1.0, "max": 3.0, "devstd": 1.0,
                             "campioni": 3})

    def test_il_rapporto_dice_macchina_motore_misure_e_carico(self):
        r = report()
        self.assertEqual(r["tipo"], "latenza")
        self.assertEqual((r["motore"], r["misure"], r["riscaldamenti"], r["pagina"]), ("postgresql", 3, 1, 200))
        self.assertEqual(r["carico"], {"prima": [0.5, 0.4, 0.3], "dopo": [0.6, 0.5, 0.3]})
        for key in ("processore", "core", "memoria_gb", "architettura"):
            self.assertIn(key, r["macchina"])

    def test_gli_scenari_vanno_in_ordine_di_azione_connessione_e_righe(self):
        names = ["dati/auto-condivisa/5", "editor/b/200", "editor/a/5000", "editor/a/vuota", "editor/a/4"]
        self.assertEqual(sorted(names, key=bench.scenario_key),
                         ["editor/a/vuota", "editor/a/4", "editor/a/5000", "editor/b/200", "dati/auto-condivisa/5"])

    def test_il_criterio_di_50_ms_guarda_gli_scenari_con_200_righe_precedenti(self):
        verdict = bench.latency_verdict(report())
        self.assertTrue(verdict.startswith("riprodotto"), verdict)
        self.assertIn("dati/auto-condivisa/200", verdict)

    def test_il_markdown_ha_una_riga_per_scenario_con_i_quattro_gruppi(self):
        md = bench.latency_markdown(report())
        self.assertIn("| Scenario | Prima dell'invio | Database | Driver | Client | Rendering | Totale |", md)
        self.assertIn("| editor/auto-condivisa/200 | 2.00 / 3.00 |", md)
        self.assertIn("| dati/auto-condivisa/200 | 56.0 / 57.0 |", md)

    def test_due_corse_uguali_sono_ripetibili(self):
        text, outside = bench.compare_latency(report(), report())
        self.assertEqual(outside, [])
        self.assertIn("3 mediane confrontate, 0 fuori", text)

    def test_una_mediana_oltre_il_10_per_cento_e_il_mezzo_millisecondo_esce(self):
        a, b = report(), report()
        b["scenari"]["editor/auto-condivisa/200"]["totale"]["mediana"] = 72.0
        b["scenari"]["editor/auto-condivisa/200"]["prima_dell_invio"]["mediana"] = 2.4  # +20% ma 0,4 ms: dentro
        _, outside = bench.compare_latency(a, b)
        self.assertEqual(outside, [("editor/auto-condivisa/200", "totale")])

    def test_uno_scenario_mancante_nella_seconda_corsa_esce(self):
        a, b = report(), report()
        del b["scenari"]["dati/auto-condivisa/200"]
        _, outside = bench.compare_latency(a, b)
        self.assertEqual(outside, [("dati/auto-condivisa/200", "prima_dell_invio")])


class BancoTest(unittest.TestCase):
    def test_il_percentile_e_un_valore_misurato(self):
        self.assertEqual(bench.percentile([1, 2, 3, 4, 100], 95), 100)
        self.assertEqual(bench.percentile([1, 2, 3, 4], 50), 2)

    def test_le_righe_bench_diventano_campioni(self):
        samples, info = {}, {}
        bench.collect("BENCH avvio.finestra_ms 812.5\nBENCH-INFO jdk 25\naltro\n", samples, info)
        self.assertEqual(samples, {"avvio.finestra_ms": [812.5]})
        self.assertEqual(info, {"jdk": "25"})


# Un pezzo vero del log di un lavoro della CI: l'ora di GitHub davanti a ogni riga.
LOG = """\
2026-12-18T14:44:26.0050463Z # Prestazioni di deer client (ci)
2026-12-18T14:44:26.0050900Z 
2026-12-18T14:44:26.0051437Z - Data: 2026-12-18T14:44:25Z
2026-12-18T14:44:26.0055735Z - Versione: 0.1.0-SNAPSHOT (commit d94ccea)
2026-12-18T14:44:26.0056909Z - Macchina: Intel Core Processor (Haswell, no TSX), 8 core, 23 GB, x86_64
2026-12-18T14:44:26.0057647Z - Sistema: Ubuntu 26.04.1 LTS x86_64
2026-12-18T14:44:26.0058599Z - JDK: 25.0.5.1+2-LTS; JavaFX: 25.0.5+1
2026-12-18T14:44:26.0059463Z - Prove: 3 (interfaccia: una JVM nuova per prova; motore: le prove nella stessa JVM, heap massimo 2048 MB)
2026-12-18T14:44:26.0060719Z | Misura | Mediana | p95 | Min | Max | Campioni |
2026-12-18T14:44:26.0061221Z | --- | --- | --- | --- | --- | --- |
2026-12-18T14:44:26.0061959Z | Avvio: dalla partenza della JVM alla finestra disegnata (`avvio.finestra_ms`) | 2904 ms | 2937 ms | 2871 ms | 2937 ms | 3 |
2026-12-18T14:44:26.0065433Z | Navigator: cartella Tabelle aperta, 2000 tabelle mostrate (`navigator.tabelle_ms`) | 157 ms | 194 ms | 141 ms | 194 ms | 3 |
2026-12-18T14:44:26.0071206Z | Scorrimento: fotogrammi sopra 33 ms su 600 (`scorrimento.fotogrammi_lenti`) | 1.00 n | 1.00 n | 0.00 n | 1.00 n | 3 |
2026-12-18T14:44:26.0076843Z | Export CSV: velocità (`export.mb_s`) | 24.5 MB/s | 24.6 MB/s | 21.7 MB/s | 24.6 MB/s | 3 |
2026-12-18T14:44:26.0081589Z | Completamento: proposte dei nomi di tabella dopo FROM (`completamento.tabelle_ms`) | 0.75 ms | 3.98 ms | 0.56 ms | 142 ms | 300 |
2026-12-18T14:44:26.0110574Z ##[warning]nessuna base
"""


class RapportoDalLog(unittest.TestCase):
    def test_il_rapporto_si_rilegge_dal_log_del_lavoro(self):
        r = bench.report_from_markdown(LOG)
        self.assertEqual(("ci", "d94ccea", "2026-12-18T14:44:25Z", 3), (r["profilo"], r["commit"], r["data"], r["prove"]))
        self.assertEqual({"processore": "Intel Core Processor (Haswell, no TSX)", "core": 8, "memoria_gb": 23,
                          "architettura": "x86_64"}, r["macchina"])
        self.assertEqual("25.0.5.1+2-LTS", r["jdk"])
        self.assertEqual(2904.0, r["metriche"]["avvio.finestra_ms"]["mediana"])
        self.assertEqual(3.98, r["metriche"]["completamento.tabelle_ms"]["p95"])
        self.assertEqual("MB/s", r["metriche"]["export.mb_s"]["unita"])
        self.assertEqual(300, r["metriche"]["completamento.tabelle_ms"]["campioni"])

    def test_il_markdown_di_un_rapporto_si_rilegge_uguale(self):
        samples = {"avvio.finestra_ms": [2900.0, 3000.0, 3100.0], "completamento.tabelle_ms": [0.5, 0.75, 4.0],
                   "memoria.riposo_heap_mb": [45.0, 45.0, 46.0]}
        sizes = dict(bench.PROFILES["ci"])
        original = bench.build_report("ci", sizes, 3, samples, {"jdk": "25.0.1", "javafx": "25.0.1"})
        back = bench.report_from_markdown(bench.to_markdown(original))
        for key in ("profilo", "data", "commit", "versione", "sistema", "jdk", "javafx", "prove", "macchina"):
            self.assertEqual(original[key], back[key], key)
        for metric, x in original["metriche"].items():
            for stat in ("mediana", "p95", "min", "max", "campioni"):
                self.assertEqual(x[stat], back["metriche"][metric][stat], (metric, stat))

    def test_un_testo_senza_rapporto_e_un_errore(self):
        with self.assertRaises(ValueError):
            bench.report_from_markdown("2026-12-18T14:44:26.0Z niente qui\n")

    def test_se_il_log_ha_due_rapporti_vale_il_primo(self):
        second = LOG.replace("| 157 ms | 194 ms |", "| 999 ms | 999 ms |").replace("d94ccea", "fffffff")
        r = bench.report_from_markdown(LOG + second)
        self.assertEqual("d94ccea", r["commit"])
        self.assertEqual(157.0, r["metriche"]["navigator.tabelle_ms"]["mediana"])

    def test_la_base_si_scrive_dal_log_con_la_corsa(self):
        import json
        import tempfile
        with tempfile.TemporaryDirectory() as tmp:
            log, base = pathlib.Path(tmp) / "lavoro.log", pathlib.Path(tmp) / "base.json"
            log.write_text(LOG, encoding="utf-8")
            bench.write_base(log, base, "linux-x64-ci", "50316023173")
            entry = json.loads(base.read_text(encoding="utf-8"))["chiavi"]["linux-x64-ci"]
        self.assertEqual("50316023173", entry["corsa"])
        self.assertEqual("d94ccea", entry["commit"])
        self.assertEqual({"statistica": "mediana", "valore": 157.0, "tolleranza": 0.5, "margine": 100},
                         entry["metriche"]["navigator.tabelle_ms"])
        # Del completamento si tiene il p95; le velocità non hanno soglia.
        self.assertEqual(3.98, entry["metriche"]["completamento.tabelle_ms"]["valore"])
        self.assertNotIn("export.mb_s", entry["metriche"])


class ConfrontoConLaBase(unittest.TestCase):
    def base(self, tmp):
        log, base = pathlib.Path(tmp) / "lavoro.log", pathlib.Path(tmp) / "base.json"
        log.write_text(LOG, encoding="utf-8")
        bench.write_base(log, base, "linux-x64-ci")
        return base

    def check(self, navigator):
        import contextlib
        import io
        import tempfile
        report = bench.report_from_markdown(LOG)
        report["metriche"]["navigator.tabelle_ms"]["mediana"] = navigator
        with tempfile.TemporaryDirectory() as tmp, contextlib.redirect_stdout(io.StringIO()) as out:
            code = bench.compare(report, self.base(tmp), "linux-x64-ci", None)
        return code, out.getvalue()

    def test_la_stessa_corsa_passa(self):
        self.assertEqual(0, self.check(157.0)[0])

    def test_sotto_la_soglia_passa_e_sopra_fallisce(self):
        # Soglia del navigator: 157 × 1,5 + 100 = 335,5 ms.
        self.assertEqual(0, self.check(335.0)[0])
        code, out = self.check(336.0)
        self.assertEqual(1, code)
        self.assertIn("::error::prestazioni peggiorate oltre la soglia: navigator.tabelle_ms", out)

    def test_senza_la_chiave_il_lavoro_fallisce(self):
        import contextlib
        import io
        import tempfile
        with tempfile.TemporaryDirectory() as tmp, contextlib.redirect_stdout(io.StringIO()):
            code = bench.compare(bench.report_from_markdown(LOG), self.base(tmp), "un-altra-macchina", None)
        self.assertEqual(2, code)

    def test_la_base_del_repository_ha_la_chiave_della_ci(self):
        # Le soglie sono accese: il workflow non passa più --senza-base avvisa.
        base = bench.load_base(bench.ROOT / "scripts" / "bench-base.json")["chiavi"]["linux-x64-ci"]
        self.assertEqual("ci", base["profilo"])
        self.assertTrue(base.get("corsa"), "la base dice da quale corsa della CI viene")
        self.assertEqual(set(bench.CHECKS), set(base["metriche"]))
        workflow = (bench.ROOT / ".github" / "workflows" / "prestazioni.yml").read_text(encoding="utf-8")
        self.assertNotIn("SENZA_BASE", workflow)


if __name__ == "__main__":
    unittest.main()
