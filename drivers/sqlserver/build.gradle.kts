plugins { id("deer.java-conventions") }

description = "Plugin Microsoft SQL Server: il driver mssql-jdbc (MIT) si scarica su richiesta."

dependencies {
    api(project(":database-api"))
}
