package deer.client.core.perf;

import jdk.jfr.Category;
import jdk.jfr.Description;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;

/**
 * Una fase di un'esecuzione come evento JFR. Si scrive solo con
 * {@code deerclient.perf=jfr} e solo se una registrazione JFR lo abilita:
 * così la registrazione mostra le fasi accanto a GC, allocazioni e thread.
 */
@Name("deer.client.ExecutionPhase")
@Label("Fase di un'esecuzione")
@Category({"Deer Client", "Prestazioni"})
@Description("Un istante del percorso di un'esecuzione, dall'input al primo frame")
@StackTrace(false)
final class PhaseEvent extends Event {
    @Label("Esecuzione")
    long execution;

    @Label("Fase")
    String phase;

    @Label("Valore")
    @Description("Per la conversione dei tipi i ns spesi; per l'input l'ora di parete in ms")
    long value;

    static void emit(long execution, Phase phase, long value) {
        PhaseEvent event = new PhaseEvent();
        if (event.isEnabled()) {
            event.execution = execution;
            event.phase = phase.label();
            event.value = value;
            event.commit();
        }
    }
}
