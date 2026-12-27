plugins { id("deer.java-conventions") }

description = "Plugin PostgreSQL: driver pgjdbc incluso."

dependencies {
    api(project(":database-api"))
    runtimeOnly(libs.postgresql)
}

// Test d'integrazione su un PostgreSQL vero: girano solo con DEER_CLIENT_TEST_PG e
// DEER_CLIENT_TEST_PG_PASSWORD (BUILD.md).
dependencies {
    testImplementation(project(":database-engine"))
    testImplementation(project(":driver-manager"))
    testRuntimeOnly(libs.postgresql)
}
tasks.test {
    // Un PostgreSQL condiviso: i test che scrivono non girano in parallelo.
    maxParallelForks = 1
}
