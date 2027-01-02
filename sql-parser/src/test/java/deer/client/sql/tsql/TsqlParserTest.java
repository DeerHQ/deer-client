package deer.client.sql.tsql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.TsqlChecker;
import deer.client.sql.TsqlProblem;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class TsqlParserTest {
    private static String resource(String name) throws IOException {
        try (var in = TsqlParserTest.class.getResourceAsStream(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void nessunErroreSugliScriptValidi() throws IOException {
        String[] scripts = resource("validi.sql").split("(?m)^====\\R");
        assertTrue(scripts.length >= 300, "script: " + scripts.length);
        List<String> failed = new ArrayList<>();
        for (String s : scripts) {
            var certain = TsqlChecker.check(s).stream().filter(TsqlProblem::certain).toList();
            var tree = TsqlParser.parse(s).errors();
            if (!certain.isEmpty() || !tree.isEmpty()) {
                failed.add(s.strip() + " -> " + certain + " " + tree);
            }
        }
        assertEquals("", String.join("\n", failed));
    }

    @Test
    void gliScriptSbagliatiSegnanoLaRiga() throws IOException {
        String[] parts = resource("sbagliati.sql").split("(?m)^==== ");
        List<String> failed = new ArrayList<>();
        int count = 0;
        for (String part : parts) {
            if (part.isBlank()) {
                continue;
            }
            count++;
            int cut = part.indexOf('\n');
            int line = Integer.parseInt(part.substring(0, cut).strip());
            String s = part.substring(cut + 1);
            List<Integer> lines = TsqlChecker.check(s).stream().filter(TsqlProblem::certain)
                    .map(p -> s.substring(0, p.start()).split("\n", -1).length).toList();
            if (!lines.contains(line)) {
                failed.add(s.strip() + " -> attesa " + line + ", trovate " + lines);
            }
        }
        assertTrue(count >= 60, "script: " + count);
        assertEquals("", String.join("\n", failed));
    }

    @Test
    void lAlberoHaLeClausoleELePosizioni() {
        String s = "SELECT a FROM t INNER JOIN u ON t.id = u.id WHERE a = 1";
        var root = TsqlParser.parse(s).root();
        var join = root.all(TsqlNode.Kind.JOIN).getFirst();
        assertEquals("t INNER JOIN u ON t.id = u.id", s.substring(join.start(), join.end()));
        assertEquals(2, join.all(TsqlNode.Kind.TABLE).size());
        assertEquals(1, root.all(TsqlNode.Kind.WHERE).size());
    }

    @Test
    void unaFormaSconosciutaEUnNodoESiRiprendeDopo() {
        var tree = TsqlParser.parse("FORMA nuova (1, );\nSELECT FROM t");
        assertEquals(1, tree.root().all(TsqlNode.Kind.UNKNOWN).size());
        assertEquals(1, tree.errors().size());
    }

    @Test
    void unTestoQualunqueNonFaFallire() {
        String s = "SELECT " + "(".repeat(5000) + "\nGO\nCASE WHEN ) END , ] [ ' /*";
        TsqlChecker.check(s);
        for (String valid : List.of("a", "(", ")", ".", "@", "#", "$", "WITH", "CREATE", "DECLARE", "IF", "AS")) {
            TsqlParser.parse(valid);
        }
    }

    @Test
    void cinquemilaRigheRestanoVeloci() {
        String script = ("SELECT a.x, SUM(b.y) AS s FROM dbo.a AS a INNER JOIN dbo.b b ON b.id = a.id\n"
                + "WHERE a.x > @m AND b.y IN (1, 2, 3) GROUP BY a.x ORDER BY s DESC;\n").repeat(2500);
        for (int i = 0; i < 10; i++) {
            TsqlChecker.check(script);
        }
        long best = Long.MAX_VALUE;
        for (int i = 0; i < 5; i++) {
            long start = System.nanoTime();
            TsqlChecker.check(script);
            best = Math.min(best, System.nanoTime() - start);
        }
        System.out.println("TsqlChecker con albero, 5000 righe: " + best / 1_000_000 + " ms");
        // Una macchina condivisa oscilla fra 200 e 400 ms: il limite scopre una crescita non lineare.
        assertTrue(best < 1_000_000_000L, best / 1_000_000 + " ms");
    }
}
