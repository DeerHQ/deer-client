package deer.client.db.admin;

import deer.client.core.Explanation;
import deer.client.db.DbText;

/**
 * Un elenco del server da mostrare com'è, con le colonne che la query ha:
 * estensioni, pubblicazioni, tablespace, job.
 *
 * @param id identificatore stabile; l'interfaccia vi aggancia le azioni che
 *     il dialetto sa scrivere ({@link #EXTENSIONS}, {@link #PUBLICATIONS},
 *     {@link #SUBSCRIPTIONS})
 * @param title il titolo
 * @param sql la query, senza parametri
 * @param help che cosa fare se la query fallisce (permessi, funzione spenta)
 */
public record ServerView(String id, Explanation title, String sql, Explanation help) {
    /** Le estensioni: la prima colonna è il nome, la seconda la versione installata (vuota se non c'è). */
    public static final String EXTENSIONS = "extensions";
    /** Le pubblicazioni della replica logica: la prima colonna è il nome. */
    public static final String PUBLICATIONS = "publications";
    /** Le sottoscrizioni della replica logica: la prima colonna è il nome. */
    public static final String SUBSCRIPTIONS = "subscriptions";

    /** Gli accessi del server: la prima colonna è il nome. */
    public static final String LOGINS = "logins";

    /** Colonne oscurate: le prime quattro colonne sono schema, tabella, colonna, funzione. */
    public static final String MASKED_COLUMNS = "maskedColumns";
    /** Chi vede in chiaro: la prima colonna è il nome. */
    public static final String UNMASK = "unmask";
    /** Regole sulle righe: le prime due colonne sono schema e nome della regola. */
    public static final String ROW_POLICIES = "rowPolicies";

    /** Normalizza l'aiuto. */
    public ServerView {
        help = help == null ? DbText.NONE.text() : help;
    }
}
