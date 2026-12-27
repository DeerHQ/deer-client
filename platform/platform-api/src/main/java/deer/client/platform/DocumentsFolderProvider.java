package deer.client.platform;

import java.nio.file.Path;
import java.util.Optional;

/**
 * Dove il sistema tiene la cartella Documenti, per chi può spostarla. Si trova
 * con {@link java.util.ServiceLoader}; senza un adapter, o senza risposta, chi
 * chiede usa {@code Documents} nella home.
 */
public interface DocumentsFolderProvider {

    boolean supports(OperatingSystem os);

    Optional<Path> documents();
}
