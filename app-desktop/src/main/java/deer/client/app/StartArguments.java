package deer.client.app;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Gli argomenti con cui si apre la finestra: file, connessione salvata e database. Non esiste un
 * argomento per la password, e niente di ciò che arriva di qui viene eseguito.
 */
public record StartArguments(List<Path> files, String connection, String database, List<String> unknown) {

    public static StartArguments parse(List<String> args, Path base) {
        List<Path> files = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        String connection = null;
        String database = null;
        for (int i = 0; i < args.size(); i++) {
            String a = args.get(i);
            if (a.equals("--connection") && i + 1 < args.size()) {
                connection = args.get(++i);
            } else if (a.equals("--database") && i + 1 < args.size()) {
                database = args.get(++i);
            } else if (a.startsWith("-")) {
                // Solo il nome dell'opzione: il valore potrebbe essere un segreto.
                unknown.add(a.split("=", 2)[0]);
                if (a.toLowerCase(java.util.Locale.ROOT).contains("password") && !a.contains("=")) {
                    i++;
                }
            } else if (!a.isBlank()) {
                files.add(base.resolve(a).toAbsolutePath().normalize());
            }
        }
        return new StartArguments(files, connection, database, unknown);
    }

    public boolean isEmpty() {
        return files.isEmpty() && connection == null && database == null && unknown.isEmpty();
    }

    /** La forma da passare all'applicazione già aperta: percorsi assoluti, senza le opzioni sconosciute. */
    public List<String> lines() {
        List<String> out = new ArrayList<>();
        if (connection != null) {
            out.add("--connection");
            out.add(connection);
        }
        if (database != null) {
            out.add("--database");
            out.add(database);
        }
        files.forEach(f -> out.add(f.toString()));
        return out;
    }
}
