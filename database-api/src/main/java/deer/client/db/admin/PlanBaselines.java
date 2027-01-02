package deer.client.db.admin;

import java.util.List;

/**
 * La gestione dei piani approvati, dove il motore tiene per ogni query un elenco di piani che può usare. I piani
 * noti si leggono con {@link PlanStore#plansSql}: l'identificativo della query e quello del piano.
 */
public interface PlanBaselines {
    /** I piani in memoria: identificativo, hash del piano, esecuzioni, millisecondi, testo. */
    String cursorsSql(String search);

    /** Approva il piano di una query in memoria. */
    List<AdminStatement> capture(String cursorId, String planHash, boolean fixed);

    /** Applica a un'altra query, di cui si dà il testo, il piano ottenuto con una variante. */
    List<AdminStatement> applyTo(String cursorId, String planHash, String originalSql);

    List<AdminStatement> enable(String queryId, String planId, boolean on);

    /** Accetta un piano nuovo solo se la verifica dice che rende di più. */
    List<AdminStatement> accept(String queryId, String planId);

    /** Lo script che verifica un piano senza accettarlo e ne stampa il rapporto. */
    String verifyScript(String queryId, String planId);

    List<AdminStatement> drop(String queryId, String planId);

    String outlinesSql();

    /** Copia i piani di una query in una tabella di passaggio, da portare in un altro database. */
    List<AdminStatement> export(String owner, String table, String queryId);

    /** Carica i piani dalla tabella di passaggio portata qui. */
    List<AdminStatement> load(String owner, String table);

    // Da qui in poi serve una licenza aggiuntiva: l'app lo chiama solo dopo che l'utente l'ha dichiarata.

    /** Lo script del consulente per una query in memoria; propone anche i profili. */
    String tuningScript(String cursorId);

    /** Lo script dei consigli su indici, viste materializzate e partizioni per una query. */
    String accessScript(String sql);

    String profilesSql();

    List<AdminStatement> dropProfile(String name);
}
