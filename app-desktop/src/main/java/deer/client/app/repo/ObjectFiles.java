package deer.client.app.repo;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Gli oggetti di uno schema come file di una cartella, uno per oggetto, in
 * {@code <tipo>/<nome>.sql},
 * con il nome del file che dice tipo e nome.
 */
public final class ObjectFiles {
    private ObjectFiles() {}

    /** I tipi il cui testo si rimette nel database sostituendolo. */
    public static final List<MetaKind> REPLACEABLE = List.of(MetaKind.VIEW, MetaKind.MATERIALIZED_VIEW,
            MetaKind.PROCEDURE, MetaKind.FUNCTION, MetaKind.TRIGGER, MetaKind.PACKAGE);

    /** I tipi con un file per oggetto; quelli non sostituibili, se esistono già, si modificano a mano. */
    public static final List<MetaKind> KINDS = java.util.stream.Stream.concat(REPLACEABLE.stream(),
            java.util.stream.Stream.of(MetaKind.TABLE, MetaKind.SEQUENCE, MetaKind.SYNONYM, MetaKind.TYPE)).toList();

    /** Il percorso relativo del file di un oggetto. Un carattere non adatto a un nome di file si scrive {@code %XX}. */
    public static String relativePath(MetaNode node) {
        String table = node.triggerTable();
        return node.kind().name().toLowerCase(Locale.ROOT) + "/" + safe(node.name())
                + (table == null ? "" : "@" + safe(table)) + ".sql";
    }

    static String safe(String name) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#' || c == '-' || c == '.' && i > 0) {
                out.append(c);
            } else {
                out.append(String.format("%%%04X", (int) c));
            }
        }
        return out.toString();
    }

    /** Il nome di un oggetto dal nome del suo file. */
    static String name(String fileName) {
        String s = fileName.endsWith(".sql") ? fileName.substring(0, fileName.length() - ".sql".length()) : fileName;
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '%' && i + 4 < s.length()) {
                out.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                i += 4;
            } else {
                out.append(s.charAt(i));
            }
        }
        return out.toString();
    }

    /** Il testo del file, o {@code null} se non c'è. */
    public static String read(Path file) throws IOException {
        return Files.isRegularFile(file) ? Files.readString(file, StandardCharsets.UTF_8) : null;
    }

    /** Scrive il file, creando la cartella. */
    public static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    /** Gli oggetti che hanno un file nella cartella, per trovare quelli che il database non ha. */
    public static List<MetaNode> inFolder(Path folder, String catalog, String schema) throws IOException {
        List<MetaNode> out = new java.util.ArrayList<>();
        for (MetaKind kind : KINDS) {
            Path dir = folder.resolve(kind.name().toLowerCase(Locale.ROOT));
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> files = Files.list(dir)) {
                files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".sql")).sorted()
                        .forEach(n -> {
                            String[] parts = n.substring(0, n.length() - ".sql".length()).split("@", 2);
                            out.add(new MetaNode(kind, name(parts[0]), catalog, schema,
                                    parts.length > 1 ? name(parts[1]) : null, null, "", true));
                        });
            }
        }
        return out;
    }
}
