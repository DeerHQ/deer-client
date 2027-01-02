package deer.client.sqltools.editing;

import deer.client.sql.SqlFlavor;
import java.util.ArrayList;
import java.util.List;

/** Avvolge le righe scelte in un blocco valido per il dialetto. */
public final class Wrapping {
    /**
     * Un blocco da mettere attorno.
     *
     * @param name il nome, fatto di parole SQL: si mostra com'è
     * @param before le righe prima
     * @param after le righe dopo
     */
    public record Wrap(String name, String before, String after) {
        @Override
        public String toString() {
            return name;
        }
    }

    private Wrapping() {}

    /** I blocchi del dialetto; la zona piegabile c'è sempre. */
    public static List<Wrap> forFlavor(SqlFlavor flavor) {
        List<Wrap> out = new ArrayList<>();
        switch (flavor.name()) {
            case "sqlserver" -> {
                out.add(new Wrap("BEGIN … END", "BEGIN", "END"));
                out.add(new Wrap("IF", "IF 1 = 1\nBEGIN", "END"));
                out.add(new Wrap("WHILE", "WHILE 1 = 0\nBEGIN", "END"));
                out.add(new Wrap("TRY … CATCH", "BEGIN TRY", "END TRY\nBEGIN CATCH\n    THROW;\nEND CATCH"));
            }
            case "oracle" -> {
                out.add(new Wrap("BEGIN … END", "BEGIN", "END;"));
                out.add(new Wrap("IF", "IF 1 = 1 THEN", "END IF;"));
                out.add(new Wrap("WHILE … LOOP", "WHILE 1 = 0 LOOP", "END LOOP;"));
                out.add(new Wrap("EXCEPTION", "BEGIN", "EXCEPTION\n    WHEN OTHERS THEN\n        RAISE;\nEND;"));
            }
            case "postgresql" -> {
                out.add(new Wrap("DO $$ BEGIN … END $$", "DO $$\nBEGIN", "END\n$$;"));
                out.add(new Wrap("BEGIN … END", "BEGIN", "END;"));
                out.add(new Wrap("IF", "IF 1 = 1 THEN", "END IF;"));
                out.add(new Wrap("WHILE … LOOP", "WHILE false LOOP", "END LOOP;"));
                out.add(new Wrap("EXCEPTION", "BEGIN", "EXCEPTION\n    WHEN OTHERS THEN\n        RAISE;\nEND;"));
            }
            case "mysql" -> {
                out.add(new Wrap("BEGIN … END", "BEGIN", "END"));
                out.add(new Wrap("IF", "IF 1 = 1 THEN", "END IF;"));
                out.add(new Wrap("WHILE … DO", "WHILE 1 = 0 DO", "END WHILE;"));
                out.add(new Wrap("HANDLER", "BEGIN\n    DECLARE EXIT HANDLER FOR SQLEXCEPTION RESIGNAL;", "END"));
            }
            default -> {
                // Senza codice procedurale: solo la zona.
            }
        }
        out.add(new Wrap("-- region", "-- region", "-- endregion"));
        return out;
    }

    /** Le righe toccate, rientrate di un livello dentro il blocco e allineate alla meno rientrata. */
    public static LineOps.Edit apply(String text, int from, int to, Wrap wrap) {
        int[] r = LineOps.lines(text, from, to);
        String[] lines = text.substring(r[0], r[1]).split("\n", -1);
        String base = null;
        for (String line : lines) {
            if (!line.isBlank()) {
                String indent = line.substring(0, line.length() - line.stripLeading().length());
                if (base == null || indent.length() < base.length()) {
                    base = indent;
                }
            }
        }
        base = base == null ? "" : base;
        StringBuilder out = new StringBuilder();
        for (String line : wrap.before().split("\n")) {
            out.append(base).append(line).append('\n');
        }
        for (String line : lines) {
            out.append(line.isEmpty() ? line : LineOps.INDENT + line).append('\n');
        }
        out.append(base).append(String.join("\n" + base, wrap.after().split("\n")));
        return new LineOps.Edit(r[0], r[1], out.toString(), r[0], r[0] + out.length());
    }
}
