package deer.client.transfer.mock;

import java.util.List;

/**
 * Le liste di parole dei generatori: nomi, cognomi, città e vie comuni,
 * scritte a mano per i dati di prova. Non vengono da dati di persone vere:
 * nomi e cognomi sono combinati a caso.
 */
final class WordLists {
    private WordLists() {}

    static final List<String> FIRST_IT = List.of("Marco", "Giulia", "Luca", "Francesca", "Alessandro", "Chiara",
            "Andrea", "Sara", "Matteo", "Elena", "Davide", "Martina", "Simone", "Valentina", "Federico", "Alice",
            "Lorenzo", "Silvia", "Paolo", "Anna", "Stefano", "Laura", "Giorgio", "Marta", "Riccardo", "Irene",
            "Tommaso", "Beatrice", "Pietro", "Camilla");
    static final List<String> LAST_IT = List.of("Rossi", "Russo", "Ferrari", "Esposito", "Bianchi", "Romano",
            "Colombo", "Ricci", "Marino", "Greco", "Bruno", "Gallo", "Conti", "De Luca", "Mancini", "Costa",
            "Giordano", "Rizzo", "Lombardi", "Moretti", "Barbieri", "Fontana", "Santoro", "Mariani", "Rinaldi",
            "Caruso", "Ferrara", "Galli", "Martini", "Leone");
    static final List<String> FIRST_EN = List.of("James", "Mary", "John", "Patricia", "Robert", "Jennifer",
            "Michael", "Linda", "William", "Elizabeth", "David", "Susan", "Richard", "Jessica", "Joseph", "Sarah",
            "Thomas", "Karen", "Charles", "Nancy", "Daniel", "Lisa", "Matthew", "Emily", "Anthony", "Emma",
            "Oliver", "Sophie", "Henry", "Grace");
    static final List<String> LAST_EN = List.of("Smith", "Johnson", "Williams", "Brown", "Jones", "Miller",
            "Davis", "Wilson", "Anderson", "Taylor", "Thomas", "Moore", "Martin", "Jackson", "Thompson", "White",
            "Harris", "Clark", "Lewis", "Walker", "Hall", "Allen", "Young", "King", "Wright", "Scott", "Green",
            "Baker", "Adams", "Nelson");
    static final List<String> CITY_IT = List.of("Roma", "Milano", "Napoli", "Torino", "Palermo", "Genova",
            "Bologna", "Firenze", "Bari", "Catania", "Venezia", "Verona", "Messina", "Padova", "Trieste", "Brescia",
            "Parma", "Taranto", "Prato", "Modena", "Reggio Emilia", "Perugia", "Livorno", "Ravenna", "Cagliari",
            "Rimini", "Salerno", "Ferrara", "Sassari", "Latina");
    static final List<String> CITY_EN = List.of("London", "Manchester", "Birmingham", "Leeds", "Glasgow",
            "Liverpool", "Bristol", "Sheffield", "Edinburgh", "Cardiff", "Leicester", "Coventry", "Nottingham",
            "Newcastle", "Belfast", "Brighton", "Oxford", "Cambridge", "York", "Bath", "New York", "Boston",
            "Chicago", "Seattle", "Denver", "Austin", "Portland", "Dublin", "Toronto", "Sydney");
    static final List<String> STREET_IT = List.of("Via Roma", "Via Garibaldi", "Via Mazzini", "Via Dante",
            "Corso Italia", "Via Verdi", "Via Cavour", "Viale Europa", "Via della Repubblica", "Piazza del Duomo",
            "Via Marconi", "Via XX Settembre", "Via Manzoni", "Via dei Mille", "Corso Vittorio Emanuele",
            "Via San Francesco", "Via Leopardi", "Via Volta", "Via delle Rose", "Via dei Tigli");
    static final List<String> STREET_EN = List.of("High Street", "Station Road", "Main Street", "Park Road",
            "Church Lane", "London Road", "Victoria Road", "Green Lane", "Manor Road", "Church Street",
            "Park Avenue", "Queens Road", "New Road", "Grange Road", "Kings Road", "Mill Lane", "Oak Avenue",
            "Elm Street", "Maple Drive", "Cedar Close");
    /** Domini riservati agli esempi dall'RFC 2606: nessuna casella vera. */
    static final List<String> MAIL_DOMAINS = List.of("example.com", "example.org", "example.net");

    static List<String> first(String language) {
        return english(language) ? FIRST_EN : FIRST_IT;
    }

    static List<String> last(String language) {
        return english(language) ? LAST_EN : LAST_IT;
    }

    static List<String> cities(String language) {
        return english(language) ? CITY_EN : CITY_IT;
    }

    static List<String> streets(String language) {
        return english(language) ? STREET_EN : STREET_IT;
    }

    static boolean english(String language) {
        return language != null && language.toLowerCase(java.util.Locale.ROOT).startsWith("en");
    }
}
