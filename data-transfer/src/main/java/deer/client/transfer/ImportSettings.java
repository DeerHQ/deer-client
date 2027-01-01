package deer.client.transfer;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Le scelte di un'importazione, da salvare e riusare su un altro file: l'abbinamento è per nome di colonna,
 * così vale anche se il nuovo file le ha in un altro ordine.
 *
 * @param mode il modo
 * @param key le colonne della chiave
 * @param options le opzioni di conversione
 * @param sources per ogni colonna di destinazione abbinata, il nome della colonna del file
 */
public record ImportSettings(ImportMode mode, List<String> key, ImportOptions options,
        java.util.Map<String, String> sources) {

    /** Le scelte come proprietà, da scrivere in un file. */
    public Properties toProperties() {
        Properties p = new Properties();
        p.setProperty("mode", mode.name());
        p.setProperty("emptyAsNull", Boolean.toString(options.emptyAsNull()));
        p.setProperty("trim", Boolean.toString(options.trimText()));
        for (int i = 0; i < key.size(); i++) {
            p.setProperty("key." + i, key.get(i));
        }
        sources.forEach((target, source) -> p.setProperty("column." + target, source));
        return p;
    }

    /**
     * Le scelte rilette.
     *
     * @throws IllegalArgumentException se le proprietà non sono di un'importazione
     */
    public static ImportSettings of(Properties p) {
        String mode = p.getProperty("mode");
        if (mode == null) {
            throw new IllegalArgumentException("mode");
        }
        List<String> key = new ArrayList<>();
        for (int i = 0; p.getProperty("key." + i) != null; i++) {
            key.add(p.getProperty("key." + i));
        }
        java.util.Map<String, String> sources = new java.util.LinkedHashMap<>();
        p.stringPropertyNames().stream().filter(n -> n.startsWith("column.")).sorted()
                .forEach(n -> sources.put(n.substring("column.".length()), p.getProperty(n)));
        return new ImportSettings(ImportMode.valueOf(mode), key,
                new ImportOptions(Boolean.parseBoolean(p.getProperty("emptyAsNull")),
                        Boolean.parseBoolean(p.getProperty("trim"))), sources);
    }

    /** L'abbinamento salvato sulle colonne di un file: una colonna che il file non ha resta senza sorgente. */
    public CsvImportPlan apply(CsvImportPlan plan) {
        CsvImportPlan out = plan;
        for (int t = 0; t < plan.targetColumns().size(); t++) {
            out = out.withSource(t, -1);
        }
        for (int t = 0; t < plan.targetColumns().size(); t++) {
            String source = sources.get(plan.targetColumns().get(t));
            int index = source == null ? -1 : plan.header().indexOf(source);
            if (index >= 0) {
                out = out.withSource(t, index);
            }
        }
        return out;
    }
}
