package deer.client.db.admin;

import deer.client.core.Explanation;
import deer.client.db.DbText;

/**
 * Che cosa l'editor di utenti e ruoli può chiedere per un motore.
 *
 * @param password l'utente ha una password che si imposta da qui
 * @param validUntil la password ha una scadenza
 * @param connectionLimit l'utente ha un limite di connessioni
 * @param host l'account ha un host ({@code utente@host})
 * @param membership i ruoli si concedono ad altri ruoli
 * @param rolesWithoutLogin si possono creare ruoli che non si collegano
 * @param note una nota da mostrare nell'editor, vuota se non serve
 */
public record RoleFeatures(boolean password, boolean validUntil, boolean connectionLimit, boolean host,
        boolean membership, boolean rolesWithoutLogin, Explanation note) {
    /** Nessuna gestione di utenti e ruoli. */
    public static final RoleFeatures NONE = new RoleFeatures(false, false, false, false, false, false,
            DbText.NONE.text());

    /** Normalizza la nota. */
    public RoleFeatures {
        note = note == null ? DbText.NONE.text() : note;
    }
}
