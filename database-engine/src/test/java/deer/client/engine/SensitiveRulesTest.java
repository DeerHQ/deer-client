package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class SensitiveRulesTest {

    private static SensitiveRules.Rule rule(String id) {
        return SensitiveRules.builtIn().stream().filter(r -> r.id().equals(id)).findFirst().orElseThrow();
    }

    private static void check(String id, List<String> valid, List<String> invalid) {
        for (String v : valid) {
            assertTrue(rule(id).matches().test(v), id + ": " + v);
        }
        for (String v : invalid) {
            assertFalse(rule(id).matches().test(v), id + ": " + v);
        }
    }

    @Test
    void ogniRegolaDistingueValidiNonValidiESimili() {
        check("email", List.of("mario.rossi@example.com", "scrivi a a_b+c@mail.example.it oggi"),
                List.of("mario@localhost", "@example.com", "prezzo 3@2.50", "mario.example.com"));
        check("phone", List.of("+39 333 1234567", "333 123 4567", "06 12345678", "0039 06 1234567"),
                List.of("12345678", "2024-01-31", "10.000,50", "ordine 333 123 4567 bis"));
        check("iban", List.of("IT60X0542811101000000123456", "bonifico su GB82 WEST 1234 5698 7654 32"),
                List.of("IT61X0542811101000000123456", "IT00ABCDEFGHIJKLMNOPQRS", "AB12"));
        check("card", List.of("4111 1111 1111 1111", "5500-0000-0000-0004"),
                List.of("4111 1111 1111 1112", "0000000000000000", "1234567812345670", "12345"));
        check("taxCode", List.of("RSSMRA80A01H501U", "cf rssmra80a01h501u del cliente"),
                List.of("RSSMRA80A01H501X", "ABCDEF12G34H567I", "RSSMRA80A01H501"));
    }

    @Test
    void laColonnaHaPercentualeESicurezza() {
        assertEquals(new SensitiveScan.Finding("email", 100, SensitiveScan.Confidence.HIGH),
                SensitiveScan.finding(rule("email"), 10, 10));
        assertEquals(SensitiveScan.Confidence.LOW, SensitiveScan.finding(rule("taxCode"), 1, 100).confidence());
        assertNull(SensitiveScan.finding(rule("card"), 1, 100));
        assertNull(SensitiveScan.finding(rule("email"), 0, 100));
    }

    @Test
    void leRegoleDellUtente() {
        assertTrue(SensitiveRules.custom("matricola = ^M-\\d{4}$\n\n").getFirst().matches().test("M-0042"));
    }
}
