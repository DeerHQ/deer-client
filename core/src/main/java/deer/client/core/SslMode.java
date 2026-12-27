package deer.client.core;

/** Come cifrare la connessione al server. Il plugin la traduce nelle proprietà del suo driver. */
public enum SslMode {
    /** Nessuna impostazione: vale il predefinito del driver. */
    DEFAULT,
    /** Senza cifratura. */
    DISABLE,
    /** Cifrata, senza verificare il certificato del server. */
    REQUIRE,
    /** Cifrata, con il certificato del server verificato contro la CA. */
    VERIFY_CA,
    /** Come {@link #VERIFY_CA}, e il nome del server deve corrispondere al certificato. */
    VERIFY_FULL
}
