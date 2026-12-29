package deer.client.app.shell;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.PluginNames;
import deer.client.app.editor.FavoritesUi;
import deer.client.app.sqleditor.FavoriteQueries.Favorite;
import deer.client.app.ui.A11y;
import deer.client.app.ui.EmptyState;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.KeyText;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ContentDisplay;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.TilePane;
import javafx.scene.layout.VBox;

/**
 * La pagina iniziale: si vede quando non c'è nessuna scheda aperta (se le
 * preferenze lo vogliono) e da Finestra › Pagina iniziale. In schede su uno
 * sfondo calmo: le connessioni usate di recente, le azioni rapide, gli script
 * recenti, le query preferite, sei scorciatoie e un suggerimento del giorno.
 * Le colonne sono una, due o tre secondo la larghezza; tutto si raggiunge
 * con Tab e ha un nome per il lettore di schermo.
 */
public final class HomePage extends ScrollPane {
    /** Quante connessioni, script e preferite si mostrano. */
    static final int MAX_ITEMS = 6;
    /** Le larghezze oltre le quali le colonne diventano due e tre. */
    static final double TWO_COLUMNS = 620;
    static final double THREE_COLUMNS = 940;
    /** I comandi delle scorciatoie mostrate, con la combinazione presa da {@link Keymap}. */
    static final List<String> SHORTCUTS = List.of("menu.run", "menu.runScript", "menu.newScript", "menu.palette",
            "menu.search");
    /** Le classi di colore dei motori: lo stesso motore ha sempre lo stesso colore. */
    private static final int ENGINE_COLORS = 6;
    private static final String NAME_WIDTH = "deer.nameWidth";

    /** Che cosa fa la pagina, nella finestra che la mostra. */
    public interface Host {
        void newConnection();

        /** Apre la connessione e un editor su di essa. */
        void openConnection(ConnectionProfile profile);

        void newScript();

        /** Chiede un file SQL e lo apre. */
        void openScript();

        void openFile(Path file);

        void importConnections();

        void sampleDatabase();

        void searchEverywhere();

        void runFavorite(Favorite favorite);

        /** Un notebook SQL nuovo. */
        default void newNotebook() {}

        /** Chiede un notebook da aprire. */
        default void openNotebook() {}
    }

    /**
     * L'orologio del saluto, del suggerimento del giorno e di «oggi»/«ieri».
     * È quello di sistema; solo le prove visive lo fissano ({@link #useClock}).
     */
    private static volatile Clock clock = Clock.systemDefaultZone();

    private final AppContext app;
    private final Host host;
    private final GridPane grid = new GridPane();
    private final GridPane keyRows = new GridPane();
    private final VBox page = new VBox(18);
    private final Label greeting = new Label();
    private final Label tipText = new Label();
    private int tip;
    private int columns = -1;
    private Node recent;
    private Node actions;
    private Node scripts;
    private Node favorites;
    /** I file recenti che l'ultima volta non c'erano. */
    private Set<String> missing = Set.of();
    /** Le voci dei file recenti, per file. */
    private final Map<String, Button> recentItems = new HashMap<>();
    private final Node keys;
    private final Runnable keymapListener = this::refreshShortcuts;
    /** Per profilo, che cosa rileggere nella sua carta quando la connessione cambia stato. */
    private final Map<String, Runnable> connectionStates = new HashMap<>();
    private final Consumer<String> sessionsListener = id -> {
        Runnable state = connectionStates.get(id);
        if (state != null) {
            state.run();
        }
    };
    private boolean listening;

    public HomePage(AppContext app, Host host) {
        this.app = app;
        this.host = host;
        getStyleClass().add("home-page");
        setFitToWidth(true);
        setHbarPolicy(ScrollBarPolicy.NEVER);
        A11y.name(this, I18n.t("home.title"));
        grid.getStyleClass().add("home-grid");
        grid.setHgap(16);
        grid.setVgap(16);
        Label brand = new Label("Deer Client");
        brand.getStyleClass().add("home-brand");
        greeting.getStyleClass().add("home-greeting");
        Label subtitle = new Label(I18n.t("home.subtitle"));
        subtitle.getStyleClass().add("home-subtitle");
        subtitle.setWrapText(true);
        VBox header = new VBox(2, brand, greeting, subtitle);
        header.getStyleClass().add("home-header");
        tip = (int) (LocalDate.now(clock).toEpochDay() % TipsDialog.tips().size());
        page.getChildren().addAll(header, tipBar(), grid);
        page.getStyleClass().add("home-content");
        page.setMaxWidth(1180);
        StackPane center = new StackPane(page);
        center.setAlignment(Pos.TOP_CENTER);
        center.getStyleClass().add("home-background");
        setContent(center);
        keys = shortcuts();
        widthProperty().addListener((o, a, w) -> arrange(w.doubleValue()));
        refresh();
        // Una scheda chiusa smette di ascoltare le sessioni e la mappa dei tasti.
        sceneProperty().addListener((o, a, scene) -> listen(scene != null));
    }

    /** La finestra si chiude: la sua scena resta, quindi la pagina va staccata da chi la chiude. */
    public void dispose() {
        listen(false);
    }

    private void listen(boolean on) {
        if (on == listening) {
            return;
        }
        listening = on;
        if (on) {
            app.sessions().addListener(sessionsListener);
            Keymap.addListener(keymapListener);
            refreshShortcuts();
            // Ciò che è successo mentre non ascoltava.
            connectionStates.values().forEach(Runnable::run);
        } else {
            app.sessions().removeListener(sessionsListener);
            Keymap.removeListener(keymapListener);
        }
    }

    /**
     * Fissa l'orologio della pagina iniziale, perché una prova visiva veda lo
     * stesso saluto e lo stesso suggerimento a ogni ora e in ogni giorno. Va
     * chiamato prima di creare la pagina; l'app non lo chiama mai.
     */
    public static void useClock(Clock fixed) {
        clock = java.util.Objects.requireNonNull(fixed);
    }

    /** Rilegge connessioni, file recenti e preferite. */
    public void refresh() {
        int hour = LocalTime.now(clock).getHour();
        greeting.setText(I18n.t(hour < 5 || hour >= 18 ? "home.greeting.evening"
                : hour < 13 ? "home.greeting.morning" : "home.greeting.afternoon"));
        recent = recentConnections();
        actions = quickActions();
        scripts = recentScripts();
        favorites = favoriteQueries();
        refreshShortcuts();
        tipText.setText(TipsDialog.tips().get(tip));
        columns = -1;
        arrange(getWidth());
    }

    private void showFavorites() {
        favorites = favoriteQueries();
        columns = -1;
        arrange(getWidth());
    }

    /** Quante colonne per questa larghezza. */
    static int columnsFor(double width) {
        return width >= THREE_COLUMNS ? 3 : width >= TWO_COLUMNS ? 2 : 1;
    }

    private void arrange(double width) {
        int c = columnsFor(width <= 0 ? THREE_COLUMNS : width);
        if (c == columns) {
            return;
        }
        columns = c;
        grid.getChildren().clear();
        grid.getColumnConstraints().clear();
        for (int i = 0; i < c; i++) {
            ColumnConstraints cc = new ColumnConstraints();
            cc.setPercentWidth(100.0 / c);
            cc.setHgrow(Priority.ALWAYS);
            cc.setFillWidth(true);
            grid.getColumnConstraints().add(cc);
        }
        List<Node> rest = new ArrayList<>();
        grid.add(recent, 0, 0, Math.min(2, c), 1);
        if (c == 3) {
            grid.add(actions, 2, 0);
        } else {
            rest.add(actions);
        }
        rest.add(scripts);
        if (favorites != null) {
            rest.add(favorites);
        }
        rest.add(keys);
        int row = 1;
        int col = 0;
        for (Node n : rest) {
            grid.add(n, col, row);
            GridPane.setValignment(n, javafx.geometry.VPos.TOP);
            col++;
            if (col == c) {
                col = 0;
                row++;
            }
        }
        GridPane.setValignment(recent, javafx.geometry.VPos.TOP);
        GridPane.setValignment(actions, javafx.geometry.VPos.TOP);
    }

    // ------------------------------------------------------------------ schede

    private static VBox card(String styleClass, Icon icon, String title, Node... body) {
        Label t = new Label(title);
        t.getStyleClass().add("home-card-title");
        HBox head = new HBox(8, Icons.get(icon), t);
        head.setAlignment(Pos.CENTER_LEFT);
        head.getStyleClass().add("home-card-head");
        VBox card = new VBox(10, head);
        card.getChildren().addAll(body);
        card.getStyleClass().addAll("home-card", styleClass);
        card.setMaxWidth(Double.MAX_VALUE);
        card.setMaxHeight(Region.USE_PREF_SIZE);
        return card;
    }

    private Node recentConnections() {
        List<ConnectionProfile> list = recentProfiles(app.connections().all(),
                ShellSettings.current().get().lastUsed(), MAX_ITEMS);
        connectionStates.clear();
        if (list.isEmpty()) {
            EmptyState empty = new EmptyState(Icon.DATABASE, I18n.t("home.noConnections"),
                    I18n.t("home.noConnectionsText"))
                    .action(I18n.t("home.action.newConnection"), Icon.NEW_CONNECTION, host::newConnection)
                    .action(I18n.t("home.action.sample"), Icon.DATABASE, host::sampleDatabase).compact();
            return card("home-recent", Icon.DATABASE, I18n.t("home.recentConnections"), empty);
        }
        TilePane tiles = new TilePane(10, 10);
        tiles.getStyleClass().add("home-tiles");
        tiles.setPrefTileWidth(232);
        // Le tessere si allargano per riempire la riga: tante quante ne stanno da almeno 200 px, e di più
        // se serve a leggere intero il nome più lungo.
        tiles.widthProperty().addListener((obs, a, w) -> {
            double least = tiles.getChildren().stream()
                    .mapToDouble(t -> ((DoubleSupplier) t.getProperties().get(NAME_WIDTH)).getAsDouble()).reduce(200, Math::max);
            int n = Math.max(1, (int) ((w.doubleValue() + tiles.getHgap()) / (least + tiles.getHgap())));
            tiles.setPrefTileWidth(Math.floor((w.doubleValue() - (n - 1) * tiles.getHgap()) / n) - 1);
            // Chiesta durante la disposizione, la nuova altezza della scheda si perderebbe.
            Platform.runLater(tiles::requestLayout);
        });
        tiles.setTileAlignment(Pos.TOP_LEFT);
        for (ConnectionProfile p : list) {
            tiles.getChildren().add(connectionTile(p));
        }
        return card("home-recent", Icon.DATABASE, I18n.t("home.recentConnections"), tiles);
    }

    /**
     * Le connessioni da mostrare: prima le usate di recente, dalla più
     * recente, poi le altre per nome, al massimo {@code max}.
     */
    static List<ConnectionProfile> recentProfiles(List<ConnectionProfile> all, Map<String, Long> used, int max) {
        Comparator<ConnectionProfile> byUse = Comparator.comparingLong(p -> -used.getOrDefault(p.id(), 0L));
        return all.stream().sorted(byUse.thenComparing(ConnectionProfile::name, String.CASE_INSENSITIVE_ORDER))
                .limit(max).toList();
    }

    private Button connectionTile(ConnectionProfile p) {
        String driver = app.plugins().byId(p.driverId()).map(PluginNames::of).orElse(p.driverId());
        StackPane engine = new StackPane(Icons.get(Icon.DATABASE));
        engine.getStyleClass().addAll("home-engine", "home-engine-" + engineColor(p.driverId()));
        engine.setMinSize(30, 30);
        engine.setMaxSize(30, 30);
        String shownName = deer.client.app.privacy.Presentation.scrub(p.name());
        Label name = new Label(shownName);
        name.getStyleClass().add("home-conn-name");
        name.setMinWidth(0);
        Label env = environmentChip(p);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox top = new HBox(6, name, spacer, env);
        top.setAlignment(Pos.CENTER_LEFT);
        String where = location(p);
        Label detail = new Label(driver + (where.isEmpty() ? "" : " · " + where));
        detail.getStyleClass().add("home-muted");
        detail.setMinWidth(0);
        Label usedLabel = new Label();
        usedLabel.getStyleClass().addAll("home-muted", "home-small", "home-conn-used");
        VBox text = new VBox(1, top, detail, usedLabel);
        HBox.setHgrow(text, Priority.ALWAYS);
        text.setMinWidth(0);
        HBox box = new HBox(10, engine, text);
        box.setAlignment(Pos.CENTER_LEFT);
        Button tile = new Button();
        tile.setGraphic(box);
        tile.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        tile.getStyleClass().add("home-conn");
        tile.setMaxWidth(Double.MAX_VALUE);
        tile.setMnemonicParsing(false);
        Runnable state = () -> {
            boolean open = app.sessions().isOpen(p.id());
            usedLabel.setText(open ? I18n.t("home.connected")
                    : lastUsed(ShellSettings.current().get().lastUsed().get(p.id())));
            usedLabel.getStyleClass().remove("home-connected");
            if (open) {
                usedLabel.getStyleClass().add("home-connected");
            }
            tile.setAccessibleText(I18n.t("home.openConnection", shownName, p.environment().name(),
                    detail.getText(), usedLabel.getText()));
        };
        state.run();
        connectionStates.put(p.id(), state);
        // Quanto deve essere larga la tessera perché il nome si legga tutto: icona, spazi e margini sono fissi.
        DoubleSupplier nameWidth = () -> Math.ceil(name.prefWidth(-1) + env.prefWidth(-1) + 76);
        tile.getProperties().put(NAME_WIDTH, nameWidth);
        tile.setTooltip(new javafx.scene.control.Tooltip(shownName + "\n" + I18n.t("home.openConnectionHint")));
        tile.setOnAction(e -> host.openConnection(p));
        return tile;
    }

    /** La pillola dell'ambiente, col colore dell'ambiente come nell'editor. */
    static Label environmentChip(ConnectionProfile p) {
        Label env = new Label(p.environment().name());
        env.getStyleClass().addAll("environment-badge", "home-env");
        env.setStyle("-fx-background-color: " + p.environment().color() + "; -fx-text-fill: "
                + deer.client.app.ui.Contrast.textOn(p.environment().color()) + ";");
        env.setMinWidth(Region.USE_PREF_SIZE);
        return env;
    }

    /** Dove sta il database: host e porta, o il nome del file. Vuoto se non si sa dire. */
    public static String location(ConnectionProfile p) {
        if (!p.host().isEmpty()) {
            return p.host() + (p.port() > 0 ? ":" + p.port() : "");
        }
        if (!p.database().isEmpty()) {
            try {
                Path f = Path.of(p.database()).getFileName();
                return f == null ? p.database() : f.toString();
            } catch (RuntimeException e) {
                return p.database();
            }
        }
        return "";
    }

    /** Il colore del motore, da 0 a {@value #ENGINE_COLORS} - 1. */
    static int engineColor(String driverId) {
        return Math.floorMod(driverId.hashCode(), ENGINE_COLORS);
    }

    /** «oggi alle 14:05», «ieri alle 9:30», la data, o «mai aperta». */
    static String lastUsed(Long when) {
        if (when == null || when <= 0) {
            return I18n.t("home.used.never");
        }
        ZonedDateTime t = Instant.ofEpochMilli(when).atZone(clock.getZone());
        LocalDate today = LocalDate.now(clock);
        String time = t.toLocalTime().format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
                .withLocale(I18n.locale()));
        if (t.toLocalDate().equals(today)) {
            return I18n.t("home.used.today", time);
        }
        if (t.toLocalDate().equals(today.minusDays(1))) {
            return I18n.t("home.used.yesterday", time);
        }
        return I18n.t("home.used.on", t.toLocalDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                .withLocale(I18n.locale())));
    }

    private Node quickActions() {
        VBox list = new VBox(2,
                action(Icon.NEW_CONNECTION, I18n.t("home.action.newConnection"), host::newConnection),
                action(Icon.SQL_EDITOR, I18n.t("home.action.editor"), host::newScript),
                action(Icon.FOLDER, I18n.t("home.action.openScript"), host::openScript),
                action(Icon.RECORD, I18n.t("home.action.newNotebook"), host::newNotebook),
                action(Icon.FOLDER, I18n.t("home.action.openNotebook"), host::openNotebook),
                action(Icon.IMPORT, I18n.t("home.action.import"), host::importConnections),
                action(Icon.DATABASE, I18n.t("home.action.sample"), host::sampleDatabase),
                action(Icon.SEARCH, I18n.t("home.action.search"), host::searchEverywhere));
        return card("home-actions", Icon.RUN, I18n.t("home.quickActions"), list);
    }

    private static Button action(Icon icon, String text, Runnable run) {
        Button b = Icons.with(new Button(text), icon);
        b.getStyleClass().add("home-action");
        b.setMaxWidth(Double.MAX_VALUE);
        b.setAlignment(Pos.CENTER_LEFT);
        b.setMnemonicParsing(false);
        b.setOnAction(e -> run.run());
        return b;
    }

    private Node recentScripts() {
        List<String> files = app.settings().recentFiles().stream().limit(MAX_ITEMS).toList();
        if (files.isEmpty()) {
            EmptyState empty = new EmptyState(null, I18n.t("home.noScripts"), I18n.t("home.noScriptsText"))
                    .action(I18n.t("home.action.openScript"), Icon.FOLDER, host::openScript).compact();
            return card("home-scripts", Icon.CODE, I18n.t("home.recentScripts"), empty);
        }
        VBox list = new VBox(2);
        recentItems.clear();
        for (String f : files) {
            Path path = Path.of(f);
            String name = path.getFileName() == null ? f : path.getFileName().toString();
            String folder = path.getParent() == null ? "" : path.getParent().toString();
            Button item = item(Icon.CODE, name, folder, I18n.t("home.openFile", name, folder),
                    () -> host.openFile(path), !missing.contains(f));
            recentItems.put(f, item);
            list.getChildren().add(item);
        }
        // Un file può stare in rete: se c'è si guarda in sottofondo, e intanto vale l'ultima volta.
        Fx.onWhileAlive(ScriptFiles.submit(app.background(), () -> ScriptFiles.missing(files)), this, (page, now) -> {
            page.missing = now;
            page.recentItems.forEach((f, item) -> markMissing(item, now.contains(f)));
        }, (page, e) -> { });
        return card("home-scripts", Icon.CODE, I18n.t("home.recentScripts"), list);
    }

    private Node favoriteQueries() {
        var loading = FavoritesUi.load(app);
        if (!loading.isDone()) {
            // La scheda compare quando il file è letto.
            Fx.onWhileAlive(loading, this, (page, store) -> page.showFavorites(), (page, e) -> { });
            return null;
        }
        if (loading.isCompletedExceptionally()) {
            return null;
        }
        List<Favorite> list = loading.join().all().stream().limit(MAX_ITEMS).toList();
        if (list.isEmpty()) {
            return null;
        }
        VBox box = new VBox(2);
        for (Favorite f : list) {
            String where = f.global() ? I18n.t("home.favoriteGlobal") : app.connections().all().stream()
                    .filter(c -> c.id().equals(f.connectionId())).map(ConnectionProfile::name).findFirst()
                    .orElse("");
            String detail = f.description().isBlank() ? where : f.description();
            box.getChildren().add(item(Icon.RUN, f.name(), detail, I18n.t("home.runFavorite", f.name()),
                    () -> host.runFavorite(f), true));
        }
        return card("home-favorites", Icon.CHECK, I18n.t("home.favorites"), box);
    }

    /** Una riga cliccabile: nome e, accanto, un dettaglio attenuato. */
    private static Button item(Icon icon, String name, String detail, String access, Runnable run, boolean exists) {
        Label n = new Label(name);
        n.getStyleClass().add("home-item-name");
        n.setMinWidth(Region.USE_PREF_SIZE);
        Label d = new Label(detail);
        d.getStyleClass().add("home-muted");
        d.setMinWidth(0);
        HBox box = new HBox(8, Icons.get(icon), n, d);
        box.setAlignment(Pos.CENTER_LEFT);
        Button b = new Button();
        b.setGraphic(box);
        b.setContentDisplay(ContentDisplay.GRAPHIC_ONLY);
        b.getStyleClass().addAll("home-action", "home-item");
        b.setMaxWidth(Double.MAX_VALUE);
        b.setAlignment(Pos.CENTER_LEFT);
        b.setAccessibleText(access);
        b.setOnAction(e -> run.run());
        markMissing(b, !exists);
        return b;
    }

    private static void markMissing(Button item, boolean missing) {
        item.getStyleClass().remove("home-missing");
        if (missing) {
            item.getStyleClass().add("home-missing");
        }
    }

    private Node shortcuts() {
        keyRows.setHgap(12);
        keyRows.setVgap(6);
        keyRows.getStyleClass().add("home-keys");
        ColumnConstraints label = new ColumnConstraints();
        label.setHgrow(Priority.ALWAYS);
        keyRows.getColumnConstraints().addAll(label, new ColumnConstraints());
        return card("home-shortcuts", Icon.PALETTE, I18n.t("home.shortcuts"), keyRows);
    }

    private void refreshShortcuts() {
        keyRows.getChildren().clear();
        int r = 0;
        for (String id : SHORTCUTS) {
            KeyCombination k = Keymap.effective(id);
            if (k == null) {
                continue;
            }
            r = keyRow(keyRows, r, plain(I18n.t(id)), KeyText.of(k));
        }
        keyRow(keyRows, r, plain(I18n.t("home.shortcut.searchEverywhere")), I18n.t("home.shortcut.doubleShift"));
    }

    private static int keyRow(GridPane rows, int r, String text, String combination) {
        Label l = new Label(text);
        l.setWrapText(true);
        l.getStyleClass().add("home-key-label");
        Label k = new Label(combination);
        k.getStyleClass().add("kbd");
        k.setMinWidth(Region.USE_PREF_SIZE);
        rows.addRow(r, l, k);
        GridPane.setHalignment(k, javafx.geometry.HPos.RIGHT);
        return r + 1;
    }

    /** Il testo di una voce di menu senza i puntini finali. */
    static String plain(String menu) {
        String t = A11y.plain(menu).strip();
        return t.endsWith("…") ? t.substring(0, t.length() - 1) : t;
    }

    private Node tipBar() {
        Label title = new Label(I18n.t("home.tip"));
        title.getStyleClass().add("home-tip-title");
        title.setMinWidth(Region.USE_PREF_SIZE);
        tipText.setWrapText(true);
        tipText.getStyleClass().add("home-tip-text");
        HBox.setHgrow(tipText, Priority.ALWAYS);
        tipText.setMaxWidth(Double.MAX_VALUE);
        Button next = new Button(I18n.t("home.nextTip"));
        next.getStyleClass().add("home-link");
        next.setMinWidth(Region.USE_PREF_SIZE);
        next.setOnAction(e -> {
            tip = (tip + 1) % TipsDialog.tips().size();
            tipText.setText(TipsDialog.tips().get(tip));
        });
        HBox bar = new HBox(10, Icons.get(Icon.INFO), title, tipText, next);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("home-tip");
        return bar;
    }

    /** Il suggerimento mostrato, per le prove. */
    String tipShown() {
        return tipText.getText();
    }

    /** Le colonne in uso, per le prove. */
    public int columns() {
        return columns;
    }
}
