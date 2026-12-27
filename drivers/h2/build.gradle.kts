plugins { id("deer.java-conventions") }

description = "Plugin H2: driver incluso (MPL 2.0 o EPL 1.0), database su file."

dependencies {
    api(project(":database-api"))
    runtimeOnly(libs.h2)

    testImplementation(project(":database-engine"))
    testImplementation(testFixtures(project(":database-engine")))
    // Il server TCP di H2, nella stessa JVM, per la prova della lettura a pagine da un server.
    testImplementation(libs.h2)
}
