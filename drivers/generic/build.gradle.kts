plugins { id("deer.java-conventions") }

description = "Plugin JDBC generico: driver personalizzato da JAR locali e URL scritto a mano."

dependencies {
    api(project(":database-api"))
    testImplementation(project(":database-engine"))
    testImplementation(libs.h2)
}
