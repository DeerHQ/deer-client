package deer.client.transfer.mock;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;

/**
 * Genera stringhe che rispettano un'espressione regolare semplice. Capisce:
 * caratteri letterali e con escape, {@code .}, le classi {@code \d \w \s},
 * i loro complementi {@code \D \W \S} e le classi come {@code [a-z0-9_]}.
 * I complementi e le classi negate si limitano all'ASCII stampabile.
 * Capisce inoltre i gruppi {@code ( )} con le alternative {@code |} e i
 * quantificatori {@code ? * + {n} {n,} {n,m}}; quelli senza limite
 * arrivano al più a {@link #UNBOUNDED} ripetizioni. Le ancore {@code ^} e
 * {@code $} si ignorano. Il resto (riferimenti all'indietro, lookahead) è un errore.
 */
public final class RegexGenerator {
    /** Ripetizioni massime di {@code *}, {@code +} e {@code {n,}}. */
    public static final int UNBOUNDED = 8;
    private static final String PRINTABLE = printable();

    private final Node root;

    /**
     * @throws IllegalArgumentException se l'espressione non è valida o usa ciò che il generatore non capisce
     */
    public RegexGenerator(String pattern) {
        Parser p = new Parser(pattern);
        root = p.alternation();
        if (p.pos < pattern.length()) {
            throw new ExplainedArgumentException(Explanation.of(MockProblem.REGEX_AT, p.pos, pattern));
        }
    }

    /** Una stringa a caso. */
    public String generate(RandomGenerator random) {
        StringBuilder sb = new StringBuilder();
        root.emit(random, sb);
        return sb.toString();
    }

    private interface Node {
        void emit(RandomGenerator random, StringBuilder out);
    }

    private record Literal(char c) implements Node {
        @Override
        public void emit(RandomGenerator random, StringBuilder out) {
            out.append(c);
        }
    }

    private record CharSet(String chars) implements Node {
        @Override
        public void emit(RandomGenerator random, StringBuilder out) {
            out.append(chars.charAt(random.nextInt(chars.length())));
        }
    }

    private record Sequence(List<Node> items) implements Node {
        @Override
        public void emit(RandomGenerator random, StringBuilder out) {
            for (Node n : items) {
                n.emit(random, out);
            }
        }
    }

    private record Choice(List<Node> options) implements Node {
        @Override
        public void emit(RandomGenerator random, StringBuilder out) {
            options.get(random.nextInt(options.size())).emit(random, out);
        }
    }

    private record Repeat(Node item, int min, int max) implements Node {
        @Override
        public void emit(RandomGenerator random, StringBuilder out) {
            int n = min + (max > min ? random.nextInt(max - min + 1) : 0);
            for (int i = 0; i < n; i++) {
                item.emit(random, out);
            }
        }
    }

    private static final class Parser {
        private final String s;
        int pos;

        Parser(String s) {
            this.s = s;
        }

        Node alternation() {
            List<Node> options = new ArrayList<>();
            options.add(sequence());
            while (pos < s.length() && s.charAt(pos) == '|') {
                pos++;
                options.add(sequence());
            }
            return options.size() == 1 ? options.getFirst() : new Choice(options);
        }

        Node sequence() {
            List<Node> items = new ArrayList<>();
            while (pos < s.length() && s.charAt(pos) != '|' && s.charAt(pos) != ')') {
                Node atom = atom();
                if (atom != null) {
                    items.add(quantified(atom));
                }
            }
            return new Sequence(items);
        }

        Node atom() {
            char c = s.charAt(pos++);
            return switch (c) {
                case '^', '$' -> null;
                case '.' -> new CharSet(PRINTABLE);
                case '(' -> {
                    if (pos < s.length() && s.charAt(pos) == '?') {
                        if (pos + 1 < s.length() && s.charAt(pos + 1) == ':') {
                            pos += 2;
                        } else {
                            throw new ExplainedArgumentException(Explanation.of(MockProblem.REGEX_SPECIAL_GROUP));
                        }
                    }
                    Node inner = alternation();
                    expect(')');
                    yield inner;
                }
                case '[' -> charClass();
                case '\\' -> escape();
                case '*', '+', '?', '{' -> throw new ExplainedArgumentException(
                        Explanation.of(MockProblem.REGEX_NOTHING_BEFORE, c));
                default -> new Literal(c);
            };
        }

        Node escape() {
            if (pos >= s.length()) {
                throw new ExplainedArgumentException(Explanation.of(MockProblem.REGEX_TRAILING_BACKSLASH));
            }
            char c = s.charAt(pos++);
            String shorthand = classShorthand(c);
            if (shorthand != null) {
                return new CharSet(shorthand);
            }
            return switch (c) {
                case 'n' -> new Literal('\n');
                case 't' -> new Literal('\t');
                default -> {
                    if (Character.isDigit(c)) {
                        throw new ExplainedArgumentException(Explanation.of(MockProblem.REGEX_BACKREFERENCE, c));
                    }
                    yield new Literal(c);
                }
            };
        }

        Node charClass() {
            boolean negated = pos < s.length() && s.charAt(pos) == '^';
            if (negated) {
                pos++;
            }
            StringBuilder chars = new StringBuilder();
            boolean first = true;
            while (pos < s.length() && (s.charAt(pos) != ']' || first)) {
                first = false;
                char c = s.charAt(pos++);
                if (c == '\\' && pos < s.length()) {
                    char e = s.charAt(pos++);
                    String shorthand = classShorthand(e);
                    chars.append(shorthand == null ? Character.toString(e) : shorthand);
                    continue;
                }
                if (pos + 1 < s.length() && s.charAt(pos) == '-' && s.charAt(pos + 1) != ']') {
                    char to = s.charAt(pos + 1);
                    pos += 2;
                    if (to < c) {
                        throw new ExplainedArgumentException(Explanation.of(MockProblem.REGEX_REVERSED_RANGE, c, to));
                    }
                    for (char x = c; x <= to; x++) {
                        chars.append(x);
                    }
                } else {
                    chars.append(c);
                }
            }
            expect(']');
            String set = negated ? negate(chars.toString()) : chars.toString();
            if (set.isEmpty()) {
                throw new ExplainedArgumentException(Explanation.of(MockProblem.REGEX_EMPTY_CLASS));
            }
            return new CharSet(set);
        }

        Node quantified(Node atom) {
            if (pos >= s.length()) {
                return atom;
            }
            char c = s.charAt(pos);
            int min;
            int max;
            switch (c) {
                case '?' -> {
                    min = 0;
                    max = 1;
                }
                case '*' -> {
                    min = 0;
                    max = UNBOUNDED;
                }
                case '+' -> {
                    min = 1;
                    max = UNBOUNDED;
                }
                case '{' -> {
                    int close = s.indexOf('}', pos);
                    if (close < 0) {
                        throw new ExplainedArgumentException(Explanation.of(MockProblem.REGEX_UNCLOSED_QUANTIFIER));
                    }
                    String body = s.substring(pos + 1, close);
                    try {
                        if (body.contains(",")) {
                            String[] parts = body.split(",", -1);
                            min = Integer.parseInt(parts[0].strip());
                            max = parts[1].isBlank() ? min + UNBOUNDED : Integer.parseInt(parts[1].strip());
                        } else {
                            min = Integer.parseInt(body.strip());
                            max = min;
                        }
                    } catch (NumberFormatException e) {
                        throw new ExplainedArgumentException(Explanation.of(MockProblem.REGEX_BAD_QUANTIFIER, body), e);
                    }
                    if (min < 0 || max < min || max > 1000) {
                        throw new ExplainedArgumentException(Explanation.of(MockProblem.REGEX_BAD_QUANTIFIER, body));
                    }
                    pos = close;
                }
                default -> {
                    return atom;
                }
            }
            pos++;
            if (pos < s.length() && (s.charAt(pos) == '?' || s.charAt(pos) == '+')) {
                pos++; // pigro o possessivo: per generare è lo stesso
            }
            return new Repeat(atom, min, max);
        }

        void expect(char c) {
            if (pos >= s.length() || s.charAt(pos) != c) {
                throw new ExplainedArgumentException(Explanation.of(MockProblem.REGEX_MISSING, c, s));
            }
            pos++;
        }
    }

    private static final String DIGITS = "0123456789";
    private static final String WORD = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ" + DIGITS + "_";

    private static String classShorthand(char c) {
        return switch (c) {
            case 'd' -> DIGITS;
            case 'w' -> WORD;
            case 's' -> " ";
            case 'D' -> negate(DIGITS);
            case 'W' -> negate(WORD);
            case 'S' -> negate(" ");
            default -> null;
        };
    }

    private static String printable() {
        StringBuilder sb = new StringBuilder();
        for (char c = 32; c < 127; c++) {
            sb.append(c);
        }
        return sb.toString();
    }

    private static String negate(String chars) {
        StringBuilder sb = new StringBuilder();
        for (char c : PRINTABLE.toCharArray()) {
            if (chars.indexOf(c) < 0) {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
