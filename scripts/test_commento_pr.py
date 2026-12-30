#!/usr/bin/env python3
"""Prove del commento prima/dopo sulla pull request (scripts/commento_pr.py).

python3 -I -m unittest discover -s scripts -p 'test_*.py'
"""
import contextlib
import io
import pathlib
import sys
import tempfile
import unittest
import urllib.error

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import commento_pr  # noqa: E402


class FakeApi:
    """L'API dei commenti, in memoria; `refuse` è il codice HTTP con cui rifiuta le scritture."""

    def __init__(self, bodies=(), refuse=None):
        self.comments = [{"id": 100 + i, "body": body} for i, body in enumerate(bodies)]
        self.refuse = refuse
        self.calls = []

    def __call__(self, method, path, token, body=None):
        self.calls.append((method, path))
        if method == "GET":
            page = int(path.rsplit("page=", 1)[1])
            return self.comments[(page - 1) * 100:page * 100]
        if self.refuse:
            raise urllib.error.HTTPError(path, self.refuse, "rifiutato", None, None)
        if method == "PATCH":
            wanted = int(path.rsplit("/", 1)[1])
            next(c for c in self.comments if c["id"] == wanted)["body"] = body["body"]
        else:
            self.comments.append({"id": 999, "body": body["body"]})
        return {}


def quiet(function, *args, **kwargs):
    out = io.StringIO()
    with contextlib.redirect_stdout(out):
        result = function(*args, **kwargs)
    return result, out.getvalue()


class Commento(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.report = pathlib.Path(self.tmp.name) / "confronto.md"
        self.report.write_text("## Prima e dopo nella stessa corsa\n\n| Misura |\n", encoding="utf-8")

    def tearDown(self):
        self.tmp.cleanup()

    def test_la_prima_corsa_crea_il_commento(self):
        api = FakeApi(["un commento di una persona"])
        self.assertEqual("creato", commento_pr.publish("o/r", 7, commento_pr.compose("tabella"), "t", api))
        self.assertEqual(2, len(api.comments))
        self.assertIn(commento_pr.MARKER, api.comments[1]["body"])
        self.assertEqual("un commento di una persona", api.comments[0]["body"])

    def test_la_seconda_corsa_aggiorna_lo_stesso_commento(self):
        api = FakeApi(["di una persona"])
        commento_pr.publish("o/r", 7, commento_pr.compose("prima tabella"), "t", api)
        self.assertEqual("aggiornato", commento_pr.publish("o/r", 7, commento_pr.compose("seconda tabella"), "t", api))
        self.assertEqual(2, len(api.comments))
        self.assertIn("seconda tabella", api.comments[1]["body"])
        self.assertNotIn("prima tabella", api.comments[1]["body"])

    def test_il_commento_si_trova_anche_oltre_la_prima_pagina(self):
        api = FakeApi(["altro"] * 150 + [commento_pr.MARKER + "\nvecchio"])
        self.assertEqual("aggiornato", commento_pr.publish("o/r", 7, commento_pr.compose("nuovo"), "t", api))
        self.assertEqual(151, len(api.comments))
        self.assertIn("nuovo", api.comments[150]["body"])

    def test_un_token_in_sola_lettura_non_fa_cadere_il_lavoro(self):
        # Una pull request da un fork: GitHub rifiuta la scrittura con 403.
        for code in (403, 404):
            api = FakeApi(refuse=code)
            result, out = quiet(commento_pr.run, "o/r", 7, self.report, "t", call=api)
            self.assertEqual(0, result)
            self.assertIn(f"::warning::commento sulla pull request non scritto (HTTP {code})", out)

    def test_senza_token_avvisa_e_non_chiama_nessuno(self):
        api = FakeApi()
        result, out = quiet(commento_pr.run, "o/r", 7, self.report, "", call=api)
        self.assertEqual((0, []), (result, api.calls))
        self.assertIn("::warning::", out)

    def test_il_testo_dice_esito_commit_e_corsa(self):
        text = commento_pr.compose("tabella", "https://example.invalid/corsa/1", "0123456789abcdef", "failure")
        self.assertTrue(text.startswith(commento_pr.MARKER + "\ntabella\n"))
        self.assertIn("Esito del confronto: **fallito**.", text)
        self.assertIn("Commit 0123456.", text)
        self.assertIn("(https://example.invalid/corsa/1)", text)

    def test_senza_rapporto_il_commento_lo_dice(self):
        api = FakeApi()
        quiet(commento_pr.run, "o/r", 7, self.report.with_name("manca.md"), "t", call=api)
        self.assertIn("non ha prodotto il confronto", api.comments[0]["body"])

    def test_un_rapporto_troppo_lungo_si_taglia(self):
        text = commento_pr.compose("x" * 200_000)
        self.assertLess(len(text), 65_536)
        self.assertIn("tagliato", text)

    def test_il_token_non_finisce_nell_uscita(self):
        api = FakeApi(refuse=403)
        _, out = quiet(commento_pr.run, "o/r", 7, self.report, "segreto-di-prova", call=api)
        self.assertNotIn("segreto-di-prova", out)


if __name__ == "__main__":
    unittest.main()
