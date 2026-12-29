package deer.client.db;

/**
 * Un nodo del Database Navigator.
 *
 * @param kind tipo
 * @param name nome mostrato
 * @param catalog catalogo, o {@code null}
 * @param schema schema, o {@code null}
 * @param table tabella a cui appartiene, per colonne, indici, chiavi e partizioni
 * @param folderOf per le cartelle, il tipo degli oggetti contenuti
 * @param detail informazioni accessorie, per esempio il tipo di una colonna
 * @param leaf vero se il nodo non ha figli
 * @param parentSchema schema della tabella madre se diverso da quello della partizione
 */
public record MetaNode(MetaKind kind, String name, String catalog, String schema, String table, MetaKind folderOf,
        String detail, boolean leaf, String parentSchema) {

    /** Un oggetto senza tabella madre o nello stesso schema della madre. */
    public MetaNode(MetaKind kind, String name, String catalog, String schema, String table, MetaKind folderOf,
            String detail, boolean leaf) {
        this(kind, name, catalog, schema, table, folderOf, detail, leaf, null);
    }

    /** Lo schema in cui cercare la tabella a cui appartiene questo nodo. */
    public String tableSchema() {
        return parentSchema == null ? schema : parentSchema;
    }

    /** La tabella di una partizione o della cartella «Partizioni». */
    public MetaNode partitionParent() {
        return new MetaNode(MetaKind.TABLE, table, catalog, tableSchema(), null, null, "", false);
    }

    public static MetaNode folder(MetaKind contents, String label, String catalog, String schema, String table) {
        return new MetaNode(MetaKind.FOLDER, label, catalog, schema, table, contents, "", false);
    }

    /**
     * La tabella di un trigger, o {@code null}: {@link #table()} o, per i nodi
     * della cartella «Trigger», il dettaglio. Dove due tabelle possono avere
     * trigger con lo stesso nome è lei a distinguerli. Un trigger di evento,
     * senza schema né catalogo, non ha tabella.
     */
    public String triggerTable() {
        if (kind != MetaKind.TRIGGER || schema == null && catalog == null) {
            return null;
        }
        String on = table != null ? table : detail;
        return on == null || on.isBlank() ? null : on;
    }

    /**
     * Una tabella che il catalogo nomina parlando di questa: puntata da una sua
     * chiave esterna, o che la punta.
     *
     * @param container lo schema dell'altra tabella, o il suo catalogo nei motori
     *     senza schemi; {@code null} o vuoto se è nello stesso posto di questa
     * @param name il nome dell'altra tabella
     */
    public MetaNode otherTable(String container, String name) {
        boolean here = container == null || container.isEmpty();
        // Questa tabella ha un catalogo e non uno schema: l'altro posto è un catalogo.
        boolean byCatalog = (schema == null || schema.isEmpty()) && catalog != null && !catalog.isEmpty();
        return new MetaNode(MetaKind.TABLE, name, here || !byCatalog ? catalog : container,
                here || byCatalog ? schema : container, null, null, "", false);
    }

    /** Vero se i due nodi sono nello stesso catalogo e schema; ciò che uno dei due non dice non li distingue. */
    public boolean samePlace(MetaNode other) {
        return same(catalog, other.catalog) && same(schema, other.schema);
    }

    private static boolean same(String a, String b) {
        return a == null || a.isEmpty() || b == null || b.isEmpty() || a.equalsIgnoreCase(b);
    }

    /** Il nome qualificato con lo schema, se c'è. */
    public String qualifiedName() {
        return schema == null || schema.isEmpty() ? name : schema + "." + name;
    }

    /**
     * Come {@link #qualifiedName()}, ma uno schema con un punto nel nome è tra virgolette: {@code "A.B".C} e
     * {@code A.B.C} sono due oggetti, e così hanno due nomi. Non è SQL.
     */
    public String distinctName() {
        return schema == null || schema.indexOf('.') < 0 && schema.indexOf('"') < 0 ? qualifiedName()
                : '"' + schema.replace("\"", "\"\"") + "\"." + name;
    }
}
