plugins { id("deer.java-conventions") }

description = "Gestore dei driver JDBC: driver inclusi, download verificati, class loader isolati."

dependencies {
    api(project(":database-api"))
}
