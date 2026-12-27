package deer.client.app.features;

/**
 * Un modello SQL: un'abbreviazione che si espande in un testo con variabili
 * {@code ${nome}}. {@code ${cursor}} segna dove va il cursore dopo
 * l'espansione.
 *
 * @param name l'abbreviazione, per esempio {@code sel}
 * @param description che cosa fa, mostrato nell'elenco
 * @param text il testo, per esempio {@code SELECT * FROM ${table}${cursor};}
 */
public record SqlTemplate(String name, String description, String text) {

    /** Normalizza i testi: mai {@code null}, nome senza spazi ai lati. */
    public SqlTemplate {
        name = name == null ? "" : name.strip();
        description = description == null ? "" : description;
        text = text == null ? "" : text;
    }
}
