package deer.client.core.perf;

import jdk.jfr.Category;
import jdk.jfr.Description;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;
import jdk.jfr.Timespan;

/**
 * Un blocco del thread grafico visto da {@link FxWatchdog}, come evento JFR.
 * Si scrive solo con {@code deerclient.perf=jfr} e una registrazione che lo
 * abilita, accanto alle fasi delle esecuzioni.
 */
@Name("deer.client.FxBlock")
@Label("Blocco del thread grafico")
@Category({"Deer Client", "Prestazioni"})
@Description("Il thread JavaFX non ha preso un compito per più della soglia del cane da guardia")
@StackTrace(false)
final class FxBlockEvent extends Event {
    @Label("Durata")
    @Timespan(Timespan.NANOSECONDS)
    long blocked;

    @Label("Fase")
    String phase;

    @Label("Dove")
    String hotFrame;

    static void emit(FxWatchdog.Block b) {
        if (PerfTrace.mode() != PerfTrace.Mode.JFR) {
            return;
        }
        FxBlockEvent event = new FxBlockEvent();
        if (event.isEnabled()) {
            event.blocked = b.durationNanos();
            event.phase = b.phase();
            event.hotFrame = b.hotFrame();
            event.commit();
        }
    }
}
