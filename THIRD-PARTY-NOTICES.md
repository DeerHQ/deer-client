# Avvisi di terze parti

Deer Client include i componenti seguenti. Ognuno resta sotto la sua
licenza. Il testo completo è nel jar del componente (`META-INF/`) oppure, dove qui
sotto è scritto, in una cartella dentro `legal`, accanto ai jar dell'applicazione.
Per il runtime Java è nella cartella `legal` del runtime.

- **OpenJDK 25** e **OpenJFX 25**: GNU General Public License, versione 2,
  con Classpath Exception. https://openjdk.org, https://openjfx.io
  Testi di OpenJFX, con gli avvisi delle librerie che contiene (jpeg, Mesa,
  PipeWire): `legal/openjfx`. Sorgenti: https://github.com/openjdk/jfx25u, versione
  25.0.5+1. Contiene libjpeg, che chiede questa frase: «this software is based in
  part on the work of the Independent JPEG Group».
- **RichTextFX**, **Flowless**, **UndoFX**, **WellBehavedFX**, **ReactFX**:
  BSD 2-Clause License. Copyright (c) Tomas Mikula e i contributori.
  https://github.com/FXMisc, https://github.com/TomasMikula/ReactFX
  Testi: `legal/richtextfx`, `legal/flowless`, `legal/undofx`,
  `legal/wellbehavedfx`, `legal/reactfx`.
- **Jackson**: Apache License 2.0. Copyright FasterXML, LLC.
  https://github.com/FasterXML/jackson
- **SQLite JDBC Driver**: Apache License 2.0. Copyright Taro L. Saito e
  contributori. SQLite è di pubblico dominio. https://github.com/xerial/sqlite-jdbc
- **PostgreSQL JDBC Driver**: BSD 2-Clause License. Copyright (c) 1997,
  PostgreSQL Global Development Group. https://jdbc.postgresql.org
- **Apache MINA SSHD** (sshd-core, sshd-common) 2.20.1: Apache License 2.0.
  Copyright The Apache Software Foundation. Include il suo NOTICE.
- **jcl-over-slf4j** 1.7.36: Apache License 2.0. Copyright QOS.ch.
  Testo: `legal/jcl-over-slf4j`.
- **PF4J** 3.16.1: Apache License 2.0. Copyright Decebal Suiu e i
  contributori di PF4J. https://pf4j.org Testo: `legal/pf4j`.
- **java-semver** 0.10.2 (da PF4J): MIT License. Copyright 2012-2024
  Zafar Khaja. https://github.com/zafarkhaja/jsemver
- **H2 Database Engine**: Mozilla Public License 2.0 (in alternativa
  EPL 1.0); si usa sotto MPL 2.0, non modificato. https://h2database.com
  Testo: `legal/h2`. Sorgenti della versione inclusa, sotto la MPL 2.0:
  https://repo1.maven.org/maven2/com/h2database/h2/2.5.252/h2-2.5.252-sources.jar
- **Checker Framework qualifiers**: MIT License. https://checkerframework.org
- **JNA**: Apache License 2.0 (in alternativa LGPL 2.1). https://github.com/java-native-access/jna
- **SLF4J**: MIT License. Copyright (c) QOS.ch Sarl. https://www.slf4j.org
- **Logback**: Eclipse Public License 2.0 (in alternativa LGPL 2.1).
  Copyright (C) 1999-2026, QOS.ch. Si usa sotto EPL 2.0, non modificato.
  https://logback.qos.ch Testi: `legal/logback`. Sorgenti della versione inclusa,
  sotto la EPL 2.0:
  https://repo1.maven.org/maven2/ch/qos/logback/logback-core/1.6.8/logback-core-1.6.8-sources.jar e
  https://repo1.maven.org/maven2/ch/qos/logback/logback-classic/1.6.8/logback-classic-1.6.8-sources.jar
- **ANTLR 4 runtime** 4.13.2: BSD 3-Clause License. Copyright (c) 2012-2022
  The ANTLR Project. Il nome dei titolari e dei contributori non si usa per
  promuovere prodotti derivati senza permesso scritto. https://www.antlr.org
  Le grammatiche SQL di Deer Client sono opera originale; il codice che lo
  strumento ANTLR genera da esse è nel pacchetto insieme al runtime.
  Testo: `legal/antlr4`.
- **MongoDB Java Driver** 5.17.0 (mongodb-driver-sync, mongodb-driver-core,
  bson, bson-record-codec): Apache License 2.0. Copyright MongoDB, Inc.
  https://github.com/mongodb/mongo-java-driver Testo, con gli avvisi del codice di
  altri che contiene: `legal/mongodb-driver`.
- **Jedis** 8.1.0: MIT License. Copyright (c) 2021-2023, Redis, inc.
  https://github.com/redis/jedis Testo: `legal/jedis`.
- **redis-authx-core** 0.2.0 (da Jedis): MIT License. Copyright (c) 2021-2023,
  Redis, inc. https://github.com/redis/jvm-redis-authx-entraid
  Testo: `legal/redis-authx-core`.
- **Apache Commons Pool** 2.13.1 (da Jedis): Apache License 2.0. Copyright
  The Apache Software Foundation. Include il suo NOTICE.
- **Gson** 2.15.0 (da Jedis): Apache License 2.0. Copyright Google LLC.
  https://github.com/google/gson Testo: `legal/gson`.
- **Error Prone annotations** 2.50.0 (da Gson): Apache License 2.0.
  Copyright Google LLC. https://github.com/google/error-prone
  Testo: `legal/error-prone`.
- **JSON in Java** (`org.json:json`) 20260814 (da Jedis): dominio pubblico,
  come dichiara il suo POM. https://github.com/stleary/JSON-java
  Testo: `legal/json-java`.

- **Apache PDFBox** 3.0.8 (pdfbox, fontbox, pdfbox-io): Apache License 2.0.
  Copyright 2002-2026 The Apache Software Foundation. Include il suo NOTICE:
  Adobe Glyph List e Zapf Dingbats Glyph List (Copyright Adobe Systems
  Incorporated), Bidi Mirroring Glyph Property (Copyright 1991-2015 Unicode,
  Inc.), parti di TwelveMonkeys ImageIO (BSD 3-Clause, Copyright 2008-2016 Harald
  Kuhr) e un profilo ICC CMYK in CC0. Contiene il carattere Liberation Sans:
  SIL Open Font License 1.1, Copyright (c) 2012 Red Hat, Inc.
  https://pdfbox.apache.org

- **Noto Emoji** (carattere, usato su Linux): SIL Open Font License 1.1.
  Copyright 2013 Google LLC. https://github.com/google/fonts/tree/main/ofl/notoemoji
  Testo: `META-INF/licenses/noto-emoji` nel jar di `platform-linux`.

**Il modello deer-ai-sql-1 e llama.cpp** non sono inclusi. Se l'utente li
scarica da Preferenze › Assistente AI, il modello è sotto la Apache License
2.0 (deriva da Gemma 4 E2B-it di Google; Gemma è un marchio di Google LLC;
LICENSE e NOTICE nel repository https://github.com/DeerHQ/deer-ai-models)
e llama.cpp sotto la MIT License (Copyright (c) 2023-2026 The ggml authors,
https://github.com/ggml-org/llama.cpp; il testo è nell'archivio scaricato).
Il client li mostra prima del download.

**Oracle JDBC** non è incluso. Se l'utente lo scarica dal client, è soggetto
alle Oracle Free Use Terms and Conditions, che il client mostra prima del
download.
