package deer.client.app.nosql;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Conferme finte: registrano ogni domanda e rispondono come chiede la prova. */
final class RecordingConfirm implements NoSqlConfirm {
    final List<String> writes = new ArrayList<>();
    final List<String> dangerous = new ArrayList<>();
    final List<String> refused = new ArrayList<>();
    boolean answerWrite = true;
    /** La risposta alla prima conferma di un comando pericoloso. */
    boolean answerFirst = true;
    /** Il nome riscritto alla seconda conferma: vale solo se uguale al comando. */
    String typedName = "";

    @Override
    public boolean write(String title, String command) {
        writes.add(command);
        return answerWrite;
    }

    @Override
    public boolean dangerous(String commandName, String command) {
        dangerous.add(command);
        return answerFirst && deer.client.db.nosql.WriteGate.secondConfirmation(commandName, typedName);
    }

    @Override
    public void refused(String command) {
        refused.add(command);
    }

    /** I limiti per cui si è chiesto se esportare tutto, e la risposta. */
    final List<Integer> exports = new ArrayList<>();
    Optional<Boolean> answerExportAll = Optional.of(true);

    @Override
    public Optional<Boolean> exportAll(int limit) {
        exports.add(limit);
        return answerExportAll;
    }

    String lastWrite() {
        return writes.isEmpty() ? "" : writes.getLast();
    }
}
