package deer.client.ai;

/**
 * Uno strumento che il modello può chiedere di usare.
 *
 * @param name il nome, come lo vede il modello
 * @param description che cosa fa
 * @param inputSchema lo schema JSON degli argomenti
 */
public record ToolSpec(String name, String description, String inputSchema) {}
