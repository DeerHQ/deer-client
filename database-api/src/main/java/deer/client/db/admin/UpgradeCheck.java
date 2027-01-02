package deer.client.db.admin;

/**
 * Una regola del rapporto di aggiornamento, eseguita da sola: se non si legge
 * risulta non controllata senza fermare le altre.
 *
 * @param feature il nome della regola
 * @param sql le segnalazioni: gravità, proprietario, nome, tipo, riga, regola, correzione, fonte
 */
public record UpgradeCheck(String feature, String sql) {}
