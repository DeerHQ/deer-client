plugins { id("deer.java-conventions") }

description = "Contratti tra l'applicazione e i database: plugin dei driver, metadati, risultati."

dependencies {
    api(project(":core"))
    api(project(":sql-parser"))
}
