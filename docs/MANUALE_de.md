<a id="manuale-di-deer-client"></a>

# Handbuch zu Deer Client

Diese Anleitung richtet sich an alle, die Deer Client verwenden. Sie erklärt
Schritt für Schritt, wie alles funktioniert. Die Namen von Menüs,
Schaltflächen und Feldern sind die der deutschen Oberfläche. Ein Pfad wie
**Extras › Sicherung…** ist ein Menüeintrag. Die Tastenkürzel
stehen zuerst für macOS, dann für Windows und Linux.

Die Beispiele verwenden die Testdatenbank `negozio` mit den Tabellen
`clienti` und `ordini`: Sie wird von [negozio.sql](negozio.sql) erstellt.

<a id="indice"></a>

## Inhalt

1. [Erster Start](#1-primo-avvio)
2. [Verbindungen](#2-connessioni)
3. [Navigator und Objekte](#3-navigator-e-oggetti)
4. [SQL-Editor](#4-editor-sql)
5. [Ergebnisse und Daten](#5-risultati-e-dati)
6. [Transaktionen](#6-transazioni)
7. [Werkzeuge](#7-strumenti)
8. [KI-Assistent](#8-assistente-ai)
9. [Externe Plugins und Updates](#9-plugin-esterni-e-aggiornamenti)
10. [Sicherheit und Datenschutz](#10-sicurezza-e-privacy)
11. [Tastenkürzel](#11-scorciatoie)
12. [Häufige Probleme](#12-problemi-comuni)

<a id="1-primo-avvio"></a>

## 1. Erster Start

<a id="installare"></a>

### Installieren

Die Pakete enthalten die Java-Laufzeitumgebung: Sie müssen nichts weiter
installieren. Die Schritte für jedes System stehen in
[INSTALLATION.md](../INSTALLATION.md). Die Pakete sind derzeit nicht
signiert: Beim ersten Start warnt das System, und dieselbe Seite erklärt,
wie Sie fortfahren. Die tatsächlich getesteten Plattformen stehen in
[PLATFORM-COMPATIBILITY.md](../PLATFORM-COMPATIBILITY.md).

<a id="lintroduzione"></a>

### Die Einführung

Beim ersten Start, solange es noch keine Verbindung gibt, öffnet sich die
Einführung: kurze animierte Szenen zeigen die wichtigsten Befehle, mit den
Tastenkürzeln, die auf diesem Computer gelten. Sie läuft von selbst weiter:
„Pause“ hält sie an, mit „Weiter“ und „Zurück“ blättern Sie, „Überspringen“
oder `Esc` schließt sie. Wenn das System weniger Animationen verlangt oder
ein Bildschirmleser läuft, stehen die Szenen still und Sie gehen von Hand
weiter. Die gezeigten Daten sind erfunden: Keine Datenbank wird berührt.
Erneut öffnen: **Hilfe › Animierte Einführung**.

In den **Einstellungen** wählst du auch die Skalierung der Oberfläche (100 bis 200 %, ohne Neustart), hohen Kontrast über dem hellen oder dunklen Design und reduzierte Bewegung, die standardmäßig dem System folgt. Der Zoom von Editor und Tabelle bleibt getrennt.

<a id="la-finestra"></a>

### Das Fenster

![Das Fenster mit Navigator, Editor und Ergebnissen](assets/editor-light.png)

- **Die Menüs**: Datei, Bearbeiten, Navigieren, SQL-Editor, Favoriten,
  Datenbank, Extras, Fenster, Hilfe. Die Werkzeuge finden Sie im Menü
  **Extras**.
- **Die Symbolleiste**: „Verbindung“, „SQL-Editor“, Öffnen, Speichern, Alle
  speichern, „Verlauf“, ausstehende Transaktionen, „Befehle“, Design und
  Einstellungen.
- **Die Seitenleiste** mit zwei Tabs: „Datenbanken“ (der Navigator)
  und „Skripte“.
- **Die Tabs in der Mitte**: SQL-Editoren, Objektseiten, Diagramme. Sie
  lassen sich durch Ziehen umsortieren. Haben zwei
  Objektseiten denselben Namen, nennt der Titel auch die Verbindung oder das
  Schema.
- **Die Statusleiste**: Sie zeigt, welcher Anmeldedatenspeicher verwendet
  wird, und während eine Verbindung geöffnet wird, deren Namen mit
  „Abbrechen“.

Das Menü **Fenster** blendet „Seitenleiste“ (Cmd+B, Strg+B), „Symbolleiste“
und „Statusleiste“ ein oder aus. „Layout zurücksetzen“ stellt alles wieder
her. Beim Schließen merkt sich der Client die offenen Tabs, ihren Text und
das Layout.

Um einen Befehl zu finden, drücken Sie Cmd+Umschalt+P (Strg+Umschalt+P) oder
„Befehle“: Geben Sie einen Teil des Namens ein und drücken Sie die
Eingabetaste. **Hilfe › Tastenkürzel** listet die Tastenkürzel auf;
**Hilfe › Tipps** gibt einige Hinweise.

<a id="aiuto-in-linea-e-giri-guidati"></a>

### Eingebaute Hilfe und geführte Touren

Dieses Handbuch steckt auch in der App: **Hilfe › Handbuch** (F1). Dafür
ist kein Netz nötig.

- Links steht das Inhaltsverzeichnis. Das Feld „Im Handbuch suchen“ findet
  die Abschnitte, die alle eingegebenen Wörter enthalten, ohne auf Akzente
  und Großschreibung zu achten; die Eingabetaste öffnet den ersten Treffer.
- F1 oder die Schaltfläche „?“ in einem Dialog oder einem Fenster öffnet
  den Abschnitt zu dem, was Sie gerade tun. Im Hauptfenster hängt der
  Abschnitt vom Bereich mit dem Fokus ab: Navigator, Editor,
  Ergebnisse. Das „?“ in der Statusleiste tut dasselbe.
- „Zurück“ und „Vorwärts“ gehen die gelesenen Abschnitte noch einmal durch;
  ein Link auf eine andere Seite des Projekts öffnet sich im Browser.
- Navigator, Skripte und KI-Bereich haben oben jeweils ihr
  eigenes „?“.
- In einem Codeblock legt „Kopieren“ den Text in die Zwischenablage. Im
  Abschnitt einer Funktion mit geführter Tour startet „Geführte Tour
  starten“ unter der Überschrift die Tour. Haben Sie die Hilfe aus einem
  Dialog geöffnet, startet die gewählte Tour, sobald Sie ihn schließen.
- Das Handbuch gibt es in den sechs Sprachen der Oberfläche. Ein noch nicht
  übersetzter Abschnitt erscheint auf Italienisch, und die Hilfe sagt das
  oben auf der Seite.

**Hilfe › Geführte Touren** zeigt auf der echten Oberfläche die Teile einer
großen Funktion, Schritt für Schritt: die Einstiegstour, die eigenen
Dashboards, den Datenvergleich und den Abfrage-Designer.
Weiter, Zurück, Überspringen; Esc beendet die Tour. Die Tour der Dashboards
und die des Vergleichs öffnen ihr Fenster auf der ausgewählten Verbindung.

<a id="tema-e-lingua"></a>

### Design und Sprache

- **Design**: Wählen Sie „Helles Design“ oder „Dunkles Design“ im Menü
  **Fenster › Design**, oder klicken Sie auf die Design-Schaltfläche in der
  Symbolleiste.
- **Sprache**: Öffnen Sie **Bearbeiten › Einstellungen…** (Cmd+, oder
  Strg+,). Wählen Sie im Bereich „Allgemein“ „Systemsprache“, „Italiano“ oder
  „English“. Die Sprache wechselt beim nächsten Start.
- **Schrift**: Im Bereich „Editor“ der Einstellungen wählen Sie Schriftart und
  Schriftgröße für Editor und Raster. Leer oder 0 ist der Wert des Designs.

![Die Einstellungen](assets/preferences-light.png)

<a id="dove-stanno-i-dati"></a>

### Wo die Daten liegen

Deer Client verwendet drei Ordner: Konfiguration, Daten und Protokolle. Der
Pfad hängt vom System ab: Die Tabelle steht in
[ARCHITECTURE.md](../ARCHITECTURE.md#dove-stanno-i-dati). Den verwendeten
Ordner sehen Sie unter **Einstellungen › Erweitert** in der Zeile
„Konfiguration“ und unter **Hilfe › Über Deer Client**. Die Passwörter
liegen nicht dort: siehe [Passwörter](#password-e-archivio-del-sistema).

<a id="modalità-portatile"></a>

### Portabler Modus

Im portablen Modus liegen Konfiguration, Verlauf und Protokolle in einem
einzigen Ordner neben der Anwendung.

1. Laden Sie das portable Zip-Archiv herunter und entpacken Sie es.
2. Starten Sie die Anwendung von dort: Daneben liegt der Ordner
   `deer-client-portable`.

Der Modus lässt sich auch mit der Umgebungsvariablen `DEER_CLIENT_HOME`
aktivieren, die den zu verwendenden Ordner angibt. Die Einstellungen zeigen
dann „portabler Modus“.

Wenn Sie den Ordner verschieben oder kopieren, öffnen die Verbindungen zu
Datenbankdateien darin, etwa „Beispiel — Laden“, die Dateien des neuen
Ordners. Dateien, die Sie außerhalb des Ordners gewählt haben, bleiben, wo
sie sind.

Einschränkung: Die Passwörter bleiben im Anmeldedatenspeicher des Systems,
nicht im Ordner. Auf einem anderen Computer fragt der Client erneut danach.

<a id="2-connessioni"></a>

## 2. Verbindungen

<a id="creare-una-connessione"></a>

### Eine Verbindung erstellen

1. Wählen Sie **Datei › Neue Verbindung…** (Cmd+Umschalt+N,
   Strg+Umschalt+N) oder die Schaltfläche „Verbindung“.
2. Wählen Sie im Tab „Allgemein“ den Typ im Feld „Datenbank“ und geben Sie
   einen „Name“ ein, zum Beispiel `negozio`.
3. Füllen Sie die Felder der Datenbank aus. Sie ändern sich je nach Typ.
4. Geben Sie „Benutzer“ und „Passwort“ ein.
5. Klicken Sie auf „Verbindung testen“: Es erscheint ✓ mit der Version des
   Servers oder ✗ mit dem Fehler.
6. Bestätigen Sie. Die Verbindung erscheint im Navigator: Ein Doppelklick
   öffnet sie. Die Zeile zeigt das Kürzel der Datenbank, den Namen, die
   Umgebung und den Host oder die Datei; ist der Bereich schmal, wird der
   Host mit Auslassungspunkten gekürzt, und der Name bleibt vollständig.

| Datenbank | Felder |
| --- | --- |
| Dateibasiert, wie SQLite | „Datei“, auszuwählen mit „Durchsuchen…“. Ohne Benutzer und Passwort. |
| PostgreSQL, MySQL, MariaDB, SQL Server | „Host“, „Port“, „Datenbank“. |
| Oracle | „Host“, „Port“, „Servicename / SID“. Haken Sie „SID statt Servicename verwenden“ an, wenn Sie eine SID angeben. |
| Generic JDBC | Die URL wird von Hand eingegeben: siehe [unten](#jdbc-generico). |

Unter „Erweitert“ finden Sie „JDBC-URL“ und „JDBC-Eigenschaften“. Eine leere
URL wird aus den Feldern gebildet; sie dient Sonderfällen wie TNS und
Oracle-Wallets. Die Eigenschaften stehen einzeln pro Zeile,
`schlüssel=wert`.

Im Navigator bietet ein Rechtsklick auf eine Verbindung „Bearbeiten…“,
„Duplizieren…“ und „Löschen…“. Das Löschen entfernt auch das gespeicherte
Passwort. Die Datenbank wird nicht angetastet.

Einschränkung: Eine URL, die ein Passwort enthält, wird abgelehnt. Das
Passwort gehört in sein eigenes Feld.

<a id="driver-scaricati-col-consenso"></a>

### Treiber, die mit Ihrer Zustimmung heruntergeladen werden

Die Treiber für SQLite, PostgreSQL und H2 sind enthalten. Die für Oracle,
MySQL, MariaDB, SQL Server und DuckDB nicht: In der Liste tragen sie den
Hinweis „Treiber muss heruntergeladen werden“. Wenn Sie eine solche
Verbindung zum ersten Mal testen oder öffnen:

1. Der Client zeigt die Koordinaten auf Maven Central, die Lizenz und die
   Größe des Treibers und fragt, ob er ihn herunterladen soll.
2. Wenn Sie zustimmen, lädt er ihn herunter und prüft ihn vor der Verwendung
   mit SHA-256.
3. Wenn Sie ablehnen, wird die Verbindung nicht geöffnet.

Um die Treiber zu verwalten, öffnen Sie
**Extras › Treiberverwaltung…** oder „Heruntergeladene Treiber
verwalten…“ im Tab „Treiber“ der Verbindung. Die Liste zeigt Version,
Lizenz, Status und Datei. „Löschen“ entfernt die Datei: Die Verbindungen,
die sie verwenden, laden sie erneut herunter. „Erneut herunterladen“ holt
sie wieder, mit derselben Frage nach Ihrer Zustimmung. Die bisherige
Datei bleibt, bis die neue Kopie heruntergeladen und geprüft ist: Schlägt
der Download fehl, funktioniert der Treiber weiter. Die enthaltenen
Treiber erscheinen hier nicht.

Einschränkung: Oracle, MySQL, MariaDB und SQL Server wurden noch nicht gegen
einen echten Server getestet. Den Stand jeder Datenbank finden Sie in
[PLATFORM-COMPATIBILITY.md](../PLATFORM-COMPATIBILITY.md).

<a id="jdbc-generico"></a>

### Generic JDBC

Für eine Datenbank, die Deer Client nicht kennt, können Sie deren
JDBC-Treiber verwenden.

1. Wählen Sie im Feld „Datenbank“ den Eintrag „Generic JDBC“.
2. Klicken Sie im Tab „Treiber“ auf „JAR hinzufügen“ und wählen Sie die
   Dateien des Treibers.
3. Geben Sie die „Treiberklasse“ ein, zum Beispiel
   `com.example.jdbc.Driver`.
4. Öffnen Sie im Tab „Allgemein“ den Abschnitt „Erweitert“ und geben Sie die
   „JDBC-URL“ ein.

Alle drei Angaben sind nötig: mindestens ein JAR, die Klasse und die URL.
Ein so hinzugefügter Treiber führt Code auf Ihrem Computer aus: Verwenden
Sie nur Dateien, denen Sie vertrauen.

<a id="ambienti-dev-test-uat-prod"></a>

### Umgebungen: DEV, TEST, UAT, PROD

Jede Verbindung hat eine „Umgebung“ mit einer Farbe. Sie sehen sie am Punkt
der Verbindung im Navigator und am Etikett in der Leiste des Editors.

| Umgebung | Geschützt | Was sich ändert |
| --- | --- | --- |
| DEV, TEST | nein | Nichts. |
| UAT, PROD | ja | Jede ändernde Anweisung verlangt eine Bestätigung. |

In geschützten Umgebungen gilt die Bestätigung überall, wo geändert wird:
Editor, Speichern eines Rasters, Import, Kopieren von Tabellen.

In jeder Umgebung, auch in DEV, verlangen Anweisungen, die löschen können,
eine Bestätigung: `DROP`, `TRUNCATE`, `ALTER … DROP` sowie `DELETE` oder
`UPDATE` ohne `WHERE`.

Vor einem `UPDATE`, `DELETE` oder `MERGE` fragt der Editor den Plan der
Datenbank, wie viele Zeilen betroffen sind, ohne die Anweisung auszuführen.
Sind es mehr als **Einstellungen › Ausführung › Warnen ab betroffenen Zeilen**
(10.000, wenn du es nicht änderst; 0 schaltet die Warnung aus), verlangt er
eine Bestätigung und zeigt die Schätzung. PostgreSQL, MySQL, MariaDB und SQL
Server liefern die Schätzung; kommt sie nicht innerhalb von 2 Sekunden, fragt
der Editor trotzdem.

<a id="sola-lettura"></a>

### Schreibschutz

Haken Sie im Tab „Allgemein“ die Option „Schreibgeschützt“ an. Der Client
lehnt jede ändernde Anweisung ab, bevor er sie an die Datenbank sendet.
Außerdem:
- die Fenster, die Objekte erstellen, umbenennen oder löschen, zeigen das
  SQL, führen es aber nicht aus: Sie können es im Editor öffnen;
- die Ergebnisse lassen sich nicht bearbeiten;
- der Plan mit `ANALYZE` einer ändernden Anweisung wird abgelehnt.

<a id="solo-lettura-per-tutte-le-connessioni"></a>

### „Nur Lesen“ für alle Verbindungen

Wenn Sie den Bildschirm zeigen oder noch lernen, schalten Sie **Nur Lesen**
ein: mit dem Schloss in der Statusleiste, über **Datenbank › Nur Lesen** oder
über die Befehlspalette. Es gilt für alle Verbindungen zugleich, auch für
die bereits geöffneten, und bleibt beim nächsten Start eingeschaltet, bis
Sie es ausschalten. Die eingeschaltete Schaltfläche hat die Bernsteinfarbe
von UAT.

Solange der Schalter eingeschaltet ist, erreicht keine schreibende Aktion
eine Datenbank:
- die ändernden Anweisungen des Editors (auch `SELECT … INTO` und
  `EXPLAIN ANALYZE` einer Änderung), Skripte aus Dateien und der Testlauf
  ohne Speichern; vorsichtshalber auch alles, was der Client nicht als
  Lesen erkennt, wie `SET` oder ein prozeduraler Block;
- das Bearbeiten von Zellen, das Hinzufügen und Löschen von Zeilen und das
  Speichern des Rasters;
- das Erstellen, Ändern, Umbenennen und Löschen von Objekten, der
  Tabellendesigner und das Speichern des Quelltexts von Ansichten und
  Prozeduren;
- Import, Kopieren von Tabellen, Datenübertragung, eingefügte Tabellen,
  Testdaten, Kopien in die föderierte Datenbank und Wiederherstellung;
- die Verwaltungsaktionen und das Abbrechen oder Beenden einer Sitzung des
  Servers;
- die geplanten Aufgaben und die Kommandozeile, die denselben Schalter aus
  dem Konfigurationsordner lesen.

Das Lesen geht weiter: Abfragen, Export, Pläne ohne `ANALYZE`, der
KI-Assistent (seine Werkzeuge lesen nur) und der MCP-Server, der ohnehin
nur Lesezugriffe annimmt. Jede angehaltene Aktion zeigt einen Hinweis, der
sagt, was nicht ausgeführt wurde, warum, und wo sich der Schalter
ausschalten lässt; der Hinweis bleibt in der Benachrichtigungszentrale.
Commit und Rollback bleiben möglich, damit die Änderungen von vor dem
Einschalten nicht in der Schwebe bleiben.

**Mit dem Präsentationsmodus.** Wenn **Datenbank › Nur Lesen zusammen mit dem
Präsentationsmodus** angehakt ist (anfangs ist es das), schaltet das
Einschalten der Präsentation auch „Nur Lesen“ ein; das Ausschalten schaltet
es wieder aus, es sei denn, Sie hatten es selbst eingeschaltet.

Die Prüfung findet im Client statt: Eine Funktion mit Nebenwirkungen, die
von einem `SELECT` aufgerufen wird, lässt sich am Text nicht erkennen. Für
eine Garantie auch auf dem Server verwenden Sie den Schreibschutz der
Verbindung oder einen Benutzer ohne Schreibrechte.

<a id="password-e-archivio-del-sistema"></a>

### Passwörter und Anmeldedatenspeicher des Systems

Passwörter werden nie im Klartext auf die Festplatte geschrieben. Sie liegen
im Anmeldedatenspeicher des Systems: Schlüsselbund unter macOS, Secret
Service unter Linux, Anmeldeinformationsverwaltung unter Windows.

Um das Passwort zu speichern, geben Sie es im Tab „Allgemein“ ein und haken
Sie „Passwort im Anmeldedatenspeicher des Systems speichern“ an. Ohne den
Haken fragt der Client beim ersten Öffnen danach und behält es bis zum
Schließen im Arbeitsspeicher.

Einschränkung: Unter Linux wird `secret-tool` benötigt. Ohne dieses Programm
bleiben die Passwörter nur im Arbeitsspeicher, und der Client fragt bei
jedem Start danach
([INSTALLATION.md](../INSTALLATION.md)).

<a id="accesso-con-lidentità-aziendale"></a>

### Anmeldung mit der Firmenidentität

Wählen Sie im Reiter «Anmeldung» der Verbindung, wie Sie sich anmelden. PostgreSQL, SQL Server, Snowflake und Trino akzeptieren auch ein Token; die anderen Datenbanken nur Benutzer und Passwort. Noch keine Anmeldeart mit Token wurde gegen einen echten Identitätsdienst erprobt: Sie gilt nicht als unterstützt.

- «Firmenidentität im Browser»: Der Systembrowser öffnet sich und übernimmt auch den zweiten Faktor. Die Anwendung sieht das Passwort nie.
- «Identität des Rechners»: Das Token kommt vom Metadatendienst des Rechners, ohne Geheimnisse.
- Auf einer AWS-Maschine signiert „Maschinenidentität“ mit der Adresse `http://169.254.169.254/latest/meta-data/iam/security-credentials/` und der Region als Bereich das Token der verwalteten Datenbank (PostgreSQL, MySQL). Nicht an einem echten Dienst erprobt.
- «Anwendungsdienst»: Anwendungs-ID und Geheimnis, aufbewahrt im Speicher des Systems.
- Ein Anwendungsdienst kann statt des Geheimnisses ein Zertifikat verwenden («Zertifikat…»: unverschlüsselter RSA-Schlüssel und Zertifikat als PEM, im Anmeldedatenspeicher aufbewahrt). Token werden auch von MySQL, Oracle und ClickHouse über eine verschlüsselte Verbindung angenommen und an die nativen Sicherungswerkzeuge übergeben. Noch keine Anmeldeart gilt als unterstützt: Es fehlt der Test an einem Server.

Das Token wird erneuert, wenn eine neue Verbindung nötig ist; eine laufende Abfrage wird nicht unterbrochen. Das verwendete Konto steht in der Statusleiste. «Benutzer wechseln» und «Abmelden» schließen zuerst die offenen Verbindungen. Auf der Befehlszeile endet eine Anmeldung, die den Browser braucht, sofort mit einem Fehler.

<a id="tunnel-ssh-proxy-e-ssl"></a>

### SSH-Tunnel, Proxy und SSL

![Der Tab SSH der Verbindung](assets/connection-ssh-light.png)

Für einen SSH-Tunnel:

1. Haken Sie im Tab „SSH“ die Option „Über einen SSH-Tunnel verbinden“ an.
2. Geben Sie „Host“, „Port“ und „Benutzer“ des SSH-Servers ein.
3. Wählen Sie die „Authentifizierung“: „Passwort“, „Privater Schlüssel“ (mit
   der Datei und, falls nötig, der „Passphrase des Schlüssels“) oder
   „SSH-Agent“.
4. Damit Sie das Geheimnis nicht erneut eingeben müssen, haken Sie „Das
   SSH-Geheimnis im Schlüsselbund des Systems speichern“ an. Andernfalls
   fragt der Client bei jedem Öffnen danach.

Gut zu wissen:
- Host und Port im Tab „Allgemein“ gelten aus Sicht des SSH-Servers;
- der Fingerabdruck des SSH-Servers wird beim ersten Mal akzeptiert und
  danach jedes Mal geprüft;
- der SSH-Agent benötigt die Variable `SSH_AUTH_SOCK`;
- eine dateibasierte Datenbank läuft weder über einen SSH-Tunnel noch über
  einen Proxy.

Für einen Proxy öffnen Sie den Tab „Proxy“ und haken Sie „Über einen Proxy
verbinden“ an. Wählen Sie bei „Proxy“ „SOCKS 5“ oder „HTTP CONNECT“ und
geben Sie dann die Adresse und den „Port“ ein. „Benutzer“ und „Passwort“
sind nur nötig, wenn der Proxy sie verlangt. Damit Sie das Passwort nicht
erneut eingeben müssen, haken Sie „Das Proxy-Passwort im Schlüsselbund des
Systems speichern“ an. Bei einem SSH-Tunnel dient der Proxy dazu, den ersten
SSH-Server zu erreichen: den ersten der „Jump-Hosts“, falls vorhanden, sonst den
Server des Tunnels.

Um denselben Tunnel und denselben Proxy in mehreren Verbindungen zu nutzen,
klicken Sie im Tab „SSH“ auf „Verwalten…“, legen Sie ein Profil an und
wählen Sie es unter „Netzwerkprofil“: Es ersetzt SSH und Proxy der
Verbindung.

Für SSL öffnen Sie den Tab „SSL“, wählen Sie den „Modus“ und, falls nötig,
„CA-Zertifikat“, „Client-Zertifikat“ und „Client-Schlüssel“.
Einschränkung: Die Einstellungen werden zu Treibereigenschaften, und jede
Datenbank akzeptiert Dateien in ihren eigenen Formaten. Bei MySQL und SQL
Server gehören Zertifikate und Schlüssel in einen Keystore.

Der Tab „Start“ enthält die übrigen Optionen: „Startabfragen“,
Standardkatalog und Standardschema, „Keep-Alive“, „Automatisch neu
verbinden, wenn die Verbindung abbricht“.

<a id="durata-massima-delle-istruzioni"></a>

### Maximale Dauer der Anweisungen

Eine zu lange Anweisung kann automatisch angehalten werden. Das Limit in Sekunden
wird festgelegt:
- je Umgebung, **Einstellungen › Erweitert**, «Maximale Dauer der Anweisungen
  (Sekunden)». 0 für kein Limit;
- für eine einzelne Verbindung, Reiter «Start», «Maximale Dauer der
  Anweisungen». 0 nutzt den Wert der Umgebung, -1 hebt das Limit auf.

Gezählt wird bis zur ersten Seite mit Zeilen. Nach Ablauf sagt die Meldung, ob die
Transaktion noch offen ist, und der Editor fragt, ob die Anweisung nur dieses Mal
ohne Limit erneut laufen soll. COMMIT und ROLLBACK werden nie angehalten. Importe
und Exporte haben dieses Limit nicht. Ein Limit des Administrators lässt sich
nicht überschreiten.

<a id="tempo-dapertura-e-annullare-unapertura"></a>

### Verbindungs-Timeout und Abbrechen eines Verbindungsaufbaus

Der Client wartet eine Höchstzeit darauf, dass der Server antwortet: in der
Regel 20 Sekunden. So ändern Sie sie:
- für alle Verbindungen: **Einstellungen › Erweitert**,
  „Verbindungs-Timeout (Sekunden)“;
- für eine einzelne: Tab „Start“, „Verbindungs-Timeout“. 0 verwendet den
  Wert aus den Einstellungen.

So brechen Sie einen laufenden Verbindungsaufbau ab:
- klicken Sie in der Statusleiste auf „Abbrechen“;
- oder wählen Sie die Verbindung im Navigator aus und drücken Sie Esc;
- oder Rechtsklick auf die Verbindung, „Verbindung abbrechen“.

Das Abbrechen schließt auch, was schon halb geöffnet war, etwa den
SSH-Tunnel. Die Verbindung bleibt für einen neuen Versuch bereit.

Läuft auf dem Server gerade eine Startabfrage, bittet der Client zuerst darum,
sie abzubrechen, und wartet höchstens 5 Sekunden darauf. Dasselbe geschieht,
wenn die Zeit für den Verbindungsaufbau abläuft, auch wenn sich die Verbindung
selbst neu öffnet oder eine weitere für die Metadaten öffnet. Startabfragen,
die nur Zeilen ändern (`INSERT`, `UPDATE`, `DELETE`, `MERGE`, eine pro Zeile),
laufen in einer Transaktion, die nur bestätigt wird, wenn der Aufbau gelingt:
Das gilt für PostgreSQL, CockroachDB, MySQL, MariaDB, SQL Server, Oracle,
SQLite, H2 und DuckDB, nicht für eine schreibgeschützte Verbindung. Davor
dürfen Anweisungen wie `SET` stehen. Stehen andere Anweisungen in der Liste
oder lässt der Server diese Änderungen in einer Transaktion nicht zu, läuft
jede so, wie sie geschrieben ist. Kann der Client nicht wissen, ob sich die
Daten geändert haben, sagt er es: **Prüfen Sie die Datenbank, bevor Sie es
erneut versuchen**. In diesem Fall bleibt der Verbindungsaufbau in der
Statusleiste, bis die Abfrage angehalten ist, und das Keep-alive öffnet die
Verbindung nicht von selbst neu: Das tut die Anweisung, die Sie nach dem
Hinweis ausführen.

<a id="una-connessione-per-editor"></a>

### Eine Verbindung pro Editor

In der Regel teilen sich die Editoren einer Verbindung dieselbe Sitzung und
damit dieselbe Transaktion. Der Navigator verwendet eine eigene Verbindung:
Er wartet nicht auf eine lange Abfrage.

So geben Sie jedem Editor seine eigene Verbindung mit eigener Transaktion:
- für eine Verbindung: Tab „Start“, „Editor-Verbindungen“, „Eine pro
  Editor, mit eigener Transaktion“;
- für alle, die nicht selbst wählen: **Einstellungen › Erweitert**, „Eine
  Verbindung pro SQL-Editor“.

Gut zu wissen:
- jeder Editor kostet eine zusätzliche Verbindung auf dem Server und einen
  zusätzlichen Tunnel;
- zwei Editoren können sich gegenseitig blockieren, wie zwei verschiedene
  Clients;
- das Schließen des Tabs schließt seine Verbindung; hat er nicht
  festgeschriebene Änderungen, fragt der Client, was damit geschehen soll.

Die Gründe stehen im [ADR 0007](adr/0007-una-connessione-per-profilo.md).

<a id="cartelle-importazione-ed-esportazione"></a>

### Ordner, Import und Export

Die **Verbindungstabelle** (bei Import und Export) sortiert und filtert, zeigt Dubletten und nie benutzte Verbindungen, ändert Umgebung, Ordner und Schreibschutz für viele zugleich mit Vorschau und Rückgängig und testet vier gleichzeitig, ohne Passwörter zu erfragen oder zu wiederholen. In der Tabelle lassen sich auch Server, Port, Datenbank, Benutzer und Auto-Commit gemeinsam ändern, gewählte Profile (nach Bestätigung) löschen, Version und Ergebnis der letzten Prüfung sehen und Verbindungen zum Öffnen beim Start wählen: solche, die ein Kennwort verlangen würden oder Tunnel und Befehle nutzen, warten auf dich.

Auch Vorlagen aus `.snippet`-Dateien und Verbindungen aus `connections.json` (Oracle) und `.regsrvr` (SQL Server) lassen sich übernehmen, immer ohne Passwörter; im Fenster der Tastenkürzel gibt es „Fertige Schemas“, das Konflikte vorher zeigt und die Rückkehr erlaubt, solange die App offen ist. „Werkzeuge → Gewohnheiten mitbringen…“, auch beim ersten Start angeboten, bündelt die Schritte: Verbindungen, Vorlagen, Lieblingsabfragen (eine `.sql`-Datei je Abfrage) und Tasten; vor dem Import wählt man Eintrag für Eintrag, Vorhandenes wird nur angehakt ersetzt, und der Bericht nennt Übersprungenes.

Geben Sie im Feld „Ordner“ der Verbindung einen Namen ein: Der Navigator
gruppiert die Verbindungen nach Ordner. Ein Rechtsklick auf einen Ordner
bietet „Neue Verbindung in diesem Ordner…“.

- **Datei › Verbindungen › Verbindungen exportieren…** schreibt eine JSON-Datei, ohne
  Passwörter.
- **Datei › Verbindungen › Verbindungen importieren…** liest sie ein. Dabei wird nie etwas
  überschrieben: Eine bereits vorhandene Verbindung kommt als Kopie an. Nach
  den Passwörtern wird beim ersten Verbinden gefragt.

<a id="lo-stesso-profilo-su-più-computer"></a>

### Dasselbe Profil auf mehreren Computern

**Datei › Profil und Synchronisierung…** überträgt Verbindungen,
Einstellungen, Tastenkürzel, Symbolleiste, Snippets, favorisierte Abfragen,
Dashboards, Arbeitsbereiche und virtuelle Schlüssel von einem Computer auf
den anderen. Die Passwörter nicht: Sie bleiben im Anmeldedatenspeicher des
Systems jedes Computers. Auf jedem Computer bleiben auch die Fenstergröße,
die zuletzt verwendeten Dateien und die lokalen Pfade.

- **Exportieren** schreibt eine Datei. Mit „Mit einer Passphrase
  verschlüsseln“ lässt sich die Datei nur mit dieser Passphrase öffnen
  (mindestens 8 Zeichen): Wenn Sie sie vergessen, ist die Datei nicht mehr
  lesbar.
- **Importieren** liest eine Datei und zeigt je Kategorie, wie viele
  Elemente neu, geändert oder gleich sind, und die Liste dessen, was sich
  ändert. Wählen Sie die Kategorien und klicken Sie auf „Importieren“. Es
  wird nie etwas entfernt. Eine Verbindung mit Befehlen, von Hand
  geschriebener URL, Startabfragen oder Treibereigenschaften kommt ohne
  diese Felder an, es sei denn, Sie haken „Auch diese Felder behalten“ an.
  Am Ende listet das Fenster die Verbindungen auf, die nach dem Passwort
  fragen werden.
- **Synchronisierter Ordner**: Wählen Sie einen Ordner, den Git, Syncthing
  oder ein Netzwerkordner zwischen Ihren Computern abgleicht, geben Sie
  diesem Computer einen Namen und klicken Sie auf „Speichern und
  synchronisieren“. Jeder Computer schreibt nur seine eigene Datei
  (`deer-client-<id>.json`) und liest die der anderen. Was sich anderswo
  geändert hat, kommt an; wurde ein Element auf beiden Seiten geändert,
  gewinnt die jüngste Änderung, und die andere Version bleibt in der Liste
  der Konflikte, mit „Version von hier behalten“ und „Andere Version
  übernehmen“. Ein Element, das auf einem anderen Computer entfernt wurde,
  verschwindet hier nicht: Es erscheint in der Liste, und Sie entfernen es
  selbst. Mit „Dateien des Ordners verschlüsseln“ bleibt die Passphrase im
  Anmeldedatenspeicher des Systems; mit „Beim Start und alle 5 Minuten
  synchronisieren“ geschieht das von selbst, und der Client meldet neue
  Konflikte. Sprache und Design, die von einem anderen Computer übernommen
  wurden, gelten ab dem nächsten Start.

Die Entscheidungen stehen im [ADR 0021](adr/0021-profilo-e-cartella-sincronizzata.md).

<a id="mongodb-e-redis"></a>

### MongoDB und Redis

**Datei › Verbindungen › Neue NoSQL-Verbindung…** erstellt eine Verbindung zu MongoDB
oder zu Redis. Anzugeben sind Server, Port, Datenbank (bei Redis die Nummer,
meist 0), Benutzer und Passwort oder eine Adresse `mongodb://`,
`mongodb+srv://`, `redis://` oder `rediss://` **ohne Passwort**: Das
Passwort gehört in sein eigenes Feld und landet im Anmeldedatenspeicher des
Systems. Die Eigenschaften des Treibers (zum Beispiel `authSource=admin`)
stehen einzeln pro Zeile; eine Eigenschaft, die wie ein Geheimnis heißt,
wird abgelehnt. „Verschlüsselung“ wählt das TLS: ohne Prüfung, mit einem von
einer CA geprüften Zertifikat (PEM-Datei) oder zusätzlich mit dem Namen des
Servers; Zertifikat und Schlüssel des Clients sind PEM-Dateien, der
Schlüssel in PKCS#8 ohne Passwort.
Vorgeschlagen wird der Port der gewählten Engine (27017 für MongoDB, 6379 für
Redis): Er wechselt mit der Engine, solange Sie ihn nicht selbst eingegeben
haben.

Die Verbindung erscheint im Navigator bei den anderen; ein Doppelklick
öffnet den Arbeitsbereich.

- **MongoDB:** Links stehen Datenbanken und Collections mit der Anzahl der
  Dokumente. Die Seite Dokumente zeigt das Raster (ein Feld der obersten
  Ebene pro Spalte, verschachtelte Dokumente als JSON) und den Baum des
  gewählten Dokuments; darüber stehen Filter, Projektion, Sortierung und
  Limit (standardmäßig 100; Befehle des Editors ohne Limit halten bei 1000
  Dokumenten an). Die Seite Befehle führt `db.<collezione>.find(…)`,
  `aggregate([…])`, `countDocuments(…)`, die Schreibzugriffe und die Indizes
  aus. Die Seite Indizes listet sie auf, erstellt und entfernt sie (nicht
  `_id_`). Import und Export lesen und schreiben JSON: ein Array oder ein
  Dokument pro Zeile (`.jsonl`, `.ndjson`). Hat das Raster beim Limit
  angehalten, fragt der Export, ob alle Dokumente des Filters oder nur die
  innerhalb des Limits geschrieben werden.
- **Redis:** Das Muster der Schlüssel (`utente:*`) wird mit `SCAN` gesucht,
  in Seiten von etwa 500 Schlüsseln; „Weiter“ fordert die nächsten an, und
  darüber steht, wie viele es in der Datenbank gibt. Ein Schlüssel öffnet
  sich im Editor seines Typs (Zeichenkette, Hash, Liste, Menge, sortierte
  Menge, Stream), mit Ablauf, Umbenennen (überschreibt nie) und Löschen.
  Die Konsole führt jeweils einen Befehl aus; Befehle, die die Verbindung
  blockieren oder verändern (`SUBSCRIBE`, `MULTI`, `AUTH`…), lassen sich von
  hier nicht ausführen.

Jeder Schreibzugriff wird zuerst mit dem Befehl gezeigt, der ausgeführt
wird, und dann bestätigt. `FLUSHALL`, `FLUSHDB`, `CONFIG`, `SHUTDOWN` und
Ähnliches verlangen eine zweite Bestätigung, bei der Sie den Namen des
Befehls noch einmal eingeben. Mit dem Schreibschutz des Profils oder der
Policy werden Schreibzugriffe nicht ausgeführt.

Einschränkungen von heute: SSH-Tunnel und Proxy gelten für diese
Verbindungen nicht; signierte externe Plugins können keine
Nicht-SQL-Datenbanken hinzufügen; bei Redis ohne Benutzer muss das Passwort
im Profil gespeichert werden (es wird nicht abgefragt); `SET` behält den
Ablauf mit `KEEPTTL` bei, das Redis 6 oder neuer verlangt.

Die SQL-Funktionen (Editor, Vergleiche, Export und Kopie, Dashboards,
Werkzeuge, Assistent, Kommandozeile) führen diese Verbindungen nicht auf.
Wenn die benutzte Verbindung, im Navigator oder in der vorderen Registerkarte,
eine NoSQL-Verbindung ist und Sie im Menü eine SQL-Funktion wählen, erklärt eine Meldung, dass die Funktion nur für
SQL-Datenbanken gilt.

<a id="3-navigator-e-oggetti"></a>

## 3. Navigator und Objekte

<a id="sfogliare-e-filtrare"></a>

### Durchsuchen und filtern

1. Öffnen Sie den Tab „Datenbanken“ und doppelklicken Sie auf eine
   Verbindung.
2. Öffnen Sie die Schemas, dann die Ordner: „Tabellen“, „Ansichten“,
   „Prozeduren und Funktionen“ und, wo die Datenbank sie hat,
   „Materialisierte Ansichten“, „Sequenzen“, „Trigger“, „Synonyme“,
   „Pakete“.
3. Unter einer Tabelle finden Sie „Spalten“, „Primärschlüssel“,
   „Fremdschlüssel“ und „Indizes“.

Der Inhalt wird gelesen, wenn Sie einen Knoten öffnen; „Aktualisieren“ liest
ihn erneut. Ein Doppelklick auf eine Tabelle oder eine Ansicht öffnet ihre
Daten. Um die Systemobjekte zu sehen, haken Sie **Fenster › Systemobjekte
anzeigen** an. Auch F5 liest den im Navigator gewählten Knoten neu.

Was gelesen wurde, bleibt im Speicher, gemeinsam für Navigator,
Vervollständigung und Suche, und wird nach 10 Minuten erneut aus der
Datenbank gelesen: So werden auch Änderungen anderer Clients sichtbar. Um
die Zeit zu ändern, wählen Sie **Einstellungen › Erweitert**, „Metadaten im
Speicher (Minuten)“, von 0 bis 1440; 0 bedeutet, dass sie nie von selbst
ablaufen. Die Wahl gilt sofort, auch für das, was schon im Speicher ist.
„Aktualisieren“ und in Deer Client ausgeführtes DDL lesen trotzdem neu.

Es gibt zwei Filter:
- das Feld „Verbindungen filtern“ ganz oben schränkt die Liste nach dem
  Namen der Verbindung oder des Ordners ein;
- „Schemas und Tabellen filtern…“ im Rechtsklickmenü der Verbindung blendet
  Schemas und Tabellen aus. Füllen Sie „Schemas einschließen“, „Schemas
  ausschließen“, „Tabellen einschließen“, „Tabellen ausschließen“ aus.

In den Mustern steht `*` für beliebigen Text und `?` für ein Zeichen.
Mehrere Muster werden durch Kommas getrennt, zum Beispiel `vendite*, hr`.
Groß- und Kleinschreibung spielt keine Rolle. Ein leeres „Einschließen“
zeigt alles; „Ausschließen“ hat immer Vorrang. Eine gefilterte Verbindung
trägt das Etikett „Filter“.

Weitere Hilfen: „Zu Lesezeichen hinzufügen“ setzt ein Objekt ganz oben in
den Navigator; die Schaltfläche „Mit Editor verknüpfen“ zeigt im Baum das
Objekt des aktiven Tabs.

Sind mehrere Tabellen ausgewählt (Cmd+Klick, Strg+Klick), verbindet „SQL
generieren › SELECT mit JOIN“ sie über die Fremdschlüssel. Zwei Schlüssel
derselben Tabelle auf dieselbe Tabelle sind zwei Rollen: Die Zieltabelle
erscheint zweimal, mit zwei Aliasen. Auf die übrigen nicht verwendeten Schlüssel Wo der Server den Datenbankwechsel innerhalb derselben Verbindung nicht zulässt, wie bei manchen verwalteten Diensten, öffnet die App je Datenbank eine Verbindung: Bei offener Transaktion wechselt sie nicht und sagt das.
und auf Gruppen von Tabellen ohne Verbindung untereinander (`CROSS JOIN`) weist
ein Kommentar hin.

Hat der Server mehrere Datenbanken mit eigenen Schemas, stehen unter der Verbindung die Datenbanken, und die Objekte jeder einzelnen werden erst beim Öffnen gelesen. Eine Datenbank, die sich nicht öffnen lässt, bleibt mit dem Grund in der Liste: offline, wird wiederhergestellt, nicht verfügbar, keine Zugriffsberechtigung. Systemdatenbanken erscheinen mit **Fenster › Systemobjekte anzeigen**. In „Schemas und Tabellen filtern…“ wählen Sie, welche Datenbanken angezeigt werden, oder nur die des Profils.

Jeder Editor-Tab zeigt seine Datenbank in einer Liste: Ihre Wahl oder ein erfolgreiches `USE` gilt nur für diesen Tab. Bei offener Transaktion fragt der Wechsel nach und schließt sie nicht. Vervollständigung, Beschreibung beim Überfahren und Öffnen folgen der Datenbank der Registerkarte und dreiteiligen Namen. Für Objekte einer anderen Datenbank bietet der Baum weder Anlegen, Strukturänderung, Umbenennen noch Löschen an, und der Quelltext lässt sich nicht ändern.

<a id="le-pagine-di-un-oggetto"></a>

### Die Seiten eines Objekts

Rechtsklick auf ein Objekt, dann „Öffnen“, „Daten öffnen“ oder „DDL
anzeigen“. Es öffnet sich ein Tab mit den Seiten am unteren Rand. Für eine
Tabelle:

| Seite | Was sie zeigt |
| --- | --- |
| „Eigenschaften“ | Spalten, Typen, Standardwerte, Kommentare. |
| „Schlüssel“, „Indizes“ | Primärschlüssel, Fremdschlüssel, Indizes. |
| „Verweise“ | Die Tabellen, die auf diese verweisen. |
| „Trigger“ | Die Trigger der Tabelle. |
| „Abhängigkeiten“ | Was sie verwendet und wovon sie verwendet wird. |
| „Berechtigungen“ | Die vom Treiber beschriebenen Berechtigungen. |
| „Statistiken“ | Zeilen und belegter Speicherplatz. |
| „Diagramm“ | Die Tabelle und ihre Nachbarn. |
| „DDL“ | Die Anweisung, die sie erstellt, mit „Kopieren“ und „Im SQL-Editor öffnen“. |
| „Daten“ | Die Zeilen: siehe [Ergebnisse und Daten](#5-risultati-e-dati). |

![Die Seite Verweise der Tabelle clienti](assets/references-light.png)

Eine Ansicht hat „Eigenschaften“, „Abhängigkeiten“, „Berechtigungen“,
„Statistiken“, „Quelltext“ und „Daten“. Prozeduren und Funktionen haben
„Quelltext“ und „Abhängigkeiten“. Der Quelltext lässt sich bearbeiten:
Ändern Sie den Text, klicken Sie auf „Speichern“, lesen Sie die Vorschau und
klicken Sie auf „Ausführen“.

**Kompilierungsfehler.** Oracle speichert eine Prozedur, ein Package, einen Trigger
oder eine View auch mit Fehlern. Dann meldet die Seite „Quelltext“, dass das Objekt
ungültig ist, und listet die Fehler unter dem Text auf: Ein Klick führt zur Zeile.

Bei Oracle markiert der Navigator ungültige Objekte. „Ungültige Objekte…“ am Schema listet sie mit Grund auf und kompiliert sie in Abhängigkeitsreihenfolge neu, nach Anzeige des SQL; nach einem DDL nennt ein Hinweis die beschädigten Objekte. Ein Klick auf einen Übersetzungsfehler in der Editor-Ausgabe springt zur Zeile.

Im Quelltext von Prozeduren, Funktionen, Triggern und Packages steht links die Codegliederung.

- Der Baum listet Routinen, Variablen, Cursor und Blöcke; gesucht wird nach Namen, ein Klick oder die Eingabetaste springt zur Zeile.
- F12 oder Strg/Cmd+Klick geht zur Deklaration, der ruhende Mauszeiger beschreibt einen Namen, Strg+Leertaste vervollständigt die Namen des Codes, und unter dem Text erscheint die Signatur des Aufrufs.
- Bei Oracle stehen Spezifikation und Rumpf eines Packages in zwei Registern: F4 wechselt zwischen ihnen, „Speichern“ gilt für das offene. „Kompilieren…“ wählt Optimierung, Debug, Warnungen, PL/Scope und native Kompilierung.
- Wurde das Objekt auf dem Server geändert, werden vor dem Speichern beide Texte verglichen. Im Menü „Erstellen“ des Navigators beginnt man mit einer Vorlage oder einem vorhandenen Objekt, mit Vorschau des Codes. Bei offener Verbindung kennen Vervollständigung, Signatur und Beschreibung auch die Routinen, Package-Mitglieder, Synonyme und Typen des Servers (nach `EXEC` erscheinen die Parameter), und der Mauszeiger über einer Spalte zeigt Typ und Tabelle. Im Fenster „Neu …“ ersetzt „Als Vorlage speichern“ die mitgelieferte Vorlage durch deinen Code.
- Mit Oracle benennt „Code ändern“ Variablen, Parameter, Cursor und innere Routinen in ihrem Block um, lagert die Auswahl in eine lokale Prozedur oder Funktion aus, entfernt unbenutzte Variablen und fügt Trace-Ausgaben ein oder entfernt sie. Jede Änderung wird vorab gezeigt und ändert nur den Text: geschrieben wird mit „Speichern“.

Unter Oracle erfordert die Größe von Tabellen eines anderen Schemas
Lesezugriff auf `DBA_SEGMENTS`.

Bei PostgreSQL mit der Erweiterung pldebugger führt «Debuggen» auf der Seite «Quelltext» eine PL/pgSQL-Funktion oder -Prozedur schrittweise aus. F9 oder ein Klick in den Rand setzt einen Haltepunkt, F5 startet und setzt fort, F10 überspringt, F11 springt hinein, Umschalt+F11 heraus, Umschalt+F5 hält an. Am Ende wird die Transaktion zurückgerollt, sofern du nichts anderes wählst. Fehlt eine Komponente oder Berechtigung, erscheint der Befehl für die Serveradministration. Auf PROD ist das Debuggen aus, sofern die Richtlinie es nicht erlaubt. Bedingte Haltepunkte gibt es nicht. Auch das Formular „Ausführen…“ hat „Debug“, das mit den dort eingetragenen Werten startet.

Während eines Halts zeigt der Mauszeiger über einem Namen oder F2 am Cursor den Wert; Records und Arrays lassen sich Feld für Feld öffnen, und seit dem letzten Halt geänderte Werte sind hervorgehoben und mit einem Punkt markiert. F8 fügt den Namen am Cursor zu den überwachten Ausdrücken hinzu, die beim erneuten Öffnen desselben Objekts wieder da sind: Überwacht werden Variablen, Felder und Elemente, keine SQL-Ausdrücke. Strg+F10 führt bis zur Cursorzeile aus. Ein Trigger wird von seiner Seite oder der Seite seiner Funktion aus debuggt, mit einem Test-INSERT, -UPDATE oder -DELETE, das immer zurückgerollt wird.

Mit Oracle nutzt das Debuggen `DBMS_DEBUG` und gilt auch für Unterprogramme eines Packages (F9 im Reiter des Rumpfs) und für Trigger. Nötig sind die Privilegien `DEBUG CONNECT SESSION` und in fremden Schemas `DEBUG` auf das Objekt. Ist die Routine nicht für das Debuggen kompiliert, zeigt die App die Neukompilierungen und führt nur die gewählten aus; beim Schließen listet sie die noch für Debug kompilierten Objekte auf und bietet an, sie zurückzusetzen. Sichtbar sind Variablen, Parameter, Record-Felder und Elemente ganzzahlig indizierter Collections. „An eine externe Sitzung anhängen…“ zeigt den Code, mit dem die andere Anwendung zustimmt: ohne ihn wird nicht angehängt, und beim Schließen der App läuft jene Sitzung innerhalb von 30 Sekunden weiter.

Einschränkung: Nicht alle Datenbanken beschreiben Trigger, Abhängigkeiten
oder Berechtigungen. In diesem Fall weist die Seite darauf hin.
Bei MariaDB werden die Abhängigkeiten aus dem Text der Views ermittelt: Ohne die
Berechtigung `SHOW VIEW` für eine View erscheinen ihre Verknüpfungen nicht.

<a id="creare-modificare-ed-eliminare-oggetti"></a>

### Objekte erstellen, ändern und löschen

Jeder Vorgang zeigt das SQL, bevor er es ausführt, in einem Fenster mit der
„SQL-Vorschau“ und den Schaltflächen „Ausführen“ und „Im SQL-Editor öffnen“.
Die Vorschau gilt als Bestätigung: „Ausführen“ verlangt nur für das, was
löscht, und in geschützten Umgebungen eine weitere. Bei einem Fehler bleibt
das Fenster mit Ihren Eingaben offen, und die Meldung sagt, ob ein Teil der
Anweisungen bereits ausgeführt wurde. Bei Erfolg schließt es sich, und das
Ergebnis erscheint in einem Hinweis. Während der Ausführung hält „Abbrechen“
den Vorgang an, und „Im Hintergrund fortsetzen“ blendet das Fenster aus; es
kommt nur bei einem Fehler zurück.

- **Erstellen**: Rechtsklick auf eine Verbindung oder ein Schema,
  „Erstellen“, dann „Schema erstellen…“, „Ansicht erstellen…“ oder „Sequenz
  erstellen…“. Auf einer Tabelle gibt es „Index erstellen…“.
- **Umbenennen, leeren, löschen**: Rechtsklick auf das Objekt,
  „Umbenennen…“, „Leeren (TRUNCATE)…“ oder „Löschen…“. Beim Löschen können
  Sie „Auch abhängige Objekte löschen (CASCADE)“ anhaken. Das gilt auch für
  mehrere ausgewählte Objekte. Eine Spalte einer Tabelle wird ohne CASCADE
  gelöscht; die einer Ansicht lassen sich nicht löschen. Nach der Änderung
  bleibt der Baum so geöffnet wie zuvor.
- **Tabellen**: „Neue Tabelle…“ auf einem Schema oder „Struktur
  bearbeiten…“ auf einer Tabelle. In den Tabs „Spalten“, „Indizes“ und
  „Fremdschlüssel“ definieren Sie die Tabelle; der Tab „SQL“ zeigt das
  Skript im Dialekt der Datenbank. Klicken Sie auf „Anwenden“ und bestätigen
  Sie. Nach „Anwenden“ arbeitet der Tab mit der Tabelle weiter, wie sie
  jetzt ist, auch wenn sie neu ist oder anders heißt, und das Skript beginnt
  wieder leer. Bleibt ein Skript auf halbem Weg stehen, ist nur noch
  anzuwenden, was fehlt.

Löschen lässt sich nicht rückgängig machen. Leeren löscht alle Zeilen und
lässt sich bei vielen Datenbanken nicht zurücknehmen.

Einschränkungen:
- die Anweisungen, die eine Struktur ändern, werden einzeln nacheinander
  ausgeführt. Schlägt eine fehl, sind die vorherigen bereits ausgeführt: Die
  Meldung nennt die betroffene Anweisung;
- die Reihenfolge der vorhandenen Spalten ändert sich nicht;
- wo eine Datenbank eine Änderung nicht beherrscht, enthält das Skript einen
  Kommentar, der darauf hinweist.

Ein Verbindungsserver lässt sich in Kataloge, Tabellen und Sichten aufklappen; die DDL eines Oracle-Verzeichnisses listet seine Dateien, wo der Server es erlaubt, und sagt es, wenn nicht. Ist ein Ordner nicht lesbar, nennt die Meldung das meist nötige Recht.

<a id="eseguire-procedure-e-funzioni"></a>

### Prozeduren und Funktionen ausführen

Im Navigator öffnet **Ausführen…** auf einer Prozedur, Funktion oder einem Package (PostgreSQL, Oracle, SQL Server, MySQL und MariaDB) ein Formular mit den Parametern. Für jeden wählt man einen Wert, NULL, leeren Text oder den Standardwert. Der Aufruf wird vor der Ausführung angezeigt und kann im Editor geöffnet werden. „Ohne Speichern testen“ setzt alles zurück, außer einem COMMIT innerhalb der Routine. Ausgaben, Cursor und Meldungen erscheinen gemeinsam. Letzte Werte und Testfälle werden gemerkt; als „Vertraulich“ markierte Werte werden nicht gespeichert.

Weitere Aktionen für Objekte, immer mit vorher angezeigtem Befehl:

- **Sequenzen**: Minimum, Maximum, Cache und Zyklus beim Anlegen; „Sequenz ändern…“ und „An eine Spalte angleichen…“, womit sie nach dem höchsten Wert der Spalte neu beginnt.
- **Synonyme** (Oracle und SQL Server): „Synonym erstellen…“ für ein oder mehrere Objekte; bei Oracle auch öffentlich.
- **Oracle**: Ordner für Typen, Logs und Aktualisierungsgruppen, unter der Verbindung Verzeichnisse und öffentliche Synonyme. Über das Menü legt man Datenbank-Links, Verzeichnisse und materialisierte Sichten an, testet einen Datenbank-Link, aktualisiert eine materialisierte Sicht sofort und löscht eine Tabelle mit PURGE, ohne Papierkorb.
- **SQL Server**: Typen, Datenbanktrigger, Partitionsfunktionen und -schemas, Verbindungsserver (anlegen, Anmeldung zuordnen, testen, löschen); Assemblys, Schlüssel und Zertifikate nur lesend.
- Das Kennwort eines Datenbank-Links oder Verbindungsservers wird im Formular eingegeben und erscheint nicht in der Vorschau.
- **Spaltenliste…** auf einem Ordner: Sortieren, Mehrfachauswahl, Eigenschaften, wählbare Spalten (Status, Änderungsdatum, Zeilen, soweit die Datenbank sie liefert) und Filter nach Name, Schema und Datum, unter einem Namen speicherbar.

<a id="vincoli-e-trigger"></a>

### Constraints und Trigger

Bei Oracle, SQL Server und PostgreSQL hat die Registerkarte einer Tabelle die Seite „Constraints“: Sie listet Schlüssel, CHECKs, Fremdschlüssel und Trigger auf und zeigt, ob jeder aktiv und für vorhandene Zeilen geprüft ist.

- Ein CHECK oder UNIQUE hinzufügen, einen Constraint löschen, Constraints und Trigger einzeln oder alle aktivieren und deaktivieren.
- Vor dem Hinzufügen, Aktivieren oder Prüfen sucht das Programm die verletzenden Zeilen und listet sie über der Anweisung auf.
- PostgreSQL deaktiviert keine Constraints; SQL Server deaktiviert nur CHECKs und Fremdschlüssel.

Jede Anweisung wird zuerst angezeigt und läuft nur mit „Ausführen“; Nur-Lesen und geschützte Umgebungen gelten wie sonst.

<a id="partizioni-spazio-e-indici"></a>

### Partitionen, Speicher und Indizes

Bei Oracle und SQL Server hat das Menü von Ordnern, Tabellen, Partitionen und Indizes Formulare, die die Anweisung vor dem Ausführen zeigen.

- Neue Tabelle mit Tablespace oder Dateigruppen, Komprimierung, LOBs, temporär oder indexorganisiert, und partitionierte Tabelle; berechnete Spalten und Identitätsspalten.
- Bitmap-, Ausdrucks-, umgekehrte, komprimierte, unsichtbare und lokale Indizes (Oracle); eingeschlossene Spalten, Filter und Dateigruppe (SQL Server).
- Partitionen: aufteilen, zusammenführen, verschieben, leeren, umbenennen, austauschen und gleitendes Fenster, das bei zweimaliger Ausführung keine Zeilen verliert. Bei SQL Server auch Partitionsfunktionen und -schemas.
- Kostenpflichtige Oracle-Optionen wie die Partitionierung werden erst nach Ankreuzen des Lizenzfelds verwendet.

Eine Tabelle hat die Seiten „Partitionen“ und „Speicherplatz“ und der Designer den Tab „Speicher und Partitionen“ mit den aktuellen Werten: ohne Änderungen schlägt er nichts vor. Fehlende Optionen sind mit Begründung deaktiviert, vor einer Operation siehst du die betroffenen Indizes und die Unterschiede, die einen Austausch verhindern würden, und Indizes lassen sich auch global partitionieren.

<a id="ricerca-nel-testo-e-indici-speciali"></a>

### Volltextsuche und Spezialindizes

Bei SQL Server bietet das Menü einer Datenbank, eines Schemas oder einer Tabelle „Volltextsuche…“: Indizes mit Spalten, Sprache, Schlüssel und Änderungsnachverfolgung, indizierte, ausstehende und fehlerhafte Zeilen sowie die letzte Aktualisierung. Hier werden Indizes und Kataloge angelegt, geändert und gelöscht und die Auffüllung gestartet; jede Anweisung wird vorher angezeigt, und eine vollständige Auffüllung kann den Server belasten. Fehlt die Komponente oder ein geeigneter Schlüssel, nennt das Fenster den Grund.

„Suche testen“ sucht Wörter oder eine Wortfolge und sagt, ob ein Wort ignoriert wird, der Index nachhinkt oder der Text wirklich fehlt.

Das Tabellenmenü hat außerdem „Neuer XML-, JSON- oder Vektorindex…“. Der Navigator listet XML-Schemasammlungen auf, und das DDL einer Tabelle enthält sie samt XML-Indizes. JSON- und Vektorindizes brauchen die neuesten Versionen und sind noch nicht getestet. Bei T-SQL-Engines stellt die Tabellen-DDL auch selektive XML-Indizes wieder her, mit Pfaden und Namespaces.

- Der Tabellendesigner bietet die Typen json und vector an, wo die Serverversion sie kennt, und die Wertanzeige nennt die Dimension eines Vektors.

<a id="il-diagramma-er"></a>

### Das ER-Diagramm

![Ein ER-Diagramm](assets/er-light.png)

1. Rechtsklick auf ein Schema, „ER-Diagramm“.
2. Ziehen Sie die Tabellen, um sie anzuordnen. Ein Doppelklick auf eine
   Tabelle öffnet sie.
3. Verwenden Sie die Leiste: „Verkleinern“, „Vergrößern“, „Einpassen“, „Neu
   anordnen“, „Notiz“ und „Tabelle suchen…“.
4. Zum Exportieren klicken Sie auf „PNG…“, „SVG…“ oder „PDF…“ und wählen
   Sie die Datei.

Von Hand verschobene Tabellen und die Notizen werden pro Schema gespeichert.
„Automatische Anordnung“ verwirft die gespeicherten Positionen und behält
die Notizen.

<a id="versioni-precedenti"></a>

### Frühere Versionen

Nach einer Schreibpause und vor einer Änderung, die viel Text entfernt, wird der Text jedes Editors (auch ohne Datei; Konsolen nicht) auf dem Computer gespeichert. **Frühere Versionen…** (Menü Datei oder Editormenü) listet sie mit Datum und Verbindung auf, durchsucht den Text, vergleicht sie nebeneinander und stellt alles oder den markierten Teil in einem einzigen Rückgängig-Schritt wieder her. Standardmäßig bleiben sie 30 Tage innerhalb von 20 MB; dort ändert man die Grenzen, schließt einen Tab oder eine Verbindung aus und löscht die Versionen. Erkannte Passwörter werden maskiert gespeichert und kommen als `***` zurück.

<a id="confrontare-due-schemi"></a>

### Zwei Schemas vergleichen

1. Wählen Sie **Extras › Schemas vergleichen** oder „Vergleichen mit…“
   im Rechtsklickmenü eines Schemas.
2. Wählen Sie Verbindung und Schema für „Quelle“ und „Ziel“, auch aus
   verschiedenen Verbindungen. Die Seite schlägt das aktuelle Schema vor; die
   Schaltfläche daneben liest die Schemas erneut, falls Sie eines außerhalb
   der App angelegt haben.
3. Wählen Sie die Optionen: „Groß-/Kleinschreibung ignorieren“, „Kommentare
   ignorieren“, „Indizes vergleichen“, „Nur Unterschiede“, „Überzählige
   Tabellen löschen“.
4. Klicken Sie auf „Vergleichen“.

Das Ergebnis ist ein Baum mit hinzugefügten, entfernten, geänderten und
gleichen Tabellen. Daneben sehen Sie die DDL der Tabelle in beiden Schemas
und das „Migrationsskript (Ziel → Quelle)“. Das Skript wird nicht von selbst
ausgeführt: Öffnen Sie es im Editor und prüfen Sie es.

Über dem Skript steht, welche Datenbank es ändert: Verbindung, Datenbank und
Schema des verglichenen Ziels. „Im SQL-Editor öffnen“ öffnet es dort, nie auf
einer anderen Verbindung. Wenn Sie eine Verbindung, ein Schema oder eine Option
ändern, wird das Ergebnis entfernt: Klicken Sie erneut auf „Vergleichen“.

Auch Views, materialisierte Views, Prozeduren, Funktionen, Packages,
Trigger, Sequenzen und Synonyme werden verglichen, soweit die Datenbank sie
kennt. Der Code steht Zeile für Zeile nebeneinander; Leerraum, Kommentare
und Schemaname lassen sich ignorieren, der Inhalt von Texten in
Anführungszeichen nie. Das Kästchen neben einem Objekt (oder die Leertaste)
wählt, ob es ins Ziel übernommen wird. Das Skript folgt der Reihenfolge der
Abhängigkeiten und meldet zirkuläre. Was nicht gelesen werden konnte, wird
aufgelistet, und der Vergleich gilt als unvollständig.
Auch benutzerdefinierte Typen, Oracle-Jobs und MySQL-Events werden verglichen.

In PostgreSQL zählen Vererbung (`INHERITS`), Partitionen und `UNLOGGED`-Tabellen:
Tabellen, die sich darin unterscheiden, gelten unter `STRUCTURE` als geändert.
Das Skript schreibt sie nicht: ein Kommentar nennt die Tabellen, die Sie von
Hand anpassen.

In PostgreSQL sind zwei `serial`- oder Identity-Spalten auch dann gleich,
wenn ihre Sequenzen verschiedene Namen haben, und eine neue Tabelle bekommt
ihre eigene Sequenz. Ein Standardwert, der eine gemeinsame Sequenz verwendet,
bleibt ein Unterschied.

In PostgreSQL bleibt eine berechnete Spalte (`GENERATED ALWAYS AS`) auch im
Skript berechnet und ist nicht gleich einer normalen Spalte mit demselben
Standardwert. Wo die Datenbank sie nicht an Ort und Stelle ändern kann,
entfernt das Skript sie und legt sie neu an, mit dem Schlüssel und den
Indizes, die sie verwenden: Ein Kommentar sagt es, denn ihre
`CHECK`-Bedingungen und Rechte müssen von Hand wiederhergestellt werden. Eine
normale Spalte, die berechnet wird, verliert die von Hand geschriebenen
Werte; eine berechnete, die normal wird, behält ihre, auch wenn sie virtuell
war. In den anderen Systemen ist der Unterschied sichtbar, aber die Formel
schreiben Sie selbst: Das Skript sagt, wo.

Bei einem zusammengesetzten Primärschlüssel zählt auch die Reihenfolge der
Spalten: `CREATE TABLE` schreibt ihn wie in der Quelle, und ein Schlüssel mit
denselben Spalten in anderer Reihenfolge gilt als geändert und wird vom Skript
neu angelegt. Wo die Datenbank ihn nicht ändern kann, sagt das ein Kommentar.

Beim Löschen überzähliger Tabellen entfernt das Skript zuerst die verweisenden
und dann die referenzierten Tabellen. Bilden die Fremdschlüssel einen Zyklus,
sagt das ein Kommentar, und die Einschränkungen werden vor den `DROP TABLE`
entfernt; verweist eine bleibende Tabelle auf eine zu löschende und kann das
Skript die Einschränkung nicht entfernen, warnt ein Kommentar.

In SQLite und DuckDB lässt sich ein Fremdschlüssel nur beim Anlegen der Tabelle
deklarieren: Bei einer neuen Tabelle schreibt ihn das Skript in das
`CREATE TABLE` und legt die referenzierten Tabellen zuerst an. Der Kommentar,
die Tabelle neu aufzubauen, bleibt für bereits vorhandene Tabellen und, in
DuckDB, für Schlüssel, die so nicht geschrieben werden können (ein Zyklus,
referenzierte Spalten, die nicht der Primärschlüssel sind, oder eine Regel, die
das System ablehnt).

Mit „Indizes vergleichen“ zählt auch, was ein Index über seine Spalten
hinaus hat: die `WHERE`-Bedingung, Ausdrücke, die Reihenfolge,
eingeschlossene Spalten. Das Skript schreibt ihn so, wie er ist. Ist das
Ziel eine andere Datenbank, die ihn nicht schreiben kann, sagt das Skript es
in einem Kommentar und behält den vorhandenen Index.

<a id="test-delle-routine"></a>

### Routinetests

„Routinetests…“ (Menü Werkzeuge, oder „Test erstellen…“ per Rechtsklick auf eine Prozedur oder Funktion) speichert Prüfungen zum erneuten Ausführen. Jeder Fall hat Vorbereitung, Aufruf, Aufräumen und Prüfungen eines Werts, der Zeilen eines Ergebnisses, des Inhalts einer Abfrage oder eines erwarteten Fehlers.

Mit Oracle bietet das Fenster zusätzlich „Zeilenprofil“ (Zeit und Ausführungen jeder Zeile, die langsamste zuerst, mit dem Unterschied zum vorherigen Profil), „Profil aller Fälle“ mit dem Filter für nie ausgeführte Zeilen, „Aufrufbaum“ mit Eigen- und Gesamtzeit und „utPLSQL-Suiten…“, das die Suiten des Schemas ausführt und ihre Zahlen meldet. Die Daten des Aufrufs werden zurückgerollt; fehlen Komponenten oder Rechte, erscheint das Skript für die Administration, und nichts wird installiert.

„Aus Ausführung aufzeichnen…“ führt den Aufruf aus und schlägt vor, was geprüft wird. Im Aufruf ist `:out_name` ein Ausgabewert und `:cursor_name` ein Cursor; `${name}` ist eine Variable, und geheime Namen werden nicht gespeichert.

Alles läuft in einer Transaktion, die am Ende zurückgerollt wird. Ein COMMIT in der Routine lässt sich nicht rückgängig machen: Die App warnt vorher und, falls erkannt, auch im Ergebnis, und bestätigt dann das Aufräumen. Ändert sich die Signatur, ist der Fall zu aktualisieren. Im Nur-Lesen-Modus startet er nicht; in Produktion ist eine eigene Wahl nötig.

Eine Suite wird in einer Datei gespeichert und läuft auch von der Befehlszeile mit `--cli test --suite file.json --connection name --report result.xml`; der Bericht ist XML im JUnit-Format, und der Exitcode ist ungleich null, wenn ein Test nicht besteht. Geheime Werte kommen aus den Umgebungsvariablen `DEER_SECRET_name`.

<a id="progettare-un-modello-prima-del-database"></a>

### Ein Modell vor der Datenbank entwerfen

Der Modelldesigner zeichnet Entitäten und Beziehungen, bevor es die
Datenbank gibt, und speichert die Zeichnung in einer Datei `.deermodel`, die
Sie in Git neben dem Code aufbewahren.

1. Wählen Sie **Extras › Modell entwerfen…**.
2. „Entität“ fügt eine Entität hinzu: Name, Beschreibung, Attribute mit
   einem abstrakten Typ (`integer`, `bigint`, `decimal(p,s)`, `double`,
   `text(n)`, `boolean`, `date`, `time`, `timestamp`, `uuid`, `json`,
   `binary`), Pflicht, Schlüssel, Standard; darunter Eindeutigkeitsregeln
   und Indizes. Ein Doppelklick auf eine Entität bearbeitet sie.
3. „Beziehung“ verbindet ein Kind mit einem Elternteil: Kardinalität `1:N`,
   `1:1` oder `N:M`, Attribute des Fremdschlüssels (fehlende werden mit dem
   Typ des Elternteils angelegt), Regel beim Löschen. Eine `N:M` wird zu
   einer Verknüpfungstabelle mit den Primärschlüsseln der beiden Entitäten.
   „Beziehungen…“ listet sie auf, um sie zu bearbeiten oder zu entfernen.
4. „Rückgängig“ und „Wiederholen“ (Strg+Z, Strg+Umschalt+Z) gelten für
   Entitäten, Beziehungen und Notizen; das Verschieben der Entitäten zählt
   nicht als Änderung, die sich rückgängig machen lässt.
5. „Speichern“ (Strg+S) schreibt die Datei. Das JSON ist kanonisch:
   Entitäten und Beziehungen nach Namen sortiert, zwei Speicherungen
   desselben Modells ergeben dieselben Bytes.

„DDL…“ zeigt das DDL für die gewählte Datenbank, mit den Typen dieser
Datenbank (zum Beispiel wird `uuid` auf PostgreSQL zu `UUID` und auf SQLite
zu `CHAR(36)`). Sie können es kopieren oder in einer `.sql` speichern. Um es
anzuwenden, wählen Sie Verbindung und Schema und klicken Sie auf
„Ausführen…“: Das Skript läuft über das Fenster der SQL-Aktionen und wird
erst nach der Bestätigung ausgeführt.

Eine Datenbank kann nicht immer alles, was das Modell verlangt: Trino zum
Beispiel hat weder Schlüssel noch Indizes oder Standardwerte. Dann sagt ein
Hinweis über dem Skript, wie viele Teile verloren gehen, das Skript führt
sie über ihrer Tabelle auf und enthält nur Anweisungen, die die Datenbank
kennt. „Ausführen…“ fragt vorher Tabelle für Tabelle, ob sie ohne diese
Teile entstehen dürfen; mit „Abbrechen“ wird nichts ausgeführt. Ob
`NOT NULL`, Kommentare und einige Typen erlaubt sind, entscheidet dagegen
der Konnektor des Trino-Katalogs, und das zeigt sich erst beim Ausführen.

„Vergleichen…“ vergleicht das Modell mit einem Schema: die zu erstellenden
Tabellen, die nur in der Datenbank vorhandenen und die Unterschiede bei
Spalten, Schlüsseln und Indizes, mit dem Skript, das die Datenbank an das
Modell angleicht. Auch das Skript wird erst nach der Bestätigung ausgeführt, auf
der verglichenen Verbindung und dem verglichenen Schema; danach wird der Vergleich
wiederholt. Wenn Sie Verbindung, Schema, Optionen oder Modell ändern, wird das
Skript entfernt: Klicken Sie erneut auf „Vergleichen“.

„Aus der Datenbank…“ leitet das Modell aus einem vorhandenen Schema ab: Die
Tabellen werden zu Entitäten, die Fremdschlüssel zu Beziehungen, die
eindeutigen Indizes zu Eindeutigkeitsregeln. Typen ohne abstrakten Typ
werden zu `text` und in einem Hinweis aufgelistet.

Ein Index mit einer Bedingung oder ein eindeutiger Index auf einem Ausdruck
kommt nicht in das Modell: Der Hinweis listet ihn auf, und „Vergleichen…“
lässt ihn unberührt.

Die Leiste des Diagramms exportiert auch nach „PDF…“, als Vektorgrafik,
neben PNG, SVG und GraphML.

<a id="progetti-di-database-e-pacchetti"></a>

### Datenbankprojekte und Pakete

**Werkzeuge › Datenbankprojekt…** öffnet ein `.sqlproj`-Projekt als Baum aus Dateien und Objekten; Eingabetaste oder Doppelklick öffnet die Datei im Editor. „Aus Datenbank erstellen…“ schreibt aus der aktuellen Verbindung ein neues Projekt, eine Datei pro Objekt. In Projekten mit Dateiliste folgt die Liste den übernommenen oder entfernten Objekten. Bei „Vergleichen“ kehrt „Die Datenbank ist die Quelle des Vergleichs“ die Richtung zwischen Datenbank und Paket um.

„Verweise prüfen“ meldet genannte, aber fehlende Objekte, Duplikate und fehlende Dateien, mit Sprung zur Zeile. „Erstellen“ nutzt das installierte `dotnet`, nachdem der Befehl gezeigt wurde. „Mit Datenbank vergleichen“ listet die Unterschiede; „Ins Projekt übernehmen“ schreibt nur die Dateien der gewählten Objekte.

Der Reiter „Pakete“ extrahiert, exportiert, importiert, vergleicht und veröffentlicht DACPAC- und BACPAC-Pakete mit dem installierten `sqlpackage`. Vor dem Veröffentlichen liest man Risiken, Änderungen und Skript; Datenverlust braucht eine ausdrückliche Wahl. Es funktioniert mit integrierter Windows- oder interaktiver Microsoft-Entra-Anmeldung: mit einem Kennwort startet der Vorgang nicht, weil es sich nicht sicher übergeben lässt.

<a id="cercare-oggetti-e-dati"></a>

### Objekte und Daten suchen

Ein Objekt nach Namen:

1. Wählen Sie **Navigieren › Datenbank durchsuchen…** (Cmd+Umschalt+D,
   Strg+Umschalt+D).
2. Geben Sie den Namen ein, bei Bedarf mit `*` und `?`.
3. Haken Sie an, wonach gesucht werden soll: „Tabellen“, „Ansichten“,
   „Spalten“, „Prozeduren und Funktionen“. Wählen Sie unter „Wo:“ „Offene
   Verbindungen“ oder „Alle Verbindungen“.
4. Klicken Sie auf „Suchen“. Ein Doppelklick öffnet das Objekt.

Während eine Suche läuft, können Sie den Namen oder die Optionen ändern und
Eingabe oder „Suchen“ drücken: Die vorige Suche hält an, die neue beginnt,
und in der Liste bleiben nur die neuen Ergebnisse. Bei gleichem Namen und
gleichen Optionen wird die Schaltfläche zu „Abbrechen“ und hält die Suche an,
ohne neu zu beginnen.

Einen Text in den Daten:

1. Wählen Sie **Navigieren › Daten durchsuchen…**.
2. Wählen Sie das „Schema“, geben Sie den Text und die „Zeilen pro Tabelle“
   ein.
3. Klicken Sie auf „Suchen“, dann bei der gefundenen Tabelle auf „Abfrage
   öffnen“.

Einschränkung: Die Suche in den Daten liest viele Tabellen und kann lange
dauern. „Abbrechen“ hält sie an.

Das Fenster beginnt mit dem Schema, das im Navigator gewählt ist. Zahlen,
Datumswerte, Enums und JSON werden als Text durchsucht, in der Form, die die
Datenbank liefert; binäre Spalten werden nicht durchsucht. Der Text gilt wörtlich, auch `%` und `_`. „100+“ bedeutet, dass
die Zählung an der Grenze angehalten hat.

Wenn eine Sperre in SQL Server das Lesen verhindert, überspringt die Suche
die Tabelle und zeigt den Fehler in der betreffenden Zeile an. Die Ergebnisse
sind unvollständig. Suche erneut, sobald die blockierende Transaktion beendet
ist.

<a id="la-copia-locale-del-catalogo"></a>

### Die lokale Kopie des Katalogs

Deer Client hält für jede Verbindung eine lokale Kopie der Namen von Schemas, Tabellen, Spalten, Schlüsseln und Routinen. Vervollständigung und Suche überall nutzen sie gleich nach dem Start, auch bei geschlossener Verbindung und ohne Kennwort, etwa um zu finden, wo die Spalte `codice_cliente` vorkommt. Was noch nicht neu gelesen wurde, ist als „nicht geprüft“ mit seinem Alter markiert; die Abfrageanalyse verlässt sich nicht darauf.

Den Platz je Verbindung legen Sie unter Einstellungen › Erweitert fest; bleibt etwas außen vor, sagt es die Suche. Im Menü der Verbindung lässt sich die Kopie abschalten oder löschen. Sie enthält weder Tabellendaten noch Kennwörter.

<a id="cercare-nel-sorgente"></a>

### Im Quellcode suchen

So findest du einen Text in Sichten, Prozeduren, Funktionen, Packages, Triggern und Typen:

1. Wähle **Navigieren › Im Quellcode suchen…**.
2. Gib den Text ein. Möglich sind regulärer Ausdruck, ganzes Wort, Groß-/Kleinschreibung sowie das Auslassen von Kommentaren oder Text in Anführungszeichen.
3. Hake „Datenbank“ an und wähle Verbindung, Schema und Typen; mit einem „Skriptordner“ wird derselbe Text auch in Dateien gesucht. Bei SQL Server lassen sich unter „Datenbanken“ mehrere Datenbanken desselben Servers wählen; bei einem einzelnen Wort sortiert der Server vorab die Objekte aus, die es sicher nicht enthalten.
4. Drücke „Suchen“. Jede Zeile nennt Herkunft, Objekt, Zeilennummer und Kontext; darunter erscheint der Quellcode an dieser Stelle. „Objekt öffnen“ oder ein Doppelklick öffnet das Objekt.

„Status“ und „Geändert seit“ gelten für Oracle, SQL Server und, bei Routinen, MySQL und MariaDB. Verschlüsselte, verschleierte oder nicht erlaubte Objekte stehen unter „Nicht geprüft“. „Speichern…“ behält die Suche, nicht die Quelltexte; „Exportieren…“ schreibt die Treffer als CSV. Systemobjekte werden nur durchsucht, wenn der Navigator sie zeigt.

<a id="trovare-i-dati-personali-regole-e-audit"></a>

### Personenbezogene Daten, Regeln und Überwachung

**Datenbank › Personenbezogene Daten suchen…** liest erst nach «Suchen» eine Stichprobe von Zeilen jeder Tabelle des Schemas (500, wenn nicht geändert) und erkennt E-Mail, Telefon, IBAN, Zahlungskarten und italienische Steuernummern. Eigene Regeln stehen je Zeile als `Name = regulärer Ausdruck`.

Je Spalte sehen Sie den wahrscheinlichen Typ, den Anteil und die Sicherheit, nie die Werte. Eine «nicht geprüfte» Spalte (Rechte, Zeit, Binärtyp, Abbruch) ist keine Spalte ohne sensible Daten, und Zeilen außerhalb der Stichprobe wurden nicht gelesen.

«In der App maskieren» nimmt die Spalten in die Maskierung auf. «Bericht speichern…» schreibt eine CSV mit den direkten Leserechten. Auf SQL Server zeigt «Bezeichnungen auf dem Server speichern…» die Anweisungen und führt sie erst nach Bestätigung aus.

Unter **Verwaltung** listen SQL Server und Oracle Zeilenregeln, maskierte Spalten, Überwachungsregeln und das Überwachungsprotokoll. Das Filterfeld durchsucht die gelesenen Zeilen. Ein leeres Protokoll heißt nicht, dass es keine Zugriffe gab. Auf SQL Server können Sie auch Spalten maskieren oder freigeben, UNMASK erteilen oder entziehen und eine Zeilenregel ein- oder ausschalten: Der Befehl wird vorher gezeigt. Der Datenreiter warnt, wenn eine Tabelle Regeln hat.

- Im Audit-Protokoll lässt sich ein gewählter Zeitraum lesen und fragen, ob eine Tabelle protokolliert wird: Ohne Abdeckung sagt die App nicht «kein Zugriff». «Neue Audit-Regel…» zeigt den Befehl vor der Ausführung. Unter SQL Server probiert «Vorschau und wer nicht sieht…» die Maskierung an wenigen Zeilen, und beim Abschalten einer Zeilenregel wird genannt, wer mehr Daten sieht.

<a id="note-sugli-oggetti"></a>

### Notizen zu Objekten

Eine Notiz erklärt, wofür ein Objekt da ist, woher die Daten kommen, was
man nicht tun sollte. Sie wird in Markdown geschrieben.

1. Rechtsklick auf die Verbindung (die Notiz zur Datenbank), auf ein Schema,
   eine Tabelle, eine Ansicht oder eine Spalte, dann **Notiz…**.
2. Schreiben Sie die Notiz und klicken Sie auf „Speichern“. „Notiz löschen“
   entfernt sie.
   Hat sich die Notiz inzwischen in der Datei geändert, zum Beispiel nach einem
   `git pull`, zeigt der Client die neue Fassung und fragt, bevor er sie ersetzt.

Wo sie gespeichert wird:
- wenn die Verbindung aus einem gemeinsamen Projekt stammt (**Datei › Verbindungen ›
  Gemeinsames Projekt öffnen…**), in der Datei `deer-client.notes.json` im
  Ordner des Projekts, neben `deer-client.project.json`. Committen Sie die
  Datei: Wer dasselbe Projekt öffnet, sieht dieselben Notizen, und nach
  einem `git pull` erscheinen die neuen Notizen von selbst;
- sonst in `notes.json`, im Konfigurationsordner, nur für Sie. Das Fenster
  sagt, welche von beiden es ist.

Wo sie zu sehen ist:
- im Navigator, ein Stift neben dem Namen; der Text im Tooltip;
- in der Vervollständigung des Editors, die erste Zeile neben der Tabelle
  oder der Spalte, die ganze Notiz im Tooltip;
- in der Dokumentation des Schemas (**Extras ›
  Datenbankdokumentation…**), unter dem Titel, unter jeder Tabelle und in
  einer Spalte „Notiz“;
- im Kontext des KI-Assistenten, als Kommentar über der Tabelle oder der
  Spalte. Die Notiz einer maskierten Spalte wird nicht gesendet.

Wo die Datenbank Kommentare kennt (PostgreSQL, Oracle, H2 und andere),
speichert „Auch als COMMENT schreiben…“ die Notiz und schlägt die Anweisung
vor, die sie als Kommentar des Objekts schreibt, ohne die Zeichen des
Markdown. Die Anweisung ist vorher zu sehen und wird nur mit „Ausführen“
ausgeführt. SQLite und SQL Server haben keine Kommentare;
MySQL und MariaDB haben sie auf Tabellen, aber auf Spalten nur, wenn deren
Definition neu geschrieben wird, und dort gibt es den Vorschlag nicht.

<a id="generare-lo-script-di-uno-schema"></a>

### Das Skript eines Schemas erzeugen

**Werkzeuge → Skript erzeugen…**, oder derselbe Eintrag auf einem Schema oder einer Datenbank im Navigator, schreibt das Skript eines Schemas oder aller Schemas: nur Struktur, nur Daten oder beides. Die Vorschau zeigt den Text und eine Zusammenfassung dessen, was nicht lesbar ist, nur teilweise nachgebildet wird oder zirkulär abhängt; dieselbe Liste steht in den Kommentaren am Anfang des Skripts. Nichts wird ausgeführt.

- Man wählt die Objekttypen, die Rechte auf Tabellen und Sichten, **CREATE** oder **DROP und CREATE**.
- Der Schemaname (bei einem einzigen Schema) und der Tablespace oder die Dateigruppe werden beibehalten, entfernt oder ersetzt.
- **Speichern…** schreibt eine einzige Datei oder, mit einer Datei pro Objekt, einen Ordner mit in Abhängigkeitsreihenfolge nummerierten Dateien und dem Hauptskript `00_main.sql`, das alle enthält. Die Daten werden beim Speichern gelesen.
- Bei reiner Struktur lässt sich das Skript auch im Editor öffnen. Zweimaliges Erzeugen desselben Schemas ergibt identische Dateien.
- Benutzer, Rollen, Jobs und Verknüpfungen zu anderen Datenbanken sind nicht enthalten; Berechtigungen auf Routinen schon (PostgreSQL, Oracle, SQL Server).
- **Nur anlegen, wenn nicht vorhanden** ist die dritte Erstellungsart, auch im Menü eines Objekts; **Erstellen als…** öffnet den Quelltext mit neuem Namen im Editor.
- Bei einem anderen, bereits vorhandenen Schemanamen werden dort gleichnamige Objekte übersprungen und in der Zusammenfassung genannt.
- **Momentaufnahme speichern…** schreibt das DDL der Schemas ohne Daten in eine Datei; **Zwei Momentaufnahmen vergleichen…** zeigt die Änderungen, auch ohne Verbindung.
- **In leerem Schema testen…** legt nach Bestätigung die Struktur in einem Schema ohne Objekte an und vergleicht sie mit dem Original. Unter SQL Server enthält das Skript auch CHECK-Einschränkungen und die Zeilenhistorie. Die Dokumentation kann Berechtigungen und alle Schemas zugleich enthalten.
- Ohne **Speicheroptionen** entfallen Tablespaces, Speicherung, Komprimierung und Füllfaktor. Mit einer **Zielversion** listet die Zusammenfassung vor dem Speichern, was diese Version nicht hat.
- **Auf einen anderen Server kopieren…** baut die gewählten Schemas auf einer Verbindung derselben Engine neu auf: Zuerst wird das ganze Skript gezeigt, dann nach Bestätigung Anmeldungen, Benutzer und Objekte angelegt, die Daten kopiert und zuletzt Trigger und Jobs. Von Passwörtern wird nur der Hash kopiert, wo der Server ihn liefert; sonst bleibt ein Kommentar mit `<password>`. Ein vorhandenes Objekt bleibt unberührt. Die Dokumentation einer geplanten Aufgabe enthält alle Objektarten und die Berechtigungen, auch für mehrere Schemas.

Auf einem Objekt im Navigator schreibt **Erstellungsskript** **CREATE** oder **DROP und CREATE** in den Editor oder direkt in eine Datei. Die Datenbankdokumentation führt auch Packages, Trigger, Sequenzen und Synonyme auf.

<a id="4-editor-sql"></a>

## 4. SQL-Editor

<a id="aprire-un-editor"></a>

### Einen Editor öffnen

- **Datei › Neues SQL-Skript** (Cmd+T, Strg+T) erstellt eine `.sql`-Datei
  im Skriptordner. Bleibt sie leer, wird die Datei beim Schließen entfernt.
- Ein geöffnetes Skript, das du im Skripte-Bereich umbenennst (auch durch
  Umbenennen seines Ordners), bleibt im selben Tab, unter dem neuen Namen. Wenn
  du es löschst, behält der Tab den Text, hat aber keine Datei mehr.
- **Datei › Neue SQL-Konsole** (Cmd+Alt+T, Strg+Alt+T) öffnet einen
  Wegwerf-Editor: Er fragt nicht nach dem Speichern und kommt beim nächsten
  Start nicht wieder.
- Rechtsklick auf eine Verbindung, „Neuer SQL-Editor“.

Oben im Editor wählen Sie die Verbindung im Feld „Verbindung…“. Daneben
sehen Sie die Umgebung und das Feld „Schema“: das Schema für Objekte, die
ohne Schema genannt werden.

<a id="codifiche-e-fine-riga"></a>

### Kodierungen und Zeilenenden

Skripte werden in UTF-8 (mit oder ohne BOM), UTF-16 und Einbyte-Kodierungen geöffnet; Binärdateien werden abgelehnt. Bei unsicherer Kodierung fragt die App mit Vorschau. Die Statusleiste zeigt Kodierung und Zeilenende; dort lässt sich mit anderer Kodierung neu öffnen oder speichern und das Zeilenende ändern. Beim Speichern bleiben beide erhalten; ein nicht darstellbares Zeichen stoppt das Schreiben mit Zeile und Spalte. In der Kommandozeile hilft `--encoding`.

<a id="aprire-file-dal-sistema"></a>

### Dateien aus dem System öffnen

Auf das Fenster gezogene Dateien öffnen sich jeweils in einem Tab. Beim Start lassen sich Dateien, `--connection Name` und `--database Name` angeben; läuft die App schon, kommen sie im selben Fenster an. Die Pakete für Linux und macOS melden `.sql`, `.deernb` und Plandateien (`.sqlplan`, `.dcplan`) an, ohne das Standardprogramm zu ändern; unter macOS öffnet der Doppelklick die Datei auch in der laufenden Anwendung. Unter Windows nimmt „Dateien zuordnen…“ im Menü Fenster der installierten Anwendung Deer Client für den aktuellen Benutzer in „Öffnen mit“ auf und entfernt ihn wieder. Dateien über 50 MB werden nicht im Editor geöffnet. Öffnen führt nichts aus.

<a id="menu-delle-schede"></a>

### Tab-Menü

Per Rechtsklick auf den Tab oder über «Datei ▸ Tab» lässt er sich umbenennen (die Datei bleibt), anheften, andere oder rechte Tabs schließen, der Pfad kopieren oder der Ordner zeigen. Angeheftete Tabs stehen vorn, bleiben bei «Alle schließen» und kehren beim Neustart zurück. „In die andere Gruppe verschieben“ oder ein an den rechten Rand gezogener Reiter stellt eine zweite Reitergruppe daneben: Danach lassen sich Reiter zwischen beiden ziehen, und mit dem letzten verschwindet die Gruppe. Name und Anheften gelten auch für Notebooks und Objekte.

Über dasselbe Menü wird das Skript in zwei Ansichten geteilt, übereinander oder nebeneinander, jede mit eigenem Cursor und Bildlauf und einem gemeinsamen Rückgängig: die Editorbefehle verwenden den Cursor der Ansicht, in der Sie sind. Einer Verbindung kann man auch eine Farbe geben: sie erscheint als kleines Quadrat auf dem Tab und neben dem Zeichen der Umgebung, ohne es zu ersetzen. Teilung und Farben sind beim nächsten Öffnen wieder da.

<a id="impostazioni-di-sessione"></a>

### Sitzungseinstellungen

Über «Datei ▸ Tab» (oder das Tab-Menü) wählt man für SQL Server und Oracle die Optionen der Sitzung dieses Tabs. Die Anweisungen werden vorher angezeigt, nach dem Neuverbinden erneut gesendet, und ein Tab mit abweichenden Werten trägt ⚙.

Mit dem Häkchen „Vorgabe für Tabs dieser Verbindung“ gelten die Werte auch für neue Tabs, nach einer Neuverbindung und beim nächsten Öffnen. „Ergebnisse verwerfen“ in der Editorleiste liest alle Zeilen, ohne sie zu behalten, und meldet Zeit und Zeilenzahl; die Bestätigungen sind dieselben wie bei einer normalen Ausführung.

<a id="preferiti-da-tastiera"></a>

### Favoriten per Taste

«Datei ▸ Favoriten per Taste» enthält die Befehle für die ersten neun Favoriten der Verbindung; Tasten vergibt man im Kürzelfenster, das Konflikte meldet. Die Auswahl oder der Name unter dem Cursor wird als Wert des ersten Parameters vorgeschlagen: sichtbar und vor dem Ausführen zu bestätigen.

**Extras › Externe Werkzeuge › Eigene Befehle…** fügt Programme und Objektaktionen hinzu. Ein Programm erhält seine Argumente eines je Zeile, mit den Platzhaltern `{file}`, `{selection}`, `{object}`, `{server}` und `{database}` (keiner für Kennwörter), startet ohne Shell, zeigt die Ausgabe in einem Fenster und lässt sich anhalten; `forbidExternalTools` in der Richtlinie verbietet es, ebenso den Befehl, der ein Terminal im Projektordner öffnet. Eine Aktion ist eine SQL-Anweisung für einen Objekttyp in dessen Navigator-Menü: `{name}` wird zum zitierten Namen; ein Lesezugriff läuft sofort, alles andere wird im Editor gezeigt und von Ihnen ausgeführt. Auch eine Favoritenabfrage kann `{name}` für den Namen unter dem Cursor verwenden; für Prozeduren speichert man den Aufruf als Favorit und weist ihm eine Taste zu.

<a id="confrontare-file-e-cartelle"></a>

### Dateien und Ordner vergleichen

«Datei ▸ Zwei Dateien vergleichen» zeigt sie nebeneinander und bearbeitbar, geänderte Wörter unterstrichen; Leerzeichen, Schreibweise und Kommentare lassen sich ignorieren, ohne Zeichenketten zu ändern, Blöcke kopieren, rückgängig machen und speichern, mit Rückfrage bei externer Änderung. «Zwei Ordner vergleichen» listet gleiche, verschiedene und einseitige Dateien und speichert einen Bericht. Grenze: 2 MB je Datei. „Zwei Texte vergleichen…“ öffnet die beiden Ansichten leer zum Einfügen; „Bericht“ speichert die abweichenden Zeilen auch für zwei Dateien oder Texte.

<a id="eseguire-unistruzione-o-uno-script"></a>

### Eine Anweisung oder ein Skript ausführen

| Um | Tun Sie Folgendes |
| --- | --- |
| Die Anweisung unter dem Cursor oder die Auswahl auszuführen | „Ausführen“ oder Cmd+Eingabe (Strg+Eingabe) |
| Das gesamte Skript auszuführen | Cmd+Umschalt+Eingabe (Strg+Umschalt+Eingabe) |
| In einem neuen Ergebnis-Tab auszuführen | Cmd+Alt+Eingabe (Strg+Alt+Eingabe) |
| Von der Cursorposition bis zum Ende auszuführen | Alt+Umschalt+Eingabe |
| Das Skript mit jedem Ergebnis in einem eigenen Tab auszuführen | Cmd+Alt+Umschalt+Eingabe (Strg+Alt+Umschalt+Eingabe) |
| Die laufende Abfrage anzuhalten | Die Stopp-Schaltfläche oder **SQL-Editor › Abfrage abbrechen** |

Anweisungen werden durch ein Semikolon getrennt. Auch eine Leerzeile genügt,
wenn danach eine andere Anweisung beginnt: Eine Leerzeile vor `WHERE` teilt
ein `DELETE` nicht.

Läuft die Anweisung fünf Sekunden nach dem Abbruch immer noch (der Treiber
oder der Server reagiert nicht darauf), erscheint neben der Stopp-Schaltfläche
„Verbindung schließen…“. Nach einer Bestätigung wird die Verbindung des Editors
geschlossen und wieder geöffnet: Die Anweisung wird unterbrochen und nicht
erneut ausgeführt, und die nicht festgeschriebenen Änderungen der offenen
Transaktion gehen verloren.

Dieselben Einträge finden Sie im Menü **SQL-Editor** und im Rechtsklickmenü
des Editors. Unter dem Editor gibt es drei Tabs: „Ergebnisse“, „Ausgabe“
(eine Zeile pro Anweisung, mit Ergebnis, Zeilen und Dauer) und „Plan“.

Das Skript wird in Anweisungen zerlegt, unter Berücksichtigung von
PL/SQL-Blöcken, des Terminators `/` und der Dollar-Quotes von PostgreSQL. Es
hält bei der ersten Anweisung an, die fehlschlägt.

Ein Skript mit mehreren Abfragen liefert mehrere Tabs: „Ergebnis 1“,
„Ergebnis 2“ und so weiter. Cmd+Alt+Rechts (Strg+Alt+Rechts) wechselt zum
nächsten. Cmd+Umschalt+R (Strg+Umschalt+R) blendet die Ergebnisse ein oder
aus; Cmd+Umschalt+M (Strg+Umschalt+M) maximiert sie.

Um einem Ergebnis einen Namen zu geben, schreibe `-- @name` und den Namen in
einen Kommentar direkt über der Abfrage, ohne Leerzeilen dazwischen:

```sql
-- @name Aktive Kunden
SELECT * FROM clienti;

-- @name Bestellungen im Dezember
SELECT * FROM ordini;
```

Die Tabs heißen dann „Aktive Kunden“ und „Bestellungen im Dezember“. Der Name
gilt nur für die folgende Abfrage; ein langer Name wird auf dem Tab gekürzt und
steht vollständig im Tooltip. Für andere Clients ist es ein normaler Kommentar.

**SQL-Editor › Ausführen › Zeilen der Abfrage zählen** sagt, wie viele Zeilen die
Abfrage liefern würde, ohne sie zu lesen.

<a id="parametri-e-variabili"></a>

### Parameter und Variablen

Eine Abfrage kann Parameter haben: `:nome`, `?` und `${nome}`.

```sql
SELECT * FROM ordini WHERE cliente_id = :cliente AND importo > ?;
```

Wenn Sie sie ausführen, öffnet sich das Fenster „Parameter“. Wählen Sie für
jeden Parameter den Typ und geben Sie den Wert ein:
- „Text“ wird in Hochkommas gesetzt, Hochkommas im Text werden verdoppelt;
- „Zahl“ wird geprüft;
- „NULL“;
- „Ausdruck“ wird unverändert eingesetzt.

Klicken Sie auf „Ausführen“. „Ohne Ersetzung ausführen“ sendet die Abfrage
so, wie sie geschrieben ist. Die Werte bleiben für das nächste Mal im
Arbeitsspeicher.

Eine Variable wird im Skript definiert, mit einer Zeile, die der Client
verarbeitet. Sie lebt im Tab, und ihr Name unterscheidet nicht zwischen
Groß- und Kleinschreibung:

```sql
@set cliente = 2
SELECT * FROM ordini WHERE cliente_id = ${cliente};
```

Der Wert eines `@set` kann die vorher definierten Variablen verwenden, auch in
einem Text in Hochkommas: Nach `@set anno = 2026` hat
`@set inizio = '${anno}-01-01'` den Wert `'2026-01-01'`. In einer Anweisung
dagegen bleibt Text in Hochkommas, wie er ist: Schreiben Sie `${inizio}` ohne
Hochkommas. In einem `@set` bleibt ein noch nicht definierter Name, wie er
geschrieben ist.

Einschränkung: Parameter und Variablen werden vor der Ausführung im Text
ersetzt. Es sind keine Parameter des Treibers.

Zwischen den Zeilen mit `@set`, `@include` und `@export` dürfen Leerzeilen
und Zeilen- oder Blockkommentare stehen.

In einem Skript führt `@include other.sql` an dieser Stelle eine andere Datei
aus, und `@export ordini.csv` schreibt das Ergebnis der nächsten Anweisung in
die Datei. Ein relativer Pfad beginnt im Ordner der Datei, die den Befehl
enthält, auch wenn diese Datei von einer anderen eingebunden wird.

<a id="script-di-sqlplus-e-di-sqlcmd"></a>

### Skripte von SQL*Plus und sqlcmd

Für Oracle oder SQL Server geschriebene Skripte laufen ohne Nachbearbeitung, mit «Als Skript ausführen…» im Kontextmenü des Editors oder aus dem Fenster zum Ausführen eines Skripts. Unter Oracle öffnet auch «Skript ausführen» dieses Fenster, wenn der Text Befehle oder Variablen von SQL*Plus enthält.

- Oracle: `@`, `@@`, `START`, `DEFINE`, `UNDEFINE`, `&name`, `&&name`, `ACCEPT`, `PROMPT`, `SET` (DEFINE, SERVEROUTPUT, ECHO, FEEDBACK), `SPOOL`, `EXEC`, `DESC`, `SHOW ERRORS`, `WHENEVER SQLERROR`, `REM`, `CONNECT`, `EXIT`.
- SQL Server, mit eingeschaltetem «sqlcmd-Modus»: `:setvar`, `$(name)`, `:r`, `:connect`, `:on error`, `:out`, `:exit`. `GO 5` wiederholt den Stapel fünfmal, auch ohne den Modus.
- Vor dem Start sieht man mit Zeilennummer fehlende Dateien, nicht unterstützte Befehle, Dateien, die überschrieben werden, und auszufüllende Variablen. `CONNECT` verwendet nur den Namen einer gespeicherten Verbindung: ein Kennwort im Text wird verworfen. `HOST` und `!!` werden nie ausgeführt.

Dieselben Skripte laufen auf der Kommandozeile mit `--sqlcmd` und `--define name=wert`. Bei Oracle deklariert `VARIABLE` Parameter, die als `:name` verwendet und mit `PRINT` angezeigt werden, auch Cursor; `COLUMN` (HEADING, FORMAT, NOPRINT), `BREAK ON` und `TTITLE`/`BTITLE` wirken in der Textausgabe.

<a id="completamento"></a>

### Vervollständigung

![Die Vervollständigung der Spalten](assets/completion-light.png)

Drücken Sie Strg+Leertaste, auf jedem System. Auf und Ab wählen aus, Eingabe
oder Tab fügen ein, Esc schließt. Die Vervollständigung schlägt Schemas,
Tabellen, Spalten mit Typ, Schlüsselwörter und `JOIN` aus den
Fremdschlüsseln vor.

Sie öffnet sich beim Tippen auch von selbst: direkt nach einem Punkt, ab dem
dritten Buchstaben eines Namens und dort, wo ein Tabellenname hingehört (nach
`FROM`, `JOIN`, `INSERT INTO`, `UPDATE`), schon ab dem ersten. Das ist
standardmäßig eingeschaltet: Zum Ausschalten entfernen Sie den Haken bei
„Vervollständigung beim Tippen öffnen“ unter
**Einstellungen › Editor**.

Der Mauszeiger auf einer Tabelle zeigt deren Spalten. Cmd+Klick (Strg+Klick)
öffnet sie.

<a id="correzioni-rapide-e-rinomina"></a>

### Schnellkorrekturen und Umbenennen

Alt+Eingabe (oder das Zeichen `*` am Rand) zeigt die Korrekturen an der Cursorposition. Sie ändern nur den Text, werden mit einem einzigen Rückgängig aufgehoben und führen nichts auf der Datenbank aus.

- `*` ausschreiben, Spalten qualifizieren (die Spalten des Katalogs müssen geladen sein), Alias hinzufügen.
- «= NULL» wird zu «IS NULL»: das Ergebnis kann sich ändern, und die App sagt es.
- Durch Komma getrennte Tabellen werden zu JOIN; die Nummer im ORDER BY wird zum Spaltennamen.
- F2 benennt einen Alias, eine CTE oder einen Spaltenalias um, nur an den echten Verwendungen.

Bei mehr als einer Änderung werden zuerst die Unterschiede gezeigt. In anderen Dialekten als PostgreSQL, Oracle und SQLite bleiben nur Alias hinzufügen, «IS NULL» und die Nummer im ORDER BY.

<a id="formattare"></a>

### Formatieren

Klicken Sie auf „Formatieren“ oder drücken Sie Cmd+Umschalt+F
(Strg+Umschalt+F). Die Optionen stehen unter
**Einstellungen › SQL-Formatierung**: „Schlüsselwörter in Großbuchstaben“
und „Einrückung (Leerzeichen)“, mit einer Vorschau.
Die Zeilen der Befehle `@set`, `@include` und `@export` bleiben so, wie sie
geschrieben sind.

Cmd+/ (Strg+/) kommentiert die Zeilen ein oder aus; Cmd+Alt+/ (Strg+Alt+/)
tut dies als Block. „Großbuchstaben“ und „Kleinbuchstaben“ finden Sie im
Rechtsklickmenü.

Mit einer Oracle- oder SQL-Server-Verbindung werden auch Blöcke, Prozeduren, Funktionen, Packages, Typrümpfe und Trigger eingerückt; Blöcke anderer Systeme bleiben wie geschrieben. Lässt sich nicht beweisen, dass das Ergebnis gleich ist, oder ist der Code unvollständig, bleibt der Text unverändert und das Protokoll nennt die Zeile. Zwischen `-- @formatter:off` und `-- @formatter:on` wird nichts geändert.

Auf derselben Seite richten Sie Parameter und Zuweisungen aus, ändern nur die Groß-/Kleinschreibung, testen die Einstellungen am eigenen Code und speichern benannte Profile. „Im Projekt speichern“ schreibt `.deer-format.properties` in den Skriptordner: Das gilt für das ganze Team und auch für die Kommandozeile ([CLI.md](CLI.md)).

**Bearbeiten › Dateien formatieren…** nimmt Dateien oder einen Ordner, zeigt jede Datei vorher und nachher und schreibt nur mit „Schreiben“ und Bestätigung.

<a id="piano-di-esecuzione"></a>

### Ausführungsplan

![Der Ausführungsplan](assets/plan-light.png)

1. Setzen Sie den Cursor auf die Anweisung.
2. Klicken Sie auf „Plan“ oder drücken Sie Cmd+E (Strg+E).
3. Der Tab „Plan“ zeigt einen Baum mit „Operation“, „Kosten“, „Geschätzte
   Zeilen“, „Tatsächliche Zeilen“ und „Details“ und darunter den Text.

**SQL-Editor › Plan mit Ausführung (ANALYZE)** (Cmd+Umschalt+E,
Strg+Umschalt+E) misst tatsächlich. Der Client warnt und verlangt eine
Bestätigung, denn:
- die Anweisung wird tatsächlich ausgeführt;
- ändert die Anweisung Daten, werden die Änderungen am Ende zurückgenommen;
- was nicht transaktional ist, etwa eine Sequenz, wird nicht zurückgenommen.

Bei SQLite und anderen Datenbanken, die nur einen geschätzten Plan liefern,
zeigt der Befehl einen Hinweis in „Ausgabe“. Über „Plan“ sehen Sie die Schätzung.

Den Baum gibt es, wenn die Datenbank einen strukturierten Plan liefert.
Andernfalls bleibt der Text.

Aus dem Menü „Ausführung“: „Mit Statistiken ausführen…“ warnt, führt die Anweisung auf einer eigenen Verbindung aus, rollt sie zurück und stellt die letzten fünf Messungen nebeneinander (CPU, Zeiten, Lesevorgänge, Redo, Sortierungen, Roundtrips und Bytes; mit SQL Server die Lesevorgänge je Tabelle; „—“, wenn die Engine den Wert nicht liefert). Mit Oracle schaltet „Mit Sitzungs-Trace ausführen…“ den Trace nur für diesen Lauf ein und nennt die Datei, und „Plan aus dem Serverspeicher…“ liest den Plan einer bereits ausgeführten Anweisung, ohne sie zu wiederholen. „Plan einer Abfrage aus dem Verlauf…“ fragt den geschätzten Plan einer früheren Abfrage ab: mit einem fixierten Plan werden beide verglichen, wobei ähnliche Operationen auch dann gepaart werden, wenn ein Schritt hinzugekommen ist.

<a id="perché-queste-righe"></a>

### Warum diese Zeilen?

„Ausführen → Warum diese Zeilen?“ zerlegt das aktuelle SELECT in Schritte: Ausgangstabelle, JOINs, WHERE-Bedingungen, Gruppierung, DISTINCT und Begrenzung; CTEs werden in der Auswahlliste gewählt. Das SQL jeder Zählung ist vor dem Start sichtbar. „Zählen“ liest über eine zweite Verbindung innerhalb des Zeitlimits, und „Anhalten“ behält die bereits gezählten Schritte. Der Schritt, der alle Zeilen entfernt, und die vervielfachenden Schritte sind fett, mit den möglichen Ursachen und ihrem SQL; „Beispielzeilen“ zeigt, was verworfen oder wiederholt wird. UNION, rekursive CTEs, durch Kommas getrennte Tabellen und Abfragen mit Funktionen, die Daten ändern könnten, werden nicht zerlegt.

Bei Oracle und SQL Server zeigt der gemessene Plan für jede Operation echte Zeilen, Ausführungen, Zeit und Lesezugriffe, soweit der Server sie liefert. „Abweichung“ markiert die Operationen, deren echte Zeilen mindestens zehnmal mehr oder weniger als geschätzt sind. Bei Oracle braucht es SELECT auf V_$SESSION und V_$SQL_PLAN_STATISTICS_ALL.

„Gemessenen Plan einbeziehen“ in der Editorleiste erfasst die Pläne während der normalen Ausführung: die Anweisung erreicht den Server nur einmal, Änderungen folgen der Transaktion des Tabs, und jede Anweisung, auch innerhalb einer Prozedur, erhält ihren Plan mit Zeit und Zeilen. Auf SQL Server mit der Berechtigung SHOWPLAN und auf Oracle mit SELECT auf die Sichten V$SQL, V$SQL_PLAN_STATISTICS_ALL, V$OPEN_CURSOR und V$SESSION: dort wechselt die Sitzung für die Anweisung auf statistics_level ALL und danach zurück auf TYPICAL. Der schwerste Plan steht oben in der Liste; höchstens 100 Pläne werden behalten, und eine Abfrage mit mehr als 10.000 Zeilen wird ein zweites Mal ausgeführt, damit alle geblättert werden können (ändernde Anweisungen werden nie wiederholt). Bei PostgreSQL, MySQL, MariaDB und den anderen Datenbanken, die einen Plan messen, gilt der Schalter nur für lesende Abfragen, die zweimal ausgeführt werden.

Im Menü der Ausführungsfunktionen bewahrt „Plan speichern…“ den Plan mit Verbindung und Serverversion auf und entfernt auf Wunsch die in der Abfrage geschriebenen Werte; bei SQL Server lässt sich auch die XML-Datei der Engine speichern. „Plan öffnen…“ öffnet ihn ohne Verbindung: mit einem fixierten Plan öffnet sich der Vergleich mit den Unterschieden bei Zeilen, Zeiten und Eigenschaften.

Der Reiter «Diagramm» zeigt dieselben Operationen als verbundene Kästen, mit
dickeren Linien, wo mehr Zeilen fließen. Die Pfeiltasten führen zum Eltern-,
Kind- und Geschwisterknoten; es gibt Zoom, Suche, «Teuerste» und PNG-Export.
Warnungen und Kosten stehen als Text und Rahmen da. Sind mehrere Anweisungen
markiert, hat der geschätzte Plan je ein Diagramm mit seinem Gewicht.

Bei SQL Server liest «Live-Plan», im Menü des Editors und im Sitzungsmonitor,
über eine eigene Verbindung die Zeilen jeder Operation, während die Abfrage
läuft. Nötig ist die Berechtigung VIEW SERVER STATE. Das Schließen des Fensters
beendet das Lesen, nicht die Abfrage.

<a id="consigli-per-una-query"></a>

### Ratschläge für eine Abfrage

Der Ratgeber liest den Plan und sagt in einfachen Worten, warum eine Abfrage
langsam ist und was zu tun ist. Er liest die Pläne von PostgreSQL und Oracle.

1. Setzen Sie den Cursor auf die Anweisung.
2. Wählen Sie **SQL-Editor › Ratschläge für diese Abfrage…** oder denselben
   Eintrag im Rechtsklick-Menü. Er öffnet sich auch aus **Langsame
   Abfragen**, mit „Ratschläge“.
3. Das Fenster liest den Plan, ohne die Abfrage auszuführen, und zeigt eine
   Karte pro Problem:
   - **Tabelle vollständig gelesen**: eine große Tabelle, die ganz gelesen
     wird, um wenige Zeilen davon zu behalten;
   - **Falsche Schätzung**: Die Datenbank erwartete eine ganz andere Anzahl
     von Zeilen als die tatsächliche;
   - **Sortierung auf der Festplatte**: Der Arbeitsspeicher hat nicht
     gereicht;
   - **Join durchläuft dieselben Zeilen mehrfach**: ein verschachtelter Join
     ohne Index auf der Spalte des Joins.

Wo ein Index helfen würde, zeigt die Karte seine Anweisung und eine
Schätzung. Wenn in der Datenbank die Erweiterung `hypopg` installiert ist,
wird der Index ausprobiert, ohne ihn zu erstellen: Die Karte sagt, um wie
viel die geschätzten Kosten sinken und wie viel Platz der Index belegen
würde, oder dass die Datenbank ihn nicht verwenden würde. Ohne `hypopg`
stammt die Schätzung aus den gelesenen und behaltenen Zeilen.

Falsche Schätzungen und Sortierungen auf der Festplatte sieht man nur durch
Messen: „Messen durch Ausführen der Abfrage“ führt sie nach einer
Bestätigung wirklich aus und gilt nur für lesende Abfragen.

Bei Oracle sammelt das Messen durch Ausführen die Statistiken der letzten Ausführung (`V$SQL_PLAN_STATISTICS_ALL`) und meldet auch falsche Schätzungen und Sortierungen auf der Platte; nötig ist SELECT auf `V_$SESSION` und `V_$SQL_PLAN_STATISTICS_ALL`. Indizes werden nur mit dem Test eines unsichtbaren Index erprobt, der weiter unten beschrieben ist. Die Zeilenzahl stammt aus den Statistiken: Fehlen sie, erfasse sie, sonst wird ein vollständiges Lesen eventuell nicht gemeldet.

Bei SQL Server liest der Ratgeber den Plan im XML-Format, auch aus **Langsame Abfragen** und für die Optimierung mit KI. Er meldet außerdem teure Operatoren, implizite Konvertierungen, fehlende Statistiken, auf die Festplatte ausgelagerte Vergleiche (nur beim Messen) und die Indizes, die laut Plan fehlen. «Fehlende Indizes des Servers» liest die Sichten des Servers: Ähnliche Vorschläge werden zusammengefasst, mit den vorhandenen Indizes verglichen, und es wird angezeigt, wann es genügt, einen zu erweitern, und seit wann die Zähler gelten; beim Neustart werden sie zurückgesetzt. Nötig ist die Berechtigung `VIEW SERVER STATE`. Die Vorschläge wählen nicht die beste Spaltenreihenfolge und berücksichtigen die Schreibkosten nicht.

Eine Umformulierung, zum Beispiel `NOT IN` mit einer Unterabfrage, die zu
`NOT EXISTS` wird, erscheint als Unterschied. „Im Editor vorschlagen“ bringt
sie auf die Anweisung: Sie gelangt nur in den Text, wenn Sie sie mit Tab
annehmen. Lesen Sie den Hinweis zu den `NULL`, bevor Sie sie annehmen.

Neben `NOT IN` schlägt der Ratgeber `IN` zu `EXISTS` oder `JOIN`, `EXISTS` zu `IN` und `OR` zu `UNION ALL` vor und nennt die Regel jeder Variante; `NOT IN` ist als nicht sicher gleichwertig markiert. «Zeiten vergleichen» stellt neben das Original die Varianten und die, die Sie unter «Von Hand geschriebene Variante» schreiben, entfernt die mit demselben Plan und öffnet den Zeittest, der nur Lesezugriffe und erst nach Bestätigung ausführt.

Der Ratgeber führt nie einen Vorschlag aus. „Im Editor öffnen“ öffnet die
Anweisung in einem Editor, und Sie führen sie selbst aus. Von jeder Karte
gelangen Sie zur **Indexanalyse** der Tabelle.

Die Analyse schlägt nur dann vor, einen Index zu löschen, wenn ein anderer
mit Sicherheit dasselbe leistet: dieselben Spalten, dieselbe
`WHERE`-Bedingung, dieselben Optionen. Zwei eindeutige Indizes mit
verschiedenen Bedingungen bleiben beide. Sagt die Datenbank zu wenig über
einen Index, schlägt die Analyse ihn nicht vor.

Für einen Index „Nie verwendet“ sind keine Lesezugriffe verzeichnet. Ist er
aber der letzte, der einen Fremdschlüssel stützt, schlägt die Analyse ihn
nicht vor: Er würde gleich danach wieder gebraucht.

Der Berater schlägt auch vor, eine für jede Zeile wiederholte Aggregat-Unterabfrage mit einem `LEFT JOIN` vorab zu berechnen. Bei SQL Server und Oracle ergänzt der Zeitvergleich Varianten mit Hints und behält nur die mit einem anderen Plan. Wird eine sehr große Tabelle vollständig gelesen, kann eine Karte vorschlagen, einen Columnstore-Index, eine materialisierte oder indizierte Sicht oder eine Partitionierung zu prüfen, mit einem zu ergänzenden Skript: Es läuft nie von selbst, und wo eine kostenpflichtige Option nötig ist, erscheint es erst, nachdem du die Lizenz bestätigt hast.

<a id="storia-delle-query"></a>

### Abfrageverlauf

Mit SQL Server 2016 und neuer sowie mit Azure SQL liest **Verwaltung → Abfrageverlauf…** (auch aus **Langsame Abfragen**) den Verlauf, den der Server im Query Store aufbewahrt. Oben steht der Zustand: ob die Erfassung ein, aus oder schreibgeschützt ist und warum, der belegte Speicher und der abgedeckte Zeitraum.

- **Einschalten und anpassen…** und **Verlauf leeren…** zeigen das SQL und führen es erst nach Bestätigung aus; bei schreibgeschützten Verbindungen kann man nur lesen. Ist der Speicher voll, verdoppelt **Skript vorschlagen…** ihn und schaltet die Erfassung wieder ein.
- **Rangliste**: in einem gewählten Zeitraum nach Dauer, CPU, Lesevorgängen, Schreibvorgängen, Speicher oder Ausführungen, als Summe, Mittelwert oder Maximum. Man sucht nach Text oder Kennung und zeigt nur Abfragen mit stark schwankenden Zeiten oder nur verfolgte; die Liste der verfolgten bleibt auf dem Computer und enthält nur Kennungen.
- **Verbrauch im Zeitverlauf**: Wo Daten fehlen, ist die Linie unterbrochen und der Abschnitt darunter aufgeführt. Ein Klick auf einen Punkt wählt das Intervall, mit Umschalt wird es erweitert.
- **Wartezeiten** (ab 2017): die Kategorien im Zeitverlauf und die Abfragen, die sie verursachen.
- **Verlauf und Pläne** einer Abfrage (Doppelklick): die verwendeten Pläne, wann der meistgenutzte gewechselt hat, und zwei Pläne nebeneinander.

Die Registerkarte **Indexnutzung** zeigt je Index Suchvorgänge, Scans, Tabellenzugriffe, Aktualisierungen und seit wann beobachtet wird, soweit die Datenbank sie zählt (PostgreSQL, SQL Server, MySQL, MariaDB und Oracle). Auch bei Oracle werden Indizes ohne Zugriffe als «Nie verwendet» vorgeschlagen.

<a id="storia-delle-prestazioni"></a>

### Leistungsverlauf

Im Menü **Administration** einer Oracle-Verbindung zeigt **Leistungsverlauf…**, was früher passiert ist. Beim ersten Mal fragt Deer Client, ob die Datenbank für das Diagnostics Pack lizenziert ist: ohne Ja wird keine View gelesen, die es erfordert, und nur Statspack verwendet, das bereits installiert sein muss. Die Wahl wird je Verbindung gespeichert, lässt sich mit **Quelle ändern…** ändern oder widerrufen, und die Administratorrichtlinie kann sie verbieten.

- Ziehe auf der Zeitleiste, um das Intervall zu wählen, oder nutze die beiden Listen. Ein Intervall über einen Neustart hinweg wird abgelehnt.
- **Bericht** zeigt den AWR-Bericht des Servers oder mit Statspack eine Zusammenfassung der Summen; **Speichern…** schreibt ihn in eine Datei.
- **Vergleich** stellt zwei Intervalle je Sekunde gegenüber, die Zeitunterschiede zuerst.
- Mit Lizenz gruppiert **Sitzungsaktivität** die Stichproben nach Wartezustand, Abfrage, Benutzer, Programm und Objekt, filtert bei jedem Schritt und öffnet den damaligen Plan.
- Mit Lizenz startet **Automatische Diagnose** ADDM und liest die Ergebnisse, und ein Intervall lässt sich als Referenz schützen. Jeder Befehl wird zuerst gezeigt und muss bestätigt werden; im Nur-Lese-Modus gibt es ihn nicht.

<a id="errori"></a>

### Fehler

![Ein im Editor markierter Fehler](assets/error-light.png)

Wenn eine Anweisung fehlschlägt:
- die Anweisung wird unterstrichen, und die Fehlerposition wird markiert,
  wenn die Datenbank sie nennt;
- der Rand markiert die Zeile;
- der Tab „Ausgabe“ zeigt die Meldung der Datenbank nach ✗.

<a id="controllo-del-t-sql"></a>

### T-SQL-Prüfung

Bei einer SQL-Server-Verbindung markiert der Editor beim Tippen sichere Fehler und sagt, was er erwartet hat. Er erkennt durch `GO` getrennte Stapel, Blöcke, Variablen und die temporären Tabellen des Skripts. Es ist keine vollständige Grammatik: Der Server kann auch Unmarkiertes ablehnen.

- Eine nicht deklarierte oder nach einem `GO` verwendete Variable wird an Ort und Stelle unterstrichen.
- Eine Anweisung unbekannter Form erhält nur den Hinweis „nicht erkannte Form“.
- **Ausführung › Auf dem Server prüfen** sendet das Skript über eine eigene Verbindung mit `SET PARSEONLY ON`: Nichts wird ausgeführt, die Fehler erscheinen auf den Zeilen.
- Der Server prüft nur die Syntax, nicht die Objektnamen.
- Ein Skript mit `PARSEONLY`, `NOEXEC` oder `FMTONLY` wird nicht gesendet. Lässt die Antwort auf sich warten, schließt „Abbrechen“ diese Verbindung.

<a id="simulazione"></a>

### Simulation

Mit eingeschalteter Simulation erreicht, was Sie im Editor ausführen, die Datenbank nicht: eine simulierte Welt antwortet, mit falschen, aber stimmigen Zeilen, die ein KI-Modell auf diesem Computer nur aus dem Schema der Tabellen erfindet. Sie dient dazu, Abfragen auf einer Produktionsdatenbank zu testen, ohne ihre Daten zu sehen, für Demos und Schulungen, um Abfragen zu schreiben, bevor es Daten gibt, und um Bildschirmfotos zu teilen.

- Sie wird pro Verbindung mit „Simulation“ in der Editorleiste eingeschaltet oder über Datenbank › Simulation › Simulation der Verbindung; sie gilt für alle Tabs der Verbindung und schaltet sich nie von selbst ein.
- Der Tab trägt das Zeichen SIM und einen violetten Streifen, über dem Editor steht das Banner, und Ergebnisse, Verlauf, Exporte und Kopien sind als „simuliert“ markiert.
- `INSERT`, `UPDATE`, `DELETE` und DDL ändern nur die simulierte Welt, und das nächste `SELECT` sieht es; „Simulation zurücksetzen“ beginnt von vorn, „Ausschalten“ kehrt zur echten Datenbank zurück.
- Das Modell erhält das Schema und die schon simulierten Zeilen, nie Daten aus der Datenbank, und es läuft auf diesem Computer.
- Wenn Sie nichts anderes gewählt haben, erfindet das integrierte Modell Deer AI SQL die Zeilen, dasselbe wie bei „Korrigieren“. Beim ersten Mal fragt die App, ob sie es herunterladen soll; bei Nein bleibt die Simulation eingeschaltet, und das Banner bietet „Modell herunterladen“ an. Das Banner zeigt auch, wenn das Modell heruntergeladen oder gestartet wird, mit „Abbrechen“.
- Das integrierte Modell ist für SQL trainiert, nicht zum Erfinden von Daten: Die Zeilen wirken vielleicht wenig realistisch. Schlüssel und Verweise zwischen Tabellen vergibt die App, und eine Tabelle mit vielen Spalten erhält weniger Zeilen.
- In „Einstellungen…“ wählen Sie zwischen dem integrierten Modell und einem eigenen Dienst auf diesem Computer (mit Ollama `http://localhost:11434/v1`) mit seinem Modell, die Zeilen pro Tabelle und den Seed. Ein schon eingerichteter Dienst bleibt in Gebrauch.

Die Zahlen einer Tabelle sind Schätzungen: Die Simulation liest aus dem Katalog, wie viele Zeilen die Tabelle wirklich hat (bei SQLite `ANALYZE` auf der Datenbank ausführen, außerhalb der Simulation), und bringt `COUNT(*)` auf einer einzelnen Tabelle, mit oder ohne `WHERE`, sowie die von `UPDATE` und `DELETE` betroffenen Zeilen auf diesen Maßstab. Raster und Ausgabe zeigen „≈ geschätzt“ neben der Zahl der Stichprobe, und die Ausgabe nennt einmal pro Tabelle die Statistik, aus der die Schätzung stammt. Joins, `GROUP BY`, Summen und andere Aggregate bleiben im Maßstab der Stichprobe, und der Text sagt es; ohne Statistiken (eine Engine, die keine liefert, eine nie analysierte Tabelle) sind alle Zahlen die der Stichprobe. Ein `INSERT` zählt eine Zeile nach der anderen, und „Simulation zurücksetzen“ beginnt von vorn.

Eine Abfrage, die die simulierte Welt nicht ausführen kann, weil sie eine Funktion nur der echten Engine nutzt, beantwortet das Modell mit den simulierten Zeilen: die Ausgabe sagt es, und Summen können ungenauer sein. Eine Antwort des Modells, die das Schema nicht einhält, wird einmal wiederholt, dann erscheint ein Fehler: nie widersprüchliche Daten.

<a id="controllo-del-codice"></a>

### Codeprüfung

„Werkzeuge ▸ Codeprüfung…“ sucht versteckte Fehler in PL/SQL. Der Code wird nur gelesen, nie ausgeführt.

- Quellen wählen: „Objekte lesen“ für das Schema der Verbindung (auch nur einzelne Objekte), oder „Ordner…“ für Dateien.
- „Analysieren“ zeigt die Befunde mit ihrem Risiko, die Metriken (Zeilen, Komplexität, Tiefe) und was nicht analysiert werden konnte, mit Zeile.
- Um einen Befund zu ignorieren, `-- lint:ignore Regel: Grund` in seine Zeile oder die davor schreiben. Ohne Grund gilt es nicht.
- Im Reiter „Regeln“ Regeln abschalten, Beispiele lesen, eigene Text- oder Strukturregeln schreiben und sofort testen und den Satz als Datei für das Team speichern.
- „Basis speichern…“ hält die heutigen Befunde fest; „Nur neue seit…“ zeigt nur Hinzugekommenes, auch wenn Zeilen verschoben sind.
- „HTML-Bericht…“ speichert Befunde und Metriken auf dem Computer. Für die Befehlszeile gibt es `analyze`.
- Im Reiter „Pläne“ holt „Geschätzte Pläne prüfen“ vom Server den Plan der SQL-Anweisungen im Code und meldet Full Scans und kartesische Produkte, ohne sie auszuführen.

<a id="trovare-e-sostituire"></a>

### Suchen und ersetzen

1. Drücken Sie Cmd+F (Strg+F) zum Suchen, Cmd+Alt+F (Strg+Alt+F) zum
   Ersetzen.
2. Geben Sie den Text ein. Die Optionen sind „Groß-/Kleinschreibung
   beachten“, „Ganzes Wort“ und „Regulärer Ausdruck“.
3. Eingabe springt zum nächsten Treffer, Umschalt+Eingabe zum vorherigen.
   Auch F3 und Umschalt+F3 funktionieren.
4. „Ersetzen“ ändert den aktuellen Treffer, „Alle ersetzen“ alle.
5. Esc schließt die Leiste.

Cmd+L (Strg+L) springt zu einer Zeile. Cmd+Alt+O (Strg+Alt+O) zeigt die
„Skriptgliederung“: die Liste der Anweisungen. Ein Klick führt zur
Anweisung.

<a id="righe-blocchi-segnalibri-e-macro"></a>

### Zeilen, Blöcke, Lesezeichen und Makros

Die Aktionen stehen im Kontextmenü des Editors unter **Zeilen und Blöcke**. Jede lässt sich mit einem Rückgängig zurücknehmen.

- Tab und Umschalt+Tab rücken die gewählten Zeilen ein und aus; neue Zeilen werden automatisch eingerückt.
- Alt+Auf und Alt+Ab verschieben Zeilen, Alt+Umschalt+Ab dupliziert sie.
- Cmd/Strg+Alt+J klappt einen Block, Kommentar, eine Anweisung oder einen Bereich zwischen `-- region` und `-- endregion` ein oder aus. Beim Ausführen läuft auch verborgener Text und wird sichtbar.
- Cmd/Strg+Umschalt+B springt zwischen Anfang und Ende von BEGIN, IF, LOOP und CASE; Cmd/Strg+Alt+W umgibt die Zeilen mit einem für den Dialekt gültigen Block.
- Cmd/Strg+F2 setzt ein Lesezeichen, F4 und Umschalt+F4 blättern; Cmd/Strg+Alt+1…9 setzt nummerierte und Cmd/Strg+1…9 kehrt dorthin zurück. Lesezeichen und Faltungen bleiben beim Tab.
- Cmd/Strg+Alt+R zeichnet ein Makro auf, Cmd/Strg+Alt+P wiederholt es. Ein Makro schreibt und bewegt den Cursor, es führt nichts aus.
- Ein Makro lässt sich mit Namen und Tastenkürzel speichern („Makro speichern…“, „Gespeicherte Makros…“). Cmd/Ctrl+Alt+M öffnet die Vorlagensammlung nach Objekttyp mit Suche: Einfügen mit Enter oder per Ziehen. „Bevorzugte Aliase…“ legt fest, welchen Alias die Vervollständigung je Tabelle nutzt.
- **Als Zeichenkette kopieren** bereitet die Abfrage für Java, C#, Python oder JavaScript auf; **Abfrage aus Code einfügen** macht das Gegenteil.

Eine Vorlage kann Werte in der Form `<Name, Typ, Wert>` abfragen: beim Erweitern oder mit **Vorlagenparameter ausfüllen**. Unter **Einstellungen › Schreiben** lassen sich automatisches Einrücken und Blockhervorhebung abschalten und automatische Ersetzungen eintragen. In den Fenstern für Favoriten und Verlauf arbeiten **Exportieren…** und **Importieren…** mit den gewählten Einträgen.

<a id="modelli"></a>

### Vorlagen

Eine Vorlage ist ein Kürzel, das erweitert wird: Geben Sie `sel` ein und
drücken Sie Tab. Die vordefinierten sind `sel`, `selw`, `selc`, `dist`,
`ord`, `cnt`, `ins`, `upd`, `del`, `join`, `ljoin`, `grp`, `cte`, `case`,
`exists` und `in`.

Um sie zu verwalten, wählen Sie **SQL-Editor › SQL-Vorlagen…**. Jede Vorlage
hat „Kürzel“, „Beschreibung“ und „Text“. Im Text gelten `${table}`,
`${column}` und `${cursor}`, wo der Cursor landet; `$$` schreibt `$`.
Klicken Sie auf „Speichern“. „Standardwerte wiederherstellen“ stellt die
ursprünglichen wieder her.

<a id="cronologia-script-e-file"></a>

### Verlauf, Skripte und Dateien

**Verlauf.** Jede ausgeführte Abfrage landet im Verlauf. Wählen Sie
**Datenbank › Abfrageverlauf…** (Cmd+Umschalt+H, Strg+Umschalt+H), filtern
Sie mit „Im Abfragetext suchen“ und doppelklicken Sie, um die Abfrage in den
Editor zurückzuholen. „Leeren“ löscht ihn vollständig, und das lässt sich
nicht rückgängig machen.
**Datenbank › Abfrageprotokoll** (Cmd+Umschalt+L, Strg+Umschalt+L) zeigt die
Abfragen dieser Arbeitssitzung mit Dauer und Zeilen. Jede Anweisung steht in
einer Zeile; der Tooltip zeigt sie wie geschrieben, bis zu 2.000 Zeichen.

**Skripte.** Der Tab „Skripte“ der Seitenleiste listet die `.sql`-Dateien
des Skriptordners auf. Ein Doppelklick öffnet eine Datei. Die Schaltflächen
erstellen ein Skript oder einen Ordner. Das Rechtsklickmenü bietet
„Umbenennen…“ und „Löschen“, das die Datei in den Papierkorb verschiebt. Den
Ordner wählen Sie unter **Einstellungen › Skripte**: Ist das Feld leer, ist
es der Ordner `scripts` in den Daten der Anwendung.

**Dateien.** **Datei › SQL-Datei öffnen…** (Cmd+O, Strg+O) öffnet eine
Datei; **Datei › Zuletzt verwendete Dateien** listet die letzten zehn auf.
Gespeichert wird mit „Speichern“ (Cmd+S, Strg+S), „Speichern unter…“ und
„Alle speichern“. Ein Tab mit ungespeicherten Änderungen hat einen Punkt im
Titel und fragt beim Schließen „Speichern“, „Nicht speichern“ oder „Abbrechen“.
Schließen Sie mehrere Tabs auf einmal, mit „Alle Tabs schließen“ oder indem Sie
ein zusätzliches Fenster schließen, gibt es eine einzige Frage mit der Liste.
„Speichern“ bei einem Skript ohne Datei fragt, wohin; brechen Sie ab oder
schlägt das Schreiben fehl, bleibt der Tab offen. Konsolen fragen nicht. Beim
Beenden fragen die Skripte des Hauptfensters nicht: Sie kommen beim nächsten
Start zurück.
Der Punkt bleibt, bis die Datei geschrieben ist. Beenden Sie die Anwendung,
während ein Schreibvorgang nicht fertig wird, nennt sie nach einigen Sekunden
die Dateien und fragt, ob trotzdem beendet werden soll: Dann können sie
unvollständig bleiben. Die Tabs des Hauptfensters kommen beim nächsten Start
mit ihrem Text zurück, noch zu speichern.

Für das automatische Speichern geben Sie die Sekunden unter
**Einstellungen › Editor**, „Automatisch speichern (Sekunden)“ ein. Bei 0
wird nie von selbst gespeichert. Es gilt für die geöffneten Skripte, die
eine Datei und Änderungen haben: Ein Tab ohne Änderungen wird nicht geschrieben,
weder von selbst noch mit „Alle speichern“.

**Von außen geänderte Dateien.** Der Tab merkt sich, wie die Datei war, als er
sie gelesen oder gespeichert hat, auch nach dem erneuten Start der Anwendung.
Hat ein anderes Programm oder ein anderer Tab sie geändert, gelöscht oder
verschoben, lässt das automatische Speichern sie in Ruhe, und über dem Editor
erscheint ein Hinweis. „Speichern“ und „Alle speichern“ fragen, ob sie
überschrieben oder neu angelegt werden soll; mit „Abbrechen“ bleibt die Datei,
wie sie ist, und Ihre Änderungen bleiben im Tab. Eine Datei, die mit demselben
Inhalt neu geschrieben wurde, zählt nicht. Lässt sich die Datei zum Prüfen
nicht lesen, schreibt das automatische Speichern sie nicht, und der Hinweis
sagt es. Lässt sich die Datei nicht schreiben, nennt ein einziger Hinweis den
Grund, und das automatische Speichern versucht es weiter. Der Tab liest die Datei nicht von
selbst neu: Um beide Texte zu behalten, verwenden Sie „Speichern unter…“ mit
einer anderen Datei.

„Wie vorher herstellen“ macht ein bereits bestätigtes UPDATE oder DELETE rückgängig. Sie schalten es je Verbindung über „Wiederherstellungskopien…“ ein und wählen Höchstzahl der Zeilen, Speicherplatz und Aufbewahrung: Vor einem UPDATE oder DELETE auf einer einzelnen Tabelle mit Primärschlüssel und vor dem Speichern im Raster werden die betroffenen Zeilen verschlüsselt auf diesen Computer kopiert. Ist keine Kopie möglich, erfahren Sie es vor dem Ausführen. Im Verlauf oder im Kopienfenster vergleicht „Wie vorher herstellen…“ die aktuellen Zeilen, markiert die von anderen geänderten und öffnet das Skript im Editor, ohne es auszuführen. Kaskaden- und Trigger-Effekte, berechnete Spalten, Zeilen über dem Limit und eingefügte Zeilen werden nicht wiederhergestellt; bei SQL Server und SQLite werden die Zeilen beim Kopieren nicht gesperrt.

<a id="git-oggetti-e-file"></a>

### Git, Objekte und Dateien

Das Menü **Git** im Bereich «Skripte» klont oder erstellt ein Repository, legt
Branches an und wechselt sie, zeigt den Verlauf der gewählten Datei
(Unterschiede zum letzten Commit oder zwischen zwei Revisionen,
Wiederherstellen einer Version) und führt zwei Dateien zusammen, mit oder ohne
gemeinsame Ausgangsversion. Zugangsdaten bleiben bei git: Eine Adresse mit
Passwort wird abgelehnt. Vor dem Branchwechsel wird vor nicht gespeicherten
Editoren gewarnt.

Um ein Schema mit einem Ordner zu verbinden, Rechtsklick auf das Schema, «Mit
einem Repository-Ordner verbinden…». Jede Sicht, Prozedur, Funktion, jeder
Trigger und jedes Package hat eine Datei; das Fenster zeigt, ob gleich, in der
Datenbank, in der Datei oder in beiden geändert, und überträgt die Änderung in
eine Richtung, nachdem die Unterschiede gezeigt wurden. Zur Datenbank läuft Dasselbe geschieht nach einem erfolgreichen CREATE oder ALTER im Editor. Auch Tabellen, Sequenzen, Synonyme und Typen haben ihre Datei, vorhandene werden aber von Hand geändert.
das SQL nur mit «Ausführen». Nach dem Speichern von der Quelltextseite wird
angeboten, die Datei zu aktualisieren und den Commit vorzubereiten.

Auf der Quelltextseite eines verbundenen Schemas schreibt «Ich arbeite daran»
eine Markierung mit Ablauf, «Freigeben» entfernt sie. Sie warnt und sperrt
nicht; andere sehen sie nach Commit und Push.

In der Projektdatei `deer-client.project.json` enthalten `disabledRules`,
`format` und `snippets` Regeln, Formatierung und Snippets: Beim Öffnen des
Projekts wird gefragt, ob sie übernommen werden.

<a id="notebook-sql"></a>

### SQL-Notebooks

Ein Notebook vereint Abfragen, Text und Diagramme in einer einzigen Datei:
nützlich für einen Bericht, der jeden Monat neu erstellt wird, oder um eine
Untersuchung an eine Kollegin oder einen Kollegen weiterzugeben.

**Erstellen und öffnen.** **Datei › Neues SQL-Notebook** öffnet ein Notebook
in einem Tab, mit einer Textzelle und einer SQL-Zelle auf der im Navigator
gewählten Verbindung. **Datei › Notebook öffnen…** öffnet eine Datei
`.deernb`; Sie finden sie auch auf der Startseite und unter den zuletzt
verwendeten Dateien. Die Schaltfläche „Notebook speichern“ speichert;
„Mehr › Speichern unter…“ wählt eine andere Datei.

Notebooks des Hauptfensters kommen beim erneuten Öffnen zurück, auch nie
gespeicherte und auch nach einem plötzlichen Ende: Beim Beenden wird nicht
gefragt, ob sie gespeichert werden sollen. Änderungen sind danach weiterhin zu
speichern, ohne die Zellergebnisse, die nicht in der Datei stehen.

**Zellen.** „Hinzufügen“ setzt eine Zelle unter die gewählte:
- **SQL-Zelle**: der Editor mit Hervorhebung und Vervollständigung
  (Strg+Leertaste). Jede Zelle wählt ihre Verbindung und hat einen Namen
  (`q1`, `top`…). „Ausführen“ oder Strg+Eingabe führt die Zelle aus; das
  Ergebnis bleibt darunter stehen.
- **Textzelle**: Markdown (Überschriften mit `#`, **fett**, *kursiv*,
  `Code`, Listen, Zitate, Blöcke ```` ``` ````, Links `https://`).
  „Bearbeiten“ wechselt zum Text, ein Doppelklick ebenso; gelesen wird sie
  so, wie sie dargestellt ist.
- **Diagrammzelle**: Wählen Sie unter „Daten aus“ eine SQL-Zelle; Typ,
  X-Achse, Werte und Funktion sind die des Bereichs „Diagramm“ des Rasters.

Die Pfeile verschieben eine Zelle, der Papierkorb löscht sie.

**Ausführen.** „Alles ausführen“ führt die SQL-Zellen von oben aus; „Ab hier
ausführen“ beginnt bei der gewählten Zelle; das Quadrat hält an. Beim ersten
Fehler wird angehalten, außer mit „Nach einem Fehler fortfahren“. Eine
Anweisung, die die Datenbank ändert, wird in einem Fenster gezeigt und nur
ausgeführt, wenn Sie bestätigen. Das Öffnen eines Notebooks führt nichts
aus: Sie sehen die gespeicherten Ergebnisse mit ihrem Datum.

**Variablen.** `${top.nome}` in einer Zelle wird zum Wert der Spalte `nome`
in der ersten Zeile der Zelle `top`, bereits als SQL-Literal: eine Zahl
unverändert, ein Text in Hochkommas. Schreiben Sie also
`WHERE nome = ${top.nome}`, ohne Hochkommas: In einem Text oder
Namen in Anführungszeichen und in einem Kommentar bleibt `${…}` unverändert.
Bei Texten mit mehr als
2.000 Zeichen enthält die Datei nur eine Vorschau mit „…“ am Ende.
Führen Sie nach dem Öffnen die Zelle `top` erneut aus, bevor Sie einen
maskierten oder gekürzten Wert verwenden.

**Was in der Datei bleibt.** Die Datei ist lesbares JSON, mit den Feldern
immer in derselben Reihenfolge: Sie eignet sich für Git. Für jede SQL-Zelle
stehen dort das Datum, die gelesenen Zeilen und die ersten Zeilen des
Ergebnisses; „Gespeicherte Zeilen“ legt fest, wie viele (0, um nur Datum und
Anzahl zu speichern). Die Werte der Spalten, die unter „Sensible Daten“ der
Verbindung markiert sind, werden als `•••` gespeichert. Passwörter stehen
nie darin: Die Verbindung ist ein Verweis auf das Profil, das auf einem
anderen Rechner über den Namen wiedergefunden wird.
Die Grenze gilt nur für die Datei: Nach einer Ausführung verwenden Raster
und Diagramme alle gelesenen Zeilen (höchstens 1000 je Zelle), nach dem
erneuten Öffnen zeigen sie die gespeicherten.

**Exportieren.** „Exportieren › HTML“ schreibt eine einzige Datei, mit Stil
und Diagrammen darin; „Exportieren › PDF“ ein PDF im Format A4. Im PDF
werden Zeichen, die nicht zum lateinischen Alphabet gehören, zu `?`.

<a id="blocchi-dei-ddl"></a>

### DDL-Sperren

Vor `ALTER TABLE`, `CREATE INDEX`, `DROP INDEX`, `DROP TABLE` oder `TRUNCATE` sagt deer client, was gesperrt wird, ob die Tabelle neu geschrieben wird, wie groß sie ist und wie viele Sitzungen sie benutzen, soweit der Server es meldet. In geschützten Umgebungen öffnet sich ein Fenster; sonst steht der Hinweis in der Ausgabe. Regeln gibt es für PostgreSQL und SQL Server; sonst ist die Wirkung unbekannt.

Die Variante mit weniger Sperren und die maximale Wartezeit sind vorgeschlagenes SQL: Es öffnet sich in einem neuen Editor und läuft nur, wenn du es ausführst. Derselbe Hinweis erscheint im Tabellendesigner und im Schemavergleich. Für SET NOT NULL (ab PostgreSQL 12) sowie für Primär- und Eindeutigkeitsschlüssel ist es eine Folge einzeln zu bestätigender Schritte; bei SQL Server wird für Schlüssel ONLINE = ON vorgeschlagen.

<a id="5-risultati-e-dati"></a>

## 5. Ergebnisse und Daten

Die Zeilen sehen Sie im Tab „Ergebnisse“ eines Editors und auf der Seite
„Daten“ einer Tabelle. Das Raster ist dasselbe: Der Unterschied liegt darin,
wo die Zeilen sortiert und gefiltert werden.

![Das Datenraster](assets/grid-light.png)

<a id="pagine"></a>

### Seiten

Die Zeilen kommen seitenweise: in der Regel 200.
- „Weitere Zeilen laden“ liest die nächste Seite.
- „Alle laden“ liest alle, eine Seite nach der anderen. Sind es schon viele,
  verlangt der Client eine Bestätigung. „Stopp“ hält an.

Die Zusammenfassung unter dem Raster sagt, wie viele Zeilen geladen sind und
ob es weitere gibt. Die Größen stehen unter **Einstellungen › Ergebnisse**:
„Zeilen pro Seite“ und „Zeilen pro Abruf (Fetch-Größe)“.

Auf derselben Seite legen Sie fest, wie die Zellen Datumswerte zeigen, mit
„Datumsformat“ und „Datums- und Zeitformat“, und wie viel Text, mit „Maximale
Zeichenanzahl pro Zelle“. Nur die Anzeige ändert sich: Der Bereich „Wert“, das
Kopieren, die Filter, die Änderungen und die Exporte verwenden den ganzen
Wert, wie er gelesen wurde. Hat der Wert einen Zeitzonenversatz und schreibt
das Format ihn nicht, bleibt er am Ende stehen.

Beim Scrollen wird die nächste Seite von selbst im Voraus gelesen, sobald
Sie etwa drei Viertel der geladenen Zeilen erreichen, jeweils eine Seite.
Das geschieht nicht, solange die Zeilen im Raster sortiert oder gefiltert
sind. Die erste Seite kommt mit einem einzigen Abruf; wenn Sie weiter
scrollen, fordert der Client mehr Zeilen pro Abruf an, und „Zeilen pro
Abruf“ hebt diese Obergrenze an.

Wenn die geladenen Zeilen den „Maximalen Speicher pro Ergebnis (MB)“
überschreiten (standardmäßig 256 geschätzte MB; 0 hebt das Limit auf),
stoppt das automatische Laden, die Zusammenfassung zeigt es an und die
Schaltfläche wird zu „Trotzdem laden“: Sie liest die nächste Seite und hebt
das Limit für dieses Ergebnis an.

Auf der Seite „Daten“ hält das Raster bei 5.000 Zeilen an, wenn eine
Sortierung gewählt ist oder bei einer Ansicht oder einer Tabelle ohne
Primärschlüssel. Gibt es weitere Zeilen, sagt es die Zusammenfassung, und
„Ohne Limit neu lesen“ liest die Daten von Anfang an: „Alle laden“ reicht
dann bis zur letzten Zeile.

Einschränkung: Wenn Sie auf derselben Verbindung eine weitere Anweisung
ausführen, wird der Cursor des vorherigen Ergebnisses geschlossen. Um
weitere Zeilen zu laden, führen Sie die Abfrage erneut aus.

<a id="ordinare-e-filtrare"></a>

### Sortieren und filtern

Auf der Seite „Daten“ wird **auf dem Server** sortiert und gefiltert:

1. Geben Sie eine Bedingung in das Feld `WHERE` und eine Sortierung in
   `ORDER BY` ein.
2. Klicken Sie auf „Anwenden“ oder drücken Sie die Eingabetaste. Die
   Schaltfläche mit dem X entfernt Filter und Sortierung.
3. Alternativ klicken Sie auf den Kopf einer Spalte. Umschalt+Klick fügt
   eine weitere Sortierung hinzu.

Um ausgehend von einer Zelle zu filtern: Rechtsklick, „Filter“, dann die
Bedingung. Die Bedingungen sind `=`, `<>`, `>`, `<`, `>=`, `<=`, `IS NULL`,
`IS NOT NULL`, `LIKE` und `IN` mit den ausgewählten Werten. Die Bedingung
wird mit `AND` an den Inhalt des Feldes `WHERE` angehängt (der in Klammern
kommt, wenn er ein `OR` enthält), und die Daten werden neu gelesen. „Filter
entfernen“ nimmt die aus den Zellen gewählten Bedingungen zurück; was Sie
selbst geschrieben haben, bleibt. Ist eine Bedingung falsch, bleiben die
bisherigen Zeilen, und der Fehler erscheint unter dem Feld.

![Der Filter ausgehend von einer Zelle](assets/filter-light.png)

Im Tab „Ergebnisse“ eines Editors gelten Sortierung und Filter **nur für
die bereits geladenen Zeilen**: der Klick auf den Spaltenkopf, das Menü
„Filter“ und das Feld „Geladene Zeilen filtern“. Um alle Zeilen zu sortieren
oder zu filtern, ändern Sie die Abfrage.

<a id="rileggere-i-dati"></a>

### Daten neu lesen

F5, der Eintrag „Daten aktualisieren“ im Menü „Datenbank“ oder die
gleichnamige Schaltfläche in der Leiste der Seite „Daten“ lesen die Zeilen
neu. Filter, Sortierung, Spalten und die gewählte Zelle bleiben; gibt es die
Zeile nicht mehr, ist danach keine Zelle gewählt. Bei nicht gespeicherten
Änderungen fragt der Client vorher.
Während gespeichert wird, lassen sich die Änderungen nicht verwerfen:
Schließen, Sortieren und Neulesen erst nach dem Ergebnis des Speicherns.

Nach „CSV importieren…“ und „Testdaten“ liest sich die für diese Tabelle
geöffnete Seite „Daten“ von selbst neu, wenn sie keine offenen Änderungen hat.

In einem SQL-Editor führt F5 die Abfrage des gezeigten Ergebnisses erneut
aus. Eine Anweisung, die schreibt, wird so nie wiederholt: Führen Sie sie im
Editor noch einmal aus.

<a id="modificare-le-righe"></a>

### Zeilen bearbeiten

Auf der Seite „Daten“ einer Tabelle:

1. Bearbeiten Sie eine Zelle. „Zeile hinzufügen“, „Zeile duplizieren“ und
   „Zeile löschen“ arbeiten mit Zeilen. Das Rechtsklickmenü bietet „NULL
   setzen“, „DEFAULT setzen“ und „Zeilen einfügen“.
   Tab bestätigt die Zelle und öffnet die nächste, Umschalt+Tab die vorige; am
   Zeilenende geht es in der nächsten Zeile weiter. In einer neuen Zeile zeigen
   die Spalten, die die Datenbank füllt (automatische Schlüssel, berechnete
   Spalten), `[DEFAULT]`: Lassen Sie sie so, den Wert liefert die Datenbank.
   „Zeile duplizieren“ kopiert jeden Wert unverändert, auch NULL und lange Texte;
   lässt sich ein Wert nicht vollständig lesen, wird vor dem Standardwert
   nachgefragt. In Textspalten ist ein von Hand geschriebenes `[NULL]` oder
   `[DEFAULT]` Text: Für das Schlüsselwort der Datenbank nutzen Sie das
   Rechtsklickmenü.
   In der Liste eines Arrays wird ein NULL-Element so zu leerem Text: Schreiben
   Sie einen beliebigen Text, drücken Sie die Eingabetaste, öffnen Sie es erneut
   und leeren Sie es.
   Haben die eingefügten Zeilen mehr Felder als das Raster Spalten, fragt der
   Client, wohin jedes gehört: Wählen Sie, welche bleiben, oder brechen Sie ab.
   Ähnelt die erste Zeile den Spaltennamen nur teilweise, fragt er, ob sie eine
   Kopfzeile ist oder Daten enthält.
2. Klicken Sie auf „SQL anzeigen“, um die Anweisungen zu sehen, die das
   Speichern ausführen wird.
3. Klicken Sie auf „Speichern“. „Zurücksetzen“ verwirft alles, und Strg+Z holt
   die verworfenen Änderungen zurück. Die beiden Schaltflächen sind nur aktiv,
   wenn es Änderungen zu speichern gibt.

Ein erfolgreiches Speichern meldet ein Hinweis unten rechts, der von selbst
verschwindet. Ein Fehler bleibt in einem Fenster stehen.

So funktioniert das Speichern:
- alle Änderungen laufen in einer einzigen Transaktion, wenn die Datenbank
  Transaktionen hat;
- vor dem Schreiben werden die zu ändernden Zeilen erneut gelesen. Hat sich
  eine seit dem Lesen geändert oder gehört ihr Schlüssel jetzt zu einer anderen
  Zeile, wird der abweichende Wert genannt und vor dem Überschreiben gefragt;
- jedes `UPDATE` und jedes `DELETE` muss genau eine Zeile betreffen.
  Andernfalls wird keine Änderung übernommen, und die Meldung nennt die
  betroffene Anweisung;
- in geschützten Umgebungen wird eine Bestätigung verlangt;
- bei manuellem Commit bleibt die Transaktion offen: Bestätigen Sie mit
  Commit oder machen Sie sie mit Rollback rückgängig, oben rechts im
  Tab.

Einschränkung: Eine Tabelle ohne Schlüssel oder mit einem Schlüssel, der wie bei
ClickHouse Doppelte erlaubt, zeigt „Kein Schlüssel: Zeilen können nur
hinzugefügt werden“.

<a id="effetto-a-catena-di-un-delete"></a>

### Kaskadeneffekt eines DELETE

Vor dem Löschen können Sie „Kaskadeneffekt anzeigen“ wählen: im Menü des Editors oder der Tabelle, in „SQL anzeigen“ und in den Bestätigungsfenstern. Ein Baum zeigt die kaskadiert gelöschten Zeilen, die auf NULL gesetzten Verweise, die Einschränkungen, an denen die Anweisung scheitern würde, und die Trigger, die ausgelöst werden können und deren Wirkung nicht berechnet wird. Es wird nur gelesen; hält eine Grenze die Zählung an, steht dort „mindestens N“ oder „nicht gezählt“. Gilt für ein DELETE auf einer einzigen Tabelle; virtuelle Schlüssel zählen nicht. Es verfolgt auch die Folgen von SET NULL und SET DEFAULT auf Schlüssel, die die geänderten Spalten referenzieren, nach deren Aktualisierungsregel, und markiert einen festen Standardwert ohne referenzierte Zeile als blockierend.

<a id="quando-un-risultato-sql-è-modificabile"></a>

### Wann ein SQL-Ergebnis bearbeitbar ist

Das Ergebnis eines Editors lässt sich nur dann wie die Seite „Daten“
bearbeiten, wenn:
- die Verbindung nicht schreibgeschützt ist;
- die Abfrage eine einzige Tabelle liest, ohne Joins, Gruppierungen,
  Vereinigungen oder `DISTINCT`;
- die Tabelle einen Primärschlüssel hat, der genau eine Zeile bestimmt (bei
  ClickHouse ist er die Sortierung und erlaubt Doppelte: dort fügt das Raster
  auf der Seite „Daten“ Zeilen hinzu, ändert oder löscht sie aber nicht);
- alle Spalten des Schlüssels im Ergebnis enthalten sind.

```sql
SELECT id, nome FROM clienti WHERE id < 100;                                   -- ja
SELECT c.nome, o.importo FROM clienti c JOIN ordini o ON o.cliente_id = c.id;  -- nein
```

Wenn es nicht möglich ist, bleibt das Raster schreibgeschützt und nennt den
Grund.

Die Tabelle ist die, die die Sitzung in diesem Moment gelesen hat: Ein Name ohne
Schema folgt dem `search_path` (oder dem aktiven Schema), und ein Name ohne
Anführungszeichen wird so gelesen, wie ihn die Datenbank liest. Ist das nicht sicher,
bleibt das Ergebnis schreibgeschützt.

<a id="valore-record-calcoli-e-gruppi"></a>

### Wert, Datensatz, Berechnungen und Gruppen

Die Schaltflächen über dem Raster öffnen die Bereiche:

| Schaltfläche | Was sie tut |
| --- | --- |
| „Wert“ | Zeigt den Wert der Zelle als Text, JSON, XML, hexadezimal, als Bild (PNG, JPEG, GIF, BMP) oder als PDF-Seiten. Ist das Raster bearbeitbar, schreibt „Anwenden“ den geänderten Wert, und „NULL setzen“ setzt ihn auf NULL. |
| „Datensatz“ | Zeigt die ausgewählte Zeile vertikal, mit einem Filter für die Spalten. |
| „Berechnen“ | Anzahl, eindeutige Werte, NULL, Summe, Durchschnitt, Minimum und Maximum der ausgewählten Zellen. |
| „Gruppieren“ | Anzahl und Summen pro Gruppe, über eine oder mehrere Spalten. |
| „Text“ | Das Ergebnis als Text in Spalten. |
| „Spalten“ | Name, Typ und Eigenschaften der Ergebnisspalten. |

Ein Klick auf einen BLOB, einen CLOB oder einen nur teilweise geladenen Text
öffnet „Wert“ von selbst. Wenn Sie den Bereich schließen, öffnen ihn Klicks bis
zum nächsten Start nicht wieder: Nutzen Sie die Schaltfläche oder
Umschalt+Eingabe. „Vorschau von BLOB und CLOB mit einem Klick“ im Menü „Ansicht“
des Rasters schaltet den Klick wieder ein oder dauerhaft aus.

Ein PDF wird am Inhalt erkannt, nicht am Spaltennamen. Sie sehen eine Seite nach
der anderen: vor und zurück, Zoom, „An Breite anpassen“. Liegt der Fokus auf der
Seite, gelten auch Bild auf, Bild ab, `+`, `-` und `0`.

Für einen Binärwert bietet das Rechtsklickmenü „Aus Datei laden…“ und „In
Datei speichern…“.

In einer Textspalte muss die Datei für „Aus Datei laden…“ gültiges UTF-8
sein: Sonst wird sie nicht geladen, und die Zelle bleibt, wie sie war.

Einschränkungen:
- Berechnungen und Gruppen gelten für die geladenen Zeilen, nicht für alle
  Zeilen der Abfrage;
- ein langer Text wird Teil für Teil angezeigt, mit „Vorheriger Teil“ und
  „Nächster Teil“; das Anwenden und Speichern nimmt den ganzen Text. Bei Emoji,
  kombinierenden Zeichen oder Schriften von rechts nach links sind die Teile
  kleiner, und sehr lange Zeilen werden nur für die Anzeige umbrochen: Diese
  Umbrüche kommen weder in den Wert noch in die Kopie;
- über zwei Millionen Zeichen wird der Text gekürzt und schreibgeschützt angezeigt;
- eine Datei, die größer als 16 MB ist, wird nicht in das Raster geladen;
- ein PDF oder ein Bild wird bis 32 MB gezeichnet, und nur wenn der Wert
  vollständig ist. Ein Wert über 64 KB wird aus seiner Zeile nachgelesen: Dafür
  braucht es einen Schlüssel und in einem SQL-Ergebnis eine einzige Tabelle mit
  dem Schlüssel unter den Spalten;
- ein beschädigtes oder mit Passwort geschütztes PDF wird hexadezimal gezeigt. Ein
  PDF ohne eigene Schriften wird mit ähnlichen gezeichnet; Bilder in JPEG 2000 und
  JBIG2 und Gitterverläufe in einem PDF sind nicht zu sehen.

**Pivot.** Im Analysemenü des Gitters wählen Sie Zeilen, Spalten und einen oder mehrere Werte. Berechnet wird über die geladenen Zeilen oder, mit „In der Datenbank berechnen“, über das ganze Ergebnis, wobei zuerst das SQL gezeigt wird; der Text darunter sagt, welches von beiden. Ein Doppelklick (oder Enter) auf eine Zelle öffnet die Zeilen, aus denen sie besteht. „Pivot speichern…“ behält die Definition, nicht die Daten; Export nach CSV und Excel.

<a id="colori-colonne-e-aggiornamento"></a>

### Farben, Spalten und Aktualisierung

Im Menü „Ansicht“ des Rasters:
- „Spalten…“ wählt die sichtbaren Spalten; „Zeilennummern“ blendet sie ein;
- „Nach Wert einfärben…“ färbt die Zellen, die einer Regel entsprechen. Die
  Regeln gelten der Reihe nach: Es zählt die erste, die zutrifft;
- „Automatisch aktualisieren“ liest die Daten alle 5, 10, 30 oder 60
  Sekunden neu, auf der Seite „Daten“.

Einschränkung: Die Farbregeln bleiben bestehen, solange die Ansicht geöffnet
ist. Sie werden nicht gespeichert.

Mit einem Rechtsklick auf eine Zeile folgen „Zur referenzierten Zeile
gehen“ und „Zeilen, die darauf verweisen“ den Fremdschlüsseln. „SQL
generieren“ schreibt `SELECT`, `INSERT`, `UPDATE` oder `DELETE` für die
ausgewählten Zeilen.

Spalten, die die Datenbank mit einer Formel berechnet, nehmen keinen Wert an:
„SQL generieren“, „Als `INSERT` kopieren“ und Exporte als `INSERT` lassen sie weg.
Stammt das Ergebnis aus mehreren Tabellen oder weiß Deer Client nicht, aus welcher,
sind alle Spalten enthalten und ein Kommentar am Anfang sagt es: Entfernen Sie die
berechneten.

Ein Schlüssel `GENERATED ALWAYS AS IDENTITY` bleibt dagegen mit seiner Nummer im `INSERT`:
In PostgreSQL, CockroachDB und H2 enthält die Anweisung `OVERRIDING SYSTEM VALUE`, in SQL
Server steht sie zwischen `SET IDENTITY_INSERT … ON` und `OFF`. Oracle kann ihn nicht
schreiben, und ein Kommentar sagt es. `UPDATE`-Anweisungen ändern ihn nicht.

In den Vorlagen des Navigators („SQL erzeugen“ auf einem Tabellennamen) schreiben
`INSERT`, `UPDATE` und `MERGE / UPSERT` weder berechnete Spalten noch solche, deren Wert
nur der Server vergibt, Identity eingeschlossen; bei `MERGE / UPSERT` bleibt der
Schlüssel, weil er die Zeile findet.

<a id="copiare"></a>

### Kopieren

- Cmd+C (Strg+C) kopiert die ausgewählten Zellen, durch Tabulatoren
  getrennt.
- „Mit Kopfzeile kopieren“ fügt die Spaltennamen hinzu.
- „Kopieren als“ bietet JSON, Markdown und `INSERT`.
- „Erweitertes Kopieren…“ lässt Sie Trennzeichen, Anführungszeichen,
  Zeilenende und den Text für NULL wählen.

<a id="esportare"></a>

### Exportieren

Über die Schaltfläche „Exportieren“ des Rasters:
- „Geladene Zeilen“ schreibt die Zeilen, die Sie sehen, im Format aus dem
  Untermenü;
- „Alle Zeilen“ führt die Abfrage erneut aus und schreibt alles auf die
  Festplatte, mit Fortschrittsanzeige und „Abbrechen“.

Die Formate sind CSV, TSV, JSON, JSON Lines, Excel (XLSX), SQL `INSERT`,
Markdown, HTML, XML und Text mit festen Spaltenbreiten.

Werte werden vollständig exportiert, auch sehr lange Texte, JSON und XML.
Binärwerte werden vollständig geschrieben: in `INSERT`-Anweisungen als Literal
der Datenbank (`'\x…'` für PostgreSQL, `X'…'` für SQLite und MySQL, `0x…` für
SQL Server), in den anderen Formaten als `0x` mit allen Hexadezimalziffern, die
der Import wieder einliest.
Datums- und Zeitwerte mit Zeitzone werden mit ihrem Versatz geschrieben, etwa
`2024-10-27 02:30:00.0+02:00`, genau wie im Raster.
In Parquet, das sie ohne Zone speichert, stehen sie in UTC.

Exportieren können Sie auch über **SQL-Editor › Ausführen › Aus Abfrage exportieren…**,
ohne die Zeilen vorher zu laden, und über „Daten exportieren“ im
Rechtsklickmenü einer Tabelle. Für mehrere Tabellen siehe
[Werkzeuge](#copiare-ed-esportare-tabelle).

Nach dem Export öffnet „Datei öffnen“ die Datei mit ihrer Anwendung und
„Ordner öffnen“ den Ordner, in dem sie liegt.

Die Fenster zur Auswahl einer Datei oder eines Ordners beginnen beim zuletzt
für dieselbe Art von Vorgang verwendeten Ordner (Exporte, Importe, Skripte,
Sonstiges). Eine noch nie verwendete Art beginnt beim zuletzt überhaupt
verwendeten Ordner, der erste Import also dort, wohin Sie gerade exportiert
haben; ohne frühere Auswahl bei „Dokumente“. Das Fenster eines bereits
gespeicherten Dokuments beginnt bei dessen Ordner.

Einschränkungen:
- ist von einem Wert nur die Vorschau geladen, schreiben „Geladene Zeilen als …“,
  „Kopieren“ und „Kopieren als“ nichts und melden es: Verwenden Sie „Alle Zeilen
  als …“. Von einem Text lädt das Raster die ersten 65.536 Zeichen;
- eine Excel-Zelle fasst keinen Text mit mehr als 32.767 Zeichen und keinen
  Binärwert mit mehr als 16.382 Byte: Der Export hält an und meldet es;
- eine XML-, DbUnit- oder HTML-Datei fasst keine Steuerzeichen wie NUL: Der
  Export hält an und nennt die Spalte. CSV, JSON und Excel behalten sie;
- ein abgebrochener Export hinterlässt eine unvollständige Datei: Die
  Meldung nennt sie. Eine Datei, die schon so hieß, bleibt unverändert, bis
  die neue vollständig ist;
- die Excel-Dateien sind Standard-XLSX, wurden aber noch nicht in Excel
  geöffnet.

<a id="importare-un-file"></a>

### Eine Datei importieren

**Berichte und Formulare.** „Neuer Bericht aus der Abfrage…“ und „Bericht oder Formular gestalten…“ öffnen die Gestaltung: Haupt- und weitere Abfragen, Gruppen, Zwischen- und Gesamtsummen, Kopf- und Fußzeile, Diagramm, bedingte Formatierung, Seitenumbrüche; die Definition wird ohne Kennwort und Daten in eine Datei gespeichert. „Bericht ausführen…“ fragt die Parameter `:name` ab, die als Werte übergeben werden, lässt sich abbrechen und öffnet die Vorschau, aus der man als PDF, HTML oder Excel speichert oder druckt. Derselbe Bericht läuft als Schritt „Bericht ausführen“ einer zusammengesetzten Aufgabe oder mit `--cli run --connection name --report datei.json --export ergebnis.pdf --define name=wert`. „Formular öffnen…“ ist der reine Nutzungsmodus: Felder mit Prüfungen und Wertelisten aus Abfragen, Tabelle, Diagramm, Export und Schaltflächen; schreibende zeigen Befehl, Parameter und Verbindung und verlangen Bestätigung. Beim Start öffnet `--form datei.json --connection name` nur das Formular. Das Öffnen führt nichts aus; Leseabfragen holen höchstens 10.000 Zeilen, maskiert, und die echten Grenzen bleiben die Datenbankrechte.

**Datei › Skript drucken…**, **Ergebnisse drucken…** und **Plandiagramm drucken…** (und „Drucken…“ im ER-Diagramm) öffnen die Vorschau der PDF, die gespeichert oder gedruckt werden kann, mit Ausrichtung, Rändern, Skalierung und Seitenbereich. Das Skript hat Syntaxfarben und Zeilennummern (die Auswahl, falls vorhanden); die Tabelle wiederholt die Überschriften und lässt Spalten und Zeilen unter den gelesenen wählen, maskiert wie gewohnt; ein Diagramm wird auf eine Seite verkleinert oder auf mehrere Blätter verteilt, geschnitten in Leerräumen.

1. Rechtsklick auf eine Tabelle, „CSV importieren…“. Der Eintrag steht auch
   im Menü „Mehr“ der Seite „Daten“.
2. Wählen Sie die Datei: CSV, Excel oder JSON. Sehen Sie sich die Vorschau
   an.
3. Ordnen Sie jeder Spalte der Tabelle die Spalte der Datei zu, die sie
   füllt.
4. Wählen Sie „Leere Werte als NULL“ und „Leerzeichen entfernen“.
5. Klicken Sie auf „Importieren“.

Die Zeilen werden in einer Transaktion eingefügt.
Zeilen, die sich nicht konvertieren lassen, werden verworfen und am Ende
aufgelistet.
Die Zusammenfassung zählt die Zeilen, die die Datenbank als eingefügt meldet, und
nennt getrennt die ohne Fehler ignorierten, zum Beispiel mit `ON CONFLICT IGNORE`.

Binärwerte werden hexadezimal geschrieben, `0x…` oder `\x…`. Eine Array-Spalte
von PostgreSQL nimmt sowohl `{a,"b,c"}` als auch ein JSON-Array an, `["a","b,c"]`.

Eine CSV-Datei wird in UTF-8 gelesen oder in der Kodierung, die ihr BOM angibt.
Ist die Datei nicht in UTF-8, fragt der Client vor der Vorschau, mit welcher
Kodierung er sie lesen soll, und zeigt, wie ein Stück des Textes aussähe.

<a id="aggiornare-righe-e-creare-tabelle-da-un-file"></a>

### Zeilen aktualisieren und Tabellen aus einer Datei anlegen

- «Modus» wählt zwischen Einfügen, Aktualisieren, Einfügen oder Aktualisieren und dem Überspringen vorhandener Zeilen, erkannt an den «Schlüssel»-Spalten.
- «Probelauf» zählt neue, geänderte, gleiche und abgelehnte Zeilen und zeigt die geänderten Werte und die Anweisungen. Geschrieben wird erst mit «Importieren», in einer Transaktion. Im Nur-Lese-Modus ist nur der Probelauf möglich.
- «Abgelehnte Zeilen speichern…» erzeugt eine CSV mit dem Grund, zum Korrigieren und erneuten Laden.
- Bei einer Excel-Datei wählst du das Blatt; bei einem Text mit fester Breite lassen sich mit «Spalten mit fester Breite…» die Spalten in der Vorschau markieren.
- «Einstellungen speichern…» und «Einstellungen laden…» verwenden Modus, Schlüssel und Zuordnung für eine andere Datei.
- Bei einer Excel-Datei mit mehreren Blättern schickt «Mehrere Blätter…» jedes Blatt in eine vorhandene oder neue Tabelle und beachtet dabei die Fremdschlüssel. Lehnt die Datenbank Zeilen ab, lässt sich der Import zeilenweise wiederholen und die abgelehnten Zeilen lassen sich speichern. Unter Oracle schreibt «Für SQL*Loader und externe Tabelle exportieren…» CSV, Steuerdatei und DDL zur Nutzung mit eigenen Werkzeugen.

Auf einem Schema schlägt «Neue Tabelle aus einer Datei…» Namen und Typen nach dem Lesen der ganzen Datei vor; Namen, Typen, Schlüssel und Pflichtspalten lassen sich mit sichtbarem `CREATE TABLE` ändern. Auf einer Tabelle mit Primärschlüssel schreibt «Als MERGE exportieren…» eine Datei mit Anweisungen, die zweimal ohne Dubletten ausgeführt werden kann.

<a id="6-transazioni"></a>

## 6. Transaktionen

<a id="commit-automatico-o-manuale"></a>

### Auto-Commit oder manueller Commit

Mit **Auto-Commit** wird jede Anweisung sofort festgeschrieben. Mit
**manuellem Commit** bleiben die Änderungen in einer Transaktion, bis Sie
Commit oder Rollback wählen.

- Der anfängliche Modus ist das Kontrollkästchen „Auto-Commit“ im Tab
  „Allgemein“ der Verbindung.
- Während der Arbeit ändern Sie ihn mit „Auto-Commit“ in der Leiste des
  Editors. Wenn Sie ihn bei offener Transaktion wieder einschalten, verlangt
  der Client zuerst Commit oder Rollback.

<a id="lindicatore-commit-e-rollback"></a>

### Die Anzeige, Commit und Rollback

In der Leiste des Editors, rechts:
- „Auto-Commit“ ist gedrückt, wenn Auto-Commit aktiv ist;
- „offene Transaktion“ erscheint, wenn es nicht festgeschriebene Änderungen
  gibt. Die Statusleiste wiederholt dies für den aktiven Tab;
- „Commit“ und „Rollback“ sind bei manuellem Commit aktiv.

Festschreiben oder zurücknehmen können Sie auch über **Datenbank › Commit**
und **Datenbank › Rollback**, die auf die Verbindung des aktiven Tabs
wirken. In einem Editor erscheint das Ergebnis im Tab „Ausgabe“.

Bei manuellem Commit hat der Tab einer Tabelle oder eines anderen Objekts
dieselben Befehle oben rechts: „offene Transaktion“, „Commit“ und „Rollback“.
Zuerst wird eine Bestätigung verlangt, weil die Transaktion auch Änderungen
aus anderen Tabs derselben Verbindung enthalten kann. Nach einem Rollback
liest die Seite „Daten“ die Zeilen neu.

Bei PostgreSQL und CockroachDB lehnt der Server alle weiteren Anweisungen ab,
sobald eine Anweisung der Transaktion fehlschlägt: Es braucht ein Rollback, und
die Meldung sagt das. Wenn Sie trotzdem auf Commit drücken, setzt der Server die
Transaktion zurück, und der Client meldet, dass die Änderungen nicht gespeichert
sind.

Nach manchen Fehlern nimmt SQLite von selbst die ganze Transaktion zurück,
nicht nur die Anweisung: zum Beispiel, wenn Sie einen Schreibvorgang stoppen
oder der Datenträger voll ist. Die Fehlermeldung sagt es, und „offene
Transaktion“ verschwindet. Einen Lesevorgang zu stoppen ändert nichts.

Oracle, H2, MySQL und MariaDB bestätigen die Transaktion von selbst, wenn sie eine
Schemaanweisung wie `CREATE`, `DROP` oder `GRANT` ausführen, auch wenn diese danach
fehlschlägt. Bei offenen Änderungen fragt der Client vorher. Danach verschwindet die
Anzeige der offenen Transaktion, und ein Rollback macht diese Änderungen nicht mehr
rückgängig.

<a id="modalità-smart"></a>

### Smart-Modus

Im Smart-Modus bleibt Auto-Commit aktiv, bis Sie etwas ändern. Bei der
ersten Änderung wird eine Transaktion geöffnet. Nach Commit oder Rollback
ist Auto-Commit wieder aktiv.

Sie aktivieren ihn im Tab „Start“ der Verbindung: „Smart-Modus: Auto-Commit,
bis etwas geändert wird“. In diesem Modus steht der manuelle Wechsel
zwischen Auto-Commit und manuellem Commit im Transaktionsfenster nicht zur
Verfügung.

<a id="isolamento-e-istruzioni-della-transazione"></a>

### Isolationsebene und Anweisungen der Transaktion

![Das Transaktionsfenster](assets/transaction-light.png)

Wählen Sie die Verbindung aus und wählen Sie
**Datenbank › Transaktion und Isolationsebene…**. Das Fenster
zeigt:
- auf welche Sitzung es wirkt: die des aktiven Editors, wenn er eine eigene
  Verbindung hat, oder die gemeinsame Sitzung der Verbindung;
- den Modus („Smart-Modus“, „Auto-Commit“ oder „Manueller Commit“) und wie
  viele Anweisungen die offene Transaktion hat. Bei PostgreSQL und CockroachDB
  steht dort auch, ob sie ohne Änderungen offen oder fehlgeschlagen ist;
- „Isolationsebene der Sitzung“: Wählen Sie die Ebene und klicken Sie auf
  „Anwenden“;
- „Anweisungen der offenen Transaktion“, mit „Anweisungen kopieren“;
- „Zu manuellem Commit wechseln“ oder „Zu Auto-Commit wechseln“, „Commit“
  und „Rollback“.

Bei ausstehenden Änderungen fragt „Zu Auto-Commit wechseln“ zuerst nach
Commit, Rollback oder Abbrechen, wie „Auto-Commit“ in der Leiste des Editors.

Die Ebenen sind `DEFAULT`, `READ_UNCOMMITTED`, `READ_COMMITTED`,
`REPEATABLE_READ` und `SERIALIZABLE`. `DEFAULT` belässt die Ebene des
Treibers. Um bei jedem Öffnen eine bestimmte Ebene zu erhalten, wählen Sie
sie im Feld „Isolationsebene“ des Tabs „Start“.

Einschränkung: Bei offener Transaktion lässt sich die Ebene nicht ändern.
Schreiben Sie zuerst fest oder nehmen Sie zurück.

<a id="transazioni-in-sospeso"></a>

### Ausstehende Transaktionen

Wählen Sie **Datenbank › Ausstehende Transaktionen…** oder die Schaltfläche
in der Symbolleiste. Die Liste zeigt jede Verbindung mit nicht
festgeschriebenen Änderungen, einschließlich der eigenen Verbindungen der
Editoren. Klicken Sie in jeder Zeile auf „Commit“ oder „Rollback“ und
bestätigen Sie.

Bei PostgreSQL und CockroachDB enthält die Liste auch Transaktionen ohne
Änderungen, die andere Benutzer blockieren können, zum Beispiel nach einem
`SELECT … FOR UPDATE`, und fehlgeschlagene, die sich nur mit „Rollback“
schließen lassen.

<a id="che-cosa-succede-alla-chiusura"></a>

### Was beim Schließen geschieht

Der Client schließt nie eine Verbindung mit nicht festgeschriebenen
Änderungen, ohne zu fragen. Er zeigt „Offene Transaktion“ mit drei
Möglichkeiten: Commit, Rollback, Abbrechen. Das geschieht, wenn:
- Sie Deer Client schließen;
- Sie eine Verbindung trennen oder **Datenbank › Alle trennen** wählen;
- Sie einen Editor mit eigener Verbindung schließen oder dessen Verbindung
  wechseln.

Mit „Abbrechen“ wird der Vorgang angehalten, und alles bleibt offen.

Gut zu wissen: Bricht die Verbindung bei offener Transaktion ab und öffnet
der Client sie neu, sind die nicht festgeschriebenen Änderungen verloren.
Der Client weist darauf hin und führt die Anweisung nicht aus.

<a id="quando-una-query-è-ferma"></a>

### Wenn eine Abfrage hängt

Läuft eine Anweisung länger als die Schwelle (Einstellungen, Seite
„Ausführung“, 5 Sekunden; 0 schaltet ab), nennt der Tab die Sitzung, auf die
gewartet wird, wie lange deren Transaktion offen ist und, soweit die Rechte es
erlauben, Programm und letzte Anweisung. Dort gibt es „Meine abbrechen“, „Jene
beenden“ (nach Bestätigung) und „Kette anzeigen“. Hält eine offene Transaktion
andere auf, erscheint „Sie blockieren … Sitzungen“ mit Commit und Rollback.
Fortschritt wird nur angezeigt, wenn der Server ihn meldet. Die Prüfung nutzt
eine eigene Verbindung (PostgreSQL, MySQL, MariaDB, SQL Server, Oracle, H2).

<a id="7-strumenti"></a>

## 7. Werkzeuge

Die Werkzeuge finden Sie unter **Extras**. Sie arbeiten mit der
im Navigator ausgewählten Verbindung oder mit der des aktiven Editors. Lange
Vorgänge erscheinen unter **Fenster › Hintergrundaufgaben**, wo Sie sie
abbrechen können.

<a id="copiare-ed-esportare-tabelle"></a>

### Tabellen kopieren und exportieren

![Das Kopieren von Tabellen](assets/transfer-light.png)

So kopieren Sie Tabellen in eine andere Datenbank:

1. Wählen Sie
   **Extras › Tabellen zwischen Datenbanken kopieren…**.
2. Wählen Sie das „Quellschema“ und haken Sie die Tabellen an.
3. Wählen Sie die „Zielverbindung“ und, falls nötig, „Zielkatalog“ und
   „Zielschema“. Leer bedeutet das Standardschema.
4. Wählen Sie die „Zeilen pro Block“ und ob „Fehlende Tabellen erstellen“
   angehakt bleiben soll.
5. Klicken Sie auf „Spalten“, um zu sehen, was geschehen wird: welche
   Tabellen erstellt und welche Spalten nicht kopiert werden.
6. Klicken Sie auf „Kopieren“.

Die erstellten Tabellen haben die Typen der Ziel-Engine, mit der Genauigkeit
der Quelle, soweit die Engine sie erreicht. Passt ein Wert nicht unverändert
hinein, zum Beispiel eine Dezimalzahl mit zu vielen Stellen, sagt es die Kopie,
bevor sie ihn schreibt: Mit „OK“ wird er abgeschnitten, gerundet oder konvertiert, mit
„Abbrechen“ werden die Zeilen dieser Tabelle nicht kopiert. In einer schon
vorhandenen Tabelle gelten deren Typen, ohne Rückfrage, außer bei Datums- und
Zeitwerten mit mehr als neun Nachkommastellen der Sekunde, die nicht
hineinpassen: Die Kopie fragt und schneidet sie mit „OK“ ab. Dasselbe gilt für das
Kopieren einer Tabelle aus dem Navigator.

Ist das Ziel im manuellen Commit, bleibt die Transaktion am Ende offen:
Bestätigen Sie mit Commit.

Um mehrere Tabellen zu exportieren, wählen Sie **Extras › Mehrere
Tabellen exportieren…**. Wählen Sie „Schema“, „Format“ und „Ordner“, haken
Sie die Tabellen an und klicken Sie auf „Exportieren“. Der Client schreibt
eine Datei pro Tabelle. Unter „Schema“ ist das aktuelle Schema der Verbindung
vorgewählt, wie in der „Datenbankdokumentation“.
Enthält der Ordner schon Dateien mit diesen Namen, listet der Client sie vor dem
Schreiben auf: Sie können sie ersetzen, andere Namen verwenden oder abbrechen. Eine
gespeicherte Aufgabe ersetzt sie ohne Rückfrage.

<a id="copia-anonimizzata-per-lo-sviluppo"></a>

### Anonymisierte Kopie für die Entwicklung

Um in der Entwicklung einen Teil der Produktionsdatenbank ohne die
personenbezogenen Daten zu haben:

1. Klicken Sie im Navigator mit der rechten Maustaste auf eine Tabelle und
   wählen Sie **Anonymisierte Kopie…**.
2. Geben Sie den „Filter (WHERE)“ ein, zum Beispiel `citta = 'Milano'`, und
   die Anzahl der „Startzeilen“ (0 = alle).
3. Haken Sie „Auch Kindzeilen“ an, wenn Sie auch die Zeilen möchten, die auf
   die gewählten verweisen (die Bestellungen eines Kunden), mit den „Ebenen“
   und dem Limit „Kindzeilen pro Beziehung“. Die Zeilen, auf die verwiesen
   wird (der Kunde einer Bestellung), sind immer dabei: Ohne sie wäre die
   Kopie nicht konsistent. Es gelten auch die virtuellen Fremdschlüssel,
   die im Raster deklariert wurden.
4. Klicken Sie auf „Vorschau“. Der Client liest die Quelle, nur mit
   `SELECT`, und zeigt die Tabellen mit den Zeilen und dem Grund, warum sie
   dabei sind, und die Spalten mit dem Wert, den sie in der Kopie haben
   werden.
5. Prüfen Sie die Spalten. Die sensiblen (die der Maskierungsregeln, die
   mit einem Namen wie E-Mail, Telefon, IBAN, Steuernummer, Geburtsdatum,
   und die Personennamen) werden zu erfundenen Werten im selben Format. Sie
   können die Wahl für jede Spalte ändern; „Im Klartext (ausdrückliche
   Wahl)“ kopiert den echten Wert und ist der einzige Weg, das zu tun.
6. Wählen Sie das Ziel: „Eine andere Verbindung“ (mit dem Schema)
   oder „Eine lokale Datei“ mit dem Format und der Datei.
7. Klicken Sie auf „Kopieren…“. Die Bestätigung zeigt die maskierten
   Spalten, die auf Ihren Wunsch im Klartext kopierten und das SQL, das
   ausgeführt wird. Die Standardschaltfläche ist „Abbrechen“; „Schreiben“
   kopiert.

Am Ende sagt der „Bericht“, wie viele Zeilen in jede Tabelle gelangt sind
und welche Spalten maskiert wurden.

Was konsistent bleibt:

- Derselbe Wert ergibt in allen Tabellen derselben Kopie denselben
  erfundenen Wert: Eine E-Mail, die als Schlüssel dient, auch als
  virtueller, findet weiterhin ihre Zeile. Wenn Sie einen Primärschlüssel
  maskieren, werden die Fremdschlüssel, die auf ihn verweisen, auf dieselbe
  Weise maskiert.
- Kein erfundener Wert ist einer der kopierten Originalwerte. Die E-Mails
  liegen auf `example.com`, `example.org` oder `example.net`; die IBANs
  haben die richtigen Prüfziffern; die Datumswerte verschieben sich um bis
  zu ein Jahr, vor oder zurück.
- Die erfundenen Werte stammen aus einem Geheimnis, das für diese Kopie
  erzeugt und nie gespeichert wird: Eine erneute Kopie ergibt andere Werte,
  und von der Kopie führt kein Weg zurück zu den echten Werten.

Was nicht möglich ist:

- In die Quellverbindung oder in eine schreibgeschützte Verbindung zu
  schreiben: Sie erscheinen nicht unter den Zielen.
- Eine lokale Datei, wenn die Policy des Administrators den Export
  verbietet.
- Eine Teilmenge über „Zeilen insgesamt, höchstens“ hinaus: Das Lesen hält
  an und fordert dazu auf, den Filter oder das Limit der Kindzeilen enger
  zu fassen.

<a id="attività-salvate"></a>

### Gespeicherte Aufgaben

Eine Kopie oder ein Export mehrerer Tabellen lässt sich speichern und
wiederholen.

1. Klicken Sie im Fenster der Kopie oder des Exports auf „Als Aufgabe
   speichern…“ und vergeben Sie einen Namen.
2. Um sie zu wiederholen, wählen Sie
   **Extras › Gespeicherte Aufgaben…**, wählen Sie die Aufgabe
   aus und klicken Sie auf „Ausführen“.

Die Aufgaben werden ohne Passwörter gespeichert. Wenn eine ihrer
Verbindungen nicht mehr existiert, weist der Client darauf hin.

Ein geöffnetes Fenster „Aufgaben“ wird beim Speichern einer Aufgabe
aktualisiert. Wurde die ausgewählte Aufgabe geändert oder existiert sie nicht
mehr, wenn Sie auf „Ausführen“ oder „Löschen“ klicken, weist der Client darauf
hin und führt weder etwas aus noch löscht er etwas. Aufgaben haben auch die Schritte „Schemas vergleichen“ und „Daten vergleichen“ (sie schreiben das Skript, ohne es auszuführen), „Dokumentation“, „Zustandsprüfung“ und „Codeanalyse“, die den Bericht in die gewählte Datei schreiben.

- In zusammengesetzten Aufgaben kann ein Schritt eine Verbindungsgruppe, eine Bedingung (`ok`, `failed`, `exists`, `${n} > 0`) und eine Wiederholung (`values`, `files`, `rows`, `group`) mit `${item}` verwenden; es gibt Schritte zum Importieren, Komprimieren, Starten eines Programms ohne Shell und Senden von Dateien per E-Mail oder SFTP an eingerichtete, aktivierte Ziele. «Probelauf» zeigt, was geschehen würde. Ändert sich ein Skript, darf der Zeitplan nicht mehr schreiben, bis er erneut gespeichert wird. «Administrationsskripte…» bietet nur lesende Abfragen; unter «Verbindungsgruppen» lässt sich die gemeinsame Serverliste von SQL Server lesen.

<a id="eseguire-uno-script-da-file"></a>

### Ein Skript aus einer Datei ausführen

1. Wählen Sie **Extras › Skript aus Datei ausführen…** und die
   „Datei“.
2. Wählen Sie, ob „Beim ersten Fehler anhalten“ angehakt bleiben soll.
3. Klicken Sie auf „Ausführen“ und bestätigen Sie: Der Client sagt, wie
   viele Anweisungen er ausführen wird.

Am Ende sehen Sie, wie viele Anweisungen ausgeführt wurden und wie viele mit
Fehler.

<a id="backup-e-ripristino"></a>

### Sicherung und Wiederherstellung

Sicherung und Wiederherstellung verwenden die Werkzeuge der Datenbank, die
auf Ihrem Computer installiert sein müssen.

| Datenbank | Sicherung | Wiederherstellung |
| --- | --- | --- |
| PostgreSQL | `pg_dump` | `psql` oder `pg_restore` |
| MySQL | `mysqldump` | `mysql` |
| MariaDB | `mariadb-dump` oder `mysqldump` | `mariadb` oder `mysql` |

Bei PostgreSQL richtet sich das Werkzeug für die Wiederherstellung nach dem
Inhalt der Datei, nicht nach der Endung: `pg_restore` für die Formate
`custom` und `tar` von `pg_dump`, `psql` für SQL-Dateien. Beide brechen beim
ersten Fehler ab.

Die Befehle unter **Extras** wirken auf die zuletzt benutzte Stelle: auf
die Verbindung der vorderen Registerkarte, wenn Sie dort arbeiten, oder auf die
im Navigator ausgewählte, wenn Sie zuletzt den Navigator benutzt haben. Die
Zeile „Verbindung“ des Fensters sagt, welche es ist.

1. Wählen Sie **Extras › Sicherung…** oder
   „Wiederherstellung…“.
2. Die Zeile „Programm“ sagt, welches Werkzeug verwendet wird. Liegt es
   nicht im `PATH`, geben Sie den „Werkzeugordner“ an.
3. Wählen Sie die „Datei“.
4. Klicken Sie auf „Sichern“ oder auf „Wiederherstellen“ und bestätigen Sie.

Die Ausgabe des Werkzeugs erscheint im Fenster. Das Passwort wird ihm über
die Umgebung übergeben, nicht über die Argumente. Eine Wiederherstellung
kann vorhandene Daten überschreiben. Ist die Datei der Sicherung
bereits vorhanden, fragt der Client, bevor er sie ersetzt.

Ist die Verbindung offen und das Passwort noch im Speicher, wird es nicht erneut
abgefragt. Andernfalls sagt das Fenster, das danach fragt, warum.

Bei Engines mit T-SQL öffnet **Extras › Sicherung…** die vom Server
ausgeführte Sicherung: vollständig, differenziell, Protokoll, Datei oder
Dateigruppe, auch nur als Kopie, in eine Datei auf dem Server oder an eine URL
mit bereits vorhandener Anmeldeinformation. Wählbar sind Komprimierung,
Prüfsumme, Verschlüsselung mit einem vorhandenen Zertifikat und Prüfung am
Ende. Die Anweisung wird vorher angezeigt und kann gespeichert werden. Ohne
Prüfung ist die Sicherung nur geschrieben, nicht kontrolliert. Die Sicherung
an eine URL wurde noch nicht mit einem echten Dienst erprobt.

Bei Oracle öffnen „Sicherung…“ und „Wiederherstellung…“ das Fenster **Data
Pump und RMAN**: Export und Import, die DDL einer Dump-Datei, Jobs anhalten,
fortsetzen oder beenden, RMAN-Skripte zum Speichern (ausgeführt mit Ihrem
eigenen Programm `rman`) und den Sicherungsverlauf. Dateien und Protokolle
liegen auf dem Server. Ein Data-Pump-Job läuft weiter, auch wenn die Anwendung
geschlossen wird.

Einschränkung: Bei den anderen Datenbanken meldet der Client, dass es für
diesen Vorgang kein natives Werkzeug gibt.

Bei T-SQL-Datenbanken gibt es zusätzlich die Wiederherstellung zu einem Zeitpunkt: im Navigator im Menü der Verbindung **Verwaltung › Wiederherstellen…**. Die Pfade sind die des Servers.

- **Sicherungen**: zeigt den Verlauf des Servers oder liest eine Datei oder URL; prüft die Lesbarkeit und listet die enthaltenen Dateien auf.
- **Wiederherstellung**: Zeitpunkt oder markierte Transaktion wählen. Der Client schlägt Vollsicherung, differenzielle Sicherung und Protokolle vor und nennt, falls eines fehlt, die Lücke und den letzten erreichbaren Stand. Standardmäßig entsteht eine neue Datenbank mit Dateien in freien Pfaden. Beim Überschreiben wird zuerst das Protokollfragment gesichert, die Sitzungen werden aufgelistet, der Name muss eingegeben werden, und auf PROD ist es ausgeschaltet. Man kann die Datenbank auch auf weitere Protokolle warten lassen oder nur Dateigruppen oder Seiten wiederherstellen (Seiten wurden noch nicht auf einem echten Server erprobt).
- **Momentaufnahmen**: erstellen, löschen und auf eine Momentaufnahme zurücksetzen. Das Zurücksetzen unterbricht die Kette der Protokollsicherungen: Danach ist eine vollständige Sicherung nötig.

Jede Anweisung wird zuerst gezeigt und läuft erst nach Bestätigung; im Nur-Lese-Modus wird nichts wiederhergestellt. Bei verwalteten Diensten, die diese Befehle nicht erlauben, sagt das Fenster es und bietet sie nicht an.

Unter Oracle lässt sich das RMAN-Skript auch mit dem auf diesem Rechner installierten Programm `rman` ausführen (**Mit RMAN ausführen…**): Zuerst wird bestätigt, das Kennwort geht über die Standardeingabe und nicht über die Argumente, die Ausgabe erscheint im Fenster. Beim Import liest **Was sich ändert…** das DDL der Datei, ohne zu importieren, und listet die Tabellen auf, die angelegt, überschrieben oder übersprungen werden. Ein Ordner ohne Rechte oder einer, der auf dem Server fehlt, wird vor dem Start gemeldet. Eine Serversicherung lässt sich mit **Als Aufgabe speichern…** sichern und aus den gespeicherten Aufgaben wieder öffnen, wo sie zu bestätigen ist.

<a id="sessioni-lock-e-dashboard"></a>

### Sitzungen, Sperren und Dashboard

- **Sitzungen**: Wählen Sie **Extras › Überwachung › Serversitzungen**.
  „Aktualisieren“ liest neu; „Alle … Sekunden“ tut dies von selbst. Bei
  einer Sitzung: „Abfrage abbrechen“ oder „Sitzung beenden“. Wird eine
  Sitzung beendet, verliert sie ihre nicht festgeschriebenen Änderungen.
- **Sperren**: Wählen Sie **Extras › Überwachung › Sperrenmonitor…**. Sie
  können „Alle 5 Sekunden aktualisieren“ anhaken.
- **Verbrauch** (Oracle und SQL Server): Die Sitzungen zeigen auch Programm, Rechner, Speicher sowie CPU, Lese- und Schreibvorgänge zwischen zwei Aktualisierungen. Sie können nach Spalte filtern, gruppieren, die Rangfolge wählen und mit «Plan anzeigen» den verwendeten Plan sehen. Der Sperrenmonitor hat die Reiter «Blockierer», «Teure Abfragen» und bei Oracle «Lange Vorgänge». Die Ansicht über mehrere Knoten eines Oracle-Clusters ist nicht an einem echten Cluster erprobt.
- **Dashboard**: **Extras › Überwachung › Server-Dashboard…** zeigt im
  Zeitverlauf „Aktive Sitzungen“, „Transaktionen pro Sekunde“ und
  „Lesevorgänge pro Sekunde“.
- **Serverzustand**: **Werkzeuge › Überwachung › Serverzustand…** vereint
  Übersicht der Verbindungen, Kennzahlen mit Schwellenwerten, Wartezeiten,
  Prüfungen, Parameter und Berichte, Vergleich zweier Server und
  Fehlerprotokoll. Regelmäßiges Lesen ist aus, bis du es einschaltest;
  Warnungen kommen nur bei offenem Fenster. Eine nicht durchführbare
  Prüfung erscheint als „nicht ausgeführt“ mit dem nötigen Recht. Jede
  Prüfung meldet je gefundener Zeile ein Problem: freier Speicher unter 10
  % (Verbindungen über 80 % des Maximums, wo der Speicher nicht lesbar
  ist), abgeschaltete Schutzfunktionen, Administratoren und schwache
  Passwörter, ungültige Objekte, fehlende oder über 7 Tage alte Sicherung,
  länger als eine Minute blockierte Sitzungen.

Einschränkung: Nicht alle Datenbanken bieten Sitzungen, Sperren oder
Statistiken. In diesem Fall weist der Client darauf hin.

Aus der gewählten Sitzung schaltet **Trace…** (Oracle) den Trace für eine Höchstdauer ein, verfolgt die eintreffenden Anweisungen (einige können fehlen) und öffnet die Trace-Datei vom Server oder vom Computer, mit Summen, Wartezeiten und Plan je Anweisung. Der Trace endet nach Ablauf der Zeit und beim Schließen der App; blieb er an, erscheint bei der nächsten Verbindung der Befehl zum Ausschalten. Bei T-SQL-Engines startet **Ereignisse aufzeichnen…** die Aufzeichnung dieser Sitzung.

Der Reiter **Verlauf** zeigt die gespeicherten Messwerte eines Indikators in einem gewählten Zeitraum; **Gehe zu** (oder ein Klick auf das Diagramm) führt zu Sitzungen, Dateien, Ereignisaufzeichnungen und fehlenden Indizes; im Protokoll erscheint zu einem bekannten Fehler die Erklärung. Prüfungen werden im **Zeitplaner** („Zustandsprüfungen“) auch als Systemjob geplant oder per Befehlszeile mit `--cli run --health <Verbindung> [--report datei.html]` ausgeführt.

<a id="job-del-server"></a>

### Serveraufträge

Für Oracle und SQL Server zeigt **Administration → Serveraufträge…** (auch über den Auftragsordner im Navigator) die Aufträge, die im Server laufen. Das sind nicht die geplanten Aufgaben von Deer Client, die auf deinem Rechner laufen.

- Die filterbare Liste nennt letztes Ergebnis, Dauer, nächsten Start, Besitzer, Kategorie, wiederholte Fehler und warum ein Auftrag nicht startet. «Verlauf» zeigt die Ausführungen Schritt für Schritt, mit der Servermeldung und den nicht gestarteten Schritten.
- Aufträge lassen sich aktivieren, deaktivieren, starten (in SQL Server auch ab einem Schritt), anhalten und löschen; anlegen und ändern geht über ein Formular mit Schritten und Zeitplänen. Jeder Befehl wird vorher gezeigt und läuft erst nach Bestätigung. Im Nur-Lesen-Modus kann man nur ansehen.
- «Vollständiges Skript» legt den Auftrag neu an; «Überschneidungen» nennt die Aufträge, die sich bei den nächsten Starts überlappen. Operatoren, Warnungen, Mailprotokoll, Ketten und DBMS_JOB-Aufträge stehen unter **Serverlisten…**.

„Weitere Objekte…“ erstellt und ändert Operatoren, Warnungen (mit dem zu benachrichtigenden Operator oder dem zu startenden Job), Mailkonten und -profile und bei Oracle Programme, Zeitpläne, Jobklassen, Zeitfenster und Ketten mit Schritten und Regeln; ein DBMS_JOB-Job lässt sich in den Scheduler überführen. Jeder Befehl wird vorher gezeigt; das Mailpasswort bleibt maskiert und die Testnachricht wird erst nach der Bestätigung mit dem Empfänger gesendet.

<a id="utenti-ruoli-e-permessi"></a>

### Benutzer, Rollen und Berechtigungen

In „Verwaltung“ legen Sie auf der Registerkarte **Benutzer und Rollen** Benutzer und Rollen an, ändern und löschen sie. Beim Bearbeiten stehen integrierte Rollen in einer eigenen Gruppe; eine nicht angezeigte Rolle bleibt unangetastet.

- **Berechtigungen…** zeigt die effektiven Rechte mit den Rollen, von denen sie kommen, und der Verweigerung, die sie aufhebt. Eigentümer- und Superuser-Rechte werden nicht mitgezählt.
- Dort erteilen, verweigern (wo die Engine das kennt) und entziehen Sie Rechte, vergleichen zwei Benutzer und legen einen wie einen anderen an. Das Passwort wird nie kopiert.
- Wo die Engine sie kennt, gibt es Serveranmeldungen, Benutzer ohne Anmeldung, Profile, Kontingente und Rollenmitglieder.

Jeder Befehl wird vor der Ausführung angezeigt. Zeigt der Server nur einen Teil der Rechte, sagt das Fenster das.

Bei den T-SQL-Engines gehören auch die Serverberechtigungen dazu, und die Liste der Anmeldungen hat **Weitere Benutzer und Rollen…**: Benutzer ohne Anmeldung, Serverrollen und Anwendungsrollen. Unter MySQL und MariaDB zeigt **Berechtigungen** die effektiven Rechte (global, Datenbank, Tabelle, Spalte und Routine) und erlaubt, sie zu erteilen und zu entziehen. Der Berechtigungsreiter eines Objekts zeigt auch Verweigerungen und Spaltenrechte.

<a id="spazio"></a>

### Speicherplatz

Bei Oracle und SQL Server zeigt «Verwaltung → Speicherplatz…» Dateien und Container (Tablespaces und Dateigruppen) mit Größe, belegtem und freiem Platz, automatischem Wachstum und Maximum. «Was belegt ihn» listet die größten Objekte des Containers; bei Oracle zeigt «Dateikarte» die letzten Extents, die das Verkleinern verhindern. Weitere Reiter zeigen Protokoll, temporäre Datenbank, Undo und temporären Speicher.

Bei der Wahl einer Datendatei erscheint die Prognose, wann der Container voll ist, mit ihrer Unsicherheit. Sie nutzt den von der App erfassten Verlauf (Analyse → Wachstum): Bei weniger als 7 erfassten Tagen über mindestens eine Woche gibt es keine Prognose.

Dateien lassen sich hinzufügen, vergrößern, verkleinern und entfernen, das Wachstum ändern, Tablespaces und Dateigruppen anlegen, als Standard wählen und schreibschützen. Bei Oracle erstellt der Reiter «Neuaufbau» ein Skript, das Tabellen, Indizes und LOBs verschiebt oder neu aufbaut. Jede Anweisung wird zuerst gezeigt und erst nach Bestätigung ausgeführt; bei schreibgeschützten Verbindungen fehlen die Aktionen.

Unter Oracle erfasst der Reiter **Optimiererstatistiken** die Statistiken einer Tabelle (Stichprobe, Histogramme), sperrt sie, exportiert sie in die Tabelle `DC_STATS`, liest sie wieder ein oder stellt sie aus dem Verlauf her; jede Aktion wird angezeigt und bestätigt. Die Liste zum Neuaufbau enthält auch einzelne Partitionen von Tabellen, Indizes und LOBs.

<a id="misura-e-piano-di-manutenzione"></a>

### Messung und Wartungsplan

Bei einem Server mit T-SQL öffnet der Eintrag „Messung und Wartungsplan…“ einer Verbindung, eines Schemas oder einer Tabelle ein Fenster, das erst auf Anforderung liest. Im Reiter „Indizes“ liest „Messen“ die Fragmentierung und bei Stichprobe oder vollständigem Lesen (nach einer Kostenwarnung) die Seitendichte; „Abbrechen“ beendet die Messung. Jeder Index erhält einen Vorschlag mit Begründung nach den gewählten Schwellwerten. Sie können neu aufbauen (auch online, fortsetzbar, mit Füllfaktor), reorganisieren, deaktivieren, anhalten und fortsetzen.

Die Reiter „Statistiken“, „Komprimierung“ und „Prüfungen“ listen Statistiken mit Alter, Stichprobe, Änderungen und Histogramm, schätzen die Komprimierung und prüfen die Integrität, ohne Reparaturen anzubieten. Der Reiter „Plan“ stellt die Schritte mit Reihenfolge, Zeitlimit und ausgeschlossenen Objekten zusammen und speichert sie als Skript, App-Aufgabe oder Serverjob. Jede Änderung zeigt das SQL und verlangt eine Bestätigung; bei Nur-Lese-Verbindungen bleibt nur das Lesen.

Die Messung umfasst auch Heaps (Tabellen ohne gruppierten Index, die nur neu aufgebaut werden können) und Columnstore-Indizes, bei denen der Prozentsatz den gelöschten Zeilen entspricht. Der Plan kann mit einem Schritt **Vollständige Datenbanksicherung** beginnen, geschrieben in den Sicherungsordner des Servers.

<a id="deadlock-già-avvenuti"></a>

### Vergangene Deadlocks

Wählen Sie **Werkzeuge › Überwachung › Deadlocks…**, um zu sehen, wer wen blockiert hat. Mit einer SQL-Server-Verbindung liest der Client die Deadlocks, die der Server noch speichert; mit **Datei öffnen…** liest er einen `.xdl`-Bericht, auch ohne Verbindung.

- Gleiche Deadlocks bilden eine einzige Gruppe, mit Anzahl und Zeitraum der Wiederholungen.
- **Diagramm** zeigt Prozesse, Ressourcen und Wartebeziehungen, die abgebrochene Sitzung ist hervorgehoben. **Text** erzählt dasselbe und nennt mögliche Abhilfen, die nie angewendet werden.
- **Datei speichern…** schreibt den Bericht des gewählten Falls. Er enthält die Anweisungen der Sitzungen: vor dem Weitergeben prüfen.

Grenze: Der Server behält nur die letzten Ereignisse, und zum Lesen ist die Berechtigung nötig, den Serverstatus zu sehen. Das Lesen ändert nichts.

<a id="piani-del-server"></a>

### Serverpläne

Bei SQL Server zeigt der Reiter **Serverpläne** (Menü **Verwaltung** der Verbindung) die im Query Store gespeicherten Pläne, der eingeschaltet sein muss, mit Status, letzter Ausführung und Messwerten.

- **Auf dem Server erzwingen** und **Bindung aufheben** zeigen die Anweisung und führen sie erst nach Bestätigung aus. **Prüfen** sagt, mit welchem Plan die Abfrage zuletzt lief.
- Zu jedem erzwungenen Plan kann eine **Notiz** mit Grund, Messwerten und Prüfdatum geschrieben werden: An diesem Tag erinnert Deer Client beim Start daran. Die Notizen bleiben auf diesem Computer.
- **Nur erzwungene Pläne** listet alle auf; die nicht anwendbaren stehen in Rot mit dem Grund, der erscheint, nachdem die Abfrage erneut gelaufen ist.
- Die anderen Reiter wenden Hinweise auf eine Abfrage an, ohne ihren Text zu ändern (SQL Server 2022 oder Azure), verwalten Planhinweislisten und zeigen Empfehlungen mit dem vorgeschlagenen Skript. Die automatische Korrektur wird nur über ihre Schaltfläche eingeschaltet.

Das Öffnen des Reiters ändert nichts; im Nur-Lese-Modus kann man nur nachsehen. Andere Systeme haben diesen Reiter noch nicht. Der Planvergleich im Editor, „Plan zum Vergleich behalten“, ändert nichts auf dem Server.

**Datenbanken und Server.** Über das Menü der Verbindung, **Verwaltung ›
Datenbanken und Server…** (oder **Serverparameter…**), soweit die Datenbank es
erlaubt, legst du Datenbanken an, benennst sie um, löschst sie, schaltest sie
offline und online, in den Einzelbenutzermodus, trennst sie und fügst sie wieder
an, änderst ihre Eigenschaften und liest und änderst die Serverkonfiguration. Vor
der Ausführung siehst du den Befehl, den Umkehrbefehl, ob ein Neustart nötig ist
und welche Sitzungen beendet werden.

Zum Löschen musst du den Namen der Datenbank eingeben. In PROD-Umgebungen bleiben
zerstörende Aktionen aus, bis du sie im Fenster erlaubst. Eine im
Einzelbenutzermodus verbliebene Datenbank wird gemeldet, mit der Schaltfläche
«Für alle öffnen».

Eine im Einzelbenutzermodus gebliebene Datenbank wird auch beim Verbinden gemeldet, mit dem Befehl zum Öffnen. In einem Oracle-Cluster wählt man, ob ein Parameter für alle Instanzen oder für eine gilt. Der **Abfrageverlauf** dient zum Vergleich vor und nach einem Wechsel der Kompatibilität.

Bei Oracle nutzt derselbe Reiter SQL Plan Management (`DBMS_SPM`). Ein bekannter Plan lässt sich fixieren, aktivieren, deaktivieren, löschen, prüfen und nur dann annehmen, wenn er besser ist, immer nach Anzeige der Anweisung. „Pläne im Speicher“ lädt einen Plan aus dem Shared Pool oder wendet den Plan einer Variante auf die ursprüngliche Abfrage an, ohne ihren Text zu ändern. „Pläne exportieren…“ und „Pläne importieren…“ bringen sie über eine Zwischentabelle in eine andere Datenbank; vorhandene Outlines lassen sich ansehen.

Der Reiter „Berater (Lizenz)“ bietet den Berater für eine Abfrage, SQL-Profile und Empfehlungen zu Indizes, materialisierten Sichten und Partitionen. Sie erfordern kostenpflichtige Oracle-Pakete: Er wird erst aktiv, nachdem du für diese Verbindung die Lizenz bestätigt hast; die Wahl lässt sich widerrufen, und die Richtlinie `forbidLicensedDiagnostics` verbietet ihn. Skripte öffnen sich im Editor und laufen nie von selbst.

<a id="eventi-del-server"></a>

### Serverereignisse

**Extras → Überwachung → Serverereignisse** (T-SQL-Systeme) zeichnet auf dem Server auf, was von allen Anwendungen eintrifft. Der **Schnellstart** beantwortet eine Frage: Abfragen über eine Sekunde, Fehler, Blockierungen, Anweisungen einer Sitzung. **Neu** und **Bearbeiten** wählen Ereignisse, Felder, Filter, Ziel und Grenzen.

- Jeder Befehl wird zuerst angezeigt und bestätigt; bei Nur-Lesen läuft er nicht. Systemsitzungen lassen sich weder ändern noch löschen.
- Eine Aufzeichnung endet an der Zeit- oder Ereignisgrenze oder beim Schließen des Fensters; bricht die Verbindung ab, warnt die nächste mit dem Befehl zum Anhalten.
- Die Daten werden alle 2 Sekunden neu gelesen; sie lassen sich filtern, gruppieren und als CSV exportieren. Hat der Server Ereignisse verworfen, gelten die Summen als unvollständig.
- In Anweisungen geschriebene Werte bleiben verborgen, bis **Werte anzeigen** gewählt wird; im Speicher und in den Dateien des Servers stehen sie trotzdem.
- **Datei auf dem Server öffnen** liest eine Ereignisdatei über den Server.

Die Berechtigungen VIEW SERVER STATE und ALTER ANY EVENT SESSION sind nötig. Bei Azure SQL Database gelten die Sitzungen je Datenbank, mit den Berechtigungen VIEW DATABASE STATE und ALTER ANY DATABASE EVENT SESSION.

<a id="cifratura-chiavi-e-certificati"></a>

### Verschlüsselung, Schlüssel und Zertifikate

Bei SQL Server zeigt **Verwaltung › Verschlüsselung, Schlüssel und Zertifikate…**, welche Datenbanken mit welchem Zertifikat verschlüsselt sind, und listet Schlüssel und Zertifikate der Datenbank der Verbindung und von `master`.

- Jedes abgelaufene oder innerhalb von 90 Tagen ablaufende Zertifikat hat seine Warnung, ebenso eines ohne verzeichnete Sicherung. Sagt der Server nicht, ob eine Sicherung existiert, steht dort „unbekannt“.
- **Neuer Schlüssel…** legt Hauptschlüssel, Zertifikate sowie asymmetrische und symmetrische Schlüssel an; **Sichern…** kopiert den Hauptschlüssel oder ein Zertifikat in Dateien auf dem Server. Das SQL wird vorher mit verdeckten Kennwörtern gezeigt und läuft erst nach Bestätigung.
- **Geschützte Spalten lesen…** öffnet die Verbindung mit einer PKCS12-Schlüsseldatei neu (Always Encrypted): anfangs aus, Reiter und Raster zeigen „SPALTEN IM KLARTEXT“, jede Ausgabe der Werte (Kopie, Export, Übertragung, Vergleich) fragt nach, geplante Aufgaben und Assistenten lehnen sie ab und Variablenwerte werden als Parameter gesendet. Dabei lassen sich Spaltenschlüssel erstellen und vorhandene Spalten in einer geprüften Transaktion verschlüsseln.
- **Datenbank verschlüsseln…** aktiviert TDE erst, nachdem die Zertifikatskopie auf einem Testserver geöffnet wurde.

Grenze: Sichere Enklaven sind nicht verfügbar.

<a id="istanza-repliche-redo-e-archivio"></a>

### Instanz: Replikate, Redo und Archiv

Bei Oracle und SQL Server hat das Menü der Verbindung «Verwaltung → Instanz (Replikate, Redo, Archiv)…». Mit «Aktualisieren» werden die Ansichten neu gelesen.

- Replikate: Verfügbarkeitsgruppen, Datenbanken und Listener von SQL Server; Rolle und Verzögerungen eines Oracle-Standby mit den Archivzielen.
- Oracle-Redo: Gruppen, Mitglieder und ein Raster der Logwechsel der letzten 30 Tage nach Servertag und -stunde.
- Archivmodus, Kontrolldateien und Wiederherstellungsbereich, mit Warnung, wenn er fast voll ist oder innerhalb von 24 Stunden voll wird.
- Pluggable Databases: öffnen, schließen, anlegen, klonen und löschen; zum Löschen wird der Name eingegeben.
- Failover bei SQL Server: nur verbunden mit einem synchronen sekundären Replikat. Ein erzwungenes gibt es nicht.

Aktionen sind aus, bis in der Verbindung «Administrative Aktionen aktivieren» angehakt ist; im Nur-Lese-Modus und bei Verbot durch die Richtlinie bleiben sie aus. Jede zeigt den Befehl und fragt nach Bestätigung. Oracle-Verbindungen haben zudem die «Administrative Rolle» (SYSDBA oder SYSOPER), immer neben der Umgebung sichtbar. Starten und Stoppen der Instanz und der Wechsel der aktuellen Pluggable Database fehlen. Ansichten und Aktionen für Standby und Verfügbarkeitsgruppen wurden nicht an replizierten Servern erprobt.

Bei aktivierten Aktionen zeigen **Instanz herunterfahren…** und **Instanz starten…** (Oracle, Rolle SYSDBA oder SYSOPER) die Schritte und fragen Passwort und Verbindungsnamen ab; das Herunterfahren listet die unterbrochenen Sitzungen und schließt die Verbindung ohne Neuverbindung. „In einem Editor verwenden“ bereitet den Wechsel der Pluggable Database vor, und die Ansichten können sich alle 10 Sekunden aktualisieren.

<a id="offuscare-il-codice-di-oracle"></a>

### Oracle-Code verschleiern
«Verwaltung → Code verschleiern…» macht mit dem Serverpaket Prozeduren, Funktionen und Typ- und Package-Bodys unlesbar; Spezifikationen nur, wenn Sie sie wählen. Verschleiern ist nicht Verschlüsseln.

Zuerst wird der Quelltext jedes Objekts in einen neuen Ordner gespeichert und zurückgelesen; nur was übereinstimmt, kommt in Vorschau und Bestätigung, und die Ausgabe nennt das Ergebnis je Objekt. «In Datei verschleiern…» schreibt dagegen die verschleierten .plb-Dateien, ohne die Datenbank zu ändern.

<a id="risorse-del-server-e-carichi"></a>

### Serverressourcen und Last

Unter Oracle und SQL Server zeigt «Verwaltung → Ressourcen und Last…» Pläne oder Pools, Gruppen, Grenzen, zugeordnete Sitzungen, Verbrauch und bei Oracle Zeitfenster und Dienste.

Jede Änderung läuft über Vorschau und Bestätigung; der Umkehrbefehl lässt sich vor der Änderung im Editor öffnen.

Auch mehrere Grenzen oder Benutzer lassen sich auf einmal ändern; man kann testen, wo ein Benutzer landen würde, ohne etwas zu aktivieren, und unter SQL Server die Klassifizierungsfunktion anlegen und aktivieren (nur wenn sie eine vorhandene Gruppe liefert).

<a id="gruppi-di-dischi-asm"></a>

### ASM-Diskgruppen

Unter Oracle zeigt «Verwaltung → ASM-Diskgruppen…» Gruppen, nutzbaren Platz unter Berücksichtigung der Redundanz, Datenträger mit Fehlern, Dateien, Aliasse und Rebalancing. Die Unterstützung wurde noch nicht an einem echten ASM erprobt.

Datenträger hinzufügen und entfernen, Stärke ändern und Gruppen anlegen laufen über Vorschau und Bestätigung; das Entfernen ist gesperrt, wenn der Platz nicht reicht.

Außerdem: ein Tab für Fehlergruppen, Ein- und Aushängen, Attribute, Löschen einer leeren Gruppe und die Redundanz einer neuen Gruppe. Für die ASM-Instanz wähle in der Verbindung die Rolle SYSASM; ohne ASM ist der Menüeintrag deaktiviert.

<a id="sistema-del-server-via-ssh"></a>

### System des Servers über SSH

«Verwaltung → System des Servers…» nutzt den SSH-Tunnel der Verbindung, um auf einem Linux-Server CPU, Speicher, Datenträger, Netzwerk, Prozesse, Systemprotokolle und Crontab zu lesen. Die Befehle sind fest, nur lesend und sichtbar; die Suche filtert die gelesenen Zeilen.

Die Funktion wird in der Verbindung aktiviert («Serversystem über SSH lesen»); die Richtlinie `forbidSystemAccess` verbietet sie. Protokolle lassen sich live verfolgen und ganz durchsuchen, einige Konfigurationsdateien lesen, der Verlauf von CPU, Speicher, Datenträgern und Netz ansehen, von einem Prozess zu seiner Sitzung springen und die Crontab bearbeiten: Vor dem Speichern siehst du die Unterschiede, die vorherige Kopie bleibt auf diesem Rechner und eine von anderen geänderte Crontab wird nicht überschrieben.

<a id="oracle-apex-e-ords"></a>

### Oracle APEX und ORDS

Unter Oracle zeigt «Verwaltung → APEX und REST-Dienste…» Workspaces, Anwendungen, Seiten, REST-Schemas, Module, Handler und Rollen des verbundenen Schemas.

Codesuche und Export öffnen die Abfrage im Editor; Änderungen an Diensten laufen über Vorschau und Bestätigung.

Der Navigator zeigt Ordner für APEX-Workspaces, -Anwendungen und -Seiten, wenn APEX vorhanden ist. Export und Modulskript lassen sich auch in Dateien speichern; «Adresse testen…» ruft einen REST-Handler mit Methode, Parametern und Rumpf auf, verlangt für ändernde Aufrufe eine Bestätigung, ist dafür bei schreibgeschützten Verbindungen sowie durch die Richtlinie `forbidRestCalls` gesperrt und hält Zugangsdaten nur im Schlüsselbund.

<a id="aggiornamento-di-versione-di-oracle"></a>

### Versionsupgrade von Oracle

Unter Oracle hat «Verwaltung → Versionsupgrade…» eine Registerkarte je vorgesehenem Ziel (19, 21, 23): ungültige Objekte, entfernte oder veraltete Funktionen im Code des Schemas, überholte Parameter und Typen, mit Ersatz und Quelle.

BLOCK kennzeichnet, was nicht mehr funktioniert, CHANGE, was sich ändert, NOT_CHECKED, was nicht geprüft werden konnte, etwa verschleierter Code und dynamisches SQL. Die Analyse liest nur und aktualisiert den Server nicht.

Auch für SQL Server, nach 2019, 2022, 2025 und Azure SQL Database. Nicht lesbare Regeln gelten als nicht geprüft; der Bericht lässt sich speichern, mit einem früheren vergleichen, und das Objekt öffnet sich an der Zeile. Auf der Kommandozeile: `deer-client upgrade-check --connection Name --target Version --report datei.tsv --previous alt.tsv` (Exit-Code 1 bei Blockern).

<a id="java-librerie-e-altri-oggetti-di-oracle"></a>

### Java, Bibliotheken und weitere Oracle-Objekte
Der Baum hat Ordner für Bibliotheken, Operatoren, Indextypes, Cluster, Dimensionen, Anwendungskontexte und Java-Objekte, mit DDL, Abhängigkeiten, Rechten und Löschen nach Bestätigung; «Verwaltung → Java und andere Objekte…» listet sie gemeinsam, mit Kompilieren und Auflösen.

- Eine Java-Quelle wird auf ihrer Seite geöffnet und geändert: Kompilierfehler führen zur Zeile.
- «Java laden…» nimmt .java-, .class- und .jar-Dateien bis 4 MB: zuerst wird aufgelistet, was erstellt oder ersetzt wird. Für Binärdateien dient die Hilfstabelle CREATE$JAVA$LOB$TABLE.

<a id="file-di-rete-di-oracle"></a>

### Netzwerkdateien von Oracle
«Verwaltung → Netzwerkdateien…» öffnet und speichert tnsnames.ora, sqlnet.ora und listener.ora: prüft die Klammern, erhält Kommentare, zeigt die geänderten Zeilen und legt die .bak-Kopie an.

- Jeder Eintrag lässt sich einzeln ändern, auch über die Felder HOST, PORT und SERVICE_NAME; mit IFILE eingebundene Dateien öffnet man aus der Liste.
- Der Aliastest ohne Anmeldedaten unterscheidet fehlenden Namen, unerreichbares Netz, fehlenden Listener und unbekannten Dienst.
- Status, Start und Stopp des Listeners nutzen das installierte lsnrctl, lokal oder auf einem anderen Rechner per ssh mit Schlüssel, nach Bestätigung.
- Im Verbindungsfenster füllen «Aus LDAP…» und «Aus Wallet…» die URL aus. Enthält das Paket `ewallet.p12`, wird dessen Passwort dort erfragt und getrennt vom Datenbankpasswort im Anmeldespeicher abgelegt. Das SSO-Wallet (`cwallet.sso`) wird nicht geöffnet: es braucht die Bibliothek oraclepki.

<a id="edizioni-di-oracle"></a>

### Oracle-Editionen
«Verwaltung → Editionen…» zeigt den Editionsbaum, die aktuelle Edition, eigene oder geerbte Objekte und die Unterschiede zur übergeordneten. Die Edition des Tabs steht in der Editorleiste.

- Die Edition wird je Verbindung (Feld «Edition») oder je Tab mit dem ALTER-SESSION-Skript gewählt; sie bleibt nach einer Neuverbindung erhalten.
- Das Kompilieren eines geerbten Objekts fragt nach: es entsteht eine Kopie in der aktuellen Edition.
- Das Vergleichsskript zeigt die abweichenden Codezeilen zwischen zwei beliebigen Editionen.
- Vor dem Löschen einer Edition werden die verlorenen Objekte aufgelistet. Das Aktivieren eines Benutzers ist unumkehrbar.

<a id="riorganizzazione-in-linea-delle-tabelle-di-oracle"></a>

### Online-Reorganisation von Oracle-Tabellen
«Verwaltung → Online-Reorganisation…» verwendet DBMS_REDEFINITION: für die gewählte Tabelle, auch in einem anderen Schema, werden Voraussetzungen, Rechte und Platz geprüft, bevor etwas angelegt wird; dann entsteht die Zwischentabelle (Tablespace, Spalten, Partitionen, Komprimierung), und Daten, Kommentare und abhängige Objekte werden kopiert.

- Die Auftragsansicht zeigt Kopierfortschritt, Größen, noch nicht synchronisierte Änderungen und die Dauer der letzten Synchronisierung: daraus ergibt sich die Schätzung der Schlusssperre.
- Halb fertige Arbeiten werden beim Verbinden gemeldet: synchronisieren, abschließen oder abbrechen.
- Bei Fehlern an kopierten Objekten braucht der Abschluss eine eigene Bestätigung.

<a id="oggetti-collezioni-e-cursori-di-oracle-nei-risultati"></a>

### Oracle-Objekte, Collections und Cursor in Ergebnissen
Ein Objekt, eine Sammlung oder eine CURSOR(...)-Spalte erscheint in der Zelle als Zusammenfassung (Typ, Anzahl der Elemente, erste Werte); beim Öffnen wird der Wert als Baum erkundet und kopiert.

- Gelesen werden bis zu 100 Zeilen oder Elemente und 8 Ebenen; Abgeschnittenes ist mit «@tagliato» markiert. Zusammengesetzte Werte lassen sich nicht ändern.
- Sammlungen öffnen sich als Raster; «Zusammengesetzte Spalte flach anzeigen…» stellt die Attribute in Spalten, zum Kopieren oder Speichern als CSV. Das gilt auch für Arrays und Strukturen anderer Engines.
- Beim JSON-Export bleibt die Struktur erhalten.

<a id="ripristino-di-oracle-a-un-istante"></a>

### Oracle auf einen Zeitpunkt wiederherstellen
Unter Oracle sammelt «Verwaltung → Wiederherstellung auf einen Zeitpunkt…» Wiederherstellungspunkte, das Flashback-Database-Fenster, die Abdeckung durch Backups und Redo, Tablespaces, Pluggable Databases und Dateien.

- Normale und garantierte Wiederherstellungspunkte werden nach einer Vorschau erstellt und gelöscht.
- Die Zeitleiste zeichnet Backups, Redo, Punkte und das Flashback-Fenster, mit der Liste darunter.
- Ein Zeitpunkt oder eine SCN außerhalb der Abdeckung ergibt kein Skript.
- RMAN-Skripte (Zeitpunkt, SCN, Punkt, Duplikat, Tablespace, Pluggable Database, Datei) öffnen sich im Editor. Bei aktivierten Verwaltungsaktionen lassen sie sich auch mit dem auf dem Rechner installierten RMAN starten (für das Duplikat muss der Alias der Hilfsinstanz im Wallet stehen).
- Vor dem Start werden die nach dem Punkt geänderten Objekte aufgelistet und in der Bestätigung wiederholt.

<a id="replica-code-e-altri-oggetti-del-server"></a>

### Replikation, Warteschlangen und weitere Serverobjekte

Bei SQL Server und Oracle enthält das Menü «Verwaltung» auch die Werkzeugbereiche des Servers: Ansichten in Reitern, mit «Aktualisieren» neu gelesen, und Aktionen, die den Befehl zeigen und eine Bestätigung verlangen, mit denselben Regeln wie bei der Instanz. Schaltflächen, die eine Abfrage oder ein Skript vorbereiten, öffnen den Text im SQL-Editor, ohne ihn auszuführen.

**Replikation** (SQL Server): Verteiler (auch einzurichten und zu entfernen), Publikationen und Artikel, Abonnements mit ausstehenden Befehlen, Agent-Fehler und Latenz der Testtoken. Transaktions-, Merge- und Peer-to-Peer-Publikationen anlegen, Zeilen und Spalten filtern, andere Agent-Konten wählen (das Kennwort ist maskiert und wird nicht gespeichert), neu initialisieren und entfernen. „Vollständiges Skript“ erzeugt das Skript je Server ohne Kennwörter.

**Verfügbarkeitsgruppen** (SQL Server): Voraussetzungen je Datenbank, Datenbanken, Replikate und Listener hinzufügen und entfernen, Synchronisierung, Sicherungspräferenz und Lese-Routing. „Gruppe serverübergreifend anlegen“ nutzt je eine Verbindung für Primär- und Sekundärserver: prüft die Voraussetzungen auf beiden und führt dann die Schritte der Reihe nach aus. Nach einem Fehler geht es beim fehlgeschlagenen Schritt weiter; es gibt das Skript je Server und die Befehle zum Rückgängigmachen.

**Protokollversand** (SQL Server): letzte Sicherung, Kopie und Wiederherstellung mit Verzögerung und Warnung über dem Schwellenwert, Fehler, Sicherung des Protokollfragments, Umschalten auf den Sekundärserver und Entfernen. „Geführte Einrichtung“ richtet Primär- und Sekundärserver in einem Schritt ein, mit optionalem Überwachungsserver, nachdem Ordner, Wiederherstellungsmodell und Auftragsdienst geprüft sind. „Welche Logs fehlen“ listet sie namentlich auf.

**Datenänderungen** (SQL Server): Status von Erfassung (CDC) und Nachverfolgung je Datenbank und Tabelle, Ein- und Ausschalten, Aufträge mit Verzögerung, Fehler und Warnungen bei geänderter Tabellenstruktur. Die Änderungen eines Bereichs öffnen sich als Abfrage im Editor und lassen sich dort exportieren: die Erfassung liefert Werte vorher und nachher, die Nachverfolgung nur Schlüssel und Operation. Auf dem Server maskierte Spalten bleiben maskiert. Ein bereits bereinigter Anfang führt zu einem Fehler statt zu einer Teilliste.

**Nachrichtenwarteschlangen**: bei Oracle Warteschlangen, Abonnenten, Weiterleitung und Privilegien; bei SQL Server Warteschlangen, Dienste, Typen, Verträge, Routen, Prioritäten, Berechtigungen und in der Übertragung hängende Nachrichten mit Grund. Warteschlangen anlegen, starten, stoppen und löschen, Nachrichten lesen ohne zu entfernen, Berechtigungen, Aktivierung, Prioritäten und Weiterleitung ändern und Skripte erhalten. Vor dem Leeren oder Löschen wird gezeigt, was betroffen ist.

**Serverobjekte**: bei SQL Server Server- und Anmeldetrigger, Endpunkte, Anmeldeinformationen, Auftragsproxys, Sicherungsmedien und Dienste; bei Oracle Datenbank- und Anmeldetrigger. Sie haben auch Ordner im Navigator. Sie werden mit Bestätigung angelegt, geändert, aktiviert, deaktiviert und gelöscht, mit Skripten ohne Geheimnisse. Nach dem Anlegen oder Aktivieren eines Anmeldetriggers wird eine neue Verbindung getestet: schlägt sie fehl, lässt er sich über die noch offene Verbindung deaktivieren. Beenden und Neustarten von Diensten zeigen zuerst die Sitzungen.

**Speicher**: verbrauchende Komponenten, Objekte im Speicher, erteilte und wartende Zuteilungen und unter Oracle die Empfehlungssichten für SGA, PGA, Buffer Cache und Shared Pool. Beim Ändern eines Parameters werden auch der Rückweg und ein nötiger Neustart angezeigt.
Über den Ratgeber-Sichten zeigt eine Kurve die Schätzung des Servers mit dem aktuellen Wert (ist die Erfassung aus, wird das gesagt). Aus Objekten im Speicher, Plänen und Shared Pool öffnet man Objekt oder Abfrage im Editor.

**In-Memory-Tabellen**: Verbrauch, Hash-Indizes mit Kettenlänge, native Module, Kandidaten aus der beobachteten Nutzung und Konvertierungshindernisse; unter Oracle der kostenpflichtige Spaltenspeicher mit Priorität und Ladestatus.
Das Skript einer speicheroptimierten Tabelle enthält Hash-Indizes, Bucket-Anzahl und Haltbarkeit; aus den Kandidaten öffnet man ein Konvertierungsskript, das in eine neue Tabelle kopiert, die Zeilen vergleicht und das Umbenennen auskommentiert lässt. Auch Tabellentypen lassen sich skripten; unter Oracle wählt man Komprimierung und einzelne Partitionen.

**Manipulationssichere Tabellen**: Ledger unter SQL Server (Anlegen, Historie mit Benutzer, Digest und Prüfung) und unveränderliche oder Blockchain-Tabellen unter Oracle. Unumkehrbare Grenzen werden vorher genannt; eine nicht ausgeführte Prüfung gilt nie als erfolgreich.
Im Navigator sind diese Tabellen markiert (ledger, immutable, blockchain), und das Skript einer Ledger-Tabelle enthält ihre Regeln. Digest-Erzeugung und Prüfung haben ein Schrittfenster, aus dem man das Ergebnis mit Datum, Server, Digest und Resultat speichert.

**FileTable**: unter SQL Server fehlende Voraussetzungen, Aktivierung in der Datenbank, Anlegen, Ordner- und Dateiliste mit Größe und Daten, Umbenennen, Löschen und geöffnete Dateien.
„Dateien durchsuchen“ listet Ordner und Dateien mit Größe und Datum und lädt, speichert und löscht sie als Datenstrom, mit Abbruch: Eine heruntergeladene Datei gelangt nur vollständig in den gewählten Ordner, Überschreiben und Löschen werden bestätigt. Unter Linux oder bei ausgeschaltetem FILESTREAM nennt das Fenster den Grund.

**Externer Code**: unter SQL Server Assemblys mit Rechten, Vertrauen und Verwendung, verknüpfte Funktionen, externe Sprachen, installierte Bibliotheken und Minimaltest. Die App senkt die Serversicherheit nie.
Eine Assembly wird aus einer Datei registriert, aktualisiert und exportiert: Zuvor sieht man, ob sie signiert ist und, falls der Server sie ablehnen würde, warum und wie man es behebt (das Vertrauens-Skript öffnet sich im Editor und wird nicht ausgeführt). Verknüpfte Funktionen und Prozeduren lassen sich anlegen, Bibliotheken werden mit Version aufgelistet.

**Verwaltungsrichtlinien**: unter SQL Server Richtlinien, Bedingungen, Ziele und Auswertungsverlauf mit Verstößen; Aktivieren, Deaktivieren und Löschen mit Bestätigung.
Richtlinien lassen sich (auf eine Datenbankeigenschaft) anlegen, umbenennen, ändern und als Skript für einen anderen Server exportieren. Die Prüfung bei Bedarf läuft auf mehreren Servern mit getrennten Ergebnissen, erwartetem und gefundenem Wert; sie liest nur, Korrekturen werden einzeln bestätigt. Nicht unterstützte Facets, Ziele oder Filter gelten als „nicht geprüft“. Sie lassen sich auch für Tabellen, Sichten, Prozeduren, Anmeldungen und die Angriffsfläche des Servers anlegen, mit einem Filter auf Zielnamen; Prüfung und Export berücksichtigen Filter und Kategorie, und „Korrekturen anzeigen…“ listet alle auf, bevor sie einzeln angewendet werden.

**Zeilenregeln**: Sicherheitsrichtlinien unter SQL Server und PostgreSQL mit Benutzervorschau in einer zurückgerollten Transaktion; unter Oracle Regeln, Spaltenschwärzung (kostenpflichtig) und detailliertes Auditing.
Regeln lassen sich ändern, Leserechte gewähren oder entziehen, und das „Umkehrskript“ stellt den Ausgangszustand wieder her. Unter Oracle gibt es Richtliniengruppen, Anwendungskontexte, das Ein- und Ausschalten von Schwärzung und Audit sowie Edition und Optionen; der Test für einen Benutzer ist ein Skript mit Proxy-Verbindung, ohne dessen Passwort. Vor dem Anlegen oder Ändern einer Regel zählt die App nur lesend und mit Zeitlimit die Zeilen, die das Prädikat übrig lässt: Sind es keine in einer Tabelle mit Zeilen, warnt die Bestätigung, dass die Regel alle aussperren könnte.

<a id="controlli-di-qualità-dei-dati"></a>

### Prüfungen der Datenqualität

Die Regeln sagen, was in den Daten wahr sein muss; der Client prüft sie,
wenn Sie es verlangen oder zu festen Zeiten, und benachrichtigt Sie, wenn
eine nicht mehr gilt.

1. Wählen Sie **Extras › Datenqualität…**.
2. „Neuer Satz…“: Vergeben Sie einen Namen und wählen Sie die zu prüfende
   Verbindung.
3. „Hinzufügen…“ für jede Regel. Wählen Sie die „Prüfung“ und füllen Sie die
   Felder aus, die aktiv bleiben:

   | Prüfung | Was wahr sein muss |
   | --- | --- |
   | Nicht null | die Spalte hat keine Nullwerte |
   | Eindeutig | die Spalte hat keine wiederholten Werte (Nullwerte zählen nicht) |
   | Bereich | die Zahlen liegen zwischen „Minimum“ und „Maximum“, Grenzen eingeschlossen; eine Grenze genügt |
   | Regulärer Ausdruck | jeder Wert, der nicht null ist, entspricht vollständig dem Ausdruck (Java-Syntax) |
   | Fremdschlüssel | jeder Wert, der nicht null ist, existiert in der referenzierten Spalte: kein verwaister Schlüssel |
   | Aktualität | der jüngste Wert der Datumsspalte ist höchstens N Stunden alt |
   | Eigene Abfrage | eine von Ihnen geschriebene Abfrage, die null Zeilen liefern muss |

4. „Jetzt ausführen“ prüft sofort. Die Spalte „Letztes Ergebnis“ sagt, Regel
   für Regel, „In Ordnung“, „Verletzt“ mit der Anzahl der Verstöße, oder
   „Fehler“.
5. „Planen…“ wählt, wann sie erneut ausgeführt werden: jeden Tag, an
   bestimmten Tagen, alle N Minuten oder mit einem Cron-Ausdruck. Die
   Planung erscheint auch unter **Extras › Planer…**, wo
   „System-Job…“ sie im System registriert, damit sie auch bei geschlossener
   Anwendung läuft.

Wenn eine Regel verletzt ist oder sich nicht prüfen lässt, kommt unten
rechts eine Benachrichtigung, die in der Benachrichtigungszentrale (der
Glocke) bleibt. Der Tab „Verlauf“ behält die letzten 300 Prüfungen mit dem
Ergebnis jeder Regel.

**Nur Lesezugriffe.** Die Regeln schreiben nie: Eine eigene Abfrage, die
kein einzelner Lesezugriff ist (`UPDATE`, `DELETE`, zwei Anweisungen,
`SELECT … INTO`, `FOR UPDATE`), wird nicht gespeichert und nicht
ausgeführt. Die Prüfungen verwenden eine Verbindung, die von der des Editors
getrennt ist, und berühren Ihre Transaktionen nicht. In den Verlauf und in
die Benachrichtigungen gelangen die Zählungen, nie die gelesenen Werte.

**Die Regeln teilen.** Jeder Satz ist eine Datei `<nome>.quality.json`, für
Git gedacht: Eine geänderte Regel ist ein Diff von wenigen Zeilen. Unten im
Fenster wählt „Ordner…“, wo die Dateien liegen, zum Beispiel ein Ordner im
Repository des Projekts. Wenn `deer-client.project.json` den Eintrag
`"quality": "<cartella>"` enthält, fragt der Client beim Öffnen des
Projekts, ob er ihn verwenden soll. „Importieren…“ und „Exportieren…“
kopieren einen Satz aus einer Datei oder in eine Datei. Die Regeln geben die
Verbindung über die ID an: Mit den Verbindungen der Projektdatei ist die ID
für alle dieselbe.

Von der Kommandozeile: `deer-client --cli run --quality <insieme>` endet mit
0, wenn alle Regeln in Ordnung sind, und sonst mit 1 (siehe [CLI.md](CLI.md)).

Einschränkungen: Eine Regel mit regulärem Ausdruck prüft höchstens 100 000
verschiedene Werte und sagt das im Ergebnis; die Aktualität braucht eine
Spalte, die der Treiber als ISO-Datum, Datum und Uhrzeit oder Sekunden seit
1970 zurückgibt, und verwendet ohne Zeitzone die des Computers; nach dem
Umbenennen eines Satzes muss er neu geplant werden. Die Gründe stehen im
[ADR 0017](adr/0017-regole-di-qualita-dei-dati.md).

<a id="lineage-delle-colonne"></a>

### Spaltenherkunft

„Woher kommt diese Zahl?“ und „Was geht kaputt, wenn ich diese Spalte
ändere?“: im Navigator Rechtsklick auf eine Spalte, **Analyse › Herkunft
der Spalte** (auf einer Tabelle oder Ansicht **Spaltenherkunft**).

- In der Mitte steht die gewählte Spalte. Links stehen die Spalten, aus
  denen sie ihren Wert bezieht, über alle dazwischenliegenden Ansichten bis
  zu den Tabellen; rechts die Spalten, die ihren Wert von ihr beziehen,
  sowie die Prozeduren, Trigger und Skripte, die sie lesen.
- Eine gestrichelte Linie ist eine Bedingung (`WHERE`, `JOIN`, `GROUP BY`):
  Diese Spalte entscheidet, welche Zeilen es gibt, nicht über den Wert.
  „Auch Bedingungen anzeigen“ blendet sie aus.
- Ein Klick auf eine Spalte stellt sie in die Mitte; ein Doppelklick öffnet
  die Ansicht oder Prozedur, in der der Schritt steht. Das Feld „Spalte
  suchen“ grenzt die Liste ein.

Dieselbe Herkunft öffnet sich aus der **Auswirkungsanalyse** einer Spalte
(Schaltfläche „Herkunft der Spalte…“), die jetzt auch die Spalten
auflistet, die mehrere Ansichten weiter abgeleitet werden, und aus dem
**Tabellendesigner** (Schaltfläche „Herkunft“ an der gewählten Spalte).

Der Client liest den Quelltext der Ansichten, Prozeduren, Funktionen, Trigger
und Pakete des Schemas sowie die `.sql`-Dateien im Skriptordner.
Einschränkungen: Dynamisches SQL (`EXECUTE`) wird nicht gelesen; in
Prozeduren werden die Variablen verfolgt, die mit `SELECT … INTO`, einer
Zuweisung oder einem Cursor gefüllt werden, nicht Records und Collections;
PostgreSQL, Oracle und SQLite haben ihre eigene Grammatik, die anderen
Datenbanken werden mit der ähnlichsten gelesen. Enthält ein Text
Syntaxfehler, sagt das Fenster es: Dort kann die Herkunft unvollständig
sein.

<a id="mappa-delle-chiamate"></a>

### Aufrufkarte

Im Navigator öffnet **Analyse › Aufrufkarte** bei einer Prozedur, Funktion, einem Trigger, Package, einer Tabelle oder Sicht einen Baum dessen, was das Objekt verwendet oder wer es verwendet; dieselbe Karte öffnet sich über den Reiter **Abhängigkeiten**, wo ein Doppelklick (oder Eingabe) das gewählte Objekt öffnet.

- Zweige werden Ebene für Ebene beim Aufklappen gelesen; „Lesen abbrechen“ verwirft das laufende Lesen.
- Ein Objekt, das schon weiter oben steht, ist als Zyklus markiert. Doppelklick oder Eingabe öffnet es, Entf blendet den Zweig aus, „Exportieren…“ speichert die offenen Zweige als Textdatei.
- „Dynamisches SQL“ weist darauf hin, dass die Routine als Text gebaute Anweisungen ausführt: ihre Abhängigkeiten können unvollständig sein.
- Abhängigkeiten zwischen Routinen gibt es in Oracle, SQL Server und PostgreSQL (nur SQL-Standard-Rümpfe, ab 14); andere Datenbanken sagen das.
- Vor dem Speichern einer geänderten Signatur oder dem Umbenennen einer Prozedur oder Funktion nennt die Bestätigung, wer sie verwendet.

<a id="costruttore-di-query"></a>

### Abfrage-Builder

Wählen Sie **Extras › Abfrage-Builder**: Es öffnet sich ein Tab
auf der ausgewählten Verbindung.

1. Ziehen Sie eine Tabelle aus der Liste „Tabellen und Ansichten“ (oder aus
   dem Navigator) auf die Zeichenfläche, oder doppelklicken Sie auf ihren
   Namen. „Tabellen filtern“ schränkt die Liste ein.
2. Tabellen, die durch einen Fremdschlüssel verbunden sind, verknüpfen sich
   von selbst. Für einen anderen Join ziehen Sie eine Spalte auf eine Spalte
   einer anderen Tabelle; ein Rechtsklick auf die Linie ändert den Typ des
   Joins oder entfernt ihn.
3. Haken Sie die Spalten an, die gelesen werden sollen. Keine angehakte
   Spalte bedeutet alle (`*`).
4. Darunter wählen Sie in den Tabs „Spalten“, „Bedingungen“ und „Sortierung
   und Limit“ Aggregate und Beschriftungen, die Bedingungen des `WHERE`, die
   Sortierung, `DISTINCT` und das Limit.

Das SQL entsteht, während Sie zeichnen, mit den Anführungszeichen und dem
Limit der Datenbank. „Im SQL-Editor öffnen“ bringt es in einen Editor: Der
Builder führt nichts aus. „Aus SQL…“ tut das Gegenteil: Sie fügen ein
`SELECT` ein, und wenn der Builder es zeichnen kann, kehrt es in die
Zeichnung zurück; sonst bleibt es schreibgeschützt, und das Fenster sagt,
warum (zum Beispiel `CROSS JOIN`, `USING` oder eine Unterabfrage im `FROM`).

Solange kein Wert eingegeben ist, kommt eine Bedingung auf einer Nicht-Textspalte nicht ins SQL.

**Bedingungen und Änderungen.** Jede Bedingung wird mit `AND` oder `OR` an die vorherige gebunden, Klammern öffnen und schließen an ihren Seiten, und mit einer Funktion (`SUM`, `COUNT`…) kommt sie ins `HAVING`. Eine Unterabfrage wird als Ausdruck geschrieben. „Sicht erstellen…“ bringt ein `CREATE VIEW` mit der gezeichneten Abfrage in den Editor. „Änderung vorbereiten…“ schreibt bei nur einer Tabelle `INSERT`, `UPDATE` oder `DELETE`, zeigt, wie viele Zeilen es jetzt betrifft, und öffnet es im Editor, wo die üblichen Bestätigungen gelten.

- Der Builder zeichnet auch `EXISTS`, `NOT EXISTS`, `NOT IN` und mit `UNION` verbundene Abfragen (man wählt den Teil); ein Rechtsklick auf eine Sicht in der Liste öffnet sie im Entwurf. Bei einer Tabelle zeigt «Verknüpfte Raster» über mehrere Ebenen die mit der gewählten Zeile verknüpften Zeilen, mit speicherbarer Anordnung und Export nach JSON oder XML. Zeilen lassen sich ändern, hinzufügen und löschen, wo die Tabelle einen Schlüssel hat: „Änderungen speichern…“ zeigt die Anweisungen und speichert alle Ebenen in einer einzigen Transaktion. Eine Bedingung oder Gruppe lässt sich mit `NOT` verneinen, und „Unterabfrage zeichnen…“ öffnet die Unterabfrage in einem eigenen Builder.

<a id="confrontare-i-dati-di-due-tabelle"></a>

### Die Daten zweier Tabellen vergleichen

Wählen Sie **Extras › Datenvergleich…**.

1. Wählen Sie unter „Links (die Referenz)“ und unter „Rechts
   (anzugleichen)“ die Verbindung und eine Tabelle, oder schreiben Sie eine
   Abfrage. Die beiden Seiten können auf verschiedenen Verbindungen liegen.
2. „Schlüsselspalten“ stammt aus dem Primärschlüssel der linken Tabelle;
   Sie können sie ändern, durch Kommas getrennt. Eine Tabelle ohne
   Primärschlüssel verlangt sie.
3. Klicken Sie auf „Vergleichen“. Die beiden Seiten werden stückweise
   gelesen, nach Schlüssel sortiert; „Stopp“ bricht ab.

Verglichen werden die Spalten, die beide Seiten gemeinsam haben, mit
gleichem Namen ohne Rücksicht auf Groß- und Kleinschreibung. Hat eine Seite
weitere, steht neben dem Ergebnis für jede Seite, wie viele und welche nicht
verglichen wurden; ist nur der Schlüssel gemeinsam, wird nur verglichen,
welche Zeilen vorhanden sind. Derselbe Hinweis steht im
Synchronisierungsskript und im HTML-Bericht.

Am Ende sagt das Fenster, wie viele Zeilen es nur links gibt, nur rechts,
wie viele abweichen und wie viele gleich sind, und das Raster zeigt die
Unterschiede mit hervorgehobenen geänderten Zellen.
„Synchronisierungsskript…“ bereitet das SQL vor, das die rechte Seite an
die linke angleicht, und zeigt es vor der Ausführung: Es wird nur
ausgeführt, wenn Sie bestätigen. „HTML-Bericht…“ speichert den Vergleich in
einer Datei.

Von der Datenbank berechnete Spalten werden verglichen, aber das Skript
schreibt sie nicht und listet sie am Anfang auf. Weicht eine Zeile nur dort
ab, kann kein Skript sie angleichen, und das Fenster sagt es vorher.

- Zwischen zwei Verbindungen derselben PostgreSQL-, MySQL-, Oracle- oder SQL-Server-Engine nutzt der Vergleich zuerst vom Server berechnete Prüfsummen. Die Wiederaufnahme gilt auch nach dem Schließen des Fensters. Bei verknüpften Testdaten wählt «Generatoren…» die Generatoren Spalte für Spalte, sie werden im Projekt gespeichert. Bei PostgreSQL, MySQL, Oracle und SQL Server (mit erlaubter Snapshot-Isolation) werden die Tabellen jeder Seite zum selben Zeitpunkt gelesen, und die Zusammenfassung sagt es; auch Oracle und SQL Server berechnen Fingerabdrücke auf dem Server, aus den Bytes der Werte.

<a id="dati-di-prima-e-cestino"></a>

### Frühere Daten und Papierkorb

Im Menü einer Tabelle liest **Wiederherstellung: Stand zum Zeitpunkt…** die
Daten zu einem früheren Zeitpunkt. Das geht mit Oracle und mit
SQL-Server-Tabellen mit Systemversionierung. Das Lesen ändert nichts und
geht auch bei Nur-Lese-Verbindungen.

- Wähle Datum und Uhrzeit und drücke „Früheren Stand anzeigen“. Das Fenster
  nennt die Zeitzone, die entsprechende Serverzeit und wie weit man
  zurückgehen kann. Bei Oracle kann auch eine SCN eingegeben werden.
- „Mit jetzt vergleichen“ listet gelöschte, hinzugefügte und geänderte
  Zeilen. „Skript für gewählte Zeilen“ öffnet im Editor das SQL, das sie
  zurücksetzt, ohne es auszuführen.
- „Zeilenverlauf“ zeigt die Versionen der gewählten Zeile mit Zeitpunkt und
  bei Oracle mit dem Vorgang.
- Bei SQL Server lässt sich die Systemversionierung ein- und ausschalten
  und die Aufbewahrung in Monaten ändern. Nach dem Ausschalten geht kein
  Lesen zu einem Zeitpunkt mehr und es bleibt eine Lücke.
- Bei Oracle prüft „Tabelle zurücksetzen…“ Edition und Row Movement und
  listet betroffene Trigger und Fremdschlüssel.

Bei Oracle hat das Menü eines Schemas **Papierkorb…**: ursprünglicher Name,
Datum und Platz gelöschter Tabellen, Wiederherstellen auch unter neuem
Namen, endgültiges Löschen einer oder aller. Fremdschlüssel werden nicht
wiederhergestellt. Jeder Befehl wird zuerst gezeigt und verlangt eine
Bestätigung.

Unter Oracle findet **In den Redo-Logs suchen…** die Änderungen einer Tabelle in einem Zeitraum, auch nur eines Benutzers, und öffnet das Umkehr-SQL im Editor, ohne es auszuführen. Nötig sind das Privileg `LOGMINING` und die noch vorhandenen Logs des Zeitraums; ohne Zusatzdaten kann das SQL unvollständig sein, was die App meldet, ohne sie zu aktivieren. Bei den T-SQL-Engines sind Verlaufstabellen im Navigator gekennzeichnet.

<a id="più-insiemi-di-righe-e-prove-collegate"></a>

### Ganze Schemas und verknüpfte Beispiele

**Werkzeuge > Mehrere Tabellen vergleichen** vergleicht eine Gruppe von Tabellen zweier Verbindungen. **Tabellen laden** ordnet sie nach Namen zu; die Zuordnung lässt sich ändern, und jede Tabelle hat Schlüssel, Filter, ausgeschlossene Spalten und Toleranzen. Zuerst werden die Zeilen gezählt, dann die Werte nach Schlüssel geordnet gelesen. Das Gesamtergebnis ist nur «gleich», wenn alle Tabellen verglichen und gleich sind. **Fortsetzen** führt einen abgebrochenen Vergleich fort, ohne fertige Tabellen neu zu lesen, solange das Fenster offen ist. Das Skript betrifft die ausgewählten Tabellen, folgt den Fremdschlüsseln und läuft erst nach Bestätigung.

Datum und Zeit werden in ISO-Form verglichen, Zahlen nach Wert, Text exakt: Ein leerer Text und NULL sind verschieden, außer in Datenbanken, die beides gleich behandeln.

**Werkzeuge > Testdaten für verknüpfte Tabellen** füllt mehrere Tabellen, die Eltern zuerst. Je Tabelle gibt man die Zeilenzahl an oder wie viele je Elternzeile (als Summe: die Verteilung ist zufällig). Skript ansehen, dann das Einfügen bestätigen. Das Projekt lässt sich speichern und öffnen: Mit demselben Startwert und denselben Ausgangstabellen entstehen dieselben Zeilen. Auf einer Produktionsverbindung wird nichts erzeugt.

<a id="eseguire-una-query-su-più-connessioni"></a>
### Eine Abfrage auf mehreren Verbindungen ausführen

**SQL-Editor › Ausführen › Auf mehreren Verbindungen ausführen…**, auch per Rechtsklick im Editor, führt dieselbe Abfrage auf
mehreren Instanzen aus, zum Beispiel DEV, TEST und PROD, und vergleicht die
Ergebnisse. Das gilt für die Abfrage unter dem Cursor oder für die ausgewählte.

1. Wähle mindestens zwei (höchstens hundert) Verbindungen. Die Liste enthält die mit derselben Engine
   wie der Editor.
2. Wähle die „Referenz“, mit der die anderen verglichen werden: Am Anfang ist es
   die Verbindung des Editors.
3. Drücke „Auf allen ausführen“. Jede Verbindung läuft für sich: Eine langsame
   oder fehlerhafte hält die anderen nicht auf. „Alle stoppen“ und „Diese
   stoppen“ brechen ab.

Für jede Verbindung zeigt die Übersicht Ergebnis, Zeit, Zeilen und Vergleich; die
gelesenen Zeilen stehen in einem Tab mit ihrem Namen. Der Vergleich beachtet die
Reihenfolge der Zeilen nicht und nennt Spalten, die nur eine Verbindung hat,
gesondert. Um zu sehen, welche Zeilen sich ändern, wähle eine Verbindung und
drücke „Unterschiede…“: Der Datenvergleich öffnet sich und fragt nach den
Schlüsselspalten.

Gut zu wissen:
- es laufen nur Lesezugriffe: Was Daten ändert oder vom Client nicht als
  Lesezugriff erkannt wird, geht an keine Verbindung;
- wo die Engine es erlaubt, wie bei PostgreSQL, ist die Verbindung während der
  Abfrage schreibgeschützt: Eine Funktion, die schreibt, ergibt einen Fehler.
  Anderswo kann eine von der Abfrage aufgerufene Funktion Spuren hinterlassen;
- gelesen werden höchstens die „Zeilen je Verbindung“ (am Anfang 10.000). Gibt es
  mehr, sagt die Übersicht, dass der Vergleich für den gelesenen Teil gilt;
- die Zeiten enthalten das Netzwerk, aber nicht das Öffnen der Verbindung: Sie
  sind kein Benchmark;
- die Abfrage nutzt eine eigene Verbindung: Sie berührt die offene Transaktion
  eines Editors nicht und sieht dessen unbestätigte Änderungen nicht;
- Parameter werden einmal abgefragt und gelten für alle; das im Editor gewählte
  Schema wird auf allen verwendet.

**Gruppen und Gesamtraster.** Unter **Werkzeuge › Verbindungsgruppen…** bekommt eine Gruppe Name, Farbe, Verbindungen und Reihenfolge. Im Fenster für Abfragen auf mehreren Verbindungen hakt das Menü «Gruppe» alle an, auch bei verschiedenen Datenbanksystemen. Sind alle fertig, enthält der Reiter «Gesamtraster» die Zeilen aller Server mit der Spalte «Server», zum Filtern und Exportieren; Server ohne Antwort und fehlende Spalten stehen in der Spalte «Abweichung», auch im Export. Insgesamt bleiben höchstens 500.000 Zeilen. Eine PROD-Verbindung wird getrennt bestätigt.

**Skript auf einer Gruppe.** **Werkzeuge › Skript auf einer Gruppe…** führt ein Skript, auch mit Änderungen, auf mehreren Verbindungen oder Schemas aus, nacheinander oder mit einer Höchstzahl gleichzeitig. Bei einem Fehler hält es an, macht weiter oder fragt; mit «Zuerst auf einer probieren» starten die anderen nicht, wenn die erste fehlschlägt, außer die Regel ist «Fragen». Vor dem Start zeigt es den Plan und fragt nach, für PROD getrennt; Nur-Lesen und Richtlinie gelten für jede Verbindung. Jede Datenbank hat ihr Ergebnis und Protokoll, und «Fehlgeschlagene wiederholen» startet nur die fehlgeschlagenen oder nicht ausgeführten.

<a id="dashboard-personali"></a>

### Eigene Dashboards

Wählen Sie **Extras › Überwachung › Eigene Dashboards…** oder im Navigator,
Rechtsklick auf eine Verbindung, **Analyse › Eigene Dashboards**. Ein
Dashboard ist ein Raster aus Kacheln; jede Kachel hat ihre eigene
schreibgeschützte Abfrage und zeigt sie als Zahl, Anzeige, Balken, Linie
über die Zeit, Kreis oder Tabelle.

- „Neu…“ erstellt ein Dashboard; „Vorlagen“ bereitet eines mit den
  Statistiken des Servers oder der Tabellen vor.
- Schalten Sie „Bearbeiten“ ein, um die Anordnung zu ändern: „Kachel
  hinzufügen…“, ziehen Sie den Titel einer Kachel, um sie zu verschieben,
  und die untere rechte Ecke, um die Größe zu ändern. Per Tastatur:
  Alt+Pfeile verschiebt, Umschalt+Pfeile ändert die Größe, die
  Eingabetaste bearbeitet, Entf entfernt.
- Eine Kachel akzeptiert genau ein `SELECT`: keine Schreibzugriffe, kein
  `SELECT … INTO`, kein `FOR UPDATE`. Der Client prüft das vor dem
  Speichern. Jede Kachel aktualisiert sich in ihrem Intervall oder mit
  „Aktualisieren“.
- „Speichern“ legt das Dashboard im Konfigurationsordner ab;
  „Exportieren…“ und „Importieren…“ geben es als JSON-Datei weiter.

<a id="mappa-percorsi-impatto-e-crescita"></a>

### Karte, Pfade, Auswirkungen und Wachstum

Im Navigator, Rechtsklick auf eine Verbindung, ein Schema oder eine Tabelle,
Menü **Analyse**:

- **Datenbankkarte**: ein Rechteck pro Tabelle, so groß wie ihre Zeilenzahl,
  eingefärbt danach, wie viele Fremdschlüssel sie berühren. Ein Klick öffnet
  die Tabelle.
- **Wie verbinde ich A mit B?**: die kürzesten Pfade zwischen zwei Tabellen
  über die Fremdschlüssel, echte und virtuelle, und das `SELECT` mit den
  `JOIN` des gewählten Pfads, zum Öffnen in einem Editor. Von einer MySQL-
  oder MariaDB-Verbindung aus geöffnet, sieht das Fenster alle ihre
  Datenbanken: Vor den Tabellen steht der Name der Datenbank, und zwei
  gleichnamige bleiben getrennt. Dasselbe gilt für die Karte.
- **Auswirkungsanalyse**: was eine Tabelle oder eine Spalte verwendet:
  Ansichten, Prozeduren, Fremdschlüssel, Indizes, Skripte und SQL-Vorlagen.
- **Wachstum**: Zeilen und Größe der Tabellen im Zeitverlauf. Die
  Aufzeichnung ist ausgeschaltet, bis Sie sie für die Verbindung
  einschalten, und die Daten bleiben auf dem Computer.

<a id="query-nel-codice-delle-applicazioni"></a>

### Abfragen im Anwendungscode

**Werkzeuge › Abfragen im Code…** sucht SQL-Anweisungen in den Quelltexten eines Ordners (Java, C#, Python, JavaScript, COBOL, XML, SQL und Skripte), ohne sie auszuführen oder die Dateien zu ändern. Jede Abfrage hat Datei, Zeile und Bewertung: einfach, komplex, problematisch, ungültig oder unvollständig (aus Stücken zusammengesetzt), mit Grund. „Im Editor öffnen“ bringt sie in den Editor, wo sich der Plan anfordern lässt. Der Bericht lässt sich speichern und vergleichen: `+` neu, `~` geändert, `-` verschwunden. Er kann vertrauliche Teile des Codes enthalten. Kommandozeile: `scan --folder ordner`. Die Suche lässt sich mit „Nur Dateien“ (Glob-Muster) einschränken und auch in Binärdateien durchführen: gefunden werden nur vollständig gespeicherte Texte (bei jar in den Klassen), keine verschlüsselten oder zusammengesetzten, und ohne Zeile. „Pläne und Indizes als Gruppe…“ liest die geschätzten Pläne der gewählten Abfragen auf der Verbindung und schlägt Indizes vor, ohne sie auszuführen. Auf der Befehlszeile auch `--include` und `--binary`.

<a id="stimare-lo-spazio-di-una-tabella"></a>

### Den Platz einer Tabelle schätzen

Im Navigator berechnet **Platz schätzen…** im Menü einer Tabelle von Oracle, SQL Server oder PostgreSQL den Platz von Tabelle und Indizes, jetzt und nach den gewählten Monaten. Zeilen, Wachstum, Füllgrad, Komprimierung (komprimierte Größe in Prozent), LOB je Zeile und mittlere Längen sind änderbar; die Längen kommen aus den Statistiken oder, bei SQL Server, aus einer Stichprobe. Die Formel zählt Zeilen je Seite, mit 30 % Spielraum; Oracle ergänzt die Schätzung von `DBMS_SPACE`. Fehlende oder alte Statistiken und zu wenig freier Platz werden gemeldet. Erweiterte Komprimierung kann eine kostenpflichtige Option erfordern. Nichts wird angelegt oder geändert. Die Schätzung lässt sich auch aus dem Tabellendesigner öffnen, bevor das Objekt angelegt wird, mit Längen aus den deklarierten Typen. Für die Indizes einer vorhandenen Tabelle liefert Oracle zusätzlich eine eigene Schätzung, die die temporäre Plantabelle nutzt.

<a id="dati-esterni"></a>

### Externe Daten

Im Verwaltungsmenü der Verbindung listet „Externe Daten“ je nach Datenbank externe Tabellen, Verzeichnisse, Datenquellen, Formate, Anmeldeinformationen und Fremdserver auf. Die gewählte Zeile zeigt erste Zeilen, Anzahl, DDL und bei Oracle Protokoll und verworfene Zeilen. Befehle werden vor der Ausführung gezeigt; Spalten lassen sich aus einer Beispieldatei erkennen und korrigieren. Dateipfade gelten aus Sicht des Servers. Vor einem Befehl meldet die App, ob offenbar eine Komponente oder eine Berechtigung fehlt. Lässt sich ein Wert nicht umwandeln, zeigt sie oben Zeile und Spalte, sofern der Server sie nennt. Bei Oracle öffnen sich Protokoll und Ausschussdatei mit den Namen aus den Zugriffsparametern, und „Dateiformate“ listet diese je Tabelle.

<a id="pacchetti-di-integrazione"></a>

### Integrationspakete

Im Verwaltungsmenü einer T-SQL-Datenbank durchsucht „Integrationspakete“ den Katalog SSISDB: Ordner, Projekte mit Versionen und Parametern, Pakete, Umgebungen und Ausführungen. Man kann eine .ispac-Datei bereitstellen, zu einer Version zurückkehren, ein Paket ausführen und anhalten, Meldungen mit Fehlern zuerst lesen und den Job erstellen. Jeder Befehl wird vorher gezeigt; vertrauliche Werte werden nie gelesen. Vor der Bereitstellung listet „Unterschiede zeigen“ die gegenüber dem Projekt auf dem Server hinzugefügten, entfernten und geänderten Parameter auf; Umgebungsvariablen und Verweise lassen sich anlegen; „Alle 5 s aktualisieren“ verfolgt die Ausführungen, Fehlerzeilen erscheinen rot.

<a id="proprietà-estese"></a>

### Erweiterte Eigenschaften Der Schemavergleich meldet abweichende Eigenschaften, und das Skript gleicht sie an; Dokumentation und Schemaskript enthalten sie, mit dem Kästchen „Erweiterte Eigenschaften“ zum Ausschließen; aus der Suche führt „Im Navigator zeigen“ zum Objekt.

Im Verwaltungsmenü einer T-SQL-Datenbank listet „Erweiterte Eigenschaften“ die Eigenschaften mit Objekt, Wert und Typ auf. Man kann sie nach Text durchsuchen, hinzufügen, unter Beibehaltung des Typs ändern und löschen; der Befehl wird immer vorher gezeigt. Das DDL von Tabellen, Sichten und Routinen enthält sie.

<a id="modelli-analitici"></a>

### Analysemodelle

Im Verwaltungsmenü einer T-SQL-Datenbank verbindet sich „Analysemodelle“ über HTTPS (XMLA) mit einem Analyseserver: Datenbanken, Modelle, Measures, Dimensionen, Tabellen, Partitionen, Rollen und Sitzungen durchsuchen sowie DAX- und MDX-Abfragen ausführen. Verarbeiten, Sichern und Wiederherstellen fragen nach und fehlen bei schreibgeschützten Verbindungen. Der Editor hebt DAX und MDX hervor, numerische Spalten werden ausgerichtet und als Zahlen sortiert, Rollen lassen sich ändern (Mitglieder und Berechtigung, Filter bleiben), löschen und als TMSL-Skript ausgeben, und die Anmeldung kann im Schlüsselbund gespeichert werden.

<a id="server-dei-rapporti"></a>

### Berichtsserver

Im Verwaltungsmenü einer T-SQL-Datenbank verbindet sich „Berichtsserver“ per REST über HTTPS mit dem Portal: Ordner, Berichte, Datenquellen, Berechtigungen, Zeitpläne und Abonnements mit dem Ergebnis des letzten Laufs. Ein Bericht wird mit Parametern im gewählten Format heruntergeladen. Änderungen erfolgen am JSON-Inhalt mit Bestätigung; schreibgeschützt ist nichts änderbar. „Ausführungen“ zeigt Datum, Benutzer, Ergebnis und Grund aus der Sicht ExecutionLog3 (auch nur fehlgeschlagene oder zu einem Bericht oder Abonnement); Zeitpläne und Abonnements haben ein geführtes Formular; nicht angebotene Bereiche sind deaktiviert; die Anmeldung kann im Schlüsselbund gespeichert werden, und die Richtlinienverbote gelten.

<a id="database-t-sql-nel-cloud"></a>

### T-SQL-Datenbank in der Cloud

Im Verwaltungsmenü zeigt „Datenbank in der Cloud“ Netzwerkregeln von Server und Datenbank, Dienstebene, Verbrauch, Vorgänge und Georeplikate. Regeln, Ebene, Replikate und Umschalten werden nach Ansicht des Befehls geändert; für Kosten, zu weite Regeln und Umschalten gibt es eine zusätzliche Warnung. Lehnen die Netzwerkregeln eine Verbindung ab, nennt die Meldung Adresse und Regel, ohne sie anzulegen. Mit Unternehmensanmeldung listet der „Cloud-Verwaltungsdienst“ elastische Pools, Failovergruppen und Netzwerkregeln des Servers auf, legt sie an, ändert und löscht sie (auch nützlich, wenn die Datenbank die Verbindung ablehnt) und zeigt verwaltete Instanzen und Verknüpfungen; jede Anfrage wird vorher mit Kostenhinweis angezeigt.

<a id="prove-di-carico"></a>

### Lasttests

**Werkzeuge › Lasttest…** führt die Abfragen eines Szenarios mit mehreren Benutzern gleichzeitig aus. Das Szenario ist ein Text: `utenti=1,10,50` (Stufen), `durata`, `riscaldamento` (Aufwärmen, Sekunden), `pausa` (Millisekunden), `massimo` (Höchstzahl der Sitzungen), `modifiche=annulla` (zurückrollen) oder `conferma` (bestätigen), dann je Transaktion ein Abschnitt `--- name peso=80`. Der Bericht nennt Transaktionen pro Sekunde, Perzentile und Fehler nach Art; er lässt sich speichern und mit einem früheren vergleichen. Auf PROD startet der Test nie, bei nur lesender Verbindung nicht mit Änderungen. Kommandozeile: `load --scenario datei --connection name`. Mit `parametri=` (eine CSV mit Kopfzeile oder eine Leseabfrage) erhalten die Platzhalter `${spalte}` bei jeder Transaktion die Werte einer zufälligen Zeile. Der Bericht enthält auch die vom Standard abweichenden Serverparameter und nach dem Aufwärmen die Serverkennzahlen, sodass der Vergleich zeigt, was sich geändert hat. „Fertige Last…“ erstellt ein transaktionales oder analytisches Szenario und das Skript für die Tabellen mit erzeugten Daten: kein offizieller Benchmark.

**Werkzeuge › Last wiedergeben…** führt eine aufgezeichnete Last auf der gewählten Verbindung erneut aus: den CSV-Export der Serverereignisse oder eine CSV `session,time,sql`. Die Ursprungsverbindung wird angegeben und muss auf eine andere Datenbank zeigen; auf PROD startet es nie. Jede Sitzung behält Reihenfolge und Pausen, auch mit anderer Geschwindigkeit. Anweisungen ohne Werte oder unvollständige werden gezählt und aufgelistet. Schreibzugriffe gehen nur nach Häkchen und Bestätigung hinaus; auch ein Lesezugriff kann schreibende Funktionen aufrufen. Der Bericht enthält keine Werte, lässt sich speichern und vergleichen. Die Last lässt sich auch aus einer Sitzungs-Trace-Datei oder aus dem Plan-Cache der Quelle lesen, mit Hinweis auf das Fehlende. „Last speichern…“ schreibt sie als CSV, auf Wunsch mit maskierten Werten. Der Vergleich meldet auch geänderte geschätzte Pläne.

<a id="8-assistente-ai"></a>

## 8. KI-Assistent

Der Assistent erzeugt eine Abfrage aus einer Anfrage in natürlicher Sprache
und erklärt eine Abfrage. Er ist ausgeschaltet, bis Sie einen Anbieter
wählen.

<a id="configurare-provider-e-chiave"></a>

### Anbieter und Schlüssel einrichten

1. Öffnen Sie **Einstellungen › KI-Assistent**.
2. Wählen Sie den „Anbieter“: „Anthropic“ oder „OpenAI-kompatibel (auch
   lokale Server)“. „Keiner (Assistent aus)“ schaltet ihn aus.
3. Geben Sie das „Modell“ ein und, für einen OpenAI-kompatiblen Dienst, die
   „Dienst-URL“.
4. Fügen Sie den „API-Schlüssel“ ein und klicken Sie auf „Schlüssel
   speichern“.

Der Schlüssel wird im Anmeldedatenspeicher des Systems abgelegt, niemals im
Klartext auf der Festplatte. „Schlüssel löschen“ entfernt ihn.

Einschränkung: Eine unverschlüsselte `http://`-Adresse mit einem Schlüssel
wird abgelehnt, außer sie führt zu Ihrem eigenen Computer.

<a id="generare-e-spiegare"></a>

### Erzeugen und erklären

Geben Sie in der **KI**-Leiste des Editors eine Frage ein und klicken Sie auf
„Fragen“. Die Leiste wählt die zu beschreibenden Tabellen automatisch aus
und zeigt die Frage und das Schema in der Vorschau. Klicken Sie auf „Senden“,
um den Text an den Anbieter zu schicken. Die Leiste sendet die
Tabellenstrukturen und ihre Notizen ohne Datenzeilen.

„Erweitert…“ öffnet eine separate Anfrage. So erzeugen Sie eine Abfrage
im erweiterten Dialog:

1. Wählen Sie in einem Editor **SQL-Editor › KI-Assistent…**
   (Cmd+Umschalt+I, Strg+Umschalt+I).
2. Beschreiben Sie die Abfrage, die Sie brauchen.
3. Haken Sie unter „Zu beschreibende Tabellen“ die nützlichen Tabellen an.
   Beim Öffnen ist keine angehakt.
4. Lesen Sie den „Genauer Text, der an den Anbieter gesendet wird“.
5. Klicken Sie auf „SQL generieren“.

Die Abfrage wird an der Cursorposition in den Editor eingefügt, nach einem
Kommentar, der sie kennzeichnet.

Sie bleibt eine eigene Anweisung: Der vorherigen wird das `;` angefügt, falls es fehlt.

Um eine Abfrage zu erklären, markieren Sie sie im Editor, öffnen Sie den
Assistenten und klicken Sie auf „Abfrage erklären“. Die Erklärung erscheint
unter „Antwort“. „Abbrechen“ hält eine laufende Anfrage an.

<a id="che-cosa-parte-e-che-cosa-non-parte-mai"></a>

### Was gesendet wird und was nie gesendet wird

Im erweiterten Dialog wird nur gesendet, was Sie in der Vorschau sehen:
- die Anweisungen für das Modell;
- Ihre Anfrage oder die zu erklärende Abfrage;
- der Name des SQL-Dialekts;
- nur von den angehakten Tabellen: Namen, Typen, Nullbarkeit und Schlüssel;
- die Notizen, die Sie zu diesen Tabellen und zu ihren Spalten geschrieben
  haben ([Notizen zu Objekten](#note-sugli-oggetti)), außer denen der
  maskierten Spalten.

Nie gesendet werden:
- Kommentare, Standardwerte und Statistiken der Tabellen; nur „Mit KI
  optimieren“ sendet Zeilenzahlen und Indizes;
- die Passwörter der Datenbanken;
- Datenzeilen, sofern Sie es nicht verlangen.

Um Datenzeilen zu senden, haken Sie „Einige Beispielzeilen aus den
ausgewählten Tabellen einbeziehen“ an. Es sind echte Daten, höchstens fünf
Zeilen pro Tabelle. Das Kontrollkästchen gilt für eine Anfrage: Es schaltet
sich nach jedem Senden aus. Ohne eine Verbindung im Editor werden keine
Metadaten gesendet.

<a id="nulla-si-esegue-da-solo"></a>

### Nichts wird von selbst ausgeführt

Eine erzeugte Abfrage wird nie von selbst ausgeführt. Sie führen sie selbst
aus, nachdem Sie sie gelesen haben. In geschützten Umgebungen verlangt die
Ausführung ohnehin eine Bestätigung.

Die Gründe stehen im [ADR 0009](adr/0009-assistente-ai.md). Was der Anbieter
mit dem tut, was er erhält, bestimmt dessen Datenschutzerklärung:
[PRIVACY.md](../PRIVACY.md).

<a id="provider-e-variabili-dambiente"></a>

### Anbieter und Umgebungsvariablen

Unter **Einstellungen › KI-Assistent** bietet der „Anbieter“ diese
Voreinstellungen:

| Voreinstellung | Standardadresse | Schlüssel | Variable des Schlüssels |
| --- | --- | --- | --- |
| Deer AI SQL | auf diesem Computer (siehe Abschnitt) | nein | — |
| Anthropic | `https://api.anthropic.com/v1` | ja | `ANTHROPIC_API_KEY` |
| OpenAI | `https://api.openai.com/v1` | ja | `OPENAI_API_KEY` |
| Ollama | `http://localhost:11434/v1` | nein | — |
| LM Studio | `http://localhost:1234/v1` | nein | — |
| OpenRouter | `https://openrouter.ai/api/v1` | ja | `OPENROUTER_API_KEY` |
| Azure OpenAI | die Adresse des Deployments, plus „api-version“ | ja | `AZURE_OPENAI_API_KEY` |
| Mistral | `https://api.mistral.ai/v1` | ja | `MISTRAL_API_KEY` |
| Groq | `https://api.groq.com/openai/v1` | ja | `GROQ_API_KEY` |
| Google Gemini (native API) | `https://generativelanguage.googleapis.com/v1beta` | ja | `GEMINI_API_KEY` |
| OpenAI-kompatibel | die Adresse, die Sie eingeben | optional | — |

**Deer AI SQL** ist das eigene Modell von Deer Client, `deer-ai-sql-1`: es
schreibt, korrigiert und erklärt SQL für PostgreSQL, SQLite, MySQL und MariaDB
und läuft auf diesem Computer, Anfragen und Schema verlassen ihn also nicht.
Wähle es und drücke **Modell herunterladen**: Deer Client zeigt, was es
herunterlädt (das Modell, 3,4 GB, Lizenz Apache 2.0, und die Engine llama.cpp,
Lizenz MIT), prüft jede Datei mit ihrem SHA-256-Fingerabdruck und startet es
mit der ersten Anfrage, nur auf `127.0.0.1`. Es braucht etwa 4 GB freien
Arbeitsspeicher. Die Engine gibt es für macOS auf Apple Silicon, Windows und
Linux (x64 und ARM64), nicht für Intel-Macs. Ein bereits installierter
`llama-server` wird über die Variable `DEER_CLIENT_LLAMA_SERVER` verwendet. Zum Benutzen drücken Sie im SQL-Editor **KI** neben Ausführen, die Leiste zeigt, zu welcher **Datenbank** sie antwortet, und dort ändern Sie sie; dann schreiben Sie die Frage (zum Beispiel «wie viele Bestellungen jeder Kunde hat») und drücken Enter: die Abfrage landet im Editor und läuft nicht von selbst. Die Tabellen wählt Deer Client; mit **Erweitert…** wählen Sie sie. **Korrigieren** prüft die Abfrage am Cursor über ihren Plan, ohne sie auszuführen; lehnt die Datenbank sie ab, korrigiert die KI sie, Deer Client prüft sie erneut und setzt sie ein (Rückgängig, um zurückzugehen). «korrigieren» in der Leiste tut dasselbe.

„Liste aktualisieren“ fragt die Modelle beim Dienst ab, sofern dieser es
erlaubt. „Liest Bilder“ und „Werkzeugnutzung“ sagen, was das gewählte Modell
kann. GitHub Copilot gibt es nicht: Der Zugang läuft über ein OAuth, das
nicht unseres ist.

Anbieter und Schlüssel können aus der Umgebung kommen, zum Beispiel in einer
verwalteten Installation: `DEER_AI_PROVIDER` (die Kennung der Voreinstellung:
`anthropic`, `openai`, `deer-ai`, `ollama`, `lmstudio`, `openrouter`, `azure-openai`,
`mistral`, `groq`, `gemini`, `openai-compatible`), `DEER_AI_MODEL`,
`DEER_AI_BASE_URL`, `DEER_AI_API_VERSION` und `DEER_AI_API_KEY` oder die
Variable der Voreinstellung aus der Tabelle. Der in den Einstellungen
gewählte Anbieter hat Vorrang vor der Umgebung; ein im Anmeldedatenspeicher
gespeicherter Schlüssel hat Vorrang vor der Variablen.

<a id="il-pannello-ai"></a>

### Der KI-Bereich

**SQL-Editor › KI-Bereich** (Cmd+Alt+I, Strg+Alt+I) öffnet rechts neben den
Editoren eine Unterhaltung pro Verbindung. „⧉“ verschiebt ihn in ein eigenes
Fenster und dockt ihn wieder an.

- Ziehen Sie Tabellen und Ansichten aus dem Navigator in den Bereich: Von
  der Tabelle wird die Struktur gesendet (Namen, Typen, Nullbarkeit,
  Schlüssel), niemals Zeilen. Ziehen Sie eine Textdatei (bis 1 MB) hinein,
  um sie in den Kontext aufzunehmen. Jedes Element ist ein Etikett mit „×“
  zum Entfernen.
- „Bild…“ hängt ein Bild an die nächste Nachricht an, wenn das Modell Bilder
  liest (bis 5 MB).
- Die Antwort kommt stückweise; „Stopp“ hält sie an und behält den
  eingetroffenen Text.
- Kommt keine Antwort (ein Fehler oder „Stopp“ vor jedem Text), steht die Frage
  mit ihren Bildern wieder im Feld, nur in der Unterhaltung, aus der sie
  gesendet wurde; sie wird nicht von selbst erneut gesendet. Steht im Feld
  schon etwas anderes, wartet sie, bis es frei ist.
- Ein SQL-Block der Antwort hat „In den Editor einfügen“ und „Kopieren“. Es
  gibt kein „Ausführen“: Die Abfrage kommt mit einem Kommentar in den
  Editor, und Sie führen sie selbst aus.
  Der Kommentar nennt das Modell, von dem die Antwort stammt, auch wenn
  Sie später das Modell wechseln. Ist das Modell unbekannt, entfällt der Name.
- „Was gesendet wird“ zeigt den genauen Text der nächsten Anfrage; sehr
  lange Zeilen werden nur am Bildschirm umbrochen.
- „Gespeicherte Prompts“ setzt einen Prompt aus den Einstellungen in das
  Feld, wobei `{selection}`, `{table}` und `{dialect}` ausgefüllt sind. Er
  wird nicht gesendet.

Wenn das Modell Werkzeuge verwendet und unter
**Einstellungen › KI-Assistent** die Werkzeugnutzung angehakt ist, kann das
Modell die Struktur einer Tabelle oder einige Beispielzeilen (höchstens
fünf) anfordern oder eine Abfrage vorschlagen. Jede Anforderung erscheint
in der Unterhaltung mit „Zulassen“ und „Ablehnen“: Ohne Ihren Klick wird
nichts gesendet, und Zeilen werden nur mit dem Klick auf genau diese
Anforderung gesendet. Eine vorgeschlagene Abfrage wird nicht ausgeführt.

Die Unterhaltungen liegen im Arbeitsspeicher. Mit „Unterhaltungen auf diesem
Computer speichern“ werden sie im Datenordner unter `ai-chats/` gespeichert,
ohne die Bilder; wenn Sie den Haken entfernen, werden sie gelöscht.

<a id="---ai-nelleditor"></a>

### `-- @ai` im Editor

Schreiben Sie eine Zeile `-- @ai elenca i clienti di Londra` und drücken Sie
mit dem Cursor in dieser Zeile Cmd+Alt+K (Strg+Alt+K). Die vorgeschlagene
Abfrage erscheint unter der Zeile als Vorschlag: Tab nimmt sie an, Esc lehnt
sie ab. Gesendet werden die Anfrage, der Dialekt und der Kontext des
KI-Bereichs für diese Verbindung. Nichts wird ausgeführt.

<a id="query-nel-tempo"></a>

### Abfragen im Zeitverlauf

**Langsame Abfragen › Im Zeitverlauf…** vergleicht zwei Zeiträume, um zu finden, was sich geändert hat.

Aktivieren Sie «Momentaufnahmen dieser Verbindung erstellen»: Deer Client liest die Zähler in Abständen, nur solange er geöffnet und die Verbindung aktiv ist, und speichert sie auf diesem Computer ohne die in den Abfragen stehenden Werte. Wo der Server einen Verlauf führt (SQL Server mit Query Store, Oracle mit AWR, lizenzpflichtig), kann er statt der Aufnahmen genutzt werden.

Wählen Sie die Zeiträume und drücken Sie «Vergleichen»: Sie sehen langsamer gewordene, neue, im Plan geänderte und häufiger ausgeführte Abfragen. Das Diagramm kennzeichnet Neustarts und Abschnitte ohne Daten. Höchstalter und Speicher stellen Sie oben ein; «Alles löschen» entfernt die Aufnahmen.

<a id="correggi-con-lai"></a>

### Mit KI korrigieren

Wenn eine Anweisung fehlschlägt, erscheint über dem Editor „Mit KI
korrigieren“. Das Fenster zeigt, was gesendet wird: die Anweisung, die
Fehlermeldung und die Struktur der Tabellen, die die Anweisung nennt. Nach
„Senden“ stellt „Im Editor anzeigen“ die Korrektur als Unterschied zur
Anweisung dar: Tab nimmt sie an, Esc lehnt sie ab. Kann die Simulation
dagegen erst nach dem Einrichten starten, etwa ohne gewähltes Modell, steht
dort stattdessen „Einstellungen…“.

Um alle zusammen zu betrachten, öffnen Sie **Langsame Abfragen** und klicken Sie
auf „Alle analysieren“: Deer Client liest den Plan jeder Abfrage der Liste, ohne
sie auszuführen, höchstens für die 100 teuersten. Oben stehen die
vorgeschlagenen Indizes, jeder nur einmal mit den Abfragen, denen er hilft;
darunter die Abfragen nach Gesamtzeit. Abfragen, deren Plan nicht gelesen werden
kann, bleiben mit dem Grund in der Liste. „Abbrechen“ behält das bereits
Gelesene, „Exportieren…“ speichert alles in einer Markdown-Datei. Bei Oracle wird
der Plan in dem Schema angefordert, in dem die Abfrage lief; PostgreSQL nennt es
nicht, daher gilt das Schema der Verbindung.

Wählen Sie einen Index und klicken Sie auf „Auswirkung auf die Abfragen…“, um vor
dem Erstellen zu sehen, was er bewirken würde. Auf PostgreSQL mit der Erweiterung
`hypopg` fordert Deer Client den Plan jeder Abfrage mit und ohne Index an: Sie
sehen die Kosten vorher und nachher und wie viele Abfragen besser oder schlechter
werden oder gleich bleiben. Entfernen Sie das Häkchen „Zählen“ bei denen, die
nicht mitzählen sollen. Auf den anderen Datenbanken, auch Oracle, zeigt die Liste
die Abfragen, denen der Index helfen kann, und die, die in seine Tabelle
schreiben, ohne Kosten „nachher“. Dieser Vergleich erstellt den Index nicht und führt keine Abfrage aus. Der Mehraufwand beim
Schreiben ist nicht enthalten.

*

**Verwaltung → Gruppe von Abfragen analysieren…** sammelt Abfragen aus `.sql`-Dateien, Sichten und Routinen, ausgeführten Abfragen und zwischengespeicherten Plänen und gibt sie an dieselbe Analyse. „Geschätzte Größen“ zeigt den Speicher jedes Index und die Indizes, die er überflüssig machen würde; mit einer Grenze in MB werden auch die ausgelassenen genannt. „Pläne merken“ und nach einer Änderung von Statistiken, Parametern, Version oder Datenbank „Mit gemerkten Plänen vergleichen“ listen die Abfragen mit geändertem Plan. Zu jedem Index steht auch, wie viele Schreibanweisungen der Gruppe ihn aktualisieren müssen. Je geschriebener Zeile schätzt es auch den zusätzlichen Platz und die gelesenen und geschriebenen Seiten aus den Spaltenbreiten und der Indextiefe und zeigt die Formel. Je geschriebener Zeile schätzt es auch den zusätzlichen Platz und die gelesenen und geschriebenen Seiten aus den Spaltenbreiten und der Indextiefe und zeigt die Formel.

Im Fenster zum Vergleich zweier Zeiträume vergleicht der Reiter „Verschlechtert je Kennzahl“, wo der Server eine Abfragehistorie führt, den Mittelwert je Ausführung von Dauer, CPU, Lesen, Schreiben, Speicher oder der gewählten Kennzahl bei den aufwendigsten Abfragen des zweiten Zeitraums. Eine in dieser Version fehlende Kennzahl wird als nicht verfügbar gemeldet.

<a id="ottimizza-con-lai"></a>

### Mit KI optimieren

**SQL-Editor › Mit KI optimieren…** fragt den Assistenten, warum eine Abfrage langsam
ist und wie sie schneller wird. Der Eintrag steht auch im Kontextmenü, die
Schaltfläche im Fenster der [Ratschläge](#consigli-per-una-query), wenn es aus
dem Editor geöffnet wurde.

1. Setzen Sie den Cursor auf die Anweisung und wählen Sie den Eintrag. Bei
   PostgreSQL und Oracle liest Deer Client den geschätzten Plan, ohne die
   Abfrage auszuführen; bei den anderen Datenbanken geht die Anfrage ohne Plan
   hinaus, und das Fenster sagt es.
2. Prüfen Sie den Text: Er enthält die Abfrage, die Struktur der Tabellen, den
   Plan, die Indizes und die Zeilenzahlen der Tabellen. Datenzeilen sind nicht
   dabei, aber die Werte der Abfrage samt Parametern stehen im Plan.
3. Klicken Sie auf „Senden“. Die Antwort erklärt das Problem und schlägt
   höchstens drei Änderungen vor: umgeschriebene Abfragen oder Indizes.
4. „Prüfen und vergleichen“ fragt die Datenbank nach dem Plan jedes Vorschlags,
   ohne ihn auszuführen, und zeigt alle neben der ursprünglichen Abfrage:
   geschätzte Kosten, Unterschied und Ergebnis. Oben stehen die günstigeren;
   unten die teureren, die mit anderen Spalten und die von der Datenbank
   abgelehnten.
5. Wählen Sie eine Zeile. „Im Editor anzeigen“ stellt sie als Unterschied dar:
   Tab nimmt sie an, Esc lehnt sie ab. „Pläne vergleichen“ stellt beide Pläne
   nebeneinander. „Mit KI korrigieren“ schickt einen abgelehnten Vorschlag mit
   seinem Fehler ein einziges Mal zurück. „Alle Vorschläge öffnen“ im Fenster
   der Antwort legt sie in einen neuen Editor, jeden mit seiner Begründung.

Die Kosten sind eine Schätzung: Niedrigere garantieren keine schnellere
Abfrage. Der Plan beweist nicht, dass das Ergebnis gleich ist; prüfen Sie es
also, bevor Sie eine neue Version verwenden. Ein Index wird nicht angelegt: Bei
PostgreSQL mit `hypopg` wird seine Wirkung ausprobiert, sonst nicht. Die Prüfung
nutzt eine eigene Verbindung: Sie berührt die offene Transaktion nicht und sieht
die temporären Tabellen des Editors nicht.

Für echte Zeiten klicken Sie auf „Zeiten messen…“: Wählen Sie die Vorschläge,
die Zahl der Durchläufe und das Zeitlimit pro Abfrage. **Hier werden die
Abfragen ausgeführt**; deshalb nennt eine Rückfrage ihre Zahl und die
Verbindung, und bei UAT und PROD warnt sie auch vor der Last. Die Versionen
laufen einzeln und abwechselnd, es zählt die Medianzeit. Daneben stehen die
Zeilen, der Vergleich mit dem ursprünglichen Ergebnis und, bei Oracle mit dem
Recht auf `V$MYSTAT`, CPU und Lesevorgänge. Die Reihenfolge der Zeilen zählt nur,
wenn die ursprüngliche Abfrage ein `ORDER BY` hat. Ein Vorschlag mit anderem
Ergebnis wird als nicht gleichwertig markiert. „Abbrechen“ hält alles an und
behält die bisherigen Messungen. Es laufen nur Lesezugriffe: `SELECT … FOR
UPDATE` und Abfragen, die eine Sequenz weiterzählen, werden abgelehnt, aber eine
schreibende Funktion wird vielleicht nicht erkannt.

Kein Vorschlag wird von selbst ausgeführt. Deer AI SQL ist auf PostgreSQL,
SQLite, MySQL und MariaDB trainiert: Bei anderen Dialekten warnt das Fenster.

<a id="descrivi-con-lai"></a>

### Mit KI beschreiben

Im Menü einer Tabelle, Ansicht, Prozedur oder Funktion des Navigators sendet
„Mit KI beschreiben“ die DDL und die Verweise des Objekts, ohne Zeilen.
Wenn die Datenbank Kommentare kennt, schlägt „Als COMMENT speichern…“ die
Anweisung mit dem ersten Satz der Antwort vor; Sie sehen und bestätigen sie
wie jede Änderung.

<a id="server-mcp-per-gli-agenti"></a>

### MCP-Server für Agenten

**Einstellungen › MCP-Server** schaltet einen [MCP](https://modelcontextprotocol.io)-Server
auf `127.0.0.1` ein, der ausgeschaltet ist, bis Sie ihn einschalten. Ein Agent wie Claude Code kann:

- die Verbindungen (nur die Namen), die Schemas, die Tabellen und die Ansichten
  auflisten;
- die Struktur einer Tabelle oder Ansicht lesen;
- eine schreibgeschützte Abfrage ausführen: nur `SELECT`, `WITH` und
  `EXPLAIN` (nicht `EXPLAIN ANALYZE`); alles andere wird abgelehnt, bevor es
  die Datenbank erreicht, und die Abfrage läuft schreibgeschützt auf der
  Verbindung für die Metadaten.

Jede Abfrage verlangt eine Bestätigung in Deer Client. „Für diese Verbindung
immer zulassen“ erspart die Frage, gilt aber nie für UAT- und
PROD-Verbindungen. Jede Anfrage landet im Abfrageverlauf.

Der Server verlangt ein Token, das im Anmeldedatenspeicher liegt: „Token
kopieren“ legt es in die Zwischenablage, „Neues Token“ ersetzt es. So
registrieren Sie ihn in Claude Code, bei geöffnetem Deer Client und
eingeschaltetem Server:

```sh
export DEER_MCP_TOKEN=...   # das kopierte Token
claude mcp add --transport http deer-client http://127.0.0.1:7471/mcp \
  --header "Authorization: Bearer ${DEER_MCP_TOKEN}"
```

Oder mit dem stdio-Starter, der Port und Token selbst liest (das Token aus
dem Anmeldedatenspeicher oder aus `DEER_MCP_TOKEN`):

```sh
claude mcp add deer-client -- /percorso/di/deer-client --mcp-stdio
```

Die Gründe stehen im [ADR 0013](adr/0013-pannello-ai-provider-e-mcp.md).

<a id="9-plugin-esterni-e-aggiornamenti"></a>

## 9. Externe Plugins und Updates

<a id="plugin-esterni"></a>

### Externe Plugins

Ein externes Plugin fügt eine oder mehrere Datenbanken hinzu, ohne die
Anwendung zu ändern. Ein vertrauenswürdiges Plugin führt Code mit Ihren
eigenen Berechtigungen aus. Deshalb lädt Deer Client es nur, wenn:

1. es eine `.jar`- oder `.zip`-Datei im Plugin-Ordner ist;
2. es vollständig signiert ist, von einem einzigen Signierer;
3. Sie dem Fingerabdruck dieses Signierers vertrauen;
4. es erklärt, diese Version von Deer Client zu akzeptieren;
5. Sie es nicht deaktiviert haben.

Andernfalls erscheint es als blockiert, mit dem Grund, und sein Code wird
nicht ausgeführt. So installieren Sie eines:

1. Öffnen Sie **Extras › Plugins…**.
2. Klicken Sie auf „Ordner öffnen“ und kopieren Sie die Datei dorthin.
3. Starten Sie Deer Client neu. Das Plugin ist blockiert: „nicht
   vertrauenswürdiger Signierer“.
4. Vergleichen Sie den angezeigten Fingerabdruck mit dem, den der Autor
   veröffentlicht hat, über einen anderen Kanal als den der Datei.
5. Wählen Sie das Plugin aus, klicken Sie auf „Signierer vertrauen…“ und
   bestätigen Sie.
6. Starten Sie Deer Client neu.

Im selben Fenster: „Vertrauen widerrufen…“ und „Aktivieren oder
deaktivieren“. Gut zu wissen:
- die Änderungen gelten ab dem nächsten Start;
- das Vertrauen in einen Signierer gilt für alle seine Plugins;
- es zählt der Fingerabdruck, nicht das Ablaufdatum des Zertifikats;
- eine Verbindung, deren Plugin deaktiviert ist oder fehlt, behält ihren
  Treiber: „Bearbeiten…“ weist darauf hin und ändert ihn nur, wenn Sie einen
  anderen wählen.

Wie man ein Plugin schreibt und signiert, steht in [PLUGINS.md](PLUGINS.md).

<a id="aggiornamenti"></a>

### Updates

Ein mit Adresse und öffentlichem Schlüssel gebautes Programm liest die Updates aus einem signierten Manifest. Ein normaler Build liest die öffentlichen Releases auf GitHub: Er prüft den SHA-256 des Pakets, keine Signatur, und sucht nur dann selbst, wenn du die automatische Suche einschaltest. Wurde die App über einen erkannten Paketmanager installiert (apt- oder dnf-Depot, Homebrew, Scoop), zeigt das Fenster nur den auszuführenden Befehl und lädt nichts herunter; der Administrator kann die Prüfung mit `forbidUpdateCheck` in der Richtlinie ganz verbieten.

So aktualisierst du („Diese Version überspringen“ bietet sie nicht mehr von selbst an):

1. Wählen Sie **Hilfe › Nach Updates suchen…**.
2. Gibt es eine neue Version, lesen Sie die Versionshinweise.
3. Klicken Sie auf „Herunterladen und prüfen“, dann auf „Installieren…“, und
   bestätigen Sie.

Bei der installierten App öffnet sich das geprüfte Installationsprogramm:
Schließen Sie Deer Client, bevor Sie es abschließen. Bei der portablen App
wird die neue Version in einen neuen Ordner entpackt, und die verwendete App
bleibt, wie sie ist. Um die Einstellungen zu behalten, kopieren Sie den
Ordner `deer-client-portable` in den neuen.

Nichts wird von selbst installiert. Die automatische Prüfung findet
höchstens einmal am Tag statt und lässt sich unter
**Einstellungen › Erweitert** in der Zeile „Updates“ ausschalten. Wie der
Client ein Update prüft, steht in
[SECURITY.md](../SECURITY.md) und im
[ADR 0010](adr/0010-aggiornamenti-firmati.md).

<a id="10-sicurezza-e-privacy"></a>

## 10. Sicherheit und Datenschutz

Hier steht, was Sie als Benutzer des Clients wissen müssen. Die Einzelheiten
finden Sie in [SECURITY.md](../SECURITY.md) und [PRIVACY.md](../PRIVACY.md).

<a id="dove-stanno-i-segreti"></a>

### Wo die Geheimnisse liegen

| Geheimnis | Wo |
| --- | --- |
| Passwort einer Verbindung | Anmeldedatenspeicher des Systems, wenn Sie das Kontrollkästchen anhaken. Sonst im Arbeitsspeicher. |
| SSH-Passwort oder -Passphrase | Anmeldedatenspeicher des Systems, wenn Sie es verlangen. Sonst wird bei jedem Öffnen danach gefragt. |
| API-Schlüssel des KI-Assistenten | Anmeldedatenspeicher des Systems. |

Nichts davon landet in den Konfigurationsdateien, in den Protokollen, in den
Exporten oder in den Fehlermeldungen. Ohne einen Anmeldedatenspeicher des
Systems bleiben die Passwörter für die Sitzung im Arbeitsspeicher. Eine
verschlüsselte Datei als Ausweichlösung gibt es nicht: siehe
[ADR 0002](adr/0002-credenziali-nell-archivio-del-sistema.md).

<a id="che-cosa-si-scrive-su-disco"></a>

### Was auf die Festplatte geschrieben wird

- die Verbindungen, ohne Passwörter;
- der Abfrageverlauf: SQL-Text, Dauer, Ergebnis;
- die Sitzung, mit dem Text der geöffneten Editoren und Notebooks und den
  Namen der geöffneten Objekte;
- die Einstellungen, die heruntergeladenen Treiber und die Protokolle. Die
  Protokolle enthalten weder Passwörter noch den Text der Ergebnisse.

Achtung:
- Verlauf und Sitzung enthalten den Text Ihrer Abfragen. Enthält eine
  Abfrage vertrauliche Daten, liegen diese Daten auf der Festplatte. Den
  Verlauf löschen Sie mit „Leeren“;
- eine exportierte Datei enthält die Daten, die Sie exportieren. Schützen
  Sie sie wie die Daten selbst.

Deer Client hat keine Telemetrie und kontaktiert keine eigenen Dienste. Er
verbindet sich nur mit dem, was Sie verlangen: Ihren Datenbanken, Maven
Central für einen Treiber, dessen Download Sie zustimmen, dem
KI-Anbieter, den Sie einrichten.

<a id="protezioni-contro-gli-errori"></a>

### Schutz vor Fehlern

- `DROP`, `TRUNCATE` sowie `DELETE` oder `UPDATE` ohne `WHERE` verlangen
  immer eine Bestätigung, und die Frage nennt Verbindung, Umgebung und Datenbank.
- In den Umgebungen UAT und PROD verlangt jede Änderung eine Bestätigung.
- Eine schreibgeschützte Verbindung lehnt Änderungen ab.
- Jede Änderung der Struktur und jedes Speichern von Daten zeigt zuerst das
  SQL.
- Eine vom Assistenten erzeugte Abfrage wird nicht von selbst ausgeführt.

Diese Schutzmaßnahmen verringern Fehler. Sie ersetzen nicht die
Berechtigungen der Datenbank: Um eine Änderung wirklich zu verhindern,
verwenden Sie einen Benutzer, der sie nicht durchführen darf.

<a id="pacchetti-non-firmati"></a>

### Nicht signierte Pakete

Die Pakete tragen derzeit keine Signatur des Systems: Gatekeeper unter macOS
und SmartScreen unter Windows warnen beim ersten Start. Wer ein Paket von
Hand herunterlädt, verlässt sich auf HTTPS. Ein externes Audit hat nicht
stattgefunden. Um eine Sicherheitslücke zu melden, eröffnen Sie kein
öffentliches Issue: Folgen Sie
[SECURITY.md](../SECURITY.md).

<a id="11-scorciatoie"></a>

## 11. Tastenkürzel

Die Liste mit einer Suche finden Sie auch unter **Hilfe › Tastenkürzel**.
Unter macOS ist „Alt“ die Wahltaste (Option).

| Menü | Befehl | macOS | Windows und Linux |
| --- | --- | --- | --- |
| Datei | Neue Verbindung… | Cmd+Umschalt+N | Strg+Umschalt+N |
| Datei | Neues SQL-Skript | Cmd+T | Strg+T |
| Datei | Neue SQL-Konsole | Cmd+Alt+T | Strg+Alt+T |
| Datei | SQL-Datei öffnen… | Cmd+O | Strg+O |
| Datei | Speichern | Cmd+S | Strg+S |
| Datei | Speichern unter… | Cmd+Umschalt+S | Strg+Umschalt+S |
| Datei | Alle speichern | Cmd+Alt+S | Strg+Alt+S |
| Datei | Tab schließen | Cmd+W | Strg+W |
| Datei | Alle Tabs schließen | Cmd+Umschalt+W | Strg+Umschalt+W |
| Datei | Geschlossenen Tab wieder öffnen | Cmd+Umschalt+T | Strg+Umschalt+T |
| Datei | Beenden | Cmd+Q | Alt+F4 |
| Bearbeiten | Rückgängig | Cmd+Z | Strg+Z |
| Bearbeiten | Wiederholen | Cmd+Umschalt+Z | Strg+Y |
| Bearbeiten | Ausschneiden | Cmd+X | Strg+X |
| Bearbeiten | Kopieren | Cmd+C | Strg+C |
| Bearbeiten | Einfügen | Cmd+V | Strg+V |
| Bearbeiten | Alles auswählen | Cmd+A | Strg+A |
| Bearbeiten | Suchen | Cmd+F | Strg+F |
| Bearbeiten | Ersetzen | Cmd+Alt+F | Strg+Alt+F |
| Bearbeiten | SQL formatieren | Cmd+Umschalt+F | Strg+Umschalt+F |
| Bearbeiten | Kommentar umschalten | Cmd+/ | Strg+/ |
| Bearbeiten | Vervollständigen | Strg+Leertaste | Strg+Leertaste |
| Bearbeiten | Befehlspalette… | Cmd+Umschalt+P | Strg+Umschalt+P |
| Bearbeiten | Einstellungen… | Cmd+, | Strg+, |
| Bearbeiten | Weitersuchen | F3 | F3 |
| Bearbeiten | Rückwärts suchen | Umschalt+F3 | Umschalt+F3 |
| Bearbeiten | Blockkommentar umschalten | Cmd+Alt+/ | Strg+Alt+/ |
| Navigieren | Vorheriger Tab | Cmd+Umschalt+[ | Strg+Bild-auf |
| Navigieren | Nächster Tab | Cmd+Umschalt+] | Strg+Bild-ab |
| Navigieren | Zurück | Cmd+[ | Alt+Links |
| Navigieren | Vor | Cmd+] | Alt+Rechts |
| Navigieren | Datenbank durchsuchen… | Cmd+Umschalt+D | Strg+Umschalt+D |
| Navigieren | Gehe zu Zeile… | Cmd+L | Strg+L |
| SQL-Editor | Aktuelle Anweisung ausführen | Cmd+Eingabe | Strg+Eingabe |
| SQL-Editor | Skript ausführen | Cmd+Umschalt+Eingabe | Strg+Umschalt+Eingabe |
| SQL-Editor | Ausführungsplan | Cmd+E | Strg+E |
| SQL-Editor | Plan mit Ausführung (ANALYZE) | Cmd+Umschalt+E | Strg+Umschalt+E |
| SQL-Editor | KI-Assistent… | Cmd+Umschalt+I | Strg+Umschalt+I |
| SQL-Editor › Ausführen | In neuem Tab ausführen | Cmd+Alt+Eingabe | Strg+Alt+Eingabe |
| SQL-Editor › Ausführen | Skript in separaten Tabs ausführen | Cmd+Alt+Umschalt+Eingabe | Strg+Alt+Umschalt+Eingabe |
| SQL-Editor › Ausführen | Vom Cursor bis zum Ende ausführen | Alt+Umschalt+Eingabe | Alt+Umschalt+Eingabe |
| SQL-Editor › Ausführen | Zeilen der Abfrage zählen | Cmd+Alt+Umschalt+C | Strg+Alt+Umschalt+C |
| SQL-Editor › Ansicht | Ergebnisse ein-/ausblenden | Cmd+Umschalt+R | Strg+Umschalt+R |
| SQL-Editor › Ansicht | Ergebnisse maximieren/wiederherstellen | Cmd+Umschalt+M | Strg+Umschalt+M |
| SQL-Editor › Ansicht | Nächster Ergebnis-Tab | Cmd+Alt+Rechts | Strg+Alt+Rechts |
| SQL-Editor › Ansicht | Skriptgliederung | Cmd+Alt+O | Strg+Alt+O |
| Datenbank | Abfrageverlauf… | Cmd+Umschalt+H | Strg+Umschalt+H |
| Datenbank | Abfrageprotokoll | Cmd+Umschalt+L | Strg+Umschalt+L |
| Datenbank | Daten aktualisieren | F5 | F5 |
| Fenster | Seitenleiste | Cmd+B | Strg+B |
| Fenster | Vollbild | Strg+Cmd+F | F11 |
| Hilfe | Tastenkürzel | Cmd+Umschalt+/ | Strg+Umschalt+/ |
| Hilfe | Handbuch | F1 | F1 |
| Überall | Gehe zu Objekt… | Cmd+Umschalt+O | Strg+Umschalt+O |
| Überall | Nächster Tab | Strg+Tab | Strg+Tab |
| Überall | Vorheriger Tab | Strg+Umschalt+Tab | Strg+Umschalt+Tab |

Tasten, die nicht in den Menüs stehen:

| Wo | Taste | Was sie tut |
| --- | --- | --- |
| Editor | Tab | Erweitert eine Vorlage oder rückt ein. |
| Editor | Cmd+Klick, Strg+Klick | Öffnet die Tabelle unter dem Mauszeiger. |
| Editor | Cmd+Umschalt+U, Strg+Umschalt+U (Linux: Strg+Alt+U) | Großbuchstaben. |
| Vervollständigung | Auf, Ab, Eingabe oder Tab, Esc | Wählt aus, fügt ein, schließt. |
| Suchleiste | Eingabe, Umschalt+Eingabe, Esc | Nächster, vorheriger, schließt. |
| Raster | Cmd+C, Strg+C | Kopiert die ausgewählten Zellen. |
| Raster | Umschalt+Eingabe | Öffnet oder schließt den Bereich „Wert“. |
| Bearbeitbares Raster | Cmd+V, Strg+V | Fügt Zeilen ein. |
| Navigator | Doppelklick | Öffnet die Verbindung oder die Daten einer Tabelle. |
| Navigator | Esc | Bricht die Verbindung ab, die gerade geöffnet wird. |
| Bereich Skripte | Eingabe, F2, Entf | Öffnet, benennt um, löscht. |

<a id="12-problemi-comuni"></a>

## 12. Häufige Probleme

<a id="il-driver-di--non-è-disponibile"></a>

### „Der Treiber … ist nicht verfügbar“

Der Treiber ist nicht enthalten und wurde nicht heruntergeladen: Sie haben
den Download abgelehnt, oder der Download ist fehlgeschlagen. Prüfen Sie, ob
der Computer Maven Central erreicht. Öffnen Sie dann
**Extras › Treiberverwaltung…**, wählen Sie den Treiber aus und
klicken Sie auf „Erneut herunterladen“. Eine Datei, die nicht zu ihrem
Fingerabdruck passt, wird abgelehnt: Versuchen Sie den Download erneut.

<a id="duckdb-non-si-apre-su-un-mac-con-processore-intel"></a>

### DuckDB lässt sich auf einem Mac mit Intel-Prozessor nicht öffnen

Die Meldung lautet „Der DuckDB-Treiber … enthält nicht die native Bibliothek
für dieses System (macos_amd64)“. Der Treiber, den der Client verwendet,
enthält die Bibliothek für macOS auf Intel nicht mehr. Im Client gibt es
dafür keine Lösung: Verwenden Sie einen Mac mit Apple Silicon, Windows oder
Linux.

<a id="la-password-è-sbagliata"></a>

### Das Passwort ist falsch

Das Öffnen schlägt fehl mit „Verbindung zu ‚negozio‘ fehlgeschlagen“ und der
Meldung der Datenbank.

1. Rechtsklick auf die Verbindung, „Bearbeiten…“.
2. Geben Sie das Passwort neu ein und klicken Sie auf „Verbindung testen“.
3. Bestätigen Sie: Das neue Passwort ersetzt das gespeicherte.

Wenn der Client bei jedem Start nach dem Passwort fragt, speichert die
Verbindung es nicht, oder der Anmeldedatenspeicher des Systems fehlt: siehe
[Passwörter](#password-e-archivio-del-sistema).

<a id="il-server-non-ha-risposto-entro--secondi"></a>

### „Der Server hat nicht innerhalb von … Sekunden geantwortet“

Der Server hat innerhalb des Verbindungs-Timeouts nicht geantwortet. Prüfen
Sie Host, Port und Netzwerk sowie den SSH-Tunnel oder den Proxy, falls Sie
sie verwenden. Ist der Server nur langsam, erhöhen Sie das
„Verbindungs-Timeout“: siehe
[oben](#tempo-dapertura-e-annullare-unapertura).

<a id="la-connessione--è-in-sola-lettura-listruzione-non-è-stata-eseguita"></a>

### „Die Verbindung … ist schreibgeschützt: Die Anweisung wurde nicht ausgeführt“

Bei der Verbindung ist „Schreibgeschützt“ angehakt, und die Anweisung ändert
etwas. Um wirklich zu ändern: „Bearbeiten…“, Haken entfernen, bestätigen und
die Verbindung neu öffnen.

<a id="il-risultato-non-si-modifica"></a>

### Das Ergebnis lässt sich nicht bearbeiten

Das Raster nennt den Grund: Die Verbindung ist schreibgeschützt; das
Ergebnis „stammt nicht aus einer einzelnen Tabelle“; die Tabelle „hat
keinen eindeutigen Primärschlüssel“; oder „Schlüsselspalten fehlen im Ergebnis“, die Sie
dem `SELECT` hinzufügen müssen. Alternativ öffnen Sie die Tabelle im
Navigator und bearbeiten Sie die Seite „Daten“.

<a id="il-salvataggio-dice-che-una-modifica-ha-toccato--righe-invece-di-una"></a>

### Das Speichern meldet, dass eine Änderung „… Zeilen statt einer betroffen hat“

Ein `UPDATE` oder ein `DELETE` des Speicherns hat nicht genau eine Zeile
gefunden: Meist wurde sie von anderen geändert oder gelöscht. Wo die Datenbank
Transaktionen hat, wird das Speichern ganz zurückgenommen. Lesen Sie die
Daten neu, bevor Sie es erneut versuchen.

<a id="nessun-agente-ssh-in-esecuzione"></a>

### „Kein SSH-Agent läuft“

Sie haben „SSH-Agent“ gewählt, aber die Variable `SSH_AUTH_SOCK` ist für
Deer Client nicht gesetzt. Starten Sie den Agenten und Deer Client aus
derselben Sitzung, oder wählen Sie „Privater Schlüssel“.

<a id="il-backup-non-parte-o-esce-con-un-codice-derrore"></a>

### Die Sicherung startet nicht oder endet mit einem Fehlercode

„pg_dump wurde weder im gewählten Ordner noch in PATH gefunden“: Das
Werkzeug ist nicht installiert oder liegt woanders. Geben Sie den
„Werkzeugordner“ an.

„Das Werkzeug wurde mit Code … beendet“: Das Werkzeug wurde gestartet und
ist fehlgeschlagen. Lesen Sie seine Ausgabe im Fenster. Ein häufiger Fall
bei PostgreSQL: Ein `pg_dump`, das älter ist als der Server, verweigert die
Sicherung. Installieren Sie ein `pg_dump` in der Version des Servers oder
neuer und geben Sie dessen Ordner an.
