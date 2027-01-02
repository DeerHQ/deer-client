package deer.client.app.tools;

import deer.client.app.I18n;
import deer.client.db.backup.DataPump;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Che cosa un'importazione creerà, sovrascriverà o salterà, dalle tabelle contenute nel file. */
record ImportPreview(List<String> created, List<String> overwritten, List<String> appended, List<String> skipped,
        List<String> missing) {

    /** Le tabelle già presenti in uno schema. */
    interface Existing {
        List<String> tables(String owner) throws SQLException;
    }

    static ImportPreview of(DataPump.Import request, List<String> inFile, Existing existing) throws SQLException {
        var out = new ImportPreview(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>(),
                new ArrayList<>());
        Set<String> names = request.names().stream().map(ImportPreview::upper).collect(Collectors.toSet());
        Map<String, Set<String>> known = new HashMap<>();
        for (String full : inFile) {
            int dot = full.indexOf('.');
            String owner = full.substring(0, dot);
            String table = full.substring(dot + 1);
            boolean chosen = switch (request.scope()) {
                case FULL -> true;
                case SCHEMAS -> names.contains(upper(owner));
                case TABLES -> upper(owner).equals(upper(request.schema())) && names.contains(upper(table));
            };
            if (!chosen) {
                continue;
            }
            String target = !request.fromSchema().isBlank() && !request.toSchema().isBlank()
                    && upper(request.fromSchema()).equals(upper(owner)) ? upper(request.toSchema()) : owner;
            Set<String> present = known.get(target);
            if (present == null) {
                // Fra virgolette: il nome è già quello del catalogo.
                present = Set.copyOf(existing.tables("\"" + target + "\""));
                known.put(target, present);
            }
            String shown = target + "." + table;
            if (!present.contains(table)) {
                (request.content() == DataPump.Content.DATA ? out.missing : out.created).add(shown);
            } else {
                switch (request.tableAction()) {
                    case SKIP -> out.skipped.add(shown);
                    case APPEND -> out.appended.add(shown);
                    case TRUNCATE, REPLACE -> out.overwritten.add(shown);
                }
            }
        }
        return out;
    }

    private static String upper(String name) {
        return name.strip().replace("\"", "").toUpperCase(Locale.ROOT);
    }

    /** Il riassunto da mostrare. */
    String text() {
        return line("backup.pump.will.create", created) + line("backup.pump.will.overwrite", overwritten)
                + line("backup.pump.will.append", appended) + line("backup.pump.will.skip", skipped)
                + line("backup.pump.will.missing", missing);
    }

    private static String line(String key, List<String> tables) {
        return I18n.t(key, String.join(", ", tables.isEmpty() ? List.of("-") : tables)) + "\n";
    }
}
