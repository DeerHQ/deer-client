package deer.client.app.report;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.Parameter;
import deer.client.sqltools.SqlParameters;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * La definizione di un report o di un modulo, in un file di testo da mettere
 * nel progetto: nessuna password e nessun dato.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ReportDefinition(String title, String query, List<String> groups, List<String> totals, String header,
        String footer, boolean pageBreakByGroup, Chart chart, List<Highlight> highlights, List<Section> sections,
        List<Field> fields, List<Action> actions) {

    public ReportDefinition {
        title = text(title);
        query = text(query).strip();
        groups = copy(groups);
        totals = copy(totals);
        header = text(header);
        footer = text(footer);
        highlights = copy(highlights);
        sections = copy(sections);
        fields = copy(fields);
        actions = copy(actions);
    }

    static ReportDefinition of(String title, String query, List<String> groups, List<String> totals) {
        return new ReportDefinition(title, query, groups, totals, "", "", false, null, null, null, null, null);
    }

    /** Un grafico: {@code bar}, {@code line} o {@code pie}, sulle colonne dell'etichetta e del valore. */
    public record Chart(String type, String label, String value) {}

    /** Colora le celle della colonna che rispettano la condizione ({@code > >= < <= = != contains}). */
    public record Highlight(String column, String op, String value, String color) {
        public boolean matches(String cell) {
            if (cell == null || value == null || op == null) {
                return false;
            }
            if (op.equals("contains")) {
                return cell.toLowerCase(java.util.Locale.ROOT).contains(value.toLowerCase(java.util.Locale.ROOT));
            }
            int compared;
            try {
                compared = new BigDecimal(cell.strip()).compareTo(new BigDecimal(value.strip()));
            } catch (NumberFormatException e) {
                if (!op.equals("=") && !op.equals("!=")) {
                    return false;
                }
                compared = cell.equals(value) ? 0 : 1;
            }
            return switch (op) {
                case ">" -> compared > 0;
                case ">=" -> compared >= 0;
                case "<" -> compared < 0;
                case "<=" -> compared <= 0;
                case "=" -> compared == 0;
                case "!=" -> compared != 0;
                default -> false;
            };
        }
    }

    /** Una query in più, dopo la principale. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Section(String title, String query, List<String> groups, List<String> totals, Chart chart,
            List<Highlight> highlights, boolean newPage) {
        public Section {
            title = text(title);
            query = text(query).strip();
            groups = copy(groups);
            totals = copy(totals);
            highlights = copy(highlights);
        }
    }

    /** Un campo del modulo: il controllo del valore di un parametro. {@code list} è una query di sola lettura. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Field(String name, String label, String type, boolean required, String min, String max,
            String pattern, String list) {
        /** La chiave del problema del valore scritto, se ce n'è uno. */
        public Optional<String> problem(String written) {
            if (written == null || written.isEmpty()) {
                return required ? Optional.of("form.invalid.required") : Optional.empty();
            }
            String kind = type == null ? "text" : type;
            try {
                if (kind.equals("integer") || kind.equals("decimal")) {
                    BigDecimal number = new BigDecimal(written.strip());
                    if (kind.equals("integer") && number.stripTrailingZeros().scale() > 0) {
                        return Optional.of("form.invalid.integer");
                    }
                    if (min != null && !min.isBlank() && number.compareTo(new BigDecimal(min.strip())) < 0
                            || max != null && !max.isBlank() && number.compareTo(new BigDecimal(max.strip())) > 0) {
                        return Optional.of("form.invalid.range");
                    }
                } else if (kind.equals("date")) {
                    LocalDate date = LocalDate.parse(written.strip());
                    if (min != null && !min.isBlank() && date.isBefore(LocalDate.parse(min.strip()))
                            || max != null && !max.isBlank() && date.isAfter(LocalDate.parse(max.strip()))) {
                        return Optional.of("form.invalid.range");
                    }
                }
                if (pattern != null && !pattern.isEmpty() && !Pattern.matches(pattern, written)) {
                    return Optional.of("form.invalid.pattern");
                }
            } catch (NumberFormatException e) {
                return Optional.of("form.invalid.number");
            } catch (DateTimeParseException e) {
                return Optional.of("form.invalid.date");
            } catch (PatternSyntaxException e) {
                return Optional.of("form.invalid.pattern");
            }
            return Optional.empty();
        }
    }

    /**
     * Un pulsante del modulo: {@code QUERY} ed {@code EXPORT} leggono soltanto, {@code WRITE}, {@code SCRIPT}
     * e {@code TASK} scrivono e chiedono conferma. {@code target} è il file dello script o il nome dell'attività.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Action(String label, String kind, String sql, String target) {
        public Action {
            label = text(label);
            kind = kind == null || kind.isBlank() ? "QUERY" : kind.strip().toUpperCase(java.util.Locale.ROOT);
            sql = text(sql).strip();
            target = text(target).strip();
        }
    }

    /** La query con {@code ?} al posto dei parametri, e i loro valori nello stesso ordine. */
    record Statement(String sql, List<Object> values) {}

    private static String text(String s) {
        return s == null ? "" : s;
    }

    private static <T> List<T> copy(List<T> list) {
        return list == null ? List.of() : List.copyOf(list);
    }

    static ReportDefinition read(Path file) throws IOException {
        return new ObjectMapper().readValue(Files.readString(file), ReportDefinition.class);
    }

    void write(Path file) throws IOException {
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(file.toFile(), this);
    }

    /** I parametri di tutte le query lette, e dei campi dichiarati. */
    List<String> parameterNames(SqlFlavor flavor) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        fields.forEach(f -> names.add(f.name()));
        List<String> queries = new ArrayList<>(List.of(query));
        sections.forEach(s -> queries.add(s.query()));
        actions.forEach(a -> queries.add(a.sql()));
        queries.forEach(q -> SqlParameters.find(q, flavor).stream().map(Parameter::name).forEach(names::add));
        return List.copyOf(names);
    }

    static Statement bind(String sql, Map<String, String> values, SqlFlavor flavor) {
        StringBuilder out = new StringBuilder();
        List<Object> bound = new ArrayList<>();
        int from = 0;
        for (Parameter p : SqlParameters.find(sql, flavor)) {
            out.append(sql, from, p.start()).append('?');
            bound.add(value(values.getOrDefault(p.name(), "")));
            from = p.end();
        }
        return new Statement(out.append(sql.substring(from)).toString(), bound);
    }

    /** I numeri come numeri, il vuoto come NULL, il resto come testo. */
    static Object value(String text) {
        if (text.isEmpty()) {
            return null;
        }
        if (text.matches("-?(0|[1-9]\\d{0,17})")) {
            return Long.valueOf(text);
        }
        return text.matches("-?(0|[1-9]\\d*)\\.\\d+") ? new BigDecimal(text) : text;
    }
}
