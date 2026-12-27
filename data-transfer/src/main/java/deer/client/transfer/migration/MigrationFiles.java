package deer.client.transfer.migration;

import deer.client.db.SqlComment;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * I file di migrazione di uno script DDL, per gli strumenti che li
 * applicano: un changelog Liquibase (XML o YAML, con changeset {@code sql}) o
 * una migrazione versionata Flyway ({@code V<n>__<descrizione>.sql}). Sono
 * file di testo scritti qui, senza dipendere da Liquibase o Flyway. Un file
 * esistente non si sovrascrive mai.
 */
public final class MigrationFiles {
    private static final Pattern FLYWAY = Pattern.compile("V(\\d+)(?:[._]\\d+)*__.*\\.sql",
            Pattern.CASE_INSENSITIVE);

    private MigrationFiles() {}

    /** Il formato del file. */
    public enum Format {
        LIQUIBASE_XML, LIQUIBASE_YAML, FLYWAY
    }

    /**
     * Che cosa scrivere.
     *
     * @param statements le istruzioni, con o senza punto e virgola finale; quelle fatte solo di
     *     commenti {@code --} diventano commenti del file
     * @param description una descrizione breve, per il nome del file e il commento del changeset
     * @param author l'autore del changeset Liquibase
     * @param id l'identificatore del changeset Liquibase
     */
    public record Migration(List<String> statements, String description, String author, String id) {
        /** Copia le istruzioni e normalizza i testi. */
        public Migration {
            statements = List.copyOf(statements);
            description = description == null || description.isBlank() ? "migrazione" : description.strip();
            author = author == null || author.isBlank() ? "deer-client" : author.strip();
            id = id == null || id.isBlank() ? "1" : id.strip();
        }
    }

    /**
     * Scrive il file nella cartella e ne restituisce il percorso.
     *
     * @param stamp il prefisso del nome dei changelog Liquibase, per esempio la data e l'ora
     * @throws IOException se la cartella non si scrive o il file c'è già
     */
    public static Path write(Path folder, Format format, Migration migration, String stamp) throws IOException {
        Files.createDirectories(folder);
        String slug = slug(migration.description());
        Path file = switch (format) {
            case FLYWAY -> folder.resolve(flywayName(folder, migration.description()));
            case LIQUIBASE_XML -> folder.resolve(stamp + "_" + slug + ".xml");
            case LIQUIBASE_YAML -> folder.resolve(stamp + "_" + slug + ".yaml");
        };
        String text = switch (format) {
            case FLYWAY -> flyway(migration);
            case LIQUIBASE_XML -> liquibaseXml(migration);
            case LIQUIBASE_YAML -> liquibaseYaml(migration);
        };
        Files.writeString(file, text, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        return file;
    }

    /**
     * Il nome della prossima migrazione Flyway della cartella: la versione è
     * la più alta tra i file {@code V<n>__*.sql} che ci sono, più uno.
     */
    public static String flywayName(Path folder, String description) throws IOException {
        int max = 0;
        if (Files.isDirectory(folder)) {
            try (DirectoryStream<Path> files = Files.newDirectoryStream(folder)) {
                for (Path f : files) {
                    Matcher m = FLYWAY.matcher(f.getFileName().toString());
                    if (m.matches()) {
                        try {
                            max = Math.max(max, Integer.parseInt(m.group(1)));
                        } catch (NumberFormatException ignored) {
                            // Una versione troppo lunga non conta.
                        }
                    }
                }
            }
        }
        return "V" + (max + 1) + "__" + slug(description) + ".sql";
    }

    /** La descrizione come parte di un nome di file: minuscole, lettere e cifre, trattini bassi. */
    public static String slug(String description) {
        String ascii = Normalizer.normalize(description, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        String s = ascii.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (s.length() > 60) {
            s = s.substring(0, 60).replaceAll("_+$", "");
        }
        return s.isEmpty() ? "migrazione" : s;
    }

    /** La migrazione Flyway: le istruzioni, ciascuna chiusa da un punto e virgola. */
    public static String flyway(Migration m) {
        StringBuilder sb = new StringBuilder(SqlComment.text(oneLine(m.description()))).append('\n')
                .append(SqlComment.of(MigrationNote.GENERATED)).append('\n');
        for (Part p : parts(m.statements())) {
            sb.append('\n').append(p.text());
            if (!p.comment()) {
                sb.append(';');
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    /** Il changelog Liquibase in XML: un changeset con un {@code <sql>} per istruzione. */
    public static String liquibaseXml(Migration m) {
        StringBuilder sb = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8"?>
                <databaseChangeLog
                        xmlns="http://www.liquibase.org/xml/ns/dbchangelog"
                        xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                        xsi:schemaLocation="http://www.liquibase.org/xml/ns/dbchangelog
                            http://www.liquibase.org/xml/ns/dbchangelog/dbchangelog-latest.xsd">
                """);
        sb.append("    <changeSet id=\"").append(xml(m.id())).append("\" author=\"").append(xml(m.author()))
                .append("\">\n");
        sb.append("        <comment>").append(xml(m.description())).append("</comment>\n");
        for (Part p : parts(m.statements())) {
            if (p.comment()) {
                sb.append("        <!-- ").append(xml(p.text().replace("--", "- -"))).append(" -->\n");
            } else {
                sb.append("        <sql splitStatements=\"false\" stripComments=\"false\"><![CDATA[")
                        .append(p.text().replace("]]>", "]]]]><![CDATA[>")).append("]]></sql>\n");
            }
        }
        sb.append("    </changeSet>\n</databaseChangeLog>\n");
        return sb.toString();
    }

    /** Il changelog Liquibase in YAML: un changeset con un {@code sql} per istruzione, in blocchi letterali. */
    public static String liquibaseYaml(Migration m) {
        StringBuilder sb = new StringBuilder("databaseChangeLog:\n  - changeSet:\n");
        sb.append("      id: ").append(yaml(m.id())).append('\n');
        sb.append("      author: ").append(yaml(m.author())).append('\n');
        sb.append("      comment: ").append(yaml(m.description())).append('\n');
        sb.append("      changes:\n");
        boolean any = false;
        for (Part p : parts(m.statements())) {
            if (p.comment()) {
                for (String line : p.text().split("\n")) {
                    sb.append("        # ").append(line.replaceFirst("^--\\s?", "")).append('\n');
                }
                continue;
            }
            any = true;
            sb.append("        - sql:\n            splitStatements: false\n            stripComments: false\n")
                    .append("            sql: |-\n");
            for (String line : p.text().split("\n", -1)) {
                sb.append("              ").append(line).append('\n');
            }
        }
        if (!any) {
            sb.append("        []\n");
        }
        return sb.toString();
    }

    /** Un'istruzione o un commento. */
    private record Part(String text, boolean comment) {}

    private static List<Part> parts(List<String> statements) {
        List<Part> out = new ArrayList<>();
        for (String s : statements) {
            String st = s.strip();
            while (st.endsWith(";")) {
                st = st.substring(0, st.length() - 1).stripTrailing();
            }
            if (st.isEmpty()) {
                continue;
            }
            boolean comment = st.lines().allMatch(l -> l.isBlank() || l.strip().startsWith("--"));
            out.add(new Part(st, comment));
        }
        return out;
    }

    private static String oneLine(String s) {
        return s.replaceAll("\\s+", " ");
    }

    private static String xml(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '&' -> sb.append("&amp;");
                case '"' -> sb.append("&quot;");
                default -> {
                    if (c >= 0x20 || c == '\n' || c == '\t') {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    /** Una stringa YAML tra virgolette doppie, con gli escape del formato. */
    private static String yaml(String s) {
        return "\"" + oneLine(s).replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }
}
