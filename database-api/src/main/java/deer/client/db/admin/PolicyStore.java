package deer.client.db.admin;

import deer.client.core.Explanation;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/** La valutazione a richiesta dei criteri conservati sul server: solo letture, le correzioni si confermano. */
public interface PolicyStore {
    /** NOT_EVALUATED non vale mai come rispettato. */
    enum Outcome { OK, OUT_OF_POLICY, NOT_EVALUATED }

    /**
     * @param expected la condizione, leggibile
     * @param found i valori trovati sull'oggetto
     * @param fix l'istruzione che corregge l'oggetto, vuota se non se ne sa scrivere una
     * @param reason perché non si è valutato, o {@code null}
     */
    record Result(String policy, String target, Outcome outcome, String expected, String found, String fix,
            Explanation reason) {}

    List<Result> evaluate(Connection connection) throws SQLException;
}
