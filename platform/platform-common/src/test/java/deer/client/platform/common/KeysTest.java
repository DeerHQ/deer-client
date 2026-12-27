package deer.client.platform.common;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class KeysTest {
    @Test
    void laCodificaEsadecimaleConservaICaratteriSpeciali() {
        char[] secret = "pà$$ \"wörd\"\n;rm -rf".toCharArray();
        assertArrayEquals(secret, Keys.decode(Keys.encode(secret)));
    }

    @Test
    void unaChiaveConCaratteriDaShellSiRifiuta() {
        assertThrows(IllegalArgumentException.class, () -> Keys.check("a b"));
        assertThrows(IllegalArgumentException.class, () -> Keys.check("x\"; rm"));
        Keys.check("connection:0f4a-11");
    }
}
