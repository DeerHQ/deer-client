package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;

/** Le domande di chi apre una connessione, con una coda al posto del thread JavaFX. */
class QuestionsTest {
    private final Queue<Runnable> ui = new ArrayDeque<>();
    private final Questions questions = new Questions(ui::add);

    @Test
    void unaDomandaNonSiFaMentreCeNEUnAltra() {
        List<String> shown = new ArrayList<>();
        // La finestra di una domanda è modale: intanto il thread JavaFX esegue il resto della coda.
        CompletableFuture<String> first = questions.ask(() -> {
            shown.add("prima");
            answerAll();
            shown.add("risposta alla prima");
            return "a";
        });
        CompletableFuture<String> second = questions.ask(() -> {
            shown.add("seconda");
            return "b";
        });
        assertTrue(shown.isEmpty(), "le domande si fanno sul thread JavaFX");
        answerAll();
        assertEquals(List.of("prima", "risposta alla prima", "seconda"), shown);
        assertEquals("a", first.join());
        assertEquals("b", second.join());
    }

    @Test
    void unaDomandaFallitaNonFermaLeAltre() {
        CompletableFuture<String> failed = questions.ask(() -> {
            throw new IllegalStateException("prova");
        });
        CompletableFuture<String> next = questions.ask(() -> "b");
        answerAll();
        assertThrows(CompletionException.class, failed::join);
        assertEquals("b", next.join());
    }

    @Test
    void senzaIlThreadJavaFXLaDomandaFallisceENonResta() {
        Questions none = new Questions(task -> {
            throw new IllegalStateException("Toolkit not initialized");
        });
        CompletableFuture<String> answer = none.ask(() -> "a");
        assertTrue(answer.isCompletedExceptionally());
        assertFalse(answer.isCancelled());
    }

    private void answerAll() {
        for (Runnable next = ui.poll(); next != null; next = ui.poll()) {
            next.run();
        }
    }
}
