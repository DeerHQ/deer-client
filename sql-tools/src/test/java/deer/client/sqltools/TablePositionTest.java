package deer.client.sqltools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.ScriptModel;
import deer.client.sql.SqlFlavor;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Dove va il nome di una tabella il completamento si apre dalla prima lettera. */
class TablePositionTest {
    @ParameterizedTest
    @ValueSource(strings = {
        "select * from c",
        "SELECT * FROM\n  cl",
        "select * from /* quale? */ c",
        "select * from clienti join o",
        "select * from a left outer join o",
        "select * from a natural join o",
        "select * from a cross join lateral g",
        "insert into c",
        "insert or replace into c",
        "insert ignore into c",
        "replace into c",
        "merge into c",
        "update c",
        "update only c",
        "update or ignore c",
        "with x as (select 1) update c",
        "explain update c",
        "delete from c",
        "select * from a, b",
        "select * from a x, s.b as y, c",
        "select * from (select 1, 2) x, c",
        "select * from generate_series(1, 2) g, c",
        "select * from a join b on a.id = b.id, c",
        "update t set a = 1, b = 2 from c",
        "select * from \"C",
        "select * from a, \"c",
        "select * from public.c",
        "select * from \"Vendite\".c",
        "select * from db.public.c",
        "select * from public.\"c",
        "update public.c",
        "select (select max(id) from c",
        "select * from a where id in (select a_id from c",
        "select 1; select * from c",
    })
    void doveVaUnaTabella(String before) {
        assertTrue(matches(before, SqlFlavor.POSTGRESQL), before);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "",
        "s",
        "select c",
        "select * from ",
        "select * from clienti c",
        "select * from clienti as c",
        "select * from public.clienti c",
        "select * from \"clienti\" c",
        "select * from \"clienti\" \"c",
        "select * from (select 1) x",
        "select * from a join b o",
        "update clienti c",
        "insert into clienti v",
        "select * from a where x = 1 and c",
        "select * from a order by x, c",
        "select a, c",
        "update t set a = 1, c",
        "insert into t (a, c",
        "select * from a join b using (x, y",
        "select 'from c",
        "select $$from c",
        "-- select * from c",
        "/* from c",
        "select * from a -- from c",
        "select * from \"a from c",
        "select * from :c",
        "select * from 1",
        "select * from t; c",
        "select extract(year from c",
        "select trim(both from c",
        "select * from a where x is distinct from c",
        "select * from a where x is not distinct from c",
        "revoke select on t from r",
        "copy t from s",
        "fetch next from c",
        "select * into v",
        "select * from a for update n",
        "select * from a for no key update n",
        "insert into t values (1) on conflict (id) do update s",
        "insert into t values (1) on duplicate key update c",
        "create table t (a int references b on update c",
        "create trigger g after update o",
        "grant select, update o",
        "merge into t using s on t.id = s.id when matched then update s",
        "select * from a.from c",
    })
    void altrove(String before) {
        assertFalse(matches(before, SqlFlavor.POSTGRESQL), before);
    }

    @ParameterizedTest
    @ValueSource(strings = {"select * from `c", "select * from a, [c", "select * from `negozio`.c"})
    void conLeVirgoletteDiMysqlESqlite(String before) {
        assertTrue(matches(before, SqlFlavor.SQLITE), before);
    }

    @Test
    void inUnoScriptLungoSiLeggeSoloLIstruzioneAlCursore() {
        String previous = "select * from clienti;\n".repeat(20_000);
        String script = previous + "select * from c;\n" + previous;
        ScriptModel model = ScriptModel.of(script, SqlFlavor.POSTGRESQL);
        int caret = previous.length() + "select * from c".length();
        assertEquals(Optional.of("select * from c"), TablePosition.statementBefore(model, caret));
        assertTrue(TablePosition.matches(model, caret));
    }

    @Test
    void unIstruzioneEnormeNonSiLegge() {
        String script = "select " + "a, ".repeat(TablePosition.STATEMENT_LIMIT / 3) + "b from c";
        ScriptModel model = ScriptModel.of(script, SqlFlavor.POSTGRESQL);
        assertEquals(Optional.empty(), TablePosition.statementBefore(model, script.length()));
        assertFalse(TablePosition.matches(model, script.length()));
    }

    @Test
    void senzaIstruzioniPronteNonSiRisponde() {
        assertFalse(TablePosition.matches((ScriptModel) null, 3));
    }

    /** Come lo chiede l'editor: dalle istruzioni dello script. */
    private static boolean matches(String script, SqlFlavor flavor) {
        return TablePosition.matches(ScriptModel.of(script, flavor), script.length());
    }
}
