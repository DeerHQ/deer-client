package deer.client.app.ai;

import deer.client.app.I18n;
import deer.client.sql.SqlFlavor;
import deer.client.sql.StatementInsertion;
import org.fxmisc.richtext.CodeArea;

/** Il testo che l'assistente inserisce nell'editor: la query, preceduta da un commento che la segnala. */
public final class GeneratedSql {
    private GeneratedSql() {}

    /**
     * @param sql la query estratta dalla risposta
     * @param source il provider e il modello, per il commento
     * @param atLineStart vero se il cursore è all'inizio di una riga
     * @return il testo da inserire al cursore, senza eseguirlo
     */
    public static String insertion(String sql, String source, boolean atLineStart) {
        return (atLineStart ? "" : "\n") + mark(sql, source) + "\n";
    }

    /**
     * Mette nell'editor la query come istruzione a sé.
     *
     * @return dove comincia la query
     */
    public static int apply(CodeArea code, int caret, String query, SqlFlavor flavor) {
        StatementInsertion plan = StatementInsertion.plan(code.getText(), caret, query, flavor);
        // Un solo cambiamento, così «Annulla» toglie anche il punto e virgola aggiunto.
        int from = plan.terminatorAt() >= 0 ? plan.terminatorAt() : plan.at();
        code.replaceText(from, plan.at(), plan.terminator() + code.getText(from, plan.at()) + plan.block());
        return plan.queryStart();
    }

    /** Come {@link #apply}, e seleziona la query inserita. */
    public static void insert(CodeArea code, int caret, String query, SqlFlavor flavor) {
        int start = apply(code, caret, query, flavor);
        int end = code.getText().indexOf('\n', start + query.strip().length());
        code.selectRange(start, end < 0 ? code.getLength() : end);
    }

    /** La query con il commento che la segnala sopra, senza ritorni a capo ai lati. */
    public static String mark(String sql, String source) {
        String comment = source == null || source.isBlank() ? I18n.t("ai.generatedComment.noSource")
                : I18n.t("ai.generatedComment", source);
        return "-- " + comment.replace('\r', ' ').replace('\n', ' ') + "\n" + sql.strip();
    }
}
