package deer.client.engine;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Quante connessioni JDBC sono state aperte per ogni profilo da quando il
 * processo è partito, divise per ruolo. Serve a provare che le
 * operazioni interattive ripetute non ne aprono di nuove: chi misura legge i
 * numeri prima e dopo e ne fa la differenza ({@link Counts#minus}).
 *
 * <p>Conta le aperture riuscite fatte da Deer Client. Non vede le connessioni
 * che un driver apre per conto suo, come quella con cui il driver di
 * PostgreSQL manda l'annullamento di una query. Tiene solo l'id del profilo e
 * dei numeri: nessun indirizzo e nessuna credenziale.
 */
public final class ConnectionCounter {
    /** A che cosa serve una connessione. */
    public enum Role {
        /** La connessione dell'editor: l'apertura della sessione e ogni riapertura. */
        EDITOR,
        /** La connessione dei metadati (navigator, completamento, cerca ovunque). */
        METADATA,
        /** La connessione laterale delle letture: stime, ricerca nei dati, confronto, copia. */
        SIDE,
        /** Una corsa dell'amministrazione, che scrive su una connessione sua. */
        ADMIN,
        /** Il resto: la prova di una connessione, il cambio di una password scaduta. */
        OTHER
    }

    /**
     * Le aperture di un profilo, per ruolo.
     *
     * @param editor connessione dell'editor, riaperture comprese
     * @param metadata connessione dei metadati
     * @param side connessioni laterali
     * @param admin corse dell'amministrazione
     * @param other prove e cambi di password
     */
    public record Counts(long editor, long metadata, long side, long admin, long other) {
        /** Tutte le aperture. */
        public long total() {
            return editor + metadata + side + admin + other;
        }

        /**
         * Le aperture avvenute dopo {@code before}.
         *
         * @param before una lettura precedente dello stesso profilo
         * @return la differenza, ruolo per ruolo
         */
        public Counts minus(Counts before) {
            return new Counts(editor - before.editor, metadata - before.metadata, side - before.side,
                    admin - before.admin, other - before.other);
        }

        @Override
        public String toString() {
            return "editor=" + editor + " metadati=" + metadata + " laterale=" + side + " amministrazione=" + admin
                    + " altro=" + other;
        }
    }

    private static final int ROLES = Role.values().length;
    private static final Map<String, AtomicLongArray> OPENED = new ConcurrentHashMap<>();

    private ConnectionCounter() {
    }

    /** Segna un'apertura riuscita. Un profilo senza id non si conta. */
    static void opened(String profileId, Role role) {
        if (profileId != null) {
            OPENED.computeIfAbsent(profileId, id -> new AtomicLongArray(ROLES)).incrementAndGet(role.ordinal());
        }
    }

    /**
     * Le connessioni aperte finora per un profilo.
     *
     * @param profileId l'id del profilo
     * @return le aperture per ruolo; tutte zero se il profilo non ne ha mai aperta una
     */
    public static Counts of(String profileId) {
        AtomicLongArray n = profileId == null ? null : OPENED.get(profileId);
        if (n == null) {
            return new Counts(0, 0, 0, 0, 0);
        }
        return new Counts(n.get(Role.EDITOR.ordinal()), n.get(Role.METADATA.ordinal()), n.get(Role.SIDE.ordinal()),
                n.get(Role.ADMIN.ordinal()), n.get(Role.OTHER.ordinal()));
    }
}
