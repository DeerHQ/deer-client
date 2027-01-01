package deer.client.app.tools;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.core.AdminPolicy;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import javafx.scene.control.Labeled;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tooltip;

/**
 * La policy dell'amministratore vista dall'interfaccia. {@code AppContext} la
 * installa all'avvio; i punti che esportano, aprono l'assistente AI o
 * installano plugin la controllano qui prima di agire, non solo nei menu:
 * un controllo spento si può aggirare con una scorciatoia o la palette dei
 * comandi, il controllo nel codice no.
 */
public final class AdminGuard {
    private static volatile AdminPolicy policy = AdminPolicy.NONE;

    private AdminGuard() {}

    /** La policy di questa esecuzione. */
    public static void install(AdminPolicy p) {
        policy = Objects.requireNonNull(p);
    }

    public static AdminPolicy policy() {
        return policy;
    }

    /** Vero se la policy vieta l'export dei dati su file e i backup. */
    public static boolean exportForbidden() {
        return policy.forbidExport();
    }

    /** Vero se la policy vieta l'assistente AI. */
    public static boolean aiForbidden() {
        return policy.forbidAiAssistant();
    }

    /** Vero se la policy vieta i plugin esterni. */
    public static boolean pluginsForbidden() {
        return policy.forbidPlugins();
    }

    /** Il testo «bloccato dall'amministratore». */
    public static String blockedText() {
        return I18n.t("admin.blocked");
    }

    /**
     * Se l'export è vietato lo dice all'utente e restituisce vero: chi chiama
     * si ferma. Da chiamare sul thread dell'interfaccia.
     */
    public static boolean refuseExport() {
        if (!exportForbidden()) {
            return false;
        }
        Fx.error(I18n.t("admin.title"), I18n.t("admin.exportForbidden"));
        return true;
    }

    /** Come {@link #refuseExport()}, per l'assistente AI. */
    public static boolean refuseAi() {
        if (!aiForbidden()) {
            return false;
        }
        Fx.error(I18n.t("admin.title"), I18n.t("admin.aiForbidden"));
        return true;
    }

    /** Il messaggio dell'errore di un export vietato, per chi lavora fuori dall'interfaccia. */
    public static String exportForbiddenMessage() {
        return I18n.t("admin.exportForbidden");
    }

    /** Spegne la voce di menu, se {@code blocked}, e lo dice nel suo testo. */
    public static <T extends MenuItem> T block(T item, boolean blocked) {
        if (blocked) {
            item.setDisable(true);
            item.setText(withSuffix(item.getText()));
        }
        return item;
    }

    /**
     * Spegne il controllo, se {@code blocked}, e lo dice nel testo, nel
     * tooltip e nel testo per i lettori di schermo.
     */
    public static <T extends Labeled> T block(T control, boolean blocked) {
        if (blocked) {
            control.setDisable(true);
            if (control.getText() != null && !control.getText().isEmpty()) {
                control.setText(withSuffix(control.getText()));
            }
            control.setTooltip(new Tooltip(blockedText()));
            control.setAccessibleHelp(blockedText());
        }
        return control;
    }

    static String withSuffix(String text) {
        String suffix = " (" + blockedText() + ")";
        return text == null || text.isEmpty() ? blockedText() : text.endsWith(suffix) ? text : text + suffix;
    }

    /** Le restrizioni accese, una per riga, per le preferenze. */
    public static List<String> describe(AdminPolicy p) {
        List<String> out = new ArrayList<>();
        if (p.readOnlyAll()) {
            out.add(I18n.t("admin.rule.readOnlyAll"));
        } else if (!p.readOnlyEnvironments().isEmpty()) {
            out.add(I18n.t("admin.rule.readOnlyEnvs", p.readOnlyEnvironments().stream().sorted()
                    .map(Enum::name).reduce((a, b) -> a + ", " + b).orElse("")));
        }
        if (p.forbidExport()) {
            out.add(I18n.t("admin.rule.export"));
        }
        if (p.forbidAiAssistant()) {
            out.add(I18n.t("admin.rule.ai"));
        }
        if (p.forbidPlugins()) {
            out.add(I18n.t("admin.rule.plugins"));
        }
        if (p.forbidCatalogIndex()) {
            out.add(I18n.t("admin.rule.catalogIndex"));
        }
        if (p.forceConfirmations()) {
            out.add(I18n.t("admin.rule.confirmations"));
        }
        if (p.maxStatementSeconds() > 0) {
            out.add(I18n.t("admin.rule.statementSeconds", p.maxStatementSeconds()));
        }
        if (p.forbidRestoreCopies()) {
            out.add(I18n.t("admin.rule.restoreCopies"));
        }
        if (p.forbidLicensedDiagnostics()) {
            out.add(I18n.t("admin.rule.licensed"));
        }
        if (p.forbidAdminActions()) {
            out.add(I18n.t("admin.rule.instance"));
        }
        return out;
    }
}
