package deer.client.ai.local;

import java.net.URI;
import java.util.List;
import java.util.Objects;

/**
 * Un modello da scaricare: il file GGUF diviso in parti, ognuna con la sua
 * dimensione e la sua impronta, e l'impronta del file intero. Le parti si
 * scaricano in ordine e si uniscono in un solo file; ogni impronta è scritta
 * nel codice, come per i driver scaricati (ADR 0003).
 *
 * @param id il nome del modello, anche quello che il server espone
 * @param size la dimensione del file intero, in byte
 * @param sha256 l'impronta del file intero
 * @param parts le parti, in ordine
 * @param license la licenza, da mostrare prima del download
 * @param page la pagina che descrive il modello
 */
public record LocalModel(String id, long size, String sha256, List<Part> parts, String license, URI page) {

    /** Una parte del file: dove si scarica, quanti byte e quale impronta. */
    public record Part(URI uri, long size, String sha256) {
        public Part {
            Objects.requireNonNull(uri, "uri");
            sha256 = sha256.toLowerCase(java.util.Locale.ROOT);
        }
    }

    public LocalModel {
        Objects.requireNonNull(id, "id");
        parts = List.copyOf(parts);
        sha256 = sha256.toLowerCase(java.util.Locale.ROOT);
        long sum = parts.stream().mapToLong(Part::size).sum();
        if (sum != size) {
            throw new IllegalArgumentException("Le parti di " + id + " non fanno " + size + " byte: " + sum);
        }
    }

    private static final String RELEASES = "https://github.com/DeerHQ/deer-ai-models/releases/download/";

    /**
     * deer-ai-sql-1: Gemma 4 E2B-it adattato agli esempi di Deer Client (scrivere,
     * correggere e spiegare SQL), in GGUF Q4_K_M. Le impronte sono quelle del file
     * pubblicato nella release {@code deer-ai-sql-1} di DeerHQ/deer-ai-models.
     */
    public static final LocalModel DEER_AI_SQL_1 = new LocalModel("deer-ai-sql-1", 3_426_660_640L,
            "7d9e93bb07f677a36e50580d0ed66e26286dc06b13a5763548d83cb03991b89c",
            List.of(new Part(URI.create(RELEASES + "deer-ai-sql-1/deer-ai-sql-1.gguf.part1"), 1_713_330_320L,
                            "4e40ef86b0dc8a3890e5f354e39a7f4eab74e06b33adbd6112c9bedef000cfd6"),
                    new Part(URI.create(RELEASES + "deer-ai-sql-1/deer-ai-sql-1.gguf.part2"), 1_713_330_320L,
                            "41de0cb3290e2e6716ce7bb33c84971f4c8d740bc1ceb8f4f4eb1194a7a602c0")),
            "Apache-2.0", URI.create("https://github.com/DeerHQ/deer-ai-models"));

    /** I dialetti degli esempi con cui è stato addestrato il modello, col nome che hanno nei prompt. */
    private static final java.util.Set<String> DIALECTS = java.util.Set.of("PostgreSQL", "SQLite", "MySQL", "MariaDB");

    /** Vero se il modello è stato addestrato su questo dialetto. */
    public boolean knows(String dialect) {
        return DIALECTS.contains(dialect);
    }

    /** Il nome del file sul disco. */
    public String fileName() {
        return id + ".gguf";
    }
}
