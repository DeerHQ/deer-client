package deer.client.app.ui;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** Nei temi ad alto contrasto testi e bordi stanno almeno a 7:1, i disattivati a 4,5:1. */
class ContrastThemeTest {
    @Test
    void soglie() throws IOException {
        for (String theme : new String[] {"light", "dark"}) {
            Map<String, Double> l = new HashMap<>();
            try (InputStream in = getClass().getResourceAsStream("/deer/client/app/contrast-" + theme + ".css")) {
                Matcher m = Pattern.compile("-dc-([a-z-]+): #([0-9a-f]{6})")
                        .matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                while (m.find()) {
                    l.put(m.group(1), luminance(Integer.parseInt(m.group(2), 16)));
                }
            }
            for (String name : new String[] {"text", "muted", "link", "border-strong", "icon", "comment"}) {
                assertTrue(ratio(l.get(name), l.get("bg")) >= 7, theme + " " + name);
            }
            assertTrue(ratio(l.get("faint"), l.get("bg")) >= 4.5, theme);
            assertTrue(ratio(l.get("accent-text"), l.get("accent")) >= 7, theme);
        }
    }

    @Test
    void scalaICaratteriInPixel() {
        assertTrue(ScaledStyles.css(".a { -fx-font-size: 12px; }", 150).contains("18.0px"));
    }

    private static double ratio(double a, double b) {
        return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    }

    private static double luminance(int rgb) {
        double[] weights = {0.2126, 0.7152, 0.0722};
        double sum = 0;
        for (int i = 0; i < 3; i++) {
            double c = ((rgb >> (16 - 8 * i)) & 255) / 255.0;
            sum += weights[i] * (c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
        }
        return sum;
    }
}
