package deer.client.ai;

/**
 * Una modifica proposta dal modello.
 *
 * @param reason il motivo, come lo scrive il modello; vuoto se non lo dice
 * @param sql l'istruzione, senza spazi ai lati
 */
public record Proposal(String reason, String sql) {
    /** Mai {@code null}. */
    public Proposal {
        reason = reason == null ? "" : reason.strip();
        sql = sql == null ? "" : sql.strip();
    }
}
