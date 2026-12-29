plugins { id("deer.java-conventions") }

description = "Plugin SQLite: driver xerial sqlite-jdbc incluso."

dependencies {
    api(project(":database-api"))
    // Il contatore delle modifiche è solo nelle classi del driver.
    compileOnly(libs.sqlite.jdbc)
    runtimeOnly(libs.sqlite.jdbc)
    testImplementation(project(":database-engine"))
    testImplementation(project(":driver-manager"))
    testRuntimeOnly(libs.sqlite.jdbc)
}
