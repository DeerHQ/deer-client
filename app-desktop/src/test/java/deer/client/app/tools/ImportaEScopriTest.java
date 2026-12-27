package deer.client.app.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.connections.ConnectionImport;
import deer.client.connections.importers.DataGripFormat;
import deer.client.connections.importers.DbeaverFormat;
import deer.client.connections.importers.ForeignConnections;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Explanation;
import deer.client.core.Secret;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.ImportedConnection;
import deer.client.engine.discovery.Proposal;
import deer.client.sql.SqlFlavor;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** La logica delle finestre di importazione da altri strumenti, di scelta del driver e di ricerca locale. */
class ImportaEScopriTest {
    @TempDir
    Path dir;

    private record Fake(String id, String displayName, int defaultPort) implements DatabasePlugin {
        @Override
        public boolean fileBased() {
            return defaultPort == 0;
        }

        @Override
        public SqlFlavor flavor() {
            return SqlFlavor.STANDARD;
        }

        @Override
        public DriverSource driverSource() {
            return new DriverSource.Bundled("esempio.Driver");
        }

        @Override
        public String jdbcUrl(ConnectionProfile profile) {
            return "";
        }

        @Override
        public List<String> knownNames() {
            return List.of(id);
        }
    }

    private final Fake alfa = new Fake("alfa", "Zeta Alfa", 6000);
    private final Fake beta = new Fake("beta", "Beta", 0);

    private static ConnectionProfile profile(String driver, String host, int port, String db) {
        return new ConnectionProfile("id-" + host + port + db, "p", driver, host, port, db, "u", "", Map.of(),
                Environment.DEV, "", false, true, false);
    }

    @Test
    void conUnSoloDriverNonSiChiedeNienteEConPiuSiOrdinanoPerNome() {
        assertEquals(alfa, DriverChooserDialog.withoutAsking(List.of(alfa, alfa)).orElseThrow());
        assertTrue(DriverChooserDialog.withoutAsking(List.of()).isEmpty());
        assertTrue(DriverChooserDialog.withoutAsking(List.of(alfa, beta)).isEmpty());
        assertEquals(List.of(beta, alfa), DriverChooserDialog.ordered(List.of(alfa, beta, alfa)));
    }

    @Test
    void ilFileDiDataGripSiLeggeConIlFileLocaleAccanto() throws IOException {
        Files.writeString(dir.resolve("dataSources.xml"), """
                <project><component name="DataSourceManagerImpl">
                <data-source name="Uno" uuid="u1"><driver-ref>alfa</driver-ref>
                <jdbc-url>jdbc:alfa://h.esempio.test:6000/uno</jdbc-url></data-source>
                </component></project>""");
        Files.writeString(dir.resolve(DataGripFormat.LOCAL_FILE), """
                <project><component name="dataSourceStorageLocal">
                <data-source name="Uno" uuid="u1"><user-name>lettore</user-name></data-source>
                </component></project>""");
        List<ImportedConnection> read = ImportFromToolDialog.read(new DataGripFormat(),
                dir.resolve("dataSources.xml"));
        assertEquals("lettore", read.getFirst().user());
        assertThrows(IOException.class, () -> ImportFromToolDialog.read(new DbeaverFormat(),
                dir.resolve("non-esiste.json")));
    }

    @Test
    void leConnessioniLetteSuperanoLoStessoEsameDiUnFileDiConnessioni() {
        ImportedConnection c = new ImportedConnection("Ordini", "", "alfa", "", 0, "", "u",
                "jdbc:alfa://h.esempio.test:6000/ordini", Map.of("applicationName", "x"), "", null,
                List.of(DbeaverFormat.PASSWORD_NOTE), null);
        ForeignConnections.Result r = ForeignConnections.convert(List.of(c), List.of(alfa, beta), (x, y) -> {
            throw new AssertionError("un solo candidato: nessuna domanda");
        });
        List<ConnectionImport.Candidate> candidates = ConnectionImport.inspect(
                r.converted().stream().map(ForeignConnections.Converted::profile).toList(), id -> true);
        List<ConnectionImport.Candidate> asked = new ArrayList<>();
        ConnectionImportDialog.Review review = ConnectionImportDialog.review(candidates, cand -> {
            asked.add(cand);
            return ConnectionImportDialog.Choice.STRIP;
        });
        assertEquals(1, asked.size(), "l'URL scritto a mano e le proprietà si confermano");
        ConnectionProfile p = review.chosen().getFirst();
        assertEquals("", p.customUrl());
        assertEquals("h.esempio.test", p.host());
        assertEquals(6000, p.port());
        assertEquals("ordini", p.database());
        assertEquals(1, review.stripped());
    }

    @Test
    void unProfiloRifiutatoDallEsameRestaFuoriConUnaNota() {
        ConnectionProfile bad = new ConnectionProfile("x", "Ssh a metà", "alfa", "h", 0, "", "", "", Map.of(),
                Environment.DEV, "", false, true, false, ConnectionOptions.DEFAULTS.withSsh(
                        new deer.client.core.SshSettings(true, "", 0, "", null, "", false)));
        ConnectionImportDialog.Review review = ConnectionImportDialog.review(
                ConnectionImport.inspect(List.of(bad), id -> true), c -> ConnectionImportDialog.Choice.KEEP);
        assertTrue(review.chosen().isEmpty());
        assertEquals(1, review.notes().size());
    }

    @Test
    void unaNotaComuneAMolteConnessioniSiScriveUnaVolta() {
        List<ForeignConnections.Converted> many = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ImportedConnection c = new ImportedConnection("c" + i, "alfa", "", "h", 1, "d", "u", "", Map.of(), "",
                    null, i == 0 ? List.of(nota("comune"), nota("solo mia")) : List.of(nota("comune")), null);
            many.add(new ForeignConnections.Converted(c, ForeignConnections.toProfile(c, alfa, new ArrayList<>()),
                    c.notes()));
        }
        List<String> notes = ImportFromToolDialog.collapseNotes(many);
        assertEquals(2, notes.size(), notes.toString());
        assertTrue(notes.getFirst().contains("comune") && notes.getFirst().contains("5"));
        assertEquals("c0: solo mia", notes.get(1));
    }

    @Test
    void ilFormatoDiDbeaverDiceCheLePasswordNonSiImportano() {
        assertFalse(ImportFromToolDialog.hintFor(new DbeaverFormat()).isBlank());
        assertFalse(ImportFromToolDialog.hintFor(new DbeaverFormat())
                .equals(ImportFromToolDialog.hintFor(new DataGripFormat())));
    }

    @Test
    void unaVoceDiPasswordSenzaNomeRiceveUnNomeLeggibile() {
        ImportedConnection e = new ImportedConnection("", "alfa", "", "h", 6000, "d", "u", "", Map.of(), "", null,
                List.of(), Secret.of("finta"));
        assertEquals("u@h/d", ImportFromToolDialog.named(e).name());
    }

    @Test
    void unDatabaseGiaConfiguratoSiRiconosceAncheConUnAltroIndirizzoLocale() {
        Proposal locale = new Proposal("x", List.of(alfa), "127.0.0.1", 6000, "", "", "", Proposal.Origin.PORT, "",
                null);
        assertTrue(DiscoveryDialog.alreadyKnown(locale, List.of(profile("alfa", "localhost", 0, "qualsiasi"))));
        assertFalse(DiscoveryDialog.alreadyKnown(locale, List.of(profile("alfa", "localhost", 6001, ""))));
        assertFalse(DiscoveryDialog.alreadyKnown(locale, List.of(profile("beta", "localhost", 6000, ""))));
        Path f = dir.resolve("x.db");
        Proposal file = new Proposal("x", List.of(beta), "", 0, f.toString(), "", "", Proposal.Origin.FILE, "", null);
        assertTrue(DiscoveryDialog.alreadyKnown(file, List.of(profile("beta", "", 0, f.toString()))));
        assertEquals("[::1]:6000/d", DiscoveryDialog.address(new Proposal("x", List.of(alfa), "::1", 6000, "d", "",
                "", Proposal.Origin.ENV, "", null)));
        assertEquals("Zeta Alfa / Beta", DiscoveryDialog.drivers(new Proposal("x", List.of(alfa, beta), "h", 1, "",
                "", "", Proposal.Origin.FILE, "", null)));
    }

    @Test
    void salvarePasswordAccendeSalvaPasswordNelProfilo() {
        ConnectionProfile p = profile("alfa", "h", 1, "d");
        assertFalse(p.savePassword());
        ConnectionProfile q = FoundPasswords.withSavePassword(p);
        assertTrue(q.savePassword());
        assertEquals(p.id(), q.id());
    }

    /** Una nota senza chiave nei testi: resta il suo italiano. */
    private enum Libera implements Explanation.Code {
        TESTO;

        @Override
        public String italian() {
            return "{0}";
        }

        @Override
        public String group() {
            return "prova";
        }
    }

    private static Explanation nota(String testo) {
        return Explanation.of(Libera.TESTO, testo);
    }
}
