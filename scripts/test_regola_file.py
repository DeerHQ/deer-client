"""La regola del thread JavaFX vale negli stessi modi di uiSmoke per FileRule e per Gradle."""

import pathlib
import re
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent


def read(path):
    return (ROOT / path).read_text(encoding="utf-8")


def quoted(path, pattern):
    """Le stringhe dell'elenco che `pattern` cattura."""
    return set(re.findall(r'"([^"]+)"', re.search(pattern, read(path), re.S)[1]))


class RegolaFileTest(unittest.TestCase):
    def test_uiSmoke_accende_la_regola_nei_modi_di_FileRule(self):
        rule = quoted("app-desktop/src/test/java/deer/client/app/filerule/FileRule.java",
                      r"CI_MODES = List\.of\((.*?)\);")
        gradle = quoted("app-desktop/build.gradle.kts", r"smokeMode in setOf\((.*?)\)\)")
        # «restore» si lancia solo a mano e non entra nel controllo delle voci superate.
        self.assertEqual(gradle - {"restore"}, rule, "allinea CI_MODES in FileRule.java e build.gradle.kts")

    def test_la_prova_legge_i_file_della_finestra_prima_della_regola(self):
        # L'app vera li legge fuori dal thread JavaFX: senza, la prova segnala accessi che l'app non fa.
        before = read("app-desktop/src/test/java/deer/client/app/UiSmoke.java").split("FileRule.start();")[0]
        self.assertIn("app.preloadWorkspace();", before)
        self.assertIn("MainWindowExtras.preload(app);", before)


if __name__ == "__main__":
    unittest.main()
