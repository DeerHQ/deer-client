package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.app.widgets.CompletionItem;
import deer.client.sql.CodeStructure;
import deer.client.sql.SqlFlavor;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Gli aiuti sul codice procedurale, per l'editor SQL e per la pagina
 * Sorgente: tutto viene dal testo stesso, senza interrogare il server.
 */
public final class CodeAssist {
    private String text;
    private SqlFlavor flavor;
    private CodeStructure structure;

    /** La struttura del testo, rifatta solo quando cambia. */
    public CodeStructure structure(String now, SqlFlavor dialect) {
        if (!now.equals(text) || !Objects.equals(dialect, flavor)) {
            structure = CodeStructure.parse(now, dialect);
            text = now;
            flavor = dialect;
        }
        return structure;
    }

    /** Il genere e la firma di un elemento. */
    public static String describe(CodeStructure.Node node) {
        String key = "code.kind." + node.kind().name();
        return I18n.t(key) + " " + node.signature();
    }

    /** La descrizione del nome scritto nella posizione, se è dichiarato nel testo. */
    public Optional<String> hover(String now, SqlFlavor dialect, int index) {
        return structure(now, dialect).declarationAt(index)
                .map(n -> describe(n) + "\n" + I18n.t("code.line", n.line() + 1));
    }

    /** Le firme della chiamata che si sta scrivendo, con il parametro corrente tra «». */
    public String signature(String now, SqlFlavor dialect, int caret) {
        return structure(now, dialect).callAt(caret).map(call -> {
            List<String> lines = new ArrayList<>();
            for (CodeStructure.Node routine : call.overloads()) {
                List<String> params = new ArrayList<>();
                for (int i = 0; i < routine.params().size(); i++) {
                    String p = routine.params().get(i).text();
                    params.add(i == call.argument() ? "«" + p + "»" : p);
                }
                String line = routine.name() + "(" + String.join(", ", params) + ")";
                if (!lines.contains(line)) {
                    lines.add(line);
                }
            }
            return String.join("\n", lines);
        }).orElse("");
    }

    /** Variabili, parametri e routine del testo che cominciano come la parola prima del cursore. */
    public List<CompletionItem> completions(String now, SqlFlavor dialect, int caret) {
        int from = caret;
        while (from > 0 && wordPart(now.charAt(from - 1))) {
            from--;
        }
        String prefix = now.substring(from, caret).toUpperCase(Locale.ROOT);
        String qualifier = null;
        if (from > 0 && now.charAt(from - 1) == '.') {
            int start = from - 1;
            while (start > 0 && wordPart(now.charAt(start - 1))) {
                start--;
            }
            qualifier = now.substring(start, from - 1);
        } else if (prefix.isEmpty()) {
            return List.of();
        }
        CodeStructure code = structure(now, dialect);
        List<CodeStructure.Node> found = qualifier == null ? code.visible(caret) : members(code.roots(), qualifier);
        List<CompletionItem> out = new ArrayList<>();
        for (CodeStructure.Node n : found) {
            if (n.name().toUpperCase(Locale.ROOT).startsWith(prefix) && !n.name().equalsIgnoreCase(prefix)) {
                CompletionItem item = new CompletionItem(n.name(), n.name(), "variable", describe(n), from, caret);
                if (!out.contains(item)) {
                    out.add(item);
                }
            }
        }
        return out;
    }

    private static List<CodeStructure.Node> members(List<CodeStructure.Node> nodes, String owner) {
        List<CodeStructure.Node> out = new ArrayList<>();
        for (CodeStructure.Node n : nodes) {
            if (n.name().equalsIgnoreCase(owner)) {
                out.addAll(n.children().stream().filter(c -> c.kind() != CodeStructure.Kind.BLOCK).toList());
            }
        }
        return out;
    }

    private static boolean wordPart(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '@' || c == '$' || c == '#';
    }
}
