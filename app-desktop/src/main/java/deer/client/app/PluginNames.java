package deer.client.app;

import deer.client.db.DatabasePlugin;

/**
 * Il nome di un database nella lingua dell'interfaccia. I driver non dipendono
 * dall'applicazione e non traducono: qui si sceglie la chiave
 * {@code plugin.name.<id>} dall'identificatore stabile del plugin, e un plugin
 * senza chiave (i nomi propri, come PostgreSQL) mostra il suo nome.
 *
 * <p>Serve solo a ciò che si mostra. Il nome proposto a una connessione che si
 * salva resta {@link DatabasePlugin#displayName()}.
 */
public final class PluginNames {
    private PluginNames() {
    }

    /** Il nome di {@code plugin} da mostrare. */
    public static String of(DatabasePlugin plugin) {
        return translated("plugin.name." + plugin.id(), plugin.displayName());
    }

    /**
     * Il nome del dialetto SQL di {@code plugin}, per l'assistente: si legge nell'anteprima di ciò che
     * parte. Come il nome del database, ha la chiave {@code plugin.dialect.<id>} solo se è una frase.
     */
    public static String dialect(DatabasePlugin plugin) {
        return translated("plugin.dialect." + plugin.id(), plugin.sqlDialectName());
    }

    private static String translated(String key, String fallback) {
        String text = I18n.t(key);
        return text.equals(key) ? fallback : text;
    }
}
