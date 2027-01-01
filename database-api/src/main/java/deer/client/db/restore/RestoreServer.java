package deer.client.db.restore;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.OptionalLong;

/**
 * Che cosa c'è sul server prima di ripristinare.
 *
 * @param dataDirectory dove vanno i file dei dati
 * @param logDirectory dove vanno i file di log
 * @param backupDirectory dove il server scrive i backup
 * @param now l'ora del server
 * @param databases i database
 * @param usedFiles i percorsi già occupati
 * @param freeBytes spazio libero dove vanno i dati, se si può sapere
 * @param snapshots vero se versione ed edizione permettono le fotografie
 */
public record RestoreServer(String dataDirectory, String logDirectory, String backupDirectory, LocalDateTime now,
        List<Database> databases, List<String> usedFiles, OptionalLong freeBytes, boolean snapshots) {

    /**
     * Un database del server.
     *
     * @param name nome
     * @param state stato, per esempio {@code ONLINE} o {@code RESTORING}
     * @param recoveryModel modello di recupero
     * @param standby vero se è in attesa ma consultabile
     * @param restoredLsn dove è arrivato l'ultimo ripristino, o {@code null}
     * @param restoredFork il suo ramo, o {@code null}
     * @param restoredUpTo la fine dell'ultimo backup ripristinato, o {@code null}
     * @param logChain falso se il server rifiuta il backup del log finché non si fa un backup completo
     */
    public record Database(String name, String state, String recoveryModel, boolean standby, BigDecimal restoredLsn,
            String restoredFork, LocalDateTime restoredUpTo, boolean logChain) {

        /** Vero se aspetta altri log. */
        public boolean waiting() {
            return standby || "RESTORING".equals(state);
        }

        /** Vero se si può ancora salvare la coda del log. */
        public boolean tailPossible() {
            return logChain && "ONLINE".equals(state) && !standby && !"SIMPLE".equals(recoveryModel);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /** Il database con quel nome, senza distinguere maiuscole, o {@code null}. */
    public Database database(String name) {
        return databases.stream().filter(d -> d.name().equalsIgnoreCase(name)).findFirst().orElse(null);
    }
}
