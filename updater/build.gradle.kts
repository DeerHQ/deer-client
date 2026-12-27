plugins { id("deer.java-conventions") }

description = "Aggiornamenti firmati: manifesto Ed25519, download verificato, installazione su richiesta."

dependencies {
    api(project(":core"))
    api(project(":platform:platform-api"))
}

// ---------------------------------------------------------------------------
// Configurazione degli aggiornamenti, scritta nelle risorse al momento della
// build. Senza -PupdateFeed e -PupdatePublicKey resta vuota: l'app dice
// «aggiornamenti non configurati in questa build» e non usa la rete.
// La chiave privata non passa mai di qui: serve solo a signUpdateManifest.
// ---------------------------------------------------------------------------
val updateFeed: Provider<String> = providers.gradleProperty("updateFeed").orElse("")
val updatePublicKeyFile: Provider<File> = providers.gradleProperty("updatePublicKey")
    .map { rootDir.resolve(it) }
val appVersionForUpdates = project.version.toString()
val generatedUpdateConfig = layout.buildDirectory.dir("generated/update-config")

val generateUpdateConfig = tasks.register("generateUpdateConfig") {
    description = "Scrive feed, chiave pubblica e versione degli aggiornamenti nelle risorse."
    inputs.property("feed", updateFeed)
    inputs.property("version", appVersionForUpdates)
    inputs.files(updatePublicKeyFile).withPropertyName("publicKey").optional()
    outputs.dir(generatedUpdateConfig)
    val keyFile = updatePublicKeyFile.orNull
    doLast {
        val feed = updateFeed.get().trim()
        if (feed.isNotEmpty() && (!feed.startsWith("https://") || feed.any { it.isWhitespace() })) {
            throw GradleException("updateFeed deve essere un indirizzo https:// senza spazi: $feed")
        }
        val key = if (keyFile == null) "" else {
            if (!keyFile.isFile) throw GradleException("updatePublicKey: il file non esiste: $keyFile")
            keyFile.readText().lines().filter { !it.startsWith("-----") }.joinToString("").filter { !it.isWhitespace() }
        }
        if (key.any { !(it.isLetterOrDigit() || it == '+' || it == '/' || it == '=') }) {
            throw GradleException("updatePublicKey: la chiave deve essere in PEM o in base64")
        }
        val dir = generatedUpdateConfig.get().dir("deer/client/updater").asFile
        dir.mkdirs()
        dir.resolve("update.properties").writeText(
            "# Generato da generateUpdateConfig: non modificare.\n" +
                "feed=$feed\npublicKey=$key\nversion=$appVersionForUpdates\n", Charsets.UTF_8)
    }
}

// Il test delle risorse deve sapere con quale configurazione è stata fatta la build.
tasks.test {
    systemProperty("deer.client.updateConfigured",
        (updateFeed.get().isNotBlank() && updatePublicKeyFile.isPresent).toString())
}

sourceSets.main {
    resources.srcDir(files(generatedUpdateConfig).builtBy(generateUpdateConfig))
}

// Firma un manifesto per il proprietario del progetto:
//   ./gradlew :updater:signUpdateManifest -Pmanifest=percorso/manifest.json -PupdatePrivateKey=percorso/chiave.pem
// oppure la chiave nella variabile DEER_CLIENT_UPDATE_KEY (PEM o base64 PKCS#8).
tasks.register<JavaExec>("signUpdateManifest") {
    group = "distribution"
    description = "Firma un manifesto degli aggiornamenti con Ed25519: scrive manifest.json.sig accanto."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass = "deer.client.updater.ManifestSigner"
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
    val manifest = providers.gradleProperty("manifest")
    val privateKey = providers.gradleProperty("updatePrivateKey")
    val publicKey = updatePublicKeyFile
    val root = rootDir
    argumentProviders.add(CommandLineArgumentProvider {
        val args = mutableListOf(root.resolve(manifest.orNull
            ?: throw GradleException("Indica il manifesto con -Pmanifest=percorso")).absolutePath)
        privateKey.orNull?.let { args += listOf("--key", root.resolve(it).absolutePath) }
        publicKey.orNull?.let { args += listOf("--verify-with", it.absolutePath) }
        args
    })
}
