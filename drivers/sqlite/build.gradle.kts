plugins { id("deer.java-conventions") }

description = "Plugin SQLite: driver xerial sqlite-jdbc incluso."

dependencies {
    api(project(":database-api"))
    runtimeOnly(libs.sqlite.jdbc)
    testImplementation(project(":database-engine"))
    testImplementation(project(":driver-manager"))
    testRuntimeOnly(libs.sqlite.jdbc)
}
