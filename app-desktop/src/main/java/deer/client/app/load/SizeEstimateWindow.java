package deer.client.app.load;

import deer.client.analysis.sizing.SizeEstimate;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.db.admin.SizeSource;
import deer.client.db.admin.SpaceFile;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/** «Stima lo spazio»: le ipotesi, che si possono cambiare, e lo spazio di tabella e indici. */
public final class SizeEstimateWindow {
    /** Dopo quanti giorni le statistiche si dicono vecchie. */
    private static final int OLD_DAYS = 30;

    /** Un indice da stimare. */
    public record Key(String name, List<String> columns) {}

    /** Una colonna di una tabella in progetto. */
    public record Planned(String name, String type, int length) {}

    /** @param table la tabella vera, {@code null} se è solo un progetto */
    private record Read(String name, List<String> columns, List<Key> indexes, TableInfo table,
            SizeSource.Lengths lengths, long free) {}

    private final AppContext app;
    private final ConnectionProfile profile;
    private final SizeSource source;
    private final TextField rows = new TextField("0");
    private final TextField growth = new TextField("0");
    private final TextField months = new TextField("12");
    private final TextField fill = new TextField("90");
    private final TextField compression = new TextField("100");
    private final TextField lob = new TextField("0");
    private final TextArea lengths = new TextArea();
    private final TextArea output = new TextArea();
    private final Stage stage = new Stage();
    private Read read;
    private OptionalLong server = OptionalLong.empty();
    private String serverFor = "";
    private final Map<String, Long> serverIndexes = new LinkedHashMap<>();

    private SizeEstimateWindow(AppContext app, ConnectionProfile profile, SizeSource source) {
        this.app = app;
        this.profile = profile;
        this.source = source;
    }

    public static void show(AppContext app, ConnectionProfile profile, DatabasePlugin plugin, MetaNode table) {
        plugin.sizeEstimates().ifPresent(source -> new SizeEstimateWindow(app, profile, source).open(plugin, table));
    }

    private void form(String name) {
        GridPane form = new GridPane();
        form.setHgap(8);
        form.setVgap(4);
        Map<String, TextField> fields = new LinkedHashMap<>();
        fields.put("size.rows", rows);
        fields.put("size.growth", growth);
        fields.put("size.months", months);
        fields.put("size.fill", fill);
        fields.put("size.compression", compression);
        fields.put("size.lob", lob);
        int line = 0;
        for (var field : fields.entrySet()) {
            String key = field.getKey();
            form.addRow(line++, new Label(I18n.t(key)), field.getValue());
            A11y.name(field.getValue(), I18n.t(key));
            field.getValue().textProperty().addListener((o, a, b) -> estimate());
        }
        lengths.textProperty().addListener((o, a, b) -> estimate());
        output.setEditable(false);
        A11y.name(lengths, I18n.t("size.lengths"));
        A11y.name(output, I18n.t("load.report"));
        Button save = new Button(I18n.t("load.save"));
        save.setOnAction(e -> export());
        VBox root = new VBox(8, form, new Label(I18n.t("size.lengths")), lengths, output, save);
        VBox.setVgrow(output, Priority.ALWAYS);
        root.setPadding(new Insets(10));
        root.getStyleClass().add("tool-window");
        Scene scene = new Scene(root, 700, 750);
        if (Fx.mainWindow() != null) {
            scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
            stage.initOwner(Fx.mainWindow());
        }
        stage.setScene(scene);
        stage.setTitle(I18n.t("size.title", name));
        output.setText(I18n.t("load.running"));
        stage.show();
    }

    /** La stima di una tabella in progetto: le lunghezze vengono dai tipi dichiarati, e si cambiano. */
    public static void design(AppContext app, ConnectionProfile profile, DatabasePlugin plugin, String name,
            List<Planned> columns, List<Key> indexes) {
        plugin.sizeEstimates().ifPresent(source -> {
            var window = new SizeEstimateWindow(app, profile, source);
            window.form(name);
            Map<String, Double> average = new LinkedHashMap<>();
            columns.forEach(c -> average.put(c.name(), SizeEstimate.declaredWidth(c.type(), c.length())));
            var lengths = new SizeSource.Lengths(average, SizeSource.Origin.DECLARED, -1, null);
            var free = app.sessions().connect(profile).thenCompose(s -> s.readAside(c -> window.free(plugin, c)));
            Fx.on(free, found -> window.show(new Read(name, List.copyOf(average.keySet()), indexes, null,
                    lengths, found)), e -> window.output.setText(Fx.message(e)));
        });
    }

    private long free(DatabasePlugin plugin, java.sql.Connection c) throws SQLException {
        var space = plugin.admin().space();
        if (space.isPresent()) {
            try {
                return space.get().files(c).stream().filter(f -> f.kind() == SpaceFile.Kind.DATA)
                        .mapToLong(f -> Math.max(0, f.freeBytes())).sum();
            } catch (SQLException e) {
                // Senza il permesso lo spazio libero resta sconosciuto, e lo si dice.
            }
        }
        return -1;
    }

    private void open(DatabasePlugin plugin, MetaNode node) {
        form(node.name());
        var data = app.sessions().connect(profile).thenCompose(s -> {
            deer.client.engine.MetadataService metadata;
            try {
                metadata = s.metadata();
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
            return metadata.tableInfo(node).thenCompose(table -> s.readAside(c -> new Read(
                    table.table().name(), table.columns().stream().map(col -> col.name()).toList(),
                    table.indexes().stream().map(i -> new Key(i.name(), i.columns())).toList(), table,
                    source.lengths(c, table), free(plugin, c))));
        });
        Fx.on(data, this::show, e -> output.setText(Fx.message(e)));
    }

    private void show(Read done) {
        read = done;
        StringBuilder text = new StringBuilder();
        done.columns().forEach(c -> text.append(c).append('=')
                .append(Math.round(done.lengths().average()
                        .getOrDefault(c, (double) SizeEstimate.UNKNOWN_LENGTH)))
                .append('\n'));
        lengths.setText(text.toString());
        rows.setText(Long.toString(Math.max(0, done.lengths().rows())));
        estimate();
        if (done.table() != null) {
            askServerIndexes();
        }
    }

    /** Dove il server stima gli indici lo si chiede una volta: conta le righe delle statistiche, non le ipotesi. */
    private void askServerIndexes() {
        for (Key key : read.indexes()) {
            TableInfo table = read.table();
            var asked = app.sessions().connect(profile).thenCompose(
                    s -> s.readAside(c -> source.serverIndexBytes(c, table, key.columns())));
            Fx.on(asked, found -> found.ifPresent(bytes -> {
                serverIndexes.put(key.name(), bytes);
                estimate();
            }), e -> {
                // Senza il permesso resta la formula.
            });
        }
    }

    private void estimate() {
        if (read == null) {
            return;
        }
        SizeEstimate.Assumptions a;
        Map<String, Double> average = new LinkedHashMap<>();
        try {
            a = new SizeEstimate.Assumptions(number(rows), number(growth), (int) number(months), (int) number(fill),
                    (int) number(compression), number(lob));
            for (String line : lengths.getText().lines().filter(l -> !l.isBlank()).toList()) {
                int equals = line.lastIndexOf('=');
                average.put(line.substring(0, equals), Double.parseDouble(line.substring(equals + 1).strip()));
            }
        } catch (NumberFormatException | IndexOutOfBoundsException e) {
            output.setText(I18n.t("size.badNumber"));
            return;
        }
        double row = SizeEstimate.width(List.copyOf(average.keySet()), average);
        askServer(a.rows(), (int) Math.round(row), a.fillPercent());
        List<String> out = new ArrayList<>();
        SizeSource.Layout layout = source.layout();
        long now = SizeEstimate.table(layout, row, a.rows(), a);
        long later = SizeEstimate.table(layout, row, a.rowsLater(), a);
        long totalNow = now;
        long totalLater = later;
        String formula = I18n.t("size.formula");
        out.add(I18n.t("size.line", read.name(), mb(now), mb(later), formula));
        for (Key index : read.indexes()) {
            double key = SizeEstimate.width(index.columns(), average);
            long indexNow = SizeEstimate.index(layout, key, a.rows(), a);
            long indexLater = SizeEstimate.index(layout, key, a.rowsLater(), a);
            totalNow += indexNow;
            totalLater += indexLater;
            out.add(I18n.t("size.line", index.name(), mb(indexNow), mb(indexLater), formula));
        }
        serverIndexes.forEach((name, bytes) -> out.add(I18n.t("size.serverIndex", name, mb(bytes))));
        out.add(I18n.t("size.total", mb(totalNow), mb(totalLater), SizeEstimate.MARGIN));
        if (server.isPresent()) {
            out.add(I18n.t("size.server", mb(server.getAsLong())));
        }
        String originKey = switch (read.lengths().origin()) {
            case SAMPLE -> "size.fromSample";
            case STATISTICS -> "size.fromStats";
            case DECLARED -> "size.fromTypes";
        };
        out.add(I18n.t(originKey));
        LocalDate analyzed = read.lengths().analyzed();
        if (read.lengths().average().size() < read.columns().size()) {
            out.add(I18n.t("size.missingStats"));
        } else if (analyzed != null && analyzed.isBefore(LocalDate.now().minusDays(OLD_DAYS))) {
            out.add(I18n.t("size.oldStats", analyzed));
        }
        if (a.compressionPercent() < 100) {
            out.add(I18n.t("size.paidCompression"));
        }
        if (read.free() < 0) {
            out.add(I18n.t("size.freeUnknown"));
        } else {
            out.add(I18n.t("size.free", mb(read.free())));
            if (read.free() < totalLater) {
                out.add("⚠ " + I18n.t("size.notEnough"));
            }
        }
        output.setText(String.join("\n", out));
    }

    /** La stima del server costa un viaggio: si chiede solo quando cambia quello che le serve. */
    private void askServer(long count, int rowBytes, int fillPercent) {
        String wanted = count + ":" + rowBytes + ":" + fillPercent;
        if (wanted.equals(serverFor) || count <= 0) {
            return;
        }
        serverFor = wanted;
        server = OptionalLong.empty();
        var asked = app.sessions().connect(profile).thenCompose(
                s -> s.readAside(c -> source.serverTableBytes(c, count, rowBytes, fillPercent)));
        Fx.on(asked, found -> {
            if (wanted.equals(serverFor) && found.isPresent()) {
                server = found;
                estimate();
            }
        }, e -> {
            // Senza il permesso resta la formula.
        });
    }

    private static long number(TextField field) {
        return Math.max(0, Long.parseLong(field.getText().strip()));
    }

    private static String mb(long bytes) {
        return String.format("%,.1f MB", bytes / 1_048_576.0);
    }

    private void export() {
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, new FileChooser(), stage);
        if (file == null) {
            return;
        }
        StringBuilder text = new StringBuilder(stage.getTitle()).append('\n');
        for (TextField f : List.of(rows, growth, months, fill, compression, lob)) {
            text.append(f.getAccessibleText()).append(": ").append(f.getText()).append('\n');
        }
        text.append(lengths.getText()).append('\n').append(output.getText()).append('\n');
        String content = text.toString();
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                Files.writeString(file.toPath(), content);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), v -> { }, e -> output.setText(Fx.message(e)));
    }
}
