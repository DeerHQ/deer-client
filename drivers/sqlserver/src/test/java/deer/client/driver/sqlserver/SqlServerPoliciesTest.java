package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SqlServerPoliciesTest {

    @Test
    void creazioneEsportazioneEFiltri() {
        String created = String.join("\n", SqlServerPolicies.create(List.of("p", "IsDisabled", "False", "login",
                "dc_%")));
        assertTrue(created.contains("@facet = N'Login'") && created.contains("@condition_name = N'p filter'")
                && created.contains("N'Server/Login'"), created);
        String exported = SqlServerPolicies.export(Map.of("POLICY_NAME", "p", "FACET", "Login", "EXPRESSION", "<x/>",
                "TARGET", "Server/Login", "CATEGORY", "Mia", "TARGET_FILTERS", "Server/Login\tLogin\tLogin\t<y/>"));
        assertTrue(exported.contains("@condition_name = N'p filter 1'") && exported.contains("N'<y/>'")
                && exported.contains("@policy_category = N'Mia'"), exported);
    }

    @Test
    void correzioniDiServerEAccessi() {
        var term = SqlServerPolicyExpression.parse(SqlServerPolicies.equality("XPCmdShellEnabled", "False"))
                .orElseThrow();
        assertTrue(SqlServerPolicyStore.serverFix(term).contains("N'xp_cmdshell', 0"));
        var login = SqlServerPolicyExpression.parse(SqlServerPolicies.equality("IsDisabled", "True")).orElseThrow();
        assertEquals("ALTER LOGIN [a]]b] DISABLE;", SqlServerPolicyStore.loginFix("a]b", login));
    }
}
