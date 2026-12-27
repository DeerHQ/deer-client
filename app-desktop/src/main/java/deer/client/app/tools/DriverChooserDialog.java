package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.PluginNames;
import deer.client.db.DatabasePlugin;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.layout.VBox;

/**
 * Chiede quale driver usare quando più plugin riconoscono la stessa
 * connessione: un URL incollato, una connessione importata, un database
 * trovato sul computer. Con un solo candidato non chiede niente.
 */
public final class DriverChooserDialog {
    private DriverChooserDialog() {}

    /**
     * Il plugin scelto.
     *
     * @param app il contesto dell'applicazione
     * @param context che cosa si sta aprendo, mostrato nella domanda (un nome, un URL senza segreti)
     * @param candidates i plugin possibili
     * @return il plugin, vuoto se non ce n'è o se l'utente annulla
     */
    public static Optional<DatabasePlugin> choose(AppContext app, String context, List<DatabasePlugin> candidates) {
        Optional<DatabasePlugin> obvious = withoutAsking(candidates);
        List<DatabasePlugin> list = ordered(candidates);
        if (obvious.isPresent() || list.isEmpty()) {
            return obvious;
        }
        Dialog<DatabasePlugin> dialog = build(context, list);
        return dialog.showAndWait();
    }

    /**
     * La finestra della domanda, senza mostrarla: il risultato è il plugin
     * selezionato con «OK».
     */
    public static Dialog<DatabasePlugin> build(String context, List<DatabasePlugin> candidates) {
        List<DatabasePlugin> list = ordered(candidates);
        ListView<DatabasePlugin> view = new ListView<>();
        view.getItems().setAll(list);
        view.setCellFactory(v -> new ListCell<>() {
            @Override
            protected void updateItem(DatabasePlugin item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : PluginNames.of(item));
            }
        });
        view.setPrefHeight(Math.min(10, Math.max(3, list.size())) * 28.0);
        view.setAccessibleText(I18n.t("conn.driverChooser.list"));
        if (!list.isEmpty()) {
            view.getSelectionModel().selectFirst();
        }
        Dialog<DatabasePlugin> dialog = new Dialog<>();
        if (Fx.owner() != null) {
            dialog.initOwner(Fx.owner());
        }
        dialog.setTitle(I18n.t("conn.driverChooser.title"));
        dialog.setHeaderText(I18n.t("conn.driverChooser.header", context == null ? "" : context));
        dialog.getDialogPane().setContent(new VBox(8, new Label(I18n.t("conn.driverChooser.hint")), view));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.setResultConverter(b -> b == ButtonType.OK ? view.getSelectionModel().getSelectedItem() : null);
        view.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2 && view.getSelectionModel().getSelectedItem() != null) {
                dialog.setResult(view.getSelectionModel().getSelectedItem());
                dialog.close();
            }
        });
        return dialog;
    }

    /** La scelta che non richiede domande: l'unico candidato; vuoto se zero o più d'uno. */
    public static Optional<DatabasePlugin> withoutAsking(List<DatabasePlugin> candidates) {
        List<DatabasePlugin> list = ordered(candidates);
        return list.size() == 1 ? Optional.of(list.getFirst()) : Optional.empty();
    }

    /** I candidati senza doppioni, in ordine di nome. */
    public static List<DatabasePlugin> ordered(List<DatabasePlugin> candidates) {
        if (candidates == null) {
            return List.of();
        }
        List<DatabasePlugin> list = new ArrayList<>(new LinkedHashSet<>(candidates));
        list.removeIf(java.util.Objects::isNull);
        list.sort(Comparator.comparing(PluginNames::of, String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(list);
    }
}
