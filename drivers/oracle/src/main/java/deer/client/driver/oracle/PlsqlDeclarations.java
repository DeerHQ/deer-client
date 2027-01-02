package deer.client.driver.oracle;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * I nomi che in un'unità PL/SQL possono essere variabili: {@code DBMS_DEBUG} non le elenca, quindi si
 * chiede il valore di questi e il server dice quali sono visibili. Non è un analizzatore: un nome in più
 * non risponde e basta.
 */
final class PlsqlDeclarations {
    /** Il tipo scritto accanto al nome ({@code ""} se si conosce solo dall'uso) e i campi noti. */
    record Declared(String type, Set<String> fields) {}

    private static final Pattern TOKEN = Pattern.compile("--[^\\n]*|/\\*.*?\\*/|'(?:[^']|'')*'|\"[^\"]*\""
            + "|[\\p{L}_][\\p{L}\\p{N}_$#]*|:=|\\S", Pattern.DOTALL);

    private final List<String> tokens = new ArrayList<>();
    private final Map<String, Declared> out = new LinkedHashMap<>();
    private final Map<String, List<String>> records = new LinkedHashMap<>();

    private PlsqlDeclarations(String source) {
        Matcher m = TOKEN.matcher(source);
        while (m.find()) {
            String t = m.group();
            if (!t.startsWith("--") && !t.startsWith("/*") && !t.startsWith("'")) {
                tokens.add(t);
            }
        }
    }

    /** I nomi in minuscolo, nell'ordine in cui compaiono. */
    static Map<String, Declared> parse(String source) {
        PlsqlDeclarations p = new PlsqlDeclarations(source);
        p.scan();
        p.usages();
        return p.out;
    }

    private String at(int i) {
        return i < tokens.size() ? tokens.get(i).toLowerCase(Locale.ROOT) : "";
    }

    private void scan() {
        boolean declaring = false;
        for (int i = 0; i < tokens.size(); i++) {
            String t = at(i);
            if (t.equals("procedure") || t.equals("function") || t.equals("package")) {
                int j = i + (at(i + 1).equals("body") ? 3 : 2);
                while (at(j).equals(".")) {
                    j += 2;
                }
                if (at(j).equals("(")) {
                    j = parameters(j);
                }
                while (j < tokens.size() && !at(j).equals("is") && !at(j).equals("as") && !at(j).equals(";")) {
                    j++;
                }
                declaring = !at(j).equals(";");
                i = j;
            } else if (t.equals("declare")) {
                declaring = true;
            } else if (t.equals("begin")) {
                declaring = false;
            } else if (t.equals("for") && at(i + 2).equals("in")) {
                add(at(i + 1), "", List.of());
            } else if (declaring && (i == 0 || Set.of(";", "is", "as", "declare").contains(at(i - 1)))) {
                i = statement(i) - 1;
            }
        }
    }

    /** Una dichiarazione; torna l'indice del suo punto e virgola, più uno. */
    private int statement(int from) {
        List<String> words = new ArrayList<>();
        int depth = 0;
        int i = from;
        for (; i < tokens.size() && (depth > 0 || !at(i).equals(";")); i++) {
            String t = at(i);
            depth += t.equals("(") ? 1 : t.equals(")") ? -1 : 0;
            words.add(t);
        }
        if (words.size() < 2) {
            return i + 1;
        }
        String first = words.getFirst();
        if (first.equals("type") && words.size() > 4 && words.get(3).equals("record")) {
            List<String> fields = new ArrayList<>();
            for (int k = 4, level = 0; k < words.size(); k++) {
                level += words.get(k).equals("(") ? 1 : words.get(k).equals(")") ? -1 : 0;
                if (level == 1 && (words.get(k - 1).equals("(") || words.get(k - 1).equals(",")) && k > 4) {
                    fields.add(words.get(k));
                }
            }
            records.put(words.get(1), fields);
        } else if (!Set.of("type", "subtype", "cursor", "pragma", "end").contains(first)) {
            add(first, type(words, words.get(1).equals("constant") ? 2 : 1), List.of());
        }
        return i + 1;
    }

    private static String type(List<String> words, int from) {
        StringBuilder type = new StringBuilder();
        for (int k = from, depth = 0; k < words.size(); k++) {
            String w = words.get(k);
            if (depth == 0 && (w.equals(":=") || w.equals("default") || w.equals("not") || w.equals(",")
                    || w.equals(")"))) {
                break;
            }
            depth += w.equals("(") ? 1 : w.equals(")") ? -1 : 0;
            boolean glued = type.isEmpty() || !Character.isLetterOrDigit(w.charAt(0))
                    || !Character.isLetterOrDigit(type.charAt(type.length() - 1));
            type.append(glued ? "" : " ").append(w);
        }
        return type.toString();
    }

    private int parameters(int open) {
        int depth = 0;
        List<String> words = new ArrayList<>();
        for (int i = open; i < tokens.size(); i++) {
            String t = at(i);
            depth += t.equals("(") ? 1 : t.equals(")") ? -1 : 0;
            if (depth == 0 || depth == 1 && t.equals(",")) {
                if (words.size() > 1) {
                    int k = 1;
                    while (k < words.size() - 1 && Set.of("in", "out", "nocopy").contains(words.get(k))) {
                        k++;
                    }
                    add(words.getFirst(), type(words, k), List.of());
                }
                words.clear();
                if (depth == 0) {
                    return i + 1;
                }
            } else if (!(depth == 1 && t.equals("("))) {
                words.add(t);
            }
        }
        return tokens.size();
    }

    /** I campi visti nell'uso ({@code r.nome}), quelli dei record dichiarati e le pseudo-righe dei trigger. */
    private void usages() {
        for (int i = 0; i + 2 < tokens.size(); i++) {
            if (at(i).equals(":") && (at(i + 1).equals("new") || at(i + 1).equals("old")) && at(i + 2).equals(".")) {
                add(":" + at(i + 1), "", List.of(at(i + 3)));
            } else if (at(i + 1).equals(".") && out.containsKey(at(i)) && !at(i + 3).equals("(")) {
                add(at(i), "", List.of(at(i + 2)));
            }
        }
        out.values().forEach(d -> d.fields().addAll(records.getOrDefault(d.type(), List.of())));
    }

    private void add(String name, String type, List<String> fields) {
        if (name.isEmpty() || !(Character.isLetter(name.charAt(0)) || name.charAt(0) == ':')) {
            return;
        }
        Declared d = out.computeIfAbsent(name, n -> new Declared(type, new LinkedHashSet<>()));
        d.fields().addAll(fields);
    }
}
