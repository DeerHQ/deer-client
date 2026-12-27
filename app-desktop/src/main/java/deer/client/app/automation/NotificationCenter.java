package deer.client.app.automation;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Popup;

/**
 * Il pulsante del centro notifiche nella barra di stato: mostra quanti
 * eventi non sono ancora stati visti e, al clic, l'elenco.
 */
public final class NotificationCenter {
    /** Sotto questa chiave il pulsante della barra di stato tiene il suo ascoltatore, per toglierlo. */
    private static final Object LISTENER = new Object();
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss")
            .withZone(ZoneId.systemDefault());

    private NotificationCenter() {}

    /** Il pulsante, da mettere nella barra di stato. */
    public static Button statusButton() {
        Button button = new Button();
        button.getStyleClass().addAll("notification-button", "flat");
        button.setFocusTraversable(true);
        // Una campanella con il numero delle non lette; il testo resta per i lettori di schermo.
        Label count = new Label();
        count.getStyleClass().add("notification-count");
        count.setMouseTransparent(true);
        javafx.scene.layout.StackPane bell = new javafx.scene.layout.StackPane(
                deer.client.app.ui.Icons.get(deer.client.app.ui.Icon.BELL), count);
        javafx.scene.layout.StackPane.setAlignment(count, javafx.geometry.Pos.TOP_RIGHT);
        javafx.scene.layout.StackPane.setMargin(count, new Insets(-5, -8, 0, 0));
        bell.getStyleClass().add("notification-bell");
        button.setGraphic(bell);
        button.setContentDisplay(javafx.scene.control.ContentDisplay.GRAPHIC_ONLY);
        javafx.scene.control.Tooltip tip = new javafx.scene.control.Tooltip();
        button.setTooltip(tip);
        Runnable refresh = () -> {
            int n = Notifications.unread();
            button.setText(n > 0 ? I18n.t("notify.unread", n) : I18n.t("notify.title"));
            tip.setText(button.getText());
            count.setText(n > 99 ? "99+" : Integer.toString(n));
            count.setVisible(n > 0);
            button.getStyleClass().remove("notification-unread");
            if (n > 0) {
                button.getStyleClass().add("notification-unread");
            }
            button.setAccessibleText(I18n.t("notify.access", n));
        };
        Runnable listener = () -> Fx.later(refresh);
        Notifications.addListener(listener);
        button.getProperties().put(LISTENER, listener);
        refresh.run();
        button.setOnAction(e -> open(button));
        return button;
    }

    /**
     * La finestra del pulsante si chiude: il pulsante smette di ascoltare le
     * notifiche, altrimenti l'elenco statico terrebbe in vita la finestra.
     *
     * @param button un pulsante di {@link #statusButton()}
     */
    public static void dispose(Button button) {
        if (button.getProperties().remove(LISTENER) instanceof Runnable listener) {
            Notifications.removeListener(listener);
        }
    }

    private static void open(Button anchor) {
        ListView<Notifications.Entry> list = A11y.name(new ListView<>(), I18n.t("notify.title"));
        list.getItems().setAll(Notifications.all());
        list.setPlaceholder(new deer.client.app.ui.EmptyState(deer.client.app.ui.Icon.INFO, I18n.t("notify.empty"),
                I18n.t("notify.emptyText")).compact());
        list.setPrefSize(460, 320);
        list.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(Notifications.Entry item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    getStyleClass().removeAll("notify-warning", "notify-error", "notify-ok");
                    return;
                }
                setWrapText(true);
                setPrefWidth(0);
                setText(TIME.format(item.at()) + "  " + item.title() + (item.text().isEmpty() ? "" : "\n"
                        + item.text()));
                getStyleClass().removeAll("notify-warning", "notify-error", "notify-ok");
                switch (item.level()) {
                    case WARNING -> getStyleClass().add("notify-warning");
                    case ERROR -> getStyleClass().add("notify-error");
                    case OK -> getStyleClass().add("notify-ok");
                    default -> { }
                }
            }
        });
        Popup popup = new Popup();
        popup.setAutoHide(true);
        Button clear = new Button(I18n.t("notify.clear"));
        clear.setOnAction(e -> {
            Notifications.clear();
            list.getItems().clear();
        });
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Label head = new Label(I18n.t("notify.title"));
        head.getStyleClass().add("notify-head");
        VBox box = new VBox(8, new HBox(8, head, spacer, clear), list);
        box.setPadding(new Insets(10));
        box.getStyleClass().add("notification-center");
        if (anchor.getScene() != null) {
            box.getStylesheets().addAll(anchor.getScene().getStylesheets());
        }
        AnalysisStyles.apply(box);
        popup.getContent().add(box);
        var p = anchor.localToScreen(0, 0);
        popup.show(anchor, p.getX() - 400, p.getY() - 380);
        Notifications.markRead();
        list.requestFocus();
    }
}
