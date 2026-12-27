# Glossario delle traduzioni

I termini di database che l'interfaccia usa, con la parola scelta in
ogni lingua. Serve a chi rivede le traduzioni: una parola si cambia qui
e in tutte le chiavi indicate, non in una sola finestra.

`GlossarioTest` legge questa pagina e controlla che ogni chiave elencata abbia,
in ogni lingua, proprio la parola della tabella. Se una traduzione cambia, il
test dice quale chiave non torna più.

Le traduzioni in spagnolo, francese, tedesco e portoghese le ha scritte un
modello. Finché un revisore madrelingua non le conferma, questa tabella dice
che cosa c'è oggi, non che è giusto. Lo stato delle revisioni è in fondo.

## Regole

- Una parola per concetto: la stessa voce non cambia nome da una finestra
  all'altra (in inglese, per esempio, «Run» e non a volte «Execute»).
- I termini di SQL che hanno un nome proprio (`COMMIT`, `ROLLBACK`, trigger)
  restano come sono, se la lingua non ne ha uno d'uso comune.
- Singolare e plurale sono righe diverse: un'etichetta di colonna è
  singolare, una cartella del navigator è plurale.

## Database

| Concetto | Chiavi | it | en | es | fr | de | pt |
| --- | --- | --- | --- | --- | --- | --- | --- |
| tabella | `kind.table`, `features.search.col.table`, `objects.refTable`, `tools.search.table` | Tabella | Table | Tabla | Table | Tabelle | Tabela |
| tabelle | `features.search.tables`, `tools.tables`, `nav.folder.tables` | Tabelle | Tables | Tablas | Tables | Tabellen | Tabelas |
| vista | `kind.view` | Vista | View | Vista | Vue | Ansicht | Visão |
| viste | `features.search.views`, `nav.folder.views` | Viste | Views | Vistas | Vues | Ansichten | Visões |
| colonna | `kind.column`, `object.column`, `widgets.record.column` | Colonna | Column | Columna | Colonne | Spalte | Coluna |
| colonne | `object.columns`, `features.designer.tab.columns`, `features.search.columns`, `nav.folder.columns`, `features.designer.col.columns` | Colonne | Columns | Columnas | Colonnes | Spalten | Colunas |
| indice | `kind.index` | Indice | Index | Índice | Index | Index | Índice |
| indici | `object.indexes`, `features.designer.tab.indexes`, `nav.folder.indexes` | Indici | Indexes | Índices | Index | Indizes | Índices |
| chiave primaria | `object.primaryKey`, `nav.folder.primaryKey` | Chiave primaria | Primary key | Clave primaria | Clé primaire | Primärschlüssel | Chave primária |
| chiavi esterne | `object.foreignKeys`, `features.designer.tab.foreignKeys`, `nav.folder.foreignKeys` | Chiavi esterne | Foreign keys | Claves externas | Clés étrangères | Fremdschlüssel | Chaves estrangeiras |
| schema | `kind.schema`, `features.search.col.schema`, `sqleditor.schema.prompt`, `tools.container` | Schema | Schema | Esquema | Schéma | Schema | Esquema |
| catalogo | `kind.catalog` | Catalogo | Catalog | Catálogo | Catalogue | Katalog | Catálogo |
| trigger | `kind.trigger` | Trigger | Trigger | Trigger | Déclencheur | Trigger | Trigger |
| trigger (plurale) | `objects.triggers` | Trigger | Triggers | Triggers | Déclencheurs | Trigger | Triggers |
| sequenze | `nav.folder.sequences` | Sequenze | Sequences | Secuencias | Séquences | Sequenzen | Sequências |
| connessione | `tool.connection`, `conn.title`, `history.connection`, `features.log.col.connection`, `pending.connection`, `features.search.col.connection` | Connessione | Connection | Conexión | Connexion | Verbindung | Conexão |
| esegui | `params.run`, `editor.runButton`, `sqleditor.menu.run`, `objects.run`, `tools.tasks.run`, `tools.script.run` | Esegui | Run | Ejecutar | Exécuter | Ausführen | Executar |
| risultati | `editor.results`, `prefs.tabResults` | Risultati | Results | Resultados | Résultats | Ergebnisse | Resultados |
| righe | `features.log.col.rows`, `objects.statRows` | Righe | Rows | Filas | Lignes | Zeilen | Linhas |
| valore | `widgets.record.value`, `results.valuePanel`, `grid.colors.value` | Valore | Value | Valor | Valeur | Wert | Valor |
| piano di esecuzione | `editor.explain` | Piano di esecuzione | Execution plan | Plan de ejecución | Plan d'exécution | Ausführungsplan | Plano de execução |
| sola lettura | `conn.readOnly` | Sola lettura | Read-only | Solo lectura | Lecture seule | Schreibgeschützt | Somente leitura |
| cronologia | `tool.history` | Cronologia | History | Historial | Historique | Verlauf | Histórico |
| segnalibri | `navigator.bookmarks` | Segnalibri | Bookmarks | Marcadores | Signets | Lesezeichen | Favoritos |
| esporta | `results.exportMenu`, `tools.export.run` | Esporta | Export | Exportar | Exporter | Exportieren | Exportar |
| importa | `import.run` | Importa | Import | Importar | Importer | Importieren | Importar |
| ripristina | `tools.restore.run` | Ripristina | Restore | Restaurar | Restaurer | Wiederherstellen | Restaurar |
| commit della transazione | `menu.commit` | Commit | Commit | Commit | Commit | Commit | Commit |
| rollback | `menu.rollback` | Rollback | Rollback | Rollback | Rollback | Rollback | Rollback |
| procedure e funzioni | `features.search.routines`, `nav.folder.procedures`, `doc.routines` | Procedure e funzioni | Procedures and functions | Procedimientos y funciones | Procédures et fonctions | Prozeduren und Funktionen | Procedimentos e funções |
| transazione | `pending.state`, `tools.locks.column.transazione` | Transazione | Transaction | Transacción | Transaction | Transaktion | Transação |
| cartella | `conn.folder`, `kind.folder` | Cartella | Folder | Carpeta | Dossier | Ordner | Pasta |
| ambiente | `conn.environment`, `pending.environment` | Ambiente | Environment | Entorno | Environnement | Umgebung | Ambiente |

## Revisioni

| Lingua | Revisore | Stato |
| --- | --- | --- |
| it | — | Lingua di partenza |
| en | — | Da rivedere |
| es | — | Da rivedere |
| fr | — | Da rivedere |
| de | — | Da rivedere |
| pt | — | Da rivedere |

Per ogni lingua, la prova `./gradlew :app-desktop:uiSmoke
-PsmokeArgs="lingue <codice>"` apre le finestre principali in quella lingua, ne
salva una fotografia e segnala i testi tagliati (BUILD.md).
