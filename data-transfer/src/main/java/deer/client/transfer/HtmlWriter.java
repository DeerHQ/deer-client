package deer.client.transfer;

import java.io.IOException;
import java.io.Writer;
import java.util.List;

/** Una pagina HTML con una tabella; a capo e spazi dei valori si vedono come sono. */
final class HtmlWriter extends TextRowWriter {

    HtmlWriter(Writer out, ExportOptions options) {
        super(out, options);
    }

    @Override
    void writeStart() throws IOException {
        out.write("<!DOCTYPE html>\n<html>\n<head>\n<meta charset=\"" + options.charset().name() + "\">\n"
                + "<title>" + markup(options.tableName(), options.tableName()) + "</title>\n"
                + "<style>table{border-collapse:collapse;font-family:sans-serif;font-size:13px}"
                + "th,td{border:1px solid #ccc;padding:3px 6px;white-space:pre-wrap;vertical-align:top}"
                + "th{background:#eee;text-align:left}td.num{text-align:right}td.null{color:#999}</style>\n"
                + "</head>\n<body>\n<table>\n");
        if (options.header()) {
            StringBuilder b = new StringBuilder("<thead>\n<tr>");
            for (var c : columns) {
                String label = c.label() == null ? "" : c.label();
                b.append("<th>").append(markup(label, label)).append("</th>");
            }
            out.write(b.append("</tr>\n</thead>\n").toString());
        }
        out.write("<tbody>\n");
    }

    @Override
    void writeRow(List<Object> values) throws IOException {
        StringBuilder b = new StringBuilder("<tr>");
        for (int i = 0; i < values.size(); i++) {
            Object v = values.get(i);
            Values.Kind kind = Values.kind(v);
            b.append(switch (kind) {
                case NULL -> "<td class=\"null\">";
                case NUMBER -> "<td class=\"num\">";
                default -> "<td>";
            });
            b.append(markup(text(v), columns.get(i).label())).append("</td>");
        }
        out.write(b.append("</tr>\n").toString());
    }

    @Override
    void writeEnd() throws IOException {
        out.write("</tbody>\n</table>\n</body>\n</html>\n");
        super.writeEnd();
    }
}
