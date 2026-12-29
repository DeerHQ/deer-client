package deer.client.app;

import deer.client.app.editor.ResultsView;
import deer.client.app.ui.A11y;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.TextArea;
import javafx.scene.layout.Region;
import javafx.stage.Stage;
import javafx.stage.Window;

/**
 * La domanda di chi chiude schede con modifiche: «Salva», «Non salvare» o «Annulla», una sola anche per
 * più schede.
 */
public final class UnsavedTabs {
    /** Una scheda che può avere modifiche da salvare prima di chiudersi. */
    public interface Item {
        /** Il nome nella domanda. */
        String closingName();

        /** Vero se chiudendola adesso si perderebbero modifiche. */
        boolean asksBeforeClosing();

        /** Salva; falso se l'utente rinuncia o la scrittura non riesce: la scheda resta aperta. */
        boolean saveBeforeClosing();
    }

    /** Le modifiche in una griglia che si sta per chiudere. */
    public record GridEdits(String closingName, ResultsView grid, Window owner) implements Item {
        @Override
        public boolean asksBeforeClosing() {
            return grid.hasChanges();
        }

        @Override
        public boolean saveBeforeClosing() {
            return written(owner, grid.saveChanges(), closingName);
        }
    }

    private UnsavedTabs() {}

    /** Chiede delle modifiche alle griglie o avvisa che c'è un salvataggio in corso. */
    public static boolean confirmGrids(Stream<GridEdits> grids) {
        List<GridEdits> open = grids.toList();
        if (open.stream().anyMatch(edits -> edits.grid().isSaving())) {
            Fx.info(I18n.t("data.savingTitle"), I18n.t("data.savingText"));
            return false;
        }
        return confirm(open.stream().filter(GridEdits::asksBeforeClosing).toList());
    }

    /**
     * Chiede che cosa fare delle modifiche e, con «Salva», le scrive.
     *
     * @param tabs schede per cui {@link Item#asksBeforeClosing()} è vero; senza schede non chiede
     * @return falso se le schede devono restare aperte
     */
    public static boolean confirm(List<? extends Item> tabs) {
        if (tabs.isEmpty()) {
            return true;
        }
        // L'ordine dei pulsanti lo decide il sistema, da ButtonData.
        ButtonType save = new ButtonType(I18n.t("editor.unsaved.save"), ButtonBar.ButtonData.YES);
        ButtonType discard = new ButtonType(I18n.t("editor.unsaved.discard"), ButtonBar.ButtonData.NO);
        String names = tabs.stream().map(Item::closingName).collect(Collectors.joining("\n"));
        String text = I18n.t(tabs.size() == 1 ? "editor.unsaved.text" : "editor.unsaved.several", names);
        Alert alert = new Alert(Alert.AlertType.CONFIRMATION, text, save, discard, ButtonType.CANCEL);
        alert.initOwner(Fx.owner());
        alert.setTitle(I18n.t("editor.unsaved.title"));
        alert.setHeaderText(I18n.t("editor.unsaved.title"));
        if (tabs.size() > 1) {
            // Un elenco lungo scorre, invece di uscire dallo schermo.
            TextArea list = A11y.name(new TextArea(text), I18n.t("editor.unsaved.title"));
            list.setEditable(false);
            list.setPrefRowCount(Math.min(12, tabs.size() + 2));
            list.setMinHeight(Region.USE_PREF_SIZE);
            alert.getDialogPane().setContent(list);
        }
        Optional<ButtonType> answer = alert.showAndWait();
        if (answer.filter(discard::equals).isPresent()) {
            return true;
        }
        if (answer.filter(save::equals).isEmpty()) {
            return false;
        }
        for (Item tab : tabs) {
            if (!tab.saveBeforeClosing()) {
                return false;
            }
        }
        // Una scheda modificata di nuovo mentre si salvavano le altre resta aperta.
        return tabs.stream().noneMatch(Item::asksBeforeClosing);
    }

    /**
     * Aspetta il salvataggio di una scheda che si sta chiudendo, senza fermare il thread JavaFX.
     *
     * @param window la finestra della scheda, o {@code null}
     * @return vero se il file è stato scritto; falso anche se l'utente annulla l'attesa
     */
    public static boolean written(Window window, CompletableFuture<Boolean> done, String name) {
        Window shown = window != null ? window : Fx.owner();
        return shown instanceof Stage stage
                && PatientWait.until(stage, done, I18n.t("editor.unsaved.title"), I18n.t("editor.unsaved.saving", name))
                && done.getNow(false);
    }
}
