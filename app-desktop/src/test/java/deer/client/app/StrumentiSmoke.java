package deer.client.app;

import deer.client.app.features.QueryBuilderView;
import deer.client.app.features.SchemaCompareExports;
import deer.client.app.features.SchemaCompareView;
import deer.client.app.features.SchemaDocumentation;
import deer.client.app.features.TableRef;
import deer.client.app.features.TableSpec;
import deer.client.app.features.ColumnSpec;
import deer.client.app.objects.ErDiagramTab;
import deer.client.app.objects.ErEditMode;
import deer.client.app.tools.DataCompareDialog;
import deer.client.app.tools.MockDataDialog;
import deer.client.app.tools.SchemaDocDialog;
import deer.client.app.widgets.ErDiagramPane;
import deer.client.app.widgets.ErNotation;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.sqltools.builder.QueryModel;
import deer.client.transfer.migration.MigrationFiles;
import deer.client.transfer.mock.GeneratorKind;
import deer.client.transfer.mock.GeneratorSpec;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.geometry.Bounds;
import javafx.geometry.Rectangle2D;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il modo «strumenti2» di {@link UiSmoke}: apre ogni strumento nuovo sulla
 * connessione SQLite di prova e lo usa davvero. Costruttore di query (due
 * tabelle con il join dalla chiave esterna, una query che torna nel disegno e
 * una che resta in sola lettura), dati di prova (anteprima, stesso seme
 * stessi dati, script, conferma breve, inserimento; conferme e avvisi da mille
 * righe che stanno nello schermo), confronto dei dati tra due connessioni
 * (differenze, script, rapporto), documentazione nei tre formati, modalità di
 * modifica del diagramma ER con la notazione IDEF1X, rapporto e file di
 * migrazione del confronto di schemi. Una seconda connessione SQLite, solo in
 * memoria e mai salvata, fa da destinazione dei confronti.
 */
final class StrumentiSmoke {
    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final String base;
    private final List<String> failures = new ArrayList<>();
    private Path work;
    private ConnectionProfile copy;

    StrumentiSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    void run() {
        try {
            String home = System.getenv("DEER_CLIENT_HOME");
            work = home == null ? Files.createTempDirectory("deer-strumenti")
                    : Files.createDirectories(Path.of(home, "strumenti2"));
            copy = copyDatabase(work.resolve("copia.db"));
        } catch (Exception e) {
            fail("preparazione: " + e);
            end();
            return;
        }
        codeReview();
    }

    // ------------------------------------------------------------------ controllo del codice

    private void codeReview() {
        var w = deer.client.app.tools.CodeReviewWindow.show(app, null, null);
        try {
            Path code = Files.createDirectories(work.resolve("codice"));
            Files.writeString(code.resolve("p.sql"), "CREATE PROCEDURE p IS\nBEGIN\n  NULL;\n"
                    + "EXCEPTION\n  WHEN OTHERS THEN NULL;\nEND;\n/\n");
            w.setFolder(code);
        } catch (IOException e) {
            fail("controllo del codice: " + e);
        }
        w.run().whenComplete((report, e) -> Platform.runLater(() -> {
            check(e == null && report.findings().stream().anyMatch(f -> f.rule().equals("when-others-null"))
                    && deer.client.app.review.ReviewTexts.html(report).contains("when-others-null"),
                    "controllo del codice: " + e);
            UiSmoke.snapshot(w.stage(), base + "-controllo.png");
            w.stage().close();
            queryBuilder();
        }));
    }

    /** La copia: clienti con un cliente cambiato e uno in più, una colonna in più, senza ordini. */
    private static ConnectionProfile copyDatabase(Path db) throws Exception {
        Files.deleteIfExists(db);
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + db); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT NOT NULL, citta TEXT,"
                    + " credito REAL DEFAULT 0, note TEXT)");
            st.execute("INSERT INTO clienti (id, nome, citta, credito) VALUES (1, 'Ada', 'Londra', 12),"
                    + " (2, 'Grace', 'Boston', 30), (3, 'Alan', 'Manchester', NULL), (9, 'Prova', 'Roma', 1)");
        }
        return new ConnectionProfile("smoke-sqlite-copia", "Negozio copia (SQLite)", "sqlite", "", 0, db.toString(),
                "", "", Map.of(), Environment.DEV, "Prove", false, true, false, ConnectionOptions.DEFAULTS);
    }

    // ------------------------------------------------------------------ costruttore di query

    private void queryBuilder() {
        window.openQueryBuilder(profile);
        QueryBuilderView view = find(QueryBuilderView.class);
        if (view == null) {
            fail("costruttore: la scheda non si apre");
            longDialogs();
            return;
        }
        MetaNode ordini = new MetaNode(MetaKind.TABLE, "ordini", null, null, null, null, "", false);
        MetaNode clienti = new MetaNode(MetaKind.TABLE, "clienti", null, null, null, null, "", false);
        view.addTable(ordini, null).thenCompose(x -> view.addTable(clienti, null)).whenComplete((x, e) ->
                Platform.runLater(() -> {
                    if (e != null) {
                        fail("costruttore: " + e);
                    } else {
                        String sql = view.sql();
                        check(view.model().joins().size() == 1, "costruttore: join dalla chiave esterna " + sql);
                        check(sql.contains("JOIN") && sql.contains("cliente_id"), "costruttore: SQL " + sql);
                    }
                    UiSmoke.snapshot(stage, base + "-builder.png");
                    conditionFollowsTyping(view);
                    fromSqlDialog(view);
                    view.loadSql("SELECT c.nome, COUNT(*) AS n FROM clienti c JOIN ordini o ON o.cliente_id = c.id"
                            + " WHERE c.citta = 'Londra' GROUP BY c.nome ORDER BY n DESC LIMIT 5")
                            .whenComplete((ok, err) -> Platform.runLater(() -> {
                                check(Boolean.TRUE.equals(ok), "costruttore: la query non torna nel disegno "
                                        + view.message());
                                check(view.sql().contains("GROUP BY") && view.sql().contains("LIMIT 5"),
                                        "costruttore: SQL riaperto " + view.sql());
                                view.loadSql("SELECT nome FROM clienti UNION SELECT nome FROM clienti")
                                        .whenComplete((ok2, err2) -> Platform.runLater(() -> {
                                            check(Boolean.FALSE.equals(ok2) && !view.message().isBlank(),
                                                    "costruttore: UNION non resta in sola lettura");
                                            System.out.println("SMOKE strumenti2 costruttore: " + view.message());
                                            sameMeaning(view);
                                        }));
                            }));
                }));
    }

    /** «Da SQL» non cambia il significato: un limite di zero, una lista di stringhe, le maiuscole. */
    private void sameMeaning(QueryBuilderView view) {
        String none = "SELECT nome FROM clienti LIMIT 0";
        view.loadSql(none).whenComplete((ok, err) -> Platform.runLater(() -> {
            check(Boolean.FALSE.equals(ok) && view.sql().equals(none), "costruttore: LIMIT 0 " + view.sql());
            view.loadSql("SELECT NOME FROM Clienti WHERE CITTA IN ('001', ' a ')")
                    .whenComplete((ok2, err2) -> Platform.runLater(() -> {
                        check(Boolean.TRUE.equals(ok2) && view.sql().contains("\"nome\"")
                                        && view.sql().contains("\"citta\" IN ('001', ' a ')"),
                                "costruttore: liste e maiuscole " + view.sql());
                        longDialogs();
                    }));
        }));
    }

    /** Senza valore la condizione non entra nell'SQL; poi l'SQL segue il testo senza Invio. */
    private void conditionFollowsTyping(QueryBuilderView view) {
        view.setModel(view.model().withConditions(List.of(new QueryModel.Condition(
                view.model().tables().getFirst().alias(), "id", QueryModel.Operator.EQ, "", false))));
        check(!view.sql().contains("WHERE"), "costruttore: condizione senza valore " + view.sql());
        view.applyCss();
        view.layout();
        TextField value = view.lookupAll(".text-field").stream().map(TextField.class::cast)
                .filter(f -> I18n.t("builder.value").equals(f.getPromptText())).findFirst().orElse(null);
        if (value == null) {
            // Il pannello delle condizioni non è la scheda aperta: si sceglie e si riprova.
            TabPane parts = (TabPane) view.lookupAll(".tab-pane").iterator().next();
            parts.getSelectionModel().select(1);
            view.applyCss();
            view.layout();
            value = view.lookupAll(".text-field").stream().map(TextField.class::cast)
                    .filter(f -> I18n.t("builder.value").equals(f.getPromptText())).findFirst().orElse(null);
        }
        if (value == null) {
            fail("costruttore: il campo del valore non c'è");
            return;
        }
        value.setText("12");
        check(view.sql().contains("= 12"), "costruttore: l'anteprima non segue il testo " + view.sql());
        view.setModel(view.model().withConditions(List.of(new QueryModel.Condition(
                view.model().tables().getLast().alias(), "nome", QueryModel.Operator.EQ, "007", false))));
        check(view.sql().contains("= '007'"), "costruttore: il codice di testo perde gli zeri " + view.sql());
        view.setModel(view.model().withConditions(List.of()));
    }

    /** «Da SQL» si apre con il cursore nel testo, e OK a vuoto non si preme. */
    private void fromSqlDialog(QueryBuilderView view) {
        Button open = view.lookupAll(".button").stream().map(Button.class::cast)
                .filter(b -> I18n.t("builder.fromSql").equals(b.getText())).findFirst().orElse(null);
        if (open == null) {
            fail("costruttore: manca il pulsante «Da SQL»");
            return;
        }
        later(0.5, () -> {
            for (Window w : List.copyOf(Window.getWindows())) {
                if (w.getScene().getRoot() instanceof DialogPane pane
                        && pane.getContent() instanceof TextArea text) {
                    check(text.getScene().getFocusOwner() == text,
                            "costruttore: «Da SQL» senza cursore nel testo, è su " + text.getScene().getFocusOwner());
                    Button ok = (Button) pane.lookupButton(ButtonType.OK);
                    check(ok.isDisabled(), "costruttore: OK a vuoto si può premere");
                    text.setText("SELECT 1");
                    check(!ok.isDisabled(), "costruttore: OK resta spento con un testo");
                    ((Button) pane.lookupButton(ButtonType.CANCEL)).fire();
                    return;
                }
            }
            fail("costruttore: la finestra «Da SQL» non si apre");
        });
        // Siamo già sul thread JavaFX. Apri qui la finestra modale, prima che la lettura
        // della query successiva faccia scadere il controllo in attesa del clic.
        open.fire();
    }

    // ------------------------------------------------------------------ testi lunghi

    /** Conferma e avviso da mille righe: il testo scorre e la finestra sta nello schermo. */
    private void longDialogs() {
        // Non da qui: showAndWait non si può chiamare mentre girano animazioni e layout.
        Platform.runLater(() -> {
            String text = "DELETE FROM clienti WHERE id = 1;\n".repeat(1000);
            inspectDialog("conferma lunga", shown -> { });
            check(!Fx.confirm("Conferma lunga", text), "conferma lunga: Annulla vale sì");
            inspectDialog("avviso lungo", shown -> { });
            Fx.info("Avviso lungo", text);
            mockData();
        });
    }

    /**
     * Alla prossima finestra di dialogo: controlla che stia nello schermo con i
     * pulsanti, passa il suo testo a {@code then} e la chiude.
     */
    private void inspectDialog(String what, Consumer<String> then) {
        inspectDialog(what, then, 20);
    }

    private void inspectDialog(String what, Consumer<String> then, int left) {
        later(1.0, () -> {
            DialogPane pane = Window.getWindows().stream()
                    .filter(w -> w.isShowing() && w.getScene().getRoot() instanceof DialogPane)
                    .map(w -> (DialogPane) w.getScene().getRoot()).findFirst().orElse(null);
            if (pane == null) {
                if (left > 0) {
                    inspectDialog(what, then, left - 1);
                } else {
                    fail(what + ": la finestra non c'è");
                }
                return;
            }
            Window w = pane.getScene().getWindow();
            Rectangle2D screen = Screen.getScreensForRectangle(w.getX(), w.getY(), w.getWidth(), w.getHeight())
                    .stream().findFirst().orElse(Screen.getPrimary()).getVisualBounds();
            System.out.println("SMOKE strumenti2 " + what + ": alta " + w.getHeight() + " su " + screen.getHeight());
            check(w.getHeight() <= screen.getHeight(), what + ": più alta dello schermo");
            for (ButtonType type : pane.getButtonTypes()) {
                Node button = pane.lookupButton(type);
                Bounds b = button.localToScreen(button.getBoundsInLocal());
                check(b.getMinY() >= screen.getMinY() && b.getMaxY() <= screen.getMaxY(),
                        what + ": «" + type.getText() + "» fuori dallo schermo");
            }
            then.accept(pane.getContent() instanceof TextArea area ? area.getText() : pane.getContentText());
            UiSmoke.snapshot((Stage) w, base + "-" + what.replace(' ', '-') + ".png");
            ((Button) pane.lookupButton(pane.getButtonTypes().contains(ButtonType.CANCEL) ? ButtonType.CANCEL
                    : ButtonType.OK)).fire();
        });
    }

    // ------------------------------------------------------------------ dati di prova

    private void mockData() {
        MockDataDialog d = MockDataDialog.show(app, profile);
        d.selectTable("ordini").whenComplete((x, e) -> Platform.runLater(() -> {
            if (e != null) {
                fail("dati di prova: " + e);
                d.stage().close();
                dataCompare();
                return;
            }
            d.configure(7, 50);
            List<List<Object>> first = d.preview();
            List<List<Object>> again = d.preview();
            check(first.size() == 20, "dati di prova: anteprima di " + first.size() + " righe " + d.status());
            check(first.equals(again), "dati di prova: lo stesso seme dà dati diversi");
            String script = d.script();
            check(script.contains("INSERT INTO") && script.split("INSERT INTO", -1).length - 1 == 50,
                    "dati di prova: script");
            UiSmoke.snapshot(d.stage(), base + "-mock.png");
            // La conferma mostra un esempio delle istruzioni e dice quante sono.
            inspectDialog("conferma dati di prova", text -> {
                int statements = text.split("INSERT INTO", -1).length - 1;
                check(statements >= 1 && statements <= 5, "dati di prova: " + statements + " istruzioni in conferma");
                check(text.contains("50") && text.contains(I18n.t("mock.scriptMore", 47)),
                        "dati di prova: la conferma non dice quante sono " + text);
            });
            d.stage().getScene().getRoot().lookupAll(".button").stream().map(n -> (Button) n)
                    .filter(b -> I18n.t("mock.insert").equals(b.getText())).findFirst()
                    .ifPresentOrElse(Button::fire, () -> fail("dati di prova: manca «Inserisci…»"));
            d.insertConfirmed().thenCompose(n -> {
                check(n == 50, "dati di prova: inserite " + n);
                return app.sessions().session(profile.id()).map(s -> s.isAutoCommit()
                        ? CompletableFuture.<Void>completedFuture(null) : s.commit())
                        .orElse(CompletableFuture.completedFuture(null));
            }).whenComplete((v, err) -> Platform.runLater(() -> {
                if (err != null) {
                    fail("dati di prova: " + err);
                }
                System.out.println("SMOKE strumenti2 dati di prova: " + d.status());
                d.stage().close();
                dataCompare();
            }));
        }));
    }

    // ------------------------------------------------------------------ confronto dei dati

    private void dataCompare() {
        DataCompareDialog d = DataCompareDialog.show(app, profile, (p, sql) -> { });
        d.select(true, profile, "clienti");
        d.select(false, copy, "clienti");
        waitFor(() -> !d.keys().getText().isBlank() && d.stage().isShowing(), 50, () -> {
            check(d.keys().getText().equals("id"), "confronto dati: chiave proposta «" + d.keys().getText() + "»");
            // Il lato destro sceglie la tabella quando l'elenco è letto.
            later(1.0, () -> d.compare().whenComplete((r, e) -> Platform.runLater(() -> {
                if (e != null) {
                    fail("confronto dati: " + e);
                } else {
                    check(r.different() == 1 && r.onlyRight() == 1 && r.onlyLeft() == 0 && r.equal() == 2,
                            "confronto dati: conteggi " + r.onlyLeft() + "/" + r.onlyRight() + "/" + r.different()
                                    + "/" + r.equal());
                    check(r.rightOnlyColumns().contains("note"), "confronto dati: colonna in più non vista");
                    check(d.notes().contains("note") && d.script().contains("note"),
                            "confronto dati: colonna non confrontata non detta «" + d.notes() + "»");
                    check(d.rows().stream().anyMatch(row -> !row.changed().isEmpty()),
                            "confronto dati: nessuna cella evidenziata");
                    String script = d.script();
                    check(script.contains("DELETE FROM") && script.contains("UPDATE"),
                            "confronto dati: script " + script);
                    check(d.reportHtml().contains("Boston"), "confronto dati: rapporto");
                    // Lo script cerca le righe con le chiavi confrontate: con altre non si offre più.
                    var preview = d.previewScript();
                    check(preview.get().equals(script), "confronto dati: anteprima diversa dallo script");
                    d.keys().setText("nome");
                    check(preview.get().isEmpty(), "confronto dati: anteprima ancora con la chiave di prima");
                    check(d.script().isEmpty() && d.outdated().contains("clienti") && !d.rows().isEmpty(),
                            "confronto dati: script ancora pronto per la chiave di prima «" + d.outdated() + "»");
                    d.keys().setText("id");
                    check(d.script().equals(script) && d.outdated().isEmpty(),
                            "confronto dati: tornando alla chiave confrontata lo script non torna");
                    // Lo script è della tabella confrontata: con un'altra scelta non si offre più.
                    d.query(false, copy, "SELECT id, nome FROM clienti");
                    UiSmoke.snapshot(d.stage(), base + "-datacompare-cambiata.png");
                    check(d.script().isEmpty() && d.outdated().contains("clienti") && !d.rows().isEmpty(),
                            "confronto dati: script ancora pronto per la tabella di prima «" + d.outdated() + "»");
                    d.select(false, copy, "clienti");
                    check(d.script().equals(script) && d.outdated().isEmpty(),
                            "confronto dati: tornando alla tabella confrontata lo script non torna");
                    System.out.println("SMOKE strumenti2 confronto dati: " + script.lines().filter(l ->
                            !l.startsWith("--") && !l.isBlank()).count() + " istruzioni");
                }
                UiSmoke.snapshot(d.stage(), base + "-datacompare.png");
                d.stage().close();
                computedColumns();
            })));
        });
    }

    // ------------------------------------------------------------------ colonne calcolate

    /** Una colonna calcolata non riceve un generatore, e lo script di allineamento non la scrive. */
    private void computedColumns() {
        String columns = " (id INTEGER PRIMARY KEY, prezzo INTEGER, pezzi INTEGER,"
                + " totale INTEGER GENERATED ALWAYS AS (prezzo * pezzi) STORED)";
        app.sessions().connect(copy).thenCompose(s -> {
            CompletableFuture<?> last = CompletableFuture.completedFuture(null);
            for (String sql : List.of("CREATE TABLE movimenti" + columns, "CREATE TABLE archivio_mov" + columns,
                    "INSERT INTO movimenti (id, prezzo, pezzi) VALUES (1, 10, 3), (2, 2, 7)",
                    "INSERT INTO archivio_mov (id, prezzo, pezzi) VALUES (1, 5, 3), (9, 40, 4)")) {
                last = last.thenCompose(x -> s.execute(sql, deer.client.engine.ExecutionOptions.DEFAULT.confirm()));
            }
            return last.thenCompose(x -> s.isAutoCommit() ? CompletableFuture.<Void>completedFuture(null)
                    : s.commit());
        }).whenComplete((x, e) -> Platform.runLater(() -> {
            if (e != null) {
                fail("colonne calcolate: " + e);
                documentation();
            } else {
                computedMock();
            }
        }));
    }

    private void computedMock() {
        MockDataDialog d = MockDataDialog.show(app, copy);
        d.selectTable("movimenti").whenComplete((x, e) -> Platform.runLater(() -> {
            if (e != null) {
                fail("colonne calcolate, dati di prova: " + e);
            } else {
                d.setSpec("totale", GeneratorSpec.of(GeneratorKind.INTEGER).withRange("0", "1000"));
                check(d.columns().getLast().spec().kind() == GeneratorKind.SKIP,
                        "dati di prova: una colonna calcolata accetta un generatore");
                check(!d.script().contains("totale"), "dati di prova: lo script scrive la colonna calcolata");
                UiSmoke.snapshot(d.stage(), base + "-mock-calcolata.png");
            }
            d.stage().close();
            computedCompare();
        }));
    }

    private void computedCompare() {
        DataCompareDialog d = DataCompareDialog.show(app, copy, (p, sql) -> { });
        d.select(true, copy, "movimenti");
        d.select(false, copy, "archivio_mov");
        waitFor(() -> !d.keys().getText().isBlank() && d.stage().isShowing(), 50, () -> later(1.0,
                () -> d.compare().whenComplete((r, e) -> Platform.runLater(() -> {
                    String script = e == null ? d.script() : "";
                    List<String> statements = script.lines().filter(l -> !l.startsWith("--") && !l.isBlank()).toList();
                    check(statements.size() == 3 && statements.stream().skip(1).noneMatch(l -> l.contains("totale"))
                            && script.contains("(1): totale"), "colonne calcolate, allineamento: " + e + " " + script);
                    System.out.println("SMOKE strumenti2 colonne calcolate: " + statements);
                    d.stage().close();
                    documentation();
                }))));
    }

    // ------------------------------------------------------------------ documentazione

    private void schemaScript() {
        var d = deer.client.app.tools.SchemaScriptDialog.show(app, profile, null, null, (p, sql) -> { });
        waitFor(() -> d.schema() != null, 50, () -> {
            d.preview();
            waitFor(() -> !d.script().isEmpty(), 100, () -> {
                check(d.script().contains("clienti") && d.script().contains("ordini"), "script: " + d.status());
                d.stage().close();
            });
        });
    }

    private void documentation() {
        schemaScript();
        SchemaDocDialog d = SchemaDocDialog.show(app, profile, null);
        waitFor(() -> d.schema() != null, 50, () -> {
            d.setFormat(SchemaDocumentation.Format.HTML_FILE);
            d.write(work.resolve("doc.html")).thenCompose(f -> {
                Platform.runLater(() -> d.setFormat(SchemaDocumentation.Format.MARKDOWN));
                return CompletableFuture.supplyAsync(() -> f);
            }).whenComplete((f, e) -> Platform.runLater(() -> {
                if (e != null) {
                    fail("documentazione: " + e);
                    d.stage().close();
                    erEdit();
                    return;
                }
                try {
                    String html = Files.readString(work.resolve("doc.html"));
                    check(html.contains("t-clienti") && html.contains("t-ordini") && html.contains("<svg")
                            && html.contains("totali"), "documentazione: HTML incompleto");
                } catch (IOException ex) {
                    fail("documentazione: " + ex);
                }
                d.setFormat(SchemaDocumentation.Format.MARKDOWN);
                d.write(work.resolve("doc.md")).thenCompose(md -> {
                    Platform.runLater(() -> d.setFormat(SchemaDocumentation.Format.HTML_FOLDER));
                    return CompletableFuture.completedFuture(md);
                }).whenComplete((md, e2) -> Platform.runLater(() -> {
                    check(e2 == null && md.size() == 2, "documentazione: Markdown " + e2);
                    d.setFormat(SchemaDocumentation.Format.HTML_FOLDER);
                    d.write(work.resolve("doc-sito")).whenComplete((site, e3) -> Platform.runLater(() -> {
                        check(e3 == null && Files.exists(work.resolve("doc-sito/tabelle/ordini.html")),
                                "documentazione: cartella " + e3);
                        System.out.println("SMOKE strumenti2 documentazione: " + d.status());
                        UiSmoke.snapshot(d.stage(), base + "-doc.png");
                        d.stage().close();
                        erEdit();
                    }));
                }));
            }));
        });
    }

    // ------------------------------------------------------------------ diagramma ER

    private void erEdit() {
        window.openErDiagram(profile, null, null);
        waitFor(() -> erTab() != null && erTab().editMode().isPresent(), 80, () -> {
            ErDiagramTab tab = erTab();
            ErEditMode edit = tab.editMode().orElseThrow();
            edit.setEditing(true);
            if (tab.getContent() instanceof ErDiagramPane pane) {
                pane.notationChoice().setValue(ErNotation.IDEF1X);
                check(pane.getView().getNotation() == ErNotation.IDEF1X, "ER: notazione non cambiata");
            }
            try {
                String key = edit.changes().addTable(new TableSpec(new TableRef(null, null, "fatture"),
                        List.of(new ColumnSpec(null, "id", "INTEGER", 0, 0, true, "", true, false, ""),
                                new ColumnSpec(null, "totale", "NUMERIC", 10, 2, false, "", false, false, "")),
                        List.of(), List.of(), ""));
                String clienti = deer.client.app.features.ErChangeSet.key(new TableRef(null, null, "clienti"));
                edit.changes().addRelation(key, List.of("cliente_id"), clienti, List.of("id"), "fk_fatture_clienti",
                        "NO ACTION");
                String ddl = edit.script();
                check(ddl.contains("CREATE TABLE") && ddl.contains("fatture") && ddl.contains("REFERENCES"),
                        "ER: DDL " + ddl);
                System.out.println("SMOKE strumenti2 ER: " + ddl.lines().count() + " righe di DDL");
            } catch (RuntimeException e) {
                fail("ER: " + e);
            }
            UiSmoke.snapshot(stage, base + "-er.png");
            schemaCompare();
        });
    }

    private ErDiagramTab erTab() {
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            for (Tab t : ((TabPane) n).getTabs()) {
                if (t instanceof ErDiagramTab er) {
                    return er;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ confronto di schemi

    private void schemaCompare() {
        window.compareSchemas(profile, null);
        SchemaCompareView view = find(SchemaCompareView.class);
        if (view == null) {
            fail("confronto schemi: la scheda non si apre");
            end();
            return;
        }
        view.setTarget(profile, null);
        waitFor(() -> labelled(view, I18n.t("features.compare.sameSchema")), 20, () -> schemaCompare(view));
    }

    /** Lo stesso schema due volte si è detto da solo; ora la destinazione è la copia. */
    private void schemaCompare(SchemaCompareView view) {
        view.compare();
        check(view.result().isEmpty(), "confronto schemi: confronta uno schema con se stesso");
        view.setTarget(copy, null);
        later(1.5, () -> {
            check(!labelled(view, I18n.t("features.compare.sameSchema")),
                    "confronto schemi: due connessioni diverse sembrano lo stesso schema");
            view.compare();
            waitFor(() -> view.result().isPresent(), 80, () -> {
                check(SchemaCompareExports.report(view).filter(h -> h.contains("ordini")).isPresent(),
                        "confronto schemi: rapporto senza ordini");
                List<String> statements = view.migrationStatements();
                check(!statements.isEmpty(), "confronto schemi: nessuna istruzione");
                try {
                    Path folder = work.resolve("migrazioni");
                    Path v1 = MigrationFiles.write(folder, MigrationFiles.Format.FLYWAY,
                            new MigrationFiles.Migration(statements, "allinea copia", "deer", "1"), "20261212");
                    Path v2 = MigrationFiles.write(folder, MigrationFiles.Format.FLYWAY,
                            new MigrationFiles.Migration(statements, "di nuovo", "deer", "2"), "20261212");
                    Path xml = MigrationFiles.write(folder, MigrationFiles.Format.LIQUIBASE_XML,
                            new MigrationFiles.Migration(statements, "allinea copia", "deer", "1"), "20261212");
                    check(v1.getFileName().toString().startsWith("V1__") && v2.getFileName().toString()
                            .startsWith("V2__"), "migrazioni: nomi " + v1.getFileName() + " " + v2.getFileName());
                    check(Files.readString(xml).contains("<changeSet"), "migrazioni: XML");
                    System.out.println("SMOKE strumenti2 confronto schemi: " + statements.size()
                            + " istruzioni, file " + v1.getFileName() + ", " + xml.getFileName());
                } catch (IOException e) {
                    fail("migrazioni: " + e);
                }
                UiSmoke.snapshot(stage, base + "-schemacompare.png");
                end();
            });
        });
    }

    // ------------------------------------------------------------------ aiuti

    private static boolean labelled(Node root, String text) {
        return root.lookupAll(".label").stream().anyMatch(n -> n instanceof javafx.scene.control.Labeled l
                && text.equals(l.getText()));
    }

    private <T> T find(Class<T> type) {
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            for (Tab t : ((TabPane) n).getTabs()) {
                if (type.isInstance(t.getContent())) {
                    return type.cast(t.getContent());
                }
            }
        }
        return null;
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            fail(what);
        }
    }

    private void fail(String what) {
        failures.add(what);
        System.out.println("SMOKE strumenti2 problema: " + what);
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

    private void end() {
        System.out.println("SMOKE strumenti2: problemi=" + failures);
        UiSmoke.finishSmoke(app, window, failures.isEmpty());
    }
}
