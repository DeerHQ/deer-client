# Accessibilità

Questa pagina dice che cosa Deer Client fa per chi usa la tastiera o un lettore
di schermo, che cosa è stato verificato e come, e che cosa resta da verificare
a mano. L'obiettivo è WCAG 2.1 livello AA per contrasto, tastiera e nomi dei
controlli.

## Che cosa c'è

### Nomi e ruoli

- Ogni controllo che prende il fuoco ha un nome per il lettore di schermo: il
  suo testo, l'etichetta che gli sta accanto, oppure un nome scritto apposta.
  I pulsanti con la sola icona usano il testo del suggerimento.
- Nei moduli l'etichetta è legata al suo campo: il lettore la legge quando il
  campo prende il fuoco. Lo fa `ui/A11y.java` per ogni finestra che si apre,
  seguendo le righe delle griglie; dove l'ordine non basta il legame è scritto
  a mano.
- Tabelle, alberi, elenchi, aree di testo e gruppi di schede hanno un nome
  che dice che cosa contengono («Griglia dei risultati», «Albero del
  navigator», «Codice SQL»).
- Le celle fatte solo di grafica (navigator, completamento, attività,
  registro delle query) espongono come testo ciò che mostrano. Le celle con
  una casella di spunta prendono il nome della colonna.
- Il diagramma ER si presenta come un testo: quante tabelle e collegamenti
  ha, quale tabella è scelta, quante colonne ha e a quali tabelle è collegata.
- I grafici del cruscotto del server hanno un nome; gli ultimi valori sono
  scritti nella riga sotto i grafici, che prende il fuoco.
- Il badge dell'ambiente dice «Ambiente» e il nome, non solo il colore.
- Il pannello «Calcola» accanto alla griglia è una sola fermata del fuoco e
  si legge come un testo: «Conteggio 3, Somma 12, …».
- Nel navigator ciò che il suggerimento di una connessione mostra al
  passaggio del mouse (driver, ambiente, sola lettura, collegata) è anche
  l'aiuto che il lettore di schermo legge dopo il nome.

### Tastiera

| Tasto | Che cosa fa |
| --- | --- |
| `F6`, `Maiusc+F6` | Passa alla zona successiva o precedente della finestra: barra degli strumenti, pannello laterale (navigator, script), editor, risultati, barra di stato |
| `Tab`, `Maiusc+Tab` | Controllo successivo o precedente. Nell'editor SQL `Tab` rientra il testo: dall'editor si esce con `F6` |
| `Ctrl+Tab` | Scheda successiva, quando il fuoco è su un gruppo di schede |
| `Alt` + lettera | Apre un menu della barra: ogni menu ha la sua lettera. Su macOS la barra è quella di sistema e si raggiunge con i tasti di sistema |
| `Maiusc+F10`, tasto Menu | Apre il menu contestuale di ciò che è scelto: navigator, griglia, vista a riga, script, registro delle query, editor (al cursore), nota del diagramma |
| `Alt+Giù` nella griglia | Apre il menu dell'intestazione della colonna che ha il fuoco |
| `Invio` | Azione predefinita della riga: apre l'oggetto nel navigator, la voce nella cronologia, il risultato in una ricerca |
| `Spazio` | Cambia la spunta della riga scelta negli elenchi e negli alberi con caselle |
| `Esc` | Chiude le finestre di dialogo e le finestre degli strumenti, anche con il fuoco in un elenco, una tabella, un albero o un'area di testo; prima annulla la modifica di una cella o chiude un elenco aperto |
| `Invio` in una finestra | Preme il pulsante predefinito, dove c'è. Dove l'azione scrive o distrugge (ripristino, conferme, commit di una transazione rimasta aperta) il pulsante predefinito è Annulla |
| `Invio` nella tavolozza dei comandi | Esegue il comando scelto, dal campo di ricerca e dall'elenco |
| `Ctrl+C`, `Maiusc+F10` nel pannello «Calcola» | Copia tutte le statistiche; apre il menu che le copia |

Nel diagramma ER, con il fuoco sul diagramma:

| Tasto | Che cosa fa |
| --- | --- |
| Frecce | Sceglie la tabella più vicina in quella direzione |
| `Home`, `Fine` | Prima e ultima tabella per nome |
| `Invio` | Apre la tabella scelta, o modifica la nota scelta |
| `Maiusc` + frecce | Sposta la tabella o la nota scelta di 10 pixel |
| `Alt` + frecce | Scorre la vista |
| `+`, `-`, `0` | Ingrandisce, riduce, adatta alla finestra |
| `N`, `Maiusc+N` | Nota successiva, nota precedente |
| `Canc` | Toglie la nota scelta |
| `Esc` | Toglie la selezione |

Le scorciatoie elencate nella finestra delle scorciatoie non sono cambiate.

### Fuoco visibile e contrasto

- Il controllo che ha il fuoco da tastiera ha un segno visibile in tutti e due
  i temi: un bordo o un anello del colore `-dc-focus`, che stacca almeno 3:1
  da ogni sfondo su cui compare. Vale anche per pulsanti pieni, schede,
  tabelle, alberi, aree di testo, titoli dei pannelli a scomparsa, diagramma
  ER e barra di stato.
- I colori dei temi rispettano 4,5:1 per il testo e 3:1 per bordi dei
  controlli, icone e cursori delle barre di scorrimento. Il colore
  `-dc-faint` resta sotto soglia ed è usato solo per ciò che è disattivato.
- Nelle righe scelte, e negli alberi e nelle schede sotto il mouse, il testo
  attenuato o colorato (dettagli, cartelle, badge, differenze tra schemi)
  prende il colore del testo: sul colore della selezione o sul velo del
  passaggio non arriverebbe a 4,5:1. L'informazione non sta solo nel colore:
  le differenze hanno un segno davanti al nome (`+`, `−`, `~`, `=`), NULL e
  DEFAULT sono in corsivo.
- Le icone colorate staccano 3:1 anche sulla selezione e sotto il mouse.
- Le regole dei fogli di stile non scrivono colori a mano: li prendono dai
  temi, e un test lo controlla.
- Il colore dell'ambiente viene dai dati, non dal tema: il testo del badge
  sceglie da sé bianco o scuro, e il pallino nel navigator viene schiarito o
  scurito quanto basta (`ui/Contrast.java`).

## Che cosa è stato verificato, e come

| Che cosa | Come |
| --- | --- |
| Nessun controllo senza nome; ogni controllo raggiungibile con `Tab` | `./gradlew :app-desktop:uiSmoke -PsmokeArgs="a11y"` e `-PsmokeArgs="a11y dark"`: apre la finestra principale (editor con risultati e pannelli laterali della griglia, editor di oggetto, diagramma ER, registro delle query, confronto di schemi, disegno di tabella, script) e 25 finestre tra cui connessione e Preferenze, percorre il grafo della scena e segue `Tab` in ogni scheda. Deve stampare `problemi=[]` |
| Il giro di `F6` | Lo stesso comando: stampa le zone toccate |
| Frecce, `Home` ed `Esc` nel diagramma ER, e il testo che il lettore riceve | Lo stesso comando: stampa il testo prima e dopo |
| Contrasto misurato sulla scena vera | Lo stesso comando (`ContrastAudit`): per ogni testo visibile prende il colore con cui è disegnato e lo sfondo che ha sotto, antenato per antenato, e calcola il rapporto; poi sceglie la prima riga di ogni tabella, albero ed elenco e misura di nuovo, con il fuoco e senza. Stampa `testi misurati`, `minimo` e `sotto soglia` |
| `Esc` chiude ogni finestra secondaria | Lo stesso comando: porta il fuoco su un elenco, una tabella, un albero o un'area di testo della finestra, se ce n'è, e preme `Esc`. Stampa `finestre chiuse con Esc` |
| Nessun menu contestuale e nessuna azione al clic fuori dalla portata della tastiera; nessuna area di codice modificabile senza uscita | Lo stesso comando: segnala i nodi con un menu o un clic che non prendono il fuoco e non stanno in un controllo che lo prende |
| Ordine di `Tab` | Lo stesso comando stampa (`A11Y-ORDINE`) i passi che tornano indietro nella stessa colonna: deve essercene uno per giro, il ritorno dall'ultimo controllo al primo |
| Contrasto dei temi | `ThemeContrastTest`: legge i colori da `light.css` e `dark.css` e controlla le coppie che i fogli di stile sovrappongono: testo, testo attenuato, NULL, selezione, collegamenti, errori, colori della sintassi, numeri di riga, celle modificate e righe nuove o cancellate, etichette colorate, fuoco, bordi, icone, colori dell'ambiente |
| Icone e testo sulla selezione, sotto il mouse e sui pulsanti premuti | `ThemeContrastTest`: nella tabella uno sfondo `a+b` è il velo `b` sopra `a` |
| Le coppie testo e sfondo scritte nella stessa regola; ogni colore di testo delle regole è nella tabella; nessun colore scritto a mano nelle regole | `ThemeContrastTest`, leggendo le regole di tutti i fogli di stile |
| I due temi definiscono gli stessi colori; `-dc-faint` solo in regole `:disabled` | `ThemeContrastTest` |
| I flussi principali fatti solo con la tastiera | `./gradlew :app-desktop:uiSmoke -PsmokeArgs="tastiera"`: ogni passo è un tasto mandato al controllo che ha il fuoco, nessun metodo della finestra viene chiamato. Pagina iniziale (`Tab` fino a «Nuova connessione…», `Spazio`); connessione (`Tab` fino a Nome e File, si scrive, `Invio` salva); navigator (`F6` fino all'albero, frecce fino alla connessione); editor (`Tab` fino a «Apri un editor SQL», `Spazio`, si scrive, `Cmd/Ctrl+Invio`); risultati (`F6` fino alla griglia, frecce); export (`Tab` fino a «Esporta», `Spazio`, `Invio`: CSV scritto). Deve stampare `problemi=[]` |

Le prove della prima stesura girano su macOS. Le coppie della tabella del
test di contrasto sono scritte a mano leggendo i fogli di stile: una regola
nuova che sovrappone due colori in un modo nuovo va aggiunta alla tabella.
La misura sulla scena vera non ha bisogno della tabella, ma vede solo ciò
che lo smoke apre.

### Verifica su Linux

Ubuntu 24.04, OpenJDK 25, JavaFX 25.0.5, sotto Xvfb (senza gestore di
finestre), lingua inglese.

| Che cosa | Esito visto |
| --- | --- |
| `uiSmoke -PsmokeArgs="a11y"` com'era, prima di ogni modifica | `finestre=26 controlli=420 problemi=[]`: nomi, `Tab` e `F6` reggono anche su Linux |
| Lo stesso con i controlli nuovi, prima delle correzioni | Tema chiaro: 7 problemi, 5 di contrasto (minimo misurato 3,41) e 2 di `Esc`, che non chiudeva «Attività in background» e «Assistente AI». Tema scuro: gli stessi 7 (minimo 3,43), più 4 falsi allarmi dello strumento su testi scorsi fuori dalla finestra, che ora esclude |
| Lo stesso dopo le correzioni, tema chiaro | `testi misurati=4603 minimo=4.56 sotto soglia=0`, `finestre chiuse con Esc=25 su 25`, `controlli=422 problemi=[]` |
| Lo stesso dopo le correzioni, tema scuro | `testi misurati=4596 minimo=4.58 sotto soglia=0`, `finestre chiuse con Esc=25 su 25`, `controlli=421 problemi=[]` |
| `ThemeContrastTest` | 11 test, tutti passati; con i colori di prima ne fallivano 3 |
| Albero AT-SPI dell'app | Vuoto sotto la finestra: vedi «Orca e AT-SPI» |

Difetti trovati e corretti:

| Difetto | Prima | Dopo |
| --- | --- | --- |
| Nome di una cartella del navigator nella riga scelta: la regola che lo rendeva leggibile non si applicava mai | 3,92 (chiaro) e 3,43 (scuro) con il fuoco; 4,19 e 3,87 senza | colore del testo: 12,52 e 7,48 |
| Comando scelto nella tavolozza: testo scuro sull'accento | 3,41 (chiaro), 3,50 (scuro) | 4,84 e 4,58 |
| Icone oro, ambra e arancio del tema chiaro sulla selezione | 2,47, 2,50, 2,52 | 3,06, 3,05, 3,03 (`-dc-gold` `#a27800`, `-dc-amber` `#a47716`, `-dc-orange` `#c7641a`) |
| Bordo della nota del diagramma ER, tema chiaro | 2,96 sul fondo del diagramma, 2,88 sulla nota | 3,66 e 3,55 |
| Pulsante «Termina» (rosso) nel tema scuro | 4,30 | 4,53 (`-dc-red` `#ef7176`); sotto il mouse prende il colore del testo |
| «Esegui» sotto il mouse, tema chiaro: bianco sul verde schiarito | 4,13 | 5,61 (il velo è quello del tema) |
| Scheda non scelta e righe degli alberi sotto il mouse: testo attenuato sul velo | 4,32 (chiaro), 3,88 (scuro) | colore del testo |
| Differenze tra schemi, badge «filtrato» nella riga scelta | da 3,23 a 4,43 | colore del testo |
| Valore DEFAULT in una cella modificata o in una riga nuova | 4,39 (chiaro), 3,93 (scuro, cella modificata) | colore del testo, in corsivo |
| Pulsante «Attività» attivo, sotto il mouse | testo 4,05 e 3,97; icona 2,42 nel tema scuro | colore del testo; icona 3,97 |
| `Esc` con il fuoco in un elenco, una tabella, un albero o un'area di testo non chiudeva la finestra: quei controlli consumano il tasto | 23 finestre su 25 | 25 su 25 |
| Tavolozza dei comandi: con il fuoco sull'elenco `Invio` non faceva nulla | solo doppio clic | `Invio` |
| Pannello «Calcola»: copiare era possibile solo dal menu del clic destro | solo mouse | fuoco, `Ctrl+C`, `Maiusc+F10` |
| Transazione rimasta aperta: `Invio` premeva Commit | Commit predefinito | Annulla predefinito |

I rapporti «prima» delle righe scelte e della tavolozza sono quelli misurati
dallo smoke; gli altri vengono da `ThemeContrastTest` e dagli stessi conti
fatti sui colori dei temi di prima.

### Verifica su macOS: flussi da tastiera

macOS arm64, JDK 25, JavaFX 25.0.5, lingua italiana.

| Che cosa | Esito visto |
| --- | --- |
| `uiSmoke -PsmokeArgs="tastiera"`, prima della correzione | Connessione creata e salvata da tastiera, navigator percorso con le frecce. Poi «Apri un editor SQL» apriva l'editor, ma il fuoco restava su un'etichetta: il testo scritto non arrivava da nessuna parte, e query, risultati ed export non si potevano fare |
| Lo stesso dopo la correzione, due volte | `tasti=219 passi riusciti=7 problemi=[]` |

Difetto trovato e corretto:

| Difetto | Prima | Dopo |
| --- | --- | --- |
| Editor aperto da una scheda nuova (pagina iniziale, «Nuovo script», un oggetto): il fuoco era chiesto prima che il codice fosse nella scena | fuoco su un'etichetta, testo perso | fuoco nell'editor SQL |

Limiti di questa prova:

- Su macOS i menu stanno nella barra del sistema: le loro scorciatoie
  (`Cmd+T`, `Cmd+Maiusc+N`) le gestisce il sistema e un evento di JavaFX non
  le raggiunge. La prova usa le strade da tastiera dentro la finestra; le
  scorciatoie dei menu vanno premute su una tastiera vera (lista di
  controllo, passo 4).
- La finestra di salvataggio dell'export è quella del sistema: la prova la
  salta e dà un file al suo posto (`ResultsView.useExportChooser`).
- Nessun lettore di schermo è stato acceso: la prova dice che i passi si
  fanno con la tastiera, non che si ascoltano bene.

## Orca e AT-SPI

**Esito per Linux: non supportato da JavaFX.** Con JavaFX 25.0.5 Orca
annuncia la finestra di Deer Client e nessun controllo al suo interno.

### Verifica con Orca acceso

Ubuntu 24.04.5 x86_64 (contenitore), OpenJDK
25.0.5.1, JavaFX 25.0.5, Orca 46.1, `at-spi2-core` 2.52.0,
`speech-dispatcher` 0.12.0~rc2, Xvfb 1600×1000 con openbox, app in inglese.
La si rifà con `scripts/a11y-orca.sh <cartella>` (dopo
`./gradlew :app-desktop:installDist`): accende `at-spi-bus-launcher` e Orca,
apre una finestra GTK 3 di controllo e poi Deer Client con la connessione di
`scripts/smoke-home.py`, manda i tasti con `xdotool` e raccoglie le righe
`SPEECH OUTPUT` del registro di Orca (`--debug-file`). La voce è muta:
**sono le frasi registrate da Orca, nessuno le ha ascoltate**. Le schermate
prese a ogni passo mostrano che i tasti arrivavano all'app e spostavano il
fuoco o la selezione.

| Passo | Fuoco o selezione (schermata) | Frasi mandate alla voce |
| --- | --- | --- |
| Accensione di Orca | | «Screen reader on.» |
| Controllo GTK: apertura | Primo pulsante | «finestra di controllo frame.», «Primo pulsante di controllo push button.» |
| Controllo GTK: `Tab` | Secondo pulsante | «tab», «Secondo pulsante di controllo push button.» |
| Controllo GTK: `Tab` | Primo pulsante | «tab», «Primo pulsante di controllo push button.» |
| Deer Client: avvio | | «Deer Client frame.» |
| `Tab`, tre volte | «SQL editor», poi «apri», poi «salva» nella barra | «tab» a ogni pressione |
| `Maiusc+Tab` | «apri» | «left shift» |
| `F6`, quattro volte | fra le regioni (il navigator, la barra di stato) | «F6» a ogni pressione |
| Clic sulla connessione nel navigator | connessione scelta | niente |
| Frecce `Giù`, `Su`, `Destra`, `Giù` | la selezione si sposta fra cartella e connessione | niente |
| Controllo GTK, di nuovo: `Tab` (con Deer Client chiuso) | Secondo pulsante | «tab», «Secondo pulsante di controllo push button.» |

Le sole parole dette con Deer Client, oltre al titolo, sono i nomi dei tasti
premuti, che Orca ripete da sé: nessun nome di menu, pulsante, scheda o riga.

Senza la voce muta dello script Orca, in questo contenitore senza scheda
audio, si fermava dopo la seconda frase in attesa di `speech-dispatcher`: è
un fatto del contenitore, non dell'app.

### L'albero AT-SPI

Prova su Ubuntu 24.04, ripetuta con lo stesso
esito per Deer Client: `dbus-run-session`, Xvfb,
`at-spi-bus-launcher --launch-immediately`, `IsEnabled` e
`ScreenReaderEnabled` accesi su `org.a11y.Status`, `GTK_MODULES=gail:atk-bridge`,
poi l'app e, accanto, una finestra GTK 3 di controllo. L'albero è stato letto
con `scripts/a11y-atspi-tree.py` (`python3-pyatspi` 2.46, `at-spi2-core`
2.52) mentre le finestre erano aperte (qui quello della prima prova):

```
APP «control.py» toolkit=gtk nodi=3
  application «control.py»
    frame «finestra di controllo»
      push button «Pulsante di controllo»
APP «java» toolkit=gtk nodi=2
  application «java»
    frame «Deer Client»
```

La finestra di controllo espone il suo pulsante: il bus funziona. Deer
Client espone solo la finestra con il titolo, senza nessun figlio: né menu,
né pulsanti, né griglia. Non è un difetto dell'app: JavaFX 25.0.5 non ha
un'implementazione dell'accessibilità per Linux. Nel suo jar per Linux non
c'è una classe accessibile di Glass per GTK, `GtkApplication` non
ridefinisce `createAccessible()` e quello di
`com.sun.glass.ui.Application` restituisce `null` (visto con `javap`).

**Versioni più recenti**: nei jar Linux di
`javafx-graphics` 27.0.1.1 e 28-ea+12, da Maven Central, mancano allo stesso
modo la classe per GTK e `createAccessible()` in `GtkApplication`. Una
ricerca sul web non ha trovato un annuncio del supporto AT-SPI; il
[JEP 204](https://bugs.openjdk.org/browse/JDK-8043344) (accessibilità di
JavaFX) non nomina Linux.

Che cosa ne segue:

- **Con Orca, oggi, Deer Client non è usabile**, e aggiornare JavaFX alle
  versioni guardate non lo cambia.
- I nomi e i ruoli che `A11y.java` scrive arrivano al lettore solo su macOS
  (VoiceOver) e su Windows (Narrator, NVDA, JAWS), dove JavaFX li espone.
- Tastiera, fuoco visibile e contrasto valgono su Linux come altrove.

## Che cosa non è stato verificato

- **VoiceOver è l'unico lettore di schermo provato da una persona**: esito
  positivo su macOS 27.2.1. L'esito dei singoli passi della lista qui sotto non è registrato.
  Narrator e NVDA non sono stati provati; Orca è stato acceso senza audio e
  se ne è letto il registro (qui sopra).
- **Windows**: nulla è stato provato su Windows.
- **Linux con un desktop vero**: la tastiera è stata provata con eventi
  mandati dal programma sotto Xvfb, senza gestore di finestre. Il tasto Menu
  e `Maiusc+F10` su Linux li legge l'applicazione (l'evento di menu
  contestuale del sistema non arrivava); `Alt` + lettera apre i menu della
  barra. Tutti vanno premuti su una tastiera vera.
- **Il testo scelto nell'editor SQL** non arriva a 4,5:1 per tutti i colori
  della sintassi: sul colore della selezione i commenti hanno 3,71 nel tema
  chiaro e 3,06 nello scuro, le stringhe 4,04 e 3,58, le parole chiave 3,61
  nello scuro. Il testo normale resta a 12,52 e 7,48. Non è stato corretto:
  nessun colore di selezione che si distingua dallo sfondo porta tutti i
  colori della sintassi a 4,5:1, e cambiarli è una scelta di disegno. Lo
  stesso vale per le occorrenze evidenziate dalla ricerca.
- **Gli stati al passaggio del mouse** sono controllati per le coppie della
  tabella di `ThemeContrastTest` (testo, testo attenuato negli elenchi,
  icone, «Esegui»), non misurati sulla scena.
- **I suggerimenti** compaiono solo al passaggio del mouse: JavaFX non li
  mostra quando un controllo prende il fuoco. Quelli dei pulsanti con la
  sola icona sono anche il loro nome accessibile; il tipo della colonna
  nell'intestazione della griglia e il testo intero di una query nel
  registro sono raggiungibili solo col mouse (il tipo si legge anche nel
  pannello dei metadati delle colonne).
- **Trascinare**: per la larghezza dei pannelli (i divisori) e per l'ordine
  delle colonne della griglia non è stato trovato un equivalente da
  tastiera; per la larghezza delle colonne c'è «Adatta» nel menu
  dell'intestazione. Nel diagramma ER le
  tabelle si spostano anche con `Maiusc` + frecce.
- **Il diagramma ER e i grafici** sono disegnati a mano: il loro contrasto
  è nella tabella del test, non nella misura sulla scena.
- **L'intestazione delle colonne della griglia** è un'etichetta grafica: che
  il lettore la annunci come nome della colonna è da ascoltare.
- **Gli annunci dal vivo**: il messaggio della barra di stato e l'esito di
  una query non vengono annunciati da soli; si leggono portando il fuoco
  sulla barra di stato con `F6`.
- **Il selettore di file e le finestre di sistema** sono quelli del sistema
  operativo.
- **Scala dal 100 al 200%, alto contrasto e movimento ridotto** ci sono nelle
  Preferenze (scalano caratteri, icone, larghezze fisse, colonne, finestre e
  lo zoom dei diagrammi), ma le finestre non sono state guardate a 125-200% né
  a 1366×768, e il riconoscimento in scala di grigi non è stato provato. Il
  contrasto elevato del sistema si legge solo su Windows, finché non si sceglie
  a mano, e non è stato provato.
- I colori dell'ambiente sono fissati nel nucleo: l'interfaccia li adatta,
  non li cambia.

## Lista di controllo manuale

Con VoiceOver c'è un esito complessivo positivo (macOS 27.2.1), senza il dettaglio dei passi. Con gli altri lettori
nessun passo è stato fatto da una persona con l'audio. L'esito di ogni passo
va scritto qui con data, sistema e versione del lettore. Per Orca il passo 1 e il seguito sono stati guardati solo nel suo registro (vedi
«Orca e AT-SPI»).

Preparazione, uguale per tutti: `python3 scripts/smoke-home.py /tmp/a11y`,
poi `DEER_CLIENT_HOME=/tmp/a11y/home ./gradlew :app-desktop:run`. Nel
navigator c'è la connessione «Negozio (SQLite)», che si apre senza password.

**VoiceOver (macOS).** `Cmd+F5` lo accende e lo spegne; `VO` è
`Ctrl+Opzione`. `VO+Freccia destra` e `VO+Freccia sinistra` passano
all'elemento successivo e precedente, `VO+Maiusc+Freccia giù` entra in un
gruppo (tabella, barra), `VO+Maiusc+Freccia su` ne esce, `VO+Spazio` preme,
`VO+M` va alla barra dei menu, `VO+Maiusc+M` apre il menu contestuale. Fare
i passi da 1 a 14.

**Narrator (Windows).** `Ctrl+Win+Invio` lo accende e lo spegne; il tasto
Narrator è `Bloc Maiusc` o `Ins`. `Narrator+Freccia destra` e
`Narrator+Freccia sinistra` passano da un elemento all'altro,
`Narrator+Invio` preme, `Narrator+T` legge il titolo della finestra,
`Narrator+Tab` dice dove sta il fuoco. Fare i passi da 1 a 15. Vale la pena
ripetere i passi 2, 6 e 8 con NVDA, che è il lettore più usato su Windows.

**Orca (Linux).** `Super+Alt+S` lo accende e lo spegne su GNOME; da un
terminale, `orca`. Per prima cosa il passo 1. Nel registro di Orca
c'è solo il titolo della finestra, e a ogni tasto al più il nome
del tasto: se a orecchio è lo stesso, i passi da 2 a 13 non si possono fare,
lo si scrive e ci si ferma. Senza audio: `scripts/a11y-orca.sh` per le frasi,
`python3 scripts/a11y-atspi-tree.py` con l'app aperta per l'albero. Restano
da fare, senza Orca, i passi 14 e 15 e la parte di tastiera dei passi 2, 3, 4
e 6 (`F6`, `Invio`, `Maiusc+F10`, `Alt` + lettera, `Alt+Giù`).

Segnare per ogni lettore sì o no.

1. Avvio: il lettore annuncia il titolo della finestra e il controllo che ha
   il fuoco.
2. `F6` più volte: a ogni zona il lettore dice il nome di ciò che prende il
   fuoco (barra degli strumenti, «Albero del navigator», «Codice SQL»,
   «Griglia dei risultati», barra di stato).
3. Navigator: le frecce leggono nome e tipo di ogni nodo; `Invio` apre;
   `Maiusc+F10` o il tasto Menu apre il menu e le voci vengono lette.
4. Menu: ogni menu e ogni voce vengono letti con la loro scorciatoia. Su
   Windows e Linux `Alt` + lettera apre il menu giusto.
5. Editor SQL: il lettore legge la riga corrente e ciò che si scrive; il
   completamento (`Ctrl+Spazio`) legge la voce scelta mentre si scorre.
6. Eseguire una query, `F6` fino ai risultati: il lettore dice
   «Griglia dei risultati», poi riga, colonna e valore muovendosi con le
   frecce. Un NULL viene letto come NULL. `Alt+Giù` apre il menu della
   colonna.
7. Modificare una cella, scrivere, `Invio`: il lettore
   annuncia il campo «Nuovo valore della cella». `Esc` annulla.
8. Finestra di connessione: a ogni `Tab` il lettore legge l'etichetta del
   campo, non solo «campo di testo». Il campo della password viene annunciato
   come protetto e il contenuto non viene letto.
9. Preferenze: le schede vengono lette come schede; ogni casella, elenco e
   campo numerico ha il suo nome.
10. Una finestra di conferma che scrive (il ripristino di un backup): il lettore dice
    che il pulsante predefinito è Annulla; `Esc` chiude senza fare nulla.
11. Diagramma ER: con il fuoco sul diagramma il lettore dice quante tabelle
    ci sono; a ogni freccia dice la tabella scelta e a che cosa è collegata.
12. Cruscotto del server: i grafici vengono letti con il loro titolo; `Tab`
    porta alla riga con gli ultimi valori, che viene letta.
13. Badge dell'ambiente nell'editor: viene letto «Ambiente» con il nome.
14. Tema scuro: ripetere i passi 2, 6 e 8 e controllare a vista che il segno
    del fuoco si veda su ogni controllo.
15. Solo Windows e Linux: tasto Menu su navigator, griglia, vista a riga,
    script, registro delle query, editor, pannello «Calcola» e nota del
    diagramma.
16. Pannello «Calcola» (il pulsante con la sigma sotto la griglia): scegliere
    alcune celle, `Tab` fino alle statistiche: il lettore le legge tutte in
    una frase. `Ctrl+C` le copia.
17. Tavolozza dei comandi (`Ctrl+Maiusc+P`): scrivere, scendere con le
    frecce: il lettore legge il comando scelto. `Tab` porta all'elenco,
    `Invio` esegue, `Esc` chiude.
18. Chiudere un editor con una transazione aperta (togliere l'auto-commit,
    eseguire un `UPDATE`, chiudere la scheda): il lettore dice che il
    pulsante predefinito è Annulla; Commit e Rollback si raggiungono con
    `Tab`.
19. In «Attività in background» e in «Assistente AI», con il fuoco
    nell'elenco o nell'area di testo, `Esc` chiude la finestra.
20. A vista, senza lettore, nei due temi: scegliere una cartella e una
    connessione nel navigator, una riga con NULL nella griglia, una
    differenza nel confronto di schemi, e controllare che tutto il testo
    della riga scelta si legga. Scegliere del testo con commenti e stringhe
    nell'editor SQL e dire se si legge (è il limite noto del contrasto).
21. Ingrandimento del sistema al 200 %, alto contrasto di Windows,
    «Riduci movimento»: l'app resta usabile e il segno del fuoco si vede.
