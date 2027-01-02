package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import org.junit.jupiter.api.Test;

class PlsqlDeclarationsTest {
    @Test
    void parametriDichiarazioniRecordECicli() {
        var found = PlsqlDeclarations.parse("""
                PROCEDURE p (a IN NUMBER, b IN OUT NOCOPY VARCHAR2 DEFAULT 'x') IS
                    TYPE t_riga IS RECORD (id NUMBER(10,2), nome VARCHAR2(10));
                    r t_riga;  -- commento con x NUMBER;
                    e emp%ROWTYPE;
                    CURSOR c IS SELECT 1 FROM dual;
                BEGIN
                    FOR i IN 1 .. 3 LOOP
                        e.ename := 'z';
                    END LOOP;
                END;
                """);
        assertEquals(List.of("a", "b", "r", "e", "i"), List.copyOf(found.keySet()));
        assertEquals("varchar2", found.get("b").type());
        assertEquals(List.of("id", "nome"), List.copyOf(found.get("r").fields()));
        assertEquals("emp%rowtype", found.get("e").type());
        assertEquals(List.of("ename"), List.copyOf(found.get("e").fields()));
        assertFalse(found.containsKey("x"));
    }
}
