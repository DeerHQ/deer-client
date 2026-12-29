package deer.client.analysis.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import deer.client.db.LogicalType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Un modello logico disegnato prima del database (ADR 0024): entità con
 * attributi di tipo astratto, chiave primaria, vincoli di unicità e indici,
 * relazioni con la cardinalità, note sul diagramma. Si salva in un file
 * {@code .deermodel} con {@link ModelFile}; il DDL di un motore lo scrive
 * {@link ModelSchema}. Il modello non cambia: ogni modifica ne dà uno nuovo,
 * così l'annulla del progettista tiene solo le versioni precedenti.
 *
 * @param format la versione del formato del file
 * @param name il nome del modello
 * @param entities le entità
 * @param relationships le relazioni
 * @param notes le note libere del diagramma
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
@JsonPropertyOrder({"format", "name", "entities", "relationships", "notes"})
public record DataModel(int format, String name, List<Entity> entities, List<Relationship> relationships,
        List<Note> notes) {

    /** La versione dei modelli senza informazioni sulla generazione delle colonne. */
    public static final int FORMAT = 1;
    static final int GENERATION_FORMAT = 2;

    /** Normalizza: liste mai nulle, nome mai nullo. */
    public DataModel {
        format = format <= 0 ? FORMAT : format;
        name = name == null ? "" : name.strip();
        entities = entities == null ? List.of() : List.copyOf(entities);
        relationships = relationships == null ? List.of() : List.copyOf(relationships);
        notes = notes == null ? List.of() : List.copyOf(notes);
    }

    /** Un modello vuoto con questo nome. */
    public static DataModel empty(String name) {
        return new DataModel(FORMAT, name, List.of(), List.of(), List.of());
    }

    /** L'entità con questo nome, senza contare le maiuscole. */
    public Optional<Entity> entity(String entityName) {
        return entities.stream().filter(e -> e.name().equalsIgnoreCase(entityName)).findFirst();
    }

    /** La relazione con questo nome, senza contare le maiuscole. */
    public Optional<Relationship> relationship(String relationshipName) {
        return relationships.stream().filter(r -> r.name().equalsIgnoreCase(relationshipName)).findFirst();
    }

    /** Lo stesso modello con un altro nome. */
    public DataModel withName(String newName) {
        return new DataModel(format, newName, entities, relationships, notes);
    }

    /** Lo stesso modello con l'entità aggiunta, o sostituita se ce n'è una con lo stesso nome. */
    public DataModel withEntity(Entity entity) {
        return replaceEntity(entity.name(), entity);
    }

    /**
     * Sostituisce l'entità {@code oldName} con {@code entity}; se il nome
     * cambia, le relazioni che la nominano seguono la rinomina.
     */
    public DataModel replaceEntity(String oldName, Entity entity) {
        List<Entity> next = new ArrayList<>();
        boolean replaced = false;
        for (Entity e : entities) {
            if (e.name().equalsIgnoreCase(oldName)) {
                next.add(entity);
                replaced = true;
            } else {
                next.add(e);
            }
        }
        if (!replaced) {
            next.add(entity);
        }
        List<Relationship> rels = relationships;
        if (!oldName.equalsIgnoreCase(entity.name())) {
            rels = relationships.stream().map(r -> r.renameEntity(oldName, entity.name())).toList();
        }
        return new DataModel(format, name, next, rels, notes);
    }

    /** Lo stesso modello senza l'entità e senza le relazioni che la toccano. */
    public DataModel withoutEntity(String entityName) {
        return new DataModel(format, name,
                entities.stream().filter(e -> !e.name().equalsIgnoreCase(entityName)).toList(),
                relationships.stream().filter(r -> !r.from().equalsIgnoreCase(entityName)
                        && !r.to().equalsIgnoreCase(entityName)).toList(), notes);
    }

    /** Lo stesso modello con la relazione aggiunta, o sostituita se ce n'è una con lo stesso nome. */
    public DataModel withRelationship(Relationship relationship) {
        List<Relationship> next = new ArrayList<>(relationships.stream()
                .filter(r -> !r.name().equalsIgnoreCase(relationship.name())).toList());
        next.add(relationship);
        return new DataModel(format, name, entities, next, notes);
    }

    /** Lo stesso modello senza la relazione. */
    public DataModel withoutRelationship(String relationshipName) {
        return new DataModel(format, name, entities,
                relationships.stream().filter(r -> !r.name().equalsIgnoreCase(relationshipName)).toList(), notes);
    }

    /** Lo stesso modello con altre note. */
    public DataModel withNotes(List<Note> newNotes) {
        return new DataModel(format, name, entities, relationships, newNotes);
    }

    /** Lo stesso modello con ogni entità trasformata (per esempio con le posizioni nuove). */
    public DataModel mapEntities(UnaryOperator<Entity> change) {
        return new DataModel(format, name, entities.stream().map(change).toList(), relationships, notes);
    }

    /**
     * Il modello in ordine canonico, come si scrive nel file: entità e
     * relazioni per nome, note per identificatore. Gli attributi restano
     * nell'ordine voluto, che è l'ordine delle colonne.
     */
    public DataModel canonical() {
        Comparator<String> byName = Comparator.comparing((String s) -> s.toLowerCase(Locale.ROOT))
                .thenComparing(Comparator.naturalOrder());
        int fileFormat = entities.stream().flatMap(e -> e.attributes().stream()).anyMatch(a -> a.generation() != null)
                ? Math.max(format, GENERATION_FORMAT) : format;
        return new DataModel(fileFormat, name,
                entities.stream().sorted(Comparator.comparing(Entity::name, byName)).toList(),
                relationships.stream().sorted(Comparator.comparing(Relationship::name, byName)).toList(),
                notes.stream().sorted(Comparator.comparing(Note::id)).toList());
    }

    /**
     * Un'entità: diventa una tabella.
     *
     * @param name nome
     * @param comment descrizione, che diventa il commento della tabella
     * @param x ascissa nel diagramma, o {@code null} per la disposizione automatica
     * @param y ordinata nel diagramma, o {@code null}
     * @param attributes attributi, nell'ordine delle colonne
     * @param primaryKey attributi della chiave primaria, in ordine
     * @param uniques vincoli di unicità
     * @param indexes indici
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    @JsonPropertyOrder({"name", "comment", "x", "y", "attributes", "primaryKey", "uniques", "indexes"})
    public record Entity(String name, String comment, Integer x, Integer y, List<Attribute> attributes,
            List<String> primaryKey, List<Unique> uniques, List<Index> indexes) {

        /** Normalizza testi e liste. */
        public Entity {
            name = name == null ? "" : name.strip();
            comment = comment == null ? "" : comment;
            attributes = attributes == null ? List.of() : List.copyOf(attributes);
            primaryKey = primaryKey == null ? List.of() : List.copyOf(primaryKey);
            uniques = uniques == null ? List.of() : List.copyOf(uniques);
            indexes = indexes == null ? List.of() : List.copyOf(indexes);
        }

        /** Un'entità con i soli attributi e la chiave primaria. */
        public static Entity of(String name, List<Attribute> attributes, List<String> primaryKey) {
            return new Entity(name, "", null, null, attributes, primaryKey, List.of(), List.of());
        }

        /** L'attributo con questo nome, senza contare le maiuscole. */
        public Optional<Attribute> attribute(String attributeName) {
            return attributes.stream().filter(a -> a.name().equalsIgnoreCase(attributeName)).findFirst();
        }

        /** Vero se l'attributo fa parte della chiave primaria. */
        public boolean inPrimaryKey(String attributeName) {
            return primaryKey.stream().anyMatch(p -> p.equalsIgnoreCase(attributeName));
        }

        /** La stessa entità in un'altra posizione; le coordinate si arrotondano. */
        public Entity at(double newX, double newY) {
            return new Entity(name, comment, (int) Math.round(newX), (int) Math.round(newY), attributes, primaryKey,
                    uniques, indexes);
        }

        /** La stessa entità con altri attributi. */
        public Entity withAttributes(List<Attribute> newAttributes) {
            return new Entity(name, comment, x, y, newAttributes, primaryKey, uniques, indexes);
        }
    }

    /**
     * Un attributo: diventa una colonna.
     *
     * @param name nome
     * @param type tipo astratto, scritto come {@link LogicalType#toString()}
     * @param required vero se il valore è obbligatorio ({@code NOT NULL})
     * @param defaultValue espressione SQL del valore predefinito, vuota se non c'è
     * @param comment descrizione, che diventa il commento della colonna
     * @param nullablePrimaryKey la colonna è stata importata in una chiave primaria senza {@code NOT NULL}
     * @param generation generazione della colonna importata, o {@code null}
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    @JsonPropertyOrder({"name", "type", "required", "default", "comment", "nullablePrimaryKey", "generation"})
    public record Attribute(String name, String type, @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean required,
            @JsonProperty("default") String defaultValue, String comment,
            @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean nullablePrimaryKey, Generation generation) {

        /** Normalizza i testi; il tipo si riscrive nella forma canonica se si legge. */
        public Attribute {
            name = name == null ? "" : name.strip();
            type = type == null ? "" : canonicalType(type);
            defaultValue = generation != null || defaultValue == null ? "" : defaultValue.strip();
            comment = comment == null ? "" : comment;
        }

        /** Un attributo con un predefinito ordinario. */
        public Attribute(String name, String type, boolean required, String defaultValue, String comment) {
            this(name, type, required, defaultValue, comment, false, null);
        }

        /** Un attributo con nome e tipo. */
        public static Attribute of(String name, LogicalType type, boolean required) {
            return new Attribute(name, type.toString(), required, "", "");
        }

        /**
         * Il tipo astratto.
         *
         * @throws IllegalArgumentException se il tipo scritto non è valido
         */
        public LogicalType logicalType() {
            return LogicalType.parse(type);
        }

        /** Lo stesso attributo con un altro nome. */
        public Attribute named(String newName) {
            return new Attribute(newName, type, required, defaultValue, comment, nullablePrimaryKey, generation);
        }

        private static String canonicalType(String text) {
            try {
                return LogicalType.parse(text).toString();
            } catch (IllegalArgumentException e) {
                return text.strip();
            }
        }
    }

    /** La generazione della colonna come la descrive il plugin di origine. */
    @JsonPropertyOrder({"driverId", "clause", "autoIncrement", "computed"})
    public record Generation(String driverId, String clause, boolean autoIncrement, boolean computed) {
        /** Controlla che il dialetto e la clausola siano presenti. */
        public Generation {
            if (driverId == null || driverId.isBlank() || clause == null || clause.isBlank()) {
                throw new IllegalArgumentException("La generazione di una colonna richiede il driver e la clausola");
            }
        }
    }

    /**
     * Un vincolo di unicità. Nel DDL diventa un indice unico, che ogni motore
     * sa creare anche dopo la tabella.
     *
     * @param name nome del vincolo
     * @param columns attributi, in ordine
     */
    @JsonPropertyOrder({"name", "columns"})
    public record Unique(String name, List<String> columns) {
        /** Normalizza. */
        public Unique {
            name = name == null ? "" : name.strip();
            columns = columns == null ? List.of() : List.copyOf(columns);
        }
    }

    /**
     * Un indice.
     *
     * @param name nome
     * @param unique vero se impone valori distinti
     * @param columns attributi, in ordine
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    @JsonPropertyOrder({"name", "unique", "columns"})
    public record Index(String name, @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean unique,
            List<String> columns) {
        /** Normalizza. */
        public Index {
            name = name == null ? "" : name.strip();
            columns = columns == null ? List.of() : List.copyOf(columns);
        }
    }

    /** La cardinalità di una relazione, dal lato padre al lato figlio. */
    public enum Cardinality {
        /** Un padre, molti figli: la chiave esterna sta nel figlio. */
        @JsonProperty("1:N")
        ONE_TO_MANY,
        /** Un padre, al più un figlio: la chiave esterna del figlio è anche unica. */
        @JsonProperty("1:1")
        ONE_TO_ONE,
        /** Molti a molti: nel DDL diventa una tabella di collegamento. */
        @JsonProperty("N:M")
        MANY_TO_MANY;

        /** Il simbolo, come nel file. */
        public String symbol() {
            return switch (this) {
                case ONE_TO_MANY -> "1:N";
                case ONE_TO_ONE -> "1:1";
                case MANY_TO_MANY -> "N:M";
            };
        }
    }

    /**
     * Una relazione tra due entità. Per {@code 1:N} e {@code 1:1}
     * {@code from} è il figlio, con gli attributi della chiave esterna, e
     * {@code to} il padre con gli attributi puntati (di solito la sua chiave
     * primaria). Per {@code N:M} gli attributi restano vuoti: la tabella di
     * collegamento ({@link #junction()}) prende le chiavi primarie delle due
     * entità.
     *
     * @param name nome del vincolo (o della tabella di collegamento, se {@code junction} è vuoto)
     * @param from entità figlia, o la prima delle due per {@code N:M}
     * @param fromAttributes attributi della chiave esterna nel figlio
     * @param to entità padre, o la seconda per {@code N:M}
     * @param toAttributes attributi puntati nel padre, nello stesso ordine
     * @param cardinality la cardinalità
     * @param onDelete regola in cancellazione: {@code NO ACTION}, {@code CASCADE}, {@code SET NULL}, {@code RESTRICT}
     * @param onUpdate regola in aggiornamento, con gli stessi valori
     * @param junction nome della tabella di collegamento di una {@code N:M}, vuoto per {@code from_to}
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    @JsonPropertyOrder({"name", "from", "fromAttributes", "to", "toAttributes", "cardinality", "onDelete",
        "onUpdate", "junction"})
    public record Relationship(String name, String from, List<String> fromAttributes, String to,
            List<String> toAttributes, Cardinality cardinality, String onDelete, String onUpdate, String junction) {

        /** Normalizza: regole in maiuscolo, {@code NO ACTION} se mancano. */
        public Relationship {
            name = name == null ? "" : name.strip();
            from = from == null ? "" : from.strip();
            to = to == null ? "" : to.strip();
            fromAttributes = fromAttributes == null ? List.of() : List.copyOf(fromAttributes);
            toAttributes = toAttributes == null ? List.of() : List.copyOf(toAttributes);
            cardinality = cardinality == null ? Cardinality.ONE_TO_MANY : cardinality;
            onDelete = rule(onDelete);
            onUpdate = rule(onUpdate);
            junction = junction == null ? "" : junction.strip();
        }

        /** Una relazione {@code 1:N} dal figlio al padre. */
        public static Relationship oneToMany(String name, String child, List<String> childAttributes, String parent,
                List<String> parentAttributes) {
            return new Relationship(name, child, childAttributes, parent, parentAttributes, Cardinality.ONE_TO_MANY,
                    null, null, null);
        }

        /** Il nome della tabella di collegamento di una {@code N:M}. */
        public String junctionTable() {
            return junction.isEmpty() ? from + "_" + to : junction;
        }

        /** La stessa relazione con l'entità rinominata. */
        Relationship renameEntity(String oldName, String newName) {
            return new Relationship(name, from.equalsIgnoreCase(oldName) ? newName : from, fromAttributes,
                    to.equalsIgnoreCase(oldName) ? newName : to, toAttributes, cardinality, onDelete, onUpdate,
                    junction);
        }

        private static String rule(String r) {
            return r == null || r.isBlank() ? "NO ACTION" : r.strip().toUpperCase(Locale.ROOT);
        }
    }

    /**
     * Una nota libera sul diagramma.
     *
     * @param id identificatore unico
     * @param text testo, anche su più righe
     * @param x ascissa
     * @param y ordinata
     */
    @JsonPropertyOrder({"id", "text", "x", "y"})
    public record Note(String id, String text, int x, int y) {
        /** Normalizza. */
        public Note {
            id = id == null ? "" : id;
            text = text == null ? "" : text;
        }
    }
}
