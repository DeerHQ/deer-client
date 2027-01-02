plugins { id("deer.java-conventions") }

description = "Plugin Oracle Database: il driver ojdbc si scarica su richiesta, non è incluso."

dependencies {
    api(project(":database-api"))
}

// Test d'integrazione su un Oracle vero: girano solo con DEER_CLIENT_TEST_ORA e
// DEER_CLIENT_TEST_ORA_PASSWORD (BUILD.md). Il driver si scarica da Maven Central.
dependencies {
    testImplementation(project(":database-engine"))
    testImplementation(project(":driver-manager"))
    testImplementation(project(":sql-parser"))
    testImplementation(project(":sql-tools"))
}
