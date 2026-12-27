plugins { id("deer.java-conventions") }

description = "Analisi e automazione senza interfaccia: cron, pianificazione, mappa e percorsi tra tabelle, " +
    "impatto delle modifiche, lineage delle colonne, crescita nel tempo, dashboard, attività composte, file dei job del sistema."

dependencies {
    api(project(":database-engine"))
    // La crescita nel tempo sta in un file SQLite locale, come la cronologia delle query.
    implementation(libs.sqlite.jdbc)
    testImplementation(project(":drivers:sqlite"))
}
