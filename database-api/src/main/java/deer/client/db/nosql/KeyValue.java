package deer.client.db.nosql;

import java.util.List;
import java.util.Map;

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

    /** Campi e valori. */
    record Hash(Map<String, String> fields, long total) implements KeyValue {
        public Hash {
            fields = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(fields));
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
