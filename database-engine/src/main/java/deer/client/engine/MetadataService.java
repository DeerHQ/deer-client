package deer.client.engine;

import deer.client.core.ExplainedSQLException;
import deer.client.core.Explanation;
import deer.client.db.AssignedColumns;
import deer.client.db.ColumnDef;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.IndexDef;
import deer.client.db.JdbcMetadata;
import deer.client.db.JdbcNames;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.ObjectFolder;
import deer.client.db.TableInfo;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * I figli di un nodo del navigator, letti quando si espande: catalogo o
 * schema, poi cartelle per tipo, poi oggetti, poi colonne, chiavi e indici.
 * Usa una connessione propria in sola lettura e un thread proprio.
 *
 * <p>La connessione dei metadati si riapre sempre da sé, anche senza la
 * riconnessione automatica del profilo: non tiene mai transazioni
 * dell'utente, quindi riaprirla non perde nulla. Prima di usarla, dopo
 * un'inattività di {@link ConnectionHealth#IDLE_BEFORE_VALIDATION} o dopo un
 * errore di connessione, si prova con un tempo massimo breve
 * ({@link ConnectionHealth#VALIDATION_TIMEOUT}); se una lettura fallisce perché
 * la connessione è caduta ({@link ConnectionHealth#isLost}), si riapre e la
 * lettura si ripete una volta. Non si ripetono mai i comandi che agiscono
 * sul server ({@link #cancelSession}, {@link #terminateSession}).
 */
public final class MetadataService implements AutoCloseable {
    private final DatabasePlugin plugin;
    private final ConnectionFactory.Opener opener;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("metadata").factory());
    private Connection connection;
    private volatile boolean showSystemObjects;
    /** Quando la connessione è stata usata l'ultima volta, da {@link System#nanoTime()}; solo sul thread. */
    private long lastUse = System.nanoTime();
    /** Vero dopo un errore di connessione: la prossima lettura prova prima la connessione. */
    private boolean suspect;

    /**
     * I tipi di tabella che il driver dichiara ({@link DatabaseMetaData#getTableTypes}),
     * letti una volta per connessione: su Oracle e Trino ogni lettura è una
     * query, e il navigator la chiedeva a ogni cartella aperta. Solo sul thread.
     */
    private List<String> tableTypes;
    /** La connessione da cui vengono {@link #tableTypes}: un'altra connessione li rilegge. */
    private Connection tableTypesOf;

    /** Il profilo, per la simulazione: con la simulazione accesa le query che arrivano da fuori non partono. */
    private final String profileId;

    MetadataService(DatabasePlugin plugin, ConnectionFactory.Opener opener) {
        this(plugin, opener, null);
    }

    MetadataService(DatabasePlugin plugin, ConnectionFactory.Opener opener, String profileId) {
        this.plugin = plugin;
        this.opener = opener;
        this.profileId = profileId;
    }

    public void setShowSystemObjects(boolean show) {
        this.showSystemObjects = show;
    }

    /** Vero se {@link #roots} e {@link #children} comprendono gli oggetti di sistema. */
    public boolean showSystemObjects() {
        return showSystemObjects;
    }

    /**
     * Apre subito, in background, la connessione dei metadati, invece che alla
     * prima lettura: il navigator e il completamento non aspettano
     * un'apertura in più dopo la prima query. Un errore qui si ignora: la
     * prima lettura vera riprova e lo mostra.
     *
     * @return finisce quando la connessione è aperta, o il tentativo è fallito
     */
    public CompletableFuture<Void> warmUp() {
        return run(() -> {
            connection();
            return (Void) null;
        }).exceptionally(e -> null);
    }

    /** I nodi di primo livello, sotto la connessione. */
    public CompletableFuture<List<MetaNode>> roots() {
        return submit(this::readRoots);
    }

    /**
     * Il nodo i cui figli sono i database del server ({@link DatabasePlugin#listsDatabases}). Non è in
     * {@link #roots}: il completamento continua a leggere gli schemi del database del profilo.
     */
    public static final MetaNode DATABASES = MetaNode.folder(MetaKind.CATALOG, "databases", null, null, null);

    public CompletableFuture<List<MetaNode>> children(MetaNode parent) {
        return in(parent.catalog(), () -> plugin.annotate(connection(), parent, readChildren(parent)));
    }

    /**
     * Una lettura nel database dell'oggetto: la connessione dei metadati ci passa per il tempo della lettura
     * e poi torna dov'era.
     */
    private <T> CompletableFuture<T> in(String catalog, SqlCall<T> call) {
        return submit(() -> {
            if (!plugin.listsDatabases() || catalog == null || catalog.isEmpty()) {
                return call.call();
            }
            Connection c = connection();
            String before = c.getCatalog();
            if (catalog.equals(before)) {
                return call.call();
            }
            try {
                c.setCatalog(catalog);
            } catch (SQLException e) {
                if (databaseOpener == null) {
                    throw e;
                }
                return elsewhere(catalog, call);
            }
            try {
                return call.call();
            } finally {
                if (!c.isClosed()) {
                    c.setCatalog(before);
                }
            }
        });
    }

    /** La lettura su una connessione di quel database, dove quella dei metadati non ci può passare. */
    private <T> T elsewhere(String catalog, SqlCall<T> call) throws SQLException {
        Connection own = connection;
        connection = others.get(catalog);
        if (connection == null) {
            try {
                connection = databaseOpener.apply(catalog).open();
                ConnectionCounter.opened(profileId, ConnectionCounter.Role.METADATA);
                connection.setAutoCommit(true);
            } catch (DatabaseException e) {
                connection = own;
                throw new SQLException(e.getMessage(), e);
            }
        }
        try {
            return call.call();
        } finally {
            others.put(catalog, connection);
            connection = own;
        }
    }

    void otherDatabases(java.util.function.Function<String, ConnectionFactory.Opener> opener) {
        this.databaseOpener = opener;
    }

    /** Routine, package, sinonimi e tipi di uno schema, per completamento e firme. */
    public CompletableFuture<List<MetaNode>> codeObjects(String catalog, String schema) {
        return in(catalog, () -> {
            List<MetaNode> out = new ArrayList<>();
            for (MetaNode folder : schemaFolders(catalog, schema)) {
                MetaKind kind = folder.kind() == MetaKind.FOLDER ? folder.folderOf() : folder.kind();
                if (kind == MetaKind.PROCEDURE || kind == MetaKind.PACKAGE || kind == MetaKind.SYNONYM
                        || kind == MetaKind.TYPE) {
                    out.addAll(readChildren(folder));
                }
            }
            return out;
        });
    }

    /** I parametri di una routine, o dei membri di un package; vuoto se il motore non li dice. */
    public CompletableFuture<List<deer.client.db.Routines.Routine>> routineParameters(MetaNode node) {
        var routines = plugin.routines();
        if (routines.isEmpty()) {
            return CompletableFuture.completedFuture(List.of());
        }
        return in(node.catalog(), () -> routines.get().describe(connection(), node));
    }

    /** Le colonne di una tabella, per l'autocompletamento e l'editor dati. */
    public CompletableFuture<List<MetaNode>> columns(MetaNode table) {
        return in(table.catalog(), () -> readColumns(table));
    }

    /**
     * Colonne, chiave primaria, chiavi esterne, indici e commento di una
     * tabella, per il pannello delle proprietà e l'editor dati.
     */
    public CompletableFuture<TableInfo> tableInfo(MetaNode table) {
        return in(table.catalog(), () -> plugin.tableInfo(connection(), table));
    }

    /** Gli indici dell'oggetto, sulla stessa connessione dei metadati. */
    public CompletableFuture<List<IndexDef>> indexes(MetaNode table) {
        return in(table.catalog(), () -> plugin.indexes(connection(), table));
    }

    /** Vincoli e trigger di una tabella con il loro stato. */
    public CompletableFuture<deer.client.db.admin.ConstraintSupport.State> constraints(
            deer.client.db.admin.ConstraintSupport support, MetaNode table) {
        return submit(() -> support.read(connection(), table));
    }

    /**
     * Le prime righe di ogni query di sola lettura, scritte come {@code colonna=valore}: le righe che violano un
     * vincolo.
     */
    public CompletableFuture<List<List<String>>> sampleRows(List<String> queries, int limit) {
        return submit(() -> {
            List<List<String>> results = new java.util.ArrayList<>();
            for (String query : queries) {
                List<String> rows = new java.util.ArrayList<>();
                try (var st = connection().createStatement()) {
                    st.setMaxRows(limit);
                    try (var rs = st.executeQuery(query)) {
                        var meta = rs.getMetaData();
                        while (rs.next()) {
                            var row = new java.util.StringJoiner(", ");
                            for (int i = 1; i <= meta.getColumnCount(); i++) {
                                row.add(meta.getColumnLabel(i) + "=" + rs.getString(i));
                            }
                            rows.add(row.toString());
                        }
                    }
                }
                results.add(rows);
            }
            return results;
        });
    }

    /**
     * Come {@link #tableInfo}, per chi della tabella o vista sa solo il nome: il
     * tipo del nodo dato non conta, e quello del risultato è del catalogo.
     */
    public CompletableFuture<TableInfo> tableOrViewInfo(MetaNode named) {
        return in(named.catalog(), () -> plugin.tableInfo(connection(),
                JdbcMetadata.withCatalogKind(connection().getMetaData(), named)));
    }

    /** Come {@link #tableInfo}, per chi poi la modifica: vedi {@link DatabasePlugin#editableTables}. */
    public CompletableFuture<TableInfo> tableToEdit(MetaNode table) {
        return in(table.catalog(), () -> tableToEdit(plugin, connection(), table));
    }

    static TableInfo tableToEdit(DatabasePlugin plugin, Connection connection, MetaNode table) throws SQLException {
        return plugin.editableTables(connection, List.of(plugin.tableInfo(connection, table))).getFirst();
    }

    /** Le tabelle già lette, per chi poi le modifica: vedi {@link DatabasePlugin#editableTables}. */
    public CompletableFuture<List<TableInfo>> tablesToEdit(List<TableInfo> tables) {
        return submit(() -> plugin.editableTables(connection(), tables));
    }

    /** Le colonne a cui il valore lo assegna il server: vedi {@link DatabasePlugin#assignedColumns}. */
    public CompletableFuture<AssignedColumns> assignedColumns(TableInfo table) {
        return in(table.table().catalog(), () -> plugin.assignedColumns(connection(), table));
    }

    /**
     * Le tabelle di uno schema con colonne e chiavi, senza indici, per il
     * diagramma ER. Il plugin legge lo schema con il minor numero di chiamate
     * che il suo driver permette.
     *
     * @param catalog catalogo, o {@code null}
     * @param schema schema, o {@code null} per i database senza schemi
     */
    public CompletableFuture<List<TableInfo>> schemaModel(String catalog, String schema) {
        return in(catalog, () -> plugin.schemaModel(connection(), catalog, schema));
    }

    /**
     * Come {@link #schemaModel(String, String)}, con dopo le tabelle anche le
     * viste e le viste materializzate, con le sole colonne. {@code onNames}
     * riceve i nomi prima di colonne e chiavi, sul thread dei metadati, se il
     * plugin li sa dare prima. Se la lettura si ripete li riceve di nuovo.
     */
    public CompletableFuture<List<TableInfo>> schemaModelWithViews(String catalog, String schema,
            java.util.function.Consumer<List<MetaNode>> onNames) {
        return in(catalog, () -> plugin.schemaModelWithViews(connection(), catalog, schema, onNames));
    }

    /** Le tabelle già lette, come servono al confronto di schemi: vedi {@link DatabasePlugin#comparableTables}. */
    public CompletableFuture<List<TableInfo>> comparableTables(List<TableInfo> tables) {
        return submit(() -> plugin.comparableTables(connection(), tables));
    }

    /** Ciò che il confronto di schemi dice senza migrarlo: vedi {@link DatabasePlugin#unmigratedTraits}. */
    public CompletableFuture<java.util.Map<String, String>> unmigratedTraits(String catalog, String schema) {
        return in(catalog, () -> plugin.unmigratedTraits(connection(), catalog, schema));
    }

    /** Le dipendenze per colonna delle viste, con {@link DatabasePlugin#viewColumnUsage}. */
    public CompletableFuture<List<deer.client.db.ViewColumnUsage>> viewColumnUsage(String schema) {
        return submit(() -> plugin.viewColumnUsage(connection(), schema));
    }

    /** Il numero di righe di una tabella o vista, con {@code SELECT COUNT(*)}. */
    public CompletableFuture<Long> rowCount(MetaNode table) {
        return in(table.catalog(), () -> {
            try (var st = connection().createStatement();
                    ResultSet rs = st.executeQuery(plugin.countQuery(table, ""))) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        });
    }

    /**
     * Il DDL di un oggetto del navigator, chiesto al plugin. Per gli oggetti
     * di cui il database non dà la definizione è un commento SQL che lo dice.
     */
    public CompletableFuture<String> ddl(MetaNode node) {
        return in(node.catalog(), () -> {
            if (node.kind() == MetaKind.ROLE) {
                return roleDdl(node);
            }
            java.util.Optional<String> admin = plugin.admin().ddl(connection(), node);
            return admin.isPresent() ? admin.get() : plugin.ddl(connection(), node);
        });
    }

    /** Gli oggetti con sorgente di un database del server ({@link DatabasePlugin#listsDatabases}). */
    public CompletableFuture<List<MetaNode>> sourceObjects(String catalog, Set<MetaKind> kinds) {
        var wanted = new java.util.HashSet<>(plugin.sourceKinds());
        wanted.retainAll(kinds);
        if (wanted.isEmpty()) {
            return CompletableFuture.completedFuture(List.of());
        }
        return in(catalog, () -> new MetadataSearch(plugin, connection(), showSystemObjects)
                .search("*", wanted, Integer.MAX_VALUE).stream()
                .filter(n -> wanted.contains(n.kind()) && plugin.hasOwnSource(n))
                .map(n -> n.catalog() != null ? n : new MetaNode(n.kind(), n.name(), catalog, n.schema(), n.table(),
                        n.folderOf(), n.detail(), n.leaf(), n.parentSchema()))
                .toList());
    }

    /** {@link DatabasePlugin#sourcesWithout} nel database dato, o in quello corrente. */
    public CompletableFuture<Set<String>> sourcesWithout(String catalog, String word) {
        return in(catalog, () -> plugin.sourcesWithout(connection(), word));
    }

    /** Come {@link #objectStates(String)}, in un altro database del server. */
    public CompletableFuture<java.util.Map<String, deer.client.db.ObjectState>> objectStates(String catalog,
            String container) {
        return in(catalog, () -> plugin.objectStates(connection(), container));
    }

    /**
     * Gli oggetti di cui si può leggere il sorgente, per la ricerca di un
     * testo. Gli oggetti di sistema seguono l'impostazione del navigator.
     */
    public CompletableFuture<List<MetaNode>> sourceObjects(Set<MetaKind> kinds) {
        var wanted = new java.util.HashSet<>(plugin.sourceKinds());
        wanted.retainAll(kinds);
        if (wanted.isEmpty()) {
            return CompletableFuture.completedFuture(List.of());
        }
        return search("*", wanted, 0).thenApply(all -> all.stream()
                .filter(n -> wanted.contains(n.kind()) && plugin.hasOwnSource(n)).toList());
    }

    /**
     * Il sorgente di un oggetto, o vuoto se il motore non lo dà in chiaro:
     * cifrato, offuscato o senza permesso.
     */
    public CompletableFuture<java.util.Optional<String>> readableSource(MetaNode node) {
        return ddl(node).thenApply(text -> SourceText.readable(node, text));
    }

    /** Stato e data di modifica degli oggetti di uno schema o catalogo, dove il motore li conosce. */
    public CompletableFuture<java.util.Map<String, deer.client.db.ObjectState>> objectStates(String container) {
        return submit(() -> plugin.objectStates(connection(), container));
    }

    /**
     * Una lettura qualunque sulla connessione dei metadati, per gli elenchi
     * dell'amministrazione (utenti, privilegi, statistiche). La connessione è
     * in sola lettura dove il driver lo permette: le modifiche passano da
     * {@link DatabaseSession#admin()}.
     */
    public <T> CompletableFuture<T> read(ConnectionRead<T> read) {
        return submit(() -> read.read(connection()));
    }

    /** Il segno delle modifiche di uno schema ({@link DatabasePlugin#catalogStamp}), vuoto se il motore non lo dà. */
    public CompletableFuture<String> catalogStamp(String catalog, String schema) {
        return read(c -> plugin.catalogStamp(c, catalog, schema));
    }

    /** Una lettura con la connessione dei metadati, che non va chiusa. */
    @FunctionalInterface
    public interface ConnectionRead<T> {
        T read(Connection connection) throws SQLException;
    }

    /** Il DDL di un utente o di un ruolo: le istruzioni che lo ricreano, senza password. */
    private String roleDdl(MetaNode node) throws SQLException {
        var admin = plugin.admin();
        for (deer.client.db.admin.RoleInfo r : admin.roles(connection())) {
            if (r.displayName().equals(node.name())) {
                var spec = new deer.client.db.admin.RoleSpec(r.name(), r.host(), r.canLogin(), r.options(),
                        r.validUntil(), r.connectionLimit(), r.memberOf(), null);
                StringBuilder sb = new StringBuilder();
                for (var st : admin.createRole(spec)) {
                    sb.append(st.shown()).append('\n');
                }
                return sb.toString();
            }
        }
        return deer.client.db.DdlWriter.unavailable(node);
    }

    /**
     * Cerca per nome tabelle, viste, colonne, procedure, funzioni e gli
     * oggetti delle cartelle del plugin (sequenze, trigger...) in tutti gli
     * schemi, o cataloghi, che non sono di sistema; con
     * {@link #setShowSystemObjects} vero anche in quelli.
     *
     * <p>Il pattern non distingue maiuscole e minuscole. {@code *} vale
     * qualunque sequenza di caratteri e {@code ?} un carattere solo; un pattern
     * senza jolly cerca i nomi che lo contengono. La ricerca passa il pattern
     * al catalogo con {@link DatabaseMetaData} (una chiamata per tipo di
     * oggetto, nelle varianti scritta, maiuscola e minuscola, perché il
     * catalogo distingue le maiuscole) e poi confronta ogni nome con il
     * pattern; le cartelle del plugin si leggono una volta per schema.
     * Un nome con maiuscole e minuscole miste si trova se la parte cercata
     * coincide con una delle tre varianti.
     *
     * @param pattern il testo cercato
     * @param kinds i tipi da cercare ({@link MetaKind#TABLE}, {@link MetaKind#VIEW},
     *     {@link MetaKind#COLUMN}, {@link MetaKind#PROCEDURE}, {@link MetaKind#FUNCTION}
     *     e i tipi delle cartelle del plugin); vuoto o {@code null} per tutti
     * @param limit risultati massimi; zero o meno per nessun limite
     * @return i nodi trovati: oggetti con schema e catalogo, colonne con la
     *     tabella in {@link MetaNode#table()} e il tipo nel dettaglio; prima
     *     tabelle e viste, poi procedure e funzioni, poi gli oggetti delle
     *     cartelle, infine le colonne, ciascun gruppo in ordine di nome
     */
    public CompletableFuture<List<MetaNode>> search(String pattern, Set<MetaKind> kinds, int limit) {
        return submit(() -> new MetadataSearch(plugin, connection(), showSystemObjects)
                .search(pattern, kinds == null ? Set.of() : kinds, limit <= 0 ? Integer.MAX_VALUE : limit));
    }

    /**
     * Le sessioni attive del server, con la query di
     * {@link DatabasePlugin#sessionsQuery()}: ogni riga ha le sette colonne
     * che quel metodo descrive, come testo ({@code null} resta {@code null}).
     * Gira sulla connessione dei metadati, così non tocca le transazioni
     * dell'editor.
     *
     * @return le righe; fallisce con {@link DatabaseException} se il database
     *     non ha un monitor delle sessioni
     */
    public CompletableFuture<List<List<String>>> sessions() {
        return submit(() -> {
            String sql = plugin.sessionsQuery().orElseThrow(() -> new ExplainedSQLException(
                    Explanation.of(EngineProblem.NO_SESSION_LIST, plugin.displayName())));
            List<List<String>> out = new ArrayList<>();
            try (var st = connection().createStatement(); ResultSet rs = st.executeQuery(sql)) {
                int n = rs.getMetaData().getColumnCount();
                while (rs.next()) {
                    List<String> row = new ArrayList<>(n);
                    for (int i = 1; i <= n; i++) {
                        row.add(rs.getString(i));
                    }
                    out.add(java.util.Collections.unmodifiableList(row));
                }
            }
            return List.copyOf(out);
        });
    }

    /** Il risultato di una query con valori legati, con la tabella d'origine di ogni colonna. */
    public record Bound(TextRows rows, List<String> tables) {}

    /** Come {@link #query}, con i valori passati come parametri e mai uniti al testo. */
    public CompletableFuture<Bound> queryBound(String sql, List<Object> values, int maxRows) {
        return queryBound(sql, values, maxRows, stop -> { });
    }

    /** Come {@link #queryBound}, dando a chi chiama il modo di annullare l'istruzione in corso. */
    public CompletableFuture<Bound> queryBound(String sql, List<Object> values, int maxRows,
            java.util.function.Consumer<Runnable> cancel) {
        try {
            ReadOnlyModeException.check(sql, plugin.flavor());
        } catch (ReadOnlyModeException e) {
            return CompletableFuture.failedFuture(e);
        }
        return submit(() -> {
            try (var st = connection().prepareStatement(sql)) {
                cancel.accept(() -> {
                    try {
                        st.cancel();
                    } catch (java.sql.SQLException e) {
                        org.slf4j.LoggerFactory.getLogger(MetadataService.class)
                                .warn("Annullamento non riuscito: {}", e.getMessage());
                    }
                });
                st.setMaxRows(Math.max(1, maxRows));
                for (int i = 0; i < values.size(); i++) {
                    st.setObject(i + 1, values.get(i));
                }
                try (ResultSet rs = st.executeQuery()) {
                    var md = rs.getMetaData();
                    int n = md.getColumnCount();
                    List<String> columns = new ArrayList<>(n);
                    List<String> tables = new ArrayList<>(n);
                    for (int i = 1; i <= n; i++) {
                        columns.add(md.getColumnLabel(i));
                        tables.add(md.getTableName(i));
                    }
                    List<List<String>> rows = new ArrayList<>();
                    while (rows.size() < maxRows && rs.next()) {
                        List<String> row = new ArrayList<>(n);
                        for (int i = 1; i <= n; i++) {
                            row.add(rs.getString(i));
                        }
                        rows.add(java.util.Collections.unmodifiableList(row));
                    }
                    return new Bound(new TextRows(columns, rows), tables);
                }
            }
        });
    }

    /**
     * Esegue una query di sola lettura sulla connessione dei metadati e
     * restituisce le righe come testo: per i lock ({@link DatabasePlugin#locksQuery()})
     * e le statistiche ({@link DatabasePlugin#statsQuery()}), che non devono
     * aspettare l'editor né toccarne le transazioni.
     *
     * @param sql la query
     * @param maxRows righe massime lette
     */
    public CompletableFuture<TextRows> query(String sql, int maxRows) {
        try {
            ReadOnlyModeException.check(sql, plugin.flavor());
        } catch (ReadOnlyModeException e) {
            return CompletableFuture.failedFuture(e);
        }
        return submit(() -> {
            try (var st = connection().createStatement()) {
                st.setMaxRows(Math.max(1, maxRows));
                try (ResultSet rs = st.executeQuery(sql)) {
                    var md = rs.getMetaData();
                    int n = md.getColumnCount();
                    List<String> columns = new ArrayList<>(n);
                    List<Integer> types = new ArrayList<>(n);
                    for (int i = 1; i <= n; i++) {
                        columns.add(md.getColumnLabel(i));
                        types.add(md.getColumnType(i));
                    }
                    List<List<String>> rows = new ArrayList<>();
                    while (rows.size() < maxRows && rs.next()) {
                        List<String> row = new ArrayList<>(n);
                        for (int i = 1; i <= n; i++) {
                            row.add(rs.getString(i));
                        }
                        rows.add(java.util.Collections.unmodifiableList(row));
                    }
                    return new TextRows(columns, rows, types);
                }
            }
        });
    }

    /**
     * Come {@link #query(String, int)}, per un'istruzione che arriva da fuori
     * (un agente collegato al server MCP): gira in una transazione in sola
     * lettura che si chiude sempre con un rollback. Dove il driver porta la
     * sola lettura al server (PostgreSQL apre {@code BEGIN READ ONLY}, MySQL
     * una transazione {@code READ ONLY}) una scrittura fallisce; altrove, per
     * esempio su SQLite e SQL Server, almeno non resta. È il secondo argine
     * dopo la classificazione del testo, che può sbagliare dove il lexer e il
     * motore leggono diversamente lo stesso testo.
     *
     * @param sql la query
     * @param maxRows righe massime lette
     */
    public CompletableFuture<TextRows> readOnlyQuery(String sql, int maxRows) {
        try {
            ReadOnlyModeException.check(sql, plugin.flavor());
            // Un agente collegato leggerebbe i dati veri: in simulazione non legge.
            SimulationBarrier.check(profileId);
        } catch (ReadOnlyModeException | SimulationBarrier.Refused e) {
            return CompletableFuture.failedFuture(e);
        }
        return submit(() -> {
            Connection c = connection();
            c.setAutoCommit(false);
            try {
                try {
                    c.setReadOnly(true);
                } catch (SQLException e) {
                    // SQLite non lo cambia a connessione aperta: resta il rollback.
                }
                try (var st = c.createStatement()) {
                    st.setMaxRows(Math.max(1, maxRows));
                    try (ResultSet rs = st.executeQuery(sql)) {
                        var md = rs.getMetaData();
                        int n = md.getColumnCount();
                        List<String> columns = new ArrayList<>(n);
                        for (int i = 1; i <= n; i++) {
                            columns.add(md.getColumnLabel(i));
                        }
                        List<List<String>> rows = new ArrayList<>();
                        while (rows.size() < maxRows && rs.next()) {
                            List<String> row = new ArrayList<>(n);
                            for (int i = 1; i <= n; i++) {
                                row.add(rs.getString(i));
                            }
                            rows.add(java.util.Collections.unmodifiableList(row));
                        }
                        return new TextRows(columns, rows);
                    }
                }
            } finally {
                try {
                    c.rollback();
                } finally {
                    c.setAutoCommit(true);
                }
            }
        });
    }

    /**
     * Esegue una query parametrizzata di sola lettura sulla connessione dei
     * metadati, con i valori legati ai segnaposto e mai scritti nel testo: per
     * le righe che puntano alla riga scelta nella griglia e per le descrizioni
     * dei dizionari, che non devono aspettare l'editor né toccarne il cursore.
     * I valori si leggono come nella griglia ({@link ValueFormatter}).
     *
     * @param statement la query e i suoi parametri
     * @param maxRows righe massime lette
     * @return le righe; il futuro fallisce se l'istruzione non è una query
     */
    public CompletableFuture<deer.client.db.ExecutionResult.Rows> select(BoundStatement statement, int maxRows) {
        return select(statement, maxRows, false);
    }

    /**
     * Come {@link #select(BoundStatement, int)}; con {@code whole} i testi arrivano interi, non
     * l'anteprima: per il valore di una cella che si sta per modificare.
     */
    public CompletableFuture<deer.client.db.ExecutionResult.Rows> select(BoundStatement statement, int maxRows,
            boolean whole) {
        return select(statement, maxRows, (rs, column, type) -> whole && ValueFormatter.isBinary(type)
                ? ValueFormatter.wholeBinary(rs, column, rs.getMetaData().getColumnLabel(column))
                : ValueFormatter.read(rs, column, type, false, null, plugin, whole));
    }

    /**
     * Come {@link #select(BoundStatement, int)}, per un valore binario da disegnare: arriva intero se
     * {@code wanted} riconosce i suoi primi byte e se non supera {@code limit} byte, altrimenti solo l'inizio.
     */
    public CompletableFuture<deer.client.db.ExecutionResult.Rows> selectBinary(BoundStatement statement, int limit,
            java.util.function.Predicate<byte[]> wanted) {
        return select(statement, 1, (rs, column, type) -> ValueFormatter.previewBinary(rs, column, limit, wanted));
    }

    /** Come si legge un valore di una riga. */
    private interface ValueReader {
        Object read(ResultSet rs, int column, int jdbcType) throws java.sql.SQLException;
    }

    private CompletableFuture<deer.client.db.ExecutionResult.Rows> select(BoundStatement statement, int maxRows,
            ValueReader reader) {
        if (deer.client.sql.SqlClassifier.classify(statement.sql(), plugin.flavor())
                != deer.client.sql.StatementKind.QUERY) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                    "Solo le query si eseguono sulla connessione dei metadati"));
        }
        return submit(() -> {
            long start = System.nanoTime();
            try (PreparedStatement ps = connection().prepareStatement(statement.sql())) {
                // Una riga in più dice se ce ne sono altre.
                ps.setMaxRows(Math.max(1, maxRows) + 1);
                for (int i = 0; i < statement.params().size(); i++) {
                    DataEditor.bind(ps, i + 1, statement.params().get(i), plugin);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    var md = rs.getMetaData();
                    List<deer.client.db.ColumnInfo> columns = new ArrayList<>();
                    for (int i = 1; i <= md.getColumnCount(); i++) {
                        columns.add(new deer.client.db.ColumnInfo(md.getColumnLabel(i), md.getColumnTypeName(i),
                                plugin.standardType(md.getColumnType(i)), ""));
                    }
                    List<List<Object>> rows = new ArrayList<>();
                    boolean more = false;
                    while (rs.next()) {
                        if (rows.size() >= maxRows) {
                            more = true;
                            break;
                        }
                        List<Object> row = new ArrayList<>(columns.size());
                        for (int i = 0; i < columns.size(); i++) {
                            row.add(reader.read(rs, i + 1, ServerTemporal.readType(columns.get(i), plugin)));
                        }
                        rows.add(java.util.Collections.unmodifiableList(row));
                    }
                    return new deer.client.db.ExecutionResult.Rows(statement.sql(),
                            deer.client.sql.StatementKind.QUERY, java.time.Duration.ofNanos(System.nanoTime() - start),
                            List.of(), columns, rows, more);
                }
            }
        });
    }

    /**
     * I valori ammessi delle colonne enumerate di una tabella, con
     * {@link DatabasePlugin#enumValues}; vuoto se il motore non ne ha.
     */
    public CompletableFuture<java.util.Map<String, List<String>>> enumValues(MetaNode table) {
        return in(table.catalog(), () -> plugin.enumValues(connection(), table));
    }

    /**
     * Interrompe l'istruzione in corso di una sessione, con
     * {@link DatabasePlugin#cancelSessionSql(String)}. Fallisce se il
     * database non lo permette o l'identificatore non è valido.
     */
    public CompletableFuture<Void> cancelSession(String id) {
        try {
            ReadOnlyModeException.check("session", "l'interruzione di un'istruzione di un'altra sessione");
        } catch (ReadOnlyModeException e) {
            return CompletableFuture.failedFuture(e);
        }
        return submitOnce(() -> {
            runSessionCommand(sessionCommand(() -> plugin.cancelSessionSql(id), EngineProblem.CANNOT_CANCEL_SESSION));
            return null;
        });
    }

    /**
     * Chiude una sessione, con {@link DatabasePlugin#terminateSessionSql(String)}.
     * Fallisce se il database non lo permette o l'identificatore non è valido.
     */
    public CompletableFuture<Void> terminateSession(String id) {
        try {
            ReadOnlyModeException.check("session", "la chiusura di un'altra sessione");
        } catch (ReadOnlyModeException e) {
            return CompletableFuture.failedFuture(e);
        }
        return submitOnce(() -> {
            runSessionCommand(sessionCommand(() -> plugin.terminateSessionSql(id), EngineProblem.CANNOT_END_SESSION));
            return null;
        });
    }

    // ---------------------------------------------------------------------
    // Editor degli oggetti

    /** Le chiavi esterne di altre tabelle che puntano a questa, con {@link DatabasePlugin#references}. */
    public CompletableFuture<List<deer.client.db.ReferenceDef>> references(MetaNode table) {
        return in(table.catalog(), () -> plugin.references(connection(), table));
    }

    /** I trigger di una tabella, con {@link DatabasePlugin#triggersOf}; vuoto se il plugin non li descrive. */
    public CompletableFuture<List<deer.client.db.TriggerDef>> triggers(MetaNode table) {
        return in(table.catalog(), () -> plugin.triggersOf(connection(), table));
    }

    /** Le dipendenze di un oggetto, con {@link DatabasePlugin#dependenciesOf}; vuoto se il plugin non le descrive. */
    public CompletableFuture<List<deer.client.db.DependencyDef>> dependencies(MetaNode node) {
        return in(node.catalog(), () -> plugin.dependenciesOf(connection(), node));
    }

    /** I permessi su una tabella o vista, con {@link DatabasePlugin#grants}. */
    public CompletableFuture<List<deer.client.db.GrantDef>> grants(MetaNode table) {
        return in(table.catalog(), () -> plugin.grants(connection(), table));
    }

    /**
     * Lo spazio occupato da una tabella in byte, con
     * {@link DatabasePlugin#tableSize}; vuoto se non si sa.
     */
    public CompletableFuture<java.util.Optional<Long>> tableSize(MetaNode table) {
        return in(table.catalog(), () -> plugin.tableSize(connection(), table));
    }

    /** Il testo modificabile di una vista, procedura o funzione, con {@link DatabasePlugin#sourceOf}. */
    public CompletableFuture<String> source(MetaNode node) {
        return in(node.catalog(), () -> plugin.sourceOf(connection(), node));
    }

    /** Le opzioni di compilazione dell'oggetto: {@link DatabasePlugin#compileSettings}. */
    public CompletableFuture<java.util.Optional<DatabasePlugin.CompileOptions>> compileSettings(MetaNode node) {
        return submit(() -> plugin.compileSettings(connection(), node));
    }

    /** Come {@link #source}, con ciò che serve per rimettere la definizione: {@link DatabasePlugin#definitionOf}. */
    public CompletableFuture<DatabasePlugin.SourceDefinition> definition(MetaNode node) {
        return in(node.catalog(), () -> plugin.definitionOf(connection(), node));
    }

    private String sessionCommand(java.util.function.Supplier<java.util.Optional<String>> sql,
            EngineProblem refusal)
            throws SQLException {
        try {
            return sql.get().orElseThrow(() -> new ExplainedSQLException(
                    Explanation.of(refusal, plugin.displayName())));
        } catch (IllegalArgumentException e) {
            throw new SQLException(e.getMessage(), e);
        }
    }

    private void runSessionCommand(String sql) throws SQLException {
        try (var st = connection().createStatement()) {
            if (st.execute(sql)) {
                st.getResultSet().close();
            }
        }
    }

    private List<MetaNode> readRoots() throws SQLException {
        DatabaseMetaData md = md();
        List<MetaNode> out = new ArrayList<>();
        if (plugin.usesCatalogs()) {
            try (ResultSet rs = md.getCatalogs()) {
                while (rs.next()) {
                    String catalog = rs.getString(1);
                    // I database di sistema dei motori a cataloghi si nascondono come gli schemi di sistema.
                    if (catalog != null && (showSystemObjects || !plugin.isSystemSchema(catalog))) {
                        out.add(new MetaNode(MetaKind.CATALOG, catalog, catalog, null, null, null, "", false));
                    }
                }
            }
            out.addAll(serverFolders());
            return out;
        }
        if (!plugin.usesSchemas()) {
            List<MetaNode> folders = new ArrayList<>(schemaFolders(null, null));
            folders.addAll(serverFolders());
            return folders;
        }
        Set<String> seen = new LinkedHashSet<>();
        try (ResultSet rs = md.getSchemas()) {
            while (rs.next()) {
                String schema = rs.getString("TABLE_SCHEM");
                if (schema != null && (showSystemObjects || !plugin.isSystemSchema(schema)) && seen.add(schema)) {
                    out.add(new MetaNode(MetaKind.SCHEMA, schema, null, schema, null, null, "", false));
                }
            }
        }
        out.addAll(serverFolders());
        return out;
    }

    /**
     * Le cartelle sotto la connessione e non sotto uno schema: utenti e
     * ruoli, se il plugin li gestisce, e le cartelle del server del plugin.
     */
    private List<MetaNode> serverFolders() {
        var admin = plugin.admin();
        List<MetaNode> out = new ArrayList<>();
        if (admin.supportsRoles()) {
            out.add(MetaNode.folder(MetaKind.ROLE, "Utenti e ruoli", null, null, null));
        }
        for (ObjectFolder f : admin.serverFolders()) {
            if (f.probe() != null && !present(f.probe())) {
                continue;
            }
            out.add(new MetaNode(MetaKind.FOLDER, f.label().message(), null, null, null, f.kind(), f.sql(), false));
        }
        return out;
    }

    /** Vero se la sonda trova righe: senza il componente, o senza permessi, la cartella non si mostra. */
    private boolean present(String probe) {
        try (var st = connection().createStatement(); ResultSet rs = st.executeQuery(probe)) {
            return rs.next();
        } catch (SQLException e) {
            return false;
        }
    }

    /** I database del server e le cartelle del server; degli oggetti non si legge niente. */
    private List<MetaNode> readDatabases() throws SQLException {
        List<MetaNode> out = new ArrayList<>();
        for (var db : plugin.databases(connection())) {
            if (showSystemObjects || !db.system()) {
                // Lo stato sta nel dettaglio; un database che non si apre è una foglia.
                out.add(new MetaNode(MetaKind.CATALOG, db.name(), db.name(), null, null, null, db.state().name(),
                        !db.state().openable()));
            }
        }
        out.addAll(serverFolders());
        return out;
    }

    private List<MetaNode> readChildren(MetaNode parent) throws SQLException {
        if (parent.equals(DATABASES)) {
            return readDatabases();
        }
        return switch (parent.kind()) {
            case CATALOG -> {
                if (!plugin.usesSchemas()) {
                    yield schemaFolders(parent.catalog(), null);
                }
                List<MetaNode> out = new ArrayList<>();
                try (ResultSet rs = md().getSchemas(parent.catalog(), null)) {
                    while (rs.next()) {
                        String schema = rs.getString("TABLE_SCHEM");
                        if (showSystemObjects || !plugin.isSystemSchema(schema)) {
                            out.add(new MetaNode(MetaKind.SCHEMA, schema, parent.catalog(), schema, null, null, "",
                                    false));
                        }
                    }
                }
                yield out;
            }
            case SCHEMA -> schemaFolders(parent.catalog(), parent.schema());
            case FOLDER -> folderContents(parent);
            case LINKED_SERVER -> {
                List<MetaNode> folders = new ArrayList<>();
                for (ObjectFolder f : plugin.admin().nestedFolders(connection(), parent)) {
                    folders.add(new MetaNode(MetaKind.FOLDER, f.label().message(), null, null, null, f.kind(),
                            f.sql(), false));
                }
                yield folders;
            }
            case TABLE, VIEW, MATERIALIZED_VIEW, SYSTEM_TABLE -> withPartitions(parent, tableFolders(parent));
            default -> List.of();
        };
    }

    /**
     * La cartella «Tabelle» di uno schema, uguale al nodo che il navigator
     * mostra: chi chiede i suoi figli alla {@link MetadataCache} con questo
     * nodo divide la lista con il navigator.
     *
     * @param catalog catalogo, o {@code null}
     * @param schema schema, o {@code null} per i database senza schemi
     */
    public static MetaNode tablesFolder(String catalog, String schema) {
        return MetaNode.folder(MetaKind.TABLE, "Tabelle", catalog, schema, null);
    }

    /**
     * La cartella «Viste» di uno schema, uguale al nodo che il navigator mostra.
     *
     * @param catalog catalogo, o {@code null}
     * @param schema schema, o {@code null} per i database senza schemi
     */
    public static MetaNode viewsFolder(String catalog, String schema) {
        return MetaNode.folder(MetaKind.VIEW, "Viste", catalog, schema, null);
    }

    private List<MetaNode> schemaFolders(String catalog, String schema) {
        List<MetaNode> out = new ArrayList<>();
        out.add(tablesFolder(catalog, schema));
        out.add(viewsFolder(catalog, schema));
        out.add(MetaNode.folder(MetaKind.PROCEDURE, "Procedure e funzioni", catalog, schema, null));
        for (ObjectFolder extra : plugin.extraFolders()) {
            out.add(new MetaNode(MetaKind.FOLDER, extra.label().message(), catalog, schema, null,
                    extra.kind(), extra.sql(), false));
        }
        return out;
    }

    private List<MetaNode> tableFolders(MetaNode table) {
        return List.of(
                MetaNode.folder(MetaKind.COLUMN, "Colonne", table.catalog(), table.schema(), table.name()),
                MetaNode.folder(MetaKind.PRIMARY_KEY, "Chiave primaria", table.catalog(), table.schema(), table.name()),
                MetaNode.folder(MetaKind.FOREIGN_KEY, "Chiavi esterne", table.catalog(), table.schema(), table.name()),
                MetaNode.folder(MetaKind.INDEX, "Indici", table.catalog(), table.schema(), table.name()));
    }

    /**
     * Le cartelle di una tabella, con «Partizioni» in più se il plugin le
     * legge e la tabella è partizionata.
     */
    private List<MetaNode> withPartitions(MetaNode table, List<MetaNode> folders) throws SQLException {
        var support = plugin.admin().partitions();
        if (support.isEmpty() || table.kind() != MetaKind.TABLE) {
            return folders;
        }
        String container = table.schema() != null ? table.schema() : table.catalog();
        boolean partitioned;
        try (PreparedStatement ps = connection().prepareStatement(support.get().partitionedSql())) {
            ps.setString(1, container);
            ps.setString(2, table.name());
            try (ResultSet rs = ps.executeQuery()) {
                partitioned = rs.next();
            }
        } catch (SQLException e) {
            if (ConnectionHealth.isConnectionError(e)) {
                throw e;
            }
            // Un catalogo che non si legge (permessi, versione) non toglie le altre cartelle.
            partitioned = false;
        }
        if (!partitioned) {
            return folders;
        }
        List<MetaNode> out = new ArrayList<>(folders);
        out.add(new MetaNode(MetaKind.FOLDER, "Partizioni", table.catalog(), table.schema(), table.name(),
                MetaKind.PARTITION, support.get().partitionsSql(), false));
        return out;
    }

    private List<MetaNode> folderContents(MetaNode folder) throws SQLException {
        DatabaseMetaData md = md();
        String catalog = folder.catalog();
        String schema = folder.schema();
        String table = folder.table();
        JdbcNames owner = JdbcNames.of(md, catalog, schema);
        List<MetaNode> out = new ArrayList<>();
        switch (folder.folderOf()) {
            case TABLE, VIEW -> {
                List<String> declared = declaredTableTypes(md);
                Set<String> wanted = tableTypes(declared, folder.folderOf());
                // Dove hanno una cartella loro, le viste materializzate stanno solo lì.
                ObjectFolder materialized = plugin.extraFolders().stream()
                        .filter(f -> f.kind() == MetaKind.MATERIALIZED_VIEW).findFirst().orElse(null);
                if (materialized != null) {
                    wanted.removeIf(type -> kindOfTableType(type) == MetaKind.MATERIALIZED_VIEW);
                }
                if (wanted.isEmpty()) {
                    return out;
                }
                // Un driver che non le distingue (Oracle) le dà tra le tabelle: si tolgono per nome.
                Set<String> elsewhere = new java.util.HashSet<>();
                if (materialized != null
                        && declared.stream().noneMatch(t -> kindOfTableType(t) == MetaKind.MATERIALIZED_VIEW)) {
                    folderContents(new MetaNode(MetaKind.FOLDER, materialized.label().message(), catalog, schema, null,
                            materialized.kind(), materialized.sql(), false)).forEach(n -> elsewhere.add(n.name()));
                }
                java.util.Map<String, String> notes = plugin.tableNotes(connection(), catalog, schema);
                try (ResultSet rs = md.getTables(catalog, JdbcNames.pattern(schema), "%",
                        wanted.toArray(String[]::new))) {
                    while (rs.next()) {
                        if (!owner.matches(rs, "TABLE_CAT", "TABLE_SCHEM")) {
                            continue;
                        }
                        String type = rs.getString("TABLE_TYPE");
                        String name = rs.getString("TABLE_NAME");
                        MetaKind kind = kindOfTableType(type);
                        if (!showSystemObjects && kind == MetaKind.SYSTEM_TABLE || elsewhere.contains(name)) {
                            continue;
                        }
                        out.add(new MetaNode(kind, name, catalog, schema, null, null,
                                notes.getOrDefault(name, nullToEmpty(rs.getString("REMARKS"))), false));
                    }
                }
            }
            case PROCEDURE -> {
                try (ResultSet rs = md.getProcedures(catalog, JdbcNames.pattern(schema), "%")) {
                    while (rs.next()) {
                        if (owner.matches(rs, "PROCEDURE_CAT", "PROCEDURE_SCHEM")) {
                            plugin.routineName(MetaKind.PROCEDURE, rs.getString("PROCEDURE_NAME"))
                                    .ifPresent(name -> out.add(new MetaNode(MetaKind.PROCEDURE, name, catalog,
                                            schema, null, null, "", true)));
                        }
                    }
                } catch (SQLException e) {
                    // Alcuni driver non descrivono le procedure: la cartella resta vuota.
                }
                if (!plugin.listsMetadataFunctions()) {
                    return out;
                }
                var signatures = plugin.functionSignatures(connection(), schema);
                try (ResultSet rs = md.getFunctions(catalog, JdbcNames.pattern(schema), "%")) {
                    while (rs.next()) {
                        if (owner.matches(rs, "FUNCTION_CAT", "FUNCTION_SCHEM")) {
                            String signature = signatures.isEmpty() ? ""
                                    : signatures.getOrDefault(rs.getString("SPECIFIC_NAME"), "");
                            plugin.routineName(MetaKind.FUNCTION, rs.getString("FUNCTION_NAME"))
                                    .ifPresent(name -> out.add(new MetaNode(MetaKind.FUNCTION, name, catalog,
                                            schema, null, null, signature, true)));
                        }
                    }
                } catch (SQLException | UnsupportedOperationException e) {
                    // Come sopra.
                }
            }
            case COLUMN -> out.addAll(readColumns(new MetaNode(MetaKind.TABLE, table, catalog, schema, null, null, "",
                    false)));
            case PRIMARY_KEY -> {
                try (ResultSet rs = md.getPrimaryKeys(catalog, schema, table)) {
                    while (rs.next()) {
                        if (owner.matches(rs, "TABLE_CAT", "TABLE_SCHEM") && table.equals(rs.getString("TABLE_NAME"))) {
                            out.add(new MetaNode(MetaKind.PRIMARY_KEY, rs.getString("COLUMN_NAME"), catalog, schema,
                                    table, null, nullToEmpty(rs.getString("PK_NAME")), true));
                        }
                    }
                }
            }
            case FOREIGN_KEY -> {
                try (ResultSet rs = md.getImportedKeys(catalog, schema, table)) {
                    while (rs.next()) {
                        if (!owner.matches(rs, "FKTABLE_CAT", "FKTABLE_SCHEM")
                                || !table.equals(rs.getString("FKTABLE_NAME"))) {
                            continue;
                        }
                        String target = rs.getString("PKTABLE_NAME") + "." + rs.getString("PKCOLUMN_NAME");
                        out.add(new MetaNode(MetaKind.FOREIGN_KEY, rs.getString("FKCOLUMN_NAME") + " → " + target,
                                catalog, schema, table, null, nullToEmpty(rs.getString("FK_NAME")), true));
                    }
                }
            }
            case INDEX -> {
                MetaNode owned = new MetaNode(MetaKind.TABLE, table, catalog, schema, null, null, "", false);
                for (IndexDef i : plugin.indexes(connection(), owned)) {
                    out.add(new MetaNode(MetaKind.INDEX, i.name(), catalog, schema, table, null,
                            i.unique() ? "UNIQUE" : "", true));
                }
            }
            case ROLE -> {
                for (deer.client.db.admin.RoleInfo r : plugin.admin().roles(connection())) {
                    out.add(new MetaNode(MetaKind.ROLE, r.displayName(), null, null, null, null, r.detail(), true));
                }
            }
            default -> {
                if (folder.detail() != null && !folder.detail().isBlank()) {
                    try (PreparedStatement ps = connection().prepareStatement(folder.detail())) {
                        // Le cartelle del server non hanno parametri; quelle di uno schema ricevono lo
                        // schema (nei motori a cataloghi senza schemi, il catalogo) e
                        // quelle di una tabella, come le partizioni, anche il nome della tabella.
                        if (folder.detail().indexOf('?') >= 0) {
                            ps.setString(1, schema != null ? schema : catalog);
                            if (table != null) {
                                ps.setString(2, table);
                            }
                        }
                        try (ResultSet rs = ps.executeQuery()) {
                            int columns = rs.getMetaData().getColumnCount();
                            while (rs.next()) {
                                String name = rs.getString(1);
                                String detail = columns > 1 ? nullToEmpty(rs.getString(2)) : "";
                                String childSchema = folder.folderOf() == MetaKind.PARTITION && columns > 2
                                        ? rs.getString(3) : null;
                                boolean elsewhere = childSchema != null && !childSchema.equals(schema);
                                out.add(new MetaNode(folder.folderOf(), name, catalog, elsewhere ? childSchema : schema,
                                        table, null, detail,
                                        folder.folderOf() != MetaKind.LINKED_SERVER, elsewhere ? schema : null));
                            }
                        }
                    }
                }
            }
        }
        return out;
    }

    private List<MetaNode> readColumns(MetaNode table) throws SQLException {
        List<MetaNode> out = new ArrayList<>();
        DatabaseMetaData md = md();
        JdbcNames owner = JdbcNames.of(md, table.catalog(), table.schema());
        try (ResultSet rs = md.getColumns(table.catalog(), JdbcNames.pattern(table.schema()),
                JdbcNames.pattern(table.name()), "%")) {
            while (rs.next()) {
                if (!owner.matches(rs, "TABLE_CAT", "TABLE_SCHEM")
                        || !table.name().equals(rs.getString("TABLE_NAME"))) {
                    continue;
                }
                String name = rs.getString("COLUMN_NAME");
                boolean nullable = rs.getInt("NULLABLE") != DatabaseMetaData.columnNoNulls;
                String type = plugin.shownType(plugin.driverColumn(new ColumnDef(name, rs.getString("TYPE_NAME"),
                        rs.getInt("DATA_TYPE"), rs.getInt("COLUMN_SIZE"), rs.getInt("DECIMAL_DIGITS"), nullable,
                        null, false, null, 0)));
                String detail = type + (nullable ? "" : " NOT NULL");
                out.add(new MetaNode(MetaKind.COLUMN, name, table.catalog(), table.schema(),
                        table.name(), null, detail, true));
            }
        }
        return out;
    }

    /**
     * I tipi di tabella del driver, dalla memoria se la connessione è la
     * stessa dell'ultima lettura.
     */
    private List<String> declaredTableTypes(DatabaseMetaData md) throws SQLException {
        Connection c = connection;
        if (tableTypes != null && tableTypesOf == c) {
            return tableTypes;
        }
        List<String> read = new ArrayList<>();
        try (ResultSet rs = md.getTableTypes()) {
            while (rs.next()) {
                String type = rs.getString(1);
                if (type != null) {
                    read.add(type.strip());
                }
            }
        }
        tableTypes = List.copyOf(read);
        tableTypesOf = c;
        return tableTypes;
    }

    /** I tipi, tra quelli del driver, che vanno nella cartella delle tabelle o delle viste. */
    static Set<String> tableTypes(List<String> declared, MetaKind folder) {
        Set<String> types = new LinkedHashSet<>();
        for (String type : declared) {
            MetaKind kind = kindOfTableType(type);
            boolean isView = kind == MetaKind.VIEW || kind == MetaKind.MATERIALIZED_VIEW;
            if (folder == MetaKind.VIEW ? isView : (kind == MetaKind.TABLE || kind == MetaKind.SYSTEM_TABLE)) {
                types.add(type);
            }
        }
        return types;
    }

    static MetaKind kindOfTableType(String type) {
        String t = type == null ? "" : type.toUpperCase(Locale.ROOT);
        if (t.contains("MATERIALIZED")) {
            return MetaKind.MATERIALIZED_VIEW;
        }
        if (t.contains("VIEW")) {
            return MetaKind.VIEW;
        }
        if (t.contains("SYSTEM") || t.contains("TEMPORARY") && t.contains("SYSTEM")) {
            return MetaKind.SYSTEM_TABLE;
        }
        if (t.contains("TABLE") || t.equals("BASE TABLE") || t.equals("PARTITIONED TABLE")) {
            return MetaKind.TABLE;
        }
        return MetaKind.OTHER;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }

    private DatabaseMetaData md() throws SQLException {
        return connection().getMetaData();
    }

    private java.util.function.Function<String, ConnectionFactory.Opener> databaseOpener;
    private final java.util.Map<String, Connection> others = new java.util.HashMap<>();

    private Connection connection() throws SQLException {
        if (connection != null && !usable(connection)) {
            ConnectionHealth.closeQuietly(connection);
            connection = null;
        }
        if (connection == null) {
            try {
                connection = opener.open();
                ConnectionCounter.opened(profileId, ConnectionCounter.Role.METADATA);
                connection.setAutoCommit(true);
                ConnectionFactory.readOnlyHint(connection);
            } catch (DatabaseException e) {
                throw new SQLException(e.getMessage(), e);
            }
        }
        return connection;
    }

    /**
     * Vero se la connessione si può usare senza riaprirla: dopo un'inattività
     * lunga o un errore di connessione la si prova, altrimenti basta che non
     * sia chiusa.
     */
    private boolean usable(Connection c) throws SQLException {
        boolean idle = System.nanoTime() - lastUse >= ConnectionHealth.IDLE_BEFORE_VALIDATION.toNanos();
        if (idle || suspect) {
            suspect = false;
            return ConnectionHealth.isAlive(c, ConnectionHealth.VALIDATION_TIMEOUT);
        }
        return !c.isClosed();
    }

    /**
     * Esegue una lettura; se fallisce perché la connessione è caduta, la
     * riapre e la ripete una volta.
     */
    private <T> T withRetry(SqlCall<T> call) throws SQLException {
        try {
            return call.call();
        } catch (SQLException e) {
            Connection used = connection;
            if (used == null || !ConnectionHealth.isLost(e, used)) {
                throw e;
            }
            ConnectionHealth.closeQuietly(used);
            connection = null;
            try {
                return call.call();
            } catch (SQLException again) {
                again.addSuppressed(e);
                throw again;
            }
        }
    }

    /**
     * Un lavoro di sola lettura sulla connessione dei metadati, per gli
     * strumenti di analisi che usano più metodi del plugin insieme (stime
     * delle righe, sorgenti degli oggetti, dipendenze).
     *
     * @param <T> il risultato
     */
    @FunctionalInterface
    public interface ConnectionWork<T> {
        /**
         * Il lavoro.
         *
         * @param connection la connessione dei metadati: non va chiusa né lasciata in una transazione
         * @param plugin il plugin della connessione
         */
        T run(Connection connection, DatabasePlugin plugin) throws SQLException;
    }

    /**
     * Esegue un lavoro di lettura sul thread e sulla connessione dei
     * metadati, ripetuto una volta se la connessione è caduta: non deve
     * modificare il database.
     */
    public <T> CompletableFuture<T> read(ConnectionWork<T> work) {
        return submit(() -> work.run(connection(), plugin));
    }

    @FunctionalInterface
    private interface SqlCall<T> {
        T call() throws SQLException;
    }

    /** Una lettura: ripetuta una volta se la connessione è caduta. */
    private <T> CompletableFuture<T> submit(SqlCall<T> call) {
        return run(() -> withRetry(call));
    }

    /** Un comando che agisce sul server: non si ripete mai. */
    private <T> CompletableFuture<T> submitOnce(SqlCall<T> call) {
        return run(call);
    }

    private <T> CompletableFuture<T> run(SqlCall<T> call) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return call.call();
            } catch (SQLException e) {
                if (ConnectionHealth.isConnectionError(e)) {
                    suspect = true;
                }
                throw new CompletionException(DatabaseException.of(e));
            } finally {
                lastUse = System.nanoTime();
            }
        }, executor);
    }

    @Override
    public void close() {
        executor.execute(() -> {
            try {
                if (connection != null) {
                    connection.close();
                }
                others.values().forEach(ConnectionHealth::closeQuietly);
            } catch (SQLException ignored) {
                // In chiusura non c'è altro da fare.
            }
        });
        executor.shutdown();
        try {
            // Chi chiude la sessione si aspetta il file del database libero:
            // su Windows un file aperto non si sposta né si cancella.
            executor.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
