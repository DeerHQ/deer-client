package deer.client.app.simulation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.ai.AiProblem;
import deer.client.ai.ExplainedAiException;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.core.Explanation;
import deer.client.db.ColumnDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.simulation.SchemaSource;
import deer.client.simulation.SimulationEngine;
import deer.client.simulation.SimulationException;
import deer.client.simulation.SimulationModel;
import deer.client.simulation.SimulationSettings;
import deer.client.sql.SqlFlavor;
import java.sql.Types;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Errori e avvisi della simulazione nella lingua dell'interfaccia. */
class ErroriDellaSimulazioneTest {
    private static final TableInfo CUSTOMERS = new TableInfo(new MetaNode(MetaKind.TABLE, "customers", null,
            "public", null, null, "", false), List.of(new ColumnDef("id", "int4", Types.INTEGER, 10, 0, false,
                    null, false, "", 1)), List.of("id"), List.of(), List.of(), "");
    private static final SchemaSource CATALOG = (schema, name) -> CompletableFuture.completedFuture(
            Optional.of(CUSTOMERS));

    @AfterEach
    void ripristina() {
        I18n.init("it");
    }

    private static SimulationEngine engine(SchemaSource schema, SimulationModel model) {
        return new SimulationEngine(schema, model, () -> new SimulationSettings("", 2, 7), SqlFlavor.POSTGRESQL,
                "PostgreSQL");
    }

    private static SimulationModel answering(String reply) {
        return (system, user) -> CompletableFuture.completedFuture(reply);
    }

    /** L'errore come lo mostra l'editor nella lingua; il messaggio dell'eccezione deve restare italiano. */
    private static String shown(String lang, SchemaSource schema, SimulationModel model, String sql) {
        I18n.init(lang);
        try (SimulationEngine e = engine(schema, model)) {
            CompletionException x = assertThrows(CompletionException.class, () -> e.simulate(sql).join());
            assertTrue(x.getCause().getMessage().startsWith(SimulationException.MARK), x.getCause().getMessage());
            return Fx.message(x);
        }
    }

    @Test
    void ilMotivoDiUnAltroModuloSiDiceNellaLinguaDentroQuelloDellaSimulazione() {
        SimulationModel silent = (system, user) -> CompletableFuture.failedFuture(
                new ExplainedAiException(Explanation.of(AiProblem.UNREACHABLE)));
        assertEquals("[simulated] the model does not answer: " + ExplanationTexts.text(english(
                AiProblem.UNREACHABLE)), shown("en", CATALOG, silent, "SELECT * FROM customers"));
        SchemaSource unreadable = (schema, name) -> CompletableFuture.failedFuture(
                new IllegalStateException("password authentication failed"));
        assertEquals("[simuliert] das Schema von customers lässt sich nicht lesen: password authentication failed",
                shown("de", unreadable, answering(""), "SELECT * FROM customers"));
    }

    private static Explanation english(AiProblem problem) {
        I18n.init("en");
        return Explanation.of(problem);
    }

    @Test
    void iProblemiDiUnaRispostaNonValidaSeguonoLaLinguaUnoPerUno() {
        String reply = "{\"tables\": {\"public.customers\": [{\"id\": \"uno\"}, {\"id\": 1, \"età\": 3}]}}";
        assertEquals("[simulé] le modèle a donné deux réponses non valides, aucune donnée n’a été affichée : "
                + "public.customers ligne 1, id : entier attendu, trouvé \"uno\" ; "
                + "public.customers ligne 2 : la colonne età n’existe pas ; customers : clé primaire nulle",
                shown("fr", CATALOG, answering(reply), "SELECT * FROM customers"));
        assertEquals("[simulado] el modelo dio dos respuestas no válidas, no se ha mostrado ningún dato: "
                + "respuesta vacía", shown("es", CATALOG, answering(" "), "SELECT * FROM customers"));
    }

    @Test
    void lErroreDelMotoreSimulatoRestaIlSuoConIlSegnoNellaLingua() {
        SchemaSource empty = (schema, name) -> CompletableFuture.completedFuture(Optional.empty());
        assertEquals("[simulated] ERROR: relation \"fatture\" does not exist",
                shown("en", empty, answering(""), "SELECT * FROM fatture"));
    }

    @Test
    void gliAvvisiDiUnRisultatoSeguonoLaLingua() {
        I18n.init("pt");
        try (SimulationEngine e = engine(CATALOG, answering(""))) {
            assertEquals(List.of("Resultado simulado: nenhuma instrução chegou ao banco de dados",
                    "As transações não são simuladas: cada instrução tem efeito imediato"),
                    e.simulate("COMMIT").join().notes().stream().map(ExplanationTexts::text).toList());
        }
    }

    @Test
    void ilServizioCheNonRispondeNonRipeteLeCredenzialiDellIndirizzo() {
        I18n.init("en");
        String text = Fx.message(Simulations.serviceDown(new SimulationPrefs(
                "http://ada:segretissima@localhost:11434/v1", "llama3.2", 8, 7)));
        assertFalse(text.contains("segretissima"), text);
        assertFalse(text.contains("ada"), text);
        assertTrue(text.startsWith("[simulated] The model service does not answer at http://***@localhost:11434/v1."),
                text);
    }
}
