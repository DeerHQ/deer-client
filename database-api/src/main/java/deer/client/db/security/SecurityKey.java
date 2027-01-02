package deer.client.db.security;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Una chiave o un certificato del server.
 *
 * @param kind il tipo
 * @param database il database che la contiene
 * @param name il nome
 * @param algorithm l'algoritmo, o vuoto
 * @param expiry la scadenza, o {@code null} se non scade
 * @param uses chi la usa
 * @param copy che cosa si sa della copia
 * @param lastCopy l'ultima copia risultante, o {@code null}
 */
public record SecurityKey(KeyKind kind, String database, String name, String algorithm, LocalDate expiry,
        List<Use> uses, Copy copy, LocalDateTime lastCopy) {

    /** Entro quanti giorni una scadenza si segnala. */
    public static final int EXPIRY_NOTICE_DAYS = 90;

    /** Che cosa si sa della copia della chiave privata. */
    public enum Copy {
        /** Risulta una copia. */
        RECORDED,
        /** Non risulta alcuna copia. */
        MISSING,
        /** Il server non lo dice. */
        UNKNOWN,
        /** Non si copia a parte: sta nel backup del database. */
        NOT_APPLICABLE
    }

    /** Il genere di uso. */
    public enum UseKind {
        DATABASE,
        BACKUP,
        KEY
    }

    /** Chi usa la chiave: un database, i backup di un database, un'altra chiave. */
    public record Use(UseKind kind, String name) {}

    /** Gli avvisi. */
    public enum Warning {
        EXPIRED,
        EXPIRING,
        NO_COPY,
        COPY_UNKNOWN
    }

    /** Copia la lista. */
    public SecurityKey {
        uses = List.copyOf(uses);
    }

    /** Gli avvisi della chiave alla data {@code today}. */
    public List<Warning> warnings(LocalDate today) {
        List<Warning> out = new ArrayList<>();
        if (expiry != null) {
            if (expiry.isBefore(today)) {
                out.add(Warning.EXPIRED);
            } else if (ChronoUnit.DAYS.between(today, expiry) <= EXPIRY_NOTICE_DAYS) {
                out.add(Warning.EXPIRING);
            }
        }
        if (copy == Copy.MISSING) {
            out.add(Warning.NO_COPY);
        } else if (copy == Copy.UNKNOWN) {
            out.add(Warning.COPY_UNKNOWN);
        }
        return out;
    }
}
