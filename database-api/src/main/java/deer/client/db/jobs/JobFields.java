package deer.client.db.jobs;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.admin.ObjectForm;
import java.util.List;
import java.util.Map;

/** Campi e controlli dei valori, comuni ai moduli dei due motori. */
public final class JobFields {
    private JobFields() {}

    public static ObjectForm.Field text(String id, JobObjectText label) {
        return ObjectForm.Field.of(id, label.text(), ObjectForm.Type.TEXT);
    }

    public static ObjectForm.Field area(String id, JobObjectText label) {
        return ObjectForm.Field.of(id, label.text(), ObjectForm.Type.MULTILINE);
    }

    public static ObjectForm.Field check(String id, JobObjectText label) {
        return ObjectForm.Field.of(id, label.text(), ObjectForm.Type.CHECK);
    }

    public static ObjectForm.Field password(String id, JobObjectText label) {
        return ObjectForm.Field.of(id, label.text(), ObjectForm.Type.PASSWORD);
    }

    public static ObjectForm.Field choice(String id, JobObjectText label, String... values) {
        return new ObjectForm.Field(id, label.text(), ObjectForm.Type.CHOICE, List.of(values));
    }

    public static String value(Map<String, String> values, String id) {
        String v = values.get(id);
        return v == null ? "" : v.strip();
    }

    /** Il valore, che non può mancare. */
    public static String required(Map<String, String> values, String id, JobObjectText label) {
        String v = value(values, id);
        if (v.isEmpty()) {
            throw new ExplainedArgumentException(Explanation.of(JobObjectText.REQUIRED, label.text()));
        }
        return v;
    }

    /** Un intero, {@code fallback} se il campo è vuoto. */
    public static int number(Map<String, String> values, String id, JobObjectText label, int fallback) {
        String v = value(values, id);
        if (v.isEmpty()) {
            return fallback;
        }
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException e) {
            throw new ExplainedArgumentException(Explanation.of(JobObjectText.NOT_A_NUMBER, label.text()));
        }
    }

    /** Vero per una casella spuntata o per ciò che il server scrive al suo posto. */
    public static boolean on(Map<String, String> values, String id) {
        String v = value(values, id);
        return v.equalsIgnoreCase("true") || v.equals("1");
    }
}
