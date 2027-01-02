package deer.client.app.automation;

import deer.client.analysis.composite.CompositeRunner;
import deer.client.analysis.composite.CompositeTask;
import java.util.List;
import java.util.function.Consumer;

/** Il motore delle attività come esecutore dei passi, ripetizioni e variabili comprese. */
public final class TaskExecution {

    private TaskExecution() {}

    public static CompositeRunner.StepExecutor of(TaskEngine engine) {
        return of(engine, engine::execute);
    }

    /** Come sopra, con l'esecuzione dei passi avvolta da chi chiama. */
    public static CompositeRunner.StepExecutor of(TaskEngine engine, CompositeRunner.StepExecutor execute) {
        return new CompositeRunner.StepExecutor() {
            @Override
            public void execute(CompositeTask.Step step, Consumer<String> log) throws Exception {
                execute.execute(step, log);
            }

            @Override
            public List<String> items(CompositeTask.Step step) throws Exception {
                return engine.items(step);
            }

            @Override
            public String value(CompositeTask.Step step) throws Exception {
                return engine.value(step);
            }
        };
    }
}
