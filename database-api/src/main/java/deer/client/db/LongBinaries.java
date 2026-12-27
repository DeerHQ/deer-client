package deer.client.db;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * I binari che un motore non accetta dentro un'istruzione perché sono troppo lunghi per un letterale: si
 * costruiscono prima, in un blocco che poi esegue l'istruzione.
 */
public interface LongBinaries {
    /** Per i motori in cui un letterale basta sempre. */
    LongBinaries NONE = new LongBinaries() {
        @Override
        public boolean tooLong(byte[] value) {
            return false;
        }

        @Override
        public String name(int index) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String block(List<byte[]> values, String statement) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String terminator() {
            throw new UnsupportedOperationException();
        }
    };

    /** Vero se il valore non sta in un letterale. */
    boolean tooLong(byte[] value);

    /** Il nome con cui l'istruzione usa il valore, contato da zero. */
    String name(int index);

    /**
     * Il blocco che costruisce i valori ed esegue l'istruzione.
     *
     * @param values i valori, nell'ordine di {@link #name}
     * @param statement l'istruzione, senza punto e virgola
     */
    String block(List<byte[]> values, String statement);

    /** Ciò che in uno script chiude il blocco, senza l'a capo dopo. */
    String terminator();

    /** I binari di una sola istruzione: si chiede un letterale per ciascuno, e alla fine l'istruzione intera. */
    final class Statement {
        private final LongBinaries binaries;
        private final Function<byte[], String> literals;
        private final List<byte[]> values = new ArrayList<>();

        /** @param literals scrive i valori che stanno in un letterale */
        public Statement(LongBinaries binaries, Function<byte[], String> literals) {
            this.binaries = binaries;
            this.literals = literals;
        }

        /** Il letterale del valore, o il nome con cui il blocco lo dichiara. */
        public String literal(byte[] value) {
            if (!binaries.tooLong(value)) {
                return literals.apply(value);
            }
            values.add(value);
            return binaries.name(values.size() - 1);
        }

        /** Vero se l'istruzione va in un blocco. */
        public boolean isBlock() {
            return !values.isEmpty();
        }

        /** L'istruzione da eseguire, nel suo blocco se serve. */
        public String sql(String statement) {
            return isBlock() ? binaries.block(values, statement) : statement;
        }

        /** Come {@link #sql}, con ciò che la chiude in uno script. */
        public String script(String statement) {
            return sql(statement) + (isBlock() ? binaries.terminator() : ";");
        }
    }
}
