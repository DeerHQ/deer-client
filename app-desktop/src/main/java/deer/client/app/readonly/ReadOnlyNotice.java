package deer.client.app.readonly;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.editor.Toast;
import deer.client.core.ReadOnlyMode;

/**
 * L'avviso di un'azione fermata da «Solo lettura»: che cosa non è partito,
 * perché, e dove si spegne l'interruttore. Si mostra come avviso breve, che
 * resta anche nel centro notifiche.
 */
public final class ReadOnlyNotice {
    /** Il prefisso delle chiavi che nominano l'azione fermata. */
    private static final String ACTION = "readonly.action.";

    private ReadOnlyNotice() {}

    /**
     * Se l'interruttore è acceso mostra l'avviso e restituisce vero: chi
     * chiama non comincia l'azione.
     *
     * @param action il codice dell'azione: {@code grid}, {@code ddl}, {@code import}…
     */
    public static boolean blocked(String action) {
        if (!ReadOnlyMode.isOn()) {
            return false;
        }
        show(action);
        return true;
    }

    /** Mostra l'avviso per un'azione. */
    public static void show(String action) {
        Fx.later(() -> Toast.show(I18n.t("readonly.title"), text(action)));
    }

    /** Se l'errore è un rifiuto di «Solo lettura» mostra l'avviso e restituisce vero. */
    public static boolean noticeIf(Throwable error) {
        if (Fx.unwrap(error) instanceof ReadOnlyMode.Refusal r) {
            show(r.action());
            return true;
        }
        return false;
    }

    /** Il testo dell'avviso, nella lingua dell'interfaccia. */
    public static String text(String action) {
        String key = ACTION + action;
        String what = I18n.t(key);
        if (what.equals(key)) {
            what = I18n.t("readonly.action.sql");
        }
        return I18n.t("readonly.blocked", what);
    }
}
