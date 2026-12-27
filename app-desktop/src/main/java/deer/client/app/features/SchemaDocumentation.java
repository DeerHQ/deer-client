package deer.client.app.features;

import deer.client.app.I18n;
import deer.client.app.notes.NoteText;
import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.TableInfo;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * La documentazione di uno schema, senza interfaccia: tabelle con colonne
 * (tipi, commenti, valori predefiniti), chiavi primarie, chiavi esterne nei
 * due versi (quelle che la tabella usa e quelle che la puntano), indici,
 * viste con il loro SQL, routine e il diagramma ER in SVG. Si scrive in HTML,
 * in un file solo (stile e diagramma dentro) o in una cartella con una
 * pagina per tabella, oppure in Markdown con il diagramma in un file SVG
 * accanto. Le note scritte sugli oggetti nel progetto (schema, tabelle e
 * colonne) entrano accanto ai commenti del database.
 */
public final class SchemaDocumentation {
    private SchemaDocumentation() {}

    /** Il formato. */
    public enum Format {
        HTML_FILE, HTML_FOLDER, MARKDOWN
    }

    /**
     * Un oggetto con un testo SQL: una vista o una routine.
     *
     * @param kind il tipo
     * @param name il nome
     * @param source il testo SQL, vuoto se il database non lo dà
     */
    public record SourceObject(MetaKind kind, String name, String source) {
        /** Normalizza il testo. */
        public SourceObject {
            source = source == null ? "" : source;
        }
    }

    /**
     * Che cosa documentare.
     *
     * @param title il titolo, per esempio lo schema
     * @param subtitle la riga sotto il titolo, per esempio connessione e database
     * @param tables le tabelle, con colonne, chiavi e indici
     * @param views le viste
     * @param routines procedure e funzioni
     * @param erSvg il diagramma ER in SVG, vuoto per nessuno
     * @param notes le note sugli oggetti dello schema
     */
    public record Model(String title, String subtitle, List<TableInfo> tables, List<SourceObject> views,
            List<SourceObject> routines, String erSvg, Notes notes) {
        /** Senza note. */
        public Model(String title, String subtitle, List<TableInfo> tables, List<SourceObject> views,
                List<SourceObject> routines, String erSvg) {
            this(title, subtitle, tables, views, routines, erSvg, Notes.NONE);
        }

        /** Copia le liste, ordina le tabelle per nome. */
        public Model {
            notes = notes == null ? Notes.NONE : notes;
            tables = tables.stream().sorted(Comparator.comparing((TableInfo t) -> t.table().name()
                    .toLowerCase(Locale.ROOT)).thenComparing(t -> t.table().name())).toList();
            views = List.copyOf(views);
            routines = List.copyOf(routines);
            erSvg = erSvg == null ? "" : erSvg;
            subtitle = subtitle == null ? "" : subtitle;
        }
    }

    /** Le note sugli oggetti dello schema documentato, in Markdown. */
    @FunctionalInterface
    public interface Notes {
        /** Nessuna nota. */
        Notes NONE = (table, column) -> "";

        /**
         * La nota di un oggetto dello schema.
         *
         * @param table la tabella, o {@code null} per la nota dello schema
         * @param column la colonna, o {@code null} per la nota della tabella
         * @return la nota in Markdown, vuota se non c'è
         */
        String note(String table, String column);

        /** La nota, mai {@code null}; un errore vale come nessuna nota. */
        default String of(String table, String column) {
            try {
                String n = note(table, column);
                return n == null ? "" : n.strip();
            } catch (RuntimeException e) {
                return "";
            }
        }
    }

    /** Una chiave esterna di un'altra tabella che punta a questa. */
    private record Incoming(TableInfo table, ForeignKeyDef key) {}

    /**
     * Dove porta ogni collegamento: il nome di file di ogni tabella, che è anche la sua ancora, e le chiavi
     * esterne che la puntano. Le tabelle si riconoscono per schema e nome esatto.
     */
    private static final class Links {
        private final List<TableInfo> tables;
        private final Map<TableInfo, String> files = new IdentityHashMap<>();
        private final Map<TableInfo, List<Incoming>> incoming = new IdentityHashMap<>();

        Links(List<TableInfo> tables) {
            this.tables = tables;
            List<String> names = uniqueNames(tables.stream().map(t -> t.table().name()).toList());
            for (int i = 0; i < tables.size(); i++) {
                files.put(tables.get(i), names.get(i));
            }
            for (TableInfo t : tables) {
                for (ForeignKeyDef fk : t.foreignKeys()) {
                    target(t, fk).ifPresent(to -> incoming.computeIfAbsent(to, k -> new ArrayList<>())
                            .add(new Incoming(t, fk)));
                }
            }
        }

        /** La tabella puntata, vuoto se non è fra quelle documentate. */
        Optional<TableInfo> target(TableInfo from, ForeignKeyDef fk) {
            String schema = refSchema(from, fk);
            List<TableInfo> found = tables.stream().filter(t -> schemaOf(t).equals(schema)
                    && t.table().name().equalsIgnoreCase(fk.refTable())).toList();
            // SQLite dà il nome com'è scritto nella chiave: le maiuscole possono essere altre.
            return found.stream().filter(t -> t.table().name().equals(fk.refTable())).findFirst()
                    .or(() -> found.size() == 1 ? Optional.of(found.getFirst()) : Optional.empty());
        }

        /** Il nome della tabella puntata, con lo schema se è un altro. */
        String label(TableInfo from, ForeignKeyDef fk) {
            String schema = refSchema(from, fk);
            return schema.equals(schemaOf(from)) ? fk.refTable() : schema + "." + fk.refTable();
        }

        List<Incoming> incoming(TableInfo t) {
            return incoming.getOrDefault(t, List.of());
        }

        String anchor(TableInfo t) {
            return "t-" + files.get(t);
        }

        /** Il collegamento a una tabella: un'ancora nel file unico, una pagina nel sito. */
        String href(TableInfo t, boolean site, boolean fromTablePage) {
            return site ? (fromTablePage ? "" : "tabelle/") + files.get(t) + ".html" : "#" + anchor(t);
        }

        private static String refSchema(TableInfo from, ForeignKeyDef fk) {
            return fk.refSchema() == null || fk.refSchema().isEmpty() ? schemaOf(from) : fk.refSchema();
        }

        private static String schemaOf(TableInfo t) {
            return t.table().schema() == null ? "" : t.table().schema();
        }
    }

    /**
     * Scrive la documentazione. Per {@link Format#HTML_FILE} e
     * {@link Format#MARKDOWN} {@code target} è il file ({@code .html} o
     * {@code .md}; il Markdown mette il diagramma in un {@code -er.svg}
     * accanto); per {@link Format#HTML_FOLDER} è la cartella.
     *
     * @return i file scritti
     */
    public static List<Path> write(Model model, Format format, Path target) throws IOException {
        List<Path> written = new ArrayList<>();
        switch (format) {
            case HTML_FILE -> {
                Files.writeString(target, html(model), StandardCharsets.UTF_8);
                written.add(target);
            }
            case MARKDOWN -> {
                String base = target.getFileName().toString().replaceFirst("\\.md$", "");
                String svgName = base + "-er.svg";
                Files.writeString(target, markdown(model, model.erSvg().isEmpty() ? null : svgName),
                        StandardCharsets.UTF_8);
                written.add(target);
                if (!model.erSvg().isEmpty()) {
                    Path svg = target.resolveSibling(svgName);
                    Files.writeString(svg, model.erSvg(), StandardCharsets.UTF_8);
                    written.add(svg);
                }
            }
            case HTML_FOLDER -> {
                Files.createDirectories(target);
                for (var e : site(model).entrySet()) {
                    Path f = target.resolve(e.getKey());
                    Files.createDirectories(f.getParent());
                    Files.writeString(f, e.getValue(), StandardCharsets.UTF_8);
                    written.add(f);
                }
            }
        }
        return written;
    }

    // ------------------------------------------------------------------ HTML

    /** La documentazione in un solo file HTML, con lo stile e il diagramma dentro. */
    public static String html(Model m) {
        StringBuilder sb = new StringBuilder();
        head(sb, m.title(), "<style>\n" + CSS + "</style>");
        sb.append("<h1>").append(esc(m.title())).append("</h1>\n");
        if (!m.subtitle().isEmpty()) {
            sb.append("<p class=\"sub\">").append(esc(m.subtitle())).append("</p>\n");
        }
        noteHtml(sb, m.notes().of(null, null));
        Links links = new Links(m.tables());
        toc(sb, m, links, false);
        if (!m.erSvg().isEmpty()) {
            sb.append("<h2 id=\"er\">").append(esc(I18n.t("doc.er"))).append("</h2>\n<div class=\"er\">\n")
                    .append(stripXmlDeclaration(m.erSvg())).append("</div>\n");
        }
        if (!m.tables().isEmpty()) {
            sb.append("<h2 id=\"tables\">").append(esc(I18n.t("doc.tables"))).append("</h2>\n");
        }
        for (TableInfo t : m.tables()) {
            table(sb, t, links, false, "h3", m.notes());
        }
        sources(sb, m);
        sb.append("</body>\n</html>\n");
        return sb.toString();
    }

    /**
     * La documentazione come sito: {@code index.html} con l'indice, il
     * diagramma e le viste, una pagina per tabella in {@code tabelle/},
     * {@code style.css} e {@code er.svg}.
     *
     * @return i file, per percorso relativo
     */
    public static Map<String, String> site(Model m) {
        Map<String, String> files = new LinkedHashMap<>();
        files.put("style.css", CSS);
        Links links = new Links(m.tables());
        StringBuilder index = new StringBuilder();
        head(index, m.title(), "<link rel=\"stylesheet\" href=\"style.css\">");
        index.append("<h1>").append(esc(m.title())).append("</h1>\n");
        if (!m.subtitle().isEmpty()) {
            index.append("<p class=\"sub\">").append(esc(m.subtitle())).append("</p>\n");
        }
        noteHtml(index, m.notes().of(null, null));
        toc(index, m, links, true);
        if (!m.erSvg().isEmpty()) {
            files.put("er.svg", m.erSvg());
            index.append("<h2 id=\"er\">").append(esc(I18n.t("doc.er"))).append("</h2>\n")
                    .append("<div class=\"er\"><img src=\"er.svg\" alt=\"").append(esc(I18n.t("doc.er")))
                    .append("\"></div>\n");
        }
        sources(index, m);
        index.append("</body>\n</html>\n");
        files.put("index.html", index.toString());
        for (TableInfo t : m.tables()) {
            StringBuilder page = new StringBuilder();
            head(page, t.table().name() + " · " + m.title(), "<link rel=\"stylesheet\" href=\"../style.css\">");
            page.append("<p class=\"sub\"><a href=\"../index.html\">← ").append(esc(m.title())).append("</a></p>\n");
            table(page, t, links, true, "h1", m.notes());
            page.append("</body>\n</html>\n");
            files.put(links.href(t, true, false), page.toString());
        }
        return files;
    }

    private static void head(StringBuilder sb, String title, String style) {
        sb.append("<!DOCTYPE html>\n<html lang=\"").append(esc(I18n.t("doc.lang"))).append("\">\n<head>\n")
                .append("<meta charset=\"utf-8\">\n<meta name=\"generator\" content=\"Deer Client\">\n<title>")
                .append(esc(title)).append("</title>\n").append(style).append("\n</head>\n<body>\n");
    }

    private static void toc(StringBuilder sb, Model m, Links links, boolean site) {
        sb.append("<nav><ul>\n");
        if (!m.erSvg().isEmpty()) {
            sb.append("<li><a href=\"#er\">").append(esc(I18n.t("doc.er"))).append("</a></li>\n");
        }
        if (!m.tables().isEmpty()) {
            sb.append("<li>").append(esc(I18n.t("doc.tables"))).append(" (").append(m.tables().size())
                    .append(")<ul>\n");
            for (TableInfo t : m.tables()) {
                sb.append("<li><a href=\"").append(links.href(t, site, false)).append("\">")
                        .append(esc(t.table().name())).append("</a></li>\n");
            }
            sb.append("</ul></li>\n");
        }
        if (!m.views().isEmpty()) {
            sb.append("<li><a href=\"#views\">").append(esc(I18n.t("doc.views"))).append("</a> (")
                    .append(m.views().size()).append(")</li>\n");
        }
        if (!m.routines().isEmpty()) {
            sb.append("<li><a href=\"#routines\">").append(esc(I18n.t("doc.routines"))).append("</a> (")
                    .append(m.routines().size()).append(")</li>\n");
        }
        sb.append("</ul></nav>\n");
    }

    private static void table(StringBuilder sb, TableInfo t, Links links, boolean site,
            String heading, Notes notes) {
        String name = t.table().name();
        boolean view = t.table().kind() == MetaKind.VIEW || t.table().kind() == MetaKind.MATERIALIZED_VIEW;
        sb.append("<section class=\"table\" id=\"").append(links.anchor(t)).append("\">\n<").append(heading).append('>')
                .append(esc(name)).append(view ? " <small>" + esc(I18n.t("doc.view")) + "</small>" : "")
                .append("</").append(heading).append(">\n");
        if (!t.comment().isBlank()) {
            sb.append("<p>").append(esc(t.comment())).append("</p>\n");
        }
        noteHtml(sb, notes.of(name, null));
        boolean noted = t.columns().stream().anyMatch(c -> !notes.of(name, c.name()).isEmpty());
        sb.append("<table>\n<thead><tr><th>").append(esc(I18n.t("doc.column"))).append("</th><th>")
                .append(esc(I18n.t("doc.type"))).append("</th><th>").append(esc(I18n.t("doc.null")))
                .append("</th><th>").append(esc(I18n.t("doc.default"))).append("</th><th>")
                .append(esc(I18n.t("doc.comment"))).append("</th>")
                .append(noted ? "<th>" + esc(I18n.t("doc.note")) + "</th>" : "").append("</tr></thead>\n<tbody>\n");
        for (ColumnDef c : t.columns()) {
            boolean pk = t.primaryKey().contains(c.name());
            boolean fk = t.foreignKeys().stream().anyMatch(f -> f.columns().contains(c.name()));
            sb.append("<tr><td>").append(pk ? "<span class=\"pk\" title=\"PK\">PK</span> " : "")
                    .append(fk ? "<span class=\"fk\" title=\"FK\">FK</span> " : "").append("<code>")
                    .append(esc(c.name())).append("</code></td><td><code>").append(esc(typeOf(c)))
                    .append("</code></td><td>").append(c.nullable() ? esc(I18n.t("doc.yes")) : "NOT NULL")
                    .append("</td><td>").append(c.defaultValue() == null ? "" : "<code>" + esc(c.defaultValue())
                            + "</code>")
                    .append(c.autoIncrement() ? " <small>" + esc(I18n.t("doc.auto")) + "</small>" : "")
                    .append("</td><td>").append(esc(c.comment())).append("</td>")
                    .append(noted ? "<td class=\"note\">" + NoteText.html(notes.of(name, c.name())) + "</td>" : "")
                    .append("</tr>\n");
        }
        sb.append("</tbody>\n</table>\n");
        if (!t.primaryKey().isEmpty()) {
            sb.append("<p><strong>").append(esc(I18n.t("doc.primaryKey"))).append(":</strong> <code>")
                    .append(esc(String.join(", ", t.primaryKey()))).append("</code></p>\n");
        }
        if (!t.foreignKeys().isEmpty()) {
            sb.append("<h4>").append(esc(I18n.t("doc.references"))).append("</h4>\n<ul>\n");
            for (ForeignKeyDef fk : t.foreignKeys()) {
                sb.append("<li><code>").append(esc(String.join(", ", fk.columns()))).append("</code> → ")
                        .append(links.target(t, fk).map(to -> "<a href=\"" + links.href(to, site, site) + "\">"
                                + esc(to.table().name()) + "</a>").orElseGet(() -> esc(links.label(t, fk))))
                        .append(" (<code>").append(esc(String.join(", ", fk.refColumns()))).append("</code>)")
                        .append(fk.name().isEmpty() ? "" : " <small>" + esc(fk.name()) + "</small>")
                        .append(rules(fk)).append("</li>\n");
            }
            sb.append("</ul>\n");
        }
        List<Incoming> refs = links.incoming(t);
        if (!refs.isEmpty()) {
            sb.append("<h4>").append(esc(I18n.t("doc.referencedBy"))).append("</h4>\n<ul>\n");
            for (Incoming r : refs) {
                sb.append("<li><a href=\"").append(links.href(r.table(), site, site)).append("\">")
                        .append(esc(r.table().table().name())).append("</a> (<code>")
                        .append(esc(String.join(", ", r.key().columns()))).append("</code>) → <code>")
                        .append(esc(String.join(", ", r.key().refColumns()))).append("</code>")
                        .append(r.key().name().isEmpty() ? "" : " <small>" + esc(r.key().name()) + "</small>")
                        .append("</li>\n");
            }
            sb.append("</ul>\n");
        }
        if (!t.indexes().isEmpty()) {
            sb.append("<h4>").append(esc(I18n.t("doc.indexes"))).append("</h4>\n<ul>\n");
            for (IndexDef i : t.indexes()) {
                sb.append("<li><code>").append(esc(i.name())).append("</code>")
                        .append(i.unique() ? " <small>UNIQUE</small>" : "").append(": <code>")
                        .append(esc(i.summary())).append("</code></li>\n");
            }
            sb.append("</ul>\n");
        }
        sb.append("</section>\n");
    }

    private static void sources(StringBuilder sb, Model m) {
        if (!m.views().isEmpty()) {
            sb.append("<h2 id=\"views\">").append(esc(I18n.t("doc.views"))).append("</h2>\n");
            List<String> names = uniqueNames(m.views().stream().map(SourceObject::name).toList());
            for (int i = 0; i < names.size(); i++) {
                SourceObject v = m.views().get(i);
                sb.append("<section id=\"v-").append(names.get(i)).append("\"><h3>")
                        .append(esc(v.name())).append("</h3>\n<pre><code>").append(esc(v.source().strip()))
                        .append("</code></pre></section>\n");
            }
        }
        if (!m.routines().isEmpty()) {
            sb.append("<h2 id=\"routines\">").append(esc(I18n.t("doc.routines"))).append("</h2>\n");
            for (SourceObject r : m.routines()) {
                sb.append("<section><h3>").append(esc(r.name())).append(" <small>")
                        .append(esc(r.kind() == MetaKind.PROCEDURE ? I18n.t("doc.procedure") : I18n.t("doc.function")))
                        .append("</small></h3>\n");
                if (!r.source().isBlank()) {
                    sb.append("<pre><code>").append(esc(r.source().strip())).append("</code></pre>\n");
                }
                sb.append("</section>\n");
            }
        }
    }

    // ------------------------------------------------------------------ Markdown

    /**
     * La documentazione in Markdown.
     *
     * @param svgFile il nome del file SVG del diagramma, accanto al Markdown; {@code null} per nessuno
     */
    public static String markdown(Model m, String svgFile) {
        StringBuilder sb = new StringBuilder("# ").append(md(m.title())).append("\n\n");
        if (!m.subtitle().isEmpty()) {
            sb.append(md(m.subtitle())).append("\n\n");
        }
        noteMarkdown(sb, m.notes().of(null, null));
        if (svgFile != null) {
            sb.append("## ").append(I18n.t("doc.er")).append("\n\n![").append(I18n.t("doc.er")).append("](")
                    .append(svgFile).append(")\n\n");
        }
        Links links = new Links(m.tables());
        if (!m.tables().isEmpty()) {
            sb.append("## ").append(I18n.t("doc.tables")).append("\n\n");
        }
        for (TableInfo t : m.tables()) {
            sb.append("### ").append(md(t.table().name())).append("\n\n");
            if (!t.comment().isBlank()) {
                sb.append(md(t.comment())).append("\n\n");
            }
            String name = t.table().name();
            noteMarkdown(sb, m.notes().of(name, null));
            boolean noted = t.columns().stream().anyMatch(c -> !m.notes().of(name, c.name()).isEmpty());
            sb.append("| ").append(I18n.t("doc.column")).append(" | ").append(I18n.t("doc.type")).append(" | ")
                    .append(I18n.t("doc.null")).append(" | ").append(I18n.t("doc.default")).append(" | ")
                    .append(I18n.t("doc.comment")).append(noted ? " | " + I18n.t("doc.note") : "")
                    .append(noted ? " |\n|---|---|---|---|---|---|\n" : " |\n|---|---|---|---|---|\n");
            for (ColumnDef c : t.columns()) {
                String mark = (t.primaryKey().contains(c.name()) ? "PK " : "")
                        + (t.foreignKeys().stream().anyMatch(f -> f.columns().contains(c.name())) ? "FK " : "");
                sb.append("| ").append(mark).append('`').append(cell(c.name())).append("` | `")
                        .append(cell(typeOf(c))).append("` | ").append(c.nullable() ? I18n.t("doc.yes") : "NOT NULL")
                        .append(" | ").append(c.defaultValue() == null ? "" : "`" + cell(c.defaultValue()) + "`")
                        .append(" | ").append(cell(c.comment()))
                        .append(noted ? " | " + NoteText.markdownCell(m.notes().of(name, c.name())) : "")
                        .append(" |\n");
            }
            sb.append('\n');
            if (!t.primaryKey().isEmpty()) {
                sb.append("**").append(I18n.t("doc.primaryKey")).append(":** `")
                        .append(String.join(", ", t.primaryKey())).append("`\n\n");
            }
            if (!t.foreignKeys().isEmpty()) {
                sb.append("**").append(I18n.t("doc.references")).append(":**\n\n");
                for (ForeignKeyDef fk : t.foreignKeys()) {
                    sb.append("- `").append(String.join(", ", fk.columns())).append("` → ")
                            .append(md(links.label(t, fk)))
                            .append(" (`").append(String.join(", ", fk.refColumns())).append("`)")
                            .append(rules(fk).replaceAll("<[^>]+>", "")).append('\n');
                }
                sb.append('\n');
            }
            List<Incoming> refs = links.incoming(t);
            if (!refs.isEmpty()) {
                sb.append("**").append(I18n.t("doc.referencedBy")).append(":**\n\n");
                for (Incoming r : refs) {
                    sb.append("- ").append(md(r.table().table().name())).append(" (`").append(String.join(", ", r.key().columns()))
                            .append("`) → `").append(String.join(", ", r.key().refColumns())).append("`\n");
                }
                sb.append('\n');
            }
            if (!t.indexes().isEmpty()) {
                sb.append("**").append(I18n.t("doc.indexes")).append(":**\n\n");
                for (IndexDef i : t.indexes()) {
                    sb.append("- `").append(i.name()).append('`').append(i.unique() ? " UNIQUE" : "").append(": `")
                            .append(i.summary()).append("`\n");
                }
                sb.append('\n');
            }
        }
        if (!m.views().isEmpty()) {
            sb.append("## ").append(I18n.t("doc.views")).append("\n\n");
            for (SourceObject v : m.views()) {
                sb.append("### ").append(md(v.name())).append("\n\n").append(fence(v.source())).append('\n');
            }
        }
        if (!m.routines().isEmpty()) {
            sb.append("## ").append(I18n.t("doc.routines")).append("\n\n");
            for (SourceObject r : m.routines()) {
                sb.append("### ").append(md(r.name())).append(" (")
                        .append(r.kind() == MetaKind.PROCEDURE ? I18n.t("doc.procedure") : I18n.t("doc.function"))
                        .append(")\n\n");
                if (!r.source().isBlank()) {
                    sb.append(fence(r.source())).append('\n');
                }
            }
        }
        return sb.toString();
    }

    /** Una nota in HTML, in un riquadro. */
    private static void noteHtml(StringBuilder sb, String note) {
        if (!note.isEmpty()) {
            sb.append("<div class=\"note\">").append(NoteText.html(note)).append("</div>\n");
        }
    }

    /** Una nota in Markdown, come citazione: i suoi titoli non spezzano la struttura del documento. */
    private static void noteMarkdown(StringBuilder sb, String note) {
        if (!note.isEmpty()) {
            for (String line : note.split("\\R")) {
                sb.append(line.isBlank() ? ">" : "> " + line.stripTrailing()).append('\n');
            }
            sb.append('\n');
        }
    }

    private static String fence(String sql) {
        String fence = sql.contains("```") ? "~~~~" : "```";
        return fence + "sql\n" + sql.strip() + "\n" + fence + "\n";
    }

    // ------------------------------------------------------------------ aiuti

    private static String rules(ForeignKeyDef fk) {
        List<String> r = new ArrayList<>();
        if (!fk.onDelete().equals("NO ACTION")) {
            r.add("ON DELETE " + fk.onDelete());
        }
        if (!fk.onUpdate().equals("NO ACTION")) {
            r.add("ON UPDATE " + fk.onUpdate());
        }
        return r.isEmpty() ? "" : " <small>" + esc(String.join(", ", r)) + "</small>";
    }

    static String typeOf(ColumnDef c) {
        String type = c.typeName();
        int len = TableSpec.lengthOf(c);
        if (len > 0) {
            int scale = TableSpec.scaleOf(c);
            type += "(" + len + (scale > 0 ? "," + scale : "") + ")";
        }
        return type;
    }

    /** Un nome di file diverso per ogni nome, anche dove il disco non distingue le maiuscole. */
    static List<String> uniqueNames(List<String> names) {
        Set<String> used = new HashSet<>();
        List<String> out = new ArrayList<>();
        for (String name : names) {
            String base = fileName(name);
            String unique = base;
            for (int i = 2; !used.add(unique); i++) {
                unique = base + "-" + i;
            }
            out.add(unique);
        }
        return out;
    }

    /** Il nome di file di una tabella: lettere, cifre e trattini, con un codice se il nome ne ha altri. */
    static String fileName(String name) {
        String safe = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]+", "-");
        if (!safe.equals(name.toLowerCase(Locale.ROOT))) {
            safe += "-" + Integer.toHexString(Objects.hashCode(name));
        }
        return safe;
    }

    private static String stripXmlDeclaration(String svg) {
        return svg.replaceFirst("^<\\?xml[^>]*\\?>\\s*", "");
    }

    static String esc(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '&' -> sb.append("&amp;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String md(String s) {
        return s.replaceAll("([\\\\`*_\\[\\]#|<>])", "\\\\$1");
    }

    private static String cell(String s) {
        return s == null ? "" : s.replace("|", "\\|").replace("`", "'").replace("\n", " ");
    }

    private static final String CSS = """
            body { font-family: -apple-system, "Segoe UI", "Helvetica Neue", Arial, sans-serif; margin: 2em auto;
                max-width: 1100px; padding: 0 1em; color: #1f2328; line-height: 1.45; }
            h1 { margin-bottom: .2em; } .sub { color: #6e7781; margin-top: 0; }
            h2 { border-bottom: 1px solid #d0d7de; padding-bottom: .3em; margin-top: 2em; }
            section.table { margin: 1.5em 0 2.5em; }
            table { border-collapse: collapse; width: 100%; font-size: 14px; }
            th, td { border: 1px solid #d0d7de; padding: 4px 8px; text-align: left; vertical-align: top; }
            th { background: #f6f8fa; }
            code { font-family: ui-monospace, Menlo, Consolas, monospace; font-size: 13px; }
            pre { background: #f6f8fa; padding: 10px; overflow: auto; border-radius: 6px; }
            .pk { color: #b35900; font-weight: bold; font-size: 11px; }
            .fk { color: #2f74c0; font-weight: bold; font-size: 11px; }
            small { color: #6e7781; }
            .er { overflow: auto; border: 1px solid #d0d7de; border-radius: 6px; padding: 8px; }
            .er svg, .er img { max-width: none; }
            nav ul { columns: 2; }
            div.note { border-left: 3px solid #2f74c0; background: #f6f8fa; padding: 2px 12px; margin: .6em 0; }
            div.note h5, div.note h6 { margin: .5em 0 .2em; }
            td.note p { margin: 0; }
            """;
}
