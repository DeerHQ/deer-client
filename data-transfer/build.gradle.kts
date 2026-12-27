plugins { id("deer.java-conventions") }

description = "Export dei risultati (CSV, JSON, Excel, SQL, Markdown, HTML, XML, DbUnit, Parquet) e import CSV, XML, Parquet."

dependencies {
    api(project(":database-api"))
    testImplementation(project(":drivers:sqlite"))
    testImplementation(project(":database-engine"))
    // Il motore locale dei file di dati nei test: il plugin DuckDB e il suo driver di Maven Central.
    testImplementation(project(":drivers:duckdb"))
    testRuntimeOnly(libs.duckdb.jdbc)
}

tasks.test {
    // DuckDB carica la sua libreria nativa con System.load.
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}
