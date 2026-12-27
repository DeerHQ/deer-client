package deer.client.app.objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.I18n;
import deer.client.db.AssignedColumns;
import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IdentityInsert;
import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.SqlParameters;
import java.sql.Types;
import java.util.List;
import org.junit.jupiter.api.Test;

class ObjectSqlTest {
    private final StandardPlugin plugin = new StandardPlugin();

    private static ColumnDef col(String name, int ordinal) {
        return new ColumnDef(name, "INTEGER", Types.INTEGER, 10, 0, true, null, false, "", ordinal);
    }

    private static TableInfo table(String name, List<String> cols, List<String> pk, List<ForeignKeyDef> fks,
            List<IndexDef> indexes) {
        List<ColumnDef> columns = new java.util.ArrayList<>();
        for (int i = 0; i < cols.size(); i++) {
            columns.add(col(cols.get(i), i + 1));
        }
        return new TableInfo(new MetaNode(MetaKind.TABLE, name, null, "s", null, null, "", false), columns, pk, fks,
                indexes, "");
    }

    private static ForeignKeyDef fk(String col, String refTable, String refCol) {
        return new ForeignKeyDef("", List.of(col), "s", refTable, List.of(refCol), null, null);
    }

    @Test
    void laSelectPerChiaveUsaLaChiavePrimariaConParametri() {
        TableInfo t = table("ordini", List.of("id", "anno", "importo"), List.of("id", "anno"), List.of(), List.of());
        assertEquals("""
                SELECT "id",
                       "anno",
                       "importo"
                FROM "s"."ordini"
                WHERE "id" = :id
                  AND "anno" = :anno;
                """, ObjectSql.selectByKey(plugin, t));
    }

    @Test
    void senzaChiavePrimariaVaBeneUnIndiceUnivocoAltrimentiTutteLeColonne() {
        TableInfo conIndice = table("t", List.of("a", "b"), List.of(), List.of(),
                List.of(new IndexDef("i", false, List.of("a")), new IndexDef("u", true, List.of("b"))));
        assertEquals(List.of("b"), ObjectSql.keyOf(conIndice));
        TableInfo senza = table("t", List.of("a", "b"), List.of(), List.of(), List.of());
        assertEquals(List.of("a", "b"), ObjectSql.keyOf(senza));
    }

    @Test
    void ilMergeHaUnParametroPerColonna() {
        TableInfo t = table("clienti", List.of("id", "nome"), List.of("id"), List.of(), List.of());
        assertEquals("""
                MERGE INTO "s"."clienti" AS t
                USING (VALUES (:id, :nome)) AS s ("id", "nome")
                ON t."id" = s."id"
                WHEN MATCHED THEN UPDATE SET "nome" = s."nome"
                WHEN NOT MATCHED THEN INSERT ("id", "nome")
                  VALUES (s."id", s."nome");
                """, ObjectSql.merge(plugin, t, AssignedColumns.NONE));
    }

    @Test
    void laJoinSegueLeChiaviEsterneNeiDueVersi() {
        TableInfo clienti = table("clienti", List.of("id"), List.of("id"), List.of(), List.of());
        TableInfo ordini = table("ordini", List.of("id", "cliente_id"), List.of("id"),
                List.of(fk("cliente_id", "clienti", "id")), List.of());
        TableInfo righe = table("righe_ordine", List.of("ordine_id"), List.of(),
                List.of(fk("ordine_id", "ordini", "id")), List.of());
        assertEquals("""
                SELECT c."id",
                       o."id",
                       o."cliente_id",
                       ro."ordine_id"
                FROM "s"."clienti" c
                JOIN "s"."ordini" o ON o."cliente_id" = c."id"
                JOIN "s"."righe_ordine" ro ON ro."ordine_id" = o."id";
                """, ObjectSql.join(plugin, List.of(clienti, ordini, righe)));
    }

    @Test
    void unaTabellaNonCollegataVaInCrossJoinConUnCommento() {
        TableInfo a = table("alfa", List.of("x"), List.of(), List.of(), List.of());
        TableInfo b = table("beta", List.of("y"), List.of(), List.of(), List.of());
        assertEquals("""
                SELECT a."x",
                       b."y"
                FROM "s"."alfa" a
                -- nessuna chiave esterna collega beta alle altre tabelle
                CROSS JOIN "s"."beta" b;
                """, ObjectSql.join(plugin, List.of(a, b)));
    }

    @Test
    void unGruppoCollegatoRestaUnitoAncheSeLaPrimaTabellaEIndipendente() {
        TableInfo giorni = table("giorni", List.of("g"), List.of("g"), List.of(), List.of());
        TableInfo clienti = table("clienti", List.of("id"), List.of("id"), List.of(), List.of());
        TableInfo fatture = table("fatture", List.of("cliente"), List.of(),
                List.of(fk("cliente", "clienti", "id")), List.of());
        assertEquals("""
                SELECT g."g",
                       c."id",
                       f."cliente"
                FROM "s"."giorni" g
                -- %s
                CROSS JOIN "s"."clienti" c
                JOIN "s"."fatture" f ON f."cliente" = c."id";
                """.formatted(I18n.t("objects.join.otherGroup", "clienti")),
                ObjectSql.join(plugin, List.of(giorni, clienti, fatture)));
    }

    @Test
    void dueVincoliVersoLaStessaTabellaSonoDueRuoliConDueAlias() {
        TableInfo clienti = table("clienti", List.of("id"), List.of("id"), List.of(), List.of());
        TableInfo giri = table("giroconti", List.of("da", "a"), List.of(),
                List.of(fk("da", "clienti", "id"), fk("a", "clienti", "id")), List.of());
        assertEquals("""
                SELECT c."id",
                       g."da",
                       g."a",
                       c2."id"
                FROM "s"."clienti" c
                JOIN "s"."giroconti" g ON g."da" = c."id"
                JOIN "s"."clienti" c2 ON g."a" = c2."id";
                """, ObjectSql.join(plugin, List.of(clienti, giri)));
        assertEquals("""
                SELECT g."da",
                       g."a",
                       c."id",
                       c2."id"
                FROM "s"."giroconti" g
                JOIN "s"."clienti" c ON g."da" = c."id"
                JOIN "s"."clienti" c2 ON g."a" = c2."id";
                """, ObjectSql.join(plugin, List.of(giri, clienti)));
    }

    @Test
    void unVincoloDiUnAltraTabellaNonSiAggiungeConAnd() {
        TableInfo clienti = table("clienti", List.of("id"), List.of("id"), List.of(), List.of());
        TableInfo ordini = table("ordini", List.of("id", "cliente"), List.of("id"),
                List.of(fk("cliente", "clienti", "id")), List.of());
        TableInfo fatture = table("fatture", List.of("ordine", "cliente"), List.of(),
                List.of(fk("cliente", "clienti", "id"), fk("ordine", "ordini", "id")), List.of());
        assertEquals("""
                SELECT c."id",
                       o."id",
                       o."cliente",
                       f."ordine",
                       f."cliente"
                FROM "s"."clienti" c
                JOIN "s"."ordini" o ON o."cliente" = c."id"
                -- %s
                JOIN "s"."fatture" f ON f."ordine" = o."id";
                """.formatted(I18n.t("objects.join.unusedKey", "f.\"cliente\" = c.\"id\"")),
                ObjectSql.join(plugin, List.of(clienti, ordini, fatture)));
    }

    @Test
    void gliAliasSonoBreviDistintiENonParoleSql() {
        assertEquals(List.of("c", "c2", "ro", "oi", "on_", "t"), ObjectSql.aliases(List.of("clienti", "contatti",
                "righe_ordine", "OrdineItem", "ordini_nuovi", "_")));
        assertEquals(List.of("on_", "on_2", "us", "use_"), ObjectSql.aliases(List.of("order_notes", "open_nodes",
                "user_sessions", "user_setting_entries")));
    }

    @Test
    void ogniColonnaHaUnParametroSuoCheLEditorRiconosce() {
        List<String> cols = List.of("codice esterno", "codice-esterno", "codice_esterno", "2026", "_id", "Nome", "nome",
                "à", "codice_esterno_2");
        List<String> params = List.of(":codice_esterno_3", ":codice_esterno_4", ":codice_esterno", ":p2026", ":p_id", ":Nome",
                ":nome_2", ":p_", ":codice_esterno_2");
        assertEquals(params, List.copyOf(ObjectSql.params(cols).values()));
        String sql = ObjectSql.insert(plugin, table("t", cols, List.of(), List.of(), List.of()), AssignedColumns.NONE);
        assertEquals(params, SqlParameters.find(sql, SqlFlavor.STANDARD).stream().map(p -> ":" + p.name()).toList());
    }

    @Test
    void lUpdateUsaLaChiaveUnivocaESenzaColonneDaAggiornareDicePerche() {
        IndexDef unico = new IndexDef("k", true, List.of("k"));
        TableInfo unica = table("unica", List.of("k", "nome"), List.of(), List.of(), List.of(unico));
        assertEquals("""
                UPDATE "s"."unica"
                SET "nome" = :nome
                WHERE "k" = :k;
                """, ObjectSql.update(plugin, unica, AssignedColumns.NONE));
        assertEquals("""
                DELETE FROM "s"."unica"
                WHERE "k" = :k;
                """, ObjectSql.delete(plugin, unica));
        TableInfo senza = table("senza", List.of("nota", "codice"), List.of(), List.of(), List.of());
        TableInfo solo = table("solo", List.of("id"), List.of("id"), List.of(), List.of());
        assertEquals("-- " + I18n.t("objects.update.noKey", "senza") + "\n", ObjectSql.update(plugin, senza, AssignedColumns.NONE));
        assertEquals("-- " + I18n.t("objects.update.onlyKey", "solo") + "\n", ObjectSql.update(plugin, solo, AssignedColumns.NONE));
        assertTrue(ObjectSql.updateProblem(unica, AssignedColumns.NONE).isEmpty());
    }

    /** I modelli del navigatore non scrivono le colonne calcolate né quelle che assegna il server. */
    @Test
    void iModelliNonScrivonoLeColonneCheAssegnaIlDatabase() {
        ColumnDef doppio = new ColumnDef("doppio", "INTEGER", Types.INTEGER, 10, 0, true, null, false, "", 3, true);
        TableInfo t = new TableInfo(new MetaNode(MetaKind.TABLE, "c", null, "s", null, null, "", false),
                List.of(col("id", 1), col("pezzi", 2), doppio, col("rev", 4), col("numero", 5)), List.of("id"),
                List.of(), List.of(), "");
        AssignedColumns assigned = new AssignedColumns(java.util.Set.of("rev"), java.util.Set.of("numero"),
                IdentityInsert.OVERRIDING);
        assertEquals("""
                INSERT INTO "s"."c" ("id", "pezzi")
                VALUES (:id, :pezzi);
                """, ObjectSql.insert(plugin, t, assigned));
        assertEquals("""
                UPDATE "s"."c"
                SET "pezzi" = :pezzi
                WHERE "id" = :id;
                """, ObjectSql.update(plugin, t, assigned));
        String merge = ObjectSql.merge(plugin, t, assigned);
        assertTrue(merge.contains(":pezzi"), merge);
        for (String column : List.of("doppio", "rev", "numero")) {
            assertTrue(!merge.contains(column), merge);
        }
        TableInfo solo = new TableInfo(t.table(), List.of(col("id", 1), doppio), List.of("id"), List.of(), List.of(),
                "");
        assertEquals("-- " + I18n.t("objects.update.onlyAssigned", "c") + "\n",
                ObjectSql.update(plugin, solo, AssignedColumns.NONE));
    }
}
