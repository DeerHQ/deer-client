"""Il riepilogo di live-results.py non dà un successo senza prove davvero eseguite."""
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parent / "live-results.py"


class LiveResultsTest(unittest.TestCase):
    def test_nessun_successo_senza_prove_effettive(self):
        with tempfile.TemporaryDirectory() as folder:
            def summary():
                return subprocess.run([sys.executable, "-I", str(SCRIPT), "mysql", folder],
                                      text=True, capture_output=True)
            self.assertNotEqual(summary().returncode, 0)
            for tests, skipped, failures, expected in ((0, 0, 0, 1), (2, 2, 0, 1), (2, 1, 0, 0), (2, 0, 1, 1)):
                Path(folder, "TEST-Live.xml").write_text(
                    f'<testsuite tests="{tests}" skipped="{skipped}" failures="{failures}"/>', encoding="utf-8")
                self.assertEqual(summary().returncode, expected)


if __name__ == "__main__":
    unittest.main()
