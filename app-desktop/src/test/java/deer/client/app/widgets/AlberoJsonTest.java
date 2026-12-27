package deer.client.app.widgets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.TextNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Il documento JSON dell'albero: percorsi, tipi, modifiche e riscrittura valida. */
class AlberoJsonTest {
    private static final String ORDINE = "{\"cliente\":{\"nome\":\"Ada\",\"vip\":true},"
            + "\"righe\":[{\"q\":2,\"prezzo\":1.50},{\"q\":1,\"prezzo\":null}],\"nota a margine\":\"x\"}";

    @Test
    void iPercorsiSonoQuelliDiJsonPath() {
        assertEquals("$", JsonDocument.pathText(List.of()));
        assertEquals("$.righe[1].prezzo", JsonDocument.pathText(List.of("righe", 1, "prezzo")));
        assertEquals("$[\"nota a margine\"]", JsonDocument.pathText(List.of("nota a margine")));
        assertEquals("$[\"a\\\"b\"]", JsonDocument.pathText(List.of("a\"b")));
    }

    @Test
    void iNodiDiconoIlLoroTipo() throws Exception {
        JsonDocument d = JsonDocument.parse(ORDINE);
        assertEquals("object", JsonDocument.typeName(d.at(List.of("cliente"))));
        assertEquals("array", JsonDocument.typeName(d.at(List.of("righe"))));
        assertEquals("string", JsonDocument.typeName(d.at(List.of("cliente", "nome"))));
        assertEquals("boolean", JsonDocument.typeName(d.at(List.of("cliente", "vip"))));
        assertEquals("number", JsonDocument.typeName(d.at(List.of("righe", 0, "q"))));
        assertEquals("null", JsonDocument.typeName(d.at(List.of("righe", 1, "prezzo"))));
        assertNull(d.at(List.of("righe", 5)));
        assertNull(d.at(List.of("cliente", 0)));
    }

    @Test
    void leModificheRiscrivonoJsonValidoCompattoComeLOriginale() throws Exception {
        JsonDocument d = JsonDocument.parse(ORDINE);
        d.set(List.of("cliente", "nome"), JsonDocument.literal("Grace"));
        d.set(List.of("righe", 1, "prezzo"), JsonDocument.literal("2.75"));
        d.addKey(List.of("cliente"), "città", JsonDocument.literal("Londra"));
        d.addItem(List.of("righe"), JsonDocument.literal("{\"q\":3}"));
        d.remove(List.of("nota a margine"));
        String out = d.write();
        assertTrue(!out.contains("\n"), out);
        JsonDocument back = JsonDocument.parse(out);
        assertEquals("Grace", back.at(List.of("cliente", "nome")).asText());
        assertEquals("Londra", back.at(List.of("cliente", "città")).asText());
        assertEquals(2.75, back.at(List.of("righe", 1, "prezzo")).asDouble());
        assertEquals(3, back.at(List.of("righe")).size());
        assertNull(back.at(List.of("nota a margine")));
        assertEquals("1.50", back.at(List.of("righe", 0, "prezzo")).decimalValue().toPlainString(),
                "i decimali non cambiano");
    }

    @Test
    void unTestoIndentatoResteIndentato() throws Exception {
        JsonDocument d = JsonDocument.parse("{\n  \"a\": 1\n}");
        d.set(List.of("a"), JsonDocument.literal("2"));
        assertTrue(d.write().contains("\n"));
    }

    @Test
    void ilValoreScrittoEJsonSeLoAltrimentiStringa() throws Exception {
        assertTrue(JsonDocument.literal("12").isNumber());
        assertTrue(JsonDocument.literal("true").isBoolean());
        assertTrue(JsonDocument.literal("null").isNull());
        assertTrue(JsonDocument.literal("\"12\"").isTextual());
        assertTrue(JsonDocument.literal("[1, 2]").isArray());
        assertEquals("ciao mondo", JsonDocument.literal("ciao mondo").asText());
        assertEquals("{non chiuso", JsonDocument.literal("{non chiuso").asText());
        assertEquals("", JsonDocument.literal("").asText());
    }

    @Test
    void ilTestoDaModificareRidaLoStessoValore() throws Exception {
        for (String s : List.of("12345", "false", "null", "", "[1,2]", "   10  ", "a\nb\rc\td", "due \"virgolette\"",
                "C:\\dati", "\u0000\u001f\u007f\u0085", "però €", "rossa")) {
            JsonNode n = TextNode.valueOf(s);
            String text = JsonDocument.literalText(n);
            assertTrue(text.chars().noneMatch(Character::isISOControl), text);
            assertEquals(n, JsonDocument.literal(text));
        }
        JsonDocument d = JsonDocument.parse("{\"n\":1.50,\"b\":true,\"z\":null,\"o\":{\"r\":\"a\\nb\"},\"l\":[1,\"1\"]}");
        for (String key : List.of("n", "b", "z", "o", "l")) {
            JsonNode n = d.at(List.of(key));
            assertEquals(n, JsonDocument.literal(JsonDocument.literalText(n)));
        }
    }

    @Test
    void unaStringaTraVirgoletteScrittaMaleEUnErrore() {
        for (String s : List.of("\"C:\\dati\"", "\"non chiusa", "\"a\" b")) {
            assertThrows(JsonDocument.JsonEditException.class, () -> JsonDocument.literal(s), s);
        }
    }

    @Test
    void leModificheImpossibiliDiconoPerche() throws Exception {
        JsonDocument d = JsonDocument.parse(ORDINE);
        assertThrows(JsonDocument.JsonEditException.class, () -> d.addKey(List.of("cliente"), "nome",
                JsonDocument.literal("1")));
        assertThrows(JsonDocument.JsonEditException.class, () -> d.addKey(List.of("righe"), "x",
                JsonDocument.literal("1")));
        assertThrows(JsonDocument.JsonEditException.class, () -> d.addKey(List.of("cliente"), "",
                JsonDocument.literal("1")));
        assertThrows(JsonDocument.JsonEditException.class, () -> d.addItem(List.of("cliente"),
                JsonDocument.literal("1")));
        assertThrows(JsonDocument.JsonEditException.class, () -> d.remove(List.of()));
        assertThrows(JsonDocument.JsonEditException.class, () -> d.remove(List.of("righe", 9)));
        assertThrows(JsonDocument.JsonEditException.class, () -> d.set(List.of("manca"), JsonDocument.literal("1")));
        d.set(List.of(), JsonDocument.literal("[1]"));
        assertEquals("[1]", d.write());
    }

    @Test
    void gliErroriDiSintassiDiconoRigaEColonna() {
        JsonDocument.JsonEditException e = assertThrows(JsonDocument.JsonEditException.class,
                () -> JsonDocument.parse("{\n  \"a\": 1,\n  \"b\": }"));
        assertTrue(e.getMessage().startsWith("riga 3, colonna"), e.getMessage());
        assertThrows(JsonDocument.JsonEditException.class, () -> JsonDocument.parse("{\"a\":1} x"));
        assertThrows(JsonDocument.JsonEditException.class, () -> JsonDocument.parse("{\"a\":1,\"a\":2}"),
                "chiavi doppie");
        assertThrows(JsonDocument.JsonEditException.class, () -> JsonDocument.parse("   "));
    }

    @Test
    void ilRiassuntoDeiNodiDiceQuantiFigli() throws Exception {
        JsonDocument d = JsonDocument.parse(ORDINE);
        assertEquals("{ 3 }", JsonTreeView.preview(d.root()));
        assertEquals("[ 2 ]", JsonTreeView.preview(d.at(List.of("righe"))));
        assertEquals("\"Ada\"", JsonTreeView.preview(d.at(List.of("cliente", "nome"))));
    }
}
