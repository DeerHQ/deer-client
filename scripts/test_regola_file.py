"""La regola del thread JavaFX vale nei modi di uiSmoke che build.yml lancia."""

import pathlib
import re
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent


def read(path):
    return (ROOT / path).read_text(encoding="utf-8")


def ci_modes():
    """Il primo argomento di ogni uiSmoke di build.yml; senza argomenti è «query»."""
    found = set()
    for line in read(".github/workflows/build.yml").splitlines():
        if line.lstrip().startswith("#") or ":app-desktop:uiSmoke" not in line:
            continue
        args = re.search(r'-PsmokeArgs="?([^\s"]+)', line)
        found.add(args[1] if args else "query")
    return found


def quoted(path, pattern):
    """Le stringhe dell'elenco che `pattern` cattura."""
    return set(re.findall(r'"([^"]+)"', re.search(pattern, read(path), re.S)[1]))


class RegolaFileTest(unittest.TestCase):
    def test_i_modi_di_FileRule_sono_quelli_di_build_yml(self):
        listed = quoted("app-desktop/src/test/java/deer/client/app/filerule/FileRule.java",
                        r"CI_MODES = List\.of\((.*?)\);")
        self.assertEqual(listed, ci_modes(), "aggiorna CI_MODES in FileRule.java")

    def test_uiSmoke_accende_la_regola_in_tutti_i_modi_di_build_yml(self):
        listed = quoted("app-desktop/build.gradle.kts", r"smokeMode in setOf\((.*?)\)\)")
        # «restore» non è un passo di build.yml: si lancia a mano.
        self.assertEqual(listed - {"restore"}, ci_modes(), "aggiorna l'elenco di uiSmoke in build.gradle.kts")

    def test_la_prova_legge_i_file_della_finestra_prima_della_regola(self):
        # L'app vera li legge fuori dal thread JavaFX: senza, la prova segnala accessi che l'app non fa.
        before = read("app-desktop/src/test/java/deer/client/app/UiSmoke.java").split("FileRule.start();")[0]
        self.assertIn("app.preloadWorkspace();", before)
        self.assertIn("MainWindowExtras.preload(app);", before)


if __name__ == "__main__":
    unittest.main()
