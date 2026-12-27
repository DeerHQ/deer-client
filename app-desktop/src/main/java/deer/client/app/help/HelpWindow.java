package deer.client.app.help;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.Theme;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.event.EventHandler;
import javafx.geometry.Bounds;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextField;
import javafx.scene.control.TreeCell;
import javafx.scene.control.TreeItem;
import javafx.scene.control.TreeView;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;

/**
 * La finestra dell'aiuto: a sinistra l'indice del manuale e la ricerca, a
 * destra il capitolo, disegnato da {@link MarkdownView}. Una sola finestra
 * per volta; se l'aiuto si chiede da un dialogo modale la finestra
 * appartiene al dialogo, così resta usabile finché il dialogo è aperto.
 */
public final class HelpWindow {
    private static HelpWindow open;

    private final Manual manual;
    private final Consumer<String> browse;
    private final List<Help.Tour> tours;
    private final Stage stage = new Stage();
    private final TextField search = A11y.name(new TextField(), I18n.t("help.search"));
    private final Label resultCount = new Label();
    private final ListView<Manual.Hit> results = A11y.name(new ListView<>(), I18n.t("help.results"));
    private final TreeView<Manual.Section> toc = A11y.name(new TreeView<>(), I18n.t("help.contents"));
    private final ScrollPane scroll = new ScrollPane();
    private final Label where = new Label();
    private final Label sectionNote = new Label(I18n.t("help.sectionItalian"));
    private final Button back = new Button();
    private final Button forward = new Button();
    private final Deque<Manual.Section> past = new ArrayDeque<>();
    private final Deque<Manual.Section> future = new ArrayDeque<>();
    private final MarkdownView view;
    private Manual.Section current;
    /** La sezione da tenere in cima finché la pagina cambia altezza (immagini che arrivano) e l'utente non scorre. */
    private Manual.Section pendingScroll;
    private int shownChapter = -1;
    private boolean syncingToc;

    private HelpWindow(Manual manual, Window owner, Consumer<String> browse, List<Help.Tour> tours) {
        this.manual = manual;
        this.browse = browse;
        this.tours = tours;
        this.view = new MarkdownView(this::follow, "dark".equals(Theme.resolve(Theme.current())));
        build(owner);
    }

    /**
     * Apre l'aiuto sulla sezione dell'argomento, riusando la finestra già aperta.
     *
     * @param from la finestra da cui si chiede: se è modale l'aiuto le appartiene
     */
    static HelpWindow show(Manual manual, HelpTopic topic, Window from, Consumer<String> browse,
            List<Help.Tour> tours) {
        Window owner = ownerFor(from);
        if (open != null && (open.stage.getOwner() != owner || open.manual != manual)) {
            open.stage.close();
            open = null;
        }
        if (open == null) {
            open = new HelpWindow(manual, owner, browse, tours);
        }
        HelpWindow w = open;
        w.go(manual.of(topic), true);
        if (!w.stage.isShowing()) {
            w.stage.show();
        }
        w.stage.toFront();
        w.stage.requestFocus();
        return w;
    }

    /** La finestra aperta, o {@code null}: per le prove. */
    public static HelpWindow current() {
        return open != null && open.stage.isShowing() ? open : null;
    }

    private static Window ownerFor(Window from) {
        Window w = from;
        while (w != null) {
            if (w instanceof Stage s && s.getModality() != Modality.NONE && s.isShowing()) {
                return s;
            }
            w = w instanceof Stage s ? s.getOwner() : null;
        }
        return Fx.mainWindow();
    }

    private void build(Window owner) {
        search.setPromptText(I18n.t("help.search"));
        search.textProperty().addListener((o, a, b) -> searchFor(b));
        search.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER && !results.getItems().isEmpty()) {
                go(results.getItems().getFirst().section(), true);
                e.consume();
            } else if (e.getCode() == KeyCode.DOWN && !results.getItems().isEmpty()) {
                results.requestFocus();
                results.getSelectionModel().selectFirst();
                e.consume();
            } else if (e.getCode() == KeyCode.ESCAPE && !search.getText().isEmpty()) {
                search.clear();
                e.consume();
            }
        });
        results.setCellFactory(l -> new HitCell());
        results.getSelectionModel().selectedItemProperty().addListener((o, a, hit) -> {
            if (hit != null) {
                go(hit.section(), true);
            }
        });
        results.setPlaceholder(new Label(I18n.t("help.noResults")));
        resultCount.getStyleClass().add("muted");
        toc.setShowRoot(false);
        toc.setRoot(tree());
        toc.setCellFactory(t -> new TreeCell<>() {
            @Override
            protected void updateItem(Manual.Section s, boolean empty) {
                super.updateItem(s, empty);
                setText(empty || s == null ? null : s.title());
                getStyleClass().remove("help-toc-chapter");
                if (!empty && s != null && s.level() <= 2) {
                    getStyleClass().add("help-toc-chapter");
                }
            }
        });
        toc.getSelectionModel().selectedItemProperty().addListener((o, a, item) -> {
            if (!syncingToc && item != null && item.getValue() != null) {
                go(item.getValue(), true);
            }
        });
        StackPane lists = new StackPane(toc, results);
        results.visibleProperty().bind(search.textProperty().isNotEmpty());
        toc.visibleProperty().bind(results.visibleProperty().not());
        resultCount.visibleProperty().bind(results.visibleProperty());
        resultCount.managedProperty().bind(resultCount.visibleProperty());
        VBox.setVgrow(lists, Priority.ALWAYS);
        VBox left = new VBox(6, search, resultCount, lists);
        left.setPadding(new Insets(8));
        left.getStyleClass().add("help-sidebar");
        left.setMinWidth(220);

        Icons.only(back, Icon.CHEVRON_LEFT, I18n.t("help.back"));
        Icons.only(forward, Icon.CHEVRON_RIGHT, I18n.t("help.forward"));
        back.setOnAction(e -> back());
        forward.setOnAction(e -> forward());
        back.setDisable(true);
        forward.setDisable(true);
        where.getStyleClass().add("help-where");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox bar = new HBox(6, back, forward, where, spacer);
        if (!tours.isEmpty()) {
            MenuButton tourMenu = new MenuButton(I18n.t("help.tours"));
            for (Help.Tour t : tours) {
                MenuItem item = new MenuItem(t.title());
                item.setOnAction(e -> startTour(t));
                tourMenu.getItems().add(item);
            }
            bar.getChildren().add(tourMenu);
        }
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(6, 8, 6, 8));
        bar.getStyleClass().add("help-bar");
        VBox top = new VBox(bar);
        if (!tours.isEmpty() && owner instanceof Stage s && s.getModality() != Modality.NONE) {
            Label wait = new Label(I18n.t("help.tour.wait"));
            wait.setWrapText(true);
            wait.getStyleClass().add("help-note");
            top.getChildren().add(wait);
        }
        if (manual.fallback()) {
            Label note = new Label(I18n.t("help.onlyItalian"));
            note.setWrapText(true);
            note.getStyleClass().add("help-note");
            note.setMaxWidth(Double.MAX_VALUE);
            top.getChildren().add(note);
        }
        sectionNote.setWrapText(true);
        sectionNote.getStyleClass().addAll("help-note", "help-section-note");
        sectionNote.setMaxWidth(Double.MAX_VALUE);
        sectionNote.setVisible(false);
        sectionNote.managedProperty().bind(sectionNote.visibleProperty());
        top.getChildren().add(sectionNote);
        scroll.setContent(view.node());
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("help-scroll");
        A11y.name(scroll, I18n.t("help.page"));
        scroll.viewportBoundsProperty().addListener((o, a, b) -> view.fitImages(b.getWidth()));
        view.node().heightProperty().addListener((o, a, b) -> {
            if (pendingScroll != null) {
                applyScroll(pendingScroll);
            }
        });
        scroll.addEventFilter(javafx.scene.input.ScrollEvent.SCROLL, e -> pendingScroll = null);
        scroll.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, e -> pendingScroll = null);
        scroll.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> pendingScroll = null);
        BorderPane right = new BorderPane(scroll, top, null, null, null);
        SplitPane split = new SplitPane(left, right);
        split.setOrientation(Orientation.HORIZONTAL);
        split.setDividerPositions(0.28);
        SplitPane.setResizableWithParent(left, false);
        BorderPane root = new BorderPane(split);
        root.getStyleClass().add("help-window");
        HelpContext.tag(root, HelpTopic.HELP);
        Scene scene = new Scene(root, 1060, 760);
        if (Fx.mainWindow() != null && Fx.mainWindow().getScene() != null) {
            scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
        }
        stage.setScene(scene);
        stage.setTitle(I18n.t("help.title"));
        if (owner != null) {
            stage.initOwner(owner);
        }
        stage.setOnHidden(e -> {
            if (open == this) {
                open = null;
            }
        });
    }

    private TreeItem<Manual.Section> tree() {
        TreeItem<Manual.Section> root = new TreeItem<>();
        TreeItem<Manual.Section> chapter = null;
        for (Manual.Section s : manual.sections()) {
            if (s.slug().equals("indice")) {
                continue;
            }
            TreeItem<Manual.Section> item = new TreeItem<>(s);
            if (s.level() == 3 && chapter != null) {
                chapter.getChildren().add(item);
            } else {
                root.getChildren().add(item);
                chapter = s.level() == 2 ? item : null;
            }
        }
        return root;
    }

    // ------------------------------------------------------------------ navigazione

    /** Mostra una sezione; con {@code record} la mette nella storia di Indietro. */
    public void go(Manual.Section s, boolean record) {
        if (s == null) {
            return;
        }
        if (record && current != null && current != s) {
            past.push(current);
            future.clear();
        }
        current = s;
        if (s.chapter() != shownChapter) {
            view.clear();
            for (Manual.Section x : manual.chapter(s)) {
                Help.Tour tour = tourOf(x);
                if (tour == null || x.blocks().isEmpty()) {
                    view.add(x.blocks());
                } else {
                    // Il pulsante del giro sta subito sotto il titolo della sezione.
                    view.add(x.blocks().subList(0, 1));
                    view.add(tourButton(tour));
                    view.add(x.blocks().subList(1, x.blocks().size()));
                }
            }
            shownChapter = s.chapter();
        }
        sectionNote.setVisible(manual.untranslated(s));
        Manual.Section chapter = manual.sections().get(s.chapter());
        where.setText(s.level() == 3 ? chapter.title() + " › " + s.title() : s.title());
        back.setDisable(past.isEmpty());
        forward.setDisable(future.isEmpty());
        selectInToc(s);
        scrollTo(s);
    }

    /** Il giro guidato della sezione, se ne ha uno. */
    private Help.Tour tourOf(Manual.Section s) {
        for (Help.Tour t : tours) {
            if (t.topic() != null && manual.of(t.topic()) == s) {
                return t;
            }
        }
        return null;
    }

    private void startTour(Help.Tour tour) {
        Window owner = stage.getOwner();
        stage.close();
        afterDialogs(owner, tour);
    }

    // Il giro agisce sulla finestra principale. Non chiudiamo i dialoghi
    // dell'utente né sostituiamo i loro gestori di chiusura.
    private static void afterDialogs(Window owner, Help.Tour tour) {
        if (owner instanceof Stage dialog && dialog.isShowing() && dialog.getModality() != Modality.NONE) {
            if (!dialog.getProperties().containsKey(Help.Tour.class)) {
                dialog.addEventHandler(WindowEvent.WINDOW_HIDDEN, new EventHandler<WindowEvent>() {
                    @Override
                    public void handle(WindowEvent event) {
                        dialog.removeEventHandler(WindowEvent.WINDOW_HIDDEN, this);
                        Help.Tour next = (Help.Tour) dialog.getProperties().remove(Help.Tour.class);
                        afterDialogs(dialog.getOwner(), next);
                    }
                });
            }
            dialog.getProperties().put(Help.Tour.class, tour);
            return;
        }
        Platform.runLater(tour.start());
    }

    private Node tourButton(Help.Tour tour) {
        Button b = new Button(I18n.t("help.startTour"));
        b.getStyleClass().add("help-tour-button");
        A11y.name(b, I18n.t("help.startTour") + ": " + tour.title());
        b.setOnAction(e -> startTour(tour));
        return b;
    }

    private void back() {
        if (!past.isEmpty()) {
            future.push(current);
            Manual.Section s = past.pop();
            current = null;
            go(s, false);
        }
    }

    private void forward() {
        if (!future.isEmpty()) {
            past.push(current);
            Manual.Section s = future.pop();
            current = null;
            go(s, false);
        }
    }

    private void selectInToc(Manual.Section s) {
        syncingToc = true;
        try {
            TreeItem<Manual.Section> item = find(toc.getRoot(), s);
            if (item != null) {
                if (item.getParent() != null) {
                    item.getParent().setExpanded(true);
                }
                toc.getSelectionModel().select(item);
                int row = toc.getRow(item);
                if (row >= 0) {
                    toc.scrollTo(Math.max(0, row - 3));
                }
            } else {
                toc.getSelectionModel().clearSelection();
            }
        } finally {
            syncingToc = false;
        }
    }

    private static TreeItem<Manual.Section> find(TreeItem<Manual.Section> item, Manual.Section s) {
        if (item.getValue() == s) {
            return item;
        }
        for (TreeItem<Manual.Section> c : item.getChildren()) {
            TreeItem<Manual.Section> f = find(c, s);
            if (f != null) {
                return f;
            }
        }
        return null;
    }

    private void scrollTo(Manual.Section s) {
        pendingScroll = s;
        applyScroll(s);
        // Il testo a capo cambia l'altezza dopo il primo layout; le immagini quando arrivano.
        Platform.runLater(() -> {
            if (pendingScroll == s) {
                applyScroll(s);
            }
        });
    }

    private void applyScroll(Manual.Section s) {
        Node anchor = view.anchors().get(s.slug());
        VBox content = view.node();
        content.applyCss();
        content.layout();
        double total = content.getHeight() - scroll.getViewportBounds().getHeight();
        if (anchor == null || total <= 0 || s.level() == 1 || s.index() == s.chapter()) {
            scroll.setVvalue(0);
            return;
        }
        Bounds b = anchor.getBoundsInParent();
        scroll.setVvalue(Math.min(1, Math.max(0, (b.getMinY() - 8) / total)));
    }

    private void follow(String target) {
        if (target.startsWith("#")) {
            manual.bySlug(target.substring(1)).ifPresent(s -> go(s, true));
        } else if (target.startsWith("http://") || target.startsWith("https://")) {
            browse.accept(target);
        } else {
            browse.accept(Help.repositoryUrl(target));
        }
    }

    private void searchFor(String text) {
        List<Manual.Hit> hits = manual.search(text == null ? "" : text);
        results.getSelectionModel().clearSelection();
        results.getItems().setAll(hits);
        resultCount.setText(I18n.t("help.resultCount", hits.size()));
    }

    // ------------------------------------------------------------------ per le prove

    /** La finestra. */
    public Stage stage() {
        return stage;
    }

    /** Il manuale mostrato. */
    public Manual manual() {
        return manual;
    }

    /** La sezione mostrata. */
    public Manual.Section section() {
        return current;
    }

    /** Il campo di ricerca. */
    public TextField searchField() {
        return search;
    }

    /** I risultati della ricerca. */
    public List<Manual.Hit> hits() {
        return List.copyOf(results.getItems());
    }

    /** Vero se il titolo della sezione è visibile nella pagina. */
    public boolean headingVisible() {
        Node anchor = current == null ? null : view.anchors().get(current.slug());
        if (anchor == null) {
            return false;
        }
        Bounds inScroll = scroll.sceneToLocal(anchor.localToScene(anchor.getBoundsInLocal()));
        return inScroll.getMinY() >= -1 && inScroll.getMinY() < scroll.getViewportBounds().getHeight();
    }

    /** Vero se la pagina avvisa che la sezione mostrata è rimasta in italiano. */
    public boolean sectionNoteShown() {
        return sectionNote.isVisible();
    }

    /** Il pulsante «Avvia il giro guidato» della pagina mostrata, o {@code null}. */
    public Button tourButton() {
        return view.node().lookup(".help-tour-button") instanceof Button b ? b : null;
    }

    /** Un risultato: il titolo della sezione e un estratto. */
    private final class HitCell extends ListCell<Manual.Hit> {
        @Override
        protected void updateItem(Manual.Hit hit, boolean empty) {
            super.updateItem(hit, empty);
            if (empty || hit == null) {
                setGraphic(null);
                setText(null);
                return;
            }
            Text title = new Text(hit.section().title());
            title.getStyleClass().addAll("help-text", "help-strong", "help-hit-title");
            Manual.Section chapter = manual.sections().get(hit.section().chapter());
            Label where = new Label(hit.section().level() == 3 ? chapter.title() : "");
            where.getStyleClass().add("muted");
            where.setManaged(!where.getText().isEmpty());
            Text snippet = new Text(hit.snippet());
            snippet.getStyleClass().addAll("help-text", "help-hit-snippet");
            TextFlow body = new TextFlow(snippet);
            body.setMaxWidth(Math.max(160, getListView().getWidth() - 32));
            body.setPrefWidth(Math.max(160, getListView().getWidth() - 32));
            VBox box = new VBox(2, new TextFlow(title), where, body);
            setText(null);
            setGraphic(box);
            setAccessibleText(hit.section().title() + ". " + hit.snippet());
        }
    }
}
