package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.db.ValueKind;
import java.sql.Types;
import org.junit.jupiter.api.Test;

class SqlServerGrigliaTest {

    @Test
    void uniqueidentifierEUnUuid() {
        assertEquals(ValueKind.UUID, new SqlServerPlugin().valueKind(Types.CHAR, "uniqueidentifier"));
        assertEquals(ValueKind.PLAIN, new SqlServerPlugin().valueKind(Types.NVARCHAR, "nvarchar"));
    }
}
