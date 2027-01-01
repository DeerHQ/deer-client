package deer.client.db.admin;

/** Che cosa fare di un accesso del server. */
public enum LoginAction {
    /** Abilita. */
    ENABLE,
    /** Disabilita. */
    DISABLE,
    /** Sblocca dopo troppi tentativi sbagliati. */
    UNLOCK,
    /** Elimina. */
    DROP,
    /** Crea un utente del database per l'accesso; l'altro nome è quello dell'utente. */
    CREATE_USER,
    /** Associa un utente del database che c'è; l'altro nome è quello dell'utente. */
    MAP_USER
}
