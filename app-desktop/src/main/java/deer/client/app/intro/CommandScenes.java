package deer.client.app.intro;

import deer.client.app.I18n;
import deer.client.app.shell.Keymap;
import deer.client.app.ui.A11y;
import java.util.ArrayList;
import java.util.List;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Le scene che mostrano un comando all'opera, con i tasti di oggi: se
 * l'utente ha cambiato una scorciatoia si vede la sua. I dati sono finti e
 * scritti qui: nessuna scena tocca un database.
 */
final class CommandScenes {
    private static final double CARD = 560;
    private static final double LEFT = (IntroScene.WIDTH - CARD) / 2;

    private CommandScenes() {}

    static List<IntroScene> all() {
        List<IntroScene> out = new ArrayList<>(List.of(new LogoScene(), new Run(), new Complete(), new Search()));
        // Dove l'amministratore ha spento l'AI non si promette.
        if (!deer.client.app.tools.AdminGuard.aiForbidden()) {
            out.add(new Assistant());
        }
        out.add(new Edit());
        out.add(new Summary());
        return out;
    }

    private static VBox card(double y, double height) {
        VBox card = new VBox();
        card.getStyleClass().add("intro-card");
        card.setPrefSize(CARD, height);
        card.setMinSize(CARD, height);
        card.setMaxSize(CARD, height);
        card.relocate(LEFT, y);
        return card;
    }

    private static Label mono(String text, String... styles) {
        Label l = new Label(text);
        l.getStyleClass().add("mono");
        l.getStyleClass().addAll(styles);
        return l;
    }

    private static HBox row(String style, String... cells) {
        HBox row = new HBox();
        row.getStyleClass().addAll("intro-row", style);
        for (String c : cells) {
            Label l = new Label(c);
            l.setPrefWidth((CARD - 2) / cells.length);
            l.getStyleClass().add("intro-cell");
            row.getChildren().add(l);
        }
        return row;
    }

    /** I tasti di oggi di un comando; se l'utente li ha tolti, il nome della sua voce di menu. */
    private static Keycaps caps(String defaultKey, String command) {
        List<String> keys = Keycaps.of(Keymap.effectiveForDefault(defaultKey));
        return new Keycaps(keys.isEmpty() ? List.of(A11y.plain(I18n.t(command))) : keys, true);
    }

    /** I tasti, o i pulsanti, al centro sotto la scheda. */
    private static HBox keys(Pane pane, Node... caps) {
        HBox box = new HBox(14, caps);
        box.setAlignment(Pos.CENTER);
        box.setPrefSize(IntroScene.WIDTH, 60);
        box.relocate(0, 288);
        pane.getChildren().add(box);
        return box;
    }

    /** La query si scrive, i tasti scendono, le righe arrivano. */
    static final class Run extends IntroScene {
        private static final String SQL = "SELECT name, city, total FROM customers;";
        private final Label sql = mono("", "intro-sql");
        private final List<HBox> rows = List.of(row("intro-head", "name", "city", "total"),
                row("intro-line", "Ada", "London", "12,482"), row("intro-line", "Grace", "New York", "19,816"),
                row("intro-line", "Linus", "Helsinki", "15,516"));
        private final VBox editor = card(20, 64);
        private final VBox results = card(98, 170);
        private final Keycaps caps = caps("Shortcut+Enter", "menu.run");
        private final Node keys;

        Run() {
            super(I18n.t("intro.run.title"), I18n.t("intro.run.text"), 5);
            editor.setAlignment(Pos.CENTER_LEFT);
            editor.getChildren().add(sql);
            results.getChildren().addAll(rows);
            pane.getChildren().addAll(editor, results);
            keys = keys(pane, caps);
        }

        @Override
        void at(double t) {
            rise(editor, t, 0, 24);
            sql.setText(typed(SQL, t, 0.4, 1.5) + (t < 2.2 ? "▏" : ""));
            rise(keys, t, 1.3, 30);
            caps.press(press(t, 2.2, 0.4));
            rise(results, t, 2.45, 24);
            for (int i = 0; i < rows.size(); i++) {
                rise(rows.get(i), t, 2.6 + i * 0.16, 16);
            }
        }
    }

    /** Il completamento: l'elenco si apre, la scelta scende, il nome entra nella query. */
    static final class Complete extends IntroScene {
        private static final String START = "SELECT * FROM ";
        private final Label sql = mono("", "intro-sql");
        private final VBox editor = card(20, 64);
        private final VBox list = new VBox();
        private final List<HBox> items = List.of(row("intro-line", "categories"), row("intro-line", "customers"),
                row("intro-line", "orders"));
        private final Keycaps caps = caps("Ctrl+Space", "editor.complete");
        private final Node keys;

        Complete() {
            super(I18n.t("intro.complete.title"), I18n.t("intro.complete.text"), 5);
            editor.setAlignment(Pos.CENTER_LEFT);
            editor.getChildren().add(sql);
            list.getStyleClass().add("intro-card");
            list.setPrefWidth(260);
            list.relocate(LEFT + 150, 92);
            list.getChildren().addAll(items);
            pane.getChildren().addAll(editor, list);
            keys = keys(pane, caps);
        }

        @Override
        void at(double t) {
            rise(editor, t, 0, 24);
            boolean chosen = t >= 3.6;
            sql.setText(chosen ? START + "customers;" : typed(START, t, 0.4, 0.8) + "▏");
            rise(keys, t, 0.7, 30);
            caps.press(press(t, 1.5, 0.4));
            double open = ease(t, 1.75, 0.4);
            // Alla fine l'elenco resta, tenue: si capisce da dove viene il nome.
            list.setOpacity(open * (1 - 0.55 * part(t, 3.6, 0.4)));
            list.setTranslateY((1 - open) * -14);
            for (int i = 0; i < items.size(); i++) {
                select(items.get(i), i == (t < 2.7 ? 0 : 1));
            }
        }
    }

    /** Due volte Maiusc e si cerca in tutto. */
    static final class Search extends IntroScene {
        private static final String QUERY = "orders";
        private final Label query = new Label();
        private final VBox box = card(20, 58);
        private final VBox found = card(88, 176);
        private final List<HBox> hits;
        private final Keycaps caps = new Keycaps(Keycaps.twiceShift(), true);
        private final Node keys;

        Search() {
            super(I18n.t("intro.search.title"), I18n.t("intro.search.text"), 5);
            hits = List.of(hit("orders", "intro.search.table"), hit("order_items", "intro.search.table"),
                    hit("monthly-orders.sql", "intro.search.script"),
                    hit(A11y.plain(I18n.t("menu.run")), "intro.search.command"));
            query.getStyleClass().add("intro-query");
            box.setAlignment(Pos.CENTER_LEFT);
            box.getChildren().add(query);
            found.getChildren().addAll(hits);
            pane.getChildren().addAll(box, found);
            keys = keys(pane, caps);
        }

        private static HBox hit(String name, String kind) {
            return row("intro-line", name, I18n.t(kind));
        }

        @Override
        void at(double t) {
            rise(keys, t, 0, 30);
            caps.press(0, press(t, 0.7, 0.28));
            caps.press(1, press(t, 1.0, 0.28));
            double k = spring(t, 1.3, 0.5);
            box.setOpacity(part(t, 1.3, 0.2));
            box.setScaleX(0.9 + 0.1 * k);
            box.setScaleY(0.9 + 0.1 * k);
            query.setText(typed(QUERY, t, 1.9, 0.8) + (t < 3 ? "▏" : ""));
            found.setOpacity(part(t, 2.3, 0.3));
            for (int i = 0; i < hits.size(); i++) {
                rise(hits.get(i), t, 2.4 + i * 0.16, 16);
                select(hits.get(i), i == 0);
            }
        }
    }

    /** Una domanda diventa SQL, ed eseguirlo resta a chi guarda. */
    static final class Assistant extends IntroScene {
        private final String ask = I18n.t("intro.ai.question");
        private final Label question = new Label();
        private final Label sql = mono("", "intro-sql");
        private final VBox answer = card(98, 130);
        private final Label note = new Label(I18n.t("intro.ai.note"));
        private final HBox bubble = new HBox(question);
        private final Keycaps caps = caps("Shortcut+Alt+I", "ai.chat.menu");
        private final Node keys;

        Assistant() {
            super(I18n.t("intro.ai.title"), I18n.t("intro.ai.text"), 6);
            bubble.getStyleClass().add("intro-bubble");
            bubble.setAlignment(Pos.CENTER_LEFT);
            bubble.setPrefSize(CARD, 58);
            bubble.setMaxWidth(CARD);
            bubble.relocate(LEFT, 24);
            note.getStyleClass().add("intro-note");
            Region gap = new Region();
            VBox.setVgrow(gap, Priority.ALWAYS);
            answer.getChildren().addAll(sql, gap, note);
            answer.getStyleClass().add("intro-answer");
            pane.getChildren().addAll(bubble, answer);
            keys = keys(pane, caps);
        }

        @Override
        void at(double t) {
            rise(keys, t, 0, 30);
            caps.press(press(t, 0.7, 0.4));
            rise(bubble, t, 1.0, 20);
            question.setText(typed(ask, t, 1.3, 1.3));
            rise(answer, t, 2.8, 24);
            sql.setText(typed("SELECT city, COUNT(*) AS orders\nFROM orders\nGROUP BY city;", t, 3.0, 1.5));
            note.setOpacity(ease(t, 4.7, 0.5));
        }
    }

    /** Una cella cambia, l'SQL si legge prima, poi si salva. */
    static final class Edit extends IntroScene {
        private final HBox changed = row("intro-line", "Grace", "New York", "19,816");
        private final VBox grid = card(20, 132);
        private final VBox sql = card(170, 96);
        private final Label update = mono("UPDATE customers\nSET city = 'Boston' WHERE id = 2;", "intro-sql");
        // Le righe si salvano con i pulsanti della griglia: non c'è una scorciatoia.
        private final Label show = button("data.showSql", "intro-button");
        private final Label save = button("data.save", "intro-button-accent");
        private final Node keys;

        Edit() {
            super(I18n.t("intro.edit.title"), I18n.t("intro.edit.text"), 5.5);
            grid.getChildren().addAll(row("intro-head", "name", "city", "total"),
                    row("intro-line", "Ada", "London", "12,482"), changed);
            sql.setAlignment(Pos.CENTER_LEFT);
            sql.getChildren().add(update);
            pane.getChildren().addAll(grid, sql);
            keys = keys(pane, show, save);
        }

        private static Label button(String text, String style) {
            Label l = new Label(I18n.t(text));
            l.getStyleClass().add(style);
            return l;
        }

        @Override
        void at(double t) {
            rise(grid, t, 0, 24);
            Label cell = (Label) changed.getChildren().get(1);
            cell.setText(t < 1 ? "New York" : typed("Boston", t, 1.1, 0.7) + (t < 2 ? "▏" : ""));
            style(cell, "intro-changed", t >= 1 && t < 4.4);
            style(cell, "intro-saved", t >= 4.4);
            rise(keys, t, 1.6, 30);
            Keycaps.press(show, press(t, 2.3, 0.4));
            rise(sql, t, 2.6, 24);
            Keycaps.press(save, press(t, 4.0, 0.4));
        }
    }

    /** Tutti i comandi principali, da tenere a mente. */
    static final class Summary extends IntroScene {
        private final List<HBox> tiles = new ArrayList<>();

        Summary() {
            super(I18n.t("intro.keys.title"), I18n.t("intro.keys.text"), 3);
            add("menu.run", "Shortcut+Enter");
            add("menu.newScript", "Shortcut+T");
            add("editor.complete", "Ctrl+Space");
            add("editor.format", "Shortcut+Shift+F");
            add("menu.palette", "Shortcut+Shift+P");
            tile(I18n.t("home.shortcut.searchEverywhere"), Keycaps.twiceShift());
            add("menu.history", "Shortcut+Shift+H");
            add("menu.shortcuts", "Shortcut+Shift+Slash");
            for (int i = 0; i < tiles.size(); i++) {
                tiles.get(i).relocate(i % 2 == 0 ? 20 : 450, 22 + i / 2 * 82);
            }
            pane.getChildren().addAll(tiles);
        }

        private void add(String text, String key) {
            // Un comando a cui l'utente ha tolto il tasto non ne mostra uno.
            tile(A11y.plain(I18n.t(text)).replace("…", ""), Keycaps.of(Keymap.effectiveForDefault(key)));
        }

        private void tile(String name, List<String> keys) {
            Label label = new Label(name);
            label.setMinWidth(0);
            label.setWrapText(true);
            HBox.setHgrow(label, Priority.ALWAYS);
            label.setMaxWidth(Double.MAX_VALUE);
            HBox tile = new HBox(12, label, new Keycaps(keys, false));
            tile.getStyleClass().add("intro-tile");
            tile.setAlignment(Pos.CENTER_LEFT);
            tile.setPrefSize(410, 66);
            tile.setMinSize(410, 66);
            tile.setMaxSize(410, 66);
            tiles.add(tile);
        }

        @Override
        void at(double t) {
            for (int i = 0; i < tiles.size(); i++) {
                double start = 0.1 + i * 0.13;
                double k = spring(t, start, 0.55);
                HBox tile = tiles.get(i);
                tile.setOpacity(part(t, start, 0.25));
                tile.setScaleX(0.8 + 0.2 * k);
                tile.setScaleY(0.8 + 0.2 * k);
                ((Keycaps) tile.getChildren().get(1)).press(press(t, 1.5 + i * 0.13, 0.35));
            }
        }
    }

    private static void select(HBox row, boolean on) {
        style(row, "intro-selected", on);
    }

    private static void style(Node n, String style, boolean on) {
        if (on && !n.getStyleClass().contains(style)) {
            n.getStyleClass().add(style);
        } else if (!on) {
            n.getStyleClass().remove(style);
        }
    }
}
