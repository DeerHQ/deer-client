package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class SqlServerAssembliesTest {
    @Test
    void unFileCheNonEEseguibileNonHaFirme() {
        var none = new SqlServerAssemblies.Signature(false, false, false);
        assertEquals(none, SqlServerAssemblies.signature(new byte[] {1, 2, 3, 4}));
        assertEquals(none, SqlServerAssemblies.signature(new byte[] {'M', 'Z'}));
    }
}
