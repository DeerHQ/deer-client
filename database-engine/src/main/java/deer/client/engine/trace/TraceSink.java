package deer.client.engine.trace;

/** Chi riceve gli eventi della traccia JDBC, da qualunque thread. */
@FunctionalInterface
public interface TraceSink {
    /** Una chiamata finita. Non deve lanciare eccezioni né bloccare a lungo. */
    void accept(TraceEvent event);
}
