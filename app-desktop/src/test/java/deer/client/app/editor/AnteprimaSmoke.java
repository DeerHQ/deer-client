package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.app.widgets.PdfPreview;
import deer.client.app.widgets.ValueMode;
import deer.client.app.widgets.ValueViewer;
import deer.client.app.widgets.pdf.PdfCampione;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.animation.AnimationTimer;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.event.EventType;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TextArea;
import javafx.scene.image.Image;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.PickResult;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * L'anteprima con un clic, alla fine del modo «griglia», su un file
 * SQLite suo: la tabella {@code documenti} senza chiave con un PDF di tre
 * pagine e un CLOB, nel risultato di una query e nella scheda Dati; un PDF più
 * lungo dell'anteprima della griglia, con la chiave (si rilegge intero) e
 * senza (il pannello dice perché non si vede). Infine i testi lunghi, con i tempi.
 */
public final class AnteprimaSmoke {
    private static final String NOTE = "{\"titolo\": \"Contratto\", \"righe\": [\"uno\", \"due\"]}";

    /** Oltre, chi usa la finestra la vede bloccata. */
    private static final long MAX_STILL_MS = 2_000;
    private static final String WORLD = "Caffè e tè. 東京 👩🏾‍🔧 è è 🔢";
    /** I testi lunghi: il pezzo si ripete {@code times} volte, a capo ogni volta o mai. */
    private static final List<LongText> LONG_TEXTS = List.of(
            new LongText("latino a righe", "Bologna-21-vendite-2026-it", 56_000, true, "vendite"),
            new LongText("multilingue a righe", WORLD, 56_000, true, "東京"),
            new LongText("multilingue su una riga", WORLD + ". ", 56_000, false, "東京"),
            new LongText("multilingue breve su una riga", WORLD + ". ", 250, false, "東京"),
            new LongText("multilingue medio su una riga", WORLD + ". ", 500, false, "東京"));

    private record LongText(String name, String piece, int times, boolean lines, String mark) {}

    private final Stage stage;
    private final AppContext app;
    private final BiConsumer<ConnectionProfile, MetaNode> openData;
    private final BiConsumer<ConnectionProfile, String> runInEditor;
    private final Consumer<Boolean> finish;
    private final List<String> failures = new ArrayList<>();
    private ConnectionProfile profile;
    private ResultsView view;

    public AnteprimaSmoke(Stage stage, AppContext app, BiConsumer<ConnectionProfile, MetaNode> openData,
            BiConsumer<ConnectionProfile, String> runInEditor, Consumer<Boolean> finish) {
        this.stage = stage;
        this.app = app;
        this.openData = openData;
        this.runInEditor = runInEditor;
        this.finish = finish;
    }

    public void run() {
        List<String> setup;
        try {
            Path file = Files.createTempDirectory("deer-anteprima").resolve("documenti.db");
            profile = new ConnectionProfile("smoke-anteprima", "Documenti (SQLite)", "sqlite", "", 0, file.toString(),
                    "", "", Map.of(), Environment.DEV, "Prove", false, true, false, ConnectionOptions.DEFAULTS);
            app.connections().save(profile);
            HexFormat hex = HexFormat.of();
            String small = hex.formatHex(PdfCampione.pages(3, 0));
            String large = hex.formatHex(PdfCampione.pages(2, 100_000));
            setup = new ArrayList<>(List.of("CREATE TABLE documenti (nome TEXT, tipo TEXT, pdf BLOB, testo CLOB)",
                    "INSERT INTO documenti VALUES ('contratto', 'pdf', X'" + small + "', '" + NOTE + "')",
                    "CREATE TABLE rotti (id INTEGER PRIMARY KEY, testo TEXT, pdf BLOB)",
                    "INSERT INTO rotti VALUES (1, 'Inizio ' || char(127744) || char(10) || printf('%0120000d', 1),"
                            + " X'255044462D312E330A25A0A1A2A30A656E64')",
                    "CREATE TABLE grandi (id INTEGER PRIMARY KEY, pdf BLOB)",
                    "INSERT INTO grandi VALUES (1, X'" + large + "')",
                    "CREATE TABLE grandi_senza_chiave (id INTEGER, pdf BLOB)",
                    "INSERT INTO grandi_senza_chiave VALUES (1, X'" + large + "')",
                    "CREATE TABLE testi_lunghi (id INTEGER PRIMARY KEY, breve TEXT, nota TEXT)"));
            for (int i = 0; i < LONG_TEXTS.size(); i++) {
                LongText sample = LONG_TEXTS.get(i);
                setup.add("INSERT INTO testi_lunghi VALUES (" + (i + 1) + ", 'valore breve', replace(hex(zeroblob("
                        + sample.times() / 2 + ")), '0', '" + sample.piece() + "'" + (sample.lines()
                                ? " || char(13, 10)" : "") + "))");
            }
        } catch (Exception e) {
            failures.add("preparazione: " + e);
            end();
            return;
        }
        Fx.on(app.sessions().connect(profile).thenCompose(s -> execute(s, setup, 0)), s -> inEditor(), e -> {
            failures.add("preparazione: " + Fx.message(e));
            end();
        });
    }

    private static CompletableFuture<DatabaseSession> execute(DatabaseSession s, List<String> sql, int i) {
        return i >= sql.size() ? CompletableFuture.completedFuture(s)
                : s.execute(sql.get(i), new ExecutionOptions(200, 200, true)).thenCompose(r -> execute(s, sql, i + 1));
    }

    // ------------------------------------------------- risultato di una query

    private void inEditor() {
        // Le prove di prima possono aver chiuso il pannello: il clic riparte acceso.
        ClickPreview.choose(true);
        query("SELECT * FROM documenti", () -> {
            click("nome");
            later(1, () -> {
                check(!open(), "un clic su una cella normale apre il pannello");
                click("pdf");
                drawn("query", 3, () -> {
                    button("widgets.pdf.next").fire();
                    waitFor(() -> pdf().page() == 2 && dark(pdf().image()) > 0, () -> {
                        Image fitted = pdf().image();
                        button("widgets.er.zoomIn").fire();
                        waitFor(() -> pdf().image() != null && pdf().image() != fitted
                                && pdf().image().getWidth() > fitted.getWidth() * 1.1 && dark(pdf().image()) > 0,
                                this::pageKeys, "pagina 2 non ridisegnata più grande");
                    }, "pagina 2 non disegnata");
                });
            });
        });
    }

    /** La pagina si raggiunge con Tab e, con il fuoco, Pagina giù scorre fino in fondo e poi va alla successiva. */
    private void pageKeys() {
        Node page = pdf().lookup(".value-image");
        check(page.isFocusTraversable(), "la pagina del PDF si salta con Tab");
        page.requestFocus();
        int[] presses = {0};
        waitFor(() -> {
            if (pdf().page() == 2) {
                presses[0]++;
                check(page.getScene().getFocusOwner() == page, "la pagina del PDF non prende il fuoco");
                Event.fireEvent(page, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.PAGE_DOWN, false, false,
                        false, false));
            }
            return pdf().page() == 3 && dark(pdf().image()) > 0;
        }, () -> {
            System.out.println("SMOKE anteprima: Pagina giù fino alla pagina 3 volte=" + presses[0]);
            textCell();
        }, "Pagina giù non arriva alla pagina 3");
    }

    private void textCell() {
        click("testo");
        waitFor(() -> viewer().getMode() == ValueMode.JSON && viewer().lookup(".text-area") instanceof TextArea a
                && a.getText().contains("\"Contratto\""), () -> {
                    check(pdf().pages() == 0, "il PDF resta aperto su un'altra cella");
                    closed();
                }, "il CLOB non si legge nel pannello");
    }

    /** Chi chiude il pannello non se lo vede riaprire da un clic; Maiusc+Invio lo riapre. */
    private void closed() {
        view.showPanel(ResultsView.Panel.VALUE, false);
        click("pdf");
        later(1, () -> {
            check(!open(), "il pannello chiuso si riapre con un clic");
            var cells = view.grid().getSelectionModel().getSelectedCells();
            check(cells.size() == 1 && Integer.valueOf(column("pdf")).equals(cells.getFirst().getTableColumn()
                    .getUserData()), "il clic non ha scelto la cella");
            Event.fireEvent(view.grid(), new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ENTER, true, false,
                    false, false));
            check(open(), "Maiusc+Invio non riapre il pannello");
            drawn("riaperto da tastiera", 3, () -> {
                PdfPreview left = pdf();
                view.showPanel(ResultsView.Panel.VALUE, false);
                waitFor(() -> left.pages() == 0, this::inDataTab, "il PDF resta aperto a pannello chiuso");
            });
        });
    }

    // ------------------------------------------------- scheda Dati

    private void inDataTab() {
        ClickPreview.choose(true);
        openData.accept(profile, new MetaNode(MetaKind.TABLE, "documenti", null, null, null, null, "", false));
        waitFor(() -> chosen() instanceof ObjectEditorTab o && ready(find(o.getContent())), () -> {
            view = find(chosen().getContent());
            // La struttura può arrivare dopo i dati e farli rileggere.
            later(2, () -> {
                click("testo");
                waitFor(() -> open() && viewer().getMode() == ValueMode.JSON, () -> {
                    view.showPanel(ResultsView.Panel.VALUE, false);
                    ClickPreview.choose(true);
                    click("pdf");
                    drawn("scheda Dati", 3, this::large);
                }, "un clic sul CLOB non apre il pannello");
            });
        }, "scheda di documenti");
    }

    // ------------------------------------------------- PDF oltre l'anteprima

    private void large() {
        query("SELECT id, pdf FROM grandi", () -> {
            click("pdf");
            drawn("riletto intero", 2, () -> query("SELECT id, pdf FROM grandi_senza_chiave", () -> {
                click("pdf");
                waitFor(() -> open() && problem().equals(I18n.t("grid.value.onlyStart")), () -> {
                    check(viewer().getMode() == ValueMode.HEX, "un PDF a metà non è in esadecimale");
                    broken();
                }, "il pannello non dice che c'è solo l'inizio");
            }));
        });
    }

    /**
     * Dopo un PDF rovinato si sceglie un testo in più parti: dove c'era l'avviso ci sono i pulsanti delle parti, e
     * l'avviso vuoto, se resta, prende i loro clic.
     */
    private void broken() {
        query("SELECT id, testo, pdf FROM rotti", () -> {
            click("pdf");
            waitFor(() -> open() && viewer().getMode() == ValueMode.HEX && !problem().isEmpty(), () -> {
                click("testo");
                waitFor(() -> shown("Inizio"), () -> later(0.5, () -> {
                    Button next = viewer().lookupAll(".button").stream().map(b -> (Button) b)
                            .filter(b -> I18n.t("widgets.value.partNext").equals(b.getText())).findFirst().orElseThrow();
                    Point2D middle = next.localToScene(next.getWidth() / 2, next.getHeight() / 2);
                    Node notice = viewer().lookup(".value-problem");
                    check(!notice.isVisible() || !notice.contains(notice.sceneToLocal(middle)),
                            "un avviso vuoto copre «Parte successiva»");
                    longText(0);
                }), "il testo dopo il PDF rovinato non si legge nel pannello");
            }, "il pannello non dice che il PDF è rovinato");
        });
    }

    // ------------------------------------------------- testi lunghi

    /**
     * Da una cella breve a una lunga e ritorno, con il pannello aperto: quanto passa dal clic al testo
     * disegnato e quanto resta fermo al massimo il thread grafico.
     */
    private void longText(int i) {
        if (i == LONG_TEXTS.size()) {
            end();
            return;
        }
        LongText sample = LONG_TEXTS.get(i);
        query("SELECT id, breve, nota FROM testi_lunghi WHERE id = " + (i + 1), () -> {
            view.showPanel(ResultsView.Panel.VALUE, true);
            click("breve");
            waitFor(() -> shown("valore breve"), () -> timed(sample.name(), "nota", sample.mark(),
                    () -> timed(sample.name() + ", ritorno", "breve", "valore breve", () -> longText(i + 1))),
                    sample.name() + ": la cella breve non si legge nel pannello");
        });
    }

    private boolean shown(String mark) {
        return viewer() != null && viewer().lookup(".value-text") instanceof TextArea a && a.getText().contains(mark);
    }

    private void timed(String what, String column, String mark, Runnable then) {
        AtomicBoolean running = new AtomicBoolean(true);
        AtomicLong stopped = new AtomicLong();
        Thread.ofPlatform().daemon().name("smoke-testi-lunghi").start(() -> {
            while (running.get()) {
                long asked = System.nanoTime();
                CountDownLatch answered = new CountDownLatch(1);
                Platform.runLater(answered::countDown);
                try {
                    answered.await();
                    stopped.accumulateAndGet(System.nanoTime() - asked, Math::max);
                    Thread.sleep(5);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
        long start = System.nanoTime();
        long[] drawn = {0};
        // Un fotogramma dopo quello in cui il testo è nell'area: l'impaginazione è finita.
        AnimationTimer frames = new AnimationTimer() {
            private boolean ready;

            @Override
            public void handle(long now) {
                if (ready) {
                    drawn[0] = System.nanoTime() - start;
                    stop();
                }
                ready = shown(mark);
            }
        };
        click(column);
        frames.start();
        waitFor(() -> drawn[0] > 0, () -> later(0.5, () -> {
            running.set(false);
            long ready = drawn[0] / 1_000_000;
            long still = stopped.get() / 1_000_000;
            System.out.println("SMOKE testo lungo: " + what + " disegnato_ms=" + ready + " fermo_ms=" + still);
            check(still < MAX_STILL_MS, "testo lungo, " + what + ": finestra ferma per " + still + " ms");
            then.run();
        }), "testo lungo, " + what + ": non si legge nel pannello");
    }

    private void query(String sql, Runnable then) {
        Tab before = chosen();
        runInEditor.accept(profile, sql);
        waitFor(() -> chosen() instanceof SqlEditorTab e && e != before && ready(e.mainResults()), () -> {
            view = ((SqlEditorTab) chosen()).mainResults();
            later(0.5, then);
        }, sql);
    }

    // ------------------------------------------------- aiuti

    private void drawn(String where, int pages, Runnable then) {
        waitFor(() -> open() && pdf() != null && pdf().pages() == pages && dark(pdf().image()) > 0, () -> {
            System.out.println("SMOKE anteprima: " + where + " pagine=" + pdf().pages() + " pixel scuri="
                    + dark(pdf().image()));
            check(viewer().getMode() == ValueMode.PDF, where + ": modo " + viewer().getMode());
            then.run();
        }, where + ": PDF non disegnato");
    }

    private static boolean ready(ResultsView v) {
        return v != null && v.rowCount() == 1 && v.columns().size() > 1;
    }

    private static long dark(Image image) {
        long n = 0;
        if (image != null) {
            var pixels = image.getPixelReader();
            for (int y = 0; y < image.getHeight(); y++) {
                for (int x = 0; x < image.getWidth(); x++) {
                    n += (pixels.getArgb(x, y) & 0xff) < 64 ? 1 : 0;
                }
            }
        }
        return n;
    }

    private boolean open() {
        return view.isPanelOpen(ResultsView.Panel.VALUE);
    }

    private ValueViewer viewer() {
        return find(view, ValueViewer.class);
    }

    private PdfPreview pdf() {
        ValueViewer viewer = viewer();
        return viewer == null ? null : viewer.pdfPreview();
    }

    private String problem() {
        return viewer() != null && viewer().lookup(".value-problem") instanceof Label l ? l.getText() : "";
    }

    private Button button(String key) {
        return pdf().lookupAll(".button").stream().map(b -> (Button) b)
                .filter(b -> I18n.t(key).equals(b.getText())).findFirst().orElseThrow();
    }

    private int column(String label) {
        return view.columns().stream().map(c -> c.label()).toList().indexOf(label);
    }

    /**
     * Un clic del mouse sulla cella della prima riga, con gli eventi che manda la finestra. Le coordinate
     * di {@code PickResult} sono quelle della scena: con quelle della cella il punto cade fuori, e la
     * griglia non la sceglie.
     */
    private void click(String label) {
        Integer column = column(label);
        for (Node n : view.grid().lookupAll(".table-cell")) {
            if (n instanceof TableCell<?, ?> c && c.getIndex() == 0 && !c.isEmpty() && c.getTableColumn() != null
                    && column.equals(c.getTableColumn().getUserData())) {
                Point2D at = c.localToScene(5, 5);
                Point2D screen = c.localToScreen(5, 5);
                for (EventType<MouseEvent> type : List.of(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED,
                        MouseEvent.MOUSE_CLICKED)) {
                    Event.fireEvent(c, new MouseEvent(type, at.getX(), at.getY(), screen.getX(), screen.getY(),
                            MouseButton.PRIMARY, 1, false, false, false, false, type == MouseEvent.MOUSE_PRESSED,
                            false, false, false, false, true, new PickResult(c, at.getX(), at.getY())));
                }
                var cells = view.grid().getSelectionModel().getSelectedCells();
                check(cells.size() == 1 && cells.getFirst().getRow() == 0
                        && cells.getFirst().getTableColumn() == c.getTableColumn(),
                        "il clic su «" + label + "» non ha scelto la cella");
                return;
            }
        }
        failures.add("cella «" + label + "» non trovata");
    }

    private Tab chosen() {
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            Tab t = ((TabPane) n).getSelectionModel().getSelectedItem();
            if (t instanceof ObjectEditorTab || t instanceof SqlEditorTab) {
                return t;
            }
        }
        return null;
    }

    private static ResultsView find(Node node) {
        return find(node, ResultsView.class);
    }

    private static <T> T find(Node node, Class<T> type) {
        if (type.isInstance(node)) {
            return type.cast(node);
        }
        if (node instanceof Parent p) {
            for (Node c : p.getChildrenUnmodifiable()) {
                T found = find(c, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** Che cosa si vede adesso, su una riga: un rosso si deve capire dal solo log. */
    private String state() {
        try {
            Tab tab = chosen();
            String where = "scheda=" + (tab == null ? "nessuna" : tab.getClass().getSimpleName() + " «" + tab.getText()
                    + "»") + " finestra attiva=" + stage.isFocused() + " fuoco=" + stage.getScene().getFocusOwner();
            if (view == null) {
                return where + " griglia=nessuna";
            }
            where += " righe=" + view.rowCount() + " celle scelte=" + view.grid().getSelectionModel().getSelectedCells()
                    .stream().map(c -> c.getRow() + "," + c.getColumn()).toList()
                    + " in modifica=" + (view.grid().getEditingCell() != null) + " clic acceso=" + ClickPreview.active()
                    + " pannello aperto=" + open();
            ValueViewer viewer = viewer();
            if (viewer == null) {
                return where + " pannello mai mostrato";
            }
            return where + " modo=" + viewer.getMode() + " valore=«" + text(viewer, ".value-footer .value-info")
                    + "» problema=«" + problem() + "» avviso=«"
                    + (viewer.lookup(".value-text") instanceof TextArea a ? a.getPromptText() : "") + "» PDF: "
                    + (viewer.pdfPreview() == null ? "mai mostrato" : viewer.pdfPreview().state());
        } catch (RuntimeException e) {
            return "non leggibile: " + e;
        }
    }

    private static String text(Node node, String selector) {
        return node.lookup(selector) instanceof Label l ? l.getText() : "";
    }

    private void end() {
        System.out.println("SMOKE anteprima: problemi=" + failures);
        finish.accept(failures.isEmpty());
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add(what);
        }
    }

    private void waitFor(BooleanSupplier condition, Runnable then, String what) {
        poll(condition, 80, then, what);
    }

    private void poll(BooleanSupplier condition, int left, Runnable then, String what) {
        later(0.25, () -> {
            if (condition.getAsBoolean()) {
                then.run();
            } else if (left <= 0) {
                failures.add("tempo scaduto: " + what);
                System.out.println("SMOKE anteprima: tempo scaduto: " + what + ": " + state());
                end();
            } else {
                poll(condition, left - 1, then, what);
            }
        });
    }

    private void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> {
            try {
                r.run();
            } catch (RuntimeException x) {
                failures.add(String.valueOf(x));
                System.out.println("SMOKE anteprima: " + x + ": " + state());
                x.printStackTrace(System.out);
                end();
            }
        });
        p.play();
    }
}
