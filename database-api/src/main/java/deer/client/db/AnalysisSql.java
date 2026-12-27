package deer.client.db;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * L'SQL comune dell'analisi dei risultati sul server: la query dell'utente
 * diventa una tabella derivata su cui si calcolano aggregati, profilo di una
 * colonna, valori più frequenti, istogramma e lettura delle geometrie come
 * WKT. Sono le implementazioni predefinite dei metodi di
 * {@link DatabasePlugin}: ogni pezzo che dipende dal dialetto (quotatura,
 * limite, tabella derivata, arrotondamento, geometrie) passa dal plugin.
 */
public final class AnalysisSql {
    /** L'alias della tabella derivata che contiene la query dell'utente. */
    public static final String ALIAS = "deer_q";

    private AnalysisSql() {}

    /** {@code (query) deer_q}, senza {@code AS}, che alcuni motori rifiutano per le tabelle. */
    static String derived(String query) {
        return "(\n" + DatabasePlugin.stripTerminator(query) + "\n) " + ALIAS;
    }

    /**
     * I nomi delle colonne resi tutti diversi, senza guardare le maiuscole: un
     * secondo {@code id} diventa {@code id_2}. Una colonna senza nome diventa
     * {@code colonna}. Chi prende un numero si accorcia, perché PostgreSQL
     * taglia i nomi lunghi e il numero in fondo andrebbe perso.
     */
    public static List<String> uniqueNames(List<String> labels) {
        Set<String> seen = new HashSet<>();
        List<String> out = new ArrayList<>(labels.size());
        for (String label : labels) {
            String base = label == null || label.isBlank() ? "colonna" : label;
            String name = base;
            for (int n = 2; !seen.add(name.toLowerCase(Locale.ROOT)); n++) {
                name = (base.length() > 24 ? base.substring(0, 24) : base) + "_" + n;
            }
            out.add(name);
        }
        return out;
    }

    static String renamed(DatabasePlugin p, String query, List<String> names) {
        return "SELECT * FROM " + p.derivedTable(query) + " (" + quoted(p, names) + ")";
    }

    /**
     * {@link DatabasePlugin#renamedColumnsQuery} con i nomi in una {@code WITH},
     * per i motori che non li accettano dopo una tabella derivata.
     */
    public static String renamedWithCte(DatabasePlugin p, String query, List<String> names) {
        return "WITH " + ALIAS + " (" + quoted(p, names) + ") AS (\n" + DatabasePlugin.stripTerminator(query)
                + "\n)\nSELECT * FROM " + ALIAS;
    }

    private static String quoted(DatabasePlugin p, List<String> names) {
        return String.join(", ", names.stream().map(p::quoteIdentifier).toList());
    }

    /** Le prime {@code limit} tabelle delle statistiche, per la colonna {@code order} (da 1), le ignote in fondo. */
    static java.util.Optional<String> topTables(DatabasePlugin p, int order, int limit) {
        return p.tableStatsQuery().map(q -> p.analysisLimit("SELECT " + ALIAS + ".*\nFROM " + p.derivedTable(q)
                + "\nORDER BY " + order + " DESC" + p.nullsLast(), limit));
    }

    static String aggregate(DatabasePlugin p, String query, List<String> groupBy, List<AggregateColumn> values) {
        if (groupBy.isEmpty() && values.isEmpty()) {
            throw new IllegalArgumentException("Serve almeno una colonna da raggruppare o da aggregare");
        }
        List<String> select = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        for (String g : groupBy) {
            String q = p.quoteIdentifier(g);
            select.add(q);
            keys.add(q);
        }
        for (AggregateColumn v : values) {
            String col = v.column().equals("*") && v.function() == Aggregation.COUNT ? "*"
                    : p.quoteIdentifier(v.column());
            String expr = switch (v.function()) {
                case AVG -> "AVG(" + col + " * 1.0)";
                default -> v.function().sqlName() + "(" + col + ")";
            };
            select.add(expr + " AS " + p.quoteIdentifier(v.alias()));
        }
        StringBuilder sb = new StringBuilder("SELECT ").append(String.join(", ", select))
                .append("\nFROM ").append(p.derivedTable(query));
        if (!keys.isEmpty()) {
            sb.append("\nGROUP BY ").append(String.join(", ", keys))
                    .append("\nORDER BY ").append(String.join(", ", keys));
        }
        return sb.toString();
    }

    static String profile(DatabasePlugin p, String query, String column, boolean numeric) {
        String c = p.quoteIdentifier(column);
        return "SELECT COUNT(*) AS " + p.quoteIdentifier("righe")
                + ", COUNT(" + c + ") AS " + p.quoteIdentifier("valori")
                + ", COUNT(DISTINCT " + c + ") AS " + p.quoteIdentifier("distinti")
                + ", MIN(" + c + ") AS " + p.quoteIdentifier("minimo")
                + ", MAX(" + c + ") AS " + p.quoteIdentifier("massimo")
                + (numeric ? ", AVG(" + c + " * 1.0) AS " + p.quoteIdentifier("media") : "")
                + "\nFROM " + p.derivedTable(query);
    }

    static String topValues(DatabasePlugin p, String query, String column, int limit) {
        String c = p.quoteIdentifier(column);
        String sql = "SELECT " + c + " AS " + p.quoteIdentifier("valore") + ", COUNT(*) AS "
                + p.quoteIdentifier("conteggio") + "\nFROM " + p.derivedTable(query)
                + "\nGROUP BY " + c + "\nORDER BY COUNT(*) DESC";
        return p.analysisLimit(sql, limit);
    }

    static String histogram(DatabasePlugin p, String query, String column, double min, double width) {
        if (!(width > 0) || !Double.isFinite(width) || !Double.isFinite(min)) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.HISTOGRAM_WIDTH, width));
        }
        String c = p.quoteIdentifier(column);
        String bucket = p.histogramBucket("(" + c + " - (" + number(min) + ")) / " + number(width));
        return "SELECT " + bucket + " AS " + p.quoteIdentifier("classe") + ", COUNT(*) AS "
                + p.quoteIdentifier("conteggio") + "\nFROM " + p.derivedTable(query)
                + "\nWHERE " + c + " IS NOT NULL\nGROUP BY " + bucket + "\nORDER BY 1";
    }

    static String spatialWkt(DatabasePlugin p, String query, List<String> columns, Set<String> spatial) {
        if (columns.isEmpty()) {
            throw new IllegalArgumentException("Nessuna colonna");
        }
        List<String> select = new ArrayList<>();
        for (String col : columns) {
            String q = p.quoteIdentifier(col);
            select.add(spatial.contains(col) ? p.spatialAsWkt(q) + " AS " + q : q);
        }
        return "SELECT " + String.join(", ", select) + "\nFROM " + p.derivedTable(query);
    }

    /** Un numero come letterale SQL, senza notazione esponenziale. */
    static String number(double d) {
        if (d == Math.rint(d) && Math.abs(d) < 1e15) {
            return Long.toString((long) d);
        }
        return new java.math.BigDecimal(d).round(java.math.MathContext.DECIMAL64).stripTrailingZeros()
                .toPlainString();
    }

    /**
     * Vero se la query ha un {@code ORDER BY} fuori dalle parentesi, dalle
     * stringhe e dai commenti: serve ai motori che in una tabella derivata lo
     * accettano solo con un limite.
     */
    public static boolean hasTopLevelOrderBy(String sql) {
        return topLevelWords(sql).contains("ORDER BY");
    }

    /** Vero se la query ha la parola {@code word} fuori dalle parentesi, dalle stringhe e dai commenti. */
    public static boolean hasTopLevelWord(String sql, String word) {
        return topLevelKeyword(sql, word) >= 0;
    }

    private static int topLevelKeyword(String sql, String word) {
        List<int[]> words = scan(sql);
        String up = word.toUpperCase(Locale.ROOT);
        for (int[] w : words) {
            if (sql.substring(w[0], w[1]).toUpperCase(Locale.ROOT).equals(up)) {
                return w[0];
            }
        }
        return -1;
    }

    /** Le coppie di parole consecutive di primo livello, unite da uno spazio e in maiuscolo. */
    private static List<String> topLevelWords(String sql) {
        List<int[]> words = scan(sql);
        List<String> pairs = new ArrayList<>();
        for (int i = 0; i + 1 < words.size(); i++) {
            pairs.add(sql.substring(words.get(i)[0], words.get(i)[1]).toUpperCase(Locale.ROOT) + " "
                    + sql.substring(words.get(i + 1)[0], words.get(i + 1)[1]).toUpperCase(Locale.ROOT));
        }
        return pairs;
    }

    /** Inizio e fine delle parole di primo livello, fuori da stringhe, identificatori quotati e commenti. */
    private static List<int[]> scan(String sql) {
        List<int[]> out = new ArrayList<>();
        int depth = 0;
        int i = 0;
        int n = sql.length();
        while (i < n) {
            char c = sql.charAt(i);
            if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                while (i < n && sql.charAt(i) != '\n') {
                    i++;
                }
            } else if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int end = sql.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
            } else if (c == '\'' || c == '"' || c == '`' || c == '[') {
                char close = c == '[' ? ']' : c;
                i++;
                while (i < n) {
                    if (sql.charAt(i) == close) {
                        if (close != ']' && i + 1 < n && sql.charAt(i + 1) == close) {
                            i += 2;
                            continue;
                        }
                        break;
                    }
                    i++;
                }
                i++;
            } else if (c == '(') {
                depth++;
                i++;
            } else if (c == ')') {
                depth--;
                i++;
            } else if (Character.isLetter(c) || c == '_') {
                int start = i;
                while (i < n && (Character.isLetterOrDigit(sql.charAt(i)) || sql.charAt(i) == '_')) {
                    i++;
                }
                if (depth == 0) {
                    out.add(new int[] {start, i});
                }
            } else {
                i++;
            }
        }
        return out;
    }
}
