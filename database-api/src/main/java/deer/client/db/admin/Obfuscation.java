package deer.client.db.admin;

import java.util.List;

/** Come il motore rende illeggibile il sorgente di procedure, funzioni, tipi e package. */
public interface Obfuscation {
    /** Gli oggetti dello schema corrente: proprietario, nome, tipo. Anche quelli non ammessi. */
    String listSql();

    /** Vero se un oggetto di quel tipo si può offuscare. */
    boolean allowed(String type);

    /** Vero se il tipo è una specifica, che resta in chiaro salvo scelta esplicita. */
    boolean specification(String type);

    /** Il sorgente di un oggetto, una riga del server per riga del risultato. */
    String sourceSql(String owner, String name, String type);

    /** Lo script che ricrea l'oggetto com'era. */
    String script(List<String> lines);

    /** Vero se il sorgente è già offuscato. */
    boolean obfuscated(List<String> lines);

    /** Una query che dà il testo offuscato a pezzi, in ordine, senza toccare il database. */
    String wrappedSql(List<String> lines);

    /** Le istruzioni che sostituiscono l'oggetto e ne scrivono l'esito nell'output. */
    List<AdminStatement> wrap(String owner, String name, String type, List<String> lines);
}
