package deer.client.app.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.Parameter;
import deer.client.sqltools.SqlParameters;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** La definizione di un report o di un modulo, in un file di testo: nessuna password e nessun dato. */
record ReportDefinition(String title, String query, List<String> groups, List<String> totals) {
    ReportDefinition {
        title = title == null ? "" : title;
        query = query == null ? "" : query.strip();
        groups = groups == null ? List.of() : List.copyOf(groups);
        totals = totals == null ? List.of() : List.copyOf(totals);
    }

    /** La query con {@code ?} al posto dei parametri, e i loro valori nello stesso ordine. */
    record Statement(String sql, List<Object> values) {}

    static ReportDefinition read(Path file) throws IOException {
        return new ObjectMapper().readValue(Files.readString(file), ReportDefinition.class);
    }

    void write(Path file) throws IOException {
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(file.toFile(), this);
    }

    List<String> parameterNames(SqlFlavor flavor) {
        return SqlParameters.find(query, flavor).stream().map(Parameter::name).distinct().toList();
    }

    Statement bind(Map<String, String> values, SqlFlavor flavor) {
        StringBuilder sql = new StringBuilder();
        List<Object> bound = new ArrayList<>();
        int from = 0;
        for (Parameter p : SqlParameters.find(query, flavor)) {
            sql.append(query, from, p.start()).append('?');
            bound.add(value(values.getOrDefault(p.name(), "")));
            from = p.end();
        }
        return new Statement(sql.append(query.substring(from)).toString(), bound);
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
