package deer.client.app.editor;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.ScriptEncoding;
import deer.client.app.shell.ScriptFiles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javafx.beans.value.ChangeListener;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ChoiceDialog;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;

/** Nella barra di stato: codifica e fine riga dello script davanti, e come cambiarli. */
public final class EncodingStatus extends MenuButton {
    private SqlEditorTab tab;
    private final ChangeListener<String> onTitle = (o, a, b) -> refresh();

    public EncodingStatus() {
        setId("status-encoding");
        getStyleClass().add("status-toggle");
        setAccessibleHelp(I18n.t("encoding.help"));
        managedProperty().bind(visibleProperty());
        show((Tab) null);
    }

    public void show(Tab front) {
        if (tab != null) {
            tab.textProperty().removeListener(onTitle);
        }
        tab = front instanceof SqlEditorTab e ? e : null;
        if (tab != null) {
            tab.textProperty().addListener(onTitle);
        }
        refresh();
    }

    private void refresh() {
        setVisible(tab != null);
        if (tab == null) {
            return;
        }
        String end = tab.lineEnding();
        setText(ScriptEncoding.known(tab.file()).label() + " · " + endName(end));
        Menu reopen = new Menu(I18n.t("encoding.reopen"));
        Menu save = new Menu(I18n.t("encoding.saveWith"));
        for (ScriptEncoding encoding : ScriptEncoding.choices()) {
            reopen.getItems().add(item(encoding.label(), () -> reopen(tab, encoding)));
            save.getItems().add(item(encoding.label(), () -> saveWith(tab, encoding)));
        }
        reopen.setDisable(tab.file() == null);
        save.setDisable(tab.file() == null);
        Menu ends = new Menu(I18n.t("encoding.lineEnding"));
        for (String e : List.of("\n", "\r\n", "\r")) {
            ends.getItems().add(item(endName(e), () -> {
                tab.setLineEnding(e);
                refresh();
            }));
        }
        getItems().setAll(reopen, save, ends);
    }

    private static String endName(String end) {
        return switch (end) {
            case "\n" -> "LF";
            case "\r\n" -> "CRLF";
            case "\r" -> "CR";
            default -> I18n.t("encoding.mixed");
        };
    }

    private static MenuItem item(String text, Runnable action) {
        MenuItem item = new MenuItem(text);
        item.setMnemonicParsing(false);
        item.setOnAction(e -> action.run());
        return item;
    }

    private void reopen(SqlEditorTab target, ScriptEncoding encoding) {
        if (target.hasUnsavedText() && new Alert(Alert.AlertType.CONFIRMATION, I18n.t("encoding.discard"))
                .showAndWait().filter(ButtonType.OK::equals).isEmpty()) {
            return;
        }
        Path file = target.file();
        Fx.on(ScriptFiles.submit(Thread::startVirtualThread, () -> encoding.decode(Files.readAllBytes(file))),
                text -> {
                    ScriptEncoding.choose(file, encoding);
                    target.replaceFromFile(text);
                    refresh();
                }, e -> Fx.error(I18n.t("encoding.reopen"), e));
    }

    private void saveWith(SqlEditorTab target, ScriptEncoding encoding) {
        ScriptEncoding before = ScriptEncoding.known(target.file());
        String text = target.text();
        try {
            encoding.encode(text);
        } catch (java.io.IOException e) {
            ScriptEncoding.choose(target.file(), before);
            Fx.error(I18n.t("encoding.saveWith"), e);
            return;
        }
        ScriptEncoding.choose(target.file(), encoding);
        target.rewrite();
        refresh();
    }

    /** Dopo l'apertura di un file dalla codifica dubbia: si chiede, con un'anteprima. */
    public static void askIfDoubtful(SqlEditorTab target) {
        Path file = target.file();
        if (file == null || !ScriptEncoding.doubtful(file)) {
            return;
        }
        Fx.on(ScriptFiles.submit(Thread::startVirtualThread, () -> {
            byte[] content = Files.readAllBytes(file);
            List<String> labels = new java.util.ArrayList<>();
            for (ScriptEncoding encoding : ScriptEncoding.choices()) {
                try {
                    String text = encoding.decode(content);
                    int at = 0;
                    while (at < text.length() && text.charAt(at) < 128) {
                        at++;
                    }
                    int from = Math.max(0, Math.min(at, text.length() - 1) - 30);
                    labels.add(encoding.label() + " · " + text.substring(from, Math.min(text.length(), from + 70))
                            .replaceAll("\\s+", " "));
                } catch (java.io.IOException e) {
                    // Il file non è in questa codifica: non la si propone.
                }
            }
            return labels;
        }), labels -> {
            String likely = ScriptEncoding.known(file).label() + " · ";
            ChoiceDialog<String> choice = new ChoiceDialog<>(
                    labels.stream().filter(l -> l.startsWith(likely)).findFirst().orElse(labels.getFirst()), labels);
            choice.initOwner(Fx.owner());
            choice.setTitle(I18n.t("encoding.reopen"));
            choice.setHeaderText(I18n.t("encoding.ask", file.getFileName()));
            choice.showAndWait().ifPresent(label -> {
                ScriptEncoding encoding = ScriptEncoding.named(label.substring(0, label.indexOf(" · ")));
                Fx.on(ScriptFiles.submit(Thread::startVirtualThread,
                        () -> encoding.decode(Files.readAllBytes(file))), text -> {
                            ScriptEncoding.choose(file, encoding);
                            if (!target.hasUnsavedText()) {
                                target.replaceFromFile(text);
                            }
                        }, e -> Fx.error(I18n.t("encoding.reopen"), e));
            });
        }, e -> Fx.error(I18n.t("encoding.reopen"), e));
    }
}
