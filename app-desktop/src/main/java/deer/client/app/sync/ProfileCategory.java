package deer.client.app.sync;

import java.util.Locale;
import java.util.Optional;

/**
 * Le parti del profilo che viaggiano da un computer all'altro. L'ordine è
 * quello dell'interfaccia. Le password non sono una categoria: restano
 * nell'archivio del sistema di ogni computer.
 */
public enum ProfileCategory {
    /** Le connessioni, senza password né altri segreti. */
    CONNECTIONS,
    /** Le preferenze: aspetto, editor, risultati, scrittura, esecuzione. Non la finestra né i percorsi locali. */
    PREFERENCES,
    /** Le scorciatoie cambiate dall'utente. */
    KEYMAP,
    /** La barra degli strumenti. */
    TOOLBAR,
    /** Gli snippet (modelli SQL). */
    SNIPPETS,
    /** Le query preferite. */
    FAVORITES,
    /** Le dashboard. */
    DASHBOARDS,
    /** I workspace con nome. */
    WORKSPACES,
    /** Le chiavi esterne virtuali e i dizionari. */
    VIRTUAL_KEYS;

    /** Il nome nel file: {@code connections}, {@code virtual-keys}… */
    public String id() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /** La chiave del testo dell'interfaccia. */
    public String messageKey() {
        return switch (this) {
            case CONNECTIONS -> "profile.cat.connections";
            case PREFERENCES -> "profile.cat.preferences";
            case KEYMAP -> "profile.cat.keymap";
            case TOOLBAR -> "profile.cat.toolbar";
            case SNIPPETS -> "profile.cat.snippets";
            case FAVORITES -> "profile.cat.favorites";
            case DASHBOARDS -> "profile.cat.dashboards";
            case WORKSPACES -> "profile.cat.workspaces";
            case VIRTUAL_KEYS -> "profile.cat.virtual-keys";
        };
    }

    /** La categoria con quel nome nel file. */
    public static Optional<ProfileCategory> byId(String id) {
        for (ProfileCategory c : values()) {
            if (c.id().equals(id)) {
                return Optional.of(c);
            }
        }
        return Optional.empty();
    }
}
