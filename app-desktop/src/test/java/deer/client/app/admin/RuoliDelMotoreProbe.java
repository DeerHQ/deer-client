package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.RoleInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Il modulo dei ruoli con un'appartenenza che l'elenco non contiene, per uiSmoke. Sul thread di JavaFX. */
public final class RuoliDelMotoreProbe {
    private RuoliDelMotoreProbe() {}

    /** Che cosa non torna; vuoto se va tutto bene. */
    public static List<String> problems(AppContext app) {
        AdminDialect admin = app.plugins().byId("postgresql").orElseThrow().admin();
        RoleInfo group = new RoleInfo("lettori", "", false, Set.of(), "", -1, List.of());
        RoleInfo user = new RoleInfo("app", "", true, Set.of(), "", -1, List.of("lettori", "pg_monitor", "fuori_elenco"));
        RoleEditor.Form form = new RoleEditor.Form(admin, admin.roleFeatures(), user, List.of(user, group),
                List.of("pg_monitor", "pg_read_all_data"));
        List<String> out = new ArrayList<>();
        List<String> names = form.members.stream().map(b -> b.getText()).toList();
        if (!names.equals(List.of("lettori", "pg_monitor", "pg_read_all_data", "fuori_elenco"))) {
            out.add("caselle dei ruoli: " + names);
        }
        if (!form.statements().isEmpty()) {
            out.add("istruzioni senza modifiche: " + sql(form));
        }
        form.password.setText("prova");
        form.confirm.setText("prova");
        if (sql(form).stream().anyMatch(q -> q.contains("REVOKE"))) {
            out.add("la password nuova toglie un ruolo: " + sql(form));
        }
        form.clearPasswords();
        form.members.stream().filter(b -> b.getText().equals("pg_monitor")).forEach(b -> b.setSelected(false));
        if (!sql(form).equals(List.of("REVOKE \"pg_monitor\" FROM \"app\";"))) {
            out.add("un ruolo tolto: " + sql(form));
        }
        return out;
    }

    private static List<String> sql(RoleEditor.Form form) {
        return form.statements().stream().map(AdminStatement::sql).toList();
    }
}
