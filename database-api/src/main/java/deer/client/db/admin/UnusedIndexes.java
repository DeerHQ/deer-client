package deer.client.db.admin;

import deer.client.core.Explanation;
import deer.client.db.DbText;

/**
 * Gli indici mai usati, dalle statistiche d'uso del motore.
 *
 * @param sql la query: riceve lo schema (o il catalogo) come unico parametro
 *     e restituisce tabella, indice, letture registrate, dimensione (testo) e da quando
 *     si osserva (testo, {@code NULL} se le statistiche non sono mai state azzerate)
 * @param help da quando valgono le statistiche e che cosa serve per leggerle
 */
public record UnusedIndexes(String sql, Explanation help) {
    /** Normalizza l'aiuto. */
    public UnusedIndexes {
        help = help == null ? DbText.NONE.text() : help;
    }
}
