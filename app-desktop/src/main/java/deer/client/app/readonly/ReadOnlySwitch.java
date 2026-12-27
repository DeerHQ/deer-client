package deer.client.app.readonly;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.privacy.Presentation;
import deer.client.app.save.WriteBehind;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.core.ReadOnlyMode;
import java.nio.file.Path;
import javafx.beans.property.ReadOnlyBooleanProperty;
import javafx.beans.property.ReadOnlyBooleanWrapper;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * L'interruttore «Solo lettura» nell'interfaccia: il pulsante della barra di
 * stato, la voce del menu e il legame con la modalità presentazione. Lo stato
 * vero è {@link ReadOnlyMode}, che le sessioni, l'amministrazione e le
 * attività consultano prima di scrivere; qui lo si mostra e lo si cambia.
 *
 * <p>Con la presentazione: se la preferenza è accesa, accendere la
 * presentazione accende anche la sola lettura, e spegnerla la rispegne solo
 * se l'aveva accesa lei.
 */
public final class ReadOnlySwitch {
    private static final Logger LOG = LoggerFactory.getLogger(ReadOnlySwitch.class);
    private static final ReadOnlyBooleanWrapper ON = new ReadOnlyBooleanWrapper(false);
    private static boolean installed;
    /** Vero se la sola lettura l'ha accesa la presentazione e nessuno l'ha toccata dopo. */
    private static boolean byPresentation;

    private ReadOnlySwitch() {}

    /**
     * Legge lo stato salvato, fuori dal thread dell'interfaccia e prima che
     * nasca la finestra; se è già letto non fa nulla. Da qui in
     * poi ogni cambiamento vale subito in memoria e il file si scrive fuori dal
     * thread dell'interfaccia, con lo stato più recente.
     */
    public static void preload(Path configDir, WriteBehind writes) {
        if (ReadOnlyMode.opened(configDir)) {
            return;
        }
        ReadOnlyMode.open(configDir, (file, state) -> writes.save(file.file(), state, value -> {
            file.write(value);
            return true;
        }).whenComplete((done, e) -> {
            if (e != null) {
                LOG.warn("{} non scritto: {}", ReadOnlyMode.FILE, Fx.message(e));
            }
        }));
    }

    /**
     * Mostra lo stato di {@link #preload}, letto adesso se manca, e collega la
     * presentazione. Va chiamato una volta, sul thread dell'interfaccia;
     * le chiamate successive non fanno nulla.
     */
    public static synchronized void install(Path configDir, WriteBehind writes) {
        if (installed) {
            return;
        }
        installed = true;
        preload(configDir, writes);
        ON.set(ReadOnlyMode.isOn());
        ReadOnlyMode.addListener(on -> Fx.later(() -> ON.set(on)));
        Presentation.property().addListener((o, a, on) -> presentationChanged(on));
        if (Presentation.isOn()) {
            presentationChanged(true);
            // Accesa all'ultima uscita insieme alla presentazione: si spegne con lei.
            byPresentation = ReadOnlyMode.isOn() && ReadOnlyMode.state().withPresentation();
        }
    }

    /** Vero se l'interruttore è acceso. */
    public static boolean isOn() {
        return ReadOnlyMode.isOn();
    }

    /** Lo stato, per chi deve aggiornarsi: cambia sul thread dell'interfaccia. */
    public static ReadOnlyBooleanProperty property() {
        return ON.getReadOnlyProperty();
    }

    /** Accende o spegne l'interruttore per scelta dell'utente. */
    public static void set(boolean on) {
        byPresentation = false;
        ReadOnlyMode.set(on);
        ON.set(on);
    }

    /** La modalità presentazione è cambiata. */
    static void presentationChanged(boolean presentation) {
        if (!ReadOnlyMode.state().withPresentation()) {
            return;
        }
        if (presentation && !ReadOnlyMode.isOn()) {
            ReadOnlyMode.set(true);
            ON.set(true);
            byPresentation = true;
        } else if (!presentation && byPresentation) {
            byPresentation = false;
            ReadOnlyMode.set(false);
            ON.set(false);
        }
    }

    /**
     * Ascolta lo stato per conto di un controllo, senza tenerlo in vita: lo
     * stato è statico e i controlli sono di una finestra, che si può chiudere.
     * L'ascoltatore vero sta nelle proprietà del controllo e vive quanto lui.
     */
    private static void follow(java.util.Map<Object, Object> owner,
            javafx.beans.value.ChangeListener<Boolean> listener) {
        owner.put(ReadOnlySwitch.class, listener);
        ON.addListener(new javafx.beans.value.WeakChangeListener<>(listener));
    }

    /** Il pulsante della barra di stato, sempre allineato allo stato. */
    public static ToggleButton statusButton() {
        ToggleButton b = new ToggleButton(I18n.t("readonly.status"));
        Icons.with(b, Icon.LOCK);
        b.setFocusTraversable(false);
        b.getStyleClass().addAll("status-toggle", "read-only-toggle");
        b.setAccessibleText(I18n.t("readonly.menu"));
        Tooltip tip = new Tooltip();
        b.setTooltip(tip);
        Runnable sync = () -> {
            b.setSelected(ON.get());
            tip.setText(I18n.t(ON.get() ? "readonly.tooltipOn" : "readonly.tooltipOff"));
            b.setAccessibleHelp(tip.getText());
        };
        sync.run();
        follow(b.getProperties(), (o, a, on) -> sync.run());
        b.setOnAction(e -> {
            set(b.isSelected());
            sync.run();
        });
        return b;
    }

    /** La voce del menu, sempre allineata allo stato. */
    public static CheckMenuItem menuItem() {
        CheckMenuItem item = new CheckMenuItem(I18n.t("readonly.menu"));
        item.setSelected(ON.get());
        follow(item.getProperties(), (o, a, on) -> item.setSelected(on));
        item.setOnAction(e -> set(item.isSelected()));
        return item;
    }

    /** La voce del menu che lega la sola lettura alla presentazione. */
    public static CheckMenuItem withPresentationItem() {
        CheckMenuItem item = new CheckMenuItem(I18n.t("readonly.withPresentation"));
        item.setSelected(ReadOnlyMode.state().withPresentation());
        item.setOnAction(e -> {
            ReadOnlyMode.setWithPresentation(item.isSelected());
            if (item.isSelected() && Presentation.isOn()) {
                presentationChanged(true);
            }
        });
        return item;
    }
}
