package deer.client.engine;

import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * La copia locale del catalogo, un file per connessione (ADR 0036): nomi e
 * tipi di schemi, tabelle, viste, colonne, chiavi e routine. Mai dati delle
 * tabelle, password, commenti, valori predefiniti o sorgenti. È una cache: un
 * file che non si legge, di un'altra versione o di un altro server o utente si
 * butta e si rifà.
 */
public final class CatalogIndex {
    private static final int MAGIC = 0x44434958;
    private static final int VERSION = 1;
    private static final String SUFFIX = ".idx";
    private static final String OFF = ".off";

    /**
     * @param savedAt quando è stata letta, in millisecondi dall'epoca
     * @param complete falso se lo spazio concesso o una lettura fallita hanno lasciato fuori qualcosa
     */
    public record Snapshot(long savedAt, boolean complete, List<Schema> schemas) {}

    /**
     * @param catalog catalogo, o {@code null}
     * @param schema schema, o {@code null}
     * @param stamp il segno delle modifiche dato dal motore, vuoto se non c'è
     * @param tables tabelle e viste con colonne e chiavi
     * @param routines procedure e funzioni
     */
    public record Schema(String catalog, String schema, String stamp, List<TableInfo> tables,
            List<MetaNode> routines) {}

    private final Path directory;

    public CatalogIndex(Path directory) {
        this.directory = directory;
    }

    /** Lega la copia a server, database e utente: se cambiano, quella di prima non vale. */
    public static String fingerprint(ConnectionProfile p) {
        String text = String.join("\u0000", p.driverId(), String.valueOf(p.host()), Integer.toString(p.port()),
                String.valueOf(p.database()), String.valueOf(p.user()), String.valueOf(p.customUrl()));
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private Path file(String id, String suffix) {
        return directory.resolve(id.replaceAll("[^A-Za-z0-9_-]", "_") + suffix);
    }

    /** Vero se la copia di questa connessione è stata spenta. */
    public boolean disabled(String id) {
        return Files.exists(file(id, OFF));
    }

    /** Spegnerla cancella anche ciò che c'era. */
    public synchronized void setDisabled(String id, boolean disabled) throws IOException {
        if (disabled) {
            Files.createDirectories(directory);
            Files.write(file(id, OFF), new byte[0]);
            delete(id);
        } else {
            Files.deleteIfExists(file(id, OFF));
        }
    }

    public synchronized void delete(String id) throws IOException {
        Files.deleteIfExists(file(id, SUFFIX));
    }

    /** Toglie i file delle connessioni che non ci sono più. */
    public synchronized void prune(Set<String> ids) throws IOException {
        if (!Files.isDirectory(directory)) {
            return;
        }
        Set<String> keep = new java.util.HashSet<>();
        ids.forEach(id -> {
            keep.add(file(id, SUFFIX).getFileName().toString());
            keep.add(file(id, OFF).getFileName().toString());
        });
        try (var files = Files.list(directory)) {
            for (Path f : files.toList()) {
                if (!keep.contains(f.getFileName().toString())) {
                    Files.deleteIfExists(f);
                }
            }
        }
    }

    /** La copia salvata, se c'è e vale per questa impronta; altrimenti il file si cancella. */
    public synchronized Optional<Snapshot> load(String id, String fingerprint) {
        Path source = file(id, SUFFIX);
        try (DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(
                new GZIPInputStream(Files.newInputStream(source), 1 << 16)))) {
            if (in.readInt() == MAGIC && in.readInt() == VERSION && in.readUTF().equals(fingerprint)) {
                return Optional.of(read(in));
            }
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException | RuntimeException e) {
            // Rovinato: si rifà alla prossima lettura.
        }
        try {
            Files.deleteIfExists(source);
        } catch (IOException e) {
            // Resta lì: la prossima scrittura lo sostituisce.
        }
        return Optional.empty();
    }

    private static Snapshot read(DataInputStream in) throws IOException {
        long savedAt = in.readLong();
        boolean complete = in.readBoolean();
        List<Schema> schemas = new ArrayList<>();
        while (in.readBoolean()) {
            String catalog = text(in);
            String schema = text(in);
            String stamp = in.readUTF();
            List<MetaNode> routines = new ArrayList<>();
            while (in.readBoolean()) {
                routines.add(new MetaNode(MetaKind.valueOf(in.readUTF()), in.readUTF(), catalog, schema, null,
                        null, "", true));
            }
            List<TableInfo> tables = new ArrayList<>();
            while (in.readBoolean()) {
                MetaNode node = new MetaNode(MetaKind.valueOf(in.readUTF()), in.readUTF(), text(in), text(in),
                        null, null, "", false);
                List<ColumnDef> columns = new ArrayList<>();
                for (int i = 0, n = in.readInt(); i < n; i++) {
                    columns.add(new ColumnDef(in.readUTF(), in.readUTF(), in.readInt(), 0, 0, in.readBoolean(),
                            null, false, "", i + 1, false, ""));
                }
                List<String> key = names(in);
                List<ForeignKeyDef> foreign = new ArrayList<>();
                for (int i = 0, n = in.readInt(); i < n; i++) {
                    foreign.add(new ForeignKeyDef(in.readUTF(), names(in), text(in), in.readUTF(), names(in),
                            null, null));
                }
                tables.add(new TableInfo(node, columns, key, foreign, List.of(), ""));
            }
            schemas.add(new Schema(catalog, schema, stamp, tables, routines));
        }
        return new Snapshot(savedAt, complete, schemas);
    }

    /**
     * Salva la copia entro {@code maxBytes}, contati prima di comprimere: ciò
     * che non ci sta si lascia fuori e la copia si dice incompleta.
     *
     * @return ciò che è stato davvero scritto
     */
    public synchronized Snapshot save(String id, String fingerprint, Snapshot snapshot, long maxBytes)
            throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        boolean complete = snapshot.complete();
        List<Schema> kept = new ArrayList<>();
        for (Schema s : snapshot.schemas()) {
            if (body.size() >= maxBytes) {
                complete = false;
                break;
            }
            DataOutputStream out = new DataOutputStream(body);
            out.writeBoolean(true);
            text(out, s.catalog());
            text(out, s.schema());
            // Uno schema tagliato non tiene il segno: la prossima volta si rilegge.
            ByteArrayOutputStream rest = new ByteArrayOutputStream();
            DataOutputStream r = new DataOutputStream(rest);
            List<MetaNode> routines = new ArrayList<>();
            List<TableInfo> tables = new ArrayList<>();
            for (MetaNode n : s.routines()) {
                if (body.size() + rest.size() >= maxBytes) {
                    break;
                }
                r.writeBoolean(true);
                r.writeUTF(n.kind().name());
                r.writeUTF(n.name());
                routines.add(n);
            }
            r.writeBoolean(false);
            for (TableInfo t : s.tables()) {
                if (body.size() + rest.size() >= maxBytes) {
                    break;
                }
                table(r, t);
                tables.add(t);
            }
            r.writeBoolean(false);
            boolean whole = routines.size() == s.routines().size() && tables.size() == s.tables().size();
            String stamp = whole ? s.stamp() : "";
            complete &= whole;
            out.writeUTF(stamp);
            rest.writeTo(out);
            kept.add(new Schema(s.catalog(), s.schema(), stamp, tables, routines));
        }
        Snapshot written = new Snapshot(snapshot.savedAt(), complete, kept);
        Files.createDirectories(directory);
        Path partial = file(id, ".tmp");
        try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(partial)))) {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeUTF(fingerprint);
            out.writeLong(written.savedAt());
            out.writeBoolean(complete);
            body.writeTo(out);
            out.writeBoolean(false);
        }
        Files.move(partial, file(id, SUFFIX), StandardCopyOption.REPLACE_EXISTING);
        return written;
    }

    private static void table(DataOutputStream out, TableInfo t) throws IOException {
        MetaNode n = t.table();
        out.writeBoolean(true);
        out.writeUTF(n.kind().name());
        out.writeUTF(n.name());
        text(out, n.catalog());
        text(out, n.schema());
        out.writeInt(t.columns().size());
        for (ColumnDef c : t.columns()) {
            out.writeUTF(c.name());
            out.writeUTF(c.typeName());
            out.writeInt(c.jdbcType());
            out.writeBoolean(c.nullable());
        }
        names(out, t.primaryKey());
        out.writeInt(t.foreignKeys().size());
        for (ForeignKeyDef f : t.foreignKeys()) {
            out.writeUTF(f.name());
            names(out, f.columns());
            text(out, f.refSchema());
            out.writeUTF(f.refTable());
            names(out, f.refColumns());
        }
    }

    private static void text(DataOutputStream out, String value) throws IOException {
        out.writeBoolean(value != null);
        if (value != null) {
            out.writeUTF(value);
        }
    }

    private static String text(DataInputStream in) throws IOException {
        return in.readBoolean() ? in.readUTF() : null;
    }

    private static void names(DataOutputStream out, List<String> names) throws IOException {
        out.writeInt(names.size());
        for (String n : names) {
            out.writeUTF(n);
        }
    }

    private static List<String> names(DataInputStream in) throws IOException {
        List<String> out = new ArrayList<>();
        for (int i = 0, n = in.readInt(); i < n; i++) {
            out.add(in.readUTF());
        }
        return out;
    }
}
