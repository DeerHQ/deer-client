package deer.client.app.editor;

import deer.client.analysis.keys.VirtualKey;
import deer.client.analysis.keys.VirtualKeyStore;
import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.grid.BulkEdit;
import deer.client.app.grid.FilterHistory;
import deer.client.app.objects.DataFilterSupport;
import deer.client.app.objects.ObjectEditorTab;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ValueKind;
import deer.client.engine.DataEditor;
import deer.client.engine.RowChange;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import javafx.animation.PauseTransition;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.ToggleButton;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Il modo «griglia» della prova dell'interfaccia, sul database SQLite
 * d'esempio: completamento, cronologia e filtro predefinito della scheda
 * Dati, colonne vuote nascoste, filtro rapido che nasconde o evidenzia,
 * pannello Riferimenti con una chiave esterna vera e una virtuale, editor
 * dei tipi speciali, colonna bloccata, confronto di due righe, modifica in
 * blocco con annulla e ripeti, trova e sostituisci, riga nuova scritta da
 * tastiera, dizionario di una chiave esterna. Nessuna modifica arriva al database: le modifiche in sospeso si
 * annullano.
 */
public final class GrigliaSmoke {
    private final Stage stage;
    private final AppContext app;
    private final BiConsumer<MetaNode, ObjectEditorTab.Page> openObject;
    private final ConnectionProfile profile;
    private final String base;
    private final Consumer<Boolean> finish;
    private final BiConsumer<Stage, String> snapshot;
    private final List<String> failures = new ArrayList<>();
    private VirtualKeyStore keys;
    private final VirtualKey virtual = new VirtualKey(null, "ordini", List.of("id"), null, "clienti", List.of("id"));
    private ObjectEditorTab tab;
    private ResultsView view;

    public GrigliaSmoke(Stage stage, AppContext app, BiConsumer<MetaNode, ObjectEditorTab.Page> openObject,
            ConnectionProfile profile, String png, Consumer<Boolean> finish, BiConsumer<Stage, String> snapshot) {
        this.stage = stage;
        this.app = app;
        this.openObject = openObject;
        this.profile = profile;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
        this.finish = finish;
        this.snapshot = snapshot;
    }

    private static MetaNode table(String name) {
        return new MetaNode(MetaKind.TABLE, name, null, null, null, null, "", false);
    }

    public void run() {
        keys = VirtualKeyStore.open(app.platform().directories().data());
        openObject.accept(table("clienti"), ObjectEditorTab.Page.DATA);
        // Una barra appena nata tiene i campi fuori dalla finestra finché non sa quanto è larga.
        waitFor(() -> open("clienti") && view.rowCount() == 3 && tab.dataFilters().whereField().getScene() != null,
                20, this::filters, "dati di clienti");
    }

    private boolean open(String name) {
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            for (var t : ((TabPane) n).getTabs()) {
                if (t instanceof ObjectEditorTab o && o.node().name().equals(name) && o.getContent() != null) {
                    ResultsView v = find(o.getContent());
                    if (v != null) {
                        tab = o;
                        view = v;
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static ResultsView find(Node node) {
        if (node instanceof ResultsView r) {
            return r;
        }
        if (node instanceof javafx.scene.Parent p) {
            for (Node c : p.getChildrenUnmodifiable()) {
                ResultsView r = find(c);
                if (r != null) {
                    return r;
                }
            }
        }
        if (node instanceof javafx.scene.control.TabPane tp) {
            for (var t : tp.getTabs()) {
                if (t.getContent() != null) {
                    ResultsView r = find(t.getContent());
                    if (r != null) {
                        return r;
                    }
                }
            }
        }
        return null;
    }

    private int column(String label) {
        for (int i = 0; i < view.columns().size(); i++) {
            if (view.columns().get(i).label().equalsIgnoreCase(label)) {
                return i;
            }
        }
        return -1;
    }

    // ------------------------------------------------------------- filtri

    private void filters() {
        DataFilterSupport f = tab.dataFilters();
        var where = f.whereField();
        where.setText("cre");
        where.positionCaret(3);
        f.whereCompletion().showCompletion(true);
        List<String> proposals = f.whereCompletion().items().stream().map(i -> i.label()).toList();
        System.out.println("SMOKE griglia: completamento WHERE «cre»=" + proposals);
        check(!proposals.isEmpty() && proposals.getFirst().equals("credito"), "il completamento non propone credito: "
                + proposals + ", campo nella finestra=" + (where.getScene() != null) + ", colonne="
                + view.columns().size());
        f.whereCompletion().hide();
        where.setText("credito IS NULL");
        f.saveDefault();
        tab.loadData();
        waitFor(() -> view.rowCount() == 1, 10, () -> {
            String key = FilterHistory.key(profile.id(), tab.node().qualifiedName());
            FilterHistory history = FilterHistory.load(app.platform().directories().config(), app.writes(),
                    app.background()).join();
            System.out.println("SMOKE griglia: cronologia WHERE=" + history.whereHistory(key) + " predefinito="
                    + history.defaultFilter(key).isPresent() + " segno visibile=" + f.marker().isVisible());
            check(history.whereHistory(key).contains("credito IS NULL"), "la condizione non è nella cronologia");
            check(history.defaultFilter(key).isPresent() && f.marker().isVisible(), "filtro predefinito non salvato");
            int credito = column("credito");
            System.out.println("SMOKE griglia: colonne vuote=" + view.features().emptyColumns());
            check(view.features().emptyColumns().contains(credito), "credito vuota non riconosciuta");
            view.features().setHideEmpty(true);
            check(!view.gridColumn(credito).isVisible(), "la colonna vuota resta visibile");
            snapshot.accept(stage, base + "-filtro.png");
            view.features().setHideEmpty(false);
            check(view.gridColumn(credito).isVisible(), "la colonna vuota non torna");
            f.clearDefault();
            waitFor(() -> view.rowCount() == 3 && !f.marker().isVisible(), 10, this::quickFilter,
                    "togliere il filtro predefinito");
        }, "filtro credito IS NULL");
    }

    // ------------------------------------------------------- filtro rapido

    private void quickFilter() {
        view.quickFilterField().setText("lon");
        view.features().setQuickHide(true);
        int hidden = view.shown().size();
        view.features().setQuickHide(false);
        int highlighted = view.shown().size();
        view.features().setQuickColumn(column("nome"));
        view.features().setQuickHide(true);
        int inName = view.shown().size();
        System.out.println("SMOKE griglia: filtro rapido «lon» nasconde=" + hidden + " evidenzia=" + highlighted
                + " solo nome=" + inName);
        check(hidden == 1 && highlighted == 3 && inName == 0, "filtro rapido sbagliato");
        view.features().setQuickColumn(-1);
        view.quickFilterField().setText("");
        check(view.shown().size() == 3, "il filtro rapido vuoto non mostra tutto");
        FiltriSuModificheSmoke.run(failures);
        references();
    }

    // ----------------------------------------------------------- riferimenti

    private void references() {
        try {
            keys.add(profile.id(), virtual);
        } catch (Exception e) {
            failures.add("chiave virtuale: " + e);
        }
        later(0.5, () -> {
            view.selectCell(0, column("id"));
            view.features().showReferences(true);
            waitFor(() -> view.features().referencesPanel().sections().size() == 2 && view.features()
                    .referencesPanel().sections().stream().noneMatch(s -> s.getText().endsWith("…")), 10, () -> {
                        List<String> titles = view.features().referencesPanel().sections().stream()
                                .map(s -> s.getText()).toList();
                        System.out.println("SMOKE griglia: riferimenti di Ada=" + titles);
                        check(titles.stream().anyMatch(t -> t.contains("cliente_id") && !t.endsWith(" 0")),
                                "nessun ordine di Ada nel pannello");
                        check(titles.stream().anyMatch(t -> t.contains("(id)") && t.endsWith(" 1")),
                                "la chiave virtuale non conta la riga");
                        snapshot.accept(stage, base + "-riferimenti.png");
                        view.features().showReferences(false);
                        tools();
                    }, "pannello Riferimenti");
        });
    }

    // ------------------------------------------------- tipi, blocco, confronto

    private void tools() {
        var features = view.features();
        features.setValueKinds((type, name) -> ValueKind.UUID);
        int citta = column("citta");
        String problem = features.validate(citta, "non un uuid");
        var editor = features.cellEditor(citta, "x", v -> { }, () -> { });
        System.out.println("SMOKE griglia: tipo UUID controllo=" + problem + " editor=" + (editor != null));
        check(problem != null && editor != null, "editor UUID mancante");
        features.setValueKinds(ValueKind::standard);

        int nome = column("nome");
        features.freeze(nome);
        check(features.frozen().isFrozen(view.gridColumn(nome)), "colonna non bloccata");
        System.out.println("SMOKE griglia: colonne bloccate=" + features.frozen().columns().size());

        view.selectCell(0, nome);
        view.grid().getSelectionModel().select(1, view.gridColumn(nome));
        Stage compare = features.compareSelectedRows();
        check(compare != null, "confronto delle righe non aperto");
        later(0.8, () -> {
            if (compare != null) {
                snapshot.accept(compare, base + "-confronto.png");
                compare.close();
            }
            bulk();
        });
    }

    // ------------------------------------------- modifica in blocco e trova

    private void bulk() {
        var features = view.features();
        int citta = column("citta");
        view.selectCell(0, citta);
        view.grid().getSelectionModel().select(1, view.gridColumn(citta));
        view.grid().getSelectionModel().select(2, view.gridColumn(citta));
        // Una riga che la modifica porta fuori dal filtro sparisce, anche da quelle da esportare.
        view.quickFilterField().setText("Lon");
        view.selectCell(0, citta);
        features.bulkEdit(BulkEdit.set("Parigi"));
        check(view.shown().isEmpty() && view.snapshotRows().size() == 0,
                "dopo la modifica in blocco resta una città esclusa dal filtro");
        check(features.undo() && view.shown().size() == 1, "Annulla non riporta la riga esclusa dal filtro");
        view.quickFilterField().clear();
        view.selectCell(0, citta);
        view.grid().getSelectionModel().select(1, view.gridColumn(citta));
        view.grid().getSelectionModel().select(2, view.gridColumn(citta));
        int changed = features.bulkEdit(BulkEdit.affix("[", "]"));
        boolean pending = view.hasChanges();
        Object first = view.shownValue(view.shown().getFirst(), citta);
        // Il filtro deve seguire il valore ripristinato, anche nelle righe da esportare.
        view.quickFilterField().setText("[Londra]");
        check(view.shown().size() == 1, "filtro dopo la modifica in blocco");
        boolean undone = features.undo() && !view.hasChanges();
        check(view.shown().isEmpty() && view.snapshotRows().size() == 0,
                "dopo Annulla resta una città esclusa dal filtro");
        view.quickFilterField().clear();
        view.quickFilterField().setText("[Londra]");
        boolean redone = features.redo() && view.hasChanges();
        check(view.shown().size() == 1 && view.snapshotRows().size() == 1,
                "dopo Ripeti manca la città che corrisponde al filtro");
        view.quickFilterField().clear();
        System.out.println("SMOKE griglia: in blocco celle=" + changed + " prima=" + first + " annulla=" + undone
                + " ripeti=" + redone);
        check(changed == 3 && pending && "[Londra]".equals(String.valueOf(first)) && undone && redone,
                "modifica in blocco o annulla/ripeti");
        features.openFind();
        features.findBar().findField().setText("[");
        features.findBar().search();
        int found = features.findMatches().size();
        features.findBar().replaceField().setText("<");
        Button all = (Button) features.findBar().lookupAll(".button").stream()
                .filter(b -> b instanceof Button x && I18n.t("grid.find.replaceAll").equals(x.getText()))
                .findFirst().orElse(null);
        if (all != null) {
            all.fire();
        }
        Object replaced = view.shownValue(view.shown().getFirst(), citta);
        System.out.println("SMOKE griglia: trova «[»=" + found + " dopo sostituisci=" + replaced + " passi="
                + features.undoSteps());
        check(found == 3 && "<Londra]".equals(String.valueOf(replaced)), "trova e sostituisci");
        snapshot.accept(stage, base + "-trova.png");
        invalidReplacement(all, citta);
        while (features.undo()) {
            // torna allo stato salvato
        }
        features.findBar().close();
        check(!view.hasChanges(), "restano modifiche in sospeso dopo gli annulla");
        newRow();
    }

    /** Un testo nuovo con un gruppo che non c'è: lo dice la barra, e resta tutto com'era. */
    private void invalidReplacement(Button all, int citta) {
        var bar = view.features().findBar();
        ToggleButton regex = bar.lookupAll(".toggle-button").stream().map(ToggleButton.class::cast)
                .filter(b -> I18n.t("grid.find.regex").equals(b.getAccessibleText())).findFirst().orElseThrow();
        Button one = bar.lookupAll(".button").stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> I18n.t("grid.find.replace").equals(b.getText())).findFirst().orElseThrow();
        bar.findField().setText("(\\])");
        regex.fire();
        bar.findField().fireEvent(new javafx.event.ActionEvent());
        int steps = view.features().undoSteps();
        List<?> cells = List.copyOf(view.grid().getSelectionModel().getSelectedCells());
        for (String replacement : List.of("$2", "${manca}")) {
            for (Button button : List.of(one, all)) {
                bar.replaceField().setText(replacement);
                button.fire();
                check(I18n.t("widgets.find.invalidReplacement").equals(bar.status()),
                        "sostituzione non valida " + replacement + ": stato «" + bar.status() + "»");
            }
        }
        check(view.features().undoSteps() == steps && view.features().findMatches().size() == 3
                && cells.equals(view.grid().getSelectionModel().getSelectedCells())
                && "<Londra]".equals(String.valueOf(view.shownValue(view.shown().getFirst(), citta))),
                "la sostituzione non valida cambia le modifiche o la selezione");
        snapshot.accept(stage, base + "-trova-errore.png");
        bar.replaceField().setText("$1!");
        check(I18n.t("grid.find.count", 2, 3).equals(bar.status()), "corretto il testo nuovo: «" + bar.status() + "»");
        all.fire();
        Object fixed = view.shownValue(view.shown().getFirst(), citta);
        System.out.println("SMOKE griglia: sostituzione non valida detta nella barra, poi " + fixed);
        check("<Londra]!".equals(String.valueOf(fixed)), "sostituzione con un gruppo: " + fixed);
        regex.fire();
    }

    // ------------------------------------------------- riga nuova da tastiera

    /**
     * «Aggiungi riga» e il tasto Tab, su {@code clienti (id INTEGER
     * PRIMARY KEY, nome, citta, credito)}: si scrive una riga intera senza
     * mouse, e la chiave la dà il database. Le modifiche non si salvano.
     */
    private void newRow() {
        // «nome», bloccata prima, è rimasta davanti a «id»: qui serve l'ordine della tabella.
        TableColumn<List<Object>, ?> nome = view.gridColumn(column("nome"));
        view.features().frozen().unfreeze(nome);
        view.grid().getColumns().remove(nome);
        view.grid().getColumns().add(view.grid().getColumns().indexOf(view.gridColumn(column("id"))) + 1, nome);
        button(I18n.t("data.addRow")).fire();
        later(0.4, () -> {
            check(editingAt(3, "nome"), "«Aggiungi riga» non parte dalla prima colonna da scrivere: " + where());
            check(shown(3, "id").equals("[DEFAULT]"), "la chiave della riga nuova non mostra DEFAULT: "
                    + shown(3, "id"));
            type("Edsger");
            press(KeyCode.TAB, false);
            later(0.3, () -> {
                check(editingAt(3, "citta"), "Tab non apre la cella dopo: " + where());
                type("Rotterdam");
                press(KeyCode.TAB, true);
                later(0.3, () -> {
                    check(editingAt(3, "nome"), "Maiusc+Tab non torna alla cella prima: " + where());
                    press(KeyCode.TAB, true);
                    later(0.3, () -> {
                        check(editingAt(3, "id"), "Maiusc+Tab non apre la chiave: " + where());
                        press(KeyCode.ENTER, false);
                        later(0.3, this::newRowWritten);
                    });
                });
            });
        });
    }

    private void newRowWritten() {
        List<?> changes = view.pendingChanges();
        System.out.println("SMOKE griglia: riga nuova=" + changes);
        check(changes.equals(List.of(new RowChange.Insert(Map.of("id", DataEditor.DEFAULT_MARKER, "nome", "Edsger", "citta",
                "Rotterdam")))), "la riga nuova non ha i valori scritti: " + changes);
        snapshot.accept(stage, base + "-riga-nuova.png");
        // La chiave scritta e poi svuotata torna DEFAULT; un NULL scelto resta NULL anche se la cella si apre.
        edit(3, "id");
        later(0.3, () -> {
            type("9");
            type("");
            press(KeyCode.ENTER, false);
            check(shown(3, "id").equals("[DEFAULT]"), "la chiave svuotata non torna DEFAULT: " + shown(3, "id"));
            view.applyEdits(List.of(new ResultsView.CellEdit(view.shown().get(3), column("id"), null)));
            edit(3, "id");
            later(0.3, () -> {
                press(KeyCode.TAB, false);
                check(shown(3, "id").equals("null"), "il NULL scelto non resta NULL: " + shown(3, "id"));
                rowEnd();
            });
        });
    }

    /** La fine della riga, le celle aperte e lasciate com'erano, una colonna nascosta e l'ultima cella. */
    private void rowEnd() {
        view.clearChanges();
        view.setColumnVisible(column("citta"), false);
        edit(1, "nome");
        later(0.3, () -> {
            press(KeyCode.TAB, false);
            later(0.3, () -> {
                check(editingAt(1, "credito"), "Tab non salta la colonna nascosta: " + where());
                press(KeyCode.TAB, false);
                later(0.3, () -> {
                    check(editingAt(2, "id"), "a fine riga Tab non passa alla riga dopo: " + where());
                    edit(2, "credito");
                    later(0.3, () -> {
                        press(KeyCode.TAB, false);
                        later(0.3, () -> {
                            Node owner = stage.getScene().getFocusOwner();
                            check(view.grid().getEditingCell() == null && owner == view.grid(),
                                    "dopo l'ultima cella il fuoco esce dalla griglia: " + owner);
                            check(!view.hasChanges(), "una cella aperta e lasciata com'era cambia: "
                                    + view.pendingChanges());
                            view.setColumnVisible(column("citta"), true);
                            invalid();
                        });
                    });
                });
            });
        });
    }

    /** Un valore non valido tiene l'editor aperto; l'elenco dei valori ammessi si lascia con Tab. */
    private void invalid() {
        var features = view.features();
        features.setValueKinds((type, name) -> ValueKind.UUID);
        edit(0, "citta");
        later(0.3, () -> {
            type("non un uuid");
            press(KeyCode.TAB, false);
            later(0.3, () -> {
                check(editingAt(0, "citta") && !view.hasChanges(), "Tab lascia un valore non valido: " + where());
                press(KeyCode.ESCAPE, false);
                features.setValueKinds(ValueKind::standard);
                features.setEnumValues(Map.of("citta", List.of("Londra", "Parigi")));
                edit(0, "citta");
                later(0.5, () -> {
                    press(KeyCode.TAB, false);
                    later(0.3, () -> {
                        check(editingAt(0, "credito") && !view.hasChanges(),
                                "Tab non lascia l'elenco dei valori: " + where());
                        press(KeyCode.ESCAPE, false);
                        features.setEnumValues(Map.of());
                        duplicated();
                    });
                });
            });
        });
    }

    private void duplicated() {
        view.selectCell(0, column("nome"));
        button(I18n.t("grid.duplicateRow")).fire();
        check(shown(3, "id").equals("[DEFAULT]") && shown(3, "nome").equals("Ada"),
                "la riga duplicata non ha la chiave DEFAULT: " + shown(3, "id"));
        view.clearChanges();
        dictionary();
    }

    private Button button(String text) {
        return view.lookupAll(".button").stream().filter(n -> n instanceof Button b && text.equals(b.getText()))
                .map(Button.class::cast).findFirst().orElseThrow();
    }

    private void edit(int row, String label) {
        TableColumn<List<Object>, ?> col = view.gridColumn(column(label));
        view.grid().getSelectionModel().clearAndSelect(row, col);
        view.grid().layout();
        view.grid().edit(row, col);
    }

    private String shown(int row, String label) {
        return row < view.shown().size() ? String.valueOf(view.shownValue(view.shown().get(row), column(label)))
                : "(nessuna riga)";
    }

    /** Vero se la cella è in modifica e il suo editor ha il fuoco. */
    private boolean editingAt(int row, String label) {
        var cell = view.grid().getEditingCell();
        Node owner = stage.getScene().getFocusOwner();
        for (Node n = owner; n != null; n = n.getParent()) {
            if (n instanceof javafx.scene.control.TableCell<?, ?> c) {
                return cell != null && cell.getRow() == row && c.getIndex() == row
                        && cell.getTableColumn() == view.gridColumn(column(label))
                        && c.getTableColumn() == cell.getTableColumn();
            }
        }
        return false;
    }

    private String where() {
        var cell = view.grid().getEditingCell();
        return "cella in modifica=" + (cell == null ? null : cell.getRow() + "/" + cell.getColumn()) + " fuoco="
                + stage.getScene().getFocusOwner();
    }

    /** Scrive al posto di ciò che c'è nel campo che ha il fuoco. */
    private void type(String text) {
        if (stage.getScene().getFocusOwner() instanceof javafx.scene.control.TextInputControl field) {
            field.selectAll();
            field.replaceSelection(text);
        }
    }

    private void press(KeyCode code, boolean shift) {
        Node owner = stage.getScene().getFocusOwner();
        javafx.event.Event.fireEvent(owner == null ? view.grid() : owner,
                new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, shift, false, false, false));
    }

    // ------------------------------------------------------------ dizionario

    private void dictionary() {
        openObject.accept(table("ordini"), ObjectEditorTab.Page.DATA);
        waitFor(() -> open("ordini") && view.rowCount() > 0 && column("cliente_id") >= 0, 20, () -> {
            try {
                keys.setDictionary(profile.id(), VirtualKeyStore.dictionaryKey(null, "ordini", List.of("cliente_id")),
                        new VirtualKeyStore.Dictionary(true, "", false));
            } catch (Exception e) {
                failures.add("dizionario: " + e);
            }
            int c = column("cliente_id");
            waitFor(() -> view.features().description(c, 1).isPresent(), 10, () -> {
                System.out.println("SMOKE griglia: dizionario cliente_id 1=" + view.features().description(c, 1)
                        .orElse(null));
                check("Ada".equals(view.features().description(c, 1).orElse(null)), "descrizione sbagliata");
                snapshot.accept(stage, base + "-dizionario.png");
                typed();
            }, "descrizioni del dizionario");
        }, "dati di ordini");
    }

    // ------------------------------------------------- celle secondo il tipo

    /**
     * Un risultato con un valore per tipo: numeri a destra, NULL come
     * pillola, booleani, data con l'ora attenuata, JSON lungo con «⤢», binario
     * come «[n byte]», UUID in monospace. Fotografato nei due temi, con il
     * cassetto del valore aperto sul JSON.
     */
    private void typed() {
        List<deer.client.db.ColumnInfo> cols = List.of(
                new deer.client.db.ColumnInfo("id", "int4", java.sql.Types.INTEGER),
                new deer.client.db.ColumnInfo("nome", "varchar(80)", java.sql.Types.VARCHAR),
                new deer.client.db.ColumnInfo("attivo", "bool", java.sql.Types.BOOLEAN),
                new deer.client.db.ColumnInfo("creato", "timestamp", java.sql.Types.TIMESTAMP),
                new deer.client.db.ColumnInfo("importo", "numeric(10,2)", java.sql.Types.NUMERIC),
                new deer.client.db.ColumnInfo("dati", "jsonb", java.sql.Types.OTHER),
                new deer.client.db.ColumnInfo("foto", "bytea", java.sql.Types.BINARY),
                new deer.client.db.ColumnInfo("codice", "uuid", java.sql.Types.OTHER));
        List<List<Object>> rows = new ArrayList<>();
        String[] names = {"Ada", "Grace", "Alan", "Edsger", "Barbara"};
        for (int i = 0; i < names.length; i++) {
            rows.add(java.util.Arrays.asList(i + 1, names[i], i % 2 == 0, "2026-0" + (i + 1) + "-1" + i + " 0" + i
                    + ":3" + i + ":00", i == 2 ? null : new java.math.BigDecimal("1" + i + "40.5" + i),
                    "{\"cliente\":" + (i + 1) + ",\"tag\":[\"vip\",\"nord\"],\"note\":\"un testo abbastanza lungo\"}",
                    i == 3 ? null : new byte[1024 * (i + 1)], "123e4567-e89b-12d3-a456-42661417400" + i));
        }
        view.show(new deer.client.db.ExecutionResult.Rows("", deer.client.sql.StatementKind.QUERY,
                java.time.Duration.ofMillis(6), List.of(), cols, rows, true), () -> { });
        later(0.4, () -> {
            view.selectCell(1, 5);
            view.showPanel(ResultsView.Panel.VALUE, true);
            check(view.isPanelOpen(ResultsView.Panel.VALUE), "cassetto del valore");
            view.showPanel(ResultsView.Panel.CALC, true);
            check(!view.isPanelOpen(ResultsView.Panel.VALUE) && view.isPanelOpen(ResultsView.Panel.CALC),
                    "un solo pannello alla volta nel cassetto");
            view.showPanel(ResultsView.Panel.VALUE, true);
            long pills = view.lookupAll(".cell-null-pill").stream().filter(Node::isVisible).count();
            long times = view.lookupAll(".cell-time").size();
            System.out.println("SMOKE griglia: celle per tipo NULL=" + pills + " ore=" + times + " booleani="
                    + view.lookupAll(".table-cell").stream().filter(n -> n.getPseudoClassStates()
                            .contains(javafx.css.PseudoClass.getPseudoClass("bool-true"))).count());
            check(pills >= 2 && times >= 5, "celle secondo il tipo");
            snapshot.accept(stage, base + "-tipi.png");
            stage.getScene().getStylesheets().setAll(deer.client.app.ui.Theme.stylesheets("dark"));
            later(0.4, () -> {
                snapshot.accept(stage, base + "-tipi-dark.png");
                stage.getScene().getStylesheets().setAll(deer.client.app.ui.Theme.stylesheets("light"));
                view.showPanel(ResultsView.Panel.VALUE, false);
                reuse();
            });
        });
    }

    // ------------------------------------------------- riuso delle colonne

    private static deer.client.db.ExecutionResult.Rows rows(List<deer.client.db.ColumnInfo> cols) {
        List<List<Object>> rows = new ArrayList<>();
        rows.add(java.util.Arrays.asList(1, "aperto", null));
        rows.add(java.util.Arrays.asList(2, "chiuso", "x"));
        rows.add(java.util.Arrays.asList(3, "aperto", null));
        return new deer.client.db.ExecutionResult.Rows("", deer.client.sql.StatementKind.QUERY,
                java.time.Duration.ofMillis(1), List.of(), cols, rows, false);
    }

    /** Le pillole NULL nelle celle di colonne numeriche. */
    private long nullsOnTheRight() {
        var number = javafx.css.PseudoClass.getPseudoClass("number-value");
        return view.lookupAll(".table-cell").stream().filter(n -> n.getPseudoClassStates().contains(number))
                .filter(n -> n.lookup(".cell-null-pill") != null).count();
    }

    /** Come sono allineate le celle con un valore di una colonna. */
    private Set<Pos> alignments(int column) {
        return view.lookupAll(".table-cell").stream()
                .filter(n -> n instanceof javafx.scene.control.TableCell<?, ?> c && !c.isEmpty()
                        && c.getTableColumn() == view.gridColumn(column))
                .map(n -> ((javafx.scene.control.TableCell<?, ?>) n).getAlignment())
                .collect(java.util.stream.Collectors.toSet());
    }

    private long cells(String styleClass) {
        return view.lookupAll(".table-cell").stream().filter(n -> n.getStyleClass().contains(styleClass)).count();
    }

    private List<Object> gridColumns(int n) {
        List<Object> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(view.gridColumn(i));
        }
        return out;
    }

    /**
     * Le colonne da un risultato all'altro. La stessa query rieseguita
     * tiene le colonne con la larghezza e il blocco scelti. Un risultato
     * diverso con lo stesso numero di colonne riusa gli oggetti colonna, ma
     * con nomi, larghezze e blocco nuovi; e le celle non tengono niente del
     * risultato di prima, nemmeno quando i valori sono gli stessi: la regola
     * di colore di una colonna che non c'è più sparisce, il NULL di una
     * colonna diventata numerica va a destra.
     */
    private void reuse() {
        List<deer.client.db.ColumnInfo> first = List.of(
                new deer.client.db.ColumnInfo("id", "int4", java.sql.Types.INTEGER),
                new deer.client.db.ColumnInfo("stato", "varchar(20)", java.sql.Types.VARCHAR),
                new deer.client.db.ColumnInfo("nota", "varchar(20)", java.sql.Types.VARCHAR));
        List<deer.client.db.ColumnInfo> second = List.of(
                new deer.client.db.ColumnInfo("numero", "int4", java.sql.Types.INTEGER),
                new deer.client.db.ColumnInfo("esito", "varchar(20)", java.sql.Types.VARCHAR),
                new deer.client.db.ColumnInfo("importo", "numeric(10,2)", java.sql.Types.NUMERIC));
        view.setColorRules(List.of(new deer.client.app.grid.ColorRule("stato",
                deer.client.app.grid.CellFilter.Operator.EQUAL, "aperto", deer.client.app.grid.ColorRule.Color.RED)));
        view.show(rows(first), () -> { });
        later(0.4, () -> {
            List<Object> before = gridColumns(3);
            long red = cells("cell-rule-red");
            long nullsRight = nullsOnTheRight();
            view.gridColumn(1).setPrefWidth(222);
            view.features().freeze(0);
            view.show(rows(first), () -> { });
            later(0.4, () -> {
                boolean same = before.equals(gridColumns(3));
                double kept = view.gridColumn(1).getWidth();
                boolean frozen = view.features().frozen().isFrozen(view.gridColumn(0));
                System.out.println("SMOKE griglia: query rieseguita, stesse colonne=" + same + " larghezza=" + kept
                        + " bloccata=" + frozen + " rosse=" + red + "/" + cells("cell-rule-red"));
                check(same && kept == 222 && frozen, "la query rieseguita non tiene colonne, larghezza e blocco");
                check(red == 2 && cells("cell-rule-red") == 2 && nullsRight == 0, "regola di colore sulle celle");
                // Stessi valori, altre colonne: come «SELECT id AS numero, …».
                view.show(rows(second), () -> { });
                later(0.4, () -> {
                    boolean recycled = before.equals(gridColumns(3));
                    String header = view.gridColumn(1).getGraphic() instanceof javafx.scene.control.Label l
                            ? l.getText() : null;
                    double width = view.gridColumn(1).getWidth();
                    boolean stillFrozen = !view.features().frozen().columns().isEmpty();
                    long stale = cells("cell-rule-red");
                    long right = nullsOnTheRight();
                    System.out.println("SMOKE griglia: altro risultato, colonne riusate=" + recycled
                            + " intestazione=" + header + " larghezza=" + width + " bloccate=" + stillFrozen
                            + " rosse=" + stale + " NULL a destra=" + right);
                    check(recycled, "un risultato con lo stesso numero di colonne non le riusa");
                    check("esito".equals(header) && width != 222 && !stillFrozen,
                            "la colonna riusata tiene nome, larghezza o blocco di prima");
                    check(stale == 0 && right == 2, "le celle tengono lo stile del risultato di prima");
                    check(alignments(0).equals(Set.of(Pos.CENTER_RIGHT)) && alignments(2).equals(Set.of(Pos.CENTER_RIGHT))
                            && alignments(1).equals(Set.of(Pos.CENTER_LEFT)), "numeri a destra e testi a sinistra");
                    view.setColorRules(List.of());
                    spare(before, second);
                });
            });
        });
    }

    private List<String> headers() {
        List<String> out = new ArrayList<>();
        for (Node n : view.lookupAll(".column-header .column-header-name")) {
            if (n instanceof javafx.scene.control.Label l && n.getScene() != null) {
                out.add(l.getText());
            }
        }
        return out;
    }

    private long texts(String text) {
        return view.lookupAll(".table-cell").stream()
                .filter(n -> n instanceof javafx.scene.control.TableCell<?, ?> c && text.equals(c.getText())).count();
    }

    /**
     * Le colonne tolte tornano. Un risultato con meno colonne mette da
     * parte quelle in più, e anche un messaggio al posto delle righe le mette
     * da parte tutte: il risultato dopo le riprende, con nomi e larghezze
     * nuovi, e la griglia mostra le intestazioni e le celle di quel risultato
     * e basta.
     */
    private void spare(List<Object> before, List<deer.client.db.ColumnInfo> three) {
        List<deer.client.db.ColumnInfo> two = List.of(
                new deer.client.db.ColumnInfo("codice", "int4", java.sql.Types.INTEGER),
                new deer.client.db.ColumnInfo("fase", "varchar(20)", java.sql.Types.VARCHAR));
        view.gridColumn(2).setPrefWidth(233);
        view.show(rows(two), () -> { });
        later(0.4, () -> {
            List<String> fewer = headers();
            long fewerCells = texts("aperto");
            view.show(rows(three), () -> { });
            later(0.4, () -> {
                boolean back = before.equals(gridColumns(3));
                List<String> again = headers();
                double width = view.gridColumn(2).getWidth();
                long pills = nullsOnTheRight();
                System.out.println("SMOKE griglia: meno colonne, intestazioni=" + fewer + " celle=" + fewerCells
                        + "; poi tre, colonne tornate=" + back + " intestazioni=" + again + " larghezza=" + width
                        + " NULL a destra=" + pills);
                check(fewer.equals(List.of("codice", "fase")) && fewerCells == 2,
                        "con meno colonne la griglia non mostra solo quelle");
                check(back, "la colonna tolta non torna con il risultato che la rivuole");
                check(again.equals(List.of("numero", "esito", "importo")) && width != 233 && pills == 2,
                        "la colonna tornata tiene nome o larghezza di prima, o non ha le sue celle");
                view.showMessage("1 riga");
                later(0.4, () -> {
                    boolean empty = headers().isEmpty() && view.gridColumn(0) == null;
                    view.show(rows(three), () -> { });
                    later(0.4, () -> {
                        boolean all = before.equals(gridColumns(3));
                        System.out.println("SMOKE griglia: dopo un messaggio, griglia vuota=" + empty
                                + " colonne tornate=" + all + " intestazioni=" + headers()
                                + " celle=" + texts("aperto"));
                        check(empty, "un messaggio lascia colonne nella griglia");
                        check(all && headers().equals(List.of("numero", "esito", "importo")) && texts("aperto") == 2,
                                "dopo un messaggio il risultato non riprende le colonne messe da parte");
                        frozenScroll();
                    });
                });
            });
        });
    }

    /**
     * Una colonna bloccata resta nella griglia quando si scorre fino
     * all'ultima colonna di un risultato largo: le sue celle non escono dalla
     * scena con quelle delle colonne fuori vista, e quelle delle colonne
     * fuori vista non ci entrano.
     */
    private void frozenScroll() {
        List<deer.client.db.ColumnInfo> wide = new ArrayList<>();
        for (int c = 0; c < 40; c++) {
            wide.add(new deer.client.db.ColumnInfo("col_" + c, "varchar(20)", java.sql.Types.VARCHAR));
        }
        List<List<Object>> data = new ArrayList<>();
        for (int r = 0; r < 5; r++) {
            List<Object> row = new ArrayList<>();
            for (int c = 0; c < 40; c++) {
                row.add("r" + r + "c" + c);
            }
            data.add(row);
        }
        view.show(new deer.client.db.ExecutionResult.Rows("", deer.client.sql.StatementKind.QUERY,
                java.time.Duration.ofMillis(1), List.of(), wide, data, false), () -> { });
        later(0.4, () -> {
            long inScene = view.lookupAll(".table-cell").stream()
                    .filter(n -> n instanceof javafx.scene.control.TableCell<?, ?> c && c.getText() != null
                            && c.getText().startsWith("r0c")).count();
            view.features().freeze(0);
            later(0.4, () -> {
                javafx.scene.control.ScrollBar bar = horizontalBar();
                if (bar == null) {
                    failures.add("un risultato di 40 colonne non ha la barra orizzontale");
                    end();
                    return;
                }
                bar.setValue(bar.getMax());
                later(0.5, () -> {
                    double left = view.grid().localToScene(view.grid().getBoundsInLocal()).getMinX();
                    long frozen = 0;
                    long last = 0;
                    double x = Double.NaN;
                    for (Node n : view.lookupAll(".table-cell")) {
                        if (n instanceof javafx.scene.control.TableCell<?, ?> c && c.getText() != null) {
                            if (c.getText().matches("r\\dc0")) {
                                frozen++;
                                x = c.localToScene(c.getBoundsInLocal()).getMinX() - left;
                            } else if (c.getText().matches("r\\dc39")) {
                                last++;
                            }
                        }
                    }
                    System.out.println("SMOKE griglia: 40 colonne, celle della prima riga nella scena=" + inScene
                            + "; scorso in fondo, celle della colonna bloccata=" + frozen + " a x=" + Math.round(x)
                            + " celle dell'ultima colonna=" + last);
                    check(inScene > 2 && inScene < 40, "le celle delle colonne fuori vista sono nella scena");
                    check(frozen == 5 && x >= 0 && x < 80, "la colonna bloccata non resta in vista scorrendo");
                    check(last == 5, "l'ultima colonna non si vede dopo lo scorrimento");
                    headersInSight("scorso in fondo");
                    snapshot.accept(stage, base + "-bloccata-scorsa.png");
                    view.features().frozen().clear();
                    bar.setValue(0);
                    later(0.4, () -> {
                        headersInSight("tornato all'inizio");
                        prefetch();
                    });
                });
            });
        });
    }

    private javafx.scene.control.ScrollBar horizontalBar() {
        for (Node n : view.grid().lookupAll(".scroll-bar")) {
            if (n instanceof javafx.scene.control.ScrollBar b && b.isVisible()
                    && b.getOrientation() == javafx.geometry.Orientation.HORIZONTAL) {
                return b;
            }
        }
        return null;
    }

    /** Si disegnano le intestazioni in vista, tutte, e nessuna di quelle fuori. */
    private void headersInSight(String when) {
        javafx.geometry.Bounds grid = view.grid().localToScene(view.grid().getBoundsInLocal());
        int drawn = 0;
        int hidden = 0;
        int wrong = 0;
        for (Node n : view.grid().lookupAll(".column-header")) {
            if (n instanceof javafx.scene.control.skin.NestedTableColumnHeader
                    || !(n instanceof javafx.scene.control.skin.TableColumnHeader)) {
                continue;
            }
            javafx.geometry.Bounds at = n.localToScene(n.getBoundsInLocal());
            boolean seen = at.getMaxX() > grid.getMinX() + 2 && at.getMinX() < grid.getMaxX() - 2;
            boolean opaque = n.getOpacity() == 1;
            drawn += opaque ? 1 : 0;
            hidden += opaque ? 0 : 1;
            wrong += seen && !opaque ? 1 : 0;
        }
        System.out.println("SMOKE griglia: " + when + ", intestazioni disegnate=" + drawn + " non disegnate=" + hidden
                + " in vista e non disegnate=" + wrong);
        check(wrong == 0 && hidden > 10 && drawn > 2, "intestazioni in vista, " + when);
    }

    // ------------------------------------------------- prelettura

    /** Una sorgente finta: pagine da 200 righe che arrivano dopo un poco, da un altro thread. */
    private static final class SlowPages implements deer.client.app.grid.ResultPager.Source {
        final List<deer.client.db.ColumnInfo> columns;
        final int total;
        final int textLength;
        /** Dopo quanti millisecondi arriva una pagina. */
        long delay = 150;
        int sent;
        int requests;
        int flying;
        int maxFlying;
        boolean closed;
        boolean wholeInDriver;

        SlowPages(List<deer.client.db.ColumnInfo> columns, int first, int total, int textLength) {
            this.columns = columns;
            this.sent = first;
            this.total = total;
            this.textLength = textLength;
        }

        deer.client.db.ExecutionResult.Rows page(int from, int rows) {
            List<List<Object>> out = new ArrayList<>();
            for (int i = from; i < Math.min(total, from + rows); i++) {
                out.add(java.util.Arrays.asList(i + 1, "x".repeat(textLength)));
            }
            return new deer.client.db.ExecutionResult.Rows("", deer.client.sql.StatementKind.QUERY,
                    java.time.Duration.ofMillis(1), List.of(), columns, out, from + rows < total);
        }

        @Override
        public java.util.concurrent.CompletableFuture<deer.client.db.ExecutionResult.Rows> next(int rows) {
            requests++;
            flying++;
            maxFlying = Math.max(maxFlying, flying);
            int from = sent;
            sent += rows;
            var page = page(from, rows);
            return java.util.concurrent.CompletableFuture.supplyAsync(() -> page,
                    java.util.concurrent.CompletableFuture.delayedExecutor(delay,
                            java.util.concurrent.TimeUnit.MILLISECONDS))
                    .whenComplete((v, e) -> javafx.application.Platform.runLater(() -> flying--));
        }

        @Override
        public void close() {
            closed = true;
        }

        @Override
        public boolean wholeResultInDriver() {
            return wholeInDriver;
        }
    }

    private static List<deer.client.db.ColumnInfo> pageColumns() {
        return List.of(new deer.client.db.ColumnInfo("id", "int4", java.sql.Types.INTEGER),
                new deer.client.db.ColumnInfo("testo", "text", java.sql.Types.VARCHAR));
    }

    /**
     * La prelettura: in cima non si chiede niente; a tre quarti delle righe
     * caricate arriva la pagina dopo, una richiesta alla volta; in fondo ne
     * arriva finché la vista non è più vicina alla fine.
     */
    private void prefetch() {
        // Un driver che tiene tutto il risultato in memoria: la riga sotto la griglia lo dice.
        SlowPages whole = new SlowPages(pageColumns(), 200, 2000, 4);
        whole.wholeInDriver = true;
        view.show(whole.page(0, 200), whole, e -> failures.add("driver: " + e));
        String holds = I18n.t("results.driverHoldsAll");
        check(view.summaryDetailText().contains(holds), "il driver che tiene tutto non si vede: "
                + view.summaryDetailText());
        check(view.summaryDetailTooltip() != null, "il driver che tiene tutto non ha il suggerimento");
        System.out.println("SMOKE griglia: driver con tutto in memoria, riga=" + view.summaryDetailText());
        SlowPages pages = new SlowPages(pageColumns(), 200, 2000, 4);
        view.show(pages.page(0, 200), pages, e -> failures.add("prelettura: " + e));
        check(!view.summaryDetailText().contains(holds) && view.summaryDetailTooltip() == null,
                "un driver che legge a blocchi è detto «tutto in memoria»");
        later(0.6, () -> {
            check(pages.requests == 0 && view.rowCount() == 200, "in cima alla griglia si prelegge: richieste="
                    + pages.requests);
            view.grid().scrollTo(170);
            waitFor(() -> view.rowCount() >= 400 && !view.pageInFlight(), 10, () -> later(0.8, () -> {
                System.out.println("SMOKE griglia: prelettura a riga 170 di 200, righe=" + view.rowCount()
                        + " richieste=" + pages.requests + " in volo al massimo=" + pages.maxFlying);
                check(view.rowCount() == 400 && pages.requests == 1,
                        "a tre quarti delle righe arriva una pagina sola: righe=" + view.rowCount());
                view.grid().scrollTo(399);
                waitFor(() -> view.rowCount() >= 600 && !view.pageInFlight(), 10, () -> later(0.8, () -> {
                    System.out.println("SMOKE griglia: prelettura in fondo a 400 righe, righe=" + view.rowCount()
                            + " richieste=" + pages.requests + " in volo al massimo=" + pages.maxFlying);
                    check(view.rowCount() == 600 && pages.requests == 2,
                            "in fondo si legge finché la vista è vicina alla fine: righe=" + view.rowCount());
                    check(pages.maxFlying == 1, "più di una richiesta in volo: " + pages.maxFlying);
                    List<Object> ids = view.loadedRows().stream().map(r -> r.get(0)).toList();
                    List<Object> expected = new ArrayList<>();
                    for (int i = 1; i <= 600; i++) {
                        expected.add(i);
                    }
                    check(ids.equals(expected), "righe perse o ripetute ai bordi delle pagine");
                    prefetchReplaced();
                }), "seconda pagina preletta");
            }), "prima pagina preletta");
        });
    }

    /** Un risultato sostituito mentre la sua pagina è in volo: la pagina si butta e la sorgente si chiude. */
    private void prefetchReplaced() {
        SlowPages pages = new SlowPages(pageColumns(), 200, 2000, 4);
        pages.delay = 1500;
        view.show(pages.page(0, 200), pages, e -> failures.add("prelettura: " + e));
        later(0.5, () -> {
            view.grid().scrollTo(199);
            waitFor(view::pageInFlight, 10, () -> {
                view.show(rows(pageColumns()), () -> { });
                check(pages.closed, "il risultato sostituito non chiude la sua sorgente");
                later(2.5, () -> {
                    System.out.println("SMOKE griglia: risultato sostituito con una pagina in volo, righe="
                            + view.rowCount() + " richieste=" + pages.requests + " sorgente chiusa=" + pages.closed);
                    check(view.rowCount() == 3, "la pagina del risultato di prima è finita nel nuovo: righe="
                            + view.rowCount());
                    check(pages.requests == 1, "richieste dopo la sostituzione: " + pages.requests);
                    // Un avviso non si può aprire dentro un'animazione, da cui la cronologia lunga finisce.
                    new deer.client.app.CronologiaLungaSmoke(app, failures,
                            () -> javafx.application.Platform.runLater(this::closedCursor)).run();
                });
            }, "pagina in volo");
        });
    }

    /**
     * Con il cursore chiuso da un'altra istruzione «Carica tutte» dice perché
     * non prosegue e la griglia resta ferma; se il cursore si chiude mentre
     * carica, il caricamento finisce.
     */
    private void closedCursor() {
        SlowPages pages = new SlowPages(pageColumns(), 200, 2000, 4);
        view.show(pages.page(0, 200), pages, e -> failures.add("cursore chiuso: " + e));
        view.detachCursor();
        Button all = button(I18n.t("grid.loadAll"));
        List<String> said = new ArrayList<>();
        // L'avviso ferma fire() finché non si chiude: lo legge e lo chiude un giro dell'interfaccia dopo.
        later(0.8, () -> closeNotices(said));
        all.fire();
        System.out.println("SMOKE griglia: «Carica tutte» a cursore chiuso, avvisi=" + said + " riga="
                + view.summaryDetailText());
        check(said.equals(List.of(I18n.t("results.cursorClosed"))), "cursore chiuso: avvisi " + said);
        idleAfterClosedCursor("dopo l'avviso");
        check(pages.requests == 0, "cursore chiuso: pagine chieste " + pages.requests);

        SlowPages running = new SlowPages(pageColumns(), 200, 2000, 4);
        running.delay = 1500;
        view.show(running.page(0, 200), running, e -> failures.add("cursore chiuso: " + e));
        all.fire();
        check(view.summaryDetailText().contains(I18n.t("grid.loadingAll")), "«Carica tutte» non è partito: "
                + view.summaryDetailText());
        view.detachCursor();
        idleAfterClosedCursor("durante il caricamento");
        view.show(rows(pageColumns()), () -> { });
        memoryLimit();
    }

    private void idleAfterClosedCursor(String when) {
        List<String> enabled = view.lookupAll(".button").stream().filter(n -> n instanceof Button && !n.isDisabled())
                .map(n -> ((Button) n).getText()).toList();
        check(enabled.contains(I18n.t("grid.loadAll")) && enabled.contains(I18n.t("results.more"))
                && !enabled.contains(I18n.t("grid.loadAllStop")), "cursore chiuso " + when + ": pulsanti " + enabled);
        check(!view.summaryDetailText().contains(I18n.t("grid.loadingAll")), "cursore chiuso " + when
                + ": il riepilogo dice ancora che carica: " + view.summaryDetailText());
        check(view.rowCount() == 200, "cursore chiuso " + when + ": righe " + view.rowCount());
    }

    /** Chiude gli avvisi aperti e ne raccoglie il testo. */
    private static void closeNotices(List<String> said) {
        for (javafx.stage.Window w : List.copyOf(javafx.stage.Window.getWindows())) {
            if (w.getScene() != null && w.getScene().getRoot() instanceof javafx.scene.control.DialogPane pane) {
                said.add(pane.getContentText());
                w.hide();
            }
        }
    }

    /** Oltre il limite di memoria la prelettura si ferma e il pulsante diventa «Carica comunque». */
    private void memoryLimit() {
        int before = deer.client.app.grid.ResultMemory.defaultLimitMb();
        deer.client.app.grid.ResultMemory.setDefaultLimitMb(1);
        // 200 righe da 10.000 caratteri: circa 2 MB a pagina, già oltre il limite di 1 MB.
        SlowPages pages = new SlowPages(pageColumns(), 200, 2000, 10_000);
        view.show(pages.page(0, 200), pages, e -> failures.add("limite di memoria: " + e));
        deer.client.app.grid.ResultMemory.setDefaultLimitMb(before);
        later(0.5, () -> {
            view.grid().scrollTo(199);
            later(1.0, () -> {
                Button anyway = null;
                for (Node n : view.lookupAll(".button")) {
                    if (n instanceof Button b && I18n.t("results.memory.loadAnyway").equals(b.getText())) {
                        anyway = b;
                    }
                }
                System.out.println("SMOKE griglia: limite di memoria 1 MB, stimati=" + view.estimatedBytes()
                        + " byte, richieste=" + pages.requests + " pulsante «carica comunque»=" + (anyway != null));
                check(view.memoryLimitReached(), "il limite di memoria non scatta");
                check(pages.requests == 0, "oltre il limite la prelettura continua: " + pages.requests);
                check(anyway != null && !anyway.isDisabled(), "manca «Carica comunque»");
                snapshot.accept(stage, base + "-limite-memoria.png");
                if (anyway == null) {
                    end();
                    return;
                }
                anyway.fire();
                waitFor(() -> view.rowCount() == 400 && !view.pageInFlight(), 10, () -> later(0.8, () -> {
                    System.out.println("SMOKE griglia: dopo «carica comunque», righe=" + view.rowCount()
                            + " richieste=" + pages.requests + " al limite=" + view.memoryLimitReached());
                    check(pages.requests == 1, "«Carica comunque» legge una pagina: " + pages.requests);
                    // Una pagina pesa più del limite: dopo averla caricata il limite, alzato di 1 MB, è di nuovo raggiunto.
                    check(view.memoryLimitReached(), "il limite alzato non vale più dopo un'altra pagina grande");
                    view.show(rows(pageColumns()), () -> { });
                    new GraficoGrandeSmoke(failures, this::pagedFunctions).run();
                }), "pagina dopo «carica comunque»");
            });
        });
    }

    private static deer.client.db.ExecutionResult.Rows wordsPage(int from, int rows) {
        String[] words = {"Anna", "bruno", "anna", "Carla", "Dario", "banana"};
        List<List<Object>> out = new ArrayList<>();
        for (int i = from; i < from + rows; i++) {
            // Numeri tutti di tre cifre: nessuna pagina allarga una colonna della vista a testo.
            out.add(java.util.Arrays.asList(i + 101, i % 7 == 3 ? null : words[i * 5 % words.length]));
        }
        return new deer.client.db.ExecutionResult.Rows("", deer.client.sql.StatementKind.QUERY,
                java.time.Duration.ofMillis(1), List.of(), pageColumns(), out, true);
    }

    /**
     * Pagine in fondo con «Trova», «Raggruppa» e la vista a testo aperti:
     * dopo ogni pagina mostrano quello che darebbero rifatti su tutte le righe.
     * Senza filtro e con il filtro rapido le righe nuove sono in fondo e si
     * guardano solo quelle, anche con un ordinamento, quando finiscono in mezzo.
     */
    private void pagedFunctions() {
        view.show(wordsPage(0, 60), () -> { });
        GridFeatures features = view.features();
        // Prima si apre: la barra parte dal valore della cella scelta, se ce n'è una.
        features.openFind();
        features.findBar().findField().setText("an");
        view.showPanel(ResultsView.Panel.GROUP, true);
        var panel = find(view, deer.client.app.grid.GroupingPanel.class);
        panel.setGroupColumns(List.of("testo"));
        view.setTextView(true);
        var text = find(view, deer.client.app.features.TextResultsView.class);
        check(sameAsFull(features, panel, text), "funzioni sulle righe: diverse già sul primo risultato");
        Button next = (Button) features.findBar().lookupAll(".button").stream()
                .filter(b -> b instanceof Button x && I18n.t("grid.find.next").equals(x.getAccessibleText()))
                .findFirst().orElse(null);
        if (next != null) {
            next.fire();
            next.fire();
        }
        deer.client.app.grid.GridFind.Match current = features.findMatches().get(2);
        int before = features.findMatches().size();
        // Chi sta leggendo il testo, con una selezione: le righe nuove non lo spostano.
        @SuppressWarnings("unchecked")
        var area = (javafx.scene.control.ListView<String>) text.lookup(".list-view");
        area.getSelectionModel().select(5);
        String reader = area.getSelectionModel().getSelectedItem();
        view.append(wordsPage(60, 60));
        boolean plain = sameAsFull(features, panel, text);
        boolean reading = area.getSelectionModel().getSelectedIndex() == 5
                && reader.equals(area.getSelectionModel().getSelectedItem());
        boolean kept = features.findMatches().size() > before && features.findMatches().get(2).equals(current)
                && features.findBar().status().equals(I18n.t("grid.find.count", 3, features.findMatches().size()));
        // Il filtro rapido che nasconde: delle righe nuove restano quelle che passano, in fondo.
        view.features().setQuickHide(true);
        view.quickFilterField().setText("a");
        features.findBar().search();
        view.append(wordsPage(120, 60));
        boolean filtered = view.shown().size() < view.rowCount() && sameAsFull(features, panel, text);
        view.quickFilterField().setText("");
        view.features().setQuickHide(false);
        // Con un ordinamento le righe nuove finiscono in mezzo alle altre. La scheda Dati ordina sul server:
        // qui si ordinano le righe caricate, come nell'editor (la scheda si chiude a fine prova).
        view.setOnServerSort(null);
        view.grid().getSortOrder().setAll(List.of(view.gridColumn(1)));
        features.findBar().search();
        area.getSelectionModel().clearAndSelect(5);
        reader = area.getSelectionModel().getSelectedItem();
        // La cella selezionata resta sulla sua riga: su quella lavorano copia e modifica in blocco.
        view.selectCell(90, 1);
        List<Object> chosen = view.shown().get(90);
        view.append(wordsPage(180, 60));
        var cells = view.grid().getSelectionModel().getSelectedCells();
        boolean selected = cells.size() == 1 && view.shown().get(cells.getFirst().getRow()) == chosen
                && cells.getFirst().getTableColumn() == view.gridColumn(1);
        boolean ordered = !view.shown().equals(view.loaded()) && sameAsFull(features, panel, text);
        // Le righe nuove entrano in mezzo al testo: la riga scelta resta la stessa, anche se si sposta.
        boolean orderedReading = reader.equals(area.getSelectionModel().getSelectedItem());
        view.grid().getSortOrder().clear();
        view.append(wordsPage(240, 60));
        boolean again = view.rowCount() == 300 && sameAsFull(features, panel, text);
        System.out.println("SMOKE griglia: pagine con trova, gruppi e testo aperti: in fondo=" + plain
                + " corrente tenuta=" + kept + " selezione nel testo tenuta=" + reading + " filtrate=" + filtered + " ordinate=" + ordered + " riga scelta tenuta=" + orderedReading + " di nuovo in fondo="
                + again + " corrispondenze=" + features.findMatches().size() + " gruppi=" + panel.groups().size());
        check(next != null && plain && kept, "pagina in fondo: trova, gruppi o testo diversi dal calcolo intero");
        check(reading, "pagina in fondo: la selezione nella vista a testo si sposta");
        check(filtered, "pagina in fondo con il filtro rapido: diversi dal calcolo intero");
        check(ordered, "pagina con un ordinamento: diversi dal calcolo intero");
        check(selected, "pagina con un ordinamento: la cella selezionata passa a un'altra riga");
        check(orderedReading, "pagina con un ordinamento: la riga scelta nella vista a testo cambia");
        check(again, "pagina in fondo dopo l'ordinamento: diversi dal calcolo intero");
        shiftAfterJump(area);
        rewrittenInView(text, area);
        view.setTextView(false);
        view.showPanel(ResultsView.Panel.GROUP, false);
        features.findBar().close();
        view.show(rows(pageColumns()), () -> { });
        pendingText();
        sortedPagesText();
    }

    /**
     * Dopo Inizio o Fine, Maiusc con una freccia parte dalla riga raggiunta, anche se era già scelta e
     * prima si partiva da un'altra.
     */
    private void shiftAfterJump(javafx.scene.control.ListView<String> area) {
        // I tasti li gestisce la skin, che nasce con gli stili.
        area.applyCss();
        var selection = area.getSelectionModel();
        int last = area.getItems().size() - 1;
        selection.clearAndSelect(9);
        press(area, KeyCode.HOME, true);
        boolean up = selection.getSelectedIndices().size() == 10;
        press(area, KeyCode.HOME, false);
        press(area, KeyCode.DOWN, true);
        List<Integer> first = List.copyOf(selection.getSelectedIndices());
        selection.clearAndSelect(last - 9);
        press(area, KeyCode.END, true);
        boolean down = selection.getSelectedIndices().size() == 10;
        press(area, KeyCode.END, false);
        press(area, KeyCode.UP, true);
        List<Integer> end = List.copyOf(selection.getSelectedIndices());
        System.out.println("SMOKE griglia: Maiusc dopo Inizio e Fine nel testo: tratti=" + up + "+" + down
                + " scelte=" + first + " e " + end + " ultima riga=" + last);
        check(up && down, "testo: Maiusc+Inizio o Maiusc+Fine non sceglie il tratto");
        check(first.equals(List.of(0, 1)), "testo: dopo Inizio, Maiusc+Giù non parte dalla prima riga");
        check(end.equals(List.of(last - 1, last)), "testo: dopo Fine, Maiusc+Su non parte dall'ultima riga");
    }

    /**
     * Il testo riscritto per una larghezza diversa: le righe in vista mostrano quello nuovo, dallo stesso
     * punto. La lista non dice più «sostituite», che costava una riga alla volta.
     */
    private void rewrittenInView(deer.client.app.features.TextResultsView text,
            javafx.scene.control.ListView<String> area) {
        Runnable layout = () -> {
            area.getScene().getRoot().applyCss();
            area.getScene().getRoot().layout();
        };
        layout.run();
        area.scrollTo(100);
        layout.run();
        if (!(area.lookup(".virtual-flow") instanceof javafx.scene.control.skin.VirtualFlow<?> flow)
                || flow.getFirstVisibleCell() == null) {
            failures.add("testo: nessuna riga in vista");
            return;
        }
        int before = flow.getFirstVisibleCell().getIndex();
        List<String> wide = List.copyOf(area.getItems());
        text.setMaxColumnWidth(4);
        layout.run();
        int first = flow.getFirstVisibleCell().getIndex();
        int last = flow.getLastVisibleCell().getIndex();
        boolean fresh = !wide.equals(area.getItems());
        for (int i = first; i <= last; i++) {
            fresh &= area.getItems().get(i).equals(flow.getCell(i).getText());
        }
        text.setMaxColumnWidth(deer.client.app.features.TextTable.DEFAULT_MAX_WIDTH);
        layout.run();
        System.out.println("SMOKE griglia: testo riscritto in vista: righe da " + first + " a " + last + ", prima da "
                + before + ", nuove=" + fresh);
        check(before > 0 && last > first && fresh, "testo: riscritto, le righe in vista sono quelle di prima");
        check(Math.abs(first - before) <= 1, "testo: riscritto, chi legge si sposta");
        focusWhenRewritten(text, area);
    }

    /**
     * Il fuoco quando il testo si riscrive: resta sulla riga se il suo testo c'è ancora, se no va alla
     * prima. Lo sposta la vista a testo, non più la {@code ListView}.
     */
    private void focusWhenRewritten(deer.client.app.features.TextResultsView text,
            javafx.scene.control.ListView<String> area) {
        List<String> wide = List.copyOf(area.getItems());
        text.setMaxColumnWidth(4);
        List<String> narrow = List.copyOf(area.getItems());
        text.setMaxColumnWidth(deer.client.app.features.TextTable.DEFAULT_MAX_WIDTH);
        int changed = -1;
        int same = -1;
        // Dalla riga 2: prima c'è l'intestazione.
        for (int i = 2; i < wide.size() && (changed < 0 || same < 0); i++) {
            if (changed < 0 && !narrow.contains(wide.get(i))) {
                changed = i;
            }
            if (same < 0 && narrow.indexOf(wide.get(i)) == i && narrow.lastIndexOf(wide.get(i)) == i) {
                same = i;
            }
        }
        if (changed < 0 || same < 0) {
            failures.add("testo: nessuna riga per provare il fuoco: cambiata=" + changed + " uguale=" + same);
            return;
        }
        var focus = area.getFocusModel();
        focus.focus(changed);
        text.setMaxColumnWidth(4);
        int moved = focus.getFocusedIndex();
        boolean first = moved == 0 && narrow.get(0).equals(focus.getFocusedItem());
        text.setMaxColumnWidth(deer.client.app.features.TextTable.DEFAULT_MAX_WIDTH);
        focus.focus(same);
        text.setMaxColumnWidth(4);
        int stayed = focus.getFocusedIndex();
        boolean kept = stayed == same && narrow.get(same).equals(focus.getFocusedItem());
        text.setMaxColumnWidth(deer.client.app.features.TextTable.DEFAULT_MAX_WIDTH);
        System.out.println("SMOKE griglia: fuoco nel testo riscritto: riga cambiata " + changed + " -> " + moved
                + ", riga uguale " + same + " -> " + stayed);
        check(first, "testo: riscritto, il fuoco di una riga cambiata non va alla prima");
        check(kept, "testo: riscritto, il fuoco di una riga uguale si sposta");
    }

    private static void press(Node node, KeyCode code, boolean shift) {
        javafx.event.Event.fireEvent(node, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, shift, false, false,
                false));
    }

    /**
     * Pagine in mezzo al testo, come con un ordinamento acceso: la lista cambia una volta per fotogramma,
     * non una volta per tratto di righe, e le righe scelte e quella col fuoco restano le stesse.
     */
    private void sortedPagesText() {
        List<List<Object>> all = new ArrayList<>(wordsPage(0, 60).rows());
        var text = new deer.client.app.features.TextResultsView();
        text.setData(pageColumns(), all);
        @SuppressWarnings("unchecked")
        var area = (javafx.scene.control.ListView<String>) text.lookup(".list-view");
        var selection = area.getSelectionModel();
        selection.select(40);
        selection.select(5);
        selection.select(20);
        area.getFocusModel().focus(30);
        List<String> chosen = List.of(area.getItems().get(5), area.getItems().get(20), area.getItems().get(40));
        String lead = area.getItems().get(20);
        String focused = area.getItems().get(30);
        int[] changes = {0};
        area.getItems().addListener((javafx.collections.ListChangeListener<String>) c -> changes[0]++);
        // Le righe scelte si spostano in un passo: un avviso per gli indici, nessuno per le righe.
        int[] moves = {0, 0};
        selection.getSelectedIndices().addListener(
                (javafx.collections.ListChangeListener<Integer>) c -> moves[0]++);
        selection.getSelectedItems().addListener(
                (javafx.collections.ListChangeListener<String>) c -> moves[1]++);

        int[][] pages = {{0, 3, 4, 9, 30, 31, 45, 66}, {1, 2, 20, 50, 69, 73}};
        int from = 60;
        for (int[] at : pages) {
            List<List<Object>> added = wordsPage(from, at.length).rows();
            from += at.length;
            text.insertRows(at, added);
            for (int i = 0; i < at.length; i++) {
                all.add(at[i], added.get(i));
            }
        }
        boolean waiting = changes[0] == 0;
        waitFor(() -> changes[0] > 0, 20, () -> {
            boolean once = changes[0] == 1;
            boolean same = selection.getSelectedItems().equals(chosen) && lead.equals(selection.getSelectedItem());
            boolean focus = focused.equals(area.getFocusModel().getFocusedItem());
            boolean complete = written(text, all, deer.client.app.features.TextTable.DEFAULT_MAX_WIDTH);
            System.out.println("SMOKE griglia: pagine in mezzo al testo: in attesa=" + waiting + " cambiamenti="
                    + changes[0] + " scelta=" + same + " avvisi della scelta=" + moves[0] + "+" + moves[1] + " fuoco=" + focus + " completo=" + complete);
            check(waiting && once, "testo: le pagine in mezzo non entrano tutte insieme al fotogramma");
            check(same, "testo: con pagine in mezzo le righe scelte cambiano");
            check(moves[0] == 1 && moves[1] == 0, "testo: con pagine in mezzo la scelta si toglie e si rimette");
            check(focus, "testo: con pagine in mezzo il fuoco passa a un'altra riga");
            check(complete, "testo: pagine in mezzo perse o fuori posto");
            copyWhileFormatting();
        }, "pagine in mezzo al testo");
    }

    /** «Copia» mentre il testo si scrive non lo aspetta sul thread JavaFX: gli appunti arrivano dopo. */
    private void copyWhileFormatting() {
        List<List<Object>> all = new ArrayList<>(wordsPage(0, LARGE).rows());
        var text = new deer.client.app.features.TextResultsView();
        Button copy = (Button) text.lookupAll(".button").stream()
                .filter(b -> b instanceof Button x && I18n.t("features.copy").equals(x.getText()))
                .findFirst().orElse(null);
        if (copy == null) {
            failures.add("testo: il pulsante «Copia» non si trova");
            backgroundText();
            return;
        }
        var clipboard = javafx.scene.input.Clipboard.getSystemClipboard();
        javafx.scene.input.ClipboardContent before = new javafx.scene.input.ClipboardContent();
        before.putString("prima della copia");
        clipboard.setContent(before);
        text.setData(pageColumns(), all);
        copy.fire();
        // La seconda supera la prima, che si ferma.
        copy.fire();
        boolean free = text.formatting() && "prima della copia".equals(clipboard.getString());
        String expected = deer.client.app.features.TextTable.format(pageColumns(), all,
                deer.client.app.features.TextTable.DEFAULT_MAX_WIDTH);
        waitFor(() -> expected.equals(clipboard.getString()), 20, () -> {
            System.out.println("SMOKE griglia: copia durante la formattazione: senza aspettare=" + free);
            check(free, "testo: «Copia» aspetta la formattazione sul thread JavaFX");
            check(copyState(text, "features.text.copied"), "testo: la copia pronta non si legge");
            waitFor(() -> !text.formatting(), 20, () -> readyCopy(text, copy, all, expected), "testo pronto da copiare");
        }, "copia chiesta durante la formattazione");
    }

    /** «Copia» di un testo grande già scritto: anche questo si prepara fuori dal thread JavaFX. */
    private void readyCopy(deer.client.app.features.TextResultsView text, Button copy, List<List<Object>> all,
            String expected) {
        var clipboard = javafx.scene.input.Clipboard.getSystemClipboard();
        javafx.scene.input.ClipboardContent before = new javafx.scene.input.ClipboardContent();
        before.putString("prima della copia");
        clipboard.setContent(before);
        copy.fire();
        boolean free = copyState(text, "features.text.copying") && "prima della copia".equals(clipboard.getString());
        waitFor(() -> copyState(text, "features.text.copied"), 20, () -> {
            boolean complete = expected.equals(clipboard.getString());
            System.out.println("SMOKE griglia: copia del testo pronto: senza aspettare=" + free + " completa=" + complete);
            check(free, "testo: «Copia» del testo pronto si prepara sul thread JavaFX");
            check(complete, "testo: «Copia» del testo pronto non copia tutto");
            lateCopy(text, copy, all);
        }, "copia del testo pronto");
    }

    /** Negli appunti arriva altro mentre il testo si scrive: la copia in ritardo non lo sovrascrive. */
    private void lateCopy(deer.client.app.features.TextResultsView text, Button copy, List<List<Object>> all) {
        var clipboard = javafx.scene.input.Clipboard.getSystemClipboard();
        text.setData(pageColumns(), all);
        copy.fire();
        boolean waiting = text.formatting() && copyState(text, "features.text.copying");
        javafx.scene.input.ClipboardContent other = new javafx.scene.input.ClipboardContent();
        other.putString("copiato da un'altra parte");
        clipboard.setContent(other);
        waitFor(() -> copyState(text, "features.text.copyDropped"), 20, () -> {
            boolean kept = "copiato da un'altra parte".equals(clipboard.getString());
            System.out.println("SMOKE griglia: copia in ritardo: in corso=" + waiting + " appunti tenuti=" + kept);
            check(waiting, "testo: la copia in corso non si legge");
            check(kept, "testo: la copia in ritardo sovrascrive gli appunti");
            backgroundText();
        }, "copia in ritardo lasciata");
    }

    private static boolean copyState(deer.client.app.features.TextResultsView text, String key) {
        return text.lookupAll(".copy-state").stream()
                .anyMatch(n -> n instanceof javafx.scene.control.Label l && I18n.t(key).equals(l.getText()));
    }

    /** Righe abbastanza per far scrivere il testo fuori dal thread JavaFX. */
    private static final int LARGE = 12_000;

    /**
     * Il testo di un risultato grande si scrive fuori dal thread JavaFX. Tutto
     * quello che succede prima del {@code return} trova la formattazione
     * ancora in corso: il suo arrivo passa dalla coda di questo thread.
     */
    private void backgroundText() {
        int width = deer.client.app.features.TextTable.DEFAULT_MAX_WIDTH;
        List<List<Object>> all = new ArrayList<>(wordsPage(0, LARGE).rows());
        var text = new deer.client.app.features.TextResultsView();
        text.setData(pageColumns(), all);
        @SuppressWarnings("unchecked")
        var area = (javafx.scene.control.ListView<String>) text.lookup(".list-view");
        boolean opening = text.formatting() && area.getItems().isEmpty();
        boolean opened = written(text, all, width) && !text.formatting();

        // La larghezza cambia: restano le righe di prima, e la scelta si copia com'è nel testo nuovo.
        area.getSelectionModel().clearSelection();
        area.getSelectionModel().select(0);
        area.getSelectionModel().select(7);
        text.setMaxColumnWidth(4);
        boolean kept = text.formatting() && area.getItems().size() == LARGE + 2;
        String[] narrow = deer.client.app.features.TextTable.format(pageColumns(), all, 4).split("\n");
        boolean selected = text.selectedText().equals(narrow[0] + "\n" + narrow[7] + "\n")
                && written(text, all, 4);

        // Pagine in fondo e in mezzo mentre si formatta, con una colonna che si allarga.
        text.setMaxColumnWidth(width);
        List<List<Object>> tail = wordsPage(LARGE, 60).rows();
        List<List<Object>> middle = new ArrayList<>();
        middle.add(java.util.Arrays.asList(1_000_000, "un testo più largo di tutti gli altri"));
        middle.add(java.util.Arrays.asList(5, null));
        int[] at = {10, 11};
        text.appendRows(tail);
        text.insertRows(at, middle);
        all.addAll(tail);
        for (int i = 0; i < at.length; i++) {
            all.add(at[i], middle.get(i));
        }
        boolean paged = text.formatting() && written(text, all, width);

        // Cambia il risultato mentre si formatta: quello di prima non arriva più.
        text.setMaxColumnWidth(5);
        List<List<Object>> other = new ArrayList<>(wordsPage(5, LARGE).rows());
        text.setData(pageColumns(), other);
        boolean replaced = area.getItems().isEmpty() && written(text, other, 5);

        // Senza chiedere il testo, e con la vista fuori dalla scena: arriva da solo, con le righe nel frattempo.
        text.setData(pageColumns(), all);
        List<List<Object>> last = wordsPage(LARGE + 60, 60).rows();
        text.appendRows(last);
        all.addAll(last);
        var shown = area;
        System.out.println("SMOKE griglia: testo in background: apertura=" + opening + " completo=" + opened
                + " righe tenute=" + kept + " scelta=" + selected + " pagine=" + paged + " cambio=" + replaced);
        check(opening, "testo: un risultato grande si formatta sul thread JavaFX");
        check(opened, "testo: chiesto durante la formattazione non è quello intero");
        check(kept, "testo: riscrivendo per la larghezza le righe di prima spariscono");
        check(selected, "testo: la scelta copiata durante la riscrittura non è quella del testo nuovo");
        check(paged, "testo: pagine arrivate durante la formattazione perse");
        check(replaced, "testo: cambio di risultato durante la formattazione");
        waitFor(() -> !text.formatting(), 20, () -> {
            check(shown.getItems().size() == all.size() + 2 && written(text, all, 5),
                    "testo: arrivato da solo non è quello di tutte le righe");
            failedText();
        }, "testo formattato in background");
    }

    /**
     * Un valore che non si riesce a scrivere fa fallire la formattazione: niente testo a metà né attesa
     * senza fine; si riprova a chi chiede il testo e alle righe nuove.
     */
    private void failedText() {
        int width = deer.client.app.features.TextTable.DEFAULT_MAX_WIDTH;
        java.util.concurrent.atomic.AtomicBoolean broken = new java.util.concurrent.atomic.AtomicBoolean(true);
        Object value = new Object() {
            @Override
            public String toString() {
                if (broken.get()) {
                    throw new IllegalStateException("valore illeggibile");
                }
                return "letto";
            }
        };
        List<List<Object>> all = new ArrayList<>(wordsPage(0, LARGE).rows());
        all.add(java.util.Arrays.asList(1, value));
        var text = new deer.client.app.features.TextResultsView();
        @SuppressWarnings("unchecked")
        var area = (javafx.scene.control.ListView<String>) text.lookup(".list-view");
        text.setData(pageColumns(), all);
        boolean thrown = false;
        try {
            text.text();
        } catch (RuntimeException e) {
            thrown = true;
        }
        boolean asked = thrown && !text.formatting() && area.getItems().isEmpty();

        text.setData(pageColumns(), all);
        waitFor(() -> !text.formatting(), 20, () -> {
            boolean empty = area.getItems().isEmpty();
            broken.set(false);
            List<List<Object>> more = wordsPage(LARGE, 60).rows();
            text.appendRows(more);
            all.addAll(more);
            boolean retried = text.formatting();
            boolean complete = written(text, all, width);
            System.out.println("SMOKE griglia: testo non scritto: errore a chi chiede=" + asked + " lista vuota="
                    + empty + " riprovato=" + retried + " completo=" + complete);
            check(asked, "testo: formattazione fallita, chi chiede il testo non riceve l'errore");
            check(empty, "testo: formattazione fallita, resta un testo a metà");
            check(retried && complete, "testo: dopo un errore le righe nuove non riprovano");
            lateFailedText(value, broken);
        }, "testo che non si scrive");
    }

    /**
     * Il valore illeggibile arriva in una pagina piccola mentre il testo si formatta: si aggiunge sul thread
     * JavaFX all'arrivo del testo, e anche lì deve valere come una formattazione fallita.
     */
    private void lateFailedText(Object value, java.util.concurrent.atomic.AtomicBoolean broken) {
        int width = deer.client.app.features.TextTable.DEFAULT_MAX_WIDTH;
        broken.set(true);
        List<List<Object>> all = new ArrayList<>(wordsPage(0, LARGE).rows());
        var text = new deer.client.app.features.TextResultsView();
        @SuppressWarnings("unchecked")
        var area = (javafx.scene.control.ListView<String>) text.lookup(".list-view");
        text.setData(pageColumns(), all);
        List<List<Object>> late = List.of(java.util.Arrays.asList(1, value));
        text.appendRows(late);
        all.addAll(late);
        boolean during = text.formatting();
        waitFor(() -> !text.formatting(), 20, () -> {
            boolean empty = area.getItems().isEmpty();
            broken.set(false);
            boolean complete = written(text, all, width);
            System.out.println("SMOKE griglia: valore illeggibile durante la formattazione: in corso=" + during
                    + " lista vuota=" + empty + " completo dopo=" + complete);
            check(during && empty, "testo: valore illeggibile arrivato dopo, resta un testo a metà");
            check(complete, "testo: valore illeggibile arrivato dopo, il testo non si riprova");
            copyBinary();
            // Una finestra modale non si apre da un'animazione, come questo passo.
            javafx.application.Platform.runLater(() -> {
                copyGenerated();
                textInResults();
            });
        }, "valore illeggibile arrivato durante la formattazione");
    }

    /** Ctrl+C su un binario caricato per intero copia tutti i byte, non i primi che la cella mostra. */
    private void copyBinary() {
        String got = copiedBinaries(200, 1);
        boolean whole = ("0x" + "ab".repeat(200)).equals(got.strip());
        // Tanti binari grandi insieme: gli appunti restano piccoli e lo si dice.
        int toasts = Toast.shownCount();
        String many = copiedBinaries(60_000, 400);
        boolean small = many.length() < 400 * 200 && many.lines().filter(l -> l.endsWith("(60000 byte)")).count() == 400;
        boolean told = Toast.shownCount() == toasts + 1;
        System.out.println("SMOKE griglia: Ctrl+C su un binario: intero=" + whole + " molti=" + many.length()
                + " caratteri, detto=" + told);
        check(whole, "Ctrl+C su un binario copia " + got);
        check(small && told, "Ctrl+C su molti binari: " + many.length() + " caratteri, detto=" + told);
    }

    /** «Genera SQL → Copia» su una chiave con un ritorno a capo: anteprima e appunti hanno la stessa chiave. */
    private void copyGenerated() {
        view.show(new deer.client.db.ExecutionResult.Rows("", deer.client.sql.StatementKind.QUERY, java.time.Duration.ZERO, List.of(),
                List.of(new deer.client.db.ColumnInfo("id", "text", java.sql.Types.VARCHAR)),
                List.of(List.<Object>of("AB\rCD")), false), () -> { });
        view.selectCell(0, 0);
        String sql = view.generateSql(deer.client.app.grid.SqlGenerator.Kind.DELETE);
        String[] shown = {""};
        javafx.application.Platform.runLater(() -> {
            for (var window : List.copyOf(javafx.stage.Window.getWindows())) {
                if (window.getScene().getRoot() instanceof javafx.scene.control.DialogPane pane
                        && pane.getContent() instanceof javafx.scene.control.TextArea area) {
                    shown[0] = area.getText();
                    ((javafx.scene.control.Button) pane.lookupButton(pane.getButtonTypes().getFirst())).fire();
                    window.hide();
                }
            }
        });
        deer.client.app.grid.GridDialogs.showSql("prova", sql);
        String copied = javafx.scene.input.Clipboard.getSystemClipboard().getString();
        System.out.println("SMOKE griglia: Genera SQL su una chiave con CR: " + copied.strip());
        check(sql.contains("'AB' || char(13) || 'CD'"), "Genera SQL non scrive il ritorno a capo: " + sql);
        check(sql.equals(shown[0]) && sql.equals(copied), "Genera SQL: l'anteprima mostra «" + shown[0]
                + "» e gli appunti hanno «" + copied + "»");
    }

    /** Il testo negli appunti dopo Ctrl+C su {@code rows} righe scelte, ognuna con un binario lungo {@code size}. */
    private String copiedBinaries(int size, int rows) {
        byte[] bytes = new byte[size];
        java.util.Arrays.fill(bytes, (byte) 0xab);
        view.setTextView(false);
        view.show(new deer.client.db.ExecutionResult.Rows("", deer.client.sql.StatementKind.QUERY, java.time.Duration.ZERO, List.of(),
                List.of(new deer.client.db.ColumnInfo("foto", "bytea", java.sql.Types.VARBINARY)),
                java.util.stream.IntStream.range(0, rows).mapToObj(i -> List.<Object>of(
                        new deer.client.engine.ValueFormatter.Binary(bytes, bytes.length))).toList(), false), () -> { });
        view.selectCell(0, 0);
        if (rows > 1) {
            view.grid().getSelectionModel().selectAll();
        }
        javafx.event.Event.fireEvent(view.grid(), new javafx.scene.input.KeyEvent(
                javafx.scene.input.KeyEvent.KEY_PRESSED, "", "", javafx.scene.input.KeyCode.C, false, true, false,
                false));
        return javafx.scene.input.Clipboard.getSystemClipboard().getString();
    }

    /** Senza una chiave si modificano solo le righe nuove: le altre non si potrebbero salvare. */
    private void withoutKey() {
        view.setOnServerSort(null);
        view.show(rows(pageColumns()), () -> { });
        view.enableEditing(new ResultsView.Editing(java.util.Set.of(0, 1), java.util.Set.of(), List.of(),
                () -> java.util.concurrent.CompletableFuture.completedFuture(false), () -> { }));
        view.grid().layout();
        view.selectCell(0, 1);
        doubleClick(0, 1);
        boolean save = view.lookupAll(".button").stream().anyMatch(n -> n instanceof Button b
                && b.getText().equals("✓ " + I18n.t("data.save")) && !b.isDisabled());
        check(view.grid().getEditingCell() == null && !save, "senza chiave: il doppio clic su una riga letta apre "
                + view.grid().getEditingCell() + ", «Salva» acceso=" + save);
        check(setNull().isDisable(), "senza chiave: «Imposta NULL» è acceso su una riga letta");
        setNull().fire();
        int bulk = view.features().bulkEdit(BulkEdit.affix("<<", ">>"));
        check(bulk == 0 && !view.hasChanges(), "senza chiave: una riga letta è cambiata");
        button(I18n.t("data.addRow")).fire();
        List<Object> added = view.shown().getLast();
        check(view.canEdit(added, 1) && !view.canEdit(view.shown().getFirst(), 1),
                "senza chiave: la riga nuova si deve poter modificare, quella letta no");
        view.applyEdits(List.of(new ResultsView.CellEdit(added, 1, "Aggiunta")));
        view.grid().layout();
        doubleClick(view.shown().size() - 1, 1);
        check(view.grid().getEditingCell() != null, "senza chiave: il doppio clic non apre una riga nuova");
        view.grid().edit(-1, null);
        view.selectCell(view.shown().size() - 1, 1);
        check(!setNull().isDisable(), "senza chiave: «Imposta NULL» è spento su una riga nuova");
        check("Aggiunta".equals(String.valueOf(view.shownValue(added, 1))) && view.changeCount() == 1,
                "senza chiave: riga nuova " + view.shownValue(added, 1) + ", modifiche " + view.changeCount());
        System.out.println("SMOKE griglia: senza chiave, modifiche=" + view.changeCount());
        view.clearChanges();
    }

    /** Il doppio clic del mouse su una cella disegnata, con gli eventi che manda JavaFX. */
    private void doubleClick(int row, int column) {
        Node cell = view.grid().lookupAll(".table-cell").stream()
                .filter(n -> n instanceof javafx.scene.control.TableCell<?, ?> c && c.getIndex() == row
                        && c.getTableColumn() == view.gridColumn(column)).findFirst().orElseThrow();
        for (int clicks = 1; clicks <= 2; clicks++) {
            for (var type : List.of(javafx.scene.input.MouseEvent.MOUSE_PRESSED,
                    javafx.scene.input.MouseEvent.MOUSE_RELEASED, javafx.scene.input.MouseEvent.MOUSE_CLICKED)) {
                var at = cell.localToScreen(5, 5);
                cell.fireEvent(new javafx.scene.input.MouseEvent(type, 5, 5, at.getX(), at.getY(),
                        javafx.scene.input.MouseButton.PRIMARY, clicks, false, false, false, false,
                        type == javafx.scene.input.MouseEvent.MOUSE_PRESSED, false, false, true, false, true, null));
            }
        }
    }

    /** La voce «Imposta NULL» del menu delle celle, preparato come quando si apre. */
    private javafx.scene.control.MenuItem setNull() {
        var menu = view.grid().getContextMenu();
        if (menu.getOnShowing() != null) {
            menu.getOnShowing().handle(new javafx.stage.WindowEvent(menu, javafx.stage.WindowEvent.WINDOW_SHOWING));
        }
        return menu.getItems().stream().filter(i -> I18n.t("data.setNull").equals(i.getText())).findFirst()
                .orElseThrow();
    }

    /**
     * La vista a testo dentro la griglia con un risultato grande: una colonna mascherata, una modifica
     * in sospeso e una pagina in mezzo, con un ordinamento, mentre il testo si formatta.
     */
    private void textInResults() {
        withoutKey();
        List<deer.client.db.ColumnInfo> columns = new ArrayList<>(pageColumns());
        columns.add(new deer.client.db.ColumnInfo("segreto", "text", java.sql.Types.VARCHAR));
        try {
            deer.client.app.privacy.Masking.setPatterns(profile.id(), List.of("segreto"));
        } catch (java.io.IOException e) {
            failures.add("testo nella griglia: " + e);
            end();
            return;
        }
        view.setMaskingProfile(() -> profile);
        view.setOnServerSort(null);
        view.show(secretPage(columns, 0, LARGE), () -> { });
        view.enableEditing(new ResultsView.Editing(java.util.Set.of(1), java.util.Set.of(), List.of("id"),
                () -> java.util.concurrent.CompletableFuture.completedFuture(false), () -> { }));
        // Prima dell'ordinamento la prima riga ha un valore, non NULL.
        view.selectCell(0, 1);
        int edited = view.features().bulkEdit(BulkEdit.affix("<<", ">>"));
        view.grid().getSortOrder().setAll(List.of(view.gridColumn(1)));
        view.setTextView(true);
        var text = find(view, deer.client.app.features.TextResultsView.class);
        boolean formatting = text.formatting();
        view.append(secretPage(columns, LARGE, 60));
        boolean still = text.formatting();
        String got = text.text();
        LoadedRows loaded = view.snapshotRows();
        String expected = deer.client.app.features.TextTable.format(view.columns(),
                java.util.stream.IntStream.range(0, loaded.size()).mapToObj(loaded::row).toList(),
                deer.client.app.features.TextTable.DEFAULT_MAX_WIDTH);
        boolean same = view.rowCount() == LARGE + 60 && got.equals(expected);
        boolean masked = got.contains(deer.client.app.privacy.Masking.MASK) && !got.contains("chiaro");
        boolean pending = edited == 1 && got.contains("<<Anna>>");
        System.out.println("SMOKE griglia: testo nella griglia: in corso=" + formatting + " pagina durante=" + still
                + " uguale=" + same + " mascherato=" + masked + " modifica=" + pending);
        check(formatting && still, "testo nella griglia: la formattazione non è fuori dal thread JavaFX");
        check(same, "testo nella griglia: diverso dalle righe mostrate");
        check(masked, "testo nella griglia: colonna sensibile in chiaro");
        check(pending, "testo nella griglia: la modifica in sospeso manca");
        view.clearChanges();
        view.setTextView(false);
        view.grid().getSortOrder().clear();
        view.enableEditing(null);
        view.setMaskingProfile(null);
        try {
            deer.client.app.privacy.Masking.setPatterns(profile.id(), List.of());
        } catch (java.io.IOException e) {
            failures.add("pulizia del mascheramento: " + e);
        }
        deer.client.app.ui.EmojiSmoke.run(failures);
        new SelezioneGrandeSmoke(view, failures, this::saves).run();
    }

    private static deer.client.db.ExecutionResult.Rows secretPage(List<deer.client.db.ColumnInfo> columns, int from,
            int rows) {
        List<List<Object>> out = new ArrayList<>();
        for (List<Object> row : wordsPage(from, rows).rows()) {
            out.add(java.util.Arrays.asList(row.get(0), row.get(1), "chiaro"));
        }
        return new deer.client.db.ExecutionResult.Rows("", deer.client.sql.StatementKind.QUERY,
                java.time.Duration.ofMillis(1), List.of(), columns, out, true);
    }

    /**
     * Le righe in fondo aspettano il fotogramma: qui, senza che un fotogramma passi
     * e senza chiedere il testo, ne arrivano altre in fondo, in mezzo, o la larghezza
     * massima cambia. Il testo deve restare quello di tutte le righe, senza perdite né doppioni.
     */
    private void pendingText() {
        List<List<Object>> all = new ArrayList<>(wordsPage(0, 60).rows());
        var text = new deer.client.app.features.TextResultsView();
        text.setData(pageColumns(), all);

        List<List<Object>> one = wordsPage(60, 60).rows();
        List<List<Object>> two = wordsPage(120, 60).rows();
        text.appendRows(one);
        text.appendRows(two);
        all.addAll(one);
        all.addAll(two);
        boolean twice = written(text, all, deer.client.app.features.TextTable.DEFAULT_MAX_WIDTH);

        List<List<Object>> tail = wordsPage(180, 60).rows();
        List<List<Object>> middle = wordsPage(240, 3).rows();
        int[] at = {10, 11, 50};
        text.appendRows(tail);
        text.insertRows(at, middle);
        all.addAll(tail);
        for (int i = 0; i < at.length; i++) {
            all.add(at[i], middle.get(i));
        }
        boolean inserted = written(text, all, deer.client.app.features.TextTable.DEFAULT_MAX_WIDTH);

        List<List<Object>> last = wordsPage(243, 60).rows();
        text.appendRows(last);
        text.setMaxColumnWidth(4);
        all.addAll(last);
        boolean rewritten = written(text, all, 4);

        System.out.println("SMOKE griglia: testo con righe in attesa: due pagine=" + twice + " poi in mezzo="
                + inserted + " poi riscritto=" + rewritten);
        check(twice, "testo: due pagine in fondo nello stesso fotogramma");
        check(inserted, "testo: righe in mezzo con altre in attesa");
        check(rewritten, "testo: larghezza cambiata con righe in attesa");
    }

    private static boolean written(deer.client.app.features.TextResultsView text, List<List<Object>> rows, int width) {
        return deer.client.app.features.TextTable.format(pageColumns(), rows, width).equals(text.text());
    }

    /** Vero se trova, gruppi e testo sono quelli delle righe mostrate adesso, calcolati da capo. */
    private boolean sameAsFull(GridFeatures features, deer.client.app.grid.GroupingPanel panel,
            deer.client.app.features.TextResultsView text) {
        List<List<Object>> values = new ArrayList<>();
        for (List<Object> row : view.shown()) {
            values.add(view.shownRow(row));
        }
        boolean matches = features.findBar().query().find(values, view.visibleColumns())
                .equals(features.findMatches()) && !features.findMatches().isEmpty();
        boolean groups = deer.client.app.grid.Grouping.group(values, List.of(1), List.of(0)).equals(panel.groups());
        boolean written = deer.client.app.features.TextTable.format(view.columns(), values,
                deer.client.app.features.TextTable.DEFAULT_MAX_WIDTH).equals(text.text());
        if (!matches || !groups || !written) {
            System.out.println("SMOKE griglia: righe=" + values.size() + " trova=" + matches + " gruppi=" + groups
                    + " testo=" + written);
        }
        return matches && groups && written;
    }

    private static <T> T find(Node node, Class<T> type) {
        if (type.isInstance(node)) {
            return type.cast(node);
        }
        if (node instanceof javafx.scene.Parent p) {
            for (Node c : p.getChildrenUnmodifiable()) {
                T found = find(c, type);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** Le sole modifiche che arrivano al database: {@link SalvataggioSmoke} finisce con un rollback. */
    private void saves() {
        openObject.accept(table("clienti"), ObjectEditorTab.Page.DATA);
        waitFor(() -> open("clienti") && view.columns().size() > 0, 20,
                () -> new SalvataggioSmoke(app, profile, tab, view, failures, this::end).run(), "clienti da salvare");
    }

    private void end() {
        try {
            keys.remove(profile.id(), virtual);
            keys.setDictionary(profile.id(), VirtualKeyStore.dictionaryKey(null, "ordini", List.of("cliente_id")),
                    null);
        } catch (Exception e) {
            failures.add("pulizia: " + e);
        }
        new ValoriCertiSmoke(stage, app, openObject, profile, failures,
                () -> new FormatiSmoke(stage, app, failures, snapshot, base, () -> {
                    System.out.println("SMOKE griglia: problemi=" + failures);
                    finish.accept(failures.isEmpty());
                }).run()).run();
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add(what);
        }
    }

    private void waitFor(BooleanSupplier condition, double seconds, Runnable then, String what) {
        poll(condition, (int) (seconds / 0.25), then, what);
    }

    private void poll(BooleanSupplier condition, int left, Runnable then, String what) {
        later(0.25, () -> {
            boolean ok;
            try {
                ok = condition.getAsBoolean();
            } catch (RuntimeException e) {
                ok = false;
            }
            if (ok) {
                try {
                    then.run();
                } catch (RuntimeException e) {
                    failures.add(what + ": " + e);
                    end();
                }
            } else if (left <= 0) {
                failures.add("tempo scaduto: " + what);
                end();
            } else {
                poll(condition, left - 1, then, what);
            }
        });
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }
}
