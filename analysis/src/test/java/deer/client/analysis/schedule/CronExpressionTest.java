package deer.client.analysis.schedule;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.DayOfWeek;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class CronExpressionTest {
    private static final ZoneId ROMA = ZoneId.of("Europe/Rome");

    private static ZonedDateTime t(String local) {
        return ZonedDateTime.of(java.time.LocalDateTime.parse(local), ROMA);
    }

    @Test
    void ogniCampoAccettaValoriIntervalliPassiEListe() {
        CronExpression c = CronExpression.parse("0,30 9-17/2 * * MON-FRI");
        assertEquals(List.of(0, 30), c.minutes());
        assertEquals(List.of(9, 11, 13, 15, 17), c.hours());
        assertEquals(List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY,
                DayOfWeek.FRIDAY), c.daysOfWeek());
        assertEquals(31, c.daysOfMonth().size());
        assertFalse(c.dayOfMonthRestricted());
        assertTrue(c.dayOfWeekRestricted());
    }

    @Test
    void laDomenicaEZeroOSetteEIMesiHannoINomi() {
        assertEquals(List.of(DayOfWeek.SUNDAY), CronExpression.parse("0 0 * * 7").daysOfWeek());
        assertEquals(List.of(DayOfWeek.SUNDAY), CronExpression.parse("0 0 * * sun").daysOfWeek());
        assertEquals(List.of(1, 6, 12), CronExpression.parse("0 0 1 JAN,jun,DEC *").months());
        assertEquals(List.of(5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55), CronExpression.parse("5/5 * * * *").minutes());
    }

    @Test
    void leAbbreviazioniValgonoComeICinqueCampi() {
        assertEquals(t("2026-03-02T00:00"), CronExpression.parse("@daily").next(t("2026-03-01T10:00")));
        assertEquals(t("2026-03-01T11:00"), CronExpression.parse("@hourly").next(t("2026-03-01T10:00")));
        assertEquals(t("2026-04-01T00:00"), CronExpression.parse("@monthly").next(t("2026-03-01T10:00")));
    }

    @Test
    void lEspressioneSbagliataDiceIlPerche() {
        assertTrue(assertThrows(IllegalArgumentException.class, () -> CronExpression.parse("* * * *"))
                .getMessage().contains("cinque campi"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> CronExpression.parse("61 * * * *"))
                .getMessage().contains("minuto"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> CronExpression.parse("* * * * PIPPO"))
                .getMessage().contains("giorno della settimana"));
        assertThrows(IllegalArgumentException.class, () -> CronExpression.parse("10-5 * * * *"));
        assertThrows(IllegalArgumentException.class, () -> CronExpression.parse("@ogni"));
        assertThrows(IllegalArgumentException.class, () -> CronExpression.parse("1,,2 * * * *"));
        assertFalse(CronExpression.isValid(""));
    }

    @Test
    void laProssimaEsecuzioneEStrettamenteDopo() {
        CronExpression c = CronExpression.parse("30 2 * * *");
        assertEquals(t("2026-05-10T02:30"), c.next(t("2026-05-10T01:00")));
        assertEquals(t("2026-05-11T02:30"), c.next(t("2026-05-10T02:30")));
        assertEquals(t("2026-05-11T02:30"), c.next(t("2026-05-10T02:30:30")));
    }

    @Test
    void giornoDelMeseEDellaSettimanaSiSommanoComeInCrontab() {
        // Il 13 del mese oppure ogni venerdì.
        CronExpression c = CronExpression.parse("0 12 13 * FRI");
        assertEquals(t("2026-02-06T12:00"), c.next(t("2026-02-01T00:00")));
        assertEquals(t("2026-02-13T12:00"), c.next(t("2026-02-12T00:00")));
        assertEquals(t("2026-02-20T12:00"), c.next(t("2026-02-13T12:00")));
    }

    @Test
    void ilPassoConAsteriscoNonTrasformaLIntersezioneInUnAlternativa() {
        CronExpression c = CronExpression.parse("0 8 */2 * MON");
        assertTrue(c.dayOfMonthRestricted());
        assertTrue(c.dayOfWeekRestricted());
        assertEquals(t("2026-03-09T08:00"), c.next(t("2026-03-01T00:00")));
        assertEquals(t("2026-03-02T08:00"), CronExpression.parse("0 8 1-31/2 * MON").next(t("2026-03-01T08:00")));
    }

    @Test
    void ilTrentunoSaltaIMesiCorti() {
        assertEquals(t("2026-03-31T00:00"), CronExpression.parse("0 0 31 * *").next(t("2026-02-01T00:00")));
        assertNull(CronExpression.parse("0 0 30 2 *").next(t("2026-01-01T00:00")));
    }

    @Test
    void ilCambioDellOraNonFaPerdereIlGiorno() {
        // Il 29 marzo 2026 in Italia le 2:30 non esistono: si esegue lo stesso quel giorno.
        ZonedDateTime n = CronExpression.parse("30 2 * * *").next(t("2026-03-29T00:00"));
        assertEquals(29, n.getDayOfMonth());
    }
}
