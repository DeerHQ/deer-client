package deer.client.db.lock;

/** Che cosa resta fermo sulla tabella mentre il DDL lavora. */
public enum LockBlock {
    /** Letture e scritture. */
    BOTH,
    /** Le scritture; le letture vanno avanti. */
    WRITES,
    /** Né letture né scritture; restano i blocchi brevi di inizio e fine. */
    NEITHER
}
