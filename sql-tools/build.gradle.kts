plugins { id("deer.java-conventions") }

description = "Strumenti sul testo SQL: formattazione, autocompletamento, parametri."

dependencies {
    // I motivi degli errori come dato, per chi li dice in un'altra lingua.
    implementation(project(":core"))
    api(project(":sql-parser"))
}
