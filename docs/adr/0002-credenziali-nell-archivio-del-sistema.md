# 0002. Password nell'archivio del sistema, mai in chiaro

## Decisione

- Un'interfaccia `CredentialStore` con un adattatore per sistema, scelto con
  `ServiceLoader`: Portachiavi su macOS (`/usr/bin/security -i`, comando e
  segreto su stdin), Secret Service su Linux (`secret-tool`, segreto su
  stdin), Credential Manager su Windows (`CredWriteW` e compagne con JNA).
- Il segreto passa codificato in esadecimale: niente problemi di quoting e
  caratteri speciali.
- Senza archivio disponibile, le password restano in memoria per la sessione.
  Non c'è un file cifrato con una chiave sullo stesso disco: proteggerebbe
  poco e darebbe una falsa sicurezza.
- Mai una password negli argomenti di un processo (li vedono gli altri
  utenti), nei log, negli export, nei messaggi.

## Alternative scartate

Librerie Java per il portachiavi con codice nativo da distribuire per ogni
piattaforma; file cifrato con master password, rimandato a quando servirà
davvero.

## Conseguenze

Su Linux serve `secret-tool` e una sessione D-Bus. L'adattatore Windows è
scritto ma non ancora provato su Windows.
