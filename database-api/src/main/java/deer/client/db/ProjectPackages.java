package deer.client.db;

import deer.client.core.ConnectionProfile;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Gli strumenti che il motore usa per costruire un progetto di database e per
 * estrarre, confrontare e applicare pacchetti. Il plugin dichiara solo nomi e
 * argomenti: i programmi sono quelli già installati dall'utente. Nessun
 * argomento porta mai una password.
 */
public interface ProjectPackages {
    /** Che cosa fa il programma dei pacchetti. */
    enum Action { EXTRACT, EXPORT, IMPORT, SCRIPT, REPORT, PUBLISH }

    /**
     * Una richiesta al programma dei pacchetti.
     *
     * @param action che cosa fare
     * @param file il pacchetto: scritto da estrazione ed esportazione, letto dalle altre azioni
     * @param connection gli argomenti di {@link #connectionArguments}; per un confronto fra pacchetti quelli di
     *     {@link #fileTarget}
     * @param output dove scrivere script o rapporto, {@code null} per le altre azioni
     * @param profile il profilo di pubblicazione, o {@code null}
     * @param variables le variabili scritte dall'utente
     * @param allowDataLoss vero solo dopo la scelta esplicita di perdere dati
     */
    record Request(Action action, Path file, List<String> connection, Path output, Path profile,
            Map<String, String> variables, boolean allowDataLoss) {}

    /** Il programma dei pacchetti, senza estensione. */
    String packageProgram();

    /** Il programma che costruisce un progetto. */
    String buildProgram();

    /** Gli argomenti per costruire il progetto. */
    List<String> buildArguments(Path project);

    /** Le estensioni dei pacchetti: prima quello di sola struttura, poi quello con i dati. */
    List<String> packageExtensions();

    /**
     * Gli argomenti per raggiungere il database, vuoto se con questo tipo di
     * accesso il programma non può ricevere le credenziali in modo sicuro.
     *
     * @param profile il profilo effettivo
     * @param source vero se il database è quello da cui si legge
     * @param database il nome del database
     */
    Optional<List<String>> connectionArguments(ConnectionProfile profile, boolean source, String database);

    /** Gli argomenti che indicano un pacchetto come destinazione di un confronto. */
    List<String> fileTarget(Path file, String database);

    /** Gli argomenti di una richiesta. */
    List<String> arguments(Request request);

    /** Il contenuto del file di un progetto nuovo. */
    String projectFile();
}
