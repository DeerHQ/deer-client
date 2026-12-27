package deer.client.app.widgets;

import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.text.Text;
import javafx.scene.text.TextFlow;

/**
 * L'anteprima in sola lettura di un valore HTML, come testo con stile.
 * L'HTML passa prima da {@link HtmlSanitizer}, che toglie script, stili,
 * immagini, link e ogni indirizzo; poi diventa una sequenza di pezzi di testo
 * ({@link Run}) con grassetto, corsivo, carattere a spaziatura fissa e titoli,
 * con elenchi puntati o numerati e tabelle in colonne separate da tabulazioni.
 * Nessun motore HTML: niente si esegue e niente si carica.
 */
public final class HtmlPreview extends BorderPane {
    private static final Pattern TOKEN = Pattern.compile("<(/?)([a-zA-Z0-9]+)[^>]*?(/?)>|([^<]+)");
    private static final Pattern ENTITY = Pattern.compile("&(#[0-9]{1,7}|#[xX][0-9a-fA-F]{1,6}|[A-Za-z][A-Za-z0-9]*);");
    private static final Map<String, String> NAMED = Map.ofEntries(Map.entry("lt", "<"), Map.entry("gt", ">"),
            Map.entry("amp", "&"), Map.entry("quot", "\""), Map.entry("apos", "'"), Map.entry("nbsp", " "),
            Map.entry("egrave", "è"), Map.entry("eacute", "é"), Map.entry("agrave", "à"), Map.entry("igrave", "ì"),
            Map.entry("ograve", "ò"), Map.entry("ugrave", "ù"), Map.entry("Egrave", "È"), Map.entry("euro", "€"),
            Map.entry("copy", "©"), Map.entry("reg", "®"), Map.entry("hellip", "…"), Map.entry("mdash", "—"),
            Map.entry("ndash", "–"), Map.entry("laquo", "«"), Map.entry("raquo", "»"), Map.entry("deg", "°"));

    /**
     * Un pezzo di testo con il suo stile.
     *
     * @param text il testo, entità già risolte
     * @param bold grassetto
     * @param italic corsivo
     * @param mono carattere a spaziatura fissa
     * @param heading livello del titolo, da 1 a 6; 0 se non è un titolo
     */
    public record Run(String text, boolean bold, boolean italic, boolean mono, int heading) {
    }

    private final Label note = new Label(I18n.t("widgets.html.note"));
    private final TextFlow flow = new TextFlow();
    private List<Run> runs = List.of();

    /** Un'anteprima vuota. */
    public HtmlPreview() {
        getStyleClass().add("html-preview");
        note.getStyleClass().add("muted");
        note.setWrapText(true);
        flow.getStyleClass().add("html-preview-text");
        A11y.name(flow, I18n.t("widgets.html.access"));
        ScrollPane scroll = new ScrollPane(flow);
        scroll.setFitToWidth(true);
        setTop(note);
        setCenter(scroll);
    }

    /** Mostra un testo HTML, ripulito e reso come testo con stile. */
    public void show(String html) {
        runs = render(html);
        List<Text> texts = new ArrayList<>(runs.size());
        for (Run r : runs) {
            Text t = new Text(r.text());
            t.getStyleClass().add("html-run");
            if (r.heading() > 0) {
                t.getStyleClass().add("html-h" + r.heading());
            }
            if (r.bold()) {
                t.getStyleClass().add("html-bold");
            }
            if (r.italic()) {
                t.getStyleClass().add("html-italic");
            }
            if (r.mono()) {
                t.getStyleClass().add("html-mono");
            }
            texts.add(t);
        }
        flow.getChildren().setAll(texts);
    }

    /** I pezzi mostrati per ultimi. */
    public List<Run> runs() {
        return runs;
    }

    /** Il testo mostrato per ultimo, senza stile. */
    public String text() {
        StringBuilder out = new StringBuilder();
        runs.forEach(r -> out.append(r.text()));
        return out.toString();
    }

    /** L'HTML ripulito diventa pezzi di testo con stile; i pezzi vicini con lo stesso stile si uniscono. */
    public static List<Run> render(String html) {
        String clean = HtmlSanitizer.sanitize(html == null ? "" : html);
        List<Run> out = new ArrayList<>();
        int bold = 0;
        int italic = 0;
        int mono = 0;
        int pre = 0;
        int heading = 0;
        Deque<int[]> lists = new ArrayDeque<>(); // {numerato 0/1, prossimo numero}
        boolean firstCell = true;
        Matcher m = TOKEN.matcher(clean);
        while (m.find()) {
            if (m.group(4) != null) {
                String t = unescape(m.group(4));
                if (pre == 0) {
                    t = t.replaceAll("\\s+", " ");
                    if (endsWithBreak(out) && t.startsWith(" ")) {
                        t = t.substring(1);
                    }
                }
                add(out, t, bold > 0 || heading > 0, italic > 0, mono > 0, heading);
                continue;
            }
            boolean closing = !m.group(1).isEmpty();
            boolean selfClosing = !m.group(3).isEmpty();
            String tag = m.group(2).toLowerCase(Locale.ROOT);
            int delta = closing ? -1 : (selfClosing ? 0 : 1);
            switch (tag) {
                case "b", "strong", "th" -> bold = Math.max(0, bold + delta);
                case "i", "em", "cite", "var" -> italic = Math.max(0, italic + delta);
                case "code", "kbd", "samp", "tt" -> mono = Math.max(0, mono + delta);
                case "pre" -> {
                    mono = Math.max(0, mono + delta);
                    pre = Math.max(0, pre + delta);
                }
                default -> {
                }
            }
            switch (tag) {
                case "br" -> add(out, "\n", false, false, false, 0);
                case "hr" -> {
                    block(out);
                    add(out, "────────\n", false, false, false, 0);
                }
                case "h1", "h2", "h3", "h4", "h5", "h6" -> {
                    block(out);
                    heading = closing ? 0 : tag.charAt(1) - '0';
                }
                case "ul", "ol" -> {
                    block(out);
                    if (closing) {
                        lists.poll();
                    } else if (!selfClosing) {
                        lists.push(new int[] {tag.equals("ol") ? 1 : 0, 1});
                    }
                }
                case "li" -> {
                    block(out);
                    if (!closing) {
                        int[] list = lists.peek();
                        String indent = "  ".repeat(Math.max(0, lists.size() - 1));
                        String marker = list != null && list[0] == 1 ? (list[1]++) + ". " : "• ";
                        add(out, indent + marker, false, false, false, 0);
                    }
                }
                case "tr" -> {
                    block(out);
                    firstCell = true;
                }
                case "td", "th" -> {
                    if (!closing) {
                        if (!firstCell) {
                            add(out, "\t", false, false, false, 0);
                        }
                        firstCell = false;
                    }
                }
                case "p", "div", "table", "blockquote", "pre", "dl", "dt", "dd", "section", "article", "header",
                        "footer", "caption", "thead", "tbody", "tfoot" -> block(out);
                default -> {
                }
            }
        }
        // Niente righe vuote in fondo.
        while (!out.isEmpty()) {
            Run last = out.getLast();
            String t = last.text().stripTrailing();
            if (t.isEmpty()) {
                out.removeLast();
            } else {
                out.set(out.size() - 1, new Run(t, last.bold(), last.italic(), last.mono(), last.heading()));
                break;
            }
        }
        return List.copyOf(out);
    }

    private static void add(List<Run> out, String text, boolean bold, boolean italic, boolean mono, int heading) {
        if (text.isEmpty()) {
            return;
        }
        if (!out.isEmpty()) {
            Run last = out.getLast();
            if (last.bold() == bold && last.italic() == italic && last.mono() == mono && last.heading() == heading) {
                out.set(out.size() - 1, new Run(last.text() + text, bold, italic, mono, heading));
                return;
            }
        }
        out.add(new Run(text, bold, italic, mono, heading));
    }

    /** Un blocco comincia su una riga nuova. */
    private static void block(List<Run> out) {
        if (!endsWithBreak(out)) {
            add(out, "\n", false, false, false, 0);
        }
    }

    private static boolean endsWithBreak(List<Run> out) {
        return out.isEmpty() || out.getLast().text().endsWith("\n");
    }

    /** Risolve le entità: numeriche e le più comuni con nome; le altre restano come sono. */
    static String unescape(String s) {
        if (s.indexOf('&') < 0) {
            return s;
        }
        Matcher m = ENTITY.matcher(s);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String e = m.group(1);
            String value = null;
            try {
                if (e.startsWith("#x") || e.startsWith("#X")) {
                    value = Character.toString(Integer.parseInt(e.substring(2), 16));
                } else if (e.startsWith("#")) {
                    value = Character.toString(Integer.parseInt(e.substring(1)));
                } else {
                    value = NAMED.get(e);
                }
            } catch (IllegalArgumentException ex) {
                value = null;
            }
            m.appendReplacement(out, Matcher.quoteReplacement(value == null ? m.group() : value));
        }
        m.appendTail(out);
        return out.toString();
    }
}
