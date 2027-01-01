package deer.client.app;

import deer.client.app.admin.AdminRunDialog;
import deer.client.app.admin.AdminWindow;
import deer.client.app.admin.EncryptionWindow;
import deer.client.app.admin.ServerJobsWindow;
import deer.client.app.admin.MaintenanceDialog;
import deer.client.app.admin.MetadataRefreshNotice;
import deer.client.app.admin.UpkeepWindow;
import deer.client.app.features.QueryLogEntry;
import deer.client.app.navigator.NavValue;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.IndexFinding;
import deer.client.db.admin.MaintenanceTask;
import deer.client.db.security.KeyInventory;
import deer.client.db.security.KeyKind;
import deer.client.db.security.KeyVault;
import deer.client.db.security.SecurityKey;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.scene.Node;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.stage.Stage;

/**
 * Il modo «admin» di {@link UiSmoke}: sulla base SQLite di prova apre la
 * finestra di amministrazione, analizza gli indici di una copia con un indice
 * doppio e una chiave esterna senza indice, esegue la manutenzione del
 * database (integrity_check) e di una tabella, controlla i conteggi delle
 * cartelle del navigator, l'avviso «Aggiorna i metadati» dopo un DDL e il
 * consigliere delle query (schede, indice proposto, riscrittura nell'editor).
 * Utenti, privilegi e partizioni non si provano qui: SQLite non li ha (li
 * prova il test di integrazione PostgreSQL).
 */
final class AdminSmoke {
    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final String base;
    private final List<String> failures = new ArrayList<>();
    private ConnectionProfile copy;

    AdminSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    void run() {
        try {
            String home = System.getenv("DEER_CLIENT_HOME");
            Path work = home == null ? Files.createTempDirectory("deer-admin")
                    : Files.createDirectories(Path.of(home, "admin"));
            copy = copyDatabase(work.resolve("admin.db"));
        } catch (Exception e) {
            fail("preparazione: " + e);
            end();
            return;
        }
        deer.client.app.admin.RuoliDelMotoreProbe.problems(app).forEach(this::fail);
        events();
        keys();
        databases();
    }

    /** La finestra del ripristino con backup finti: il piano si vede senza un server. */
    private void restore() {
        var at = java.time.LocalDateTime.of(2026, 1, 1, 10, 0);
        var full = new deer.client.db.restore.BackupSet("negozio", deer.client.db.restore.BackupSet.Type.FULL, at, at,
                "16.0", null, java.math.BigDecimal.TEN, null, null, "A", "A", java.util.List.of("/b/full.bak"), 1,
                1024, false);
        var server = new deer.client.db.restore.RestoreServer("/d/", "/d/", "/b", at.plusHours(1),
                java.util.List.of(), java.util.List.of(), java.util.OptionalLong.empty(), true);
        var w = deer.client.app.admin.RestoreWindow.preview(app, copy,
                app.plugins().byId("sqlserver").orElseThrow().restore().orElseThrow(), server,
                java.util.List.of(full));
        check(w.planText().contains("/b/full.bak"), "piano di ripristino: " + w.planText());
        UiSmoke.snapshot(w.stage(), base + "-admin-ripristino.png");
        w.stage().close();
    }

    /** Gli eventi del server con dati finti: valori nascosti, filtro per sessione, totali e avviso di incompletezza. */
    private void events() {
        var pane = new deer.client.app.events.EventDataPane(deer.client.sql.SqlFlavor.STANDARD);
        Stage shown = new Stage();
        shown.setScene(new javafx.scene.Scene(pane, 900, 400));
        shown.show();
        pane.show(new deer.client.db.events.Capture(List.of(
                new deer.client.db.events.CapturedEvent("sql_batch_completed", "2027-01-01T10:00:00Z",
                        Map.of("session_id", "55", "duration", "1500000", "batch_text", "SELECT 'SEGRETO42'")),
                new deer.client.db.events.CapturedEvent("sql_batch_completed", "2027-01-01T10:00:01Z",
                        Map.of("session_id", "60", "duration", "2000000", "batch_text", "SELECT 1"))), 5, 3, false));
        if (pane.rows().size() != 2 || pane.rows().toString().contains("SEGRETO42")) {
            fail("eventi: righe o valori non nascosti " + pane.rows());
        }
        pane.filterSession("55");
        if (pane.rows().size() != 1 || !pane.totalRows().getFirst().get(1).equals("1")
                || !pane.summaryText().contains("3")) {
            fail("eventi: filtro, totali o avviso " + pane.totalRows() + " " + pane.summaryText());
        }
        shown.hide();
    }

    /** La finestra delle chiavi, con un inventario finto: SQLite non ne ha. */
    private void keys() {
        KeyVault vault = new KeyVault() {
            @Override
            public KeyInventory read(Connection c) {
                return new KeyInventory("", List.of(), List.of(), List.of());
            }

            @Override
            public List<AdminStatement> create(NewKey key) {
                return List.of();
            }

            @Override
            public List<AdminStatement> backup(SecurityKey key, String file, String keyFile, String password) {
                return List.of();
            }
        };
        SecurityKey soon = new SecurityKey(KeyKind.CERTIFICATE, "master", "in_scadenza", "",
                LocalDate.now().plusDays(5), List.of(), SecurityKey.Copy.RECORDED, LocalDateTime.now());
        SecurityKey alone = new SecurityKey(KeyKind.CERTIFICATE, "master", "senza_copia", "", null, List.of(),
                SecurityKey.Copy.MISSING, null);
        EncryptionWindow shown = EncryptionWindow.preview(app, profile, vault,
                new KeyInventory("master", List.of(), List.of(soon, alone), List.of()));
        List<String> warnings = shown.warningTexts();
        if (warnings.size() != 2 || warnings.stream().anyMatch(String::isEmpty)
                || warnings.get(0).equals(warnings.get(1))) {
            fail("avvisi di chiavi e certificati: " + warnings);
        }
        shown.stage().close();
    }

    /** Una base con un indice doppio e una chiave esterna senza indice. */
    private static ConnectionProfile copyDatabase(Path db) throws Exception {
        Files.deleteIfExists(db);
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT NOT NULL)");
            st.execute("CREATE TABLE ordini (id INTEGER PRIMARY KEY, cliente_id INTEGER REFERENCES clienti (id),"
                    + " data TEXT, importo REAL)");
            st.execute("CREATE INDEX ordini_data ON ordini (data)");
            st.execute("CREATE INDEX ordini_data_bis ON ordini (data)");
            // Stessa colonna, condizioni opposte: non sono doppi.
            st.execute("CREATE UNIQUE INDEX clienti_primi ON clienti (nome) WHERE id <= 100");
            st.execute("CREATE UNIQUE INDEX clienti_altri ON clienti (nome) WHERE id > 100");
            st.execute("INSERT INTO clienti VALUES (1, 'Ada'), (2, 'Grace')");
            st.execute("INSERT INTO ordini VALUES (1, 1, '2026-01-01', 10), (2, 2, '2026-02-01', 20)");
        }
        return new ConnectionProfile("smoke-sqlite-admin", "Negozio admin (SQLite)", "sqlite", "", 0, db.toString(),
                "", "", Map.of(), Environment.DEV, "Prove", false, true, false, ConnectionOptions.DEFAULTS);
    }

    private Consumer<String> editor(ConnectionProfile p) {
        return sql -> window.openEditor(p, sql, false);
    }

    // ------------------------------------------------------------------ database e server

    /** La finestra con una gestione finta: nelle prove non c'è un server che la offre. */
    private void databases() {
        var fake = new deer.client.db.admin.DatabaseManagement() {
            @Override
            public boolean managesDatabases() {
                return true;
            }

            @Override
            public List<Database> databases(Connection c) {
                return List.of(new Database("prova", "ONLINE", "SINGLE_USER", "FULL", "", "", false));
            }

            @Override
            public List<Setting> serverSettings(Connection c) {
                return List.of(Setting.info("version", "1"));
            }
        };
        var w = deer.client.app.admin.DatabaseWindow.show(app, copy, fake, editor(copy), null);
        waitFor(w::ready, 50, () -> {
            check(w.databaseCount() == 1 && w.parameterCount() == 1,
                    "database e server: " + w.databaseCount() + " e " + w.parameterCount());
            UiSmoke.snapshot(w.stage(), base + "-admin-database.png");
            w.stage().close();
            indexes();
        });
    }

    // ------------------------------------------------------------------ indici

    private void indexes() {
        AdminWindow w = AdminWindow.show(app, copy, AdminWindow.Section.INDEXES, editor(copy), null);
        List<String> titles = w.tabTitles();
        check(titles.size() == 1, "su SQLite c'è solo l'analisi degli indici: " + titles);
        waitFor(() -> w.indexes().ready(), 50, () -> w.indexes().analyze().whenComplete((found, err) ->
                javafx.application.Platform.runLater(() -> {
                    if (err != null) {
                        fail("analisi degli indici: " + err);
                    } else {
                        check(found.stream().anyMatch(f -> f.kind() == IndexFinding.Kind.DUPLICATE),
                                "indice doppio non trovato: " + found);
                        check(found.stream().anyMatch(f -> f.kind() == IndexFinding.Kind.FOREIGN_KEY_WITHOUT_INDEX
                                && f.script().startsWith("CREATE INDEX")), "chiave esterna senza indice: " + found);
                        check(found.stream().map(IndexFinding::script).filter(q -> q.startsWith("DROP")).toList()
                                .equals(List.of("DROP INDEX \"ordini_data_bis\";")), "indici da togliere: " + found);
                        System.out.println("SMOKE admin indici: " + found.size() + " problemi, "
                                + found.stream().map(f -> f.kind() + " " + f.index()).toList());
                    }
                    later(0.3, () -> {
                        UiSmoke.snapshot(w.stage(), base + "-admin-indici.png");
                        w.stage().close();
                        planNote();

                    });
                })));
    }

    // ------------------------------------------------------------------ nota di un piano

    private void planNote() {
        var notes = new deer.client.app.admin.PlanNotes(app.platform().directories().data());
        var dialog = deer.client.app.admin.PlanNoteDialog.show(notes,
                deer.client.app.admin.PlanNoteDialog.blank(copy.id(), "1", "2", "", "SELECT 1"), () -> {});
        later(0.3, () -> {
            check(dialog.stage().isShowing(), "la nota di un piano non si apre");
            UiSmoke.snapshot(dialog.stage(), base + "-admin-nota-piano.png");
            dialog.stage().close();
            maintenance();
        });
    }

    // ------------------------------------------------------------------ manutenzione

    private void maintenance() {
        AdminRunDialog d = MaintenanceDialog.show(app, copy, null, editor(copy));
        if (d == null) {
            fail("manutenzione non aperta");
            end();
            return;
        }
        @SuppressWarnings("unchecked")
        ComboBox<MaintenanceTask> task = (ComboBox<MaintenanceTask>) d.stage().getScene().getRoot()
                .lookup(".combo-box");
        task.getItems().stream().filter(t -> t.id().equals("integrity")).findFirst().ifPresent(task::setValue);
        d.refresh();
        check(d.previewText().contains("PRAGMA integrity_check"), "anteprima: " + d.previewText());
        d.runConfirmed();
        waitFor(() -> d.finished().isDone(), 100, () -> later(0.3, () -> {
            check(!d.finished().isCompletedExceptionally(), "manutenzione fallita: " + d.outputText());
            check(d.outputText().lines().anyMatch(l -> l.strip().equals("ok")), "integrity_check: " + d.outputText());
            System.out.println("SMOKE admin manutenzione: " + d.outputText().lines().toList());
            UiSmoke.snapshot(d.stage(), base + "-admin-manutenzione.png");
            d.stage().close();
            queryHistory();
            MetaNode table = new MetaNode(MetaKind.TABLE, "ordini", null, null, null, null, "", false);
            AdminRunDialog t = MaintenanceDialog.show(app, copy, table, editor(copy));
            check(t.previewText().contains("ordini"), "manutenzione della tabella: " + t.previewText());
            t.runConfirmed();
            waitFor(() -> t.finished().isDone(), 100, () -> {
                check(!t.finished().isCompletedExceptionally(), "manutenzione della tabella: " + t.outputText());
                t.stage().close();
                restore();
                upkeep();
                serverJobs();
            });
        }));
    }

    // ------------------------------------------------------------------ job del server

    /** SQLite non ha job: la finestra si prova con dei job finti. */
    private void serverJobs() {
        ServerJobsWindow w = ServerJobsWindow.show(app, copy, new FakeJobs(), editor(copy));
        waitFor(() -> !w.shown().isEmpty(), 50, () -> later(0.3, () -> {
            check(w.shown().getFirst().name().equals("notturno"), "job del server: " + w.shown());
            UiSmoke.snapshot(w.stage(), base + "-admin-job.png");
            w.stage().close();
            history();
        }));
    }

    /** La storia delle query con uno stato e un consumo finti: nessun server. */
    private void queryHistory() {
        var plugin = app.plugins().byId("sqlserver").orElseThrow();
        var w = deer.client.app.admin.ServerQueryHistoryWindow.open(app, copy, plugin, editor(copy));
        var history = plugin.admin().serverQueryHistory().orElseThrow();
        w.apply(history.status(List.of("READ_ONLY", "READ_WRITE", "65536", "100", "100", "AUTO", "900", "60", "30",
                "0", "7200", "16")));
        check(w.stateText().lines().count() >= 4, "storia, stato: " + w.stateText());
        var period = new deer.client.db.admin.ServerQueryHistory.Period(java.time.Instant.ofEpochSecond(0),
                java.time.Instant.ofEpochSecond(36000));
        w.showConsumption(new deer.client.engine.TextRows(List.of(), List.of(List.of("0", "3600", "5"),
                List.of("18000", "21600", "7"))), period);
        check(w.gapsText().lines().count() == 2, "storia, periodi senza dati: " + w.gapsText());
        UiSmoke.snapshot(w.stage(), base + "-admin-storia.png");
        w.stage().close();
    }

    // ------------------------------------------------------------------ piano di manutenzione

    /** La finestra non legge niente all'apertura: il piano si compone senza un server. */
    private void upkeep() {
        ConnectionProfile server = new ConnectionProfile("smoke-upkeep", "Manutenzione (T-SQL)", "sqlserver",
                "localhost", 1433, "negozio", "sa", "", Map.of(), Environment.DEV, "Prove", false, true, false,
                ConnectionOptions.DEFAULTS);
        UpkeepWindow w = UpkeepWindow.show(app, server, "dbo", "ordini", editor(server));
        String plan = w.planScript();
        check(plan.indexOf("N'indexes'") > 0 && plan.indexOf("N'indexes'") < plan.indexOf("N'statistics'")
                && plan.indexOf("N'statistics'") < plan.indexOf("DBCC CHECKDB"), "ordine dei passi: " + plan);
        UiSmoke.snapshot(w.stage(), base + "-admin-manutenzione-misura.png");
        w.stage().close();
    }

    // ------------------------------------------------------------------ storia delle prestazioni

    private void history() {
        var history = app.plugins().byId("oracle").flatMap(p -> p.admin().performanceHistory()).orElse(null);
        if (history == null) {
            fail("storia delle prestazioni non dichiarata");
            navigator();
            return;
        }
        var rows = new deer.client.engine.TextRows(List.of(), List.of(
                List.of("1", "7", "1", "2026-01-01 10:00:00", "2026-01-01 08:00:00", "0"),
                List.of("2", "7", "1", "2026-01-01 11:00:00", "2026-01-01 08:00:00", "7200000000")));
        var w = deer.client.app.admin.PerformanceWindow.preview(app, copy, history,
                (sql, max) -> java.util.concurrent.CompletableFuture.completedFuture(rows),
                deer.client.db.history.PerformanceHistory.Source.FREE);
        waitFor(() -> w.snapshotCount() == 2, 50, () -> {
            check(w.snapshotCount() == 2, "fotografie finte non mostrate");
            UiSmoke.snapshot(w.stage(), base + "-admin-prestazioni.png");
            w.stage().close();
            navigator();
        });
    }

    // ------------------------------------------------------------------ navigator

    @SuppressWarnings("unchecked")
    private void navigator() {
        TreeView<NavValue> tree = (TreeView<NavValue>) stage.getScene().getRoot().lookup(".tree-view");
        TreeItem<NavValue> conn = find(tree.getRoot(), v -> v instanceof NavValue.Connection c
                && c.profile().id().equals(profile.id()));
        if (conn == null) {
            fail("connessione di prova non trovata nel navigator");
            end();
            return;
        }
        conn.setExpanded(true);
        waitFor(() -> folder(conn) != null, 100, () -> {
            TreeItem<NavValue> tables = folder(conn);
            if (tables == null) {
                fail("cartella Tabelle non letta");
                end();
                return;
            }
            tables.setExpanded(true);
            waitFor(() -> labels().stream().anyMatch(l -> l.matches(".+ \\(\\d+\\)")), 100, () -> {
                List<String> counted = labels().stream().filter(l -> l.matches(".+ \\(\\d+\\)")).toList();
                check(!counted.isEmpty(), "nessuna cartella con il conteggio");
                System.out.println("SMOKE admin conteggi: " + counted);
                UiSmoke.snapshot(stage, base + "-admin-navigator.png");
                notice();
            });
        });
    }

    private void notice() {
        int before = MetadataRefreshNotice.offeredCount();
        // Ciò che un editor comunica dopo un'istruzione riuscita: l'avviso deve arrivare da sé.
        app.queryExecuted(QueryLogEntry.ok(Instant.now(), profile.name(), "CREATE TABLE smoke_admin (x INTEGER)",
                Duration.ofMillis(3), 0));
        app.queryExecuted(QueryLogEntry.ok(Instant.now(), profile.name(), "SELECT 1", Duration.ofMillis(1), 1));
        waitFor(() -> MetadataRefreshNotice.offeredCount() > before, 50, () -> {
            check(MetadataRefreshNotice.offeredCount() == before + 1, "avvisi proposti: "
                    + (MetadataRefreshNotice.offeredCount() - before) + " invece di 1");
            later(0.3, () -> {
                UiSmoke.snapshot(stage, base + "-admin-avviso.png");
                check(MetadataRefreshNotice.acceptPending(), "l'avviso non aveva un aggiornamento");
                advisor();
            });
        });
    }

    // ------------------------------------------------------------------ consigliere

    /**
     * Il consigliere delle query: su SQLite, di cui non legge i piani, lo
     * dice e non apre nulla; con un'analisi già fatta mostra il problema in
     * parole semplici, l'indice proposto e la stima; una riscrittura arriva
     * nell'editor come differenza e cambia il testo solo se accettata.
     */
    private void advisor() {
        String sql = "SELECT * FROM clienti WHERE id NOT IN (SELECT cliente_id FROM ordini)";
        window.openEditor(copy, sql, false);
        deer.client.app.editor.SqlEditorTab tab = window.currentEditor().orElse(null);
        if (tab == null) {
            fail("consigliere: editor non aperto");
            end();
            return;
        }
        tab.code().moveTo(5);
        check(tab.advise().isEmpty(), "il consigliere si è aperto su SQLite, di cui non legge i piani");

        deer.client.db.DatabasePlugin pg = app.plugins().byId("postgresql").orElseThrow();
        MetaNode ordini = new MetaNode(MetaKind.TABLE, "ordini", null, "public", null, null, "", false);
        var scan = new deer.client.db.advisor.PlanStep(deer.client.db.advisor.PlanStep.Kind.FULL_SCAN, "Seq Scan",
                "public", "ordini", "ordini", "", "(ordini.cliente_id = 42)", List.of(), "", List.of(), List.of(),
                5970, 12, -1, 1, -1, -1, false, -1, List.of());
        var advice = new deer.client.db.advisor.QueryAdvice(deer.client.db.advisor.QueryAdvice.Kind.FULL_SCAN, scan,
                ordini, 200_000, 200_000, 12, List.of("cliente_id"), "ordini_cliente_id_idx", "",
                pg.createIndexSql(ordini, new deer.client.db.IndexDef("ordini_cliente_id_idx", false,
                        List.of("cliente_id"))), true);
        var trial = new deer.client.db.advisor.HypotheticalPlan(deer.client.db.advisor.PlanStep.of(
                deer.client.db.advisor.PlanStep.Kind.INDEX_SCAN, "Index Scan", 8.5, 12, List.of()), true,
                2_400_000);
        var report = new deer.client.db.advisor.AdvisorReport(sql, scan, List.of(
                new deer.client.db.advisor.AdvisorReport.Finding(advice, java.util.Optional.of(trial))), "");
        List<String> opened = new ArrayList<>();
        var statement = new deer.client.sql.SqlStatement(sql, 0, sql.length());
        var pane = deer.client.app.admin.QueryAdvisorPane.open(app, copy, pg, sql, sql, opened::add,
                w -> tab.proposeRewrite(statement, w));
        pane.show(report);
        String texts = String.join("\n", pane.shownTexts());
        check(texts.contains("Tabella letta per intero · ordini") || texts.contains("Table read in full · ordini"),
                "consigliere, titolo del problema: " + texts);
        check(texts.contains("200.000") || texts.contains("200,000"), "consigliere, righe lette: " + texts);
        check(texts.contains("CREATE INDEX \"ordini_cliente_id_idx\" ON \"public\".\"ordini\" (\"cliente_id\");"),
                "consigliere, indice proposto: " + texts);
        check(texts.contains("5.970") || texts.contains("5,970"), "consigliere, stima con la prova: " + texts);
        check(texts.contains("2 MB"), "consigliere, dimensione dell'indice: " + texts);
        check(pane.rewrites().size() == 1, "consigliere, riscritture: " + pane.rewrites());
        check(texts.contains("+ SELECT * FROM clienti WHERE NOT EXISTS (SELECT 1 FROM ordini "
                + "WHERE ordini.cliente_id = clienti.id)"), "consigliere, differenza: " + texts);
        System.out.println("SMOKE admin consigliere: " + pane.shownTexts());
        slowAnalysis(pg, report);
        var history = deer.client.app.admin.QueryHistoryWindow.show(app, copy, pg, opened::add);
        check(history.stage().isShowing(), "query nel tempo: la finestra non si apre");
        history.stage().close();
        missingIndex();
        later(0.4, () -> {
            UiSmoke.snapshot(pane.stage(), base + "-admin-consigliere.png");
            if (!pane.rewrites().isEmpty()) {
                pane.propose(pane.rewrites().getFirst());
            }
            later(0.4, () -> {
                var suggestion = tab.rewriteSuggestion().orElse(null);
                check(suggestion != null && suggestion.isReady(), "la riscrittura non è arrivata nell'editor");
                check(!pane.stage().isShowing(), "la finestra del consigliere copre la proposta");
                check(tab.code().getText().equals(sql), "la riscrittura è entrata nel testo senza essere accettata");
                UiSmoke.snapshot(stage, base + "-admin-riscrittura.png");
                if (suggestion != null) {
                    suggestion.accept();
                }
                check(tab.code().getText().contains("WHERE NOT EXISTS (SELECT 1 FROM ordini"),
                        "riscrittura accettata: " + tab.code().getText());
                check(opened.isEmpty(), "il consigliere ha aperto un editor da solo: " + opened);
                realAdvisor();
            });
        });
    }

    /** Un indice che il piano dice mancante: la scheda dice che basta estendere quello che c'è. */
    private void missingIndex() {
        deer.client.db.DatabasePlugin server = app.plugins().byId("sqlserver").orElseThrow();
        MetaNode ordini = new MetaNode(MetaKind.TABLE, "ordini", null, "dbo", null, null, "", false);
        var root = deer.client.db.advisor.PlanStep.of(deer.client.db.advisor.PlanStep.Kind.OTHER, "SELECT", 10, 1,
                List.of());
        var advice = new deer.client.db.advisor.QueryAdvice(deer.client.db.advisor.QueryAdvice.Kind.MISSING_INDEX,
                root, ordini, 1000, 90, 1, List.of("cliente_id"), "", "ix_cliente",
                "CREATE INDEX ix_cliente ON ordini (cliente_id);", true, "(cliente_id)");
        var pane = deer.client.app.admin.QueryAdvisorPane.open(app, copy, server, "SELECT 1", "SELECT 1", s -> { },
                null);
        pane.show(new deer.client.db.advisor.AdvisorReport("SELECT 1", root,
                List.of(new deer.client.db.advisor.AdvisorReport.Finding(advice, java.util.Optional.empty())), ""));
        String texts = String.join("\n", pane.shownTexts());
        check(texts.contains("ix_cliente"), "consigliere, indice da estendere: " + texts);
        pane.stage().close();
    }

    /** «Analizza tutte»: un indice comune a due query appare una volta sola, e chi non ha un piano dice perché. */
    private void slowAnalysis(deer.client.db.DatabasePlugin pg, deer.client.db.advisor.AdvisorReport report) {
        List<String> opened = new ArrayList<>();
        var w = deer.client.app.admin.SlowAnalysisWindow.open(app, copy, pg, 200, opened::add);
        List<deer.client.engine.SlowQueryAnalysis.Analyzed> all = new ArrayList<>();
        for (String sql : List.of("SELECT * FROM ordini WHERE cliente_id = $1",
                "SELECT count(*) FROM ordini WHERE cliente_id = $1", "VACUUM ordini")) {
            boolean plan = sql.startsWith("SELECT");
            all.add(new deer.client.engine.SlowQueryAnalysis.Analyzed(new deer.client.engine.SlowQueryAnalysis.Slow(
                    sql, "", 10, plan ? 900 : 200), plan ? deer.client.engine.SlowQueryAnalysis.State.DONE
                    : deer.client.engine.SlowQueryAnalysis.State.NO_PLAN,
                    plan ? java.util.Optional.of(report) : java.util.Optional.empty(), null));
        }
        w.apply(all);
        check(w.indexes().size() == 1 && w.indexes().getFirst().queries().equals(List.of(0, 1)),
                "analisi, indici: " + w.indexes());
        check(w.detailOfIndex(0).contains("count(*)"), "analisi, query dell'indice: " + w.detailOfIndex(0));
        check(opened.isEmpty(), "l'analisi ha aperto un editor da sola");
        w.stage().getScene().getRoot().applyCss();
        w.stage().getScene().getRoot().layout();
        UiSmoke.snapshot(w.stage(), base + "-admin-analisi.png");
        indexEffect(pg, w.indexes().getFirst(), all);
        w.stage().close();
    }

    /** L'effetto di un indice: con la prova ipotetica i costi prima e dopo, senza solo le query che può aiutare. */
    private void indexEffect(deer.client.db.DatabasePlugin pg, deer.client.db.advisor.IndexProposal index,
            List<deer.client.engine.SlowQueryAnalysis.Analyzed> all) {
        List<String> opened = new ArrayList<>();
        for (boolean trial : List.of(true, false)) {
            var w = deer.client.app.admin.IndexEffectWindow.open(pg, index, all, opened::add);
            List<deer.client.engine.IndexEffect.Effect> effects = new ArrayList<>();
            for (int i = 0; i < all.size(); i++) {
                var outcome = i == 2 ? deer.client.engine.IndexEffect.Outcome.NO_PLAN
                        : !trial ? i == 0 ? deer.client.engine.IndexEffect.Outcome.MAY_HELP
                                : deer.client.engine.IndexEffect.Outcome.NOT_PROPOSED
                        : i == 0 ? deer.client.engine.IndexEffect.Outcome.BETTER
                                : deer.client.engine.IndexEffect.Outcome.SAME;
                effects.add(new deer.client.engine.IndexEffect.Effect(all.get(i).query(), outcome, i == 2 ? -1 : 1_000,
                        trial && i < 2 ? i == 0 ? 40 : 1_000 : -1, trial && i < 2 ? 2_000_000 : -1, i == 1,
                        null));
            }
            w.apply(effects);
            String text = w.text();
            check(w.rows() == (trial ? 3 : 2), "effetto, righe: " + w.rows());
            check(text.contains("45%") == trial, "effetto, conto: " + text);
            check(text.contains(deer.client.app.I18n.t("admin.effect.writes", 1)), "effetto, scritture: " + text);
            check(text.contains("hypopg") != trial, "effetto, che cosa serve per la prova: " + text);
            w.stage().getScene().getRoot().applyCss();
            w.stage().getScene().getRoot().layout();
            UiSmoke.snapshot(w.stage(), base + "-admin-effetto-" + (trial ? "prova" : "stima") + ".png");
            if (trial) {
                w.choose(1, false);
                check(w.text().contains("82%"), "effetto, conto senza una query: " + w.text());
            }
            w.stage().close();
        }
        check(opened.isEmpty(), "l'effetto ha aperto un editor da solo");
    }

    /**
     * Con {@code DEER_CLIENT_TEST_PG} il consigliere legge un piano vero
     * dalla connessione dei metadati; senza, il passo si salta.
     */
    private void realAdvisor() {
        String url = System.getenv("DEER_CLIENT_TEST_PG");
        if (url == null || url.isBlank()) {
            instance();
            return;
        }
        java.net.URI u = java.net.URI.create(url);
        ConnectionProfile pg = new ConnectionProfile("smoke-pg-consigliere", "Negozio (PostgreSQL)", "postgresql",
                u.getHost(), u.getPort(), u.getPath().substring(1), u.getUserInfo(), "", Map.of(), Environment.DEV,
                "Prove", false, true, true, ConnectionOptions.DEFAULTS);
        try (deer.client.core.Secret pw = deer.client.core.Secret.of(
                System.getenv().getOrDefault("DEER_CLIENT_TEST_PG_PASSWORD", ""))) {
            app.credentials().remember(pg, pw);
        } catch (Exception e) {
            fail("consigliere su PostgreSQL, password: " + e);
            end();
            return;
        }
        String sql = "SELECT * FROM ordini WHERE cliente_id = 1 ORDER BY creato";
        var pane = deer.client.app.admin.QueryAdvisorPane.show(app, pg,
                app.plugins().byId("postgresql").orElseThrow(), sql, sql, editor(pg), null);
        waitFor(() -> pane.lastAnalysis().isDone(), 150, () -> later(0.3, () -> {
            check(!pane.lastAnalysis().isCompletedExceptionally(), "consigliere su PostgreSQL: " + pane.statusText());
            System.out.println("SMOKE admin consigliere su PostgreSQL: " + pane.statusText().strip() + " "
                    + pane.shownTexts());
            UiSmoke.snapshot(pane.stage(), base + "-admin-consigliere-pg.png");
            pane.stage().close();
            instance();
        }));
    }

    /**
     * La finestra «Istanza» con dati finti: SQLite non ha redo né repliche, quindi
     * le viste sono query di costanti. Controlla griglia, avvisi e azioni spente.
     */
    private void instance() {
        var none = deer.client.db.DbText.NONE.text();
        var title = deer.client.db.DbText.JOBS.text();
        deer.client.db.admin.AdminDialect fake = new deer.client.db.admin.AdminDialect() {
            @Override
            public List<deer.client.db.admin.ServerView> instanceViews() {
                return List.of(new deer.client.db.admin.ServerView(deer.client.db.admin.InstanceViews.SWITCHES, title,
                        "SELECT '2026-03-29' AS DAY, '01' AS HOUR, 2 AS SWITCHES UNION ALL "
                                + "SELECT '2026-03-29', '03', 1", none),
                        new deer.client.db.admin.ServerView(deer.client.db.admin.InstanceViews.RECOVERY, title,
                                "SELECT 'area' AS NAME, 100 AS LIMIT_MB, 95 AS USED_MB, 0 AS RECLAIMABLE_MB, "
                                        + "1 AS MB_PER_HOUR", none));
            }

            @Override
            public List<deer.client.core.Explanation> instanceWarnings(String id,
                    List<Map<String, String>> rows) {
                return id.equals(deer.client.db.admin.InstanceViews.RECOVERY)
                        ? deer.client.db.admin.InstanceViews.recoveryWarnings(rows) : List.of();
            }
        };
        var w = deer.client.app.admin.InstanceWindow.show(app, copy, fake, editor(copy));
        var grid = w.loadView(deer.client.db.admin.InstanceViews.SWITCHES);
        var area = w.loadView(deer.client.db.admin.InstanceViews.RECOVERY);
        waitFor(() -> grid.isDone() && area.isDone(), 100, () -> later(0.3, () -> {
            check(!grid.isCompletedExceptionally() && !area.isCompletedExceptionally(), "istanza: lettura fallita");
            check(!w.warningsText(deer.client.db.admin.InstanceViews.RECOVERY).isBlank(),
                    "istanza: manca l'avviso dell'area quasi piena");
            UiSmoke.snapshot(w.stage(), base + "-admin-istanza.png");
            w.stage().close();
            end();
        }));
    }

    private static TreeItem<NavValue> folder(TreeItem<NavValue> conn) {
        return find(conn, v -> v instanceof NavValue.Meta m && m.node().kind() == MetaKind.FOLDER
                && m.node().folderOf() == MetaKind.TABLE);
    }

    private static TreeItem<NavValue> find(TreeItem<NavValue> from, java.util.function.Predicate<NavValue> p) {
        for (TreeItem<NavValue> child : from.getChildren()) {
            if (child.getValue() != null && p.test(child.getValue())) {
                return child;
            }
            TreeItem<NavValue> found = find(child, p);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private List<String> labels() {
        List<String> out = new ArrayList<>();
        for (Node n : stage.getScene().getRoot().lookupAll(".nav-node")) {
            for (Node c : ((javafx.scene.layout.HBox) n).getChildren()) {
                if (c instanceof Label l && !l.getStyleClass().contains("nav-detail")) {
                    out.add(l.getText());
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ attrezzi

    private void check(boolean ok, String what) {
        if (!ok) {
            fail(what);
        }
    }

    private void fail(String what) {
        failures.add(what);
        System.out.println("SMOKE admin problema: " + what);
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
        PauseTransition p = new PauseTransition(javafx.util.Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }

    private void end() {
        System.out.println("SMOKE admin: problemi=" + failures);
        UiSmoke.finishSmoke(app, window, failures.isEmpty());
    }
}
