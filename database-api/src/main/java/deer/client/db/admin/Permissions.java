package deer.client.db.admin;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Permessi effettivi, confronto e dipendenze: la parte comune a tutti i motori. */
public final class Permissions {
    private Permissions() {}

    /**
     * Un permesso che riguarda un utente.
     *
     * @param permission il permesso o divieto diretto di uno della catena
     * @param chain dall'utente a chi riceve il permesso, attraverso i ruoli
     * @param deniedBy la catena del divieto che lo annulla, vuota se il permesso vale
     */
    public record Effective(Permission permission, List<String> chain, List<String> deniedBy) {}

    /**
     * Una differenza fra due utenti.
     *
     * @param permission il permesso che uno solo ha
     * @param onlyFirst vero se lo ha il primo e non il secondo
     */
    public record Difference(Permission permission, boolean onlyFirst) {}

    /** Per ogni ruolo raggiunto, la strada più corta dall'utente. */
    public static Map<String, List<String>> chains(String user, Map<String, List<String>> memberships,
            List<String> implicit) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        out.put(user, List.of(user));
        implicit.forEach(r -> out.putIfAbsent(r, List.of(user, r)));
        ArrayDeque<String> queue = new ArrayDeque<>(out.keySet());
        while (!queue.isEmpty()) {
            String member = queue.removeFirst();
            for (String role : memberships.getOrDefault(member, List.of())) {
                if (!out.containsKey(role)) {
                    List<String> chain = new ArrayList<>(out.get(member));
                    chain.add(role);
                    out.put(role, List.copyOf(chain));
                    queue.add(role);
                }
            }
        }
        return out;
    }

    /** I permessi e i divieti che valgono per un utente, con la loro strada. */
    public static List<Effective> effective(String user, PermissionList list, List<String> implicit) {
        Map<String, List<String>> chains = chains(user, list.memberships(), implicit);
        List<Permission> mine = list.permissions().stream().filter(p -> chains.containsKey(p.grantee())).toList();
        List<Effective> out = new ArrayList<>();
        for (Permission p : mine) {
            List<String> deniedBy = p.denied() ? List.of() : mine.stream()
                    .filter(d -> d.denied() && d.privilege().equals(p.privilege()) && d.on().covers(p.on()))
                    .map(d -> chains.get(d.grantee())).findFirst().orElse(List.of());
            out.add(new Effective(p, chains.get(p.grantee()), deniedBy));
        }
        return out;
    }

    /** I permessi diretti che solo uno dei due ha. */
    public static List<Difference> differences(String first, String second, List<Permission> all) {
        List<Difference> out = new ArrayList<>();
        for (Permission p : all) {
            if (p.grantee().equals(first) && all.stream().noneMatch(o -> o.grantee().equals(second) && same(p, o))) {
                out.add(new Difference(p, true));
            } else if (p.grantee().equals(second)
                    && all.stream().noneMatch(o -> o.grantee().equals(first) && same(p, o))) {
                out.add(new Difference(p, false));
            }
        }
        return out;
    }

    private static boolean same(Permission a, Permission b) {
        return Objects.equals(a.on(), b.on()) && a.privilege().equals(b.privilege()) && a.denied() == b.denied()
                && a.grantable() == b.grantable();
    }

    /** Chi perde lo stesso permesso, a catena, se lo si toglie a {@code grantee}. */
    public static List<String> dependents(String grantee, Securable on, String privilege, List<Permission> all) {
        Set<String> out = new LinkedHashSet<>();
        ArrayDeque<String> queue = new ArrayDeque<>(List.of(grantee));
        while (!queue.isEmpty()) {
            String from = queue.removeFirst();
            for (Permission p : all) {
                if (p.grantor().equals(from) && p.on().equals(on) && p.privilege().equals(privilege)
                        && !p.grantee().equals(grantee) && out.add(p.grantee())) {
                    queue.add(p.grantee());
                }
            }
        }
        return List.copyOf(out);
    }
}
