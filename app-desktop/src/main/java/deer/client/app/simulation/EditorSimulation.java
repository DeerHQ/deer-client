package deer.client.app.simulation;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ai.LocalModelPane;
import deer.client.core.ConnectionProfile;
import java.util.Optional;
import java.util.function.Supplier;
import javafx.beans.InvalidationListener;
import javafx.beans.WeakInvalidationListener;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * La simulazione in una scheda dell'editor: l'interruttore nella
 * barra e il banner sopra l'editor. Lo stato è della connessione, non della
 * scheda: tutte le schede della stessa connessione cambiano insieme.
 */
public final class EditorSimulation {
    private final Supplier<Optional<ConnectionProfile>> profile;
    private final Runnable changed;
    private final ToggleButton toggle = new ToggleButton(I18n.t("simulation.toggle"));
    private final VBox banner;
    private final Label model = new Label();
    /** «Annulla» mentre si aspetta il modello, «Scarica modello» se manca, «Riprova» dopo un errore. */
    private final Button modelAction = new Button();
    private final HBox modelRow = new HBox(10, model, modelAction);
    private final Label count = new Label();
    private final InvalidationListener listener;
    private final InvalidationListener modelListener;

    /**
     * @param profile la connessione della scheda
     * @param changed chiamato quando lo stato cambia, per aggiornare colore e titolo della scheda
     */
    public EditorSimulation(AppContext app, Supplier<Optional<ConnectionProfile>> profile, Runnable changed) {
        this.profile = profile;
        this.changed = changed;
        toggle.getStyleClass().add("simulation-toggle");
        toggle.setTooltip(new Tooltip(I18n.t("simulation.toggle.help")));
        toggle.setOnAction(e -> {
            profile.get().ifPresent(p -> Simulations.set(app, p, toggle.isSelected()));
            refresh();
        });
        Label text = new Label(I18n.t("simulation.banner"));
        text.getStyleClass().add("simulation-banner-text");
        // In un editor stretto va a capo il testo: i pulsanti restano interi.
        text.setWrapText(true);
        text.setMinWidth(0);
        text.setMinHeight(Region.USE_PREF_SIZE);
        count.getStyleClass().add("simulation-banner-count");
        Button reset = new Button(I18n.t("simulation.reset"));
        reset.setOnAction(e -> reset());
        Button settings = new Button(I18n.t("simulation.settings"));
        settings.setOnAction(e -> SimulationDialog.show(app));
        Button off = new Button(I18n.t("simulation.off"));
        off.setOnAction(e -> {
            profile.get().ifPresent(p -> Simulations.set(p, false));
            refresh();
        });
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        for (Button b : java.util.List.of(reset, settings, off)) {
            b.setMinWidth(Region.USE_PREF_SIZE);
        }
        HBox main = new HBox(10, text, count, spacer, reset, settings, off);
        main.setAlignment(Pos.CENTER_LEFT);
        modelRow.setAlignment(Pos.CENTER_LEFT);
        model.setId("simulation-model");
        model.getStyleClass().add("simulation-banner-count");
        model.setWrapText(true);
        model.setMinWidth(0);
        model.setMinHeight(Region.USE_PREF_SIZE);
        modelAction.setId("simulation-model-action");
        modelAction.setMinWidth(Region.USE_PREF_SIZE);
        modelAction.setOnAction(e -> {
            if (InternalModel.state().get().waiting()) {
                InternalModel.cancel();
            } else {
                InternalModel.prepare(app, true);
            }
        });
        banner = new VBox(4, main, modelRow);
        banner.getStyleClass().add("simulation-banner");
        banner.setId("simulation-banner");
        banner.setAccessibleText(I18n.t("simulation.banner"));
        listener = o -> refresh();
        Simulations.changes().addListener(new WeakInvalidationListener(listener));
        modelListener = o -> showModel();
        InternalModel.state().addListener(new WeakInvalidationListener(modelListener));
        LocalModelPane.progressText().addListener(new WeakInvalidationListener(modelListener));
        showModel();
        refresh();
    }

    /** La seconda riga del banner: a che punto è il modello interno, e che cosa si può fare. */
    private void showModel() {
        InternalModel.State s = InternalModel.state().get();
        String progress = LocalModelPane.progressText().getValue();
        String text = switch (s.step()) {
            case NONE -> "";
            case LOOKING -> I18n.t("ai.local.looking");
            case MISSING -> I18n.t("simulation.internal.missing");
            case DOWNLOADING -> progress.isEmpty() ? I18n.t("simulation.internal.downloading") : progress;
            case STARTING -> I18n.t("simulation.internal.starting");
            case READY -> I18n.t("simulation.internal.ready");
            case FAILED -> "✗ " + s.problem();
        };
        model.setText(text);
        modelAction.setText(s.waiting() ? I18n.t("ai.local.cancel") : s.step() == InternalModel.Step.MISSING
                ? I18n.t("ai.local.download") : I18n.t("simulation.internal.retry"));
        boolean action = s.waiting() || s.step() == InternalModel.Step.MISSING
                || s.step() == InternalModel.Step.FAILED;
        modelAction.setVisible(action);
        modelAction.setManaged(action);
        modelRow.setVisible(!text.isEmpty());
        modelRow.setManaged(!text.isEmpty());
    }

    /** L'interruttore, per la barra dell'editor. */
    public ToggleButton toggle() {
        return toggle;
    }

    /** Il banner, visibile solo con la simulazione accesa. */
    public Node banner() {
        return banner;
    }

    /** Vero se la connessione della scheda è in simulazione. */
    public boolean active() {
        return Simulations.isOn(profile.get().orElse(null));
    }

    /** Svuota il mondo simulato della connessione. */
    public void reset() {
        profile.get().ifPresent(p -> Fx.on(Simulations.reset(p), v -> count.setText(""),
                e -> Fx.error(I18n.t("simulation.reset"), e)));
    }

    /** Annulla l'istruzione simulata in corso. */
    public void cancel() {
        profile.get().ifPresent(Simulations::cancel);
    }

    /** Aggiorna interruttore e banner allo stato della connessione. */
    public void refresh() {
        boolean on = active();
        toggle.setSelected(on);
        toggle.setDisable(profile.get().isEmpty());
        banner.setVisible(on);
        banner.setManaged(on);
        if (!on) {
            count.setText("");
        }
        changed.run();
    }

    /** Dopo un'istruzione simulata: quante righe ha il risultato, accanto al banner. */
    public void executed(String summary) {
        count.setText(summary);
    }
}
