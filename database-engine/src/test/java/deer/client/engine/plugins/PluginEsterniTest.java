package deer.client.engine.plugins;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.DatabasePlugin;
import deer.client.engine.PluginRegistry;
import deer.client.engine.plugins.ExternalPlugin.Reason;
import deer.client.engine.plugins.ExternalPlugin.Status;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PluginEsterniTest {
    @TempDir
    static Path keys;

    @TempDir
    Path dir;

    static TestPlugins tools;
    static TestPlugins.Key fidata;
    static TestPlugins.Key estranea;

    @BeforeAll
    static void chiavi() throws Exception {
        tools = new TestPlugins(keys);
        fidata = tools.key("fidata", "Autore fidato");
        estranea = tools.key("estranea", "Autore sconosciuto");
    }

    private Path folder() throws Exception {
        return Files.createDirectories(dir.resolve("plugins"));
    }

    /** I registri aperti dal test: si chiudono alla fine, prima che JUnit cancelli la cartella. */
    private final List<PluginRegistry> opened = new ArrayList<>();

    private PluginRegistry load(String version, Set<String> trusted, Set<String> disabled) throws Exception {
        PluginRegistry registry = PluginRegistry.load(new ExternalPluginLoader.Config(folder(), dir.resolve("cache"),
                version, trusted, disabled));
        opened.add(registry);
        return registry;
    }

    /** Un plugin caricato tiene aperta la sua copia: su Windows la cartella non si cancellerebbe. */
    @AfterEach
    void chiudeIRegistri() {
        opened.forEach(PluginRegistry::close);
    }

    private PluginRegistry load() throws Exception {
        return load("0.1.0-SNAPSHOT", Set.of(fidata.fingerprint()), Set.of());
    }

    /** Un plugin firmato con la chiave data, copiato nella cartella dei plugin. */
    private Path installa(String file, TestPlugins.Spec spec, TestPlugins.Key key) throws Exception {
        Path built = file.endsWith(".zip") ? tools.zip(file, spec) : tools.jar(file, spec);
        if (key != null) {
            tools.sign(built, key);
        }
        return Files.copy(built, folder().resolve(file));
    }

    private static ExternalPlugin only(PluginRegistry registry) {
        assertEquals(1, registry.external().size(), registry.external().toString());
        return registry.external().getFirst();
    }

    @Test
    void unPluginFirmatoEFidatoSiCaricaEFinisceNelRegistro() throws Exception {
        installa("esempio.jar", new TestPlugins.Spec("esempio", "esempiodb"), fidata);
        PluginRegistry registry = load();
        ExternalPlugin p = only(registry);
        assertEquals(Status.LOADED, p.status(), p.toString());
        assertNull(p.reason());
        assertEquals("esempio", p.id());
        assertEquals("1.2.3", p.version());
        assertEquals(fidata.fingerprint(), p.fingerprint());
        assertTrue(p.subject().contains("Autore fidato"), p.subject());
        assertEquals(List.of("esempiodb"), p.databaseIds());
        DatabasePlugin db = registry.byId("esempiodb").orElseThrow();
        assertEquals("Esempio esempiodb", db.displayName());
        assertNotEquals(PluginRegistry.class.getClassLoader(), db.getClass().getClassLoader(),
                "il plugin esterno ha il suo class loader");
        assertTrue(registry.isExternal("esempiodb"));
        assertTrue(registry.byId("sqlite").isPresent(), "i plugin inclusi restano");
    }

    @Test
    void chiudereIlRegistroLiberaLeCopieDeiPlugin() throws Exception {
        installa("esempio.jar", new TestPlugins.Spec("esempio", "esempiodb"), fidata);
        PluginRegistry registry = load();
        assertEquals(Status.LOADED, only(registry).status());
        ClassLoader own = registry.byId("esempiodb").orElseThrow().getClass().getClassLoader();
        String resource = "esempio/esempio/readme.txt";
        assertNotNull(own.getResource(resource), "finché il registro è aperto il plugin legge il suo jar");

        registry.close();
        registry.close();
        assertNull(own.getResource(resource), "il class loader del plugin è chiuso");
        // Su Windows un file ancora aperto non si cancella: qui devono andarsene tutti.
        List<Path> copies;
        try (Stream<Path> walk = Files.walk(dir.resolve("cache"))) {
            copies = walk.sorted(Comparator.reverseOrder()).toList();
        }
        assertTrue(copies.stream().anyMatch(p -> p.getFileName().toString().equals("esempio.jar")), copies.toString());
        for (Path p : copies) {
            Files.delete(p);
        }
        assertFalse(Files.exists(dir.resolve("cache")));
    }

    @Test
    void ogniPluginHaIlSuoClassLoaderEFunzionaAncheConIlFileDeiServizi() throws Exception {
        installa("a.jar", new TestPlugins.Spec("alfa", "alfadb"), fidata);
        installa("b.jar", new TestPlugins.Spec("beta", "betadb").viaServiceFile(), fidata);
        PluginRegistry registry = load();
        assertEquals(2, registry.external().size());
        registry.external().forEach(p -> assertEquals(Status.LOADED, p.status(), p.toString()));
        ClassLoader a = registry.byId("alfadb").orElseThrow().getClass().getClassLoader();
        ClassLoader b = registry.byId("betadb").orElseThrow().getClass().getClassLoader();
        assertNotEquals(a, b);
    }

    @Test
    void unoZipFirmatoSiCarica() throws Exception {
        installa("zippato.zip", new TestPlugins.Spec("zippato", "zipdb"), fidata);
        PluginRegistry registry = load();
        ExternalPlugin p = only(registry);
        assertEquals(Status.LOADED, p.status(), p.toString());
        assertTrue(registry.byId("zipdb").isPresent());
    }

    @Test
    void unPluginNonFirmatoVieneBloccato() throws Exception {
        installa("libero.jar", new TestPlugins.Spec("libero", "liberodb"), null);
        PluginRegistry registry = load();
        ExternalPlugin p = only(registry);
        assertEquals(Status.BLOCKED, p.status());
        assertEquals(Reason.UNSIGNED, p.reason());
        assertEquals("libero", p.id(), "l'id si mostra anche se il plugin è bloccato");
        assertEquals("", p.fingerprint());
        assertFalse(registry.byId("liberodb").isPresent());
    }

    @Test
    void unPluginAlteratoDopoLaFirmaVieneBloccato() throws Exception {
        Path jar = tools.jar("alterato.jar", new TestPlugins.Spec("alterato", "alteratodb"));
        tools.sign(jar, fidata);
        TestPlugins.tamper(jar, "esempio/alterato/readme.txt", "contenuto cambiato\n");
        Files.copy(jar, folder().resolve("alterato.jar"));
        PluginRegistry registry = load();
        ExternalPlugin p = only(registry);
        assertEquals(Status.BLOCKED, p.status());
        assertEquals(Reason.TAMPERED, p.reason(), p.toString());
        assertFalse(registry.byId("alteratodb").isPresent());
    }

    @Test
    void unaVoceAggiuntaDopoLaFirmaBloccaIlPlugin() throws Exception {
        Path jar = tools.jar("aggiunto.jar", new TestPlugins.Spec("aggiunto", "aggiuntodb"));
        tools.sign(jar, fidata);
        TestPlugins.addUnsigned(jar, "esempio/aggiunto/extra.txt", "non firmato\n");
        Files.copy(jar, folder().resolve("aggiunto.jar"));
        ExternalPlugin p = only(load());
        assertEquals(Status.BLOCKED, p.status());
        assertEquals(Reason.PARTIALLY_SIGNED, p.reason(), p.toString());
    }

    @Test
    void unaVoceSigNonFirmataConEstensioneLungaBloccaIlPlugin() throws Exception {
        for (String file : new String[] {"sig.jar", "sig.zip"}) {
            Path built = file.endsWith(".zip") ? tools.zip(file, new TestPlugins.Spec("sigzip", "sigzipdb"))
                    : tools.jar(file, new TestPlugins.Spec("sigjar", "sigjardb"));
            tools.sign(built, fidata);
            TestPlugins.addUnsigned(built, "META-INF/SIG-evil.class", "non firmato\n");
            SignedJarVerifier.RefusedException e = assertThrows(SignedJarVerifier.RefusedException.class,
                    () -> SignedJarVerifier.verify(built), file);
            assertEquals(Reason.PARTIALLY_SIGNED, e.reason(), file);
        }
        Files.copy(keys.resolve("out").resolve("sig.zip"), folder().resolve("sig.zip"));
        PluginRegistry registry = load();
        ExternalPlugin p = only(registry);
        assertEquals(Status.BLOCKED, p.status(), p.toString());
        assertFalse(registry.byId("sigzipdb").isPresent());
    }

    @Test
    void unaVoceConLaBarraRovesciataBloccaIlPlugin() throws Exception {
        // «META-INF/SIG-\..\..\lib\dep.jar» ha un'estensione che il JDK accetta per un file
        // di firma: senza il controllo sul nome passerebbe, e su Windows finirebbe in lib/.
        for (String entry : new String[] {"META-INF/SIG-\\..\\x", "META-INF/SIG-\\..\\..\\lib\\dep.jar"}) {
            Path zip = tools.zip("barra" + Math.abs(entry.hashCode()) + ".zip",
                    new TestPlugins.Spec("barra", "barradb"));
            tools.sign(zip, fidata);
            TestPlugins.addUnsigned(zip, entry, "non firmato\n");
            assertThrows(SignedJarVerifier.RefusedException.class, () -> SignedJarVerifier.verify(zip), entry);
            assertThrows(java.io.IOException.class,
                    () -> ExternalPluginLoader.extract(zip, dir.resolve("estratto" + Math.abs(entry.hashCode()))),
                    entry);
            Path installed = folder().resolve("barra.zip");
            Files.copy(zip, installed, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            PluginRegistry registry = load();
            ExternalPlugin p = only(registry);
            assertEquals(Status.BLOCKED, p.status(), p.toString());
            assertFalse(registry.byId("barradb").isPresent());
            Files.delete(installed);
        }
    }

    @Test
    void iFileDiFirmaSonoSoloQuelliDelJdk() {
        assertTrue(SignedJarVerifier.isSignatureFile("META-INF/MANIFEST.MF"));
        assertTrue(SignedJarVerifier.isSignatureFile("META-INF/FIDATA.SF"));
        assertTrue(SignedJarVerifier.isSignatureFile("META-INF/fidata.ec"));
        assertTrue(SignedJarVerifier.isSignatureFile("META-INF/SIG-FIDATA"));
        assertTrue(SignedJarVerifier.isSignatureFile("META-INF/SIG-FIDATA.x1"));
        assertFalse(SignedJarVerifier.isSignatureFile("META-INF/SIG-evil.class"));
        assertFalse(SignedJarVerifier.isSignatureFile("META-INF/SIG-evil."));
        assertFalse(SignedJarVerifier.isSignatureFile("META-INF/SIG-a.b_c"));
        assertFalse(SignedJarVerifier.isSignatureFile("META-INF/sub/X.SF"));
        assertFalse(SignedJarVerifier.isSignatureFile("classes/META-INF/X.SF"));
    }

    @Test
    void iNomiDiVoceAmmessiSonoSoloPercorsiRelativiSemplici() {
        assertTrue(SignedJarVerifier.isSafeEntryName("classes/esempio/A.class"));
        assertTrue(SignedJarVerifier.isSafeEntryName("lib/"));
        for (String bad : new String[] {"", "/etc/x", "a\\b", "..", "a/../b", "C:/x", "c:x", "a//b", "a\0b"}) {
            assertFalse(SignedJarVerifier.isSafeEntryName(bad), bad);
        }
    }

    @Test
    void unPluginConDueFirmatariVieneBloccato() throws Exception {
        Path jar = tools.jar("doppio.jar", new TestPlugins.Spec("doppio", "doppiodb"));
        tools.sign(jar, fidata);
        tools.sign(jar, estranea);
        Files.copy(jar, folder().resolve("doppio.jar"));
        ExternalPlugin p = only(load());
        assertEquals(Status.BLOCKED, p.status());
        assertEquals(Reason.PARTIALLY_SIGNED, p.reason(), p.toString());
    }

    @Test
    void unFirmatarioNonFidatoBloccaIlPluginMaNeMostraLImpronta() throws Exception {
        installa("estraneo.jar", new TestPlugins.Spec("estraneo", "estraneodb"), estranea);
        PluginRegistry registry = load();
        ExternalPlugin p = only(registry);
        assertEquals(Status.BLOCKED, p.status());
        assertEquals(Reason.UNTRUSTED, p.reason());
        assertEquals(estranea.fingerprint(), p.fingerprint());
        assertTrue(p.subject().contains("Autore sconosciuto"));
        assertFalse(registry.byId("estraneodb").isPresent());

        // Fidarsi dell'impronta, scritta in minuscolo e senza due punti, lo carica.
        String scritta = estranea.fingerprint().replace(":", "").toLowerCase(java.util.Locale.ROOT);
        PluginRegistry dopo = load("0.1.0", Set.of(scritta), Set.of());
        assertEquals(Status.LOADED, only(dopo).status());
    }

    @Test
    void unPluginPerUnAltraVersioneVieneRifiutatoConIlMotivo() throws Exception {
        installa("futuro.jar", new TestPlugins.Spec("futuro", "futurodb").attr("Plugin-Requires", ">=9.0.0"), fidata);
        PluginRegistry registry = load();
        ExternalPlugin p = only(registry);
        assertEquals(Status.BLOCKED, p.status());
        assertEquals(Reason.INCOMPATIBLE_VERSION, p.reason());
        assertTrue(p.detail().contains(">=9.0.0") && p.detail().contains("0.1.0"), p.detail());
        assertFalse(registry.byId("futurodb").isPresent());
    }

    @Test
    void unManifestSenzaRequisitoDiVersioneVieneRifiutato() throws Exception {
        installa("senza.jar", new TestPlugins.Spec("senza", "senzadb").attr("Plugin-Requires", null), fidata);
        ExternalPlugin p = only(load());
        assertEquals(Reason.INVALID_MANIFEST, p.reason());
        assertTrue(p.detail().contains("Plugin-Requires"));
    }

    @Test
    void unIdGiaInclusoVinceIlPluginIncluso() throws Exception {
        DatabasePlugin incluso = PluginRegistry.load().byId("sqlite").orElseThrow();
        installa("rivale.jar", new TestPlugins.Spec("rivale", "sqlite"), fidata);
        PluginRegistry registry = load();
        ExternalPlugin p = only(registry);
        assertEquals(Status.BLOCKED, p.status());
        assertEquals(Reason.ID_CONFLICT, p.reason());
        assertEquals("sqlite", p.detail());
        assertEquals(incluso.getClass(), registry.byId("sqlite").orElseThrow().getClass());
        assertEquals(1, registry.all().stream().filter(d -> d.id().equals("sqlite")).count());
    }

    @Test
    void unPluginConUnIdInclusoEUnoNuovoTieneSoloQuelloNuovo() throws Exception {
        installa("misto.jar", new TestPlugins.Spec("misto", "sqlite", "mistodb"), fidata);
        PluginRegistry registry = load();
        ExternalPlugin p = only(registry);
        assertEquals(Status.LOADED, p.status());
        assertEquals(Reason.ID_CONFLICT, p.reason(), "l'avvertenza resta visibile");
        assertEquals(List.of("mistodb"), p.databaseIds());
        assertTrue(registry.byId("mistodb").isPresent());
        assertFalse(registry.isExternal("sqlite"));
    }

    @Test
    void unPluginDisattivatoNonSiCarica() throws Exception {
        installa("spento.jar", new TestPlugins.Spec("spento", "spentodb"), fidata);
        PluginRegistry registry = load("0.1.0", Set.of(fidata.fingerprint()), Set.of("spento"));
        ExternalPlugin p = only(registry);
        assertEquals(Status.DISABLED, p.status());
        assertEquals(fidata.fingerprint(), p.fingerprint());
        assertFalse(registry.byId("spentodb").isPresent());
    }

    @Test
    void unPluginCheFallisceNonFermaGliAltri() throws Exception {
        installa("a-rotto.jar", new TestPlugins.Spec("rotto", "rottodb").brokenPluginClass(), fidata);
        installa("b-buono.jar", new TestPlugins.Spec("buono", "buonodb"), fidata);
        PluginRegistry registry = load();
        assertEquals(2, registry.external().size());
        ExternalPlugin rotto = registry.external().get(0);
        assertEquals(Status.BLOCKED, rotto.status());
        assertEquals(Reason.LOAD_FAILED, rotto.reason(), rotto.toString());
        assertEquals(Status.LOADED, registry.external().get(1).status());
        assertTrue(registry.byId("buonodb").isPresent());
        assertFalse(registry.byId("rottodb").isPresent());
    }

    @Test
    void dueFileConLoStessoIdCaricanoSoloIlPrimo() throws Exception {
        installa("a.jar", new TestPlugins.Spec("gemello", "gemello1"), fidata);
        installa("b.jar", new TestPlugins.Spec("gemello", "gemello2"), fidata);
        PluginRegistry registry = load();
        assertEquals(Status.LOADED, registry.external().get(0).status());
        assertEquals(Reason.DUPLICATE, registry.external().get(1).reason());
        assertFalse(registry.byId("gemello2").isPresent());
    }

    @Test
    void cartellaAssenteONessunPluginNonCambiaNulla() throws Exception {
        PluginRegistry registry = PluginRegistry.load(new ExternalPluginLoader.Config(dir.resolve("non-esiste"),
                dir.resolve("cache"), "0.1.0", Set.of(), Set.of()));
        assertTrue(registry.external().isEmpty());
        assertEquals(PluginRegistry.load().all().size(), registry.all().size());
    }

    @Test
    void ilControlloDiVersioneIgnoraISuffissiESiSaltaInSviluppo() {
        assertEquals("0.1.0", ExternalPluginLoader.normalizeVersion("0.1.0-SNAPSHOT"));
        assertNull(ExternalPluginLoader.compatibility("0.1.0-SNAPSHOT", ">=0.1.0 & <1.0.0"));
        assertNotNull(ExternalPluginLoader.compatibility("1.0.0", ">=0.1.0 & <1.0.0"));
        assertNull(ExternalPluginLoader.compatibility("0.0.0", ">=9.0.0"), "versione ignota: nessun controllo");
        assertTrue(ExternalPluginLoader.compatibility("0.1.0", "non è un requisito").message()
                .startsWith("requisito"));
    }

    @Test
    void lImprontaSiNormalizza() {
        assertEquals("AB:CD:EF", SignedJarVerifier.normalizeFingerprint("ab cd-ef"));
        assertTrue(SignedJarVerifier.isSignatureFile("META-INF/FIDATA.SF"));
        assertTrue(SignedJarVerifier.isSignatureFile("META-INF/MANIFEST.MF"));
        assertFalse(SignedJarVerifier.isSignatureFile("META-INF/services/x.SF"));
        assertFalse(SignedJarVerifier.isSignatureFile("esempio/A.class"));
    }
}
