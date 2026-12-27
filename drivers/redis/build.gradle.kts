plugins { id("deer.java-conventions") }

description = "Plugin Redis, non SQL (ADR 0026): Jedis (MIT), incluso nel pacchetto."

dependencies {
    api(project(":database-api"))
    implementation(libs.jedis)
}

// Il test d'integrazione gira solo con DEER_TEST_REDIS_URL (senza password: quella in DEER_TEST_REDIS_PASSWORD).
tasks.withType<Test>().configureEach {
    inputs.property("env.DEER_TEST_REDIS_URL", providers.environmentVariable("DEER_TEST_REDIS_URL").orElse(""))
    inputs.property("env.DEER_TEST_REDIS_PASSWORD.present",
        providers.environmentVariable("DEER_TEST_REDIS_PASSWORD").map { it.isNotEmpty() }.orElse(false))
}
