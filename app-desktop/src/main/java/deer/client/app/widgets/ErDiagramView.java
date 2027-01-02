package deer.client.app.widgets;

import deer.client.app.Fx;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.beans.property.ReadOnlyDoubleProperty;
import javafx.beans.property.ReadOnlyObjectProperty;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.geometry.BoundingBox;
import javafx.geometry.Bounds;
import javafx.geometry.Dimension2D;
import javafx.geometry.Point2D;
import javafx.geometry.Rectangle2D;
import javafx.scene.Cursor;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Tooltip;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.input.ZoomEvent;
import javafx.scene.layout.Background;
import javafx.scene.layout.BackgroundFill;
import javafx.scene.layout.Pane;
import javafx.scene.paint.Color;
import javafx.scene.paint.Paint;
import javafx.scene.shape.Circle;
import javafx.scene.shape.CubicCurveTo;
import javafx.scene.shape.Line;
import javafx.scene.shape.MoveTo;
import javafx.scene.shape.Path;
import javafx.scene.shape.PathElement;
import javafx.scene.shape.Rectangle;
import javafx.scene.shape.SVGPath;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.Text;
import javafx.scene.transform.Scale;
import javafx.scene.transform.Translate;

/**
 * Diagramma ER: ogni tabella è un box con intestazione e colonne (◆ per la
 * chiave primaria, ↗ per le chiavi esterne, tipo in grigio), i collegamenti
 * sono curve da bordo a bordo con la notazione crow's foot, con il lato
 * «molti» sulla tabella che ha la chiave esterna.
 *
 * <p>Il layout iniziale è automatico ({@link #relayout()}). Le tabelle si
 * trascinano col mouse e i collegamenti le seguono; trascinando lo sfondo
 * si sposta la vista; la rotella e il pinch fanno lo zoom attorno al
 * puntatore (Shift+rotella, o lo scorrimento orizzontale, spostano). Un
 * clic seleziona una tabella ed evidenzia i suoi collegamenti, il doppio
 * clic chiama {@link #setOnOpenTable(Consumer)}.
 *
 * <p>Regge un centinaio di tabelle: i box sono forme semplici, e mentre se ne
 * trascina uno si ricalcolano solo i suoi collegamenti.
 */
public final class ErDiagramView extends Pane {
    /** Zoom minimo. */
    public static final double MIN_ZOOM = 0.1;
    /** Zoom massimo. */
    public static final double MAX_ZOOM = 3.0;
    private static final double ZOOM_STEP = 1.2;
    private static final double FIT_MARGIN = 30;
    private static final Font FONT = Font.font("System", 12);
    private static final Font HEADER_FONT = Font.font("System", FontWeight.BOLD, 12.5);
    private static final Font PK_FONT = Font.font("System", FontWeight.BOLD, 12);
    private static final Font ICON_FONT = Font.font("System", 10);

    /** Falso per la copia da fotografare: le righe da mostrare le decide la foto. */
    private final boolean onScreen;
    private final Group content = new Group();
    /** Da lontano le curve si disegnano a gruppi: con mille collegamenti costa meno della metà. */
    private final Group farLinks = new Group();
    private boolean linksFar;
    private boolean farStale = true;
    /** Falso finché non si sa se le curve si vedono da vicino o da lontano. */
    private boolean linksShown;
    private final Group linkLayer = new Group();
    private final Group tableLayer = new Group();
    private final Group noteLayer = new Group();
    private final Map<String, NoteNode> noteNodes = new LinkedHashMap<>();
    private Runnable onLayoutChanged;
    private boolean manualLayout;
    private final Translate pan = new Translate();
    private final Scale scale = new Scale(1, 1, 0, 0);
    private final Map<String, TableNode> nodes = new LinkedHashMap<>();
    private final List<LinkNode> links = new ArrayList<>();
    private final Map<String, List<LinkNode>> linksByTable = new HashMap<>();
    private final ReadOnlyObjectWrapper<ErTable> selected = new ReadOnlyObjectWrapper<>(this, "selected");
    private ErModel model = new ErModel(List.of(), List.of());
    private ErNotation notation = ErNotation.CROWS_FOOT;
    private Consumer<ErTable> onOpenTable;
    private boolean fitPending;
    /** Vero finché un diagramma grande aspetta il primo fotogramma della vista per entrarci. */
    private boolean entering;
    private double dragStartX;
    private double dragStartY;
    private double panStartX;
    private double panStartY;
    private boolean panMoved;
    /** La nota scelta dalla tastiera, o null. */
    private NoteNode selectedNote;

    /** Crea il diagramma vuoto. */
    public ErDiagramView() {
        this(true);
    }

    private ErDiagramView(boolean onScreen) {
        this.onScreen = onScreen;
        getStyleClass().add("er-diagram");
        setPrefSize(800, 600);
        setMinSize(0, 0);
        content.getTransforms().addAll(pan, scale);
        farLinks.setMouseTransparent(true);
        content.getChildren().addAll(farLinks, linkLayer, tableLayer, noteLayer);
        content.setManaged(false);
        getChildren().add(content);
        Rectangle clip = new Rectangle();
        clip.widthProperty().bind(widthProperty());
        clip.heightProperty().bind(heightProperty());
        setClip(clip);

        setOnMousePressed(e -> {
            if (e.getButton() == MouseButton.PRIMARY || e.getButton() == MouseButton.MIDDLE) {
                dragStartX = e.getX();
                dragStartY = e.getY();
                panStartX = pan.getX();
                panStartY = pan.getY();
                panMoved = false;
            }
            requestFocus();
        });
        setOnMouseDragged(e -> {
            if (e.getButton() == MouseButton.PRIMARY || e.getButton() == MouseButton.MIDDLE) {
                double dx = e.getX() - dragStartX;
                double dy = e.getY() - dragStartY;
                if (Math.abs(dx) + Math.abs(dy) > 2) {
                    panMoved = true;
                    setCursor(Cursor.CLOSED_HAND);
                }
                pan.setX(panStartX + dx);
                pan.setY(panStartY + dy);
            }
        });
        setOnMouseReleased(e -> {
            setCursor(Cursor.DEFAULT);
            if (!panMoved && e.getButton() == MouseButton.PRIMARY) {
                select((String) null);
            }
        });
        setOnScroll(this::onScroll);
        setOnZoom(this::onZoom);
        pan.setOnTransformChanged(e -> requestLayout());
        scale.setOnTransformChanged(e -> requestLayout());
        setFocusTraversable(true);
        addEventHandler(javafx.scene.input.KeyEvent.KEY_PRESSED, this::onKey);
        deer.client.app.ui.A11y.contextMenuKey(this, at -> {
            if (selectedNote != null) {
                Bounds b = selectedNote.localToScreen(selectedNote.getBoundsInLocal());
                selectedNote.menu.show(selectedNote, b == null ? at.getX() : b.getMinX() + 12,
                        b == null ? at.getY() : b.getMaxY());
            }
        });
        // Per il lettore di schermo il diagramma è un testo che dice che cosa è scelto.
        setAccessibleRole(javafx.scene.AccessibleRole.TEXT);
        setAccessibleRoleDescription(deer.client.app.I18n.t("access.er.role"));
        setAccessibleHelp(deer.client.app.I18n.t("access.er.help"));
        describe();
    }

    // ------------------------------------------------------------------
    // Tastiera e lettore di schermo
    // ------------------------------------------------------------------

    /**
     * Il diagramma dalla tastiera: le frecce scelgono la tabella vicina,
     * Invio la apre, Maiusc+frecce spostano la tabella o la nota scelta,
     * Alt+frecce scorrono la vista, più e meno cambiano lo zoom, 0 adatta,
     * N passa alle note, Canc toglie la nota scelta, Esc toglie la selezione.
     */
    private void onKey(javafx.scene.input.KeyEvent e) {
        if (e.isShortcutDown() || e.isControlDown() || e.isMetaDown()) {
            return;
        }
        int dx = switch (e.getCode()) {
            case LEFT, KP_LEFT -> -1;
            case RIGHT, KP_RIGHT -> 1;
            default -> 0;
        };
        int dy = switch (e.getCode()) {
            case UP, KP_UP -> -1;
            case DOWN, KP_DOWN -> 1;
            default -> 0;
        };
        if (dx != 0 || dy != 0) {
            if (e.isAltDown()) {
                pan.setX(pan.getX() - dx * KEY_PAN);
                pan.setY(pan.getY() - dy * KEY_PAN);
            } else if (e.isShiftDown()) {
                nudge(dx * KEY_MOVE, dy * KEY_MOVE);
            } else {
                selectNeighbour(dx, dy);
            }
            e.consume();
            return;
        }
        if (e.isAltDown()) {
            return;
        }
        switch (e.getCode()) {
            case ENTER -> {
                if (selectedNote != null) {
                    selectedNote.edit();
                } else if (selected.get() != null && onOpenTable != null) {
                    onOpenTable.accept(selected.get());
                } else {
                    return;
                }
            }
            case ESCAPE -> {
                if (selected.get() == null && selectedNote == null) {
                    return;
                }
                select((String) null);
            }
            case HOME -> selectAndShow(sortedNodes().stream().findFirst().orElse(null));
            case END -> selectAndShow(sortedNodes().stream().reduce((a, b) -> b).orElse(null));
            case N -> selectNextNote(e.isShiftDown() ? -1 : 1);
            case DELETE, BACK_SPACE -> {
                if (selectedNote == null) {
                    return;
                }
                removeNote(selectedNote.note.id());
            }
            case PLUS, ADD, EQUALS -> zoomIn();
            case MINUS, SUBTRACT -> zoomOut();
            case DIGIT0, NUMPAD0 -> fit();
            default -> {
                return;
            }
        }
        e.consume();
    }

    /** Di quanti pixel del diagramma Maiusc+freccia sposta la tabella o la nota scelta. */
    private static final double KEY_MOVE = 10;
    /** Di quanti pixel della vista Alt+freccia scorre il diagramma. */
    private static final double KEY_PAN = 40;

    private List<TableNode> sortedNodes() {
        List<TableNode> out = new ArrayList<>(nodes.values());
        out.sort(Comparator.comparing((TableNode n) -> n.table.name(), String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    private void selectAndShow(TableNode node) {
        if (node == null) {
            return;
        }
        select(node.table.id());
        double vx = pan.getX() + (node.getLayoutX() + node.width / 2) * scale.getX();
        double vy = pan.getY() + (node.getLayoutY() + node.height / 2) * scale.getY();
        if (vx < 30 || vy < 30 || vx > getWidth() - 30 || vy > getHeight() - 30) {
            centerOn(node.table.id());
        }
    }

    /** Sceglie la tabella più vicina in quella direzione; senza una scelta, la prima per nome. */
    private void selectNeighbour(int dx, int dy) {
        TableNode from = selected.get() == null ? null : nodes.get(selected.get().id());
        if (from == null) {
            selectAndShow(sortedNodes().stream().findFirst().orElse(null));
            return;
        }
        double fx = from.getLayoutX() + from.width / 2;
        double fy = from.getLayoutY() + from.height / 2;
        TableNode best = null;
        double bestScore = Double.MAX_VALUE;
        for (TableNode n : nodes.values()) {
            double ox = n.getLayoutX() + n.width / 2 - fx;
            double oy = n.getLayoutY() + n.height / 2 - fy;
            double along = dx != 0 ? ox * dx : oy * dy;
            double across = dx != 0 ? Math.abs(oy) : Math.abs(ox);
            if (n == from || along <= 0) {
                continue;
            }
            double score = along + 2 * across;
            if (score < bestScore) {
                bestScore = score;
                best = n;
            }
        }
        selectAndShow(best);
    }

    /** Sposta la tabella o la nota scelta, come un trascinamento. */
    private void nudge(double dx, double dy) {
        if (selectedNote != null) {
            place(selectedNote, selectedNote.getLayoutX() + dx, selectedNote.getLayoutY() + dy);
            fireLayoutChanged();
            return;
        }
        TableNode node = selected.get() == null ? null : nodes.get(selected.get().id());
        if (node == null) {
            return;
        }
        place(node, node.getLayoutX() + dx, node.getLayoutY() + dy);
        requestLayout();
        for (LinkNode l : linksByTable.getOrDefault(node.table.id(), List.of())) {
            l.update();
        }
        manualLayout = true;
        fireLayoutChanged();
    }

    private void selectNextNote(int step) {
        List<NoteNode> all = new ArrayList<>(noteNodes.values());
        if (all.isEmpty()) {
            return;
        }
        int i = all.indexOf(selectedNote);
        NoteNode next = all.get(i < 0 ? (step > 0 ? 0 : all.size() - 1) : Math.floorMod(i + step, all.size()));
        select((String) null);
        selectedNote = next;
        next.setSelected(true);
        next.toFront();
        describe();
    }

    private void clearNote() {
        if (selectedNote != null) {
            selectedNote.setSelected(false);
            selectedNote = null;
        }
    }

    /** Aggiorna ciò che il lettore di schermo legge del diagramma: quante tabelle, e che cosa è scelto. */
    private void describe() {
        String text = deer.client.app.I18n.t("access.er.summary", nodes.size(), links.size());
        ErTable t = selected.get();
        if (selectedNote != null) {
            text += ". " + deer.client.app.I18n.t("access.er.note", selectedNote.note.text());
        } else if (t != null) {
            java.util.Set<String> linked = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for (LinkNode l : linksByTable.getOrDefault(t.id(), List.of())) {
                linked.add((l.from.table.id().equals(t.id()) ? l.to : l.from).table.name());
            }
            text += ". " + (linked.isEmpty()
                    ? deer.client.app.I18n.t("access.er.selectedAlone", t.qualifiedName(), t.columns().size())
                    : deer.client.app.I18n.t("access.er.selected", t.qualifiedName(), t.columns().size(),
                            String.join(", ", linked)));
        }
        setAccessibleText(text);
        notifyAccessibleAttributeChanged(javafx.scene.AccessibleAttribute.TEXT);
    }

    // ------------------------------------------------------------------
    // Modello e layout
    // ------------------------------------------------------------------

    /** Le classi di stile in più per tabella e per colonna, come quelle del confronto di schema. */
    private Map<String, String> tableMarks = Map.of();
    private Map<String, String> columnMarks = Map.of();

    /**
     * Segna tabelle e colonne con una classe di stile, per esempio quelle
     * aggiunte, tolte o cambiate in un confronto. Vale dal prossimo
     * {@link #setModel}.
     *
     * @param tables classe per id di tabella
     * @param columns classe per {@link #columnMarkKey(String, String)}
     */
    public void setMarks(Map<String, String> tables, Map<String, String> columns) {
        this.tableMarks = Map.copyOf(tables);
        this.columnMarks = Map.copyOf(columns);
    }

    /** La chiave di una colonna per {@link #setMarks}. */
    public static String columnMarkKey(String tableId, String column) {
        return tableId + "\u0000" + column;
    }

    /** Mostra un nuovo modello, con layout automatico, adattato alla vista. */
    public void setModel(ErModel model) {
        followUiScale();
        build(model);
        autoLayout();
        describe();
    }

    /** Costruisce tabelle e collegamenti, ancora senza posizioni. */
    private void build(ErModel model) {
        this.model = model == null ? new ErModel(List.of(), List.of()) : model;
        selected.set(null);
        nodes.clear();
        links.clear();
        linksByTable.clear();
        tableLayer.getChildren().clear();
        linkLayer.getChildren().clear();
        noteLayer.getChildren().clear();
        selectedNote = null;
        noteNodes.clear();
        List<TableNode> created = new ArrayList<>();
        for (ErTable t : this.model.tables()) {
            if (!nodes.containsKey(t.id())) {
                TableNode n = new TableNode(t);
                nodes.put(t.id(), n);
                created.add(n);
            }
        }
        tableLayer.getChildren().setAll(created);
        var lanes = ErGeometry.reciprocalLanes(this.model.links());
        for (ErLink l : this.model.links()) {
            TableNode from = nodes.get(l.fromTableId());
            TableNode to = nodes.get(l.toTableId());
            if (from == null || to == null) {
                continue;
            }
            LinkNode ln = new LinkNode(l, from, to, lanes.get(l));
            links.add(ln);
            linksByTable.computeIfAbsent(from.table.id(), k -> new ArrayList<>()).add(ln);
            if (to != from) {
                linksByTable.computeIfAbsent(to.table.id(), k -> new ArrayList<>()).add(ln);
            }
        }
        // In una finestra li aggiunge showLinks, che sa quali servono: da lontano quasi nessuno.
        linksShown = !onScreen;
        if (!onScreen) {
            linkLayer.getChildren().setAll(links);
        }
        linksChanged();
        widths.clear();
        if (onScreen && getScene() == null && nodes.size() > LARGE) {
            entering = true;
            getChildren().remove(content);
        }
    }

    /**
     * Mette nella vista un diagramma grande dopo il primo fotogramma. Una vista nuova
     * ha una barra che si assesta nel secondo, e lì la finestra resterebbe ferma fino
     * alla fine del disegno di tutte le tabelle: la prima volta più di mezzo secondo.
     */
    private void enter() {
        entering = false;
        Fx.afterFrame(() -> {
            if (content.getParent() == null) {
                getChildren().addFirst(content);
                requestLayout();
            }
        });
    }

    /** Il modello mostrato. */
    public ErModel getModel() {
        return model;
    }

    /**
     * Ricalcola il layout automatico e adatta la vista: la disposizione fatta
     * a mano si perde (le note restano). Avvisa
     * {@link #setOnLayoutChanged(Runnable)}.
     */
    public void relayout() {
        autoLayout();
        fireLayoutChanged();
    }

    private void autoLayout() {
        Map<String, Point2D> positions = ErLayout.compute(model, sizes());
        setPositions(positions);
        manualLayout = false;
        requestFit();
    }

    /**
     * Applica una disposizione salvata: le tabelle nominate vanno nelle loro
     * posizioni (le altre restano in quella automatica), le note sostituiscono
     * quelle presenti, e la vista si adatta. Non avvisa
     * {@link #setOnLayoutChanged(Runnable)}.
     */
    public void applyLayout(Map<String, Point2D> positions, List<ErNote> notes) {
        Map<String, Point2D> known = new LinkedHashMap<>();
        positions.forEach((id, p) -> {
            if (nodes.containsKey(id)) {
                known.put(id, p);
            }
        });
        setPositions(known);
        manualLayout = !known.isEmpty();
        setNotes(notes);
        requestFit();
    }

    /** Vero se almeno una tabella è stata spostata a mano dopo l'ultimo layout automatico. */
    public boolean isManualLayout() {
        return manualLayout;
    }

    /**
     * Chiamato quando la disposizione cambia per mano dell'utente: una
     * tabella trascinata, una nota aggiunta, spostata, modificata o tolta, il
     * layout automatico richiesto con {@link #relayout()}.
     */
    public void setOnLayoutChanged(Runnable action) {
        this.onLayoutChanged = action;
    }

    private void fireLayoutChanged() {
        if (onLayoutChanged != null) {
            onLayoutChanged.run();
        }
    }

    // ------------------------------------------------------------------
    // Note
    // ------------------------------------------------------------------

    /** Le note, nell'ordine in cui sono state aggiunte, con le posizioni correnti. */
    public List<ErNote> getNotes() {
        return noteNodes.values().stream().map(NoteNode::note).toList();
    }

    /** Sostituisce le note. Non avvisa {@link #setOnLayoutChanged(Runnable)}. */
    public void setNotes(List<ErNote> notes) {
        noteLayer.getChildren().clear();
        selectedNote = null;
        noteNodes.clear();
        for (ErNote n : notes == null ? List.<ErNote>of() : notes) {
            NoteNode node = new NoteNode(n);
            noteNodes.put(n.id(), node);
            noteLayer.getChildren().add(node);
        }
    }

    /**
     * Aggiunge una nota al centro della vista e avvisa
     * {@link #setOnLayoutChanged(Runnable)}.
     *
     * @return la nota aggiunta
     */
    public ErNote addNote(String text) {
        double s = scale.getX();
        double x = (getWidth() / 2 - pan.getX()) / s - NOTE_WIDTH / 2;
        double y = (getHeight() / 2 - pan.getY()) / s - 20;
        ErNote note = new ErNote(java.util.UUID.randomUUID().toString(), text, Math.round(x), Math.round(y));
        NoteNode node = new NoteNode(note);
        noteNodes.put(note.id(), node);
        noteLayer.getChildren().add(node);
        fireLayoutChanged();
        return note;
    }

    /** Chiede il testo di una nota nuova e, se l'utente conferma, la aggiunge al centro della vista. */
    public void promptNewNote() {
        askNoteText("").filter(t -> !t.isBlank()).ifPresent(this::addNote);
    }

    /** Cambia il testo di una nota e avvisa {@link #setOnLayoutChanged(Runnable)}. */
    public void setNoteText(String id, String text) {
        NoteNode node = noteNodes.get(id);
        if (node != null) {
            node.setText(text);
            fireLayoutChanged();
        }
    }

    /** Toglie una nota e avvisa {@link #setOnLayoutChanged(Runnable)}. */
    public void removeNote(String id) {
        NoteNode node = noteNodes.remove(id);
        if (node != null) {
            if (node == selectedNote) {
                selectedNote = null;
                describe();
            }
            noteLayer.getChildren().remove(node);
            fireLayoutChanged();
        }
    }

    /** Chiede il testo di una nota in una finestra; vuoto se l'utente annulla. */
    private java.util.Optional<String> askNoteText(String current) {
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> dialog = new javafx.scene.control.Dialog<>();
        if (getScene() != null) {
            dialog.initOwner(getScene().getWindow());
        }
        dialog.setTitle(deer.client.app.I18n.t("widgets.er.noteTitle"));
        javafx.scene.control.TextArea area = new javafx.scene.control.TextArea(current);
        area.setWrapText(true);
        area.setPrefSize(360, 160);
        dialog.getDialogPane().setContent(area);
        dialog.getDialogPane().getButtonTypes().addAll(javafx.scene.control.ButtonType.OK,
                javafx.scene.control.ButtonType.CANCEL);
        javafx.application.Platform.runLater(area::requestFocus);
        return dialog.showAndWait().filter(b -> b == javafx.scene.control.ButtonType.OK).map(b -> area.getText());
    }

    /** Larghezza delle note, in pixel del diagramma. */
    static final double NOTE_WIDTH = 180;

    /** Una nota: un riquadro col testo a capo, trascinabile; doppio clic per modificarla. */
    private final class NoteNode extends Group {
        private final Rectangle box = new Rectangle();
        private final Text label = new Text();
        private ErNote note;
        private double offsetX;
        private double offsetY;
        private boolean dragged;
        private final javafx.scene.control.ContextMenu menu = new javafx.scene.control.ContextMenu();

        void setSelected(boolean on) {
            toggle(this, "er-note-selected", on);
        }

        NoteNode(ErNote note) {
            this.note = note;
            getStyleClass().add("er-note");
            box.getStyleClass().add("er-note-box");
            box.setArcWidth(6);
            box.setArcHeight(6);
            label.getStyleClass().add("er-note-text");
            label.setFont(FONT);
            label.setWrappingWidth(NOTE_WIDTH - 16);
            label.setX(8);
            label.setTextOrigin(javafx.geometry.VPos.TOP);
            label.setY(8);
            getChildren().addAll(box, label);
            setText(note.text());
            place(this, note.x(), note.y());
            setCursor(Cursor.HAND);
            javafx.scene.control.MenuItem edit = new javafx.scene.control.MenuItem(
                    deer.client.app.I18n.t("widgets.er.editNote"));
            edit.setOnAction(e -> edit());
            javafx.scene.control.MenuItem remove = new javafx.scene.control.MenuItem(
                    deer.client.app.I18n.t("widgets.er.removeNote"));
            remove.setOnAction(e -> removeNote(this.note.id()));
            menu.getItems().addAll(edit, remove);
            setOnContextMenuRequested(e -> {
                menu.show(this, e.getScreenX(), e.getScreenY());
                e.consume();
            });
            setOnMousePressed(e -> {
                if (e.getButton() != MouseButton.PRIMARY) {
                    return;
                }
                Point2D p = noteLayer.sceneToLocal(e.getSceneX(), e.getSceneY());
                offsetX = p.getX() - getLayoutX();
                offsetY = p.getY() - getLayoutY();
                dragged = false;
                toFront();
                e.consume();
            });
            setOnMouseDragged(e -> {
                if (e.getButton() != MouseButton.PRIMARY) {
                    return;
                }
                Point2D p = noteLayer.sceneToLocal(e.getSceneX(), e.getSceneY());
                dragged = true;
                setCursor(Cursor.MOVE);
                place(this, Math.round(p.getX() - offsetX), Math.round(p.getY() - offsetY));
                e.consume();
            });
            setOnMouseReleased(e -> {
                setCursor(Cursor.HAND);
                if (dragged) {
                    this.note = this.note.at(getLayoutX(), getLayoutY());
                    fireLayoutChanged();
                }
                e.consume();
            });
            setOnMouseClicked(e -> {
                if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2 && !dragged) {
                    edit();
                }
                e.consume();
            });
        }

        ErNote note() {
            return note.at(getLayoutX(), getLayoutY());
        }

        void setText(String text) {
            note = note.withText(text);
            label.setText(text.isBlank() ? "…" : text);
            double h = Math.max(28, label.getLayoutBounds().getHeight() + 16);
            box.setWidth(NOTE_WIDTH);
            box.setHeight(h);
        }

        private void edit() {
            askNoteText(note.text()).ifPresent(t -> setNoteText(note.id(), t));
        }
    }


    /** Le posizioni (angolo in alto a sinistra) delle tabelle, per salvarle. */
    public Map<String, Point2D> getPositions() {
        Map<String, Point2D> out = new LinkedHashMap<>();
        nodes.forEach((id, n) -> out.put(id, new Point2D(n.getLayoutX(), n.getLayoutY())));
        return out;
    }

    /** Sposta le tabelle nelle posizioni date; quelle non nominate restano dove sono. */
    public void setPositions(Map<String, Point2D> positions) {
        positions.forEach((id, p) -> {
            TableNode n = nodes.get(id);
            if (n != null && p != null) {
                place(n, p.getX(), p.getY());
            }
        });
        links.forEach(LinkNode::update);
        requestLayout();
    }

    private Map<String, Dimension2D> sizes() {
        Map<String, Dimension2D> out = new HashMap<>();
        nodes.forEach((id, n) -> out.put(id, new Dimension2D(n.width, n.height)));
        return out;
    }

    // ------------------------------------------------------------------
    // Selezione e ricerca
    // ------------------------------------------------------------------

    /** Chiamato col doppio clic su una tabella. */
    public void setOnOpenTable(Consumer<ErTable> action) {
        this.onOpenTable = action;
    }

    /** La tabella selezionata, o null. */
    public ReadOnlyObjectProperty<ErTable> selectedTableProperty() {
        return selected.getReadOnlyProperty();
    }

    /** La tabella selezionata, o null. */
    public ErTable getSelectedTable() {
        return selected.get();
    }

    /** Seleziona la tabella con questo id (null per nessuna) ed evidenzia i suoi collegamenti. */
    public void select(String tableId) {
        TableNode node = tableId == null ? null : nodes.get(tableId);
        clearNote();
        ErTable previous = selected.get();
        if (previous != null) {
            TableNode old = nodes.get(previous.id());
            if (old != null) {
                old.setSelected(false);
            }
            for (LinkNode l : linksByTable.getOrDefault(previous.id(), List.of())) {
                l.setActive(false);
                l.from.setRelated(false);
                l.to.setRelated(false);
            }
        }
        selected.set(node == null ? null : node.table);
        if (node != null) {
            for (LinkNode l : linksByTable.getOrDefault(node.table.id(), List.of())) {
                l.setActive(true);
                l.toFront();
                l.from.setRelated(l.from != node);
                l.to.setRelated(l.to != node);
            }
            node.setSelected(true);
            node.toFront();
        }
        describe();
    }

    /**
     * Le tabelle il cui nome (o nome qualificato) contiene {@code query},
     * senza distinguere maiuscole: prima quelle con il nome uguale, poi
     * quelle che cominciano così, poi le altre, ciascun gruppo per nome.
     */
    public List<ErTable> findTables(String query) {
        String q = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) {
            return List.of();
        }
        List<ErTable> out = new ArrayList<>();
        for (TableNode n : nodes.values()) {
            String name = n.table.name().toLowerCase(Locale.ROOT);
            if (name.contains(q) || n.table.qualifiedName().toLowerCase(Locale.ROOT).contains(q)) {
                out.add(n.table);
            }
        }
        out.sort(Comparator.<ErTable>comparingInt(t -> rank(t, q)).thenComparing(ErTable::name,
                String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    private static int rank(ErTable t, String q) {
        String name = t.name().toLowerCase(Locale.ROOT);
        if (name.equals(q) || t.qualifiedName().toLowerCase(Locale.ROOT).equals(q)) {
            return 0;
        }
        return name.startsWith(q) ? 1 : 2;
    }

    /** Centra la vista sulla tabella, senza cambiare lo zoom. */
    public void centerOn(String tableId) {
        TableNode n = nodes.get(tableId);
        if (n == null) {
            return;
        }
        double s = scale.getX();
        double cx = n.getLayoutX() + n.width / 2;
        double cy = n.getLayoutY() + n.height / 2;
        pan.setX(getWidth() / 2 - cx * s);
        pan.setY(getHeight() / 2 - cy * s);
    }

    // ------------------------------------------------------------------
    // Zoom
    // ------------------------------------------------------------------

    /** Lo zoom corrente, 1 = 100%. */
    public ReadOnlyDoubleProperty zoomProperty() {
        return scale.xProperty();
    }

    /** Lo zoom corrente, 1 = 100%. */
    private double uiScale = 1;
    private javafx.beans.value.ChangeListener<Number> uiListener;

    /** Lo zoom segue la scala dell'interfaccia, sommandosi a quello scelto. */
    private void followUiScale() {
        if (uiListener != null) {
            return;
        }
        uiListener = (o, a, b) -> {
            double ratio = b.doubleValue() / uiScale;
            uiScale = b.doubleValue();
            zoomAt(ratio, getWidth() / 2, getHeight() / 2);
        };
        var factor = deer.client.app.ui.Theme.scaleFactor();
        factor.addListener(new javafx.beans.value.WeakChangeListener<>(uiListener));
        uiListener.changed(factor, 1, factor.get());
    }

    public double getZoom() {
        return scale.getX();
    }

    /** Ingrandisce attorno al centro della vista. */
    public void zoomIn() {
        zoomAt(ZOOM_STEP, getWidth() / 2, getHeight() / 2);
    }

    /** Rimpicciolisce attorno al centro della vista. */
    public void zoomOut() {
        zoomAt(1 / ZOOM_STEP, getWidth() / 2, getHeight() / 2);
    }

    /** Zoom al 100%, col diagramma in alto a sinistra. */
    public void reset() {
        scale.setX(1);
        scale.setY(1);
        Bounds b = diagramBounds();
        pan.setX(b == null ? 0 : FIT_MARGIN - b.getMinX());
        pan.setY(b == null ? 0 : FIT_MARGIN - b.getMinY());
    }

    /** Adatta lo zoom perché tutto il diagramma stia nella vista (mai oltre il 100%). */
    public void fit() {
        Bounds b = diagramBounds();
        double w = getWidth();
        double h = getHeight();
        if (b == null || w <= 0 || h <= 0) {
            reset();
            return;
        }
        double s = Math.min((w - 2 * FIT_MARGIN) / Math.max(1, b.getWidth()),
                (h - 2 * FIT_MARGIN) / Math.max(1, b.getHeight()));
        s = Math.clamp(s, MIN_ZOOM, 1.0);
        scale.setX(s);
        scale.setY(s);
        pan.setX((w - b.getWidth() * s) / 2 - b.getMinX() * s);
        pan.setY((h - b.getHeight() * s) / 2 - b.getMinY() * s);
    }

    private void requestFit() {
        if (getWidth() > 0 && getHeight() > 0 && content.getParent() != null) {
            fitPending = false;
            fit();
        } else {
            fitPending = true;
            requestLayout();
        }
    }

    @Override
    protected void layoutChildren() {
        super.layoutChildren();
        if (entering) {
            enter();
        }
        if (content.getParent() == null) {
            return;
        }
        if (fitPending && getWidth() > 0 && getHeight() > 0) {
            fitPending = false;
            fit();
        }
        if (onScreen) {
            updateDetails();
        }
    }

    /** Zoom di un fattore attorno al punto (vx, vy) della vista. */
    private void zoomAt(double factor, double vx, double vy) {
        double s = scale.getX();
        double s2 = Math.clamp(s * factor, MIN_ZOOM, MAX_ZOOM);
        if (s2 == s) {
            return;
        }
        double px = (vx - pan.getX()) / s;
        double py = (vy - pan.getY()) / s;
        scale.setX(s2);
        scale.setY(s2);
        pan.setX(vx - px * s2);
        pan.setY(vy - py * s2);
    }

    private void onScroll(ScrollEvent e) {
        double dx = e.getDeltaX();
        double dy = e.getDeltaY();
        if (e.isShiftDown() || Math.abs(dx) > Math.abs(dy)) {
            pan.setX(pan.getX() + (e.isShiftDown() && dx == 0 ? dy : dx));
            if (!e.isShiftDown()) {
                pan.setY(pan.getY() + dy);
            }
        } else if (dy != 0) {
            zoomAt(Math.pow(1.0015, dy), e.getX(), e.getY());
        }
        e.consume();
    }

    private void onZoom(ZoomEvent e) {
        zoomAt(e.getZoomFactor(), e.getX(), e.getY());
        e.consume();
    }

    /** I limiti delle tabelle nel sistema del diagramma (senza zoom), o null se è vuoto. */
    private Bounds diagramBounds() {
        if (nodes.isEmpty()) {
            return null;
        }
        Bounds b = content.getBoundsInLocal();
        if (!linksShown) {
            for (LinkNode l : links) {
                b = union(b, l.curve.getBoundsInParent());
            }
        }
        return b.isEmpty() ? null : b;
    }

    private static Bounds union(Bounds a, Bounds b) {
        double x = Math.min(a.getMinX(), b.getMinX());
        double y = Math.min(a.getMinY(), b.getMinY());
        return new BoundingBox(x, y, Math.max(a.getMaxX(), b.getMaxX()) - x, Math.max(a.getMaxY(), b.getMaxY()) - y);
    }

    // ------------------------------------------------------------------
    // Righe delle tabelle
    // ------------------------------------------------------------------

    /** Oltre queste tabelle un diagramma è grande. */
    private static final int LARGE = 100;
    /** Sotto quest'altezza in pixel dello schermo un testo non si legge, e non si disegna. */
    private static final double READABLE = 4;
    /** Quante tabelle ricevono le righe in un fotogramma. */
    private static final int ROWS_AT_ONCE = 24;
    /** Quanti collegamenti ricevono i segni in un fotogramma. */
    private static final int MARKS_AT_ONCE = 100;
    /** Quanti collegamenti ha un gruppo di curve viste da lontano. */
    private static final int FAR_TOGETHER = 25;

    /**
     * Mostra i testi e i segni dei collegamenti che si vedono e si leggono:
     * con uno schema intero sono migliaia di nodi da costruire, vestire e
     * ridisegnare a ogni spostamento. Da lontano al posto dei testi c'è una traccia.
     */
    private void updateDetails() {
        double pixels = scale.getY() * outputScale();
        boolean readable = FONT.getSize() * pixels >= READABLE;
        boolean marked = ErGeometry.FOOT_LENGTH * pixels >= READABLE;
        Rectangle2D seen = new Rectangle2D(-pan.getX() / scale.getX(), -pan.getY() / scale.getY(),
                getWidth() / scale.getX(), getHeight() / scale.getY());
        showLinks(!marked);
        if (!showRows(n -> readable && n.intersects(seen)) | !showMarks(l -> marked && l.endsIn(seen))) {
            Fx.afterFrame(this::requestLayout);
        }
    }

    /** Mostra le curve una per una, o da lontano a gruppi tranne quelle della tabella scelta. */
    private void showLinks(boolean far) {
        if (linksShown && far == linksFar && !(far && farStale)) {
            return;
        }
        linksShown = true;
        linksFar = far;
        farStale = false;
        List<LinkNode> single = new ArrayList<>();
        List<LinkNode> plain = new ArrayList<>();
        List<LinkNode> dashed = new ArrayList<>();
        for (LinkNode l : links) {
            if (!l.active) {
                (!far ? single : l.dashed() ? dashed : plain).add(l);
            }
        }
        // Quelli della tabella scelta stanno sopra gli altri.
        links.stream().filter(l -> l.active).forEach(single::add);
        linkLayer.getChildren().setAll(single);
        List<Path> drawn = new ArrayList<>();
        for (List<LinkNode> kind : List.of(plain, dashed)) {
            for (int i = 0; i < kind.size(); i += FAR_TOGETHER) {
                Path p = new Path();
                p.getStyleClass().addAll("er-link-line", "er-link-far");
                toggle(p, "er-link-dashed", kind == dashed);
                kind.subList(i, Math.min(i + FAR_TOGETHER, kind.size())).forEach(l -> p.getElements().addAll(l.line()));
                drawn.add(p);
            }
        }
        farLinks.getChildren().setAll(drawn);
        // Dal layout: il CSS di questo fotogramma è già passato.
        linkLayer.applyCss();
        farLinks.applyCss();
    }

    private void linksChanged() {
        farStale = true;
        if (linksFar) {
            requestLayout();
        }
    }

    /**
     * Mostra le righe delle tabelle volute e la traccia delle altre.
     *
     * @return falso se qualcuna manca ancora: se ne costruiscono poche alla volta
     */
    private boolean showRows(java.util.function.Predicate<TableNode> wanted) {
        int built = 0;
        boolean all = true;
        for (TableNode n : nodes.values()) {
            boolean on = wanted.test(n);
            if (on && !n.hasRows()) {
                if (built == ROWS_AT_ONCE) {
                    all = false;
                    continue;
                }
                built++;
            }
            n.showRows(on);
        }
        widths.clear();
        return all;
    }

    /** Mostra i segni dei collegamenti voluti e nasconde gli altri. Falso se qualcuno manca ancora. */
    private boolean showMarks(java.util.function.Predicate<LinkNode> wanted) {
        int built = 0;
        boolean all = true;
        for (LinkNode l : links) {
            boolean on = wanted.test(l);
            if (on && !l.hasMarks()) {
                if (built == MARKS_AT_ONCE) {
                    all = false;
                    continue;
                }
                built++;
            }
            l.showMarks(on);
        }
        return all;
    }

    /**
     * Mette l'angolo in quel punto preciso. {@code relocate} conta anche lo spessore
     * del bordo, che si sommava a ogni spostamento, e per saperlo calcola i limiti di
     * ogni forma prima ancora che abbia uno stile.
     */
    private static void place(Node node, double x, double y) {
        node.setLayoutX(x);
        node.setLayoutY(y);
    }

    private static void place(Node copy, Node original) {
        place(copy, original.getLayoutX(), original.getLayoutY());
    }

    private double outputScale() {
        return getScene() == null || getScene().getWindow() == null ? 1 : getScene().getWindow().getOutputScaleY();
    }

    // ------------------------------------------------------------------
    // Esportazione
    // ------------------------------------------------------------------

    /** Il lato più lungo dell'immagine, in pixel: un diagramma più grande si rimpicciolisce. */
    private static final double PHOTO_SIDE = 8192;
    /** Lo spazio attorno al diagramma nell'immagine. */
    private static final double PHOTO_MARGIN = 20;

    /**
     * I pixel di tutto il diagramma di adesso al 100%, sul colore di sfondo
     * della vista. Si chiama sul thread JavaFX, che li prepara a pezzi e
     * intanto risponde: ciò che cambia dopo non entra nell'immagine.
     */
    public CompletableFuture<PngWriter.Pixels> photo() {
        return photo(TilePhoto.TILE);
    }

    /** Come {@link #photo()}, con il lato dei pezzi. */
    CompletableFuture<PngWriter.Pixels> photo(int tile) {
        ErDiagramView copy = copy();
        Paint fill = backgroundPaint();
        return TilePhoto.take(() -> copy.photoSubject(fill), tile);
    }

    private TilePhoto.Subject photoSubject(Paint fill) {
        // I limiti dipendono dallo stile, come lo spessore dei collegamenti.
        applyCss();
        Bounds b = diagramBounds();
        if (b == null) {
            return new TilePhoto.Subject(content, new Rectangle2D(0, 0, 1, 1), 1, Color.TRANSPARENT, part -> true);
        }
        double side = Math.max(b.getWidth(), b.getHeight()) + 2 * PHOTO_MARGIN;
        double k = Math.min(1, PHOTO_SIDE / side);
        double x = Math.floor((b.getMinX() - PHOTO_MARGIN) * k);
        double y = Math.floor((b.getMinY() - PHOTO_MARGIN) * k);
        Rectangle2D area = new Rectangle2D(x, y, Math.ceil((b.getMaxX() + PHOTO_MARGIN) * k) - x,
                Math.ceil((b.getMaxY() + PHOTO_MARGIN) * k) - y);
        return new TilePhoto.Subject(content, area, k, fill, part -> showRows(n -> n.intersects(part)));
    }

    /** Lo stesso disegno fuori dalla finestra, con lo stesso stile e senza zoom. */
    private ErDiagramView copy() {
        ErDiagramView copy = new ErDiagramView(false);
        copy.notation = notation;
        copy.setMarks(tableMarks, columnMarks);
        copy.build(model);
        copy.setNotes(noteLayer.getChildren().stream().map(n -> ((NoteNode) n).note()).toList());
        // Nello stesso ordine: chi è stato scelto o trascinato sta sopra gli altri.
        copy.tableLayer.getChildren().setAll(tableLayer.getChildren().stream()
                .map(n -> copy.nodes.get(((TableNode) n).table.id())).toList());
        nodes.forEach((id, n) -> place(copy.nodes.get(id), n));
        noteNodes.forEach((id, n) -> place(copy.noteNodes.get(id), n));
        copy.links.forEach(LinkNode::update);
        copy.showMarks(l -> true);
        if (selected.get() != null) {
            copy.select(selected.get().id());
        }
        if (selectedNote != null) {
            copy.noteNodes.get(selectedNote.note.id()).setSelected(true);
        }
        Scene scene = new Scene(copy);
        if (getScene() != null) {
            scene.getStylesheets().setAll(getScene().getStylesheets());
            for (Parent p = getParent(); p != null; p = p.getParent()) {
                copy.getStylesheets().addAll(0, p.getStylesheets());
            }
        }
        return copy;
    }

    /** La notazione dei collegamenti. */
    public ErNotation getNotation() {
        return notation;
    }

    /** Cambia la notazione dei collegamenti e li ridisegna. */
    public void setNotation(ErNotation value) {
        notation = value == null ? ErNotation.CROWS_FOOT : value;
        for (LinkNode l : links) {
            l.update();
        }
    }

    /** Le dimensioni delle tabelle mostrate, per id: servono a esportare con la disposizione corrente. */
    public Map<String, javafx.geometry.Dimension2D> getSizes() {
        return sizes();
    }

    /** Il diagramma in SVG, con le posizioni correnti e colori chiari. */
    public String toSvg() {
        return svg().get();
    }

    /**
     * Il diagramma di adesso, da scrivere in SVG con colori chiari. Si chiama
     * sul thread JavaFX; il testo si può preparare altrove.
     */
    public Supplier<String> svg() {
        ErModel shown = model;
        Map<String, Point2D> positions = getPositions();
        Map<String, Dimension2D> sizes = sizes();
        List<ErNote> notes = getNotes();
        ErNotation drawn = notation;
        return () -> ErSvg.render(shown, positions, sizes, notes, drawn);
    }

    private Paint backgroundPaint() {
        Background bg = getBackground();
        if (bg != null) {
            for (BackgroundFill f : bg.getFills()) {
                if (f.getFill() != null) {
                    return f.getFill();
                }
            }
        }
        return Color.WHITE;
    }

    // ------------------------------------------------------------------
    // Nodi
    // ------------------------------------------------------------------

    /** Le larghezze già misurate mentre si costruisce un modello: nomi e tipi si ripetono tra le tabelle. */
    private final Map<Font, Map<String, Double>> widths = new HashMap<>();

    private double measure(String s, Font font) {
        return widths.computeIfAbsent(font, f -> new HashMap<>()).computeIfAbsent(s, text -> {
            Text t = new Text(text);
            t.setFont(font);
            return t.getLayoutBounds().getWidth();
        });
    }

    /** Il testo accorciato con «…» perché stia in {@code max} pixel. */
    private String ellipsize(String s, Font font, double max) {
        if (max <= 0 || measure(s, font) <= max) {
            return s;
        }
        int lo = 0;
        int hi = s.length();
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (measure(s.substring(0, mid) + "…", font) <= max) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return s.substring(0, lo) + "…";
    }

    private static Text text(String s, Font font, double x, double y, String styleClass) {
        Text t = new Text(x, y, s);
        t.setFont(font);
        t.getStyleClass().add(styleClass);
        return t;
    }

    /**
     * Il box di una tabella: forme semplici, senza layout. I testi, che sono
     * quasi tutti i nodi, si fanno quando servono ({@link #showRows}).
     */
    private final class TableNode extends Group {
        final ErTable table;
        final double width;
        final double height;
        private final Rectangle body;
        private final Rectangle header;
        private final Rectangle border;
        /** Il nome e le righe delle colonne; mancano finché nessuno li ha visti da vicino. */
        private Group rows;
        /** Da lontano, dove il testo non si legge: una barra per ogni nome e ogni tipo. */
        private final SVGPath trace = new SVGPath();
        private double offsetX;
        private double offsetY;
        private boolean dragged;

        TableNode(ErTable table) {
            this.table = table;
            getStyleClass().add("er-table");
            String mark = tableMarks.get(table.id());
            if (mark != null) {
                getStyleClass().add(mark);
            }
            List<ErColumn> cols = table.columns();
            int shown = Math.min(cols.size(), ErMetrics.MAX_ROWS);
            double w = measure(table.name(), HEADER_FONT) + 2 * ErMetrics.PADDING;
            double[] nameW = new double[shown];
            double[] typeW = new double[shown];
            for (int i = 0; i < shown; i++) {
                nameW[i] = nameWidth(cols.get(i));
                typeW[i] = typeWidth(cols.get(i));
                w = Math.max(w, ErMetrics.PADDING + ErMetrics.ICON_WIDTH + nameW[i] + ErMetrics.TYPE_GAP + typeW[i]
                        + ErMetrics.PADDING);
            }
            width = ErMetrics.clampWidth(w);
            height = ErMetrics.height(table);

            body = new Rectangle(width, height);
            body.getStyleClass().add("er-table-body");
            header = new Rectangle(width, ErMetrics.HEADER_HEIGHT);
            header.getStyleClass().add("er-table-header");
            border = new Rectangle(width, height);
            border.getStyleClass().add("er-table-border");
            border.setMouseTransparent(true);
            trace.getStyleClass().add("er-table-trace");
            trace.setStroke(null);
            StringBuilder bars = new StringBuilder();
            bar(bars, ErMetrics.PADDING, Math.min(measure(table.name(), HEADER_FONT), width - 2 * ErMetrics.PADDING),
                    17);
            double inside = width - 2 * ErMetrics.PADDING - ErMetrics.ICON_WIDTH;
            for (int i = 0; i < shown; i++) {
                double base = ErMetrics.HEADER_HEIGHT + i * ErMetrics.ROW_HEIGHT + 13;
                double type = Math.min(typeW[i], inside * 0.4);
                bar(bars, ErMetrics.PADDING + ErMetrics.ICON_WIDTH - 8, Math.min(nameW[i], inside - type), base);
                if (type > 0) {
                    bar(bars, width - ErMetrics.PADDING - type, type, base);
                }
            }
            // Un testo solo: con un Path sarebbero cinque oggetti a barra, con le loro proprietà.
            trace.setContent(bars.toString());
            getChildren().addAll(body, header, trace, border);
            lazyTooltip(header, table::qualifiedName);
            setCursor(Cursor.HAND);

            setOnMousePressed(this::pressed);
            setOnMouseDragged(this::draggedTo);
            setOnMouseReleased(e -> {
                setCursor(Cursor.HAND);
                if (dragged && e.getButton() == MouseButton.PRIMARY) {
                    manualLayout = true;
                    fireLayoutChanged();
                }
                e.consume();
            });
            setOnMouseClicked(e -> {
                if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2 && !dragged
                        && onOpenTable != null) {
                    onOpenTable.accept(table);
                }
                e.consume();
            });
        }

        private void pressed(MouseEvent e) {
            if (e.getButton() != MouseButton.PRIMARY) {
                return;
            }
            Point2D p = tableLayer.sceneToLocal(e.getSceneX(), e.getSceneY());
            offsetX = p.getX() - getLayoutX();
            offsetY = p.getY() - getLayoutY();
            dragged = false;
            select(table.id());
            ErDiagramView.this.requestFocus();
            e.consume();
        }

        private void draggedTo(MouseEvent e) {
            if (e.getButton() != MouseButton.PRIMARY) {
                return;
            }
            Point2D p = tableLayer.sceneToLocal(e.getSceneX(), e.getSceneY());
            dragged = true;
            setCursor(Cursor.MOVE);
            place(this, Math.round(p.getX() - offsetX), Math.round(p.getY() - offsetY));
            for (LinkNode l : linksByTable.getOrDefault(table.id(), List.of())) {
                l.update();
            }
            e.consume();
        }

        ErGeometry.Rect rect() {
            return new ErGeometry.Rect(getLayoutX(), getLayoutY(), width, height);
        }

        boolean intersects(Rectangle2D area) {
            return area.intersects(getLayoutX(), getLayoutY(), width, height);
        }

        boolean hasRows() {
            return rows != null;
        }

        /** Mostra il nome e le colonne, che la prima volta si costruiscono, o la loro traccia. */
        void showRows(boolean on) {
            if (on && rows == null) {
                rows = buildRows();
                // Sotto il bordo, che resta l'ultimo.
                getChildren().add(getChildren().size() - 1, rows);
                // Dal layout: il CSS di questo fotogramma è già passato.
                rows.applyCss();
            }
            if (rows != null) {
                rows.setVisible(on);
            }
            trace.setVisible(!on);
            // Da lontano gli angoli tondi non si vedono, e un rettangolo si disegna molto prima.
            for (Rectangle r : List.of(body, header, border)) {
                r.setArcWidth(on ? 10 : 0);
                r.setArcHeight(on ? 10 : 0);
            }
        }

        /** A pixel interi: i decimali non si vedono, e scriverli e rileggerli rallentava l'apertura. */
        private static void bar(StringBuilder out, double x, double w, double base) {
            long left = Math.round(x);
            out.append('M').append(left).append(' ').append(Math.round(base) - 7).append('h').append(Math.round(w))
                    .append("v6H").append(left).append('z');
        }

        private double nameWidth(ErColumn c) {
            return measure(c.name(), c.primaryKey() ? PK_FONT : FONT);
        }

        private double typeWidth(ErColumn c) {
            return c.type().isEmpty() ? 0 : measure(c.type(), FONT);
        }

        private Group buildRows() {
            // Copre gli angoli tondi in basso dell'intestazione.
            Rectangle headerBottom = new Rectangle(0, ErMetrics.HEADER_HEIGHT / 2, width, ErMetrics.HEADER_HEIGHT / 2);
            headerBottom.getStyleClass().add("er-table-header");
            Line separator = new Line(0, ErMetrics.HEADER_HEIGHT, width, ErMetrics.HEADER_HEIGHT);
            separator.getStyleClass().add("er-table-separator");
            Group out = new Group(headerBottom, separator, text(ellipsize(table.name(), HEADER_FONT, width - 2 * ErMetrics.PADDING),
                    HEADER_FONT, ErMetrics.PADDING, 17.5, "er-table-title"));
            List<ErColumn> cols = table.columns();
            int shown = Math.min(cols.size(), ErMetrics.MAX_ROWS);
            double nameX = ErMetrics.PADDING + ErMetrics.ICON_WIDTH - 8;
            for (int i = 0; i < shown; i++) {
                ErColumn c = cols.get(i);
                double nameW = nameWidth(c);
                double typeW = typeWidth(c);
                double base = ErMetrics.HEADER_HEIGHT + i * ErMetrics.ROW_HEIGHT + 13;
                if (c.primaryKey()) {
                    out.getChildren().add(text("◆", ICON_FONT, 5, base - 1, "er-pk"));
                }
                if (c.foreignKey()) {
                    out.getChildren().add(text("↗", FONT, 15, base, "er-fk"));
                }
                double avail = width - nameX - ErMetrics.PADDING;
                double typeSpace = 0;
                if (typeW > 0) {
                    typeSpace = nameW + ErMetrics.TYPE_GAP + typeW <= avail ? typeW
                            : Math.min(typeW, Math.max(avail * 0.4, avail - nameW - ErMetrics.TYPE_GAP));
                }
                double nameMax = avail - (typeSpace > 0 ? typeSpace + ErMetrics.TYPE_GAP : 0);
                Font nameFont = c.primaryKey() ? PK_FONT : FONT;
                Text columnName = text(ellipsize(c.name(), nameFont, nameMax), nameFont, nameX, base,
                        c.nullable() ? "er-column" : "er-column-required");
                String columnMark = columnMarks.get(columnMarkKey(table.id(), c.name()));
                if (columnMark != null) {
                    columnName.getStyleClass().add(columnMark);
                }
                out.getChildren().add(columnName);
                if (typeSpace > 0) {
                    String type = ellipsize(c.type(), FONT, typeSpace);
                    Text t = text(type, FONT, 0, base, "er-type");
                    t.setX(width - ErMetrics.PADDING - measure(type, FONT));
                    out.getChildren().add(t);
                }
            }
            if (cols.size() > shown) {
                double base = ErMetrics.HEADER_HEIGHT + shown * ErMetrics.ROW_HEIGHT + 13;
                out.getChildren().add(text("… +" + (cols.size() - shown), FONT, nameX, base, "er-type"));
            }
            return out;
        }

        void setSelected(boolean on) {
            toggle(border, "er-table-selected", on);
        }

        void setRelated(boolean on) {
            toggle(border, "er-table-related", on);
        }
    }

    /**
     * Il suggerimento di un nodo, costruito quando il puntatore ci passa: ogni
     * {@link Tooltip} ha una scena sua, e un diagramma ne avrebbe migliaia.
     */
    private static void lazyTooltip(Node n, Supplier<String> text) {
        n.addEventHandler(MouseEvent.MOUSE_ENTERED, new javafx.event.EventHandler<>() {
            @Override
            public void handle(MouseEvent e) {
                n.removeEventHandler(MouseEvent.MOUSE_ENTERED, this);
                Tooltip.install(n, new Tooltip(text.get()));
            }
        });
    }

    private static void toggle(Node n, String styleClass, boolean on) {
        if (on) {
            if (!n.getStyleClass().contains(styleClass)) {
                n.getStyleClass().add(styleClass);
            }
        } else {
            n.getStyleClass().remove(styleClass);
        }
    }

    /** Un collegamento: la curva e i segni alle estremità. */
    private final class LinkNode extends Group {
        final ErLink link;
        final TableNode from;
        final TableNode to;
        private final Path curve = new Path();
        /** I segni alle estremità; mancano finché nessuno li ha visti da vicino. */
        private Group marks;
        private ErGeometry.Route route;
        private final double fromOffset;
        private final double toOffset;
        private final ErGeometry.Lane lane;
        private boolean active;
        private final boolean optional;
        private final boolean identifying;

        LinkNode(ErLink link, TableNode from, TableNode to, ErGeometry.Lane lane) {
            this.link = link;
            this.from = from;
            this.to = to;
            this.lane = lane;
            getStyleClass().add("er-link");
            curve.getStyleClass().add("er-link-line");
            fromOffset = ErMetrics.rowCenter(from.table, ErSvg.first(link.fromColumns()));
            toOffset = ErMetrics.rowCenter(to.table, ErSvg.first(link.toColumns()));
            optional = ErMetrics.optionalLink(from.table, link);
            identifying = ErMetrics.identifyingLink(from.table, link);
            getChildren().add(curve);
            String tip = (link.name() == null || link.name().isBlank() ? "" : link.name() + "\n")
                    + from.table.name() + "(" + String.join(", ", link.fromColumns()) + ") → " + to.table.name()
                    + "(" + String.join(", ", link.toColumns()) + ")";
            lazyTooltip(curve, () -> tip);
            setOnMouseClicked(e -> {
                select(from.table.id());
                e.consume();
            });
            setOnMousePressed(MouseEvent::consume);
        }

        void update() {
            route = ErGeometry.route(from.rect(), fromOffset, to.rect(), toOffset, from == to, lane);
            curve.getElements().setAll(line());
            if (marks != null) {
                drawMarks();
            }
            toggle(curve, "er-link-dashed", dashed());
            if (!active) {
                linksChanged();
            }
        }

        private List<PathElement> line() {
            ErGeometry.Route r = route;
            return List.of(new MoveTo(r.x1(), r.y1()),
                    new CubicCurveTo(r.c1x(), r.c1y(), r.c2x(), r.c2y(), r.x2(), r.y2()));
        }

        private boolean dashed() {
            return notation == ErNotation.IDEF1X && !identifying || link.virtual();
        }

        /** Vero se una delle due estremità, dove stanno i segni, tocca l'area. */
        boolean endsIn(Rectangle2D area) {
            double side = 4 * ErGeometry.FOOT_LENGTH;
            return area.intersects(route.x1() - side / 2, route.y1() - side / 2, side, side)
                    || area.intersects(route.x2() - side / 2, route.y2() - side / 2, side, side);
        }

        boolean hasMarks() {
            return marks != null;
        }

        /** Mostra i segni alle estremità, che la prima volta si costruiscono, o li nasconde. */
        void showMarks(boolean on) {
            if (on && marks == null) {
                marks = new Group();
                drawMarks();
                getChildren().add(marks);
                // Dal layout: il CSS di questo fotogramma è già passato.
                marks.applyCss();
            }
            if (marks != null) {
                marks.setVisible(on);
            }
        }

        private void drawMarks() {
            List<Node> shapes = new ArrayList<>();
            addMarks(shapes, ErGeometry.childEnd(notation, link, route.x1(), route.y1(), route.side1()));
            addMarks(shapes, ErGeometry.parentEnd(notation, link, route.x2(), route.y2(), route.side2(), optional));
            marks.getChildren().setAll(shapes);
        }

        private void addMarks(List<Node> out, ErGeometry.Marks m) {
            for (double[] l : m.lines()) {
                Line line = new Line(l[0], l[1], l[2], l[3]);
                line.getStyleClass().add("er-link-mark");
                out.add(line);
            }
            for (double[] c : m.circles()) {
                Circle circle = new Circle(c[0], c[1], c[2]);
                circle.getStyleClass().add("er-link-circle");
                out.add(circle);
            }
            for (double[] c : m.dots()) {
                Circle dot = new Circle(c[0], c[1], c[2]);
                dot.getStyleClass().add("er-link-dot");
                out.add(dot);
            }
        }

        void setActive(boolean on) {
            toggle(this, "er-link-active", on);
            active = on;
            linksChanged();
        }
    }
}
