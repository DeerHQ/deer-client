package deer.client.db.admin;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/** Scorciatoie con cui i plugin scrivono viste e azioni delle aree di strumenti. */
public final class ToolKit {
    private ToolKit() {}

    public static ServerView view(String id, ToolText title, ToolText help, String sql) {
        return new ServerView(id, title.text(), sql, help.text());
    }

    /**
     * Un'azione che modifica.
     *
     * @param needsRow vero se vale per la riga scelta
     * @param typeColumn la colonna da riscrivere per confermare, o {@code null}
     */
    public static InstanceAction change(String id, ToolText label, ToolText note, boolean needsRow, String typeColumn,
            BiFunction<Map<String, String>, List<String>, List<String>> sql, ToolText... fields) {
        return new InstanceAction(id, label.text(), note.text(), needsRow, fields(fields), typeColumn, null,
                (row, v) -> AdminStatement.of(sql.apply(row, v)));
    }

    /** Un testo da aprire nell'editor SQL: una lettura o uno script, che non si esegue da sé. */
    public static InstanceAction query(String id, ToolText label, boolean needsRow,
            BiFunction<Map<String, String>, List<String>, String> sql, ToolText... fields) {
        return new InstanceAction(id, label.text(), ToolText.EDITOR_NOTE.text(), needsRow, fields(fields), null, null,
                (row, v) -> List.of(AdminStatement.of(sql.apply(row, v))), true);
    }

    /** I campi il cui nome comincia per SECRET non si mostrano, quelli che finiscono per OPT si possono lasciare vuoti. */
    private static List<InstanceAction.Field> fields(ToolText[] fields) {
        return Arrays.stream(fields).map(f -> new InstanceAction.Field(f.text(), f.name().startsWith("SECRET"),
                f.name().endsWith("_OPT"))).toList();
    }

    /** La riga in un testo, per le query: il valore di una colonna fra apici, raddoppiati. */
    public static String literal(String value) {
        return "'" + value.replace("'", "''") + "'";
    }
}
