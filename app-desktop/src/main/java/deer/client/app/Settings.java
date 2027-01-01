package deer.client.app;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectReader;
import deer.client.core.JsonFileStore;
import deer.client.sqltools.FormatOptions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Le preferenze dell'utente, in {@code settings.json}. Un campo che manca nel
 * file (perché scritto da una versione precedente) prende il valore
 * predefinito in {@link #normalized()}.
 *
 * @param theme {@code light}, {@code dark} o {@code system} (segue il sistema operativo)
 * @param language {@code it}, {@code en}, {@code es}, {@code fr}, {@code de}, {@code pt} o vuoto per la lingua del sistema
 * @param fetchSize righe chieste al server per viaggio
 * @param pageSize righe per pagina della griglia
 * @param showSystemObjects mostra schemi e tabelle di sistema
 * @param width larghezza della finestra
 * @param height altezza della finestra
 * @param maximized finestra ingrandita
 * @param navigatorDivider posizione del divisore del navigator
 * @param recentFiles i file aperti di recente, dal più recente; al massimo {@link #MAX_RECENT}
 * @param scriptsFolder la cartella degli script; vuota per quella predefinita
 *     ({@code scripts} nella cartella dati)
 * @param editor font, salvataggio automatico e completamento dell'editor
 * @param format opzioni della formattazione SQL
 * @param results formati e limiti della griglia dei risultati
 * @param layout pannelli e barre visibili
 * @param connections tempo d'apertura e connessioni degli editor, per i profili che non scelgono
 */
public record Settings(String theme, String language, int fetchSize, int pageSize, boolean showSystemObjects,
        double width, double height, boolean maximized, double navigatorDivider, List<String> recentFiles,
        String scriptsFolder, Editor editor, Format format, Results results, Layout layout,
        Connections connections) {

    /** Quanti file recenti si ricordano. */
    public static final int MAX_RECENT = 10;

    /** Posizione predefinita del divisore del navigator. */
    public static final double DEFAULT_DIVIDER = 0.24;

    /**
     * Preferenze dell'editor SQL.
     *
     * @param fontFamily famiglia del font dell'editor; vuota per il monospace scelto da {@code Fonts}
     * @param fontSize dimensione del font dell'editor in pixel; 0 per quella del tema
     * @param gridFontFamily famiglia del font della griglia dei risultati; vuota per quella del tema
     * @param gridFontSize dimensione del font della griglia in pixel; 0 per quella del tema
     * @param autoSaveSeconds ogni quanti secondi si salvano gli script aperti che hanno un file; 0 mai
     * @param autoCompletion il completamento si apre da solo mentre si scrive
     */
    public record Editor(String fontFamily, double fontSize, String gridFontFamily, double gridFontSize,
            int autoSaveSeconds, Boolean autoCompletion) {

        static final int MIN_FONT_SIZE = 6;
        static final int MAX_FONT_SIZE = 72;

        /** I valori predefiniti. */
        public static Editor defaults() {
            return new Editor("", 0, "", 0, 0, true);
        }

        Editor normalized() {
            return new Editor(fontFamily == null ? "" : fontFamily.strip(), size(fontSize),
                    gridFontFamily == null ? "" : gridFontFamily.strip(), size(gridFontSize),
                    Math.max(0, Math.min(3600, autoSaveSeconds)), autoCompletion == null || autoCompletion);
        }

        private static double size(double s) {
            return s < MIN_FONT_SIZE || s > MAX_FONT_SIZE ? 0 : s;
        }
    }

    /**
     * Opzioni della formattazione SQL.
     *
     * @param uppercaseKeywords parole chiave in maiuscolo (dei file precedenti: vale se {@code keywordCase} manca)
     * @param indent spazi per livello di rientro, da 1 a 8
     * @param leadingCommas virgole a inizio riga invece che a fine riga
     * @param keywordCase {@code upper}, {@code lower} o {@code keep} per le parole chiave
     * @param identifierCase {@code upper}, {@code lower} o {@code keep} per i nomi senza virgolette
     * @param useTabs rientro con le tabulazioni
     * @param maxLineLength lunghezza massima delle righe; 0 senza limite
     * @param conditionsOnNewLine AND e OR su righe nuove
     * @param indentJoins JOIN rientrate sotto il FROM
     * @param caseOnly cambia solo maiuscole e minuscole
     * @param alignParameters parametri allineati nei blocchi
     * @param alignAssignments assegnazioni allineate nei blocchi
     */
    public record Format(Boolean uppercaseKeywords, int indent, boolean leadingCommas, String keywordCase,
            String identifierCase, Boolean useTabs, Integer maxLineLength, Boolean conditionsOnNewLine,
            Boolean indentJoins, Boolean caseOnly, Boolean alignParameters, Boolean alignAssignments) {

        public Format(Boolean uppercaseKeywords, int indent, boolean leadingCommas, String keywordCase,
                String identifierCase, Boolean useTabs, Integer maxLineLength, Boolean conditionsOnNewLine,
                Boolean indentJoins) {
            this(uppercaseKeywords, indent, leadingCommas, keywordCase, identifierCase, useTabs, maxLineLength,
                    conditionsOnNewLine, indentJoins, null, null, null);
        }

        /** Le opzioni di una versione precedente: le altre prendono il valore predefinito. */
        public Format(Boolean uppercaseKeywords, int indent, boolean leadingCommas) {
            this(uppercaseKeywords, indent, leadingCommas, null, null, null, null, null, null);
        }

        /** I valori predefiniti, quelli di {@link FormatOptions#DEFAULT}. */
        public static Format defaults() {
            FormatOptions d = FormatOptions.DEFAULT;
            return new Format(d.uppercaseKeywords(), d.indent(), d.leadingCommas(), name(d.keywordCase()),
                    name(d.identifierCase()), d.useTabs(), d.maxLineLength(), d.conditionsOnNewLine(),
                    d.indentJoins(), d.caseOnly(), d.alignParameters(), d.alignAssignments());
        }

        private static String name(FormatOptions.Case c) {
            return c.name().toLowerCase(java.util.Locale.ROOT);
        }

        Format normalized() {
            FormatOptions d = FormatOptions.DEFAULT;
            FormatOptions.Case kw = FormatOptions.Case.parse(keywordCase,
                    uppercaseKeywords == null || uppercaseKeywords ? FormatOptions.Case.UPPER
                            : FormatOptions.Case.KEEP);
            FormatOptions.Case id = FormatOptions.Case.parse(identifierCase, d.identifierCase());
            int width = maxLineLength == null ? d.maxLineLength() : Math.max(0, Math.min(1000, maxLineLength));
            return new Format(kw == FormatOptions.Case.UPPER, indent >= 1 && indent <= 8 ? indent : 4, leadingCommas,
                    name(kw), name(id), useTabs != null && useTabs, width,
                    conditionsOnNewLine == null ? d.conditionsOnNewLine() : conditionsOnNewLine,
                    indentJoins != null && indentJoins, caseOnly != null && caseOnly,
                    alignParameters != null && alignParameters, alignAssignments != null && alignAssignments);
        }

        /** Le scelte di un profilo, come impostazioni. */
        public static Format of(FormatOptions o) {
            return new Format(o.uppercaseKeywords(), o.indent(), o.leadingCommas(), name(o.keywordCase()),
                    name(o.identifierCase()), o.useTabs(), o.maxLineLength(), o.conditionsOnNewLine(),
                    o.indentJoins(), o.caseOnly(), o.alignParameters(), o.alignAssignments());
        }

        /** Le opzioni per il formatter di sql-tools. */
        public FormatOptions options() {
            Format n = normalized();
            return new FormatOptions(n.indent, FormatOptions.Case.parse(n.keywordCase, FormatOptions.Case.UPPER),
                    FormatOptions.Case.parse(n.identifierCase, FormatOptions.Case.KEEP), n.maxLineLength,
                    n.useTabs, n.leadingCommas, n.conditionsOnNewLine, n.indentJoins, n.caseOnly, n.alignParameters,
                    n.alignAssignments);
        }
    }

    /**
     * Formati e limiti della griglia dei risultati.
     *
     * @param dateFormat formato delle date ({@code java.time.format.DateTimeFormatter})
     * @param timestampFormat formato di data e ora
     * @param maxCellChars caratteri mostrati al massimo in una cella; oltre si tronca
     * @param memoryLimitMb memoria stimata, in MB, oltre la quale un risultato smette di caricare da solo
     *     altre righe e chiede prima di continuare; 0 senza limite; {@code null} (file di una
     *     versione precedente) vale {@link deer.client.app.grid.ResultMemory#DEFAULT_LIMIT_MB}
     */
    public record Results(String dateFormat, String timestampFormat, int maxCellChars, Integer memoryLimitMb) {

        /** Le scelte senza il limite di memoria, che prende quello predefinito. */
        public Results(String dateFormat, String timestampFormat, int maxCellChars) {
            this(dateFormat, timestampFormat, maxCellChars, null);
        }

        /** I valori predefiniti. */
        public static Results defaults() {
            return new Results("yyyy-MM-dd", "yyyy-MM-dd HH:mm:ss", 2000,
                    deer.client.app.grid.ResultMemory.DEFAULT_LIMIT_MB);
        }

        /** Il limite di memoria di un risultato, in MB: mai {@code null}; 0 vuol dire senza limite. */
        public int memoryMb() {
            return memoryLimitMb == null ? deer.client.app.grid.ResultMemory.DEFAULT_LIMIT_MB
                    : Math.max(0, Math.min(deer.client.app.grid.ResultMemory.MAX_LIMIT_MB, memoryLimitMb));
        }

        Results normalized() {
            Results d = defaults();
            return new Results(valid(dateFormat) ? dateFormat : d.dateFormat,
                    valid(timestampFormat) ? timestampFormat : d.timestampFormat,
                    maxCellChars < 10 ? d.maxCellChars : Math.min(maxCellChars, 1_000_000), memoryMb());
        }

        /** Vero se il formato è accettato da {@code DateTimeFormatter.ofPattern}. */
        public static boolean valid(String pattern) {
            if (pattern == null || pattern.isBlank()) {
                return false;
            }
            try {
                java.time.format.DateTimeFormatter.ofPattern(pattern);
                return true;
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
    }

    /**
     * I pannelli e le barre visibili della finestra principale.
     *
     * @param showNavigator il pannello di sinistra (navigator, script)
     * @param showToolbar la barra degli strumenti
     * @param showStatusBar la barra di stato
     */
    public record Layout(Boolean showNavigator, Boolean showToolbar, Boolean showStatusBar) {

        /** Tutto visibile. */
        public static Layout defaults() {
            return new Layout(true, true, true);
        }

        Layout normalized() {
            return new Layout(showNavigator == null || showNavigator, showToolbar == null || showToolbar,
                    showStatusBar == null || showStatusBar);
        }
    }

    /**
     * Le scelte predefinite per le connessioni, valide per i profili che non
     * ne fanno una loro.
     *
     * @param connectTimeoutSeconds quanti secondi aspettare l'apertura di una connessione
     * @param editorConnection vero se ogni editor SQL apre una connessione sua, con la sua transazione
     * @param historyRetentionDays per quanti giorni resta una query nella cronologia; 0 per sempre;
     *     {@code null} (file di una versione precedente) vale {@link #DEFAULT_HISTORY_RETENTION_DAYS}
     * @param metadataCacheMinutes dopo quanti minuti i metadati letti (navigator, completamento, ricerca)
     *     si rileggono dal database; 0 non scadono mai da soli e si rileggono solo con «Aggiorna» o dopo
     *     un DDL di Deer Client; {@code null} (file di una versione precedente) vale
     *     {@link #DEFAULT_METADATA_CACHE_MINUTES}
     * @param statementTimeouts la durata massima delle istruzioni per ambiente, in secondi; un ambiente
     *     assente o a zero non ha limite
     */
    public record Connections(int connectTimeoutSeconds, boolean editorConnection, Integer historyRetentionDays,
            Integer metadataCacheMinutes, java.util.Map<deer.client.core.Environment, Integer> statementTimeouts,
            Integer catalogIndexMegabytes) {

        public Connections {
            java.util.Map<deer.client.core.Environment, Integer> limits =
                    new java.util.EnumMap<>(deer.client.core.Environment.class);
            if (statementTimeouts != null) {
                statementTimeouts.forEach((env, seconds) -> {
                    if (env != null && seconds != null && seconds > 0) {
                        limits.put(env, Math.min(seconds,
                                deer.client.core.ConnectionOptions.MAX_STATEMENT_TIMEOUT_SECONDS));
                    }
                });
            }
            statementTimeouts = java.util.Collections.unmodifiableMap(limits);
        }

        /** Il profilo con la durata massima del suo ambiente, se non ne ha una sua. */
        public deer.client.core.ConnectionProfile limited(deer.client.core.ConnectionProfile profile) {
            Integer seconds = statementTimeouts.get(profile.environment());
            return seconds == null || profile.options().statementTimeoutSeconds() != 0 ? profile
                    : profile.withOptions(profile.options().withStatementTimeout(seconds));
        }

        /** Le scelte senza durata massima delle istruzioni. */
        public Connections(int connectTimeoutSeconds, boolean editorConnection, Integer historyRetentionDays,
                Integer metadataCacheMinutes) {
            this(connectTimeoutSeconds, editorConnection, historyRetentionDays, metadataCacheMinutes, null, null);
        }

        /** Lo spazio della copia locale del catalogo di una connessione, prima di comprimere. */
        public static final int DEFAULT_CATALOG_INDEX_MEGABYTES = 64;
        public static final int MAX_CATALOG_INDEX_MEGABYTES = 1024;

        /** Mai {@code null}; 0 spegne la copia locale. */
        public int catalogMegabytes() {
            return catalogIndexMegabytes == null ? DEFAULT_CATALOG_INDEX_MEGABYTES
                    : Math.max(0, Math.min(MAX_CATALOG_INDEX_MEGABYTES, catalogIndexMegabytes));
        }

        /** Dopo quanti minuti si rileggono i metadati, se l'utente non sceglie: quelli di {@code MetadataCache}. */
        public static final int DEFAULT_METADATA_CACHE_MINUTES =
                (int) deer.client.engine.MetadataCache.MAX_AGE.toMinutes();

        /** L'età più lunga che si può chiedere ai metadati, in minuti: un giorno. */
        public static final int MAX_METADATA_CACHE_MINUTES = 1440;

        /** Per quanti giorni resta una query nella cronologia, se l'utente non sceglie. */
        public static final int DEFAULT_HISTORY_RETENTION_DAYS = 90;

        /** Il numero di giorni più grande che si può chiedere: dieci anni. */
        public static final int MAX_HISTORY_RETENTION_DAYS = 3650;

        /** Le scelte senza la scadenza della cronologia, che prende quella predefinita. */
        public Connections(int connectTimeoutSeconds, boolean editorConnection) {
            this(connectTimeoutSeconds, editorConnection, null, null);
        }

        /** Le scelte senza l'età dei metadati, che prende quella predefinita. */
        public Connections(int connectTimeoutSeconds, boolean editorConnection, Integer historyRetentionDays) {
            this(connectTimeoutSeconds, editorConnection, historyRetentionDays, null);
        }

        /** Dopo quanti minuti si rileggono i metadati: mai {@code null}; 0 vuol dire mai. */
        public int metadataMinutes() {
            return metadataCacheMinutes == null ? DEFAULT_METADATA_CACHE_MINUTES
                    : Math.max(0, Math.min(MAX_METADATA_CACHE_MINUTES, metadataCacheMinutes));
        }

        /** L'età massima dei metadati per {@code MetadataCache}: {@link java.time.Duration#ZERO} per mai. */
        public java.time.Duration metadataMaxAge() {
            return java.time.Duration.ofMinutes(metadataMinutes());
        }

        /** I giorni di cronologia da tenere: mai {@code null}; 0 vuol dire per sempre. */
        public int historyDays() {
            return historyRetentionDays == null ? DEFAULT_HISTORY_RETENTION_DAYS
                    : Math.max(0, Math.min(MAX_HISTORY_RETENTION_DAYS, historyRetentionDays));
        }

        /** Il tempo d'apertura più lungo che si può chiedere, in secondi. */
        public static final int MAX_CONNECT_TIMEOUT_SECONDS =
                deer.client.core.ConnectionOptions.MAX_CONNECT_TIMEOUT_SECONDS;

        /**
         * Venti secondi, una connessione per profilo condivisa dagli editor, novanta giorni di cronologia,
         * metadati riletti dopo dieci minuti.
         */
        public static Connections defaults() {
            return new Connections(20, false, DEFAULT_HISTORY_RETENTION_DAYS, DEFAULT_METADATA_CACHE_MINUTES);
        }

        Connections normalized() {
            return new Connections(connectTimeoutSeconds < 1 ? 20 : Math.min(connectTimeoutSeconds,
                    MAX_CONNECT_TIMEOUT_SECONDS), editorConnection, historyDays(), metadataMinutes(), statementTimeouts,
                    catalogMegabytes());
        }
    }

    private static final ObjectReader READER = JsonFileStore.newMapper().readerFor(Settings.class)
            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    /** Un file assente usa i valori predefiniti; un documento nullo è illeggibile. */
    public static Optional<Settings> read(Path file) throws IOException {
        try (var input = Files.newInputStream(file)) {
            Settings settings = READER.readValue(input);
            if (settings == null) {
                throw new IOException("Il file delle preferenze contiene null");
            }
            return Optional.of(settings);
        } catch (NoSuchFileException e) {
            return Optional.empty();
        }
    }

    public static Settings defaults() {
        return new Settings("light", "", 500, 200, false, 1280, 800, false,
                DEFAULT_DIVIDER, List.of(), "", Editor.defaults(), Format.defaults(), Results.defaults(),
                Layout.defaults(), Connections.defaults());
    }

    public Settings normalized() {
        Settings d = defaults();
        return new Settings(theme == null || theme.isBlank() ? d.theme : theme, language == null ? "" : language,
                fetchSize <= 0 ? d.fetchSize : fetchSize, pageSize <= 0 ? d.pageSize : pageSize,
                showSystemObjects, width < 400 ? d.width : width, height < 300 ? d.height : height, maximized,
                navigatorDivider <= 0.05 || navigatorDivider >= 0.9 ? d.navigatorDivider : navigatorDivider,
                recentFiles == null ? List.of() : recentFiles.stream().filter(f -> f != null && !f.isBlank())
                        .distinct().limit(MAX_RECENT).toList(),
                scriptsFolder == null ? "" : scriptsFolder.strip(),
                (editor == null ? d.editor : editor).normalized(), (format == null ? d.format : format).normalized(),
                (results == null ? d.results : results).normalized(),
                (layout == null ? d.layout : layout).normalized(),
                (connections == null ? d.connections : connections).normalized());
    }

    public Settings withTheme(String t) {
        return new Settings(t, language, fetchSize, pageSize, showSystemObjects, width, height,
                maximized, navigatorDivider, recentFiles, scriptsFolder, editor, format, results, layout, connections);
    }

    public Settings withLanguage(String l) {
        return new Settings(theme, l, fetchSize, pageSize, showSystemObjects, width, height,
                maximized, navigatorDivider, recentFiles, scriptsFolder, editor, format, results, layout, connections);
    }

    public Settings withShowSystemObjects(boolean s) {
        return new Settings(theme, language, fetchSize, pageSize, s, width, height, maximized,
                navigatorDivider, recentFiles, scriptsFolder, editor, format, results, layout, connections);
    }

    public Settings withWindow(double w, double h, boolean max, double divider) {
        return new Settings(theme, language, fetchSize, pageSize, showSystemObjects, w, h, max,
                divider, recentFiles, scriptsFolder, editor, format, results, layout, connections);
    }

    public Settings withPreferences(int fetch, int page) {
        return new Settings(theme, language, fetch, page, showSystemObjects, width, height, maximized,
                navigatorDivider, recentFiles, scriptsFolder, editor, format, results, layout, connections);
    }

    /** Con questi file recenti, dal più recente. */
    public Settings withRecentFiles(List<String> files) {
        return new Settings(theme, language, fetchSize, pageSize, showSystemObjects, width, height,
                maximized, navigatorDivider, files, scriptsFolder, editor, format, results, layout, connections);
    }

    /** Con questa cartella degli script; vuota per quella predefinita. */
    public Settings withScriptsFolder(String folder) {
        return new Settings(theme, language, fetchSize, pageSize, showSystemObjects, width, height,
                maximized, navigatorDivider, recentFiles, folder, editor, format, results, layout, connections);
    }

    public Settings withEditor(Editor e) {
        return new Settings(theme, language, fetchSize, pageSize, showSystemObjects, width, height,
                maximized, navigatorDivider, recentFiles, scriptsFolder, e, format, results, layout, connections);
    }

    public Settings withFormat(Format f) {
        return new Settings(theme, language, fetchSize, pageSize, showSystemObjects, width, height,
                maximized, navigatorDivider, recentFiles, scriptsFolder, editor, f, results, layout, connections);
    }

    public Settings withResults(Results r) {
        return new Settings(theme, language, fetchSize, pageSize, showSystemObjects, width, height,
                maximized, navigatorDivider, recentFiles, scriptsFolder, editor, format, r, layout, connections);
    }

    public Settings withLayout(Layout l) {
        return new Settings(theme, language, fetchSize, pageSize, showSystemObjects, width, height,
                maximized, navigatorDivider, recentFiles, scriptsFolder, editor, format, results, l, connections);
    }

    public Settings withConnections(Connections c) {
        return new Settings(theme, language, fetchSize, pageSize, showSystemObjects, width, height,
                maximized, navigatorDivider, recentFiles, scriptsFolder, editor, format, results, layout, c);
    }
}
