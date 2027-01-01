package deer.client.db.lock;

import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Una riga della tabella delle regole di un motore.
 *
 * @param operation l'operazione
 * @param fromVersion la prima versione maggiore per cui vale
 * @param toVersion l'ultima
 * @param blocks che cosa blocca
 * @param rewrites se la tabella è riscritta; {@code null} se non si sa
 * @param reference la pagina della documentazione ufficiale
 * @param variant la variante che blocca meno, o {@code null}
 * @param rewrite scrive la variante dall'istruzione senza terminatore
 */
public record LockRule(DdlOperation operation, int fromVersion, int toVersion, LockBlock blocks, Boolean rewrites,
        String reference, LockVariant variant, UnaryOperator<String> rewrite) {

    public static LockRule of(DdlOperation operation, int from, LockBlock blocks, Boolean rewrites,
            String reference) {
        return new LockRule(operation, from, Integer.MAX_VALUE, blocks, rewrites, reference, null, null);
    }

    public LockRule upTo(int version) {
        return new LockRule(operation, fromVersion, version, blocks, rewrites, reference, variant, rewrite);
    }

    public LockRule with(LockVariant kind, UnaryOperator<String> writer) {
        return new LockRule(operation, fromVersion, toVersion, blocks, rewrites, reference, kind, writer);
    }

    /** La regola che vale per l'operazione su questa versione; vuota vuol dire «effetto non noto». */
    public static Optional<LockRule> find(List<LockRule> rules, DdlOperation operation, int version) {
        return rules.stream().filter(r -> r.operation == operation && version >= r.fromVersion
                && version <= r.toVersion).findFirst();
    }
}
