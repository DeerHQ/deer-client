package deer.client.db.nosql;

/** Il tipo del valore di una chiave. */
public enum KeyType {
    STRING, HASH, LIST, SET, ZSET, STREAM,
    /** Un tipo del motore che l'interfaccia non sa modificare (per esempio di un modulo). */
    OTHER,
    /** La chiave non esiste (più). */
    NONE
}
