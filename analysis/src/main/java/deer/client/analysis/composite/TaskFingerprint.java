package deer.client.analysis.composite;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** L'impronta di ciò che un'attività esegue: i passi e il contenuto dei suoi script. */
public final class TaskFingerprint {

    private TaskFingerprint() {}

    /**
     * L'impronta, o {@code null} se non si può dare: uno script che manca o il cui nome dipende da una variabile.
     */
    public static String of(CompositeTask task, String alsoCovered) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update((task + alsoCovered).getBytes(StandardCharsets.UTF_8));
            for (CompositeTask.Step s : task.steps()) {
                if (s.kind() == CompositeTask.Kind.SCRIPT || s.kind() == CompositeTask.Kind.REPORT) {
                    if (s.file().contains("${")) {
                        return null;
                    }
                    digest.update(Files.readAllBytes(Path.of(s.file())));
                    digest.update((byte) 0);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (IOException | java.nio.file.InvalidPathException e) {
            return null;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
