package deer.client.db.admin;

import java.util.function.UnaryOperator;

/**
 * La prova di un predicato prima di farne una regola: due conteggi in sola lettura, le righe della tabella e
 * quelle che il predicato lascia.
 *
 * @param predicateQuery dove il predicato lo scrive una funzione, la query che lo restituisce; altrimenti
 *     {@code null}
 * @param total il conteggio di tutte le righe
 * @param visible il conteggio delle righe lasciate, dal predicato letto con {@code predicateQuery}
 */
public record RuleProbe(String predicateQuery, String total, UnaryOperator<String> visible) {}
