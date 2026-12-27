# 0033. Pagine dei PDF nel pannello «Valore» con Apache PDFBox

## Contesto

Una colonna BLOB contiene spesso PDF, e il pannello «Valore» ne mostrava solo
l'esadecimale. JavaFX non disegna i PDF. Un PDF letto da un database è un
dato non fidato: può essere rovinato, enorme, pensato per occupare memoria, o
contenere script e collegamenti.

## Decisione

- **Apache PDFBox 3.0.8** (Apache-2.0), con fontbox e pdfbox-io: tre jar, 3,8 MB
  in tutto, solo Java. Usa `java.desktop`, che è già nel runtime di jlink.
- **Un solo registro.** PDFBox chiede commons-logging: si esclude, perché
  jcl-over-slf4j, che arriva con MINA SSHD, ha le stesse classi. I suoi messaggi
  sono spenti: ne scrive uno per ogni difetto del file, a volte con pezzi del testo.
- **Si disegna e basta.** `PdfFile` usa solo la lettura e `PDFRenderer`: nessuno
  script, nessuna azione, nessun collegamento, nessun altro file. In
  `PdfPreview` la pagina è un'immagine.
- **Fuori dal thread JavaFX**, su un thread solo per tutta l'applicazione, una
  pagina per volta. Cambiando cella, pagina o ingrandimento, o chiudendo il
  pannello, il disegno si ferma al primo controllo: a ogni istruzione della
  pagina e, mentre si legge e si decomprime, ogni 64 KB.
- **Un lavoro che non torna si abbandona.** Dentro un'istruzione sola PDFBox e
  Java2D non si possono fermare. Dopo 25 secondi, o 3 da quando non serve più, il
  pannello riceve «dura troppo», il thread resta a finire da solo alla priorità
  minima e gli altri lavori passano a un thread nuovo. Con due thread abbandonati
  ancora al lavoro un altro PDF non si comincia, e il pannello lo dice.
- **Limiti.** 32 MB di PDF; 24 milioni di pixel e 8192 pixel di lato per la
  pagina disegnata; 64 milioni di pixel per un'immagine dentro il PDF, maschere
  comprese, e per un JPEG contati nel JPEG e non nel dizionario; 20 secondi per
  aprire il file e 20 per una pagina.
- **Il limite sui pezzi decompressi sta dove si decomprime.** PDFBox decomprime
  in memoria senza un limite. `PdfFilters` avvolge ogni suo filtro (Flate, LZW,
  RunLength e gli altri, anche in fila o su pezzi cifrati): 128 MB per
  un'immagine, 32 MB per ogni altro pezzo, 512 MB in tutto per ogni lavoro,
  contando anche ciò che si rilegge dal file. `FilterFactory` non ha un modo per
  cambiare i filtri: si usa la riflessione sul suo campo `filters`, e se un
  aggiornamento lo cambia nessun PDF si apre. Le istruzioni di una pagina, che
  PDFBox a volte decomprime senza passare dai filtri, si fanno passare di lì.
- **Le sfumature a maglia (tipi 4-7) non si disegnano**: pochi KB bastano a
  tenere occupato PDFBox per ore, o a riempire la memoria con i punti dei lati.
- **Ogni guaio è un motivo** (`PdfProblem`): rovinato, protetto, troppo grande,
  troppo lento. Il pannello lo dice e torna all'esadecimale.
- **I caratteri mancanti** si cercano in pochi file noti del sistema, per
  somiglianza, e poi in Liberation Sans, che è dentro PDFBox. Il modo di PDFBox
  legge tutti i caratteri del sistema alla prima pagina e scrive un file nella
  cartella dell'utente.

## Alternative scartate

- **PDFium o MuPDF**: codice nativo da portare e firmare per ogni sistema, che
  leggerebbe dati non fidati nello stesso processo; MuPDF è AGPL.
- **pdf.js in WebView**: serve il motore HTML che l'ADR 0011 esclude.
- **Aprire il PDF con l'applicazione del sistema**: lascia un file con i dati
  sul disco e li passa a un programma che può eseguirne gli script.

## Conseguenze

- Il pacchetto cresce di tre jar.
- Le immagini JPEG 2000 e JBIG2 non si vedono: i lettori non sono inclusi, e
  quello di JPEG 2000 ha una licenza che PDFBox stesso non può distribuire.
- Un PDF cifrato con un certificato non si apre: servirebbe Bouncy Castle.
- Un PDF costruito apposta può ancora occupare molta memoria restando nei
  limiti: gli oggetti letti pesano più dei loro byte, e ogni gruppo trasparente
  dentro un altro vuole un'immagine grande come la pagina. Se la memoria finisce
  il pannello lo dice, ma nel frattempo può mancare anche al resto
  dell'applicazione.
- Un thread abbandonato tiene occupato un core, e la sua memoria, finché non
  finisce o non si chiude Deer Client.
- Un aggiornamento di sicurezza di PDFBox va preso presto: legge dati non fidati.
