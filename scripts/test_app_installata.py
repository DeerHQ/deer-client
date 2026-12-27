"""Prove di app_installata.py, con un'app e un msiexec finti."""
import contextlib
import io
import os
import pathlib
import shutil
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import app_installata  # noqa: E402

# Fa ciò che fa l'app vera quando si chiude da sola: le fasi, la cronologia e il log delle librerie.
APP = """#!/bin/sh
echo "AVVIO main 1"
{ferma}
mkdir -p "$DEER_CLIENT_HOME/data"
{cronologia}
echo "[0.5s][info][library] Loaded library {libreria}, handle 0x00007fa8c804c360" > librerie.log
exit {codice}
"""


class FakeRegistry:
    """Il poco di winreg che serve: {(ramo, chiave): {programma: {nome: valore}}}."""
    HKEY_CURRENT_USER, HKEY_LOCAL_MACHINE = "HKCU", "HKLM"

    def __init__(self, content=None):
        self.content = content or {}

    class Key(contextlib.nullcontext):
        def __init__(self, value):
            super().__init__(self)
            self.value = value

    def OpenKey(self, parent, name):
        table = parent.value if isinstance(parent, self.Key) else self.content
        key = name if isinstance(parent, self.Key) else (parent, name)
        if key not in table:
            raise FileNotFoundError(name)
        return self.Key(table[key])

    def QueryInfoKey(self, key):
        return len(key.value), 0, 0

    def EnumKey(self, key, i):
        return list(key.value)[i]

    def QueryValueEx(self, key, name):
        if name not in key.value:
            raise FileNotFoundError(name)
        return key.value[name], 1


class AppInstallataTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = pathlib.Path(temp.name).resolve()

    def app(self, folder="app", ferma="echo AVVIO ferma 2", cronologia='touch "$DEER_CLIENT_HOME/data/history.db"',
            libreria=None, codice=0):
        root = self.root / folder
        native = root / "lib" / "app" / "native"
        native.mkdir(parents=True)
        (native / "libsqlitejdbc.so").touch()
        (root / "bin").mkdir()
        executable = root / "bin" / "deer-client"
        executable.write_text(APP.format(ferma=ferma, cronologia=cronologia, codice=codice,
                                         libreria=libreria or native / "libsqlitejdbc.so"), encoding="utf-8")
        executable.chmod(0o755)
        return root

    def run_main(self, *args):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = app_installata.main([str(a) for a in args])
        return code, out.getvalue()

    def test_un_app_che_si_apre_va(self):
        code, text = self.run_main("--app", self.app())
        self.assertEqual(code, 0, text)
        self.assertIn("libsqlitejdbc.so", text)

    def test_ogni_difetto_si_dice(self):
        outside = self.root / "libsqlitejdbc.so"
        outside.touch()
        cases = {"uscita con 3": {"codice": 3},
                 "senza disegnare la finestra": {"ferma": ""},
                 "non ha scritto la cronologia": {"cronologia": ""},
                 "non viene da": {"libreria": outside},
                 "non c'è la libreria di SQLite": {"libreria": "/usr/lib/libzip.so"}}
        for i, (message, broken) in enumerate(cases.items()):
            with self.subTest(message):
                code, text = self.run_main("--app", self.app(folder=f"app{i}", **broken))
                self.assertEqual(code, 1)
                self.assertIn(message, text)

    def test_senza_eseguibile_si_dice(self):
        code, text = self.run_main("--app", self.root)
        self.assertEqual(code, 1)
        self.assertIn("manca l'eseguibile", text)

    def with_msi(self, install, uninstall=lambda app: shutil.rmtree(app), registry=None):
        """La prova intera: `install` e `uninstall` fanno ciò che farebbe msiexec."""
        packages, home = self.root / "installer", self.root / "locale"
        packages.mkdir()
        (packages / "deer-client-0.1.0-windows-x64.msi").touch()
        home.mkdir(exist_ok=True)
        calls = []

        def fake(action, msi, log):
            calls.append(action)
            return (install if action == "/i" else uninstall)(home / "deer-client") is True

        with mock.patch.object(app_installata, "msiexec", fake), \
                mock.patch.dict(sys.modules, {"winreg": registry or FakeRegistry()}), \
                mock.patch.dict(os.environ, {"LOCALAPPDATA": str(home)}):
            code, text = self.run_main(packages)
        return code, text, calls

    def test_se_l_app_non_va_si_disinstalla_lo_stesso(self):
        code, text, calls = self.with_msi(lambda app: self.app(folder="locale/deer-client", codice=3))
        self.assertEqual((code, calls), (1, ["/i", "/x"]))
        self.assertIn("uscita con 3", text)

    def test_un_deer_client_gia_installato_non_si_tocca(self):
        self.app(folder="locale/deer-client")
        code, text, calls = self.with_msi(lambda app: self.fail("ha installato"))
        self.assertEqual((code, calls), (1, []))
        self.assertIn("già installato", text)

    def test_un_deer_client_in_un_altra_cartella_non_si_tocca(self):
        programs = {"{ALTRO}": {"DisplayName": "Diario"}, "senza-nome": {},
                    "{7F6C}": {"DisplayName": "deer-client", "InstallLocation": "D:\\programmi\\client"}}
        for hive in ("HKCU", "HKLM"):
            for key in app_installata.UNINSTALL_KEYS:
                with self.subTest(hive=hive, key=key):
                    found = app_installata.registered(FakeRegistry({(hive, key): programs}))
                    self.assertEqual(found, ["deer-client D:\\programmi\\client"])
        registry = FakeRegistry({("HKCU", app_installata.UNINSTALL_KEYS[0]): programs})
        code, text, calls = self.with_msi(lambda app: self.fail("ha installato"), registry=registry)
        self.assertEqual((code, calls), (1, []))
        self.assertIn("già installato (deer-client D:\\programmi\\client)", text)

    def test_si_dicono_il_motivo_dell_app_e_quello_della_disinstallazione(self):
        def stuck(app):
            raise app_installata.Failure("msiexec /x è uscito con 1603")

        code, text, calls = self.with_msi(lambda app: self.app(folder="locale/deer-client", codice=3), stuck)
        self.assertEqual((code, calls), (1, ["/i", "/x"]))
        self.assertIn("uscita con 3", text)
        self.assertIn("uscito con 1603", text)

    def test_un_riavvio_da_fare_non_e_un_errore(self):
        code, text, _ = self.with_msi(lambda app: self.app(folder="locale/deer-client"), lambda app: True)
        self.assertEqual(code, 0, text)
        self.assertIn("prossimo riavvio", text)
        for exit_code, restart in ((0, False), (3010, True)):
            with mock.patch.object(app_installata.subprocess, "run", return_value=mock.Mock(returncode=exit_code)):
                self.assertEqual(app_installata.msiexec("/x", "a.msi", self.root / "log"), restart)

    def test_cio_che_resta_dopo_la_disinstallazione_si_dice(self):
        code, text, calls = self.with_msi(lambda app: self.app(folder="locale/deer-client"), lambda app: None)
        self.assertEqual((code, calls), (1, ["/i", "/x"]))
        self.assertIn("dopo la disinstallazione resta", text)

    def test_la_prova_intera_passa(self):
        code, text, calls = self.with_msi(lambda app: self.app(folder="locale/deer-client"))
        self.assertEqual((code, calls), (0, ["/i", "/x"]), text)


if __name__ == "__main__":
    unittest.main()
