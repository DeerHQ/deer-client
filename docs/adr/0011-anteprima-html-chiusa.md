# 0011. Anteprima HTML come testo, senza motore HTML

## Contesto

Un valore di una colonna può essere HTML scritto da chiunque abbia scritto
nel database: mostrarlo con un motore HTML vorrebbe dire rischiare di
eseguire il suo JavaScript e di caricare immagini, fogli di stile o pagine da
indirizzi scelti da altri, con l'indirizzo e l'orario dell'utente. Il
pannello del valore deve però poter mostrare l'HTML in modo leggibile, in sola
lettura.

L'unico motore HTML di OpenJFX è `javafx.web` (WebView), che porta con sé
WebKit e, attraverso `javafx.media`, GStreamer e libav: componenti sotto LGPL
e librerie native che fanno crescere molto il pacchetto. Le dipendenze del
progetto devono avere licenze permissive.

## Decisione

- **Nessun motore HTML.** Niente WebView, né altri componenti che
  interpretano HTML o CSS o eseguono script.
- **L'HTML si ripulisce prima.** `HtmlSanitizer` tiene una lista chiusa di
  tag di testo e tabella e i soli attributi `colspan`, `rowspan` e `align`
  con valori controllati. Toglie con tutto il contenuto `script`, `style`,
  `iframe`, `object`, `svg`, `template` e simili; le immagini diventano il
  loro testo alternativo e i link il loro testo. Nel risultato non resta
  nessun indirizzo.
- **Poi diventa testo con stile.** `HtmlPreview` legge l'HTML ripulito e ne
  fa pezzi di testo JavaFX (`TextFlow`) con grassetto, corsivo, carattere a
  spaziatura fissa e titoli; elenchi puntati o numerati; righe di tabella con
  le celle separate da tabulazioni. Le entità numeriche e le più comuni con
  nome si risolvono.

## Conseguenze

- Nessuna dipendenza nuova e nessuna libreria nativa in più nel pacchetto.
- Nulla si esegue e nulla si carica: non c'è un motore che possa farlo.
- L'anteprima non mostra immagini, colori, stili né l'impaginazione delle
  tabelle: è una vista del contenuto, non della pagina come la vedrebbe un
  browser.
