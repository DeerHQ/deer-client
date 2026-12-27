package deer.client.core;

/** Piccole utilità sui testi dei profili. */
final class Strings {
    private Strings() {}

    /** Il testo senza spazi ai bordi, vuoto al posto di {@code null}. */
    static String clean(String s) {
        return s == null ? "" : s.strip();
    }
}
