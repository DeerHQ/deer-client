package deer.client.app.simulation;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ai.LocalModelPane;
import deer.client.app.ui.A11y;
import deer.client.core.ClearSecrets;
import deer.client.simulation.SimulationSettings;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Le impostazioni della simulazione: modello interno o servizio locale, righe
 * per tabella, seme. I file si leggono e si scrivono in sottofondo: i campi
 * si accendono quando i valori salvati sono arrivati.
 */
public final class SimulationDialog {
    private final RadioButton internal = new RadioButton(I18n.t("simulation.settings.internal"));
    private final RadioButton service = new RadioButton(I18n.t("simulation.settings.service"));
    /** Il modello interno: che cosa c'è sul computer, e «Scarica modello» con la sua domanda. */
    private final VBox local;
    private final TextField url = A11y.name(new TextField(), I18n.t("simulation.settings.url"));
    private final TextField model = A11y.name(new TextField(), I18n.t("simulation.settings.model"));
    private final Spinner<Integer> rows = A11y.name(new Spinner<>(1, SimulationSettings.MAX_ROWS, 1),
            I18n.t("simulation.settings.rows"));
    private final TextField seed = A11y.name(new TextField(), I18n.t("simulation.settings.seed"));
    private final GridPane grid = new GridPane(10, 8);
    private final Dialog<ButtonType> dialog = new Dialog<>();
    /** Le impostazioni salvate, null finché non sono lette. */
    private SimulationPrefs saved;

    private SimulationDialog(AppContext app) {
        local = new VBox(new LocalModelPane(app).node());
        local.setMinHeight(Region.USE_PREF_SIZE);
        ToggleGroup source = new ToggleGroup();
        internal.setToggleGroup(source);
        service.setToggleGroup(source);
        dialog.initOwner(Fx.owner());
        dialog.setResizable(true);
        dialog.setTitle(I18n.t("simulation.settings.title"));
        dialog.setHeaderText(I18n.t("simulation.settings.header"));
        model.setPromptText("llama3.2");
        rows.setEditable(true);
        grid.add(internal, 0, 0, 2, 1);
        grid.add(local, 0, 1, 2, 1);
        grid.add(service, 0, 2, 2, 1);
        grid.addRow(3, new Label(I18n.t("simulation.settings.url")), url);
        grid.addRow(4, new Label(I18n.t("simulation.settings.model")), model);
        grid.addRow(5, new Label(I18n.t("simulation.settings.rows")), rows);
        grid.addRow(6, new Label(I18n.t("simulation.settings.seed")), seed);
        url.disableProperty().bind(service.selectedProperty().not());
        model.disableProperty().bind(service.selectedProperty().not());
        local.disableProperty().bind(internal.selectedProperty().not());
        Label help = new Label(I18n.t("simulation.settings.help"));
        help.setWrapText(true);
        help.setMaxWidth(440);
        grid.add(help, 0, 7, 2, 1);
        dialog.getDialogPane().setContent(grid);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        waiting(true);
    }

    private void waiting(boolean on) {
        grid.setDisable(on);
        dialog.getDialogPane().lookupButton(ButtonType.OK).setDisable(on);
    }

    private void arrived(SimulationPrefs p) {
        saved = p;
        url.setText(p.baseUrl());
        model.setText(p.model());
        rows.getValueFactory().setValue(p.rowsPerTable());
        seed.setText(Long.toString(p.seed()));
        (p.internal() ? internal : service).setSelected(true);
        waiting(false);
        (p.internal() ? internal : url).requestFocus();
    }

    /** Mostra la finestra e salva se l'utente conferma. */
    public static void show(AppContext app) {
        SimulationDialog d = new SimulationDialog(app);
        // Se la lettura cade restano i valori predefiniti, come quando il file non c'è.
        Fx.onWhileAlive(CompletableFuture.supplyAsync(() -> SimulationPrefs.load(app), app.background()), d,
                SimulationDialog::arrived, (dialog, e) -> dialog.arrived(SimulationPrefs.defaults()));
        Optional<ButtonType> answer = d.dialog.showAndWait();
        if (d.saved != null && answer.isPresent() && answer.get() == ButtonType.OK) {
            d.save(app);
        } else {
            // Anche senza «OK» il modello può essere stato scaricato o tolto da qui.
            InternalModel.prepare(app, false);
        }
    }

    private void save(AppContext app) {
        if (service.isSelected() && !Simulations.local(url.getText())) {
            Fx.error(I18n.t("simulation.settings.title"),
                    I18n.t("simulation.notLocal", ClearSecrets.hide(url.getText())));
            return;
        }
        long s;
        try {
            s = Long.parseLong(seed.getText().strip());
        } catch (NumberFormatException e) {
            s = saved.seed();
        }
        Fx.on(SimulationPrefs.save(app, new SimulationPrefs(url.getText(), model.getText(), rows.getValue(), s,
                internal.isSelected() ? SimulationPrefs.Source.INTERNAL : SimulationPrefs.Source.SERVICE)),
                done -> InternalModel.prepare(app, false), e -> Fx.error(I18n.t("simulation.settings.title"), e));
    }
}
