package deer.client.transfer.mock;

import java.util.Objects;

/**
 * Una colonna della tabella da riempire, con il suo generatore.
 *
 * @param name il nome della colonna
 * @param jdbcType il tipo {@link java.sql.Types}
 * @param typeName il tipo come lo chiama il database
 * @param size dimensione o precisione, 0 se non si sa
 * @param nullable vero se accetta {@code NULL}
 * @param spec il generatore
 * @param computed vero se il valore lo calcola il database da un'espressione: la colonna non si scrive mai,
 *     qualunque generatore si scelga
 */
public record MockColumn(String name, int jdbcType, String typeName, int size, boolean nullable,
        GeneratorSpec spec, boolean computed) {
    /** Controlla nome e generatore; una colonna calcolata non ne ha. */
    public MockColumn {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(spec, "spec");
        typeName = typeName == null ? "" : typeName;
        if (computed && spec.kind() != GeneratorKind.SKIP) {
            spec = GeneratorSpec.of(GeneratorKind.SKIP).withLanguage(spec.language());
        }
    }

    /** Una colonna che non è calcolata. */
    public MockColumn(String name, int jdbcType, String typeName, int size, boolean nullable, GeneratorSpec spec) {
        this(name, jdbcType, typeName, size, nullable, spec, false);
    }

    /** La stessa colonna con un altro generatore. */
    public MockColumn withSpec(GeneratorSpec newSpec) {
        return new MockColumn(name, jdbcType, typeName, size, nullable, newSpec, computed);
    }
}
