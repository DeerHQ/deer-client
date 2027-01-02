package deer.client.app.features;

import java.util.List;

/** Le griglie collegate come sono mostrate, in JSON o XML. */
final class LinkedExport {

    /**
     * @param parent la griglia da cui dipende, -1 per la prima
     * @param selected la riga del padre a cui si riferiscono le figlie, -1 se nessuna
     */
    record Grid(String table, int parent, List<String> columns, List<List<String>> rows, int selected) {}

    private LinkedExport() {}

    static String json(List<Grid> grids) {
        StringBuilder out = new StringBuilder("[");
        for (int g = 0; g < grids.size(); g++) {
            Grid grid = grids.get(g);
            out.append(g == 0 ? "" : ",").append("\n{\"table\":").append(quote(grid.table()))
                    .append(",\"parent\":").append(grid.parent()).append(",\"selected\":").append(grid.selected())
                    .append(",\"rows\":[");
            for (int r = 0; r < grid.rows().size(); r++) {
                out.append(r == 0 ? "" : ",").append("\n {");
                for (int c = 0; c < grid.columns().size(); c++) {
                    out.append(c == 0 ? "" : ",").append(quote(grid.columns().get(c))).append(':')
                            .append(quote(grid.rows().get(r).get(c)));
                }
                out.append('}');
            }
            out.append("]}");
        }
        return out.append("\n]\n").toString();
    }

    static String xml(List<Grid> grids) {
        StringBuilder out = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<grids>\n");
        for (Grid grid : grids) {
            out.append(" <grid table=\"").append(escape(grid.table())).append("\" parent=\"").append(grid.parent())
                    .append("\" selected=\"").append(grid.selected()).append("\">\n");
            for (List<String> row : grid.rows()) {
                out.append("  <row>");
                for (int c = 0; c < grid.columns().size(); c++) {
                    out.append("<field name=\"").append(escape(grid.columns().get(c))).append('"');
                    if (row.get(c) == null) {
                        out.append(" null=\"true\"/>");
                    } else {
                        out.append('>').append(escape(row.get(c))).append("</field>");
                    }
                }
                out.append("</row>\n");
            }
            out.append(" </grid>\n");
        }
        return out.append("</grids>\n").toString();
    }

    private static String quote(String s) {
        if (s == null) {
            return "null";
        }
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') {
                out.append('\\').append(c);
            } else if (c < 32) {
                out.append(String.format("\\u%04x", (int) c));
            } else {
                out.append(c);
            }
        }
        return out.append('"').toString();
    }

    private static String escape(String s) {
        // I caratteri di controllo che XML non ammette si sostituiscono.
        return s.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", "\uFFFD").replace("&", "&amp;")
                .replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
