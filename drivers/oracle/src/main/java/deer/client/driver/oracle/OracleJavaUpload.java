package deer.client.driver.oracle;

import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.ProgramUpload;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Carica sorgenti, classi e risorse Java senza programmi esterni: i binari passano per la tabella di appoggio
 * {@code CREATE$JAVA$LOB$TABLE}, come negli esempi di Oracle.
 */
final class OracleJavaUpload implements ProgramUpload {
    /** Oltre, le istruzioni da leggere in anteprima non si leggono più. */
    static final int MAX_BYTES = 4 << 20;
    private static final int CHUNK = 8000;
    private static final Pattern PACKAGE = Pattern.compile("(?m)^\\s*package\\s+([\\w.]+)\\s*;");

    @Override
    public String viewId() {
        return OracleCatalogObjects.PREFIX + "java";
    }

    @Override
    public List<String> extensions() {
        return List.of("*.java", "*.class", "*.jar");
    }

    @Override
    public List<Unit> units(String fileName, byte[] content) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (content.length > MAX_BYTES) {
            throw new IllegalArgumentException(fileName + " > " + (MAX_BYTES >> 20) + " MB");
        }
        if (lower.endsWith(".java")) {
            return List.of(source(fileName, new String(content, StandardCharsets.UTF_8)));
        }
        if (lower.endsWith(".class")) {
            return List.of(binary("CLASS", className(content), content));
        }
        List<Unit> out = new ArrayList<>();
        int total = 0;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(content))) {
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                if (e.isDirectory() || e.getName().startsWith("META-INF/")) {
                    continue;
                }
                byte[] bytes = in.readNBytes(MAX_BYTES + 1);
                total += bytes.length;
                if (total > MAX_BYTES) {
                    throw new IllegalArgumentException(fileName + " > " + (MAX_BYTES >> 20) + " MB");
                }
                out.add(e.getName().endsWith(".class") ? binary("CLASS", className(bytes), bytes)
                        : binary("RESOURCE", e.getName(), bytes));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    private static String className(byte[] content) {
        return ClassFile.of().parse(content).thisClass().asInternalName();
    }

    private static String checked(String name) {
        if (name.isEmpty() || name.indexOf('"') >= 0 || name.indexOf('\'') >= 0 || name.indexOf('\n') >= 0) {
            throw new IllegalArgumentException(name);
        }
        return name;
    }

    private static Unit source(String fileName, String text) {
        Matcher m = PACKAGE.matcher(text);
        String simple = fileName.substring(0, fileName.length() - ".java".length());
        String name = checked(m.find() ? m.group(1).replace('.', '/') + "/" + simple : simple);
        String sql = "CREATE OR REPLACE AND COMPILE JAVA SOURCE NAMED \"" + name + "\" AS\n"
                + text.replace("\r\n", "\n");
        return new Unit(name, "JAVA SOURCE", List.of(AdminStatement.of(sql)));
    }

    private static Unit binary(String kind, String rawName, byte[] content) {
        String name = checked(rawName);
        String hex = HexFormat.of().formatHex(content);
        StringBuilder body = new StringBuilder("DECLARE\n  data BLOB;\nBEGIN\n  BEGIN\n    EXECUTE IMMEDIATE "
                + "'CREATE TABLE \"CREATE$JAVA$LOB$TABLE\" (name VARCHAR2(700) UNIQUE, lob BLOB, loadtime DATE)';\n"
                + "  EXCEPTION WHEN OTHERS THEN\n    IF SQLCODE <> -955 THEN RAISE; END IF;\n  END;\n"
                + "  DBMS_LOB.CREATETEMPORARY(data, TRUE);\n");
        for (int i = 0; i < hex.length(); i += 2 * CHUNK) {
            body.append("  DBMS_LOB.APPEND(data, TO_BLOB(HEXTORAW('")
                    .append(hex, i, Math.min(hex.length(), i + 2 * CHUNK)).append("')));\n");
        }
        String create = "RESOURCE".equals(kind)
                ? "CREATE OR REPLACE JAVA RESOURCE NAMED \"" + name + "\" USING BLOB "
                : "CREATE OR REPLACE AND RESOLVE JAVA CLASS USING BLOB ";
        body.append("  EXECUTE IMMEDIATE 'DELETE FROM \"CREATE$JAVA$LOB$TABLE\" WHERE name = :1' USING '")
                .append(name).append("';\n  EXECUTE IMMEDIATE 'INSERT INTO \"CREATE$JAVA$LOB$TABLE\" VALUES "
                + "(:1, :2, SYSDATE)' USING '").append(name).append("', data;\n  EXECUTE IMMEDIATE '")
                .append(create).append("(SELECT lob FROM \"CREATE$JAVA$LOB$TABLE\" WHERE name = ''")
                .append(name).append("'')';\nEND;");
        String shown = "-- JAVA " + kind + " \"" + name + "\" (" + content.length + " byte)";
        return new Unit(name, "JAVA " + kind, List.of(new AdminStatement(body.toString(), shown, List.of())));
    }

    @Override
    public String existingQuery(List<Unit> units) {
        return "SELECT object_name, object_type FROM all_objects WHERE owner = "
                + "SYS_CONTEXT('USERENV', 'CURRENT_SCHEMA') AND object_type LIKE 'JAVA%' AND "
                // IN si ferma a mille elementi.
                + "(" + java.util.stream.IntStream.range(0, (units.size() + 999) / 1000).mapToObj(i -> units
                        .subList(i * 1000, Math.min(units.size(), (i + 1) * 1000)).stream()
                        .map(u -> "'" + u.name() + "'").collect(Collectors.joining(", ", "object_name IN (", ")")))
                        .collect(Collectors.joining(" OR ")) + ") ORDER BY 1";
    }
}
