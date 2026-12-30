"""Test di presa.py: comandi, decisioni e chiusura della madre."""

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import presa  # noqa: E402


def issue(stato="open", etichette=(), assegnati=(), pr=False):
    i = {"state": stato, "labels": [{"name": e} for e in etichette],
         "assignees": [{"login": a} for a in assegnati]}
    if pr:
        i["pull_request"] = {}
    return i


class ComandoTest(unittest.TestCase):
    def test_conta_solo_la_prima_parola(self):
        self.assertEqual(presa.comando("/prendo\nsessione cloud, ramo fase1/1-x"), "prendo")
        self.assertEqual(presa.comando("\n  /LASCIO non ci riesco"), "lascio")
        self.assertIsNone(presa.comando("dopo scrivo /prendo"))
        self.assertIsNone(presa.comando(""))
        self.assertIsNone(presa.comando(None))


class DecidiTest(unittest.TestCase):
    def test_una_issue_libera_si_prende(self):
        self.assertEqual(presa.decidi("prendo", issue(), "a", "MEMBER")["azione"], "prendi")

    def test_una_issue_assegnata_non_si_riprende_nemmeno_dallo_stesso_account(self):
        e = presa.decidi("prendo", issue(assegnati=["a"]), "a", "MEMBER")
        self.assertEqual((e["azione"], e["motivo"], e["chi"]), ("niente", "gia_presa", ["a"]))

    def test_l_etichetta_presa_basta_a_fermare(self):
        self.assertEqual(presa.decidi("prendo", issue(etichette=["presa"]), "a", "OWNER")["motivo"], "gia_presa")

    def test_una_madre_divisa_non_si_prende(self):
        self.assertEqual(presa.decidi("prendo", issue(etichette=["diviso per sistema"]), "a", "OWNER")["motivo"], "divisa")

    def test_chi_non_e_membro_non_prende(self):
        self.assertEqual(presa.decidi("prendo", issue(), "x", "NONE")["motivo"], "non_membro")

    def test_le_pull_request_e_le_chiuse_si_ignorano(self):
        self.assertEqual(presa.decidi("prendo", issue(pr=True), "a", "OWNER")["motivo"], "pull_request")
        self.assertEqual(presa.decidi("prendo", issue(stato="closed"), "a", "OWNER")["motivo"], "chiusa")

    def test_chi_la_tiene_la_lascia(self):
        e = presa.decidi("lascio", issue(etichette=["presa"], assegnati=["a"]), "a", "COLLABORATOR")
        self.assertEqual((e["azione"], e["chi"]), ("lascia", ["a"]))

    def test_un_collaboratore_non_lascia_la_issue_di_un_altro(self):
        e = presa.decidi("lascio", issue(assegnati=["a"]), "b", "COLLABORATOR")
        self.assertEqual(e["motivo"], "non_tua")

    def test_un_membro_puo_liberarla(self):
        self.assertEqual(presa.decidi("lascio", issue(assegnati=["a"]), "b", "MEMBER")["azione"], "lascia")

    def test_lasciare_una_libera_non_cambia_nulla(self):
        self.assertEqual(presa.decidi("lascio", issue(), "a", "MEMBER")["motivo"], "libera")


class RispostaTest(unittest.TestCase):
    def test_la_risposta_non_ripete_il_commento_e_nomina_chi_la_tiene(self):
        t = presa.risposta({"motivo": "gia_presa", "chi": ["a"]}, 7, "b")
        self.assertIn("@a", t)
        self.assertIn("/lascio", t)

    def test_la_presa_suggerisce_ramo_e_chiusura(self):
        t = presa.risposta({"motivo": "presa"}, 249, "a")
        self.assertIn("`249-", t)
        self.assertIn("Closes #249", t)

    def test_la_madre_elenca_le_figlie_aperte(self):
        self.assertIn("#3, #4", presa.risposta({"motivo": "divisa"}, 1, "a", [3, 4]))


class IssueChiuseTest(unittest.TestCase):
    def test_riconosce_la_forma_italiana_e_quella_inglese(self):
        self.assertEqual(presa.issue_chiuse("Chiude #272"), [272])
        self.assertEqual(presa.issue_chiuse("closes #5\nFixes: #6\nRisolve #7"), [5, 6, 7])

    def test_piu_numeri_dopo_una_parola(self):
        self.assertEqual(presa.issue_chiuse("Chiude #1, #2 e #3"), [1, 2, 3])
        self.assertEqual(presa.issue_chiuse("Closes #1 and #2"), [1, 2])

    def test_un_riferimento_non_chiude(self):
        self.assertEqual(presa.issue_chiuse("Refs #114, parte della #121"), [])
        self.assertEqual(presa.issue_chiuse("una pull request con `Chiude #<numero>`"), [])
        self.assertEqual(presa.issue_chiuse("chiuderà #3, racchiude #4"), [])
        self.assertEqual(presa.issue_chiuse(None), [])

    def test_senza_doppioni(self):
        self.assertEqual(presa.issue_chiuse("Chiude #9\nCloses #9"), [9])


class GitHubFinto:
    """Registra le chiamate e risponde con le issue che conosce."""

    def __init__(self, issues):
        self.issues = issues
        self.chiamate = []

    def chiama(self, metodo, percorso, corpo=None, ok404=False):
        self.chiamate.append((metodo, percorso))
        parti = percorso.strip("/").split("/")
        numero = int(parti[1]) if len(parti) > 1 and parti[1].isdigit() else None
        if metodo == "GET" and len(parti) == 2:
            return self.issues.get(numero)
        if metodo == "PATCH":
            self.issues[numero]["state"] = corpo["state"]
            return self.issues[numero]
        return None

    def commenta(self, numero, testo):
        self.chiamate.append(("COMMENTO", numero))

    def figlie(self, numero):
        return []


def evento_pr(corpo, unita=True):
    return {"pull_request": {"number": 280, "merged": unita, "body": corpo}}


class PrUnitaTest(unittest.TestCase):
    def setUp(self):
        aperta = issue(etichette=["presa"])
        aperta["number"] = 272
        chiusa = issue("closed")
        chiusa["number"] = 7
        self.gh = GitHubFinto({272: aperta, 7: chiusa})

    def test_chiude_la_issue_nominata_con_chiude_e_toglie_presa(self):
        presa.su_pr_unita(self.gh, evento_pr("Chiude #272"))
        self.assertEqual(self.gh.issues[272]["state"], "closed")
        self.assertIn(("COMMENTO", 272), self.gh.chiamate)
        self.assertIn(("DELETE", "/issues/272/labels/presa"), self.gh.chiamate)

    def test_una_pull_request_chiusa_senza_unione_non_chiude_nulla(self):
        presa.su_pr_unita(self.gh, evento_pr("Chiude #272", unita=False))
        self.assertEqual(self.gh.issues[272]["state"], "open")
        self.assertEqual(self.gh.chiamate, [])

    def test_una_issue_gia_chiusa_o_che_non_esiste_si_lascia(self):
        presa.su_pr_unita(self.gh, evento_pr("Closes #7, #999"))
        self.assertNotIn("PATCH", [m for m, _ in self.gh.chiamate])


class MadreTest(unittest.TestCase):
    def test_si_chiude_solo_con_tutte_le_figlie_chiuse(self):
        madre = issue(etichette=["diviso per sistema"])
        self.assertTrue(presa.madre_da_chiudere(madre, [issue("closed"), issue("closed")]))
        self.assertFalse(presa.madre_da_chiudere(madre, [issue("closed"), issue()]))
        self.assertFalse(presa.madre_da_chiudere(madre, []))

    def test_una_madre_non_divisa_resta_aperta(self):
        self.assertFalse(presa.madre_da_chiudere(issue(), [issue("closed")]))
        self.assertFalse(presa.madre_da_chiudere(None, [issue("closed")]))


if __name__ == "__main__":
    unittest.main()
