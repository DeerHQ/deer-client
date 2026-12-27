package deer.client.app.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class JsonFormatterTest {
    @Test
    void indentaOggettiEArray() throws Exception {
        String out = JsonFormatter.prettyPrint("{\"a\":1,\"b\":[true,null,{\"c\":\"x\"}],\"d\":{}}", 2);
        assertEquals("""
                {
                  "a": 1,
                  "b": [
                    true,
                    null,
                    {
                      "c": "x"
                    }
                  ],
                  "d": {}
                }""", out);
    }

    @Test
    void conservaNumeriEEscapeComeSonoScritti() throws Exception {
        String out = JsonFormatter.prettyPrint("[ -0.5e+10 , \"a\\u00e8\\n\\\"\" ,[ ] ]", 0);
        assertEquals("[-0.5e+10,\"a\\u00e8\\n\\\"\",[]]", out);
    }

    @Test
    void accettaValoriSempliciESpazi() throws Exception {
        assertEquals("42", JsonFormatter.prettyPrint("  42 \n", 2));
        assertEquals("\"x\"", JsonFormatter.prettyPrint("\"x\"", 2));
        assertTrue(JsonFormatter.isValid("null"));
    }

    @Test
    void minifyTogliGliSpazi() throws Exception {
        assertEquals("{\"a\":[1,2]}", JsonFormatter.minify("{ \"a\" : [ 1 , 2 ] }"));
    }

    @Test
    void rifiutaIlJsonNonValido() {
        for (String bad : new String[] {"", "{", "[1,]", "{\"a\" 1}", "{a:1}", "01", "1.", "-", "1e", "\"\\x\"",
                "\"a\nb\"", "tru", "[1] 2", "'a'", "{\"a\":1,}", "\"\\u12G4\"", "NaN"}) {
            assertFalse(JsonFormatter.isValid(bad), bad);
        }
    }

    @Test
    void lErroreDiceLaPosizione() {
        JsonFormatter.JsonException e = assertThrows(JsonFormatter.JsonException.class,
                () -> JsonFormatter.prettyPrint("[1, x]", 2));
        assertEquals(4, e.position());
    }

    @Test
    void unJsonTroppoAnnidatoNonFaSaltareLoStack() {
        String deep = "[".repeat(JsonFormatter.MAX_DEPTH + 5) + "]".repeat(JsonFormatter.MAX_DEPTH + 5);
        assertFalse(JsonFormatter.isValid(deep));
        String ok = "[".repeat(100) + "]".repeat(100);
        assertTrue(JsonFormatter.isValid(ok));
    }
}
