package deer.client.db.advisor;

/**
 * Il piano che il motore sceglierebbe se un indice esistesse, senza crearlo.
 *
 * @param plan il piano con l'indice ipotetico
 * @param used vero se il piano usa l'indice
 * @param indexBytes la dimensione stimata dell'indice, {@code -1} se il motore non la dà
 */
public record HypotheticalPlan(PlanStep plan, boolean used, long indexBytes) {}
