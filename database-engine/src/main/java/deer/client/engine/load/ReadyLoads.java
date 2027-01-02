package deer.client.engine.load;

import java.util.StringJoiner;

/**
 * Carichi pronti per provare un server senza avere dati: le tabelle con prefisso {@code carico_}, i dati
 * generati con prodotti cartesiani di una tabella di cifre (SQL che quasi ogni motore accetta) e lo
 * scenario. Non sono banchi di prova ufficiali. Lo script si apre nell'editor: lo esegue l'utente.
 */
public final class ReadyLoads {
    public enum Kind {
        TRANSACTIONAL,
        ANALYTIC
    }

    private ReadyLoads() {}

    /**
     * @param kind il tipo di carico
     * @param digits le righe principali sono 10 alla {@code digits}, da 3 a 5
     */
    public static String setup(Kind kind, int digits) {
        StringBuilder sql = new StringBuilder("CREATE TABLE carico_cifre (n INTEGER NOT NULL);\n");
        for (int n = 0; n < 10; n++) {
            sql.append("INSERT INTO carico_cifre (n) VALUES (").append(n).append(");\n");
        }
        StringJoiner from = new StringJoiner(", ");
        StringJoiner id = new StringJoiner(" + ");
        long weight = 1;
        for (int d = 1; d <= digits; d++, weight *= 10) {
            from.add("carico_cifre d" + d);
            id.add(weight + " * d" + d + ".n");
        }
        if (kind == Kind.TRANSACTIONAL) {
            sql.append("""
                    CREATE TABLE carico_conti (id INTEGER NOT NULL PRIMARY KEY, saldo DECIMAL(12,2) NOT NULL);
                    CREATE TABLE carico_movimenti (conto INTEGER NOT NULL, importo DECIMAL(12,2) NOT NULL);
                    INSERT INTO carico_conti (id, saldo) SELECT %s, 1000 FROM %s;
                    """.formatted(id, from));
        } else {
            sql.append("""
                    CREATE TABLE carico_categorie (id INTEGER NOT NULL PRIMARY KEY, nome VARCHAR(30) NOT NULL);
                    CREATE TABLE carico_vendite (id INTEGER NOT NULL PRIMARY KEY, categoria INTEGER NOT NULL,
                        quantita INTEGER NOT NULL, importo DECIMAL(12,2) NOT NULL);
                    INSERT INTO carico_categorie (id, nome) SELECT n, 'categoria' FROM carico_cifre;
                    INSERT INTO carico_vendite (id, categoria, quantita, importo)
                        SELECT %s, d1.n, 1 + d2.n, 5 * (1 + d3.n) FROM %s;
                    """.formatted(id, from));
        }
        return sql.toString();
    }

    public static String scenario(Kind kind) {
        String head = "utenti=1,5,10\ndurata=30\nriscaldamento=5\npausa=10\nmassimo=50\nmodifiche=annulla\n";
        return head + (kind == Kind.TRANSACTIONAL ? """
                parametri=SELECT id FROM carico_conti
                --- saldo peso=80
                SELECT saldo FROM carico_conti WHERE id = ${id};
                --- movimento peso=20
                UPDATE carico_conti SET saldo = saldo - 1 WHERE id = ${id};
                INSERT INTO carico_movimenti (conto, importo) VALUES (${id}, -1);
                """ : """
                parametri=SELECT id FROM carico_categorie
                --- totali peso=50
                SELECT categoria, COUNT(*), SUM(importo) FROM carico_vendite GROUP BY categoria ORDER BY 3 DESC;
                --- categoria peso=30
                SELECT c.nome, SUM(v.quantita), AVG(v.importo) FROM carico_vendite v
                    JOIN carico_categorie c ON c.id = v.categoria WHERE c.id = ${id} GROUP BY c.nome;
                --- grandi peso=20
                SELECT COUNT(*) FROM carico_vendite WHERE categoria = ${id} AND importo > 25;
                """);
    }
}
