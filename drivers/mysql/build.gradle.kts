plugins { id("deer.java-conventions") }

description = "Plugin MySQL e MariaDB: i driver (GPLv2 con eccezione FOSS, LGPL-2.1) si scaricano su richiesta."

dependencies {
    api(project(":database-api"))
}
