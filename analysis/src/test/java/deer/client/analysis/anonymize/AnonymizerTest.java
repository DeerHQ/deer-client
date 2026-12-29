package deer.client.analysis.anonymize;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AnonymizerTest {
    private static byte[] secret(int seed) {
        byte[] s = new byte[32];
        for (int i = 0; i < s.length; i++) {
            s[i] = (byte) (seed * 31 + i);
        }
        return s;
    }

    @Test
    void loStessoValoreDaLoStessoRisultatoEUnAltroSegretoNo() {
        try (Anonymizer a = new Anonymizer(secret(1)); Anonymizer b = new Anonymizer(secret(1));
                Anonymizer c = new Anonymizer(secret(2))) {
            Object x = a.mask(MaskStrategy.EMAIL, "mario.rossi@posta.it", 0);
            assertEquals(x, a.mask(MaskStrategy.EMAIL, "mario.rossi@posta.it", 0));
            assertEquals(x, b.mask(MaskStrategy.EMAIL, "mario.rossi@posta.it", 0));
            assertNotEquals(x, c.mask(MaskStrategy.EMAIL, "mario.rossi@posta.it", 0));
            // Un numero è lo stesso valore con qualunque tipo Java: una chiave esterna BIGINT e una chiave INTEGER.
            assertEquals(String.valueOf(a.mask(MaskStrategy.NUMBER, 42, 0)),
                    String.valueOf(a.mask(MaskStrategy.NUMBER, 42L, 0)));
        }
    }

    @Test
    void ilFormatoResta() {
        try (Anonymizer a = new Anonymizer(secret(3))) {
            String iban = (String) a.mask(MaskStrategy.IBAN, "IT60 X054 2811 1010 0000 0123 456", 0);
            assertTrue(iban.matches("IT\\d{2} [A-Z]\\d{3} \\d{4} \\d{4} \\d{4} \\d{4} \\d{3}"), iban);
            String flat = iban.replace(" ", "");
            assertEquals(1, Anonymizer.mod97(flat.substring(4) + flat.substring(0, 4)));
            String phone = (String) a.mask(MaskStrategy.PHONE, "+39 347-123 4567", 0);
            assertTrue(phone.matches("\\+39 3\\d{2}-\\d{3} \\d{4}"), phone);
            String text = (String) a.mask(MaskStrategy.TEXT, "RSSMRA80A01F205X", 0);
            assertTrue(text.matches("[A-Z]{6}\\d{2}[A-Z]\\d{2}[A-Z]\\d{3}[A-Z]"), text);
            String full = (String) a.mask(MaskStrategy.FULL_NAME, "ROSSI, MARIO", 0);
            assertTrue(full.matches("[A-Z]+, [A-Z]+"), full);
            LocalDate d = (LocalDate) a.mask(MaskStrategy.DATE_SHIFT, LocalDate.of(1980, 5, 17), 0);
            assertNotEquals(LocalDate.of(1980, 5, 17), d);
            assertTrue(Math.abs(d.toEpochDay() - LocalDate.of(1980, 5, 17).toEpochDay()) <= 400);
            String isoText = (String) a.mask(MaskStrategy.DATE_SHIFT, "1980-05-17 10:30", 0);
            assertTrue(isoText.matches("\\d{4}-\\d{2}-\\d{2} 10:30"), isoText);
            BigDecimal money = (BigDecimal) a.mask(MaskStrategy.NUMBER, new BigDecimal("-1234.50"), 0);
            assertEquals(2, money.scale());
            assertTrue(money.signum() < 0);
            assertEquals(4, money.abs().toBigInteger().toString().length());
            a.limitEmail("ab@posta.it", 16);
            String shortMail = (String) a.mask(MaskStrategy.EMAIL, "ab@posta.it", 0);
            assertTrue(shortMail.matches("[a-z0-9]{1,4}@example\\.(com|org|net)"), shortMail);
            assertEquals(shortMail, a.mask(MaskStrategy.EMAIL, "ab@posta.it", 16));
            assertThrows(IllegalArgumentException.class, () -> a.mask(MaskStrategy.EMAIL, "cd@posta.it", 12));
            assertNull(a.mask(MaskStrategy.EMAIL, null, 0));
            assertNull(a.mask(MaskStrategy.NULL, "x", 0));
        }
    }

    @Test
    void valoriDiversiDannoValoriDiversiEMaiUnOriginale() {
        try (Anonymizer a = new Anonymizer(secret(4))) {
            List<Object> ids = new ArrayList<>();
            for (int i = 1; i <= 999; i++) {
                ids.add(i);
            }
            a.avoid(MaskStrategy.NUMBER, ids);
            Set<String> out = new HashSet<>();
            for (Object id : ids) {
                Object m = a.mask(MaskStrategy.NUMBER, id, 0);
                assertTrue(out.add(Anonymizer.normalize(m)), "doppione: " + m);
                assertFalse(ids.contains(m), "valore originale: " + m);
            }
        }
    }

    @Test
    void ilSegretoChiusoNonSiUsaPiu() {
        Anonymizer a = new Anonymizer(secret(5));
        a.close();
        assertThrows(IllegalStateException.class, () -> a.mask(MaskStrategy.TEXT, "x", 0));
        assertThrows(IllegalArgumentException.class, () -> new Anonymizer(new byte[4]));
    }

    @Test
    void laStrategiaSiIndovinaDalNomeEDalTipo() {
        assertEquals(MaskStrategy.EMAIL, MaskStrategy.guess("email_cliente", Types.VARCHAR));
        assertEquals(MaskStrategy.PHONE, MaskStrategy.guess("telefono", Types.VARCHAR));
        assertEquals(MaskStrategy.IBAN, MaskStrategy.guess("IBAN", Types.VARCHAR));
        assertEquals(MaskStrategy.FIRST_NAME, MaskStrategy.guess("nome", Types.VARCHAR));
        assertEquals(MaskStrategy.LAST_NAME, MaskStrategy.guess("cognome", Types.VARCHAR));
        assertEquals(MaskStrategy.DATE_SHIFT, MaskStrategy.guess("data_nascita", Types.VARCHAR));
        assertEquals(MaskStrategy.NUMBER, MaskStrategy.guess("reddito", Types.DECIMAL));
        assertEquals(MaskStrategy.TEXT, MaskStrategy.guess("codice_fiscale", Types.VARCHAR));
    }
}
