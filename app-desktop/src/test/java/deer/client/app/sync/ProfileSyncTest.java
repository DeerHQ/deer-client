package deer.client.app.sync;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import deer.client.app.WorkspaceState;
import deer.client.app.shell.Workspaces;
import deer.client.app.sqleditor.FavoriteQueries;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProfileSyncTest {
    /** Poche iterazioni: la prova riguarda il formato, non la lentezza di PBKDF2. */
    private static final int ITER = 1_000;
    private static final Set<ProfileCategory> ALL = EnumSet.allOf(ProfileCategory.class);

    @TempDir
    Path tmp;
    private ProfileStores.Dirs a;
    private ProfileStores.Dirs b;
    private String secret;
    private Path folder;

    @BeforeEach
    void prepara() throws IOException {
        a = ProfileTestHome.dirs(tmp.resolve("a"));
        b = ProfileTestHome.dirs(tmp.resolve("b"));
        folder = Files.createDirectories(tmp.resolve("cartella"));
        // Un valore casuale: nessuna credenziale scritta nel test.
        secret = "s" + UUID.randomUUID();
        ProfileTestHome.fill(a, secret);
    }

    private static char[] passphrase() {
        return UUID.randomUUID().toString().toCharArray();
    }

    // ------------------------------------------------------------------ formato

    @Test
    void ilFileHaTutteLeCategorieESenzaSegreti() throws IOException {
        Path out = tmp.resolve("profilo.json");
        ProfileTransfer.export(a, ALL, out, null, ITER);
        String text = Files.readString(out, StandardCharsets.UTF_8);
        assertFalse(text.contains(secret), "il segreto è finito nel file");
        JsonNode root = ProfileJson.MAPPER.readTree(text);
        assertEquals(ProfileFile.FORMAT, root.path("format").asText());
        assertEquals(ProfileFile.VERSION, root.path("version").asInt());
        Set<String> categories = new java.util.HashSet<>();
        root.path("items").forEach(i -> categories.add(i.path("category").asText()));
        for (ProfileCategory c : ProfileCategory.values()) {
            assertTrue(categories.contains(c.id()), "manca " + c.id());
        }
        assertFalse(text.contains("\"width\""), "la finestra resta su ogni computer");
        assertFalse(text.contains("una/cartella/locale"), "i percorsi locali restano su ogni computer");
        assertFalse(text.contains("\"lastUsed\""), "l'uso recente resta su ogni computer");
        JsonNode connection = null;
        for (JsonNode i : root.path("items")) {
            if (i.path("category").asText().equals("connections")) {
                connection = i.path("value");
            }
        }
        assertEquals("Negozio", connection.path("name").asText());
        assertFalse(connection.path("properties").has("password"));
        assertTrue(connection.path("savePassword").asBoolean());
    }

    @Test
    void unFilePiuRecenteONonDiProfiloNonSiLegge() throws IOException {
        Path newer = tmp.resolve("nuovo.json");
        Files.writeString(newer, "{\"format\":\"deer-client-profile\",\"version\":99,\"items\":[]}");
        assertEquals(ProfileFile.Failure.NEWER_VERSION, assertThrows(ProfileFile.ProfileFileException.class,
                () -> ProfileFile.read(newer, null)).failure());
        Path other = tmp.resolve("altro.json");
        Files.writeString(other, "{\"format\":1,\"connections\":[]}");
        assertEquals(ProfileFile.Failure.NOT_A_PROFILE, assertThrows(ProfileFile.ProfileFileException.class,
                () -> ProfileFile.read(other, null)).failure());
    }

    // ------------------------------------------------------------------ andata e ritorno

    @Test
    void siLasciaSoloIlWorkspaceApertoCheSiStaPerSostituire() throws IOException {
        Path out = tmp.resolve("profilo.json");
        ProfileTransfer.export(a, ALL, out, null, ITER);
        var file = ProfileFile.read(out, null);
        var local = new Workspaces(b.data());
        local.write("Analisi", new WorkspaceState(List.of(), 0, new WorkspaceState.Layout(0.42, true, 1),
                List.of()));
        var preview = ProfileTransfer.preview(b, file);
        assertTrue(preview.replacesWorkspace(ALL, "Analisi"));
        assertTrue(preview.replacesWorkspace(ALL, "analisi"));
        assertFalse(preview.replacesWorkspace(ALL, ""));
        assertFalse(preview.replacesWorkspace(ALL, "Altro"));
        assertFalse(preview.replacesWorkspace(Set.of(ProfileCategory.CONNECTIONS), "Analisi"));
        ProfileTransfer.apply(b, preview, Set.of(ProfileCategory.WORKSPACES), false);
        assertFalse(ProfileTransfer.preview(b, file).replacesWorkspace(ALL, "Analisi"));
    }

    @Test
    void ilProfiloTornaUgualeInUnaCartellaVuota() throws IOException {
        Path out = tmp.resolve("profilo.json");
        ProfileTransfer.export(a, ALL, out, null, ITER);
        ProfileTransfer.Preview p = ProfileTransfer.preview(b, ProfileFile.read(out, null));
        ProfileTransfer.Result r = ProfileTransfer.apply(b, p, ALL, false);
        assertEquals(List.of(), r.problems());
        Map<String, ProfileItem> from = ProfileStores.readAll(a, ALL);
        Map<String, ProfileItem> to = ProfileStores.readAll(b, ALL);
        for (ProfileItem i : from.values()) {
            assertTrue(to.containsKey(i.id()), "manca " + i.id());
            assertEquals(i.hash(), to.get(i.id()).hash(), "diverso: " + i.id());
        }
        // Ciò che resta di ogni computer non viaggia, e la password resta fuori.
        JsonNode settings = ProfileJson.readObject(b.config().resolve("settings.json"));
        assertFalse(settings.has("width"));
        assertFalse(Files.readString(b.config().resolve("connections.json")).contains(secret));
        assertEquals("", ProfileJson.readObject(b.config().resolve("shell.json")).path("workspace").asText(""));
        // Una seconda importazione non trova niente da fare.
        ProfileTransfer.Preview again = ProfileTransfer.preview(b, ProfileFile.read(out, null));
        for (ProfileCategory c : ProfileCategory.values()) {
            assertEquals(0, again.count(c, ProfileTransfer.Change.ADD) + again.count(c, ProfileTransfer.Change.CHANGE),
                    "ancora da importare: " + c);
        }
    }

    @Test
    void lAnteprimaDiceCosaSiAggiungeECosaCambiaESiSceglieLaCategoria() throws IOException {
        Path out = tmp.resolve("profilo.json");
        ProfileTransfer.export(a, ALL, out, null, ITER);
        // In B c'è già la stessa preferita con un altro nome, e uno snippet suo.
        ProfileTestHome.fill(b, "s" + UUID.randomUUID());
        new FavoriteQueries(b.config()).put(new FavoriteQueries.Favorite("f-1", "Un altro nome", "", "SELECT 1",
                null));
        ProfileTransfer.Preview p = ProfileTransfer.preview(b, ProfileFile.read(out, null));
        assertEquals(1, p.count(ProfileCategory.FAVORITES, ProfileTransfer.Change.CHANGE));
        assertEquals(0, p.count(ProfileCategory.FAVORITES, ProfileTransfer.Change.ADD));
        assertEquals(1, p.count(ProfileCategory.CONNECTIONS, ProfileTransfer.Change.SAME));
        ProfileTransfer.Result r = ProfileTransfer.apply(b, p, EnumSet.of(ProfileCategory.CONNECTIONS), false);
        assertTrue(r.changed().isEmpty() && r.added().isEmpty());
        assertEquals("Un altro nome", new FavoriteQueries(b.config()).byId("f-1").orElseThrow().name());
        r = ProfileTransfer.apply(b, p, EnumSet.of(ProfileCategory.FAVORITES), false);
        assertEquals(1, r.changed().size());
        assertEquals("Clienti di una città", new FavoriteQueries(b.config()).byId("f-1").orElseThrow().name());
    }

    @Test
    void lImportazioneNonToglieNiente() throws IOException {
        new FavoriteQueries(b.config()).put(new FavoriteQueries.Favorite("f-b", "Solo in B", "", "SELECT 2", null));
        Path out = tmp.resolve("profilo.json");
        ProfileTransfer.export(a, ALL, out, null, ITER);
        ProfileTransfer.apply(b, ProfileTransfer.preview(b, ProfileFile.read(out, null)), ALL, false);
        FavoriteQueries f = new FavoriteQueries(b.config());
        assertTrue(f.byId("f-b").isPresent());
        assertTrue(f.byId("f-1").isPresent());
    }

    @Test
    void unaConnessioneConQueryDAvvioSiImportaSenzaFinchéNonSiConferma() throws IOException {
        ConnectionProfile p = ConnectionProfile.create("Con avvio", "sqlite").withOptions(
                ConnectionOptions.DEFAULTS.withStartup(List.of("PRAGMA foreign_keys = ON"), "", ""));
        ObjectNode doc = ProfileJson.readObject(a.config().resolve("connections.json"));
        ((com.fasterxml.jackson.databind.node.ArrayNode) doc.get("connections")).add(ProfileJson.tree(p));
        ProfileJson.write(a.config().resolve("connections.json"), doc);
        Path out = tmp.resolve("profilo.json");
        ProfileTransfer.export(a, ALL, out, null, ITER);
        ProfileTransfer.Preview pv = ProfileTransfer.preview(b, ProfileFile.read(out, null));
        assertEquals(1, pv.needingReview().size());
        ProfileTransfer.apply(b, pv, EnumSet.of(ProfileCategory.CONNECTIONS), false);
        JsonNode stored = find(ProfileJson.readObject(b.config().resolve("connections.json")), p.id());
        assertFalse(ProfileJson.canonical(stored).contains("PRAGMA"));

        ProfileStores.Dirs c = ProfileTestHome.dirs(tmp.resolve("c"));
        ProfileTransfer.apply(c, ProfileTransfer.preview(c, ProfileFile.read(out, null)),
                EnumSet.of(ProfileCategory.CONNECTIONS), true);
        assertTrue(ProfileJson.canonical(find(ProfileJson.readObject(c.config().resolve("connections.json")), p.id()))
                .contains("PRAGMA foreign_keys = ON"));
    }

    private static JsonNode find(JsonNode doc, String id) {
        for (JsonNode n : doc.path("connections")) {
            if (n.path("id").asText().equals(id)) {
                return n;
            }
        }
        throw new AssertionError("connessione non trovata: " + id);
    }

    // ------------------------------------------------------------------ cifratura

    @Test
    void ilFileCifratoSiLeggeSoloConLaPassphrase() throws IOException {
        char[] pass = passphrase();
        Path out = tmp.resolve("cifrato.json");
        ProfileTransfer.export(a, ALL, out, pass, ITER);
        String text = Files.readString(out);
        assertFalse(text.contains("Negozio"), "il contenuto si legge in chiaro");
        assertFalse(text.contains(new String(pass)), "la passphrase è nel file");
        assertTrue(ProfileFile.encrypted(out));
        assertEquals(ProfileFile.Failure.PASSPHRASE_NEEDED, assertThrows(ProfileFile.ProfileFileException.class,
                () -> ProfileFile.read(out, null)).failure());
        assertEquals(ProfileFile.Failure.WRONG_PASSPHRASE, assertThrows(ProfileFile.ProfileFileException.class,
                () -> ProfileFile.read(out, passphrase())).failure());
        ProfileFile.Document doc = ProfileFile.read(out, pass);
        assertEquals(ProfileStores.readAll(a, ALL).size(), doc.entries().size());
    }

    @Test
    void unFileCifratoAlteratoNonSiApre() throws IOException {
        char[] pass = passphrase();
        Path out = tmp.resolve("cifrato.json");
        ProfileTransfer.export(a, ALL, out, pass, ITER);
        ObjectNode root = ProfileJson.readObject(out);
        String data = root.path("data").asText();
        char[] chars = data.toCharArray();
        int i = chars.length - 5;
        chars[i] = chars[i] == 'A' ? 'B' : 'A';
        root.put("data", new String(chars));
        ProfileJson.write(out, root);
        assertEquals(ProfileFile.Failure.WRONG_PASSPHRASE, assertThrows(ProfileFile.ProfileFileException.class,
                () -> ProfileFile.read(out, pass)).failure());
    }

    // ------------------------------------------------------------------ sincronizzazione

    private SyncEngine engine(ProfileStores.Dirs d, String name) {
        return new SyncEngine(d, folder, name, null, ITER);
    }

    @Test
    void laCartellaPortaIlProfiloDaUnComputerAllAltro() throws IOException {
        SyncEngine.Report first = engine(a, "A").sync(1_000);
        assertTrue(first.machines().isEmpty());
        SyncEngine.Report r = engine(b, "B").sync(2_000);
        assertEquals(List.of("A"), r.machines());
        assertTrue(r.conflicts().isEmpty(), "conflitti: " + r.conflicts());
        Map<String, ProfileItem> from = ProfileStores.readAll(a, ALL);
        Map<String, ProfileItem> to = ProfileStores.readAll(b, ALL);
        for (ProfileItem i : from.values()) {
            assertEquals(i.hash(), to.containsKey(i.id()) ? to.get(i.id()).hash() : null, i.id());
        }
        assertFalse(Files.readString(SyncEngine.ownFile(folder, SyncState.load(b.data()).machine())).contains(secret));
        // Ogni computer scrive solo il suo file.
        try (var s = Files.list(folder)) {
            assertEquals(2, s.count());
        }
        // Un giro in più non cambia niente da nessuna parte.
        assertTrue(engine(a, "A").sync(3_000).applied().isEmpty());
        assertTrue(engine(b, "B").sync(4_000).applied().isEmpty());
    }

    @Test
    void unCambiamentoDaUnaParteArrivaAllAltra() throws IOException {
        engine(a, "A").sync(1_000);
        engine(b, "B").sync(2_000);
        new FavoriteQueries(b.config()).put(new FavoriteQueries.Favorite("f-2", "Nuova in B", "", "SELECT 3", null));
        setTheme(b, "light");
        engine(b, "B").sync(3_000);
        SyncEngine.Report r = engine(a, "A").sync(4_000);
        assertTrue(r.conflicts().isEmpty());
        assertEquals(2, r.applied().size());
        assertTrue(new FavoriteQueries(a.config()).byId("f-2").isPresent());
        assertEquals("light", ProfileJson.readObject(a.config().resolve("settings.json")).path("theme").asText());
        assertTrue(r.categories().containsAll(Set.of(ProfileCategory.FAVORITES, ProfileCategory.PREFERENCES)));
    }

    @Test
    void seCambiaDaEntrambeLePartiVinceIlPiùRecenteEL_altraVersioneResta() throws IOException {
        engine(a, "A").sync(1_000);
        engine(b, "B").sync(2_000);
        // A cambia per primo ma sincronizza dopo: vince B, che ha cambiato più tardi.
        setTheme(a, "light", 4_000);
        setTheme(b, "system", 4_500);
        engine(b, "B").sync(5_000);
        SyncEngine.Report r = engine(a, "A").sync(6_000);
        assertEquals("system", theme(a));
        assertEquals(1, r.newConflicts().size());
        SyncState.Conflict c = r.newConflicts().getFirst();
        assertEquals(SyncState.Kind.BOTH_CHANGED, c.kind());
        assertEquals(SyncState.Side.REMOTE, c.applied());
        assertEquals("light", c.local().asText());
        assertEquals("B", c.remoteMachine());
        // B ha già la versione che ha vinto: niente da fare, niente conflitti.
        SyncEngine.Report rb = engine(b, "B").sync(7_000);
        assertTrue(rb.conflicts().isEmpty() && rb.applied().isEmpty());
        assertEquals("system", theme(b));
        // Il conflitto resta finché A non sceglie.
        assertEquals(1, engine(a, "A").sync(8_000).conflicts().size());

        // A sceglie la sua: resta su A, e B la prende.
        SyncEngine.Report resolved = new SyncEngine(a, folder, "A", null, ITER).resolve(c.id(),
                SyncEngine.Resolution.KEEP_LOCAL);
        assertTrue(resolved.conflicts().isEmpty());
        assertEquals("light", theme(a));
        engine(b, "B").sync(System.currentTimeMillis() + 1_000);
        assertEquals("light", theme(b));
    }

    @Test
    void seCambiaDaEntrambeLePartiEQuiÈPiùRecenteRestaQuesto() throws IOException {
        engine(a, "A").sync(1_000);
        engine(b, "B").sync(2_000);
        setTheme(b, "system", 2_500);
        engine(b, "B").sync(3_000);
        setTheme(a, "light", 3_500);
        SyncEngine.Report r = engine(a, "A").sync(4_000);
        assertEquals("light", theme(a));
        SyncState.Conflict c = r.newConflicts().getFirst();
        assertEquals(SyncState.Side.LOCAL, c.applied());
        assertEquals("system", c.remote().asText());
        // B prende la versione di A, più recente, senza conflitti.
        SyncEngine.Report rb = engine(b, "B").sync(5_000);
        assertEquals("light", theme(b));
        assertTrue(rb.newConflicts().isEmpty());
        // A può prendere l'altra versione dall'elenco, e torna a B.
        new SyncEngine(a, folder, "A", null, ITER).resolve(c.id(), SyncEngine.Resolution.TAKE_REMOTE);
        assertEquals("system", theme(a));
        engine(b, "B").sync(System.currentTimeMillis() + 1_000);
        assertEquals("system", theme(b));
    }

    @Test
    void unElementoToltoAltroveNonSparisceDaSolo() throws IOException {
        engine(a, "A").sync(1_000);
        engine(b, "B").sync(2_000);
        new FavoriteQueries(a.config()).remove("f-1");
        engine(a, "A").sync(3_000);
        SyncEngine.Report r = engine(b, "B").sync(4_000);
        assertTrue(new FavoriteQueries(b.config()).byId("f-1").isPresent(), "tolta senza chiedere");
        assertEquals(1, r.conflicts().size());
        SyncState.Conflict c = r.conflicts().getFirst();
        assertEquals(SyncState.Kind.DELETED_ELSEWHERE, c.kind());
        assertEquals(null, c.remote());
        // Il conflitto resta ai giri successivi finché l'utente non sceglie.
        assertEquals(1, engine(b, "B").sync(5_000).conflicts().size());
        new SyncEngine(b, folder, "B", null, ITER).resolve(c.id(), SyncEngine.Resolution.TAKE_REMOTE);
        assertFalse(new FavoriteQueries(b.config()).byId("f-1").isPresent());
    }

    @Test
    void tenereUnElementoToltoAltroveLoRiporta() throws IOException {
        engine(a, "A").sync(1_000);
        engine(b, "B").sync(2_000);
        new FavoriteQueries(a.config()).remove("f-1");
        engine(a, "A").sync(3_000);
        SyncEngine.Report r = engine(b, "B").sync(4_000);
        new SyncEngine(b, folder, "B", null, ITER).resolve(r.conflicts().getFirst().id(),
                SyncEngine.Resolution.KEEP_LOCAL);
        engine(a, "A").sync(System.currentTimeMillis() + 1_000);
        assertTrue(new FavoriteQueries(a.config()).byId("f-1").isPresent());
    }

    @Test
    void unaConnessioneConComandiNuoviArrivaSoloConConferma() throws IOException {
        engine(a, "A").sync(1_000);
        engine(b, "B").sync(2_000);
        ObjectNode doc = ProfileJson.readObject(a.config().resolve("connections.json"));
        ConnectionProfile p = ProfileJson.convert(doc.get("connections").get(0), ConnectionProfile.class);
        ConnectionProfile risky = p.withOptions(p.options().withStartup(List.of("SET search_path = x"), "", ""));
        ((com.fasterxml.jackson.databind.node.ArrayNode) doc.get("connections")).set(0, ProfileJson.tree(risky));
        ProfileJson.write(a.config().resolve("connections.json"), doc);
        engine(a, "A").sync(3_000);
        SyncEngine.Report r = engine(b, "B").sync(4_000);
        assertEquals(SyncState.Kind.REVIEW, r.conflicts().getFirst().kind());
        assertFalse(Files.readString(b.config().resolve("connections.json")).contains("search_path"));
        new SyncEngine(b, folder, "B", null, ITER).resolve(r.conflicts().getFirst().id(),
                SyncEngine.Resolution.TAKE_REMOTE);
        assertTrue(Files.readString(b.config().resolve("connections.json")).contains("search_path"));
    }

    @Test
    void conLaCartellaCifrataServeLaStessaPassphrase() throws IOException {
        char[] pass = passphrase();
        new SyncEngine(a, folder, "A", pass, ITER).sync(1_000);
        String text;
        try (var s = Files.list(folder)) {
            text = Files.readString(s.findFirst().orElseThrow());
        }
        assertFalse(text.contains("Negozio"));
        SyncEngine.Report wrong = new SyncEngine(b, folder, "B", passphrase(), ITER).sync(2_000);
        assertTrue(wrong.applied().isEmpty());
        assertEquals(1, wrong.problems().size());
        SyncEngine.Report right = new SyncEngine(b, folder, "B", pass, ITER).sync(3_000);
        assertTrue(right.problems().isEmpty(), right.problems().toString());
        assertFalse(right.applied().isEmpty());
    }

    @Test
    void leImprontaNonDipendonoDallOrdineDeiCampi() throws IOException {
        JsonNode x = ProfileJson.MAPPER.readTree("{\"a\":1,\"b\":[1,2],\"c\":{\"y\":1.0,\"x\":\"t\"}}");
        JsonNode y = ProfileJson.MAPPER.readTree("{\"c\":{\"x\":\"t\",\"y\":1},\"b\":[1,2],\"a\":1}");
        assertEquals(ProfileJson.hash(x), ProfileJson.hash(y));
        assertNotEquals(ProfileJson.hash(x), ProfileJson.hash(new TextNode("x")));
    }

    private static void setTheme(ProfileStores.Dirs d, String theme) throws IOException {
        ObjectNode s = ProfileJson.readObject(d.config().resolve("settings.json"));
        s.put("theme", theme);
        ProfileJson.write(d.config().resolve("settings.json"), s);
    }

    /** Cambia il tema e dà al file l'ora data, per decidere chi ha cambiato per ultimo. */
    private static void setTheme(ProfileStores.Dirs d, String theme, long when) throws IOException {
        setTheme(d, theme);
        Files.setLastModifiedTime(d.config().resolve("settings.json"),
                java.nio.file.attribute.FileTime.fromMillis(when));
    }

    private static String theme(ProfileStores.Dirs d) throws IOException {
        return ProfileJson.readObject(d.config().resolve("settings.json")).path("theme").asText();
    }
}
