package deer.client.driver.oracle;

import static deer.client.driver.oracle.PlsqlLanguage.word;

import deer.client.sql.Token;
import deer.client.sql.TokenType;
import deer.client.sql.review.CodeRule;
import deer.client.sql.review.CodeRule.Hit;
import deer.client.sql.review.CodeRule.Limits;
import deer.client.sql.review.CodeRule.Severity;
import deer.client.sql.review.CodeUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

/** Le regole del PL/SQL, ognuna con un esempio sbagliato e uno corretto. */
final class PlsqlRules {
    private PlsqlRules() {}

    private record Rule(String id, Severity severity, String badExample, String goodExample, Finder finder)
            implements CodeRule {
        @Override
        public List<Hit> check(CodeUnit unit, Limits limits) {
            List<Hit> out = new ArrayList<>();
            finder.find((PlsqlUnit) unit, limits, (t, detail) -> out.add(new Hit(t, detail)));
            return out;
        }
    }

    private interface Finder {
        void find(PlsqlUnit u, Limits limits, BiConsumer<Integer, String> hit);
    }

    /** Il corpo di una procedura con le dichiarazioni date, per gli esempi. */
    private static String proc(String declarations, String body) {
        return "CREATE PROCEDURE p IS\n" + (declarations.isEmpty() ? "" : "  " + declarations + "\n")
                + "BEGIN\n  " + body + "\nEND;";
    }

    private static String w(List<Token> c, int i) {
        return i >= 0 && i < c.size() ? word(c.get(i)) : "";
    }

    /** Un gestore WHEN OTHERS: gli indici del primo e dell'ultimo token del suo corpo. */
    private static void handlers(PlsqlUnit u, BiConsumer<Integer, List<String>> found) {
        List<Token> c = u.code;
        for (int i = 0; i + 2 < c.size(); i++) {
            if (w(c, i).equals("WHEN") && w(c, i + 1).equals("OTHERS") && w(c, i + 2).equals("THEN")) {
                List<String> body = new ArrayList<>();
                int depth = 0;
                for (int j = i + 3; j < c.size(); j++) {
                    String x = w(c, j);
                    if (x.equals("BEGIN") || x.equals("IF") && !w(c, j - 1).equals("END")
                            || x.equals("CASE") && !w(c, j - 1).equals("END")
                            || x.equals("LOOP") && !w(c, j - 1).equals("END")) {
                        depth++;
                    } else if (x.equals("END") && depth-- == 0) {
                        break;
                    }
                    body.add(x);
                }
                found.accept(c.get(i).start(), body);
            }
        }
    }

    private static boolean raises(List<String> body) {
        return body.contains("RAISE") || body.contains("RAISE_APPLICATION_ERROR");
    }

    /** Ogni token del corpo, con il numero di cicli che lo contengono. */
    private static void inBody(PlsqlUnit u, Visitor visitor) {
        List<Token> c = u.code;
        int loops = 0;
        for (int i = Math.max(0, u.body); i < c.size(); i++) {
            String x = w(c, i);
            if (x.equals("LOOP")) {
                loops += w(c, i - 1).equals("END") ? -1 : 1;
            }
            visitor.visit(c, i, x, loops);
        }
    }

    private interface Visitor {
        void visit(List<Token> code, int i, String word, int loops);
    }

    private static boolean statementStart(List<Token> c, int i) {
        return Set.of(";", "BEGIN", "THEN", "ELSE", "LOOP").contains(w(c, i - 1));
    }

    private static boolean autonomous(PlsqlUnit u) {
        return u.code.stream().anyMatch(t -> word(t).equals("AUTONOMOUS_TRANSACTION"));
    }

    private static void inLoop(PlsqlUnit u, Set<String> words, boolean asStatement, BiConsumer<Integer, String> hit) {
        inBody(u, (c, i, x, loops) -> {
            if (loops > 0 && words.contains(x) && (!asStatement || statementStart(c, i))) {
                hit.accept(c.get(i).start(), x);
            }
        });
    }

    /** Variabili o parametri il cui nome compare una sola volta. */
    private static void unused(PlsqlUnit u, List<PlsqlUnit.Decl> declared, BiConsumer<Integer, String> hit) {
        for (PlsqlUnit.Decl d : declared) {
            if (u.all.stream().filter(t -> t.text().equalsIgnoreCase(d.name())).count() <= 1) {
                hit.accept(d.offset(), d.name());
            }
        }
    }

    private static void literalInit(PlsqlUnit u, Set<String> types, BiConsumer<Integer, String> hit) {
        for (PlsqlUnit.Decl d : u.variables) {
            if (types.contains(d.type()) && d.init() != null && d.init().type() == TokenType.STRING) {
                hit.accept(d.offset(), d.name());
            }
        }
    }

    static final List<CodeRule> ALL = List.of(
            new Rule("when-others-null", Severity.ERROR,
                    proc("", "NULL;\nEXCEPTION\n  WHEN OTHERS THEN NULL;"),
                    proc("", "NULL;\nEXCEPTION\n  WHEN OTHERS THEN log_error; RAISE;"),
                    (u, l, hit) -> handlers(u, (at, body) -> {
                        if (body.equals(List.of("NULL", ";"))) {
                            hit.accept(at, "");
                        }
                    })),
            new Rule("when-others-no-raise", Severity.WARNING,
                    proc("", "NULL;\nEXCEPTION\n  WHEN OTHERS THEN log_error;"),
                    proc("", "NULL;\nEXCEPTION\n  WHEN OTHERS THEN log_error; RAISE;"),
                    (u, l, hit) -> handlers(u, (at, body) -> {
                        if (!raises(body) && !body.equals(List.of("NULL", ";"))) {
                            hit.accept(at, "");
                        }
                    })),
            new Rule("cursor-not-closed", Severity.WARNING,
                    proc("CURSOR c IS SELECT id FROM t; n NUMBER;", "OPEN c; FETCH c INTO n;"),
                    proc("CURSOR c IS SELECT id FROM t; n NUMBER;", "OPEN c; FETCH c INTO n; CLOSE c;"),
                    (u, l, hit) -> inBody(u, (c, i, x, loops) -> {
                        if (x.equals("OPEN") && statementStart(c, i) && i + 1 < c.size()) {
                            String cursor = w(c, i + 1);
                            boolean local = u.all.stream().anyMatch(t -> word(t).equals("CURSOR"));
                            boolean closed = false;
                            for (int j = 0; j + 1 < u.all.size(); j++) {
                                closed |= word(u.all.get(j)).equals("CLOSE") && word(u.all.get(j + 1)).equals(cursor);
                            }
                            // Un cursore passato fuori (parametro OUT) lo chiude chi lo riceve.
                            boolean passed = u.parameters.stream().anyMatch(p -> p.name().equalsIgnoreCase(cursor));
                            if (!closed && !passed && (local || !w(c, i + 2).equals("FOR"))) {
                                hit.accept(c.get(i).start(), c.get(i + 1).text());
                            }
                        }
                    })),
            new Rule("fetch-row-by-row", Severity.INFO,
                    proc("n NUMBER;", "LOOP FETCH c INTO n; EXIT WHEN c%NOTFOUND; END LOOP;"),
                    proc("n t_ids;", "FETCH c BULK COLLECT INTO n;"),
                    (u, l, hit) -> inBody(u, (c, i, x, loops) -> {
                        if (loops > 0 && x.equals("FETCH") && statementStart(c, i)
                                && !w(c, i + 2).equals("BULK")) {
                            hit.accept(c.get(i).start(), "");
                        }
                    })),
            new Rule("dml-in-loop", Severity.INFO,
                    proc("", "FOR r IN (SELECT id FROM t) LOOP DELETE FROM u WHERE id = r.id; END LOOP;"),
                    proc("", "DELETE FROM u WHERE id IN (SELECT id FROM t);"),
                    (u, l, hit) -> inLoop(u, Set.of("INSERT", "UPDATE", "DELETE", "MERGE"), true, hit)),
            new Rule("commit-in-loop", Severity.WARNING,
                    proc("", "FOR i IN 1..9 LOOP step(i); COMMIT; END LOOP;"),
                    proc("", "FOR i IN 1..9 LOOP step(i); END LOOP; COMMIT;"),
                    (u, l, hit) -> inLoop(u, Set.of("COMMIT"), true, hit)),
            new Rule("rollback-in-loop", Severity.WARNING,
                    proc("", "FOR i IN 1..9 LOOP ROLLBACK; END LOOP;"),
                    proc("", "FOR i IN 1..9 LOOP ROLLBACK TO before_row; END LOOP;"),
                    (u, l, hit) -> inBody(u, (c, i, x, loops) -> {
                        if (loops > 0 && x.equals("ROLLBACK") && statementStart(c, i) && !w(c, i + 1).equals("TO")) {
                            hit.accept(c.get(i).start(), "");
                        }
                    })),
            new Rule("commit-in-trigger", Severity.ERROR,
                    "CREATE TRIGGER tr AFTER INSERT ON t\nBEGIN\n  COMMIT;\nEND;",
                    "CREATE TRIGGER tr AFTER INSERT ON t\nDECLARE\n  PRAGMA AUTONOMOUS_TRANSACTION;\nBEGIN\n"
                            + "  INSERT INTO log VALUES (1); COMMIT;\nEND;",
                    (u, l, hit) -> inBody(u, (c, i, x, loops) -> {
                        if (u.kind.equals("TRIGGER") && x.equals("COMMIT") && statementStart(c, i) && !autonomous(u)) {
                            hit.accept(c.get(i).start(), "");
                        }
                    })),
            new Rule("commit-in-routine", Severity.INFO,
                    proc("", "UPDATE t SET a = 1 WHERE id = 2; COMMIT;"),
                    proc("", "UPDATE t SET a = 1 WHERE id = 2;"),
                    (u, l, hit) -> inBody(u, (c, i, x, loops) -> {
                        if ((u.kind.equals("PROCEDURE") || u.kind.equals("FUNCTION")) && loops == 0
                                && x.equals("COMMIT") && statementStart(c, i) && !autonomous(u)) {
                            hit.accept(c.get(i).start(), "");
                        }
                    })),
            new Rule("dynamic-sql-concat", Severity.WARNING,
                    proc("", "EXECUTE IMMEDIATE 'DELETE FROM t WHERE name = ''' || v_name || '''';"),
                    proc("", "EXECUTE IMMEDIATE 'DELETE FROM t WHERE name = :n' USING v_name;"),
                    (u, l, hit) -> inBody(u, (c, i, x, loops) -> {
                        boolean immediate = x.equals("IMMEDIATE") && w(c, i - 1).equals("EXECUTE");
                        boolean cursor = x.equals("FOR") && w(c, i - 2).equals("OPEN");
                        if (immediate || cursor) {
                            for (int j = i + 1; j < c.size() && !Set.of(";", "USING", "INTO", "SELECT").contains(w(c, j));
                                    j++) {
                                if (w(c, j).equals("||") || w(c, j).equals("|") && w(c, j + 1).equals("|")) {
                                    hit.accept(c.get(i).start(), "");
                                    return;
                                }
                            }
                        }
                    })),
            new Rule("dynamic-ddl", Severity.INFO,
                    proc("", "EXECUTE IMMEDIATE 'DROP TABLE tmp';"),
                    proc("", "DELETE FROM tmp WHERE 1 = 1;"),
                    (u, l, hit) -> inBody(u, (c, i, x, loops) -> {
                        if (x.equals("IMMEDIATE") && w(c, i + 1).matches("(?is)'\\s*(CREATE|DROP|ALTER|TRUNCATE)\\b.*")) {
                            hit.accept(c.get(i).start(), "");
                        }
                    })),
            new Rule("to-date-no-format", Severity.WARNING,
                    proc("d DATE;", "d := TO_DATE('01/02/2026');"),
                    proc("d DATE;", "d := TO_DATE('01/02/2026', 'DD/MM/YYYY');"),
                    (u, l, hit) -> inBody(u, (c, i, x, loops) -> {
                        if ((x.equals("TO_DATE") || x.equals("TO_TIMESTAMP")) && w(c, i + 1).equals("(")) {
                            int depth = 0;
                            for (int j = i + 1; j < c.size(); j++) {
                                String y = w(c, j);
                                depth += y.equals("(") ? 1 : y.equals(")") ? -1 : 0;
                                if (depth == 0) {
                                    hit.accept(c.get(i).start(), x);
                                    return;
                                }
                                if (depth == 1 && y.equals(",")) {
                                    return;
                                }
                            }
                        }
                    })),
            new Rule("date-from-string", Severity.WARNING,
                    proc("d DATE := '01/02/2026';", "NULL;"),
                    proc("d DATE := DATE '2026-02-01';", "NULL;"),
                    (u, l, hit) -> literalInit(u, Set.of("DATE", "TIMESTAMP"), hit)),
            new Rule("number-from-string", Severity.WARNING,
                    proc("n NUMBER := '1,5';", "NULL;"),
                    proc("n NUMBER := 1.5;", "NULL;"),
                    (u, l, hit) -> literalInit(u, Set.of("NUMBER", "INTEGER", "PLS_INTEGER", "BINARY_INTEGER"), hit)),
            new Rule("unreachable-code", Severity.WARNING,
                    proc("", "RETURN; step;"),
                    proc("", "IF done THEN RETURN; END IF; step;"),
                    (u, l, hit) -> inBody(u, (c, i, x, loops) -> {
                        boolean jump = (x.equals("RETURN") || x.equals("RAISE") || x.equals("GOTO")
                                || x.equals("EXIT") && !w(c, i + 1).equals("WHEN")
                                && !w(c, i + 2).equals("WHEN") || x.equals("RAISE_APPLICATION_ERROR"))
                                && statementStart(c, i);
                        if (!jump) {
                            return;
                        }
                        int j = i;
                        while (j < c.size() && !w(c, j).equals(";")) {
                            j++;
                        }
                        String after = w(c, j + 1);
                        if (j + 1 < c.size() && !Set.of("END", "ELSE", "ELSIF", "WHEN", "EXCEPTION", "<<").contains(after)
                                && !after.startsWith("<")) {
                            hit.accept(c.get(j + 1).start(), "");
                        }
                    })),
            new Rule("if-false", Severity.WARNING,
                    proc("", "IF FALSE THEN step; END IF;"),
                    proc("", "IF done = FALSE THEN step; END IF;"),
                    (u, l, hit) -> inBody(u, (c, i, x, loops) -> {
                        if (x.equals("IF") && w(c, i + 1).equals("FALSE") && w(c, i + 2).equals("THEN")) {
                            hit.accept(c.get(i).start(), "");
                        }
                    })),
            new Rule("unused-variable", Severity.WARNING,
                    proc("v_old NUMBER;", "NULL;"),
                    proc("v_n NUMBER;", "v_n := 1;"),
                    (u, l, hit) -> unused(u, u.variables, hit)),
            new Rule("unused-parameter", Severity.INFO,
                    "CREATE PROCEDURE p(p_id NUMBER) IS\nBEGIN\n  NULL;\nEND;",
                    "CREATE PROCEDURE p(p_id NUMBER) IS\nBEGIN\n  step(p_id);\nEND;",
                    (u, l, hit) -> unused(u, u.body < 0 ? List.of() : u.parameters, hit)),
            new Rule("equals-null", Severity.ERROR,
                    proc("", "IF v = NULL THEN step; END IF;"),
                    proc("", "IF v IS NULL THEN v := NULL; END IF;"),
                    (u, l, hit) -> inBody(u, (c, i, x, loops) -> {
                        if (!x.equals("NULL")) {
                            return;
                        }
                        String before = w(c, i - 1);
                        boolean different = before.equals("<>") || before.equals("!=")
                                || before.equals(">") && w(c, i - 2).equals("<")
                                || before.equals("=") && w(c, i - 2).equals("!");
                        boolean equal = before.equals("=") && !Set.of(":", "<", ">", "!").contains(w(c, i - 2));
                        // SET colonna = NULL è un'assegnazione.
                        if (different || equal && !Set.of("SET", ",").contains(w(c, i - 3))) {
                            hit.accept(c.get(i).start(), "");
                        }
                    })),
            new Rule("missing-return", Severity.ERROR,
                    "CREATE FUNCTION f RETURN NUMBER IS\nBEGIN\n  NULL;\nEND;",
                    "CREATE FUNCTION f RETURN NUMBER IS\nBEGIN\n  RETURN 1;\nEND;",
                    (u, l, hit) -> {
                        if (u.kind.equals("FUNCTION") && u.body >= 0
                                && u.code.stream().skip(u.body).noneMatch(t -> word(t).equals("RETURN")
                                        || word(t).equals("RAISE") || word(t).equals("RAISE_APPLICATION_ERROR")
                                        || word(t).equals("PIPE"))
                                && u.code.stream().noneMatch(t -> word(t).equals("PIPELINED"))) {
                            hit.accept(u.start, u.name);
                        }
                    }),
            new Rule("goto-used", Severity.INFO,
                    proc("", "GOTO done; <<done>> NULL;"),
                    proc("", "NULL;"),
                    (u, l, hit) -> inBody(u, (c, i, x, loops) -> {
                        if (x.equals("GOTO")) {
                            hit.accept(c.get(i).start(), "");
                        }
                    })),
            new Rule("too-complex", Severity.WARNING,
                    proc("", "IF a THEN x; END IF; ".repeat(16).strip()),
                    proc("", "IF a THEN x; END IF;"),
                    (u, l, hit) -> {
                        if (u.metrics.complexity() > l.maxComplexity()) {
                            hit.accept(u.start, String.valueOf(u.metrics.complexity()));
                        }
                    }),
            new Rule("too-deep", Severity.INFO,
                    proc("", "IF a THEN ".repeat(6) + "x; " + "END IF; ".repeat(6).strip()),
                    proc("", "IF a THEN x; END IF;"),
                    (u, l, hit) -> {
                        if (u.metrics.depth() > l.maxDepth()) {
                            hit.accept(u.start, String.valueOf(u.metrics.depth()));
                        }
                    }));
}
