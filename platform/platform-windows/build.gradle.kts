plugins { id("deer.java-conventions") }

description = "Adapter del Platform Abstraction Layer per windows."

dependencies {
    api(project(":platform:platform-common"))
    implementation(libs.jna)
}
