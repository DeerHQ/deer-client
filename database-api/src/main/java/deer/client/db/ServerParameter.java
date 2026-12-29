package deer.client.db;

/**
 * Un parametro che il plugin prepara per il suo driver, con il letterale che vale lo stesso.
 *
 * @param value l'oggetto da passare al driver
 * @param literal lo stesso valore scritto in SQL, per «Mostra SQL»
 */
public record ServerParameter(Object value, String literal) {}
