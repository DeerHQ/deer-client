package deer.client.db.admin;

import deer.client.core.Explanation;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** Scorciatoie per i plugin che descrivono i propri {@link ObjectForm}. */
public final class FormFields {
    private FormFields() {}

    public static ObjectForm.Field text(String id, Explanation label) {
        return ObjectForm.Field.of(id, label, ObjectForm.Type.TEXT);
    }

    public static ObjectForm.Field lines(String id, Explanation label) {
        return ObjectForm.Field.of(id, label, ObjectForm.Type.MULTILINE);
    }

    public static ObjectForm.Field check(String id, Explanation label) {
        return ObjectForm.Field.of(id, label, ObjectForm.Type.CHECK);
    }

    public static ObjectForm.Field choice(String id, Explanation label, String... choices) {
        return new ObjectForm.Field(id, label, ObjectForm.Type.CHOICE, List.of(choices));
    }

    /**
     * Un modulo le cui istruzioni si costruiscono solo quando i campi obbligatori sono scritti.
     *
     * @param required identificativi dei campi che non possono restare vuoti
     * @param sql le istruzioni, dai valori senza spazi ai bordi
     */
    public static ObjectForm form(Explanation title, List<ObjectForm.Field> fields, List<String> required,
            Function<Map<String, String>, List<String>> sql) {
        return new ObjectForm(title, fields, values -> {
            Map<String, String> v = new java.util.HashMap<>();
            values.forEach((id, value) -> v.put(id, value.strip()));
            if (required.stream().anyMatch(id -> v.getOrDefault(id, "").isEmpty())) {
                return List.of();
            }
            return sql.apply(v).stream().map(AdminStatement::of).toList();
        });
    }
}
