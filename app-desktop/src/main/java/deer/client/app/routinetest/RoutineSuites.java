package deer.client.app.routinetest;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import deer.client.engine.RoutineTests.Case;
import deer.client.engine.RoutineTests.Check;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Le suite di test in un file JSON. I valori riservati non ci finiscono mai. */
public final class RoutineSuites {
    private static final ObjectMapper JSON = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .enable(SerializationFeature.INDENT_OUTPUT);

    /** Il contenuto del file. */
    public record Suite(int format, List<Case> cases) {
        public Suite {
            cases = cases == null ? List.of() : List.copyOf(cases);
        }
    }

    private RoutineSuites() {}

    public static List<Case> read(Path file) throws IOException {
        Suite suite = JSON.readValue(Files.readString(file), Suite.class);
        if (suite == null || suite.format() != 1) {
            throw new IOException(String.valueOf(file.getFileName()));
        }
        return suite.cases();
    }

    /**
     * Scrive la suite.
     *
     * @param secrets i valori riservati noti: dove compaiono si scrive {@code ${nome}}
     */
    public static void write(Path file, List<Case> cases, Map<String, String> secrets) throws IOException {
        List<Case> clean = cases.stream().map(c -> clean(c, secrets)).toList();
        Files.writeString(file, JSON.writeValueAsString(new Suite(1, clean)));
    }

    static Case clean(Case c, Map<String, String> secrets) {
        Map<String, String> variables = new LinkedHashMap<>(c.variables());
        c.secrets().forEach(variables::remove);
        variables.replaceAll((k, v) -> hide(v, c, secrets));
        List<Check> checks = new ArrayList<>();
        for (Check k : c.checks()) {
            checks.add(new Check(k.kind(), hide(k.target(), c, secrets), hide(k.expected(), c, secrets)));
        }
        return new Case(c.name(), c.routine(), c.signature(), hide(c.setup(), c, secrets), hide(c.call(), c, secrets),
                hide(c.cleanup(), c, secrets), variables, c.secrets(), checks);
    }

    private static String hide(String text, Case c, Map<String, String> secrets) {
        if (text == null) {
            return null;
        }
        String out = text;
        for (String name : c.secrets()) {
            String value = secrets.getOrDefault(name, "");
            if (!value.isEmpty()) {
                out = out.replace(value, "${" + name + "}");
            }
        }
        return out;
    }
}
