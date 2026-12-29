package deer.client.db.nosql;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Il valore di una chiave, letto fino a un limite di elementi. */
public sealed interface KeyValue {

    /** Quanti elementi ha davvero il valore; può essere più di quelli letti. */
    long total();

    /** Una stringa. */
    record Text(String value, boolean lossless) implements KeyValue {
        public Text(String value) {
            this(value, true);
        }

        @Override
        public long total() {
            return 1;
        }
    }

    /**
     * Campi e valori.
     *
     * @param lossy i campi testuali il cui valore non si può riscrivere senza cambiare i byte
     * @param binaryFields i campi con il nome in esadecimale, da mostrare in sola lettura
     */
    record Hash(Map<String, String> fields, long total, Set<String> lossy, Map<String, String> binaryFields)
            implements KeyValue {
        public Hash {
            fields = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(fields));
            lossy = Set.copyOf(lossy);
            binaryFields = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(binaryFields));
        }

        public Hash(Map<String, String> fields, long total, Set<String> lossy) {
            this(fields, total, lossy, Map.of());
        }

        public Hash(Map<String, String> fields, long total) {
            this(fields, total, Set.of());
        }
    }

    /** Elementi in ordine, con posizione. */
    record Items(List<String> items, long total) implements KeyValue {
        public Items {
            items = List.copyOf(items);
        }
    }

    /** Membri senza ordine né ripetizioni. */
    record Members(List<String> members, long total) implements KeyValue {
        public Members {
            members = List.copyOf(members);
        }
    }

    /** Membri con punteggio, in ordine di punteggio. */
    record Scored(List<ScoredMember> members, long total) implements KeyValue {
        public Scored {
            members = List.copyOf(members);
        }
    }

    /** Voci di un flusso, dalla più vecchia. */
    record Stream(List<StreamEntry> entries, long total) implements KeyValue {
        public Stream {
            entries = List.copyOf(entries);
        }
    }

    /** Un tipo che l'interfaccia mostra solo per nome. */
    record Unsupported(String typeName) implements KeyValue {
        @Override
        public long total() {
            return 0;
        }
    }

    record ScoredMember(String member, double score) {}

    record StreamEntry(String id, Map<String, String> fields) {
        public StreamEntry {
            fields = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(fields));
        }
    }
}
