package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.fx;

import deer.client.app.editor.SqlEditorTab;
import deer.client.app.ui.Theme;
import deer.client.core.ConnectionProfile;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javafx.scene.Node;
import javafx.scene.control.Tab;
import javafx.scene.paint.Color;
import javafx.scene.paint.Paint;
import javafx.scene.text.Text;
import javafx.stage.Stage;

/**
 * Il codice SQL si vede a colori: guarda il colore del testo a schermo nei due temi, non il nome
 * dello stile, perché una regola più specifica può coprirlo.
 *
 * <p>Gira nella {@code uiSmoke} senza argomenti, o da solo con {@code -PsmokeArgs=colori-sql}.
 */
final class ColoriSqlSmoke {
    private static final String SQL = """
            -- Clienti con più ordini
            CREATE TABLE riepilogo (id INTEGER PRIMARY KEY, nome VARCHAR(80) NOT NULL, creato DATE);

            SELECT c.nome, "Totale", COUNT(*) AS ordini, ROUND(SUM(o.importo), 2) AS totale
            FROM clienti c
            LEFT JOIN ordini o ON o.cliente_id = c.id
            WHERE c.citta = 'Roma' AND o.importo >= 100.50 AND o.note IS NULL AND c.id = :cliente
            GROUP BY c.nome
            ORDER BY totale DESC;
            """;

    private static final String PLAIN = "nome semplice";

    /** Una parola del testo e la variabile del tema che le dà il colore. */
    private record Word(String text, String variable) {}

    private static final Map<String, Word> WORDS = new LinkedHashMap<>();

    static {
        WORDS.put(PLAIN, new Word("clienti", "-dc-text"));
        WORDS.put("parola chiave", new Word("SELECT", "-dc-keyword"));
        WORDS.put("valore fisso", new Word("NULL", "-dc-keyword"));
        WORDS.put("tipo", new Word("VARCHAR", "-dc-type"));
        WORDS.put("funzione", new Word("ROUND", "-dc-function"));
        WORDS.put("stringa", new Word("'Roma'", "-dc-string"));
        WORDS.put("numero", new Word("100.50", "-dc-number"));
        WORDS.put("commento", new Word("-- Clienti con più ordini", "-dc-comment"));
        WORDS.put("nome tra virgolette", new Word("\"Totale\"", "-dc-quoted"));
        WORDS.put("parametro", new Word(":cliente", "-dc-parameter"));
    }

    private final ProvaFile t = new ProvaFile("colori-sql");
    private final Stage stage;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final String base;

    ColoriSqlSmoke(Stage stage, MainWindow window, ConnectionProfile profile, String png) {
        this.stage = stage;
        this.window = window;
        this.profile = profile;
        this.base = png.replaceFirst("\\.png$", "");
    }

    void run(Consumer<Boolean> done) {
        t.run(this::steps, done);
    }

    private void steps() throws Exception {
        Tab before = fx(() -> window.editorTabs().getSelectionModel().getSelectedItem());
        String theme = fx(Theme::current);
        SqlEditorTab tab = fx(() -> {
            window.openEditor(profile, SQL, false);
            return (SqlEditorTab) window.editorTabs().getSelectionModel().getSelectedItem();
        });
        try {
            for (String name : List.of("light", "dark")) {
                Map<String, Paint> expected = expected(name);
                long plain = expected.values().stream().filter(expected.get(PLAIN)::equals).count();
                t.check(plain == 1, name + ": il tema dà a una parola il colore di un nome semplice: " + expected);
                fx(() -> {
                    MainWindow.applyTheme(stage.getScene(), name);
                    Theme.install(name);
                    return null;
                });
                // Appena aperta, o cambiato il tema, l'area ridispone le righe: per qualche fotogramma alcune
                // non ci sono. Colori e parole si leggono perciò insieme, finché non tornano.
                AtomicReference<Map<String, Paint>> seen = new AtomicReference<>(Map.of());
                boolean colored = await(() -> fx(() -> {
                    Map<String, Paint> now = colors(tab);
                    seen.set(now);
                    if (!now.equals(expected)) {
                        return false;
                    }
                    UiSmoke.snapshot(stage, base + "-colori-" + name + ".png");
                    return true;
                }));
                t.check(colored, name + ": parole che mancano o con un altro colore: " + seen.get() + ", attesi "
                        + expected);
            }
        } finally {
            fx(() -> {
                MainWindow.applyTheme(stage.getScene(), theme);
                Theme.install(theme);
                window.editorTabs().getTabs().remove(tab);
                window.editorTabs().getSelectionModel().select(before);
                return null;
            });
        }
    }

    /** Il colore che il foglio del tema dà a ogni parola. */
    private static Map<String, Paint> expected(String theme) throws IOException {
        String css;
        try (InputStream in = MainWindow.class.getResourceAsStream(theme + ".css")) {
            css = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        Map<String, Paint> out = new LinkedHashMap<>();
        WORDS.forEach((what, word) -> {
            Matcher m = Pattern.compile(word.variable() + ":\\s*(#[0-9a-fA-F]{6});").matcher(css);
            if (m.find()) {
                out.put(what, Color.web(m.group(1)));
            }
        });
        return out;
    }

    /** Il colore a schermo di ogni parola di {@link #WORDS} che c'è. */
    private static Map<String, Paint> colors(SqlEditorTab tab) {
        tab.code().applyCss();
        Map<String, Paint> out = new LinkedHashMap<>();
        WORDS.forEach((what, word) -> {
            Text node = text(tab, word.text());
            if (node != null) {
                out.put(what, node.getFill());
            }
        });
        return out;
    }

    /** Il pezzo di testo disegnato che contiene la parola. */
    private static Text text(SqlEditorTab tab, String word) {
        List<Text> found = new ArrayList<>();
        for (Node n : tab.code().lookupAll(".text")) {
            if (n instanceof Text text && text.getText().contains(word)) {
                found.add(text);
            }
        }
        return found.isEmpty() ? null : found.getFirst();
    }
}
