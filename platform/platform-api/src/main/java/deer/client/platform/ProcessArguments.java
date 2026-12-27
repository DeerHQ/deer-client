package deer.client.platform;

import java.util.Optional;

/** Argomenti del processo corrente, escluso l'eseguibile, quando la JVM non li espone. */
public interface ProcessArguments {
    /** Gli argomenti possono contenere dati riservati e non vanno registrati nei log. */
    Optional<String[]> current();
}
