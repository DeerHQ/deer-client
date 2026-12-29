package deer.client.sql;

/**
 * Le differenze lessicali tra i dialetti che contano per evidenziare e
 * dividere uno script, e il nome del dialetto, che sceglie la grammatica
 * dell'analizzatore ({@link SqlAnalyzer#forFlavor(SqlFlavor)}).
 *
 * @param name il nome del dialetto, in minuscolo
 * @param dollarQuotes stringhe {@code $tag$...$tag$} di PostgreSQL
 * @param slashTerminator una riga con il solo {@code /} chiude un blocco, come in Oracle SQL*Plus
 * @param backtickIdentifiers identificatori tra apici inversi, come in MySQL
 * @param qQuotes stringhe {@code q'[...]'} di Oracle
 * @param backslashEscapes in ogni stringa la barra inversa protegge il carattere dopo, come in MySQL
 * @param hashComments {@code #} comincia un commento fino a fine riga, come in MySQL
 * @param bracketIdentifiers identificatori tra parentesi quadre, con {@code ]]} che vale una parentesi, come in SQL Server
 * @param batches una riga con il solo {@code GO} separa i lotti che il server riceve, e una variabile di
 *     {@code DECLARE} vive fino alla fine del suo lotto, come in SQL Server
 */
public record SqlFlavor(String name, boolean dollarQuotes, boolean slashTerminator, boolean backtickIdentifiers,
        boolean qQuotes, boolean backslashEscapes, boolean hashComments, boolean bracketIdentifiers,
        boolean batches) {
    public static final SqlFlavor STANDARD = new SqlFlavor("standard", false, false, false, false);
    public static final SqlFlavor POSTGRESQL = new SqlFlavor("postgresql", true, false, false, false);
    public static final SqlFlavor ORACLE = new SqlFlavor("oracle", false, true, false, true);
    public static final SqlFlavor SQLITE = new SqlFlavor("sqlite", false, false, true, false);
    public static final SqlFlavor MYSQL = new SqlFlavor("mysql", false, false, true, false, true, true);
    public static final SqlFlavor SQLSERVER = new SqlFlavor("sqlserver", false, false, false, false, false, false,
            true, true);

    /** Un savepoint può aprire una transazione anche se non ce n'è già una. */
    public boolean savepointStartsTransaction() {
        return SQLITE.name().equals(name);
    }

    /** Un dialetto senza le parentesi quadre e i lotti di SQL Server. */
    public SqlFlavor(String name, boolean dollarQuotes, boolean slashTerminator, boolean backtickIdentifiers,
            boolean qQuotes, boolean backslashEscapes, boolean hashComments) {
        this(name, dollarQuotes, slashTerminator, backtickIdentifiers, qQuotes, backslashEscapes, hashComments,
                false, false);
    }

    /** Un dialetto in cui la barra inversa è un carattere qualunque e {@code #} non commenta. */
    public SqlFlavor(String name, boolean dollarQuotes, boolean slashTerminator, boolean backtickIdentifiers,
            boolean qQuotes) {
        this(name, dollarQuotes, slashTerminator, backtickIdentifiers, qQuotes, false, false);
    }
}
