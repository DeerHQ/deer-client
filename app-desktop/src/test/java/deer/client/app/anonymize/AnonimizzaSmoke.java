package deer.client.app.anonymize;

import deer.client.analysis.anonymize.MaskStrategy;
import deer.client.analysis.keys.VirtualKey;
import deer.client.analysis.keys.VirtualKeyStore;
import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.privacy.Masking;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il modo «anonimizza» di {@code UiSmoke}: un database d'esempio con dati
 * personali (inventati), regole di mascheramento e una chiave virtuale
 * sull'email; dalla finestra «Copia anonimizzata…» l'anteprima dei clienti
 * di Milano con le righe figlie, una prima copia annullata alla conferma
 * (nessun file creato), poi la copia confermata in un file locale. Poi
 * controlla nel file che nessun valore originale sia nelle colonne
 * sensibili, che tutte le chiavi esterne (anche la virtuale) trovino la riga
 * puntata e che l'origine non sia cambiata. Salva tre screenshot: anteprima,
 * conferma e resoconto.
 */
public final class AnonimizzaSmoke {
    private static final String[] FIRST = {"Marco", "Giulia", "Luca", "Sara", "Paolo", "Anna", "Matteo", "Chiara"};
    private static final String[] LAST = {"Bianchi", "Verdi", "Ferrari", "Russo", "Romano", "Colombo", "Ricci"};
    private static final String[] CITY = {"Milano", "Roma", "Torino"};
    private static final Map<String, List<String>> SENSITIVE = Map.of(
            "clienti", List.of("nome", "cognome", "email", "telefono", "iban", "codice_fiscale", "data_nascita"),
            "contatti", List.of("email_cliente"));

    private final AppContext app;
    private final String base;
    private final Consumer<Boolean> finish;
    private final BiConsumer<Stage, String> snapshot;
    private final List<String> failures = new ArrayList<>();
    private Path work;
    private Path sourceDb;
    private Path copyDb;
    private String sourceHash;
    private ConnectionProfile source;
    private AnonymizeDialog dialog;

    public AnonimizzaSmoke(AppContext app, String png, Consumer<Boolean> finish,
            BiConsumer<Stage, String> snapshot) {
        this.app = app;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
        this.finish = finish;
        this.snapshot = snapshot;
    }

    public void run() {
        try {
            String home = System.getenv("DEER_CLIENT_HOME");
            work = home == null ? Files.createTempDirectory("deer-anonimizza") : Files.createDirectories(Path.of(home,
                    "anonimizza"));
            sourceDb = work.resolve("anagrafica.db");
            copyDb = work.resolve("copia-anonima.db");
            Files.deleteIfExists(sourceDb);
            Files.deleteIfExists(copyDb);
            sample(sourceDb);
            sourceHash = hash(sourceDb);
            source = new ConnectionProfile("smoke-anagrafica", "Anagrafica (SQLite)", "sqlite", "", 0,
                    sourceDb.toString(), "", "", Map.of(), Environment.PROD, "Prove", false, true, false);
            app.connections().save(source);
            // Una connessione in sola lettura: non deve comparire tra le destinazioni.
            app.connections().save(new ConnectionProfile("smoke-solalettura", "Sola lettura (SQLite)", "sqlite", "",
                    0, work.resolve("sola-lettura.db").toString(), "", "", Map.of(), Environment.DEV, "Prove", true,
                    true, false));
            Masking.setPatterns(source.id(), List.of("*email*", "*telefono*", "*iban*", "*codice_fiscale*",
                    "*nascita*"));
            VirtualKeyStore.open(app.platform().directories().data()).add(source.id(), new VirtualKey(null,
                    "contatti", List.of("email_cliente"), null, "clienti", List.of("email")));
        } catch (Exception e) {
            fail("preparazione: " + e);
            end();
            return;
        }
        dialog = AnonymizeDialog.show(app, source, new MetaNode(MetaKind.TABLE, "clienti", null, null, null, null, "",
                false));
        check(dialog.targets.getItems().stream().noneMatch(p -> p.readOnly() || p.id().equals(source.id())),
                "destinazioni con l'origine o una connessione in sola lettura: " + dialog.targets.getItems());
        dialog.filter.setText("citta = 'Milano'");
        dialog.children.setSelected(true);
        dialog.depth.getValueFactory().setValue(2);
        dialog.preview();
        waitFor(() -> !dialog.tables.getItems().isEmpty() || dialog.status.getText().startsWith("✗"), 200,
                this::afterPreview);
    }

    private void afterPreview() {
        System.out.println("SMOKE anonimizza anteprima: " + dialog.status.getText());
        check(dialog.tables.getItems().size() == 6, "tabelle nell'anteprima: " + dialog.tables.getItems());
        var masked = dialog.columns.getItems().stream().filter(r -> r.choice.masks()).map(r -> r.id.toString())
                .toList();
        for (var e : SENSITIVE.entrySet()) {
            for (String c : e.getValue()) {
                check(masked.contains(e.getKey() + "." + c), "colonna sensibile non mascherata: " + e.getKey() + "."
                        + c);
            }
        }
        check(dialog.columns.getItems().stream().anyMatch(r -> r.id.toString().equals("contatti.email_cliente")
                && r.choice == MaskStrategy.EMAIL), "email_cliente non come email");
        totals();
        later(0.5, () -> {
            snapshot.accept(dialog.stage(), base + "-anonimizza-anteprima.png");
            dialog.toFile.setSelected(true);
            DatabasePlugin sqlite = dialog.formats.getItems().stream().filter(p -> p.id().equals("sqlite"))
                    .findFirst().orElse(null);
            check(sqlite != null, "formato di file SQLite mancante");
            dialog.formats.setValue(sqlite);
            dialog.path.setText(copyDb.toString());
            // Prima volta: si annulla alla conferma e non si scrive nulla.
            answer(false, null, () -> {
                waitFor(() -> dialog.status.getText().equals(I18n.t("anonymize.notConfirmed")), 100, () -> {
                    check(!Files.exists(copyDb), "il file c'è già senza conferma: " + copyDb);
                    answer(true, base + "-anonimizza-conferma.png", () -> waitFor(() -> !dialog.report.getText()
                            .isEmpty() || dialog.status.getText().startsWith("✗"), 300, this::afterCopy));
                });
            });
        });
    }

    /** Una scelta diversa cambia subito il numero di colonne mascherate accanto all'anteprima. */
    private void totals() {
        String before = dialog.status.getText();
        AnonymizeDialog.ColumnRow name = dialog.columns.getItems().stream().filter(r -> r.id.toString().equals(
                "clienti.nome")).findFirst().orElseThrow();
        MaskStrategy proposed = name.choice;
        dialog.choose(name, MaskStrategy.CLEAR);
        long masked = dialog.columns.getItems().stream().filter(r -> r.choice.masks()).count();
        long rows = dialog.tables.getItems().stream().mapToLong(AnonymizeDialog.TableRow::rows).sum();
        String expected = I18n.t("anonymize.previewDone", dialog.tables.getItems().size(), rows, masked);
        check(dialog.status.getText().equals(expected), "totali dopo una scelta: " + dialog.status.getText());
        dialog.choose(name, proposed);
        check(dialog.status.getText().equals(before), "totali dopo il ripristino: " + dialog.status.getText());
    }

    /** Apre la conferma della copia e risponde; salva lo screenshot se chiesto. */
    private void answer(boolean ok, String png, Runnable then) {
        java.util.Set<Window> before = new HashSet<>(Window.getWindows());
        Platform.runLater(dialog::askAndCopy);
        waitFor(() -> Window.getWindows().stream().anyMatch(w -> !before.contains(w) && w.isShowing()
                && w.getScene() != null && w.getScene().getRoot() instanceof DialogPane), 200, () -> later(0.5,
                        () -> {
                            for (Window w : List.copyOf(Window.getWindows())) {
                                if (!before.contains(w) && w.getScene() != null
                                        && w.getScene().getRoot() instanceof DialogPane pane) {
                                    check(!Files.exists(copyDb), "il file c'è già durante la conferma");
                                    if (png != null && w instanceof Stage s) {
                                        snapshot.accept(s, png);
                                    }
                                    String text = ((javafx.scene.control.TextArea) pane.getContent()).getText();
                                    check(text.contains("CREATE TABLE"), "conferma senza il SQL: " + text);
                                    System.out.println("SMOKE anonimizza conferma: " + pane.getHeaderText());
                                    ButtonType button = pane.getButtonTypes().stream().filter(b -> ok
                                            ? b.getButtonData() == javafx.scene.control.ButtonBar.ButtonData.OK_DONE
                                            : b == ButtonType.CANCEL).findFirst().orElseThrow();
                                    ((Button) pane.lookupButton(button)).fire();
                                }
                            }
                            then.run();
                        }));
    }

    private void afterCopy() {
        System.out.println("SMOKE anonimizza: " + dialog.status.getText());
        System.out.println("SMOKE anonimizza resoconto:\n" + dialog.report.getText());
        later(0.5, () -> {
            snapshot.accept(dialog.stage(), base + "-anonimizza-resoconto.png");
            try {
                verify();
            } catch (Exception e) {
                fail("verifica: " + e);
            }
            dialog.stage().close();
            end();
        });
    }

    private void verify() throws Exception {
        check(sourceHash.equals(hash(sourceDb)), "l'origine è cambiata");
        try (Connection s = DriverManager.getConnection("jdbc:sqlite:" + sourceDb);
                Connection t = DriverManager.getConnection("jdbc:sqlite:" + copyDb)) {
            int checked = 0;
            for (var e : SENSITIVE.entrySet()) {
                for (String col : e.getValue()) {
                    Set<String> originals = new HashSet<>(list(s, "SELECT " + col + " FROM " + e.getKey()));
                    List<String> copied = list(t, "SELECT " + col + " FROM " + e.getKey());
                    check(!copied.isEmpty(), "nessun valore in " + e.getKey() + "." + col);
                    for (String v : copied) {
                        checked++;
                        check(!originals.contains(v), "valore originale in " + e.getKey() + "." + col + ": " + v);
                    }
                }
            }
            String[][] fks = {{"ordini", "cliente_id", "clienti", "id"}, {"righe", "ordine_id", "ordini", "id"},
                {"righe", "prodotto_id", "prodotti", "id"}, {"referenze", "cliente_id", "clienti", "id"},
                {"referenze", "presentato_da", "clienti", "id"}, {"contatti", "email_cliente", "clienti", "email"}};
            for (String[] fk : fks) {
                List<String> missing = list(t, "SELECT " + fk[1] + " FROM " + fk[0] + " WHERE " + fk[1]
                        + " IS NOT NULL AND " + fk[1] + " NOT IN (SELECT " + fk[3] + " FROM " + fk[2] + ")");
                check(missing.isEmpty(), fk[0] + "." + fk[1] + " senza riga puntata: " + missing);
            }
            List<String> sample = list(t, "SELECT nome || ' ' || cognome || ' <' || email || '> ' || iban FROM clienti "
                    + "LIMIT 3");
            System.out.println("SMOKE anonimizza: valori sensibili controllati=" + checked + " chiavi esterne="
                    + fks.length + " esempio=" + sample);
            System.out.println("SMOKE anonimizza: righe copiate clienti=" + list(t, "SELECT COUNT(*) FROM clienti")
                    + " ordini=" + list(t, "SELECT COUNT(*) FROM ordini") + " contatti=" + list(t,
                            "SELECT COUNT(*) FROM contatti"));
        }
    }

    // ------------------------------------------------------------- aiuti

    /** Lo stesso database d'esempio dei test del modulo analysis, con nomi e numeri inventati. */
    private static void sample(Path db) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE prodotti (id INTEGER PRIMARY KEY, nome_prodotto TEXT, prezzo REAL)");
            st.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT, cognome TEXT, email TEXT UNIQUE, "
                    + "telefono TEXT, iban TEXT, codice_fiscale TEXT, data_nascita TEXT, citta TEXT)");
            st.execute("CREATE TABLE ordini (id INTEGER PRIMARY KEY, cliente_id INTEGER REFERENCES clienti(id), "
                    + "creato TEXT, totale REAL)");
            st.execute("CREATE TABLE righe (ordine_id INTEGER REFERENCES ordini(id), riga INTEGER, "
                    + "prodotto_id INTEGER REFERENCES prodotti(id), qta INTEGER, PRIMARY KEY (ordine_id, riga))");
            st.execute("CREATE TABLE referenze (id INTEGER PRIMARY KEY, cliente_id INTEGER REFERENCES clienti(id), "
                    + "presentato_da INTEGER REFERENCES clienti(id))");
            st.execute("CREATE TABLE contatti (id INTEGER PRIMARY KEY, email_cliente TEXT, nota TEXT)");
            for (int i = 1; i <= 10; i++) {
                st.execute("INSERT INTO prodotti VALUES (" + i + ", 'Prodotto " + i + "', " + (i * 2.5) + ")");
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO clienti VALUES (?,?,?,?,?,?,?,?,?)")) {
                for (int i = 1; i <= 30; i++) {
                    String nome = FIRST[i % FIRST.length];
                    String cognome = LAST[i % LAST.length];
                    ps.setInt(1, i);
                    ps.setString(2, nome);
                    ps.setString(3, cognome);
                    ps.setString(4, nome.toLowerCase() + "." + cognome.toLowerCase() + i + "@posta.it");
                    ps.setString(5, String.format("+39 3%02d %07d", i, 1_000_000 + i * 7919));
                    ps.setString(6, String.format("IT%02dX05428%017d", 10 + i, 123_456L * i));
                    ps.setString(7, String.format("RSSMRA%02dA01F2%02dX", 60 + i, i));
                    ps.setString(8, String.format("19%02d-%02d-%02d", 50 + i, 1 + i % 12, 1 + i % 28));
                    ps.setString(9, CITY[i % CITY.length]);
                    ps.executeUpdate();
                }
            }
            for (int i = 1; i <= 90; i++) {
                st.execute("INSERT INTO ordini VALUES (" + i + ", " + (1 + i % 30) + ", '2026-0" + (1 + i % 9)
                        + "-10', " + (i * 3.25) + ")");
                st.execute("INSERT INTO righe VALUES (" + i + ", 1, " + (1 + i % 10) + ", 2)");
                st.execute("INSERT INTO righe VALUES (" + i + ", 2, " + (1 + (i + 3) % 10) + ", 1)");
            }
            for (int i = 1; i <= 30; i++) {
                st.execute("INSERT INTO referenze VALUES (" + i + ", " + i + ", " + (1 + (i + 1) % 30) + ")");
                st.execute("INSERT INTO contatti VALUES (" + i + ", (SELECT email FROM clienti WHERE id = " + i
                        + "), 'chiamato')");
            }
        }
    }

    private static List<String> list(Connection c, String sql) throws Exception {
        List<String> out = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    private static String hash(Path p) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p)));
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            fail(what);
        }
    }

    private void fail(String what) {
        failures.add(what);
        System.out.println("SMOKE anonimizza problema: " + what);
    }

    private void end() {
        System.out.println("SMOKE anonimizza: problemi=" + failures);
        finish.accept(failures.isEmpty());
    }

    private void waitFor(BooleanSupplier condition, int tries, Runnable then) {
        if (condition.getAsBoolean()) {
            then.run();
        } else if (tries <= 0) {
            fail("attesa scaduta");
            then.run();
        } else {
            later(0.1, () -> waitFor(condition, tries - 1, then));
        }
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }
}
