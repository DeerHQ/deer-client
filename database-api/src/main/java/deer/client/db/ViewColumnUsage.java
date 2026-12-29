package deer.client.db;

/**
 * Una vista che usa una colonna di una tabella nello schema dei metadati richiesto.
 *
 * @param table nome della tabella letta
 * @param column nome della colonna letta
 * @param viewSchema schema della vista, anche diverso da quello della tabella
 * @param view nome della vista, anche materializzata
 */
public record ViewColumnUsage(String table, String column, String viewSchema, String view) {}
