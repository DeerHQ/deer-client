package deer.client.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Le regole che riconoscono un dato personale dal valore: email, telefono,
 * IBAN, carte, codice fiscale, più le regole dell'utente. Dove il tipo ha una
 * cifra di controllo si verifica, così un codice che gli somiglia soltanto
 * non conta.
 */
public final class SensitiveRules {

    /**
     * Una regola.
     *
     * @param id {@code email}, {@code phone}, {@code iban}, {@code card}, {@code taxCode} o il nome dato dall'utente
     * @param matches vero se il valore, o una parte del testo, è di questo tipo
     * @param minimumShare quota minima di valori riconosciuti per segnalare la colonna; zero: basta uno
     */
    public record Rule(String id, Predicate<String> matches, double minimumShare) {}

    /** Oltre questa lunghezza un valore si taglia: una regola dell'utente non deve girare per minuti. */
    private static final int MAX_LENGTH = 2000;

    private static final Pattern EMAIL = Pattern.compile(
            "(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9-]{1,63}(?:\\.[A-Za-z0-9-]{1,63}){0,8}"
                    + "\\.[A-Za-z]{2,24}(?![A-Za-z0-9-])");
    private static final Pattern INTERNATIONAL = Pattern.compile("(?:\\+|00)[1-9][0-9 ./()-]{6,20}");
    private static final Pattern ITALIAN_PHONE = Pattern.compile(
            "3\\d{2}[ .-]?\\d{3}[ .-]?\\d{3,4}|0\\d{1,3}[ ./-]\\d{5,8}");
    private static final Pattern IBAN = Pattern.compile(
            "(?<![A-Za-z0-9])[A-Z]{2}\\d{2}(?: ?[A-Z0-9]){11,30}(?![A-Za-z0-9])");
    private static final Pattern CARD = Pattern.compile("(?<![A-Za-z0-9])[2-6](?:[ -]?\\d){12,18}(?![A-Za-z0-9])");
    private static final Pattern TAX_CODE = Pattern.compile("(?i)(?<![A-Z0-9])[A-Z]{6}[0-9LMNP-V]{2}[ABCDEHLMPRST]"
            + "[0-9LMNP-V]{2}[A-Z][0-9LMNP-V]{3}[A-Z](?![A-Z0-9])");
    /** I valori delle posizioni dispari del codice fiscale, da A a Z; le cifre 0-9 valgono come A-J. */
    private static final int[] ODD = {1, 0, 5, 7, 9, 13, 15, 17, 19, 21, 2, 4, 18, 20, 11, 3, 6, 8, 12, 14, 16, 10,
        22, 25, 24, 23};

    private SensitiveRules() {}

    /** Le regole predefinite. */
    public static List<Rule> builtIn() {
        return List.of(
                new Rule("email", v -> EMAIL.matcher(v).find(), 0),
                new Rule("phone", SensitiveRules::phone, 0.2),
                new Rule("iban", v -> any(IBAN, v, SensitiveRules::ibanChecks), 0),
                new Rule("card", v -> any(CARD, v, SensitiveRules::luhn), 0.2),
                new Rule("taxCode", v -> any(TAX_CODE, v, SensitiveRules::taxCodeChecks), 0));
    }

    /**
     * Le regole dell'utente, una per riga, {@code nome = espressione regolare}.
     *
     * @throws IllegalArgumentException con la riga che non si legge
     */
    public static List<Rule> custom(String text) {
        List<Rule> out = new ArrayList<>();
        for (String line : (text == null ? "" : text).split("\\R")) {
            if (line.isBlank()) {
                continue;
            }
            int eq = line.indexOf('=');
            String name = eq < 0 ? "" : line.substring(0, eq).strip();
            String regex = eq < 0 ? "" : line.substring(eq + 1).strip();
            if (name.isEmpty() || regex.isEmpty()) {
                throw new IllegalArgumentException(line);
            }
            Pattern p;
            try {
                p = Pattern.compile(regex);
            } catch (java.util.regex.PatternSyntaxException e) {
                throw new IllegalArgumentException(line, e);
            }
            out.add(new Rule(name, v -> p.matcher(v).find(), 0));
        }
        return out;
    }

    /** Il valore senza spazi ai lati e non più lungo del massimo. */
    static String prepare(String value) {
        String v = value.strip();
        return v.length() > MAX_LENGTH ? v.substring(0, MAX_LENGTH) : v;
    }

    private static boolean any(Pattern pattern, String value, Predicate<String> check) {
        Matcher m = pattern.matcher(value);
        while (m.find()) {
            if (check.test(m.group())) {
                return true;
            }
        }
        return false;
    }

    /** Solo un valore intero: dentro un testo libero una sequenza di cifre può essere qualunque cosa. */
    private static boolean phone(String v) {
        if (!INTERNATIONAL.matcher(v).matches() && !ITALIAN_PHONE.matcher(v).matches()) {
            return false;
        }
        long digits = v.chars().filter(Character::isDigit).count();
        return digits >= 8 && digits <= 15;
    }

    static boolean ibanChecks(String candidate) {
        String s = candidate.replace(" ", "").toUpperCase(Locale.ROOT);
        if (s.length() < 15 || s.length() > 34) {
            return false;
        }
        String moved = s.substring(4) + s.substring(0, 4);
        int rest = 0;
        for (int i = 0; i < moved.length(); i++) {
            int n = Character.digit(moved.charAt(i), 36);
            rest = (n > 9 ? rest * 100 + n : rest * 10 + n) % 97;
        }
        return rest == 1;
    }

    static boolean luhn(String candidate) {
        String s = candidate.replaceAll("[ -]", "");
        if (s.length() < 13 || s.length() > 19 || s.chars().distinct().count() == 1) {
            return false;
        }
        int sum = 0;
        for (int i = 0; i < s.length(); i++) {
            int d = s.charAt(s.length() - 1 - i) - '0';
            if (i % 2 == 1) {
                d = d * 2 > 9 ? d * 2 - 9 : d * 2;
            }
            sum += d;
        }
        return sum % 10 == 0;
    }

    static boolean taxCodeChecks(String candidate) {
        String s = candidate.toUpperCase(Locale.ROOT);
        int sum = 0;
        for (int i = 0; i < 15; i++) {
            char c = s.charAt(i);
            int plain = Character.isDigit(c) ? c - '0' : c - 'A';
            // Le posizioni si contano da 1: l'indice pari è una posizione dispari.
            sum += i % 2 == 0 ? ODD[plain] : plain;
        }
        return s.charAt(15) == 'A' + sum % 26;
    }
}
