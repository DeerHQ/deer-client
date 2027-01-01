package deer.client.db;

import java.math.BigInteger;

/**
 * Le scelte facoltative di una sequenza; {@code null} vuol dire «non toccare».
 *
 * @param cache quanti valori tenere pronti, 0 per nessuno
 */
public record SequenceOptions(BigInteger minimum, BigInteger maximum, BigInteger cache, Boolean cycle) {}
