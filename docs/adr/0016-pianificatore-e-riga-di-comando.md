# 0016. Pianificatore interno, riga di comando e job del sistema

## Contesto

Gli utenti vogliono eseguire export, copie e script a orari fissi. Un
pianificatore che vive solo dentro l'applicazione perde gli avvii quando
l'applicazione è chiusa; uno che si installa da solo nel sistema tocca la
configurazione del computer e deve gestire le credenziali senza interfaccia.

## Decisione

- **Due livelli.** Mentre Deer Client è aperto, un pianificatore interno
  controlla ogni 20 secondi le pianificazioni (`schedules.json`) ed esegue
  quelle scadute in background, con notifica e storia (`task-runs.json`). Un
  avvio perso ad applicazione chiusa non si recupera: niente raffiche alla
  riapertura.
- **Cron scritto a mano.** Le pianificazioni sono «ogni giorno», «giorni della
  settimana», «ogni N minuti» o un'espressione cron a cinque campi con la
  semantica di Vixie cron (giorno del mese e della settimana in OR). Un parser
  di poche centinaia di righe evita una dipendenza; il calcolo del prossimo
  avvio cammina sull'ora locale, così i cambi d'ora non saltano giorni.
- **La CLI è la stessa applicazione.** `--cli` come primo argomento del
  lanciatore esegue la riga di comando senza JavaFX, con la stessa
  configurazione, la stessa policy e lo stesso archivio delle credenziali. È
  il comando che i job del sistema eseguono.
- **Job del sistema generati, non installati di nascosto.** Per macOS
  (launchd), Windows (XML per `schtasks`) e Linux (timer systemd dell'utente o
  riga di crontab) si generano i file e i comandi, si mostrano interi e si
  scrivono solo dopo una conferma; la registrazione è un secondo passo
  confermato. Le prove generano i file in memoria e non registrano mai niente.
- **Nessun segreto nei job.** I file contengono solo il comando; la CLI legge
  le password dall'archivio del sistema e, se mancano o sono protette dalla
  password principale, esce con il codice 4 invece di chiederle.
- **Protezioni più strette senza interfaccia.** Le scritture su UAT e PROD e
  le istruzioni distruttive vogliono `--yes-i-know` (o la spunta nella
  pianificazione); le connessioni in sola lettura non si scrivono mai.

## Alternative scartate

- Una libreria di scheduling (Quartz, cron-utils): troppo per cinque campi e
  un timer, e una dipendenza in più da tenere aggiornata.
- Un demone di Deer Client sempre acceso: un processo in più da installare e
  tenere vivo, quando il sistema ha già il suo pianificatore.
- Passare la password al job per variabile d'ambiente: finirebbe nei file del
  job o nell'ambiente del sistema.

## Conseguenze

- Le pianificazioni girano solo ad applicazione aperta, a meno di registrare
  il job del sistema.
- Con la password principale attiva i job del sistema non possono aprire
  connessioni con password salvata.
