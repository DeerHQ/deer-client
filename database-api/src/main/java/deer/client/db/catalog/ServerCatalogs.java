package deer.client.db.catalog;

import deer.client.db.admin.AdminStatement;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Un catalogo del server da sfogliare: pagine di righe lette con una query,
 * con i dettagli della riga scelta e i comandi che la modificano. I testi
 * stanno nell'applicazione, sotto {@code catalog.*}, e si trovano dagli id.
 */
public interface ServerCatalogs {

    /** L'id del catalogo, che dà il nome alla voce di menu e l'avviso dei requisiti. */
    String id();

    List<Page> pages();

    /**
     * La query che dice che cosa manca per un comando, prima di chiederlo: una riga per ogni componente o
     * permesso che non c'è, nella prima colonna. Vuota se non c'è niente da controllare.
     */
    default String missingSql(String action) {
        return "";
    }

    /** L'oggetto del navigator di cui parla una riga, se ce n'è uno. */
    default java.util.Optional<deer.client.db.MetaNode> locate(Map<String, String> row) {
        return java.util.Optional.empty();
    }

    /** Se le righe di una pagina si possono mostrare nel navigator. */
    default boolean locates() {
        return false;
    }

    /** Se di un comando si possono vedere le differenze prima di eseguirlo. */
    default boolean previews(String action) {
        return false;
    }

    /** La query delle differenze fra ciò che c'è e ciò che il comando porterebbe; si calcola fuori da FX. */
    default String previewSql(String action, Map<String, String> row, Map<String, String> form) {
        return "";
    }

    /** Il tipo di colonna del motore per un tipo riconosciuto in un file ({@code INTEGER}, {@code DATE}…). */
    default String columnType(String kind) {
        return "VARCHAR(4000)";
    }

    /** Il tipo di un campo dei moduli; {@code COLUMNS} è un elenco «nome tipo», uno per riga; {@code FILE} è un file locale, dato in esadecimale. */
    enum FieldType {
        TEXT, PASSWORD, MULTILINE, CHOICE, CHECK, COLUMNS, FILE
    }

    record Field(String id, FieldType type, List<String> choices, String initial) {
        public Field {
            choices = List.copyOf(choices);
        }

        public static Field text(String id) {
            return new Field(id, FieldType.TEXT, List.of(), "");
        }

        public static Field text(String id, String initial) {
            return new Field(id, FieldType.TEXT, List.of(), initial);
        }

        public static Field of(String id, FieldType type) {
            return new Field(id, type, List.of(), "");
        }

        public static Field choice(String id, String... choices) {
            return new Field(id, FieldType.CHOICE, List.of(choices), choices[0]);
        }
    }

    /**
     * Un comando: {@code onRow} vuole una riga scelta. Le istruzioni si
     * calcolano dalla riga (nomi di colonna senza differenze di maiuscole) e
     * dai valori del modulo.
     */
    record Action(String id, boolean onRow, List<Field> fields,
            BiFunction<Map<String, String>, Map<String, String>, List<AdminStatement>> statements,
            BiFunction<Map<String, String>, Map<String, String>, String> warning) {
        public Action {
            fields = List.copyOf(fields);
        }

        /** Un comando senza avvisi propri. */
        public Action(String id, boolean onRow, List<Field> fields,
                BiFunction<Map<String, String>, Map<String, String>, List<AdminStatement>> statements) {
            this(id, onRow, fields, statements, (row, form) -> "");
        }
    }

    /**
     * Un dettaglio della riga scelta. Con {@code query} il contenuto è una
     * query, altrimenti il testo stesso; con {@code asText} le celle si
     * mostrano di seguito come testo.
     */
    record Detail(String id, boolean query, boolean asText, Function<Map<String, String>, String> content) {
        public static Detail rows(String id, Function<Map<String, String>, String> sql) {
            return new Detail(id, true, false, sql);
        }

        public static Detail readText(String id, Function<Map<String, String>, String> sql) {
            return new Detail(id, true, true, sql);
        }

        public static Detail script(String id, Function<Map<String, String>, String> text) {
            return new Detail(id, false, true, text);
        }
    }

    record Page(String id, String sql, List<Detail> details, List<Action> actions) {
        public Page {
            details = List.copyOf(details);
            actions = List.copyOf(actions);
        }
    }
}
