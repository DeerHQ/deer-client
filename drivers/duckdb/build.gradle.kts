plugins { id("deer.java-conventions") }

description = "Plugin DuckDB: il driver (MIT, circa 80 MB con le librerie native) si scarica su richiesta."

dependencies {
    api(project(":database-api"))

    // Nei test il jar di Maven Central si copia nella libreria dei driver, come dopo un download.
    testImplementation(project(":database-engine"))
    testImplementation(testFixtures(project(":database-engine")))
    testRuntimeOnly(libs.duckdb.jdbc)
}

tasks.test {
    // DuckDB carica la sua libreria nativa con System.load.
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}
