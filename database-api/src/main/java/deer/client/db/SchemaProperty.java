package deer.client.db;

/**
 * Una proprietà descrittiva di un oggetto di uno schema, con le istruzioni già scritte per lo schema indicato.
 *
 * @param object l'oggetto, vuoto per lo schema stesso
 * @param member la parte dell'oggetto («COLUMN nome», «INDEX nome»…), vuota per l'oggetto intero
 * @param type il tipo del valore
 */
public record SchemaProperty(String object, String member, String name, String type, String value, String add,
        String change, String drop) {

    /** «oggetto · parte · proprietà», senza lo schema: uguale nei due lati di un confronto. */
    public String key() {
        StringBuilder out = new StringBuilder(object);
        if (!member.isEmpty()) {
            out.append(" · ").append(member);
        }
        return out.append(out.isEmpty() ? "" : " · ").append(name).toString();
    }
}
