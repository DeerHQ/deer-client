package deer.client.app.model;

import deer.client.analysis.model.DataModel;
import deer.client.analysis.model.DataModel.Attribute;
import deer.client.analysis.model.DataModel.Cardinality;
import deer.client.analysis.model.DataModel.Entity;
import deer.client.analysis.model.DataModel.Relationship;
import deer.client.analysis.model.ModelFile;
import deer.client.analysis.model.ModelSchema;
import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.features.ColumnSpec;
import deer.client.app.features.ErEditDialogs;
import deer.client.app.features.SchemaCompareView.SchemaRef;
import deer.client.app.features.TableRef;
import deer.client.app.features.TableSpec;
import deer.client.app.widgets.ErPdf;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabasePlugin;
import deer.client.db.LogicalType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DialogPane;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il modo «modello» di UiSmoke: il progettista del modello logico, sul
 * serio. Disegna un negozio (entità, relazioni 1:N, 1:1 e N:M, una nota),
 * annulla e ripete, salva il file {@code .deermodel} e lo rilegge, mostra il
 * DDL per PostgreSQL e per SQLite, confronta il modello con un file SQLite
 * vuoto, applica il DDL passando dalla finestra delle azioni SQL e dalla sua
 * conferma (premute come farebbe l'utente), confronta di nuovo (vuoto),
 * ricava un modello dal database di prova ed esporta il diagramma in SVG e
 * PDF. Ogni passo scrive una riga SMOKE e uno screenshot accanto a {@code png}.
 */
public final class ModelloSmoke {
    private final AppContext app;
    private final ConnectionProfile sample;
    private final String base;
    private final Consumer<Boolean> finish;
    private final BiConsumer<Stage, String> snapshot;
    private final List<String> failures = new ArrayList<>();
    private Path work;
    private ConnectionProfile target;
    private ModelDesignerWindow designer;
    private final boolean[] ranOnce = {false};

    public ModelloSmoke(AppContext app, ConnectionProfile sample, String png, Consumer<Boolean> finish,
            BiConsumer<Stage, String> snapshot) {
        this.app = app;
        this.sample = sample;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
        this.finish = finish;
        this.snapshot = snapshot;
    }

    public void run() {
        try {
            String home = System.getenv("DEER_CLIENT_HOME");
            work = home == null ? Files.createTempDirectory("deer-modello")
                    : Files.createDirectories(Path.of(home, "modello"));
            Path db = work.resolve("da-modello.db");
            Files.deleteIfExists(db);
            target = new ConnectionProfile("smoke-modello", "Da modello (SQLite)", "sqlite", "", 0, db.toString(), "",
                    "", Map.of(), Environment.DEV, "Prove", false, true, false, ConnectionOptions.DEFAULTS);
        } catch (Exception e) {
            fail("preparazione: " + e);
            end();
            return;
        }
        // Una finestra che aspetta la risposta non si apre dentro un'animazione.
        Platform.runLater(() -> {
            dialogTypes();
            design();
        });
    }

    /** Nelle finestre delle colonne la lunghezza di un testo non resta su un intero. */
    private void dialogTypes() {
        ColumnSpec note = new ColumnSpec("note", "note", "VARCHAR", 255, 0, false, "", false, false, "");
        TableSpec table = new TableSpec(new TableRef("", "", "clienti"), List.of(note), List.of(), List.of(), "");
        changeType("INTEGER");
        ErEditDialogs.table(table, false, List.of("INTEGER", "VARCHAR")).ifPresentOrElse(
                t -> check(t.columns().getFirst().type().equals("INTEGER") && t.columns().getFirst().length() == 0,
                        "tipo nel diagramma ER: " + t.columns()),
                () -> fail("tipo nel diagramma ER: finestra non confermata"));
        Entity entity = Entity.of("clienti", List.of(Attribute.of("note", LogicalType.text(255), false)), List.of());
        changeType(LogicalType.Kind.INTEGER);
        ModelDialogs.entity(null, DataModel.empty("Prova"), entity).ifPresentOrElse(
                m -> check(m.entity("clienti").orElseThrow().attributes().getFirst().type().equals("integer"),
                        "tipo nel modello: " + m.entities()),
                () -> fail("tipo nel modello: finestra non confermata"));
    }

    /** Nella prossima finestra che si apre: il tipo della prima colonna, poi OK. */
    @SuppressWarnings("unchecked")
    private void changeType(Object type) {
        later(0.6, () -> Window.getWindows().stream().map(w -> w.getScene().getRoot())
                .filter(DialogPane.class::isInstance).map(DialogPane.class::cast).findFirst()
                .ifPresentOrElse(pane -> {
                    ((ComboBox<Object>) pane.lookup(".combo-box")).setValue(type);
                    ((Button) pane.lookupButton(ButtonType.OK)).fire();
                }, () -> fail("tipo: la finestra non si apre")));
    }

    // ------------------------------------------------------------------ disegno, annulla, file

    private void design() {
        designer = ModelDesignerWindow.show(app);
        check(!designer.dirty() && !designer.stage().getTitle().endsWith("*"), "nuovo: segnato all'apertura");
        // Il modello nuovo e vuoto non si segna come modificato.
        designer.stage().getScene().getRoot().applyCss();
        designer.stage().getScene().getRoot().lookupAll(".button").stream()
                .map(javafx.scene.control.Button.class::cast)
                .filter(b -> I18n.t("model.new").equals(b.getText())).findFirst()
                .ifPresentOrElse(javafx.scene.control.Button::fire, () -> fail("nuovo: manca il pulsante"));
        check(!designer.dirty() && !designer.stage().getTitle().endsWith("*"), "nuovo: segnato come modificato");
        designer.change(m -> m.withName("Negozio"));
        designer.change(m -> m.withEntity(new Entity("clienti", "Le persone che comprano", null, null, List.of(
                Attribute.of("id", LogicalType.of(LogicalType.Kind.INTEGER), true),
                new Attribute("nome", "text(80)", true, "", "Nome e cognome"),
                Attribute.of("email", LogicalType.text(200), false),
                new Attribute("attivo", "boolean", true, "1", "")), List.of("id"),
                List.of(new DataModel.Unique("uq_clienti_email", List.of("email"))), List.of())));
        designer.change(m -> m.withEntity(Entity.of("ordini", List.of(
                Attribute.of("id", LogicalType.of(LogicalType.Kind.BIGINT), true),
                Attribute.of("importo", LogicalType.decimal(10, 2), false),
                Attribute.of("creato", LogicalType.of(LogicalType.Kind.TIMESTAMP), true),
                Attribute.of("codice", LogicalType.of(LogicalType.Kind.UUID), false),
                Attribute.of("dettagli", LogicalType.of(LogicalType.Kind.JSON), false)), List.of("id"))));
        designer.change(m -> m.withEntity(Entity.of("prodotti", List.of(
                Attribute.of("sku", LogicalType.text(20), true),
                Attribute.of("prezzo", LogicalType.decimal(8, 2), true),
                Attribute.of("foto", LogicalType.of(LogicalType.Kind.BINARY), false)), List.of("sku"))));
        designer.change(m -> m.withEntity(Entity.of("profili", List.of(
                Attribute.of("cliente_id", LogicalType.of(LogicalType.Kind.INTEGER), true),
                Attribute.of("bio", LogicalType.text(0), false)), List.of("cliente_id"))));
        // La relazione crea da sé l'attributo ordini.cliente_id, col tipo di clienti.id.
        designer.change(m -> ModelDialogs.withRelationship(m, new Relationship("fk_ordini_clienti", "ordini",
                List.of("cliente_id"), "clienti", List.of("id"), Cardinality.ONE_TO_MANY, "CASCADE", null, null)));
        designer.change(m -> ModelDialogs.withRelationship(m, new Relationship("fk_profili_clienti", "profili",
                List.of("cliente_id"), "clienti", List.of("id"), Cardinality.ONE_TO_ONE, null, null, null)));
        designer.change(m -> ModelDialogs.withRelationship(m, new Relationship("righe", "ordini", List.of(),
                "prodotti", List.of(), Cardinality.MANY_TO_MANY, null, null, "ordini_prodotti")));
        DataModel m = designer.model();
        check(m.entities().size() == 4 && m.relationships().size() == 3, "disegno: " + m.entities().size()
                + " entità, " + m.relationships().size() + " relazioni");
        check(m.entity("ordini").flatMap(e -> e.attribute("cliente_id")).map(Attribute::type).orElse("")
                .equals("integer"), "disegno: l'attributo della chiave esterna non si crea");
        designer.pane().getView().addNote("Chiedere all'amministrazione\nse servono le fatture");
        check(designer.model().notes().size() == 1, "nota: non entra nel modello");
        check(designer.undo() && designer.model().notes().isEmpty(), "annulla: la nota resta");
        check(designer.undo() && designer.model().relationships().size() == 2, "annulla: la N:M resta");
        check(designer.redo() && designer.redo() && designer.model().relationships().size() == 3
                && designer.model().notes().size() == 1, "ripeti: modello " + designer.model().relationships().size()
                + " relazioni, " + designer.model().notes().size() + " note");
        System.out.println("SMOKE modello disegno: entità=" + designer.model().entities().size() + " relazioni="
                + designer.model().relationships().size() + " note=" + designer.model().notes().size());
        later(1.0, () -> {
            designer.pane().getView().fit();
            later(0.4, () -> {
                snapshot.accept(designer.stage(), base + "-progettista.png");
                file();
            });
        });
    }

    private void file() {
        Path file = work.resolve("negozio." + ModelFile.EXTENSION);
        check(designer.dirty(), "file: il modello nuovo non risulta da salvare");
        // Il file si scrive e si legge fuori dal thread JavaFX: i controlli vengono dopo.
        designer.save(file).thenAccept(saved -> {
            check(saved, "file: non salvato");
            check(!designer.dirty(), "file: dopo il salvataggio risulta ancora da salvare");
            String first;
            try {
                first = Files.readString(file, StandardCharsets.UTF_8);
                DataModel back = ModelFile.read(file);
                check(back.equals(designer.model().canonical()), "file: il modello riletto è diverso");
                ModelFile.write(back, file);
                check(first.equals(Files.readString(file, StandardCharsets.UTF_8)), "file: due salvataggi diversi");
            } catch (Exception e) {
                fail("file: " + e);
                ddl();
                return;
            }
            designer.load(file).thenAccept(loaded -> {
                check(loaded && designer.model().entities().size() == 4 && !designer.dirty(), "file: riaperto diverso");
                try {
                    System.out.println("SMOKE modello file: " + file.getFileName() + " byte=" + Files.size(file)
                            + " righe=" + first.lines().count());
                } catch (java.io.IOException e) {
                    fail("file: " + e);
                }
                ddl();
            });
        });
    }

    // ------------------------------------------------------------------ DDL

    private void ddl() {
        ModelDdlWindow window = designer.openDdl();
        if (window == null) {
            fail("ddl: la finestra non si apre");
            compareBefore();
            return;
        }
        window.setEngine("postgresql");
        String pg = window.ddl();
        check(pg.contains("\"codice\" UUID") && pg.contains("\"dettagli\" JSONB")
                && pg.contains("CREATE TABLE \"ordini_prodotti\""), "ddl postgresql:\n" + pg);
        later(0.5, () -> {
            snapshot.accept(window.stage(), base + "-ddl-postgresql.png");
            window.setEngine("sqlite");
            String lite = window.ddl();
            check(lite.contains("CREATE TABLE \"clienti\"") && !lite.contains("COMMENT ON"), "ddl sqlite:\n" + lite);
            System.out.println("SMOKE modello ddl: postgresql righe=" + pg.lines().count() + " sqlite righe="
                    + lite.lines().count());
            later(0.4, () -> {
                snapshot.accept(window.stage(), base + "-ddl-sqlite.png");
                check(window.limits().isEmpty(), "ddl sqlite: avviso di parti che mancano: " + window.limits());
                limits(window);
            });
        });
    }

    /** Trino non ha chiavi né indici: la finestra lo dice, e prima di eseguire lo chiede vincolo per vincolo. */
    private void limits(ModelDdlWindow window) {
        rejected(window);
        window.setEngine("trino");
        DatabasePlugin trino = app.plugins().byId("trino").orElseThrow();
        int missing = ModelSchema.limits(designer.model(), trino).size();
        check(missing > 0 && window.limits().contains(" " + missing + " "), "ddl trino: avviso " + window.limits());
        check(!window.ddl().contains("PRIMARY KEY ("), "ddl trino:\n" + window.ddl());
        later(0.4, () -> {
            snapshot.accept(window.stage(), base + "-ddl-trino.png");
            Platform.runLater(() -> ask(window, trino, missing));
        });
    }

    /** DuckDB rifiuta ON DELETE CASCADE: l'avviso lo dice, e sparisce cambiando la relazione. */
    private void rejected(ModelDdlWindow window) {
        window.setEngine("duckdb");
        check(window.limits().contains("ON DELETE CASCADE") && window.limits().contains("fk_ordini_clienti"),
                "ddl duckdb: avviso " + window.limits());
        snapshot.accept(window.stage(), base + "-ddl-duckdb.png");
        Relationship cascade = designer.model().relationship("fk_ordini_clienti").orElseThrow();
        designer.change(m -> m.withRelationship(new Relationship(cascade.name(), cascade.from(),
                cascade.fromAttributes(), cascade.to(), cascade.toAttributes(), cascade.cardinality(), "RESTRICT",
                null, null)));
        check(!window.limits().contains("ON DELETE CASCADE") && window.ddl().contains("ON DELETE RESTRICT")
                && window.ddl().contains("testo senza limite di lunghezza"),
                "ddl duckdb: cambiata la relazione resta " + window.limits() + "\n" + window.ddl());
        check(designer.undo(), "ddl duckdb: la relazione non torna com'era");
    }

    private void ask(ModelDdlWindow window, DatabasePlugin trino, int missing) {
        answer(ButtonType.CANCEL, true);
        check(!window.accepts(trino), "ddl trino: «Annulla» non ferma");
        answer(ButtonType.OK, false);
        check(window.accepts(trino), "ddl trino: la conferma non fa proseguire");
        check(window.accepts(app.plugins().byId("sqlite").orElseThrow()), "ddl sqlite: chiede ciò che crea");
        System.out.println("SMOKE modello ddl trino: parti che mancano=" + missing);
        compareBefore(window);
    }

    /** Risponde alla domanda che sta per aprirsi, dopo averne controllato il testo. */
    private void answer(ButtonType type, boolean picture) {
        waitFor(() -> question() != null, 50, () -> later(0.3, () -> {
            DialogPane pane = question();
            if (pane == null) {
                fail("ddl trino: nessuna domanda");
                return;
            }
            check(pane.getContentText().contains("«clienti»") && pane.getContentText().contains("uq_clienti_email"),
                    "ddl trino: domanda " + pane.getContentText());
            if (picture) {
                snapshot.accept((Stage) pane.getScene().getWindow(), base + "-ddl-trino-domanda.png");
            }
            ((Button) pane.lookupButton(type)).fire();
        }));
    }

    private static DialogPane question() {
        return Window.getWindows().stream().filter(w -> w.isShowing() && w.getScene() != null)
                .map(w -> w.getScene().getRoot()).filter(DialogPane.class::isInstance).map(DialogPane.class::cast)
                .findFirst().orElse(null);
    }

    private void compareBefore() {
        compareBefore(null);
    }

    // ------------------------------------------------------------------ confronto, applicazione, confronto

    private void compareBefore(ModelDdlWindow ddlWindow) {
        ModelCompareWindow cmp = designer.openCompare();
        cmp.choose(target);
        waitFor(cmp::schemaReady, 100, () -> Platform.runLater(() -> cmp.compare().whenComplete((c, e) ->
                        Platform.runLater(() -> {
                            if (e != null) {
                                fail("confronto prima: " + e);
                            } else {
                                check(!c.isEmpty() && c.result().differences().size() == 5,
                                        "confronto prima: differenze " + c.result().differences().size());
                                check(c.script().contains("CREATE TABLE \"ordini_prodotti\""),
                                        "confronto prima: script\n" + c.script());
                                System.out.println("SMOKE modello confronto prima: differenze="
                                        + c.result().differences().size());
                            }
                            later(0.4, () -> {
                                snapshot.accept(cmp.stage(), base + "-confronto-prima.png");
                                apply(ddlWindow, cmp);
                            });
                        }))));
    }

    /**
     * Applica il DDL dalla finestra del DDL: la finestra delle azioni SQL si
     * apre, si fotografa e si preme «Esegui»; la conferma si accetta; il
     * messaggio di riuscita si chiude. Come farebbe l'utente.
     */
    private void apply(ModelDdlWindow ddlWindow, ModelCompareWindow cmp) {
        if (ddlWindow == null) {
            fail("applica: manca la finestra del DDL");
            reverse();
            return;
        }
        ddlWindow.target().choose(target);
        boolean[] done = {false};
        int[] presses = {0};
        waitFor(() -> ddlWindow.target().schema.getValue() != null, 100, () -> {
            autopilot(done, presses);
            Platform.runLater(() -> ddlWindow.execute(() -> {
                done[0] = true;
                System.out.println("SMOKE modello applica: eseguito dopo " + presses[0] + " conferme");
                later(0.3, () -> cmp.compare().whenComplete((c, e) -> Platform.runLater(() -> {
                    if (e != null) {
                        fail("confronto dopo: " + e);
                    } else {
                        check(c.isEmpty(), "confronto dopo: differenze " + c.result().differences());
                        check(c.script().isBlank(), "confronto dopo: script\n" + c.script());
                        System.out.println("SMOKE modello confronto dopo: vuoto=" + c.isEmpty() + " uguali="
                                + c.result().tables().size());
                    }
                    later(0.4, () -> {
                        snapshot.accept(cmp.stage(), base + "-confronto-dopo.png");
                        cmp.stage().close();
                        ddlWindow.stage().close();
                        reverse();
                    });
                })));
            }));
        });
    }

    /**
     * Preme i pulsanti delle finestre modali che si aprono: «Esegui» nella
     * finestra delle azioni SQL (dopo averla fotografata), «OK» nella
     * conferma e nel messaggio finale. Si ferma quando {@code done} è vero.
     */
    private void autopilot(boolean[] done, int[] presses) {
        later(0.4, () -> {
            if (done[0]) {
                return;
            }
            // Il prossimo giro si prenota prima di premere: le finestre modali
            // aprono un ciclo di eventi annidato e fire() torna solo alla chiusura.
            autopilot(done, presses);
            // Prima le conferme e i messaggi (stanno sopra), poi «Esegui».
            List<DialogPane> panes = new ArrayList<>();
            for (Window w : new ArrayList<>(Window.getWindows())) {
                if (w instanceof Stage s && s.isShowing() && s.getScene() != null
                        && s.getScene().getRoot() instanceof DialogPane pane) {
                    panes.add(pane);
                }
            }
            for (DialogPane pane : panes) {
                Button ok = button(pane, "OK");
                if (ok != null) {
                    presses[0]++;
                    Platform.runLater(ok::fire);
                    return;
                }
            }
            for (DialogPane pane : panes) {
                Button run = button(pane, I18n.t("objects.run"));
                if (run != null && !ranOnce[0]) {
                    ranOnce[0] = true;
                    snapshot.accept((Stage) pane.getScene().getWindow(), base + "-applica.png");
                    presses[0]++;
                    Platform.runLater(run::fire);
                    return;
                }
            }
        });
    }

    private static Button button(DialogPane pane, String text) {
        for (Node n : pane.lookupAll(".button")) {
            if (n instanceof Button b && text.equals(b.getText()) && !b.isDisabled()) {
                return b;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ dal database, esportazione

    private void reverse() {
        designer.reverse(sample, new SchemaRef(null, null)).whenComplete((r, e) -> Platform.runLater(() -> {
            if (e != null) {
                fail("dal database: " + e);
            } else {
                DataModel m = r.model();
                check(m.entity("clienti").isPresent() && m.entity("ordini").isPresent(),
                        "dal database: entità " + m.entities());
                check(m.relationships().stream().anyMatch(x -> x.from().equals("ordini") && x.to().equals("clienti")),
                        "dal database: manca la relazione ordini → clienti " + m.relationships());
                check(m.entities().stream().noneMatch(x -> x.name().equals("totali")), "dal database: la vista entra");
                System.out.println("SMOKE modello dal database: entità=" + m.entities().size() + " relazioni="
                        + m.relationships().size() + " avvisi=" + r.warnings().size());
            }
            later(1.0, () -> {
                designer.pane().getView().fit();
                later(0.4, () -> {
                    snapshot.accept(designer.stage(), base + "-dal-database.png");
                    export();
                });
            });
        }));
    }

    private void export() {
        designer.load(work.resolve("negozio." + ModelFile.EXTENSION)).thenAccept(loaded -> {
            check(loaded, "esporta: il modello non si riapre");
            later(0.5, () -> {
                try {
                    String svg = designer.pane().getView().toSvg();
                    byte[] pdf = ErPdf.of(designer.pane().getView());
                    Files.writeString(work.resolve("negozio.svg"), svg, StandardCharsets.UTF_8);
                    Files.write(work.resolve("negozio.pdf"), pdf);
                    String head = new String(pdf, 0, 8, StandardCharsets.ISO_8859_1);
                    check(head.equals("%PDF-1.4"), "pdf: intestazione " + head);
                    check(svg.contains("ordini_prodotti") || svg.contains("righe"), "svg: manca la relazione N:M");
                    System.out.println("SMOKE modello esporta: svg byte=" + svg.length() + " pdf byte=" + pdf.length
                            + " in " + work);
                } catch (Exception e) {
                    fail("esporta: " + e);
                }
                designer.stage().close();
                end();
            });
        });
    }

    // ------------------------------------------------------------------ aiuti

    private void check(boolean ok, String what) {
        if (!ok) {
            fail(what);
        }
    }

    private void fail(String what) {
        failures.add(what);
        System.out.println("SMOKE modello problema: " + what);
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
        System.out.println("SMOKE modello: problemi=" + failures);
        finish.accept(failures.isEmpty());
    }
}
