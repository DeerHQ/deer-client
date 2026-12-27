plugins { id("deer.java-conventions") }

description = "Plugin MongoDB, non SQL (ADR 0026): MongoDB Java Driver sincrono (Apache-2.0), incluso nel pacchetto."

dependencies {
    api(project(":database-api"))
    implementation(libs.mongodb.driver.sync)
}

// Il test d'integrazione gira solo con DEER_TEST_MONGO_URL (senza password: quella in DEER_TEST_MONGO_PASSWORD).
tasks.withType<Test>().configureEach {
    inputs.property("env.DEER_TEST_MONGO_URL", providers.environmentVariable("DEER_TEST_MONGO_URL").orElse(""))
    inputs.property("env.DEER_TEST_MONGO_PASSWORD.present",
        providers.environmentVariable("DEER_TEST_MONGO_PASSWORD").map { it.isNotEmpty() }.orElse(false))
}
