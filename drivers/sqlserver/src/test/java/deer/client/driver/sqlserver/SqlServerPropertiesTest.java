package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import org.junit.jupiter.api.Test;

class SqlServerPropertiesTest {

    @Test
    void ilTipoSiConservaEGliApiciRestano() {
        assertEquals("DECLARE @value decimal(10, 2) = N'1.50';\nEXEC p @name = N'l''a', @value = @value,"
                + " @level0type = N'SCHEMA', @level0name = N'dbo'", SqlServerProperties.write("p",
                Map.of("level0type", "SCHEMA", "level0name", "dbo"), "l'a", "1.50", "decimal(10, 2)"));
    }
}
