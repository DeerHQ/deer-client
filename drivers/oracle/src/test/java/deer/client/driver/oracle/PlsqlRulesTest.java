package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import deer.client.sql.review.CodeRule;
import deer.client.sqltools.review.CodeAnalyzer;
import deer.client.sqltools.review.CodeReport;
import deer.client.sqltools.review.RuleSet;
import deer.client.sqltools.review.UserRule;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlsqlRulesTest {
    private static CodeReport analyze(RuleSet rules, String code) {
        return new CodeAnalyzer(new PlsqlLanguage(), SqlFlavor.ORACLE, rules)
                .analyze(List.of(new CodeAnalyzer.Source("x", code)), () -> false, n -> { });
    }

    private static boolean found(String rule, String code) {
        CodeReport r = analyze(RuleSet.DEFAULT, code);
        assertTrue(r.unread().isEmpty(), code + " " + r.unread());
        return r.findings().stream().anyMatch(f -> f.rule().equals(rule));
    }

    private static String proc(String body) {
        return "CREATE PROCEDURE p IS\n  v NUMBER;\nBEGIN\n  " + body + "\nEND;";
    }

    /** Casi che sembrano sbagliati e non lo sono. */
    private static final Map<String, String> TRICKY = Map.ofEntries(
            Map.entry("when-others-null", proc("v := 1;\nEXCEPTION WHEN NO_DATA_FOUND THEN NULL;")),
            Map.entry("when-others-no-raise",
                    proc("v := 1;\nEXCEPTION WHEN OTHERS THEN IF v = 1 THEN x; END IF; RAISE;")),
            Map.entry("cursor-not-closed", "CREATE PROCEDURE p(c OUT SYS_REFCURSOR) IS\nBEGIN\n"
                    + "  OPEN c FOR SELECT id FROM t;\nEND;"),
            Map.entry("fetch-row-by-row", proc("LOOP FETCH c BULK COLLECT INTO v LIMIT 100; EXIT; END LOOP;")),
            Map.entry("dml-in-loop", proc("FOR r IN (SELECT id FROM t FOR UPDATE) LOOP step(r.id); END LOOP;")),
            Map.entry("commit-in-loop", proc("FOR i IN 1..9 LOOP log('COMMIT'); END LOOP;")),
            Map.entry("rollback-in-loop", proc("ROLLBACK;")),
            Map.entry("commit-in-trigger", proc("COMMIT;")),
            Map.entry("commit-in-routine", proc("v := 1; -- COMMIT;")),
            Map.entry("dynamic-sql-concat", proc("EXECUTE IMMEDIATE 'SELECT 1 || 2 FROM dual' INTO v;")),
            Map.entry("dynamic-ddl", proc("EXECUTE IMMEDIATE 'UPDATE dropped SET a = 1';")),
            Map.entry("to-date-no-format", proc("x := TO_DATE(SUBSTR(s, 1, 8), 'YYYYMMDD');")),
            Map.entry("date-from-string", "CREATE PROCEDURE p IS\n  s VARCHAR2(10) := '01/02/2026';\n"
                    + "BEGIN\n  x(s);\nEND;"),
            Map.entry("number-from-string", "CREATE PROCEDURE p IS\n  s VARCHAR2(10) := '1,5';\n"
                    + "BEGIN\n  x(s);\nEND;"),
            Map.entry("unreachable-code", proc("LOOP EXIT WHEN v > 1; v := v + 1; END LOOP;")),
            Map.entry("if-false", proc("IF NOT FALSE THEN x; END IF;")),
            Map.entry("unused-variable", proc("x := CASE WHEN v > 0 THEN 1 END;")),
            Map.entry("unused-parameter", "CREATE PACKAGE pk IS\n  PROCEDURE p(p_id NUMBER);\nEND pk;"),
            Map.entry("equals-null", proc("UPDATE t SET a = NULL, b = NULL WHERE id = v;")),
            Map.entry("missing-return", "CREATE FUNCTION f RETURN NUMBER IS\nBEGIN\n  RAISE bad;\nEND;"),
            Map.entry("goto-used", proc("log('GOTO');")),
            Map.entry("too-complex", proc("x := 'IF IF IF IF IF IF IF IF IF IF IF IF IF IF IF IF';")),
            Map.entry("too-deep", proc("IF a THEN x; END IF; IF b THEN x; END IF; IF c THEN x; END IF;")));

    @Test
    void ogniRegolaDistingueIlCodiceSbagliatoDaQuelloCorretto() {
        for (CodeRule rule : PlsqlRules.ALL) {
            assertTrue(found(rule.id(), rule.badExample()), rule.id() + ": sbagliato");
            assertTrue(!found(rule.id(), rule.goodExample()), rule.id() + ": corretto");
            assertTrue(!found(rule.id(), TRICKY.get(rule.id())), rule.id() + ": ingannevole");
        }
    }

    @Test
    void laComplessitaCoincideSuDieciRoutine() {
        Map<String, Integer> expected = Map.of(
                proc("NULL;"), 1,
                proc("IF a THEN x; END IF;"), 2,
                proc("IF a THEN x; ELSIF b THEN y; ELSE z; END IF;"), 3,
                proc("FOR i IN 1..9 LOOP x; END LOOP;"), 2,
                proc("WHILE a LOOP x; END LOOP;"), 2,
                proc("LOOP EXIT WHEN a; END LOOP;"), 2,
                proc("CASE v WHEN 1 THEN x; WHEN 2 THEN y; END CASE;"), 3,
                proc("v := CASE WHEN a THEN 1 ELSE 2 END;"), 2,
                proc("x;\nEXCEPTION WHEN no_data_found THEN y; WHEN OTHERS THEN RAISE;"), 3,
                proc("FOR i IN 1..9 LOOP IF a THEN BEGIN IF b THEN x; END IF; END; END IF; END LOOP;"), 4);
        expected.forEach((code, complexity) -> assertEquals(complexity,
                analyze(RuleSet.DEFAULT, code).metrics().getFirst().complexity(), code));
    }

    @Test
    void ignorareVuoleUnMotivoELaBaseNonDipendeDalleRighe(@TempDir Path dir) throws Exception {
        String bare = proc("COMMIT; -- lint:ignore commit-in-routine");
        assertTrue(found("commit-in-routine", bare));
        assertTrue(found(CodeAnalyzer.NO_REASON, bare));
        CodeReport explained = analyze(RuleSet.DEFAULT, proc("COMMIT; -- lint:ignore commit-in-routine: lotto"));
        assertEquals("lotto", explained.ignored().getFirst().reason());

        Path base = dir.resolve("base");
        analyze(RuleSet.DEFAULT, proc("COMMIT;")).saveBaseline(base);
        assertTrue(analyze(RuleSet.DEFAULT, "-- nota\n\n" + proc("COMMIT;")).since(base).findings().isEmpty());
    }

    @Test
    void regolaDellUtenteEInsiemeRiletto(@TempDir Path dir) throws Exception {
        RuleSet set = new RuleSet("team", Set.of("goto-used"), CodeRule.Limits.DEFAULT, List.of(new UserRule(
                "no-select-into-dual", true, "SELECT ... FROM dual", "Usa un'assegnazione\\n", CodeRule.Severity.INFO)));
        Path file = dir.resolve("team.rules");
        set.save(file);
        assertEquals(set, RuleSet.load(file));
        assertTrue(!analyze(set, proc("SELECT 1 INTO v FROM dual;")).findings().isEmpty());
        assertTrue(analyze(set, proc("SELECT id INTO v FROM duale;")).findings().stream()
                .noneMatch(f -> f.rule().equals("no-select-into-dual")));
    }

    @Test
    void ciòCheNonSiLeggeHaLaRiga() {
        CodeReport r = analyze(RuleSet.DEFAULT, "CREATE PROCEDURE p IS\nBEGIN\n  IF a THEN\nEND;");
        assertTrue(!r.unread().isEmpty(), r.toString());
        assertTrue(r.unread().getFirst().line() > 0);
    }
}
