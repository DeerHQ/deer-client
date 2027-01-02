plugins { id("deer.java-conventions") }

description = "Profili di connessione su disco e password nell'archivio del sistema."

dependencies {
    api(project(":platform:platform-api"))
    api(project(":database-api"))
}

dependencies {
    testImplementation(project(":platform:platform-common"))
}
