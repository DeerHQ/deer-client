package deer.client.app.notebook;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.I18n;
import deer.client.db.ColumnInfo;
import deer.client.sql.SqlFlavor;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

class NotebookVariablesTest {
    private static final NotebookVariables.FirstRow TOP = new NotebookVariables.FirstRow(
            List.of("id", "nome", "totale", "attivo", "nota"),
            List.of(Types.INTEGER, Types.VARCHAR, Types.DECIMAL, Types.BOOLEAN, Types.VARCHAR),
            Arrays.asList(7, "D'Angelo", new BigDecimal("1250.50"), true, null), Set.of());

    private static Function<String, Optional<NotebookVariables.FirstRow>> rows(
            Map<String, NotebookVariables.FirstRow> m) {
        return label -> m.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(label))
                .map(Map.Entry::getValue).findFirst();
    }

    @Test
    void leVariabiliDiventanoLetteraliSql() throws Exception {
        String sql = "SELECT * FROM ordini WHERE cliente_id = ${top.id} AND nome = ${top.nome}"
                + " AND totale > ${ top . totale } AND attivo = ${top.attivo} AND nota IS ${top.nota}";
        assertEquals("SELECT * FROM ordini WHERE cliente_id = 7 AND nome = 'D''Angelo' AND totale > 1250.50"
                + " AND attivo = TRUE AND nota IS NULL", NotebookVariables.substitute(sql, "q2",
                        rows(Map.of("top", TOP))));
    }

    @Test
    void nomiDiCellaEColonnaSenzaBadareAlleMaiuscole() throws Exception {
        assertEquals("SELECT 7", NotebookVariables.substitute("SELECT ${TOP.ID}", null, rows(Map.of("top", TOP))));
    }

    @Test
    void unTestoNumericoSalvatoNelFileEntraComeNumero() throws Exception {
        Notebook.Result saved = new Notebook.Result("2026-12-13T10:00:00Z", 1, false, null, null, List.of(
                new Notebook.Column("n", "INTEGER", Types.INTEGER), new Notebook.Column("s", "TEXT", Types.VARCHAR)),
                List.of(), List.of(List.of("42", "42")));
        NotebookVariables.FirstRow row = NotebookVariables.FirstRow.of(saved).orElseThrow();
        assertEquals("SELECT 42, '42'", NotebookVariables.substitute("SELECT ${q.n}, ${q.s}", null,
                rows(Map.of("q", row))));
    }

    @Test
    void unValoreMascheratoNelFileNonSiUsa() {
        Notebook.Result saved = new Notebook.Result("2026-12-13T10:00:00Z", 1, false, null, null,
                List.of(new Notebook.Column("email", "TEXT", Types.VARCHAR)), List.of("email"),
                List.of(List.of("•••")));
        NotebookVariables.FirstRow row = NotebookVariables.FirstRow.of(saved).orElseThrow();
        var e = assertThrows(NotebookVariables.VariableException.class, () -> NotebookVariables.substitute(
                "SELECT ${c.email}", null, rows(Map.of("c", row))));
        assertTrue(e.getMessage().contains("mascherato"), e.getMessage());
    }

    @Test
    void dopoLaRiaperturaSoloLaColonnaAbbreviataRichiedeUnaNuovaEsecuzione() throws Exception {
        String whole = "a".repeat(NotebookResults.MAX_VALUE_LENGTH - 1) + "…";
        Notebook.Result result = NotebookResults.rows(List.of(new ColumnInfo("descrizione", "TEXT", Types.VARCHAR),
                        new ColumnInfo("nota", "TEXT", Types.VARCHAR), new ColumnInfo("id", "INTEGER", Types.INTEGER)),
                List.of(List.of("a".repeat(3000), whole, 7)), false, new boolean[3], Instant.EPOCH);
        var book = new Notebook(Notebook.FORMAT, "Prova", null, List.of(new Notebook.Cell("1", Notebook.Kind.SQL,
                "sede", null, "SELECT descrizione, nota, id FROM ordini", null, result)));
        var saved = NotebookFile.fromJson(NotebookFile.toJson(book)).cell("sede").orElseThrow().result();
        var source = rows(Map.of("sede", NotebookVariables.FirstRow.of(saved).orElseThrow()));
        var error = assertThrows(NotebookVariables.VariableException.class, () -> NotebookVariables.substitute(
                "SELECT length(${sede.descrizione})", null, source));
        assertEquals(I18n.t("notebook.var.preview", "${sede.descrizione}", "sede"), error.getMessage());
        assertTrue(error.getMessage().contains("${sede.descrizione}"));
        assertEquals("SELECT '" + whole + "', 7", NotebookVariables.substitute(
                "SELECT ${sede.nota}, ${sede.id}", null, source));
    }

    @Test
    void ilTestoInMemoriaRestaInteroAncheSeFinisceProprioConIPuntini() throws Exception {
        String text = "a".repeat(NotebookResults.MAX_VALUE_LENGTH) + "…";
        var live = new NotebookVariables.FirstRow(List.of("nota"), List.of(Types.VARCHAR), List.of(text), Set.of());
        assertEquals("SELECT '" + text + "'", NotebookVariables.substitute("SELECT ${q.nota}", null,
                rows(Map.of("q", live))));
    }

    @Test
    void unFileGiaEsistenteConUnaNotaTroncataRichiedeLaRiesecuzione() {
        Notebook.Result saved = new Notebook.Result("2026-12-13T10:00:00Z", 1, false, null, null,
                List.of(new Notebook.Column("nota", "TEXT", Types.VARCHAR)), List.of(),
                List.of(List.of("x".repeat(2000) + "…")));
        var source = rows(Map.of("q", NotebookVariables.FirstRow.of(saved).orElseThrow()));
        assertThrows(NotebookVariables.VariableException.class,
                () -> NotebookVariables.substitute("SELECT ${Q.NOTA}", null, source));
    }

    @Test
    void cellaMancanteColonnaMancanteOCellaStessaSonoErrori() {
        var missing = assertThrows(NotebookVariables.VariableException.class,
                () -> NotebookVariables.substitute("SELECT ${altra.id}", null, rows(Map.of("top", TOP))));
        assertTrue(missing.getMessage().contains("altra"));
        var column = assertThrows(NotebookVariables.VariableException.class,
                () -> NotebookVariables.substitute("SELECT ${top.manca}", null, rows(Map.of("top", TOP))));
        assertTrue(column.getMessage().contains("manca") && column.getMessage().contains("nome"));
        assertThrows(NotebookVariables.VariableException.class,
                () -> NotebookVariables.substitute("SELECT ${top.id}", "top", rows(Map.of("top", TOP))));
    }

    @Test
    void unaCellaSenzaRigheOInErroreNonDaValori() {
        Notebook.Result empty = new Notebook.Result("2026-12-13T10:00:00Z", 0, false, null, null,
                List.of(new Notebook.Column("n", "INTEGER", Types.INTEGER)), List.of(), List.of());
        assertTrue(NotebookVariables.FirstRow.of(empty).isEmpty());
        assertTrue(NotebookVariables.FirstRow.of(NotebookResults.error("boom", java.time.Instant.now())).isEmpty());
        assertTrue(NotebookVariables.FirstRow.of(null).isEmpty());
    }

    @Test
    void unTestoSenzaVariabiliRestaUguale() throws Exception {
        String sql = "SELECT '$' || x, '{a.b}' FROM t";
        assertEquals(sql, NotebookVariables.substitute(sql, null, l -> Optional.empty()));
        assertEquals(List.of("a", "b"), NotebookVariables.references("${a.x} ${b.y} ${a.z}"));
    }

    @Test
    void iLetteraliNonLascianoUscireApici() {
        assertEquals("'x'' OR ''1''=''1'", NotebookVariables.literal("x' OR '1'='1", Types.VARCHAR));
        assertEquals("'12abc'", NotebookVariables.literal("12abc", Types.INTEGER));
        assertEquals("-3.5", NotebookVariables.literal(-3.5, Types.DOUBLE));
    }

    @Test
    void unBooleanoSiScriveComeVuoleIlMotoreDellaCella() throws Exception {
        assertEquals("WHERE attivo = 1", NotebookVariables.substitute("WHERE attivo = ${top.attivo}", null,
                rows(Map.of("top", TOP)), new deer.client.app.grid.SqlLiterals.Dialect((s, t) -> s,
                        b -> b ? "1" : "0"), SqlFlavor.STANDARD));
    }

    @Test
    void unBooleanoRestaBooleanoDopoLaRiapertura() throws Exception {
        Notebook.Result result = NotebookResults.rows(List.of(new ColumnInfo("attivo", "BOOLEAN", Types.BOOLEAN),
                        new ColumnInfo("bit", "BIT", Types.BIT), new ColumnInfo("testo", "TEXT", Types.VARCHAR)),
                List.of(List.of(true, false, "true")), false, new boolean[3], Instant.EPOCH);
        var book = new Notebook(Notebook.FORMAT, "Prova", null, List.of(new Notebook.Cell("1", Notebook.Kind.SQL,
                "dati", null, "SELECT 1", null, result)));
        var saved = NotebookFile.fromJson(NotebookFile.toJson(book)).cell("dati").orElseThrow().result();
        var source = rows(Map.of("dati", NotebookVariables.FirstRow.of(saved).orElseThrow()));
        assertEquals("SELECT TRUE, FALSE, 'true'", NotebookVariables.substitute(
                "SELECT ${dati.attivo}, ${dati.bit}, ${dati.testo}", null, source));
    }

    @Test
    void unTestoLettoInParteDalDatabaseNonSiUsa() throws Exception {
        int limit = deer.client.engine.ValueFormatter.LOB_PREVIEW;
        var whole = new NotebookVariables.FirstRow(List.of("nota"), List.of(Types.VARCHAR),
                List.of("a".repeat(limit)), Set.of());
        assertEquals("SELECT '" + "a".repeat(limit) + "'", NotebookVariables.substitute("SELECT ${base.nota}", null,
                rows(Map.of("base", whole))));
        var cut = new NotebookVariables.FirstRow(List.of("nota"), List.of(Types.VARCHAR),
                List.of("a".repeat(limit) + "…"), Set.of());
        var error = assertThrows(NotebookVariables.VariableException.class, () -> NotebookVariables.substitute(
                "SELECT length(${base.nota})", null, rows(Map.of("base", cut))));
        assertEquals(I18n.t("notebook.var.partial", "${base.nota}"), error.getMessage());
    }

    @Test
    void unBinarioNonEntraNellSqlNemmenoDopoLaRiapertura() throws Exception {
        var bytes = new deer.client.engine.ValueFormatter.Binary(new byte[] {0x41, 0x42}, 2);
        var live = new NotebookVariables.FirstRow(List.of("codice"), List.of(Types.BLOB), List.of(bytes), Set.of());
        var saved = NotebookVariables.FirstRow.of(NotebookResults.rows(
                List.of(new ColumnInfo("codice", "BLOB", Types.BLOB)), List.of(List.of(bytes)), false,
                new boolean[1], Instant.EPOCH)).orElseThrow();
        for (var row : List.of(live, saved)) {
            var error = assertThrows(NotebookVariables.VariableException.class, () -> NotebookVariables.substitute(
                    "SELECT typeof(${base.codice})", null, rows(Map.of("base", row))));
            assertEquals(I18n.t("notebook.var.binary", "${base.codice}"), error.getMessage());
        }
        var none = new NotebookVariables.FirstRow(List.of("codice"), List.of(Types.BLOB), Arrays.asList((Object) null),
                Set.of(), true);
        assertEquals("SELECT NULL", NotebookVariables.substitute("SELECT ${base.codice}", null,
                rows(Map.of("base", none))));
    }

    @Test
    void neiTestiNeiNomiENeiCommentiLaVariabileRestaTesto() throws Exception {
        var source = rows(Map.of("top", TOP));
        assertEquals("SELECT '${top.id}' AS esempio, 7 AS n -- ${top.id}", NotebookVariables.substitute(
                "SELECT '${top.id}' AS esempio, ${top.id} AS n -- ${top.id}", "q2", source));
        assertEquals("SELECT 'D''${top.id}', 7 AS \"${top.id}\"", NotebookVariables.substitute(
                "SELECT 'D''${top.id}', ${top.id} AS \"${top.id}\"", "q2", source));
        // Una cella che non c'è, citata solo in un commento, non ferma la query.
        String commented = "SELECT 7 /* esempio: ${assente.n} */ -- ${assente.n}";
        assertEquals(commented, NotebookVariables.substitute(commented, "q2", source));
    }

    @Test
    void ilTestoSiRiconosceComeLoScriveIlMotore() throws Exception {
        var source = rows(Map.of("top", TOP));
        String sql = "SELECT '\\'${top.id}', ${top.id} # ${top.id}\n, ${top.id}";
        assertEquals("SELECT '\\'${top.id}', 7 # ${top.id}\n, 7", NotebookVariables.substitute(sql, null, source,
                deer.client.app.grid.SqlLiterals.Dialect.STANDARD, SqlFlavor.MYSQL));
    }

    @Test
    void unApiceNelNomeDellaColonnaNonApreUnTesto() throws Exception {
        var row = new NotebookVariables.FirstRow(List.of("l'anno", "id"), List.of(Types.INTEGER, Types.INTEGER),
                List.of(2026, 7), Set.of());
        assertEquals("SELECT 2026, 7, 7", NotebookVariables.substitute(
                "SELECT ${top.l'anno}, ${top.id}, ${top.id}", null, rows(Map.of("top", row))));
    }
}
