# 0001. Java 25 e JavaFX 25, sul class path

## Contesto

Serve un'unica codebase per Windows, macOS e Linux, x64 e ARM64, con
un'interfaccia nativa e un runtime incluso nel pacchetto.

## Decisione

- Java 25 (LTS) e JavaFX 25, build con Gradle e Kotlin DSL.
- L'applicazione gira **sul class path**, non come moduli JPMS. jlink crea
  un runtime con i moduli del JDK che servono; i jar dell'app e di JavaFX
  stanno accanto.
- `Launcher` non estende `Application`: sul class path il launcher di Java
  rifiuta una classe main che estende `Application`.

## Perché non JPMS

Diverse dipendenze (RichTextFX e le sue, driver JDBC, JNA) non hanno
descrittori di modulo completi o usano la riflessione su package non
esportati. Il class path toglie questo attrito; JavaFX avvisa
«Unsupported JavaFX configuration» all'avvio, senza effetti pratici.

## Conseguenze

Si potrà passare a JPMS quando le dipendenze lo permettono, per un runtime
più piccolo. Il plugin Gradle di OpenJFX non serve: i jar di JavaFX si
scelgono per piattaforma nel build di `app-desktop`.
