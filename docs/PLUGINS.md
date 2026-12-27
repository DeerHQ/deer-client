# Scrivere un plugin per Deer Client

Un plugin esterno aggiunge a Deer Client uno o più database senza ricompilare
l'applicazione. Deer Client lo carica con [PF4J](https://pf4j.org) dietro
l'SPI `deer.client.db.DatabasePlugin`, la stessa dei database inclusi. Le
ragioni delle scelte sono nell'[ADR 0008](adr/0008-plugin-con-serviceloader.md).

I motori non SQL (MongoDB, Redis) usano un'SPI sorella,
`deer.client.db.nosql.NoSqlPlugin`, caricata con `ServiceLoader` dal class
path ([ADR 0026](adr/0026-motori-non-sql-interfaccia-sorella.md)). Un plugin
esterno firmato oggi può offrire solo `DatabasePlugin`.

Deer Client carica un plugin solo se:

1. è un `.jar` o uno `.zip` nella cartella dei plugin;
2. è firmato con `jarsigner`, tutto e da un solo firmatario;
3. l'utente si fida dell'impronta SHA-256 di quel firmatario;
4. il manifest dichiara id, versione e versioni di Deer Client accettate, e
   questa versione è tra quelle;
5. l'utente non lo ha disattivato.

Altrimenti il plugin compare in **Database → Strumenti → Plugin…** come bloccato, con il
motivo, e il suo codice non si esegue.

## Il codice

Implementa `deer.client.db.DatabasePlugin`. Compila contro i jar di
`database-api`, `core` e `sql-parser` di Deer Client (si trovano tra i jar
dell'applicazione installata, o si costruiscono da questo repository) come
dipendenze `compileOnly`: **non includerli nel plugin**. Le classi
`deer.client.*` e SLF4J arrivano sempre dall'applicazione.

```java
package com.esempio.plugin;

public class EsempioPlugin implements deer.client.db.DatabasePlugin {
    public String id() { return "esempio"; }           // unico: salvato nei profili
    public String displayName() { return "Esempio"; }
    public int defaultPort() { return 7000; }
    public boolean fileBased() { return false; }
    public deer.client.sql.SqlFlavor flavor() { return deer.client.sql.SqlFlavor.STANDARD; }
    public deer.client.db.DriverSource driverSource() {
        return new deer.client.db.DriverSource.Bundled("com.esempio.jdbc.Driver");
    }
    public String jdbcUrl(deer.client.core.ConnectionProfile p) {
        return "jdbc:esempio://" + p.host() + ":" + p.port() + "/" + p.database();
    }
}
```

L'`id()` non deve coincidere con quello di un database incluso
nell'applicazione (l'elenco è in **Database → Strumenti → Plugin…**): se coincide vince
quello incluso e il tuo si ignora, con un avviso.

Elenca le classi in uno di questi file, una per riga:

- `META-INF/extensions.idx`, l'indice di PF4J (lo genera da solo il
  processore di annotazioni di PF4J se annoti la classe con `@Extension`);
- `META-INF/services/deer.client.db.DatabasePlugin`, il file dei servizi
  Java.

Il plugin non ha bisogno di dipendere da PF4J.

## Il manifest

Gli attributi PF4J stanno nella sezione principale di `META-INF/MANIFEST.MF`:

```
Manifest-Version: 1.0
Plugin-Id: esempio-db
Plugin-Version: 1.2.0
Plugin-Requires: >=0.1.0 & <1.0.0
Plugin-Provider: Esempio S.r.l.
Plugin-Description: Il database Esempio per Deer Client
Plugin-License: Apache-2.0
```

| Attributo | Obbligatorio | Che cosa |
| --- | --- | --- |
| `Plugin-Id` | sì | Identificatore del plugin; con lo stesso id si carica solo il primo file, in ordine di nome. |
| `Plugin-Version` | sì | Versione del plugin, SemVer. |
| `Plugin-Requires` | sì | Versioni di Deer Client accettate, nella sintassi di PF4J: `>=0.1.0`, `>=0.1.0 & <1.0.0`, `0.1.x`. |
| `Plugin-Class` | no | Una sottoclasse di `org.pf4j.Plugin`, se vuoi `start()` e `stop()`. |
| `Plugin-Provider`, `Plugin-Description`, `Plugin-License` | no | Si mostrano nell'elenco dei plugin. |
| `Plugin-Dependencies` | — | Non supportato: un plugin che lo dichiara si rifiuta. |

La versione `0.1.0-SNAPSHOT` di Deer Client conta come `0.1.0`.

## Jar o zip

- **Jar**: le classi del plugin, le risorse e `META-INF/` alla radice. Le
  librerie di cui hai bisogno vanno incluse nel jar (per esempio come
  "fat jar"), con pacchetti diversi da `deer.client`.
- **Zip**: il manifest in `META-INF/MANIFEST.MF` alla radice, le classi in
  `classes/`, le librerie in `lib/*.jar`. Lo zip si firma per intero, come un
  jar.

Ogni plugin ha il suo class loader: due plugin possono usare versioni
diverse della stessa libreria.

## La firma

Crea una chiave una volta sola. La password non va negli argomenti: passala
in una variabile d'ambiente (`:env`) o in un file (`:file`).

```sh
read -rs KS_PASS && export KS_PASS        # la password, senza eco
keytool -genkeypair -alias plugin -keyalg EC -groupname secp256r1 \
  -dname "CN=Esempio S.r.l., O=Esempio" -validity 3650 \
  -storetype PKCS12 -keystore plugin.p12 \
  -storepass:env KS_PASS -keypass:env KS_PASS
```

Firma ogni versione del plugin, dopo l'ultima modifica al file:

```sh
jarsigner -keystore plugin.p12 -storetype PKCS12 -storepass:env KS_PASS \
  esempio-db-1.2.0.jar plugin
jarsigner -verify esempio-db-1.2.0.jar      # deve dire "jar verified"
```

Pubblica l'impronta SHA-256 del certificato, insieme al plugin e in un
canale diverso (il tuo sito, il README del progetto), così l'utente può
confrontarla:

```sh
keytool -J-Duser.language=en -printcert -jarfile esempio-db-1.2.0.jar | grep SHA256
```

Deer Client rifiuta un file:

- **non firmato**;
- **alterato dopo la firma**: una voce non corrisponde al suo digest;
- **firmato a metà**: una voce aggiunta dopo la firma, o firmatari diversi;
- **firmato da un firmatario non fidato**: l'impronta non è tra quelle
  accettate dall'utente.

La scadenza del certificato non conta: conta l'impronta. Se cambi chiave, gli
utenti devono fidarsi della nuova.

## Installare un plugin

1. In Deer Client apri **Database → Strumenti → Plugin…** e premi **Apri cartella**.
2. Copia il file nella cartella. Il percorso dipende dal sistema:

   | Sistema | Cartella dei plugin |
   | --- | --- |
   | Windows | `%LOCALAPPDATA%\deer-client\data\plugins` |
   | macOS | `~/Library/Application Support/deer-client/data/plugins` |
   | Linux | `$XDG_DATA_HOME/deer-client/plugins` (di solito `~/.local/share/deer-client/plugins`) |
   | Modalità portatile | `<cartella portatile>/data/plugins` |

3. Riavvia Deer Client. Il plugin compare come bloccato: «firmatario non
   fidato», con l'impronta.
4. Confronta l'impronta con quella pubblicata dall'autore, seleziona il
   plugin e premi **Fidati del firmatario…**. La conferma mostra di nuovo
   impronta e soggetto del certificato.
5. Riavvia Deer Client: il plugin è caricato e i suoi database compaiono
   nella finestra delle connessioni.

Dalla stessa finestra si revoca la fiducia e si attiva o disattiva un
plugin. Fiducia e plugin disattivati stanno in `plugins.json`, nella
cartella di configurazione. Le modifiche valgono dal prossimo avvio.

Un plugin fidato esegue codice con i permessi dell'utente, come
l'applicazione: fidati solo di autori che conosci.
