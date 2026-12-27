package deer.client.app;

import static deer.client.app.ProvaFile.fx;

import deer.client.app.editor.SqlEditorTab;
import deer.client.app.features.QueryLogEntry;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Uno script di migliaia di istruzioni dura quanto le sue istruzioni, non
 * quanto l'editor a mostrarle una per una: a ogni istruzione l'editor si
 * ricolorava e «Output» si rimisurava da capo, e 2.000 INSERT su SQLite
 * duravano 55 secondi. In fondo si deve vedere tutto come prima: le righe di
 * «Output», l'istruzione a cui è arrivato, l'errore, le righe di una SELECT in
 * mezzo allo script.
 *
 * <p>Gira in fondo alla {@code uiSmoke} senza argomenti. Il limite è largo: con
 * l'editor di prima ci voleva quasi un minuto.
 */
final class ScriptLungoSmoke {
    private static final int STATEMENTS = 2000;
    private static final int FAILURES = 1500;
    private static final int SECONDS = 30;
    /** Lo stack del thread JavaFX a un'istruzione qualsiasi, con margine; crescendo a ogni istruzione finirebbe. */
    private static final int MAX_STACK = 300;

    private final ProvaFile t = new ProvaFile("script-lungo");
    private final AppContext app;
    private final MainWindow window;
    private SqlEditorTab editor;

    ScriptLungoSmoke(AppContext app, MainWindow window) {
        this.app = app;
        this.window = window;
    }

    void run(Consumer<Boolean> done) {
        t.run(this::steps, done);
    }

    private void steps() throws Exception {
        editor = fx(() -> window.currentEditor().orElseThrow());
        String before = fx(() -> editor.code().getText());
        try {
            inserts();
            errors();
        } finally {
            fx(() -> {
                editor.execution().options().continueOnError().set(false);
                editor.code().replaceText(before);
                return null;
            });
            // Con una transazione aperta la finestra, chiudendosi, chiederebbe che cosa farne.
            fx(() -> editor.openSession().orElseThrow()).rollback().get(30, TimeUnit.SECONDS);
        }
    }

    private void inserts() throws Exception {
        String last = "INSERT INTO prova_script VALUES (-1, 'ultima')";
        String output = script("INSERT", "CREATE TEMP TABLE prova_script (id INTEGER, nome TEXT);\n"
                + statements(STATEMENTS, i -> "INSERT INTO prova_script VALUES (" + i + ", 'Cliente " + i + "')")
                + "SELECT count(*) FROM prova_script;\n" + last + ";\n");
        t.check(output.lines().filter(l -> l.contains("✓ INSERT INTO prova_script")).count() == STATEMENTS + 1,
                "in «Output» mancano istruzioni: " + output.lines().count() + " righe");
        t.check(output.stripTrailing().lines().reduce((a, b) -> b).orElse("").contains("'ultima'"),
                "l'ultima riga di «Output» non è l'ultima istruzione");
        // Il cursore è di chi scrive: lo script in corso non lo sposta e non seleziona.
        t.check(fx(() -> editor.code().getSelectedText()).isEmpty(),
                "lo script ha selezionato un'istruzione: " + fx(() -> editor.code().getSelectedText()));
    }

    /** Con «continua in caso di errore» ogni istruzione sbagliata costa quanto una giusta. */
    private void errors() throws Exception {
        fx(() -> {
            editor.execution().options().continueOnError().set(true);
            return null;
        });
        String output = script("errori", statements(FAILURES, i -> "INSERT INTO prova_manca VALUES (" + i + ")"));
        t.check(output.lines().filter(l -> l.contains("✗ INSERT INTO prova_manca")).count() == FAILURES,
                "in «Output» mancano errori: " + output.lines().count() + " righe");
    }

    private static String statements(int count, IntFunction<String> statement) {
        return IntStream.range(0, count).mapToObj(i -> statement.apply(i) + ";\n").collect(Collectors.joining());
    }

    /** Esegue lo script e restituisce ciò che ha aggiunto a «Output». */
    private String script(String what, String sql) throws Exception {
        AtomicInteger stack = new AtomicInteger();
        Consumer<QueryLogEntry> depth = e -> stack.accumulateAndGet(
                StackWalker.getInstance().walk(s -> (int) s.count()), Math::max);
        app.onQueryExecuted(depth);
        int from = fx(() -> editor.outputText().length());
        fx(() -> {
            editor.code().replaceText(sql);
            return null;
        });
        long start = System.nanoTime();
        fx(() -> {
            editor.runScript();
            return null;
        });
        boolean ended = false;
        while (!ended && System.nanoTime() - start < SECONDS * 1_000_000_000L) {
            ProvaFile.sleep(0.05);
            ended = fx(() -> !editor.isRunning());
        }
        double seconds = (System.nanoTime() - start) / 1e9;
        app.removeQueryListener(depth);
        System.out.println(String.format(Locale.ROOT, "MISURA script-lungo | %s | %.1f s, stack %d", what, seconds,
                stack.get()));
        t.check(ended, "lo script (" + what + ") non finisce in " + SECONDS + " secondi");
        if (!ended) {
            fx(() -> {
                editor.cancel();
                return null;
            });
            ProvaFile.await(() -> fx(() -> !editor.isRunning()));
        }
        t.check(stack.get() < MAX_STACK, "le istruzioni (" + what + ") si impilano sullo stack: " + stack.get());
        return fx(() -> editor.outputText().substring(from));
    }
}
