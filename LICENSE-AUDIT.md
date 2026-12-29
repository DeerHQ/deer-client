# Audit delle licenze

Licenze lette dai metadati Maven con lo SBOM CycloneDX
(`./gradlew :app-desktop:cyclonedxDirectBom`), il 2026-12-12. Lo SBOM è la
fonte: questa pagina lo riassume e dice che cosa comporta.

## Nel pacchetto distribuito

| Componente | Versione | Licenza | Che cosa comporta |
| --- | --- | --- | --- |
| OpenJDK (runtime jlink) | 25.0.5 | GPL-2.0 con Classpath Exception | Ridistribuibile; avvisi e testo della licenza nel runtime (`legal/`). |
| OpenJFX: base, graphics, controls | 25.0.5 | GPL-2.0 con Classpath Exception | Come sopra: si può collegare codice con qualunque licenza. |
| RichTextFX | 0.11.7 | BSD-2-Clause, o GPL-2.0 con Classpath Exception | Si usa sotto BSD-2-Clause. |
| Flowless, UndoFX, WellBehavedFX, ReactFX | 0.7.4, 2.1.1, 0.3.3, 2.0-M5 | BSD-2-Clause | Avviso di copyright. |
| Jackson (databind, core, annotations, jsr310, toml) | 2.23.0 | Apache-2.0 | Avviso e NOTICE. |
| sqlite-jdbc | 3.55.0.0 | Apache-2.0 (SQLite è di pubblico dominio) | Avviso e NOTICE. |
| PostgreSQL JDBC | 42.7.15 | BSD-2-Clause | Avviso di copyright. |
| checker-qual (da pgjdbc) | 3.55.1 | MIT | Avviso di copyright. |
| JNA | 5.19.1 | LGPL-2.1-or-later o Apache-2.0 | Si usa sotto Apache-2.0. |
| H2 Database Engine | 2.5.252 | MPL-2.0 o EPL-1.0 | Si usa sotto MPL-2.0, non modificato: avviso e indicazione dei sorgenti. |
| Noto Emoji (carattere) | 3.002 | OFL-1.1 | Avviso e testo della licenza; non si vende da solo. File non modificato da google/fonts, nel jar di `platform-linux`. |
| SLF4J API | 2.0.20 | MIT | Avviso di copyright. |
| Apache MINA SSHD (sshd-core, sshd-common) | 2.20.1 | Apache-2.0 | Avviso e NOTICE. Serve al tunnel SSH delle connessioni. |
| jcl-over-slf4j (da MINA SSHD) | 1.7.36 | Apache-2.0 | Avviso. |
| PF4J | 3.16.1 | Apache-2.0 | Avviso. Carica i plugin esterni firmati (ADR 0008). |
| java-semver (da PF4J) | 0.10.2 | MIT | Avviso di copyright. Controlla `Plugin-Requires`. |
| Logback classic e core | 1.6.8 | EPL-2.0 o LGPL-2.1-only | Si usa sotto EPL-2.0; il codice di Logback non è modificato. |
| ANTLR 4 runtime (`antlr4-runtime`) | 4.13.2 | BSD-3-Clause | Avviso di copyright e clausola di non approvazione. Esegue le grammatiche SQL dei dialetti (ADR 0005). |
| MongoDB Java Driver: `mongodb-driver-sync`, `mongodb-driver-core`, `bson`, `bson-record-codec` | 5.17.0 | Apache-2.0 | Avviso. Serve al driver MongoDB (ADR 0026). |
| Jedis | 8.1.0 | MIT | Avviso di copyright. Serve al driver Redis (ADR 0026). |
| redis-authx-core (da Jedis) | 0.2.0 | MIT | Avviso di copyright. |
| Apache Commons Pool 2 (da Jedis) | 2.13.1 | Apache-2.0 | Avviso e NOTICE. |
| Gson (da Jedis) | 2.15.0 | Apache-2.0 | Avviso. |
| Error Prone annotations (da Gson) | 2.50.0 | Apache-2.0 | Avviso. Solo annotazioni. |
| Apache PDFBox: `pdfbox`, `fontbox`, `pdfbox-io` | 3.0.8 | Apache-2.0 (dentro: Liberation Sans, OFL-1.1; parti di TwelveMonkeys ImageIO, BSD-3-Clause) | Avviso e NOTICE. Disegna i PDF nel pannello «Valore» (ADR 0033). commons-logging è escluso: vale jcl-over-slf4j. Letto dallo SBOM il 2026-12-24. |
| JSON in Java `org.json:json` (da Jedis) | 20260814 | Dominio pubblico (dal POM) | Nessun obbligo; citato per completezza. |

## Non distribuito

| Componente | Licenza | Come arriva |
| --- | --- | --- |
| Oracle JDBC `ojdbc17` 23.26.4.0.0 | Oracle Free Use Terms and Conditions (FUTC) | Scaricato da Maven Central sul computer dell'utente, dopo che lo ha accettato; verificato con SHA-256. Non è nel repository né nei pacchetti. |
| MySQL Connector/J `mysql-connector-j` 26.10.0 | GPL-2.0 con Universal FOSS Exception 1.0 | Scaricato da Maven Central dopo il consenso; verificato con SHA-256. Non si distribuisce: la licenza GPL non deve toccare il pacchetto. |
| MariaDB Connector/J 3.5.11 | LGPL-2.1-or-later | Scaricato dopo il consenso; verificato con SHA-256. |
| Microsoft JDBC Driver for SQL Server `mssql-jdbc` 13.6.3.jre11 | MIT | Scaricato dopo il consenso; verificato con SHA-256. Si potrebbe includere: resta fuori per tenere il pacchetto leggero. |
| DuckDB JDBC `duckdb_jdbc` 2.0.1.0 | MIT | Scaricato dopo il consenso; verificato con SHA-256. Fuori dal pacchetto perché pesa circa 80 MB (librerie native di ogni piattaforma). Nei test si usa da Maven Central. |
| ClickHouse JDBC `clickhouse-jdbc` 0.11.3, classificatore `all` | Apache-2.0 (dentro: dipendenze Apache-2.0, MIT, BSD-2-Clause) | Scaricato dopo il consenso; verificato con SHA-256. Si usa il jar `all`, che contiene le sue dipendenze, perché la libreria dei driver carica un jar solo. |
| Trino JDBC `trino-jdbc` 484 | Apache-2.0 | Scaricato dopo il consenso; verificato con SHA-256. |
| Snowflake JDBC `snowflake-jdbc` 4.4.2 | Apache-2.0 | Scaricato dopo il consenso; verificato con SHA-256. Fuori dal pacchetto perché pesa circa 95 MB. |
| CockroachDB | — | Nessun driver in più: usa il driver PostgreSQL già incluso. |
| JUnit 6.1.3, opentest4j, apiguardian, jspecify | EPL-2.0, Apache-2.0 | Solo per i test. |
| Gradle, plugin CycloneDX | Apache-2.0 | Solo per la build. |
| Strumento ANTLR 4 (`antlr4`) 4.13.2 e le sue dipendenze | BSD-3-Clause (lo strumento); le dipendenze ST4 4.3.4 e antlr-runtime 3.5.3 (BSD), org.abego.treelayout 1.0.3 (BSD-3-Clause), ICU4J 72.1 (Unicode License) | Solo per la build: genera il codice delle grammatiche con il plugin `antlr` di Gradle; non entra nel pacchetto. |

## Conclusioni

- Nessuna dipendenza impone una licenza copyleft forte al codice di
  Deer Client. Le componenti GPL hanno la Classpath Exception; quelle LGPL o EPL
  hanno un'alternativa permissiva o restano non modificate.
- Deer Client è sotto Apache-2.0 ([ADR 0034](docs/adr/0034-licenza-apache-2-0.md)),
  compatibile con le dipendenze elencate qui.
- Ogni componente del pacchetto porta il testo della sua licenza: nel suo jar o, se
  il jar non lo ha, nella cartella `legal` del pacchetto. I testi vengono dai
  repository ufficiali, alla versione usata: fonti e versioni sono in
  `app-desktop/src/packaging/licenses/components.properties`, e
  `LicenzeNeiPacchettiTest` fallisce se ne manca uno.
- I driver commerciali non si distribuiscono senza autorizzazione: per questo
  quello Oracle si scarica col consenso.
