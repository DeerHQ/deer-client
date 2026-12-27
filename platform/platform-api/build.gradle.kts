plugins { id("deer.java-conventions") }

description = "Interfacce del Platform Abstraction Layer: nessuna dipendenza da un sistema operativo."

dependencies {
    api(project(":core"))
}
