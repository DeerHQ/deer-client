package deer.client.analysis.impact;

import deer.client.core.Explanation;
import java.util.List;

/**
 * Una cosa toccata dal cambiamento.
 *
 * @param category di che cosa si tratta
 * @param name il nome dell'oggetto, del vincolo o il percorso del file
 * @param type il tipo come lo chiama il database ({@code VIEW}, {@code TRIGGER}…) o il tipo di file
 * @param certain vero se lo dice il catalogo del database; falso se viene da una ricerca nel testo («probabile»)
 * @param detail una spiegazione breve, come dato: le parole le sceglie chi la mostra
 * @param lines le righe del testo in cui compare il nome, vuote se non c'è un testo
 */
public record Finding(Category category, String name, String type, boolean certain, Detail detail,
        List<Integer> lines) {
    /** Le categorie, nell'ordine in cui si mostrano. */
    public enum Category {
        /** Viste, procedure, funzioni, trigger e package che usano l'oggetto. */
        OBJECT,
        /** Chiavi esterne, in entrata o in uscita. */
        FOREIGN_KEY,
        /** Indici e chiave primaria. */
        INDEX,
        /** Script nella cartella degli script. */
        SCRIPT,
        /** Modelli SQL salvati. */
        SAVED_SQL,
        /** Colonne che prendono il valore da questa, anche attraverso più viste, e chi le legge. */
        LINEAGE
    }

    /** La spiegazione di una voce. */
    public sealed interface Detail {
        /** Il testo italiano, o quello tecnico. */
        String message();
    }

    /** Colonne e tabelle, per esempio {@code (a) → t (b)}: uguale in ogni lingua. */
    public record Technical(String text) implements Detail {
        @Override
        public String message() {
            return text;
        }
    }

    /** Una frase, da dire nella lingua di chi legge. */
    public record Reason(Explanation explanation) implements Detail {
        /** Il motivo con i suoi valori. */
        static Reason of(Explanation.Code code, Object... args) {
            return new Reason(Explanation.of(code, args));
        }

        @Override
        public String message() {
            return explanation.message();
        }
    }

    /** Copia le righe e normalizza i testi. */
    public Finding {
        type = type == null ? "" : type;
        detail = detail == null ? new Technical("") : detail;
        lines = lines == null ? List.of() : List.copyOf(lines);
    }
}
