plugins { id("deer.java-conventions") }

description = "Plugin ClickHouse: il driver JDBC (Apache-2.0, jar «all» con le dipendenze) si scarica su richiesta."

dependencies {
    api(project(":database-api"))
}
