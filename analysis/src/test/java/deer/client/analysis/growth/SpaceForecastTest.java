package deer.client.analysis.growth;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class SpaceForecastTest {
    private static List<GrowthStore.Point> days(int n, long perDay) {
        List<GrowthStore.Point> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            out.add(new GrowthStore.Point(Instant.EPOCH.plus(Duration.ofDays(i)), -1, 100 + perDay * i));
        }
        return out;
    }

    @Test
    void conPochiDatiNonPrevede() {
        assertEquals(SpaceForecast.Outcome.TOO_LITTLE, SpaceForecast.of(days(7, 10), 1_000).outcome());
    }

    @Test
    void conUnaCrescitaRegolareDiceIGiorni() {
        SpaceForecast f = SpaceForecast.of(days(10, 10), 290);
        assertEquals(SpaceForecast.Outcome.ESTIMATE, f.outcome());
        assertEquals(10, f.days());
        assertEquals(SpaceForecast.Outcome.NOT_GROWING, SpaceForecast.of(days(10, 0), 290).outcome());
        assertEquals(SpaceForecast.Outcome.UNLIMITED, SpaceForecast.of(days(10, 10), -1).outcome());
    }
}
