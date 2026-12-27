package deer.client.db.nosql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.SslMode;
import deer.client.core.SslSettings;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class NoSqlBasiTest {

    @Test
    void laRegolaDelleConfermeÈUnaSola() {
        assertEquals(WriteGate.Decision.RUN, WriteGate.decide(CommandRisk.READ, false));
        assertEquals(WriteGate.Decision.RUN, WriteGate.decide(CommandRisk.READ, true));
        assertEquals(WriteGate.Decision.CONFIRM, WriteGate.decide(CommandRisk.WRITE, false));
        assertEquals(WriteGate.Decision.CONFIRM_TWICE, WriteGate.decide(CommandRisk.DANGEROUS, false));
        assertEquals(WriteGate.Decision.REFUSE, WriteGate.decide(CommandRisk.WRITE, true));
        assertEquals(WriteGate.Decision.REFUSE, WriteGate.decide(CommandRisk.DANGEROUS, true));
        DocumentCommand write = new DocumentCommand(DocumentCommand.Operation.DELETE_ONE, "c", List.of("{}"),
                Map.of(), true, "x");
        assertEquals(WriteGate.Decision.CONFIRM, WriteGate.decide(write, false));
        assertEquals(WriteGate.Decision.REFUSE, WriteGate.decide(write, true));
        assertTrue(WriteGate.secondConfirmation("FLUSHALL", " flushall "));
        assertFalse(WriteGate.secondConfirmation("FLUSHALL", "FLUSHDB"));
        assertFalse(WriteGate.secondConfirmation("FLUSHALL", null));
        assertFalse(WriteGate.secondConfirmation("", ""));
    }

    @Test
    void iDocumentiInGrigliaHannoUnaColonnaPerCampoDiPrimoLivello() {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("_id", new TypedValue("objectId", "abc"));
        a.put("nome", "Ada");
        a.put("tags", List.of("x", 2L));
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("_id", 7);
        b.put("indirizzo", Map.of("citta", "Roma"));
        b.put("nome", null);
        b.put("prezzo", new BigDecimal("9.90"));
        b.put("peso", 2.0);
        DocumentTable t = DocumentTable.of(List.of(new StoredDocument(a, "{}"), new StoredDocument(b, "{}")));
        assertEquals(List.of("_id", "nome", "tags", "indirizzo", "prezzo", "peso"), t.columns());
        assertEquals("abc", t.rows().get(0).get(0));
        assertEquals("[\"x\", 2]", t.rows().get(0).get(2));
        assertNull(t.rows().get(0).get(3), "campo assente: cella vuota");
        assertEquals("null", t.rows().get(1).get(1), "campo null: il testo null");
        assertEquals("{\"citta\": \"Roma\"}", t.rows().get(1).get(3));
        assertEquals("9.90", t.rows().get(1).get(4));
        assertEquals("2.0", t.rows().get(1).get(5));
        assertEquals("objectId", NoSqlValues.typeName(a.get("_id")));
        assertEquals("array", NoSqlValues.typeName(a.get("tags")));
        assertTrue(NoSqlValues.display("x".repeat(2000)).length() <= NoSqlValues.MAX_CELL + 1);
    }

    @Test
    void unFileJsonSiDivideInDocumentiChePoiSiRiscrivono() throws Exception {
        String array = "﻿[\n {\"a\": 1, \"s\": \"} , {\"},\n {\"b\": [1, {\"c\": 2}]}\n]\n";
        assertEquals(List.of("{\"a\": 1, \"s\": \"} , {\"}", "{\"b\": [1, {\"c\": 2}]}"),
                JsonDocumentFiles.split(array));
        assertEquals(List.of("{\"a\":1}", "{\"a\":2}"), JsonDocumentFiles.split("{\"a\":1}\n{\"a\":2}\n"));
        assertEquals(List.of(), JsonDocumentFiles.split("[]"));
        assertEquals(List.of(), JsonDocumentFiles.split("  "));
        for (String bad : List.of("[1, 2]", "{\"a\": 1", "[{\"a\":1}", "[{}] x", "\"testo\"")) {
            assertThrows(IllegalArgumentException.class, () -> JsonDocumentFiles.split(bad), bad);
        }
        for (JsonDocumentFiles.Format f : JsonDocumentFiles.Format.values()) {
            StringWriter w = new StringWriter();
            JsonDocumentFiles.begin(w, f);
            JsonDocumentFiles.write(w, f, "{\"a\": 1}", true);
            JsonDocumentFiles.write(w, f, "{\"b\":\n 2}", false);
            JsonDocumentFiles.end(w, f);
            assertEquals(List.of("{\"a\": 1}", "{\"b\":  2}"), JsonDocumentFiles.split(w.toString()), f.name());
        }
    }

    @Test
    void laRigaDellaConsoleSiDivideConLeVirgolette() {
        KeyValueDialect d = new KeyValueDialect() {
            @Override
            public CommandRisk classify(List<String> command) {
                return CommandRisk.READ;
            }

            @Override
            public List<String> render(KeyEdit edit) {
                return List.of();
            }
        };
        assertEquals(List.of("HSET", "k", "campo uno", "it's"), d.tokenize("  HSET k \"campo uno\" \"it's\"  "));
        assertEquals("HSET k \"campo uno\" \"it's\"", d.display(List.of("HSET", "k", "campo uno", "it's")));
        assertTrue(d.unsupported(List.of("GET", "x")).isEmpty());
    }

    @Test
    void ilContestoTlsSeguitaLaModalitàDelProfilo() throws Exception {
        assertTrue(TlsContexts.context(SslSettings.NONE).isEmpty());
        assertTrue(TlsContexts.context(new SslSettings(SslMode.DISABLE, "", "", "")).isEmpty());
        assertTrue(TlsContexts.context(new SslSettings(SslMode.REQUIRE, "", "", "")).isPresent());
        assertTrue(TlsContexts.context(new SslSettings(SslMode.VERIFY_FULL, "", "", "")).isPresent());
        assertTrue(TlsContexts.verifyHostname(new SslSettings(SslMode.VERIFY_FULL, "", "", "")));
        assertFalse(TlsContexts.verifyHostname(new SslSettings(SslMode.VERIFY_CA, "", "", "")));
        assertThrows(java.io.IOException.class, () -> TlsContexts.context(
                new SslSettings(SslMode.VERIFY_CA, "/non/esiste/ca.pem", "", "")));
        assertThrows(java.security.GeneralSecurityException.class, () -> TlsContexts.context(
                new SslSettings(SslMode.VERIFY_FULL, "", "/x/cert.pem", "")));
    }
}
