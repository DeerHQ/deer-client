plugins { id("deer.java-conventions") }

description = "Tipi condivisi da tutti i moduli: profili, ambienti, processi, file JSON."

dependencies {
    api(libs.jackson.databind)
    implementation(libs.jackson.jsr310)
    api(libs.slf4j.api)
}
