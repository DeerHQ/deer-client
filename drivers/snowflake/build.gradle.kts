plugins { id("deer.java-conventions") }

description = "Plugin Snowflake: il driver JDBC (Apache-2.0, circa 95 MB) si scarica su richiesta."

dependencies {
    api(project(":database-api"))
}
