package deer.client.app.repo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.MetaKind;
import org.junit.jupiter.api.Test;

class CreatedObjectTest {
    @Test
    void siLeggonoTipoENomeDiCioCheSiCrea() {
        assertEquals(new CreatedObject.Target(MetaKind.PROCEDURE, "dbo", "paga ora"),
                CreatedObject.parse("-- nota\nCREATE OR ALTER PROC dbo.[paga ora] AS SELECT 1").orElseThrow());
        assertEquals(new CreatedObject.Target(MetaKind.PACKAGE, null, "p"),
                CreatedObject.parse("create or replace package body p is end;").orElseThrow());
        assertTrue(CreatedObject.parse("CREATE TABLE t (a int)").isEmpty());
    }
}
