package deer.client.db.admin;

import java.util.List;

/** Caricare nel database programmi scelti dall'utente, come i file Java. */
public interface ProgramUpload {
    /** La vista degli strumenti che mostra gli oggetti caricati: lì sta il pulsante. */
    String viewId();

    /** Le estensioni ammesse, come {@code *.jar}. */
    List<String> extensions();

    /**
     * Un oggetto da creare.
     *
     * @param name il nome nel database
     * @param type il tipo, come lo dice il catalogo
     * @param statements le istruzioni che lo creano o sostituiscono
     */
    record Unit(String name, String type, List<AdminStatement> statements) {}

    /** Gli oggetti che un file creerebbe. Un file che non si capisce lancia {@link IllegalArgumentException}. */
    List<Unit> units(String fileName, byte[] content);

    /** Una query con nome e tipo, nelle prime due colonne, degli oggetti che esistono fra quelli dati. */
    String existingQuery(List<Unit> units);
}
