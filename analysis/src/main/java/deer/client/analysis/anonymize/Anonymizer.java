package deer.client.analysis.anonymize;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Sostituisce i valori sensibili con valori finti ma plausibili, nello
 * stesso formato. Deterministico dentro un'esecuzione: lo stesso valore con
 * la stessa strategia dà sempre lo stesso risultato, in qualunque tabella,
 * così una chiave mascherata e le chiavi esterne che la puntano restano
 * uguali. Il risultato dipende da un segreto di esecuzione (HMAC-SHA256) che
 * non si salva da nessuna parte e che {@link #close()} azzera: senza il
 * segreto non si torna al valore d'origine, e due esecuzioni danno valori
 * diversi.
 *
 * <p>Garanzie, per i valori registrati con {@link #avoid}: il valore finto
 * non è mai uno dei valori d'origine della stessa strategia; per le
 * strategie {@linkplain MaskStrategy#unique() uniche} due valori d'origine
 * diversi danno valori finti diversi (le chiavi primarie restano chiavi).
 *
 * <p>Non è thread-safe: un oggetto per copia, usato da un thread solo.
 */
public final class Anonymizer implements AutoCloseable {
    private static final int SECRET_BYTES = 32;
    private static final int ATTEMPTS = 200;
    private static final long DAY_MS = 86_400_000L;
    private static final List<String> DOMAINS = List.of("example.com", "example.org", "example.net");
    private static final int MIN_EMAIL_LENGTH = DOMAINS.getFirst().length() + 2;
    private static final String EMAIL_CHARACTERS = "abcdefghijklmnopqrstuvwxyz0123456789";
    private static final List<String> FIRST_NAMES = List.of("Alba", "Bruno", "Carla", "Dario", "Elena", "Fabio",
            "Gaia", "Ivo", "Lara", "Livio", "Marta", "Nadia", "Oreste", "Paola", "Quinto", "Rita", "Sergio", "Tea",
            "Ugo", "Vera", "Zeno", "Ada", "Bianca", "Cesare", "Delia", "Ennio", "Flora", "Guido", "Ilaria", "Lino",
            "Mirta", "Nello", "Olga", "Piero", "Rosa", "Silvio", "Tullio", "Ursula", "Valter", "Wanda", "Adele",
            "Brenno", "Clelia", "Duilio", "Edda", "Fausto", "Gilda", "Iris", "Lea", "Manlio");
    private static final List<String> LAST_NAMES = List.of("Arno", "Belli", "Corsi", "Dori", "Esposti", "Fanti",
            "Galli", "Lenti", "Mori", "Neri", "Orsi", "Pace", "Riva", "Sala", "Tosi", "Valli", "Zanni", "Bassi",
            "Cerri", "Danti", "Ferri", "Gatti", "Landi", "Masi", "Nesti", "Olmi", "Parri", "Rizzi", "Sarti", "Tani",
            "Ughi", "Vanni", "Albi", "Borri", "Cappi", "Dalli", "Fiori", "Giusti", "Lotti", "Merli", "Noci", "Pini",
            "Rocchi", "Serra", "Tozzi", "Venturi", "Zeni", "Banti", "Carli", "Ducci");
    private static final String[] SYLLABLES = {"ba", "be", "bo", "ca", "ce", "co", "da", "de", "di", "fa", "fe",
        "fi", "ga", "ge", "la", "le", "li", "lo", "ma", "me", "mi", "na", "ne", "no", "pa", "pe", "ra", "re", "ri",
        "ro", "sa", "se", "si", "ta", "te", "to", "va", "ve", "vi", "za"};
    private static final Pattern ISO_DATE = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})(.*)", Pattern.DOTALL);
    private static final Pattern EU_DATE = Pattern.compile("(\\d{2})([/.-])(\\d{2})\\2(\\d{4})(.*)", Pattern.DOTALL);
    private static final Pattern IBAN_SHAPE = Pattern.compile("[A-Za-z]{2}[0-9]{2}[A-Za-z0-9]{8,30}");

    private final byte[] secret;
    private final Mac mac;
    private final Map<String, Object> memo = new HashMap<>();
    private final Map<MaskStrategy, Set<String>> produced = new EnumMap<>(MaskStrategy.class);
    private final Map<MaskStrategy, Set<String>> originals = new EnumMap<>(MaskStrategy.class);
    private final Map<String, Integer> emailLimits = new HashMap<>();
    private boolean closed;

    /** Con un segreto nuovo, casuale, che vive solo in questo oggetto. */
    public static Anonymizer withRandomSecret() {
        byte[] s = new byte[SECRET_BYTES];
        new SecureRandom().nextBytes(s);
        try {
            return new Anonymizer(s);
        } finally {
            Arrays.fill(s, (byte) 0);
        }
    }

    /**
     * Con un segreto dato; l'oggetto ne tiene una copia.
     *
     * @param secret almeno 16 byte
     */
    public Anonymizer(byte[] secret) {
        if (secret == null || secret.length < 16) {
            throw new IllegalArgumentException("Il segreto deve avere almeno 16 byte");
        }
        this.secret = secret.clone();
        try {
            mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(this.secret, "HmacSHA256"));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 non disponibile", e);
        }
    }

    /**
     * Registra i valori d'origine di una colonna mascherata con la
     * strategia: nessun valore finto della strategia sarà uno di loro. Va
     * chiamato per tutte le colonne prima di mascherare.
     */
    public void avoid(MaskStrategy strategy, Collection<?> values) {
        Set<String> set = originals.computeIfAbsent(strategy, s -> new HashSet<>());
        for (Object v : values) {
            if (v != null) {
                set.add(normalize(v));
            }
        }
    }

    /** Registra il limite di un indirizzo prima di scriverne ogni occorrenza. */
    void limitEmail(Object value, int maxLength) {
        if (maxLength > 0 && value != null && !(value instanceof byte[])) {
            if (maxLength < MIN_EMAIL_LENGTH) {
                throw new ExplainedArgumentException(Explanation.of(AnonymizeProblem.EMAIL_UNAVAILABLE));
            }
            emailLimits.merge(normalize(value), maxLength, Math::min);
        }
    }

    /**
     * Il valore finto.
     *
     * @param strategy la strategia; {@link MaskStrategy#CLEAR} restituisce il valore com'è
     * @param value il valore d'origine; {@code null} resta {@code null}
     * @param maxLength la lunghezza massima di un testo nella destinazione, 0 se non c'è
     * @return il valore finto, dello stesso tipo Java dove si può
     */
    public Object mask(MaskStrategy strategy, Object value, int maxLength) {
        if (closed) {
            throw new IllegalStateException("Anonymizer chiuso");
        }
        if (value == null || strategy == MaskStrategy.CLEAR) {
            return value;
        }
        if (strategy == MaskStrategy.NULL) {
            return null;
        }
        if (value instanceof Boolean || value instanceof Double d && !Double.isFinite(d)
                || value instanceof Float f && !Float.isFinite(f)) {
            // Non c'è un falso plausibile diverso dall'originale: meglio nessun valore.
            return null;
        }
        MaskStrategy s = effective(strategy, value);
        if (s == MaskStrategy.EMAIL) {
            limitEmail(value, maxLength);
            return maskOnce(s, value, emailLimits.getOrDefault(normalize(value), 0));
        }
        Object out = maskOnce(s, value, 0);
        if (maxLength > 0 && out instanceof String text && text.length() > maxLength && s != MaskStrategy.TEXT) {
            out = maskOnce(MaskStrategy.TEXT, value, 0);
        }
        return out;
    }

    /** La strategia che si può davvero applicare a questo valore. */
    private static MaskStrategy effective(MaskStrategy s, Object value) {
        if (value instanceof byte[]) {
            return MaskStrategy.TEXT;
        }
        if (s == MaskStrategy.DATE_SHIFT && value instanceof Number) {
            return MaskStrategy.NUMBER;
        }
        if (s == MaskStrategy.NUMBER && !(value instanceof Number)) {
            return MaskStrategy.TEXT;
        }
        return s;
    }

    private Object maskOnce(MaskStrategy s, Object value, int emailLimit) {
        String key = s.name() + "\u0000" + normalize(value);
        Object known = memo.get(key);
        if (known != null) {
            if (emailLimit > 0 && ((String) known).length() > emailLimit) {
                throw new ExplainedArgumentException(Explanation.of(AnonymizeProblem.EMAIL_UNAVAILABLE));
            }
            return known;
        }
        Set<String> avoid = originals.getOrDefault(s, Set.of());
        Set<String> used = produced.computeIfAbsent(s, x -> new HashSet<>());
        String original = normalize(value);
        Object out = null;
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            Object candidate = generate(s, value, random(key, attempt), attempt, emailLimit);
            if (candidate == null) {
                continue;
            }
            String n = normalize(candidate);
            if (n.equals(original) || avoid.contains(n) || s.unique() && used.contains(n)) {
                continue;
            }
            out = candidate;
            break;
        }
        if (out == null && s == MaskStrategy.EMAIL) {
            throw new ExplainedArgumentException(Explanation.of(AnonymizeProblem.EMAIL_UNAVAILABLE));
        }
        if (out == null && s != MaskStrategy.TEXT) {
            // Formato troppo stretto per un valore nuovo: si ripiega sul testo, più lungo se serve.
            out = maskOnce(MaskStrategy.TEXT, value, 0);
        } else if (out == null) {
            out = "x" + HexFormat.of().formatHex(bytes(key, ATTEMPTS)).substring(0, 16);
        }
        used.add(normalize(out));
        memo.put(key, out);
        return out;
    }

    private Object generate(MaskStrategy s, Object value, SplittableRandom r, int attempt, int emailLimit) {
        return switch (s) {
            case EMAIL -> email(r, attempt, emailLimit);
            case FIRST_NAME -> styled(String.valueOf(value), name(FIRST_NAMES, r, attempt));
            case LAST_NAME -> styled(String.valueOf(value), name(LAST_NAMES, r, attempt));
            case FULL_NAME -> fullName(String.valueOf(value), r, attempt);
            case PHONE -> phone(value, r, attempt);
            case IBAN -> iban(String.valueOf(value), r, attempt);
            case DATE_SHIFT -> date(value, r, attempt);
            case NUMBER -> number((Number) value, r, attempt);
            case TEXT -> value instanceof byte[] b ? bytes(b, r) : text(String.valueOf(value), r, attempt / 20);
            case CLEAR, NULL -> value;
        };
    }

    // ------------------------------------------------------------- strategie

    private static String email(SplittableRandom r, int attempt, int maxLength) {
        String first = FIRST_NAMES.get(r.nextInt(FIRST_NAMES.size())).toLowerCase(Locale.ROOT);
        String last = LAST_NAMES.get(r.nextInt(LAST_NAMES.size())).toLowerCase(Locale.ROOT);
        int n = r.nextInt(attempt < 20 ? 100 : 100_000);
        String domain = "@" + DOMAINS.get(r.nextInt(DOMAINS.size()));
        String local = first + "." + last + n;
        if (maxLength > 0 && local.length() + domain.length() > maxLength) {
            int length = maxLength - domain.length();
            StringBuilder shortLocal = new StringBuilder(length);
            for (int i = 0; i < length; i++) {
                shortLocal.append(EMAIL_CHARACTERS.charAt(r.nextInt(EMAIL_CHARACTERS.length())));
            }
            local = shortLocal.toString();
        }
        return local + domain;
    }

    private static String name(List<String> pool, SplittableRandom r, int attempt) {
        if (attempt < 30) {
            return pool.get(r.nextInt(pool.size()));
        }
        StringBuilder b = new StringBuilder();
        int n = 2 + r.nextInt(2);
        for (int i = 0; i < n; i++) {
            b.append(SYLLABLES[r.nextInt(SYLLABLES.length)]);
        }
        return Character.toUpperCase(b.charAt(0)) + b.substring(1);
    }

    private static String fullName(String in, SplittableRandom r, int attempt) {
        String first = name(FIRST_NAMES, r, attempt);
        String last = name(LAST_NAMES, r, attempt);
        return styled(in, in.contains(",") ? last + ", " + first : first + " " + last);
    }

    /** Tutto maiuscolo o tutto minuscolo come l'originale. */
    private static String styled(String in, String out) {
        boolean letters = in.chars().anyMatch(Character::isLetter);
        if (letters && in.equals(in.toUpperCase(Locale.ROOT))) {
            return out.toUpperCase(Locale.ROOT);
        }
        if (letters && in.equals(in.toLowerCase(Locale.ROOT))) {
            return out.toLowerCase(Locale.ROOT);
        }
        return out;
    }

    private static Object phone(Object value, SplittableRandom r, int attempt) {
        String in = value instanceof Number n ? plain(n) : String.valueOf(value);
        int keep = 0;
        if (in.startsWith("+")) {
            keep = Math.min(in.length(), 3);
        } else if (in.startsWith("00")) {
            keep = Math.min(in.length(), 4);
        }
        long digits = in.substring(keep).chars().filter(Character::isDigit).count();
        if (digits < 4) {
            return text(in, r, attempt / 20);
        }
        StringBuilder b = new StringBuilder(in.substring(0, keep));
        boolean first = true;
        for (int i = keep; i < in.length(); i++) {
            char c = in.charAt(i);
            if (Character.isDigit(c)) {
                // La prima cifra resta: dice se è un cellulare o un fisso.
                b.append(first ? c : (char) ('0' + r.nextInt(10)));
                first = false;
            } else {
                b.append(c);
            }
        }
        for (int i = 0; i < attempt / 20; i++) {
            b.append((char) ('0' + r.nextInt(10)));
        }
        String out = b.toString();
        if (value instanceof Number n) {
            return sameNumberType(n, new BigInteger(out.replaceAll("[^0-9]", "")));
        }
        return out;
    }

    private static String iban(String in, SplittableRandom r, int attempt) {
        String compact = in.replace(" ", "");
        if (!IBAN_SHAPE.matcher(compact).matches()) {
            return text(in, r, attempt / 20);
        }
        String country = compact.substring(0, 2).toUpperCase(Locale.ROOT);
        String bban = text(compact.substring(4), r, 0).toUpperCase(Locale.ROOT);
        String check = String.format(Locale.ROOT, "%02d", 98 - mod97(bban + country + "00"));
        String flat = country + check + bban;
        StringBuilder b = new StringBuilder();
        int j = 0;
        for (int i = 0; i < in.length(); i++) {
            if (in.charAt(i) == ' ') {
                b.append(' ');
            } else {
                b.append(flat.charAt(j++));
            }
        }
        return b.toString();
    }

    /** Il resto modulo 97 di un IBAN riordinato, con le lettere come numeri (A=10). */
    static int mod97(String s) {
        int mod = 0;
        for (char c : s.toCharArray()) {
            String part = Character.isDigit(c) ? String.valueOf(c) : String.valueOf(Character.toUpperCase(c) - 'A'
                    + 10);
            for (char d : part.toCharArray()) {
                mod = (mod * 10 + (d - '0')) % 97;
            }
        }
        return mod;
    }

    private static Object date(Object value, SplittableRandom r, int attempt) {
        long days = (1 + r.nextInt(365 + attempt)) * (r.nextBoolean() ? 1L : -1L);
        return switch (value) {
            case java.sql.Date d -> java.sql.Date.valueOf(d.toLocalDate().plusDays(days));
            case java.sql.Timestamp t -> java.sql.Timestamp.valueOf(t.toLocalDateTime().plusDays(days));
            case java.sql.Time t -> text(t.toString(), r, 0);
            case java.util.Date d -> new java.util.Date(d.getTime() + days * DAY_MS);
            case LocalDate d -> d.plusDays(days);
            case LocalDateTime d -> d.plusDays(days);
            case OffsetDateTime d -> d.plusDays(days);
            case ZonedDateTime d -> d.plusDays(days);
            case Instant i -> i.plusMillis(days * DAY_MS);
            default -> dateText(String.valueOf(value), days, r);
        };
    }

    private static String dateText(String in, long days, SplittableRandom r) {
        try {
            Matcher iso = ISO_DATE.matcher(in);
            if (iso.matches()) {
                LocalDate d = LocalDate.parse(iso.group(1) + "-" + iso.group(2) + "-" + iso.group(3)).plusDays(days);
                return d + iso.group(4);
            }
            Matcher eu = EU_DATE.matcher(in);
            if (eu.matches()) {
                LocalDate d = LocalDate.parse(eu.group(4) + "-" + eu.group(3) + "-" + eu.group(1)).plusDays(days);
                String sep = eu.group(2);
                return String.format(Locale.ROOT, "%02d%s%02d%s%04d%s", d.getDayOfMonth(), sep, d.getMonthValue(),
                        sep, d.getYear(), eu.group(5));
            }
        } catch (DateTimeParseException e) {
            // Non è una data vera: si maschera come testo.
        }
        return text(in, r, 0);
    }

    private static Object number(Number n, SplittableRandom r, int attempt) {
        BigDecimal in = new BigDecimal(plain(n));
        boolean negative = in.signum() < 0;
        BigDecimal abs = in.abs();
        BigInteger whole = abs.toBigInteger();
        int digits = whole.signum() == 0 ? 1 : whole.toString().length();
        digits += attempt / 25;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < digits; i++) {
            b.append((char) ((i == 0 && digits > 1 ? '1' : '0') + r.nextInt(i == 0 && digits > 1 ? 9 : 10)));
        }
        int scale = Math.max(0, abs.stripTrailingZeros().scale());
        if (n instanceof Double || n instanceof Float) {
            scale = Math.min(scale, 6);
        } else if (n instanceof BigDecimal bd) {
            scale = Math.max(0, bd.scale());
        }
        if (scale > 0) {
            b.append('.');
            for (int i = 0; i < scale; i++) {
                b.append((char) ('0' + r.nextInt(10)));
            }
        }
        BigDecimal out = new BigDecimal(b.toString());
        if (negative) {
            out = out.negate();
        }
        return sameNumberType(n, out);
    }

    /** Il numero nel tipo Java dell'originale; un intero che non ci sta non si restituisce. */
    private static Object sameNumberType(Number like, Object value) {
        BigDecimal v = value instanceof BigInteger bi ? new BigDecimal(bi) : (BigDecimal) value;
        try {
            return switch (like) {
                case Byte b -> v.byteValueExact();
                case Short s -> v.shortValueExact();
                case Integer i -> v.intValueExact();
                case Long l -> v.longValueExact();
                case BigInteger bi -> v.toBigIntegerExact();
                case Float f -> v.floatValue();
                case Double d -> v.doubleValue();
                case BigDecimal bd -> v.setScale(Math.max(0, bd.scale()), java.math.RoundingMode.HALF_UP);
                default -> v;
            };
        } catch (ArithmeticException e) {
            return null;
        }
    }

    /**
     * Le stesse classi di caratteri: maiuscola per maiuscola, minuscola per
     * minuscola, cifra per cifra (senza zero in testa se l'originale non
     * l'aveva), il resto com'è.
     *
     * @param extra caratteri in più in fondo, quando il formato è troppo stretto
     */
    static String text(String in, SplittableRandom r, int extra) {
        StringBuilder b = new StringBuilder(in.length() + extra);
        char lastClass = 'a';
        for (int i = 0; i < in.length(); i++) {
            char c = in.charAt(i);
            if (Character.isDigit(c)) {
                boolean lead = (i == 0 || !Character.isDigit(in.charAt(i - 1))) && c != '0';
                b.append(lead ? (char) ('1' + r.nextInt(9)) : (char) ('0' + r.nextInt(10)));
                lastClass = '0';
            } else if (Character.isUpperCase(c)) {
                b.append((char) ('A' + r.nextInt(26)));
                lastClass = 'A';
            } else if (Character.isLetter(c)) {
                b.append((char) ('a' + r.nextInt(26)));
                lastClass = 'a';
            } else {
                b.append(c);
            }
        }
        for (int i = 0; i < extra; i++) {
            b.append(switch (lastClass) {
                case '0' -> (char) ('0' + r.nextInt(10));
                case 'A' -> (char) ('A' + r.nextInt(26));
                default -> (char) ('a' + r.nextInt(26));
            });
        }
        return b.toString();
    }

    private static byte[] bytes(byte[] in, SplittableRandom r) {
        byte[] out = new byte[in.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) r.nextInt(256);
        }
        return out;
    }

    // ------------------------------------------------------------- aiuti

    private SplittableRandom random(String key, int attempt) {
        return new SplittableRandom(ByteBuffer.wrap(bytes(key, attempt)).getLong());
    }

    private byte[] bytes(String key, int attempt) {
        return mac.doFinal((key + "\u0000" + attempt).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * La forma con cui due valori si confrontano: i numeri senza zeri in
     * coda e senza tipo (5 e 5L e 5.0 sono uguali), i byte in esadecimale, il
     * resto come testo.
     */
    public static String normalize(Object v) {
        if (v == null) {
            return "\u0000null";
        }
        if (v instanceof Number n) {
            try {
                BigDecimal d = new BigDecimal(plain(n)).stripTrailingZeros();
                return "n:" + (d.signum() == 0 ? "0" : d.toPlainString());
            } catch (NumberFormatException e) {
                return "n:" + n;
            }
        }
        if (v instanceof byte[] b) {
            return "b:" + HexFormat.of().formatHex(b);
        }
        return "s:" + v;
    }

    private static String plain(Number n) {
        return n instanceof BigDecimal d ? d.toPlainString() : n instanceof Double || n instanceof Float
                ? new BigDecimal(n.toString()).toPlainString() : n.toString();
    }

    /** Azzera il segreto: l'oggetto non si usa più. */
    @Override
    public void close() {
        closed = true;
        Arrays.fill(secret, (byte) 0);
        memo.clear();
        produced.clear();
        originals.clear();
        emailLimits.clear();
    }
}
