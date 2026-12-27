plugins { id("deer.java-conventions") }

description = "Modalità simulazione dell'editor: mondo simulato in un SQLite in memoria, righe generate " +
    "da un modello a partire dal solo schema, validazione delle risposte. Nessuna connessione al database vero."

dependencies {
    api(project(":database-api"))
    // Il mondo simulato è un SQLite in memoria, come la cronologia delle query è un SQLite su file.
    implementation(libs.sqlite.jdbc)
}
