package deer.client.app.features;

import javafx.beans.property.StringProperty;

/**
 * Il testo che si sta scrivendo in una cella: si conferma alla fine della
 * modifica, comunque finisca, e solo Esc lo scarta. La proprietà si
 * cambia una volta sola, così chi la ascolta vede il nome intero.
 */
final class CellDraft {
    private StringProperty target;

    void begin(StringProperty property) {
        target = property;
    }

    /** Scrive il testo, se la modifica è ancora aperta. */
    void confirm(String text) {
        StringProperty t = target;
        target = null;
        if (t == null) {
            return;
        }
        String value = text == null ? "" : text;
        if (!value.equals(t.get() == null ? "" : t.get())) {
            t.set(value);
        }
    }

    void discard() {
        target = null;
    }
}
