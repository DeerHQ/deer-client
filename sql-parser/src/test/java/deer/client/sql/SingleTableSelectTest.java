package deer.client.sql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class SingleTableSelectTest {
    private static final List<String> CLIENTI = List.of("id", "nome", "email");

    private static SingleTableSelect parse(String sql) {
        return SingleTableSelect.parse(sql, SqlFlavor.STANDARD).orElseThrow();
    }

    private static Optional<SingleTableSelect> tryParse(String sql) {
        return SingleTableSelect.parse(sql, SqlFlavor.STANDARD);
    }

    @Test
    void riconosceUnaLetturaDaUnaSolaTabella() {
        SingleTableSelect s = parse("-- clienti\nselect * from vendite.clienti c where c.id > 3 order by nome;");
        assertEquals("vendite", s.schema());
        assertEquals("clienti", s.table());
        assertEquals("c", s.alias());
        assertEquals(List.of(new SingleTableSelect.Star()), s.items());
    }

    @Test
    void togliLeVirgoletteDegliIdentificatori() {
        SingleTableSelect s = parse("SELECT \"Id\", \"nome \"\"breve\"\"\" FROM \"Dati\".\"Clienti\"");
        assertEquals("Dati", s.schema());
        assertEquals("Clienti", s.table());
        assertEquals(new SingleTableSelect.Column("Id", "Id", true), s.items().get(0));
        assertEquals(new SingleTableSelect.Column("nome \"breve\"", "nome \"breve\"", true), s.items().get(1));
        assertTrue(s.schemaQuoted());
        assertTrue(s.tableQuoted());
    }

    /** Il nome senza virgolette non è quello scritto uguale, è quello che il server legge. */
    @Test
    void unNomeSenzaVirgoletteSiRisolveComeLoLeggeIlServer() {
        List<String> colonne = List.of("id", "Id", "nome", "Nome");
        SingleTableSelect s = parse("select Id, Nome as etichetta from codici");
        List<String> labels = List.of("id", "etichetta");
        assertEquals(Optional.of("id"), s.sourceColumn("id", labels, colonne, IdentifierCase.LOWER));
        assertEquals(Optional.of("nome"), s.sourceColumn("etichetta", labels, colonne, IdentifierCase.LOWER));
        assertEquals(Optional.empty(), s.sourceColumn("id", labels, colonne, IdentifierCase.UNKNOWN));
        SingleTableSelect tra = parse("select \"Id\" from codici");
        assertEquals(Optional.of("Id"), tra.sourceColumn("Id", List.of("Id"), colonne, IdentifierCase.LOWER));
        assertEquals(Optional.of("Prova"), IdentifierCase.LOWER.resolve("Prova", true, List.of("prova", "Prova")));
        assertEquals(Optional.of("prova"), IdentifierCase.LOWER.resolve("Prova", false, List.of("prova", "Prova")));
        assertEquals(Optional.empty(), IdentifierCase.LOWER.resolve("Prova", false, List.of("Prova")));
        assertEquals(Optional.of("PROVA"), IdentifierCase.UPPER.resolve("prova", false, List.of("PROVA", "prova")));
        assertEquals(Optional.empty(), IdentifierCase.UNKNOWN.resolve("prova", false, List.of("PROVA", "prova")));
        assertEquals(Optional.of("Clienti"), IdentifierCase.PRESERVED.resolve("clienti", false, List.of("Clienti")));
        assertEquals("città È", IdentifierCase.LOWER.stored("Città È", false).orElseThrow());
    }

    @Test
    void ilCatalogoScrittoNonSiPerde() {
        SingleTableSelect s = parse("select id from altro.dbo.clienti");
        assertEquals("altro", s.catalog());
        assertEquals("dbo", s.schema());
        assertTrue(tryParse("select id from a.b.c.d").isEmpty());
    }

    @Test
    void rifiutaJoinRaggruppamentiUnioniEDistinct() {
        assertTrue(tryParse("select * from a join b on a.id = b.id").isEmpty());
        assertTrue(tryParse("select * from a, b").isEmpty());
        assertTrue(tryParse("select nome, count(*) from a group by nome").isEmpty());
        assertTrue(tryParse("select id from a union select id from b").isEmpty());
        assertTrue(tryParse("select distinct nome from a").isEmpty());
        assertTrue(tryParse("with x as (select 1) select * from x").isEmpty());
        assertTrue(tryParse("select * from (select * from a) s").isEmpty());
        assertTrue(tryParse("update a set x = 1").isEmpty());
        assertTrue(tryParse("select 1").isEmpty());
    }

    @Test
    void unaSottoqueryNelWhereNonCambiaLaTabella() {
        SingleTableSelect s = parse("select id, nome from clienti where id in (select c from b join d on b.x = d.x)");
        assertEquals("clienti", s.table());
    }

    @Test
    void leEspressioniNonSonoColonneDellaTabella() {
        SingleTableSelect s = parse("select id, upper(nome) as nome, email e, a + b, CAST(nome AS text) from clienti");
        assertEquals(new SingleTableSelect.Column("id", "id"), s.items().get(0));
        assertEquals(new SingleTableSelect.Expression("nome"), s.items().get(1));
        assertEquals(new SingleTableSelect.Column("email", "e"), s.items().get(2));
        assertEquals(new SingleTableSelect.Expression(null), s.items().get(3));
        assertEquals(new SingleTableSelect.Expression(null), s.items().get(4));
    }

    @Test
    void ricollegaLeEtichetteDelRisultatoAlleColonne() {
        SingleTableSelect s = parse("select c.id, email as posta, upper(nome) as nome from clienti c");
        List<String> labels = List.of("ID", "POSTA", "NOME");
        assertEquals(Optional.of("id"), s.sourceColumn("ID", labels, CLIENTI));
        assertEquals(Optional.of("email"), s.sourceColumn("POSTA", labels, CLIENTI));
        assertEquals(Optional.empty(), s.sourceColumn("NOME", labels, CLIENTI));
    }

    @Test
    void conLAsteriscoLeColonneVengonoDallaTabellaMaNonLeRipetute() {
        SingleTableSelect s = parse("select *, cast(nome as text) from clienti");
        List<String> labels = List.of("id", "nome", "email", "nome");
        assertEquals(Optional.of("id"), s.sourceColumn("id", labels, CLIENTI));
        assertEquals(Optional.empty(), s.sourceColumn("nome", labels, CLIENTI));
    }

    @Test
    void senzaAsteriscoUnEtichettaNonDichiarataNonSiModifica() {
        SingleTableSelect s = parse("select id, cast(nome as varchar(20)) from clienti");
        assertEquals(Optional.empty(), s.sourceColumn("nome", List.of("id", "nome"), CLIENTI));
    }

    @Test
    void unQualificatoreDiUnAltraTabellaNonECollegato() {
        SingleTableSelect s = parse("select x.id from clienti c");
        assertEquals(new SingleTableSelect.Expression(null), s.items().getFirst());
        assertNull(parse("select top 10 id from clienti").alias());
    }
}
