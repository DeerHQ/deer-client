package deer.client.app.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Quale ramo del navigator rileggere dopo un DDL eseguito nell'editor. */
class DdlTargetTest {

    private static Optional<String> schema(String sql) {
        return DdlTarget.of(sql).map(t -> t.schema() == null ? "<connessione>" : t.schema());
    }

    @Test
    void leQueryEIDatiNonCambianoLaStruttura() {
        assertTrue(DdlTarget.of("SELECT 1").isEmpty());
        assertTrue(DdlTarget.of("insert into t values (1)").isEmpty());
        assertTrue(DdlTarget.of("").isEmpty());
        assertTrue(DdlTarget.of(null).isEmpty());
    }

    @Test
    void loSchemaSiLeggeDalNomeQualificato() {
        assertEquals(Optional.of("vendite"), schema("CREATE TABLE vendite.ordini (id int)"));
        assertEquals(Optional.of("Vendite Nord"), schema("create or replace view \"Vendite Nord\".v as select 1"));
        assertEquals(Optional.of("dbo"), schema("ALTER TABLE [dbo].[t] ADD c int"));
        assertEquals(Optional.of("negozio"), schema("-- commento\nDROP TABLE IF EXISTS `negozio`.`t`;"));
        assertEquals(Optional.of("s"), schema("CREATE UNIQUE INDEX CONCURRENTLY i ON s.t (a)"));
    }

    @Test
    void senzaSchemaOSulloSchemaStessoSiRileggeLaConnessione() {
        assertEquals(Optional.of("<connessione>"), schema("CREATE TABLE t (id int)"));
        assertEquals(Optional.of("<connessione>"), schema("CREATE SCHEMA nuovo"));
        assertEquals(Optional.of("<connessione>"), schema("DROP USER prova"));
        assertEquals(Optional.of("<connessione>"), schema("/* x */ CREATE"));
    }
}
