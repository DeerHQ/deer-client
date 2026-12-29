package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.I18n;
import deer.client.app.features.SchemaCompareView.SchemaRef;
import deer.client.app.features.SchemaComparison.Change;
import deer.client.app.features.SchemaComparison.ItemDifference;
import deer.client.app.features.SchemaComparison.ItemType;
import deer.client.app.features.SchemaComparison.Options;
import deer.client.app.features.SchemaComparison.Result;
import deer.client.app.features.SchemaComparison.TableDifference;
import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.TableInfo;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class SchemaComparisonTest {
    private final DdlDialect sql = new GenericDdlDialect();

    @BeforeAll
    static void inItaliano() {
        I18n.init("it");
    }

    /** clienti nella destinazione: citta più corta, senza indice, con una colonna in più. */
    private static TableInfo clientiVecchia() {
        return new TableInfo(Fixtures.table("prod", "CLIENTI"),
                List.of(Fixtures.integer("ID", false, 1), Fixtures.varchar("NOME", 100, false, 2),
                        Fixtures.varchar("CITTA", 30, true, 3), Fixtures.varchar("FAX", 20, true, 4)),
                List.of("ID"), List.of(), List.of(new IndexDef("pk", true, List.of("ID"))), "");
    }

    private static TableInfo archivio() {
        return new TableInfo(Fixtures.table("prod", "archivio"), List.of(Fixtures.integer("id", false, 1)),
                List.of(), List.of(), List.of(), "");
    }

    @Test
    void tabelleAggiunteTolteCambiateEUgualiInOrdineDiNome() {
        Result r = SchemaComparison.compare(List.of(Fixtures.clienti("dev"), Fixtures.ordini("dev")),
                List.of(clientiVecchia(), archivio()), Options.DEFAULT);
        assertEquals(List.of("archivio", "clienti", "ordini"), r.tables().stream().map(TableDifference::name).toList());
        assertEquals(List.of(Change.REMOVED, Change.CHANGED, Change.ADDED),
                r.tables().stream().map(TableDifference::change).toList());
        assertEquals(1, r.count(Change.ADDED));
        assertEquals(3, r.differences().size());
    }

    @Test
    void dentroUnaTabellaSiVedonoColonneEIndiciDiversi() {
        List<ItemDifference> items = SchemaComparison.compareTables(Fixtures.clienti("dev"), clientiVecchia(),
                Options.DEFAULT);
        assertEquals(List.of(
                new ItemDifference(ItemType.COLUMN, "citta", Change.CHANGED, "varchar(50)", "varchar(30)"),
                new ItemDifference(ItemType.COLUMN, "FAX", Change.REMOVED, "", "varchar(20)"),
                new ItemDifference(ItemType.INDEX, "idx_citta", Change.ADDED, "(citta)", "")), items);
    }

    @Test
    void distinguendoLeMaiuscoleLeTabelleNonSiAbbinano() {
        Result r = SchemaComparison.compare(List.of(Fixtures.clienti("dev")), List.of(clientiVecchia()),
                new Options(false, false, true));
        assertEquals(List.of(Change.REMOVED, Change.ADDED), r.tables().stream().map(TableDifference::change).toList());
    }

    @Test
    void senzaIndiciEConCommentiIgnoratiDueTabelleSonoUguali() {
        TableInfo a = new TableInfo(Fixtures.table("a", "t"), List.of(new ColumnDef("x", "integer", Types.INTEGER,
                10, 0, true, null, false, "uno", 1)), List.of(), List.of(),
                List.of(new IndexDef("i", false, List.of("x"))), "commento");
        TableInfo b = new TableInfo(Fixtures.table("b", "t"), List.of(new ColumnDef("x", "INTEGER", Types.INTEGER,
                10, 0, true, null, false, "", 1)), List.of(), List.of(), List.of(), "");
        Result r = SchemaComparison.compare(List.of(a), List.of(b), new Options(true, true, false));
        assertEquals(Change.SAME, r.tables().getFirst().change());
        Result withComments = SchemaComparison.compare(List.of(a), List.of(b), new Options(true, false, false));
        assertEquals(Change.CHANGED, withComments.tables().getFirst().change());
    }

    private static TableInfo movimenti(String schema, ColumnDef totale, IndexDef... indexes) {
        return new TableInfo(Fixtures.table(schema, "movimenti"), List.of(Fixtures.integer("id", false, 1),
                Fixtures.integer("prezzo", true, 2), totale), List.of("id"), List.of(), List.of(indexes), "");
    }

    private static ColumnDef totale(boolean generated, String formula) {
        return new ColumnDef("totale", "int4", Types.INTEGER, 10, 0, true, formula, false, "", 3, generated);
    }

    private static DdlDialect dialect(String plugin) {
        return new PluginDdlDialect(deer.client.engine.PluginRegistry.load().byId(plugin).orElseThrow());
    }

    @Test
    void loScriptConservaIlTestoPredefinitoSuPiuRighe() {
        String defaultValue = "'Prima riga  \n\nSeconda riga;\nTerza riga'";
        ColumnDef body = new ColumnDef("corpo", "text", Types.VARCHAR, 0, 0, true, defaultValue, false, "", 1);
        TableInfo source = new TableInfo(Fixtures.table("a", "avvisi"), List.of(body),
                List.of(), List.of(), List.of(), "");
        Result result = SchemaComparison.compare(List.of(source), List.of(), Options.DEFAULT);
        String script = DdlScript.join(SchemaComparison.migration(result, dialect("postgresql"), "a", null, "b", false));
        assertTrue(script.contains("DEFAULT " + defaultValue), script);
    }

    @Test
    void loScriptToglieLaChiavePrimariaConIlNomeDelCatalogo() {
        var columns = List.of(Fixtures.integer("a", false, 1), Fixtures.integer("b", false, 2));
        var source = new TableInfo(Fixtures.table("a", "voci"), columns, List.of("b", "a"), List.of(), List.of(), "");
        var target = new TableInfo(Fixtures.table("b", "voci"), columns, List.of("a", "b"), List.of(), List.of(), "",
                false, "pk_voci");
        assertEquals(List.of("ALTER TABLE \"b\".\"voci\" DROP CONSTRAINT \"pk_voci\"",
                "ALTER TABLE \"b\".\"voci\" ADD PRIMARY KEY (\"b\", \"a\")"),
                migrate(source, target, "postgresql"));
    }

    /** {@code DEFAULT 10} e {@code GENERATED ALWAYS AS (10)} non sono uguali. */
    @Test
    void unaColonnaCalcolataNonEUgualeAUnPredefinito() {
        TableInfo computed = movimenti("a", totale(true, "10"));
        TableInfo plain = movimenti("b", totale(false, "10"));
        List<ItemDifference> items = SchemaComparison.compareTables(computed, plain, Options.DEFAULT);
        assertEquals(List.of(new ItemDifference(ItemType.COLUMN, "totale", Change.CHANGED,
                "int4 GENERATED ALWAYS AS (10)", "int4 DEFAULT 10")), items);
        assertEquals(List.of("-- La colonna «totale» si toglie e si rifà calcolata: i valori che ha adesso si"
                + " perdono, e da qui in poi li dà la formula. Rimetti a mano i suoi vincoli CHECK e i suoi"
                + " permessi, se ne ha.",
                "ALTER TABLE \"b\".\"movimenti\" DROP COLUMN \"totale\"",
                "ALTER TABLE \"b\".\"movimenti\" ADD COLUMN \"totale\" int4 GENERATED ALWAYS AS (10) STORED"),
                migrate(computed, plain, "postgresql"));
        assertEquals(List.of("ALTER TABLE \"a\".\"movimenti\" ALTER COLUMN \"totale\" DROP EXPRESSION",
                "ALTER TABLE \"a\".\"movimenti\" ALTER COLUMN \"totale\" SET DEFAULT 10"),
                migrate(plain, computed, "postgresql"));
    }

    @Test
    void leProprietaCheLoScriptNonScriveNonSonoUgualiESiDicono() {
        TableInfo a = Fixtures.clienti("a");
        TableInfo b = Fixtures.clienti("b");
        String name = a.table().name();
        Result same = SchemaComparison.compare(List.of(a), List.of(b), Map.of(name, "UNLOGGED"),
                Map.of(name, "UNLOGGED"), Options.DEFAULT);
        assertEquals(1, same.count(Change.SAME));

        Result changed = SchemaComparison.compare(List.of(a), List.of(b), Map.of(name, "INHERITS (generale)"),
                Map.of(), Options.DEFAULT);
        assertEquals(1, changed.count(Change.CHANGED));
        assertEquals(List.of(new ItemDifference(ItemType.STRUCTURE, "STRUCTURE", Change.ADDED,
                "INHERITS (generale)", "")), changed.tables().getFirst().items());
        assertEquals(List.of("-- " + I18n.t("features.compare.notMigrated", name, "INHERITS (generale)", "—")),
                SchemaComparison.migration(changed, dialect("postgresql"), "a", null, "b", false));

        Result added = SchemaComparison.compare(List.of(a), List.of(), Map.of(name, "UNLOGGED"), Map.of(),
                Options.DEFAULT);
        assertEquals("-- " + I18n.t("features.compare.notMigratedNew", name, "UNLOGGED"),
                SchemaComparison.migration(added, dialect("postgresql"), "a", null, "b", false).getFirst());
    }

    private static List<String> migrate(TableInfo source, TableInfo target, String plugin) {
        return SchemaComparison.migration(SchemaComparison.compare(List.of(source), List.of(target), Options.DEFAULT),
                dialect(plugin), source.table().schema(), null, target.table().schema(), false);
    }

    private static TableInfo orders(String schema, String referencedSchema) {
        TableInfo table = Fixtures.ordini(schema);
        var fk = new ForeignKeyDef("fk_ordini_clienti", List.of("cliente_id"), referencedSchema, "clienti",
                List.of("id"), null, "CASCADE");
        return new TableInfo(table.table(), table.columns(), table.primaryKey(), List.of(fk), table.indexes(), "");
    }

    @Test
    void ilVincoloVersoLoSchemaCondivisoNonEquivaleAlVincoloLocale() {
        TableInfo source = orders("origine", "comune");
        TableInfo target = orders("copia", "copia");
        assertEquals(List.of(new ItemDifference(ItemType.FOREIGN_KEY, "fk_ordini_clienti", Change.CHANGED,
                "(cliente_id) → comune.clienti (id) ON DELETE CASCADE",
                "(cliente_id) → copia.clienti (id) ON DELETE CASCADE")),
                SchemaComparison.compareTables(source, target, Options.DEFAULT));
        assertEquals(List.of("ALTER TABLE \"copia\".\"ordini\" DROP CONSTRAINT \"fk_ordini_clienti\"",
                "ALTER TABLE \"copia\".\"ordini\" ADD CONSTRAINT \"fk_ordini_clienti\" FOREIGN KEY (\"cliente_id\")"
                        + " REFERENCES \"comune\".\"clienti\" (\"id\") ON DELETE CASCADE"),
                migrate(source, target, "postgresql"));
        assertTrue(migrate(target, source, "postgresql").getLast().contains("REFERENCES \"origine\".\"clienti\""));
    }

    @Test
    void dueChiaviLocaliAncheSenzaSchemaEsplicitoRestanoUguali() {
        TableInfo source = orders("origine", "origine");
        assertEquals(List.of(), migrate(source, orders("copia", "copia"), "postgresql"));
        assertEquals(List.of(), SchemaComparison.compareTables(source, orders("copia", null), Options.DEFAULT));
        assertEquals(List.of(), SchemaComparison.compareTables(orders(null, null), source, Options.DEFAULT));
    }

    @Test
    void dueChiaviVersoSchemiEsterniConfrontanoAncheLoSchema() {
        TableInfo source = orders("origine", "comune");
        assertEquals(List.of(), migrate(source, orders("copia", "comune"), "postgresql"));
        assertEquals(1, SchemaComparison.compareTables(source, orders("copia", "archivio"), Options.DEFAULT).size());
        assertEquals(1, SchemaComparison.compareTables(orders("origine", "origine"),
                orders("copia", "comune"), Options.DEFAULT).size());
    }

    @Test
    void ilNomeDelloSchemaEsternoRispettaLaSceltaSulleMaiuscole() {
        TableInfo source = orders("origine", "Comune");
        TableInfo target = orders("copia", "comune");
        assertEquals(List.of(), SchemaComparison.compareTables(source, target, Options.DEFAULT));
        var differences = SchemaComparison.compareTables(source, target, new Options(false, false, true));
        assertEquals(1, differences.size());
        assertTrue(differences.getFirst().source().contains("Comune.clienti"));
        assertTrue(differences.getFirst().target().contains("comune.clienti"));
    }

    @Test
    void unaColonnaRifattaRiportaChiaveIndiciEOrdineDelleIstruzioni() {
        IndexDef index = new IndexDef("idx_totale", false, List.of("totale"));
        TableInfo source = new TableInfo(Fixtures.table("a", "movimenti"), List.of(Fixtures.integer("id", false, 1),
                totale(true, "(importo * 2)"), Fixtures.integer("importo", true, 4)), List.of("id", "totale"),
                List.of(), List.of(index), "");
        TableInfo target = new TableInfo(Fixtures.table("b", "movimenti"), List.of(Fixtures.integer("id", false, 1),
                Fixtures.integer("prezzo", true, 2), totale(true, "(prezzo * 2)")), List.of("id", "totale"),
                List.of(), List.of(index), "");
        String t = "ALTER TABLE \"b\".\"movimenti\" ";
        List<String> script = migrate(source, target, "postgresql");
        assertEquals(List.of(t + "DROP COLUMN \"totale\"", t + "DROP COLUMN \"prezzo\"",
                t + "ADD COLUMN \"importo\" INTEGER",
                t + "ADD COLUMN \"totale\" int4 GENERATED ALWAYS AS ((importo * 2)) STORED NOT NULL",
                t + "ADD PRIMARY KEY (\"id\", \"totale\")",
                "CREATE INDEX \"idx_totale\" ON \"b\".\"movimenti\" (\"totale\")"),
                script.stream().filter(l -> !l.startsWith("--")).toList());
    }

    @Test
    void unaFunzioneDelloSchemaNellaFormulaSegueLaDestinazione() {
        TableInfo source = movimenti("a", totale(true, "a.sconto(prezzo)"));
        assertEquals(List.of(), SchemaComparison.compareTables(source, movimenti("b",
                totale(true, "b.sconto(prezzo)")), Options.DEFAULT));
        assertTrue(migrate(source, movimenti("b", totale(true, "0")), "postgresql").getLast()
                .endsWith("GENERATED ALWAYS AS (\"b\".sconto(prezzo)) STORED"));
    }

    @Test
    void iTestiTraApiciDistinguonoLeMaiuscole() {
        TableInfo upper = movimenti("a", totale(true, "CASE WHEN (stato = 'A') THEN 1 END"));
        assertEquals(1, SchemaComparison.compareTables(upper, movimenti("b",
                totale(true, "CASE WHEN (stato = 'a') THEN 1 END")), Options.DEFAULT).size());
        assertEquals(0, SchemaComparison.compareTables(upper, movimenti("b",
                totale(true, "case when (Stato = 'A') then 1 end")), Options.DEFAULT).size());
    }

    /** SQLite dice che la colonna è calcolata, ma il suo dialetto qui non sa scrivere la formula. */
    @Test
    void doveLaFormulaNonSiSaScrivereLoScriptLoDice() {
        TableInfo computed = movimenti(null, totale(true, "(prezzo * 2)"));
        List<String> create = SchemaComparison.migration(SchemaComparison.compare(List.of(computed), List.of(),
                Options.DEFAULT), dialect("sqlite"), null, null, null, false);
        assertTrue(create.getFirst().startsWith("-- La colonna «totale» di «movimenti» è calcolata nella sorgente"),
                create.toString());
        assertTrue(create.stream().noneMatch(l -> l.contains("DEFAULT")), create.toString());
        List<String> change = migrate(computed, movimenti(null, totale(false, null)), "sqlite");
        assertEquals(1, change.size(), change.toString());
        assertTrue(change.getFirst().startsWith("-- La colonna «totale» di «movimenti» è calcolata in uno solo"));
    }

    @Test
    void loScriptCreaModificaEToglieNelloSchemaDiDestinazione() {
        Result r = SchemaComparison.compare(List.of(Fixtures.clienti("dev"), Fixtures.ordini("dev")),
                List.of(clientiVecchia(), archivio()), Options.DEFAULT);
        List<String> st = SchemaComparison.migration(r, sql, "dev", null, "prod", false);
        String script = DdlScript.join(st);
        assertTrue(script.contains("CREATE TABLE \"prod\".\"ordini\" ("), script);
        // La chiave esterna punta allo schema di destinazione e arriva dopo le tabelle.
        int fk = script.indexOf("ADD CONSTRAINT \"fk_ordini_clienti\" FOREIGN KEY (\"cliente_id\") REFERENCES "
                + "\"prod\".\"clienti\"");
        assertTrue(fk > script.indexOf("CREATE TABLE \"prod\".\"ordini\""), script);
        // Le colonne si abbinano senza maiuscole: niente rinomine, solo le modifiche vere.
        assertTrue(script.contains("ALTER TABLE \"prod\".\"CLIENTI\" ALTER COLUMN \"CITTA\" SET DATA TYPE "
                + "VARCHAR(50);"), script);
        assertTrue(script.contains("ALTER TABLE \"prod\".\"CLIENTI\" DROP COLUMN \"FAX\";"), script);
        assertTrue(script.contains("CREATE INDEX \"idx_citta\" ON \"prod\".\"CLIENTI\" (\"CITTA\");"), script);
        assertTrue(!script.contains("RENAME"), script);
        // Senza il permesso, la tabella in più non si toglie: resta un commento.
        assertTrue(script.contains("-- DROP TABLE \"prod\".\"archivio\";"), script);
        List<String> withDrops = SchemaComparison.migration(r, sql, "dev", null, "prod", true);
        assertTrue(withDrops.contains("DROP TABLE \"prod\".\"archivio\""));
    }

    @Test
    void dueColonneConLaPropriaSequenzaSonoUguali() {
        TableInfo a = contatore("a", "nextval('t_id_seq'::regclass)", "SERIAL");
        TableInfo b = contatore("b", "nextval('b.t_id_seq'::regclass)", "SERIAL");
        TableInfo shared = contatore("b", "nextval('t_id_seq'::regclass)", "");
        assertEquals(List.of(), SchemaComparison.compareTables(a, b, Options.DEFAULT));
        assertEquals(List.of(new ItemDifference(ItemType.COLUMN, "id", Change.CHANGED, "int4 NOT NULL SERIAL",
                "int4 NOT NULL DEFAULT nextval('t_id_seq'::regclass) AUTO")),
                SchemaComparison.compareTables(a, shared, Options.DEFAULT));
    }

    private static TableInfo contatore(String schema, String defaultValue, String generation) {
        return new TableInfo(Fixtures.table(schema, "t"), List.of(new ColumnDef("id", "int4", Types.INTEGER, 10, 0,
                false, defaultValue, true, "", 1, generation)), List.of("id"), List.of(), List.of(), "");
    }

    @Test
    void siProponeLoSchemaChiestoOQuelloCorrente() {
        SchemaRef dest = new SchemaRef(null, "dest");
        SchemaRef open = new SchemaRef(null, "public");
        List<SchemaRef> schemas = List.of(dest, open);
        SchemaRef current = new SchemaRef("negozio", "public");
        assertEquals(open, SchemaCompareView.choose(schemas, null, current));
        assertEquals(dest, SchemaCompareView.choose(schemas, "dest", current));
        assertEquals(open, SchemaCompareView.choose(schemas, "tolto", current));
        assertEquals(dest, SchemaCompareView.choose(schemas, null, new SchemaRef(null, null)));
        // I database con i soli cataloghi, come MySQL.
        SchemaRef shop = new SchemaRef("negozio", null);
        assertEquals(shop, SchemaCompareView.choose(List.of(new SchemaRef("altro", null), shop), null,
                new SchemaRef("negozio", null)));
        assertEquals(null, SchemaCompareView.choose(List.of(), null, current));
    }

    @Test
    void dueSchemiUgualiNonDannoScript() {
        Result r = SchemaComparison.compare(List.of(Fixtures.clienti("a")), List.of(Fixtures.clienti("b")),
                Options.DEFAULT);
        assertEquals(List.of(), r.differences());
        assertEquals(List.of(), SchemaComparison.migration(r, sql, "a", null, "b", true));
    }

    private static TableInfo contatti(String schema, List<String> key, ColumnDef... columns) {
        return new TableInfo(Fixtures.table(schema, "contatti"), List.of(columns), key, List.of(), List.of(), "");
    }

    /**
     * Una lettura impossibile non dà nessuno script: con la colonna
     * {@code id} due volte la chiave si toglierebbe e non si potrebbe rifare.
     */
    @Test
    void unaLetturaCheNonPuoEsistereFermaIlConfrontoPrimaDelloScript() {
        ColumnDef id = Fixtures.integer("id", false, 1);
        ColumnDef nome = Fixtures.varchar("nome", 50, true, 2);
        ColumnDef telefono = Fixtures.varchar("telefono", 50, true, 2);
        TableInfo sana = contatti("b", List.of("id"), id, nome);
        TableInfo mescolata = contatti("a", List.of("id", "id"), id, id, telefono, nome);
        for (List<TableInfo> pair : List.of(List.of(mescolata, sana), List.of(sana, mescolata))) {
            var e = assertThrows(IllegalStateException.class, () -> SchemaComparison.compare(List.of(pair.getFirst()),
                    List.of(pair.getLast()), Options.DEFAULT));
            assertTrue(e.getMessage().contains("«a.contatti»") && e.getMessage().contains("«id»"), e.getMessage());
        }
        assertThrows(IllegalStateException.class, () -> SchemaComparison.compare(List.of(mescolata), List.of(),
                Options.DEFAULT), "nemmeno una tabella nuova");
        // Una tabella da togliere non si ricrea: com'è stata letta non conta.
        assertEquals(Change.REMOVED, SchemaComparison.compare(List.of(), List.of(mescolata), Options.DEFAULT)
                .tables().getFirst().change());

        TableInfo senzaColonna = contatti("a", List.of("codice"), id, nome);
        assertTrue(assertThrows(IllegalStateException.class, () -> SchemaComparison.compare(List.of(senzaColonna),
                List.of(sana), Options.DEFAULT)).getMessage().contains("(codice)"));
        // Se la chiave non cambia lo script non la tocca, e il confronto va avanti.
        assertEquals(1, SchemaComparison.compare(List.of(contatti("a", List.of("codice"), id)),
                List.of(contatti("b", List.of("codice"), id, nome)), Options.DEFAULT).differences().size());
    }

    /** Due colonne vere che cambiano solo per le maiuscole si confrontano distinguendole. */
    @Test
    void dueColonneCheCambianoSoloPerLeMaiuscoleVoglionoLaDistinzione() {
        TableInfo a = contatti("a", List.of("ID", "id"), Fixtures.integer("ID", false, 1),
                Fixtures.integer("id", false, 2));
        TableInfo b = contatti("b", List.of("id"), Fixtures.integer("id", false, 1));
        assertTrue(assertThrows(IllegalStateException.class, () -> SchemaComparison.compare(List.of(a), List.of(b),
                Options.DEFAULT)).getMessage().contains("maiuscole"));
        Result r = SchemaComparison.compare(List.of(a), List.of(b), new Options(false, false, true));
        assertTrue(DdlScript.join(SchemaComparison.migration(r, sql, "a", null, "b", false))
                .contains("PRIMARY KEY (\"ID\", \"id\")"));
    }

    @Test
    void tabelleDistinteSoloPerMaiuscoleFermanoIlConfrontoAmbiguo() {
        ColumnDef id = Fixtures.integer("id", false, 1);
        TableInfo source = new TableInfo(Fixtures.table("origine", "registro"), List.of(id),
                List.of(), List.of(), List.of(), "");
        TableInfo exact = new TableInfo(Fixtures.table("copia", "registro"), List.of(id),
                List.of(), List.of(), List.of(), "");
        TableInfo other = new TableInfo(Fixtures.table("copia", "Registro"),
                List.of(id, Fixtures.varchar("stato", 30, true, 2)), List.of(), List.of(), List.of(), "");
        var error = assertThrows(IllegalStateException.class,
                () -> SchemaComparison.compare(List.of(source), List.of(other, exact), Options.DEFAULT));
        assertTrue(error.getMessage().contains("«Registro»") && error.getMessage().contains("«registro»"));
        Result strict = SchemaComparison.compare(List.of(source), List.of(other, exact),
                new Options(false, false, true));
        assertEquals(List.of("-- DROP TABLE \"copia\".\"Registro\";"),
                SchemaComparison.migration(strict, sql, "origine", null, "copia", false));
    }

    @Test
    void iValoriDiUnEnumContanoConLeLoroMaiuscole() {
        TableInfo a = stato("enum('uno','due')");
        assertEquals(List.of(), SchemaComparison.compareTables(a, stato("ENUM('uno','due')"), Options.DEFAULT));
        Result r = SchemaComparison.compare(List.of(a), List.of(stato("enum('Uno','due')")), Options.DEFAULT);
        assertEquals(List.of(new ItemDifference(ItemType.COLUMN, "stato", Change.CHANGED, "enum('uno','due')",
                "enum('Uno','due')")), r.tables().getFirst().items());
        List<String> script = SchemaComparison.migration(r, sql, null, null, null, false);
        assertTrue(script.toString().contains("enum('uno','due')"), script.toString());
    }

    private static TableInfo stato(String type) {
        return new TableInfo(Fixtures.table("a", "t"), List.of(new ColumnDef("stato", type, Types.CHAR, 0, 0, true,
                null, false, "", 1)), List.of(), List.of(), List.of(), "");
    }

    /** righe(prodotto, ordine) con la chiave nell'ordine dato, che non è per forza quello delle colonne. */
    private static TableInfo righe(String schema, List<String> chiave) {
        return new TableInfo(Fixtures.table(schema, "righe"),
                List.of(Fixtures.integer("prodotto", false, 1), Fixtures.integer("ordine", false, 2)), chiave,
                List.of(), List.of(), "");
    }

    @Test
    void laChiaveCompostaSiCreaNelSuoOrdine() {
        Result r = SchemaComparison.compare(List.of(righe("dev", List.of("ordine", "prodotto"))), List.of(),
                Options.DEFAULT);
        List<String> script = SchemaComparison.migration(r, sql, "dev", null, "prod", false);
        assertTrue(script.getFirst().contains("PRIMARY KEY (\"ordine\", \"prodotto\")"), script.toString());
    }

    @Test
    void unaChiaveInvertitaNellaDestinazioneSiRifa() {
        Result r = SchemaComparison.compare(List.of(righe("dev", List.of("ordine", "prodotto"))),
                List.of(righe("prod", List.of("prodotto", "ordine"))), Options.DEFAULT);
        List<String> script = SchemaComparison.migration(r, sql, "dev", null, "prod", false);
        assertEquals(2, script.size(), script.toString());
        assertTrue(script.get(1).contains("PRIMARY KEY (\"ordine\", \"prodotto\")"), script.toString());
    }

    /** Dove la chiave non si toglie, aggiungerne un'altra fallirebbe: lo script lo dice e basta. */
    @Test
    void doveLaChiaveNonSiToglieRestaSoloIlCommento() {
        for (String motore : List.of("sqlite", "duckdb")) {
            List<String> script = migrate(righe("dev", List.of("ordine", "prodotto")),
                    righe("prod", List.of("prodotto", "ordine")), motore);
            assertTrue(!script.isEmpty() && !DdlScript.hasStatements(script), script.toString());
        }
    }

    private static TableInfo legata(String name, String... verso) {
        List<ForeignKeyDef> fks = java.util.Arrays.stream(verso).map(v -> new ForeignKeyDef(name + "_" + v,
                List.of("id"), "prod", v, List.of("id"), "NO ACTION", "NO ACTION")).toList();
        return new TableInfo(Fixtures.table("prod", name), List.of(Fixtures.integer("id", false, 1)), List.of("id"),
                fks, List.of(), "");
    }

    private List<String> togli(TableInfo... tabelle) {
        Result r = SchemaComparison.compare(List.of(), List.of(tabelle), Options.DEFAULT);
        return SchemaComparison.migration(r, sql, "dev", null, "prod", true);
    }

    @Test
    void leTabelleChePuntanoSiToglionoPrima() {
        List<String> script = togli(legata("clienti"), legata("ordini", "clienti", "ordini"));
        assertEquals(2, script.size(), script.toString());
        assertTrue(script.getFirst().contains("\"ordini\""), script.toString());
    }

    @Test
    void unCicloSiSegnalaEIVincoliSiToglionoPrima() {
        List<String> script = togli(legata("a", "b"), legata("b", "a"), legata("c", "a"));
        assertEquals(6, script.size(), script.toString());
        assertTrue(script.getFirst().startsWith("--"), script.toString());
        assertTrue(script.get(1).contains("DROP CONSTRAINT"), script.toString());
        assertTrue(script.get(2).contains("DROP CONSTRAINT"), script.toString());
        // c punta ad a, fuori dal ciclo: si toglie comunque prima di lei.
        List<String> tolte = script.subList(3, 6).stream().map(x -> x.substring(x.lastIndexOf('.') + 1)).toList();
        assertEquals(List.of("\"c\"", "\"a\"", "\"b\""), tolte);
    }

    @Test
    void unaTabellaCheRestaEPuntaAUnaDaTogliereSiSegnalaSoloSeIlVincoloRimane() {
        TableInfo prima = legata("ordini", "clienti");
        List<TableInfo> prod = List.of(legata("clienti"), prima);
        // La sorgente non ha il vincolo: lo script lo toglie da sé, prima della tabella.
        Result r = SchemaComparison.compare(List.of(legata("ordini")), prod, Options.DEFAULT);
        List<String> script = SchemaComparison.migration(r, sql, "prod", null, "prod", true);
        assertEquals(2, script.size(), script.toString());
        assertTrue(script.getFirst().contains("DROP CONSTRAINT"), script.toString());
        // La sorgente punta ancora a una tabella che non ha più.
        r = SchemaComparison.compare(List.of(prima), prod, Options.DEFAULT);
        script = SchemaComparison.migration(r, sql, "prod", null, "prod", true);
        assertEquals(2, script.size(), script.toString());
        assertTrue(script.getFirst().startsWith("-- La tabella «ordini» resta"), script.toString());
    }

    /** In SQLite e DuckDB la chiave esterna si scrive solo creando la tabella. */
    @Test
    void doveAlterNonLaAggiungeLaChiaveStaNelCreate() {
        Result r = SchemaComparison.compare(List.of(legata("a_figlia", "padre"), legata("padre")), List.of(),
                Options.DEFAULT);
        for (String motore : List.of("sqlite", "duckdb")) {
            List<String> script = SchemaComparison.migration(r, dialect(motore), "prod", null, null, false);
            assertEquals(2, script.size(), script.toString());
            assertTrue(script.getFirst().contains("\"padre\""), script.toString());
            assertTrue(script.get(1).contains("REFERENCES"), script.toString());
        }
    }

    @Test
    void unCicloRestaDaRifareSoloDoveLaTabellaPuntataDeveEsserci() {
        Result r = SchemaComparison.compare(List.of(legata("a", "b"), legata("b", "a")), List.of(), Options.DEFAULT);
        List<String> sqlite = SchemaComparison.migration(r, dialect("sqlite"), "prod", null, null, false);
        assertEquals(2, sqlite.stream().filter(s -> s.contains("REFERENCES")).count(), sqlite.toString());
        List<String> duck = SchemaComparison.migration(r, dialect("duckdb"), "prod", null, null, false);
        assertEquals(1, duck.stream().filter(s -> s.contains("REFERENCES")).count(), duck.toString());
        // Quella che manca è spiegata in fondo, dopo le due tabelle.
        assertTrue(duck.getLast().startsWith("--"), duck.toString());
    }

    /** DuckDB non cambia più una tabella puntata, e vuole che la chiave puntata ci sia già. */
    @Test
    void laTabellaPuntataSiCambiaPrimaDiCreareQuellaChePunta() {
        TableInfo padre = legata("padre");
        TableInfo vecchio = new TableInfo(padre.table(), List.of(Fixtures.integer("id", false, 1),
                Fixtures.integer("vecchia", true, 2)), padre.primaryKey(), List.of(), List.of(), "");
        Result r = SchemaComparison.compare(List.of(padre, legata("figlia", "padre")), List.of(vecchio),
                Options.DEFAULT);
        List<String> script = SchemaComparison.migration(r, dialect("duckdb"), "prod", null, null, false);
        assertEquals(2, script.size(), script.toString());
        assertTrue(script.getFirst().contains("DROP COLUMN"), script.toString());
        assertTrue(script.get(1).contains("REFERENCES"), script.toString());
    }

    @Test
    void unaChiaveVersoColonneSoloUnicheRestaUnCommentoDoveIlCreateFallirebbe() {
        TableInfo padre = new TableInfo(Fixtures.table("prod", "padre"), List.of(Fixtures.integer("id", false, 1)),
                List.of(), List.of(), List.of(new IndexDef("uno", true, List.of("id"))), "");
        Result r = SchemaComparison.compare(List.of(padre, legata("figlia", "padre")), List.of(), Options.DEFAULT);
        List<String> duck = SchemaComparison.migration(r, dialect("duckdb"), "prod", null, null, false);
        assertTrue(duck.stream().noneMatch(s -> s.contains("REFERENCES")), duck.toString());
        assertTrue(duck.getLast().startsWith("--"), duck.toString());
        List<String> sqlite = SchemaComparison.migration(r, dialect("sqlite"), "prod", null, null, false);
        assertTrue(sqlite.stream().anyMatch(s -> s.contains("REFERENCES")), sqlite.toString());
    }
}
