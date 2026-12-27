package deer.client.app.automation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.analysis.composite.CompositeRunner;
import deer.client.analysis.composite.CompositeTask;
import deer.client.analysis.composite.RunRecord;
import deer.client.app.I18n;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Il registro di un'esecuzione mostrato dal pianificatore. */
class RegistroEsecuzioneTest {
    @Test
    void iPassiDelRegistroSiNumeranoDaUno() {
        I18n.init("it");
        RunRecord run = new CompositeRunner((step, log) -> { }, millis -> { }, Clock.systemUTC(),
                AutomationTexts.run()).run(new CompositeTask("x", List.of(CompositeTask.Step.script("c", "a.sql", false),
                        CompositeTask.Step.script("c", "b.sql", false))), "manuale", () -> false, r -> { });
        List<String> heads = SchedulerWindow.details(run).lines().filter(l -> !l.startsWith(" "))
                .map(l -> l.substring(0, l.indexOf('.') + 1)).toList();
        assertEquals(List.of("1.", "2."), heads);
    }
}
