package deer.client.engine;

/**
 * Com'è andato un inserimento di molte righe.
 *
 * @param inserted le righe che il database dice di aver inserito; una riga di cui non dice niente conta come inserita
 * @param sent le righe inviate
 * @param certain falso se di alcune righe il driver non dice se sono state inserite
 */
public record InsertedRows(long inserted, long sent, boolean certain) {

    /** Le righe inviate che il database non ha inserito, senza un errore: per esempio con {@code ON CONFLICT IGNORE}. */
    public long ignored() {
        return sent - inserted;
    }
}
