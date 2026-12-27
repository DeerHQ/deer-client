package deer.client.app.editor;

import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;

/**
 * Le scelte di esecuzione di un editor SQL, che valgono finché l'editor è
 * aperto: output del server, continuare dopo un errore, disposizione dei
 * risultati e modalità prova.
 */
public final class EditorRunOptions {
    private final BooleanProperty serverOutput = new SimpleBooleanProperty(true);
    private final BooleanProperty continueOnError = new SimpleBooleanProperty(false);
    private final BooleanProperty sideBySide = new SimpleBooleanProperty(false);
    private final BooleanProperty stacked = new SimpleBooleanProperty(false);
    private final BooleanProperty dryRunMode = new SimpleBooleanProperty(false);

    /** @return vero se dopo ogni istruzione si raccoglie l'output del server */
    public BooleanProperty serverOutput() {
        return serverOutput;
    }

    /** @return vero se uno script va avanti dopo un'istruzione fallita */
    public BooleanProperty continueOnError() {
        return continueOnError;
    }

    /** @return vero se i risultati stanno accanto all'editor invece che sotto */
    public BooleanProperty sideBySide() {
        return sideBySide;
    }

    /** @return vero se i risultati di uno script stanno tutti in una pagina, uno sotto l'altro */
    public BooleanProperty stacked() {
        return stacked;
    }

    /** @return vero se le modifiche ripetute girano in una transazione annullata */
    public BooleanProperty dryRunMode() {
        return dryRunMode;
    }
}
