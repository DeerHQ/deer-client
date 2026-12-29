package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.Secret;
import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.IndexDetail;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.IndexAnalysis;
import deer.client.db.admin.IndexFinding;
import deer.client.db.admin.MaintenanceScope;
import deer.client.db.admin.MaintenanceTask;
import deer.client.db.admin.RoleInfo;
import deer.client.db.admin.RoleSpec;
import java.sql.Types;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Le istruzioni di amministrazione scritte per PostgreSQL, senza server. */
class PostgresAmministrazioneTest {
    private final PostgresPlugin plugin = new PostgresPlugin();
    private final AdminDialect admin = plugin.admin();

    @Test
    void ilVerificatoreScramCoincideConLEsempioDellRfc7677() {
        String v = ScramVerifier.of("pencil".toCharArray(), Base64.getDecoder().decode("W22ZaJ0SNY7soEsUEjb6gQ=="),
                4096);
        assertEquals("SCRAM-SHA-256$4096:W22ZaJ0SNY7soEsUEjb6gQ==$WG5d8oPm3OtcPnkdi4Uo7BkeZkBFzpcXkuLmtbsT4qY="
                + ":wfPLwcE6nTWhTAmQ7tl2KeoiWGPlZqQxSrmfPwDl2dU=", v);
        assertFalse(ScramVerifier.supports("caffè".toCharArray()));
        assertFalse(ScramVerifier.supports(new char[0]));
    }

    @Test
    void laPasswordNonArrivaMaiInChiaroNeAlServerNeAllAnteprima() {
        String pw = "Prova-123-non-vera";
        var spec = new RoleSpec("lettore", "", true, Set.of("CREATEDB"), "2030-01-31", 5, List.of("analisti"),
                Secret.of(pw));
        List<AdminStatement> st = admin.createRole(spec);
        AdminStatement create = st.getFirst();
        assertTrue(create.hasSecret());
        assertFalse(create.sql().contains(pw), "al server va il verificatore, non la password");
        assertTrue(create.sql().contains("PASSWORD 'SCRAM-SHA-256$4096:"), create.sql());
        assertFalse(create.shown().contains(pw));
        assertFalse(create.shown().contains("SCRAM-SHA-256"));
        assertTrue(create.shown().contains("'" + AdminStatement.MASK + "'"), create.shown());
        assertTrue(create.shown().startsWith("CREATE ROLE \"lettore\" WITH LOGIN CREATEDB NOINHERIT CONNECTION LIMIT 5 "
                + "VALID UNTIL '2030-01-31'"), create.shown());
        assertEquals("GRANT \"analisti\" TO \"lettore\";", st.get(1).sql());
        assertEquals("errore vicino a " + AdminStatement.MASK, create.scrub("errore vicino a " + pw));
    }

    @Test
    void laModificaScriveSoloLeDifferenze() {
        var current = new RoleInfo("app", "", true, Set.of("INHERIT"), "", -1, List.of("a"));
        var wanted = new RoleSpec("app", "", true, Set.of("INHERIT", "CREATEROLE"), "", 10, List.of("b"), null);
        List<String> sql = admin.alterRole(current, wanted).stream().map(AdminStatement::sql).toList();
        assertEquals(List.of("ALTER ROLE \"app\" WITH CREATEROLE CONNECTION LIMIT 10;", "GRANT \"b\" TO \"app\";",
                "REVOKE \"a\" FROM \"app\";"), sql);
        assertEquals(List.of(), admin.alterRole(current, new RoleSpec("app", "", true, Set.of("INHERIT"), "", -1,
                List.of("a"), null)));
        var limited = new RoleInfo("app", "", true, Set.of("INHERIT"), "", 2, List.of());
        assertEquals("ALTER ROLE \"app\" WITH CONNECTION LIMIT -2;", admin.alterRole(limited, new RoleSpec("app", "",
                true, Set.of("INHERIT"), "", -2, List.of(), null)).getFirst().sql(), "lo rifiuta il server");
        assertEquals("DROP ROLE \"Strano Nome\";", admin.dropRole(new RoleInfo("Strano Nome", "", false, Set.of(),
                "", -1, List.of())).getFirst().sql());
    }

    @Test
    void grantERevokeSuUnaTabella() {
        MetaNode t = new MetaNode(MetaKind.TABLE, "ordini", null, "vendite", null, null, "", false);
        RoleInfo r = new RoleInfo("lettore", "", true, Set.of(), "", -1, List.of());
        assertEquals("GRANT SELECT ON TABLE \"vendite\".\"ordini\" TO \"lettore\";", admin.grant(t, "SELECT", r).sql());
        assertEquals("REVOKE UPDATE ON TABLE \"vendite\".\"ordini\" FROM \"lettore\";", admin.revoke(t, "UPDATE", r).sql());
    }

    @Test
    void manutenzioneConOpzioni() {
        MetaNode t = new MetaNode(MetaKind.TABLE, "ordini", null, "vendite", null, null, "", false);
        MaintenanceTask vacuum = admin.maintenanceTasks(MaintenanceScope.TABLE).getFirst();
        assertEquals(List.of("VACUUM (FULL, ANALYZE) \"vendite\".\"ordini\";"),
                admin.maintenanceSql(vacuum, Set.of("FULL", "ANALYZE"), t));
        MaintenanceTask reindex = admin.maintenanceTasks(MaintenanceScope.INDEX).getFirst();
        MetaNode ix = new MetaNode(MetaKind.INDEX, "ordini_data", null, "vendite", "ordini", null, "", true);
        assertEquals(List.of("REINDEX INDEX CONCURRENTLY \"vendite\".\"ordini_data\";"),
                admin.maintenanceSql(reindex, Set.of("CONCURRENTLY"), ix));
    }

    @Test
    void iComandiUsanoLoSchemaDellaPartizioneAncheSeDiversoDaQuelloDellaMadre() {
        MetaNode table = new MetaNode(MetaKind.TABLE, "ordini", null, "vendita", null, null, "", false);
        MetaNode part = new MetaNode(MetaKind.PARTITION, "ordini.2025", null, "storico", "ordini", null, "", true);
        assertEquals("ALTER TABLE \"vendita\".\"ordini\" DETACH PARTITION \"storico\".\"ordini.2025\";",
                admin.detachPartitionSql(table, part));
        assertEquals("DROP TABLE \"storico\".\"ordini.2025\";", admin.dropPartitionSql(table, part));
        assertEquals("ALTER TABLE \"vendita\".\"ordini\" ATTACH PARTITION \"storico\".\"ordini.2025\"\n    DEFAULT;",
                admin.attachPartitionSql(table, part, "DEFAULT"));
    }

    @Test
    void partizioniEReplica() {
        MetaNode t = new MetaNode(MetaKind.TABLE, "misure", null, "public", null, null, "", false);
        assertEquals("CREATE TABLE \"public\".\"misure_2026\" PARTITION OF \"public\".\"misure\"\n"
                + "    FOR VALUES FROM ('2026-01-01') TO ('2027-01-01');",
                admin.createPartitionSql(t, "misure_2026", "FOR VALUES FROM ('2026-01-01') TO ('2027-01-01');"));
        MetaNode p = new MetaNode(MetaKind.PARTITION, "misure_2026", null, "public", "misure", null, "", true);
        assertEquals("ALTER TABLE \"public\".\"misure\" DETACH PARTITION \"public\".\"misure_2026\";", admin.detachPartitionSql(t, p));
        AdminStatement sub = admin.createSubscription("s", "host=h dbname=d user=u password='x y'", List.of("p"));
        assertTrue(sub.sql().contains("password=''x y''"), sub.sql());
        assertFalse(sub.shown().contains("x y"), sub.shown());
        assertTrue(sub.shown().contains("password=" + AdminStatement.MASK), sub.shown());
        assertEquals("CREATE PUBLICATION \"pub\" FOR TABLE \"public\".\"a\", \"Vendite\".\"b\";",
                admin.createPublicationSql("pub", List.of("public.a", "Vendite.b")));
    }

    @Test
    void lAnalisiDegliIndiciTrovaDoppiCopertiEChiaviSenzaIndice() {
        MetaNode ordini = new MetaNode(MetaKind.TABLE, "ordini", null, "public", null, null, "", false);
        var col = new ColumnDef("id", "int4", Types.INTEGER, 10, 0, false, null, false, null, 1);
        TableInfo info = new TableInfo(ordini, List.of(col), List.of("id"),
                List.of(new ForeignKeyDef("ordini_cliente_fk", List.of("cliente_id"), "public", "clienti",
                        List.of("id"), "", ""), new ForeignKeyDef("ordini_data_fk", List.of("data"), "public", "giorni",
                        List.of("g"), "", "")),
                List.of(index("ordini_pkey", true, "", "id"), index("ordini_data", false, "", "data", "stato"),
                        index("ordini_data_bis", false, "", "data", "stato"),
                        index("ordini_data_sola", false, "", "data"), index("ordini_id", false, "", "id")),
                null);
        List<IndexFinding> f = IndexAnalysis.analyze(plugin, List.of(info));
        assertTrue(f.stream().anyMatch(x -> x.kind() == IndexFinding.Kind.DUPLICATE
                && x.index().equals("ordini_data_bis") && x.script().equals("DROP INDEX \"public\".\"ordini_data_bis\";")),
                f.toString());
        assertTrue(f.stream().anyMatch(x -> x.kind() == IndexFinding.Kind.OVERLAPPING
                && x.index().equals("ordini_data_sola")), f.toString());
        assertTrue(f.stream().anyMatch(x -> x.kind() == IndexFinding.Kind.DUPLICATE && x.index().equals("ordini_id")),
                "il doppione della chiave primaria si toglie, la chiave resta: " + f);
        assertFalse(f.stream().anyMatch(x -> "ordini_pkey".equals(x.index())), f.toString());
        assertTrue(f.stream().anyMatch(x -> x.kind() == IndexFinding.Kind.FOREIGN_KEY_WITHOUT_INDEX
                && x.script().startsWith("CREATE INDEX") && x.script().contains("(\"cliente_id\")")), f.toString());
        assertFalse(f.stream().anyMatch(x -> x.kind() == IndexFinding.Kind.FOREIGN_KEY_WITHOUT_INDEX
                && x.columns().equals(List.of("data"))), "la chiave su data è retta da ordini_data: " + f);
    }

    /** Un indice letto fino in fondo; la condizione è vuota se comprende tutte le righe. */
    private static IndexDef index(String name, boolean unique, String predicate, String... columns) {
        return new IndexDef(name, unique, List.of(columns), new IndexDetail("postgresql", "", "", predicate));
    }

    private List<String> redundant(IndexDef... indexes) {
        MetaNode t = new MetaNode(MetaKind.TABLE, "t", null, "public", null, null, "", false);
        return IndexAnalysis.redundant(plugin, new TableInfo(t, List.of(), List.of("id"), List.of(),
                List.of(indexes), "")).stream().map(IndexFinding::index).toList();
    }

    /** Si toglie un indice unico solo se un altro impone di sicuro la stessa cosa. */
    @Test
    void duePromesseDiverseNonSonoUnDoppione() {
        assertEquals(List.of(), redundant(index("a", true, "attivo", "zona"), index("b", true, "NOT attivo", "zona")));
        assertEquals(List.of(), redundant(index("a", true, "attivo", "zona"), index("b", true, "", "zona")));
        assertEquals(List.of(), redundant(index("a", true, "", "codice"), index("b", true, "", "Codice")));
        assertEquals(List.of(), redundant(index("a", false, "attivo", "zona"),
                index("b", false, "NOT attivo", "zona", "id")));
        assertEquals(List.of(), redundant(new IndexDef("a", true, List.of("zona")), index("b", true, "", "zona")),
                "di un indice letto in parte non si sa abbastanza");
        assertEquals(List.of(), redundant(index("a", true, "", "zona"), new IndexDef("b", true, List.of("zona"),
                new IndexDetail("postgresql", "", "USING btree (zona) NULLS NOT DISTINCT", ""))));
        assertEquals(List.of("b"), redundant(index("a", true, "attivo", "zona"), index("b", true, "attivo", "zona")));
    }

    /** Un indice unico e quello del vincolo hanno le stesse colonne: li distingue solo il catalogo. */
    @Test
    void lIndiceDiUnVincoloResta() {
        IndexDetail plain = new IndexDetail("postgresql", "", "", "");
        IndexDef key = new IndexDef("t_pkey", true, List.of("id"), plain, true);
        assertEquals(List.of("a"), redundant(index("a", true, "", "id"), key));
        assertEquals(List.of("a"), redundant(key, index("a", true, "", "id")));
        assertEquals(List.of(), redundant(key, new IndexDef("t_key", true, List.of("id"), plain, true)));
        assertEquals(List.of(), redundant(index("a", true, "", "id"),
                new IndexDef("t_fk", false, List.of("id"), plain, true)), "l'indice unico impone di più");
    }

    @Test
    void unIndiceMaiUsatoNonSiToglieDueVolteNeAlPostoDiUnAltro() {
        MetaNode t = new MetaNode(MetaKind.TABLE, "t", null, "public", null, null, "", false);
        List<TableInfo> tables = List.of(new TableInfo(t, List.of(), List.of("id"), List.of(), List.of(
                index("coppia1", false, "", "a"), index("coppia2", false, "", "a"), index("corto", false, "", "b"),
                index("lungo", false, "", "b", "c"), index("parziale", false, "attivo", "d"),
                index("unico", true, "", "e")), ""));
        List<IndexFinding> unused = java.util.stream.Stream.of("coppia1", "coppia2", "lungo", "parziale", "unico")
                .map(n -> IndexAnalysis.unused(plugin, t, n, "0")).toList();
        List<IndexFinding> all = IndexAnalysis.withUnused(tables, IndexAnalysis.analyze(plugin, tables), unused);
        assertEquals(List.of("coppia2", "corto", "parziale"), all.stream().map(IndexFinding::index).toList(),
                "coppia1 e lungo restano: fanno il lavoro di quelli tolti");
        assertEquals("attivo", all.getLast().condition());
        assertEquals(List.of("d"), all.getLast().columns());
    }

    /** Una chiave esterna non è retta da un indice che lascia fuori delle righe. */
    @Test
    void unIndiceConUnaCondizioneNonReggeUnaChiaveEsterna() {
        MetaNode t = new MetaNode(MetaKind.TABLE, "t", null, "public", null, null, "", false);
        ForeignKeyDef fk = new ForeignKeyDef("fk", List.of("a"), "public", "p", List.of("id"), "", "");
        TableInfo info = new TableInfo(t, List.of(), List.of(), List.of(fk), List.of(index("x", false, "b", "a")), "");
        assertEquals(1, IndexAnalysis.foreignKeysWithoutIndex(plugin, info).size());
    }

    /** I nomi degli indici che si propone di togliere, se nessuno di quelli dati è mai stato letto. */
    private List<String> unused(List<TableInfo> tables, String table, String... names) {
        MetaNode t = tables.stream().map(TableInfo::table).filter(n -> n.name().equals(table)).findFirst()
                .orElseThrow();
        List<IndexFinding> unused = java.util.stream.Stream.of(names)
                .map(n -> IndexAnalysis.unused(plugin, t, n, "0")).toList();
        return IndexAnalysis.withUnused(tables, IndexAnalysis.analyze(plugin, tables), unused).stream()
                .filter(f -> f.kind() != IndexFinding.Kind.FOREIGN_KEY_WITHOUT_INDEX).map(IndexFinding::index).toList();
    }

    private static TableInfo table(String name, List<ForeignKeyDef> keys, IndexDef... indexes) {
        return new TableInfo(new MetaNode(MetaKind.TABLE, name, null, "public", null, null, "", false), List.of(),
                List.of("id"), keys, List.of(indexes), "");
    }

    private static ForeignKeyDef key(List<String> columns, String refTable, List<String> refColumns) {
        return new ForeignKeyDef("fk", columns, null, refTable, refColumns, "", "");
    }

    /** MySQL rifiuta di toglierlo; altrove l'analisi dopo proporrebbe di rifarlo. */
    @Test
    void lUltimoIndiceDiUnaChiaveEsternaRestaAncheSeMaiUsato() {
        List<ForeignKeyDef> one = List.of(key(List.of("ref"), "genitori", List.of("id")));
        assertEquals(List.of("ix_nome"), unused(List.of(table("figli", one, index("ix_ref", false, "", "ref"),
                index("ix_nome", false, "", "nome"))), "figli", "ix_ref", "ix_nome"));
        assertEquals(List.of("a"), unused(List.of(table("figli", one, index("a", false, "", "ref", "x"),
                index("b", false, "", "ref", "y"))), "figli", "a", "b"), "di due se ne toglie uno solo");
        assertEquals(List.of(), unused(List.of(table("figli", one, index("a", false, "", "ref"),
                index("b", false, "attivo", "ref", "y"))), "figli", "a"), "una condizione lascia fuori delle righe");

        List<ForeignKeyDef> two = List.of(key(List.of("x", "y"), "genitori", List.of("a", "b")));
        assertEquals(List.of("giro"), unused(List.of(table("figli", two, index("giro", false, "", "y", "x"),
                index("dritto", false, "", "x", "y"))), "figli", "dritto", "giro"),
                "resta quello con l'ordine della chiave");
        assertEquals(List.of(), unused(List.of(table("figli", two, index("giro", false, "", "y", "x"))),
                "figli", "giro"));
    }

    /** InnoDB vuole un indice anche sulle colonne puntate, e non sempre è unico. */
    @Test
    void lUltimoIndiceDelleColonnePuntateResta() {
        List<TableInfo> tables = List.of(table("genitori", List.of(), index("ix_codice", false, "", "codice"),
                index("ix_nome", false, "", "nome")),
                table("figli", List.of(key(List.of("id"), "genitori", List.of("codice")))));
        assertEquals(List.of("ix_nome"), unused(tables, "genitori", "ix_codice", "ix_nome"));
    }
}
