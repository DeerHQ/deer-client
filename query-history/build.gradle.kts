plugins { id("deer.java-conventions") }

description = "Cronologia delle query in un database SQLite locale."

dependencies {
    api(project(":core"))
    implementation(libs.sqlite.jdbc)
}
