package deer.client.app;

import deer.client.app.editor.ResultsView;
import deer.client.app.editor.SqlEditorTab;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import deer.client.sql.StatementKind;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import javafx.animation.AnimationTimer;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.TableView;
import javafx.scene.control.skin.VirtualFlow;
import javafx.stage.Stage;

/**
 * La griglia dei risultati: quanto costa mostrare un risultato e
 * scorrerlo, con 20, 100 e 500 colonne. Si lancia con
 * {@code -PsmokeArgs="griglia-prestazioni"} sulla cartella di {@code scripts/smoke-home.py}:
 * le righe sono sintetiche e vanno direttamente alla griglia dell'editor,
 * senza database, perché qui si misura solo la griglia.
 *
 * <p>Per ogni larghezza scrive righe {@code GRIGLIA <misura> <valore>}:
 * <ul>
 * <li>{@code show<n>.prima_ms} e {@code show<n>.ripetuta_ms}: 200 righe, dal
 * richiamo di {@code show} alla fine del layout del fotogramma che le mostra
 * (CSS compreso), la prima volta e (mediana di 10) con le stesse colonne;</li>
 * <li>{@code show<n>.chiamata_ms}: la sola chiamata a {@code show}, mediana;</li>
 * <li>{@code show<n>.nuove_ms}: come {@code prima_ms}, ma a regime: mediana di
 * {@code -Dgriglia.nuove} (10) risultati con colonne diverse da quelle mostrate
 * (stesso numero, altri nomi e tipi); {@code show<n>.meno_ms}: lo stesso dopo
 * un risultato con tre quinti delle colonne, quindi con due quinti di colonne
 * create da capo;</li>
 * <li>{@code show20.scheda_ms}: il primo risultato (200 righe, 20 colonne) di una scheda
 * aperta a fine prova;</li>
 * <li>{@code riscaldo.totale_ms} e {@code riscaldo.massimo_ms}: quanto lavoro ha fatto
 * {@link deer.client.app.editor.GridWarmup} prima delle misure, e il suo passo più lungo;
 * {@code -Dgriglia.riscaldo=false} lo spegne;</li>
 * <li>{@code verticale<n>.*} e {@code orizzontale<n>.*}: tempo tra due
 * fotogrammi durante lo scorrimento continuo (media, mediana, p95, p99, massimo,
 * fotogrammi sopra 33 ms) e, in {@code lavoro_*}, quanto il thread JavaFX
 * lavora in ogni fotogramma, dal passo di scorrimento alla fine del layout.</li>
 * <li>{@code pagine.*}: un risultato da 1.000.000 di righe e 20 colonne che
 * arriva a pagine da 200 righe (il predefinito di «Righe per pagina»),
 * come con «Carica tutte»: quanto dura ogni {@code append} sul thread
 * JavaFX, all'inizio e alla fine del caricamento, e il tempo tra due
 * fotogrammi mentre le pagine arrivano; poi lo scorrimento e il salto
 * all'ultima riga. {@code -Dgriglia.pagine=0} salta questa parte,
 * {@code -Dgriglia.larghezze=} (vuoto) salta le altre.</li>
 * <li>{@code funzioni.<nome>.*}: {@code -Dgriglia.funzioni} righe (50.000) a pagine con una
 * funzione accesa che lavora sulle righe caricate: {@code nessuna}, {@code trova} (la barra
 * «Trova» aperta), {@code gruppi} (il pannello «Raggruppa»), {@code testo} (la vista a
 * testo). Quanto dura ogni {@code append} sul thread JavaFX, all'inizio e alla fine, la
 * somma, e i fotogrammi lunghi; alla fine quello che la funzione mostra si confronta con
 * lo stesso calcolo rifatto su tutte le righe. Per la vista a testo
 * {@code testo_finale_ms} e {@code testo_finale_layout_ms} dicono quanto costa portare
 * nell'area il testo che aspettava la pausa tra le pagine, e disegnarlo. {@code -Dgriglia.funzioni=0} salta questa
 * parte, {@code -Dgriglia.funzioni.testo=} sceglie le righe della sola vista a testo,
 * {@code -Dgriglia.funzioni.nomi=trova,testo} quali funzioni provare (un nome ripetuto si prova
 * di nuovo, a codice già caldo); con {@code -Dgriglia.funzioni.ordinamento=true} le pagine
 * arrivano con un ordinamento acceso su «importo», e il nome nelle righe finisce in
 * {@code _ordinata}. Con {@code -Dgriglia.funzioni.allarga=true} l'id cresce con le righe e
 * l'ultima ne ha uno più largo ancora: la vista a testo si riscrive tutta a 10.000 righe e alla
 * fine (suffisso {@code _allarga}). Per la vista a testo {@code apertura_ms} e
 * {@code apertura_layout_ms} dicono quanto costa riaprirla con tutte le righe già caricate;
 * poi {@code copia_*} («Copia» mentre il testo si riscrive) e {@code testo_scorrimento.*}. Ogni
 * intervallo oltre 33,4 ms è descritto in una riga {@code GRIGLIA-LUNGO} ({@link FotogrammiLunghi}).
 * Con {@code -Dgriglia.funzioni.scelte=25000} nella vista a testo si scelgono tutte le righe
 * appena ce ne sono almeno tante, mentre le altre pagine arrivano (suffisso {@code _scelte}):
 * {@code scelta_ms} dice quanto costa sceglierle, e alla fine devono essere ancora quelle.</li>
 * </ul>
 */
final class GrigliaPrestazioniSmoke {
    private static final int[] WIDTHS = java.util.Arrays.stream(
            System.getProperty("griglia.larghezze", "20,100,500").split(",")).filter(w -> !w.isBlank())
            .mapToInt(Integer::parseInt).toArray();
    private static final int PAGED_ROWS = Integer.getInteger("griglia.pagine", 1_000_000);
    private static final int PAGE = Integer.getInteger("griglia.pagina", 200);
    private static final int FUNCTION_ROWS = Integer.getInteger("griglia.funzioni", 50_000);
    private static final int TEXT_ROWS = Integer.getInteger("griglia.funzioni.testo", FUNCTION_ROWS);
    private static final boolean SORTED = Boolean.getBoolean("griglia.funzioni.ordinamento");
    /** La colonna «importo»: valori ripetuti e sparsi, quindi ogni pagina finisce in mezzo alle righe di prima. */
    private static final int SORT_COLUMN = 2;
    /** Valori che allargano una colonna mentre le pagine arrivano: la vista a testo si riscrive. */
    private static final boolean WIDENING = Boolean.getBoolean("griglia.funzioni.allarga");
    /** Con tante righe nella vista a testo si scelgono tutte, e le pagine continuano; 0 per non farlo. */
    private static final int CHOSEN_ROWS = Integer.getInteger("griglia.funzioni.scelte", 0);
    private static final String FIND_TEXT = "cliente 7";
    private static final int PAGED_COLUMNS = 20;
    private static final int SHOW_ROWS = 200;
    private static final int REPEATS = Integer.getInteger("griglia.ripetizioni", 10);
    private static final int FRESH = Integer.getInteger("griglia.nuove", 10);
    /** Quante misure «dopo un risultato con meno colonne»: da sole, per un profilo di quella parte. */
    private static final int FEWER = Integer.getInteger("griglia.meno", FRESH);
    /**
     * Con {@code -Dgriglia.finestre=true} ogni misura di {@code show} scrive anche
     * {@code GRIGLIA-FINESTRA <misura> <inizio> <fine>} in millisecondi dall'epoca: i campioni
     * di JFR si filtrano per orario, e si vede che cosa costa in quella sola parte.
     */
    private static final boolean WINDOWS = Boolean.getBoolean("griglia.finestre");
    /**
     * Con {@code -Dgriglia.freddo=true} la prima misura è davvero il primo risultato della
     * sessione: niente risultato piccolo prima, e niente riscaldamento della griglia. Di norma
     * le misure aspettano che {@link deer.client.app.editor.GridWarmup} abbia finito, come per
     * chi scrive la prima query; con {@code -Dgriglia.riscaldo=false} quel riscaldamento è spento.
     */
    private static final boolean COLD = Boolean.getBoolean("griglia.freddo");
    private static final boolean AT_ONCE = Boolean.getBoolean("griglia.subito");
    /**
     * Con {@code -Dgriglia.appena=true} si misura solo chi vuole un risultato nello stesso giro in cui
     * apre la scheda: la prima della sessione ({@code show20.appena_*}) e una dopo
     * ({@code show20.appena_scheda_*}). {@code totale_ms} parte prima di aprire la scheda, l'altra
     * dalla richiesta della griglia: comprende ciò che la scheda non ha ancora costruito.
     */
    private static final boolean JUST_OPENED = Boolean.getBoolean("griglia.appena");
    private static final boolean WARMUP = !COLD && !JUST_OPENED
            && Boolean.parseBoolean(System.getProperty("griglia.riscaldo", "true"));
    private static final int SCROLL_FRAMES = Integer.getInteger("griglia.fotogrammi", 300);

    private final Stage stage;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final Runnable done;
    private final List<String> failures = new ArrayList<>();
    private ResultsView view;

    GrigliaPrestazioniSmoke(Stage stage, MainWindow window, ConnectionProfile profile, Runnable done) {
        this.stage = stage;
        this.window = window;
        this.profile = profile;
        this.done = done;
    }

    List<String> failures() {
        return failures;
    }

    void run() {
        if (!WARMUP) {
            System.setProperty(deer.client.app.editor.GridWarmup.PROPERTY, "off");
        }
        open();
    }

    private void open() {
        if (JUST_OPENED) {
            justOpened("show20.appena_ms", "show20.appena_totale_ms",
                    () -> justOpened("show20.appena_scheda_ms", "show20.appena_scheda_totale_ms", this::end));
            return;
        }
        window.openEditor(profile, "SELECT 1", false);
        until(() -> !UiSmoke.editors(stage.getScene().getRoot()).isEmpty(), () -> {
            SqlEditorTab tab = UiSmoke.editors(stage.getScene().getRoot()).getFirst();
            view = tab.mainResults();
            if (COLD) {
                prepared(view, () -> {
                    print("preparazione_ms", ResultsView.lastPrepareMillis());
                    print("preparazione_pezzo_ms", ResultsView.lastPrepareLongestMillis());
                    width(0);
                });
                return;
            }
            until(deer.client.app.editor.GridWarmup::finished, () -> {
                if (WARMUP) {
                    print("riscaldo.totale_ms", deer.client.app.editor.GridWarmup.totalMillis());
                    print("riscaldo.massimo_ms", deer.client.app.editor.GridWarmup.longestMillis());
                }
                // Un primo risultato piccolo: le classi e gli stili sono già caricati quando si misura.
                view.show(result(5, 3), () -> {});
                frames(10, () -> width(0));
            });
        });
    }

    /** Apre una scheda e nello stesso giro ci mostra un risultato; misura fino alle righe disposte. */
    private void justOpened(String fromRequest, String fromOpening, Runnable then) {
        ExecutionResult.Rows r = result(SHOW_ROWS, 20);
        new AnimationTimer() {
            @Override
            public void handle(long now) {
                stop();
                long opening = System.nanoTime();
                window.openEditor(profile, "SELECT 1", false);
                SqlEditorTab tab = window.currentEditor().orElseThrow();
                long request = System.nanoTime();
                tab.mainResults().show(r, () -> {});
                Runnable[] listener = new Runnable[1];
                listener[0] = () -> {
                    long end = System.nanoTime();
                    boolean late = end - opening > 60_000_000_000L;
                    if (!late && !rowsShown(tab)) {
                        return;
                    }
                    stage.getScene().removePostLayoutPulseListener(listener[0]);
                    if (late) {
                        failures.add("il risultato chiesto appena aperta la scheda non si vede");
                        end();
                        return;
                    }
                    print(fromRequest, (end - request) / 1e6);
                    print(fromOpening, (end - opening) / 1e6);
                    // La scheda dopo si apre a questa ferma.
                    frames(60, then);
                };
                stage.getScene().addPostLayoutPulseListener(listener[0]);
            }
        }.start();
    }

    private static boolean rowsShown(SqlEditorTab tab) {
        return tab.getContent().lookup(".results .table-view") instanceof TableView<?> table
                && !table.getItems().isEmpty()
                && table.lookup(".table-row-cell") instanceof javafx.scene.layout.Region row && row.getHeight() > 0;
    }

    private void width(int i) {
        if (i >= WIDTHS.length) {
            newTab(() -> {
                if (PAGED_ROWS > 0) {
                    pages();
                } else {
                    functions(0);
                }
            });
            return;
        }
        int cols = WIDTHS[i];
        // Ogni esecuzione porta righe nuove, come una query rieseguita: le celle si aggiornano tutte.
        java.util.function.Supplier<ExecutionResult.Rows> small = () -> result(SHOW_ROWS, cols);
        if (!(COLD && i == 0)) {
            // Un risultato con colonne diverse prima: la prima misura vede colonne nuove.
            view.show(result(5, 2), () -> {});
        }
        frames(3, () -> show(cols, small, 0, new ArrayList<>(), new ArrayList<>(),
                () -> fresh("nuove", cols, cols, FRESH, 0, new ArrayList<>(),
                        () -> fresh("meno", cols, Math.max(1, cols * 3 / 5), FEWER, 0, new ArrayList<>(),
                                () -> scroll(cols, i)))));
    }

    /**
     * Il primo risultato di una scheda appena aperta, a fine prova: classi caricate e codice
     * compilato, ma tabella, intestazioni e celle mai create. È quanto resta alla prima
     * apparizione quando tutto il resto è già pagato ({@code show20.scheda_ms}).
     */
    private void newTab(Runnable then) {
        if (WIDTHS.length == 0) {
            then.run();
            return;
        }
        int tabs = UiSmoke.editors(stage.getScene().getRoot()).size();
        window.openEditor(profile, "SELECT 2", false);
        until(() -> newest() != null && UiSmoke.editors(stage.getScene().getRoot()).size() > tabs,
                () -> prepared(newest(), () -> {
            ResultsView fresh = newest();
            // Preparata e tornata vuota: chi guarda non vede le righe inventate.
            if (!AT_ONCE && !fresh.prepared() || !fresh.columns().isEmpty() || fresh.rowCount() != 0) {
                failures.add("la griglia della scheda nuova non è preparata e vuota: colonne "
                        + fresh.columns().size() + ", righe " + fresh.rowCount());
            }
            ExecutionResult.Rows r = result(SHOW_ROWS, 20);
            long[] t0 = {0};
            Runnable[] listener = new Runnable[1];
            listener[0] = () -> {
                stage.getScene().removePostLayoutPulseListener(listener[0]);
                print("show20.scheda_ms", (System.nanoTime() - t0[0]) / 1e6);
                print("show20.scheda_preparazione_ms", ResultsView.lastPrepareMillis());
                print("show20.scheda_preparazione_pezzo_ms", ResultsView.lastPrepareLongestMillis());
                view = fresh;
                frames(2, then);
            };
            new AnimationTimer() {
                @Override
                public void handle(long now) {
                    stop();
                    t0[0] = System.nanoTime();
                    fresh.show(r, () -> {});
                    stage.getScene().addPostLayoutPulseListener(listener[0]);
                }
            }.start();
        }));
    }

    /** La griglia dell'ultima scheda aperta, se è nella scena. */
    private ResultsView newest() {
        return UiSmoke.editors(stage.getScene().getRoot()).stream().map(SqlEditorTab::mainResults)
                .filter(v -> v != view && v.getScene() != null).reduce((a, b) -> b).orElse(null);
    }

    /**
     * Aspetta che la griglia si sia preparata, a scheda ferma; con
     * {@code -Dgriglia.subito=true} no: è chi esegue appena la scheda appare.
     */
    private void prepared(ResultsView grid, Runnable then) {
        if (AT_ONCE) {
            frames(10, then);
        } else {
            until(grid::prepared, () -> frames(10, then));
        }
    }

    /**
     * Colonne nuove a ogni misura: prima un risultato con altre colonne (stessi tipi,
     * altri nomi e altro ordine), poi quello misurato. La prima apparizione
     * ({@code prima_ms}) paga anche classi e stili mai visti; questa è la mediana a regime.
     * Con {@code before} minore di {@code cols} il risultato di prima ha meno colonne:
     * quelle in più sono oggetti nuovi, con celle nuove ({@code meno_ms}).
     */
    private void fresh(String name, int cols, int before, int count, int n, List<Double> layout,
            Runnable then) {
        if (n >= count) {
            if (!layout.isEmpty()) {
                print("show" + cols + "." + name + "_ms", median(layout));
                print("show" + cols + "." + name + "_max_ms", layout.stream().mapToDouble(d -> d).max().orElse(0));
            }
            then.run();
            return;
        }
        view.show(result(SHOW_ROWS, before, n, 3), () -> {});
        ExecutionResult.Rows r = result(SHOW_ROWS, cols);
        frames(3, () -> {
            long[] t0 = {0};
            Runnable[] listener = new Runnable[1];
            listener[0] = () -> {
                stage.getScene().removePostLayoutPulseListener(listener[0]);
                layout.add((System.nanoTime() - t0[0]) / 1e6);
                window("show" + cols + "." + name, t0[0]);
                frames(2, () -> fresh(name, cols, before, count, n + 1, layout, then));
            };
            new AnimationTimer() {
                @Override
                public void handle(long now) {
                    stop();
                    t0[0] = System.nanoTime();
                    view.show(r, () -> {});
                    stage.getScene().addPostLayoutPulseListener(listener[0]);
                }
            }.start();
        });
    }

    /** Mostra lo stesso risultato {@code 1 + REPEATS} volte e misura fino alla fine del layout. */
    private void show(int cols, java.util.function.Supplier<ExecutionResult.Rows> fresh, int n, List<Double> layout, List<Double> call,
            Runnable then) {
        if (n > REPEATS) {
            print("show" + cols + ".prima_ms", layout.getFirst());
            print("show" + cols + ".prima_chiamata_ms", call.getFirst());
            List<Double> again = layout.subList(1, layout.size());
            print("show" + cols + ".ripetuta_ms", median(again));
            print("show" + cols + ".ripetuta_max_ms", again.stream().mapToDouble(d -> d).max().orElse(0));
            print("show" + cols + ".chiamata_ms", median(call.subList(1, call.size())));
            then.run();
            return;
        }
        ExecutionResult.Rows r = fresh.get();
        long[] t0 = {0};
        Runnable[] listener = new Runnable[1];
        listener[0] = () -> {
            stage.getScene().removePostLayoutPulseListener(listener[0]);
            layout.add((System.nanoTime() - t0[0]) / 1e6);
            window("show" + cols + (n == 0 ? ".prima" : ".ripetuta"), t0[0]);
            frames(2, () -> show(cols, fresh, n + 1, layout, call, then));
        };
        new AnimationTimer() {
            @Override
            public void handle(long now) {
                stop();
                t0[0] = System.nanoTime();
                view.show(r, () -> {});
                call.add((System.nanoTime() - t0[0]) / 1e6);
                stage.getScene().addPostLayoutPulseListener(listener[0]);
            }
        }.start();
    }

    private void scroll(int cols, int i) {
        int rows = switch (cols) {
            case 20 -> 100_000;
            case 100 -> 20_000;
            default -> 5_000;
        };
        view.show(result(rows, cols), () -> {});
        frames(10, () -> {
            TableView<?> table = table();
            if (!(table.lookup(".virtual-flow") instanceof VirtualFlow<?> flow)) {
                failures.add("la griglia non ha un VirtualFlow");
                width(i + 1);
                return;
            }
            sample("verticale" + cols, () -> flow.scrollPixels(24), () -> {
                ScrollBar h = horizontal(table);
                if (h == null || h.getMax() <= h.getMin()) {
                    width(i + 1);
                    return;
                }
                h.setValue(h.getMin());
                double step = (h.getMax() - h.getMin()) / SCROLL_FRAMES;
                sample("orizzontale" + cols, () -> h.setValue(Math.min(h.getMax(), h.getValue() + step)),
                        () -> width(i + 1));
            });
        });
    }

    private void end() {
        System.out.println("GRIGLIA esito=" + (failures.isEmpty() ? "OK" : "FALLITA " + failures));
        done.run();
    }

    /**
     * Un milione di righe a pagine. Ogni pagina nasce su un altro thread e arriva con
     * {@code Platform.runLater}, come da una sessione; la successiva si chiede quando
     * la precedente è nella griglia, come fa «Carica tutte».
     */
    private long gcBefore;

    private void pages() {
        view.show(result(5, 2), () -> {});
        ExecutionResult.Rows first = page(0, true);
        List<Double> appends = new ArrayList<>(PAGED_ROWS / PAGE + 1);
        List<Double> gaps = new ArrayList<>();
        long[] started = {0};
        AnimationTimer watch = new AnimationTimer() {
            private long last;

            @Override
            public void handle(long now) {
                if (last != 0) {
                    gaps.add((now - last) / 1e6);
                }
                last = now;
            }
        };
        java.util.concurrent.ExecutorService session = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "griglia-pagine");
            t.setDaemon(true);
            return t;
        });
        int[] loaded = {0};
        Runnable[] next = new Runnable[1];
        next[0] = () -> session.execute(() -> {
            int from = loaded[0];
            ExecutionResult.Rows page = page(from, from + PAGE < PAGED_ROWS);
            javafx.application.Platform.runLater(() -> {
                long t0 = System.nanoTime();
                view.append(page);
                appends.add((System.nanoTime() - t0) / 1e6);
                loaded[0] = from + page.rows().size();
                if (page.hasMore()) {
                    next[0].run();
                    return;
                }
                session.shutdown();
                // Due fotogrammi ancora: il layout dell'ultima pagina sta nei tempi tra fotogrammi.
                frames(2, () -> {
                    watch.stop();
                    pagesLoaded(appends, gaps, (System.nanoTime() - started[0]) / 1e6);
                });
            });
        });
        frames(3, () -> {
            gcBefore = gcMillis();
            started[0] = System.nanoTime();
            watch.start();
            view.show(first, () -> {});
            loaded[0] = first.rows().size();
            next[0].run();
        });
    }

    /** Il tempo passato finora nelle raccolte della memoria, in ms. */
    private static long gcMillis() {
        long total = 0;
        for (java.lang.management.GarbageCollectorMXBean gc : java.lang.management.ManagementFactory
                .getGarbageCollectorMXBeans()) {
            total += Math.max(0, gc.getCollectionTime());
        }
        return total;
    }

    private void pagesLoaded(List<Double> appends, List<Double> gaps, double totalMs) {
        TableView<?> table = table();
        if (table.getItems().size() != PAGED_ROWS) {
            failures.add("righe nella griglia: " + table.getItems().size() + ", attese " + PAGED_ROWS);
        }
        int tenth = Math.max(1, appends.size() / 10);
        print("pagine.righe", table.getItems().size());
        print("pagine.caricamento_ms", totalMs);
        print("pagine.append_inizio_ms", median(appends.subList(0, tenth)));
        print("pagine.append_fine_ms", median(appends.subList(appends.size() - tenth, appends.size())));
        double longest = appends.stream().mapToDouble(d -> d).max().orElse(0);
        print("pagine.append_massimo_ms", longest);
        // Dove cade l'append più lungo e quanti passano un fotogramma: una pausa isolata o un costo che cresce.
        print("pagine.append_massimo_pagina", appends.indexOf(longest));
        print("pagine.append_sopra16", appends.stream().filter(a -> a > 16.7).count());
        print("pagine.gc_ms", gcMillis() - gcBefore);
        List<Double> s = gaps.stream().sorted().toList();
        print("pagine.fotogrammi", s.size());
        print("pagine.fotogramma_p95_ms", s.get((int) Math.ceil(s.size() * 0.95) - 1));
        print("pagine.fotogramma_p99_ms", s.get((int) Math.ceil(s.size() * 0.99) - 1));
        print("pagine.fotogramma_massimo_ms", s.getLast());
        print("pagine.sopra33", s.stream().filter(f -> f > 33.4).count());
        print("pagine.sopra100", s.stream().filter(f -> f > 100).count());
        if (!(table.lookup(".virtual-flow") instanceof VirtualFlow<?> flow)) {
            failures.add("la griglia non ha un VirtualFlow");
            end();
            return;
        }
        frames(5, () -> sample("pagine.verticale", () -> flow.scrollPixels(24), () -> {
            // Il salto all'ultima riga: dal richiamo alla fine del layout del fotogramma che la mostra.
            long t0 = System.nanoTime();
            Runnable[] listener = new Runnable[1];
            listener[0] = () -> {
                stage.getScene().removePostLayoutPulseListener(listener[0]);
                print("pagine.ultima_riga_ms", (System.nanoTime() - t0) / 1e6);
                frames(2, () -> functions(0));
            };
            stage.getScene().addPostLayoutPulseListener(listener[0]);
            table.scrollTo(table.getItems().size() - 1);
        }));
    }

    private static final String[] FUNCTIONS = java.util.Arrays.stream(
            System.getProperty("griglia.funzioni.nomi", "nessuna,trova,gruppi,testo").split(","))
            .filter(w -> !w.isBlank()).toArray(String[]::new);

    /**
     * Le funzioni che lavorano sulle righe caricate, una alla volta: la funzione si accende sulla
     * prima pagina, poi le altre arrivano come con «Carica tutte». Alla fine ciò che la funzione
     * mostra deve essere quello che darebbe rifatta da capo su tutte le righe.
     */
    private void functions(int i) {
        if (FUNCTION_ROWS <= 0 || i >= FUNCTIONS.length) {
            end();
            return;
        }
        String name = FUNCTIONS[i];
        int total = name.equals("testo") ? TEXT_ROWS : FUNCTION_ROWS;
        if (total <= 0) {
            functions(i + 1);
            return;
        }
        view.show(result(5, 2), () -> {});
        // La griglia si prende adesso: con la vista a testo non è nella scena.
        TableView<?> grid = table();
        ExecutionResult.Rows first = page(0, true, total);
        if (WIDENING) {
            widen(first.rows(), 0, total);
        } else if (choosing(name)) {
            number(first.rows(), 0);
        }
        grid.getSortOrder().clear();
        List<Double> appends = new ArrayList<>(total / PAGE + 1);
        List<Double> gaps = new ArrayList<>();
        long[] started = {0};
        FotogrammiLunghi longFrames = new FotogrammiLunghi(stage.getScene());
        AnimationTimer watch = new AnimationTimer() {
            private long last;

            @Override
            public void handle(long now) {
                if (last != 0) {
                    gaps.add((now - last) / 1e6);
                }
                longFrames.tick(appends.size());
                last = now;
            }
        };
        java.util.concurrent.ExecutorService session = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "griglia-funzioni");
            t.setDaemon(true);
            return t;
        });
        int[] loaded = {0};
        Runnable[] next = new Runnable[1];
        next[0] = () -> session.execute(() -> {
            int from = loaded[0];
            ExecutionResult.Rows page = page(from, from + PAGE < total, total);
            if (WIDENING) {
                widen(page.rows(), from, total);
            } else if (choosing(name)) {
                number(page.rows(), from);
            }
            javafx.application.Platform.runLater(() -> {
                long t0 = System.nanoTime();
                long cpu0 = FotogrammiLunghi.cpu();
                view.append(page);
                long took = System.nanoTime() - t0;
                appends.add(took / 1e6);
                longFrames.append(took, FotogrammiLunghi.cpu() - cpu0);
                loaded[0] = from + page.rows().size();
                if (choosing(name) && chosenText == null && loaded[0] >= CHOSEN_ROWS) {
                    chooseAll();
                }
                if (page.hasMore()) {
                    next[0].run();
                    return;
                }
                session.shutdown();
                double loadedMs = (System.nanoTime() - started[0]) / 1e6;
                // Il testo di un risultato grande si scrive fuori dal thread JavaFX: può arrivare dopo
                // l'ultima pagina, e il fotogramma in cui entra nella lista conta con gli altri.
                until(() -> !name.equals("testo") || listed() == total + 2, () -> frames(2, () -> {
                    watch.stop();
                    longFrames.stop("funzioni." + name + suffix(name));
                    functionLoaded(i, total, grid, appends, gaps, loadedMs);
                }));
            });
        });
        frames(3, () -> {
            view.show(first, () -> {});
            loaded[0] = first.rows().size();
            if (SORTED) {
                sort(grid);
            }
            switch (name) {
                case "trova" -> {
                    view.features().openFind();
                    view.features().findBar().findField().setText(FIND_TEXT);
                }
                case "gruppi" -> {
                    view.showPanel(ResultsView.Panel.GROUP, true);
                    UiSmoke.findNode(view, deer.client.app.grid.GroupingPanel.class)
                            .setGroupColumns(List.of(first.columns().get(1).label()));
                }
                case "testo" -> view.setTextView(true);
                default -> { }
            }
            // La funzione accesa si disegna, poi partono le pagine.
            frames(3, () -> {
                gcBefore = gcMillis();
                started[0] = System.nanoTime();
                longFrames.start();
                watch.start();
                next[0].run();
            });
        });
    }

    private void functionLoaded(int i, int total, TableView<?> grid, List<Double> appends, List<Double> gaps,
            double totalMs) {
        String name = FUNCTIONS[i];
        String p = "funzioni." + name + suffix(name) + ".";
        @SuppressWarnings("unchecked")
        List<List<Object>> rows = (List<List<Object>>) grid.getItems();
        if (rows.size() != total) {
            failures.add(name + ": righe nella griglia " + rows.size() + ", attese " + total);
        }
        int tenth = Math.max(1, appends.size() / 10);
        print(p + "righe", rows.size());
        print(p + "caricamento_ms", totalMs);
        print(p + "append_inizio_ms", median(appends.subList(0, tenth)));
        print(p + "append_fine_ms", median(appends.subList(appends.size() - tenth, appends.size())));
        print(p + "append_massimo_ms", appends.stream().mapToDouble(d -> d).max().orElse(0));
        print(p + "append_somma_ms", appends.stream().mapToDouble(d -> d).sum());
        print(p + "append_sopra16", appends.stream().filter(a -> a > 16.7).count());
        print(p + "append_massimo_pagina",
                appends.indexOf(appends.stream().mapToDouble(d -> d).max().orElse(0)));
        print(p + "gc_ms", gcMillis() - gcBefore);
        List<Double> s = gaps.stream().sorted().toList();
        print(p + "fotogrammi", s.size());
        print(p + "fotogramma_massimo_ms", s.isEmpty() ? 0 : s.getLast());
        print(p + "sopra33", s.stream().filter(f -> f > 33.4).count());
        print(p + "sopra50", s.stream().filter(f -> f > 50).count());
        print(p + "sopra100", s.stream().filter(f -> f > 100).count());
        if (SORTED) {
            for (int r = 1; r < rows.size(); r++) {
                if (((BigDecimal) rows.get(r - 1).get(SORT_COLUMN))
                        .compareTo((BigDecimal) rows.get(r).get(SORT_COLUMN)) > 0) {
                    failures.add(name + ": le righe non sono ordinate alla riga " + r);
                    break;
                }
            }
        }
        List<ColumnInfo> columns = page(0, true, total).columns();
        switch (name) {
            case "trova" -> {
                var features = view.features();
                List<deer.client.app.grid.GridFind.Match> got = List.copyOf(features.findMatches());
                String status = features.findBar().status();
                // La ricerca rifatta da capo, come dopo un tasto nella barra.
                features.findBar().search();
                print(p + "corrispondenze", got.size());
                if (got.isEmpty() || !got.equals(features.findMatches())) {
                    failures.add("trova: " + got.size() + " corrispondenze a pagine, "
                            + features.findMatches().size() + " cercando da capo");
                }
                // «1 di 3.127»: il numero è scritto con il separatore delle migliaia.
                if (!status.replaceAll("[^0-9 ]", "").contains(String.valueOf(got.size()))) {
                    failures.add("trova: lo stato «" + status + "» non dice " + got.size());
                }
                features.findBar().close();
            }
            case "gruppi" -> {
                var panel = UiSmoke.findNode(view, deer.client.app.grid.GroupingPanel.class);
                List<Integer> sum = new ArrayList<>();
                for (int c = 0; c < columns.size(); c++) {
                    if (c != 1 && deer.client.app.grid.GridValues.isNumericType(columns.get(c).jdbcType())) {
                        sum.add(c);
                    }
                }
                var expected = deer.client.app.grid.Grouping.group(rows, List.of(1), sum);
                print(p + "gruppi", panel.groups().size());
                if (expected.isEmpty() || !expected.equals(panel.groups())) {
                    failures.add("gruppi: il pannello non mostra i gruppi di tutte le righe");
                }
                view.showPanel(ResultsView.Panel.GROUP, false);
            }
            case "testo" -> {
                var text = UiSmoke.findNode(view, deer.client.app.features.TextResultsView.class);
                String expected = deer.client.app.features.TextTable.format(columns, rows,
                        deer.client.app.features.TextTable.DEFAULT_MAX_WIDTH);
                // La lista ha già tutte le righe, senza chiedere il testo.
                if (text.lookup(".list-view") instanceof javafx.scene.control.ListView<?> list
                        && list.getItems().size() != total + 2) {
                    failures.add("testo: righe nella lista " + list.getItems().size() + ", attese " + (total + 2));
                }
                checkChosen(p, list(text));
                // Il testo delle ultime pagine entra nell'area qui, se aspettava: quanto costa, layout compreso.
                long t0 = System.nanoTime();
                String got = text.text();
                print(p + "testo_finale_ms", (System.nanoTime() - t0) / 1e6);
                print(p + "caratteri", got.length());
                if (!expected.equals(got)) {
                    failures.add("testo: la vista a testo non è il testo di tutte le righe");
                }
                Runnable[] listener = new Runnable[1];
                listener[0] = () -> {
                    stage.getScene().removePostLayoutPulseListener(listener[0]);
                    print(p + "testo_finale_layout_ms", (System.nanoTime() - t0) / 1e6);
                    view.setTextView(false);
                    frames(3, () -> reopenText(p, total, () -> functions(i + 1)));
                };
                textList = list(text);
                stage.getScene().addPostLayoutPulseListener(listener[0]);
                javafx.application.Platform.requestNextPulse();
                return;
            }
            default -> { }
        }
        frames(3, () -> functions(i + 1));
    }

    private static String suffix(String name) {
        return (SORTED ? "_ordinata" : "") + (WIDENING ? "_allarga" : "")
                + (choosing(name) ? "_scelte" : "");
    }

    /** Vero se in questa funzione si scelgono tutte le righe durante il caricamento. */
    private static boolean choosing(String name) {
        return CHOSEN_ROWS > 0 && name.equals("testo");
    }

    /** Il testo delle righe scelte durante il caricamento, o null se non si è ancora scelto. */
    private List<Object> chosenText;
    private double chooseMs;

    /** Ctrl+A nella vista a testo mentre le pagine arrivano: con un ordinamento ogni pagina sposta le righe scelte. */
    private void chooseAll() {
        var list = list(UiSmoke.findNode(view, deer.client.app.features.TextResultsView.class));
        chosenText = new ArrayList<>(list.getItems());
        long t0 = System.nanoTime();
        list.getSelectionModel().selectAll();
        chooseMs = (System.nanoTime() - t0) / 1e6;
    }

    /**
     * Le righe scelte sono ancora le stesse, nello stesso ordine, anche se altre sono entrate in mezzo.
     * Il testo basta a dirlo perché {@link #number} lo rende diverso a ogni riga.
     */
    private void checkChosen(String p, javafx.scene.control.ListView<?> list) {
        if (CHOSEN_ROWS <= 0) {
            return;
        }
        if (chosenText == null) {
            failures.add("testo: le righe non sono state scelte");
            return;
        }
        List<Integer> indices = new ArrayList<>(list.getSelectionModel().getSelectedIndices());
        indices.sort(null);
        List<Object> now = new ArrayList<>(indices.size());
        for (int i : indices) {
            now.add(list.getItems().get(i));
        }
        print(p + "scelta_ms", chooseMs);
        print(p + "scelte", now.size());
        if (!now.equals(chosenText)) {
            failures.add("testo: righe scelte alla fine " + now.size() + ", attese le stesse "
                    + chosenText.size());
        }
        list.getSelectionModel().clearSelection();
        chosenText = null;
    }

    /** La lista della vista a testo presa prima di toglierla dalla scena. */
    private javafx.scene.control.ListView<?> textList;

    /** Le righe nella lista della vista a testo, o -1 se la vista non c'è. */
    private int listed() {
        var text = UiSmoke.findNode(view, deer.client.app.features.TextResultsView.class);
        return text != null && text.lookup(".list-view") instanceof javafx.scene.control.ListView<?> list
                ? list.getItems().size() : -1;
    }

    /**
     * Riapre la vista a testo con tutte le righe già caricate: il testo si
     * riscrive da capo. {@code apertura_ms} è la chiamata sul thread JavaFX,
     * {@code apertura_testo_ms} fino al testo intero nella lista, e
     * {@code apertura_fotogramma_massimo_ms} il fermo più lungo nel frattempo.
     */
    private void reopenText(String p, int total, Runnable then) {
        var text = UiSmoke.findNode(view, deer.client.app.features.TextResultsView.class);
        // La vista tolta dalla scena c'è ancora: la si trova riaprendola, o la si era già presa.
        javafx.scene.control.ListView<?> list = text == null ? textList : list(text);
        double[] longest = {0};
        long[] last = {0};
        FotogrammiLunghi longFrames = new FotogrammiLunghi(stage.getScene());
        AnimationTimer watch = new AnimationTimer() {
            @Override
            public void handle(long now) {
                longFrames.tick(0);
                long t = System.nanoTime();
                longest[0] = Math.max(longest[0], (t - last[0]) / 1e6);
                last[0] = t;
            }
        };
        boolean[] written = {false};
        long[] t0 = {0};
        javafx.collections.ListChangeListener<Object> changed = c -> {
            if (!written[0] && c.getList().size() == total + 2) {
                written[0] = true;
                print(p + "apertura_testo_ms", (System.nanoTime() - t0[0]) / 1e6);
            }
        };
        list.getItems().addListener(changed);
        long gc0 = gcMillis();
        longFrames.start();
        watch.start();
        t0[0] = System.nanoTime();
        last[0] = t0[0];
        longFrames.tick(0);
        view.setTextView(true);
        print(p + "apertura_ms", (System.nanoTime() - t0[0]) / 1e6);
        Runnable[] listener = new Runnable[1];
        listener[0] = () -> {
            stage.getScene().removePostLayoutPulseListener(listener[0]);
            print(p + "apertura_layout_ms", (System.nanoTime() - t0[0]) / 1e6);
            until(() -> written[0], () -> frames(3, () -> {
                watch.stop();
                list.getItems().removeListener(changed);
                print(p + "apertura_fotogramma_massimo_ms", longest[0]);
                print(p + "apertura_gc_ms", gcMillis() - gc0);
                longFrames.stop(p + "apertura");
                var shown = UiSmoke.findNode(view, deer.client.app.features.TextResultsView.class);
                if (shown.rowCount() != total) {
                    failures.add("testo riaperto: righe " + shown.rowCount() + ", attese " + total);
                }
                copyText(p, shown, () -> scrollText(p, shown, () -> {
                    view.setTextView(false);
                    frames(3, then);
                }));
            }));
        };
        stage.getScene().addPostLayoutPulseListener(listener[0]);
        javafx.application.Platform.requestNextPulse();
    }

    /**
     * «Copia» premuto mentre il testo si riscrive: {@code copia_ms} è quanto
     * tiene il thread JavaFX, {@code copia_appunti_ms} quando il testo è negli
     * appunti, {@code copia_fotogramma_massimo_ms} il fermo più lungo fino alla
     * fine di tutte le riscritture. La larghezza massima poi torna quella di prima.
     * Che la copia è finita lo dice la vista: rileggere milioni di caratteri dagli
     * appunti ferma il thread JavaFX, e finirebbe nei fotogrammi misurati.
     * La prova li rilegge dopo la misura, e {@code copia_rilettura_ms} dice quanto costa.
     */
    private void copyText(String p, deer.client.app.features.TextResultsView text, Runnable then) {
        var copy = text.lookupAll(".button").stream()
                .filter(b -> b instanceof javafx.scene.control.Button x && I18n.t("features.copy").equals(x.getText()))
                .map(javafx.scene.control.Button.class::cast).findFirst().orElse(null);
        if (copy == null) {
            failures.add("testo: il pulsante «Copia» non si trova");
            then.run();
            return;
        }
        var clipboard = javafx.scene.input.Clipboard.getSystemClipboard();
        javafx.scene.input.ClipboardContent sentinel = new javafx.scene.input.ClipboardContent();
        sentinel.putString("-");
        clipboard.setContent(sentinel);
        text.setMaxColumnWidth(deer.client.app.features.TextTable.DEFAULT_MAX_WIDTH + 1);
        double[] longest = {0};
        long[] over50 = {0};
        long[] last = {System.nanoTime()};
        FotogrammiLunghi longFrames = new FotogrammiLunghi(stage.getScene());
        AnimationTimer watch = new AnimationTimer() {
            @Override
            public void handle(long now) {
                longFrames.tick(0);
                long t = System.nanoTime();
                longest[0] = Math.max(longest[0], (t - last[0]) / 1e6);
                if (t - last[0] > 50_000_000) {
                    over50[0]++;
                }
                last[0] = t;
            }
        };
        longFrames.start();
        watch.start();
        long t0 = System.nanoTime();
        longFrames.tick(0);
        copy.fire();
        print(p + "copia_ms", (System.nanoTime() - t0) / 1e6);
        // Senza questa etichetta la vista è quella di prima: «Copia» finisce dentro fire().
        var state = (javafx.scene.control.Label) text.lookup(".copy-state");
        until(() -> state == null || !I18n.t("features.text.copying").equals(state.getText()), () -> {
            print(p + "copia_appunti_ms", (System.nanoTime() - t0) / 1e6);
            until(() -> !text.formatting(), () -> {
                text.setMaxColumnWidth(deer.client.app.features.TextTable.DEFAULT_MAX_WIDTH);
                until(() -> !text.formatting(), () -> frames(10, () -> {
                    watch.stop();
                    print(p + "copia_fotogramma_massimo_ms", longest[0]);
                    print(p + "copia_sopra50", over50[0]);
                    longFrames.stop(p + "copia");
                    long read = System.nanoTime();
                    String copied = clipboard.getString();
                    print(p + "copia_rilettura_ms", (System.nanoTime() - read) / 1e6);
                    long copiedLines = copied == null ? 0 : copied.chars().filter(c -> c == '\n').count();
                    if (copiedLines != text.rowCount() + 2) {
                        failures.add("testo: righe negli appunti " + copiedLines + ", attese "
                                + (text.rowCount() + 2));
                    }
                    frames(3, then);
                }));
            });
        });
    }

    /** Lo scorrimento della vista a testo con tutte le righe, come quello della griglia. */
    private void scrollText(String p, deer.client.app.features.TextResultsView text, Runnable then) {
        if (!(list(text).lookup(".virtual-flow") instanceof VirtualFlow<?> flow)) {
            failures.add("la vista a testo non ha un VirtualFlow");
            then.run();
            return;
        }
        FotogrammiLunghi longFrames = new FotogrammiLunghi(stage.getScene());
        AnimationTimer watch = new AnimationTimer() {
            @Override
            public void handle(long now) {
                longFrames.tick(0);
            }
        };
        longFrames.start();
        watch.start();
        sample(p + "testo_scorrimento", () -> flow.scrollPixels(24), () -> frames(3, () -> {
            watch.stop();
            longFrames.stop(p + "testo_scorrimento");
            then.run();
        }));
    }

    private static javafx.scene.control.ListView<?> list(deer.client.app.features.TextResultsView text) {
        return (javafx.scene.control.ListView<?>) text.lookup(".list-view");
    }

    /** L'id è il numero della riga, e quello dell'ultima è più largo di tutti. */
    private static void widen(List<List<Object>> rows, int from, int total) {
        for (int r = 0; r < rows.size(); r++) {
            rows.get(r).set(0, from + r == total - 1 ? 1_000_000L : (long) (from + r));
        }
    }

    /**
     * L'id è il numero della riga, sempre di sette cifre: ogni riga ha un testo solo suo e la colonna
     * non si allarga. I valori di {@link #result} si ripetono ogni 64 righe, e con un ordinamento una
     * scelta finita su righe vicine a quelle giuste avrebbe lo stesso testo.
     */
    private static void number(List<List<Object>> rows, int from) {
        for (int r = 0; r < rows.size(); r++) {
            rows.get(r).set(0, 1_000_000L + from + r);
        }
    }

    /** Accende l'ordinamento sulle righe caricate, come un clic sull'intestazione. */
    @SuppressWarnings("unchecked")
    private void sort(TableView<?> grid) {
        TableView<List<Object>> table = (TableView<List<Object>>) grid;
        table.getColumns().stream().filter(c -> Integer.valueOf(SORT_COLUMN).equals(c.getUserData()))
                .findFirst().ifPresentOrElse(c -> table.getSortOrder().add(c),
                        () -> failures.add("la griglia non ha la colonna da ordinare"));
    }

    private static ExecutionResult.Rows page(int from, boolean more) {
        return page(from, more, PAGED_ROWS);
    }

    private static ExecutionResult.Rows page(int from, boolean more, int total) {
        ExecutionResult.Rows all = result(Math.min(PAGE, total - from), PAGED_COLUMNS, from);
        return new ExecutionResult.Rows(all.sql(), all.kind(), all.elapsed(), all.warnings(), all.columns(),
                all.rows(), more);
    }

    private void sample(String name, Runnable step, Runnable then) {
        List<Double> frames = new ArrayList<>(SCROLL_FRAMES);
        // Il lavoro del thread JavaFX in un fotogramma: dal passo di scorrimento alla fine del layout
        // (CSS compreso), senza il disegno. Il tempo tra due fotogrammi non scende sotto il periodo
        // del battito (16,7 ms a 60 Hz) per quanto poco si lavori: questo dice quanto margine resta.
        List<Double> work = new ArrayList<>(SCROLL_FRAMES);
        long[] t0 = {0};
        Runnable laidOut = () -> {
            if (t0[0] != 0) {
                work.add((System.nanoTime() - t0[0]) / 1e6);
                t0[0] = 0;
            }
        };
        stage.getScene().addPostLayoutPulseListener(laidOut);
        new AnimationTimer() {
            private long last;

            @Override
            public void handle(long now) {
                if (last != 0) {
                    frames.add((now - last) / 1e6);
                }
                last = now;
                if (frames.size() >= SCROLL_FRAMES) {
                    stop();
                    stage.getScene().removePostLayoutPulseListener(laidOut);
                    List<Double> s = frames.stream().sorted().toList();
                    // Un fotogramma per ogni giro dello schermo, anche quando gli intervalli oscillano?
                    print(name + ".media_ms", frames.stream().mapToDouble(d -> d).average().orElse(0));
                    print(name + ".mediana_ms", s.get(s.size() / 2));
                    print(name + ".p95_ms", s.get((int) Math.ceil(s.size() * 0.95) - 1));
                    print(name + ".p99_ms", s.get((int) Math.ceil(s.size() * 0.99) - 1));
                    print(name + ".massimo_ms", s.getLast());
                    print(name + ".sopra33", s.stream().filter(f -> f > 33.4).count());
                    print(name + ".sopra50", s.stream().filter(f -> f > 50).count());
                    List<Double> w = work.stream().sorted().toList();
                    if (!w.isEmpty()) {
                        print(name + ".lavoro_mediana_ms", w.get(w.size() / 2));
                        print(name + ".lavoro_p95_ms", w.get((int) Math.ceil(w.size() * 0.95) - 1));
                        print(name + ".lavoro_p99_ms", w.get((int) Math.ceil(w.size() * 0.99) - 1));
                        print(name + ".lavoro_massimo_ms", w.getLast());
                    }
                    then.run();
                    return;
                }
                t0[0] = System.nanoTime();
                step.run();
            }
        }.start();
    }

    private TableView<?> table() {
        for (Node n : view.lookupAll(".table-view")) {
            if (n instanceof TableView<?> t && t.isVisible() && t.getScene() != null) {
                return t;
            }
        }
        throw new IllegalStateException("griglia non trovata");
    }

    private static ScrollBar horizontal(TableView<?> table) {
        for (Node n : table.lookupAll(".scroll-bar")) {
            if (n instanceof ScrollBar b && b.getOrientation() == Orientation.HORIZONTAL && b.isVisible()) {
                return b;
            }
        }
        return null;
    }

    /** Righe sintetiche di tipi misti; i valori vengono da una piccola riserva, per non pesare sull'heap. */
    static ExecutionResult.Rows result(int rows, int cols) {
        return result(rows, cols, 0);
    }

    /** Come {@link #result(int, int)}, con le righe che cominciano dalla numero {@code first}. */
    static ExecutionResult.Rows result(int rows, int cols, int first) {
        return result(rows, cols, first, 0);
    }

    /** Come sopra, con i tipi delle colonne spostati di {@code shift}: altri nomi, altro ordine. */
    static ExecutionResult.Rows result(int rows, int cols, int first, int shift) {
        List<ColumnInfo> columns = new ArrayList<>(cols);
        for (int k = 0; k < cols; k++) {
            int c = k + shift;
            columns.add(switch (c % 6) {
                case 0 -> new ColumnInfo("id_" + c, "INTEGER", Types.INTEGER);
                case 1 -> new ColumnInfo("nome_" + c, "VARCHAR", Types.VARCHAR);
                case 2 -> new ColumnInfo("importo_" + c, "NUMERIC", Types.NUMERIC);
                case 3 -> new ColumnInfo("creato_" + c, "TIMESTAMP", Types.TIMESTAMP);
                case 4 -> new ColumnInfo("nota_" + c, "VARCHAR", Types.VARCHAR);
                default -> new ColumnInfo("attivo_" + c, "BOOLEAN", Types.BOOLEAN);
            });
        }
        Object[][] pool = new Object[6][64];
        for (int k = 0; k < 64; k++) {
            pool[0][k] = (long) k * 7919;
            pool[1][k] = "cliente " + k;
            pool[2][k] = new BigDecimal(k * 13 + ".50");
            pool[3][k] = String.format(Locale.ROOT, "2026-%02d-%02d 10:%02d:00", k % 12 + 1, k % 28 + 1, k % 60);
            pool[4][k] = k % 7 == 0 ? null : "nota breve " + k;
            pool[5][k] = k % 2 == 0;
        }
        List<List<Object>> data = new ArrayList<>(rows);
        for (int r = first; r < first + rows; r++) {
            List<Object> row = new ArrayList<>(cols);
            for (int c = shift; c < cols + shift; c++) {
                row.add(pool[c % 6][(r * 31 + c) & 63]);
            }
            data.add(row);
        }
        return new ExecutionResult.Rows("SELECT *", StatementKind.QUERY, Duration.ofMillis(1), List.of(), columns,
                data, false);
    }

    /** La finestra di una misura cominciata a {@code startNanos} e finita adesso, per filtrare i campioni. */
    private static void window(String name, long startNanos) {
        if (WINDOWS) {
            long end = System.currentTimeMillis();
            System.out.printf(Locale.ROOT, "GRIGLIA-FINESTRA %s %d %d%n", name,
                    end - (System.nanoTime() - startNanos) / 1_000_000, end);
        }
    }

    private static void print(String name, double value) {
        System.out.printf(Locale.ROOT, "GRIGLIA %s %.2f%n", name, value);
    }

    private static double median(List<Double> values) {
        List<Double> s = values.stream().sorted().toList();
        return s.get(s.size() / 2);
    }

    private static void frames(int n, Runnable then) {
        new AnimationTimer() {
            private int seen;

            @Override
            public void handle(long now) {
                if (++seen >= n) {
                    stop();
                    then.run();
                }
            }
        }.start();
    }

    private void until(BooleanSupplier condition, Runnable then) {
        long deadline = System.nanoTime() + 60_000_000_000L;
        new AnimationTimer() {
            @Override
            public void handle(long now) {
                if (condition.getAsBoolean()) {
                    stop();
                    then.run();
                } else if (System.nanoTime() > deadline) {
                    stop();
                    failures.add("tempo scaduto");
                    done.run();
                }
            }
        }.start();
    }
}
