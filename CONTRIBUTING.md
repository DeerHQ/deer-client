# Contribuire

Grazie dell'aiuto. Si lavora con le issue e le pull request di GitHub; dove va
il progetto è in [ROADMAP.md](ROADMAP.md). Il modo di tenere la comunità è nel
[codice di condotta](CODE_OF_CONDUCT.md).

## Segnalare

Prima cerca se la issue c'è già, poi aprila con il modello per un bug o per una
proposta. Di' versione, sistema operativo, processore e, se c'entra, il
database. **Togli password, indirizzi di server e dati veri** da testo, log e
immagini. Una vulnerabilità non va in una issue pubblica: vedi
[SECURITY.md](SECURITY.md).

## Aprire una pull request

1. Per una correzione piccola manda direttamente la pull request; per il resto
   apri prima una issue e aspetta un sì.
2. Fai un fork e un ramo da `main` aggiornato.
3. Tieni la modifica piccola, su un argomento solo. Se chiude una issue scrivi
   `Closes #` seguito dal suo numero.
4. Di' che cosa hai provato e su quale sistema.
5. La CI prova su Linux ciò che la modifica raggiunge
   ([BUILD.md](BUILD.md#la-ci)); per un contributo esterno un maintainer può
   dover far partire il controllo. Le correzioni chieste in revisione vanno
   nello stesso ramo.

Issue e pull request possono essere in italiano o in inglese.

**In English.** Open an issue first, unless the fix is small, and wait for a yes
before large changes. Fork, branch from `main`, run `./gradlew build` (and
`./gradlew :app-desktop:uiSmoke` for UI changes), then open a pull request that
says what you tested and on which system. English is fine for issues and pull
requests, and we can help with the Italian texts. Never include passwords,
tokens or real data. Report vulnerabilities privately:
[SECURITY.md](SECURITY.md).

## Prendere una issue

Chi lavora al repository scrive `/prendo` in un commento: il workflow `presa`
assegna la issue e mette l'etichetta `presa`, o risponde chi la tiene già.
`/lascio`, con il motivo, la libera.

## Merge automatico

La coda (`auto-merge.yml`) è **spenta** finché un maintainer non imposta la
variabile Actions `AUTO_MERGE` ad `acceso`. Accesa, unisce da sola in `main` le
pull request interne non in bozza, con i controlli verdi, senza revisioni in
attesa o contrarie e senza conflitti: ne prova fino a quattro insieme sopra
l'ultimo `main` e unisce solo ciò che passa. Una pull request rossa da sola esce
dalla coda finché non cambia. L'etichetta `no-auto-merge` ne tiene fuori una.

## Prove richieste

Prima della pull request:

- `./gradlew build` deve passare, senza avvisi;
- se tocchi l'interfaccia, anche `./gradlew :app-desktop:uiSmoke` (serve un
  display);
- se tocchi gli script, `python3 -I -m unittest discover -s scripts -p 'test_*.py'`.

Come preparare l'ambiente, provare le finestre e usare un database vero è in
[BUILD.md](BUILD.md).

## Stile e lingua

- Identificatori in inglese; commenti, documenti, messaggi e commit in
  italiano.
- Ogni testo dell'interfaccia va in `messages.properties` e in
  `messages_en.properties` (un test lo controlla).
- Il manuale ha l'italiano come riferimento ([docs/MANUALE.md](docs/MANUALE.md))
  e cinque traduzioni (`docs/MANUALE_<lingua>.md`). Chi aggiunge o cambia una
  sezione aggiorna anche le traduzioni; in una traduzione ogni titolo è
  preceduto dalla riga `<a id="ancora"></a>` con l'ancora del titolo italiano, e
  i collegamenti interni usano quelle ancore. Una sezione che manca in una
  traduzione si legge in italiano nell'app (`ManualTranslationsTest`).
- Un termine di database o di Git si traduce con la parola del
  [glossario](docs/GLOSSARIO.md), uguale in tutte le finestre. Chi cambia una
  parola la cambia nel glossario e in tutte le chiavi che elenca
  (`GlossarioTest` lo controlla), e prova la lingua con
  `uiSmoke -PsmokeArgs="lingue <codice>"`.
- I test hanno nomi in italiano che descrivono il comportamento.
- Niente sul thread JavaFX che aspetta il database, la rete o un processo.
- Un modulo non dipende da un modulo che sta sopra di lui
  ([ARCHITECTURE.md](ARCHITECTURE.md)); niente fuori da `drivers/` nomina un
  database.
- Una dipendenza nuova va in `gradle/libs.versions.toml` e in
  [LICENSE-AUDIT.md](LICENSE-AUDIT.md), con la licenza letta dallo SBOM. Se
  viaggia nei pacchetti e il suo jar non ha il testo della licenza, copialo dalla
  fonte ufficiale in `app-desktop/src/packaging/licenses`: la build lo dice,
  anche quando cambi la versione di un componente che è già lì.
- Una decisione che pesa (una libreria, un formato, un confine) è un ADR in
  [docs/adr](docs/adr/README.md).
- Una piattaforma diventa «verificata» solo in
  [PLATFORM-COMPATIBILITY.md](PLATFORM-COMPATIBILITY.md), con data e prova.

## Niente credenziali

Mai password, token o chiavi nel repository, su disco in chiaro, negli argomenti
di un processo, nei log, nei messaggi o nei test. Un test che usa una password la
legge da una variabile d'ambiente.

## Se la prova dice che il thread JavaFX accede a un file

`uiSmoke` fallisce se il thread JavaFX accede a un file in un punto che non è in
`app-desktop/src/test/resources/file-sul-thread-grafico.txt` (la regola e i suoi
limiti: [ARCHITECTURE.md](ARCHITECTURE.md)). Nel log c'è una riga
`SMOKE-FILE nuovo` per punto.

Il punto è il metodo della finestra o della vista che porta all'accesso; la riga
sotto, se c'è, dice in quale metodo sta l'accesso. Di norma si sposta il lavoro
fuori dal thread JavaFX (`FileQueue`, `FileTurns`, `WriteBehind`). Se non si
corregge in quella pull request, la riga va nell'elenco senza `nuovo`, con il
numero della issue che lo corregge:

```
<operazione>[,<operazione>...] <classe#metodo> #<issue>
```

Le operazioni dello stesso punto stanno su una riga sola, separate da virgole e
senza spazi. Chi corregge un punto toglie la sua riga; un test (`FileRuleTest`)
fallisce se una riga nomina un metodo che non c'è più. In locale la regola si
spegne con `-PfileRule=off`.

Un modo di `uiSmoke` in cui la regola deve valere va aggiunto a `CI_MODES` in
`FileRule.java` e all'elenco di `uiSmoke` in `app-desktop/build.gradle.kts`: che
i due elenchi coincidano lo controlla `scripts/test_regola_file.py`.

## Licenza dei contributi

Il progetto è sotto la [Apache License 2.0](LICENSE). Una modifica che mandi
perché sia inclusa è sotto la stessa licenza (sezione 5), senza un accordo a
parte. Manda solo codice tuo, o che hai il diritto di dare con questa licenza:
se viene da altrove, dillo nella pull request con la fonte e la sua licenza.
