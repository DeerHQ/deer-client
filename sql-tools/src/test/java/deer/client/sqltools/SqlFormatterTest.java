package deer.client.sqltools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.api.Test;

class SqlFormatterTest {
    private final SqlFormatter formatter = new SqlFormatter(new FormatOptions(2, true, 0));

    private static Stream<Arguments> corpus() {
        return Stream.of(
                Arguments.of(SqlFlavor.POSTGRESQL, "select a, b as x, count(*) from s.t o left outer join u on "
                        + "u.id = o.uid and u.x between 1 and 2 where o.a = 1 and (o.b = 2 or o.c = -3) "
                        + "group by a, b having count(*) > 1 order by a desc, b limit 10 offset 5"),
                Arguments.of(SqlFlavor.POSTGRESQL, "select case when a = 1 then 'x' else 'z' end as k, "
                        + "sum(case when b then 1 else 0 end) from t where id in (select id from u where "
                        + "z = 'a;b') -- fine\n and q is not null"),
                Arguments.of(SqlFlavor.POSTGRESQL, "insert into t (a, b) values (1, 'it''s'), (2, null); "
                        + "update t set a = 1, b = b || 'x' where id = :id; delete from t where x::int >= 3"),
                Arguments.of(SqlFlavor.POSTGRESQL, "with recursive c as (select 1 as n union all select n + 1 "
                        + "from c where n < 5), d as (select * from c) select * from d"),
                Arguments.of(SqlFlavor.POSTGRESQL, "-- intestazione\nselect /* in linea */ a from t; -- dopo\n"
                        + "/* blocco\n   su due righe */\nselect 1"),
                Arguments.of(SqlFlavor.POSTGRESQL, "CREATE OR REPLACE FUNCTION f() RETURNS int AS $body$ BEGIN\n"
                        + "  RETURN 1;\nEND; $body$ LANGUAGE plpgsql;\nselect f()"),
                Arguments.of(SqlFlavor.POSTGRESQL, "select $$ :x ; -- non è un commento $$, data->>'k', "
                        + "data #- '{a}', arr[1], -x, a*-1 from t where b @> c and d <@ e"),
                Arguments.of(SqlFlavor.POSTGRESQL, "begin; update t set a = 1; commit;"),
                Arguments.of(SqlFlavor.STANDARD, "create table t (id int primary key, name varchar(10) not null);"
                        + " grant select, insert on t to bob;"
                        + " select a from t where b = ? and c = ${par} and d = e${f}"),
                Arguments.of(SqlFlavor.STANDARD, "select a from t where x is distinct from y and z in (1, 2) "
                        + "union select b from u intersect select c from v"),
                Arguments.of(SqlFlavor.STANDARD, "select a, -- primo\n b /* secondo */, c from t -- ultimo\n;"),
                Arguments.of(SqlFlavor.STANDARD, "select row_number() over (partition by a order by b) from t "
                        + "where exists (select 1 from u where u.a = t.a) order by 1 fetch first 5 rows only"),
                Arguments.of(SqlFlavor.MYSQL, "select `Nome Colonna`, @var, left(a, 2) from `t` "
                        + "where a = 'x' on duplicate key update a = 1"),
                Arguments.of(SqlFlavor.MYSQL, "CREATE PROCEDURE p() BEGIN IF x THEN SELECT 1; END IF; END;\n"
                        + "select 2"),
                Arguments.of(SqlFlavor.ORACLE, "select q'[it's; ok]' from dual;\nCREATE OR REPLACE PROCEDURE p IS\n"
                        + "  v NUMBER;\nBEGIN\n  NULL;\nEND;\n/\nselect 2 from dual\n/\n"),
                Arguments.of(SqlFlavor.ORACLE, "DECLARE\n  x NUMBER := 1;\nBEGIN\n  x := x + 1;\nEND;\n/"),
                Arguments.of(SqlFlavor.SQLITE, "select \"a\"\"b\", [c d] from t;;"),
                Arguments.of(SqlFlavor.POSTGRESQL, "select a from (select a from t) x join (select b from u) y "
                        + "on x.a = y.b, w where t.limit = 1"),
                Arguments.of(SqlFlavor.POSTGRESQL, "select 0x10, 1_000, E'A\\'B', B'101', X'ff', U&'A\\0062', "
                        + "a#>>'{k}', b #- '{x}', c ?| array['x'], d ?& e, 'uno'\n'due', 'tre' from t"),
                Arguments.of(SqlFlavor.MYSQL, "select 0x10,0b10, 'un\\'altra; via' as v, \"a\\\"b\", 1 # nota\n"
                        + ", 2 from 2024_ordini; # fine\nselect _utf8'x', t.1a from t"),
                Arguments.of(SqlFlavor.SQLITE, "select hex(X'4142'), 0x10, 1_000, u&'1' from t"),
                Arguments.of(SqlFlavor.ORACLE, "select 1.5f, 2d, a#b from t"));
    }

    /** I token significativi, con le parole chiave in maiuscolo. */
    private static List<String> significant(String sql, SqlFlavor flavor) {
        return new SqlLexer(flavor).tokenize(sql).stream()
                .filter(Token::significant)
                .map(t -> t.type() + ":" + (t.type() == TokenType.KEYWORD ? t.text().toUpperCase(Locale.ROOT)
                        : t.text()))
                .toList();
    }

    private static List<String> comments(String sql, SqlFlavor flavor) {
        return new SqlLexer(flavor).tokenize(sql).stream()
                .filter(t -> t.type() == TokenType.COMMENT)
                .map(Token::text)
                .toList();
    }

    @ParameterizedTest
    @MethodSource("corpus")
    void iTokenSignificativiRestanoGliStessiENelloStessoOrdine(SqlFlavor flavor, String sql) {
        for (FormatOptions options : List.of(FormatOptions.DEFAULT, new FormatOptions(2, false, 40))) {
            String out = new SqlFormatter(options).format(sql, flavor);
            assertEquals(significant(sql, flavor), significant(out, flavor), out);
            assertEquals(comments(sql, flavor), comments(out, flavor), out);
        }
    }

    @ParameterizedTest
    @MethodSource("corpus")
    void formattareDueVolteNonCambiaNulla(SqlFlavor flavor, String sql) {
        for (FormatOptions options : List.of(FormatOptions.DEFAULT, new FormatOptions(2, false, 40))) {
            SqlFormatter f = new SqlFormatter(options);
            String once = f.format(sql, flavor);
            assertEquals(once, f.format(once, flavor));
        }
    }

    @Test
    void unaSelectHaUnaClausolaPerRigaEUnaColonnaPerRiga() {
        String sql = "select o.id, c.nome as cliente from ordini o left join clienti c on c.id = o.cliente_id "
                + "and c.attivo where o.totale > 10 and o.stato = 'aperto' or o.urgente order by o.id desc limit 5";
        assertEquals("""
                SELECT
                  o.id,
                  c.nome AS cliente
                FROM
                  ordini o
                LEFT JOIN clienti c
                  ON c.id = o.cliente_id
                  AND c.attivo
                WHERE
                  o.totale > 10
                  AND o.stato = 'aperto'
                  OR o.urgente
                ORDER BY
                  o.id DESC
                LIMIT 5""", formatter.format(sql, SqlFlavor.POSTGRESQL));
    }

    @Test
    void sottoqueryECaseSonoRientrati() {
        String sql = "select case when a between 1 and 2 then 'x' else 'y' end k from t "
                + "where id in (select id from u where u.v = 1)";
        assertEquals("""
                SELECT
                  CASE
                    WHEN a BETWEEN 1 AND 2 THEN 'x'
                    ELSE 'y'
                  END k
                FROM
                  t
                WHERE
                  id IN (
                    SELECT
                      id
                    FROM
                      u
                    WHERE
                      u.v = 1
                  )""", formatter.format(sql, SqlFlavor.STANDARD));
    }

    @Test
    void insertUpdateEDeleteHannoLaLoroForma() {
        String sql = "insert into t (a, b) values (1, 'x'), (2, null);update t set a = 1, b = 2 where id = 3;"
                + "delete from t where id = 4;";
        assertEquals("""
                INSERT INTO t (a, b)
                VALUES
                  (1, 'x'),
                  (2, NULL);

                UPDATE t
                SET
                  a = 1,
                  b = 2
                WHERE
                  id = 3;

                DELETE FROM t
                WHERE
                  id = 4;""", formatter.format(sql, SqlFlavor.STANDARD));
    }

    @Test
    void stringheIdentificatoriQuotatiECommentiRestanoIdentici() {
        String sql = "select 'Select  from  WHERE', \"Mixed  Case\" /*  dentro  select */ from t -- from  where\n";
        String out = formatter.format(sql, SqlFlavor.STANDARD);
        assertTrue(out.contains("'Select  from  WHERE'"), out);
        assertTrue(out.contains("\"Mixed  Case\""), out);
        assertTrue(out.contains("/*  dentro  select */"), out);
        assertTrue(out.contains("-- from  where\n"), out);
    }

    @Test
    void unCommentoDiRigaRestaSeguitoDaUnACapo() {
        String out = formatter.format("select a -- nota\n; select b", SqlFlavor.STANDARD);
        assertEquals("SELECT\n  a -- nota\n;\n\nSELECT\n  b", out);
    }

    @Test
    void leStringheDollaroDiPostgresRestanoIntere() {
        String body = "$fn$\nbegin\n    return  1;\nend;\n$fn$";
        String out = formatter.format("select " + body + " as corpo", SqlFlavor.POSTGRESQL);
        assertEquals("SELECT\n  " + body + " AS corpo", out);
    }

    @Test
    void iBlocchiProceduraliRestanoComeSonoScritti() {
        String block = "CREATE OR REPLACE PROCEDURE p IS\n  v   NUMBER;\nBEGIN\n  select 1 into v from dual;\nEND;";
        String out = formatter.format(block + "\n/\nselect 2 from dual;", SqlFlavor.ORACLE);
        assertEquals(block + "\n/\n\nSELECT\n  2\nFROM\n  dual;", out);

        String anon = "begin\n  update t set a = 1;\n  commit;\nend;";
        assertEquals(anon + "\n/", formatter.format(anon + "\n/", SqlFlavor.ORACLE));

        String mysql = "CREATE PROCEDURE p() BEGIN\n  IF x THEN select 1; END IF;\nEND";
        assertEquals(mysql + ";\n\nSELECT\n  2;", formatter.format(mysql + "; select 2;", SqlFlavor.MYSQL));
    }

    @Test
    void unBeginDiTransazioneNonEUnBlocco() {
        assertEquals("BEGIN;\n\nUPDATE t\nSET\n  a = 1;\n\nCOMMIT;",
                formatter.format("begin; update t set a = 1; commit;", SqlFlavor.POSTGRESQL));
    }

    @Test
    void leIstruzioniDiUnoScriptSonoSeparateDaUnaRigaVuota() {
        assertEquals("SELECT\n  1;\n\nSELECT\n  2;\n",
                formatter.format("select 1;\n\n\n   select 2;\n", SqlFlavor.STANDARD));
    }

    @Test
    void senzaMaiuscoleLeParoleChiaveRestanoComeScritte() {
        String out = new SqlFormatter(new FormatOptions(2, false, 0)).format("select a From t", SqlFlavor.STANDARD);
        assertEquals("select\n  a\nFrom\n  t", out);
    }

    @Test
    void leParoleChiaveUsateComeNomiDopoUnPuntoNonCambiano() {
        assertEquals("SELECT\n  t.limit,\n  comment.id\nFROM\n  t",
                formatter.format("select t.limit, comment.id from t", SqlFlavor.STANDARD));
    }

    @Test
    void leRigheLungheVannoACapoSenzaPerdereToken() {
        String sql = "select a from t where id in (100000, 200000, 300000, 400000, 500000, 600000, 700000)";
        SqlFormatter narrow = new SqlFormatter(new FormatOptions(2, true, 30));
        String out = narrow.format(sql, SqlFlavor.STANDARD);
        for (String line : out.split("\n")) {
            assertTrue(line.length() <= 30, out);
        }
        assertEquals(significant(sql, SqlFlavor.STANDARD), significant(out, SqlFlavor.STANDARD));
        assertEquals(out, narrow.format(out, SqlFlavor.STANDARD));
    }

    @Test
    void ilMenoUnarioNonDiventaUnCommento() {
        String out = formatter.format("select a - -1, -(-b), x=-1 from t", SqlFlavor.STANDARD);
        assertEquals("SELECT\n  a - -1,\n  -(-b),\n  x = -1\nFROM\n  t", out);
        assertEquals(significant("select a - -1, -(-b), x=-1 from t", SqlFlavor.STANDARD),
                significant(out, SqlFlavor.STANDARD));
    }

    @Test
    void unTestoVuotoRestaVuoto() {
        assertEquals("", formatter.format("", SqlFlavor.STANDARD));
        assertEquals("", formatter.format("  \n ", SqlFlavor.STANDARD));
    }

    /** Tutte le opzioni nuove accese insieme. */
    private static final FormatOptions ALL = new FormatOptions(3, FormatOptions.Case.LOWER, FormatOptions.Case.KEEP,
            50, true, true, false, true);

    @ParameterizedTest
    @MethodSource("corpus")
    void conTutteLeOpzioniITokenRestanoEFormattareDueVolteNonCambia(SqlFlavor flavor, String sql) {
        SqlFormatter f = new SqlFormatter(ALL);
        String once = f.format(sql, flavor);
        assertEquals(significant(sql, flavor), significant(once, flavor), once);
        assertEquals(comments(sql, flavor), comments(once, flavor), once);
        assertEquals(once, f.format(once, flavor));
    }

    @ParameterizedTest
    @MethodSource("corpus")
    void iNomiInMaiuscoloCambianoSoloLeMaiuscole(SqlFlavor flavor, String sql) {
        SqlFormatter f = new SqlFormatter(new FormatOptions(2, FormatOptions.Case.UPPER, FormatOptions.Case.UPPER,
                0, false, false, true, false));
        String once = f.format(sql, flavor);
        assertEquals(significant(sql, flavor).stream().map(x -> x.toUpperCase(Locale.ROOT)).toList(),
                significant(once, flavor).stream().map(x -> x.toUpperCase(Locale.ROOT)).toList(), once);
        assertEquals(once, f.format(once, flavor));
    }

    @Test
    void leVirgoleAInizioRigaApronoLaRigaDellElementoDopo() {
        SqlFormatter f = new SqlFormatter(new FormatOptions(2, FormatOptions.Case.UPPER, FormatOptions.Case.KEEP,
                0, false, true, true, false));
        assertEquals("""
                SELECT
                  a
                  , b AS x
                  , count(*)
                FROM
                  t
                  , u
                GROUP BY
                  a
                  , b""", f.format("select a, b as x, count(*) from t, u group by a, b", SqlFlavor.STANDARD));
        // Dentro una funzione la virgola resta dov'è.
        assertTrue(f.format("select coalesce(a, b) from t", SqlFlavor.STANDARD).contains("coalesce(a, b)"));
    }

    @Test
    void paroleChiaveMinuscoleENomiMaiuscoliMaNonQuelliTraVirgolette() {
        SqlFormatter f = new SqlFormatter(new FormatOptions(2, FormatOptions.Case.LOWER, FormatOptions.Case.UPPER,
                0, false, false, true, false));
        assertEquals("select\n  NOME,\n  \"Misto\"\nfrom\n  CLIENTI\nwhere\n  ID = 'abc'",
                f.format("SELECT nome, \"Misto\" FROM clienti WHERE id = 'abc'", SqlFlavor.STANDARD));
    }

    @Test
    void ilRientroPuoUsareLeTabulazioni() {
        SqlFormatter f = new SqlFormatter(new FormatOptions(4, FormatOptions.Case.UPPER, FormatOptions.Case.KEEP,
                0, true, false, true, false));
        assertEquals("SELECT\n\ta,\n\tb\nFROM\n\tt", f.format("select a, b from t", SqlFlavor.STANDARD));
    }

    @Test
    void conLeTabulazioniLaLunghezzaDelleRigheContaIlRientro() {
        String sql = "select a from t where id in (100000, 200000, 300000, 400000, 500000)";
        String tabs = new SqlFormatter(new FormatOptions(8, FormatOptions.Case.UPPER, FormatOptions.Case.KEEP,
                30, true, false, true, false)).format(sql, SqlFlavor.STANDARD);
        String spaces = new SqlFormatter(new FormatOptions(8, FormatOptions.Case.UPPER, FormatOptions.Case.KEEP,
                30, false, false, true, false)).format(sql, SqlFlavor.STANDARD);
        // Le righe vanno a capo negli stessi punti: una tabulazione conta come otto spazi.
        assertEquals(spaces, tabs.replace("\t", " ".repeat(8)));
        assertTrue(tabs.contains("\t\t"), tabs);
    }

    @Test
    void andEOrPossonoRestareSullaStessaRiga() {
        SqlFormatter f = new SqlFormatter(new FormatOptions(2, FormatOptions.Case.UPPER, FormatOptions.Case.KEEP,
                0, false, false, false, false));
        assertEquals("SELECT\n  a\nFROM\n  t\nWHERE\n  x = 1 AND y = 2 OR z",
                f.format("select a from t where x = 1 and y = 2 or z", SqlFlavor.STANDARD));
    }

    @Test
    void leJoinPossonoEssereRientrateSottoIlFrom() {
        SqlFormatter f = new SqlFormatter(new FormatOptions(2, FormatOptions.Case.UPPER, FormatOptions.Case.KEEP,
                0, false, false, true, true));
        assertEquals("""
                SELECT
                  a
                FROM
                  t
                  JOIN u
                    ON u.id = t.id
                    AND u.x = 1
                WHERE
                  b = 2""", f.format("select a from t join u on u.id = t.id and u.x = 1 where b = 2",
                SqlFlavor.STANDARD));
    }

    @Test
    void leOpzioniDiBaseLascianoLeAltreComeIlPredefinito() {
        FormatOptions o = new FormatOptions(2, false, 80);
        assertEquals(FormatOptions.Case.KEEP, o.keywordCase());
        assertEquals(FormatOptions.Case.KEEP, o.identifierCase());
        assertTrue(o.conditionsOnNewLine());
        assertEquals(FormatOptions.Case.LOWER, FormatOptions.Case.parse(" Lower ", FormatOptions.Case.UPPER));
        assertEquals(FormatOptions.Case.UPPER, FormatOptions.Case.parse("boh", FormatOptions.Case.UPPER));
    }

    /** Uno spazio in mezzo a questi testi ne cambia il valore, o li rende sbagliati. */
    @Test
    void iValoriRestanoAttaccati() {
        List<Arguments> cases = List.of(
                Arguments.of(SqlFlavor.SQLITE, List.of("0x10", "1_000", "hex(X'4142')", "u & '1'")),
                Arguments.of(SqlFlavor.POSTGRESQL, List.of("0x10", "0b101", "0o17", "1_000.5e1_0", "E'A\\'B'", "B'101'",
                        "X'ff'", "U&'A\\0062'", "U&\"d\\0061t\"", "j #>> '{k}'", "j ?| k", "j ??& k", "? || 'x'")),
                Arguments.of(SqlFlavor.MYSQL, List.of("0x10", "0b10", "'un\\'altra'", "\"a\\\"b\"", "'\\\\'",
                        "_utf8'x'", "t.1a")),
                Arguments.of(SqlFlavor.ORACLE, List.of("1.5f", "2d", "a#b")),
                Arguments.of(SqlFlavor.STANDARD, List.of("0xFF", "$1.5", "#t.a", "N'x'")));
        for (Arguments c : cases) {
            SqlFlavor flavor = (SqlFlavor) c.get()[0];
            for (Object value : (List<?>) c.get()[1]) {
                assertEquals("SELECT\n  " + value + ",\n  1",
                        formatter.format("select " + value + ",1", flavor), flavor.name());
            }
        }
        assertEquals("SELECT\n  j::jsonb #>> '{k}'", formatter.format("select j::jsonb#>>'{k}'", SqlFlavor.POSTGRESQL));
    }

    @Test
    void ilCancellettoDiMysqlCommentaFinoAFineRiga() {
        assertEquals("SELECT\n  1 # nota\n  ,\n  2;", formatter.format("select 1 # nota\n, 2;", SqlFlavor.MYSQL));
        assertEquals("SELECT\n  a #b\n;", formatter.format("select a#b\n;", SqlFlavor.MYSQL));
    }

    /** PostgreSQL unisce due stringhe solo se tra loro c'è un a capo. */
    @Test
    void leStringheSuDueRigheRestanoSuDueRighe() {
        assertEquals("SELECT\n  'uno'\n    'due',\n  3",
                formatter.format("select 'uno'\n'due', 3", SqlFlavor.POSTGRESQL));
    }

    @Test
    void unaColonnaGoNonDiventaUnSeparatoreDiLotti() {
        SqlScriptSplitter splitter = new SqlScriptSplitter(SqlFlavor.SQLSERVER);
        for (FormatOptions options : List.of(FormatOptions.DEFAULT,
                new FormatOptions(4, FormatOptions.Case.UPPER, FormatOptions.Case.KEEP, 120, false, true, true, false),
                new FormatOptions(4, FormatOptions.Case.UPPER, FormatOptions.Case.KEEP, 12, false, false, true, true))) {
            for (String sql : List.of("SELECT go FROM (SELECT 42 AS [go]) AS t;", "SELECT a, go FROM t WHERE go = 1 AND go > 2",
                    "SELECT a, go, b FROM t ORDER BY go, a", "SELECT a, -- nota\ngo FROM t", "SELECT go -- nota\nFROM t",
                    "SELECT 1 AS colonna_lunga, 2 AS go", "SELECT t.go, go.a FROM t JOIN go ON go.id = t.id")) {
                assertEquals(1, splitter.split(sql).size(), sql);
                String once = new SqlFormatter(options).format(sql, SqlFlavor.SQLSERVER);
                assertEquals(1, splitter.split(once).size(), once);
                assertEquals(once, new SqlFormatter(options).format(once, SqlFlavor.SQLSERVER));
            }
        }
        assertEquals("SELECT\n    a,\n    go,\n    b\nFROM\n    t",
                new SqlFormatter().format("select a, go, b from t", SqlFlavor.SQLSERVER));
    }

    @Test
    void ilGoDiSqlServerRestaDaSoloSullaRiga() {
        assertEquals("SELECT\n  1\nGO\n\nSELECT\n  [a;b]\nFROM\n  t;",
                formatter.format("select 1\nGO\nselect [a;b] from t;", SqlFlavor.SQLSERVER));
    }
}
