plugins { id("deer.java-conventions") }

description = "Plugin Trino: il driver JDBC (Apache-2.0) si scarica su richiesta."

dependencies {
    api(project(":database-api"))
}
