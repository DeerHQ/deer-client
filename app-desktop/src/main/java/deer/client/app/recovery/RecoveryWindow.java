package deer.client.app.recovery;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.admin.AdminRunDialog;
import deer.client.app.help.Help;
import deer.client.app.help.HelpTopic;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.Recovery;
import deer.client.db.TableInfo;
import deer.client.engine.DataCompare;
import deer.client.engine.DataCompareScript;
import deer.client.engine.DatabaseSession;
import deer.client.engine.RecoveryReads;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * «Com'era alle…» su una tabella: prima si guarda, poi si confronta con adesso, poi si rimette solo ciò che serve,
 * con uno script aperto nell'editor. La finestra non modifica dati.
 */
public final class RecoveryWindow {

    /** Ciò che la griglia mostra. */
    private enum Mode { EMPTY, PAST, DIFFERENCES, VERSIONS }

    private final AppContext app;
    private final ConnectionProfile profile;
    private final DatabaseSession session;
    private final DatabasePlugin plugin;
    private final Recovery recovery;
    private final MetaNode node;
    private final Consumer<String> editor;
    private final ZoneId zone = ZoneId.systemDefault();

    private final Label limit = new Label();
    private final Label zoneLabel = new Label();
    private final Label status = new Label();
    private final DatePicker date = new DatePicker();
    private final TextField time = new TextField();
    private final TextField scn = new TextField();
    private final TableView<Integer> grid = new TableView<>();
    private final Button show = new Button(I18n.t("recovery.show"));
    private final Button compare = new Button(I18n.t("recovery.compare"));
    private final Button history = new Button(I18n.t("recovery.history"));
    private final Button script = new Button(I18n.t("recovery.script"));
    private final Button templates = new Button(I18n.t("recovery.templates"));
    private final Button rewind = new Button(I18n.t("recovery.rewind"));
    private final Button versioning = new Button();
    private final Button versioningOff = new Button(I18n.t("recovery.versioning.off"));

    private Recovery.Table table;
    private Mode mode = Mode.EMPTY;
    private RecoveryReads.Grid rows;
    private DataCompare.Result differences;
    private Stage stage;

    private RecoveryWindow(AppContext app, ConnectionProfile profile, DatabaseSession session, MetaNode node,
            Consumer<String> editor) {
        this.app = app;
        this.profile = profile;
        this.session = session;
        this.plugin = session.plugin();
        this.recovery = plugin.recovery().orElseThrow();
        this.node = node;
        this.editor = editor;
    }

    public static void show(AppContext app, ConnectionProfile profile, MetaNode node, Consumer<String> editor) {
        Fx.on(app.sessions().connect(profile), s -> new RecoveryWindow(app, profile, s, node, editor).open(),
                e -> Fx.error(I18n.t("recovery.title", node.name()), e));
    }

    private void open() {
        LocalDateTime before = LocalDateTime.now(zone).minusHours(1).truncatedTo(ChronoUnit.SECONDS);
        date.setValue(before.toLocalDate());
        time.setText(before.toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm:ss")));
        time.setPrefColumnCount(8);
        scn.setPrefColumnCount(12);
        A11y.name(date, I18n.t("recovery.date"));
        A11y.name(time, I18n.t("recovery.time"));
        A11y.name(scn, I18n.t("recovery.scn"));
        A11y.name(grid, I18n.t("recovery.grid"));
        grid.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        grid.setPlaceholder(new Label(I18n.t("recovery.empty")));
        date.valueProperty().addListener(o -> zoneText());
        time.textProperty().addListener(o -> zoneText());

        HBox when = new HBox(8, new Label(I18n.t("recovery.at")), date, time);
        when.setAlignment(Pos.CENTER_LEFT);
        if (recovery.recycleBin()) {
            Label label = new Label(I18n.t("recovery.scn"));
            label.setLabelFor(scn);
            when.getChildren().addAll(label, scn);
        }
        when.getChildren().addAll(show, compare, Help.button(HelpTopic.RECOVERY));
        FlowPane actions = new FlowPane(8, 8, history, script, templates);
        if (recovery.recycleBin()) {
            actions.getChildren().add(rewind);
        }
        if (recovery.redoSearch()) {
            Button redo = new Button(I18n.t("recovery.redo"));
            redo.setOnAction(e -> RedoDialog.show(session, recovery, node, editor, stage));
            actions.getChildren().add(redo);
        }
        if (recovery.versionable()) {
            actions.getChildren().addAll(versioning, versioningOff);
        }
        show.setDefaultButton(true);
        show.setOnAction(e -> readPast());
        compare.setOnAction(e -> compareWithNow());
        history.setOnAction(e -> readVersions());
        script.setOnAction(e -> openScript());
        templates.setOnAction(e -> openTemplates());
        rewind.setOnAction(e -> askRewind());
        versioning.setOnAction(e -> askVersioning());
        versioningOff.setOnAction(e -> askVersioningOff());
        grid.getSelectionModel().selectedIndexProperty().addListener(o -> enable());
        limit.setWrapText(true);
        zoneLabel.setWrapText(true);
        zoneLabel.getStyleClass().add("muted");
        status.setWrapText(true);
        status.getStyleClass().add("tool-status");

        VBox root = new VBox(8, limit, when, zoneLabel, grid, actions, status);
        root.setPadding(new Insets(12));
        root.getStyleClass().add("tool-window");
        VBox.setVgrow(grid, Priority.ALWAYS);
        Scene scene = new Scene(root, 980, 640);
        stage = new Stage();
        if (Fx.mainWindow() != null && Fx.mainWindow().getScene() != null) {
            scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
            stage.initOwner(Fx.mainWindow());
        }
        stage.setScene(scene);
        stage.setTitle(I18n.t("recovery.title", node.name()));
        stage.show();
        zoneText();
        reload();
    }

    /** Rilegge che cosa la tabella permette: all'apertura e dopo una modifica. */
    private void reload() {
        table = null;
        enable();
        status.setText(I18n.t("recovery.reading"));
        Fx.on(RecoveryReads.read(session, c -> recovery.table(c, plugin, node)), t -> {
            table = t;
            limit.setText(RecoveryTexts.limit(t, zone));
            versioning.setText(I18n.t(t.versioning() != null && t.versioning().active()
                    ? "recovery.versioning.change" : "recovery.versioning.on"));
            status.setText(t.keys().isEmpty() ? I18n.t("recovery.noKey") : "");
            zoneText();
            enable();
        }, e -> status.setText(message(e)));
    }

    private void enable() {
        boolean ready = table != null && table.readable();
        show.setDisable(!ready);
        templates.setDisable(!ready);
        compare.setDisable(!ready || table.keys().isEmpty());
        history.setDisable(!ready || table.keys().isEmpty() || grid.getSelectionModel().getSelectedIndex() < 0
                || mode == Mode.VERSIONS);
        script.setDisable(mode != Mode.DIFFERENCES || grid.getSelectionModel().getSelectedIndex() < 0);
        rewind.setDisable(!ready || profile.readOnly());
        Recovery.Versioning v = table == null ? null : table.versioning();
        versioning.setDisable(v == null || v.history() || table.keys().isEmpty() || profile.readOnly());
        versioningOff.setDisable(v == null || !v.active() || profile.readOnly());
    }

    private void zoneText() {
        try {
            Recovery.Point p = Recovery.Point.at(local().atZone(zone).toInstant());
            String server = table == null ? "" : I18n.t("recovery.serverTime",
                    Recovery.serverTime(p.instant(), table.offset()), table.offset().getId());
            zoneLabel.setText(I18n.t("recovery.zone", zone.getId(),
                    zone.getRules().getOffset(p.instant()).getId()) + " " + server);
        } catch (DateTimeParseException | NullPointerException e) {
            zoneLabel.setText(I18n.t("recovery.badTime"));
        }
    }

    private LocalDateTime local() {
        LocalDate day = date.getValue();
        return LocalDateTime.of(day, LocalTime.parse(time.getText().strip()));
    }

    /** Il momento scelto: lo SCN, se scritto, vince sull'ora. */
    private Recovery.Point point() {
        try {
            String number = scn.getText().strip();
            return number.isEmpty() ? Recovery.Point.at(local().atZone(zone).toInstant())
                    : Recovery.Point.scn(Long.parseLong(number));
        } catch (DateTimeParseException | NumberFormatException | NullPointerException e) {
            status.setText(I18n.t("recovery.badTime"));
            return null;
        }
    }

    private void failed(Throwable error) {
        status.setText(I18n.t("recovery.unavailable", RecoveryTexts.limit(table, zone)) + "\n" + message(error));
        enable();
    }

    private static String message(Throwable error) {
        Throwable cause = error;
        while (cause instanceof java.util.concurrent.CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        return String.valueOf(cause.getMessage());
    }

    private void readPast() {
        Recovery.Point point = point();
        if (point == null) {
            return;
        }
        // Dove il server non dà errore ma nessuna riga, il limite va detto comunque.
        boolean tooEarly = point.instant() != null && table.earliest() != null
                && point.instant().isBefore(table.earliest());
        status.setText(I18n.t("recovery.reading"));
        Fx.on(RecoveryReads.grid(session, recovery.asOfQuery(plugin, table, point), List.of()), g -> {
            mode = Mode.PAST;
            rows = g;
            fill(g.columns(), g.texts());
            status.setText(tooEarly ? I18n.t("recovery.unavailable", RecoveryTexts.limit(table, zone))
                    : I18n.t(g.truncated() ? "recovery.rowsTruncated" : "recovery.rows", g.texts().size()));
            enable();
        }, this::failed);
    }

    private void compareWithNow() {
        Recovery.Point point = point();
        if (point == null) {
            return;
        }
        List<String> keys = table.keys();
        DataCompare.Source then = new DataCompare.Source(session,
                DataCompare.wrapQuery(plugin, recovery.asOfQuery(plugin, table, point), keys));
        DataCompare.Source now = new DataCompare.Source(session,
                DataCompare.wrapQuery(plugin, recovery.nowQuery(plugin, table), keys));
        status.setText(I18n.t("recovery.reading"));
        Fx.on(new DataCompare().run(then, now, keys), result -> {
            mode = Mode.DIFFERENCES;
            differences = result;
            List<String> columns = new ArrayList<>(List.of(I18n.t("recovery.change")));
            columns.addAll(result.columns());
            List<List<String>> texts = new ArrayList<>();
            for (DataCompare.Difference d : result.differences()) {
                // Di una riga cambiata o eliminata si mostra com'era; di una aggiunta, com'è.
                List<Object> values = d.left() == null ? d.right() : d.left();
                List<String> line = new ArrayList<>();
                line.add(I18n.t(switch (d.kind()) {
                    case ONLY_LEFT -> "recovery.change.deleted";
                    case ONLY_RIGHT -> "recovery.change.added";
                    case DIFFERENT -> "recovery.change.updated";
                }));
                values.forEach(v -> line.add(v == null ? null : DataCompare.text(v)));
                texts.add(line);
            }
            fill(columns, texts);
            status.setText(I18n.t(result.truncated() ? "recovery.diffTruncated" : "recovery.diff", texts.size()));
            enable();
        }, this::failed);
    }

    private void readVersions() {
        int index = grid.getSelectionModel().getSelectedIndex();
        List<Object> key = new ArrayList<>();
        if (mode == Mode.DIFFERENCES) {
            key.addAll(differences.differences().get(index).key());
        } else {
            for (String name : table.keys()) {
                key.add(rows.values().get(index).get(rows.columns().indexOf(name)));
            }
        }
        status.setText(I18n.t("recovery.reading"));
        Fx.on(RecoveryReads.grid(session, recovery.versionsQuery(plugin, table), key), g -> {
            mode = Mode.VERSIONS;
            List<String> columns = new ArrayList<>(List.of(I18n.t("recovery.from"), I18n.t("recovery.to"),
                    I18n.t("recovery.operation")));
            columns.addAll(g.columns().subList(3, g.columns().size()));
            fill(columns, g.texts());
            status.setText(I18n.t("recovery.versions", g.texts().size(), table.offset().getId()));
            enable();
        }, this::failed);
    }

    private void fill(List<String> columns, List<List<String>> texts) {
        grid.getItems().clear();
        grid.getColumns().clear();
        for (int i = 0; i < columns.size(); i++) {
            int column = i;
            TableColumn<Integer, String> c = new TableColumn<>(columns.get(i));
            c.setSortable(false);
            c.setCellValueFactory(cell -> {
                String text = texts.get(cell.getValue()).get(column);
                return new ReadOnlyStringWrapper(text == null ? "NULL" : text);
            });
            grid.getColumns().add(c);
        }
        for (int i = 0; i < texts.size(); i++) {
            grid.getItems().add(i);
        }
    }

    /** Lo script delle sole righe scelte si apre nell'editor: non si esegue da qui. */
    private void openScript() {
        List<DataCompare.Difference> chosen = grid.getSelectionModel().getSelectedIndices().stream()
                .map(differences.differences()::get).toList();
        DataCompare.Result r = differences;
        DataCompare.Result part = new DataCompare.Result(r.columns(), r.rightColumns(), r.rightTypes(),
                r.keyColumns(), r.leftOnlyColumns(), r.rightOnlyColumns(), r.leftRows(), r.rightRows(), r.onlyLeft(),
                r.onlyRight(), r.different(), r.equal(), chosen, r.truncated(), r.ambiguousColumns());
        Fx.on(RecoveryReads.read(session, c -> {
            TableInfo info = plugin.comparableTables(c, List.of(plugin.tableInfo(c, node))).getFirst();
            List<String> statements = DataCompareScript.statements(part, plugin, info);
            if (statements.isEmpty()) {
                return "";
            }
            String text = String.join(";\n", statements) + ";\n";
            // Le righe eliminate tornano con il loro numero: dove serve, va permesso per il tempo dello script.
            var assigned = plugin.assignedColumns(c, info);
            if (assigned.identity().isEmpty() || statements.stream().noneMatch(s -> s.startsWith("INSERT"))) {
                return text;
            }
            String name = plugin.qualified(info.table());
            return assigned.insert().before(name) + text + assigned.insert().after(name);
        }), text -> {
            if (text.isEmpty()) {
                status.setText(I18n.t("recovery.noScript"));
            } else {
                editor.accept(text);
            }
        }, e -> status.setText(message(e)));
    }

    private void openTemplates() {
        Recovery.Point point = point();
        if (point == null || point.instant() == null) {
            status.setText(I18n.t("recovery.badTime"));
            return;
        }
        editor.accept(String.join(";\n\n", recovery.templates(plugin, table, point.instant(),
                java.time.Instant.now())) + ";\n");
    }

    private void run(String title, String header, List<String> sql) {
        AdminRunDialog.show(app, profile, AdminRunDialog.Request.of(title, header, sql), editor, this::reload);
    }

    private void askRewind() {
        Recovery.Point point = point();
        if (point == null) {
            return;
        }
        Fx.on(RecoveryReads.read(session, c -> recovery.rewindCheck(c, node)), check -> {
            StringBuilder header = new StringBuilder(I18n.t("recovery.rewind.effects"));
            if (!check.triggers().isEmpty()) {
                header.append('\n').append(I18n.t("recovery.rewind.triggers", String.join(", ", check.triggers())));
            }
            if (!check.foreignKeys().isEmpty()) {
                header.append('\n').append(I18n.t("recovery.rewind.keys", String.join(", ", check.foreignKeys())));
            }
            if (!check.missing().isEmpty()) {
                StringBuilder missing = new StringBuilder(I18n.t("recovery.rewind.missing"));
                for (Recovery.Requirement m : check.missing()) {
                    String key = "recovery.requirement." + m.name();
                    missing.append('\n').append(I18n.t(key));
                }
                status.setText(missing.toString());
                return;
            }
            run(I18n.t("recovery.rewind"), header.toString(), List.of(recovery.rewind(plugin, table, point)));
        }, e -> status.setText(message(e)));
    }

    private void askVersioning() {
        TextInputDialog d = new TextInputDialog("0");
        d.initOwner(stage);
        d.setTitle(versioning.getText());
        d.setHeaderText(I18n.t("recovery.versioning.months"));
        d.showAndWait().ifPresent(text -> {
            int months;
            try {
                months = Integer.parseInt(text.strip());
            } catch (NumberFormatException e) {
                status.setText(I18n.t("recovery.versioning.badMonths"));
                return;
            }
            // Il periodo c'è già ma le versioni sono spente: fra lo spegnimento e adesso non c'è storia.
            boolean gap = !table.versioning().active() && table.versioning().hasPeriod();
            run(versioning.getText(), I18n.t(gap ? "recovery.versioning.gap" : "recovery.versioning.effects"),
                    recovery.enableVersioning(plugin, table, months));
        });
    }

    private void askVersioningOff() {
        if (Fx.confirm(versioningOff.getText(), I18n.t("recovery.versioning.offEffects"))) {
            run(versioningOff.getText(), I18n.t("recovery.versioning.offEffects"),
                    List.of(recovery.disableVersioning(plugin, table)));
        }
    }
}
