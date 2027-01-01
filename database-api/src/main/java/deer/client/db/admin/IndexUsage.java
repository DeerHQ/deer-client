package deer.client.db.admin;

import deer.client.core.Explanation;
import deer.client.db.DbText;

/**
 * L'uso di tutti gli indici di uno schema, dalle statistiche del motore.
 *
 * @param sql la query: riceve lo schema (o il catalogo) come unico parametro e restituisce tabella, indice,
 *     ricerche, scansioni, letture aggiuntive alla tabella, aggiornamenti e da quando si conta; un valore che il
 *     motore non tiene è {@code NULL}
 * @param help che cosa contano i numeri e che cosa serve per leggerli
 */
public record IndexUsage(String sql, Explanation help) {
    /** Normalizza l'aiuto. */
    public IndexUsage {
        help = help == null ? DbText.NONE.text() : help;
    }
}
