import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import java.util.jar.JarFile
import org.gradle.internal.os.OperatingSystem

plugins {
    id("deer.java-conventions")
    application
}

description = "Applicazione desktop JavaFX: un'unica codebase per Windows, macOS e Linux."

// JavaFX pubblica un jar per sistema e architettura: si sceglie quello della
// macchina che compila. Le build per ogni piattaforma girano sulla piattaforma
// stessa (BUILD.md), senza cross-compilazione.
val javafxPlatform: String = run {
    val os = OperatingSystem.current()
    val arm = System.getProperty("os.arch").let { it == "aarch64" || it == "arm64" }
    when {
        os.isMacOsX -> if (arm) "mac-aarch64" else "mac"
        os.isWindows -> "win" // JavaFX non pubblica win-aarch64: su Windows ARM64 gira la build x64 (ADR 0004)
        else -> if (arm) "linux-aarch64" else "linux"
    }
}
val javafxVersion = libs.versions.javafx.get()

dependencies {
    implementation(project(":core"))
    implementation(project(":platform:platform-common"))
    runtimeOnly(project(":platform:platform-windows"))
    runtimeOnly(project(":platform:platform-macos"))
    runtimeOnly(project(":platform:platform-linux"))
    implementation(project(":database-engine"))
    implementation(project(":sql-tools"))
    implementation(project(":data-transfer"))
    implementation(project(":analysis"))
    implementation(project(":connection-manager"))
    implementation(project(":query-history"))
    implementation(project(":updater"))
    implementation(project(":ai-assistant"))
    implementation(project(":simulation"))
    runtimeOnly(project(":drivers:sqlite"))
    runtimeOnly(project(":drivers:postgresql"))
    runtimeOnly(project(":drivers:oracle"))
    runtimeOnly(project(":drivers:h2"))
    runtimeOnly(project(":drivers:duckdb"))
    runtimeOnly(project(":drivers:mysql"))
    runtimeOnly(project(":drivers:sqlserver"))
    runtimeOnly(project(":drivers:generic"))
    runtimeOnly(project(":drivers:clickhouse"))
    runtimeOnly(project(":drivers:trino"))
    runtimeOnly(project(":drivers:snowflake"))
    runtimeOnly(project(":drivers:mongodb"))
    runtimeOnly(project(":drivers:redis"))
    for (module in listOf("base", "graphics", "controls")) {
        implementation("org.openjfx:javafx-$module:$javafxVersion:$javafxPlatform")
    }
    implementation(libs.richtextfx)
    implementation(libs.logback.classic)
    // I PDF nel pannello «Valore» (ADR 0033). Registra con commons-logging: qui lo fa jcl-over-slf4j, che
    // c'è già per il tunnel SSH e ha le stesse classi. Due copie nel class path si contenderebbero il posto.
    implementation(libs.pdfbox) {
        exclude(group = "commons-logging", module = "commons-logging")
    }
    // Il modo «file» della prova dell'interfaccia: il driver del motore locale come dopo un download accettato.
    testRuntimeOnly(libs.duckdb.jdbc)
}

// Le opzioni JVM della memoria, una fonte sola: script di installDist, launcher dei
// pacchetti, runtime di jlink e prove con la finestra vera. Le intestazioni compatte accorciano
// l'intestazione di ogni oggetto (JEP 519, di prodotto da JDK 25). L'archivio CDS vale solo per
// lo stesso valore di questa opzione: per questo sta anche nel runtime di jlink (jlinkRuntime).
// MaxGCPauseMillis è quanto G1 cerca di far durare una pausa: il suo valore di partenza,
// 200 ms, sono dodici fotogrammi. Con 15 raccoglie meno memoria per volta e più spesso, e chi
// scorre una griglia appena caricata non vede fermarsi lo schermo.
// GCTimeRatio=3: con pause così brevi e frequenti G1 crede di lavorare troppo e allarga l'heap
// a oltre un gigabyte che non usa. Così lo allarga solo se le pause passano un quarto del tempo.
val memoryOptions = listOf("-XX:+UseCompactObjectHeaders", "-XX:MaxGCPauseMillis=15", "-XX:GCTimeRatio=3")

application {
    mainClass = "deer.client.app.Launcher"
    applicationName = "deer-client"
    applicationDefaultJvmArgs = listOf("--enable-native-access=ALL-UNNAMED", "-Dfile.encoding=UTF-8") + memoryOptions
}

// L'aiuto in linea: il manuale (docs/MANUALE.md, e MANUALE_<lingua>.md se ci
// sono) e le sole immagini che cita, nelle due varianti di tema, entrano nelle
// risorse a ogni build. La fonte resta una: docs/.
val docsDir = rootProject.layout.projectDirectory.dir("docs")
val helpResources = tasks.register<Sync>("helpResources") {
    description = "Copia il manuale e le sue immagini nelle risorse dell'aiuto in linea."
    val manuals = docsDir.asFileTree.matching { include("MANUALE*.md") }
    inputs.files(manuals)
    val images = providers.provider {
        val cited = Regex("""!\[[^\]]*]\((assets/[^)\s]+\.png)""")
        manuals.files.flatMap { f -> cited.findAll(f.readText()).map { it.groupValues[1] }.toList() }
            .flatMap { listOf(it, it.replace("-light.png", "-dark.png")) }.toSet()
    }
    into(layout.buildDirectory.dir("generated/help"))
    includeEmptyDirs = false
    into("deer/client/app/help") {
        from(docsDir) {
            include("MANUALE*.md")
            include { e -> e.isDirectory || e.relativePath.pathString in images.get() }
        }
    }
}
sourceSets.main { resources.srcDir(helpResources) }

// I jar da cui viene quasi tutto l'avvio, dal più usato. L'avvio che
// scrive l'archivio CDS è più lento quanto più indietro nel class path stanno
// i jar delle classi caricate: su Windows, con JavaFX a metà dei 72 jar, la
// prima finestra arrivava dopo 4,3 s. jpackage li mette in ordine alfabetico;
// la riga Class-Path del manifesto li fa leggere subito dopo quello dell'app.
val startupJars = listOf("javafx-graphics", "javafx-controls", "jackson-databind", "javafx-base", "logback-core",
    "jackson-core", "logback-classic", "sqlite-jdbc", "jackson-datatype-jsr310", "jna", "jackson-annotations", "core")

/** I nomi dei file di [startupJars], nello stesso ordine. Un jar che manca ferma la build: l'avvio tornerebbe lento. */
fun startupClassPath(names: Collection<String>): String = startupJars.joinToString(" ") { module ->
    // JavaFX ha due jar per modulo: quello senza sistema nel nome è vuoto.
    val suffix = if (module.startsWith("javafx-")) "-$javafxPlatform.jar" else ".jar"
    val file = Regex(Regex.escape(module) + "-\\d.*" + Regex.escape(suffix))
    names.singleOrNull { file.matches(it) }
        ?: error("startupJars: nessun jar, o più di uno, per «$module» in runtimeClasspath")
}

tasks.jar {
    // Il manifesto legge i nomi dei jar qui sotto: senza dichiararli, il compito parte prima dei
    // moduli che li fanno, e Gradle si ferma se uno è da rifare.
    inputs.files(configurations.runtimeClasspath).withPropertyName("startupClassPath")
        .withPathSensitivity(PathSensitivity.NAME_ONLY)
    manifest {
        attributes("Implementation-Title" to "Deer Client", "Implementation-Version" to project.version,
            "Class-Path" to configurations.runtimeClasspath.flatMap { it.elements }
                .map { files -> startupClassPath(files.map { it.asFile.name }) })
    }
}

// ---------------------------------------------------------------------------
// Distribuzione nativa: jlink crea un runtime Java ridotto, jpackage lo mette
// con i jar in un'applicazione del sistema. L'utente non installa Java.
// ---------------------------------------------------------------------------
val javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
val jdkHome = javaLauncher.map { it.metadata.installationPath.asFile.absolutePath }
val appVersion = project.version.toString().substringBefore("-").ifEmpty { "0.1.0" }
// macOS rifiuta una versione del bundle che comincia con 0: fino alla 1.0 il
// bundle macOS dichiara 1.x.y al posto di 0.x.y. La versione mostrata
// dall'app (Informazioni) resta quella del jar. Vedi PLATFORM-COMPATIBILITY.md.
val bundleVersion = if (OperatingSystem.current().isMacOsX && appVersion.startsWith("0."))
    "1." + appVersion.removePrefix("0.") else appVersion
val packageDir = layout.buildDirectory.dir("package")
val archName = if (System.getProperty("os.arch").let { it == "aarch64" || it == "arm64" }) "arm64" else "x64"
val osName = OperatingSystem.current().let {
    when {
        it.isMacOsX -> "macos"
        it.isWindows -> "windows"
        else -> "linux"
    }
}

val jlinkModules = listOf(
    "java.base", "java.desktop", "java.sql", "java.net.http", "java.naming", "java.management", "java.logging",
    "java.xml", "java.scripting", "java.security.jgss", "java.security.sasl", "java.transaction.xa",
    "jdk.unsupported", "jdk.charsets", "jdk.localedata", "jdk.zipfs", "jdk.crypto.cryptoki", "jdk.net",
    "jdk.jfr", "jdk.management",
    // Il server MCP locale (com.sun.net.httpserver), su 127.0.0.1.
    "jdk.httpserver",
)

// sqlite-jdbc di norma estrae la sua libreria nativa nella cartella temporanea
// e la carica da lì. Il controllo delle applicazioni di Windows (Smart App
// Control, App Control for Business) blocca una DLL caricata da %TEMP%, e la
// cronologia, che è un file SQLite, non si apre. Per questo la libreria
// del sistema e dell'architettura della build viaggia nella cartella
// dell'applicazione (app/native), firmata con il resto, e l'app la carica da lì
// (org.sqlite.lib.path in jpackageArgs). Su Windows ARM64 gira la build x64 in
// emulazione (ADR 0004): os.arch della JVM x64 è amd64, quindi x86_64.
val sqliteNative = run {
    val os = OperatingSystem.current()
    val dir = when {
        os.isMacOsX -> "Mac"
        os.isWindows -> "Windows"
        else -> "Linux"
    }
    val arch = if (System.getProperty("os.arch").let { it == "aarch64" || it == "arm64" }) "aarch64" else "x86_64"
    val name = when {
        os.isMacOsX -> "libsqlitejdbc.dylib"
        os.isWindows -> "sqlitejdbc.dll"
        else -> "libsqlitejdbc.so"
    }
    "org/sqlite/native/$dir/$arch/$name" to name
}

// Lo stesso vale per JNA, che su Windows apre la Gestione credenziali: anche
// jnidispatch.dll finirebbe in %TEMP%. Su
// Windows viaggia in app/native e si carica da lì (jna.boot.library.path),
// con jna.nounpack che vieta di estrarla altrove. Sugli altri sistemi JNA
// non si carica.
val jnaNative: String? = if (OperatingSystem.current().isWindows) {
    val arch = if (System.getProperty("os.arch").let { it == "aarch64" || it == "arm64" }) "aarch64" else "x86-64"
    "com/sun/jna/win32-$arch/jnidispatch.dll"
} else null

val nativeLibraries = tasks.register<Sync>("nativeLibraries") {
    description = "Estrae dai jar le librerie native che viaggiano nella cartella dell'app (native/)."
    val runtime = configurations.runtimeClasspath
    from({ runtime.get().filter { it.name.startsWith("sqlite-jdbc-") }.map { zipTree(it) } }) {
        include(sqliteNative.first)
        eachFile { path = name }
        includeEmptyDirs = false
    }
    if (jnaNative != null) {
        from({ runtime.get().filter { it.name.startsWith("jna-") }.map { zipTree(it) } }) {
            include(jnaNative)
            eachFile { path = name }
            includeEmptyDirs = false
        }
    }
    val output = packageDir.map { it.dir("native") }
    into(output)
    doLast {
        check(output.get().file(sqliteNative.second).asFile.isFile) {
            "Manca la libreria nativa di SQLite ${sqliteNative.first} nel jar di sqlite-jdbc"
        }
        if (jnaNative != null) {
            check(output.get().file("jnidispatch.dll").asFile.isFile) {
                "Manca la libreria nativa di JNA $jnaNative nel jar di JNA"
            }
        }
    }
}

/** Le opzioni JVM che fanno caricare le librerie native da [dir], senza estrarle nella cartella temporanea. */
fun nativeOptions(dir: String): List<String> {
    val sqlite = listOf("-Dorg.sqlite.lib.path=$dir", "-Dorg.sqlite.lib.name=${sqliteNative.second}")
    return if (jnaNative == null) sqlite else sqlite + listOf("-Djna.boot.library.path=$dir", "-Djna.nounpack=true")
}

// Le librerie che il .rpm chiede, per soname e non per nome di pacchetto: rpm dà a ogni libreria il
// «Provides» del suo soname, uguale su Fedora, sulle derivate di RHEL e su openSUSE, dove i nomi dei
// pacchetti cambiano (gtk3 e libgtk-3-0). «()(64bit)» è il segno di rpm per le librerie a 64 bit, lo
// stesso su x86_64 e aarch64. L'elenco è l'unione delle due architetture: su aarch64 le librerie di
// JavaFX ne collegano meno (non libXxf86vm), e chiederla in più non costa nulla. Vanno dichiarate a
// mano perché jpackage non guarda dentro i jar e, fuori da una distribuzione rpm (la CI è su Ubuntu),
// non trova nemmeno quelle del runtime. DipendenzeRpmTest confronta l'elenco con i jar di JavaFX.
val rpmRequires: List<String> = listOf(
    // JavaFX: GTK 3 e ciò che gli sta sotto.
    "libgtk-3.so.0", "libgdk-3.so.0", "libgdk_pixbuf-2.0.so.0", "libgio-2.0.so.0", "libgobject-2.0.so.0",
    "libglib-2.0.so.0", "libgthread-2.0.so.0", "libatk-1.0.so.0", "libcairo.so.2", "libcairo-gobject.so.2",
    // JavaFX: i caratteri (libfontconfig si carica anche con dlopen).
    "libpango-1.0.so.0", "libpangocairo-1.0.so.0", "libpangoft2-1.0.so.0", "libfreetype.so.6", "libfontconfig.so.1",
    // JavaFX: OpenGL e X11.
    "libGL.so.1", "libX11.so.6", "libXtst.so.6", "libXxf86vm.so.1",
    // AWT e Java Sound del runtime di Temurin, quello dei pacchetti della CI.
    "libXext.so.6", "libXi.so.6", "libXrender.so.1", "libasound.so.2",
).map { "$it()(64bit)" } +
    // DejaVu Sans: su Fedora 43 gli altri caratteri senza grazie sono variabili, e JavaFX non ne disegna il
    // grassetto. La prima voce è il «Provides» di Fedora e RHEL, la seconda il pacchetto di openSUSE.
    "(font(dejavusans) or dejavu-fonts)"

// I componenti di altri che viaggiano nei pacchetti, «artefatto:versione» (LicenzeNeiPacchettiTest).
val shippedComponents = configurations.runtimeClasspath.flatMap { it.incoming.artifacts.resolvedArtifacts }.map { all ->
    all.mapNotNull { it.id.componentIdentifier as? ModuleComponentIdentifier }
        .map { "${it.module}:${it.version}" }.toSortedSet().joinToString("|")
}

// LibrerieNativeTest apre la cronologia in una JVM a parte con le stesse
// librerie e le stesse opzioni del pacchetto.
tasks.test {
    inputs.files(nativeLibraries).withPropertyName("nativeLibraries").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.property("nativeOptions", nativeOptions("\$APPDIR/native"))
    // I test che leggono file dal disco: i sorgenti (MessagesTest, HelpTopicTest), le icone e il plist
    // (AppIconsTest), il glossario (GlossarioTest). Senza dirlo, la cache darebbe l'esito di prima.
    inputs.dir("src/main/java").withPropertyName("sourcesRead").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir("src/packaging").withPropertyName("packagingRead").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(docsDir.file("GLOSSARIO.md")).withPropertyName("glossaryRead").withPathSensitivity(PathSensitivity.NONE)
    // LicenzeNeiPacchettiTest: i componenti nei pacchetti e gli avvisi che li nominano.
    inputs.property("shippedComponents", shippedComponents)
    inputs.file(rootProject.layout.projectDirectory.file("THIRD-PARTY-NOTICES.md")).withPropertyName("noticesRead")
        .withPathSensitivity(PathSensitivity.NONE)
    // DipendenzeRpmTest: l'elenco che jpackage mette nel .rpm.
    systemProperty("test.rpm.requires", rpmRequires.joinToString("|"))
    val dir = packageDir.map { it.dir("native").asFile.absolutePath }
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf("-Dtest.native.dir=${dir.get()}", "-Dtest.shipped.components=${shippedComponents.get()}",
            "-Dtest.native.options=${nativeOptions(dir.get()).joinToString("|")}")
    })
}

val packageInput = tasks.register<Sync>("packageInput") {
    description = "Raccoglie i jar dell'applicazione per jpackage."
    // La licenza e gli avvisi viaggiano con ogni pacchetto (ADR 0034). Una copia salta in silenzio
    // un file che non c'è: qui ferma la build.
    val legal = listOf("LICENSE", "NOTICE", "THIRD-PARTY-NOTICES.md")
        .map { rootProject.layout.projectDirectory.file(it).asFile }
    // I testi che i componenti non hanno nel loro jar, una cartella per componente.
    val licenses = layout.projectDirectory.dir("src/packaging/licenses").asFile
    doFirst {
        legal.forEach { check(it.isFile) { "Manca ${it.name}: va in ogni pacchetto" } }
        check(licenses.isDirectory) { "Mancano i testi delle licenze dei componenti: $licenses" }
    }
    from(legal) { into("legal") }
    from(licenses) {
        into("legal")
        exclude("components.properties")
    }
    from(tasks.jar)
    from(configurations.runtimeClasspath)
    from(nativeLibraries) { into("native") }
    into(packageDir.map { it.dir("input") })
}

val jlinkRuntime = tasks.register<Exec>("jlinkRuntime") {
    description = "Crea il runtime Java ridotto che viaggia con l'applicazione."
    val output = packageDir.map { it.dir("runtime") }
    outputs.dir(output)
    doFirst { delete(output) }
    executable = jdkHome.get() + "/bin/jlink"
    args(
        "--add-modules", jlinkModules.joinToString(","),
        "--strip-debug", "--no-header-files", "--no-man-pages",
        // L'archivio CDS di base del runtime (lib/server/classes_coh.jsa): jlink da solo non lo
        // crea, e senza di lui la JVM non scrive né usa l'archivio dinamico dell'avvio.
        "--generate-cds-archive",
        // L'accesso nativo (JavaFX, SQLite, DuckDB) si dichiara nel runtime e non nel .cfg del
        // launcher: così vale anche mentre jlink scrive l'archivio di base, e la JVM ne usa
        // il grafo dei moduli. Dichiarato solo all'avvio, lo scarta con un errore nel log.
        // Le opzioni della memoria stanno qui per lo stesso motivo: con le intestazioni compatte
        // la JVM apre solo un archivio di base scritto con le intestazioni compatte
        // (classes_coh.jsa); senza, parte senza classi condivise e non usa nemmeno quello dinamico.
        "--add-options=" + (listOf("--enable-native-access=ALL-UNNAMED") + memoryOptions).joinToString(" "),
        "--output", output.get().asFile.absolutePath,
    )
}

// ---------------------------------------------------------------------------
// Archivio CDS dinamico dell'avvio (ADR 0030). La JVM lo scrive da sola
// alla prima chiusura dell'app e lo riusa agli avvii successivi; se un jar o il
// runtime cambiano lo scarta e lo rifà. La cartella dell'app installata non è
// scrivibile (/opt, Program Files): l'archivio sta nella cartella della cache
// dell'utente, la stessa di DirectoryResolver. Il launcher di jpackage, oltre a
// $APPDIR, $BINDIR e $ROOTDIR, espande nel suo .cfg le variabili d'ambiente
// definite: provato su Linux con JDK 25, il codice è comune ai tre sistemi.
// ---------------------------------------------------------------------------
val cdsArchiveName = "deer-client.jsa"
val cdsArchivePath: String = OperatingSystem.current().let {
    when {
        it.isMacOsX -> "\$HOME/Library/Caches/deer-client/$cdsArchiveName"
        it.isWindows -> "\$LOCALAPPDATA/deer-client/cache/$cdsArchiveName"
        else -> "\$HOME/.cache/deer-client/$cdsArchiveName"
    }
}
// Nell'archivio portatile l'archivio CDS resta nella cartella portatile, accanto all'app.
val cdsPortablePath = "\$ROOTDIR/../deer-client-portable/cache/$cdsArchiveName"

/** Le opzioni JVM dell'archivio CDS dinamico, per il .cfg del launcher. */
fun cdsOptions(path: String): List<String> = listOf(
    "-XX:+AutoCreateSharedArchive",
    "-XX:SharedArchiveFile=$path",
    // Launcher crea la cartella prima che la JVM, uscendo, scriva l'archivio (StartupArchive).
    "-Ddeerclient.cds=$path",
    // Un archivio che manca o non vale più non ferma l'avvio e non stampa nulla.
    "-Xshare:auto", "-Xlog:cds*=off", "-Xlog:aot*=off",
)

fun jpackageArgs(type: String, destination: File): List<String> {
    val os = OperatingSystem.current()
    val args = mutableListOf(
        "--type", type,
        "--name", "deer-client",
        "--app-version", bundleVersion,
        "--vendor", "DeerHQ",
        "--description", "Deer Client: client universale per database",
        "--input", packageDir.get().dir("input").asFile.absolutePath,
        "--main-jar", tasks.jar.get().archiveFileName.get(),
        "--main-class", "deer.client.app.Launcher",
        "--runtime-image", packageDir.get().dir("runtime").asFile.absolutePath,
        "--dest", destination.absolutePath,
        "--java-options", "-Dfile.encoding=UTF-8",
    )
    // Le librerie native di SQLite e JNA dalla cartella dell'app, non estratte in quella temporanea.
    args += nativeOptions("\$APPDIR/native").flatMap { listOf("--java-options", it) }
    memoryOptions.forEach { args += listOf("--java-options", it) }
    cdsOptions(cdsArchivePath).forEach { args += listOf("--java-options", it) }
    val packaging = layout.projectDirectory.dir("src/packaging")
    val icon = when {
        os.isMacOsX -> "icons/deer-client.icns"
        os.isWindows -> "icons/deer-client.ico"
        else -> "icons/deer-client.png"
    }
    args += listOf("--icon", packaging.file(icon).asFile.absolutePath)
    when {
        os.isMacOsX -> {
            args += listOf("--mac-package-identifier", "deer.client", "--mac-package-name", "Deer Client",
                // Info.plist con LSMinimumSystemVersion vero: vedi src/packaging/macos/Info.plist.
                "--resource-dir", packaging.dir("macos").asFile.absolutePath)
            // Rango «Alternate»: compare in «Apri con» senza togliere il posto al programma predefinito.
            if (type != "app-image") {
                listOf("sql", "deernb", "sqlplan", "dcplan").forEach {
                    args += listOf("--file-associations", packaging.file("file-mac-$it.properties").asFile.absolutePath)
                }
            }
        }
        os.isWindows -> if (type != "app-image") {
            args += listOf("--win-menu", "--win-shortcut", "--win-dir-chooser", "--win-per-user-install",
                "--win-upgrade-uuid", "0daf284d-e978-4630-8453-c37d2418832f")
        }
        else -> if (type != "app-image") {
            args += listOf("--linux-shortcut", "--linux-menu-group", "Development", "--linux-app-category", "devel",
                // postinst e prerm che non falliscono dove il menu non si può scrivere, e copyright, la
                // licenza del .deb: vedi src/packaging/linux/.
                "--resource-dir", packaging.dir("linux").asFile.absolutePath)
            // La voce del menu dichiara i tipi di file senza diventare il programma predefinito, che
            // resta una scelta dell'utente. Su Windows l'installatore non li tocca: si chiede dall'app.
            listOf("sql", "deernb", "sqlplan", "dcplan").forEach {
                args += listOf("--file-associations", packaging.file("file-$it.properties").asFile.absolutePath)
            }
            if (type == "deb") {
                // jpackage ricava le dipendenze dalle librerie del runtime Java. Quelle native di
                // JavaFX stanno dentro il jar e non le vede: GTK 3, OpenGL e XF86VidMode vanno
                // dichiarate a mano, altrimenti su un sistema senza GTK il pacchetto si installa
                // e la finestra non si apre.
                args += listOf("--linux-package-deps", "libgtk-3-0t64 | libgtk-3-0, libgl1, libxxf86vm1")
            }
            if (type == "rpm") {
                args += listOf("--linux-package-deps", rpmRequires.joinToString(", "),
                    "--linux-rpm-license-type", "Apache-2.0")
            }
        }
    }
    return args
}

val jpackageImage = tasks.register<Exec>("jpackageImage") {
    group = "distribution"
    description = "Crea l'applicazione nativa (app-image) per il sistema corrente."
    dependsOn(packageInput, jlinkRuntime)
    val output = packageDir.map { it.dir("image") }
    doFirst { delete(output) }
    executable = jdkHome.get() + "/bin/jpackage"
    argumentProviders.add(CommandLineArgumentProvider { jpackageArgs("app-image", output.get().asFile) })
}

// ---------------------------------------------------------------------------
// Archivio AOT di JDK 25: uno strumento di misura, solo per l'app-image
// di questa cartella. Una corsa di addestramento, dall'avvio alla prima
// finestra disegnata, scrive l'archivio accanto ai jar e il launcher lo usa da
// lì, al posto dell'archivio CDS dinamico. Gli installer e l'archivio
// portatile non lo portano: la JVM confronta l'ora di modifica di ogni jar, e
// jpackage e lo zip la cambiano. Dopo questo task
// l'app-image non è più quella dei pacchetti: jpackageImage la rifà. Su Linux
// la corsa vuole un display.
// ---------------------------------------------------------------------------
val imageRoot = packageDir.map {
    it.dir("image").file(if (OperatingSystem.current().isMacOsX) "deer-client.app" else "deer-client").asFile
}

/** La cartella dei jar e del file .cfg del launcher dentro l'app-image. */
fun imageAppDir(root: File): File = when {
    OperatingSystem.current().isMacOsX -> root.resolve("Contents/app")
    OperatingSystem.current().isWindows -> root.resolve("app")
    else -> root.resolve("lib/app")
}

fun imageLauncher(root: File): File = when {
    OperatingSystem.current().isMacOsX -> root.resolve("Contents/MacOS/deer-client")
    OperatingSystem.current().isWindows -> root.resolve("deer-client.exe")
    else -> root.resolve("bin/deer-client")
}

/** Lancia l'app-image con opzioni JVM in più; restituisce il codice d'uscita. */
fun runImage(
    root: File, home: File, jvmOptions: String, log: File,
    env: Map<String, String> = emptyMap(), args: List<String> = emptyList(),
): Int {
    val inherited = System.getenv("JAVA_TOOL_OPTIONS").orEmpty()
    val process = ProcessBuilder(listOf(imageLauncher(root).absolutePath) + args)
        .redirectErrorStream(true)
        .redirectOutput(log)
        .apply {
            environment()["JAVA_TOOL_OPTIONS"] = "$inherited -Ddeerclient.aot.addestramento=true $jvmOptions".trim()
            environment()["DEER_CLIENT_HOME"] = home.absolutePath
            environment().putAll(env)
        }
        .start()
    check(process.waitFor(5, TimeUnit.MINUTES)) { "L'app-image non è uscita da sola: vedi $log" }
    return process.exitValue()
}

val aotCache = tasks.register("aotCache") {
    group = "distribution"
    description = "Misura: addestra l'archivio AOT dell'app-image e lo fa usare al suo launcher al posto del CDS dinamico."
    dependsOn(jpackageImage)
    val work = layout.buildDirectory.dir("aot")
    doLast {
        val root = imageRoot.get()
        val appDir = imageAppDir(root)
        val archive = appDir.resolve("deer-client.aot")
        val dir = work.get().asFile
        delete(dir)
        dir.mkdirs()
        val home = dir.resolve("home").apply { mkdirs() }
        // L'archivio AOT prende il posto di quello CDS dinamico dei pacchetti: la JVM rifiuta
        // -XX:AOTCacheOutput e -XX:AOTCache insieme a -Xshare e -XX:SharedArchiveFile.
        val cfg = appDir.resolve("deer-client.cfg")
        val cds = cdsOptions(cdsArchivePath).map { "java-options=$it" }.toSet()
        val lines = cfg.readLines().filterNot { it in cds }.toMutableList()
        val at = lines.indexOf("[JavaOptions]")
        check(at >= 0) { "Nessuna sezione [JavaOptions] in $cfg" }
        fun writeCfg() = cfg.writeText(lines.joinToString(System.lineSeparator(), postfix = System.lineSeparator()))
        writeCfg()
        val training = dir.resolve("addestramento.log")
        val code = runImage(root, home, "-XX:AOTCacheOutput=${archive.absolutePath}", training)
        check(code == 0 && archive.isFile) { "Addestramento AOT fallito (uscita $code): vedi $training" }
        // Il launcher legge le opzioni dal suo .cfg: $APPDIR è la cartella dei jar, dovunque
        // l'app sia installata. -Xlog:aot=off: un archivio che non vale più non stampa errori.
        lines.addAll(at + 1, listOf("java-options=-XX:AOTCache=\$APPDIR/deer-client.aot",
            "java-options=-Xlog:aot=off"))
        writeCfg()
        // La prova: il launcher apre l'archivio. Il log su file resta acceso anche con aot=off.
        val check = dir.resolve("verifica.log")
        val aotLog = dir.resolve("aot.log")
        val again = runImage(root, home, "-Xlog:aot=info:file=${aotLog.absolutePath}", check)
        val text = if (aotLog.isFile) aotLog.readText() else ""
        check(again == 0 && "Opened AOT cache" in text && "[error" !in text) {
            "Il launcher non usa l'archivio AOT: vedi $aotLog e $check"
        }
        logger.lifecycle("Archivio AOT: ${archive.length() / (1024 * 1024)} MB, usato dal launcher")
    }
}

// La prova dell'archivio CDS dinamico sull'app-image vera, con il launcher e il
// .cfg dei pacchetti. Cinque avvii fino alla prima finestra, con la
// cartella dell'utente in build/cds: il primo scrive l'archivio, il secondo lo
// usa; poi un jar cambia ora, come in un aggiornamento: il terzo toglie
// l'archivio vecchio, il quarto scrive quello nuovo, il quinto lo usa. Poi
// l'archivio scritto dalla CLI: senza archivio la CLI lo scrive, la finestra
// dopo lo toglie, quella dopo ancora scrive il suo, e la CLI lo usa e lo
// tiene. Nessun avvio stampa righe della JVM sull'archivio. Su Linux serve un
// display (in CI: Xvfb).
val cdsCheck = tasks.register("cdsCheck") {
    group = "verification"
    description = "Prova che l'app-image scriva, usi e rifaccia da sola l'archivio CDS dinamico dell'avvio."
    dependsOn(jpackageImage)
    val work = layout.buildDirectory.dir("cds")
    doLast {
        val root = imageRoot.get()
        val dir = work.get().asFile
        delete(dir)
        val appHome = dir.resolve("app").apply { mkdirs() }
        val userHome = dir.resolve("home").apply { mkdirs() }
        // Le variabili che il .cfg del launcher espande nel percorso dell'archivio.
        val env = mapOf("HOME" to userHome.absolutePath, "LOCALAPPDATA" to userHome.absolutePath)
        val archive = File(cdsArchivePath.replace("\$HOME", userHome.absolutePath)
            .replace("\$LOCALAPPDATA", userHome.absolutePath))
        val cfg = imageAppDir(root).resolve("deer-client.cfg").readLines()
        check(cdsOptions(cdsArchivePath).all { "java-options=$it" in cfg }) {
            "Il .cfg del launcher non porta le opzioni dell'archivio CDS dinamico"
        }
        // L'avvio che scrive l'archivio trova presto i jar più usati solo se il manifesto li nomina giusti.
        val ahead = JarFile(imageAppDir(root).resolve(tasks.jar.get().archiveFileName.get())).use {
            it.manifest.mainAttributes.getValue("Class-Path").orEmpty().split(" ")
        }
        check(ahead.size == startupJars.size && ahead.all { imageAppDir(root).resolve(it).isFile }) {
            "Il Class-Path del jar dell'app nomina jar che nell'app-image non ci sono: $ahead"
        }

        fun start(name: String, args: List<String> = emptyList()): String {
            val out = dir.resolve("$name.out")
            val log = dir.resolve("$name.log")
            // Sullo standard output il log della JVM resta spento; quello su file serve alla prova.
            val code = runImage(root, appHome, "-Xlog:cds*=info:file=${log.absolutePath}", out, env, args)
            check(code == 0) { "Avvio «$name» uscito con $code: vedi $out" }
            val noise = out.readLines().filter { "[cds" in it || "[aot" in it || "shared archive" in it.lowercase() }
            check(noise.isEmpty()) { "Avvio «$name»: la JVM ha scritto dell'archivio sullo standard output: $noise" }
            // Su Windows il percorso nel .cfg mescola le due barre, e la JVM lo scrive così com'è.
            return log.readText().replace('\\', '/')
        }
        val logged = archive.absolutePath.replace('\\', '/')
        // «Usa»: lo apre e nessun controllo lo scarta (un archivio per altri jar viene aperto e poi scartato).
        fun uses(log: String) = "Opened shared archive file $logged" in log &&
            "Mapped dynamic region" in log && "shared class paths mismatch" !in log
        fun writes(log: String) = "Dumping shared data to file: $logged" in log

        val first = start("1-primo")
        check(archive.isFile && writes(first) && !uses(first)) { "Il primo avvio non ha scritto $archive" }
        val second = start("2-secondo")
        check(uses(second) && !writes(second) && "[error" !in second) {
            "Il secondo avvio non usa l'archivio, o lo usa con errori: vedi $dir/2-secondo.log"
        }

        // Un aggiornamento dell'app: un jar con un'altra ora di modifica.
        val jar = imageAppDir(root).resolve(tasks.jar.get().archiveFileName.get())
        val modified = jar.lastModified()
        try {
            check(jar.setLastModified(modified + 60_000)) { "Impossibile cambiare l'ora di $jar" }
            val third = start("3-jar-cambiato")
            check(!uses(third) && !archive.exists()) { "L'archivio vecchio è rimasto: vedi $dir/3-jar-cambiato.log" }
            val fourth = start("4-rifatto")
            check(archive.isFile && writes(fourth)) { "L'archivio non è stato rifatto: vedi $dir/4-rifatto.log" }
            val fifth = start("5-usato")
            check(uses(fifth) && !writes(fifth)) { "L'archivio rifatto non è usato: vedi $dir/5-usato.log" }
        } finally {
            jar.setLastModified(modified)
        }
        // L'archivio della finestra non serve più: si ricomincia dalla CLI.
        val windowSize = archive.length()
        check(archive.delete()) { "Impossibile togliere $archive" }
        val cli = listOf("--cli", "list", "connections")
        val sixth = start("6-cli-scrive", cli)
        check(archive.isFile && writes(sixth)) { "La CLI non ha scritto l'archivio: vedi $dir/6-cli-scrive.log" }
        val cliSize = archive.length()
        start("7-finestra-toglie")
        check(!archive.exists()) { "La finestra ha tenuto l'archivio della CLI: vedi $dir/7-finestra-toglie.log" }
        val eighth = start("8-finestra-scrive")
        check(archive.isFile && writes(eighth)) { "La finestra non ha scritto il suo archivio: vedi $dir/8-finestra-scrive.log" }
        val ninth = start("9-cli-usa", cli)
        check(uses(ninth) && !writes(ninth) && archive.isFile) {
            "La CLI non usa l'archivio della finestra, o lo toglie: vedi $dir/9-cli-usa.log"
        }
        logger.lifecycle("Archivio CDS dinamico: ${windowSize / (1024 * 1024)} MB, scritto, usato e rifatto dal launcher; " +
            "quello della CLI (${cliSize / (1024 * 1024)} MB) lasciato alla finestra")
    }
}

val jpackageInstaller = tasks.register<Exec>("jpackageInstaller") {
    group = "distribution"
    description = "Crea l'installer nativo: -PinstallerType=dmg|pkg|msi|exe|deb|rpm."
    dependsOn(packageInput, jlinkRuntime)
    val type = providers.gradleProperty("installerType").orElse(
        when {
            OperatingSystem.current().isMacOsX -> "dmg"
            OperatingSystem.current().isWindows -> "msi"
            else -> "deb"
        }
    )
    // jpackage scrive in una cartella vuota. Solo il pacchetto appena prodotto va nella cartella finale,
    // con la versione vera, il sistema e l'architettura nel nome.
    val staging = temporaryDir.resolve("installer")
    val installerDir = packageDir.map { it.dir("installer").asFile }
    val finalName = type.map { "deer-client-$appVersion-$osName-$archName.$it" }
    executable = jdkHome.get() + "/bin/jpackage"
    argumentProviders.add(CommandLineArgumentProvider { jpackageArgs(type.get(), staging) })
    doFirst {
        delete(staging)
        Files.createDirectories(staging.toPath())
    }
    doLast {
        val extension = type.get()
        val packages = staging.listFiles { file -> file.isFile && file.extension == extension }.orEmpty()
        check(packages.size == 1) {
            "Atteso un installer .$extension da jpackage, trovati: ${packages.joinToString { it.name }}"
        }
        val target = installerDir.get().resolve(finalName.get()).toPath()
        Files.createDirectories(target.parent)
        Files.move(packages.single().toPath(), target, StandardCopyOption.REPLACE_EXISTING)
    }
}

val portableArchive = tasks.register<Zip>("portableArchive") {
    group = "distribution"
    description = "Archivio portatile dell'app-image, con la cartella deer-client-portable già creata."
    dependsOn(jpackageImage)
    archiveFileName = "deer-client-$appVersion-$osName-$archName-portable.zip"
    // Gradle 9 normalizza i permessi degli archivi a 644: l'eseguibile e il
    // runtime Java devono restare eseguibili.
    useFileSystemPermissions()
    destinationDirectory = packageDir.map { it.dir("portable") }
    from(packageDir.map { it.dir("image") }) {
        // L'archivio CDS dell'avvio resta nella cartella portatile, non in quella dell'utente.
        filesMatching("**/deer-client.cfg") {
            filter { line: String -> line.replace(cdsArchivePath, cdsPortablePath) }
        }
    }
    // La cartella portatile vuota accanto all'eseguibile attiva la modalità portatile (DirectoryResolver).
    from(layout.projectDirectory.dir("src/portable"))
}

// La regola del thread JavaFX: un agente Java che segnala le operazioni
// sui file del JDK. Solo per i test e per uiSmoke: non entra nei pacchetti.
val fileRuleAgent = tasks.register<Jar>("fileRuleAgent") {
    description = "L'agente Java della regola sui file, per le prove."
    from(sourceSets.test.get().output.classesDirs) {
        include("deer/client/app/filerule/FileRuleAgent*.class", "deer/client/app/filerule/FileHook*.class")
    }
    archiveFileName = "file-rule-agent.jar"
    destinationDirectory = layout.buildDirectory.dir("file-rule-agent")
    manifest {
        attributes("Premain-Class" to "deer.client.app.filerule.FileRuleAgent", "Can-Retransform-Classes" to "true",
            // Le classi di java.base chiamano FileHook: deve stare nel class path di avvio.
            "Boot-Class-Path" to "file-rule-agent.jar")
    }
}
val fileRuleAgentOption = fileRuleAgent.flatMap { it.archiveFile }.map { "-javaagent:${it.asFile.absolutePath}" }

tasks.test {
    inputs.files(fileRuleAgent).withPropertyName("fileRuleAgent").withNormalizer(ClasspathNormalizer::class)
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf(fileRuleAgentOption.get()) })
}

// Prova di fumo dell'interfaccia vera (UiSmoke): finestra, query, screenshot,
// sessione salvata e ripristinata. Serve un display; la CI la lancia sotto Xvfb su Linux.
val smokeMainClass = "deer.client.app.UiSmokeMain"
val smokeJvmArgs = listOf("--enable-native-access=ALL-UNNAMED", "-Dfile.encoding=UTF-8") + memoryOptions
tasks.register<JavaExec>("uiSmoke") {
    group = "verification"
    description = "Apre la finestra vera, esegue una query e salva uno screenshot"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = smokeMainClass
    jvmArgs(smokeJvmArgs)
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
    providers.gradleProperty("smokeArgs").orNull?.let { args(it.split(" ")) }
    systemProperty("smoke.png", providers.gradleProperty("smokePng")
        .orElse(layout.buildDirectory.file("ui-smoke.png").map { it.asFile.absolutePath }).get())
    // Il giro guidato (-PsmokeArgs=tour) registra i fotogrammi del video in questa cartella.
    providers.gradleProperty("tourFrames").orNull?.let { systemProperty("tour.frames", it) }
    // Le immagini del README sono in inglese: anche i testi di JavaFX (Annulla, i numeri dei grafici).
    if (providers.gradleProperty("smokeArgs").orNull?.startsWith("tour") == true) {
        jvmArgs("-Duser.language=en", "-Duser.country=US")
    }
    // La sessione lunga legge la memoria nativa della JVM per categoria,
    // come `jcmd <pid> VM.native_memory summary`: il tracciamento va acceso all'avvio.
    if (providers.gradleProperty("smokeArgs").orNull?.startsWith("sessione-lunga") == true) {
        jvmArgs("-XX:NativeMemoryTracking=summary")
    }
    // La regola del thread JavaFX gira nei modi elencati qui sotto, non nelle misure:
    // -PfileRule=off la spegne, -PfileRule=on la accende in un altro modo.
    val smokeMode = providers.gradleProperty("smokeArgs").orNull?.substringBefore(" ") ?: "query"
    val fileRule = providers.gradleProperty("fileRule").orNull?.let { it == "on" }
        ?: (smokeMode in setOf("query", "restore", "bottoni", "salvataggi", "cambio-workspace",
            "attesa-completamento", "griglia", "sessione-lunga",
            "spazi-fermi", "finestre-ferme", "export-fermi", "assistente-fermo",
            "transazione-scheda", "chiusura", "connessione-in-uso", "riapertura", "finestre-sql",
            "simulazione-interna"))
    if (fileRule) {
        dependsOn(fileRuleAgent)
        val seen = layout.buildDirectory.dir("file-rule").map { it.asFile.absolutePath }
        // Le voci viste valgono per una corsa: la JVM della prova, e quelle che lancia, aggiungono a un file nuovo.
        val seenFile = layout.buildDirectory.file("file-rule/$smokeMode.txt")
        doFirst { seenFile.get().asFile.delete() }
        jvmArgumentProviders.add(CommandLineArgumentProvider {
            listOf(fileRuleAgentOption.get(), "-Ddeerclient.filerule=$smokeMode",
                "-Ddeerclient.filerule.seen=${seen.get()}")
        })
    }
}

// Il giro rapido condivide la preparazione e il display, ma conserva una JVM
// per scenario. Un errore nello script fa fallire il task e quindi il lotto.
tasks.register<Exec>("uiSmokeBatch") {
    group = "verification"
    description = "Prova la finestra e gli scenari selezionati dalla CI su Linux."
    val smokeClasspath = sourceSets.test.get().runtimeClasspath
    val smokeOutput = layout.buildDirectory
    dependsOn(fileRuleAgent, smokeClasspath)
    executable = "xvfb-run"
    args("-a", "bash", rootProject.layout.projectDirectory.file("scripts/finestre-rapide.sh").asFile.absolutePath)
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(smokeOutput.get().asFile.absolutePath, smokeMainClass, jdkHome.get() + "/bin/java",
            "-cp", smokeClasspath.asPath, fileRuleAgentOption.get()) + smokeJvmArgs
    })
}

// Banco di prova senza finestra (HeadlessBenchmark): export e import CSV,
// completamento su uno schema grande. Non fa parte di `build`. Ogni misura
// esce su una riga BENCH.
tasks.register<JavaExec>("bench") {
    group = "verification"
    description = "Misura export e import CSV e completamento: -PbenchArgs=\"--dir D --csv-mb 1024 --tables 5000 --runs 3\""
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "deer.client.app.transfer.HeadlessBenchmark"
    jvmArgs("--enable-native-access=ALL-UNNAMED", "-Dfile.encoding=UTF-8", "-Xmx2g")
    jvmArgs(memoryOptions)
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
    providers.gradleProperty("benchArgs").orNull?.let { args(it.trim().split(Regex("\\s+"))) }
}

// Regressione visiva: fotografa finestra principale, editor con risultati,
// preferenze e finestra della connessione nei due temi e le confronta con
// src/test/resources/visual (tolleranza per pixel, immagine delle differenze
// in build/visual). Non fa parte di `build`: serve un display e una cartella
// di prova in DEER_CLIENT_HOME (scripts/smoke-home.py).
fun visualTask(name: String, update: Boolean, text: String) = tasks.register<JavaExec>(name) {
    group = "verification"
    description = text
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "deer.client.app.UiSmokeMain"
    args("visual")
    jvmArgs("--enable-native-access=ALL-UNNAMED", "-Dfile.encoding=UTF-8")
    jvmArgs(memoryOptions)
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
    systemProperty("visual.ref", layout.projectDirectory.dir("src/test/resources/visual").asFile.absolutePath)
    systemProperty("visual.out", layout.buildDirectory.dir("visual").get().asFile.absolutePath)
    systemProperty("visual.update", update.toString())
    systemProperty("smoke.png", layout.buildDirectory.file("visual/smoke.png").get().asFile.absolutePath)
}
visualTask("visualCheck", false, "Confronta le schermate dell'interfaccia con quelle di riferimento")
visualTask("visualUpdate", true, "Rifà le schermate di riferimento della regressione visiva")
