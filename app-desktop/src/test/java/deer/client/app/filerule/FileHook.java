package deer.client.app.filerule;

import java.util.function.Consumer;

/**
 * Il punto che il JDK chiama prima di un'operazione sui file, dopo
 * {@link FileRuleAgent}. Sta nel class path di avvio della JVM, perché lo
 * chiamano le classi di {@code java.base}: non può usare nient'altro.
 */
public final class FileHook {
    /** Vero quando l'agente ha modificato le classi del JDK. */
    public static volatile boolean installed;

    /** Chi ascolta; senza, la chiamata costa una lettura. */
    public static volatile Consumer<Object> sink;

    private FileHook() {}

    /** @param target il file dell'operazione ({@code Path}, {@code File}, nome), o il canale */
    public static void hit(Object target) {
        Consumer<Object> s = sink;
        if (s != null) {
            s.accept(target);
        }
    }
}
