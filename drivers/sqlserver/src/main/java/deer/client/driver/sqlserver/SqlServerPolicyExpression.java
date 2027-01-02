package deer.client.driver.sqlserver;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

/**
 * Le condizioni dei criteri di gestione, come le conserva msdb. Si valutano confronti, LIKE, IN, AND, OR e NOT
 * sulle proprietà note; ogni altra cosa rende la condizione non valutata, mai rispettata.
 */
final class SqlServerPolicyExpression {
    /** Il nodo dell'espressione: operatore, attributo, costante o elenco. */
    sealed interface Term {
        record Attribute(String name) implements Term {}

        record Value(String text) implements Term {}

        record Op(String type, List<Term> operands) implements Term {}
    }

    private SqlServerPolicyExpression() {}

    /** L'espressione, vuota se contiene qualcosa che qui non si sa valutare. */
    static Optional<Term> parse(String xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            Element root = factory.newDocumentBuilder()
                    .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))).getDocumentElement();
            return Optional.of(term(root));
        } catch (ParserConfigurationException | SAXException | IOException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static Term term(Element e) {
        return switch (e.getTagName()) {
            case "Attribute" -> new Term.Attribute(text(e, "Name"));
            case "Constant" -> new Term.Value(text(e, "Value"));
            case "Group" -> term(operands(e).getFirst());
            case "Operator" -> new Term.Op(text(e, "OpType").toUpperCase(Locale.ROOT),
                    operands(e).stream().map(SqlServerPolicyExpression::term).toList());
            case "Function" -> switch (text(e, "FunctionType")) {
                case "True" -> new Term.Value("true");
                case "False" -> new Term.Value("false");
                // Un valore enumerato: il tipo e poi il nome.
                case "Enum" -> term(operands(e).getLast());
                default -> throw new IllegalArgumentException(text(e, "FunctionType"));
            };
            default -> throw new IllegalArgumentException(e.getTagName());
        };
    }

    private static List<Element> operands(Element e) {
        List<Element> out = new ArrayList<>();
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element child && List.of("Attribute", "Constant", "Group", "Operator", "Function")
                    .contains(child.getTagName())) {
                out.add(child);
            }
        }
        return out;
    }

    private static String text(Element e, String tag) {
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element child && child.getTagName().equals(tag)) {
                return child.getTextContent().strip();
            }
        }
        throw new IllegalArgumentException(tag);
    }

    /** Vero, falso, o vuoto se manca una proprietà o un operatore è ignoto. */
    static Optional<Boolean> evaluate(Term term, Map<String, String> properties) {
        if (!(term instanceof Term.Op op)) {
            return Optional.empty();
        }
        switch (op.type()) {
            case "AND", "OR" -> {
                boolean all = op.type().equals("AND");
                boolean result = all;
                for (Term t : op.operands()) {
                    Optional<Boolean> one = evaluate(t, properties);
                    if (one.isEmpty()) {
                        return one;
                    }
                    result = all ? result && one.get() : result || one.get();
                }
                return Optional.of(result);
            }
            case "NOT" -> {
                return evaluate(op.operands().getFirst(), properties).map(b -> !b);
            }
            default -> {
                // I confronti, sotto.
            }
        }
        if (op.operands().size() < 2 || !(op.operands().getFirst() instanceof Term.Attribute a)
                || !properties.containsKey(a.name())) {
            return Optional.empty();
        }
        List<String> values = new ArrayList<>();
        for (Term t : op.operands().subList(1, op.operands().size())) {
            if (t instanceof Term.Value v) {
                values.add(v.text());
            } else if (t instanceof Term.Op list) {
                for (Term item : list.operands()) {
                    if (!(item instanceof Term.Value v)) {
                        return Optional.empty();
                    }
                    values.add(v.text());
                }
            } else {
                return Optional.empty();
            }
        }
        if (values.isEmpty()) {
            return Optional.empty();
        }
        String found = properties.get(a.name());
        String first = values.getFirst();
        return switch (op.type()) {
            case "EQ" -> Optional.of(same(found, first));
            case "NE" -> Optional.of(!same(found, first));
            case "IN" -> Optional.of(values.stream().anyMatch(v -> same(found, v)));
            case "NOT_IN" -> Optional.of(values.stream().noneMatch(v -> same(found, v)));
            case "LIKE" -> Optional.of(like(found, first));
            case "NOT_LIKE" -> Optional.of(!like(found, first));
            case "GT", "GE", "LT", "LE" -> compare(op.type(), found, first);
            default -> Optional.empty();
        };
    }

    private static String plain(String value) {
        return value.toLowerCase(Locale.ROOT).replace("_", "").replaceFirst("^version(?=\\d+$)", "");
    }

    private static boolean same(String found, String wanted) {
        return plain(found).equals(plain(wanted));
    }

    private static Optional<Boolean> compare(String type, String found, String wanted) {
        try {
            int c = Double.compare(Double.parseDouble(plain(found)), Double.parseDouble(plain(wanted)));
            return Optional.of(switch (type) {
                case "GT" -> c > 0;
                case "GE" -> c >= 0;
                case "LT" -> c < 0;
                default -> c <= 0;
            });
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private static boolean like(String found, String pattern) {
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            int close = c == '[' ? pattern.indexOf(']', i + 1) : -1;
            if (close > i + 1) {
                String set = pattern.substring(i + 1, close);
                boolean not = set.startsWith("^");
                regex.append('[').append(not ? "^" : "").append((not ? set.substring(1) : set)
                        .replaceAll("([\\\\\\[&^])", "\\\\$1")).append(']');
                i = close;
            } else {
                regex.append(c == '%' ? ".*" : c == '_' ? "." : Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL)
                .matcher(found).matches();
    }

    /** La condizione in una riga, per il rapporto. */
    static String text(Term term) {
        return switch (term) {
            case Term.Attribute a -> "@" + a.name();
            case Term.Value v -> "'" + v.text() + "'";
            case Term.Op op -> op.operands().size() == 1 ? op.type() + " " + text(op.operands().getFirst())
                    : "(" + String.join(" " + op.type() + " ", op.operands().stream()
                            .map(SqlServerPolicyExpression::text).toList()) + ")";
        };
    }
}
