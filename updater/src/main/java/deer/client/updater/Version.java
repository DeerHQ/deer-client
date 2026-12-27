package deer.client.updater;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Una versione nella forma {@code 1.2.3} o {@code 1.2.3-beta.1}, confrontata
 * come il versionamento semantico: prima i numeri, poi una versione senza
 * suffisso vale più della stessa con un suffisso ({@code 0.1.0-SNAPSHOT} viene
 * prima di {@code 0.1.0}).
 *
 * @param numbers le parti numeriche, almeno una
 * @param preRelease gli identificatori del suffisso, vuoti per un rilascio
 */
public record Version(List<Integer> numbers, List<String> preRelease) implements Comparable<Version> {
    private static final Pattern FORMAT =
            Pattern.compile("\\d{1,9}(\\.\\d{1,9}){0,3}(-[0-9A-Za-z]+(\\.[0-9A-Za-z]+)*)?");

    public Version {
        numbers = List.copyOf(numbers);
        preRelease = List.copyOf(preRelease);
    }

    /**
     * Legge una versione.
     *
     * @throws IllegalArgumentException se il testo non è una versione
     */
    public static Version parse(String text) {
        String s = text == null ? "" : text.strip();
        if (s.startsWith("v")) {
            s = s.substring(1);
        }
        if (!FORMAT.matcher(s).matches()) {
            throw new IllegalArgumentException("Versione non valida: " + text);
        }
        int dash = s.indexOf('-');
        String core = dash < 0 ? s : s.substring(0, dash);
        List<Integer> numbers = new ArrayList<>();
        for (String part : core.split("\\.")) {
            numbers.add(Integer.parseInt(part));
        }
        List<String> pre = dash < 0 ? List.of() : List.of(s.substring(dash + 1).split("\\."));
        return new Version(numbers, pre);
    }

    /** Vero se è una versione di prova ({@code -SNAPSHOT}, {@code -beta.1}…). */
    public boolean isPreRelease() {
        return !preRelease.isEmpty();
    }

    @Override
    public int compareTo(Version o) {
        for (int i = 0; i < Math.max(numbers.size(), o.numbers.size()); i++) {
            int a = i < numbers.size() ? numbers.get(i) : 0;
            int b = i < o.numbers.size() ? o.numbers.get(i) : 0;
            if (a != b) {
                return Integer.compare(a, b);
            }
        }
        if (preRelease.isEmpty() || o.preRelease.isEmpty()) {
            return Boolean.compare(preRelease.isEmpty(), o.preRelease.isEmpty());
        }
        for (int i = 0; i < Math.min(preRelease.size(), o.preRelease.size()); i++) {
            int c = compareIdentifier(preRelease.get(i), o.preRelease.get(i));
            if (c != 0) {
                return c;
            }
        }
        return Integer.compare(preRelease.size(), o.preRelease.size());
    }

    /** Vero se questa versione viene dopo {@code other}. */
    public boolean isNewerThan(Version other) {
        return compareTo(other) > 0;
    }

    private static int compareIdentifier(String a, String b) {
        boolean na = a.chars().allMatch(Character::isDigit);
        boolean nb = b.chars().allMatch(Character::isDigit);
        if (na && nb) {
            return Long.compare(Long.parseLong(a), Long.parseLong(b));
        }
        if (na != nb) {
            return na ? -1 : 1;
        }
        return a.compareTo(b);
    }

    @Override
    public String toString() {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < numbers.size(); i++) {
            s.append(i == 0 ? "" : ".").append(numbers.get(i));
        }
        if (!preRelease.isEmpty()) {
            s.append('-').append(String.join(".", preRelease));
        }
        return s.toString();
    }
}
