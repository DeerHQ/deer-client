package deer.client.driver.mysql;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.ValueKind;
import java.sql.Types;
import java.util.List;
import org.junit.jupiter.api.Test;

class MySqlGrigliaTest {

    @Test
    void iValoriDiUnaColonnaEnumSiLeggonoDallaDefinizione() {
        assertEquals(List.of("piccolo", "medio", "grande"), MySqlFamilyPlugin.parseEnum("enum('piccolo','medio','grande')"));
        assertEquals(List.of("l'altro", "a,b", "x\\y"), MySqlFamilyPlugin.parseEnum("enum('l''altro','a,b','x\\\\y')"));
        assertEquals(List.of(""), MySqlFamilyPlugin.parseEnum("enum('')"));
        assertEquals(List.of(), MySqlFamilyPlugin.parseEnum("varchar(10)".replace("(10)", "")));
        assertEquals(List.of(), MySqlFamilyPlugin.parseEnum(null));
    }

    @Test
    void jsonEPredefinitiDelGenereDeiValori() {
        assertEquals(ValueKind.JSON, new MySqlPlugin().valueKind(Types.LONGVARCHAR, "JSON"));
        assertEquals(ValueKind.PLAIN, new MariaDbPlugin().valueKind(Types.CHAR, "CHAR"));
    }
}
