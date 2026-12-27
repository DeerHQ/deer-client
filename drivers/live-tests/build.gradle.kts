plugins { id("deer.java-conventions") }

description = "Prove dei plugin su motori veri in container: solo test, con il tag «servizio»."

// Nessun codice di produzione: la stessa batteria gira su ogni motore, scelto
// con DEER_CLIENT_TEST_ENGINE (BUILD.md). I driver che si scaricano su
// richiesta si scaricano davvero da Maven Central, come dopo il consenso.
dependencies {
    testImplementation(project(":database-engine"))
    testImplementation(testFixtures(project(":database-engine")))
    testImplementation(project(":driver-manager"))
    testImplementation(project(":data-transfer"))
    testImplementation(project(":analysis"))
    testImplementation(project(":sql-parser"))
    testImplementation(project(":sql-tools"))
    testRuntimeOnly(project(":drivers:sqlite"))
    testRuntimeOnly(project(":drivers:postgresql"))
    testRuntimeOnly(project(":drivers:mysql"))
    testRuntimeOnly(project(":drivers:sqlserver"))
    testRuntimeOnly(project(":drivers:oracle"))
    testRuntimeOnly(project(":drivers:clickhouse"))
    testRuntimeOnly(project(":drivers:trino"))
    // I motori in un file, per le prove di lettura a pagine.
    testRuntimeOnly(project(":drivers:h2"))
    testRuntimeOnly(project(":drivers:duckdb"))
    // Come nell'applicazione: un driver scaricato (ClickHouse) scrive i suoi log con SLF4J.
    testRuntimeOnly(libs.slf4j.api)
}

// Una prova che aspetta per sempre fallisce da sola, con il suo nome: altrimenti la CI ferma il job
// dopo 30 minuti senza dire quale. Su un thread a parte, perché un'attesa su join() non si interrompe.
tasks.named<Test>("serviceTest") {
    // Con DEER_LIVE_TABLES si chiede una misura grande: dura quanto deve.
    if (!providers.environmentVariable("DEER_LIVE_TABLES").isPresent) {
        systemProperty("junit.jupiter.execution.timeout.testable.method.default", "10 m")
        systemProperty("junit.jupiter.execution.timeout.thread.mode.default", "SEPARATE_THREAD")
    }
}

// I dati sintetici dei banchi di prova: non fa parte di build.
tasks.register<JavaExec>("syntheticData") {
    group = "verification"
    description = "Crea i dati sintetici: -PsyntheticArgs=\"--file F | (motore da DEER_CLIENT_TEST_ENGINE*) --dimensione 1m\""
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "deer.client.driver.live.SyntheticDataMain"
    jvmArgs("--enable-native-access=ALL-UNNAMED", "-Xmx1g")
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
    providers.gradleProperty("syntheticArgs").orNull?.let { args(it.trim().split(Regex("\\s+"))) }
}

// Lo scorrimento di un milione di righe su un motore vero. In un insieme di sorgenti a parte
// perché usa le classi vere della griglia (ResultPager, ResultMemory), che stanno in app-desktop: i job
// dei motori, che eseguono serviceTest, non devono compilare anche l'applicazione. Senza le dipendenze
// di app-desktop: quelle due classi non usano JavaFX.
val bench: SourceSet by sourceSets.creating {
    val before = sourceSets.main.get().output + sourceSets.test.get().output
    compileClasspath += before
    runtimeClasspath += before
}
configurations[bench.implementationConfigurationName].extendsFrom(configurations.testImplementation.get())
configurations[bench.runtimeOnlyConfigurationName].extendsFrom(configurations.testRuntimeOnly.get())
dependencies { add(bench.implementationConfigurationName, project(":app-desktop")) { isTransitive = false } }
val benchTest = tasks.register<Test>("benchTest") {
    group = "verification"
    description = "Le prove della regola di prelettura del banco, senza database"
    testClassesDirs = bench.output.classesDirs
    classpath = bench.runtimeClasspath
}
tasks.named("check") { dependsOn(benchTest) }
tasks.register<JavaExec>("scrollBench") {
    group = "verification"
    description = "Scorre un milione di righe e le tabelle larghe sul motore di DEER_CLIENT_TEST_ENGINE*: -PscrollArgs=\"--uscita F.json …\""
    classpath = bench.runtimeClasspath
    mainClass = "deer.client.driver.live.ScrollBenchmark"
    // Nessun -Xmx: la memoria è quella predefinita della JVM, come nell'applicazione.
    jvmArgs("--enable-native-access=ALL-UNNAMED", "-Dfile.encoding=UTF-8")
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
    providers.gradleProperty("scrollArgs").orNull?.let { args(it.trim().split(Regex("\\s+"))) }
}

// Export e import CSV di un milione di righe su PostgreSQL, senza finestra.
tasks.register<JavaExec>("transferBench") {
    group = "verification"
    description = "Export e import CSV sul PostgreSQL di DEER_CLIENT_TEST_ENGINE*: -PtransferArgs=\"1000000 5\""
    classpath = bench.runtimeClasspath
    mainClass = "deer.client.driver.live.TransferBenchmark"
    jvmArgs("--enable-native-access=ALL-UNNAMED", "-Dfile.encoding=UTF-8")
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
    providers.gradleProperty("transferArgs").orNull?.let { args(it.trim().split(Regex("\\s+"))) }
}

// Il jar di H2, che contiene anche il server TCP: scripts/live-engine.sh h2-server lo monta in un
// container Java e ci avvia `org.h2.tools.Server -tcp`. La stessa versione del plugin.
val h2Server: Configuration by configurations.creating
dependencies { h2Server(libs.h2) }
tasks.register<Copy>("h2ServerJar") {
    description = "Copia il jar di H2 in build/h2-server/h2.jar, per il server di scripts/live-engine.sh."
    from(h2Server)
    into(layout.buildDirectory.dir("h2-server"))
    rename { "h2.jar" }
}
