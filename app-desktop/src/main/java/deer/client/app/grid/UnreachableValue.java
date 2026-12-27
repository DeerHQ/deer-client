package deer.client.app.grid;

import deer.client.app.Fx;

/**
 * Il resto di un valore non si può rileggere, e riprovare non serve: la riga non
 * ha una chiave, il risultato viene da più tabelle, o il valore nel frattempo è
 * cambiato. Un errore di lettura è un'altra cosa: passa, e si riprova.
 */
public final class UnreachableValue extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public UnreachableValue(String message) {
        super(message);
    }

    /** @param cause perché, da dire a chi non ha niente da vedere al posto del valore */
    public UnreachableValue(Exception cause) {
        super(Fx.message(cause), cause);
    }
}
