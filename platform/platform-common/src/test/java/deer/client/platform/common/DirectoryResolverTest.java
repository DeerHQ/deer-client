package deer.client.platform.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.platform.OperatingSystem;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DirectoryResolverTest {
    private final Path home = Path.of("/home/ada").toAbsolutePath();

    @Test
    void suLinuxSegueXdg() {
        var dirs = DirectoryResolver.resolve(OperatingSystem.LINUX, Map.of("XDG_CONFIG_HOME", home.resolve("cfg").toString()),
                home, Optional.empty(), Optional.empty());
        assertEquals(home.resolve("cfg/deer-client"), dirs.config());
        assertEquals(home.resolve(".local/share/deer-client"), dirs.data());
        assertFalse(dirs.portable());
    }

    @Test
    void suLinuxSenzaXdgTuttoStaSottoLaHome() {
        var dirs = DirectoryResolver.resolve(OperatingSystem.LINUX, Map.of(), home, Optional.empty(), Optional.empty());
        assertEquals(home.resolve(".config/deer-client"), dirs.config());
        assertEquals(home.resolve(".local/share/deer-client"), dirs.data());
        assertEquals(home.resolve(".cache/deer-client"), dirs.cache());
        assertEquals(home.resolve(".local/state/deer-client/logs"), dirs.logs());
    }

    @Test
    void suLinuxLaHomeDellAmbienteVinceSuQuellaDiJava() {
        Path envHome = Path.of("/tmp/altra-home").toAbsolutePath();
        var dirs = DirectoryResolver.resolve(OperatingSystem.LINUX, Map.of("HOME", envHome.toString()), home,
                Optional.empty(), Optional.empty());
        assertEquals(envHome.resolve(".config/deer-client"), dirs.config());
        assertEquals(envHome.resolve(".local/state/deer-client/logs"), dirs.logs());
    }

    @Test
    void suLinuxUnaHomeRelativaNellAmbienteSiIgnora() {
        var dirs = DirectoryResolver.resolve(OperatingSystem.LINUX, Map.of("HOME", "relativa"), home,
                Optional.empty(), Optional.empty());
        assertEquals(home.resolve(".config/deer-client"), dirs.config());
    }

    @Test
    void xdgRelativoSiIgnora() {
        var dirs = DirectoryResolver.resolve(OperatingSystem.LINUX, Map.of("XDG_CONFIG_HOME", "relativo"),
                home, Optional.empty(), Optional.empty());
        assertEquals(home.resolve(".config/deer-client"), dirs.config());
    }

    @Test
    void suMacUsaLibrary() {
        var dirs = DirectoryResolver.resolve(OperatingSystem.MACOS, Map.of(), home, Optional.empty(), Optional.empty());
        assertEquals(home.resolve("Library/Application Support/deer-client/config"), dirs.config());
        assertEquals(home.resolve("Library/Logs/deer-client"), dirs.logs());
    }

    @Test
    void suWindowsUsaAppData() {
        var dirs = DirectoryResolver.resolve(OperatingSystem.WINDOWS,
                Map.of("APPDATA", home.resolve("roaming").toString(), "LOCALAPPDATA", home.resolve("local").toString()),
                home, Optional.empty(), Optional.empty());
        assertEquals(home.resolve("roaming/deer-client"), dirs.config());
        assertEquals(home.resolve("local/deer-client/data"), dirs.data());
    }

    @Test
    void laCartellaPortatileAccantoAllEseguibileVinceSulSistema(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("deer-client-portable"));
        var dirs = DirectoryResolver.resolve(OperatingSystem.WINDOWS, Map.of(), home, Optional.empty(),
                Optional.of(dir.resolve("deer-client.exe")));
        assertTrue(dirs.portable());
        assertEquals(dir.resolve("deer-client-portable/config").toAbsolutePath(), dirs.config());
    }

    @Test
    void laProprietaHomeAttivaLaModalitaPortatile(@TempDir Path dir) {
        var dirs = DirectoryResolver.resolve(OperatingSystem.MACOS, Map.of(), home, Optional.of(dir.toString()),
                Optional.empty());
        assertTrue(dirs.portable());
        assertEquals(dir.resolve("logs"), dirs.logs());
    }

    @Test
    void laCartellaPortatileAccantoAlPacchettoDiOgniSistema(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(DirectoryResolver.PORTABLE_DIR));
        Path mac = dir.resolve("deer-client.app/Contents/MacOS/deer-client");
        Path linux = dir.resolve("deer-client/bin/deer-client");
        Path windows = dir.resolve("deer-client/deer-client.exe");
        for (Path launcher : new Path[] {mac, linux, windows}) {
            assertEquals(Optional.of(dir.resolve(DirectoryResolver.PORTABLE_DIR)),
                    DirectoryResolver.portableNear(launcher), launcher.toString());
        }
    }

    @Test
    void senzaCartellaPortatileNonSiRisaleOltreTreLivelli(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve(DirectoryResolver.PORTABLE_DIR));
        Path deep = dir.resolve("a/b/c/d/deer-client");
        assertTrue(DirectoryResolver.portableNear(deep).isEmpty());
    }

    @Test
    void iPluginEsterniStannoNeiDatiUtenteENonNellaCartellaDellApp(@TempDir Path dir) throws Exception {
        Path home = dir.resolve("home");
        // Le cartelle in cui gli installer mettono l'app: un aggiornamento le sostituisce per intero.
        Map<OperatingSystem, Path> launchers = Map.of(
                OperatingSystem.MACOS, dir.resolve("Applications/deer-client.app/Contents/MacOS/deer-client"),
                OperatingSystem.WINDOWS, dir.resolve("Programs/deer-client/deer-client.exe"),
                OperatingSystem.LINUX, dir.resolve("opt/deer-client/bin/deer-client"));
        for (var e : launchers.entrySet()) {
            Files.createDirectories(e.getValue().getParent());
            var d = DirectoryResolver.resolve(e.getKey(), Map.of(), home, Optional.empty(), Optional.of(e.getValue()));
            Path appRoot = e.getValue().getParent().getParent();
            assertTrue(d.plugins().startsWith(home), e.getKey() + ": " + d.plugins());
            assertFalse(d.plugins().startsWith(appRoot), e.getKey() + ": " + d.plugins());
            assertTrue(d.plugins().startsWith(d.data()), "i plugin sono nei dati, non nella cache che si svuota");
        }
    }

    @Test
    void nellAppPortatileIPluginStannoNellaCartellaPortatile(@TempDir Path dir) throws Exception {
        Path app = Files.createDirectories(dir.resolve("deer-client-0.1.0-portable"));
        Path launcher = Files.createDirectories(app.resolve("deer-client/bin")).resolve("deer-client");
        Files.createDirectories(app.resolve(DirectoryResolver.PORTABLE_DIR));
        var d = DirectoryResolver.resolve(OperatingSystem.LINUX, Map.of(), dir.resolve("home"), Optional.empty(),
                Optional.of(launcher));
        // L'aggiornamento portatile copia questa cartella nella versione nuova (Installer.copyPortableData).
        assertTrue(d.plugins().startsWith(app.resolve(DirectoryResolver.PORTABLE_DIR).toAbsolutePath()));
        assertFalse(d.plugins().startsWith(app.resolve("deer-client")));
    }
}
