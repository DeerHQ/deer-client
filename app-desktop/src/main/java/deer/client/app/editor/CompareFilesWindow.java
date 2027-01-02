package deer.client.app.editor;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.shell.ScriptEncoding;
import deer.client.app.shell.ScriptFiles;
import deer.client.app.ui.A11y;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.diff.LineDiff;
import deer.client.sqltools.diff.SqlNormalizer;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Stream;
import deer.client.app.ui.PlainCodeArea;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.SplitPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import org.fxmisc.flowless.VirtualizedScrollPane;
import org.fxmisc.richtext.CodeArea;
import org.fxmisc.richtext.LineNumberFactory;

/** Confrontare e unire due file di script, o due cartelle. */
public final class CompareFilesWindow {
    private static final long MAX_BYTES = 2_000_000;

    private static final class Side {
        final CodeArea area = new PlainCodeArea();
        Path file;
        String stamp = "";
        LineEndings endings;
        String loaded = "";
    }

    private final Side left = new Side();
    private final Side right = new Side();
    private final CheckBox spaces = new CheckBox(I18n.t("filediff.ignoreSpaces"));
    private final CheckBox letterCase = new CheckBox(I18n.t("filediff.ignoreCase"));
    private final CheckBox comments = new CheckBox(I18n.t("filediff.ignoreComments"));
    private final Label summary = new Label();
    private LineDiff.Result result;
    private int current = -1;
    private Stage stage;

    public static void chooseFiles() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(I18n.t("filediff.first"));
        File a = FileDialogs.open(FileDialogs.Kind.SCRIPT, chooser, Fx.mainWindow());
        if (a == null) {
            return;
        }
        chooser.setTitle(I18n.t("filediff.second"));
        File b = FileDialogs.open(FileDialogs.Kind.SCRIPT, chooser, Fx.mainWindow());
        if (b != null) {
            new CompareFilesWindow().open(a.toPath(), b.toPath());
        }
    }

    /** Due testi incollati, senza file: niente da salvare oltre al rapporto. */
    public static void chooseTexts() {
        new CompareFilesWindow().open(null, null);
    }

    public static void chooseFolders() {
        DirectoryChooser chooser = new DirectoryChooser();
        chooser.setTitle(I18n.t("filediff.first"));
        File a = FileDialogs.directory(FileDialogs.Kind.SCRIPT, chooser, Fx.mainWindow());
        if (a == null) {
            return;
        }
        chooser.setTitle(I18n.t("filediff.second"));
        File b = FileDialogs.directory(FileDialogs.Kind.SCRIPT, chooser, Fx.mainWindow());
        if (b != null) {
            folders(a.toPath(), b.toPath());
        }
    }

    private record Entry(String name, String state) {
        @Override
        public String toString() {
            return state + " · " + name;
        }
    }

    private static TreeSet<String> names(Path folder) throws IOException {
        try (Stream<Path> files = Files.walk(folder)) {
            TreeSet<String> out = new TreeSet<>();
            files.filter(Files::isRegularFile).forEach(f -> out.add(folder.relativize(f).toString()));
            return out;
        }
    }

    private static void folders(Path a, Path b) {
        Fx.on(ScriptFiles.submit(Thread::startVirtualThread, () -> {
            TreeSet<String> inA = names(a);
            TreeSet<String> inB = names(b);
            TreeSet<String> all = new TreeSet<>(inA);
            all.addAll(inB);
            List<Entry> out = new ArrayList<>();
            for (String name : all) {
                String state = !inB.contains(name) ? "filediff.onlyFirst" : !inA.contains(name) ? "filediff.onlySecond"
                        : Files.mismatch(a.resolve(name), b.resolve(name)) < 0 ? "filediff.equal" : "filediff.different";
                out.add(new Entry(name, state));
            }
            return out;
        }), entries -> {
            ListView<Entry> list = new ListView<>();
            A11y.name(list, I18n.t("filediff.title"));
            list.setCellFactory(v -> new ListCell<>() {
                @Override
                protected void updateItem(Entry e, boolean empty) {
                    super.updateItem(e, empty);
                    setText(empty || e == null ? null : I18n.t(e.state()) + " · " + e.name());
                }
            });
            CheckBox onlyDifferent = new CheckBox(I18n.t("filediff.onlyDifferences"));
            Runnable fill = () -> list.getItems().setAll(entries.stream()
                    .filter(e -> !onlyDifferent.isSelected() || !e.state().equals("filediff.equal")).toList());
            onlyDifferent.setOnAction(e -> fill.run());
            fill.run();
            Runnable openSelected = () -> {
                Entry e = list.getSelectionModel().getSelectedItem();
                if (e != null && (e.state().equals("filediff.different") || e.state().equals("filediff.equal"))) {
                    new CompareFilesWindow().open(a.resolve(e.name()), b.resolve(e.name()));
                }
            };
            list.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2) {
                    openSelected.run();
                }
            });
            list.setOnKeyPressed(e -> {
                if (e.getCode() == javafx.scene.input.KeyCode.ENTER) {
                    openSelected.run();
                }
            });
            Button report = new Button(I18n.t("filediff.report"));
            report.setOnAction(e -> {
                FileChooser chooser = new FileChooser();
                chooser.setInitialFileName("differenze.txt");
                File target = FileDialogs.save(FileDialogs.Kind.SCRIPT, chooser, list.getScene().getWindow());
                if (target == null) {
                    return;
                }
                String text = a + "\n" + b + "\n\n" + String.join("\n",
                        list.getItems().stream().map(x -> I18n.t(x.state()) + "\t" + x.name()).toList()) + "\n";
                Fx.on(ScriptFiles.submit(Thread::startVirtualThread, () -> Files.writeString(target.toPath(), text)),
                        x -> { }, x -> Fx.error(I18n.t("filediff.report"), x));
            });
            BorderPane root = new BorderPane(list);
            root.setTop(new FlowPane(8, 4, onlyDifferent, report));
            WritingWindows.open(I18n.t("filediff.title"), root, 700, 500);
        }, e -> Fx.error(I18n.t("filediff.title"), e));
    }

    private void open(Path a, Path b) {
        left.file = a;
        right.file = b;
        for (Side side : List.of(left, right)) {
            A11y.name(side.area, side.file != null ? side.file.toString()
                    : I18n.t(side == left ? "filediff.first" : "filediff.second"));
            side.area.getStyleClass().addAll("sql-editor", "sql-diff");
            side.area.setParagraphGraphicFactory(LineNumberFactory.get(side.area));
        }
        Button next = button("filediff.next", this::next);
        Button toRight = button("filediff.toRight", () -> copy(true));
        Button toLeft = button("filediff.toLeft", () -> copy(false));
        Button again = button("filediff.again", this::compare);
        Button saveLeft = button("filediff.saveLeft", () -> save(left));
        Button saveRight = button("filediff.saveRight", () -> save(right));
        for (CheckBox box : List.of(spaces, letterCase, comments)) {
            box.setOnAction(e -> compare());
        }
        BorderPane root = new BorderPane(new SplitPane(new VirtualizedScrollPane<>(left.area),
                new VirtualizedScrollPane<>(right.area)));
        FlowPane bar = new FlowPane(8, 4, spaces, letterCase, comments, next, toRight, toLeft, again);
        if (a != null) {
            bar.getChildren().addAll(saveLeft, saveRight);
        }
        bar.getChildren().add(button("filediff.report", this::report));
        root.setTop(bar);
        root.setBottom(summary);
        stage = WritingWindows.open(I18n.t("filediff.title"), root, 1100, 700);
        stage.setOnCloseRequest(e -> {
            boolean changed = a != null
                    && List.of(left, right).stream().anyMatch(s -> !s.area.getText().equals(s.loaded));
            if (changed && new Alert(Alert.AlertType.CONFIRMATION, I18n.t("filediff.discard")).showAndWait()
                    .filter(ButtonType.OK::equals).isEmpty()) {
                e.consume();
            }
        });
        if (a != null) {
            load(left);
            load(right);
        }
    }

    /** Il rapporto delle differenze di ciò che si vede adesso, con le stesse opzioni. */
    private void report() {
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName("differenze.txt");
        File target = FileDialogs.save(FileDialogs.Kind.SCRIPT, chooser, stage);
        if (target == null) {
            return;
        }
        String a = left.area.getText();
        String b = right.area.getText();
        String names = (left.file == null ? I18n.t("filediff.first") : left.file.toString()) + "\n"
                + (right.file == null ? I18n.t("filediff.second") : right.file.toString()) + "\n\n";
        var ignore = new SqlNormalizer.Ignore(spaces.isSelected(), letterCase.isSelected(), comments.isSelected());
        Fx.on(ScriptFiles.submit(Thread::startVirtualThread, () -> Files.writeString(target.toPath(),
                names + rows(SqlNormalizer.compare(a, b, SqlFlavor.STANDARD, ignore)))),
                x -> summary.setText(I18n.t("filediff.saved", target.getName())),
                e -> Fx.error(I18n.t("filediff.report"), e));
    }

    /** Le righe diverse, con il numero: «-» del primo testo, «+» del secondo. */
    static String rows(LineDiff.Result found) {
        StringBuilder out = new StringBuilder();
        for (LineDiff.Row row : found.rows()) {
            if (row.kind() == LineDiff.Kind.EQUAL) {
                continue;
            }
            if (row.leftLine() >= 0) {
                out.append("- ").append(row.leftLine() + 1).append(": ").append(row.left()).append('\n');
            }
            if (row.rightLine() >= 0) {
                out.append("+ ").append(row.rightLine() + 1).append(": ").append(row.right()).append('\n');
            }
        }
        return out.toString();
    }

    private static Button button(String key, Runnable action) {
        Button button = new Button(I18n.t(key));
        button.setOnAction(e -> action.run());
        return button;
    }

    private record Loaded(String text, String stamp) {}

    private void load(Side side) {
        Fx.on(ScriptFiles.submit(Thread::startVirtualThread, () -> {
            if (Files.size(side.file) > MAX_BYTES) {
                throw new IOException(I18n.t("filediff.tooLarge", side.file.getFileName(), MAX_BYTES / 1_000_000));
            }
            String text = ScriptFiles.read(side.file);
            return new Loaded(text, FileStamp.of(text));
        }), loaded -> {
            side.endings = LineEndings.of(loaded.text());
            side.stamp = loaded.stamp();
            side.area.replaceText(loaded.text().replaceAll("\r\n|\r", "\n"));
            side.area.getUndoManager().forgetHistory();
            side.loaded = side.area.getText();
            compare();
        }, e -> summary.setText(Fx.message(e)));
    }

    private void compare() {
        String a = left.area.getText();
        String b = right.area.getText();
        var ignore = new SqlNormalizer.Ignore(spaces.isSelected(), letterCase.isSelected(), comments.isSelected());
        Fx.on(ScriptFiles.submit(Thread::startVirtualThread,
                () -> SqlNormalizer.compare(a, b, SqlFlavor.STANDARD, ignore)), found -> {
            // Il testo cambiato nel frattempo: vale il confronto chiesto dopo.
            if (!a.equals(left.area.getText()) || !b.equals(right.area.getText())) {
                return;
            }
            result = found;
            current = -1;
            mark(left);
            mark(right);
            summary.setText(found.same() ? I18n.t("filediff.same")
                    : I18n.t("filediff.summary", found.deleted(), found.inserted()));
        }, e -> summary.setText(Fx.message(e)));
    }

    private void mark(Side side) {
        for (int i = 0; i < side.area.getParagraphs().size(); i++) {
            side.area.setParagraphStyle(i, List.of());
        }
        side.area.clearStyle(0, side.area.getLength());
        for (LineDiff.Row row : result.rows()) {
            int line = side == left ? row.leftLine() : row.rightLine();
            if (row.kind() == LineDiff.Kind.EQUAL || line < 0 || line >= side.area.getParagraphs().size()) {
                continue;
            }
            side.area.setParagraphStyle(line, List.of("diff-" + row.kind().name().toLowerCase(java.util.Locale.ROOT)));
            if (row.kind() == LineDiff.Kind.CHANGED) {
                words(side, line, row);
            }
        }
    }

    /** Dentro una riga cambiata, sottolinea le parole che l'altra non ha. */
    private void words(Side side, int line, LineDiff.Row row) {
        String split = "(?<=\\W)|(?=\\W)";
        String[] a = row.left().split(split);
        String[] b = row.right().split(split);
        var diff = LineDiff.compare(List.of(a), List.of(b));
        String[] mine = side == left ? a : b;
        int at = 0;
        int next = 0;
        for (LineDiff.Row word : diff.rows()) {
            int index = side == left ? word.leftLine() : word.rightLine();
            if (index < 0) {
                continue;
            }
            while (next < index) {
                at += mine[next++].length();
            }
            if (word.kind() != LineDiff.Kind.EQUAL && at + mine[index].length() <= side.area.getParagraphLength(line)) {
                side.area.setStyle(line, at, at + mine[index].length(), List.of("diff-word"));
            }
        }
    }

    /** Le righe di fila diverse a partire da quella data. */
    private int[] block(int from) {
        int end = from;
        while (end < result.rows().size() && result.rows().get(end).kind() != LineDiff.Kind.EQUAL) {
            end++;
        }
        return new int[] {from, end};
    }

    private void next() {
        if (result == null || result.same()) {
            return;
        }
        int rows = result.rows().size();
        int at = current < 0 ? 0 : block(current)[1];
        for (int i = 0; i < rows; i++) {
            int r = (at + i) % rows;
            if (result.rows().get(r).kind() != LineDiff.Kind.EQUAL) {
                current = r;
                break;
            }
        }
        show(left, true);
        show(right, false);
    }

    private void show(Side side, boolean first) {
        for (int i = current; i >= 0; i--) {
            LineDiff.Row row = result.rows().get(i);
            int line = first ? row.leftLine() : row.rightLine();
            if (line >= 0) {
                side.area.showParagraphAtTop(Math.max(0, line - 3));
                side.area.moveTo(line, 0);
                return;
            }
        }
    }

    private void copy(boolean toRight) {
        if (result == null || result.same()) {
            return;
        }
        if (current < 0) {
            next();
        }
        int[] block = block(current);
        Side source = toRight ? left : right;
        Side target = toRight ? right : left;
        List<String> lines = new ArrayList<>();
        int first = -1;
        int count = 0;
        for (int i = block[0]; i < block[1]; i++) {
            LineDiff.Row row = result.rows().get(i);
            int from = toRight ? row.leftLine() : row.rightLine();
            int to = toRight ? row.rightLine() : row.leftLine();
            if (from >= 0) {
                lines.add(source.area.getParagraph(from).getText());
            }
            if (to >= 0) {
                first = first < 0 ? to : first;
                count++;
            }
        }
        for (int i = block[0] - 1; first < 0 && i >= 0; i--) {
            int to = toRight ? result.rows().get(i).rightLine() : result.rows().get(i).leftLine();
            first = to < 0 ? first : to + 1;
        }
        List<String> text = new ArrayList<>(List.of(target.area.getText().split("\n", -1)));
        int at = Math.min(Math.max(0, first), text.size());
        text.subList(at, Math.min(at + count, text.size())).clear();
        text.addAll(at, lines);
        String changed = String.join("\n", text);
        String old = target.area.getText();
        int head = 0;
        while (head < Math.min(old.length(), changed.length()) && old.charAt(head) == changed.charAt(head)) {
            head++;
        }
        int tail = 0;
        while (tail < Math.min(old.length(), changed.length()) - head
                && old.charAt(old.length() - 1 - tail) == changed.charAt(changed.length() - 1 - tail)) {
            tail++;
        }
        // Solo la parte cambiata: «Annulla» la riporta com'era.
        target.area.replaceText(head, old.length() - tail, changed.substring(head, changed.length() - tail));
        compare();
    }

    private void save(Side side) {
        String shown = side.area.getText();
        String written = side.endings == null ? shown : side.endings.restore(shown);
        String expected = side.stamp;
        Fx.on(ScriptFiles.submit(Thread::startVirtualThread, () -> {
            FileStamp.Found found = FileStamp.read(side.file);
            return found != null && found.matches(expected);
        }), unchanged -> {
            if (!unchanged && new Alert(Alert.AlertType.CONFIRMATION,
                    I18n.t("filediff.overwrite", side.file.getFileName())).showAndWait()
                    .filter(ButtonType.OK::equals).isEmpty()) {
                return;
            }
            Fx.on(ScriptFiles.submit(Thread::startVirtualThread, () -> {
                byte[] bytes = ScriptEncoding.forWrite(side.file).encode(written);
                return Files.write(side.file, bytes);
            }), x -> {
                side.stamp = FileStamp.of(written);
                side.loaded = shown;
                summary.setText(I18n.t("filediff.saved", side.file.getFileName()));
            }, e -> Fx.error(I18n.t("filediff.title"), e));
        }, e -> Fx.error(I18n.t("filediff.title"), e));
    }
}
