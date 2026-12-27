// Convenzioni comuni a ogni modulo Java di Deer Client.
plugins {
    `java-library`
}

group = "deer.client"
version = rootProject.version

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

val libs = the<VersionCatalogsExtension>().named("libs")

dependencies {
    testImplementation(platform(libs.findLibrary("junit-bom").get()))
    testImplementation(libs.findLibrary("junit-jupiter").get())
    testRuntimeOnly(libs.findLibrary("junit-launcher").get())
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = 25
    options.compilerArgs.addAll(listOf("-Xlint:all,-serial,-processing", "-Werror"))
}

tasks.withType<Javadoc>().configureEach {
    options.encoding = "UTF-8"
    (options as StandardJavadocDocletOptions).addStringOption("Xdoclint:none", "-quiet")
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    systemProperty("file.encoding", "UTF-8")
    // Le variabili che accendono i test d'integrazione sono input del task:
    // senza, la cache di build restituirebbe l'esito di una corsa fatta con
    // un'altra configurazione. Delle password conta solo se ci sono, così
    // non finiscono nella cache.
    for (name in listOf("DEER_CLIENT_TEST_PG", "DEER_CLIENT_TEST_KEYCHAIN", "DEER_CLIENT_TEST_SECRET_SERVICE",
        "DEER_CLIENT_TEST_ORA", "DEER_CLIENT_TEST_ORA_SID", "DEER_CLIENT_TEST_ENGINE", "DEER_CLIENT_TEST_ENGINE_URL",
        "DEER_CLIENT_TEST_ENGINE_LABEL")) {
        inputs.property("env.$name", providers.environmentVariable(name).orElse(""))
    }
    inputs.property("env.DEER_CLIENT_TEST_PG_PASSWORD.present",
        providers.environmentVariable("DEER_CLIENT_TEST_PG_PASSWORD").map { it.isNotEmpty() }.orElse(false))
    inputs.property("env.DEER_CLIENT_TEST_ORA_PASSWORD.present",
        providers.environmentVariable("DEER_CLIENT_TEST_ORA_PASSWORD").map { it.isNotEmpty() }.orElse(false))
    inputs.property("env.DEER_CLIENT_TEST_ENGINE_PASSWORD.present",
        providers.environmentVariable("DEER_CLIENT_TEST_ENGINE_PASSWORD").map { it.isNotEmpty() }.orElse(false))
    testLogging {
        events("failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// I test che vogliono un servizio vero (un database in un container, un
// server) portano il tag JUnit «servizio». `test`, e quindi `build`, non li
// esegue: li esegue `serviceTest`, che la CI lancia accanto al servizio
// (BUILD.md).
val serviceTag = "servizio"
val testSourceSet = sourceSets["test"]

tasks.named<Test>("test") {
    useJUnitPlatform { excludeTags(serviceTag) }
}

tasks.register<Test>("serviceTest") {
    group = "verification"
    description = "I test con il tag «servizio»: vogliono un database o un server vero"
    testClassesDirs = testSourceSet.output.classesDirs
    classpath = testSourceSet.runtimeClasspath
    useJUnitPlatform { includeTags(serviceTag) }
    // Un servizio condiviso: i test che scrivono non girano in parallelo.
    maxParallelForks = 1
    // Un modulo senza test con il tag non è un errore.
    failOnNoDiscoveredTests = false
    // Il risultato dipende dal servizio, che Gradle non vede: il motore arriva
    // da DEER_CLIENT_TEST_ENGINE*, fuori dagli input del task. Dalla cache,
    // un motore riprendeva i risultati di un altro senza eseguire niente.
    outputs.cacheIf("prova un servizio fuori da Gradle") { false }
    outputs.upToDateWhen { false }
}
