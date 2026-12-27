package deer.client.app.automation;

import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.sql.SqlClassifier;
import deer.client.sql.SqlFlavor;
import deer.client.sql.StatementKind;
import java.util.List;
import java.util.Optional;

/**
 * Le protezioni delle esecuzioni senza nessuno davanti (attività
 * pianificate e CLI): una connessione in sola lettura non si modifica mai;
 * in UAT e PROD, e con istruzioni distruttive ovunque, si scrive solo se
 * l'utente l'ha accettato esplicitamente ({@code --yes-i-know} nella CLI,
 * la casella dell'attività pianificata).
 */
public final class WriteGuard {
    private WriteGuard() {}

    /**
     * Il motivo per cui lo script non si esegue.
     *
     * @param statements le istruzioni dello script
     * @param flavor il dialetto della connessione
     * @param accepted vero se l'utente ha accettato scritture protette e istruzioni distruttive
     * @return vuoto se si può eseguire
     */
    public static Optional<String> refusal(ConnectionProfile profile, List<String> statements, SqlFlavor flavor,
            boolean accepted) {
        boolean modifies = false;
        boolean destructive = false;
        for (String s : statements) {
            StatementKind kind = SqlClassifier.classify(s, flavor);
            modifies |= kind.modifies();
            destructive |= kind == StatementKind.DESTRUCTIVE;
        }
        if (deer.client.core.ReadOnlyMode.isOn() && statements.stream()
                .anyMatch(s -> deer.client.sql.SqlWrites.writes(s, flavor))) {
            return Optional.of(I18n.t("guard.readOnlyMode", I18n.t("readonly.status")));
        }
        if (!modifies) {
            return Optional.empty();
        }
        if (profile.readOnly()) {
            return Optional.of(I18n.t("guard.readOnlyConnection", profile.name()));
        }
        if (profile.environment().isProtected() && !accepted) {
            return Optional.of(I18n.t("guard.protected", profile.name(), profile.environment()));
        }
        if (destructive && !accepted) {
            return Optional.of(I18n.t("guard.destructive"));
        }
        return Optional.empty();
    }
}
