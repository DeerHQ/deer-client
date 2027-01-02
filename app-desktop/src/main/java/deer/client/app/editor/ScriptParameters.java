package deer.client.app.editor;

import deer.client.app.sqleditor.ScriptVariables;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.ParamValue;
import deer.client.sqltools.Parameter;
import deer.client.sqltools.SqlParameters;
import deer.client.sqltools.SqlParameters.Substitution;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** I parametri da chiedere in una singola esecuzione dell'editor. */
final class ScriptParameters {
    private final SqlFlavor flavor;
    private int position;

    ScriptParameters(SqlFlavor flavor) {
        this.flavor = flavor;
    }

    /** Il nome nel dialogo e il segnaposto originale, per «Esegui senza sostituire». */
    record Field(String name, String placeholder) {}

    /** Per sostituire, i nomi tornano quelli locali all'istruzione usati da {@link SqlParameters}. */
    record Statement(String text, SqlFlavor flavor, Map<String, ParamValue> known, Map<String, Field> fields) {
        List<String> names() {
            return fields.values().stream().map(Field::name).toList();
        }

        /** Quanti {@code ?} senza nome ci sono: il valore di ognuno dipende dalla posizione. */
        long positional() {
            return fields.values().stream().filter(f -> f.placeholder().equals("?")).count();
        }

        Substitution substitute(Map<String, ParamValue> answers) {
            if (known.isEmpty() && (fields.isEmpty() || answers.isEmpty())) {
                return Substitution.unchanged(text);
            }
            return SqlParameters.substituteWithOffsets(text, flavor, parameters(answers));
        }

        /** Il valore di ogni parametro, per nome locale; vuoto se non si sostituisce nulla. */
        Map<String, ParamValue> parameters(Map<String, ParamValue> answers) {
            if (known.isEmpty() && (fields.isEmpty() || answers.isEmpty())) {
                return Map.of();
            }
            Map<String, ParamValue> values = new HashMap<>(known);
            fields.forEach((local, field) -> {
                ParamValue answer = answers.get(field.name());
                values.put(local, answer != null ? answer : ParamValue.raw(field.placeholder()));
            });
            return values;
        }
    }

    /** Ogni {@code ?} ha una posizione nello script; i nomi ripetuti condividono il campo. */
    Statement prepare(String text, ScriptVariables variables) {
        List<Parameter> params = SqlParameters.find(text, flavor);
        Map<String, ParamValue> known = variables.valuesFor(params.stream().map(Parameter::name).toList());
        Map<String, Field> fields = new LinkedHashMap<>();
        for (Parameter param : params) {
            if (!known.containsKey(param.name())) {
                String placeholder = text.substring(param.start(), param.end());
                String name = placeholder.equals("?") ? Integer.toString(++position) : param.name();
                fields.putIfAbsent(param.name(), new Field(name, placeholder));
            }
        }
        return new Statement(text, flavor, known, fields);
    }
}
