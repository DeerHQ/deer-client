package deer.client.app.transfer;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.db.DatabaseException;
import java.util.function.Predicate;

/**
 * La domanda di una copia che sta per scrivere un valore diverso da quello
 * d'origine, perché il tipo della tabella creata non lo tiene. Si fa una
 * volta sola: un sì vale per tutte le tabelle della stessa copia.
 */
public final class ChangedValues {
    private ChangedValues() {}

    /** La domanda in una finestra; chi copia aspetta la risposta sul suo thread, mai su quello JavaFX. */
    public static Predicate<DatabaseException> ask(AppContext app) {
        return once(problem -> app.questions().ask(() -> Fx.confirm(I18n.t("copyTable.changes.title"),
                Fx.message(problem) + "\n\n" + I18n.t("copyTable.changes.question"))).join());
    }

    /** Non ripete la domanda dopo un sì. */
    static Predicate<DatabaseException> once(Predicate<DatabaseException> question) {
        return new Predicate<>() {
            private boolean accepted;

            @Override
            public synchronized boolean test(DatabaseException problem) {
                accepted = accepted || question.test(problem);
                return accepted;
            }
        };
    }
}
