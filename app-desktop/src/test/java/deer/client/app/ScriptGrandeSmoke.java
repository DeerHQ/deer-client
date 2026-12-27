package deer.client.app;

import deer.client.app.editor.SqlEditorTab;
import deer.client.app.sqleditor.ScriptAnalysis;
import deer.client.core.ConnectionProfile;
import deer.client.core.perf.FxWatchdog;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import javafx.animation.AnimationTimer;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Parent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Gli script grandi nell'editor: per ogni dimensione (1, 10 e 50 MB di
 * norma, oppure quelle date dopo il modo, in MB) apre lo script, salta a metà
 * e ci scrive {@link #TYPED} caratteri, uno ogni 40 ms. Per ogni tasto misura
 * il tempo dall'evento alla fine del layout del fotogramma che lo mostra, e
 * scrive {@code SCRIPT <MB> tasto p50=… p99=… massimo=…}; per ogni fase i
 * blocchi del thread JavaFX visti dal cane da guardia ({@link FxWatchdog}).
 *
 * <p>Prima delle dimensioni chieste misura uno script da 10 kB, la base: il
 * tempo di un tasto comprende l'attesa del fotogramma e il disegno della
 * riga, che non dipendono dalla lunghezza. Fallisce se il p99 di una
 * dimensione supera sia {@code -Dscript.soglia} ms (di norma 16,7: un
 * fotogramma a 60 Hz) sia il p99 della base più 10 ms; se oltre
 * {@link SqlEditorTab#LARGE_TEXT} caratteri la barra non dice che i colori
 * sono spenti; se l'apertura non finisce in 120 secondi; se fino a quella
 * lunghezza l'analisi non gira, o dopo un tasto la grammatica, il linter o
 * le variabili rileggono più di un'istruzione, o il modello delle istruzioni più di otto; se le
 * parentesi accanto al cursore non si evidenziano. Per ogni dimensione
 * scrive anche i tempi dell'analisi: {@code SCRIPT <MB> analisi …},
 * {@code analisi-tasto} e {@code analisi-diretta}. Fallisce anche se fino a
 * 10 MB l'apertura blocca il thread JavaFX oltre {@code -Dscript.apertura} ms
 * (di norma 50), o se finita non c'è tutto il testo.
 * Si lancia con {@code -PsmokeArgs="script-grande"} o
 * {@code -PsmokeArgs="script-grande 1 10"}. Prima delle dimensioni si può
 * indicare {@code lunghe} o {@code blocchi} per cambiare il testo di prova.
 */
final class ScriptGrandeSmoke {
    static final int TYPED = 200;
    /** Oltre questa lunghezza l'analisi non si misura chiamandola direttamente. */
    private static final int DIRECT_LIMIT = 10_500_000;
    private static final double BASE_MB = 0.01;
    private static final double OVER_BASE_MS = 10;
    private static final double THRESHOLD_MS = Double.parseDouble(System.getProperty("script.soglia", "16.7"));
    /** Il blocco più lungo concesso all'apertura fino a 10 MB. */
    private static final double OPEN_MS = Double.parseDouble(System.getProperty("script.apertura", "50"));

    private final Stage stage;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final List<Double> sizes;
    private final String shape;
    private final Runnable done;
    private final List<String> failures = new ArrayList<>();
    private FxWatchdog dog;
    /** Il p99 dello script da 10 kB, o -1 finché non è misurato. */
    private double baseP99 = -1;

    ScriptGrandeSmoke(Stage stage, MainWindow window, ConnectionProfile profile, List<String> args, Runnable done) {
        this.stage = stage;
        this.window = window;
        this.profile = profile;
        if (!args.isEmpty() && List.of("lunghe", "blocchi").contains(args.getFirst())) {
            shape = args.getFirst();
            args = args.subList(1, args.size());
        } else {
            shape = "brevi";
        }
        List<Double> asked = args.isEmpty() ? List.of(1.0, 10.0, 50.0)
                : args.stream().map(Double::parseDouble).toList();
        List<Double> all = new ArrayList<>();
        all.add(BASE_MB);
        all.addAll(asked);
        this.sizes = List.copyOf(all);
        this.done = done;
    }

    List<String> failures() {
        return failures;
    }

    void run() {
        System.out.println("SCRIPT profilo=" + shape);
        dog = PerfFrames.startWatchdog(true);
        next(0);
    }

    private void next(int i) {
        if (i == sizes.size()) {
            failures.forEach(f -> System.out.println("SCRIPT superato: " + f));
            System.out.println("SCRIPT esito=" + (failures.isEmpty() ? "OK" : "FALLITO"));
            done.run();
            return;
        }
        String mb = label(sizes.get(i));
        int bytes = (int) (sizes.get(i) * 1_000_000);
        String text = i == 0 ? BudgetSmoke.script(bytes) : script(bytes);
        // Il testo di prova si prepara prima: un file si legge prima di aprirlo, e qui non conta.
        pause(0.5, () -> open(i, mb, bytes, text));
    }

    private void open(int i, String mb, int bytes, String text) {
        dog.reset();
        long start = System.nanoTime();
        window.openEditor(profile, text, false);
        // Un testo lungo entra a pezzi: è aperto quando c'è tutto e l'editor si può di nuovo modificare.
        until(mb + " MB aperto", () -> editor() != null && !editor().loading(), () -> {
            System.out.printf(Locale.ROOT, "SCRIPT %s apertura_ms=%.0f%n", mb, (System.nanoTime() - start) / 1e6);
            if (editor().code().getLength() != text.length() || !editor().code().isEditable()) {
                failures.add(mb + " MB: dopo l'apertura " + editor().code().getLength() + " caratteri su "
                        + text.length() + (editor().code().isEditable() ? "" : ", non modificabile"));
            }
            // La colorazione parte dopo la pausa della scrittura: un secondo e mezzo basta anche in background.
            pause(1.5, () -> {
                double opening = blocks(mb, "apertura");
                // Fino a 10 MB l'apertura non blocca oltre OPEN_MS; la base da 10 kB è la prima, a freddo.
                if (i > 0 && bytes <= 10_000_000 && opening > OPEN_MS) {
                    failures.add(String.format(Locale.ROOT, "%s MB: apertura con un blocco di %.1f ms", mb, opening));
                }
                SqlEditorTab tab = editor();
                tab.code().moveTo(tab.code().getLength() / 2);
                tab.code().requestFollowCaret();
                pause(1.0, () -> {
                    blocks(mb, "salto");
                    List<Double> keys = new ArrayList<>();
                    type(tab, TYPED, keys, () -> pause(1.5, () -> {
                        blocks(mb, "scrittura");
                        keys(mb, i == 0, keys);
                        boolean large = bytes > SqlEditorTab.LARGE_TEXT;
                        if (tab.largeNoteShown() != large) {
                            failures.add(mb + " MB: avviso dei colori spenti " + (large ? "assente" : "di troppo"));
                        }
                        analysis(mb, tab, () -> {
                            tab.getTabPane().getTabs().remove(tab);
                            pause(1.0, () -> next(i + 1));
                        });
                    }));
                });
            });
        });
    }

    /** Testo per il solo editor. Mantiene intere le istruzioni anche alla fine del file. */
    private String script(int bytes) {
        String statement = switch (shape) {
            case "lunghe" -> "UPDATE righe SET nome = '\n" + ("dato ".repeat(20) + "\n").repeat(1024)
                    + "' WHERE id = 1;\n";
            case "blocchi" -> "DO $corpo$\nBEGIN\n  IF true THEN\n    PERFORM 'testo; interno';\n"
                    + "  END IF;\nEND;\n$corpo$;\nSELECT 1 WHERE true;\n";
            default -> null;
        };
        return statement == null ? BudgetSmoke.script(bytes)
                : statement.repeat(Math.ceilDiv(bytes, statement.length()));
    }

    /**
     * L'analisi dell'editor: aspetta quella partita dopo la scrittura, poi
     * scrive un tasto solo e aspetta la successiva ({@code attesa_ms} comprende
     * la pausa di 450 ms prima che parta). Alla fine misura l'analisi chiamata
     * direttamente sullo stesso testo, in background, senza il limite di
     * lunghezza dell'editor e con una cache vuota: da capo, e dopo un
     * carattere in più a metà. Solo fino a 10 MB.
     */
    private void analysis(String mb, SqlEditorTab tab, Runnable then) {
        until(mb + " MB analizzato", tab::analysisIdle, () -> {
            System.out.println("SCRIPT " + mb + " analisi " + tab.analysisReport());
            long t0 = System.nanoTime();
            Event.fireEvent(tab.code(), new KeyEvent(KeyEvent.KEY_TYPED, "z", "", KeyCode.UNDEFINED, false, false,
                    false, false));
            until(mb + " MB analizzato dopo un tasto", tab::analysisIdle, () -> {
                System.out.printf(Locale.ROOT, "SCRIPT %s analisi-tasto attesa_ms=%.0f %s %s%n", mb,
                        (System.nanoTime() - t0) / 1e6, tab.analysisReport(), tab.scriptReport());
                // Fino alla soglia degli script grandi il modello c'è, e un tasto rilegge poche istruzioni.
                if (tab.code().getLength() <= SqlEditorTab.LARGE_TEXT
                        && (tab.scriptReread() < 0 || tab.scriptReread() > 8)) {
                    failures.add(mb + " MB: dopo un tasto il modello ha riletto " + tab.scriptReread()
                            + " istruzioni");
                }
                blocks(mb, "analisi");
                // Fino alla soglia degli script grandi si analizza, e un tasto fa rileggere una sola istruzione.
                boolean analysed = tab.code().getLength() <= SqlEditorTab.LARGE_TEXT;
                if (analysed != (tab.analysisParsed() >= 0)) {
                    failures.add(mb + " MB: analisi " + (analysed ? "saltata" : "di troppo"));
                } else if (tab.analysisParsed() > 1) {
                    failures.add(mb + " MB: dopo un tasto la grammatica ha riletto " + tab.analysisParsed()
                            + " istruzioni");
                } else if (tab.analysisLinted() > 1) {
                    failures.add(mb + " MB: dopo un tasto il linter ha riletto " + tab.analysisLinted()
                            + " istruzioni");
                } else if (tab.analysisTracked() > 1) {
                    failures.add(mb + " MB: dopo un tasto le variabili hanno riletto " + tab.analysisTracked()
                            + " istruzioni");
                }
                brackets(mb, tab, () -> direct(mb, tab, then));
            });
        });
    }

    /**
     * Le parentesi: scrive {@code (1)} dentro un'istruzione vicino al
     * cursore (non in un commento, dove le parentesi sono testo) e, dopo la
     * pausa della scrittura, guarda che la chiusa accanto al cursore e la sua
     * compagna siano evidenziate. Fino a {@link SqlEditorTab#LARGE_TEXT} caratteri
     * devono esserlo, senza rileggere tutto il testo; oltre, no.
     */
    private void brackets(String mb, SqlEditorTab tab, Runnable then) {
        int caret = tab.code().getCaretPosition();
        // La prima clausola fuori dalla stringa può distare un'intera istruzione lunga.
        int span = shape.equals("lunghe") ? 110_000 : 400;
        int offset = tab.code().getText(caret, Math.min(tab.code().getLength(), caret + span)).indexOf("WHERE");
        if (offset < 0) {
            failures.add(mb + " MB: manca la clausola WHERE per la prova delle parentesi");
            then.run();
            return;
        }
        int at = caret + offset;
        tab.code().insertText(at, "(1)");
        tab.code().moveTo(at + 3);
        pause(1.0, () -> {
            boolean expected = tab.code().getLength() <= SqlEditorTab.LARGE_TEXT;
            List<Integer> marks = tab.bracketMarks();
            System.out.println("SCRIPT " + mb + " parentesi evidenziate=" + marks.size() + " " + tab.scriptReport());
            if (expected != marks.equals(List.of(at, at + 2))) {
                failures.add(mb + " MB: parentesi evidenziate " + marks + ", cursore dopo " + (at + 2));
            }
            blocks(mb, "parentesi");
            then.run();
        });
    }

    private void direct(String mb, SqlEditorTab tab, Runnable then) {
        if (tab.code().getLength() > DIRECT_LIMIT) {
            // Da capo costerebbe minuti e centinaia di MB di cache: la misura diretta si ferma a 10 MB.
            then.run();
            return;
        }
        String text = tab.code().getText();
        // Stesso dialetto dell'editor, anche per i blocchi con dollar quote.
        deer.client.sql.SqlFlavor flavor = window.app().plugins().byId(profile.driverId()).orElseThrow().flavor();
        Thread.ofPlatform().daemon().start(() -> {
            String line = direct(text, flavor);
            Platform.runLater(() -> {
                System.out.println("SCRIPT " + mb + " analisi-diretta " + line);
                then.run();
            });
        });
    }

    private static String direct(String text, deer.client.sql.SqlFlavor flavor) {
        java.util.Set<deer.client.sqltools.check.SqlLinter.Rule> rules =
                java.util.EnumSet.allOf(deer.client.sqltools.check.SqlLinter.Rule.class);
        ScriptAnalysis analysis = new ScriptAnalysis(256L << 20);
        // Come nell'editor: le istruzioni del documento restano da un'analisi all'altra.
        ScriptAnalysis.Models models = new ScriptAnalysis.Models();
        // Lo stesso oggetto nelle due analisi, come nell'editor: con il catalogo che non cambia il
        // controllo dei nomi si rifà solo nel tratto riletto.
        java.util.function.Predicate<String> implicit = n -> false;
        long t0 = System.nanoTime();
        analysis.run(new ScriptAnalysis.Request(text, flavor, deer.client.sqltools.CatalogView.EMPTY, implicit,
                true, rules), models, () -> false);
        long t1 = System.nanoTime();
        int at = text.length() / 2;
        String edited = text.substring(0, at) + "q" + text.substring(at);
        ScriptAnalysis.Result second = analysis.run(new ScriptAnalysis.Request(edited, flavor,
                deer.client.sqltools.CatalogView.EMPTY, implicit, true, rules), models, () -> false);
        long t2 = System.nanoTime();
        return String.format(Locale.ROOT, "caratteri=%d da_capo_ms=%.0f dopo_un_tasto_ms=%.0f istruzioni=%d"
                + " rianalizzate=%d linter=%d variabili=%d ritrovate=%d controllate=%d problemi=%d cache_mb=%.1f"
                + " cache_linter_mb=%.1f cache_variabili_mb=%.1f", text.length(), (t1 - t0) / 1e6, (t2 - t1) / 1e6,
                second.statements(), second.parsed(), second.linted(), second.tracked(), second.reused(),
                second.checked(),
                second.diagnostics().size(), analysis.cacheStats().weight() / 1e6,
                analysis.lintCacheStats().weight() / 1e6, analysis.variableCacheStats().weight() / 1e6);
    }

    /** Scrive {@code n} caratteri e annota per ciascuno quanto ci mette a finire nel fotogramma. */
    private void type(SqlEditorTab tab, int n, List<Double> keys, Runnable then) {
        if (n == 0) {
            then.run();
            return;
        }
        String ch = String.valueOf((char) ('a' + n % 26));
        long t0 = System.nanoTime();
        Runnable[] once = new Runnable[1];
        once[0] = () -> {
            stage.getScene().removePostLayoutPulseListener(once[0]);
            keys.add((System.nanoTime() - t0) / 1e6);
        };
        stage.getScene().addPostLayoutPulseListener(once[0]);
        Event.fireEvent(tab.code(), new KeyEvent(KeyEvent.KEY_TYPED, ch, "", KeyCode.UNDEFINED, false, false,
                false, false));
        Platform.requestNextPulse();
        pause(0.04, () -> type(tab, n - 1, keys, then));
    }

    private void keys(String mb, boolean base, List<Double> keys) {
        double[] v = keys.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        if (v.length == 0) {
            failures.add(mb + " MB: nessun tasto misurato");
            return;
        }
        double p50 = v[(int) Math.ceil(0.50 * v.length) - 1];
        double p99 = v[(int) Math.ceil(0.99 * v.length) - 1];
        System.out.printf(Locale.ROOT, "SCRIPT %s tasto n=%d p50_ms=%.1f p99_ms=%.1f massimo_ms=%.1f%n", mb,
                v.length, p50, p99, v[v.length - 1]);
        if (base) {
            baseP99 = p99;
        } else if (p99 > THRESHOLD_MS && p99 > baseP99 + OVER_BASE_MS) {
            failures.add(String.format(Locale.ROOT, "%s MB: tasto p99 %.1f ms (base %.1f)", mb, p99, baseP99));
        }
    }

    /** @return il blocco più lungo della fase, in ms */
    private double blocks(String mb, String phase) {
        List<FxWatchdog.Block> list = dog.blocks();
        double max = list.stream().mapToDouble(FxWatchdog.Block::millis).max().orElse(0);
        System.out.printf(Locale.ROOT, "SCRIPT %s %s blocchi=%d massimo_ms=%.1f%n", mb, phase, list.size(), max);
        for (FxWatchdog.Block b : list) {
            System.out.printf(Locale.ROOT, "SCRIPT-BLOCCO %s %s %.1f %s%n", mb, phase, b.millis(), b.hotFrame());
            if (Boolean.getBoolean("script.pile")) {
                b.stack().stream().limit(40).forEach(e -> System.out.println("SCRIPT-PILA     " + e));
            }
        }
        dog.reset();
        return max;
    }

    /** 1 per 1.0, 0.01 per 0.01: come lo si è scritto. */
    private static String label(double mb) {
        return mb == Math.rint(mb) ? String.valueOf((long) mb) : String.valueOf(mb);
    }

    private Parent root() {
        return stage.getScene().getRoot();
    }

    private SqlEditorTab editor() {
        List<SqlEditorTab> tabs = UiSmoke.editors(root());
        return tabs.isEmpty() ? null : tabs.getLast();
    }

    private static void pause(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }

    private void until(String what, BooleanSupplier condition, Runnable then) {
        long deadline = System.nanoTime() + 120_000_000_000L;
        new AnimationTimer() {
            @Override
            public void handle(long now) {
                if (condition.getAsBoolean()) {
                    stop();
                    then.run();
                } else if (System.nanoTime() > deadline) {
                    stop();
                    failures.add("tempo scaduto aspettando " + what);
                    System.out.println("SCRIPT esito=FALLITO (" + what + ")");
                    done.run();
                }
            }
        }.start();
    }
}
