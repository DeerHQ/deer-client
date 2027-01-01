package deer.client.db.lock;

/** Le varianti che bloccano meno; i limiti di ognuna li spiega l'interfaccia. */
public enum LockVariant {
    CONCURRENT_CREATE,
    CONCURRENT_DROP,
    NOT_VALID,
    ONLINE_INDEX
}
