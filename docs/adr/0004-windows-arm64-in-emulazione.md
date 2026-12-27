# 0004. Windows ARM64 con la build x64 in emulazione

## Contesto

OpenJFX 25 su Maven Central pubblica jar nativi per `linux`,
`linux-aarch64`, `mac`, `mac-aarch64` e `win`, ma non per Windows ARM64.

## Decisione

Su Windows ARM64 si usa il pacchetto x64, che Windows esegue in emulazione.

## Conseguenze

Prestazioni più basse su Windows ARM64. Si rivede quando OpenJFX pubblicherà
una build nativa, o se si sceglierà una distribuzione di JavaFX che la
offre.
