# 0022. Aiuto in linea dal manuale, senza motore HTML

## Contesto

Un client ricco serve a poco se le funzioni non si scoprono. Il manuale
(`docs/MANUALE.md`) esiste già ma sta su GitHub: senza rete non si legge, e
F1 apriva il browser sulla pagina del progetto. Serviva un aiuto dentro
l'app, navigabile e cercabile, che da ogni dialogo porti alla pagina
giusta. WebView (javafx-web) è LGPL ed è stato tolto (ADR 0011).

## Decisione

- **Una fonte sola.** Il task Gradle `helpResources` copia `docs/MANUALE.md`
  e le traduzioni `MANUALE_<lingua>.md` nelle risorse a ogni
  build, con le sole immagini che il manuale cita nelle due varianti di
  tema (circa 2,5 MB). Nel repository il testo non è duplicato.
- **Un lettore di Markdown nostro.** `Markdown` (Java puro) legge il
  sottoinsieme che il manuale usa: titoli, paragrafi, elenchi, codice,
  tabelle, citazioni, immagini, grassetto, corsivo, collegamenti.
  `MarkdownView` lo disegna con `TextFlow`, `GridPane` e `ImageView`, coi
  colori del tema. Niente HTML.
- **Ancore stabili.** `HelpTopic` lega un identificativo a un titolo del
  manuale italiano. Il codice usa solo l'enum; `HelpTopicTest` fallisce se
  un titolo usato non c'è più, e se un titolo di finestra scritto nel
  codice non ha un argomento.
- **Il contesto senza toccare ogni dialogo.** `Help.install` guarda ogni
  finestra che si apre, come fa già `A11y`: F1 apre la sezione trovata da
  `HelpContext` (il pannello col fuoco, per classe; poi il titolo della
  finestra confrontato con i testi; per un avviso d'errore, i problemi
  comuni). Un dialogo con un argomento riceve il pulsante «?» nella barra
  dei pulsanti, una finestra degli strumenti in fondo alla sua barra; la
  finestra principale ha un «?» nella barra di stato che segue il pannello
  attivo.
- **Aiuto e dialoghi modali.** Chiesto da un dialogo modale, l'aiuto
  appartiene al dialogo: altrimenti la modalità lo bloccherebbe.
- **Giri guidati.** Le funzioni grandi (dashboard, confronto dei dati,
  costruttore di query) hanno un giro col meccanismo del
  giro iniziale (`GuidedTour`).
- **Lingue.** L'italiano è il riferimento: ordine, livelli e ancore delle
  sezioni sono i suoi. Una traduzione è `docs/MANUALE_<lingua>.md` e prima
  di ogni titolo dichiara l'ancora del titolo italiano con una riga
  `<a id="ancora"></a>`, che GitHub rispetta e `Markdown` legge. `Manual`
  unisce le due cose sezione per sezione: una sezione che la traduzione non
  ha si mostra in italiano con un avviso in cima alla pagina; senza il file
  della lingua si mostra tutto l'italiano con l'avviso di prima.

## Alternative scartate

- WebView o un altro motore HTML: LGPL o dipendenze grandi, e un motore di
  rendering in più da tenere sicuro.
- commonmark-java (BSD-2): adatto, ma il manuale usa poco Markdown e il
  lettore nostro sta in meno di 500 righe senza una dipendenza da
  aggiornare e dichiarare.
- Il manuale aperto nel browser di sistema: non funziona senza rete e non
  sa a quale sezione portare un dialogo.
- Un `«?»` scritto a mano in ogni dialogo: decine di file da toccare e
  da tenere in ordine; con l'aggancio unico un dialogo nuovo ha l'aiuto se
  il suo titolo è nella tabella.

## Conseguenze

- Le traduzioni sono cinque file da tenere allineati all'italiano. Una
  sezione nuova scritta solo in italiano non rompe nulla: nelle altre
  lingue si legge in italiano finché non è tradotta. Una sezione cambiata
  in italiano e non nelle traduzioni invece resta vecchia senza che nulla
  lo dica: chi cambia una sezione aggiorna le traduzioni (CONTRIBUTING.md).
  `ManualTranslationsTest` controlla che ogni traduzione abbia solo ancore
  dell'italiano, nello stesso ordine, e nessun collegamento interno rotto.
- Il manuale non copre ancora ogni funzione: un dialogo senza sezione sua
  porta a quella più vicina (per esempio l'amministrazione a «Sessioni,
  lock e dashboard»).
