package deer.client.app.privacy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnInfo;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MaskingTest {
    @TempDir
    Path dir;

    private final ConnectionProfile profile = ConnectionProfile.create("Negozio", "sqlite");

    @AfterEach
    void pulisci() {
        Masking.setForTests(Map.of());
        Presentation.set(false);
    }

    @Test
    void iModelliValgonoPerColonnaOPerTabellaEColonna() {
        assertTrue(Masking.matches("*email*", "clienti", "EMAIL_privata"));
        assertTrue(Masking.matches("clienti.codice_fiscale", "public.clienti", "codice_fiscale"));
        assertFalse(Masking.matches("clienti.codice_fiscale", "ordini", "codice_fiscale"));
        assertFalse(Masking.matches("clienti.codice_fiscale", "", "codice_fiscale"));
        assertTrue(Masking.matches("c?ienti.*", "clienti", "nome"));
        assertFalse(Masking.matches("*email*", "clienti", "nome"));
    }

    @Test
    void leColonneSegnateSiVedonoComePuntiENullRestaNull() {
        Masking.setForTests(Map.of(profile.id(), List.of("*email*")));
        List<ColumnInfo> cols = List.of(new ColumnInfo("nome", "TEXT", 12, "clienti"),
                new ColumnInfo("email", "TEXT", 12, "clienti"));
        List<List<Object>> rows = Masking.rows(profile, cols, List.of(List.of("Ada", "ada@example.invalid"),
                java.util.Arrays.asList("Bob", null)));
        assertEquals(List.of("Ada", Masking.MASK), rows.get(0));
        assertEquals(java.util.Arrays.asList("Bob", null), rows.get(1));
        assertEquals("Ada", Masking.apply(profile, "clienti", "nome", "Ada"));
        assertTrue(Masking.active(profile));
        assertTrue(Masking.anySensitive(profile, cols));
        assertFalse(Masking.active(null));
    }

    @Test
    void senzaColonneSensibiliLeRigheRestanoLeStesseSenzaCopia() {
        List<ColumnInfo> cols = List.of(new ColumnInfo("nome", "TEXT", 12, "clienti"),
                new ColumnInfo("citta", "TEXT", 12, "clienti"));
        List<List<Object>> rows = List.of(List.of("Ada", "Roma"), List.of("Bob", "Pisa"));
        // Nessuna regola: la griglia riceve la lista letta, non una copia.
        assertSame(rows, Masking.rows(profile, cols, rows));
        assertSame(rows, Masking.rows(null, cols, rows));
        // Regole che non valgono per nessuna colonna del risultato: lo stesso.
        Masking.setForTests(Map.of(profile.id(), List.of("*email*", "ordini.nome")));
        assertSame(rows, Masking.rows(profile, cols, rows));
    }

    @Test
    void conUnaRegolaSiCopianoSoloLeRigheDellaPaginaEIValoriNonSiDuplicano() {
        Masking.setForTests(Map.of(profile.id(), List.of("*email*")));
        List<ColumnInfo> cols = List.of(new ColumnInfo("nome", "TEXT", 12, "clienti"),
                new ColumnInfo("email", "TEXT", 12, "clienti"));
        String name = new String("Ada");
        List<Object> read = java.util.Arrays.asList(name, "ada@example.invalid");
        List<List<Object>> page = List.of(read, java.util.Arrays.asList("Bob", null));
        List<List<Object>> masked = Masking.rows(profile, cols, page);
        // Tante righe quante la pagina, non quelle già mostrate: la griglia le aggiunge in fondo.
        assertEquals(2, masked.size());
        assertNotSame(read, masked.getFirst());
        // Il valore di una colonna non sensibile è lo stesso oggetto, non una copia.
        assertSame(name, masked.getFirst().getFirst());
        assertEquals(Masking.MASK, masked.getFirst().get(1));
        // Le righe lette non cambiano: chi le ha (il risultato salvato, l'export) decide per conto suo.
        assertEquals("ada@example.invalid", read.get(1));
    }

    @Test
    void inPresentazioneSiMascheranoAncheLeColonneSensibiliComuni() {
        List<ColumnInfo> cols = List.of(new ColumnInfo("iban", "TEXT", 12, "conti"));
        assertEquals("IT00", Masking.rows(profile, cols, List.of(List.of("IT00"))).getFirst().getFirst());
        Presentation.set(true);
        assertEquals(Masking.MASK, Masking.rows(profile, cols, List.of(List.of("IT00"))).getFirst().getFirst());
    }

    @Test
    void iSuggerimentiVengonoDaiNomiDelleColonneSenzaQuelliGiaCoperti() {
        List<String> s = Masking.suggest(List.of("clienti.email", "clienti.nome", "conti.IBAN", "utenti.email"),
                List.of("utenti.*"));
        assertEquals(List.of("clienti.email", "conti.iban"), s);
    }

    @Test
    void leRegoleSiSalvanoNeiDatiESiRileggono() throws IOException {
        Masking.init(dir);
        Masking.setPatterns(profile.id(), List.of(" *email* ", "", "*email*", "clienti.cf"));
        assertEquals(List.of("*email*", "clienti.cf"), Masking.patterns(profile.id()));
        assertTrue(Files.exists(dir.resolve("masking.json")));
        Masking.setForTests(Map.of());
        Masking.init(dir);
        assertEquals(List.of("*email*", "clienti.cf"), Masking.patterns(profile.id()));
    }

    @Test
    void laPresentazioneNascondeHostUtentiCartellaEPercorsi() {
        String text = "Connesso a db.interno.example come mario_rossi, file /Users/qualcuno/dati/negozio.db";
        String clean = Presentation.scrub(text, List.of("db.interno.example", "mario_rossi", "ab"), "/Users/qualcuno");
        assertFalse(clean.contains("db.interno.example"));
        assertFalse(clean.contains("mario_rossi"));
        assertFalse(clean.contains("/Users/qualcuno"));
        assertFalse(clean.contains("negozio.db"));
        assertTrue(clean.startsWith("Connesso a " + Presentation.HIDDEN));
        assertEquals("Negozio", Presentation.scrub("Negozio"));
    }

    @Test
    void leRigheDiUnaQueryQualunqueEsconoMascherateAncheSenzaTabella() {
        // Il server MCP non sa da che tabella viene una colonna: vale il solo nome.
        Masking.setForTests(Map.of(profile.id(), List.of("clienti.codice_fiscale")));
        assertTrue(Masking.isSensitiveAnyTable(profile, "CODICE_FISCALE"));
        assertFalse(Masking.isSensitiveAnyTable(profile, "nome"));
        var read = new deer.client.engine.TextRows(List.of("nome", "codice_fiscale"),
                List.of(List.of("Ada", "XYZ")));
        assertEquals(List.of("Ada", Masking.MASK), Masking.queryRows(profile, read).rows().getFirst());
        var plain = new deer.client.engine.TextRows(List.of("nome"), List.of(List.of("Ada")));
        assertTrue(Masking.queryRows(profile, plain) == plain);
    }

    /** Un alias o un'espressione non portano fuori una colonna sensibile. */
    @Test
    void unAliasNonTogliePiuLaMaschera() {
        Masking.setForTests(Map.of(profile.id(), List.of("clienti.email")));
        java.util.function.BiFunction<String, List<String>, List<String>> run = (sql, cols) -> Masking.queryRows(
                profile, sql, new deer.client.engine.TextRows(cols, List.of(cols.stream().map(c -> "v-" + c).toList())))
                .rows().getFirst();
        String m = Masking.MASK;
        assertEquals(List.of("v-id", m), run.apply("SELECT id, email AS e FROM clienti", List.of("id", "e")));
        assertEquals(List.of(m), run.apply("SELECT lower(email) FROM clienti", List.of("lower")));
        assertEquals(List.of(m), run.apply("SELECT email || '' FROM clienti", List.of("?column?")));
        // Due colonne «nome», una delle quali è l'email: tutte e due mascherate.
        assertEquals(List.of(m, m), run.apply("SELECT c.email AS nome, c.nome FROM clienti c",
                List.of("nome", "nome")));
        assertEquals(List.of("v-id", "v-nome", m), run.apply("SELECT id, c.nome, \"email\" FROM clienti c",
                List.of("id", "nome", "email")));
        // Senza colonne sensibili nominate resta la regola dell'etichetta.
        assertEquals(List.of("v-id", "v-x"), run.apply("SELECT id, upper(nome) AS x FROM clienti", List.of("id", "x")));
    }

    @Test
    void laCopiaELExportDiUnaTabellaSaltanoOMascheranoLeColonneSensibili() {
        Masking.setForTests(Map.of(profile.id(), List.of("clienti.email")));
        // Senza tabella d'origine nel risultato vale la tabella esportata.
        List<ColumnInfo> cols = List.of(new ColumnInfo("nome", "TEXT", 12, ""),
                new ColumnInfo("email", "TEXT", 12, ""));
        boolean[] mask = Masking.mask(profile, "main.clienti", cols);
        assertEquals(List.of("Ada", Masking.MASK), Masking.masked(mask, List.of("Ada", "a@example.invalid")));
        assertEquals(java.util.Set.of("email"), Masking.sensitiveColumns(profile, "main.clienti",
                List.of("nome", "email")));
        assertTrue(Masking.sensitiveColumns(profile, "ordini", List.of("email")).isEmpty());
    }

    @Test
    void laTabellaDOrigineServeSoloSeUnaRegolaLaNomina() {
        // Senza regole, o con regole sul solo nome della colonna, la prima pagina non la aspetta.
        assertFalse(Masking.needsSourceTable(profile));
        assertFalse(Masking.needsSourceTable(null));
        Masking.setForTests(Map.of(profile.id(), List.of("*email*", "iban")));
        assertFalse(Masking.needsSourceTable(profile));
        Masking.setForTests(Map.of(profile.id(), List.of("*email*", "clienti.codice_fiscale")));
        assertTrue(Masking.needsSourceTable(profile));
        Masking.setForTests(Map.of(profile.id(), List.of("ordini.*")));
        assertTrue(Masking.needsSourceTable(profile));
        // Le regole di un'altra connessione non contano.
        assertFalse(Masking.needsSourceTable(ConnectionProfile.create("Altro", "sqlite")));
    }

    @Test
    void laPresentazioneNonHaBisognoDellaTabellaDOrigine() {
        // Se un modello comune nominasse una tabella, la presentazione dovrebbe aspettare la tabella d'origine.
        assertTrue(Masking.SENSITIVE_PATTERNS.stream().noneMatch(p -> p.contains(".")));
        Presentation.set(true);
        assertFalse(Masking.needsSourceTable(profile));
        // E maschera anche una colonna di cui la tabella non è ancora nota.
        List<ColumnInfo> cols = List.of(new ColumnInfo("email", "text", 12));
        assertEquals(Masking.MASK, Masking.rows(profile, cols, List.of(List.of("a@example.org"))).getFirst()
                .getFirst());
    }

    @Test
    void unaRegolaPerTabellaMascheraSoloConLaTabellaDOrigineGiusta() {
        Masking.setForTests(Map.of(profile.id(), List.of("clienti.email")));
        List<List<Object>> rows = List.of(List.of(1, "a@example.org"));
        // Con la tabella d'origine, anche con lo schema davanti, la colonna è mascherata.
        for (String table : List.of("clienti", "public.clienti", "CLIENTI")) {
            List<ColumnInfo> cols = List.of(new ColumnInfo("id", "int4", 4, table),
                    new ColumnInfo("email", "text", 12, table));
            assertEquals(List.of(1, Masking.MASK), Masking.rows(profile, cols, rows).getFirst(), table);
        }
        // Un'altra tabella, o nessuna: la regola non vale. Per questo chi ha una regola così
        // aspetta la tabella d'origine prima di mostrare le righe (needsSourceTable).
        for (String table : List.of("fornitori", "")) {
            List<ColumnInfo> cols = List.of(new ColumnInfo("id", "int4", 4, table),
                    new ColumnInfo("email", "text", 12, table));
            assertEquals(List.of(1, "a@example.org"), Masking.rows(profile, cols, rows).getFirst(), table);
        }
        assertTrue(Masking.needsSourceTable(profile));
    }

    @Test
    void laMascheraPerRigaDellExportCopreLeStesseColonne() {
        Masking.setForTests(Map.of(profile.id(), List.of("clienti.email")));
        List<ColumnInfo> cols = List.of(new ColumnInfo("id", "int4", 4, "clienti"),
                new ColumnInfo("email", "text", 12, "clienti"));
        var mask = Masking.rowMask(profile, cols);
        assertEquals(List.of(1, Masking.MASK), mask.apply(List.of(1, "a@example.org")));
        assertEquals(java.util.Arrays.asList(2, null), mask.apply(java.util.Arrays.asList(2, null)));
        List<Object> row = List.of(3, "b@example.org");
        assertEquals(row, Masking.rowMask(profile, List.of(new ColumnInfo("id", "int4", 4, "fornitori"),
                new ColumnInfo("email", "text", 12, "fornitori"))).apply(row));
    }
}
