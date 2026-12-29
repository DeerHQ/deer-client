package deer.client.analysis.model;

import deer.client.core.Explanation;
import java.util.List;

/** Che cosa non va in un modello logico o nel suo file, e che cosa non è entrato leggendolo da un database. */
public enum ModelProblem implements Explanation.Code {
    ENTITY_NO_NAME("Un'entità non ha nome"),
    DUPLICATE_ENTITY("Due entità si chiamano «{0}»"),
    RELATION_NO_NAME("Una relazione tra «{0}» e «{1}» non ha nome"),
    DUPLICATE_RELATION("Due relazioni si chiamano «{0}»"),
    NOTE_NO_ID("Una nota non ha un identificatore unico"),
    NO_ATTRIBUTES("L'entità «{0}» non ha attributi"),
    ATTRIBUTE_NO_NAME("Un attributo di «{0}» non ha nome"),
    DUPLICATE_ATTRIBUTE("Due attributi di «{0}» si chiamano «{1}»"),
    ATTRIBUTE_TYPE("«{0}.{1}»: {2}"),
    /** Le chiavi e gli indici di un'entità, dentro i motivi che li nominano. */
    PRIMARY_KEY("la chiave primaria"),
    CONSTRAINT("il vincolo «{0}»"),
    INDEX("l'indice «{0}»"),
    UNIQUE_NO_NAME("Un vincolo di unicità di «{0}» non ha nome"),
    INDEX_NO_NAME("Un indice di «{0}» non ha nome"),
    DUPLICATE_KEY_NAME("Due vincoli o indici di «{0}» si chiamano «{1}»"),
    KEY_EMPTY("In «{0}» {1} non ha attributi"),
    KEY_UNKNOWN_ATTRIBUTE("In «{0}» {1} nomina «{2}», che non c'è"),
    RELATION_UNKNOWN_ENTITY("La relazione «{0}» nomina un'entità che non c'è: «{1}»"),
    MANY_NEEDS_KEYS("La relazione N:M «{0}» chiede la chiave primaria di «{1}» e di «{2}»"),
    JUNCTION_IS_ENTITY("La tabella di collegamento «{0}» ha il nome di un'entità"),
    UNEVEN_SIDES("La relazione «{0}» deve avere lo stesso numero di attributi nei due lati"),
    RELATION_UNKNOWN_ATTRIBUTE("La relazione «{0}» nomina «{1}.{2}», che non c'è"),
    NOT_A_MODEL("Il file non è un modello di Deer Client"),
    NOT_A_MODEL_BECAUSE("Il file non è un modello di Deer Client: {0}"),
    NEWER_MODEL("Il modello è stato scritto da una versione più recente di Deer Client"),
    HAS_ERRORS("Il modello ha errori:\n{0}"),
    /** Due problemi, uno per riga. */
    LINES("{0}\n{1}"),
    NO_ABSTRACT_TYPE("«{0}.{1}»: il tipo {2} non ha un tipo astratto, diventa text"),
    GENERATION_UNAVAILABLE("«{0}.{1}»: il catalogo non descrive la generazione del valore, omessa nel modello"),
    GENERATION_OTHER_ENGINE("«{0}.{1}»: la generazione del valore non è disponibile con {2}"),
    FOREIGN_KEY_OUTSIDE("La chiave esterna di «{0}» punta a «{1}», fuori dallo schema: non entra nel modello"),
    INDEX_OUTSIDE("L'indice «{0}» di «{1}» non entra nel modello, che non sa descriverlo: {2}");

    private final String italian;

    ModelProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "model";
    }

    /** Più problemi in un motivo solo, uno per riga. La lista non è vuota. */
    static Explanation lines(List<Explanation> problems) {
        Explanation all = problems.getLast();
        for (int i = problems.size() - 2; i >= 0; i--) {
            all = Explanation.of(LINES, problems.get(i), all);
        }
        return all;
    }
}
