package deer.client.app;

import static deer.client.app.ProvaFile.await;
import static deer.client.app.ProvaFile.fx;

import deer.client.app.editor.SqlEditorTab;
import deer.client.app.ui.Theme;
import deer.client.core.ConnectionProfile;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javafx.scene.Node;
import javafx.scene.control.Tab;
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

    private static final String CONSTANT = "valore fisso";

    /** Una parola del testo per ogni colore atteso; il valore fisso ha quello del numero. */
    private static final Map<String, String> WORDS = new LinkedHashMap<>();

    static {
        WORDS.put("nome semplice", "clienti");
        WORDS.put("parola chiave", "SELECT");
        WORDS.put("tipo", "VARCHAR");
        WORDS.put("funzione", "ROUND");
        WORDS.put("stringa", "'Roma'");
        WORDS.put("numero", "100.50");
        WORDS.put("commento", "-- Clienti con più ordini");
        WORDS.put("nome tra virgolette", "\"Totale\"");
        WORDS.put("parametro", ":cliente");
        WORDS.put(CONSTANT, "NULL");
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
                    if (!distinct(now)) {
                        return false;
                    }
                    UiSmoke.snapshot(stage, base + "-colori-" + name + ".png");
                    return true;
                }));
                t.check(colored, name + ": parole che mancano o con lo stesso colore: " + seen.get());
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

    /** Vero se ci sono tutte le parole, ognuna di un colore suo, e {@code NULL} ha quello dei valori. */
    private static boolean distinct(Map<String, Paint> colors) {
        Map<String, Paint> words = new LinkedHashMap<>(colors);
        Paint constant = words.remove(CONSTANT);
        return words.size() == WORDS.size() - 1 && new HashSet<>(words.values()).size() == words.size()
                && words.get("numero").equals(constant);
    }

    /** Il colore a schermo di ogni parola di {@link #WORDS} che c'è. */
    private static Map<String, Paint> colors(SqlEditorTab tab) {
        tab.code().applyCss();
        Map<String, Paint> out = new LinkedHashMap<>();
        WORDS.forEach((what, word) -> {
            Text node = text(tab, word);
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
