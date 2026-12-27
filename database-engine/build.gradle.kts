plugins {
    id("deer.java-conventions")
    `java-test-fixtures`
}

description = "Motore JDBC: sessioni, esecuzione asincrona, transazioni, metadati."

dependencies {
    api(project(":database-api"))
    api(project(":driver-manager"))
    // Tunnel SSH: Apache MINA SSHD, solo il client nel codice; il server serve ai test del tunnel.
    implementation(libs.sshd.core)
    // Plugin esterni: PF4J carica ogni plugin firmato nel suo class loader (ADR 0008).
    implementation(libs.pf4j)
    testImplementation(project(":drivers:sqlite"))
    testImplementation(project(":drivers:h2"))
    testImplementation(libs.h2)

    // La batteria di prove comune ai plugin (PluginConformanceTest), riusata dai driver su file.
    testFixturesApi(platform(libs.junit.bom))
    testFixturesApi(libs.junit.jupiter)
}

// Misure di prestazioni ripetibili (Prestazioni.java): non fanno parte di build.
tasks.register<JavaExec>("perf") {
    group = "verification"
    description = "Misura navigator su 10.000 tabelle, 1 milione di righe a pagine e memoria, su SQLite"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "deer.client.engine.Prestazioni"
    jvmArgs("--enable-native-access=ALL-UNNAMED", "-Xmx2g")
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
}
