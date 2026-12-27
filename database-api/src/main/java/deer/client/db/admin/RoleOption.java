package deer.client.db.admin;

import deer.client.core.Explanation;

/**
 * Un'opzione di un utente o di un ruolo che si accende o si spegne, come
 * {@code SUPERUSER} o {@code ACCOUNT LOCK}.
 *
 * @param key la chiave, stabile, che il plugin usa nell'SQL
 * @param label il nome da mostrare
 * @param description che cosa fa, per il tooltip
 * @param defaultOn vero se un utente o un ruolo nuovo ce l'ha accesa
 */
public record RoleOption(String key, Explanation label, Explanation description, boolean defaultOn) {

    /** Un'opzione spenta per i nuovi utenti e ruoli. */
    public RoleOption(String key, Explanation label, Explanation description) {
        this(key, label, description, false);
    }
}
