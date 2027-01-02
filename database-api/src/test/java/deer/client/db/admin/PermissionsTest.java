package deer.client.db.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PermissionsTest {
    private static final Securable SCHEMA = new Securable(PermissionLevel.SCHEMA, "s", "", "");
    private static final Securable TABLE = new Securable(PermissionLevel.OBJECT, "s", "t", "");

    private static Permission of(String who, Securable on, boolean denied, String grantor) {
        return new Permission(who, on, "SELECT", denied, false, grantor);
    }

    @Test
    void unPermessoDaDueRuoliMostraLaCatenaEIlDivietoCheLoAnnulla() {
        var list = new PermissionList(List.of(of("lettori", TABLE, false, ""), of("esclusi", SCHEMA, true, "")),
                Map.of("ada", List.of("ufficio", "esclusi"), "ufficio", List.of("lettori")), true);
        var grant = Permissions.effective("ada", list, List.of()).stream()
                .filter(e -> !e.permission().denied()).findFirst().orElseThrow();
        assertEquals(List.of("ada", "ufficio", "lettori"), grant.chain());
        assertEquals(List.of("ada", "esclusi"), grant.deniedBy());
    }

    @Test
    void ilConfrontoELeRevocheACatena() {
        var all = List.of(of("ada", TABLE, false, "capo"), of("bea", TABLE, false, "ada"),
                of("ciro", TABLE, false, "bea"), of("ada", SCHEMA, false, "capo"));
        assertEquals(List.of(), Permissions.differences("bea", "ciro", all));
        assertEquals(1, Permissions.differences("ada", "bea", all).size());
        assertEquals(List.of("bea", "ciro"), Permissions.dependents("ada", TABLE, "SELECT", all));
    }
}
