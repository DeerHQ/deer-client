package deer.client.sqltools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SqlParametersTest {
    private static List<String> names(String sql, SqlFlavor flavor) {
        return SqlParameters.find(sql, flavor).stream().map(Parameter::name).toList();
    }

    @Test
    void trovaNomiPosizionaliEModelliNellOrdine() {
        String sql = "select * from t where a = :id and b = ? and c = ${soglia} and d = ? and e = :id";
        List<Parameter> found = SqlParameters.find(sql, SqlFlavor.STANDARD);
        assertEquals(List.of("id", "1", "soglia", "2", "id"), found.stream().map(Parameter::name).toList());
        Parameter template = found.get(2);
        assertEquals("${soglia}", sql.substring(template.start(), template.end()));
        Parameter named = found.getFirst();
        assertEquals(":id", sql.substring(named.start(), named.end()));
    }

    @Test
    void ignoraStringheCommentiEIdentificatoriQuotati() {
        String sql = "select ':no', \":nemmeno?\" -- :commento ?\n /* ${blocco} */ from t where x = :si";
        assertEquals(List.of("si"), names(sql, SqlFlavor.STANDARD));
    }

    @Test
    void castEAssegnazioniNonSonoParametri() {
        assertEquals(List.of("v"), names("select a::int, b :: text from t where c = :v", SqlFlavor.POSTGRESQL));
        assertEquals(List.of(), names("begin x := 1; y:=2; end;", SqlFlavor.ORACLE));
    }

    @Test
    void iDuePuntiNelleStringheDollaroNonSonoParametri() {
        String sql = "do $$ begin perform :x; end $$; select $tag$ ? :y $tag$, :z";
        assertEquals(List.of("z"), names(sql, SqlFlavor.POSTGRESQL));
    }

    @Test
    void gliOperatoriJsonDiPostgresqlNonSonoParametri() {
        String json = "select '{\"a\":1}'::jsonb ";
        assertEquals(List.of("chiave"), names(json + "? :chiave as presente", SqlFlavor.POSTGRESQL));
        assertEquals(List.of("chiave"), names(json + "?? :chiave", SqlFlavor.POSTGRESQL));
        for (String op : List.of("?|", "?&", "??|", "??&")) {
            assertEquals(List.of("a"), names(json + op + " array[:a]", SqlFlavor.POSTGRESQL), op);
            assertEquals(List.of("1"), names(json + op + "?", SqlFlavor.POSTGRESQL), op);
        }
        assertEquals(List.of("1"), names("select doc ? ? from t", SqlFlavor.POSTGRESQL));
        assertEquals(List.of("1", "2"), names("select ? ? ? from t", SqlFlavor.POSTGRESQL));
        assertEquals(List.of("n"), names("select * from t where t.doc ? 'a' and (doc) ? chiave and n = :n",
                SqlFlavor.POSTGRESQL));
        assertEquals(List.of("n"), names("select comment ? 'a', doc @? '$.a', doc /* c */ ? lower('A'), :n from t",
                SqlFlavor.POSTGRESQL));
        assertEquals("select doc ? 'k'", SqlParameters.substitute("select doc ? :k", SqlFlavor.POSTGRESQL,
                Map.of("k", ParamValue.string("k"))));
    }

    @Test
    void iPuntiInterrogativiDovePuoStareUnValoreSonoParametri() {
        for (String sql : List.of("select ?::integer", "select * from t where a = ? and b in (?, ?)",
                "select * from t limit ? offset ?", "select ?||'x', ? | 2, ?-1", "select a between ? and ? from t",
                "select now() - interval ? day", "select * from t fetch first ? rows only",
                "insert into t values (?, ?)", "select case when ? then ? else ? end", "select -?, @?",
                "select * from t where a like ? escape ?", "select f(?), array[?, ?]", "update t set a = ? where b = ?",
                "select a at time zone ? from t")) {
            long expected = sql.chars().filter(c -> c == '?').count();
            assertEquals(expected, names(sql, SqlFlavor.POSTGRESQL).size(), sql);
            assertEquals(expected, names(sql, SqlFlavor.STANDARD).size(), sql);
        }
    }

    @Test
    void iDuePuntiDiStruttureEIntervalliNonSonoParametri() {
        assertEquals(List.of("ordine"), names("select {'codice':id} as valore from (values (7)) as t(id) "
                + "where id=:ordine", SqlFlavor.POSTGRESQL));
        assertEquals(List.of(), names("select {'id':null,'ok':false,'data':current_date}", SqlFlavor.POSTGRESQL));
        assertEquals(List.of(), names("select (array[1,2,3,4])[1:n], [1,2][a:b], x[f(1):n] from t",
                SqlFlavor.POSTGRESQL));
        assertEquals(List.of(), names("select {type:a, \"b\":b, 'c':{d:e, f:[g][1:h]}}, map {1:x, f(2):y}",
                SqlFlavor.POSTGRESQL));
        assertEquals(List.of("v"), names("select json_object('a':b, 'c' : :v)", SqlFlavor.POSTGRESQL));
    }

    @Test
    void iParametriDentroStruttureEIntervalliRestano() {
        assertEquals(List.of("a", "b", "c"), names("select {'x': :a, 'y':b + :b, 'z':case when :c then 1 end}",
                SqlFlavor.POSTGRESQL));
        assertEquals(List.of("da", "a"), names("select x[:da:n], x[1: :a] from t", SqlFlavor.POSTGRESQL));
        assertEquals(List.of("a", "b", "n"), names("select array[:a, 2 * :b], [interval :n day]",
                SqlFlavor.POSTGRESQL));
        assertEquals(List.of("g", "p", "n"), names("select {d :g}, {fn lcase(:p)} from t {limit :n}",
                SqlFlavor.STANDARD));
        assertEquals(List.of("k", "v"), names("select json_object(key :k value :v) from dual", SqlFlavor.ORACLE));
        assertEquals(List.of("s"), names("select {'a':${s}}", SqlFlavor.POSTGRESQL));
    }

    @Test
    void iRecordDeiTriggerOracleNonSonoParametri() {
        assertEquals(List.of("p"), names("begin :new.a := :old.a + :p; end;", SqlFlavor.ORACLE));
    }

    @Test
    void unNomeRipetutoUsaLoStessoValore() {
        String out = SqlParameters.substitute("select :a, :b, :a, ?", SqlFlavor.STANDARD,
                Map.of("a", ParamValue.number("1"), "b", ParamValue.string("x"), "1", ParamValue.nullValue()));
        assertEquals("select 1, 'x', 1, NULL", out);
    }

    @Test
    void gliApiciDelleStringheSonoRaddoppiati() {
        String out = SqlParameters.substitute("select * from t where nome = :n", SqlFlavor.POSTGRESQL,
                Map.of("n", ParamValue.string("O'Brien'; drop table t; --")));
        assertEquals("select * from t where nome = 'O''Brien''; drop table t; --'", out);
    }

    @Test
    void iNumeriSonoValidati() {
        assertThrows(IllegalArgumentException.class, () -> ParamValue.number("1; drop table t"));
        assertThrows(IllegalArgumentException.class, () -> ParamValue.number("0x10"));
        assertThrows(IllegalArgumentException.class, () -> ParamValue.number(""));
        assertEquals("1.5e3", ((ParamValue.NumberValue) ParamValue.number(" 1.5e3 ")).text());
    }

    @Test
    void unNumeroNegativoNonFormaUnCommento() {
        String out = SqlParameters.substitute("select 10-? from t", SqlFlavor.STANDARD,
                Map.of("1", ParamValue.number("-5")));
        assertEquals("select 10-(-5) from t", out);
    }

    @Test
    void ilSegnoDelTestoGrezzoNonFormaUnCommentoConLaSottrazione() {
        var values = Map.of("n", ParamValue.raw("-2.5e-1"), "formula", ParamValue.raw("-(1 + 2)"));
        String sql = "select 10-${n}, 10-:n, 10 - :n, 10-:formula, 'a--b' -- :n";
        assertEquals("select 10- -2.5e-1, 10- -2.5e-1, 10 - -2.5e-1, 10- -(1 + 2), 'a--b' -- :n",
                SqlParameters.substitute(sql, SqlFlavor.SQLITE, values));
    }

    @Test
    void ancheDueFrammentiAdiacentiNonFormanoUnCommento() {
        var values = Map.of("a", ParamValue.raw("10-"), "b", ParamValue.raw("-2"));
        assertEquals("select 10- -2, 10- -2", SqlParameters.substitute("select ${a}-2, ${a}${b}",
                SqlFlavor.POSTGRESQL, values));
    }

    @Test
    void ilTestoGrezzoSiInserisceComE() {
        String out = SqlParameters.substitute("select * from t where d > ${da}", SqlFlavor.STANDARD,
                Map.of("da", ParamValue.raw("current_date - 7")));
        assertEquals("select * from t where d > current_date - 7", out);
    }

    @Test
    void unValoreMancanteEUnErrore() {
        assertThrows(IllegalArgumentException.class,
                () -> SqlParameters.substitute("select :a, :b", SqlFlavor.STANDARD,
                        Map.of("a", ParamValue.nullValue())));
    }

    @Test
    void conLeBarreRovesciateDiMysqlLaStringaSiRifiuta() {
        assertThrows(IllegalArgumentException.class, () -> SqlParameters.substitute("select ?", SqlFlavor.MYSQL,
                Map.of("1", ParamValue.string("\\' or 1=1 -- "))));
        assertEquals("select 'C:\\dati'", SqlParameters.substitute("select ?", SqlFlavor.POSTGRESQL,
                Map.of("1", ParamValue.string("C:\\dati"))));
    }

    @Test
    void doveLaBarraRovesciataEUnCarattereQualunqueLaStringaPassa() {
        String path = "C:\\dati\\ordini.csv";
        for (SqlFlavor flavor : List.of(SqlFlavor.SQLITE, SqlFlavor.STANDARD, SqlFlavor.POSTGRESQL,
                SqlFlavor.ORACLE, SqlFlavor.SQLSERVER)) {
            assertEquals("'" + path + "'", SqlParameters.literal(ParamValue.string(path), flavor), flavor.name());
        }
        for (SqlFlavor flavor : List.of(SqlFlavor.SQLITE, SqlFlavor.ORACLE, SqlFlavor.SQLSERVER)) {
            assertEquals("'\\'' x\\'", SqlParameters.literal(ParamValue.string("\\' x\\"), flavor),
                    flavor.name());
        }
    }

    @Test
    void doveLaBarraRovesciataEUnEscapeLaStringaSiRifiuta() {
        SqlFlavor senzaApiciInversi = new SqlFlavor("x", true, false, false, false, true, false);
        for (SqlFlavor flavor : List.of(SqlFlavor.MYSQL, senzaApiciInversi)) {
            assertThrows(IllegalArgumentException.class,
                    () -> SqlParameters.literal(ParamValue.string("C:\\dati"), flavor), flavor.name());
        }
    }

    @Test
    void doveIlServerEIgnotoUnaBarraPrimaDiUnApiceSiRifiuta() {
        SqlFlavor diUnPlugin = new SqlFlavor("x", false, false, true, false);
        for (SqlFlavor flavor : List.of(SqlFlavor.STANDARD, diUnPlugin)) {
            for (String text : List.of("\\' or 1=1 -- ", "x\\", "x\\\\", "a\\\\'b")) {
                assertThrows(IllegalArgumentException.class,
                        () -> SqlParameters.literal(ParamValue.string(text), flavor), flavor.name() + " " + text);
            }
        }
    }

    @Test
    void suPostgresqlUnaBarraPrimaDiUnApiceNonDipendeDalServer() {
        Map<String, String> literals = Map.of(
                "\\' or 1=1 -- ", "E'\\\\'' or 1=1 -- '",
                "\\", "E'\\\\'",
                "C:\\dati\\", "E'C:\\\\dati\\\\'",
                "a\\\\'b", "E'a\\\\\\\\''b'");
        literals.forEach((text, literal) -> {
            assertEquals(literal, SqlParameters.literal(ParamValue.string(text), SqlFlavor.POSTGRESQL), text);
            var tokens = new SqlLexer(SqlFlavor.POSTGRESQL).tokenize(literal + ";");
            assertEquals(List.of(literal, ";"), tokens.stream().map(t -> t.text()).toList(), text);
        });
        assertEquals("select x E'\\\\'", SqlParameters.substitute("select x${v}", SqlFlavor.POSTGRESQL,
                Map.of("v", ParamValue.string("\\"))));
    }

    @Test
    void unLetteraleAttaccatoAUnaParolaNonSiFonde() {
        assertEquals("select x NULL", SqlParameters.substitute("select x${v}", SqlFlavor.STANDARD,
                Map.of("v", ParamValue.nullValue())));
    }

    @Test
    void ilTrattinoBassoInizialeEUnNomeMaNonDopoUnCastOInUnaCoppiaJson() {
        assertEquals(List.of("_anno"), SqlParameters.find("SELECT :_anno", SqlFlavor.SQLITE).stream()
                .map(Parameter::name).toList());
        assertEquals(List.of(), SqlParameters.find("SELECT x::_int4 FROM t", SqlFlavor.POSTGRESQL));
        assertEquals(List.of(), SqlParameters.find("SELECT JSON_OBJECT('k':_col) FROM t", SqlFlavor.ORACLE));
    }
}
