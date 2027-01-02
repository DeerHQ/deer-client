package deer.client.db.admin;

import deer.client.db.MetaNode;
import deer.client.db.ObjectFolder;
import deer.client.core.Secret;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * L'amministrazione di un motore: utenti e ruoli, privilegi, manutenzione,
 * partizioni, oggetti e viste del server, indici inutilizzati e query lente.
 * Un plugin lo restituisce da {@link deer.client.db.DatabasePlugin#admin()};
 * ogni metodo ha un predefinito vuoto, così un motore dichiara solo ciò che
 * sa fare. L'interfaccia non nomina mai un motore: chiede qui l'SQL e lo
 * mostra prima di eseguirlo.
 *
 * <p>I metodi che scrivono SQL non lo eseguono. Quelli che leggono ricevono
 * una connessione aperta e non la chiudono.
 */
public interface AdminDialect {

    /** Il dialetto di un motore senza amministrazione. */
    AdminDialect NONE = new AdminDialect() {};

    /** La storia delle query che il server conserva; vuoto se il motore non ne ha. */
    default java.util.Optional<ServerQueryHistory> serverQueryHistory() {
        return java.util.Optional.empty();
    }

    // ------------------------------------------------------------------ database e server

    /** La gestione dei database e dei parametri del server, se il motore la offre. */
    default java.util.Optional<DatabaseManagement> management() {
        return java.util.Optional.empty();
    }

    /** La storia delle prestazioni, se il server ne conserva una che si sappia leggere. */
    default Optional<deer.client.db.history.PerformanceHistory> performanceHistory() {
        return Optional.empty();
    }

    // ------------------------------------------------------------------ utenti e ruoli

    /** Vero se il motore ha utenti e ruoli che si gestiscono da qui. */
    default boolean supportsRoles() {
        return false;
    }

    /** Che cosa l'editor di utenti e ruoli può chiedere. */
    default RoleFeatures roleFeatures() {
        return RoleFeatures.NONE;
    }

    /** Le opzioni che si accendono e si spengono, nell'ordine in cui mostrarle. */
    default List<RoleOption> roleOptions() {
        return List.of();
    }

    /**
     * Gli utenti e i ruoli del server, in ordine di nome. Un motore che non
     * li ha restituisce una lista vuota.
     *
     * @throws SQLException se il catalogo non si legge, per esempio per i permessi
     */
    default List<RoleInfo> roles(Connection connection) throws SQLException {
        return List.of();
    }

    /**
     * I nomi dei ruoli forniti dal motore, che {@link #roles} non elenca ma
     * che si possono assegnare. In ordine di nome.
     *
     * @throws SQLException se il catalogo non si legge, per esempio per i permessi
     */
    default List<String> builtInRoles(Connection connection) throws SQLException {
        return List.of();
    }

    /**
     * Crea un utente o un ruolo. La password, se c'è, compare solo in
     * {@link AdminStatement#sql()}.
     *
     * @throws IllegalArgumentException se la richiesta non è valida (nome vuoto, data sbagliata)
     */
    default List<AdminStatement> createRole(RoleSpec spec) {
        throw new UnsupportedOperationException("Utenti e ruoli non si creano da qui per questo database.");
    }

    /**
     * Le istruzioni che portano un utente o un ruolo da {@code current} a
     * {@code wanted}; vuota se non cambia nulla.
     */
    default List<AdminStatement> alterRole(RoleInfo current, RoleSpec wanted) {
        throw new UnsupportedOperationException("Utenti e ruoli non si modificano da qui per questo database.");
    }

    /** Toglie un utente o un ruolo. */
    default List<AdminStatement> dropRole(RoleInfo role) {
        throw new UnsupportedOperationException("Utenti e ruoli non si tolgono da qui per questo database.");
    }

    // ------------------------------------------------------------------ permessi

    /** Come i permessi chiamano chi li riceve: di solito è il nome. */
    default String grantee(RoleInfo role) {
        return role.name();
    }

    /** Utenti senza accesso, ruoli del server e ruoli applicazione. */
    default List<PrincipalAction> principalActions() {
        return List.of();
    }

    /**
     * @param member l'accesso da aggiungere o togliere da un ruolo del server
     * @param password solo per un ruolo applicazione
     */
    default AdminStatement principal(PrincipalAction action, String name, String member,
            Secret password) {
        throw new UnsupportedOperationException();
    }

    /** I livelli su cui si concede; vuota se i permessi non si gestiscono da qui. */
    default List<PermissionLevel> permissionLevels() {
        return List.of();
    }

    /** I privilegi di un livello. */
    default List<String> privileges(PermissionLevel level) {
        return List.of();
    }

    /** Vero se il motore ha i divieti. */
    default boolean supportsDeny() {
        return false;
    }

    /** I ruoli che ogni utente ha senza che gli siano assegnati. */
    default List<String> implicitRoles() {
        return List.of();
    }

    /** Vero per un privilegio o un ruolo che dà molto potere: l'interfaccia lo evidenzia. */
    default boolean powerful(String privilege) {
        return false;
    }

    /** I permessi, i divieti e le appartenenze che chi è collegato può leggere. */
    default PermissionList permissions(Connection connection) throws SQLException {
        return new PermissionList(List.of(), java.util.Map.of(), false);
    }

    /**
     * Concede, vieta o revoca un privilegio.
     *
     * @param grantable con la possibilità di concederlo ad altri; non conta per revoca e divieto
     * @throws IllegalArgumentException se il motore non lo prevede o mancano i nomi
     */
    default AdminStatement permission(PermissionAction action, Securable on, String privilege, String grantee,
            boolean grantable) {
        throw new UnsupportedOperationException("I permessi non si gestiscono da qui per questo database.");
    }

    // ------------------------------------------------------------------ impostazioni e accessi

    /** Le impostazioni di un utente che il motore ha. */
    default List<AccountSetting> accountSettings() {
        return List.of();
    }

    /**
     * Cambia un'impostazione di un utente.
     *
     * @param value lo schema, il profilo, il tablespace o i ruoli separati da virgole
     * @param quota per {@link AccountSetting#QUOTA}: {@code 100M}, {@code 2G} o {@code UNLIMITED}
     */
    default AdminStatement accountSetting(AccountSetting setting, String user, String value, String quota) {
        throw new UnsupportedOperationException("L'impostazione non si cambia da qui per questo database.");
    }

    /** I limiti che un profilo può avere; vuota se il motore non ha profili. */
    default List<String> profileLimits() {
        return List.of();
    }

    /** Crea un profilo con i limiti indicati. */
    default AdminStatement createProfile(String name, java.util.Map<String, String> limits) {
        throw new UnsupportedOperationException("I profili non si creano da qui per questo database.");
    }

    /** Come si identifica un accesso del server; vuota se il motore non ha accessi separati. */
    default List<LoginSpec.Kind> loginKinds() {
        return List.of();
    }

    /** Crea un accesso del server; la password compare solo in {@link AdminStatement#sql()}. */
    default AdminStatement createLogin(LoginSpec spec) {
        throw new UnsupportedOperationException("Gli accessi non si creano da qui per questo database.");
    }

    /**
     * Le istruzioni di un'azione su un accesso.
     *
     * @param user il nome dell'utente del database, per {@code CREATE_USER} e {@code MAP_USER}
     */
    default List<AdminStatement> loginAction(LoginAction action, String login, String user) {
        throw new UnsupportedOperationException("Gli accessi non si gestiscono da qui per questo database.");
    }

    // ------------------------------------------------------------------ privilegi

    /** I privilegi su una tabella, colonne della matrice dei privilegi; vuota se non si concedono da qui. */
    default List<String> tablePrivileges() {
        return List.of();
    }

    /**
     * I privilegi diretti di un utente o di un ruolo sulle tabelle e viste di
     * uno schema (o di un catalogo, nei motori senza schemi).
     *
     * @param catalog il catalogo, o {@code null}
     * @param schema lo schema, o {@code null}
     */
    default List<ObjectPrivilege> privilegesOf(Connection connection, String catalog, String schema, RoleInfo role)
            throws SQLException {
        return List.of();
    }

    /** Concede un privilegio su una tabella o vista. */
    default AdminStatement grant(MetaNode object, String privilege, RoleInfo grantee) {
        throw new UnsupportedOperationException("I privilegi non si concedono da qui per questo database.");
    }

    /** Revoca un privilegio su una tabella o vista. */
    default AdminStatement revoke(MetaNode object, String privilege, RoleInfo grantee) {
        throw new UnsupportedOperationException("I privilegi non si revocano da qui per questo database.");
    }

    // ------------------------------------------------------------------ manutenzione

    /** Le operazioni di manutenzione per un tipo di oggetto. */
    default List<MaintenanceTask> maintenanceTasks(MaintenanceScope scope) {
        return List.of();
    }

    /**
     * Le istruzioni di un'operazione di manutenzione.
     *
     * @param task un'operazione di {@link #maintenanceTasks}
     * @param options le varianti accese, tra quelle di {@link MaintenanceTask#options()}
     * @param target la tabella o l'indice, o {@code null} per il database intero
     * @throws IllegalArgumentException se l'operazione non vale per quell'oggetto
     */
    default List<String> maintenanceSql(MaintenanceTask task, Set<String> options, MetaNode target) {
        throw new IllegalArgumentException("Operazione di manutenzione sconosciuta: " + task.id());
    }

    // ------------------------------------------------------------------ vincoli e trigger

    /** Vincoli e trigger con il loro stato, vuoto se il motore non li gestisce da qui. */
    default Optional<ConstraintSupport> constraints() {
        return Optional.empty();
    }

    /** La manutenzione che parte da una misura, se il motore la descrive. */
    default Optional<Upkeep> upkeep() {
        return Optional.empty();
    }

    // ------------------------------------------------------------------ partizioni

    /** Come si leggono le partizioni, vuoto se il motore non le mostra. */
    default Optional<PartitionSupport> partitions() {
        return Optional.empty();
    }

    /**
     * Crea una partizione della tabella.
     *
     * @param bounds i limiti nella sintassi del motore, come in {@link PartitionSupport#boundsHint()}
     */
    default String createPartitionSql(MetaNode table, String name, String bounds) {
        throw new UnsupportedOperationException("Le partizioni non si creano da qui per questo database.");
    }

    /** Aggancia una tabella esistente come partizione. */
    default String attachPartitionSql(MetaNode table, MetaNode partition, String bounds) {
        throw new UnsupportedOperationException("Le partizioni non si agganciano da qui per questo database.");
    }

    /** Stacca una partizione, che resta come tabella a sé. */
    default String detachPartitionSql(MetaNode table, MetaNode partition) {
        throw new UnsupportedOperationException("Le partizioni non si staccano da qui per questo database.");
    }

    /** Toglie una partizione con i suoi dati. */
    default String dropPartitionSql(MetaNode table, MetaNode partition) {
        throw new UnsupportedOperationException("Le partizioni non si tolgono da qui per questo database.");
    }

    // ------------------------------------------------------------------ job del server

    /** I job che girano nel server, vuoto se il motore non li ha. */
    default Optional<deer.client.db.jobs.ServerJobs> jobs() {
        return Optional.empty();
    }

    // ------------------------------------------------------------------ azioni sugli oggetti

    /**
     * I moduli di creazione o modifica per un nodo: la cartella di un tipo o
     * un oggetto. Le istruzioni si mostrano prima di eseguirle.
     */
    default List<ObjectForm> forms(MetaNode node) {
        return List.of();
    }

    /** Stato, data di modifica e altre proprietà degli oggetti di una cartella, con una query sola. */
    default java.util.Optional<FolderProperties> folderProperties(MetaNode folder) {
        return java.util.Optional.empty();
    }

    /** Le azioni senza modulo su un oggetto, per esempio la prova di un collegamento. */
    default List<ObjectCommand> commands(MetaNode node) {
        return List.of();
    }

    // ------------------------------------------------------------------ oggetti e viste del server

    /**
     * Cartelle di oggetti del server, sotto la connessione e non sotto uno
     * schema: trigger di evento, job. La query non ha parametri.
     */
    default List<ObjectFolder> serverFolders() {
        return List.of();
    }

    /**
     * Il DDL di un oggetto di una cartella del server o di uno dei tipi di
     * oggetto dell'amministrazione ({@code TYPE}, {@code JOB}, {@code DB_LINK},
     * {@code QUEUE}, {@code PARTITION}).
     *
     * @return il DDL, vuoto se il dialetto non lo sa scrivere
     */
    default Optional<String> ddl(Connection connection, MetaNode node) throws SQLException {
        return Optional.empty();
    }

    /** Gli elenchi del server: estensioni, pubblicazioni, tablespace, privilegi predefiniti. */
    default List<ServerView> serverViews() {
        return List.of();
    }

    /** Installa un'estensione, nello schema dato se non è vuoto. */
    default String createExtensionSql(String name, String schema) {
        throw new UnsupportedOperationException("Le estensioni non si installano da qui per questo database.");
    }

    /** Toglie un'estensione. */
    default String dropExtensionSql(String name, boolean cascade) {
        throw new UnsupportedOperationException("Le estensioni non si tolgono da qui per questo database.");
    }

    /**
     * Crea una pubblicazione della replica logica.
     *
     * @param tables le tabelle qualificate ({@code schema.tabella}); vuota per tutte
     */
    default String createPublicationSql(String name, List<String> tables) {
        throw new UnsupportedOperationException("Le pubblicazioni non si creano da qui per questo database.");
    }

    /**
     * Crea una sottoscrizione. La stringa di connessione può contenere una
     * password: compare solo in {@link AdminStatement#sql()}.
     */
    default AdminStatement createSubscription(String name, String connection, List<String> publications) {
        throw new UnsupportedOperationException("Le sottoscrizioni non si creano da qui per questo database.");
    }

    /** Toglie una pubblicazione o una sottoscrizione, secondo l'elenco da cui viene. */
    default String dropReplicationSql(String viewId, String name) {
        throw new UnsupportedOperationException("Non si toglie da qui per questo database.");
    }

    /** La gestione dello spazio, vuoto se il motore non la offre. */
    default Optional<SpaceDialect> space() {
        return Optional.empty();
    }

    // ------------------------------------------------------------------ istanza

    /**
     * Le viste dell'istanza: repliche, redo, archivio, file di controllo, area di
     * recupero, database collegabili. Vuota se il motore non le ha.
     */
    default List<ServerView> instanceViews() {
        return List.of();
    }

    /** La query che elenca che cosa si perde con un'azione su una riga, da mostrare prima di confermarla. */
    default Optional<String> affectedQuery(String actionId, java.util.Map<String, String> row) {
        return Optional.empty();
    }

    /** Il caricamento di programmi dell'utente nel database. */
    default Optional<ProgramUpload> programUpload() {
        return Optional.empty();
    }

    /** I lavori lasciati a metà, uno per riga, da segnalare alla connessione. */
    default Optional<String> interruptedWorkQuery() {
        return Optional.empty();
    }

    /** Altre finestre di viste, ognuna con la sua voce nel menu di amministrazione. */
    default List<ServerPanel> panels() {
        return List.of();
    }

    /** I file di rete del motore, vuoto se non ne ha. */
    default Optional<NetworkFiles> networkFiles() {
        return Optional.empty();
    }

    /** L'offuscamento del sorgente, vuoto se il motore non lo sa fare. */
    default Optional<Obfuscation> obfuscation() {
        return Optional.empty();
    }

    /** Le aree di strumenti del server; azioni e avvisi si chiedono con l'identificatore della vista. */
    default List<ToolArea> toolAreas() {
        return List.of();
    }

    /** Le azioni di una vista dell'istanza. */
    default List<InstanceAction> instanceActions(String viewId) {
        return List.of();
    }

    /** Gli avvisi di una vista, dalle righe lette; ogni riga ha per chiave la colonna in maiuscolo. */
    default List<deer.client.core.Explanation> instanceWarnings(String viewId,
            List<java.util.Map<String, String>> rows) {
        return List.of();
    }

    // ------------------------------------------------------------------ indici e query

    /** Gli indici mai usati secondo le statistiche, vuoto se il motore non le tiene. */
    default Optional<UnusedIndexes> unusedIndexes() {
        return Optional.empty();
    }

    /** I piani conservati dal server, se il motore li sa fissare. */
    default Optional<PlanStore> planStore() {
        return Optional.empty();
    }

    /** L'uso di ogni indice, vuoto se il motore non lo conta. */
    default Optional<IndexUsage> indexUsage() {
        return Optional.empty();
    }

    /** Le query più costose, vuoto se il motore non ne tiene le statistiche. */
    default Optional<SlowQueries> slowQueries() {
        return Optional.empty();
    }

    /** Come si leggono i contatori delle query per confrontarli nel tempo, vuoto se il motore non li tiene. */
    default Optional<QueryHistory> queryHistory() {
        return Optional.empty();
    }

    /**
     * Come si legge il piano di una query per il consigliere, vuoto se il
     * plugin non lo dà in una forma che il consigliere sa leggere.
     */
    default Optional<deer.client.db.advisor.QueryPlans> queryPlans() {
        return Optional.empty();
    }

    /** Le query che danno righe se la tabella ha regole che filtrano, bloccano o oscurano i dati. */
    default List<String> rowRuleQueries(MetaNode table) {
        return List.of();
    }

    /** Le etichette di riservatezza salvate: schema, tabella, colonna, etichetta, tipo; vuoto se il motore non le ha. */
    default Optional<String> labelsQuery() {
        return Optional.empty();
    }

    /** L'istruzione che salva l'etichetta di una colonna. */
    default Optional<String> labelSql(MetaNode table, String column, String label, String informationType) {
        return Optional.empty();
    }

    /** Oscura una colonna con una delle funzioni del motore. */
    default String maskSql(String schema, String table, String column, String function) {
        throw new UnsupportedOperationException();
    }

    /** Toglie l'oscuramento di una colonna. */
    default String dropMaskSql(String schema, String table, String column) {
        throw new UnsupportedOperationException();
    }

    /** Concede o revoca il permesso di vedere in chiaro. */
    default String unmaskSql(String user, boolean grant) {
        throw new UnsupportedOperationException();
    }

    /** Accende o spegne una regola sulle righe che esiste già. */
    default String rowPolicySql(String schema, String policy, boolean enabled) {
        throw new UnsupportedOperationException();
    }

    /** Avvio e arresto dell'istanza, dove il motore li permette da una connessione. */
    default java.util.Optional<InstancePower> instancePower() {
        return java.util.Optional.empty();
    }

    /**
     * Il registro di audit fra due date (`aaaa-mm-gg`, estremi compresi), filtrato dal server.
     *
     * @param from la prima data
     * @param to l'ultima
     * @param user parte del nome di chi ha agito, o vuoto
     * @param object parte del nome dell'oggetto, o vuoto
     * @param action parte del nome dell'azione, o vuoto
     */
    default Optional<String> auditLogSql(String from, String to, String user, String object, String action) {
        return Optional.empty();
    }

    /**
     * Una riga con due valori: quante regole attive registrano la tabella e la data della registrazione più
     * vecchia rimasta.
     */
    default Optional<String> auditCoverageSql(String schema, String table) {
        return Optional.empty();
    }

    /**
     * La nuova regola di audit ordinaria, da mostrare e confermare.
     *
     * @param actions {@code SELECT}, {@code INSERT}, {@code UPDATE}, {@code DELETE}
     * @param name il nome della regola
     * @param audit l'audit del server che la raccoglie, dove serve
     */
    default Optional<String> auditRuleSql(String schema, String table, List<String> actions, String name,
            String audit) {
        return Optional.empty();
    }

    /** Chi legge la tabella senza il permesso di vedere in chiaro: nomi in una colonna. */
    default Optional<String> maskedReadersSql(String schema, String table) {
        return Optional.empty();
    }

    /** Chi legge la tabella: chi vedrà di più se una regola sulle righe si spegne. */
    default Optional<String> tableReadersSql(String schema, String table) {
        return Optional.empty();
    }

    /** La query che dice quale sessione serve il processo del sistema operativo con quel numero. */
    default Optional<String> processSessionQuery(long pid) {
        return Optional.empty();
    }

    /** Le regole della vista di aggiornamento; vuoto se la vista non è un rapporto di aggiornamento. */
    default List<UpgradeCheck> upgradeChecks(String viewId) {
        return List.of();
    }

    /** Le cartelle sotto un oggetto del server, come i cataloghi di un server collegato. */
    default List<deer.client.db.ObjectFolder> nestedFolders(java.sql.Connection connection,
            deer.client.db.MetaNode node) throws java.sql.SQLException {
        return List.of();
    }

    /** Il permesso che di solito serve per leggere una cartella di quel tipo. */
    default Optional<String> folderPermission(deer.client.db.MetaKind kind) {
        return Optional.empty();
    }

    /** Le pagine di dettaglio di una tabella, come partizioni e spazio. */
    default List<ServerView> tableViews(deer.client.db.MetaNode table) {
        return List.of();
    }

    /** Una riga con le opzioni di adesso della tabella: le colonne si chiamano come i campi dei moduli. */
    default Optional<String> tableOptionsSql(deer.client.db.MetaNode table) {
        return Optional.empty();
    }

    /**
     * Le opzioni che questo server non ha, per versione o edizione: righe con il
     * campo, la scelta (vuota se vale per tutto il campo) e il nome di ciò che manca.
     */
    default Optional<String> unavailableOptionsSql() {
        return Optional.empty();
    }
    /** I file tenuti dal server come righe di tabella, se il motore li offre. */
    default Optional<FileStore> fileStore() {
        return Optional.empty();
    }

    /** Gli assembly da file, se il motore li ha. */
    default Optional<AssemblyStore> assemblyStore() {
        return Optional.empty();
    }

    /** La valutazione a richiesta dei criteri del server, se il motore li ha. */
    default Optional<PolicyStore> policyStore() {
        return Optional.empty();
    }

    /** La prova del predicato di una regola sulle righe, prima di crearla o cambiarla; vuota per le altre azioni. */
    default Optional<RuleProbe> ruleProbe(String actionId, java.util.Map<String, String> row, List<String> values) {
        return Optional.empty();
    }
}
