package deer.client.driver.oracle;

import deer.client.sql.Token;
import deer.client.sql.review.CodeUnit;
import java.util.ArrayList;
import java.util.List;

/** Una routine PL/SQL: i suoi token (senza le routine annidate), le dichiarazioni e le metriche. */
final class PlsqlUnit implements CodeUnit {
    /** Una variabile o un parametro; {@code init} è il primo token del valore iniziale, o {@code null}. */
    record Decl(String name, String type, Token init, int offset) {}

    String name;
    String kind;
    int start;
    int end;
    /** Dove comincia il corpo (BEGIN), indice in {@link #code}. */
    int body = -1;
    Metrics metrics = new Metrics(0, 1, 0);
    /** I token propri. */
    final List<Token> code = new ArrayList<>();
    /** Tutti i token fra inizio e fine, routine annidate comprese. */
    List<Token> all = List.of();
    final List<Decl> variables = new ArrayList<>();
    final List<Decl> parameters = new ArrayList<>();
    final List<Range> sql = new ArrayList<>();

    @Override
    public String name() {
        return name;
    }

    @Override
    public String kind() {
        return kind;
    }

    @Override
    public int start() {
        return start;
    }

    @Override
    public int end() {
        return end;
    }

    @Override
    public Metrics metrics() {
        return metrics;
    }

    @Override
    public List<Range> sql() {
        return sql;
    }

    @Override
    public java.util.Set<String> variables() {
        var out = new java.util.HashSet<String>();
        variables.forEach(d -> out.add(d.name()));
        parameters.forEach(d -> out.add(d.name()));
        return out;
    }
}
