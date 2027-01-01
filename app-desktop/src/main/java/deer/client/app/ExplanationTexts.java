package deer.client.app;

import deer.client.core.Explanation;
import deer.client.db.DbText;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Le parole dei motivi e dei testi che i moduli di base e i driver danno come dato ({@link Explanation}):
 * errori di pianificazioni, cron, regole, file, importazioni, motore, database e trasferimenti, e le
 * descrizioni dei motori. La chiave è {@code reason.<identificatore>}; senza, resta il testo italiano del
 * modulo.
 */
public final class ExplanationTexts {
    private ExplanationTexts() {
    }

    /** Il motivo nella lingua dell'interfaccia, con i motivi che porta dentro. */
    public static String text(Explanation explanation) {
        String key = "reason." + explanation.key();
        String pattern = I18n.t(key);
        List<String> args = explanation.args().stream()
                .map(a -> a instanceof Explanation nested ? text(nested) : (String) a).toList();
        return Explanation.fill(pattern.equals(key) ? explanation.code().italian()
                : I18n.counted(pattern, args.toArray()), args);
    }

    /** Testi per nome, come le descrizioni delle funzioni SQL, nella lingua dell'interfaccia. */
    public static Map<String, String> texts(Map<String, Explanation> explanations) {
        Map<String, String> out = new LinkedHashMap<>();
        explanations.forEach((name, explanation) -> out.put(name, text(explanation)));
        return out;
    }

    /**
     * Il dettaglio di un nodo del navigator: per un utente o un ruolo la prima parola, che il motore scrive
     * in italiano ({@code RoleInfo.detail()}), si traduce; il resto resta com'è.
     */
    public static String nodeDetail(MetaNode node) {
        String detail = node.detail();
        if (node.kind() == MetaKind.ROLE && detail != null) {
            for (DbText kind : new DbText[] {DbText.USER, DbText.ROLE}) {
                if (detail.equals(kind.italian()) || detail.startsWith(kind.italian() + ",")) {
                    return text(Explanation.of(kind)) + detail.substring(kind.italian().length());
                }
            }
        }
        if (node.kind() == MetaKind.CATALOG && detail != null && !detail.isEmpty()) {
            if (detail.equals("ONLINE")) {
                return null;
            }
            String key = "nav.db." + detail;
            return I18n.t(key);
        }
        return detail;
    }
}
