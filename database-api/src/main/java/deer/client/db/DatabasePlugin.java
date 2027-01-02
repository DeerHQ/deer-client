package deer.client.db;

import deer.client.core.ConnectionProfile;
import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.sql.SqlFlavor;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.Array;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;

/**
 * Tutto ciò che è specifico di un motore di database. Il resto
 * dell'applicazione non nomina mai un motore: parla solo con questa
 * interfaccia. Le implementazioni si trovano con {@link java.util.ServiceLoader}.
 */
public interface DatabasePlugin extends ConnectionTraits {

    /** Identificatore stabile, salvato nei profili, per esempio {@code postgresql}. */
    String id();

    String displayName();

    /** Porta predefinita, 0 per i database su file. */
    int defaultPort();

    /** Vero se il database è un file locale, come SQLite. */
    boolean fileBased();

    /**
     * Vero se il profilo può usare utente e password. Il valore predefinito
     * li abilita per i motori con un server.
     *
     * @param customUrl l'URL JDBC scritto a mano, vuoto se non c'è
     */
    default boolean usesCredentials(String customUrl) {
        return !fileBased();
    }

    /** Vero se un profilo con utente richiede una password nelle aperture non interattive. */
    default boolean requiresPassword(String customUrl) {
        return usesCredentials(customUrl);
    }

    SqlFlavor flavor();

    /** I comandi di script del dialetto. */
    default ScriptDialect scriptDialect() {
        return ScriptDialect.NONE;
    }

    /**
     * La query che descrive le colonne di un oggetto, per {@code DESC}.
     *
     * @param name il nome come scritto nello script, anche con lo schema
     * @return la query; vuota se il dialetto non ha il comando
     */
    default java.util.Optional<String> describeQuery(String name) {
        return java.util.Optional.empty();
    }

    /**
     * La query degli errori di compilazione di un oggetto, per {@code SHOW ERRORS}.
     *
     * @param type il tipo, per esempio {@code PROCEDURE}
     * @param name il nome come scritto nello script, anche con lo schema
     * @return la query; vuota se il dialetto non ha il comando
     */
    default java.util.Optional<String> compileErrorsQuery(String type, String name) {
        return java.util.Optional.empty();
    }

    DriverSource driverSource();

    /** L'URL JDBC del profilo, senza credenziali. */
    String jdbcUrl(ConnectionProfile profile);

    /**
     * Proprietà JDBC in più per la sola connessione dei metadati, quella che
     * legge il catalogo per il navigator e il completamento; vincono su
     * quelle di {@link #connectionProperties}. Servono a leggere il catalogo
     * con meno viaggi dove il driver lo permette solo per connessione, senza
     * cambiare le connessioni che leggono i dati.
     */
    default java.util.Map<String, String> catalogConnectionProperties() {
        return java.util.Map.of();
    }

    /** I tipi di accesso che il motore accetta; di norma solo utente e password. */
    default java.util.Set<deer.client.core.SignIn.Kind> signInKinds() {
        return java.util.Set.of(deer.client.core.SignIn.Kind.STANDARD);
    }

    /**
     * Mette il gettone di accesso al posto della password. Si chiama dopo
     * {@link #connectionProperties}, solo per i tipi di {@link #signInKinds()} con un gettone.
     */
    default void applyToken(Properties props, String token) {
        props.setProperty("password", token);
    }

    /** Vero se il profilo apre un file di chiavi la cui password è un segreto a parte. */
    default boolean usesWalletPassword(ConnectionProfile profile) {
        return false;
    }

    /** Le proprietà del driver con la password del wallet; non si mostrano e non finiscono nell'URL. */
    default Map<String, String> walletProperties(char[] password) {
        return Map.of();
    }

    /** Proprietà JDBC: utente, password e proprietà del profilo. */
    default Properties connectionProperties(ConnectionProfile profile, char[] password) {
        Properties props = new Properties();
        props.putAll(profile.properties());
        // Le scelte dell'applicazione salvate nel profilo non vanno al driver.
        props.remove("deer.adminActions");
        props.remove("deer.systemAccess");
        if (!profile.user().isEmpty()) {
            props.setProperty("user", profile.user());
        }
        if (password != null && password.length > 0) {
            props.setProperty("password", new String(password));
        }
        return props;
    }

    /**
     * Perché il driver non funziona su questo sistema operativo o processore,
     * se non funziona: per esempio un driver senza la libreria nativa per
     * questa piattaforma. Vuoto se funziona. La connessione si rifiuta con
     * questo messaggio prima di caricare il driver.
     */
    default java.util.Optional<String> unavailableHere() {
        return java.util.Optional.empty();
    }

    /**
     * Il motivo di {@link #unavailableHere} come dato, per dirlo nella lingua dell'interfaccia. Chi non lo
     * dà resta con il testo di {@link #unavailableHere}.
     */
    default java.util.Optional<Explanation> unavailableReason() {
        return java.util.Optional.empty();
    }

    /** Il linguaggio procedurale di questo motore, con le sue regole di controllo; vuoto se non si sa leggerlo. */
    default java.util.Optional<deer.client.sql.review.CodeLanguage> codeLanguage() {
        return java.util.Optional.empty();
    }

    /**
     * Il motore analitico locale del plugin, se lo ha: legge file di dati
     * come tabelle, riceve righe in blocco e scrive Parquet. Il predefinito
     * non ne ha.
     */
    default java.util.Optional<DataFileEngine> dataFileEngine() {
        return java.util.Optional.empty();
    }

    /**
     * Il comando di caricamento del motore per queste colonne, già cominciato,
     * se scrive le stesse righe che scriverebbe un {@code INSERT}. Il plugin
     * lo controlla sulla tabella vera: nel dubbio non lo dà, e le righe si
     * inseriscono con {@code INSERT}. Il predefinito non ne ha.
     *
     * @param connection la connessione, con la transazione dell'importazione già aperta
     * @param table la tabella di destinazione
     * @param columns le colonne che ricevono un valore, nell'ordine dei valori
     */
    default java.util.Optional<BulkInsert> bulkInsert(Connection connection, MetaNode table, List<ColumnDef> columns)
            throws SQLException {
        return java.util.Optional.empty();
    }

    /** Vero se il navigator parte dai cataloghi invece che dagli schemi. */
    default boolean usesCatalogs() {
        return false;
    }

    /** Vero se il motore ha schemi; altrimenti il navigator mostra le tabelle subito. */
    default boolean usesSchemas() {
        return true;
    }

    /**
     * Vero se il server ha più database, ognuno con i suoi schemi, che la stessa connessione raggiunge:
     * il navigator li elenca sotto la connessione e ogni editor sceglie il suo.
     */
    default boolean listsDatabases() {
        return false;
    }

    /**
     * Vero se l'oggetto sta in un database diverso da quello del profilo: le azioni che nominano le cose senza
     * database non si offrono, perché agirebbero su quello del profilo.
     */
    default boolean inOtherDatabase(ConnectionProfile profile, MetaNode node) {
        return listsDatabases() && node.catalog() != null && !node.catalog().isEmpty()
                && !node.catalog().equalsIgnoreCase(profile.database());
    }

    /** I database del server, per i plugin con {@link #listsDatabases()}. Una sola lettura. */
    default List<ServerDatabase> databases(Connection connection) throws SQLException {
        return List.of();
    }

    /**
     * Il primo filtro della ricerca nei sorgenti, fatto dal server: gli oggetti il cui codice di certo non
     * contiene la parola, senza distinguere le maiuscole. Chiavi di {@link #sourceKey}; chi non c'è si legge.
     *
     * @param word lettere, cifre, {@code _ $ #}
     */
    default java.util.Set<String> sourcesWithout(Connection connection, String word) throws SQLException {
        return java.util.Set.of();
    }

    /** La chiave di un oggetto per {@link #sourcesWithout}. */
    static String sourceKey(MetaKind kind, String schema, String name) {
        return kind.name() + ":" + (schema + "." + name).toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * Schemi di sistema, nascosti finché l'utente non chiede di vederli. Per i
     * motori che partono dai cataloghi ({@link #usesCatalogs()}) vale anche
     * per i cataloghi: i database di sistema si nascondono allo stesso modo.
     */
    default boolean isSystemSchema(String schema) {
        return false;
    }

    /**
     * Vero per un nome che il motore conosce senza che il catalogo lo
     * elenchi: tabelle e viste di sistema raggiungibili senza schema,
     * pseudo-colonne, funzioni senza parentesi. L'analisi semantica
     * dell'editor non li segnala mai come sconosciuti.
     *
     * @param name il nome, come è scritto
     * @return vero se il motore lo conosce sempre; il predefinito non ne conosce nessuno
     */
    default boolean isImplicitName(String name) {
        return false;
    }

    /** La ricerca nel testo, se il motore la amministra. */
    default java.util.Optional<deer.client.db.search.TextSearch> textSearch() {
        return java.util.Optional.empty();
    }

    /** Gli indici XML, JSON e vettoriali, se il motore li ha. */
    default java.util.Optional<deer.client.db.search.SpecialIndexes> specialIndexes() {
        return java.util.Optional.empty();
    }

    /** Cartelle aggiuntive per schema: sequenze, trigger, sinonimi, package. */
    default List<ObjectFolder> extraFolders() {
        return List.of();
    }

    /** Misure della sessione, traccia e piani in memoria; vuoto dove non ci sono. */
    default Optional<RunStatistics> runStatistics() {
        return Optional.empty();
    }

    /** Profilo e suite di test delle routine; vuoto dove non ci sono. */
    default Optional<RoutineProfiler> profiler() {
        return Optional.empty();
    }

    /** Il debugger delle routine; vuoto dove non c'è. */
    default Optional<deer.client.db.debug.RoutineDebugger> debugger() {
        return Optional.empty();
    }

    /** I tipi di oggetto il cui sorgente si può cercare. */
    default java.util.Set<MetaKind> sourceKinds() {
        return java.util.Set.of(MetaKind.VIEW, MetaKind.MATERIALIZED_VIEW, MetaKind.PROCEDURE, MetaKind.FUNCTION,
                MetaKind.TRIGGER, MetaKind.PACKAGE, MetaKind.TYPE);
    }

    /** Falso per un oggetto il cui sorgente sta in un altro, come una procedura di un package. */
    default boolean hasOwnSource(MetaNode node) {
        return true;
    }

    /**
     * Stato e data di modifica degli oggetti di uno schema (o catalogo), per
     * {@link ObjectState#key}. Vuota se il motore non li conosce.
     */
    default java.util.Map<String, ObjectState> objectStates(Connection connection, String container)
            throws SQLException {
        return java.util.Map.of();
    }

    /** Lettura dei backup, ripristino e fotografie, se il motore li offre. */
    default java.util.Optional<deer.client.db.restore.RestoreDialect> restore() {
        return java.util.Optional.empty();
    }

    /** Le sessioni di eventi del server, per i motori che le offrono. */
    default Optional<deer.client.db.events.EventSessions> eventSessions() {
        return Optional.empty();
    }

    /** Gli strumenti per progetti di database e pacchetti; vuoto se il motore non ne ha. */
    default Optional<ProjectPackages> projectPackages() {
        return Optional.empty();
    }

    /**
     * L'amministrazione del motore: utenti e ruoli, privilegi, manutenzione,
     * partizioni, oggetti del server, indici e query lente. Il predefinito
     * non ne ha.
     */
    default deer.client.db.admin.AdminDialect admin() {
        return deer.client.db.admin.AdminDialect.NONE;
    }

    /** I cataloghi del server da sfogliare e modificare; vuoto se il motore non ne ha. */
    default java.util.List<deer.client.db.catalog.ServerCatalogs> catalogs() {
        return java.util.List.of();
    }

    /** Il collegamento ai server di modelli analitici della stessa famiglia, se esiste. */
    default Optional<deer.client.db.analytics.AnalyticsServer> analytics() {
        return Optional.empty();
    }

    /** Vero se la famiglia del motore ha un server dei rapporti con interfaccia REST. */
    default boolean hasReportServer() {
        return false;
    }

    /**
     * I nodi dell'albero appena letti, con le note che solo il motore sa aggiungere (per esempio quali
     * tabelle sono a prova di manomissione).
     */
    default List<MetaNode> annotate(Connection connection, MetaNode parent, List<MetaNode> nodes)
            throws SQLException {
        return nodes;
    }

    /** Che cosa fare quando il server rifiuta il collegamento per un motivo noto. */
    default Optional<deer.client.core.Explanation> connectionAdvice(SQLException refused) {
        return Optional.empty();
    }

    /** La lettura del passato e il recupero, se il motore li ha. */
    default Optional<Recovery> recovery() {
        return Optional.empty();
    }

    /** Cifratura, chiavi e certificati; vuoto se il motore non li fa leggere. */
    default Optional<deer.client.db.security.KeyVault> keyVault() {
        return Optional.empty();
    }

    default String quoteIdentifier(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }

    /**
     * Un letterale stringa SQL per questo motore, apici compresi, da scrivere
     * dentro un'istruzione. Il predefinito è quello dello standard: l'apice
     * raddoppiato. Un motore che nei letterali legge altri caratteri come
     * escape (per esempio la barra rovesciata) lo ridefinisce: senza, un valore
     * come {@code x\' OR 1=1 -- } chiuderebbe la stringa.
     *
     * <p>Dove l'istruzione si esegue subito è meglio un parametro; questo metodo
     * serve per l'SQL che si mostra o si compone come testo.
     *
     * @param text il testo, non {@code null}
     * @throws IllegalArgumentException se il testo non si può scrivere in un letterale (carattere nullo)
     */
    default String stringLiteral(String text) {
        if (text.indexOf('\0') >= 0) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.NUL_CHARACTER));
        }
        return "'" + text.replace("'", "''") + "'";
    }

    /**
     * Come {@link #stringLiteral}, per un testo da scrivere in una colonna di un certo tipo o da confrontare
     * con lei: la griglia e le esportazioni tengono come testo anche le date. Lo ridefinisce un motore che
     * legge la stessa data in modi diversi secondo le impostazioni di chi esegue lo script.
     *
     * @param jdbcType il tipo {@link java.sql.Types} della colonna
     */
    default String textLiteral(String text, int jdbcType) {
        return stringLiteral(text);
    }

    /** Come si scrivono i binari troppo lunghi per {@link #valueLiteral}. */
    default LongBinaries longBinaries() {
        return LongBinaries.NONE;
    }

    /**
     * Un letterale per un testo con caratteri di controllo, scritti con un escape o una funzione del motore
     * invece che così come sono ({@link ControlCharacters}). Vale come valore, in una condizione o in un
     * {@code INSERT}; dove il motore vuole un letterale semplice, come in un commento, può non andare.
     *
     * @param text il testo, senza il carattere nullo
     * @throws IllegalArgumentException se di questo motore non si sa come si scrivono: il predefinito
     */
    default String controlLiteral(String text) {
        throw new ExplainedArgumentException(Explanation.of(DbProblem.CONTROL_CHARACTER));
    }

    /**
     * Come {@link #textLiteral}, per l'SQL che si mostra, si copia o si apre in un editor: i caratteri di
     * controllo che lì si perderebbero li scrive {@link #controlLiteral}.
     *
     * @throws IllegalArgumentException se il testo non si può scrivere senza cambiarlo
     */
    default String shownTextLiteral(String text, int jdbcType) {
        String literal = textLiteral(text, jdbcType);
        return ControlCharacters.in(literal) ? controlLiteral(text) : literal;
    }

    /**
     * Come {@link #textLiteral}, per un valore letto da una colonna di cui si sa anche il tipo del server. Lo
     * ridefinisce un motore che non converte da solo un testo nel tipo della colonna: scrive la conversione, o
     * rifiuta se dal testo il valore non si ricostruisce.
     *
     * @param text il valore come lo mostra la griglia
     * @param column la colonna da cui viene
     * @throws IllegalArgumentException se il valore non si può scrivere senza cambiarlo
     */
    default String columnLiteral(String text, ColumnInfo column) {
        return textLiteral(text, column.jdbcType());
    }

    /**
     * Come {@link #columnLiteral}, per l'SQL che si mostra, si copia o si apre in un editor: i caratteri di
     * controllo che lì si perderebbero li scrive {@link #controlLiteral}. Lo ridefinisce chi in
     * {@link #columnLiteral} scrive una conversione.
     *
     * @throws IllegalArgumentException se il valore non si può scrivere senza cambiarlo
     */
    default String shownColumnLiteral(String text, ColumnInfo column) {
        String literal = columnLiteral(text, column);
        if (!ControlCharacters.in(literal)) {
            return literal;
        }
        if (!literal.equals(textLiteral(text, column.jdbcType()))) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.CONTROL_CHARACTER));
        }
        return shownTextLiteral(text, column.jdbcType());
    }

    /**
     * Una query che legge le prime righe di una tabella o vista. Delega a
     * {@link #dataQuery(MetaNode, String, String, int)} senza filtro né ordinamento.
     */
    default String previewQuery(MetaNode table, int limit) {
        return dataQuery(table, "", "", limit);
    }

    /**
     * La query dei dati di una tabella o vista, con il filtro e l'ordinamento
     * scritti dall'utente nell'editor dati. Il testo dell'utente va nella
     * query così com'è, su una riga sua, così un commento {@code --} non
     * spegne il resto; le parole {@code WHERE} e {@code ORDER BY} iniziali, se
     * l'utente le ha scritte, si tolgono.
     *
     * @param table tabella o vista
     * @param where condizione senza {@code WHERE}, vuota o {@code null} per nessun filtro
     * @param orderBy ordinamento senza {@code ORDER BY}, vuoto o {@code null} per nessuno
     * @param limit righe massime; zero o meno per nessun limite
     */
    default String dataQuery(MetaNode table, String where, String orderBy, int limit) {
        String query = selectFrom(table, where, orderBy);
        if (limit <= 0) {
            return query;
        }
        return query + (query.contains("\n") ? "\n" : " ") + "LIMIT " + limit;
    }

    /**
     * Lettura della ricerca nei dati. Il filtro è parametrico, senza WHERE
     * e non vuoto, e il limite è positivo. Il motore può evitare l'attesa
     * di un blocco senza cambiare la sessione né la query aperta nell'editor.
     */
    default String dataSearchQuery(MetaNode table, String condition, int limit) {
        return dataQuery(table, condition, "", limit);
    }

    /** Le colonne da usare per la ricerca nei dati, raggruppate per nome di tabella. */
    default Map<String, List<ColumnDef>> dataSearchColumns(DatabaseMetaData metadata, String catalog, String schema,
            List<MetaNode> tables) throws SQLException {
        return JdbcMetadata.columnsOfSchema(metadata, catalog, schema);
    }

    /**
     * L'espressione che dà il testo di una colonna alla ricerca nei dati: la
     * colonna stessa se è già testo, altrimenti la sua conversione nel dialetto
     * del motore. Una conversione che il server rifiuta non ferma la ricerca:
     * quella colonna si lascia fuori.
     *
     * @param column la colonna, con il tipo come lo dice il catalogo
     * @return l'espressione, con il nome già tra virgolette; vuota se la colonna non si
     *     cerca. Per predefinito si cercano solo le colonne di testo
     */
    default Optional<String> searchableText(ColumnDef column) {
        return textType(column.jdbcType()) ? Optional.of(quoteIdentifier(column.name())) : Optional.empty();
    }

    /**
     * L'espressione per leggere valori distinti da confrontare come testo esatto.
     * Il predefinito usa la colonna così com'è. Il plugin può applicare una collazione
     * che distingua testi diversi senza cambiare il valore restituito.
     */
    default String distinctTextExpression(String quotedColumn) {
        return quotedColumn;
    }

    /**
     * Un testo cercato con {@code LIKE} alla lettera.
     *
     * @param pattern ciò che segue {@code LIKE}, da passare come parametro o come letterale
     * @param escape ciò che va scritto dopo, con lo spazio davanti; vuoto se non serve
     */
    record ContainsPattern(String pattern, String escape) {}

    /**
     * Il modello di {@code LIKE} che trova {@code text} alla lettera: {@code %} e {@code _} non sono caratteri jolly.
     * Il predefinito li protegge con {@code ESCAPE '!'}, dello standard, solo se il testo ha un carattere speciale. La
     * barra rovesciata lo è per i motori che la usano come escape predefinito. Lo ridefinisce chi non conosce
     * {@code ESCAPE} o ha altri caratteri speciali.
     */
    default ContainsPattern containsPattern(String text) {
        return containsPattern(text, "%_\\");
    }

    /** Come {@link #containsPattern(String)}, con i caratteri speciali del motore. */
    static ContainsPattern containsPattern(String text, String special) {
        if (text.chars().noneMatch(c -> special.indexOf(c) >= 0)) {
            return new ContainsPattern("%" + text + "%", "");
        }
        StringBuilder out = new StringBuilder("%");
        text.chars().forEach(c -> {
            // Oracle e H2 rifiutano un escape davanti a un carattere che non lo vuole, come la barra rovesciata.
            if (c == '!' || c != '\\' && special.indexOf(c) >= 0) {
                out.append('!');
            }
            out.append((char) c);
        });
        return new ContainsPattern(out.append('%').toString(), " ESCAPE '!'");
    }

    /**
     * Vero se una colonna contiene solo valori del suo tipo. In un motore dove il tipo dichiarato non lega i valori
     * una colonna di interi può avere un testo, e la ricerca nei dati guarda anche quella.
     */
    default boolean columnTypesBind() {
        return true;
    }

    /** Vero per i tipi {@link java.sql.Types} di testo. */
    static boolean textType(int jdbcType) {
        return switch (jdbcType) {
            case java.sql.Types.CHAR, java.sql.Types.VARCHAR, java.sql.Types.LONGVARCHAR, java.sql.Types.NCHAR,
                    java.sql.Types.NVARCHAR, java.sql.Types.LONGNVARCHAR, java.sql.Types.CLOB,
                    java.sql.Types.NCLOB -> true;
            default -> false;
        };
    }

    /** Vero per i tipi {@link java.sql.Types} binari, in cui non si cerca un testo. */
    static boolean binaryType(int jdbcType) {
        return switch (jdbcType) {
            case java.sql.Types.BINARY, java.sql.Types.VARBINARY, java.sql.Types.LONGVARBINARY,
                    java.sql.Types.BLOB -> true;
            default -> false;
        };
    }

    /**
     * Vero se le pagine per chiave della scheda Dati possono
     * usare questa colonna della chiave: se l'{@code ORDER BY} sulla colonna e
     * il confronto {@code >} con un valore seguono sempre le stesse regole.
     * Se una sola colonna della chiave non lo permette, la scheda Dati resta
     * al modo di prima. Lo standard è vero.
     *
     * @param column una colonna della chiave primaria, già di un tipo che si confronta in modo esatto
     */
    default boolean keysetOrders(ColumnDef column) {
        return true;
    }

    /**
     * La struttura con ciò che dipende dalla sessione che eseguirà le query.
     * {@link #tableInfo(Connection, MetaNode)} gira di solito sulla
     * connessione dei metadati, che può avere impostazioni diverse da quella
     * dei dati: ciò che conta per l'ordine delle righe si legge qui, sulla
     * connessione che le ordina (Oracle e {@code NLS_SORT}). Lo standard
     * non legge niente e restituisce la struttura com'è.
     *
     * @param connection la connessione che eseguirà le query
     * @param table la struttura della tabella
     */
    default TableInfo sessionTableInfo(Connection connection, TableInfo table) throws SQLException {
        return table;
    }

    /**
     * Come {@link #keysetOrders(ColumnDef)}, sapendo la tabella vista dalla
     * sessione: un plugin la cui risposta dipende dalla sessione (Oracle e
     * {@code NLS_SORT}) la guarda qui. Lo standard non la guarda.
     *
     * @param column una colonna della chiave primaria, già di un tipo che si confronta in modo esatto
     * @param table la struttura data da {@link #sessionTableInfo(Connection, TableInfo)}
     */
    default boolean keysetOrders(ColumnDef column, TableInfo table) {
        return keysetOrders(column);
    }

    /**
     * Vero se tutte le colonne della chiave primaria sono prive di NULL nelle righe della tabella.
     * Lo standard lo garantisce. I motori che ammettono NULL nella chiave primaria possono controllare
     * il catalogo della sessione: in quel caso la scheda Dati usa il cursore.
     */
    default boolean keysetNonNull(Connection connection, MetaNode table, List<ColumnDef> key)
            throws SQLException {
        return true;
    }

    /**
     * Vero se il testo di una cella va al server senza un tipo dichiarato, perché sia lui a leggerlo
     * nel tipo della colonna: serve a un tipo definito dall'utente che il driver dà come testo, quando
     * il server non lo converte da una stringa. Il predefinito è falso.
     *
     * @param column la colonna a cui è destinato il valore
     */
    default boolean untypedText(ColumnDef column) {
        return false;
    }

    /**
     * Come va al driver il testo di un array diretto a una colonna {@link java.sql.Types#ARRAY}.
     *
     * @param column la colonna a cui è destinato il valore
     */
    default ArrayBinding arrayBinding(ColumnDef column) {
        return ArrayBinding.TEXT;
    }

    /** Il valore di un array nel confronto dei dati e nel suo script, anche a risultato JDBC chiuso. */
    default Object comparedArray(Array array) throws SQLException {
        return array.toString();
    }

    /**
     * Il segnaposto del valore di una colonna chiave nel confronto delle
     * pagine per chiave della scheda Dati ({@code "k" > ?}). Il
     * confronto deve seguire la stessa collation dell'{@code ORDER BY} sulla
     * colonna, altrimenti qualche riga si perde o si ripete tra una pagina e
     * l'altra. Lo standard è {@code ?}; un plugin il cui driver manda il
     * parametro con un tipo che cambia le regole del confronto lo converte qui.
     *
     * @param column la colonna della chiave
     * @return l'espressione con un solo {@code ?}
     */
    default String keyParameter(ColumnDef column) {
        return "?";
    }

    /** Adatta al driver gli operatori di un frammento di SQL senza segnaposto, prima di preparare la query. */
    default String escapeJdbcOperators(String sql) {
        return sql;
    }

    /**
     * {@code SELECT * FROM} la tabella, con filtro e ordinamento: la parte di
     * {@link #dataQuery} che non dipende dal dialetto del limite.
     */
    default String selectFrom(MetaNode table, String where, String orderBy) {
        StringBuilder sb = new StringBuilder("SELECT * FROM ").append(qualified(table));
        String w = stripKeyword(where, "WHERE");
        if (!w.isEmpty()) {
            sb.append("\nWHERE ").append(w);
        }
        String o = stripKeyword(orderBy, "ORDER BY");
        if (!o.isEmpty()) {
            sb.append("\nORDER BY ").append(o);
        }
        return sb.toString();
    }

    /** {@code SELECT COUNT(*)} sulla tabella, con lo stesso filtro di {@link #dataQuery}. */
    default String countQuery(MetaNode table, String where) {
        String w = stripKeyword(where, "WHERE");
        return "SELECT COUNT(*) FROM " + qualified(table) + (w.isEmpty() ? "" : "\nWHERE " + w);
    }

    /**
     * Le istruzioni che mostrano il piano di esecuzione di {@code sql}, da
     * eseguire in ordine sulla stessa connessione: l'ultima restituisce le
     * righe del piano. Lo standard è {@code EXPLAIN <sql>}.
     *
     * @param sql l'istruzione, senza il punto e virgola finale (se c'è si toglie)
     * @param analyze vero per eseguire davvero l'istruzione e misurarla, dove il
     *     dialetto lo permette; un plugin che non lo permette lo ignora e
     *     restituisce le stesse istruzioni del caso {@code false}
     */
    default List<String> explain(String sql, boolean analyze) {
        return List.of("EXPLAIN " + stripTerminator(sql));
    }

    /** La lettura strutturata dei piani; vuota dove basta il risultato di {@link #explain}. */
    default Optional<deer.client.db.plan.PlanReader> planReader() {
        return Optional.empty();
    }

    /** Vuoto se del motore non si sa stimare lo spazio di una tabella. */
    default java.util.Optional<deer.client.db.admin.SizeSource> sizeEstimates() {
        return java.util.Optional.empty();
    }

    /** Vuoto se il motore non raccoglie il piano insieme all'esecuzione. */
    default java.util.Optional<deer.client.db.plan.PlanCapture> planCapture() {
        return java.util.Optional.empty();
    }

    /** @return come si legge il piano di una query in esecuzione; vuoto se il motore non lo pubblica */
    default java.util.Optional<LivePlanSource> livePlan() {
        return java.util.Optional.empty();
    }

    /**
     * Le informazioni strutturate di una tabella: colonne, chiavi, indici,
     * commento. L'implementazione predefinita usa {@link DatabaseMetaData}.
     */
    default TableInfo tableInfo(Connection connection, MetaNode table) throws SQLException {
        return JdbcMetadata.tableInfo(connection, table, indexes(connection, table));
    }

    /**
     * Gli indici di una tabella, chiave primaria compresa se il database la
     * descrive come indice: quelli di {@link #tableInfo} e della cartella
     * «Indici» del navigator. L'implementazione predefinita usa
     * {@link DatabaseMetaData#getIndexInfo}.
     */
    default List<IndexDef> indexes(Connection connection, MetaNode table) throws SQLException {
        return JdbcMetadata.indexes(connection.getMetaData(), table);
    }

    /**
     * Le tabelle di uno schema con colonne e chiavi, senza indici, per il
     * diagramma ER e per chi confronta le tabelle: quelle di
     * {@link #schemaModelWithViews}, che un plugin ridefinisce se le legge a modo
     * suo.
     */
    default List<TableInfo> schemaModel(Connection connection, String catalog, String schema) throws SQLException {
        return JdbcMetadata.tablesOnly(schemaModelWithViews(connection, catalog, schema, names -> { }));
    }

    /**
     * Le tabelle di uno schema con colonne e chiavi, senza indici, e dopo le
     * viste, anche materializzate, con le sole colonne: ciò che una query può
     * leggere per nome. {@code onNames} riceve gli stessi oggetti del
     * risultato prima di colonne e chiavi, sul thread che legge, e non deve
     * fermarlo. Chi non sa darli prima non lo chiama.
     *
     * <p>L'implementazione predefinita legge le colonne con una sola chiamata
     * e le chiavi una tabella alla volta; un plugin il cui driver accetta una
     * tabella {@code null} lo dice con
     * {@link JdbcMetadata#schemaModelWithViews(Connection, String, String, boolean, java.util.function.Consumer)}.
     */
    default List<TableInfo> schemaModelWithViews(Connection connection, String catalog, String schema,
            java.util.function.Consumer<List<MetaNode>> onNames) throws SQLException {
        return JdbcMetadata.schemaModelWithViews(connection, catalog, schema, false, onNames);
    }

    /** Il modello per la mappa del database, con gli indici se il plugin li sa leggere in blocco. */
    default List<TableInfo> schemaModelForAnalysis(Connection connection, String catalog, String schema)
            throws SQLException {
        return schemaModel(connection, catalog, schema);
    }

    /**
     * Una colonna letta da {@code DatabaseMetaData.getColumns}, con dimensione e scala come le ha
     * {@link #tableInfo}. Un plugin la corregge se il suo driver le dà con un altro significato.
     */
    default ColumnDef driverColumn(ColumnDef column) {
        return column;
    }

    /**
     * Il tipo di una colonna come lo mostra il navigator, con la lunghezza e la
     * scala se il tipo le ha. Un plugin lo ridefinisce se il suo driver dà
     * dimensione e scala con un altro significato.
     */
    default String shownType(ColumnDef column) {
        return DdlWriter.shownType(column);
    }

    /**
     * Le tabelle di uno schema come servono al confronto con un altro: ciò che
     * il motore crea insieme a una colonna, come la sequenza di un contatore,
     * si descrive con {@link ColumnDef#generation()} e non con il suo nome,
     * che cambia da uno schema all'altro. Il predefinito le lascia come sono.
     *
     * @param tables le tabelle già lette, tutte dello stesso schema
     */
    default List<TableInfo> comparableTables(Connection connection, List<TableInfo> tables) throws SQLException {
        return tables;
    }

    /** Vero se il modello può conservare e riscrivere la generazione delle colonne lette da {@link #comparableTables}. */
    default boolean modelsColumnGeneration() {
        return false;
    }

    /**
     * Le tabelle come servono a chi poi ne cambia le colonne: con tutto ciò che una colonna riscritta deve
     * tenere. Il predefinito prende da {@link #comparableTables} le colonne calcolate, per esempio che una non è
     * salvata nella tabella, e lascia le altre come le mostra il driver. Lo ridefinisce un motore che cambia una
     * colonna riscrivendola intera.
     *
     * @param tables le tabelle già lette, tutte dello stesso schema
     */
    default List<TableInfo> editableTables(Connection connection, List<TableInfo> tables) throws SQLException {
        List<TableInfo> out = new ArrayList<>(tables);
        List<Integer> computed = java.util.stream.IntStream.range(0, tables.size())
                .filter(i -> tables.get(i).columns().stream().anyMatch(ColumnDef::generated)).boxed().toList();
        if (computed.isEmpty()) {
            return tables;
        }
        List<TableInfo> read = comparableTables(connection, computed.stream().map(tables::get).toList());
        for (int k = 0; k < read.size(); k++) {
            TableInfo t = out.get(computed.get(k));
            List<ColumnDef> columns = new ArrayList<>(t.columns());
            for (int i = 0; i < columns.size(); i++) {
                if (columns.get(i).generated()) {
                    columns.set(i, read.get(k).columns().get(i));
                }
            }
            out.set(computed.get(k), new TableInfo(t.table(), columns, t.primaryKey(), t.foreignKeys(), t.indexes(),
                    t.comment(), t.binaryTextOrder(), t.primaryKeyName()));
        }
        return List.copyOf(out);
    }

    /**
     * Le proprietà delle tabelle di uno schema che {@link TableInfo} non dice e che lo script di migrazione del
     * confronto non scrive, per esempio l'ereditarietà o le partizioni: per nome di tabella, in SQL del motore.
     * Due tabelle con proprietà diverse non sono uguali. Il predefinito non ne conosce.
     */
    default java.util.Map<String, String> unmigratedTraits(Connection connection, String catalog, String schema)
            throws SQLException {
        return java.util.Map.of();
    }

    /** Le viste che usano singole colonne delle tabelle dello schema, anche se la vista è in un altro schema. */
    default List<ViewColumnUsage> viewColumnUsage(Connection connection, String schema) throws SQLException {
        return List.of();
    }

    /**
     * Vero se {@link #columnDefinition} scrive la formula di questa colonna
     * calcolata ({@link ColumnDef#generated()}). Il predefinito non la sa
     * scrivere: chi genera uno script lo dice, invece di creare una colonna
     * normale in silenzio.
     */
    default boolean writesComputed(ColumnDef column) {
        return false;
    }

    /**
     * Vero se {@code ALTER TABLE} non porta {@code current} a {@code wanted}
     * e la colonna va tolta e rifatta, come per diventare calcolata.
     *
     * @param retyped i nomi delle colonne della tabella che cambiano tipo
     */
    default boolean recreatesColumn(ColumnDef current, ColumnDef wanted, java.util.Collection<String> retyped) {
        return false;
    }

    /**
     * Ciò che un {@code INSERT} vuole prima di {@code VALUES} per dare un
     * valore scelto a queste colonne, con lo spazio davanti; vuoto se niente.
     *
     * @param written le colonne che l'istruzione nomina, lette con {@link #comparableTables}
     */
    default String explicitValuesClause(List<ColumnDef> written) {
        return "";
    }

    /** Le colonne di questa tabella a cui il valore lo assegna il server, per l'SQL generato dalle righe. */
    default AssignedColumns assignedColumns(Connection connection, TableInfo table) throws SQLException {
        return AssignedColumns.NONE;
    }

    /** Il servizio di gestione del cloud che ospita il database, se il motore ne ha uno. */
    default java.util.Optional<deer.client.db.cloud.ServiceApi> serviceApi() {
        return java.util.Optional.empty();
    }

    /**
     * La query della storia delle esecuzioni nel database di un server dei rapporti, dalla più recente, con le
     * colonne dell'utente, della data, dell'esito; vuota se il motore non ne ospita.
     *
     * @param path solo le esecuzioni di questo rapporto, o vuoto per tutte
     */
    default java.util.Optional<String> reportHistorySql(String database, String path, boolean onlyFailed) {
        return java.util.Optional.empty();
    }

    /** Se il motore ha proprietà descrittive sugli oggetti, oltre ai commenti. */
    default boolean hasSchemaProperties() {
        return false;
    }

    /** Le proprietà di uno schema, con le istruzioni scritte per lo schema {@code as}. */
    default java.util.List<SchemaProperty> schemaProperties(Connection connection, String catalog, String schema,
            String as) throws SQLException {
        return java.util.List.of();
    }

    /** Il DDL senza le proprietà descrittive, per chi sceglie di escluderle. */
    default String ddlWithoutProperties(Connection connection, MetaNode node) throws SQLException {
        return ddl(connection, node);
    }

    /**
     * Il DDL di un oggetto del navigator. L'implementazione predefinita
     * scrive il {@code CREATE TABLE} da {@link #tableInfo} e il
     * {@code CREATE INDEX} di un indice; per gli altri oggetti restituisce un
     * commento SQL che dice che il DDL non è disponibile.
     */
    default String ddl(Connection connection, MetaNode node) throws SQLException {
        return switch (node.kind()) {
            case TABLE, SYSTEM_TABLE -> DdlWriter.createTable(tableInfo(connection, node), this);
            case INDEX -> {
                if (node.table() == null) {
                    yield DdlWriter.unavailable(node);
                }
                MetaNode table = new MetaNode(MetaKind.TABLE, node.table(), node.catalog(), node.schema(), null,
                        null, "", false);
                yield indexes(connection, table).stream()
                        .filter(i -> i.name().equals(node.name())).findFirst()
                        .map(i -> DdlWriter.createIndex(i, table, this) + "\n")
                        .orElseGet(() -> DdlWriter.unavailable(node));
            }
            default -> DdlWriter.unavailable(node);
        };
    }

    /**
     * Vero se il database non ha tipi data e ora veri e li tiene come testo,
     * come SQLite: i valori scritti dall'utente si controllano ma si passano
     * al driver come stringhe ISO.
     */
    default boolean storesTemporalAsText() {
        return false;
    }

    /**
     * Vero se {@link java.sql.ResultSet#getString} dà date e ore come le scrive
     * il server, e il server rilegge lo stesso testo. Serve dove gli oggetti
     * {@code java.sql} perdono qualcosa: i microsecondi di un'ora, l'era di una
     * data avanti Cristo, {@code infinity}. I valori comuni hanno
     * comunque il testo di sempre.
     */
    default boolean exactTemporalText() {
        return false;
    }

    /**
     * Legge prima della conversione JDBC una data che il driver cambierebbe o rifiuterebbe.
     * Restituisce il testo del server, oppure {@code null} per proseguire con la lettura ordinaria.
     */
    default String readSpecialTemporal(ResultSet rs, int column, int jdbcType) throws SQLException {
        return null;
    }

    /**
     * Vero se date e ore del server possono avere più dei nove decimali di {@code java.time}:
     * {@link java.sql.ResultSet#getString} li dà tutti, gli altri oggetti del driver li arrotondano, e un testo
     * passato con il tipo della colonna li riscrive.
     */
    default boolean temporalsBeyondNanos() {
        return false;
    }

    /**
     * L'istante di una cella, dove il driver ne sbaglia lo scostamento vicino a un cambio d'ora. Si chiama per ogni istante letto.
     *
     * @param rs il risultato, sulla riga da leggere
     * @param column la colonna, da 1
     * @param value il valore che dà il driver
     * @return il valore giusto; per come è scritto qui, quello del driver
     * @throws SQLException se la lettura non riesce
     */
    default java.time.OffsetDateTime exactInstant(java.sql.ResultSet rs, int column, java.time.OffsetDateTime value)
            throws SQLException {
        return value;
    }

    /**
     * I decimali di secondo a cui troncare un valore perché la colonna lo tenga senza arrotondarlo; -1 se
     * tiene solo i minuti. Da ridefinire dove una scala zero vuol dire nessun decimale, e non «non dichiarata».
     *
     * @param column una colonna di data e ora, letta dal catalogo
     */
    default int fractionDigits(ColumnDef column) {
        // «2026-01-31 10:11:12» è lungo diciannove caratteri: non c'è posto per i decimali.
        boolean seconds = column.jdbcType() == java.sql.Types.TIMESTAMP && column.size() > 0 && column.size() <= 19;
        return seconds ? ExactValues.fractionDigits(column, 0) : ExactValues.fractionDigits(column);
    }

    /**
     * Il testo con cui il server scrive e rilegge una data che gli oggetti
     * {@code java.sql} o il driver cambierebbero, dove
     * {@link java.sql.ResultSet#getString} non lo dà ({@link #exactTemporalText}):
     * un anno avanti Cristo, un valore infinito. Si chiama per ogni data letta.
     *
     * @param value il valore {@code java.time} del driver
     * @return {@code null}, il predefinito, per una data che si legge e si scrive come le altre
     */
    default String serverTemporal(java.time.temporal.Temporal value) {
        return null;
    }

    /**
     * Il testo da passare al server per una di quelle date scritta dall'utente,
     * da un file o da un altro database: {@link #serverTemporal(java.time.temporal.Temporal)} al contrario.
     *
     * @param text il testo, senza spazi intorno
     * @param jdbcType il tipo {@link java.sql.Types} della colonna
     * @return {@code null}, il predefinito, se il testo si legge come una data comune o non è valido
     */
    default String serverTemporal(String text, int jdbcType) {
        return null;
    }

    /**
     * Vero se di un valore dato dal driver si legge il testo del server ({@link java.sql.ResultSet#getString}):
     * serve dove quello Java perde qualcosa, come le virgolette dentro una lista. Si chiama per ogni
     * valore di un tipo senza una lettura propria.
     *
     * @param value il valore dato dal driver, mai {@code null}
     */
    default boolean readsAsText(Object value) {
        return false;
    }

    /**
     * Il testo di un valore composto che il driver dà come oggetto Java e di cui nemmeno
     * {@link java.sql.ResultSet#getString} dà il contenuto, come una tupla di ClickHouse. Si chiama per ogni
     * valore di un tipo senza una lettura propria.
     *
     * @param value il valore dato dal driver, mai {@code null}
     * @return {@code null}, il predefinito, se il valore si legge come gli altri
     */
    default String composedText(Object value) {
        return null;
    }

    /**
     * Il testo di un array JDBC nel formato che il motore rilegge.
     *
     * @param column l'indice JDBC della colonna, a partire da uno
     * @return {@code null} per usare la lettura comune
     */
    default String arrayText(ResultSet row, int column, Array value) throws SQLException {
        return null;
    }

    /**
     * Come {@link #readsAsText(Object)}, per i tipi che si distinguono solo dai metadati del risultato:
     * uno stesso tipo Java può contenere dati binari o un documento di testo.
     *
     * @param row il risultato sulla riga corrente
     * @param column l'indice JDBC della colonna, a partire da uno
     * @param value il valore dato dal driver, mai {@code null}
     */
    default boolean readsAsText(ResultSet row, int column, Object value) throws SQLException {
        return readsAsText(value);
    }

    /** Legge un valore JDBC, eventualmente correggendolo, e lascia valido {@link ResultSet#wasNull()}. */
    default Object readObject(ResultSet row, int column) throws SQLException {
        return row.getObject(column);
    }

    /**
     * Il testo da passare al driver così com'è, senza dichiararne il tipo, perché sia il server a leggerlo nel
     * tipo della colonna: serve dove il driver rifiuta {@link java.sql.Types#OTHER}.
     *
     * @param value il valore della griglia, di un file o di un altro database, mai {@code null}
     * @param column la colonna a cui è destinato
     * @return {@code null}, il predefinito, se il valore si passa come gli altri
     * @throws ExplainedArgumentException se dal testo il server ricaverebbe un altro valore, senza un errore
     */
    default String serverText(Object value, ColumnDef column) {
        return null;
    }

    /**
     * Il parametro per un testo diretto a una colonna che dal testo ricaverebbe un altro valore, senza un errore:
     * per il JSON di H2 una stringa è una stringa JSON, non il documento che contiene.
     *
     * @param text il valore della griglia, di un file o di un altro database, mai {@code null}
     * @param column la colonna a cui è destinato
     * @return {@code null}, il predefinito, se il testo si passa come gli altri
     */
    default ServerParameter textParameter(String text, ColumnDef column) {
        return null;
    }

    /** Il valore JDBC di un decimale durante la copia. Il predefinito conserva la scala. */
    default Number importDecimal(BigDecimal value, ColumnDef column) {
        return value;
    }

    /**
     * Un'espressione SQL del motore per scrivere un valore con INSERT o UPDATE.
     * Il predefinito restituisce {@code null} e usa il parametro JDBC.
     */
    default String writeValueExpression(Object value, ColumnDef column) {
        return null;
    }

    /**
     * Vero se {@code TIME} è una durata, anche negativa e oltre le 24 ore, come in MySQL: gli oggetti Java la
     * ridurrebbero a un'ora del giorno, quindi si legge e si scrive con il testo del server.
     */
    default boolean timeIsDuration() {
        return false;
    }

    /**
     * Vero se un booleano è un intero piccolo, come {@code TINYINT(1)} in MySQL: il driver dà {@code true} anche
     * per 2 e per -1, quindi si legge l'intero.
     */
    default boolean booleanIsInteger() {
        return false;
    }

    /**
     * Il nome e la versione del server, come {@code PostgreSQL 17.2}, per la prova della connessione. Da
     * ridefinire quando i metadati JDBC parlano di un altro database, di cui il server imita il protocollo.
     */
    default String serverVersion(Connection connection) throws SQLException {
        var md = connection.getMetaData();
        return md.getDatabaseProductName() + " " + md.getDatabaseProductVersion();
    }

    /** Falso se il database scrive {@code NULL}, senza dirlo, al posto di un {@code NaN}. */
    default boolean storesNaN() {
        return true;
    }

    /** Vero se il tipo è di ogni valore e non della colonna, che può tenere insieme numeri, testi e binari. */
    default boolean typesValues() {
        return false;
    }

    /** Vero se il database tiene come {@code NULL} un testo o un binario vuoto passato come parametro. */
    default boolean emptyIsNull() {
        return false;
    }

    /**
     * Falso se il database, senza dare un errore, scriverebbe nella colonna un valore diverso: cifre decimali
     * in meno, frazioni di secondo in meno, un intero che diventa un booleano. Chi copia in una tabella appena
     * creata si ferma prima di confermarla. Un valore troppo grande lo rifiuta già il database.
     *
     * @param column la colonna di destinazione, letta dal catalogo
     */
    default boolean keepsValue(ColumnDef column, Object value) {
        return ExactValues.kept(column, value, Integer.MAX_VALUE, booleanIsInteger());
    }

    /**
     * Vero se il database dà un valore suo a una colonna che un
     * {@code INSERT} non nomina, perché è automatica (seriale, identità) o
     * calcolata: la griglia non chiede di scriverla in una riga nuova.
     */
    default boolean filledByDatabase(TableInfo table, ColumnDef column) {
        return column.autoIncrement() || column.generated();
    }

    /** Falso se le chiavi dichiarate dal motore non garantiscono l'unicità della riga. */
    default boolean enforcesRowKeys() {
        return true;
    }

    /**
     * Vero se tra i {@code VALUES} di un {@code INSERT} si può scrivere
     * {@code DEFAULT} per qualunque colonna. Se no, la colonna si toglie
     * dall'istruzione: il database le dà lo stesso valore.
     */
    default boolean acceptsDefaultInValues() {
        return true;
    }

    /** Vero se un {@code UPDATE} può assegnare {@code DEFAULT} a una colonna. */
    default boolean acceptsDefaultInUpdate() {
        return true;
    }

    /**
     * I nomi dei tipi delle colonne di un risultato, letti senza chiedere
     * altro al server. Lo implementa il plugin di un driver che, per dire il
     * nome completo del tipo o la tabella d'origine di una colonna
     * ({@code ResultSetMetaData.getColumnTypeName}, {@code getTableName}), fa
     * una query al catalogo: così chi esegue può mostrare la prima pagina
     * subito e chiedere il resto dopo ({@link ExecutionResult.Rows#fullColumns()}).
     * I nomi possono essere meno precisi di quelli completi (il tipo di base
     * al posto di uno pseudo-tipo), mai di un altro tipo.
     *
     * @param rs il risultato appena aperto, prima di leggerne le righe
     * @return un nome per colonna, nell'ordine del risultato; vuoto se i
     *     metadati del driver non costano un viaggio al server, o se qui non
     *     si riesce a leggerli altrimenti
     */
    default Optional<List<String>> quickTypeNames(java.sql.ResultSet rs) throws SQLException {
        return Optional.empty();
    }

    /**
     * Il tipo {@link java.sql.Types} standard per un codice proprietario del driver. Serve a leggere i valori e
     * a convertire il testo delle celle prima di scriverli.
     *
     * @param driverType il tipo che dice il driver
     */
    default int standardType(int driverType) {
        return driverType;
    }

    /** Toglie spazi e punti e virgola finali da un'istruzione. */
    static String stripTerminator(String sql) {
        String s = sql == null ? "" : sql.strip();
        while (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1).strip();
        }
        return s;
    }

    /** Toglie spazi e una parola chiave iniziale, se l'utente l'ha scritta. */
    static String stripKeyword(String text, String keyword) {
        String s = text == null ? "" : text.strip();
        String upper = s.toUpperCase(Locale.ROOT);
        if (upper.startsWith(keyword) && (s.length() == keyword.length()
                || Character.isWhitespace(s.charAt(keyword.length())))) {
            s = s.substring(keyword.length()).strip();
        }
        return s;
    }

    default String qualified(MetaNode node) {
        String name = quoteIdentifier(node.name());
        return node.schema() == null || node.schema().isEmpty() ? name : quoteIdentifier(node.schema()) + "." + name;
    }

    /** Vero se una chiave esterna può nominare lo schema della tabella puntata: {@code REFERENCES s.t}. */
    default boolean qualifiesReferences() {
        return true;
    }

    /** Falso se una chiave esterna si dichiara solo nel {@code CREATE TABLE}: {@code ALTER TABLE} non la aggiunge. */
    default boolean altersForeignKeys() {
        return true;
    }

    /** Il confronto tra le due colonne già qualificate e quotate di una chiave esterna. */
    default String foreignKeyComparison(String parentColumn, String childColumn) {
        return parentColumn + " = " + childColumn;
    }

    /** Vero se {@code DROP TABLE} può applicare alle tabelle collegate le azioni {@code ON DELETE}. */
    default boolean dropTableAppliesDeleteActions() {
        return false;
    }

    /**
     * Vero se una colonna della chiave primaria può non essere obbligatoria: lo è solo se {@code NOT NULL} è
     * scritto, e chi copia la struttura non lo deve aggiungere.
     */
    default boolean nullablePrimaryKeys() {
        return false;
    }

    /**
     * Vero se {@code CREATE TABLE} non controlla la tabella nominata in {@code REFERENCES}: può non esserci ancora,
     * o non avere una chiave su quelle colonne.
     */
    default boolean referencesMissingTables() {
        return false;
    }

    /**
     * L'istruzione che rende {@code schema} lo schema predefinito della
     * sessione, quello degli oggetti nominati senza schema: per esempio
     * {@code SET search_path TO} per PostgreSQL. Per i motori che partono dai
     * cataloghi ({@link #usesCatalogs()}) il nome può essere un catalogo.
     *
     * @param schema il nome dello schema, come lo restituisce il database
     * @return l'istruzione, vuota se il motore non permette di cambiarlo
     */
    default Optional<String> setSchemaSql(String schema) {
        return Optional.empty();
    }

    /** Le impostazioni di sessione che si possono cambiare per scheda; vuoto se il motore non ne dichiara. */
    default java.util.List<SessionSetting> sessionSettings() {
        return java.util.List.of();
    }

    /**
     * Dopo una {@code USE} riuscita, quella di {@link #setSchemaSql} o una scritta dall'utente: serve ai driver
     * che la tengono solo per l'istruzione che l'ha eseguita. Senza, le istruzioni dopo lavorerebbero sul
     * database di prima mentre l'interfaccia mostra quello scelto.
     *
     * @param database il nome scelto, senza virgolette
     */
    default void databaseUsed(Connection connection, String database) throws SQLException {}

    /**
     * Lo schema (o il catalogo, per i motori senza schemi) in cui la sessione
     * cerca adesso gli oggetti nominati senza schema.
     *
     * @return vuoto se il motore non ne ha, o se la sessione non ne ha uno
     */
    default Optional<String> currentSchema(Connection connection) throws SQLException {
        String current = usesSchemas() ? connection.getSchema() : usesCatalogs() ? connection.getCatalog() : null;
        return Optional.ofNullable(current).filter(s -> !s.isEmpty());
    }

    /**
     * L'istruzione che, su una connessione nuova, rimette lo schema che questa
     * ha adesso: serve alla riconnessione.
     */
    default Optional<String> restoreSchemaSql(Connection connection) throws SQLException {
        Optional<String> current = currentSchema(connection);
        return current.isPresent() ? setSchemaSql(current.get()) : Optional.empty();
    }

    /** Ciò che della sessione si tiene sempre in vista, come l'edizione di Oracle; vuoto se il motore non ne ha. */
    default Optional<String> sessionLabel(Connection connection) throws SQLException {
        return Optional.empty();
    }

    /** Vero se l'istruzione compila un oggetto che potrebbe nascere come copia nell'edizione corrente. */
    default boolean compiles(String sql) {
        return false;
    }

    /** Il nome dell'oggetto e l'edizione da cui è ereditato, se compilarlo ne crea una copia. */
    default Optional<List<String>> copyOnCompile(Connection connection, String sql) throws SQLException {
        return Optional.empty();
    }

    /** Come il motore legge un nome scritto in una query. Il predefinito non lo presume. */
    default deer.client.sql.IdentifierCase identifierCase() {
        return deer.client.sql.IdentifierCase.UNKNOWN;
    }

    /** Vero se due colonne i cui nomi differiscono solo per le maiuscole possono stare nella stessa tabella. */
    default boolean namesDifferByCase() {
        return switch (identifierCase()) {
            case LOWER, UPPER, EXACT -> true;
            case PRESERVED, UNKNOWN -> false;
        };
    }

    /**
     * La tabella che questa sessione legge con {@code source}, con lo schema e
     * il catalogo che userebbe adesso. Si chiama sul thread della sessione,
     * insieme alla lettura. Vuoto se non lo si sa di certo: il risultato resta
     * in sola lettura.
     *
     * @param running riceve ogni istruzione prima che parta: può aspettare un blocco sul server, e così si
     *     può annullare
     */
    default Optional<TableOrigin> locateTable(Connection connection, deer.client.sql.SingleTableSelect source,
            java.util.function.Consumer<java.sql.Statement> running) throws SQLException {
        String current = source.catalog() != null || usesCatalogs() ? connection.getCatalog() : null;
        // Un altro catalogo: l'istruzione che salva non lo scriverebbe.
        if (source.catalog() != null && !source.catalog().equalsIgnoreCase(current)) {
            return Optional.empty();
        }
        String catalog = usesCatalogs() && current != null && !current.isEmpty() ? current : null;
        if (!usesSchemas()) {
            if (!usesCatalogs()) {
                return Optional.of(TableOrigin.of(null, source.schema(), source.schemaQuoted(), source));
            }
            String database = source.schema() != null ? source.schema() : currentSchema(connection).orElse(null);
            return Optional.ofNullable(database).map(d -> TableOrigin.of(d, null, false, source));
        }
        if (source.schema() != null) {
            return Optional.of(TableOrigin.of(catalog, source.schema(), source.schemaQuoted(), source));
        }
        return currentSchema(connection).map(s -> TableOrigin.of(catalog, s, true, source));
    }

    /** Impostazioni di sessione all'apertura, per esempio il formato delle date. */
    default void onConnect(Connection connection, ConnectionProfile profile) throws SQLException {}

    /**
     * Il testo di un'istruzione come il server lo vuole ricevere. Chi divide uno
     * script toglie il terminatore, ma qualche istruzione senza non è valida:
     * qui il plugin lo rimette. Il predefinito non cambia niente.
     *
     * @param sql l'istruzione, con o senza terminatore
     * @return il testo da mandare al server
     */
    default String serverText(String sql) {
        return sql;
    }

    /**
     * Le istruzioni da eseguire dopo il piano di esecuzione, sulla stessa
     * connessione e anche se il piano è fallito, per rimettere la sessione
     * com'era: per esempio {@code SET SHOWPLAN_ALL OFF} dopo un
     * {@code SET SHOWPLAN_ALL ON} restituito da {@link #explain}. Il
     * predefinito non ne ha.
     *
     * @param analyze lo stesso valore passato a {@link #explain}
     */
    default List<String> explainCleanup(boolean analyze) {
        return List.of();
    }

    /** Vero se il server sa controllare la sintassi di uno script senza eseguirlo. */
    default boolean checksSyntax() {
        return false;
    }

    /**
     * La parola dello script che spegnerebbe il controllo senza esecuzione: con
     * una di queste lo script non si invia.
     */
    default Optional<String> syntaxCheckBlocker(String script) {
        return Optional.empty();
    }

    /**
     * Gli errori di sintassi dello script, senza eseguire nulla. La connessione
     * resta con il controllo acceso: chi chiama la chiude, comunque vada.
     *
     * @param connection una connessione a parte, mai quella dell'editor
     * @param script lo script intero
     */
    default List<SyntaxProblem> checkSyntax(Connection connection, String script) throws SQLException {
        throw new java.sql.SQLFeatureNotSupportedException();
    }

    /**
     * Vero se {@link java.sql.PreparedStatement#getMetaData()} dice le colonne
     * di una query senza eseguirla. Il predefinito è falso: ci sono driver che
     * per rispondere la eseguono, e chi chiede si affida a questa risposta.
     */
    default boolean describesWithoutRunning() {
        return false;
    }

    /**
     * CPU e letture della sessione di questa connessione, da quando è aperta; vuoto se il motore non le dà o se
     * all'utente manca il permesso. Si chiede prima e dopo una query per sapere quanto è costata.
     */
    default Optional<SessionWork> sessionWork(java.sql.Connection connection) {
        return Optional.empty();
    }

    // ---------------------------------------------------------------------
    // Esecuzione: output del server, stime e prove

    /**
     * Accende sulla connessione la raccolta dell'output del server, se il
     * motore la vuole accesa a mano. Si chiama una volta per connessione,
     * prima della prima istruzione eseguita con l'output del server attivo.
     * Il predefinito non fa nulla.
     *
     * @param connection la connessione principale della sessione
     * @throws SQLException se il database rifiuta
     */
    default void enableServerOutput(Connection connection) throws SQLException {}

    /**
     * I messaggi che il server ha mandato durante l'ultima istruzione:
     * output delle procedure, notifiche e avvisi. Si chiama subito dopo
     * l'esecuzione, con lo statement ancora aperto, e solo quando l'editor
     * ha l'output del server attivo. Il predefinito non ne ha.
     *
     * @param connection la connessione principale
     * @param statement lo statement appena eseguito
     * @return i messaggi, in ordine; vuoto se non ce ne sono
     * @throws SQLException se la lettura non riesce
     */
    default List<ServerMessage> serverOutput(Connection connection, java.sql.Statement statement)
            throws SQLException {
        return List.of();
    }

    /**
     * Dettagli degli avvisi di un DDL, se si devono leggere a parte dopo l'esecuzione.
     * Arrivano nel risultato anche quando la raccolta dell'output del server è spenta.
     *
     * @param connection la connessione principale
     * @param sql il DDL appena eseguito
     * @param first il primo avviso dello statement
     * @return i dettagli, in ordine
     */
    default List<ServerMessage> additionalWarnings(Connection connection, String sql, SQLWarning first)
            throws SQLException {
        return List.of();
    }

    /**
     * Vero se il driver legge i valori di questo tipo dalla connessione solo quando li si chiede: un'altra istruzione
     * eseguita prima li perderebbe. {@link #serverOutput} aspetta allora le righe.
     *
     * @param jdbcType il tipo {@link java.sql.Types} della colonna, come lo dice il driver
     */
    default boolean streamsColumn(int jdbcType) {
        return false;
    }

    /**
     * Quante righe toccherebbe un {@code UPDATE}, {@code DELETE} o
     * {@code MERGE}, secondo il piano del database, senza eseguirlo. Si
     * chiama su una connessione a parte. Il predefinito non sa stimare.
     *
     * @param connection una connessione della sessione, non quella dell'editor
     * @param sql l'istruzione
     * @return la stima, vuota se il database non la dà
     * @throws SQLException se il piano non si legge
     */
    default java.util.OptionalLong estimateAffectedRows(Connection connection, String sql) throws SQLException {
        return java.util.OptionalLong.empty();
    }

    /**
     * Le righe di una tabella secondo le statistiche del database, senza
     * contarle. Si chiama su una connessione a parte. Il predefinito non sa
     * stimare.
     *
     * @param connection una connessione della sessione, non quella dell'editor
     * @param table la tabella
     * @return la stima, vuota se il database non la dà
     * @throws SQLException se le statistiche non si leggono
     */
    default java.util.OptionalLong estimateTableRows(Connection connection, MetaNode table) throws SQLException {
        return java.util.OptionalLong.empty();
    }

    /** Le regole dei blocchi dei DDL; vuote se per questo motore non ce ne sono di provate. */
    default java.util.List<deer.client.db.lock.LockRule> lockRules() {
        return java.util.List.of();
    }

    /** La versione maggiore del server, per scegliere la regola. */
    default int majorVersion(Connection connection) throws SQLException {
        return connection.getMetaData().getDatabaseMajorVersion();
    }

    /**
     * Dimensione, righe e sessioni di una tabella. Su una connessione a parte.
     *
     * @param object il nome come è scritto nell'istruzione
     * @param index vero se il nome è di un indice
     */
    default deer.client.db.lock.TableState tableState(Connection connection, String object, boolean index)
            throws SQLException {
        return deer.client.db.lock.TableState.UNKNOWN;
    }

    /** L'istruzione che limita l'attesa di un blocco, se il motore ne ha una. */
    default java.util.Optional<String> lockTimeoutStatement(int seconds) {
        return java.util.Optional.empty();
    }

    /**
     * La lettura che blocca le righe lette fino alla fine della transazione, dove il motore lo permette.
     *
     * @param select la lettura di una tabella sola
     * @return la lettura con il blocco; la stessa, se il motore non ne ha
     */
    default String lockedQuery(String select) {
        return select;
    }

    /**
     * La stessa lettura limitata a {@code limit} righe, nella sintassi del
     * dialetto. Il predefinito aggiunge {@code LIMIT n}.
     *
     * @param select la lettura, senza limite; il punto e virgola finale si toglie
     * @param limit le righe massime, almeno 1
     * @return la lettura con il limite
     */
    default String limitQuery(String select, int limit) {
        return stripTerminator(select) + "\nLIMIT " + Math.max(1, limit);
    }

    /**
     * Vero se le istruzioni che cambiano lo schema stanno nella transazione e
     * si annullano con il rollback. Dove un {@code CREATE} o un {@code DROP}
     * confermano da soli la transazione, una prova senza salvare con
     * istruzioni di schema si rifiuta. Il predefinito è prudente: falso.
     *
     * @return vero se il DDL è transazionale
     */
    default boolean transactionalDdl() {
        return false;
    }

    /**
     * Vero se il server conferma da solo la transazione aperta quando riceve questa istruzione di schema, anche se
     * poi l'istruzione fallisce: chi ha modifiche in sospeso va avvertito prima. Un motore che risponde vero
     * dice anche com'è andata, con {@link #uncommittedChanges}.
     *
     * @param sql un'istruzione che cambia lo schema, in maiuscolo e senza commenti
     * @return falso per predefinito
     */
    default boolean ddlCommits(String sql) {
        return false;
    }

    /** Vero se la modalità smart può verificare con {@link #uncommittedChanges} se una query ha scritto. */
    default boolean checksQueryChanges() {
        return false;
    }

    /**
     * Vero se la transazione della connessione può avere modifiche che il server non ha ancora confermato.
     * La sessione lo chiede dopo un'istruzione che può averle confermate da sola o una query in modalità smart.
     *
     * @return vuoto se il motore non lo dice, come per predefinito
     */
    default Optional<Boolean> uncommittedChanges(Connection connection) throws SQLException {
        return Optional.empty();
    }

    /**
     * Quante righe la connessione ha scritto da quando è aperta, per i motori in cui un'istruzione fallita può
     * lasciare le righe scritte prima dell'errore: se dopo l'errore il numero è cresciuto, ci sono. La
     * sessione lo chiede prima di ogni modifica, quindi non deve fare viaggi.
     *
     * @return vuoto se un'istruzione fallita non lascia niente o non si sa, come per predefinito
     */
    default java.util.OptionalLong changeCount(Connection connection) throws SQLException {
        return java.util.OptionalLong.empty();
    }

    /** Il conteggio delle righe di una singola istruzione già eseguita, senza righe di risultato. */
    default long statementUpdateCount(Statement statement, String sql) throws SQLException {
        return statement.getLargeUpdateCount();
    }

    /**
     * Vero se la transazione manuale può contenere scritture di una query, per
     * esempio di una funzione chiamata da una SELECT. Si chiede quando la
     * sessione non ha ancora registrato modifiche.
     */
    default boolean queryMayHaveWritten(Connection connection) throws SQLException {
        return false;
    }

    /**
     * Vero se query d'avvio che cambiano solo righe (INSERT, UPDATE, DELETE,
     * MERGE) si possono eseguire in una transazione, confermata solo quando la
     * sessione è accettata: annullare l'apertura non lascia così modifiche. Il
     * predefinito è prudente: falso.
     *
     * @return vero se il motore e il driver lo permettono
     */
    default boolean startupDmlInTransaction() {
        return false;
    }

    /**
     * Vero se senza conferma quella transazione non lascia modifiche. Falso dove
     * alcune tabelle non sono transazionali: l'utente è avvisato di controllare.
     *
     * @return vero se il rollback annulla tutto
     */
    default boolean startupRollbackIsCertain() {
        return true;
    }

    /**
     * Vero se il server ha rifiutato una query d'avvio solo perché era in quella
     * transazione, e da sola la accetterebbe: le query si annullano e si
     * ripetono, ognuna confermata da sé.
     *
     * @param error l'errore del server
     * @return vero se conviene ripeterle fuori dalla transazione
     */
    default boolean startupRefusedInTransaction(SQLException error) {
        return false;
    }

    /**
     * Vero se la cartella delle procedure e la ricerca devono elencare anche
     * le funzioni di {@link DatabaseMetaData#getFunctions}. Un plugin il cui
     * driver vi mette le funzioni interne del motore (centinaia) risponde
     * falso e, se serve, elenca le funzioni dell'utente con una
     * {@link ObjectFolder}.
     */
    default boolean listsMetadataFunctions() {
        return true;
    }

    /** Le firme delle funzioni di uno schema, per {@code SPECIFIC_NAME} di {@link DatabaseMetaData#getFunctions}. */
    default Map<String, String> functionSignatures(Connection connection, String schema) throws SQLException {
        return Map.of();
    }

    /**
     * Il nome vero di una routine, da quello che dà il driver. Serve dove il driver aggiunge qualcosa al
     * nome, o mette le funzioni tra le procedure e viceversa.
     *
     * @param kind {@link MetaKind#PROCEDURE} per un nome di {@link DatabaseMetaData#getProcedures},
     *     {@link MetaKind#FUNCTION} per uno di {@link DatabaseMetaData#getFunctions}
     * @param driverName il nome dato dal driver
     * @return il nome, o vuoto se la routine non è di quel tipo e non va elencata lì
     */
    default Optional<String> routineName(MetaKind kind, String driverName) {
        return Optional.ofNullable(driverName);
    }

    /** Procedure e funzioni eseguibili dal modulo; vuoto se il motore non le ha o non sono gestite. */
    default Optional<Routines> routines() {
        return Optional.empty();
    }

    // ---------------------------------------------------------------------
    // Monitor delle sessioni

    /**
     * La query che elenca le sessioni attive del server, se il database le
     * espone. Le colonne sono sette, in quest'ordine e con qualunque nome:
     * identificatore (testo, da passare a {@link #cancelSessionSql} e
     * {@link #terminateSessionSql}), utente, database o schema, stato,
     * istruzione in corso, inizio (della sessione o dell'istruzione) e attesa
     * (evento o lock che la ferma, vuoto se non aspetta).
     *
     * @return la query, vuota se il database non ha sessioni da mostrare
     */
    default Optional<String> sessionsQuery() {
        return Optional.empty();
    }

    /** Consumi, piani, blocchi e query costose, dove il motore li rende noti. */
    default Optional<ServerActivity> serverActivity() {
        return Optional.empty();
    }

    /**
     * L'istruzione che interrompe l'istruzione in corso di una sessione,
     * lasciandola aperta.
     *
     * @param id identificatore della sessione, dalla prima colonna di {@link #sessionsQuery()}
     * @return l'istruzione, vuota se il database non sa interrompere senza chiudere
     * @throws IllegalArgumentException se l'identificatore non ha la forma attesa
     */
    default Optional<String> cancelSessionSql(String id) {
        return Optional.empty();
    }

    /**
     * L'istruzione che chiude una sessione, annullando la sua transazione.
     *
     * @param id identificatore della sessione, dalla prima colonna di {@link #sessionsQuery()}
     * @return l'istruzione, vuota se il database non lo permette
     * @throws IllegalArgumentException se l'identificatore non ha la forma attesa
     */
    default Optional<String> terminateSessionSql(String id) {
        return Optional.empty();
    }

    /**
     * La query che dice l'identificatore della sessione su cui gira, nella forma di {@link #sessionsQuery()}.
     *
     * @return la query, vuota se il motore non sa dire le attese
     */
    default Optional<String> sessionIdQuery() {
        return Optional.empty();
    }

    /**
     * Le attese in corso nel server, una riga per coppia: chi aspetta, chi blocca, utente, programma e
     * ultima istruzione di chi blocca, secondi dall'inizio della sua transazione (NULL se non si sa).
     *
     * @return la query, vuota se il motore non le dice
     */
    default Optional<String> waitsQuery() {
        return Optional.empty();
    }

    /**
     * L'avanzamento dichiarato dal server per l'istruzione in corso di una sessione: una riga con la
     * percentuale, nessuna riga se il server non la conosce.
     *
     * @param id identificatore della sessione, da {@link #sessionIdQuery()}
     * @return la query, vuota se il motore non dà percentuali
     */
    default Optional<String> progressQuery(String id) {
        return Optional.empty();
    }

    /**
     * Controlla che l'identificatore di una sessione sia un numero intero
     * non negativo, perché finisce dentro un'istruzione SQL.
     *
     * @return l'identificatore senza spazi
     * @throws IllegalArgumentException se non è un numero
     */
    static String numericSessionId(String id) {
        String s = id == null ? "" : id.strip();
        if (!s.matches("[0-9]{1,19}")) {
            throw new ExplainedArgumentException(Explanation.of(DbProblem.BAD_SESSION_ID, id));
        }
        return s;
    }

    // ---------------------------------------------------------------------
    // Tipi e DDL per il progettista di tabelle e il confronto di schemi

    /**
     * I tipi di colonna da proporre in un editor di struttura, nella sintassi
     * del dialetto e con una dimensione d'esempio dove il tipo la vuole. Il
     * predefinito elenca i tipi dello standard SQL.
     */
    default List<String> commonTypes() {
        return List.of("INTEGER", "BIGINT", "SMALLINT", "DECIMAL(10,2)", "REAL", "DOUBLE PRECISION", "BOOLEAN",
                "CHAR(10)", "VARCHAR(255)", "DATE", "TIME", "TIMESTAMP");
    }

    /** I tipi che esistono solo da una certa versione del server, da aggiungere a quelli proposti. */
    default List<String> versionTypes(int majorVersion) {
        return List.of();
    }

    /**
     * La definizione di una colonna in un {@code CREATE TABLE} o in un
     * {@code ADD COLUMN}: nome tra virgolette, tipo, {@code DEFAULT} e
     * {@code NOT NULL}.
     */
    default String columnDefinition(ColumnDef column) {
        return DdlWriter.columnDefinition(column, this);
    }

    /**
     * Vero se le istruzioni di questo dialetto fanno generare al database il valore della colonna, o smettere di
     * farlo, come dice {@link ColumnDef#autoIncrement()} di {@code wanted}. Chi disegna una tabella lo chiede
     * prima di applicare: senza, la richiesta si perderebbe in silenzio. Il predefinito riconosce solo un
     * tipo che porta con sé la generazione, come {@code SERIAL} o {@code INT IDENTITY}.
     *
     * @param current la colonna com'è, o {@code null} se si crea con la tabella o si aggiunge
     * @param onlyKey vero se la colonna è da sola la chiave primaria di una tabella nuova
     */
    default boolean writesAutoIncrement(ColumnDef current, ColumnDef wanted, boolean onlyKey) {
        String type = wanted.typeName().toUpperCase(java.util.Locale.ROOT);
        return current == null && (type.contains("SERIAL") || type.contains("IDENTITY"));
    }

    /**
     * Il {@code CREATE TABLE} di una tabella, con indici e commenti. Il
     * predefinito usa {@link DdlWriter#createTable}; un dialetto senza
     * {@code COMMENT ON} lo toglie.
     */
    default String createTableSql(TableInfo table) {
        return DdlWriter.createTable(table, this);
    }

    /**
     * Ciò che di questa tabella il motore non sa rappresentare, come chiavi, indici e valori predefiniti: un
     * {@link TableLimit} per ogni parte. {@link #createTableSql} lo lascia fuori e lo dice in un commento, e chi
     * propone di eseguire lo script lo mostra prima, perché senza un vincolo la tabella accetta altri dati.
     *
     * @return vuoto se il motore rappresenta tutto
     */
    default List<Explanation> unsupportedIn(TableInfo table) {
        return List.of();
    }

    /**
     * Ciò che di questa tabella il motore rifiuta: {@link #createTableSql} lo scrive com'è, e l'istruzione
     * fallirebbe. A differenza di {@link #unsupportedIn} non si lascia fuori, perché cambierebbe ciò che la tabella
     * impone: chi esegue uno script di più tabelle si ferma prima della prima, invece di lasciarlo a metà.
     *
     * @return vuoto se il motore accetta tutto
     */
    default List<Explanation> rejectedIn(TableInfo table) {
        return List.of();
    }

    /**
     * Ciò che il motore non decide da sé quando crea una tabella, e che quindi può ancora fallire: per esempio
     * dipende da dove i dati stanno davvero. Vuoto se non c'è niente da dire.
     */
    default Optional<Explanation> createTableCaveat() {
        return Optional.empty();
    }

    /** {@code DROP TABLE} della tabella. */
    default String dropTableSql(MetaNode table) {
        return "DROP TABLE " + qualified(table) + ";";
    }

    /**
     * Aggiunge una colonna alla tabella. Il predefinito è
     * {@code ALTER TABLE t ADD COLUMN <definizione>}.
     *
     * <p>Questo metodo e gli altri che cambiano la struttura restituiscono
     * una o più istruzioni complete, ognuna chiusa dal punto e virgola, su
     * righe proprie; dove il dialetto non permette la modifica restituiscono
     * un commento SQL ({@code -- ...}) che lo spiega e dice come fare. Si
     * possono usare da soli, per esempio dal progettista di tabelle.
     */
    default String addColumnSql(MetaNode table, ColumnDef column) {
        return "ALTER TABLE " + qualified(table) + " ADD COLUMN " + columnDefinition(column) + ";";
    }

    /** Toglie una colonna: {@code ALTER TABLE t DROP COLUMN c}. */
    default String dropColumnSql(MetaNode table, String column) {
        return "ALTER TABLE " + qualified(table) + " DROP COLUMN " + quoteIdentifier(column) + ";";
    }

    /**
     * Cambia il tipo di una colonna nel tipo di {@code column}. Il predefinito
     * è {@code ALTER TABLE t ALTER COLUMN c SET DATA TYPE <tipo>}, dello
     * standard SQL.
     */
    default String alterColumnTypeSql(MetaNode table, ColumnDef column) {
        return "ALTER TABLE " + qualified(table) + " ALTER COLUMN " + quoteIdentifier(column.name())
                + " SET DATA TYPE " + DdlWriter.typeOf(column) + ";";
    }

    /**
     * Rende la colonna obbligatoria o facoltativa secondo
     * {@link ColumnDef#nullable()}: {@code SET NOT NULL} o {@code DROP NOT NULL}.
     */
    default String setNullableSql(MetaNode table, ColumnDef column) {
        return "ALTER TABLE " + qualified(table) + " ALTER COLUMN " + quoteIdentifier(column.name())
                + (column.nullable() ? " DROP NOT NULL;" : " SET NOT NULL;");
    }

    /**
     * Imposta il valore predefinito di {@link ColumnDef#defaultValue()}, o lo
     * toglie se è vuoto: {@code SET DEFAULT} o {@code DROP DEFAULT}.
     */
    default String setDefaultSql(MetaNode table, ColumnDef column) {
        String def = column.defaultValue();
        return "ALTER TABLE " + qualified(table) + " ALTER COLUMN " + quoteIdentifier(column.name())
                + (def == null || def.isBlank() ? " DROP DEFAULT;" : " SET DEFAULT " + def.strip() + ";");
    }

    /** Rinomina una colonna: {@code ALTER TABLE t RENAME COLUMN a TO b}. */
    default String renameColumnSql(MetaNode table, String from, String to) {
        return "ALTER TABLE " + qualified(table) + " RENAME COLUMN " + quoteIdentifier(from) + " TO "
                + quoteIdentifier(to) + ";";
    }

    /**
     * Porta la colonna {@code current} a essere come {@code wanted}: nome,
     * tipo, nullabilità e valore predefinito, con le sole istruzioni che
     * servono. Il predefinito compone {@link #renameColumnSql},
     * {@link #alterColumnTypeSql}, {@link #setNullableSql} e
     * {@link #setDefaultSql}; un dialetto che ridefinisce la colonna intera
     * in un'istruzione sola lo fa da sé.
     *
     * @return le istruzioni, vuoto se le due colonne sono uguali
     */
    default String alterColumnSql(MetaNode table, ColumnDef current, ColumnDef wanted) {
        List<String> out = new ArrayList<>();
        if (!current.name().equals(wanted.name())) {
            out.add(renameColumnSql(table, current.name(), wanted.name()));
        }
        if (!DdlWriter.sameType(current, wanted)) {
            out.add(alterColumnTypeSql(table, wanted));
        }
        if (current.nullable() != wanted.nullable()) {
            out.add(setNullableSql(table, wanted));
        }
        if (!DdlWriter.sameDefault(current.defaultValue(), wanted.defaultValue())) {
            out.add(setDefaultSql(table, wanted));
        }
        return String.join("\n", out);
    }

    /** Crea un indice della tabella; il predefinito usa {@link DdlWriter#createIndex}. */
    default String createIndexSql(MetaNode table, IndexDef index) {
        return DdlWriter.createIndex(index, table, this);
    }

    /**
     * Toglie un indice. Il predefinito è {@code DROP INDEX schema.indice}, con
     * lo schema della tabella se c'è.
     */
    default String dropIndexSql(MetaNode table, String index) {
        String name = quoteIdentifier(index);
        boolean hasSchema = table.schema() != null && !table.schema().isEmpty();
        return "DROP INDEX " + (hasSchema ? quoteIdentifier(table.schema()) + "." + name : name) + ";";
    }

    /** Aggiunge la chiave primaria: {@code ALTER TABLE t ADD PRIMARY KEY (...)}. */
    default String addPrimaryKeySql(MetaNode table, List<String> columns) {
        return "ALTER TABLE " + qualified(table) + " ADD PRIMARY KEY (" + DdlWriter.columnList(columns, this) + ");";
    }

    /**
     * Toglie la chiave primaria. Con il nome del vincolo è
     * {@code DROP CONSTRAINT nome}; senza, {@code DROP PRIMARY KEY}, che non
     * tutti i dialetti hanno.
     *
     * @param constraintName nome del vincolo, vuoto o {@code null} se non si conosce
     */
    default String dropPrimaryKeySql(MetaNode table, String constraintName) {
        if (constraintName == null || constraintName.isBlank()) {
            return "ALTER TABLE " + qualified(table) + " DROP PRIMARY KEY;";
        }
        return "ALTER TABLE " + qualified(table) + " DROP CONSTRAINT " + quoteIdentifier(constraintName) + ";";
    }

    /** Aggiunge una chiave esterna: {@code ALTER TABLE t ADD [CONSTRAINT n] FOREIGN KEY ...}. */
    default String addForeignKeySql(MetaNode table, ForeignKeyDef foreignKey) {
        return "ALTER TABLE " + qualified(table) + " ADD " + DdlWriter.foreignKeyClause(table, foreignKey, this) + ";";
    }

    /**
     * Toglie una chiave esterna con {@code DROP CONSTRAINT nome}. Senza nome
     * non si può: restituisce un commento.
     */
    default String dropForeignKeySql(MetaNode table, ForeignKeyDef foreignKey) {
        if (foreignKey.name().isEmpty()) {
            return DdlWriter.unsupported(DdlNote.FOREIGN_KEY_WITHOUT_NAME,
                    String.join(", ", foreignKey.columns()), table.qualifiedName());
        }
        return "ALTER TABLE " + qualified(table) + " DROP CONSTRAINT " + quoteIdentifier(foreignKey.name()) + ";";
    }

    // ---------------------------------------------------------------------
    // Editor degli oggetti e azioni del navigator

    /** Falso se il motore non ha chiavi esterne e il suo driver rifiuta di chiederle. */
    default boolean readsReferences() {
        return true;
    }

    /**
     * Le chiavi esterne di altre tabelle che puntano a questa. Il predefinito
     * usa {@link DatabaseMetaData#getExportedKeys} con {@link JdbcObjects#references};
     * vuoto, senza chiedere niente, se {@link #readsReferences()} è falso.
     */
    default List<ReferenceDef> references(Connection connection, MetaNode table) throws SQLException {
        return readsReferences() ? JdbcObjects.references(connection.getMetaData(), table) : List.of();
    }

    /**
     * Le istruzioni {@code GRANT} di una routine o di un package, per gli script di uno schema; vuoto se il
     * motore non le dice.
     */
    default List<String> routineGrants(Connection connection, MetaNode routine) throws SQLException {
        return List.of();
    }

    /**
     * I permessi concessi su una tabella o vista. Il predefinito usa
     * {@link DatabaseMetaData#getTablePrivileges}.
     */
    default List<GrantDef> grants(Connection connection, MetaNode table) throws SQLException {
        return JdbcObjects.grants(connection.getMetaData(), table);
    }

    /**
     * La query dei trigger di una tabella. Riceve, a coppie, schema e nome
     * della tabella (vedi {@link JdbcObjects#query}) e restituisce quattro
     * colonne: nome, momento ({@code BEFORE}, {@code AFTER}...), evento
     * ({@code INSERT}...) e testo, gli ultimi tre anche vuoti. Il predefinito
     * legge {@code INFORMATION_SCHEMA.TRIGGERS} dello standard SQL.
     *
     * @return la query, vuota se il database non ha trigger da mostrare
     */
    default Optional<String> triggersQuery() {
        return Optional.of("SELECT TRIGGER_NAME, ACTION_TIMING, EVENT_MANIPULATION, ACTION_STATEMENT "
                + "FROM INFORMATION_SCHEMA.TRIGGERS WHERE EVENT_OBJECT_SCHEMA = ? AND EVENT_OBJECT_TABLE = ? "
                + "ORDER BY TRIGGER_NAME");
    }

    /** I trigger di una tabella, con {@link #triggersQuery()}; vuoto se il plugin non ne ha. */
    default List<TriggerDef> triggersOf(Connection connection, MetaNode table) throws SQLException {
        Optional<String> sql = triggersQuery();
        return sql.isEmpty() ? List.of() : JdbcObjects.triggers(connection, sql.get(), table);
    }

    /**
     * La query delle dipendenze di un oggetto. Riceve, a coppie, schema e
     * nome dell'oggetto (vedi {@link JdbcObjects#query}) e restituisce quattro
     * colonne: schema e nome dell'altro oggetto, il suo tipo e la direzione,
     * {@code USED_BY} se l'altro oggetto usa quello guardato e {@code USES}
     * se è usato da esso. Il predefinito non ne ha;
     * {@link #STANDARD_DEPENDENCIES_QUERY} vale per i motori con
     * {@code INFORMATION_SCHEMA.VIEW_TABLE_USAGE}.
     *
     * @return la query, vuota se il database non descrive le dipendenze
     */
    default Optional<String> dependenciesQuery() {
        return Optional.empty();
    }

    /**
     * Le dipendenze dalla vista {@code VIEW_TABLE_USAGE} dello standard SQL:
     * le viste che usano l'oggetto e, per una vista, le tabelle e le viste che usa.
     */
    String STANDARD_DEPENDENCIES_QUERY = "SELECT VIEW_SCHEMA, VIEW_NAME, 'VIEW', 'USED_BY' "
            + "FROM INFORMATION_SCHEMA.VIEW_TABLE_USAGE WHERE TABLE_SCHEMA = ? AND TABLE_NAME = ? "
            + "UNION ALL SELECT u.TABLE_SCHEMA, u.TABLE_NAME, "
            + "CASE WHEN t.TABLE_TYPE = 'VIEW' THEN 'VIEW' ELSE 'TABLE' END, 'USES' "
            + "FROM INFORMATION_SCHEMA.VIEW_TABLE_USAGE u LEFT JOIN INFORMATION_SCHEMA.TABLES t "
            + "ON t.TABLE_SCHEMA = u.TABLE_SCHEMA AND t.TABLE_NAME = u.TABLE_NAME "
            + "WHERE u.VIEW_SCHEMA = ? AND u.VIEW_NAME = ? ORDER BY 4, 1, 2";

    /**
     * Vero se il catalogo conserva anche chi chiama chi fra le routine. Dove è falso la mappa delle chiamate lo
     * dice, invece di mostrarsi vuota.
     */
    default boolean readsRoutineDependencies() {
        return false;
    }

    /** Le dipendenze di un oggetto, con {@link #dependenciesQuery()}; vuoto se il plugin non le descrive. */
    default List<DependencyDef> dependenciesOf(Connection connection, MetaNode node) throws SQLException {
        Optional<String> sql = dependenciesQuery();
        return sql.isEmpty() ? List.of() : JdbcObjects.dependencies(connection, sql.get(), node);
    }

    /**
     * La query dello spazio occupato da una tabella, in byte, con indici se il
     * database li conta. Riceve schema e nome come {@link #triggersQuery()} e
     * restituisce un numero nella prima colonna della prima riga.
     *
     * @return la query, vuota se il database non lo dice
     */
    default Optional<String> tableSizeQuery() {
        return Optional.empty();
    }

    /**
     * Lo spazio occupato da una tabella in byte, con {@link #tableSizeQuery()}. Lo ridefinisce un motore in cui la
     * query dipende da chi possiede la tabella o da che cosa può leggere l'utente.
     *
     * @return vuoto se il plugin non lo dice, se la query non dà un numero o se l'utente non lo può leggere
     */
    default Optional<Long> tableSize(Connection connection, MetaNode table) throws SQLException {
        Optional<String> sql = tableSizeQuery();
        return sql.isEmpty() ? Optional.empty() : JdbcObjects.size(connection, sql.get(), table);
    }

    /**
     * Il testo modificabile di una vista, procedura, funzione o trigger, da
     * mostrare nella pagina Sorgente. Il predefinito è il DDL di {@link #ddl}.
     */
    default String sourceOf(Connection connection, MetaNode node) throws SQLException {
        return ddl(connection, node);
    }

    /**
     * Le istruzioni che sostituiscono la definizione di una vista,
     * procedura, funzione, trigger o package con il testo scritto
     * dall'utente nella pagina Sorgente. Il predefinito trasforma un
     * {@code CREATE} iniziale in {@code CREATE OR REPLACE}; per una vista
     * materializzata la toglie e la ricrea. Un dialetto senza
     * {@code OR REPLACE} toglie l'oggetto e lo ricrea, o usa {@code ALTER}.
     *
     * @param node l'oggetto
     * @param source il testo, che comincia con {@code CREATE}
     * @return una o più istruzioni, ognuna chiusa dal punto e virgola dove il dialetto lo vuole
     */
    default String replaceSourceSql(MetaNode node, String source) {
        String s = source == null ? "" : source.strip();
        if (node.kind() == MetaKind.MATERIALIZED_VIEW) {
            return dropSql(node, false) + "\n" + s;
        }
        return orReplace(s, "CREATE OR REPLACE");
    }

    /**
     * Una sostituzione che prima toglie l'oggetto: se la creazione non riesce,
     * chi esegue rimette la definizione di prima.
     *
     * @param drop l'istruzione che toglie l'oggetto
     * @param create l'istruzione che crea la definizione nuova, intera: non si divide
     * @param complete ciò che completa la definizione nuova dopo {@code create}: indici, commenti, permessi
     * @param restore la definizione di prima, da rimettere; le istruzioni che ha intorno valgono anche per
     *     quelle nuove
     * @param checkedNode se presente, controlla vecchia e nuova definizione nella stessa transazione del DDL
     */
    record SourceSwap(String drop, String create, List<String> complete, SourceDefinition restore, MetaNode checkedNode) {
        public SourceSwap {
            complete = List.copyOf(complete);
        }

        public SourceSwap(String drop, String create, List<String> complete, SourceDefinition restore) {
            this(drop, create, complete, restore, null);
        }

        /** Una definizione che sta tutta in {@code create}. */
        public SourceSwap(String drop, String create, SourceDefinition restore) {
            this(drop, create, List.of(), restore);
        }

        /** Le istruzioni da eseguire, nell'ordine; la prima toglie l'oggetto. */
        public List<String> statements() {
            List<String> all = new java.util.ArrayList<>(List.of(drop, create));
            all.addAll(complete);
            return List.copyOf(all);
        }

        /** Tutto ciò che si esegue se la creazione riesce, da mostrare. */
        public String script() {
            return new SourceDefinition((drop.endsWith(";") ? drop : drop + ";") + "\n" + create, complete, restore.before(), restore.after()).script();
        }
    }

    /**
     * Una definizione e ciò che serve intorno per ricrearla uguale.
     *
     * @param text il testo, come lo dà {@link #sourceOf}, o l'istruzione che crea l'oggetto
     * @param complete ciò che completa l'oggetto dopo {@code text}, se quella è solo l'istruzione che lo crea
     * @param before istruzioni da eseguire prima, per esempio per le impostazioni con cui l'oggetto era nato
     * @param after istruzioni che rimettono la sessione com'era: si eseguono anche se la creazione non riesce
     */
    record SourceDefinition(String text, List<String> complete, List<String> before, List<String> after) {
        public SourceDefinition {
            complete = List.copyOf(complete);
            before = List.copyOf(before);
            after = List.copyOf(after);
        }

        /** Una definizione che sta tutta nel testo. */
        public SourceDefinition(String text, List<String> before, List<String> after) {
            this(text, List.of(), before, after);
        }

        /** Un testo che non ha bisogno d'altro. */
        public static SourceDefinition of(String text) {
            return new SourceDefinition(text, List.of(), List.of());
        }

        /** Le stesse istruzioni intorno a un altro testo. */
        public SourceDefinition withText(String other) {
            return new SourceDefinition(other, before, after);
        }

        /** Tutto in uno script, da eseguire a mano. */
        public String script() {
            StringBuilder b = new StringBuilder();
            before.forEach(s -> b.append(closed(s)));
            // Su una riga sua: il testo può finire con un commento.
            b.append(text).append("\n;\n");
            complete.forEach(s -> b.append(closed(s)));
            after.forEach(s -> b.append(closed(s)));
            return b.toString();
        }

        /** Un'istruzione che ha già il suo punto e virgola è un blocco PL/SQL: la chiude una riga con la barra. */
        private static String closed(String statement) {
            return statement + (statement.endsWith(";") ? "\n/\n" : ";\n");
        }
    }

    /** La definizione attuale di un oggetto, da rimettere se la nuova non si crea ({@link #sourceSwap}). */
    default SourceDefinition definitionOf(Connection connection, MetaNode node) throws SQLException {
        return SourceDefinition.of(sourceOf(connection, node));
    }

    /**
     * Gli errori di compilazione che il motore ricorda per un oggetto non valido. Vuoto se l'oggetto è valido o
     * se il motore non accetta oggetti con errori.
     *
     * @param source il testo mostrato, quello di {@link #sourceOf}: le righe si contano lì
     */
    default List<CompileError> compileErrors(Connection connection, MetaNode node, String source)
            throws SQLException {
        return List.of();
    }

    /** Vero se il motore tiene per ogni oggetto uno stato di validità. */
    default boolean tracksValidity() {
        return false;
    }

    /**
     * Gli oggetti non validi, letti con un numero fisso di query.
     *
     * @param schema lo schema, o {@code null} per tutti quelli dell'utente
     */
    default List<InvalidObject> invalidObjects(Connection connection, String schema) throws SQLException {
        return List.of();
    }

    /** Le istruzioni che ricompilano l'oggetto; vuoto se il motore non le ha. */
    default List<String> recompileSql(MetaNode node) {
        return List.of();
    }

    /**
     * Il modello di una routine, un trigger, un package o un tipo nuovo: un {@code CREATE} che il server
     * compila così com'è, salvo la tabella di un trigger quando non è data.
     *
     * @param kind il tipo di oggetto
     * @param schema lo schema in cui crearlo, o {@code null}
     * @param name il nome
     * @param table la tabella di un trigger, o {@code null}
     * @return il codice, vuoto se il motore non ha un modello per quel tipo
     */
    default Optional<String> sourceTemplate(MetaKind kind, String schema, String name, String table) {
        return Optional.empty();
    }

    /** Il nome, con lo schema davanti se c'è. */
    default String inSchema(String schema, String name) {
        return schema == null || schema.isBlank() ? name : quoteIdentifier(schema) + "." + name;
    }

    /**
     * Le opzioni con cui si compila un oggetto.
     *
     * @param optimizeLevel il livello di ottimizzazione, da 0 a 3
     * @param nativeCode compilazione nativa
     * @param debug informazioni di debug
     * @param warnings avvisi del compilatore
     * @param identifiers raccolta degli identificatori (PL/Scope)
     */
    record CompileOptions(int optimizeLevel, boolean nativeCode, boolean debug, boolean warnings,
            boolean identifiers) {}

    /** Vero se gli oggetti di questo tipo si ricompilano con {@link #compileSql}. */
    default boolean supportsCompileOptions(MetaKind kind) {
        return false;
    }

    /** L'istruzione che ricompila l'oggetto con le opzioni scelte. */
    default String compileSql(MetaNode node, CompileOptions options) {
        return "";
    }

    /** Le opzioni con cui l'oggetto è compilato sul server, se il motore le conserva. */
    default Optional<CompileOptions> compileSettings(Connection connection, MetaNode node) throws SQLException {
        return Optional.empty();
    }

    /** Vero se per sostituire un oggetto di questo tipo lo si toglie: allora c'è {@link #sourceSwap}. */
    default boolean replacesSourceByDrop(MetaKind kind) {
        return false;
    }

    /**
     * Le istruzioni di {@link #replaceSourceSql}, separate, con quella per
     * tornare indietro.
     *
     * @param node l'oggetto
     * @param source il testo nuovo
     * @param original la definizione attuale, come la dà {@link #definitionOf}
     * @return vuoto se il tipo non si sostituisce così
     * @throws IllegalArgumentException se la destinazione non è certa o la
     *     definizione attuale non si legge: non si deve togliere nulla
     */
    default Optional<SourceSwap> sourceSwap(MetaNode node, String source, SourceDefinition original) {
        return Optional.empty();
    }

    /**
     * Sostituisce il {@code CREATE} iniziale del testo (dopo eventuali
     * commenti e righe vuote) con {@code replacement}; se il testo comincia
     * già con {@code CREATE OR REPLACE} o {@code CREATE OR ALTER} lo lascia.
     */
    static String orReplace(String source, String replacement) {
        String s = source == null ? "" : source.strip();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^((?:\\s*--[^\\n]*\\n|\\s*/\\*.*?\\*/)*\\s*)CREATE(\\s+OR\\s+(?:REPLACE|ALTER))?\\b",
                        java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL)
                .matcher(s);
        if (!m.find() || m.group(2) != null) {
            return s;
        }
        return m.group(1) + replacement + s.substring(m.end());
    }

    /**
     * La parola SQL del tipo di un oggetto, per {@code DROP}, {@code ALTER} e
     * {@code CREATE}: {@code TABLE}, {@code VIEW}, {@code MATERIALIZED VIEW},
     * {@code INDEX}, {@code SEQUENCE}, {@code PROCEDURE}, {@code FUNCTION},
     * {@code TRIGGER}, {@code SCHEMA}, {@code SYNONYM}, {@code PACKAGE}.
     *
     * @return la parola, vuota per i tipi che non sono oggetti a sé
     */
    static String objectKeyword(MetaKind kind) {
        return switch (kind) {
            case TABLE, SYSTEM_TABLE -> "TABLE";
            case VIEW -> "VIEW";
            case MATERIALIZED_VIEW -> "MATERIALIZED VIEW";
            case INDEX -> "INDEX";
            case SEQUENCE -> "SEQUENCE";
            case PROCEDURE -> "PROCEDURE";
            case FUNCTION -> "FUNCTION";
            case TRIGGER -> "TRIGGER";
            case SCHEMA -> "SCHEMA";
            case CATALOG -> "DATABASE";
            case SYNONYM -> "SYNONYM";
            case PACKAGE -> "PACKAGE";
            case TYPE -> "TYPE";
            case DB_LINK -> "DATABASE LINK";
            case QUEUE -> "QUEUE";
            case DIRECTORY -> "DIRECTORY";
            case PUBLIC_SYNONYM -> "PUBLIC SYNONYM";
            case MVIEW_LOG -> "MATERIALIZED VIEW LOG";
            case REFRESH_GROUP -> "REFRESH GROUP";
            case DATABASE_TRIGGER -> "TRIGGER";
            case PARTITION_FUNCTION -> "PARTITION FUNCTION";
            case PARTITION_SCHEME -> "PARTITION SCHEME";
            case LINKED_SERVER -> "SERVER";
            case LIBRARY -> "LIBRARY";
            case OPERATOR -> "OPERATOR";
            case INDEXTYPE -> "INDEXTYPE";
            case CLUSTER -> "CLUSTER";
            case DIMENSION -> "DIMENSION";
            case APP_CONTEXT -> "CONTEXT";
            case JAVA_SOURCE -> "JAVA SOURCE";
            case JAVA_CLASS -> "JAVA CLASS";
            case JAVA_RESOURCE -> "JAVA RESOURCE";
            default -> "";
        };
    }

    /**
     * Il nome qualificato di un oggetto del navigator per un'istruzione:
     * uno schema o un catalogo è il suo nome, una colonna o una chiave è il
     * nome della tabella, il resto è {@link #qualified}.
     */
    default String qualifiedObject(MetaNode node) {
        return switch (node.kind()) {
            case SCHEMA -> quoteIdentifier(node.schema() == null ? node.name() : node.schema());
            case CATALOG -> quoteIdentifier(node.catalog() == null ? node.name() : node.catalog());
            default -> qualified(node);
        };
    }

    /** Vero se il dialetto accetta {@code CASCADE} in {@code DROP}. */
    default boolean supportsDropCascade() {
        return true;
    }

    /**
     * Il DDL di un oggetto, con i suoi permessi, che lo crea solo se manca e non tocca quello presente.
     *
     * @return vuoto se il motore non lo sa scrivere per questo oggetto
     */
    default java.util.Optional<String> createIfMissing(MetaNode node, String ddl) {
        return java.util.Optional.empty();
    }

    /** Le versioni per cui si può chiedere il controllo di uno script, dalla più vecchia. */
    default java.util.List<VersionTarget> targetVersions() {
        return java.util.List.of();
    }

    /** I costrutti che mancano nelle versioni più vecchie. */
    default java.util.List<VersionFeature> versionFeatures() {
        return java.util.List.of();
    }

    /** Le clausole di spazio di un DDL, come espressioni regolari, per lo script che le lascia fuori. */
    default java.util.List<String> spaceClauses() {
        return java.util.List.of();
    }

    /** Come rifare il database su un altro server; vuoto se il motore non lo sa fare. */
    default java.util.Optional<DatabaseCopy> databaseCopy() {
        return java.util.Optional.empty();
    }

    /**
     * Toglie un oggetto: {@code DROP <tipo> nome}, con {@code CASCADE} se
     * richiesto e {@link #supportsDropCascade()}, mai per un trigger. Un indice usa
     * {@link #dropIndexSql}; per i tipi che non si tolgono da soli
     * restituisce un commento.
     */
    default String dropSql(MetaNode node, boolean cascade) {
        if (node.kind() == MetaKind.INDEX && node.table() != null) {
            MetaNode table = new MetaNode(MetaKind.TABLE, node.table(), node.catalog(), node.schema(), null, null,
                    "", false);
            return dropIndexSql(table, node.name());
        }
        String keyword = objectKeyword(node.kind());
        if (keyword.isEmpty()) {
            return DdlWriter.unsupported(DdlNote.NO_DROP, node.qualifiedName());
        }
        return "DROP " + keyword + " " + qualifiedObject(node)
                + (cascade && node.kind() != MetaKind.TRIGGER && supportsDropCascade() ? " CASCADE" : "") + ";";
    }

    /**
     * Rinomina un oggetto. Il predefinito è
     * {@code ALTER <tipo> nome RENAME TO nuovo} per tabelle, viste, indici,
     * sequenze e schemi, e {@link #renameColumnSql} per una colonna; per gli
     * altri tipi un commento.
     *
     * @param newName il nome nuovo, senza schema
     */
    default String renameSql(MetaNode node, String newName) {
        if (node.kind() == MetaKind.COLUMN && node.table() != null) {
            MetaNode table = new MetaNode(MetaKind.TABLE, node.table(), node.catalog(), node.schema(), null, null,
                    "", false);
            return renameColumnSql(table, node.name(), newName);
        }
        return switch (node.kind()) {
            case TABLE, VIEW, MATERIALIZED_VIEW, INDEX, SEQUENCE, SCHEMA -> "ALTER " + objectKeyword(node.kind())
                    + " " + qualifiedObject(node) + " RENAME TO " + quoteIdentifier(newName) + ";";
            default -> DdlWriter.unsupported(DdlNote.NO_RENAME, node.qualifiedName());
        };
    }

    /** Svuota una tabella: {@code TRUNCATE TABLE nome}. */
    default String truncateSql(MetaNode table) {
        return "TRUNCATE TABLE " + qualified(table) + ";";
    }

    /** Una nota per le tabelle di uno schema (nome → nota), mostrata nel navigator. */
    default java.util.Map<String, String> tableNotes(Connection connection, String catalog, String schema)
            throws SQLException {
        return java.util.Map.of();
    }

    /** Svuota le tabelle selezionate. Il predefinito usa un'istruzione per tabella. */
    default String truncateTablesSql(List<MetaNode> tables) {
        return String.join("\n", tables.stream().map(this::truncateSql).toList());
    }

    /** Crea uno schema: {@code CREATE SCHEMA nome}. */
    default String createSchemaSql(String name) {
        return "CREATE SCHEMA " + quoteIdentifier(name) + ";";
    }

    /**
     * Crea una vista: {@code CREATE VIEW schema.nome AS} seguito dalla query.
     *
     * @param schema schema, vuoto o {@code null} per nessuno
     * @param query la query della vista, senza punto e virgola finale (se c'è si toglie)
     */
    default String createViewSql(String schema, String name, String query) {
        MetaNode view = new MetaNode(MetaKind.VIEW, name, null, schema, null, null, "", true);
        return "CREATE VIEW " + qualified(view) + " AS\n" + stripTerminator(query) + ";";
    }

    /**
     * Crea una sequenza:
     * {@code CREATE SEQUENCE schema.nome START WITH n INCREMENT BY m}. Un
     * dialetto senza sequenze restituisce un commento.
     *
     * @param schema schema, vuoto o {@code null} per nessuno
     */
    default String createSequenceSql(String schema, String name, long start, long increment) {
        MetaNode seq = new MetaNode(MetaKind.SEQUENCE, name, null, schema, null, null, "", true);
        return "CREATE SEQUENCE " + qualified(seq) + " START WITH " + start + " INCREMENT BY " + increment + ";";
    }

    /**
     * Come {@link #createSequenceSql(String, String, long, long)}, con minimo, massimo, cache e ciclo; ciò che
     * è vuoto resta come lo decide il motore.
     */
    default String createSequenceSql(String schema, String name, long start, long increment,
            SequenceOptions options) {
        String base = createSequenceSql(schema, name, start, increment);
        String clauses = sequenceClauses(options);
        return clauses.isEmpty() || !base.endsWith(";") ? base
                : base.substring(0, base.length() - 1) + clauses + ";";
    }

    /** Cambia una sequenza; vuoto se non c'è niente da cambiare. */
    default String alterSequenceSql(MetaNode sequence, Long increment, SequenceOptions options) {
        String clauses = (increment == null ? "" : " INCREMENT BY " + increment) + sequenceClauses(options);
        return clauses.isEmpty() ? "" : "ALTER SEQUENCE " + qualified(sequence) + clauses + ";";
    }

    /** Le clausole di {@code CREATE} e {@code ALTER SEQUENCE}; cache 0 vuol dire nessuna. */
    default String sequenceClauses(SequenceOptions options) {
        StringBuilder sb = new StringBuilder();
        if (options.minimum() != null) {
            sb.append(" MINVALUE ").append(options.minimum());
        }
        if (options.maximum() != null) {
            sb.append(" MAXVALUE ").append(options.maximum());
        }
        if (options.cache() != null) {
            sb.append(' ').append(options.cache().signum() > 0 ? "CACHE " + options.cache() : noCacheClause());
        }
        if (options.cycle() != null) {
            sb.append(' ').append(options.cycle() ? "CYCLE" : noCycleClause());
        }
        return sb.toString();
    }

    /** Come si spegne la cache di una sequenza. */
    default String noCacheClause() {
        return "CACHE 1";
    }

    /** Come si spegne il ciclo di una sequenza. */
    default String noCycleClause() {
        return "NO CYCLE";
    }

    /** Vero se una sequenza si può far ripartire da un valore. */
    default boolean supportsSequenceRestart() {
        return true;
    }

    /** Fa dare alla sequenza {@code next} come prossimo valore. */
    default String restartSequenceSql(MetaNode sequence, java.math.BigInteger next) {
        return "ALTER SEQUENCE " + qualified(sequence) + " RESTART WITH " + next + ";";
    }

    /** Vero se il motore ha i sinonimi e li sa creare. */
    default boolean supportsSynonyms() {
        return false;
    }

    /** Vero se un sinonimo può essere visibile a tutti. */
    default boolean supportsPublicSynonyms() {
        return false;
    }

    /**
     * Crea un sinonimo di un oggetto.
     *
     * @param schema lo schema del sinonimo; ignorato per uno pubblico
     */
    default String createSynonymSql(String schema, String name, MetaNode target, boolean everyone) {
        MetaNode synonym = new MetaNode(MetaKind.SYNONYM, name, null, everyone ? null : schema, null, null, "", true);
        return "CREATE " + (everyone ? "PUBLIC " : "") + "SYNONYM " + qualified(synonym) + " FOR "
                + qualified(target) + ";";
    }

    /** Vero se il server accetta la rinomina di questo oggetto. */
    default boolean supportsRename(MetaNode node) {
        return true;
    }

    /** Vero se una tabella si può eliminare senza passare dal cestino del server. */
    default boolean supportsPurge() {
        return false;
    }

    /** L'eliminazione di {@link #dropSql} che, per una tabella, salta il cestino. */
    default String purgeDropSql(MetaNode node, boolean cascade) {
        String drop = dropSql(node, cascade);
        return supportsPurge() && node.kind() == MetaKind.TABLE && drop.endsWith(";")
                ? drop.substring(0, drop.length() - 1) + " PURGE;" : drop;
    }

    /** Vero se il dialetto ha le sequenze, per proporre di crearne una. */
    default boolean supportsSequences() {
        return true;
    }

    /** Vero quando il {@code MERGE} richiede una chiave primaria o un indice univoco. */
    default boolean mergeRequiresUniqueKey() {
        return false;
    }

    /**
     * Apre sulla connessione una transazione di sola lettura che vede tutte le tabelle allo stesso istante, per
     * chi le confronta una dopo l'altra. La connessione poi si chiude. Falso, senza toccarla, se il motore o il
     * database non lo permettono.
     */
    default boolean beginSnapshot(Connection connection) throws SQLException {
        return false;
    }

    /**
     * Una query che dà in una riga il numero di righe e un'impronta del loro contenuto, indipendente
     * dall'ordine, calcolata dal server. Due impronte si confrontano solo fra connessioni dello stesso motore.
     *
     * @param columns le colonne da leggere
     * @param filter la condizione, vuota per tutte le righe
     */
    default java.util.Optional<String> fingerprintSql(MetaNode table, List<String> columns, String filter) {
        return java.util.Optional.empty();
    }

    /** L'inizio dell'istruzione che riscrive una vista che c'è già, prima del nome. */
    default String replaceViewPrefix() {
        return "CREATE OR REPLACE VIEW ";
    }

    /**
     * La lettura dell'elenco dei server tenuto su un server centrale, se il motore ne ha uno: colonne
     * cartella (con {@code /}), nome e server.
     */
    default java.util.Optional<String> sharedServersSql() {
        return java.util.Optional.empty();
    }

    /** Script di amministrazione di sola lettura che il motore propone. */
    default List<AdminScript> adminScripts() {
        return List.of();
    }

    /** Vero se il motore ha un caricatore e tabelle esterne di cui scrivere i file ({@link #bulkLoadFiles}). */
    default boolean offersBulkLoadFiles() {
        return false;
    }

    /**
     * Il file di controllo e il DDL di tabella esterna per un CSV di dati.
     *
     * @param columns le colonne, nell'ordine dei campi del file
     * @param dataName il nome del file di dati, senza cartella
     */
    default java.util.Optional<BulkLoadFiles> bulkLoadFiles(MetaNode table, List<ColumnDef> columns,
            String dataName) {
        return java.util.Optional.empty();
    }

    /**
     * Inserisce una riga o la aggiorna se la chiave esiste già. Il
     * predefinito è il {@code MERGE} dello standard SQL, con la riga in
     * {@code USING (VALUES ...)}.
     *
     * @param table la tabella
     * @param columns tutte le colonne da scrivere
     * @param key le colonne della chiave, comprese in {@code columns} salvo
     *     quelle calcolate se {@link #supportsComputedUpsertKey()} è vero
     * @param values le espressioni dei valori, una per colonna nello stesso
     *     ordine, per esempio parametri {@code :nome}
     */
    default String mergeSql(MetaNode table, List<String> columns, List<String> key, List<String> values) {
        List<String> cols = columns.stream().map(this::quoteIdentifier).toList();
        List<String> rest = columns.stream().filter(c -> !key.contains(c)).toList();
        StringBuilder sb = new StringBuilder("MERGE INTO ").append(qualified(table)).append(" AS t\n")
                .append("USING (VALUES (").append(String.join(", ", values)).append(")) AS s (")
                .append(String.join(", ", cols)).append(")\nON ")
                .append(String.join(" AND ", key.stream().map(c -> "t." + quoteIdentifier(c) + " = s."
                        + quoteIdentifier(c)).toList()));
        if (!rest.isEmpty()) {
            sb.append("\nWHEN MATCHED THEN UPDATE SET ").append(String.join(", ", rest.stream()
                    .map(c -> quoteIdentifier(c) + " = s." + quoteIdentifier(c)).toList()));
        }
        sb.append("\nWHEN NOT MATCHED THEN INSERT (").append(String.join(", ", cols)).append(")\n  VALUES (")
                .append(String.join(", ", cols.stream().map(c -> "s." + c).toList())).append(");");
        return sb.toString();
    }

    /** Se il conflitto può dipendere da colonne che il motore calcola durante l'inserimento. */
    default boolean supportsComputedUpsertKey() {
        return false;
    }

    /**
     * {@code INSERT ... ON CONFLICT (chiave) DO UPDATE SET c = EXCLUDED.c},
     * per i dialetti che scrivono l'upsert così invece di {@code MERGE}.
     */
    default String onConflictUpsertSql(MetaNode table, List<String> columns, List<String> key, List<String> values) {
        List<String> rest = columns.stream().filter(c -> !key.contains(c)).toList();
        return "INSERT INTO " + qualified(table) + " (" + DdlWriter.columnList(columns, this) + ")\nVALUES ("
                + String.join(", ", values) + ")\nON CONFLICT (" + DdlWriter.columnList(key, this) + ") DO "
                + (rest.isEmpty() ? "NOTHING;" : "UPDATE SET " + String.join(", ", rest.stream()
                        .map(c -> quoteIdentifier(c) + " = EXCLUDED." + quoteIdentifier(c)).toList()) + ";");
    }

    // ---------------------------------------------------------------------
    // Connessione: driver, SSL, proxy, keep-alive

    /**
     * Il driver per un profilo. Il predefinito è {@link #driverSource()}; un
     * plugin il cui driver sta nel profilo (il driver personalizzato) lo legge da lì.
     */
    default DriverSource driverSource(ConnectionProfile profile) {
        return driverSource();
    }

    /**
     * Le proprietà del driver che realizzano le impostazioni SSL del profilo.
     * Il predefinito non ne conosce: le impostazioni si scrivono allora a mano
     * tra le proprietà JDBC.
     *
     * @param ssl le impostazioni
     * @return le proprietà da aggiungere, vuote se il driver non le conosce o la modalità è quella predefinita
     */
    default java.util.Map<String, String> sslProperties(deer.client.core.SslSettings ssl) {
        return java.util.Map.of();
    }

    /**
     * Le proprietà del driver che lo fanno passare da un proxy SOCKS, se il
     * driver le ha. Quando sono vuote il client apre un inoltro locale che
     * attraversa il proxy e collega il driver a quello.
     *
     * @param host indirizzo del proxy
     * @param port porta del proxy
     * @return le proprietà, vuote se il driver non le ha
     */
    default java.util.Map<String, String> socksProperties(String host, int port) {
        return java.util.Map.of();
    }

    /**
     * Le proprietà del driver che limitano il tempo d'apertura della
     * connessione (connessione TCP e accesso), se il driver le ha. Il client
     * smette comunque di aspettare allo scadere del tempo; queste proprietà
     * servono perché anche il driver rinunci e liberi la sua connessione.
     * Le proprietà scritte dall'utente nel profilo vincono su queste.
     *
     * @param seconds il tempo massimo, in secondi, maggiore di zero
     * @return le proprietà, vuote se il driver non le ha
     */
    default java.util.Map<String, String> connectTimeoutProperties(int seconds) {
        return java.util.Map.of();
    }

    /**
     * Vero se, con l'auto-commit acceso, la sessione può leggere una lettura
     * semplice dentro una transazione sua, di sola lettura, per avere il
     * risultato a blocchi: vale solo per i motori provati così, con una
     * {@link FetchStrategy.ServerCursors#WITHOUT_AUTOCOMMIT}. Si chiede una
     * volta per connessione, sul thread della sessione.
     *
     * @param connection la connessione che eseguirà le letture
     * @return falso per predefinito: la sessione non cambia l'auto-commit
     * @throws SQLException se il driver o il server non rispondono
     */
    default boolean readsInOwnTransaction(java.sql.Connection connection) throws java.sql.SQLException {
        return false;
    }

    /**
     * Vero se è certo che il server non è in una transazione, anche una aperta
     * a mano con {@code BEGIN} mentre JDBC è in auto-commit. Si chiede prima di
     * ogni transazione di lettura, quindi senza viaggi al server.
     *
     * @param connection la connessione che eseguirà la lettura
     * @return falso per predefinito e nel dubbio
     * @throws SQLException se il driver non risponde
     */
    default boolean outsideTransaction(java.sql.Connection connection) throws java.sql.SQLException {
        return false;
    }

    /**
     * Vero se è certo che il server è in una transazione, anche se ha solo
     * letto o è fallita: tiene i suoi lock finché non finisce. Si chiede dopo
     * ogni lavoro della sessione, quindi senza viaggi al server.
     *
     * @param connection la connessione della transazione
     * @return falso per predefinito e nel dubbio
     * @throws SQLException se il driver non risponde
     */
    default boolean insideTransaction(java.sql.Connection connection) throws java.sql.SQLException {
        return false;
    }

    /**
     * Dopo un BEGIN scritto dall'utente in auto-commit, allinea JDBC alla transazione che il
     * server ha già aperto. Solo se si può passare al commit manuale senza chiuderla, né
     * eseguire un secondo BEGIN. La sessione verifica il risultato con {@code getAutoCommit()}.
     */
    default void adoptTransaction(java.sql.Connection connection) throws java.sql.SQLException {}

    /**
     * Vero se la transazione aperta è fallita per l'errore di una sua
     * istruzione, e il server a un {@code COMMIT} l'annullerebbe senza dare
     * errore. Dopo il ritorno a un savepoint è di nuovo falso. Si chiede prima
     * di ogni commit, quindi senza viaggi al server.
     *
     * @param connection la connessione della transazione
     * @return falso per predefinito: un errore riguarda solo la sua istruzione
     * @throws SQLException se il driver non risponde
     */
    default boolean transactionFailed(java.sql.Connection connection) throws java.sql.SQLException {
        return false;
    }

    /**
     * Vero se il server ha rifiutato l'istruzione perché la transazione era già
     * fallita prima ({@link #transactionFailed}): serve un rollback.
     *
     * @param error l'errore dell'istruzione
     * @return falso per predefinito
     */
    default boolean refusedInFailedTransaction(java.sql.SQLException error) {
        return false;
    }

    /**
     * Vero se il server ha rifiutato una scrittura solo perché era in una transazione: la tabella accetta scritture
     * in auto-commit, e del rifiuto non resta scritto nulla.
     *
     * @param error l'errore dell'istruzione
     * @return falso per predefinito
     */
    default boolean writesOnlyInAutoCommit(java.sql.SQLException error) {
        return false;
    }

    /**
     * Il testo con cui passare al driver una data o un'ora come parametro, insieme al suo tipo JDBC, dove il driver
     * non accetta il valore {@code java.time}.
     *
     * @return {@code null}, il predefinito, se il driver lo accetta
     */
    default String temporalParameter(java.time.temporal.Temporal value) {
        return null;
    }

    /** Il tipo {@link java.sql.Types} con cui passare un {@code NULL} a una colonna, se il driver rifiuta il suo. */
    default int nullParameterType(int jdbcType) {
        return jdbcType;
    }

    /**
     * Rimette d'accordo il driver e il database quando il database ha chiuso la
     * transazione da solo e il driver, in commit manuale, la crede aperta: ne
     * apre una nuova, vuota. Una transazione ancora viva non si tocca. La
     * sessione lo chiede dopo ogni errore e dopo un'istruzione di transazione
     * scritta a mano, sul suo thread. Serve solo ai motori il cui driver non se
     * ne accorge.
     *
     * @param connection la connessione su cui l'istruzione è fallita
     * @return vero se la transazione era chiusa: le sue modifiche non sono più in sospeso
     * @throws SQLException se non si riesce a saperlo, per esempio perché un cursore aperto lo impedisce
     */
    default boolean reopenClosedTransaction(java.sql.Connection connection) throws java.sql.SQLException {
        return false;
    }

    /**
     * Vero se conviene ed è sicuro leggere a blocchi questa istruzione: il nome
     * è di certo una tabella che si legge senza eseguire codice (non una vista,
     * una tabella esterna o una con regole di riga), le colonne qualificate
     * esistono (un {@code t.nome} che non è una colonna può essere una
     * funzione), e il piano del server non perde niente a blocchi (per esempio
     * non è parallelo). Si chiede in auto-commit, prima di ogni transazione di
     * lettura: non deve eseguire l'istruzione né cambiare lo stato della
     * connessione. Un «no» la sessione lo ricorda, un «sì» lo richiede ogni volta.
     *
     * @param connection la connessione che eseguirà la lettura
     * @param sql l'istruzione
     * @param table il nome come è scritto nell'istruzione, anche con lo schema
     * @param columns le colonne scritte con un punto davanti, con il nome come lo tiene il server
     * @param pageSize le righe di una pagina: un risultato che ci sta non si legge a blocchi
     * @param running riceve l'istruzione del controllo prima di eseguirla, per poterla annullare
     * @return falso per predefinito e nel dubbio
     * @throws SQLException se il server non risponde in tempo: si legge come sempre
     */
    default boolean readsInBlocks(java.sql.Connection connection, String sql, String table,
            java.util.List<String> columns, int pageSize, java.util.function.Consumer<java.sql.Statement> running)
            throws java.sql.SQLException {
        return false;
    }

    /**
     * Interrompe la lettura delle righe di un risultato letto a blocchi. Si
     * chiama da un thread diverso da quello che legge.
     *
     * @param connection la connessione che sta leggendo
     * @param statement l'istruzione del risultato
     * @throws SQLException se il driver non riesce
     */
    default void interruptRead(java.sql.Connection connection, java.sql.Statement statement)
            throws java.sql.SQLException {
        statement.cancel();
    }

    /**
     * Vero se l'errore dice che un intermediario non ammette transazioni: la
     * sessione riapre la connessione, rilegge come sempre e non ci riprova.
     *
     * @param error l'errore dell'istruzione letta nella transazione di lettura
     * @return falso per predefinito
     */
    default boolean refusedReadTransaction(java.sql.SQLException error) {
        return false;
    }

    /**
     * Come questo motore manda le righe di un risultato: righe per viaggio,
     * proprietà del driver consigliate e condizione dei cursori lato server. Il predefinito è {@link
     * FetchStrategy#DEFAULT}, prudente.
     *
     * @return la strategia, mai {@code null}
     */
    default FetchStrategy fetchStrategy() {
        return FetchStrategy.DEFAULT;
    }

    /**
     * Un'istruzione leggera che tiene viva la connessione e controlla che
     * risponda. Il predefinito è {@code SELECT 1}.
     */
    default String keepAliveQuery() {
        return "SELECT 1";
    }

    // ---------------------------------------------------------------------
    // Strumenti: lock, statistiche, backup e ripristino

    /**
     * I deadlock che il server ricorda e i file che li descrivono; vuoto se il
     * motore non dà un rapporto leggibile.
     */
    default Optional<deer.client.db.deadlock.DeadlockDialect> deadlocks() {
        return Optional.empty();
    }

    /**
     * La query che elenca i lock del server, con le colonne che il motore
     * ha (qualunque numero e nome): la finestra le mostra come sono.
     *
     * @return la query, vuota se il motore non espone i lock
     */
    default Optional<String> locksQuery() {
        return Optional.empty();
    }

    /** Stato, attese, controlli, parametri e registro del server; vuoto dove non si leggono. */
    default deer.client.db.monitor.ServerMonitor monitor() {
        return deer.client.db.monitor.ServerMonitor.NONE;
    }

    /**
     * La query delle statistiche del server per la dashboard. Restituisce una
     * riga con tre colonne numeriche, in quest'ordine: sessioni attive,
     * transazioni confermate e annullate dall'avvio (cumulative), letture
     * dall'avvio (cumulative, blocchi o righe a seconda del motore). Le
     * colonne cumulative diventano «al secondo» nella dashboard.
     *
     * @return la query, vuota se il motore non le espone
     */
    default Optional<String> statsQuery() {
        return Optional.empty();
    }

    /**
     * Il programma del motore che salva un database in un file, se c'è.
     *
     * @return il programma con gli argomenti, vuoto se il motore non ne ha uno
     */
    default Optional<NativeTool> backupTool() {
        return Optional.empty();
    }

    /** Il backup fatto dal server con SQL, vuoto se il motore non lo ha. */
    default Optional<deer.client.db.backup.ServerBackup> serverBackup() {
        return Optional.empty();
    }

    /** Data Pump e RMAN, vuoto se il motore non li ha. */
    default Optional<deer.client.db.backup.DataPump> dataPump() {
        return Optional.empty();
    }

    /** Un errore del programma di backup riconoscibile da una riga di uscita. */
    default Optional<Explanation> backupToolProblem(String line) {
        return Optional.empty();
    }

    /**
     * Il programma del motore che ripristina un file scritto da {@link #backupTool()}.
     *
     * @return il programma con gli argomenti, vuoto se il motore non ne ha uno
     */
    default Optional<NativeTool> restoreTool() {
        return Optional.empty();
    }

    /**
     * Il programma che ripristina proprio questo file, per i motori che ne hanno più d'uno secondo il
     * formato. Il file si legge: non va chiamato dal thread dell'interfaccia.
     *
     * @param profile la connessione in cui si ripristina
     * @param file il file di backup scelto, che può anche non esistere
     * @return come {@link #restoreTool()}, se il formato del file non ne chiede un altro
     * @throws IOException se il file c'è ma non si legge
     */
    default Optional<NativeTool> restoreTool(ConnectionProfile profile, Path file) throws IOException {
        return restoreTool();
    }

    /**
     * Vero se il file è un backup di {@link #backupTool()} interrotto prima della fine. Gli strumenti lo
     * ripristinano senza errori fin dove arriva: chi ripristina va avvisato. Il file si legge: non va
     * chiamato dal thread dell'interfaccia.
     *
     * @param file il file scelto
     * @return falso per predefinito, e se il file non è un backup che il motore riconosce
     * @throws IOException se il file c'è ma non si legge
     */
    default boolean interruptedBackup(Path file) throws IOException {
        return false;
    }

    // ---------------------------------------------------------------------
    // Copia di tabelle tra database

    /**
     * Il tipo di colonna di questo dialetto per un tipo JDBC, quando una
     * tabella si crea copiandola da un altro database: il nome del tipo
     * d'origine non vale qui. Il predefinito usa i nomi dello standard SQL,
     * con {@code CLOB} e {@code BLOB} per testi e dati binari lunghi.
     *
     * @param jdbcType il tipo, da {@link java.sql.Types}
     * @param size dimensione o precisione d'origine, 0 se non nota
     * @param scale scala d'origine
     * @return il tipo completo, con dimensione se serve
     */
    default String portableColumnType(int jdbcType, int size, int scale) {
        return DdlWriter.portableType(jdbcType, size, scale, "CLOB", "BLOB");
    }

    /**
     * Il tipo di colonna di questo dialetto per un tipo astratto del modello
     * logico (ADR 0024). Il predefinito passa da {@link #portableColumnType};
     * un plugin con tipi propri per UUID, JSON o testi lunghi li dà qui.
     */
    default String columnTypeOf(LogicalType type) {
        return LogicalType.portable(this, type);
    }

    /** Un limite del tipo logico che il motore perde quando usa {@link #columnTypeOf}. */
    default Optional<Explanation> modelTypeLimit(LogicalType type, String table, String column) {
        return Optional.empty();
    }

    /**
     * Il tipo astratto di una colonna letta dal catalogo, per ricavare un
     * modello da uno schema esistente; vuoto se il modello non ha un tipo
     * corrispondente. Il predefinito usa {@link LogicalType#fromColumn}.
     */
    default Optional<LogicalType> logicalTypeOf(ColumnDef column) {
        return LogicalType.fromColumn(column);
    }

    /**
     * Vero se il valore predefinito di una colonna letta dal catalogo è quello scritto in {@code written}, anche se
     * il motore lo riscrive a modo suo. Il predefinito non conta le maiuscole fuori dagli apici, e conta
     * assente e vuoto come la stessa cosa.
     */
    default boolean sameDefault(ColumnDef column, String written) {
        String read = column.defaultValue() == null ? "" : column.defaultValue().strip();
        return SqlNames.foldCase(read).equals(SqlNames.foldCase(written == null ? "" : written.strip()));
    }

    /**
     * Le funzioni tipiche del dialetto, oltre a quelle comuni a quasi tutti i
     * database, da proporre nell'autocompletamento: nome in maiuscolo e
     * descrizione breve. Vuota se il plugin non ne aggiunge.
     *
     * @return nome e descrizione di ogni funzione
     */
    default java.util.Map<String, deer.client.core.Explanation> sqlFunctions() {
        return java.util.Map.of();
    }

    /**
     * Il letterale SQL di un valore letto da una colonna, da scrivere in uno
     * script generato («Mostra SQL», sincronizzazione dei dati, dati di prova). Il
     * predefinito scrive {@code NULL}, i numeri così come sono, le stringhe
     * con {@link #stringLiteral}, i booleani come {@code TRUE}/{@code FALSE},
     * date e ore con i letterali dello standard ({@code DATE '…'},
     * {@code TIME '…'}, {@code TIMESTAMP '…'}) e i binari come {@code X'…'}.
     * Una stringa destinata a una colonna numerica che è un numero si scrive
     * come numero. Un motore che scrive questi valori in un altro modo lo
     * ridefinisce, aiutandosi con {@link #temporalText(Object)},
     * {@link #zonedLiteral(Object)} e {@link #hex(byte[])}.
     *
     * @param value il valore, anche {@code null}
     * @param jdbcType il tipo {@link java.sql.Types} della colonna di destinazione
     * @throws IllegalArgumentException se il valore non si può scrivere come letterale sicuro
     */
    default String valueLiteral(Object value, int jdbcType) {
        if (value == null) {
            return "NULL";
        }
        if (value instanceof Boolean b) {
            return b ? "TRUE" : "FALSE";
        }
        if (value instanceof byte[] bytes) {
            return "X'" + hex(bytes) + "'";
        }
        String number = numberText(value, jdbcType);
        if (number != null) {
            return number;
        }
        String temporal = temporalText(value);
        if (temporal != null) {
            String keyword = value instanceof java.sql.Date || value instanceof java.time.LocalDate ? "DATE"
                    : value instanceof java.sql.Time || value instanceof java.time.LocalTime
                            || value instanceof java.time.OffsetTime ? "TIME" : "TIMESTAMP";
            return keyword + " '" + temporal + "'";
        }
        return stringLiteral(value.toString());
    }

    /**
     * Come {@link #valueLiteral}, per l'SQL che si mostra, si copia o si apre in un editor: i caratteri di
     * controllo che lì si perderebbero li scrive {@link #controlLiteral}.
     *
     * @throws IllegalArgumentException se il valore non si può scrivere senza cambiarlo
     */
    default String shownLiteral(Object value, int jdbcType) {
        String literal = valueLiteral(value, jdbcType);
        return ControlCharacters.in(literal) ? shownTextLiteral(value.toString(), jdbcType) : literal;
    }

    /**
     * Il testo di un numero da scrivere in SQL: un {@link Number} finito, o una
     * stringa che è un numero se la colonna è numerica; {@code null} se il
     * valore non è un numero.
     *
     * @throws IllegalArgumentException per un numero non finito
     */
    static String numberText(Object value, int jdbcType) {
        if (value instanceof Number n) {
            if (n instanceof Double d && (d.isNaN() || d.isInfinite())
                    || n instanceof Float f && (f.isNaN() || f.isInfinite())) {
                throw new ExplainedArgumentException(Explanation.of(DbProblem.NOT_FINITE, n));
            }
            if (n instanceof java.math.BigDecimal b) {
                return b.toPlainString();
            }
            return new java.math.BigDecimal(n.toString()).toPlainString();
        }
        if (value instanceof String s && numericType(jdbcType)) {
            try {
                return new java.math.BigDecimal(s.strip()).toPlainString();
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /** Vero per i tipi {@link java.sql.Types} numerici. */
    static boolean numericType(int jdbcType) {
        return switch (jdbcType) {
            case java.sql.Types.TINYINT, java.sql.Types.SMALLINT, java.sql.Types.INTEGER, java.sql.Types.BIGINT,
                    java.sql.Types.FLOAT, java.sql.Types.REAL, java.sql.Types.DOUBLE, java.sql.Types.NUMERIC,
                    java.sql.Types.DECIMAL -> true;
            default -> false;
        };
    }

    /**
     * Il testo ISO di una data o di un'ora, con lo spazio tra data e ora
     * ({@code 2026-01-31 10:15:00}); {@code null} se il valore non è una data
     * o un'ora.
     */
    static String temporalText(Object value) {
        return switch (value) {
            case java.sql.Timestamp ts -> iso(ts.toLocalDateTime());
            case java.sql.Date d -> d.toLocalDate().toString();
            case java.sql.Time t -> t.toLocalTime().toString();
            case java.time.LocalDate d -> d.toString();
            case java.time.LocalTime t -> t.toString();
            case java.time.LocalDateTime t -> iso(t);
            case java.time.OffsetDateTime t -> iso(t.toLocalDateTime()) + t.getOffset();
            case java.time.OffsetTime t -> t.toString();
            case java.time.Instant i -> iso(java.time.LocalDateTime.ofInstant(i, java.time.ZoneOffset.UTC)) + "+00:00";
            case null, default -> null;
        };
    }

    /**
     * Il letterale di un istante o di un'ora con lo scostamento, per i motori in
     * cui {@code TIMESTAMP '…'} e {@code TIME '…'} sono sempre senza fuso e lo
     * scostamento scritto dentro si perde; {@code null} per ogni altro valore.
     */
    static String zonedLiteral(Object value) {
        return switch (value) {
            case java.time.OffsetDateTime t -> "TIMESTAMP WITH TIME ZONE '" + temporalText(t) + "'";
            case java.time.Instant i -> "TIMESTAMP WITH TIME ZONE '" + temporalText(i) + "'";
            case java.time.OffsetTime t -> "TIME WITH TIME ZONE '" + temporalText(t) + "'";
            case null, default -> null;
        };
    }

    private static String iso(java.time.LocalDateTime t) {
        String time = t.toLocalTime().toString();
        return t.toLocalDate() + " " + (time.length() == 5 ? time + ":00" : time);
    }

    /** I byte in esadecimale minuscolo. */
    static String hex(byte[] bytes) {
        return java.util.HexFormat.of().formatHex(bytes);
    }

    /**
     * Una {@code SELECT} con al più {@code limit} righe, nella sintassi del
     * limite di questo motore. La {@code SELECT} è scritta da chi chiama (per
     * esempio il costruttore visuale di query), senza punto e virgola finale.
     * Il predefinito aggiunge {@code LIMIT n} in fondo; un motore che scrive il
     * limite in un altro modo ({@code FETCH FIRST}, {@code TOP}) lo ridefinisce.
     *
     * @param select la {@code SELECT}, senza limite
     * @param limit le righe massime; zero o meno per nessun limite
     */
    default String limitRows(String select, int limit) {
        String query = stripTerminator(select);
        if (limit <= 0) {
            return query;
        }
        return query + (query.contains("\n") ? "\n" : " ") + "LIMIT " + limit;
    }

    /**
     * Il nome del dialetto SQL, come lo si scrive a chi deve produrre SQL per
     * questo database (l'assistente AI). Per i plugin che non lo dicono, il
     * nome del database.
     */
    default String sqlDialectName() {
        return displayName();
    }

    /**
     * L'istruzione che imposta il commento di una tabella o vista: serve a
     * salvare come {@code COMMENT} la descrizione scritta dall'assistente AI,
     * dopo che l'utente l'ha vista. La versione predefinita usa
     * {@code COMMENT ON TABLE}, {@code VIEW} e {@code MATERIALIZED VIEW}.
     *
     * @param node la tabella o vista
     * @param comment il testo del commento
     * @return vuoto se il database, o quel tipo di oggetto, non ha commenti
     */
    default Optional<String> commentSql(MetaNode node, String comment) {
        String kind = switch (node.kind()) {
            case TABLE -> "TABLE";
            case VIEW -> "VIEW";
            case MATERIALIZED_VIEW -> "MATERIALIZED VIEW";
            default -> null;
        };
        return kind == null ? Optional.empty()
                : Optional.of("COMMENT ON " + kind + " " + qualified(node) + " IS " + stringLiteral(comment));
    }

    /**
     * L'istruzione che imposta il commento di una colonna: serve a salvare
     * come {@code COMMENT} una nota scritta sulla colonna, dopo che l'utente
     * l'ha vista e confermata. La versione predefinita usa
     * {@code COMMENT ON COLUMN}, ma solo se il database commenta anche la
     * tabella ({@link #commentSql}): chi non ha commenti non ne ha nemmeno
     * sulle colonne.
     *
     * @param table la tabella o vista della colonna
     * @param column il nome della colonna
     * @param comment il testo del commento
     * @return vuoto se il database, o quel tipo di oggetto, non ha commenti di colonna
     */
    default Optional<String> columnCommentSql(MetaNode table, String column, String comment) {
        if (commentSql(table, comment).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of("COMMENT ON COLUMN " + qualified(table) + "." + quoteIdentifier(column) + " IS "
                + stringLiteral(comment));
    }

    /**
     * La tabella da cui viene il risultato di una query, se è una lettura da
     * una sola tabella: serve a rendere modificabile il risultato di un
     * editor SQL. La versione predefinita legge il testo con
     * {@link deer.client.sql.SingleTableSelect}; un plugin può restringerla
     * (restituendo vuoto) o usare ciò che il suo driver sa della query.
     *
     * @param sql il testo eseguito
     * @return vuoto se il risultato non viene da una sola tabella
     */
    default Optional<deer.client.sql.SingleTableSelect> singleTableSource(String sql) {
        return deer.client.sql.SingleTableSelect.parse(sql, flavor());
    }

    // ---------------------------------------------------------------------
    // Analisi dei risultati sul server: grafici, profilo delle colonne, geometrie

    /**
     * La query dell'utente come tabella derivata, con il suo alias
     * ({@link AnalysisSql#ALIAS}), da mettere dopo {@code FROM}. Il
     * predefinito è {@code (query) deer_q}; un motore che non accetta un
     * {@code ORDER BY} dentro una tabella derivata lo ridefinisce.
     *
     * @param query la query, con o senza il punto e virgola finale
     */
    default String derivedTable(String query) {
        return AnalysisSql.derived(query);
    }

    /**
     * La query con le stesse righe e le colonne chiamate {@code names}, in
     * ordine: serve quando due colonne hanno lo stesso nome e fuori dalla
     * query non si possono distinguere. Il predefinito è quello dello
     * standard, {@code SELECT * FROM (query) deer_q (nomi)}; un motore che non
     * accetta i nomi lì usa {@link AnalysisSql#renamedWithCte}.
     *
     * @param query la query, con o senza il punto e virgola finale
     * @param names un nome per ogni colonna, non quotati e tutti diversi ({@link AnalysisSql#uniqueNames})
     */
    default String renamedColumnsQuery(String query, List<String> names) {
        return AnalysisSql.renamed(this, query, names);
    }

    /**
     * La query con al massimo {@code rows} righe. Il predefinito aggiunge
     * {@code LIMIT n}.
     *
     * @param query una query senza limite, che finisce con l'eventuale {@code ORDER BY}
     * @param rows righe massime, almeno 1
     */
    default String analysisLimit(String query, int rows) {
        return DatabasePlugin.stripTerminator(query) + "\nLIMIT " + Math.max(1, rows);
    }

    /**
     * Raggruppa sul server il risultato di una query: {@code GROUP BY} sulle
     * colonne date e una funzione per ogni colonna da aggregare, ordinato per
     * le colonne di raggruppamento. La media si calcola in virgola mobile.
     *
     * @param query la query dell'utente, che diventa una tabella derivata
     * @param groupBy le colonne del risultato da raggruppare, non quotate
     * @param values le colonne da aggregare
     */
    default String aggregateQuery(String query, List<String> groupBy, List<AggregateColumn> values) {
        return AnalysisSql.aggregate(this, query, groupBy, values);
    }

    /**
     * Il profilo di una colonna del risultato in una riga: righe, valori non
     * {@code NULL}, valori distinti, minimo, massimo e, se {@code numeric},
     * la media.
     */
    default String columnProfileQuery(String query, String column, boolean numeric) {
        return AnalysisSql.profile(this, query, column, numeric);
    }

    /** I {@code limit} valori più frequenti della colonna, con il conteggio, dal più frequente. */
    default String topValuesQuery(String query, String column, int limit) {
        return AnalysisSql.topValues(this, query, column, limit);
    }

    /**
     * L'istogramma di una colonna numerica: per ogni classe (numero intero da
     * 0, la classe {@code k} copre {@code [min + k·width, min + (k+1)·width)}),
     * quante righe ci cadono.
     */
    default String histogramQuery(String query, String column, double min, double width) {
        return AnalysisSql.histogram(this, query, column, min, width);
    }

    /**
     * L'espressione che arrotonda per difetto un numero non negativo, per le
     * classi dell'istogramma. Il predefinito è {@code FLOOR(expr)}.
     */
    default String histogramBucket(String expression) {
        return "FLOOR(" + expression + ")";
    }

    /**
     * Vero se il tipo di colonna, come lo chiama il database, è una geometria
     * che {@link #spatialAsWkt(String)} sa leggere come testo WKT. Il
     * predefinito non ne conosce nessuna.
     *
     * @param typeName il nome del tipo dai metadati del risultato
     */
    default boolean isSpatialType(String typeName) {
        return false;
    }

    /**
     * L'espressione che legge una colonna geometrica come WKT. Il predefinito
     * la lascia com'è.
     *
     * @param quotedColumn la colonna, già quotata
     */
    default String spatialAsWkt(String quotedColumn) {
        return quotedColumn;
    }

    /**
     * Rilegge il risultato di una query con le colonne geometriche scritte
     * come WKT ({@link #spatialAsWkt(String)}) e le altre come sono.
     *
     * @param query la query dell'utente
     * @param columns tutte le colonne del risultato, nell'ordine
     * @param spatialColumns quelle da leggere come WKT
     */
    default String spatialWktQuery(String query, List<String> columns, java.util.Set<String> spatialColumns) {
        return AnalysisSql.spatialWkt(this, query, columns, spatialColumns);
    }

    // ------------------------------------------------------------------
    // Griglia: editor dei tipi speciali e dizionari delle chiavi esterne

    /**
     * Il genere di un valore per gli editor speciali della griglia: lista per
     * gli array, «Genera» per gli UUID, intervalli, JSON validato. Il
     * predefinito guarda il tipo JDBC e i nomi di tipo più diffusi; un plugin
     * lo ridefinisce per i nomi del suo motore.
     *
     * @param jdbcType tipo {@link java.sql.Types} della colonna
     * @param typeName nome del tipo nel database, anche {@code null}
     */
    default ValueKind valueKind(int jdbcType, String typeName) {
        return ValueKind.standard(jdbcType, typeName);
    }

    /**
     * Il carattere che divide gli elementi nel testo di un array di questo tipo: l'editor a lista lo usa per
     * dividerli e ricomporli. La virgola, salvo i tipi che ne hanno un altro.
     *
     * @param typeName nome del tipo della colonna array, anche {@code null}
     */
    default char arrayDelimiter(String typeName) {
        return ',';
    }

    /**
     * I valori ammessi delle colonne enumerate di una tabella, per colonna e
     * nell'ordine del tipo: la griglia li offre in una lista a scelta. Il
     * predefinito non ne conosce: un plugin lo ridefinisce se il motore ha
     * tipi o colonne enumerate.
     *
     * @param connection connessione in sola lettura dei metadati
     * @param table la tabella
     */
    default java.util.Map<String, List<String>> enumValues(Connection connection, MetaNode table)
            throws SQLException {
        return java.util.Map.of();
    }

    /**
     * La query che legge, in un colpo solo, le descrizioni di più chiavi di
     * una tabella: la griglia la usa per mostrare accanto a una chiave esterna
     * la colonna descrittiva della riga puntata. Ha un segnaposto {@code ?}
     * per ogni colonna di ogni chiave, chiave dopo chiave; restituisce le
     * colonne della chiave e poi la descrizione.
     *
     * @param table la tabella puntata
     * @param keyColumns le colonne della chiave nella tabella puntata
     * @param descriptionColumn la colonna descrittiva
     * @param keys quante chiavi cercare (almeno una)
     */
    default String lookupQuery(MetaNode table, List<String> keyColumns, String descriptionColumn, int keys) {
        if (keyColumns.isEmpty() || keys < 1) {
            throw new IllegalArgumentException("servono almeno una colonna e una chiave");
        }
        List<String> quoted = keyColumns.stream().map(this::quoteIdentifier).toList();
        StringBuilder sql = new StringBuilder("SELECT ").append(String.join(", ", quoted)).append(", ")
                .append(quoteIdentifier(descriptionColumn)).append(" FROM ").append(qualified(table)).append(" WHERE ");
        if (quoted.size() == 1) {
            sql.append(quoted.getFirst()).append(" IN (").append(String.join(", ",
                    java.util.Collections.nCopies(keys, "?"))).append(')');
        } else {
            String one = "(" + String.join(" AND ", quoted.stream().map(q -> q + " = ?").toList()) + ")";
            sql.append(String.join(" OR ", java.util.Collections.nCopies(keys, one)));
        }
        return sql.toString();
    }

    // ---------------------------------------------------------------------
    // Analisi: statistiche delle tabelle, dashboard, crescita nel tempo

    /**
     * La query delle statistiche di tutte le tabelle dell'utente nel database
     * corrente, senza parametri. Restituisce quattro colonne, in quest'ordine:
     * schema (anche {@code NULL}), nome della tabella, righe stimate dai
     * metadati (anche {@code NULL}) e spazio occupato in byte, indici compresi
     * se il motore li conta (anche {@code NULL}). Le stime vengono dal
     * catalogo: non si contano le righe. Serve alla crescita nel tempo, alla
     * mappa del database e alla dashboard «Tabelle».
     *
     * @return la query, vuota se il motore non ha statistiche nel catalogo:
     *     allora si usano {@link #estimateTableRows} e {@link #tableSizeQuery()}
     *     tabella per tabella
     */
    default Optional<String> tableStatsQuery() {
        return Optional.empty();
    }

    /**
     * Le tabelle più grandi, per la dashboard «Tabelle»: le quattro colonne
     * di {@link #tableStatsQuery()} (schema, tabella, righe stimate, byte),
     * ordinate per righe, al più {@code limit} righe.
     *
     * @param limit righe massime
     * @return la query, vuota se il motore non ha statistiche nel catalogo
     */
    default Optional<String> largestTablesQuery(int limit) {
        return AnalysisSql.topTables(this, 3, limit);
    }

    /**
     * Come {@link #largestTablesQuery}, ma ordinate per byte: per la
     * dashboard «Server», che mostra lo spazio.
     *
     * @param limit righe massime
     * @return la query, vuota se il motore non ha statistiche nel catalogo
     */
    default Optional<String> biggestTablesQuery(int limit) {
        return AnalysisSql.topTables(this, 4, limit);
    }

    /**
     * Che cosa aggiungere a {@code ORDER BY … DESC} perché i {@code NULL}
     * vengano in fondo. Vuoto per i motori che lo fanno già.
     */
    default String nullsLast() {
        return "";
    }

    /**
     * Vero se in {@code ORDER BY} crescente, senza altro, i {@code NULL} vengono dopo tutti gli altri
     * valori. Un motore così deve accettare {@code NULLS FIRST}: il confronto dei dati lo scrive
     * quando l'altra parte li mette per primi.
     */
    default boolean ascendingNullsLast() {
        return false;
    }

    /** L'espressione che ordina una colonna chiave per il confronto dei dati. */
    default String dataCompareOrderKey(String column) {
        return quoteIdentifier(column);
    }

    /**
     * La percentuale di letture servite dalla cache del server, dall'avvio:
     * una riga con un numero tra 0 e 100. Serve alla dashboard «Server».
     *
     * @return la query, vuota se il motore non la espone
     */
    default Optional<String> cacheHitQuery() {
        return Optional.empty();
    }

    /**
     * Lo spazio occupato dal database corrente, in byte: una riga con un
     * numero. Serve alla dashboard «Server».
     *
     * @return la query, vuota se il motore non lo dice
     */
    default Optional<String> databaseSizeQuery() {
        return Optional.empty();
    }

    /**
     * Un segno che cambia quando cambia la struttura dello schema: la copia
     * locale del catalogo rilegge solo gli schemi con un segno nuovo. Vuoto se
     * il motore non sa dirlo in modo affidabile: si rilegge tutto.
     */
    default String catalogStamp(java.sql.Connection connection, String catalog, String schema)
            throws java.sql.SQLException {
        return "";
    }
}
