package deer.client.app.features;

import java.util.List;

/** Unisce le istruzioni di un {@link DdlDialect} in uno script da eseguire. */
public final class DdlScript {
    private DdlScript() {}

    /**
     * Le istruzioni una dopo l'altra, ciascuna chiusa da un punto e virgola;
     * i commenti ({@code --}) restano come sono. Una lista vuota dà un testo vuoto.
     */
    public static String join(List<String> statements) {
        StringBuilder sb = new StringBuilder();
        boolean previousMultiline = false;
        for (String s : statements) {
            String st = s.strip();
            if (st.isEmpty()) {
                continue;
            }
            boolean multiline = st.contains("\n");
            if (!sb.isEmpty() && (multiline || previousMultiline)) {
                sb.append('\n');
            }
            previousMultiline = multiline;
            sb.append(st);
            if (!st.startsWith("--") && !st.endsWith(";") && !st.endsWith("\nGO") && !st.endsWith("\n/")) {
                sb.append(';');
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    /** Vero se le istruzioni contengono almeno un'istruzione che non è un commento. */
    public static boolean hasStatements(List<String> statements) {
        return count(statements) > 0;
    }

    /** Quante istruzioni si eseguono: i commenti non contano. */
    static int count(List<String> statements) {
        return (int) statements.stream().map(String::strip).filter(s -> !s.isEmpty() && !s.startsWith("--")).count();
    }
}
