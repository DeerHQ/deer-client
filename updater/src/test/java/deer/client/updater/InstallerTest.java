package deer.client.updater;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.platform.OperatingSystem;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InstallerTest {
    @TempDir
    Path dir;

    private Update update(Path pkg, PackageKind kind) throws Exception {
        byte[] bytes = Files.readAllBytes(pkg);
        return new Update(Version.parse("0.1.0"), Version.parse("0.2.0"), null, "", PlatformId.LINUX_X64, kind,
                new Manifest.PackageEntry("linux-x64", "https://example.invalid/" + pkg.getFileName(), bytes.length,
                        TestFeed.sha256(bytes)));
    }

    /** Un archivio come quello di portableArchive: app, lanciatore eseguibile e cartella portatile. */
    private Path portableZip() throws Exception {
        Path zip = dir.resolve("deer-client-0.2.0-linux-x64-portable.zip");
        try (FileSystem fs = FileSystems.newFileSystem(URI.create("jar:" + zip.toUri()),
                Map.of("create", "true", "enablePosixFileAttributes", "true"))) {
            Files.createDirectories(fs.getPath("/deer-client/bin"));
            Files.createDirectories(fs.getPath("/deer-client-portable"));
            Path launcher = fs.getPath("/deer-client/bin/deer-client");
            Files.writeString(launcher, "#!/bin/sh\n");
            Files.setPosixFilePermissions(launcher, PosixFilePermissions.fromString("rwxr-xr-x"));
            Files.writeString(fs.getPath("/deer-client/lib.txt"), "dati");
        }
        return zip;
    }

    @Test
    void lArchivioPortatileSiScompattaInUnaCartellaNuovaAccantoAllApp() throws Exception {
        Path current = Files.createDirectories(dir.resolve("apps").resolve("deer-client-0.1.0-linux-x64-portable"));
        Files.createDirectories(current.resolve(Installer.PORTABLE_DIR));
        Path zip = portableZip();
        Update update = update(zip, PackageKind.PORTABLE);
        Path target = Installer.unpackPortable(zip, current, update);
        assertEquals(dir.resolve("apps").resolve("deer-client-0.2.0-linux-x64-portable"), target);
        assertEquals("dati", Files.readString(target.resolve("deer-client/lib.txt")));
        assertTrue(Files.isDirectory(target.resolve(Installer.PORTABLE_DIR)));
        if (target.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            Set<PosixFilePermission> perms = Files.getPosixFilePermissions(target.resolve("deer-client/bin/deer-client"));
            assertTrue(perms.contains(PosixFilePermission.OWNER_EXECUTE), "il lanciatore resta eseguibile");
        }
        assertFalse(Files.exists(target.resolveSibling(target.getFileName() + ".part")));
        UpdateException again = assertThrows(UpdateException.class, () -> Installer.unpackPortable(zip, current, update));
        assertTrue(again.getMessage().contains("esiste già"), "non sovrascrive una cartella che c'è");
    }

    @Test
    void unArchivioCheEsceDallaCartellaSiRifiuta() throws Exception {
        Path current = Files.createDirectories(dir.resolve("apps").resolve("attuale"));
        Path zip = dir.resolve("deer-client-0.2.0-linux-x64-portable.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("../../fuori.txt"));
            out.write("x".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        Update update = update(zip, PackageKind.PORTABLE);
        assertThrows(Exception.class, () -> Installer.unpackPortable(zip, current, update));
        assertFalse(Files.exists(dir.resolve("fuori.txt")));
        assertFalse(Files.exists(dir.resolve("apps").resolve("fuori.txt")));
        assertFalse(Files.exists(Installer.portableTarget(current, update)));
    }

    @Test
    void unArchivioModificatoDopoIlDownloadNonSiScompatta() throws Exception {
        Path current = Files.createDirectories(dir.resolve("apps").resolve("attuale"));
        Path zip = portableZip();
        Update update = update(zip, PackageKind.PORTABLE);
        try (OutputStream out = Files.newOutputStream(zip, java.nio.file.StandardOpenOption.APPEND)) {
            out.write(1);
        }
        assertThrows(UpdateException.class, () -> Installer.unpackPortable(zip, current, update));
        assertFalse(Files.exists(Installer.portableTarget(current, update)));
    }

    @Test
    void lInstallerSiApreConIlComandoDelSistema() throws Exception {
        Path msi = dir.resolve("deer-client-0.2.0-windows-x64.msi");
        List<String> windows = Installer.openCommand(msi, OperatingSystem.WINDOWS);
        assertEquals(List.of("/i", msi.toAbsolutePath().toString()), windows.subList(1, 3));
        assertTrue(windows.getFirst().endsWith("\\System32\\msiexec.exe"), "percorso intero: " + windows.getFirst());
        assertEquals("D:\\Win\\System32\\msiexec.exe", deer.client.platform.SystemPrograms.windows("msiexec.exe",
                java.util.Map.of("SystemRoot", "D:\\Win")));
        Path dmg = dir.resolve("deer-client-0.2.0-macos-aarch64.dmg");
        assertEquals(List.of("/usr/bin/open", dmg.toAbsolutePath().toString()),
                Installer.openCommand(dmg, OperatingSystem.MACOS));
        Path deb = dir.resolve("deer-client-0.2.0-linux-x64.deb");
        assertEquals(List.of("xdg-open", deb.toAbsolutePath().toString()),
                Installer.openCommand(deb, OperatingSystem.LINUX));
    }

    @Test
    void unInstallerModificatoNonSiApre() throws Exception {
        Path deb = Files.writeString(dir.resolve("deer-client-0.2.0-linux-x64.deb"), "pacchetto");
        Update update = update(deb, PackageKind.INSTALLER);
        Files.writeString(deb, "pacchettO");
        assertThrows(UpdateException.class, () -> Installer.openInstaller(deb, update));
    }

    @Test
    void lAppPortatileSiRiconosceDallaCartellaAccantoAlLanciatore() throws Exception {
        Path root = Files.createDirectories(dir.resolve("portatile"));
        Files.createDirectories(root.resolve(Installer.PORTABLE_DIR));
        Path launcher = Files.createDirectories(root.resolve("deer-client/bin")).resolve("deer-client");
        Installer.Installation portable = Installer.Installation.detect(Optional.of(launcher));
        assertEquals(PackageKind.PORTABLE, portable.preferred());
        assertEquals(Optional.of(root.toAbsolutePath()), portable.portableRoot());
        Installer.Installation installed = Installer.Installation.detect(
                Optional.of(dir.resolve("altro/bin/deer-client")));
        assertEquals(PackageKind.INSTALLER, installed.preferred());
        assertEquals(PackageKind.INSTALLER, Installer.Installation.detect(Optional.empty()).preferred());
    }

    @Test
    void leEstensioniValgonoSoloSulLoroSistema() {
        assertEquals(Optional.of(PackageKind.INSTALLER), PackageKind.of("a.MSI", OperatingSystem.WINDOWS));
        assertEquals(Optional.empty(), PackageKind.of("a.msi", OperatingSystem.LINUX));
        assertEquals(Optional.empty(), PackageKind.of("a.deb", OperatingSystem.MACOS));
        assertEquals(Optional.of(PackageKind.PORTABLE), PackageKind.of("a.zip", OperatingSystem.MACOS));
        assertEquals(Optional.empty(), PackageKind.of("a.sh", OperatingSystem.LINUX));
    }

    @Test
    void iPluginEIDatiDellAppPortatilePassanoAllaVersioneNuovaSenzaToccareQuellaVecchia() throws Exception {
        Path current = Files.createDirectories(dir.resolve("apps").resolve("deer-client-0.1.0-linux-x64-portable"));
        Path oldData = Files.createDirectories(current.resolve(Installer.PORTABLE_DIR).resolve("data")
                .resolve("plugins"));
        Files.writeString(oldData.resolve("estensione.jar"), "plugin");
        Files.writeString(current.resolve(Installer.PORTABLE_DIR).resolve("settings.json"), "{}");
        Path zip = portableZip();
        Path target = Installer.unpackPortable(zip, current, update(zip, PackageKind.PORTABLE));
        Path newData = target.resolve(Installer.PORTABLE_DIR);
        assertEquals("plugin", Files.readString(newData.resolve("data/plugins/estensione.jar")));
        assertEquals("{}", Files.readString(newData.resolve("settings.json")));
        // La versione in uso non perde nulla.
        assertEquals("plugin", Files.readString(oldData.resolve("estensione.jar")));
    }

    @Test
    void unFileCheLArchivioPortaGiaNonSiSovrascriveConQuelloVecchio() throws Exception {
        Path from = Files.createDirectories(dir.resolve("vecchia"));
        Path to = Files.createDirectories(dir.resolve("nuova"));
        Files.writeString(from.resolve("LEGGIMI.txt"), "vecchio");
        Files.writeString(to.resolve("LEGGIMI.txt"), "nuovo");
        Files.writeString(from.resolve("history.db"), "dati");
        Installer.copyPortableData(from, to);
        assertEquals("nuovo", Files.readString(to.resolve("LEGGIMI.txt")));
        assertEquals("dati", Files.readString(to.resolve("history.db")));
    }
}
