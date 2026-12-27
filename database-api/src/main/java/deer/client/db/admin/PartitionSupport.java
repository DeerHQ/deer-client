package deer.client.db.admin;

/**
 * Come il plugin legge le partizioni di una tabella. Le due query ricevono
 * lo schema (o il catalogo, nei motori senza schemi) e il nome della tabella
 * come parametri.
 *
 * @param partitionedSql restituisce almeno una riga se la tabella è partizionata
 * @param partitionsSql le partizioni: nome nella prima colonna, limiti e
 *     righe stimate in un testo nella seconda. La terza, facoltativa, dà lo
 *     schema della partizione dove può essere diverso da quello della madre.
 * @param boundsHint un esempio dei limiti di una partizione nella sintassi del motore
 * @param canCreate vero se si possono creare partizioni da qui
 * @param canAttach vero se una tabella si può agganciare come partizione, e
 *     una partizione staccare
 * @param canDrop vero se una partizione si toglie da qui
 */
public record PartitionSupport(String partitionedSql, String partitionsSql, String boundsHint, boolean canCreate,
        boolean canAttach, boolean canDrop) {

    /** Normalizza l'esempio. */
    public PartitionSupport {
        boundsHint = boundsHint == null ? "" : boundsHint;
    }
}
