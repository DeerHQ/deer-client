plugins { id("deer.java-conventions") }

description = "Assistente AI dell'editor SQL: provider HTTP, prompt con i metadati scelti dall'utente, lettura delle risposte, server MCP locale."

dependencies {
    api(project(":core"))
    // La classificazione delle istruzioni, per il server MCP che accetta solo letture.
    implementation(project(":sql-parser"))
}
