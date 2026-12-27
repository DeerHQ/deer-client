plugins { id("deer.java-conventions") }

description = "Parti del Platform Abstraction Layer comuni a tutti i sistemi: cartelle, scelta degli adapter."

dependencies {
    api(project(":platform:platform-api"))
}
