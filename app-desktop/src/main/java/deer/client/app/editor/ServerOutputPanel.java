package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.app.sqleditor.ServerOutputLog;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.db.ServerMessage;
import java.time.LocalTime;
import java.util.List;
import javafx.application.Platform;
import javafx.beans.property.BooleanProperty;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToolBar;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

/**
 * Il pannello «Output del server» dell'editor: l'output delle procedure, le
 * notifiche e gli avvisi SQL di ogni istruzione, con l'ora d'arrivo.
 * Pulisci, copia e un interruttore che accende o spegne la raccolta per
 * questo editor.
 */
public final class ServerOutputPanel extends BorderPane {
    private final ServerOutputLog log = new ServerOutputLog();
    private final ListView<ServerOutputLog.Line> list = A11y.name(new ListView<>(),
            I18n.t("exec.serverOutput.list"));
    private final ToggleButton enabled = new ToggleButton(I18n.t("exec.serverOutput.enabled"));
    private final Label count = new Label();

    ServerOutputPanel(BooleanProperty collect) {
        getStyleClass().add("server-output");
        ExecutionStyles.apply(this);
        list.getStyleClass().add("server-output-list");
        list.setPlaceholder(new Label(I18n.t("exec.serverOutput.empty")));
        list.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(ServerOutputLog.Line line, boolean empty) {
                super.updateItem(line, empty);
                getStyleClass().removeAll("server-notice", "server-warning");
                if (empty || line == null) {
                    setText(null);
                    return;
                }
                setText(line.format());
                switch (line.kind()) {
                    case NOTICE -> getStyleClass().add("server-notice");
                    case WARNING -> getStyleClass().add("server-warning");
                    case OUTPUT -> { }
                }
            }
        });
        enabled.selectedProperty().bindBidirectional(collect);
        Icons.with(enabled, Icon.CHECK);
        Button clear = Icons.with(new Button(I18n.t("exec.serverOutput.clear")), Icon.TRASH);
        clear.setOnAction(e -> clear());
        Button copy = Icons.with(new Button(I18n.t("exec.serverOutput.copy")), Icon.COPY);
        copy.setOnAction(e -> {
            ClipboardContent content = new ClipboardContent();
            content.putString(log.copyText());
            Clipboard.getSystemClipboard().setContent(content);
        });
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        ToolBar bar = new ToolBar(enabled, clear, copy, spacer, count);
        setTop(bar);
        setCenter(list);
        updateCount();
    }

    /**
     * Aggiunge i messaggi di un'istruzione, da qualunque thread.
     *
     * @param messages i messaggi
     */
    public void append(List<ServerMessage> messages) {
        if (messages.isEmpty()) {
            return;
        }
        LocalTime now = LocalTime.now();
        Runnable add = () -> {
            log.add(now, messages);
            list.getItems().setAll(log.lines());
            list.scrollTo(list.getItems().size() - 1);
            updateCount();
        };
        if (Platform.isFxApplicationThread()) {
            add.run();
        } else {
            Platform.runLater(add);
        }
    }

    /** Toglie tutte le righe. */
    public void clear() {
        log.clear();
        list.getItems().clear();
        updateCount();
    }

    /** @return le righe mostrate */
    public List<ServerOutputLog.Line> lines() {
        return log.lines();
    }

    /** @return il testo che «Copia» mette negli appunti */
    public String text() {
        return log.copyText();
    }

    private void updateCount() {
        count.setText(I18n.t("exec.serverOutput.count", log.lines().size()));
    }
}
