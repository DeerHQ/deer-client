package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.sql.Array;
import java.lang.reflect.Proxy;
import org.junit.jupiter.api.Test;

class OracleCompositeTest {
    @Test
    void unaCollezioneDiventaJsonValido() {
        Array a = (Array) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Array.class},
                (p, m, args) -> new Object[] {1, null, "a\"b"});
        assertEquals("[1,null,\"a\\\"b\"]", OracleComposite.text(a));
        assertNull(OracleComposite.text("testo"));
    }
}
