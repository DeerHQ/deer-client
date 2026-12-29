package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.app.I18n;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Che cosa propone il progettista quando si annulla la transazione dei suoi «Applica». */
class FormerNamesTest {
    private static final TableRef TABLE = new TableRef(null, "app", "clienti");
    private static final TableSpec START = table(there("id"), there("nome"), there("citta"));

    private final DdlDialect sql = new GenericDdlDialect();

    @Test
    void annullataLaRinominaDiUnaColonnaSiRinominaDiNuovo() {
        TableSpec wanted = table(there("id"), was("nome", "ragione"), there("citta"));
        FormerNames names = FormerNames.UNCHANGED.applied(wanted);
        // Dopo «Applica» le colonne hanno già il nome nuovo; poi l'utente scrive un commento.
        TableSpec later = table(there("id").withComment("chiave"), there("ragione"), there("citta"));
        assertEquals("""
                ALTER TABLE "app"."clienti" RENAME COLUMN "nome" TO "ragione";
                COMMENT ON COLUMN "app"."clienti"."id" IS 'chiave';
                """, afterRollback(names, later));
    }

    @Test
    void annullateDueRinomineDiFilaSiRinominaDalPrimoNome() {
        FormerNames names = FormerNames.UNCHANGED
                .applied(table(there("id"), was("nome", "ragione"), there("citta")))
                .applied(table(there("id"), was("ragione", "titolo"), there("citta")));
        assertEquals("""
                ALTER TABLE "app"."clienti" RENAME COLUMN "nome" TO "titolo";
                """, afterRollback(names, table(there("id"), there("titolo"), there("citta"))));
        // Una terza rinomina non ancora applicata, e un'altra che riporta il nome com'era.
        assertEquals("""
                ALTER TABLE "app"."clienti" RENAME COLUMN "nome" TO "intestazione";
                """, afterRollback(names, table(there("id"), was("titolo", "intestazione"), there("citta"))));
        assertEquals("", afterRollback(names, table(there("id"), was("titolo", "nome"), there("citta"))));
    }

    @Test
    void ilNomeLasciatoLiberoNonConfondeLeColonne() {
        // «nome» diventa «citta», «citta» diventa «luogo», e un'altra colonna prende il nome «nome».
        FormerNames names = FormerNames.UNCHANGED.applied(table(there("id"), was("citta", "luogo"),
                was("nome", "citta"), was(null, "nome")));
        assertEquals("""
                ALTER TABLE "app"."clienti" RENAME COLUMN "citta" TO "luogo";
                ALTER TABLE "app"."clienti" RENAME COLUMN "nome" TO "citta";
                ALTER TABLE "app"."clienti" ADD COLUMN "nome" INTEGER;
                """ + "-- " + I18n.t("features.ddl.orderUnchanged") + "\n", afterRollback(names, table(there("id"), there("luogo"), there("citta"), there("nome"))));
    }

    @Test
    void unaColonnaAggiuntaEPoiRinominataSiAggiungeDiNuovo() {
        FormerNames names = FormerNames.UNCHANGED
                .applied(table(there("id"), there("nome"), there("citta"), was(null, "note")))
                .applied(table(there("id"), there("nome"), there("citta"), was("note", "appunti")));
        assertEquals("""
                ALTER TABLE "app"."clienti" ADD COLUMN "appunti" INTEGER;
                """, afterRollback(names, table(there("id"), there("nome"), there("citta"), there("appunti"))));
    }

    /** La rinomina è riuscita, la colonna nuova no; poi il rollback toglie anche la rinomina. */
    @Test
    void annullatoUnoScriptFermatoAMetaSiRinominaDiNuovo() {
        TableSpec wanted = table(there("id"), was("nome", "ragione"), there("citta"), was(null, "note"));
        TableSpec half = table(there("id"), there("ragione"), there("citta"));
        FormerNames names = FormerNames.UNCHANGED.stopped(START, wanted, half, TableDiff.progress(START, wanted, half, 1, sql));
        assertEquals("""
                ALTER TABLE "app"."clienti" RENAME COLUMN "nome" TO "ragione";
                ALTER TABLE "app"."clienti" ADD COLUMN "note" INTEGER;
                """, afterRollback(names, TableDiff.remaining(START, wanted, half)));
    }

    /** Come {@link TableDesigner#undone}: il database è tornato a {@code START}. */
    private String afterRollback(FormerNames names, TableSpec shown) {
        return DdlScript.join(TableDiff.alterStatements(START,
                TableDiff.remaining(START, names.restore(shown), START), sql));
    }

    private static TableSpec table(ColumnSpec... columns) {
        return new TableSpec(TABLE, List.of(columns), List.of(), List.of(), "");
    }

    private static ColumnSpec there(String name) {
        return was(name, name);
    }

    private static ColumnSpec was(String before, String name) {
        return new ColumnSpec(before, name, "INTEGER", 0, 0, false, "", false, false, "");
    }
}
