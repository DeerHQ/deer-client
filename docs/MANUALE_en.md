<a id="manuale-di-deer-client"></a>

# Deer Client manual

This guide is for people who use Deer Client. It explains how to do each
thing, one step at a time. The names of menus, buttons and fields are those
of the English interface. A path such as **Tools › Backup…** is a
menu item. Shortcuts are given for macOS first, then for Windows and Linux.

The examples use the `negozio` sample database, with the `clienti` and
`ordini` tables: [negozio.sql](negozio.sql) creates it.

<a id="indice"></a>

## Contents

1. [First start](#1-primo-avvio)
2. [Connections](#2-connessioni)
3. [Navigator and objects](#3-navigator-e-oggetti)
4. [SQL editor](#4-editor-sql)
5. [Results and data](#5-risultati-e-dati)
6. [Transactions](#6-transazioni)
7. [Tools](#7-strumenti)
8. [AI assistant](#8-assistente-ai)
9. [External plugins and updates](#9-plugin-esterni-e-aggiornamenti)
10. [Security and privacy](#10-sicurezza-e-privacy)
11. [Shortcuts](#11-scorciatoie)
12. [Common problems](#12-problemi-comuni)

<a id="1-primo-avvio"></a>

## 1. First start

<a id="installare"></a>

### Installing

The packages include the Java runtime: you don't need to install anything
else. The steps for each system are in [INSTALLATION.md](../INSTALLATION.md).
The packages are not signed yet: on first start the system shows a warning,
and the same page explains how to proceed. The platforms that have actually
been tested are in [PLATFORM-COMPATIBILITY.md](../PLATFORM-COMPATIBILITY.md).

<a id="lintroduzione"></a>

### The introduction

On first start, when there are no connections yet, the introduction opens:
short animated scenes that show the main commands, with the shortcuts in use
on this computer. It moves on by itself: «Pause» stops it, «Next» and «Back»
browse it, «Skip» or `Esc` close it. If the system asks for less motion, or
with a screen reader on, the scenes are still and you move on by hand. The
data shown is made up: no database is touched. To open it again, use
**Help › Animated introduction**.

In **Preferences** you can also choose the interface scale (100 to 200%, no restart), high contrast on top of the light or dark theme, and reduced motion, which follows the system by default. Editor and grid zoom stay separate.

<a id="la-finestra"></a>

### The window

![The window with the navigator, the editor and the results](assets/editor-light.png)

- **The menus**: File, Edit, Navigate, SQL Editor, Favorites, Database, Tools,
  Window, Help. The tools are in the **Tools** menu.
- **The toolbar**: «Connection», «SQL editor», open, save, save all,
  «History», pending transactions, «Commands», theme and preferences.
- **The side panel**, with two tabs: «Databases» (the navigator)
  and «Scripts».
- **The tabs in the middle**: SQL editors, object pages, diagrams. Drag them
  to reorder them. When two object
  pages have the same name, the title also says the connection or the schema.
- **The status bar**: it says which credential store is in use and, while a
  connection is opening, shows its name with «Cancel».

The **Window** menu shows or hides «Side panel» (Cmd+B, Ctrl+B), «Toolbar»
and «Status bar». «Reset layout» puts everything back as it was. When it
closes, the client remembers the open tabs, their text and the layout.

To find a command press Cmd+Shift+P (Ctrl+Shift+P), or «Commands»: type part
of the name and press Enter. **Help › Keyboard shortcuts** lists the
shortcuts; **Help › Tips** gives some advice.

<a id="aiuto-in-linea-e-giri-guidati"></a>

### In-app help and guided tours

This manual is also inside the app: **Help › Manual** (F1). You don't need
the network.

- On the left is the table of contents. The «Search the manual» field finds
  the sections that contain all the words you type, ignoring accents and
  case; Enter opens the first result.
- F1, or the «?» button in a dialog or a window, opens the section about
  what you are doing. In the main window the section depends on the panel
  that has the focus: navigator, editor, results. The «?» on
  the status bar does the same.
- «Back» and «Forward» retrace the sections you have read; a link to
  another page of the project opens in the browser.
- The navigator, Scripts and the AI panel each have their
  own «?» at the top.
- In a code block, «Copy» puts the text on the clipboard. In the section
  about a feature that has a guided tour, «Start the guided tour», below the
  title, starts it. If you opened the help from a dialog, the tour you pick
  starts when you close the dialog.
- The manual is in the six languages of the interface. A section that has
  not been translated yet is shown in Italian, and the help says so at the
  top of the page.

**Help › Guided tours** shows, on the real interface, the parts of a large
feature, one step at a time: the first tour, custom dashboards, data
comparison and the query builder. Next, Back, Skip; Esc
exits. The dashboards tour and the comparison tour open their window on the
selected connection.

<a id="tema-e-lingua"></a>

### Theme and language

- **Theme**: choose «Light theme» or «Dark theme» in the **Window › Theme** menu, or
  press the theme button on the toolbar.
- **Language**: open **Edit › Preferences…** (Cmd+, or Ctrl+,). In the
  «General» section choose «System language», «Italiano» or «English». The
  language changes at the next start.
- **Font**: in the «Editor» section of the preferences choose the font and size
  of the editor and of the grid. Empty or 0 means the theme's value.

![The preferences](assets/preferences-light.png)

<a id="dove-stanno-i-dati"></a>

### Where the data lives

Deer Client keeps three folders: configuration, data and logs. The path
depends on the system: the table is in
[ARCHITECTURE.md](../ARCHITECTURE.md#dove-stanno-i-dati). You can read the
folder in use in **Preferences › Advanced**, on the «Configuration» row, and
in **Help › About Deer Client**. Passwords are not kept there: see
[Passwords](#password-e-archivio-del-sistema).

<a id="modalità-portatile"></a>

### Portable mode

In portable mode the configuration, the history and the logs live in a
single folder next to the application.

1. Download the portable zip and extract it.
2. Start the application from there: the `deer-client-portable` folder is
   next to it.

You can also turn it on with the `DEER_CLIENT_HOME` environment variable,
which names the folder to use. The preferences then show «portable mode».

If you move or copy the folder, the connections to database files inside it,
such as «Sample — shop», open the files of the new folder. Files chosen
outside the folder stay where they are.

Limit: passwords stay in the system store, not in the folder. On another
computer the client asks for them again.

<a id="2-connessioni"></a>

## 2. Connections

<a id="creare-una-connessione"></a>

### Creating a connection

1. Choose **File › New connection…** (Cmd+Shift+N, Ctrl+Shift+N), or the
   «Connection» button.
2. In the «Main» tab choose the type in the «Database» field and enter a
   «Name», for example `negozio`.
3. Fill in the database fields, which change with the type.
4. Enter «User» and «Password».
5. Press «Test connection»: you see ✓ with the server version, or ✗ with
   the error.
6. Confirm. The connection appears in the navigator: a double-click opens it.
   The row shows the engine's short name, the name, the environment and the
   host or the file; if the panel is narrow, the host is shortened with an
   ellipsis and the name stays whole.

| Database | Fields |
| --- | --- |
| File-based, such as SQLite | «File», which you choose with «Browse…». No user or password. |
| PostgreSQL, MySQL, MariaDB, SQL Server | «Host», «Port», «Database». |
| Oracle | «Host», «Port», «Service name / SID». Tick «Use SID instead of service name» if you enter a SID. |
| Generic JDBC | You write the URL by hand: see [below](#jdbc-generico). |

Under «Advanced» you find «JDBC URL» and «JDBC properties». An empty URL is
built from the fields; you need it for special cases, such as Oracle TNS and
wallets. The properties go one per line, `key=value`.

In the navigator, a right-click on a connection offers «Edit…»,
«Duplicate…» and «Delete…». Deleting also removes the saved password. The
database is not touched.

Limit: a URL that contains a password is refused. The password goes in its
own field.

<a id="driver-scaricati-col-consenso"></a>

### Drivers downloaded with your consent

The SQLite, PostgreSQL and H2 drivers are included. Those for Oracle, MySQL,
MariaDB, SQL Server and DuckDB are not: in the list they are marked «driver
to download». The first time you test or open such a connection:

1. The client shows the driver's Maven Central coordinates, license and
   size, and asks whether to download it.
2. If you accept, it downloads it and checks it with SHA-256 before use.
3. If you refuse, the connection does not open.

To manage the drivers open **Tools › Driver manager…**, or
«Manage downloaded drivers…» in the «Driver» tab of the connection. The
list shows version, license, status and file. «Delete» removes the file: the
connections that use it will download it again. «Download again» fetches it
again, with the same request for consent. The previous file stays until the
new copy has been downloaded and verified: if the download fails, the driver
keeps working. The included drivers are not
listed here.

Limit: Oracle, MySQL, MariaDB and SQL Server have not yet been tested
against a real server. The status of each database is in
[PLATFORM-COMPATIBILITY.md](../PLATFORM-COMPATIBILITY.md).

<a id="jdbc-generico"></a>

### Generic JDBC

For a database that Deer Client does not know, you can use its JDBC driver.

1. In the «Database» field choose «Generic JDBC».
2. In the «Driver» tab press «Add JAR» and choose the driver files.
3. Enter the «Driver class», for example `com.example.jdbc.Driver`.
4. In the «Main» tab open «Advanced» and enter the «JDBC URL».

You need all three: at least one JAR, the class and the URL. A driver added
this way runs code on your computer: use only files you trust.

<a id="ambienti-dev-test-uat-prod"></a>

### Environments: DEV, TEST, UAT, PROD

Every connection has an «Environment», with a color. You see it on the
connection's dot in the navigator and on the label in the editor bar.

| Environment | Protected | What changes |
| --- | --- | --- |
| DEV, TEST | no | Nothing. |
| UAT, PROD | yes | Every statement that changes something asks for confirmation. |

In protected environments the confirmation applies wherever you change
something: the editor, saving a grid, an import, a table copy.

In every environment, DEV included, statements that can delete ask for
confirmation: `DROP`, `TRUNCATE`, `ALTER … DROP`, and `DELETE` or `UPDATE`
without `WHERE`.

Before an `UPDATE`, `DELETE` or `MERGE` the editor asks the database plan how
many rows it will affect, without running the statement. If there are more
than **Preferences › Execution › Warn above affected rows** (10,000 unless you
change it; 0 turns the warning off), it asks for confirmation and shows the
estimate. PostgreSQL, MySQL, MariaDB and SQL Server give the estimate; if it
does not arrive within 2 seconds, the editor asks anyway.

<a id="sola-lettura"></a>

### Read-only

Tick «Read-only» in the «Main» tab. The client refuses every statement that
changes something, before sending it to the database. In addition:
- the windows that create, rename or drop objects show the SQL but do not
  run it: you can open it in the editor;
- results cannot be edited;
- a plan with `ANALYZE` for a statement that changes something is refused.

<a id="solo-lettura-per-tutte-le-connessioni"></a>

### «Read-only» for all connections

When you are sharing your screen or learning, turn on **Read-only** with
the padlock on the status bar, or from **Database › Read-only**, or from the
command palette. It applies to all connections at once, including those
already open, and stays on at the next start until you turn it off. When it
is on, the button has the amber colour of UAT.

With the switch on, no action that writes reaches a database:
- the editor statements that make changes (including `SELECT … INTO` and
  `EXPLAIN ANALYZE` of a change), scripts from a file and the trial run
  without saving; to be safe, also whatever the client does not recognize
  as a read, such as `SET` or a procedural block;
- editing cells, adding and deleting rows, and saving the grid;
- creating, editing, renaming and dropping objects, the table designer and
  saving the source of views and procedures;
- import, table copy, data transfer, pasted tables, test data, copies into
  the federated database and restore;
- the administration actions and cancelling or terminating a server
  session;
- scheduled tasks and the command line, which read the same switch from
  the configuration folder.

Reads carry on: queries, exports, plans without `ANALYZE`, the AI assistant
(its tools only read) and the MCP server, which accepts only reads anyway.
Every action that is stopped shows a notice saying what did not run, why,
and where to turn the switch off; the notice stays in the notification
center. Commit and rollback remain possible, so the changes made before you
turned it on are not left hanging.

**With presentation mode.** If **Database › Read-only together with
presentation mode** is ticked (it is at the start), turning on presentation
mode also turns on «Read-only»; turning it off turns it off again, unless
you had turned it on yourself.

The check is in the client: a function with side effects called from a
`SELECT` cannot be recognized from the text. For a guarantee on the server
too, use the connection's read-only setting or a user without write
permissions.

<a id="password-e-archivio-del-sistema"></a>

### Passwords and the system store

Passwords are never written to disk in clear text. They live in the system
credential store: Keychain on macOS, Secret Service on Linux, Credential
Manager on Windows.

To save the password, enter it in the «Main» tab and tick «Save password in
the system credential store». Without the tick, the client asks for it the
first time the connection opens and keeps it in memory until it closes.

Limit: on Linux you need `secret-tool`. Without it, passwords stay in memory
only and the client asks for them at every start
([INSTALLATION.md](../INSTALLATION.md)).

<a id="accesso-con-lidentità-aziendale"></a>

### Signing in with your company identity

In the “Sign-in” tab of the connection choose how to get in. PostgreSQL, SQL Server, Snowflake and Trino also accept a token; the other engines only user and password. No token type has been tried against a real identity service yet: it is not considered supported.

- “Company identity in the browser”: the system browser opens and handles the second factor too. The app never sees the password.
- “Machine identity”: the token comes from the machine's metadata service, with no secrets.
- On an AWS machine, “Machine identity” with address `http://169.254.169.254/latest/meta-data/iam/security-credentials/` and the region as scope signs the managed database token (PostgreSQL, MySQL). It has not been tried on a real service.
- “Application service”: application ID and secret, kept in the system store.
- An application service can use a certificate instead of the secret («Certificate…»: unencrypted RSA key and certificate in PEM, kept in the credential store). Tokens are also accepted by MySQL, Oracle and ClickHouse, over an encrypted connection, and are passed to the native backup tools. No sign-in type is declared supported yet: a server test is missing.

The token is renewed when a new connection is needed; a running query is not interrupted. The account in use is shown in the status bar. “Switch user” and “Sign out” close the open connections first. From the command line, a sign-in that needs the browser ends at once with an error.

<a id="tunnel-ssh-proxy-e-ssl"></a>

### SSH tunnel, proxy and SSL

![The SSH tab of the connection](assets/connection-ssh-light.png)

For an SSH tunnel:

1. In the «SSH» tab tick «Connect through an SSH tunnel».
2. Enter the «Host», «Port» and «User» of the SSH server.
3. Choose the «Authentication»: «Password», «Private key» (with the file
   and, if needed, the «Key passphrase») or «SSH agent».
4. To avoid retyping the secret, tick «Save the SSH secret in the system
   keychain». Otherwise the client asks for it every time it opens.

Good to know:
- the host and port in the «Main» tab are those seen from the SSH server;
- the SSH server's fingerprint is accepted the first time and checked on
  later connections;
- the SSH agent requires the `SSH_AUTH_SOCK` variable;
- a file-based database does not go through an SSH tunnel or a proxy.

For a proxy open the «Proxy» tab and tick «Connect through a proxy». Next to
«Proxy» choose «SOCKS 5» or «HTTP CONNECT», then enter the address and the
«Port». «User» and «Password» are only needed if the proxy asks for them. To
avoid retyping the password, tick «Save the proxy password in the system
keychain». With an SSH tunnel, the proxy is used to reach the first SSH
server: the first of the «Jump hosts», if there are any, otherwise the tunnel's
server.

To use the same tunnel and the same proxy in several connections, press
«Manage…» in the «SSH» tab and create a profile, then choose it in «Network
profile»: it replaces the connection's own SSH and proxy.

For SSL open the «SSL» tab, choose the «Mode» and, if needed, «CA
certificate», «Client certificate» and «Client key». Limit: the settings
become driver properties, and each database accepts files in its own
formats. For MySQL and SQL Server, certificates and keys go in a keystore.

The «Startup» tab has the other options: «Startup queries», default catalog
and schema, «Keep-alive», «Reconnect automatically if the connection drops».

<a id="durata-massima-delle-istruzioni"></a>

### Maximum statement duration

A statement that takes too long can be stopped automatically. Set the limit, in
seconds:
- per environment, **Preferences › Advanced**, «Maximum statement duration
  (seconds)». 0 for no limit;
- for a single connection, «Startup» tab, «Maximum statement duration». 0 uses
  the environment value, -1 removes the limit.

Time is counted up to the first page of rows. When it runs out, the message says
whether the transaction is still open, and the editor asks whether to run the
statement again without a limit, just that once. COMMIT and ROLLBACK are never
stopped. Imports and exports do not have this limit. If the administrator sets
one, it cannot be exceeded.

<a id="tempo-dapertura-e-annullare-unapertura"></a>

### Connect timeout and cancelling a connection attempt

The client waits for the server to answer for a maximum time: 20 seconds by
default. To change it:
- for all connections, **Preferences › Advanced**, «Connect timeout
  (seconds)»;
- for a single one, «Startup» tab, «Connect timeout». 0 uses the value from
  the preferences.

To cancel a connection that is opening:
- press «Cancel» in the status bar;
- or select the connection in the navigator and press Esc;
- or right-click the connection, «Cancel connection».

Cancelling also closes whatever was half open, such as the SSH tunnel. The
connection stays ready for another try.

If a startup query is running on the server, the client first asks to cancel
it, and waits for it for at most 5 seconds. The same happens when the opening
time runs out, also when the connection reopens by itself or opens another one
for the metadata. Startup queries that only change rows (`INSERT`, `UPDATE`,
`DELETE`, `MERGE`, one per line) run in a transaction, committed only if the
opening succeeds: this applies to PostgreSQL, CockroachDB, MySQL, MariaDB,
SQL Server, Oracle, SQLite, H2 and DuckDB, not to a read-only connection.
Statements such as `SET` can come before them. With other statements in the
list, or if the server does not allow those changes in a transaction, each one
runs as written. When the client cannot know whether the data changed, it says
so: **check the database before trying again**. In that case the opening stays
in the status bar until the query has stopped, and the keep-alive does not
reopen the connection by itself: the statement you run after the warning does.

<a id="una-connessione-per-editor"></a>

### One connection per editor

By default the editors of a connection share the same session, and so the
same transaction. The navigator uses a connection of its own: it does not
wait for a long query.

To give each editor its own connection, with its own transaction:
- for one connection, «Startup» tab, «Editor connections», «One per editor,
  with its own transaction»;
- for all those that do not choose for themselves, **Preferences ›
  Advanced**, «One connection per SQL editor».

Good to know:
- each editor costs one more connection on the server, and one more tunnel;
- two editors can block each other, like two different clients;
- closing the tab closes its connection; if it has uncommitted changes the
  client asks what to do with them.

The reasons are in [ADR 0007](adr/0007-una-connessione-per-profilo.md).

<a id="cartelle-importazione-ed-esportazione"></a>

### Folders, import and export

**Connection table** (next to import and export) sorts and filters connections, shows duplicates and never used ones, changes environment, folder and read-only for many at once with preview and undo, and tests them four at a time without asking for passwords or retrying. From the table you can also change server, port, database, user and auto-commit in bulk, delete the chosen profiles (with confirmation), see the version and result of the last test and choose the connections to open at start: those that would ask for a password or use tunnels and commands wait for you. From the table you can also change server, port, database, user and auto-commit in bulk, delete the chosen profiles (with confirmation), see the version and result of the last test and choose the connections to open at start: those that would ask for a password or use tunnels and commands wait for you.

You can also bring templates from `.snippet` files and connections from `connections.json` (Oracle) and `.regsrvr` (SQL Server), always without passwords; the shortcuts window has "Ready-made schemes", which shows conflicts before applying and lets you go back while the app stays open. "Tools → Bring your habits with you…", also offered at first start, gathers the steps: connections, templates, favorite queries (one `.sql` file per favorite) and shortcuts; before importing you choose item by item, existing ones are replaced only if you tick them, and the report lists the skipped items.

Enter a name in the connection's «Folder» field: the navigator groups
connections by folder. A right-click on a folder offers «New connection in
this folder…».

- **File › Connections › Export connections…** writes a JSON file, without passwords.
- **File › Connections › Import connections…** reads it. It never overwrites: a
  connection that already exists arrives as a copy. The passwords are asked
  for the first time each one connects.

<a id="lo-stesso-profilo-su-più-computer"></a>

### The same profile on several computers

**File › Profile and sync…** carries connections, preferences, shortcuts,
the toolbar, snippets, favorite queries, dashboards, workspaces and virtual
keys from one computer to another. Not the passwords: they stay in the
system store of each computer. The window size, the recent files and the
local paths also stay on each computer.

- **Export** writes a file. With «Encrypt with a passphrase» the file opens
  only with that passphrase (at least 8 characters): if you forget it, the
  file can no longer be read.
- **Import** reads a file and shows, per category, how many items are new,
  changed or the same, and the list of what changes. Choose the categories
  and press «Import». It never removes anything. A connection with
  commands, a hand-written URL, startup queries or driver properties
  arrives without those fields, unless you tick «Keep those fields too». At
  the end the window lists the connections that will ask for the password.
- **Sync folder**: choose a folder that Git, Syncthing or a network share
  keeps aligned between your computers, give this computer a name and press
  «Save and sync». Each computer writes only its own file
  (`deer-client-<id>.json`) and reads those of the others. What changed
  elsewhere arrives; if an item changed on both sides the most recent
  change wins and the other version stays in the list of conflicts, with
  «Keep this computer's version» and «Take the other version». An item
  removed on another computer does not disappear here: it appears in the
  list and you remove it yourself. With «Encrypt the folder's files» the
  passphrase stays in the system store; with «Sync at startup and every 5
  minutes» it syncs by itself and warns you of new conflicts. Language and
  theme taken from another computer apply from the next start.

The choices are in [ADR 0021](adr/0021-profilo-e-cartella-sincronizzata.md).

<a id="mongodb-e-redis"></a>

### MongoDB and Redis

**File › Connections › New NoSQL connection…** creates a connection to MongoDB or to
Redis. You fill in host, port, database (for Redis the number, usually 0),
user and password, or an address `mongodb://`, `mongodb+srv://`, `redis://`
or `rediss://` **without a password**: the password goes in its own field
and ends up in the system store. The driver properties (for example
`authSource=admin`) go one per line; a property named like a secret is
refused. «Encryption» chooses the TLS: without verification, with the
certificate verified by a CA (PEM file) or with the server name too; the
client certificate and key are PEM files, the key in PKCS#8 without a
password.
The suggested port is the one of the chosen engine (27017 for MongoDB, 6379
for Redis): it follows the engine unless you typed it yourself.

The connection appears in the navigator with the others; a double-click
opens the workspace.

- **MongoDB:** on the left, databases and collections with the number of
  documents. The Documents page shows the grid (one top-level field per
  column, nested documents as JSON) and the tree of the selected document;
  above are filter, projection, sort and limit (100 by default; editor
  commands without a limit stop at 1000 documents). The Commands page runs
  `db.<collezione>.find(…)`, `aggregate([…])`, `countDocuments(…)`, writes
  and indexes. The Indexes page lists them, creates them and drops them
  (not `_id_`). Import and export read and write JSON: an array, or one
  document per line (`.jsonl`, `.ndjson`). If the grid stopped at the limit,
  the export asks whether to write all the documents matching the filter or
  only those within the limit.
- **Redis:** the key pattern (`utente:*`) is searched with `SCAN`, in pages
  of about 500 keys; «Continue» asks for the rest, and above you see how
  many there are in the database. A key opens in the editor for its type
  (string, hash, list, set, sorted set, stream), with expiry, renaming
  (which never overwrites) and deletion. The Console runs one command at a
  time; commands that block or change the connection (`SUBSCRIBE`, `MULTI`,
  `AUTH`…) cannot be run from here.

Every write is first shown with the command that will be run, and you
confirm it. `FLUSHALL`, `FLUSHDB`, `CONFIG`, `SHUTDOWN` and the like ask
for a second confirmation in which you retype the name of the command. With
the read-only setting of the profile or of the policy, writes do not run.

Limits today: SSH tunnels and proxies do not apply to these connections;
signed external plugins cannot add non-SQL engines; with Redis without a
user the password must be saved in the profile (it is not asked for); `SET`
keeps the expiry with `KEEPTTL`, which requires Redis 6 or later.

The SQL features (editor, comparisons, export and copy, dashboards, tools,
assistant, command line) do not list these connections. If the
connection in use, in the navigator or in the tab in front, is NoSQL and you choose an SQL feature from
the menu, a message explains that the feature applies only to SQL
databases.

<a id="3-navigator-e-oggetti"></a>

## 3. Navigator and objects

<a id="sfogliare-e-filtrare"></a>

### Browsing and filtering

1. Open the «Databases» tab and double-click a connection.
2. Open the schemas, then the folders: «Tables», «Views», «Procedures and
   functions» and, where the database has them, «Materialized views»,
   «Sequences», «Triggers», «Synonyms», «Packages».
3. Under a table you find «Columns», «Primary key», «Foreign keys» and
   «Indexes».

The content is read when you open a node; «Refresh» reads it again. A
double-click on a table or a view opens its data. To see system objects tick
**Window › Show system objects**. F5 too reads again the node selected in the
navigator.

What has been read stays in memory, shared by the navigator, completion and
search, and is read again from the database after 10 minutes, so changes
made by other clients show up too. To change the time choose **Preferences ›
Advanced**, «Metadata kept in memory (minutes)», from 0 to 1440; 0 means it
never expires by itself. The choice applies at once, also to what is already
in memory. «Refresh» and DDL run from Deer Client read again anyway.

There are two filters:
- the «Filter connections» field, at the top, narrows the list by
  connection or folder name;
- «Filter schemas and tables…», from a right-click on the connection, hides
  schemas and tables. Fill in «Include schemas», «Exclude schemas», «Include
  tables», «Exclude tables».

In the patterns `*` matches any text and `?` one character. Separate several
patterns with commas, for example `vendite*, hr`. Case does not matter. An
empty «Include» shows everything; «Exclude» always wins. A filtered
connection has the «filter» label.

Other aids: «Add to bookmarks» puts an object at the top of the navigator;
the «Link with editor» button shows the object of the active tab in the
tree.

With several tables selected (Cmd+click, Ctrl+click), «Generate SQL › SELECT with
JOIN» joins them along their foreign keys. Two keys from the same table to the
same table are two roles: the referenced table appears twice, with two aliases.
The other keys left unused and the groups of tables not linked to each other
(`CROSS JOIN`) are pointed out by a comment.

Where the server has several databases with their schemas, the databases are listed under the connection, and the objects of each one are read only when you open it. A database that cannot be opened stays in the list with the reason: offline, restoring, unavailable, no access permission. System databases are shown with **Window › Show system objects**. In «Filter schemas and tables…» you choose which databases to show, or only the profile one.

Each editor tab shows its database in a list: your choice, or a successful `USE`, applies to that tab only. With an open transaction the change asks for confirmation and does not close it. Completion, hover descriptions and opening follow the tab's database and three-part names. For an object of another database the tree does not offer to create, change the structure, rename or drop, and the source cannot be edited.

<a id="le-pagine-di-un-oggetto"></a>

### The pages of an object Where the server does not allow changing database on the same connection, as with some managed services, the app opens one connection per database: with an open transaction it does not move to another one, and says so.

Right-click an object, then «Open», «Open data» or «Show DDL». A tab opens
with the pages at the bottom. For a table:

| Page | What it shows |
| --- | --- |
| «Properties» | Columns, types, defaults, comments. |
| «Keys», «Indexes» | Primary key, foreign keys, indexes. |
| «References» | The tables that point to this one. |
| «Triggers» | The table's triggers. |
| «Dependencies» | What it uses and what uses it. |
| «Privileges» | The privileges described by the driver. |
| «Statistics» | Rows and space used. |
| «Diagram» | The table and its neighbors. |
| «DDL» | The statement that creates it, with «Copy» and «Open in SQL editor». |
| «Data» | The rows: see [Results and data](#5-risultati-e-dati). |

![The References page of the clienti table](assets/references-light.png)

A view has «Properties», «Dependencies», «Privileges», «Statistics»,
«Source» and «Data». Procedures and functions have «Source» and
«Dependencies». The source can be edited: change the text, press «Save»,
read the preview and press «Run».

**Compilation errors.** Oracle saves a procedure, package, trigger or view even when
it has errors. In that case the «Source» page says the object is not valid and lists
the errors below the text: a click takes you to the line.

On Oracle the navigator marks invalid objects. “Invalid objects…” on the schema lists them with the reason and recompiles them in dependency order, showing the SQL first; after a DDL a notice names the objects that broke. In the editor output, clicking a compile error jumps to its line.

In the source of procedures, functions, triggers and packages, the code outline is on the left.

- The tree lists routines, variables, cursors and blocks; search by name, and a click or Enter goes to the line.
- F12 or Ctrl/Cmd+click goes to the declaration, resting the mouse on a name describes it, Ctrl+Space completes the names in the code, and the signature of the call you are typing appears below the text.
- With Oracle the specification and the body of a package are in two tabs: F4 switches between them and "Save" applies to the open one. "Compile…" chooses optimization, debug, warnings, PL/Scope and native compilation.
- If the object has changed on the server, the two texts are compared before saving. From the "Create" menu of the navigator you start from a template or from an existing object, with a preview of the code. With the connection open, completion, signature and descriptions also know the routines, package members, synonyms and types on the server (after `EXEC` the parameters are offered), and hovering over a column shows its type and table. In the “New…” window “Save as template” keeps your code in place of the built-in template.
- With Oracle, “Refactor” renames variables, parameters, cursors and inner routines within their block, extracts the selection into a local procedure or function, removes unused variables and adds or removes trace output. Every change is previewed and only edits the text: “Save” writes it.

On Oracle, the size of tables in another schema requires read access to
`DBA_SEGMENTS`.

On PostgreSQL with the pldebugger extension, «Debug» on the «Source» page runs a PL/pgSQL function or procedure step by step. F9 or a click in the margin sets a breakpoint, F5 starts and continues, F10 steps over, F11 steps into, Shift+F11 steps out, Shift+F5 stops. At the end the transaction is rolled back unless you choose otherwise. If a component or permission is missing, you get the command to hand to the server administrator. On PROD debugging is off unless the policy allows it. Conditional breakpoints are not available. The “Run…” form also has “Debug”, which starts from the values written in the form.

While paused, the pointer on a name, or F2 at the cursor, shows its value; records and arrays open field by field, and values changed since the last pause are highlighted and marked with a dot. F8 adds the name at the cursor to the watch expressions, which are still there when you reopen the same object: you can watch variables, fields and elements, not SQL expressions. Ctrl+F10 runs to the cursor line. A trigger is debugged from its page or from its function page, with a test INSERT, UPDATE or DELETE that is always rolled back.

With Oracle, debugging uses `DBMS_DEBUG` and also covers package subprograms (F9 in the body tab) and triggers. You need the `DEBUG CONNECT SESSION` privilege and, on other schemas, `DEBUG` on the object. If the routine is not compiled for debug, the app shows the recompilations and runs only the ones you select; on closing it lists the objects still compiled for debug and offers to restore them. You see variables, parameters, record fields and elements of integer-indexed collections. “Attach to an external session…” shows the code the other application runs to give consent: without it nothing is attached, and if you close the app that session resumes within 30 seconds.

Limit: not every database describes triggers, dependencies or privileges.
In that case the page says so.
With MariaDB, dependencies are derived from the text of the views: without the
`SHOW VIEW` privilege on a view, its links do not appear.

<a id="creare-modificare-ed-eliminare-oggetti"></a>

### Creating, changing and dropping objects

Every operation shows the SQL before running it, in a window with the «SQL
preview» and the «Run» and «Open in SQL editor» buttons.
The preview counts as the confirmation: «Run» asks for another one only for
what deletes and in protected environments. If there is an error the window
stays open with what you typed, and the message says whether some of the
statements have already run. If it succeeds it closes, and the outcome
appears in a notice. While it works, «Cancel» stops it and «Continue in
background» hides the window, which comes back only if there is an error.

- **Creating**: right-click a connection or a schema, «Create», then
  «Create schema…», «Create view…» or «Create sequence…». On a table there
  is «Create index…».
- **Renaming, truncating, dropping**: right-click the object, «Rename…»,
  «Truncate…» or «Drop…». When dropping you can tick «Also drop dependent
  objects (CASCADE)». This also works for several selected objects.
  A table's column is dropped without CASCADE; a view's columns cannot be
  dropped. After the change the tree stays open where it was.
- **Tables**: «New table…» on a schema, or «Edit structure…» on a table. In
  the «Columns», «Indexes» and «Foreign keys» tabs you define the table; the
  «SQL» tab shows the script in the database's dialect. Press «Apply» and
  confirm. After «Apply» the tab goes on with the table as it is now, even
  if it is new or has another name, and the script starts empty again. If a
  script stops halfway, only what is missing remains to be applied.

Dropping cannot be undone. Truncating deletes all the rows and, on many
databases, cannot be undone.

Limits:
- the statements that change a structure run one at a time. If one fails,
  the previous ones have already run: the message says which one;
- the order of existing columns does not change;
- where a database cannot make a change, the script carries a comment that
  says so.

A linked server expands into catalogs, tables and views; the DDL of an Oracle directory lists its files where the server allows it, and says so when it cannot. If a folder cannot be read, the message names the permission usually required.

<a id="eseguire-procedure-e-funzioni"></a>

### Running procedures and functions

In the navigator, **Run…** on a procedure, function or package (PostgreSQL, Oracle, SQL Server, MySQL and MariaDB) opens a form with the parameters. For each one you choose a value, NULL, empty text or the default. The call is shown before it runs and can be opened in the editor. “Try without saving” rolls everything back, except a COMMIT inside the routine. Output values, cursors and messages are shown together. Last values and test cases are remembered; values marked “Secret” are not saved.

More actions on objects, always with the command shown first:

- **Sequences**: minimum, maximum, cache and cycle on creation; “Alter sequence…” and “Realign to a column…”, which restarts it after the highest value of the column.
- **Synonyms** (Oracle and SQL Server): “Create synonym…” on one or more objects; on Oracle also public.
- **Oracle**: folders for types, logs and refresh groups, and under the connection directories and public synonyms. From the menu you can create database links, directories and materialized views, test a database link, refresh a materialized view now and drop a table with PURGE, which skips the recycle bin.
- **SQL Server**: types, database triggers, partition functions and schemes, linked servers (create, map a login, test, drop); assemblies, keys and certificates are read-only.
- The password of a database link or linked server is typed in the form and does not appear in the preview.
- **Column list…** on a folder: sorting, multiple selection, properties, choosable columns (status, change date, rows where the database provides them) and filters by name, schema and date, which can be saved under a name.

<a id="vincoli-e-trigger"></a>

### Constraints and triggers

On Oracle, SQL Server and PostgreSQL a table tab has the “Constraints” page: it lists keys, CHECKs, foreign keys and triggers, and says whether each one is enabled and validated against existing rows.

- Add a CHECK or a UNIQUE, drop a constraint, enable and disable constraints and triggers, one at a time or all of them.
- Before adding, enabling or validating a constraint the program looks for the rows that violate it and lists them above the statement.
- PostgreSQL does not disable constraints; SQL Server disables only CHECKs and foreign keys.

Every statement is shown first and runs only with “Run”; read-only mode and protected environments apply as elsewhere.

<a id="partizioni-spazio-e-indici"></a>

### Partitions, storage and indexes

On Oracle and SQL Server the menu of folders, tables, partitions and indexes has forms that show the statement before running it.

- New table with tablespace or filegroups, compression, LOBs, temporary or index organized, and partitioned table; computed and identity columns.
- Bitmap, expression, reverse, compressed, invisible and local indexes (Oracle); included columns, filter and filegroup (SQL Server).
- Partitions: split, merge, move, truncate, rename, exchange and sliding window, which loses no rows when run twice. On SQL Server also partition functions and schemes.
- Paid Oracle options, such as partitioning, are used only after ticking the licence box.

A table has "Partitions" and "Space" pages, and the designer a "Storage and partitions" tab with the current values: with no changes it proposes nothing. Options the server lacks are disabled with the reason, before an operation you see the indexes affected and the differences that would prevent an exchange, and indexes can also be partitioned globally.

<a id="ricerca-nel-testo-e-indici-speciali"></a>

### Full-text search and special indexes

With SQL Server, the menu of a database, schema or table has “Full-text search…”: indexes with columns, language, key and change tracking, rows indexed, pending and failed, and the last update. From here you create, edit and drop indexes and catalogs and start a population; every statement is shown first, and a full population can be heavy on the server. If the component is missing or the table has no suitable key, the window says why.

“Try a search” looks for words or a phrase and tells whether a word is ignored, the index is behind or the text is really missing.

The table menu also has “New XML, JSON or vector index…”. The navigator lists XML schema collections, and the DDL of a table includes them with its XML indexes. JSON and vector indexes need the most recent versions and have not been tested yet. On T-SQL engines the table DDL also recreates selective XML indexes, with their paths and namespaces.

- The table designer offers the json and vector types where the server version has them, and the value viewer shows the dimension of a vector.

<a id="il-diagramma-er"></a>

### The ER diagram

![An ER diagram](assets/er-light.png)

1. Right-click a schema, «ER diagram».
2. Drag the tables to arrange them. A double-click on a table opens it.
3. Use the bar: «Zoom out», «Zoom in», «Fit», «Rearrange», «Note» and «Find
   table…».
4. To export press «PNG…», «SVG…» or «PDF…» and choose the file.

Tables moved by hand and notes are saved per schema. «Automatic layout»
forgets the saved positions and keeps the notes.

<a id="versioni-precedenti"></a>

### Previous versions

After a pause in typing, and before a change that removes a lot of text, the text of each editor (even without a file; consoles excluded) is saved on your computer. **Previous versions…** (File menu or editor menu) lists them with date and connection, searches their text, compares them side by side and restores all or the selected part as a single Undo step. By default they last 30 days within 20 MB; there you can change the limits, exclude a tab or a connection and delete the versions. Recognised passwords are stored masked, so they come back as `***`.

<a id="confrontare-due-schemi"></a>

### Comparing two schemas

1. Choose **Tools › Compare schemas**, or «Compare with…» from a
   right-click on a schema.
2. Choose the connection and schema for «Source» and «Target», even from
   different connections. The page suggests the current schema; the button
   next to it reads the schemas again, if you created one outside the app.
3. Choose the options: «Ignore case», «Ignore comments», «Compare indexes»,
   «Differences only», «Drop extra tables».
4. Press «Compare».

The outcome is a tree of added, removed, changed and identical tables. Next
to it you see the table's DDL in the two schemas and the «Migration script
(target → source)». The script does not run by itself: open it in the editor
and review it.

Above the script you read which database it changes: the connection, database
and schema of the target that was compared. «Open in SQL editor» opens it
there, never on another connection. If you change a connection, a schema or an
option the outcome is removed: press «Compare» again.

Views, materialized views, procedures, functions, packages, triggers,
sequences and synonyms are compared too, where the engine has them. Code is
shown side by side, line by line; whitespace, comments and schema name can
be ignored, never the content of quoted text. The checkbox next to an object
(or the space bar) chooses whether to apply it to the target. The script
follows dependency order and reports circular ones. Whatever could not be
read is listed, and the comparison is shown as incomplete.
User-defined types, Oracle jobs and MySQL events are compared as well.

In PostgreSQL, inheritance (`INHERITS`), partitions and `UNLOGGED` tables count:
tables that differ in them show as changed, under `STRUCTURE`. The script does
not write them: a comment says for which tables to do it by hand.

In PostgreSQL two `serial` or identity columns are equal even if their
sequences have different names, and a new table gets its own sequence. A
default that uses a shared sequence is still a difference.

In PostgreSQL a computed column (`GENERATED ALWAYS AS`) stays computed in
the script too, and it is not equal to a plain column with the same default
value. Where the database cannot change it in place, the script drops it and
adds it again, with the key and the indexes that use it: a comment says so,
because its `CHECK` constraints and its permissions must be restored by
hand. A plain column that becomes computed loses the values written by hand;
a computed one that becomes plain keeps its own, even if it was virtual. On
the other engines the difference shows, but you write the formula: the
script says where.

In a composite primary key the order of the columns counts too: `CREATE TABLE`
writes it as in the source, and a key with the same columns in another order
shows as changed and the script rebuilds it. Where the database cannot change
it, a comment says so.

With «Drop extra tables» the script drops the referencing tables first and the
referenced ones after. If foreign keys form a cycle, a comment says so and the
constraints are dropped before the `DROP TABLE`s; if a table that stays points
to one being dropped and the script cannot drop the constraint, a comment warns.

In SQLite and DuckDB a foreign key can only be declared when the table is
created: for a new table the script writes it inside `CREATE TABLE`, creating the
referenced tables first. The comment asking you to rebuild the table remains for
tables that already exist and, in DuckDB, for keys that cannot be written this
way (a cycle, referenced columns that are not the primary key, or a rule the
engine rejects).

With «Compare indexes», what an index has beyond its columns counts too: the
`WHERE` condition, expressions, order, included columns. The script writes
it back as it is. If the target is another engine and cannot write it, the
script says so in a comment and keeps the index that is there.

<a id="test-delle-routine"></a>

### Routine tests

“Routine tests…” (Tools menu, or “Create a test…” by right-clicking a procedure or function) saves checks you can run again. Each case has setup, call, cleanup and checks on a value, on the rows of a result, on the content read by a query or on an expected error.

With Oracle the window also has “Line profile” (time and executions of each line, slowest first, with the difference from the previous profile), “Profile all cases” with the only-never-executed lines filter, “Call tree” with own and total time, and “utPLSQL suites…”, which runs the suites of the schema and reports their counts. The data changed by the call is rolled back; if components or permissions are missing you get the script for the administrator, and nothing is installed.

“Record from a run…” runs the call and suggests what to check. In the call `:out_name` is an output value and `:cursor_name` a cursor; `${name}` is a variable, and secret names are not saved.

Everything runs in a transaction that is rolled back at the end. A COMMIT inside the routine cannot be undone: the app warns beforehand and, if it detects it, in the outcome too, then commits the cleanup. If the routine signature changes, the case needs updating. It does not run in read-only mode; on production it asks for a separate choice.

A suite is saved to a file and also runs from the command line with `--cli test --suite file.json --connection name --report result.xml`; the report is XML in JUnit format and the exit code is not zero if a test does not pass. Secret values come from the `DEER_SECRET_name` environment variables.

<a id="progettare-un-modello-prima-del-database"></a>

### Designing a model before the database

The designer draws entities and relationships before the database exists,
and saves the drawing in a `.deermodel` file to keep in Git next to the
code.

1. Choose **Tools › Design a model…**.
2. «Entity» adds an entity: name, description, attributes with an abstract
   type (`integer`, `bigint`, `decimal(p,s)`, `double`, `text(n)`,
   `boolean`, `date`, `time`, `timestamp`, `uuid`, `json`, `binary`),
   required, key, default; below, unique constraints and indexes. A
   double-click on an entity edits it.
3. «Relationship» ties a child to a parent: cardinality `1:N`, `1:1` or
   `N:M`, foreign key attributes (the missing ones are created with the
   parent's type), rule on delete. An `N:M` becomes a link table with the
   primary keys of the two entities. «Relationships…» lists them so you can
   edit or remove them.
4. «Undo» and «Redo» (Ctrl+Z, Ctrl+Shift+Z) apply to entities,
   relationships and notes; moving entities does not count as a change to
   undo.
5. «Save» (Ctrl+S) writes the file. The JSON is canonical: entities and
   relationships in name order, and two saves of the same model give the
   same bytes.

«DDL…» shows the DDL for the chosen engine, with that engine's types (for
example `uuid` becomes `UUID` on PostgreSQL and `CHAR(36)` on SQLite). You
copy it or save it to a `.sql` file. To apply it choose connection and
schema and press «Run…»: the script goes through the SQL actions window and
runs only after you confirm.

An engine may not have everything the model asks for: Trino, for example,
has no keys, indexes or default values. In that case a notice above the
script says how many parts are lost, the script lists them above their table
and contains only statements the engine has. «Run…» first asks whether
creating the tables without them is fine, table by table; with «Cancel»
nothing runs. Whether `NOT NULL`, comments and some types are accepted
depends instead on the connector of the Trino catalog, and shows only when
the script runs.

«Compare…» compares the model with a schema: the tables to create, those
only in the database and the differences in columns, keys and indexes, with
the script that aligns the database to the model. This script too runs only
after you confirm, on the connection and schema that were compared; after it
runs, the comparison is repeated. If you change connection, schema, options or
model the script is removed: press «Compare» again.

«From database…» derives the model from an existing schema: tables become
entities, foreign keys relationships, unique indexes unique constraints.
Types that have no abstract type become `text` and are listed in a warning.

An index with a condition, or a unique index on an expression, is not
included in the model: the warning lists it, and «Compare…» leaves it alone.

The diagram bar also exports to «PDF…», as vectors, in addition to PNG, SVG
and GraphML.

<a id="progetti-di-database-e-pacchetti"></a>

### Database projects and packages

**Tools › Database project…** opens a `.sqlproj` project as a tree of files and objects; Enter or a double click opens the file in the editor. “Create from database…” writes a new project from the current connection, one file per object. In projects that list their files, the list follows the objects brought in or removed. In «Compare», «The database is the source of the comparison» reverses the direction between database and package.

“Check references” reports objects that are named but missing, duplicates and missing files, with a jump to the line. “Build” uses the installed `dotnet`, after showing the command. “Compare with database” lists the differences; “Bring into project” writes only the files of the chosen objects.

The “Packages” tab extracts, exports, imports, compares and publishes DACPAC and BACPAC packages with the installed `sqlpackage`. Before publishing you read risks, changes and script; losing data needs an explicit choice. It works with Windows integrated or Microsoft Entra interactive authentication: with a password the operation does not start, because there is no safe way to pass it.

<a id="cercare-oggetti-e-dati"></a>

### Searching objects and data

For an object, by name:

1. Choose **Navigate › Search database…** (Cmd+Shift+D, Ctrl+Shift+D).
2. Type the name, with `*` and `?` if needed.
3. Tick what to search for: «Tables», «Views», «Columns», «Procedures and
   functions». In «Where:» choose «Open connections» or «All
   connections».
4. Press «Search». A double-click opens the object.

While a search is running you can change the name or the options and press
Enter, or «Search»: the previous search stops and the new one starts, and
only the new results stay in the list. With the same name and options the
button becomes «Cancel» and stops the search without starting again.

For a text inside the data:

1. Choose **Navigate › Search data…**.
2. Choose the «Schema», type the text and the «Rows per table».
3. Press «Search», then «Open query» on the table that was found.

Limit: the data search reads many tables and can take a long time. «Cancel»
stops it.

The window starts from the schema selected in the navigator. Numbers, dates,
enums and JSON are searched as text, in the form the database gives them; binary
columns are not searched. The text is taken literally, `%` and `_` included.
«100+» means the count stopped at the limit.

On SQL Server, if a lock prevents a read, the search skips the table and
shows the error in its row. The results are incomplete. Try again once the
blocking transaction ends.

<a id="la-copia-locale-del-catalogo"></a>

### The local copy of the catalogue

Deer Client keeps a local copy of the names of schemas, tables, columns, keys and routines for each connection. Completion and Search everywhere use it right after startup, even with the connection closed and without a password, for example to find where the column `codice_cliente` exists. What has not been read again yet is marked “not verified” with its age; query analysis does not rely on it.

The space per connection is set in Preferences › Advanced; if something is left out, the search says so. From the connection menu you can turn the copy off or delete it. It holds no table data and no passwords.

<a id="cercare-nel-sorgente"></a>

### Searching the source code

To find a text inside views, procedures, functions, packages, triggers and types:

1. Choose **Navigate › Search in source code…**.
2. Enter the text. You can ask for a regular expression, whole word, match case, and skip comments or quoted text.
3. Tick "Database" and choose the connection, schema and types; you can also give a "Script folder" to search the same text in files. On SQL Server «Databases» lets you choose several databases of the same server; for a single word the server first discards the objects that certainly do not contain it.
4. Press "Search". Each row shows origin, object, line number and context; the source at that point appears below. "Open object", or a double click, opens the object.

"Status" and "Modified since" work on Oracle, SQL Server and, for routines, MySQL and MariaDB. Encrypted, obfuscated or unauthorized objects are listed under "Not checked". "Save…" keeps the search, not the sources; "Export…" writes the results as CSV. System objects are searched only if the navigator shows them.

<a id="trovare-i-dati-personali-regole-e-audit"></a>

### Finding personal data, rules and audit

**Database › Find personal data…** reads, only when you press «Search», a sample of rows from each table of the schema (500 unless you change it) and recognises email, phone, IBAN, payment cards and Italian tax codes. You can add your own rules, one per line, as `name = regular expression`.

For each column you see the likely type, the percentage and the confidence, never the values. A column «not checked» (permissions, time, binary type, cancellation) is not a column without sensitive data, and rows outside the sample were not read.

«Mask in the app» adds the columns to masking. «Save report…» writes a CSV with who has direct read permission on the tables. On SQL Server «Save labels on the server…» shows the statements and runs them only after confirmation.

In **Administration**, SQL Server and Oracle list row policies, masked columns, audit policies and the audit log. The filter field searches the rows read. An empty log does not mean there was no access. On SQL Server you can also mask or unmask a column, grant or revoke UNMASK and switch a row policy on or off: the command is shown first. The data tab warns when a table has rules.

- In the audit log you can read a chosen period and ask whether a table is audited: without coverage the app does not say «no access». «New audit rule…» shows the command before running it. On SQL Server «Preview and who cannot see…» tries the mask on a few rows, and turning a row rule off tells who will see more data.

<a id="note-sugli-oggetti"></a>

### Notes on objects

A note explains what an object is for, where the data comes from, what not
to do. You write it in Markdown.

1. Right-click the connection (the database note), a schema, a table, a
   view or a column, then **Note…**.
2. Write the note and press «Save». «Delete the note» removes it.
   If the note has changed in the file in the meantime, for example after a
   `git pull`, the client shows the new version and asks before replacing it.

Where it is saved:
- if the connection comes from a shared project (**File › Connections › Open a shared
  project…**), in the `deer-client.notes.json` file of the project folder,
  next to `deer-client.project.json`. Commit the file: whoever opens the
  same project sees the same notes, and after a `git pull` the new notes
  appear by themselves;
- otherwise in `notes.json`, in the configuration folder, for you only.
  The window says which of the two.

Where you see it:
- in the navigator, a pencil next to the name; the text in the tooltip;
- in the editor's completion, the first line next to the table or the
  column, the whole note in the tooltip;
- in the schema documentation (**Tools › Database
  documentation…**), under the title, under each table and in a «Note»
  column;
- in the AI assistant's context, as a comment above the table or the
  column. The note of a masked column is not sent.

Where the database has comments (PostgreSQL, Oracle, H2 and others), «Also
write as COMMENT…» saves the note and proposes the statement that writes it
as the object's comment, without the Markdown marks. You see the statement
first and it runs only with «Run». SQLite and SQL
Server have no comments; MySQL and MariaDB have them on tables but not on
columns without rewriting their definition, and there the proposal is not
offered.

<a id="generare-lo-script-di-uno-schema"></a>

### Generating the script of a schema

**Tools → Generate script…**, or the same entry on a schema or database in the navigator, writes the script of one schema or of all schemas: structure only, data only or both. The preview shows the text and a summary of what cannot be read, is only partly rebuilt or depends in a circle; the same list is in the comments at the top of the script. Nothing is executed.

- You choose the object types, the permissions on tables and views, **CREATE** or **DROP and CREATE**.
- The schema name (with a single schema) and the tablespace or filegroup can be kept, removed or replaced.
- **Save…** writes a single file or, with one file per object, a folder with files numbered in dependency order and the main script `00_main.sql`, which contains them all. Data is read when saving.
- With structure only the script can also be opened in the editor. Generating the same schema twice gives identical files.
- Users, roles, jobs and links to other databases are not included; permissions on routines are (PostgreSQL, Oracle, SQL Server).
- **Create only if missing** is the third creation choice, also from an object's menu; **Create as…** opens the source with a new name in the editor.
- With another schema name that already exists, objects with the same name there are skipped and listed in the summary.
- **Save snapshot…** writes the schemas' DDL to a file, without data; **Compare two snapshots…** shows what changed, even without a connection.
- **Try in an empty schema…** creates the structure in a schema with no objects, after confirmation, and compares it with the original. On SQL Server the script also includes CHECK constraints and row history. Documentation can include permissions and all schemas at once.
- Clearing **Space options** leaves out tablespaces, storage, compression and fill factor. With a **Target version** the summary lists, before saving, what that version does not have.
- **Copy to another server…** rebuilds the chosen schemas on a connection of the same engine: it first shows the whole script, then after confirmation creates logins, users and objects, copies the data and last of all triggers and jobs. Of passwords only the hash is copied, where the server gives it; otherwise a comment with `<password>` remains. An object already there is not touched. The documentation of a scheduled task includes every object type and the permissions, also for several schemas.

On a navigator object, **Creation script** writes **CREATE** or **DROP and CREATE** in the editor or straight to a file. The database documentation also lists packages, triggers, sequences and synonyms.

<a id="4-editor-sql"></a>

## 4. SQL editor

<a id="aprire-un-editor"></a>

### Opening an editor

- **File › New SQL script** (Cmd+T, Ctrl+T) creates a `.sql` file in the
  scripts folder. If it stays empty, the file is removed when you close it.
- An open script that you rename from the Scripts panel (also by renaming its
  folder) stays in the same tab, under the new name. If you delete it, the tab
  keeps the text but no longer has a file.
- **File › New SQL console** (Cmd+Alt+T, Ctrl+Alt+T) opens a throwaway
  editor: it does not ask to save and does not come back at the next start.
- Right-click a connection, «New SQL editor».

At the top of the editor choose the connection in the «Connection…» field.
Next to it you see the environment and the «Schema» field: the schema for
objects named without a schema.

<a id="codifiche-e-fine-riga"></a>

### Encodings and line endings

Scripts open in UTF-8 (with or without BOM), UTF-16 and single-byte encodings; binary files are refused. When the encoding is uncertain the app asks, with a preview. The status bar shows encoding and line ending, and from there you reopen or save with another encoding or change the line ending. Saving keeps them; a character missing from the encoding stops the write, giving line and column. On the command line use `--encoding`.

<a id="aprire-file-dal-sistema"></a>

### Opening files from the system

One or more files dropped on the window open in one tab each. At start you can pass files, `--connection name` and `--database name`; if the app is already open they reach the same window. The Linux and macOS packages declare `.sql`, `.deernb` and plan files (`.sqlplan`, `.dcplan`) without changing the default program; on macOS double-click also opens the file in the running application. On Windows, "Associate files…", in the Window menu of the installed application, adds Deer Client to "Open with" for the current user and removes it. Files over 50 MB are not opened in the editor. Opening a file never runs it.

<a id="menu-delle-schede"></a>

### Tab menu

Right-click a tab, or use «File ▸ Tab», to rename it (the file is unchanged), pin it, close the others or those to the right, copy the path or show the folder. Pinned tabs stay in front, survive «Close all» and come back on restart. "Move to the other group", or a tab dragged to the right edge, puts a second group of tabs beside the first: tabs can then be dragged between them, and the group goes away with its last tab. Naming and pinning also work for notebooks and objects.

The same menu splits the script into two views, top and bottom or side by side, each with its own cursor and scrolling and a single Undo: editor commands use the cursor of the view you are in. You can also give a connection a color: it appears as a small square on the tab and next to the environment mark, without replacing it. Split and colors come back when you reopen.

<a id="impostazioni-di-sessione"></a>

### Session settings

From «File ▸ Tab» (or the tab menu) you choose, for SQL Server and Oracle, the options of that tab's session. The statements are shown before applying, are sent again after reconnecting, and a tab with non-default values is marked ⚙.

Ticking "Default for tabs of this connection" makes the values apply to new tabs too, after a reconnection and when you reopen. "Discard results", on the editor toolbar, reads all rows without keeping them and reports time and row count; confirmations are the same as for a normal execution.

<a id="preferiti-da-tastiera"></a>

### Favorites by key

«File ▸ Favorites by key» holds the commands for the first nine favorite queries of the connection; assign keys in the shortcuts window, which reports conflicts. The selection, or the name under the cursor, is proposed as the value of the first parameter: you see it and confirm before running.

**Tools › External tools › Custom commands…** adds programs and object actions. A program receives its arguments one per line, with the placeholders `{file}`, `{selection}`, `{object}`, `{server}` and `{database}` (none for passwords), starts without a shell, shows its output in a window and can be stopped; `forbidExternalTools` in the policy forbids it, along with the command that opens a terminal in the project folder. An action is a SQL statement for an object type, in its navigator menu: `{name}` becomes the quoted name; a read runs at once, anything else is shown in the editor and you run it. A favorite query can use `{name}` too, for the name under the cursor; for procedures, save the call as a favorite and give it a key.

<a id="confrontare-file-e-cartelle"></a>

### Comparing files and folders

«File ▸ Compare two files» shows them side by side and editable, with changed words underlined; you can ignore spaces, case and comments without touching strings, copy a block across, undo and save, with confirmation if the file changed outside. «Compare two folders» lists same, different and one-sided files and saves a report. The limit is 2 MB per file. "Compare two texts…" opens the two views empty so you can paste into them; "Report" saves the differing lines for two files or two texts too.

<a id="eseguire-unistruzione-o-uno-script"></a>

### Running a statement or a script

| To | Do |
| --- | --- |
| Run the statement under the cursor, or the selection | «Run», or Cmd+Enter (Ctrl+Enter) |
| Run the whole script | Cmd+Shift+Enter (Ctrl+Shift+Enter) |
| Run in a new results tab | Cmd+Alt+Enter (Ctrl+Alt+Enter) |
| Run from the cursor to the end | Alt+Shift+Enter |
| Run the script with each result in its own tab | Cmd+Alt+Shift+Enter (Ctrl+Alt+Shift+Enter) |
| Stop the running query | The stop button, or **SQL Editor › Cancel query** |

Statements are separated by a semicolon. A blank line works too, if another
statement starts after it: a blank line before `WHERE` does not split a
`DELETE`.

If the statement is still running five seconds after the cancel request (the
driver or the server is not listening to it), "Close connection…" appears next
to the stop button. After a confirmation it closes the editor's connection and
reopens it: the statement is interrupted and is not run again, and the
uncommitted changes of the open transaction are lost.

The same items are in the **SQL Editor** menu and in the editor's
right-click menu. Below the editor there are three tabs: «Results», «Output»
(one line per statement, with outcome, rows and duration) and «Plan».

The script is split into statements taking into account PL/SQL blocks, the
`/` terminator and PostgreSQL dollar quotes. It stops at the first statement
that fails.

A script with several queries gives several tabs: «Result 1», «Result 2» and
so on. Cmd+Alt+Right (Ctrl+Alt+Right) moves to the next one. Cmd+Shift+R
(Ctrl+Shift+R) shows or hides the results; Cmd+Shift+M (Ctrl+Shift+M)
maximizes them.

To name a result, write `-- @name` and the name in a comment right above the
query, with no blank lines in between:

```sql
-- @name Active customers
SELECT * FROM clienti;

-- @name December orders
SELECT * FROM ordini;
```

The tabs are called «Active customers» and «December orders». The name applies
only to the query that follows; a long one is shortened on the tab and shown in
full in the tooltip. To other clients it is an ordinary comment.

**SQL Editor › Run › Count query rows** tells you how many rows the query would
return, without reading them.

<a id="parametri-e-variabili"></a>

### Parameters and variables

A query can have parameters: `:nome`, `?` and `${nome}`.

```sql
SELECT * FROM ordini WHERE cliente_id = :cliente AND importo > ?;
```

When you run it the «Parameters» window opens. For each parameter choose the
type and enter the value:
- «Text» goes between quotes, with quotes doubled;
- «Number» is checked;
- «NULL»;
- «Expression» is inserted as it is.

Press «Run». «Run without substituting» sends the query as written. The
values stay in memory for next time.

A variable is defined in the script, with a line that the client handles. It
lives in the tab, and its name is not case-sensitive:

```sql
@set cliente = 2
SELECT * FROM ordini WHERE cliente_id = ${cliente};
```

The value of a `@set` can use the variables defined before it, even inside
quoted text: after `@set anno = 2026`, `@set inizio = '${anno}-01-01'` is
`'2026-01-01'`. In a statement, instead, quoted text stays as written: use
`${inizio}` without quotes. In a `@set`, a name that is not defined yet stays
as written.

Limit: parameters and variables are substituted in the text before the
query runs. They are not driver parameters.

Blank lines and comments, line or block, can sit between the `@set`,
`@include` and `@export` lines.

In a script, `@include other.sql` runs another file in its place and
`@export ordini.csv` writes the result of the next statement to the file.
A relative path starts from the folder of the file that contains the command,
even when that file is included by another one.

<a id="script-di-sqlplus-e-di-sqlcmd"></a>

### SQL*Plus and sqlcmd scripts

Scripts written for Oracle or SQL Server run without cleaning them up, with “Run as script…” in the editor's context menu or from the “Run a script” window. On Oracle, “Run script” also opens that window when the text contains SQL*Plus commands or variables.

- Oracle: `@`, `@@`, `START`, `DEFINE`, `UNDEFINE`, `&name`, `&&name`, `ACCEPT`, `PROMPT`, `SET` (DEFINE, SERVEROUTPUT, ECHO, FEEDBACK), `SPOOL`, `EXEC`, `DESC`, `SHOW ERRORS`, `WHENEVER SQLERROR`, `REM`, `CONNECT`, `EXIT`.
- SQL Server, with “sqlcmd mode” on: `:setvar`, `$(name)`, `:r`, `:connect`, `:on error`, `:out`, `:exit`. `GO 5` repeats the batch five times even with the mode off.
- Before starting you see, with the line, missing files, unsupported commands, files that will be overwritten and variables to fill in. `CONNECT` only uses the name of a saved connection: a password written in the text is discarded. `HOST` and `!!` are never run.

The same scripts run from the command line with `--sqlcmd` and `--define name=value`. On Oracle `VARIABLE` declares parameters used as `:name` and shown with `PRINT`, cursors included; `COLUMN` (HEADING, FORMAT, NOPRINT), `BREAK ON` and `TTITLE`/`BTITLE` apply to the text output.

<a id="completamento"></a>

### Completion

![Column completion](assets/completion-light.png)

Press Ctrl+Space, on every system. Up and Down choose, Enter or Tab insert,
Esc closes. Completion offers schemas, tables, columns with their type,
keywords and `JOIN`s from the foreign keys.

It also opens by itself while you type: right after a dot, from the third
letter of a name and, where a table name goes (after `FROM`, `JOIN`,
`INSERT INTO`, `UPDATE`), from the first. It is on by default: to turn it off
untick «Open completion while typing» in
**Preferences › Editor**.

Hovering over a table shows its columns. Cmd+click (Ctrl+click) opens it.

<a id="correzioni-rapide-e-rinomina"></a>

### Quick fixes and rename

Alt+Enter (or the `*` mark in the margin) shows the fixes available at the cursor. They change only the text, are undone with a single Undo and run nothing on the database.

- Expand `*`, qualify columns (the catalog columns must be loaded), add an alias.
- «= NULL» becomes «IS NULL»: the result may change, and the app says so.
- Comma-separated tables become JOIN; the number in ORDER BY becomes the column name.
- F2 renames an alias, a CTE or a column alias, only where it is really used.

With more than one edit the differences are shown first. In dialects other than PostgreSQL, Oracle and SQLite only add alias, «IS NULL» and the ORDER BY number remain.

<a id="formattare"></a>

### Formatting

Press «Format», or Cmd+Shift+F (Ctrl+Shift+F). The options are in
**Preferences › SQL formatting**: «Uppercase keywords» and «Indent
(spaces)», with a preview.
The lines of the `@set`, `@include` and `@export` commands stay as written.

Cmd+/ (Ctrl+/) comments or uncomments the lines; Cmd+Alt+/ (Ctrl+Alt+/) does
it as a block. «Upper case» and «Lower case» are in the right-click menu.

With an Oracle or SQL Server connection, blocks, procedures, functions, packages, type bodies and triggers are indented too; blocks of other engines stay as written. If the result cannot be proven identical, or the code is incomplete, the text stays as it was and the log gives the line. Nothing between `-- @formatter:off` and `-- @formatter:on` is touched.

On the same page you align parameters and assignments, change letter case only, try the choices on your own code and save named profiles. «Save to project» writes `.deer-format.properties` in the scripts folder: it applies to the whole team and to the command line ([CLI.md](CLI.md)).

**Edit › Format files…** takes files or a folder, shows each file as it is and as it would become, and writes only with «Write» and the confirmation.

<a id="piano-di-esecuzione"></a>

### Execution plan

![The execution plan](assets/plan-light.png)

1. Put the cursor on the statement.
2. Press «Plan», or Cmd+E (Ctrl+E).
3. The «Plan» tab shows a tree with «Operation», «Cost», «Estimated rows»,
   «Actual rows» and «Details», and the text below.

**SQL Editor › Plan with execution (ANALYZE)** (Cmd+Shift+E,
Ctrl+Shift+E) takes real measurements. The client warns you and asks for
confirmation, because:
- it really runs the statement;
- if the statement changes data, the changes are rolled back at the end;
- anything that is not transactional, such as a sequence, is not undone.

On SQLite and other engines that provide only an estimated plan, the command
shows a notice in «Output». Use «Plan» to view the estimated plan.

You get the tree when the database gives a structured plan. Otherwise only
the text is shown.

From the “Execution” menu: “Run with statistics…” warns, runs the statement on a separate connection, rolls it back and shows the last five measures side by side (CPU, times, reads, redo, sorts, round trips and bytes; with SQL Server the reads per table; “—” when the engine does not provide a value). With Oracle “Run with session trace…” turns tracing on for that run only and names the file, and “Plan from server memory…” reads the plan of an already run statement without repeating it. “Plan of a query from history…” asks for the estimated plan of a past query: with a pinned plan the two are compared, pairing similar operations even if a step was added.

<a id="perché-queste-righe"></a>

### Why these rows?

"Run → Why these rows?" breaks the current SELECT into steps: starting table, JOINs, WHERE conditions, grouping, DISTINCT and limit; CTEs are chosen from the drop-down list. The SQL of every count is shown before anything runs. "Count" reads on a second connection within the time limit and "Stop" keeps the steps already counted. The step that removes all rows and those that multiply them are in bold, with the possible causes and their SQL; "Sample rows" shows what is discarded or repeated. UNION, recursive CTEs, comma-separated tables and queries with functions that might change data are not broken down.

On Oracle and SQL Server the measured plan shows for each operation actual rows, executions, time and reads, where the server provides them. “Estimate gap” marks the operations whose actual rows are at least ten times more or fewer than estimated. Oracle requires SELECT on V_$SESSION and V_$SQL_PLAN_STATISTICS_ALL.

"Include measured plan", on the editor toolbar, collects plans during the normal execution: the statement reaches the server only once, changes follow the tab's transaction, and every statement, including those inside a procedure, gets its own plan with time and rows. On SQL Server, with the SHOWPLAN permission, and on Oracle, with SELECT on the views V$SQL, V$SQL_PLAN_STATISTICS_ALL, V$OPEN_CURSOR and V$SESSION: there the session switches to statistics_level ALL for the statement and then back to TYPICAL. The heaviest plan is listed first; at most 100 plans are kept, and a query with more than 10,000 rows is run a second time so that all of them can be browsed (statements that change data are never repeated). On PostgreSQL, MySQL, MariaDB and the other engines that can measure a plan, the switch applies only to read queries, which are run twice.

In the execution functions menu, “Save plan…” keeps the plan with connection and server version, removing if you wish the values written in the query; with SQL Server you can also save the engine XML file. “Open plan…” reopens it without a connection: with a pinned plan the comparison opens, with the differences in rows, times and properties.

The "Diagram" tab shows the same operations as connected boxes, with thicker
lines where more rows flow. The arrow keys move to the parent, the child and the
siblings; there are zoom, search, "Most expensive" and PNG export. Warnings and
cost are shown as text and border. If you select several statements, the
estimated plan has one diagram for each, with its weight.

On SQL Server "Live plan", in the editor menu and in the session monitor, reads
the rows of every operation from a separate connection while the query runs. It
needs the VIEW SERVER STATE permission. Closing the window stops the reads, not
the query.

<a id="consigli-per-una-query"></a>

### Advice for a query

The advisor reads the plan and says in plain words why a query is slow and
what to do. It reads PostgreSQL and Oracle plans.

1. Put the cursor on the statement.
2. Choose **SQL Editor › Advice for this query…**, or the same item in the
   right-click menu. It also opens from **Slow queries**, with «Advice».
3. The window reads the plan without running the query and shows one card
   per problem:
   - **Table read in full**: a large table read in full to keep only a few
     rows;
   - **Wrong estimate**: the database expected a number of rows very
     different from the real one;
   - **Sort on disk**: the memory was not enough;
   - **Join going over the same rows**: a nested join without an index on
     the join column.

Where an index would help, the card shows its statement and an estimate. If
the `hypopg` extension is installed in the database, the index is tried
without creating it: the card says by how much the estimated cost drops and
how much space the index would take, or that the database would not use it.
Without `hypopg` the estimate comes from the rows read and kept.

Wrong estimates and sorts on disk can only be seen by measuring: «Measure
by running the query» really runs it, after a confirmation, and applies
only to queries that read.

On Oracle, “Measure by running the query” collects the statistics of the last execution (`V$SQL_PLAN_STATISTICS_ALL`) and also reports wrong estimates and sorts on disk; it needs SELECT on `V_$SESSION` and `V_$SQL_PLAN_STATISTICS_ALL`. Indexes are only tried with the invisible index trial, described further below. Row counts come from statistics: gather them if a table has none, otherwise a full read may go unreported.

With SQL Server the advisor reads the XML plan, also from **Slow queries** and for AI optimization. It also reports expensive operators, implicit conversions, missing statistics, comparisons spilled to disk (only when measuring) and the indexes the plan says are missing. “Server missing indexes” reads the server views: it merges similar suggestions, compares them with the existing indexes, says when extending one is enough and since when the counters are valid; they reset on restart. The `VIEW SERVER STATE` permission is required. Suggestions do not pick the best column order and ignore the cost on writes.

A rewrite, for example `NOT IN` with a subquery that becomes `NOT EXISTS`,
appears as a diff. «Propose in the editor» brings it onto the statement: it
enters the text only if you accept it with Tab. Read the warning about
`NULL` before you accept it.

Besides `NOT IN`, the advisor proposes `IN` to `EXISTS` or `JOIN`, `EXISTS` to `IN` and `OR` to `UNION ALL`, and names the rule of each variant; `NOT IN` is marked as equivalence not certain. «Compare timings» puts next to the original the variants and the one you write in «Hand-written variant», removes those with the same plan and opens the timing trial, which runs only reads and only after you confirm.

The advisor never runs a proposal. «Open in the editor» opens the statement
in an editor, and you run it yourself. From each card you can go to the
**Index analysis** of the table.

The analysis proposes dropping an index only when another one certainly does
the same thing: same columns, same `WHERE` condition, same options. Two
unique indexes with different conditions both stay. If the database does not
say enough about an index, the analysis does not propose it.

A «Never used» index has no recorded reads, but if it is the last one
supporting a foreign key the analysis does not propose it: it would be needed
again right away.

The advisor also proposes computing in advance, with a `LEFT JOIN`, an aggregate subquery repeated for every row. With SQL Server and Oracle, “Compare timings” adds the hinted variants, keeping only those with a different plan. When a very large table is read in full, a card may suggest evaluating a columnstore index, a materialized or indexed view or partitioning, with a script to complete: it never runs by itself, and where a paid option is needed the script appears only after you state that you have the licence.

<a id="storia-delle-query"></a>

### Query history

With SQL Server 2016 and later and with Azure SQL, **Administration → Query history…** (also from **Slow queries**) reads the history the server keeps in the Query Store. The state is at the top: whether collection is on, off or read-only and why, the space used and the period covered.

- **Turn on and adjust…** and **Clear the history…** show the SQL and run it only after you confirm; on read-only connections you can only look. If the space is full, **Suggest the script…** doubles it and turns collection back on.
- **Ranking**: over a chosen period, by duration, CPU, reads, writes, memory or executions, as total, average or maximum. Search by text or identifier, show only queries with highly variable times or only those you follow; the followed list stays on your computer and holds identifiers only.
- **Usage over time**: where there is no data the line breaks and the stretch is listed below. Click a point to choose that interval, Shift-click to widen it.
- **Waits** (from 2017): the categories over time and the queries causing them.
- **Trend and plans** of a query (double-click): the plans used, when the most used one changed, and two plans side by side.

The **Index usage** tab shows for each index seeks, scans, table lookups, updates and since when it is observed, as far as the engine counts them (PostgreSQL, SQL Server, MySQL, MariaDB and Oracle). On Oracle too, indexes with no access are proposed as «Never used».

<a id="storia-delle-prestazioni"></a>

### Performance history

In the **Administration** menu of an Oracle connection, **Performance history…** shows what happened earlier. On first use Deer Client asks whether the database is licensed for the Diagnostics Pack: without a yes it reads no view that requires it and uses only Statspack, which must already be installed. The choice is saved for the connection, can be changed or revoked with **Change source…**, and the administrator policy can forbid it.

- Drag on the timeline to choose the interval, or use the two lists. An interval that spans a restart is refused.
- **Report** shows the server's AWR report or, with Statspack, a summary of the totals; **Save…** writes it to a file.
- **Comparison** puts two intervals side by side, per second, with the time differences first.
- With the license, **Session activity** groups the samples by wait, query, user, program and object, filters at each step and opens the plan of that time.
- With the license, **Automatic diagnosis** runs ADDM and reads its results, and an interval can be kept as a baseline. Every command is shown first and asks for confirmation; it is not available in read-only mode.

<a id="errori"></a>

### Errors

![An error marked in the editor](assets/error-light.png)

When a statement fails:
- the statement is underlined, and the position of the error is marked if
  the database reports it;
- the margin marks the line;
- the «Output» tab shows the database's message, after ✗.

<a id="controllo-del-t-sql"></a>

### T-SQL checking

With a SQL Server connection the editor marks certain errors as you type and says what it expected. It recognises batches separated by `GO`, blocks, variables and the temporary tables of the script. It also reads the structure of queries, data changes, definition statements and procedural code; a form it does not know is not an error. The server may still reject something it does not mark.

- A variable that is not declared, or is used after a `GO`, is underlined where it is.
- A statement of an unknown form only gets the note "unrecognized form".
- **Execution › Check on server** sends the script on a separate connection with `SET PARSEONLY ON`: nothing runs, and errors come back on the lines.
- The server checks syntax only, not object names.
- A script containing `PARSEONLY`, `NOEXEC` or `FMTONLY` is not sent. If the answer is slow, “Cancel” closes that connection.

<a id="simulazione"></a>

### Simulation

With Simulation on, what you run in the editor does not reach the database: a simulated world answers, with fake but coherent rows that an AI model on this computer invents from the table schema alone. Use it to try queries on a production database without seeing its data, for demos and training, to write queries before there is data, and to share screenshots.

- Turn it on per connection with "Simulation" in the editor toolbar, or from Database › Simulation › Connection simulation; it applies to every tab of the connection and never turns on by itself.
- The tab shows the SIM mark and a purple stripe, the banner sits above the editor, and results, history, exports and copies are marked "simulated".
- `INSERT`, `UPDATE`, `DELETE` and DDL only change the simulated world, and the next `SELECT` sees it; "Reset simulation" starts over, "Turn off" goes back to the real database.
- The model receives the schema and the rows already simulated, never data from the database, and it runs on this computer.
- Unless you chose otherwise, the rows come from the built-in model, Deer AI SQL, the same one "Fix" uses. The first time, the app asks whether to download it; if you say no, the simulation stays on and the banner offers "Download model". The banner also shows when the model is downloading or starting, with "Cancel".
- The built-in model is trained for SQL, not to invent data: rows may not look very realistic. The app assigns keys and references between tables, and a table with many columns gets fewer rows.
- In "Settings…" choose between the built-in model and a service of yours on this computer (with Ollama `http://localhost:11434/v1`) with its model, the rows per table and the seed. A service you already set up stays in use.

Numbers for a table are estimates: the simulation reads from the catalog how many rows the table really has (for SQLite, run `ANALYZE` on the database, outside the simulation) and brings `COUNT(*)` on a single table, with or without `WHERE`, and the rows affected by `UPDATE` and `DELETE`, to that scale. The grid and the Output show "≈ estimated" next to the sample number, and the Output says once per table which statistic the estimate comes from. Joins, `GROUP BY`, sums and other aggregates stay at sample scale, and the text says so; without statistics (an engine that gives none, a table never analyzed) every number is the sample's. An `INSERT` counts one row at a time, and "Reset simulation" starts over.

A query the simulated world cannot run, because it uses a function of the real engine only, is answered by the model from the simulated rows: the output says so, and totals may be less precise. A model answer that does not respect the schema is retried once, then an error appears: never incoherent data.

<a id="controllo-del-codice"></a>

### Code review

“Tools ▸ Code review…” looks for hidden errors in PL/SQL. The code is only read, never run.

- Choose the sources: “Read objects” for the schema of the connection (you can select only some objects), or “Folder…” for files.
- “Analyze” lists the findings with their risk, the metrics (lines, complexity, depth) and what could not be analyzed, with the line.
- To ignore a finding write `-- lint:ignore rule: reason` on its line or the one before. Without a reason it does not apply.
- In the “Rules” tab you switch rules off, read the examples, write your own text or structure rules and try them at once, and save the set to a file for the team.
- “Save baseline…” records today’s findings; “Only new since…” shows only what was added, even if lines have moved.
- “HTML report…” saves findings and metrics on your computer. The command line has `analyze`.
- On the “Plans” tab, “Check estimated plans” asks the server for the plan of the SQL statements in the code and flags full scans and cartesian products, without running them.

<a id="trovare-e-sostituire"></a>

### Find and replace

1. Press Cmd+F (Ctrl+F) to find, Cmd+Alt+F (Ctrl+Alt+F) to replace.
2. Type the text. The options are «Match case», «Whole word» and «Regular
   expression».
3. Enter goes to the next match, Shift+Enter to the previous one. F3 and
   Shift+F3 work too.
4. «Replace» changes the current match, «Replace all» all of them.
5. Esc closes the bar.

Cmd+L (Ctrl+L) goes to a line. Cmd+Alt+O (Ctrl+Alt+O) shows the «Script
outline»: the list of statements. A click takes you to the statement.

<a id="righe-blocchi-segnalibri-e-macro"></a>

### Lines, blocks, bookmarks and macros

The gestures are in the editor context menu, **Lines and blocks**. Each one is undone with a single Undo.

- Tab and Shift+Tab indent and outdent the selected lines; new lines are indented automatically.
- Alt+Up and Alt+Down move lines, Alt+Shift+Down duplicates them.
- Cmd/Ctrl+Alt+J folds or unfolds a block, a comment, a statement or an area between `-- region` and `-- endregion`. When you run it, hidden text runs too and becomes visible.
- Cmd/Ctrl+Shift+B jumps between the start and end of BEGIN, IF, LOOP and CASE; Cmd/Ctrl+Alt+W surrounds the lines with a block valid for the dialect.
- Cmd/Ctrl+F2 sets a bookmark, F4 and Shift+F4 cycle through them; Cmd/Ctrl+Alt+1…9 sets numbered ones and Cmd/Ctrl+1…9 goes back to them. Bookmarks and folds stay with the tab.
- Cmd/Ctrl+Alt+R records a macro and Cmd/Ctrl+Alt+P repeats it. A macro types and moves the cursor, it never runs anything.
- A macro can be saved with a name and a shortcut (“Save macro…”, “Saved macros…”). Cmd/Ctrl+Alt+M opens the template library by object type, with search: insert with Enter or by dragging. “Preferred aliases…” tells completion which alias to use for each table.
- **Copy as string** prepares the query for Java, C#, Python or JavaScript; **Paste query from code** does the opposite.

A template can ask for values written as `<name, type, value>`: they appear when you expand it, or with **Fill in template parameters**. In **Preferences › Writing** you can turn off automatic indentation and block highlighting and write automatic replacements. In the favorites and history windows, **Export…** and **Import…** work on the chosen entries.

<a id="modelli"></a>

### Templates

A template is an abbreviation that expands: type `sel` and press Tab. The
defaults are `sel`, `selw`, `selc`, `dist`, `ord`, `cnt`, `ins`, `upd`,
`del`, `join`, `ljoin`, `grp`, `cte`, `case`, `exists` and `in`.

To manage them choose **SQL Editor › SQL templates…**. Each template has
«Abbreviation», «Description» and «Text». In the text you can use
`${table}`, `${column}` and `${cursor}`, where the cursor goes; `$$` writes
`$`. Press «Save». «Restore defaults» brings back the initial ones.

<a id="cronologia-script-e-file"></a>

### History, scripts and files

**History.** Every query you run goes into the history. Choose
**Database › Query history…** (Cmd+Shift+H, Ctrl+Shift+H), filter with
«Search query text» and double-click to bring the query back into the
editor. «Clear» deletes all of it, and cannot be undone.
**Database › Query log** (Cmd+Shift+L, Ctrl+Shift+L) shows the queries of
this work session, with duration and rows. Each statement is on one
line; the tooltip shows it as written, up to 2,000 characters.

**Scripts.** The «Scripts» tab of the side panel lists the `.sql` files in
the scripts folder. A double-click opens a file. The buttons create a script
or a folder. The right-click menu offers «Rename…» and «Delete», which moves
the file to the trash. You choose the folder in
**Preferences › Scripts**: when empty, it is the `scripts` folder in the
application data.

**Files.** **File › Open SQL file…** (Cmd+O, Ctrl+O) opens a file;
**File › Recent files** lists the last ten. You save with «Save» (Cmd+S,
Ctrl+S), «Save as…» and «Save all». A tab with unsaved changes has a dot in
its title, and closing it asks «Save», «Don't save» or «Cancel». When you close
several tabs at once, with «Close all tabs» or by closing an additional window,
there is a single question, with the list. «Save» on a script without a file
asks where; if you give up, or if writing fails, the tab stays open. Consoles
do not ask. When you quit, the scripts of the main window do not ask: they come
back when you reopen the application.
The dot stays until the file has been written. If you close the application
while a write does not finish, after a few seconds it names the files and asks
whether to quit anyway: quitting may leave them incomplete. The tabs of the
main window come back with their text, still to be saved, when you reopen it.

For autosave, enter the seconds in **Preferences › Editor**, «Autosave
(seconds)». 0 never saves by itself. It applies to open scripts that have a
file and changes: a tab without changes is not written, neither by itself nor by
«Save all».

**Files changed outside.** The tab remembers what the file was like when it read
or saved it, also after you reopen the application. If another program or another
tab has changed, deleted or moved it, autosave leaves it alone, and a notice
appears above the editor. «Save» and «Save all» ask whether to overwrite it, or
recreate it; with «Cancel» the file stays as it is and your changes stay in the
tab. A file rewritten with the same content does not count. If the file cannot be read to check it, autosave does not
write it and the notice says so. If the file cannot be
written, a single notice gives the reason and autosave keeps trying. The tab does not read
the file again by itself: to keep both texts use «Save as…» with another file.

“Put back as it was” undoes an UPDATE or DELETE already committed. Turn it on per connection from “Restore copies…”, choosing maximum rows, space and retention: before an UPDATE or DELETE on a single table with a primary key, and before saving the grid, the affected rows are copied to this computer, encrypted. If a copy is not possible you are told before running. From the history or the copies window, “Put back as it was…” compares the current rows, marks those changed by others and opens the script in the editor without running it. Cascade and trigger effects, computed columns, rows beyond the limit and inserted rows are not restored; on SQL Server and SQLite rows are not locked while copying.

<a id="git-oggetti-e-file"></a>

### Git, objects and files

The **Git** menu of the «Scripts» panel clones or creates a repository,
creates and switches branches, shows the history of the selected file
(differences from the last commit or between two revisions, restoring a
version) and merges two files, with or without a common starting version.
Credentials stay with git: an address containing a password is rejected.
Before switching branch it warns about unsaved editors.

To link a schema to a folder, right-click the schema, «Link to a repository
folder…». Each view, procedure, function, trigger or package has its file; the
window says whether it is the same, changed in the database, in the file or in
both, and moves the change either way after showing the differences. Towards
the database the SQL runs only with «Run». After saving from the Source page
it offers to update the file and prepare the commit. The same happens after a successful CREATE or ALTER in the editor. Tables, sequences, synonyms and types also have their file, but existing ones are changed by hand.

On the Source page of a linked schema, «I'm working on it» writes a mark with
an expiry, «Release» removes it. It warns and does not lock; colleagues see it
after commit and push.

In the project file `deer-client.project.json` the entries `disabledRules`,
`format` and `snippets` carry rules, formatting and snippets: opening the
project asks whether to use them.

<a id="notebook-sql"></a>

### SQL notebooks

A notebook puts queries, text and charts in a single file: useful for a
report you redo every month or for handing an investigation to a colleague.

**Creating and opening.** **File › New SQL notebook** opens a notebook in a
tab, with a text cell and an SQL cell on the connection selected in the
navigator. **File › Open notebook…** opens a `.deernb` file; you also find
them on the start page and in the recent files. The «Save notebook» button
saves; «More › Save as…» chooses another file.

Notebooks in the main window come back when you reopen the application, even
those never saved and even after a sudden shutdown: quitting does not ask you
to save them. Changes come back still to be saved, without the cell results
that are not in the file.

**Cells.** «Add» puts a cell below the selected one:
- **SQL cell**: the editor with highlighting and completion (Ctrl+Space).
  Each cell chooses its own connection and has a name (`q1`, `top`…).
  «Run» or Ctrl+Enter runs the cell; the result stays below it.
- **Text cell**: Markdown (headings with `#`, **bold**, *italic*, `code`,
  lists, quotes, ```` ``` ```` blocks, `https://` links). «Edit» switches
  to the text, and so does a double-click; you read it as it is rendered.
- **Chart cell**: in «Data from» choose an SQL cell; type, X axis, values
  and function are those of the grid's «Chart» panel.

The arrows move a cell, the bin deletes it.

**Running.** «Run all» runs the SQL cells from the top; «Run from here»
starts from the selected cell; the square stops. It stops at the first
error, unless «Continue after an error» is on. A statement that changes the
database is shown in a window and runs only if you confirm. Opening a
notebook runs nothing: you see the saved results, with their date.

**Variables.** `${top.nome}` in a cell becomes the value of the `nome`
column in the first row of the `top` cell, already as an SQL literal: a
number as it is, a text in quotes. So write `WHERE nome = ${top.nome}`,
without quotes: inside quoted text, a quoted name or a comment `${…}`
stays as it is. For text longer than 2,000 characters, the file stores
only a preview ending in “…”. After reopening the notebook, run the
`top` cell again before using a masked or shortened value.

**What stays in the file.** The file is readable JSON, with the fields
always in the same order: it works well under Git. For each SQL cell there
are the date, the rows read and the first rows of the result; «Saved rows»
says how many (0 to save only date and count). The values of the columns
marked in the connection's «Sensitive data» are saved as `•••`. Passwords
are never there: the connection is a reference to the profile, which on
another machine is found by name.
The limit applies only to the file: after a run, grid and charts use all the
rows read (at most 1000 per cell); on reopening they show the saved ones.

**Exporting.** «Export › HTML» writes a single file, with the style and the
charts inside; «Export › PDF» an A4 PDF. In the PDF the characters that are
not in the Latin alphabet become `?`.

<a id="blocchi-dei-ddl"></a>

### DDL locks

Before an `ALTER TABLE`, `CREATE INDEX`, `DROP INDEX`, `DROP TABLE` or `TRUNCATE`, deer client says what will be locked, whether the table will be rewritten, how big it is and how many sessions use it, when the server reports it. In protected environments a window opens; elsewhere the notice goes to the output tab. Rules exist for PostgreSQL and SQL Server; otherwise it says the effect is unknown.

The variant that locks less and the maximum lock wait are proposed SQL: it opens in a new editor and runs only if you run it. The same notice appears in the table designer and in schema compare. For SET NOT NULL (PostgreSQL 12 and later) and for primary and unique keys it is a sequence of steps to commit one at a time; on SQL Server keys propose ONLINE = ON.

<a id="5-risultati-e-dati"></a>

## 5. Results and data

You see rows in the «Results» tab of an editor and in the «Data» page of a
table. The grid is the same: what changes is where the rows are sorted and
filtered.

![The data grid](assets/grid-light.png)

<a id="pagine"></a>

### Pages

Rows arrive in pages: 200 by default.
- «Load more rows» reads the next page.
- «Load all» reads them all, one page after another. If there are already
  many, it asks for confirmation. «Stop» stops it.

The summary below the grid says how many rows are loaded and whether there
are more. The sizes are in **Preferences › Results**: «Rows per page» and
«Rows per round trip (fetch size)».

On the same page you choose how cells show dates, with «Date format» and
«Date and time format», and how much text, with «Maximum characters per
cell». Only what you see changes: the «Value» panel, copying, filters, edits
and exports use the whole value, as it was read. If the value has a time zone
offset and the format does not write it, the offset stays at the end.

As you scroll, when you reach about three quarters of the loaded rows the
next page is read ahead on its own, one at a time. This does not happen
while the rows are sorted or filtered in the grid. The first page arrives
in a single round trip; as you keep scrolling the client asks for more rows
per round trip, and «Rows per round trip» raises that ceiling.

When the loaded rows exceed the «Maximum memory per result (MB)» (256
estimated MB by default; 0 removes the limit) automatic loading stops, the
summary says so and the button becomes «Load anyway»: it reads the next
page and raises the limit for that result.

In the «Data» page, with a chosen order, or on a view or a table without a
primary key, the grid stops at 5,000 rows. If there are more, the summary
says so, and «Read again without limit» reads the data from the start: then
«Load all» goes to the last row.

Limit: if you run another statement on the same connection, the cursor of
the earlier result closes. To load more rows, run the query again.

<a id="ordinare-e-filtrare"></a>

### Sorting and filtering

In the «Data» page sorting and filtering happen **on the server**:

1. Enter a condition in the `WHERE` field and an order in `ORDER BY`.
2. Press «Apply», or Enter. The X button removes the filter and the order.
3. Alternatively, click a column header. Shift+click adds a secondary
   order.

To filter from a cell: right-click, «Filter», then the condition. The
conditions are `=`, `<>`, `>`, `<`, `>=`, `<=`, `IS NULL`, `IS NOT NULL`,
`LIKE` and `IN` with the selected values. The condition is added with
`AND` to what is in the `WHERE` field (which goes in parentheses if it has an
`OR`) and the data is read again. «Remove filter» removes the conditions
chosen from the cells; what you typed stays. If a condition is wrong the
previous rows stay and the error appears below the field.

![Filtering from a cell](assets/filter-light.png)

In the «Results» tab of an editor sorting and filtering apply **only to the
rows already loaded**: the click on the header, the «Filter» menu and the
«Filter loaded rows» field. To sort or filter all the rows, change the
query.

<a id="rileggere-i-dati"></a>

### Refreshing the data

F5, «Refresh data» in the «Database» menu or the button with the same name
in the bar of the «Data» page read the rows again. The filter, the order, the
columns and the selected cell stay; if that row is gone, no cell is selected.
With unsaved changes the client asks first.
While a save is in progress the changes cannot be discarded: closing,
sorting or reading again has to wait for its outcome.

After «Import CSV…» and «Test data» the «Data» page open on that table
refreshes by itself, if it has no pending changes.

In an SQL editor F5 runs the query of the result shown again. A statement
that writes is never repeated this way: run it again from the editor.

<a id="modificare-le-righe"></a>

### Editing rows

In the «Data» page of a table:

1. Edit a cell. «Add row», «Duplicate row» and «Delete row» work on the
   rows. The right-click menu offers «Set NULL», «Set DEFAULT» and «Paste
   rows».
   Tab confirms the cell and opens the next one, Shift+Tab the previous one;
   at the end of a row it moves to the next row. In a new row the columns that
   the database fills in (automatic keys, computed columns) show `[DEFAULT]`:
   leave them as they are and the database provides the value.
   «Duplicate row» copies every value as it is, NULLs and long texts included; if
   a value cannot be read in full, it asks before leaving it to the default.
   In text columns a `[NULL]` or `[DEFAULT]` typed by hand is text: for the
   database keyword use the right-click menu.
   In an array's list, to turn a NULL element into an empty text type any text,
   press Enter, then open it again and clear it.
   If the pasted rows have more fields than the grid has columns, the client
   asks where each one goes: choose which to keep, or cancel.
   If the first row only partly looks like the column names, it asks whether
   it is a header or data.
2. Press «Show SQL» to see the statements that saving will run.
3. Press «Save». «Revert» discards everything, and Ctrl+Z brings the
   discarded changes back. The two buttons are enabled only when there are
   changes to save.

A successful save is reported by a notice at the bottom right, which goes away
by itself. An error stays in a window.

How saving works:
- all the changes go into a single transaction, if the database has them;
- before writing, it reads the rows to change again. If one has changed since
  you read it, or its key now belongs to another row, it says which value is
  different and asks before overwriting it;
- every `UPDATE` and every `DELETE` must touch exactly one row. If it does
  not, no change is applied and the message says which one;
- in protected environments it asks for confirmation;
- in manual commit the transaction stays open: confirm with Commit or undo
  with Rollback, at the top right of the tab.

Limit: a table without a key, or with a key that allows duplicates like the one
in ClickHouse, shows «No key: rows can only be added».

<a id="effetto-a-catena-di-un-delete"></a>

### Cascade effect of a DELETE

Before deleting you can choose «Show cascade effect»: in the editor or grid menu, in «Show SQL» and in the confirmation windows. A tree shows the rows deleted by cascade, the references set to null, the constraints that would make the statement fail and the triggers that may fire, whose effect is not computed. It only reads; if a limit stops the count it says «at least N» or «not counted». It works for a DELETE on a single table; virtual keys are not counted. It also follows the effects of SET NULL and SET DEFAULT on keys that reference the changed columns, using their update rule, and marks as blocking a literal default with no referenced row.

<a id="quando-un-risultato-sql-è-modificabile"></a>

### When an SQL result is editable

An editor's result can be edited like the «Data» page only if:
- the connection is not read-only;
- the query reads a single table, without joins, grouping, unions or
  `DISTINCT`;
- the table has a primary key that identifies a single row (in ClickHouse it
  is the sorting key and allows duplicates: there the grid adds rows in the
  «Data» page, but does not change or delete them);
- all the key columns are in the result.

```sql
SELECT id, nome FROM clienti WHERE id < 100;                                   -- yes
SELECT c.nome, o.importo FROM clienti c JOIN ordini o ON o.cliente_id = c.id;  -- no
```

When it cannot be edited, the grid stays read-only and says why.

The table is the one the session read at that moment: a name without a schema follows
the `search_path` (or the active schema), and an unquoted name is read the way the
database reads it. If it is not certain, the result stays read-only.

<a id="valore-record-calcoli-e-gruppi"></a>

### Value, record, calculations and groups

The buttons above the grid open the panels:

| Button | What it does |
| --- | --- |
| «Value» | Shows the cell's value as text, JSON, XML, hexadecimal, image (PNG, JPEG, GIF, BMP) or PDF pages. If the grid is editable, «Apply» writes the changed value and «Set NULL» clears it. |
| «Record» | Shows the selected row vertically, with a filter on the columns. |
| «Calculate» | Count, distinct, NULL, sum, average, minimum and maximum of the selected cells. |
| «Group» | Count and sums per group, on one or more columns. |
| «Text» | The result as columned text. |
| «Columns» | Name, type and properties of the result's columns. |

A click on a BLOB, a CLOB or a text that is only partly loaded opens «Value» by
itself. If you close the panel, clicks do not reopen it until the next start:
use the button or Shift+Enter. «Preview BLOBs and CLOBs with a click», in the
grid's «View» menu, turns the click back on, or turns it off for good.

A PDF is recognised by its content, not by the column name. You see one page at
a time: forward and back, zoom, «Fit to width». With the focus on the page, Page
Up, Page Down, `+`, `-` and `0` also work.

For a binary value the right-click menu offers «Load from file…» and «Save
to file…».

For a text column the file given to «Load from file…» must be valid UTF-8:
otherwise it is not loaded and the cell stays as it was.

Limits:
- calculations and groups apply to the loaded rows, not to all the rows of
  the query;
- a long text is shown one part at a time, with «Previous part» and «Next
  part»; «Apply» and «Save to file…» take the whole text. With emoji, combining
  marks or right-to-left scripts the parts are smaller, and very long lines are
  broken for display only: the added breaks go neither into the value nor into
  the copy;
- beyond two million characters the text is shown truncated and read-only;
- a file larger than 16 MB is not loaded into the grid;
- a PDF or an image is drawn up to 32 MB, and only if the value is whole. A value
  over 64 KB is read again from its row: it takes a key and, in an SQL result, a
  single table with the key among the columns;
- a password-protected or damaged PDF is shown as hex. A PDF without its own
  fonts is drawn with similar ones; JPEG 2000 and JBIG2 images and mesh
  gradients inside a PDF are not shown.

**Pivot.** From the analysis menu of the grid choose rows, columns and one or more values. It is computed over the loaded rows or, with «Compute on the database», over the whole result, showing the SQL first; the text below says which of the two. Double click (or Enter) on a cell opens the rows that make it up. «Save pivot…» keeps the definition, not the data; it exports to CSV and Excel.

<a id="colori-colonne-e-aggiornamento"></a>

### Colors, columns and refresh

From the grid's «View» menu:
- «Columns…» chooses the visible columns; «Row numbers» shows them;
- «Color by value…» colors the cells that match a rule. The rules apply in
  order: the first one that matches counts;
- «Auto refresh» reads the data again every 5, 10, 30 or 60 seconds, in the
  «Data» page.

Limit: the color rules last as long as the view is open. They are not
saved.

With a right-click on a row, «Go to referenced row» and «Rows referencing
this» follow the foreign keys. «Generate SQL» writes `SELECT`, `INSERT`,
`UPDATE` or `DELETE` for the selected rows.

Columns the database computes from a formula do not accept a value:
«Generate SQL», «Copy as `INSERT`» and `INSERT` exports leave them out. If the
result comes from several tables, or Deer Client does not know which one, all the
columns are there and a comment at the top says so: remove the computed ones.

A `GENERATED ALWAYS AS IDENTITY` key stays in the `INSERT` instead, with its number: in
PostgreSQL, CockroachDB and H2 the statement has `OVERRIDING SYSTEM VALUE`, in SQL Server
it sits between `SET IDENTITY_INSERT … ON` and `OFF`. Oracle has no way to write it, and a
comment says so. `UPDATE` statements do not change it.

In the navigator templates («Generate SQL» on a table name), `INSERT`, `UPDATE` and
`MERGE / UPSERT` write neither computed columns nor those whose value only the server
assigns, identity included; in `MERGE / UPSERT` the key stays, because it finds the row.

<a id="copiare"></a>

### Copying

- Cmd+C (Ctrl+C) copies the selected cells, separated by tabs.
- «Copy with header» adds the column names.
- «Copy as» offers JSON, Markdown and `INSERT`.
- «Advanced copy…» lets you choose the separator, quotes, line ending and
  text for NULL.

<a id="esportare"></a>

### Exporting

From the grid's «Export» button:
- «Loaded rows» writes the rows you see, in the format chosen from the submenu;
- «All rows» runs the query again and writes everything to disk, with
  progress and «Cancel».

The formats are CSV, TSV, JSON, JSON Lines, Excel (XLSX), SQL `INSERT`,
Markdown, HTML, XML and fixed-width text.

Values are exported whole, including very long text, JSON and XML.
Binary values are written whole: in `INSERT` statements as the database's
literal (`'\x…'` for PostgreSQL, `X'…'` for SQLite and MySQL, `0x…` for SQL
Server), in the other formats as `0x` followed by all the hexadecimal digits,
which the import reads back.
Dates and times with a time zone are written with their offset, such as
`2024-10-27 02:30:00.0+02:00`, the same as in the grid.
In Parquet, which keeps them without a zone, they are in UTC.

You can also export from **SQL Editor › Run › Export from query…**, without
loading the rows first, and from «Export data» in a table's right-click
menu. For several tables see [Tools](#copiare-ed-esportare-tabelle).

When an export finishes, «Open file» opens the file with its application and
«Open folder» the folder that contains it.

The windows for choosing a file or a folder start from the last one used for
the same kind of operation (exports, imports, scripts, other). A kind never used
starts from the last folder used by any of them, so your first import starts
where you have just exported; with no earlier choice they start from Documents.
The one for an already saved document starts from its folder.

Limits:
- if only the preview of a value is loaded, «Loaded rows as …», «Copy» and
  «Copy as» write nothing and say so: use «All rows as …». For a text the grid
  loads the first 65,536 characters;
- an Excel cell cannot hold a text of more than 32,767 characters, nor a binary
  value of more than 16,382 bytes: the export stops and says so;
- an XML, DbUnit or HTML file cannot hold control characters, such as NUL: the
  export stops and names the column. CSV, JSON and Excel keep them;
- a cancelled export leaves an incomplete file: the message says which one. A
  file that already had that name stays as it was until the new one is complete;
- the Excel files are standard XLSX, but have not yet been opened in Excel.

<a id="importare-un-file"></a>

### Importing a file

**Reports and forms.** “New report from query…” and “Design report or form…” open the designer: main and further queries, groups, subtotals and totals, header and footer, chart, conditional formatting, page breaks; the definition is saved in a file with no password or data. “Run report…” asks for the `:name` parameters, passed as values, can be cancelled and opens the preview, from which you save as PDF, HTML or Excel or print. The same report runs as a “Run report” step of a composite task or with `--cli run --connection name --report file.json --export result.pdf --define name=value`. “Open form…” is the use-only mode: fields with checks and value lists from queries, grid, chart, export and buttons; those that write show command, parameters and connection and ask for confirmation. At start, `--form file.json --connection name` opens only the form. Opening runs nothing; read queries fetch at most 10,000 rows, masked, and the real limits remain the database permissions.

**File › Print the script…**, **Print the results…** and **Print the plan diagram…** (and “Print…” in the ER diagram) open a preview of the PDF, which you can save or send to the printer, with orientation, margins, scale and page range. The script has syntax colours and line numbers (the selection, if any); the grid repeats its headers and lets you choose columns and rows among those already read, masked as usual; a diagram is shrunk to one page or split over several sheets, cutting through empty space.

1. Right-click a table, «Import CSV…». The item is also in the «More» menu
   of the «Data» page.
2. Choose the file: CSV, Excel or JSON. Look at the preview.
3. Match each table column with the file column that fills it.
4. Choose «Empty values as NULL» and «Trim spaces».
5. Press «Import».

The rows are inserted in one transaction. Those that
cannot be converted are skipped and listed at the end.
The summary counts the rows the database reports as inserted, and separately
those it ignored without an error, for example with `ON CONFLICT IGNORE`.

Binary values are written in hexadecimal, `0x…` or `\x…`. A PostgreSQL array
column accepts both `{a,"b,c"}` and a JSON array, `["a","b,c"]`.

A CSV is read as UTF-8, or in the encoding declared by its BOM. If the file is
not UTF-8, before the preview the client asks which encoding to use and shows
how a piece of the text would look.

<a id="aggiornare-righe-e-creare-tabelle-da-un-file"></a>

### Updating rows and creating tables from a file

- «Mode» chooses between inserting, updating, inserting or updating, and skipping existing rows, recognised by the «Key» columns.
- «Dry run» counts new, changed, unchanged and rejected rows and shows the values that change and the statements. Nothing is written until you press «Import», in one transaction. In read-only mode only the dry run is possible.
- «Save rejected rows…» creates a CSV with the reason, to fix and load again.
- For an Excel file you choose the sheet; for a fixed-width text «Fixed-width columns…» lets you mark the columns in the preview.
- «Save settings…» and «Load settings…» reuse mode, key and mapping on another file.
- With an Excel file with several sheets, «Several sheets…» sends each sheet to a table, existing or new, following the foreign keys. If the database rejects rows, you can run again one row at a time and save the rejected ones. On Oracle, «Export for SQL*Loader and external table…» writes the CSV, the control file and the DDL, to be used with your own tools.

On a schema, «New table from a file…» suggests names and types after reading the whole file; you can change names, types, key and required columns while seeing the `CREATE TABLE`. On a table with a primary key, «Export as MERGE…» writes a file of statements that can run twice without duplicates.

<a id="6-transazioni"></a>

## 6. Transactions

<a id="commit-automatico-o-manuale"></a>

### Auto-commit or manual commit

With **auto-commit** every statement is committed at once. With **manual
commit** the changes stay in a transaction until you press Commit or
Rollback.

- The initial mode is the «Auto-commit» checkbox in the «Main» tab of the
  connection.
- While you work you change it with «Auto-commit» in the editor bar. If you
  turn it back on with an open transaction, the client first asks for Commit
  or Rollback.

<a id="lindicatore-commit-e-rollback"></a>

### The indicator, Commit and Rollback

In the editor bar, on the right:
- «Auto-commit» is pressed when commit is automatic;
- «open transaction» appears when there are uncommitted changes. The status
  bar repeats it, for the active tab;
- «Commit» and «Rollback» are enabled in manual commit.

You can also commit or roll back from **Database › Commit** and
**Database › Rollback**, which act on the connection of the active tab.
In an editor the outcome appears in the «Output» tab.

In manual commit the tab of a table, or of another object, has the same
commands at the top right: «open transaction», «Commit» and «Rollback». It
asks for confirmation first, because the transaction may also contain changes
made from other tabs on the same connection. After a rollback the «Data» page
reads the rows again.

On PostgreSQL and CockroachDB, when a statement in the transaction fails the
server refuses all the others: a Rollback is needed, and the message says so. If
you press Commit anyway, the server rolls back the transaction and the client
tells you that the changes were not saved.

After some errors SQLite rolls back the whole transaction by itself, not just
the statement: for example when you stop a write or the disk is full. The
error message says so, and «open transaction» disappears. Stopping a read
changes nothing.

Oracle, H2, MySQL and MariaDB commit the transaction by themselves when they run a
schema statement, such as `CREATE`, `DROP` or `GRANT`, even if it then fails. With pending
changes the client asks first. Afterwards the open transaction indicator disappears
and a Rollback no longer undoes those changes.

<a id="modalità-smart"></a>

### Smart mode

In smart mode commit stays automatic until you change something. At the
first change a transaction opens. After Commit or Rollback commit goes back
to automatic.

You turn it on in the «Startup» tab of the connection: «Smart mode:
auto-commit until something is modified». In this mode, switching by hand
between automatic and manual is not available in the transaction
window.

<a id="isolamento-e-istruzioni-della-transazione"></a>

### Isolation and the transaction's statements

![The transaction window](assets/transaction-light.png)

Select the connection and choose
**Database › Transaction and isolation…**. The window shows:
- which session it acts on: the one of the active editor, if it has its own
  connection, or the shared session of the connection;
- the mode («Smart mode», «Auto-commit» or «Manual commit») and how many
  statements the open transaction has. On PostgreSQL and CockroachDB it also
  says whether it is open with no changes or has failed;
- «Session isolation»: choose the level and press «Apply»;
- «Statements of the open transaction», with «Copy statements»;
- «Switch to manual commit» or «Switch to auto-commit», «Commit» and
  «Rollback».

With pending changes, «Switch to auto-commit» first asks for Commit, Rollback
or Cancel, like «Auto-commit» in the editor toolbar.

The levels are `DEFAULT`, `READ_UNCOMMITTED`, `READ_COMMITTED`,
`REPEATABLE_READ` and `SERIALIZABLE`. `DEFAULT` leaves the driver's own. To
have one every time the connection opens, choose it in the «Isolation» field
of the «Startup» tab.

Limit: the level cannot be changed with an open transaction. Commit or roll
back first.

<a id="transazioni-in-sospeso"></a>

### Pending transactions

Choose **Database › Pending transactions…**, or the button on the toolbar.
The list shows every connection with uncommitted changes, including the
editors' own connections. For each row press «Commit» or «Rollback», and
confirm.

On PostgreSQL and CockroachDB the list also has transactions with no changes,
which may block other users, for example after a `SELECT … FOR UPDATE`, and
failed ones, which can only be closed with «Rollback».

<a id="che-cosa-succede-alla-chiusura"></a>

### What happens on closing

The client never closes a connection with uncommitted changes without
asking. It shows «Open transaction» with three choices: Commit, Rollback,
Cancel. This happens when:
- you close Deer Client;
- you disconnect a connection, or choose **Database › Disconnect all**;
- you close an editor that has its own connection, or change its connection.

With «Cancel» the operation stops and everything stays open.

Good to know: if the connection drops with an open transaction and the
client reopens it, the uncommitted changes are lost. The client says so and
does not run the statement.

<a id="quando-una-query-è-ferma"></a>

### When a query is stuck

When a statement runs longer than the threshold (preferences, "Execution" page,
5 seconds; 0 turns the check off), the tab says which session it is waiting
for, how long that transaction has been open and, permissions allowing, its
program and last statement. From there: "Cancel mine", "Terminate that one"
(after confirmation) and "Show the chain". With an open transaction that holds
others back, "You are blocking … sessions" appears, with Commit and Rollback.
A progress percentage is shown only if the server reports it. The check uses a
separate connection. Waits are read on PostgreSQL, MySQL, MariaDB, SQL Server,
Oracle and H2.

<a id="7-strumenti"></a>

## 7. Tools

The tools are in **Tools**. They work on the connection selected
in the navigator, or on that of the active editor. Long operations appear in
**Window › Background tasks**, where you can cancel
them.

<a id="copiare-ed-esportare-tabelle"></a>

### Copying and exporting tables

![The table copy](assets/transfer-light.png)

To copy tables to another database:

1. Choose **Tools › Copy tables between databases…**.
2. Choose the «Source schema» and tick the tables.
3. Choose the «Target connection» and, if needed, «Target catalog» and
   «Target schema». Empty means the default schema.
4. Choose the «Rows per batch» and whether to leave «Create missing tables»
   ticked.
5. Press «Columns» to see what it will do: which tables it creates and which
   columns it does not copy.
6. Press «Copy».

The tables it creates use the types of the target engine, with the source
precision where the engine reaches it. If a value does not fit as it is, for
example a decimal with too many digits, the copy tells you before writing it:
with «OK» it is truncated, rounded or converted, with «Cancel» the rows of that
table are not copied. A table that already exists keeps its own types, with
no questions, except for dates and times with more than nine decimals of a
second that do not fit: the copy asks, and with «OK» truncates them. The same goes for «Copy table to…» in the navigator.

If the target is in manual commit, the transaction stays open at the end:
commit to confirm.

To export several tables choose **Tools › Export several
tables…**. Choose «Schema», «Format» and «Folder», tick the tables and press
«Export». The client writes one file per table. «Schema» starts from the
current one of the connection, as in «Database documentation».
If the folder already has files with those names, the client lists them before
writing: you can replace them, use other names or cancel. A saved task replaces them
without asking.

<a id="copia-anonimizzata-per-lo-sviluppo"></a>

### Anonymized copy for development

To have part of the production database in development without the
personal data:

1. In the navigator, right-click a table and choose
   **Anonymized copy…**.
2. Enter the «Filter (WHERE)», for example `citta = 'Milano'`, and the
   number of «Starting rows» (0 = all).
3. Tick «Include child rows» if you also want the rows that point to the
   chosen ones (a customer's orders), with the «Levels» and the limit of
   «Child rows per relation». The rows pointed to (the customer of an
   order) are always there: without them the copy would not be consistent.
   The virtual foreign keys declared in the grid count too.
4. Press «Preview». The client reads the source, with `SELECT` only, and
   shows the tables with their rows and why they are there, and the columns
   with the value they will have in the copy.
5. Check the columns. The sensitive ones (those in the masking rules, those
   with a name such as email, phone, IBAN, tax code, date of birth, and
   people's names) become fake values in the same format. You can change
   the choice for each column; «In clear (explicit choice)» copies the real
   value and is the only way to do so.
6. Choose the target: «Another connection» (with the schema) or «A local file» with
   the format and the file.
7. Press «Copy…». The confirmation shows the masked columns, those in clear
   by your choice and the SQL that will be executed. The default button is
   «Cancel»; «Write» copies.

At the end the «Report» says how many rows went into each table and which
columns were masked.

What stays consistent:

- The same value gives the same fake in all the tables of the same copy: an
  email used as a key, even a virtual one, still finds its row. If you mask
  a primary key, the foreign keys that point to it are masked in the same
  way.
- No fake value is one of the original values copied. Emails are on
  `example.com`, `example.org` or `example.net`; IBANs have the right check
  digits; dates shift by up to a year, forwards or backwards.
- The fakes come from a secret created for that copy and never saved:
  redoing the copy gives different values, and from the copy you cannot get
  back to the real values.

What you cannot do:

- Write to the source connection or to a read-only connection: they do not
  appear among the targets.
- A local file, if the administrator's policy forbids export.
- A subset beyond «Total rows, at most»: the reading stops and tells you to
  narrow the filter or the child limit.

<a id="attività-salvate"></a>

### Saved tasks

A copy or an export of several tables can be saved and repeated.

1. In the copy or export window press «Save as task…» and give it a
   name.
2. To repeat it choose **Tools › Saved tasks…**, select the task
   and press «Run».

Tasks are saved without passwords. If one of their connections no longer
exists, the client says so.

An open «Tasks» window updates when you save a task. If the selected one has
changed or no longer exists when you press «Run» or «Delete», the client says
so and neither runs nor deletes anything.

- In composite tasks a step can use a connection group, a condition (`ok`, `failed`, `exists`, `${n} > 0`) and a repetition (`values`, `files`, `rows`, `group`) with `${item}`; there are steps to import, zip, run a program without a shell and send files by mail or SFTP to configured and enabled destinations. «Dry run» lists what it would do. If a script changes, the schedule can no longer write until you save it again. «Administration scripts…» offers read-only queries; «Connection groups» can read the shared server list of SQL Server. Tasks also have the “Compare schemas” and “Compare data” steps (they write the script without running it), “Documentation”, “Health check” and “Code analysis”, which write the report to the chosen file.

<a id="eseguire-uno-script-da-file"></a>

### Running a script from a file

1. Choose **Tools › Run script from file…** and the «File».
2. Choose whether to leave «Stop at the first error» ticked.
3. Press «Run» and confirm: the client says how many statements it will run.

At the end you see how many statements ran and how many failed.

<a id="backup-e-ripristino"></a>

### Backup and restore

Backup and restore use the database's own tools, which must be installed on
your computer.

| Database | Backup | Restore |
| --- | --- | --- |
| PostgreSQL | `pg_dump` | `psql` or `pg_restore` |
| MySQL | `mysqldump` | `mysql` |
| MariaDB | `mariadb-dump` or `mysqldump` | `mariadb` or `mysql` |

On PostgreSQL the restore tool is chosen from the content of the file, not
from its extension: `pg_restore` for the `custom` and `tar` formats of
`pg_dump`, `psql` for SQL files. Both stop at the first error.

The commands in **Tools** act on the place you used last: the
connection of the tab in front, if you are working there, or the one selected in
the navigator, if the navigator is the last thing you touched. The «Connection»
row of the window says which one.

1. Choose **Tools › Backup…**, or «Restore…».
2. The «Program» row says which tool will be used. If it is not in the
   `PATH`, set the «Tools folder».
3. Choose the «File».
4. Press «Back up», or «Restore» and confirm.

The tool's output appears in the window. The password is passed to it in the
environment, not in the arguments. A restore can overwrite existing
data. If the backup file already exists, the client asks before replacing it.

If the connection is open and the password is still in memory, you are not asked
for it again. Otherwise the window that asks for it says why.

On T-SQL engines **Tools › Backup…** opens the backup made by the server:
full, differential, log, file or filegroup, also copy only, to a file on the
server or to a URL with a credential already there. You can choose
compression, checksum, encryption with an existing certificate and
verification at the end. The statement is shown first and can be saved.
Without verification the backup is only written, not checked. Backup to URL
has not yet been tried on a real service.

On Oracle «Backup…» and «Restore…» open **Data Pump and RMAN**: export and
import, the DDL held in a dump file, jobs to suspend, resume or terminate,
RMAN scripts to save (you run them with your own `rman` program) and the
backup history. Files and logs are on the server. A Data Pump job goes on even
if you close the application.

Limit: for the other databases the client says there is no native tool for
this operation.

On T-SQL engines there is also point-in-time restore: in the navigator, from the connection menu, **Administration › Restore…**. Paths are the ones the server sees.

- **Backups**: shows the history kept by the server, or reads a file or URL; checks that it is readable and lists the files it contains.
- **Restore**: choose the point in time or the marked transaction. The client proposes full, differential and logs and, if one is missing, says which range is missing and how far you can get. By default it creates a new database with files in free paths. Overwriting saves the tail of the log first, lists the sessions, asks you to type the name and is off on PROD. You can also leave the database waiting for more logs, or restore only filegroups or pages (pages have not been tried on a real server yet).
- **Snapshots**: create, drop and revert to a database snapshot. Reverting breaks the log backup chain: a full backup is needed afterwards.

Every statement is shown first and runs only after you confirm; nothing is restored in read-only mode. On managed services that do not allow these commands the window says so and does not offer them.

On Oracle the RMAN script can also be run with the `rman` program installed on this computer (**Run with RMAN…**): you confirm first, the password goes through standard input and not through the arguments, and the output appears in the window. When importing, **What will change…** reads the DDL in the file, without importing, and lists the tables that will be created, overwritten or skipped. A folder without privileges, or missing on the server, is reported before starting. A server backup can be saved with **Save as task…** and reopened from the saved tasks, where it must be confirmed.

<a id="sessioni-lock-e-dashboard"></a>

### Sessions, locks and dashboard

- **Sessions**: choose **Tools › Monitoring › Server sessions**. «Refresh» reads them
  again; «Every … seconds» does it automatically. On a session, «Cancel
  query» or «Terminate session». Terminating a session makes it lose its
  uncommitted changes.
- **Locks**: choose **Tools › Monitoring › Lock monitor…**. You can tick
  «Refresh every 5 seconds».
- **Consumption** (Oracle and SQL Server): sessions also show program, host, memory, and the CPU, reads and writes between two refreshes. You can filter by column, group, choose the ranking and see the plan in use with «Show plan». The lock monitor has the «Blockers», «Costly queries» and, on Oracle, «Long operations» tabs. The view over several nodes of an Oracle cluster has not been tried on a real cluster.
- **Dashboard**: **Tools › Monitoring › Server dashboard…** shows «Active
  sessions», «Transactions per second» and «Reads per second» over
  time.
- **Server health**: **Tools › Monitoring › Server health…** gathers a
  connection overview, indicators with thresholds, waits, checks,
  parameters and reports, a comparison between two servers and the error
  log. Periodic readings are off until you turn them on; alerts only arrive
  while the window is open. A check that cannot be done is shown as “not
  run”, with the permission needed. Each check reports one problem per row
  found: free space below 10 % (connections above 80 % of the maximum where
  space cannot be read), safeguards turned off, administrators and weak
  passwords, invalid objects, missing backup or older than 7 days, sessions
  blocked for over a minute.

Limit: not every database offers sessions, locks or statistics. In that case
the client says so.

From the selected session, **Trace…** (Oracle) turns the trace on for a maximum time, follows statements as they arrive (some may be missed) and opens the trace file from the server or from your computer, with totals, waits and plan per statement. The trace stops when the time is up and when the app closes; if it stayed on, the command to stop it appears at the next connection. On T-SQL engines **Record events…** starts recording that session.

The **History** tab shows the saved readings of an indicator over a chosen interval; **Go to** (or a click on the chart) opens sessions, files, event recordings and missing indexes; in the log, selecting a known error shows its explanation. Checks can be scheduled from the **Scheduler** (“Health checks”), also as a system job, or run from the command line with `--cli run --health <connection> [--report file.html]`.

<a id="job-del-server"></a>

### Server jobs

For Oracle and SQL Server, **Administration → Server jobs…** (also from the jobs folder in the navigator) shows the jobs that run inside the server. They are not Deer Client's scheduled tasks, which run on your computer.

- The filterable list gives last outcome, duration, next run, owner, category, repeated failures and why a job will not run. “History” shows the runs step by step, with the server message and the steps that did not run.
- You can enable, disable, start (in SQL Server also from a step), stop and delete; you create and edit with a form, including steps and schedules. Every command is shown first and runs only if confirmed. In read-only mode you can only look.
- “Full script” recreates the job; “Overlaps” lists the jobs that collide in their next runs. Operators, alerts, mail log, chains and DBMS_JOB jobs can be viewed in **Server lists…**.

"Other objects…" creates and edits operators, alerts (with the operator to notify or the job to start), mail accounts and profiles and, on Oracle, programs, schedules, job classes, windows, chains with steps and rules; a DBMS_JOB job can be moved to the Scheduler. Every command is shown first; the mail password stays masked and the test message is sent only after the confirmation that shows the recipient.

<a id="utenti-ruoli-e-permessi"></a>

### Users, roles and permissions

In “Administration”, on the **Users and roles** tab, you create, edit and drop users and roles. When editing, built-in roles are in a separate group; a role the window does not show is never touched.

- **Permissions…** lists effective permissions, with the roles they come from and the deny that cancels them. Owner and superuser rights are not counted.
- From there you grant, deny (where the engine has denies) and revoke, compare two users and create one like another. The password is never copied.
- Where the engine has them, there are server logins, users without a login, profiles, quotas and role members.

Every command is shown before it runs. If the server shows only some permissions, the window says so.

In the T-SQL engines permissions also include server permissions, and the login list has **Other users and roles…**: users without login, server roles and application roles. On MySQL and MariaDB **Permissions** shows effective permissions (global, database, table, column and routine) and lets you grant and revoke them. The permissions tab of an object also shows denials and column permissions.

<a id="spazio"></a>

### Space

On Oracle and SQL Server, “Administration → Space…” shows files and containers (tablespaces and filegroups) with size, used and free space, autogrowth and maximum. “What fills it” lists the largest objects in the container; on Oracle “File map” shows the last extents, the ones that stop the file from shrinking. Other tabs report the log, temporary database, undo and temporary space.

Picking a data file shows a forecast of when the container will be full, with its margin of uncertainty. It uses the history recorded by the app (Analysis → Growth): with fewer than 7 days recorded over at least one week there is no forecast.

You can add, enlarge, shrink and remove files, change autogrowth, create tablespaces and filegroups, choose the default one and make them read-only. On Oracle the “Rebuild” tab prepares a script that moves or rebuilds tables, indexes and LOBs. Every statement is shown first and runs only after confirmation; on read-only connections the actions are absent.

On Oracle the **Optimizer statistics** tab gathers the statistics of a table (sample, histograms), locks them, exports them to the `DC_STATS` table, imports them back or restores them from history; every action is shown and confirmed. The rebuild list also includes single partitions of tables, indexes and LOBs.

<a id="misura-e-piano-di-manutenzione"></a>

### Measure and maintenance plan

With a server that speaks T-SQL, the entry “Measure and maintenance plan…” of a connection, schema or table opens a window that reads nothing until you ask. In the “Indexes” tab, “Measure” reads fragmentation and, with the sampled or full scan (after a cost warning), page density; “Stop” cancels it. Every index gets a proposal with its reason, based on the thresholds you choose. You can rebuild (also online, resumable, with a fill factor), reorganize, disable, pause and resume.

The “Statistics”, “Compression” and “Checks” tabs list statistics with age, sample, modifications and histogram, estimate compression and check integrity without offering repairs. The “Plan” tab composes the steps, with order, time limit and excluded objects, and saves them as a script, an app task or a server job. Every change shows the SQL and asks for confirmation; on read-only connections only the reads remain.

The measurement also covers heaps (tables without a clustered index, which can only be rebuilt) and columnstore indexes, for which the percentage is that of deleted rows. The plan can start with a **Full database backup** step, written to the server backup folder.

<a id="deadlock-già-avvenuti"></a>

### Past deadlocks

Choose **Tools › Monitoring › Deadlocks…** to find out who blocked whom. With a SQL Server connection the client reads the deadlocks the server still keeps; with **Open file…** it reads an `.xdl` report, even without a connection.

- Identical deadlocks form a single group, with how many times and over which period they recurred.
- **Diagram** shows processes, resources and waits, with the cancelled session highlighted. **Text** tells the same story and suggests remedies to consider, never applied.
- **Save file…** writes the report of the chosen occurrence. It contains the statements of the sessions: check it before sharing.

Limit: the server keeps only the latest events, and reading them requires the permission to view the server state. Reading changes nothing.

<a id="piani-del-server"></a>

### Server plans

On SQL Server the **Server plans** tab (the connection's **Administration** menu) shows the plans kept by Query Store, which must be on, with state, last run and measurements.

- **Force on the server** and **Unforce** show the statement and run it only after confirmation. **Check** tells which plan the query used last.
- For each forced plan you can write a **Note** with reason, measurements and check date: on that date Deer Client reminds you at startup. Notes stay on this computer.
- **Forced plans only** lists them all; those the server cannot apply are in red with the reason, which appears after the query has run again.
- The other tabs apply hints to a query without changing its text (SQL Server 2022 or Azure), manage plan guides and show recommendations with the proposed script. Automatic correction is turned on only with its button.

Opening the tab changes nothing; in read-only mode you can only look. Other engines do not have this tab yet. The plan comparison in the editor, “Keep the plan for comparison”, changes nothing on the server.

**Databases and server.** From the connection menu, **Administration › Databases
and server…** (or **Server parameters…**), where the database allows it, you
create, rename, drop, take offline and online, switch to single user, detach and
attach a database, change its properties, and read and change the server
configuration. Before running you see the command, the inverse command, whether a
restart is needed and the sessions that will be closed.

To drop you have to type the database name. On PROD environments destructive
actions stay off until you enable them in the window. A database left in single
user mode is reported, with the «Reopen to everyone» button.

A database left in single user mode is also reported at connection time, with the command to reopen it. In an Oracle cluster you choose whether a parameter applies to all instances or to one. **Query history** lets you compare before and after a compatibility change.

With Oracle the same tab uses SQL Plan Management (`DBMS_SPM`). A known plan can be fixed, enabled, disabled, dropped, verified and accepted only if it performs better, always after the statement has been shown. “Cached plans” loads a plan from the shared pool, or applies the plan of a variant to the original query without changing its text. “Export plans…” and “Import plans…” move them to another database through a staging table; existing outlines can be browsed.

The “Advisors (licence)” tab offers the query advisor, SQL profiles and advice on indexes, materialized views and partitions. They require Oracle's paid packs: it is enabled only after you state, for that connection, that you have the licence; the choice can be revoked and the `forbidLicensedDiagnostics` policy forbids it. Scripts open in the editor and never run by themselves.

<a id="eventi-del-server"></a>

### Server events

**Tools → Monitoring → Server events** (T-SQL engines) records on the server what arrives from every application. **Quick start** answers a question: queries over one second, errors, blocking, statements of one session. **New** and **Edit** choose events, fields, filters, target and limits.

- Every command is shown first and confirmed; on read-only it does not run. System sessions cannot be edited or deleted.
- A recording stops at the time or event limit, or when you close the window; if the connection drops, the next one shows a warning with the command to stop it.
- Data is read again every 2 seconds; you can filter, group and export it to CSV. If the server discarded events, totals are marked as not complete.
- Values written in statements stay hidden until you choose **Show values**; they still remain in the server memory and files.
- **Open a server file** reads an event file through the server.

The VIEW SERVER STATE and ALTER ANY EVENT SESSION permissions are required. On Azure SQL Database sessions are per database, with the VIEW DATABASE STATE and ALTER ANY DATABASE EVENT SESSION permissions.

<a id="cifratura-chiavi-e-certificati"></a>

### Encryption, keys and certificates

On SQL Server, **Administration › Encryption, keys and certificates…** shows which databases are encrypted, with which certificate, and lists the keys and certificates of the connection's database and of `master`.

- Every certificate that has expired or expires within 90 days has its warning, as does one with no copy on record. If the server does not say whether a copy exists, the window says “not known”.
- **New key…** creates a master key, certificates, asymmetric and symmetric keys; **Back up…** copies the master key or a certificate to files on the server. The SQL is shown first, with passwords hidden, and runs only after you confirm.
- **Read protected columns…** reopens the connection with a PKCS12 key store (Always Encrypted): off by default, tabs and grids show “CLEAR COLUMNS”, every way out for the values (copy, export, transfer, comparison) asks for confirmation, scheduled tasks and assistants refuse it and variable values are sent as parameters. While it is on you can create column keys and encrypt existing columns, in one verified transaction.
- **Encrypt a database…** enables TDE only after the certificate copy has been reopened on a test server.

Limit: secure enclaves are not available.

<a id="istanza-repliche-redo-e-archivio"></a>

### Instance: replicas, redo and archive

On Oracle and SQL Server the connection menu has «Administration → Instance (replicas, redo, archive)…». Use «Refresh» to reload the views.

- Replicas: SQL Server availability groups, databases and listeners; role and lags of an Oracle standby, with the archive destinations.
- Oracle redo: groups, members and a grid of the log switches of the last 30 days by server day and hour.
- Archive mode, control files and recovery area, with a warning when it is nearly full or will fill within 24 hours.
- Pluggable databases: open, close, create, clone and drop; to drop one you type its name.
- SQL Server failover: only while connected to a synchronized secondary. There is no forced failover.

Actions are off until you tick «Enable administrative actions» in the connection; they stay off in read-only mode and when the policy forbids them. Each one shows the command and asks for confirmation. Oracle connections also have the «Administrative role» (SYSDBA or SYSOPER), always shown next to the environment. Instance startup and shutdown and switching the current pluggable database are not available. Standby and availability group views and actions have not been tried on replicated servers.

With actions enabled, **Shut down instance…** and **Start instance…** (Oracle, SYSDBA or SYSOPER role) show the steps and ask for the password and the connection name; shutdown lists the sessions it will interrupt and closes the connection without reconnecting. “Use in an editor” prepares the pluggable database switch, and the views can refresh every 10 seconds.

<a id="offuscare-il-codice-di-oracle"></a>

### Obfuscating Oracle code
«Administration → Obfuscate code…» uses the server's package to make procedures, functions and type and package bodies unreadable; specifications only if you choose them. Obfuscating is not encrypting.

First each object's source is saved to a new folder and read back; only what matches goes to the preview and confirmation, and the output reports each object's outcome. «Obfuscate to file…» instead writes the obfuscated .plb files without changing the database.

<a id="risorse-del-server-e-carichi"></a>

### Server resources and workloads

On Oracle and SQL Server «Administration → Resources and workloads…» shows plans or pools, groups, limits, assigned sessions, usage and, on Oracle, time windows and services.

Every change goes through preview and confirmation; the reverse command opens in the editor before you change anything.

You can also change several limits or users at once, check where a user would end up without activating anything and, on SQL Server, create and activate the classifier function (activated only if it returns an existing group).

<a id="gruppi-di-dischi-asm"></a>

### ASM disk groups

On Oracle «Administration → ASM disk groups…» shows groups, usable space including redundancy, disks with errors, files, aliases and rebalance. Support has not yet been tried on a real ASM.

Adding and removing disks, changing the power and creating groups go through preview and confirmation; removal is blocked if there is not enough space.

There are also a failure group tab, mount, dismount, attributes, dropping an empty disk group, and the redundancy of a new group. For the ASM instance choose the SYSASM role in the connection; without ASM the menu entry is disabled.

<a id="sistema-del-server-via-ssh"></a>

### Server system over SSH

«Administration → Server system…» uses the SSH tunnel of the connection to read CPU, memory, disks, network, processes, system logs and crontab on a Linux server. The commands are fixed, read-only and shown; the search filters the lines read.

Enable the feature in the connection («Read the server system over SSH»); the `forbidSystemAccess` policy forbids it. You can follow logs live, search a whole log, read some configuration files, watch the trend of CPU, memory, disks and network, jump from a process to its session and edit the crontab: you see the differences before saving, the previous copy stays on this computer and a crontab changed by others is not overwritten.

<a id="oracle-apex-e-ords"></a>

### Oracle APEX and ORDS

On Oracle «Administration → APEX and REST services…» shows workspaces, applications, pages, REST schemas, modules, handlers and roles of the connected schema.

Code search and export open the query in the editor; changes to services go through preview and confirmation.

The navigator shows folders for APEX workspaces, applications and pages when APEX is present. The export and a module script can also be saved to files; "Try the address…" calls a REST handler with method, parameters and body, asks for confirmation for anything that changes data, is blocked for those methods on read-only connections and by the `forbidRestCalls` policy, and keeps credentials only in the keychain.

<a id="aggiornamento-di-versione-di-oracle"></a>

### Oracle version upgrade

On Oracle «Administration → Version upgrade…» has a tab for each supported target (19, 21, 23): invalid objects, removed or deprecated features in the schema code, obsolete parameters and types, with replacement and source.

BLOCK marks what breaks, CHANGE what changes behaviour, NOT_CHECKED what could not be checked, such as obfuscated code and dynamic SQL. The analysis only reads and does not upgrade the server.

It is also available for SQL Server, towards 2019, 2022, 2025 and Azure SQL Database. Rules that cannot be read are reported as not checked; the report can be saved, compared with a previous one, and the object opens at the line. From the command line: `deer-client upgrade-check --connection name --target version --report file.tsv --previous old.tsv` (exit code 1 if there are blockers).

<a id="java-librerie-e-altri-oggetti-di-oracle"></a>

### Oracle Java, libraries and other objects
The tree has folders for libraries, operators, indextypes, clusters, dimensions, application contexts and Java objects, with DDL, dependencies, permissions and drop after confirmation; «Administration → Java and other objects…» lists them together, with compile and resolve.

- A Java source opens and is edited on its page: compilation errors lead to the line.
- «Load Java…» accepts .java, .class and .jar files up to 4 MB: first it lists what will be created or replaced. For binaries it uses the helper table CREATE$JAVA$LOB$TABLE.

<a id="file-di-rete-di-oracle"></a>

### Oracle network files
«Administration → Network files…» opens and saves tnsnames.ora, sqlnet.ora and listener.ora: it checks parentheses, keeps comments, shows the changed lines and creates the .bak copy.

- Each entry can be edited on its own, also with the HOST, PORT and SERVICE_NAME fields; files included with IFILE open from the list.
- The alias test, without credentials, tells apart undefined name, unreachable network, missing listener and unknown service.
- Listener status, start and stop use the installed lsnrctl, here or on another computer over key-based ssh, after confirmation.
- In the connection window «From LDAP…» and «From wallet…» fill in the URL. If the package has `ewallet.p12`, its password is asked there and goes to the credential store, apart from the database one. The SSO wallet (`cwallet.sso`) is not opened: it needs the oraclepki library.

<a id="edizioni-di-oracle"></a>

### Oracle editions
«Administration → Editions…» shows the edition tree, the current one, own or inherited objects and the differences from the parent. The tab's edition is written in the editor bar.

- The edition is chosen per connection («Edition» field) or per tab with the ALTER SESSION script; it survives a reconnection.
- Compiling an inherited object asks for confirmation: a copy is created in the current edition.
- The comparison script shows the code lines that differ between any two editions.
- Before dropping an edition the objects that are lost are listed. Enabling a user cannot be undone.

<a id="riorganizzazione-in-linea-delle-tabelle-di-oracle"></a>

### Online redefinition of Oracle tables
«Administration → Online reorganisation…» uses DBMS_REDEFINITION: for the chosen table, also in another schema, it checks requirements, privileges and space before creating anything, creates the interim table (tablespace, columns, partitions, compression) and copies data, comments and dependent objects.

- The jobs tab shows copy progress, sizes, changes waiting to be synchronised and the duration of the last synchronisation: they estimate the final lock.
- Jobs left halfway are reported at connection: they can be synchronised, finished or aborted.
- With errors on copied objects, finishing requires a separate confirmation.

<a id="oggetti-collezioni-e-cursori-di-oracle-nei-risultati"></a>

### Oracle objects, collections and cursors in results
An object, a collection or a CURSOR(...) column shows in the cell as a summary (type, number of elements, first values); opening the value explores it as a tree and copies it.

- Up to 100 rows or elements and 8 levels are read; what is cut is marked «@tagliato». Composite values cannot be edited.
- Collections open as a grid; «Flatten the composite column…» puts attributes in columns, to copy or save as CSV. It also works for arrays and structs of other engines.
- JSON export keeps the structure.

<a id="ripristino-di-oracle-a-un-istante"></a>

### Restoring Oracle to a point in time
On Oracle, «Administration → Point-in-time restore…» gathers restore points, the Flashback Database window, backup and redo coverage, tablespaces, pluggable databases and files.

- Normal and guaranteed restore points are created and dropped after a preview.
- The timeline draws backups, redo, points and the Flashback window, with the list below.
- A time or SCN outside the coverage produces no script.
- RMAN scripts (time, SCN, point, duplicate, tablespace, pluggable database, file) open in the editor. With administrative actions enabled they can also run with the RMAN installed on your computer (for the duplicate the auxiliary alias must be in the wallet).
- Before running, the objects changed after the chosen point are listed, and repeated in the confirmation.

<a id="replica-code-e-altri-oggetti-del-server"></a>

### Replication, queues and other server objects

On SQL Server and Oracle the "Administration" menu also has the server tool areas: views in tabs, reloaded with "Refresh", and actions that show the command and ask for confirmation, with the same rules as the instance window. Buttons that prepare a read or a script open the text in the SQL editor without running it.

**Replication** (SQL Server): distributor (which can be configured and removed), publications and articles, subscriptions with pending commands, agent errors and tracer token latency. You can create transactional, merge and peer-to-peer publications, filter rows and columns, choose different agent accounts (the password is masked and not saved), reinitialize and remove. “Full script” builds the script per server, without passwords.

**Availability groups** (SQL Server): prerequisites per database, adding and removing databases, replicas and listeners, synchronization, backup preference and read routing. “Create the group across servers” uses one connection for the primary and one for the secondary: it checks the requirements on both, then runs the steps in order. After an error it resumes from the failed step; it gives the script per server and the commands to go back.

**Log shipping** (SQL Server): last backup, copy and restore with their delay and a warning past the threshold, errors, tail-log copy, switch to the secondary and removal. “Guided setup” prepares primary and secondary in one go, with an optional monitor server, after checking folders, recovery model and job service. “Which logs are missing” lists them by name.

**Data changes** (SQL Server): capture (CDC) and change tracking status per database and table, enabling and disabling, jobs with their delay, errors and warnings for tables whose structure changed. The changes of a range open as a query in the editor, from which they are exported: capture gives the values before and after, tracking only keys and operation. Columns masked on the server stay masked. A start already cleaned up raises an error instead of a partial list.

**Message queues**: on Oracle queues, subscribers, propagation and privileges; on SQL Server queues, services, types, contracts, routes, priorities, permissions and messages stuck in transmission with the reason. You can create, start, stop and drop queues, read messages without removing them, change permissions, activation, priorities and propagation, and get the scripts. Before purging or dropping, what will be touched is shown.

**Server objects**: on SQL Server server and logon triggers, endpoints, credentials, job proxies, backup devices and services; on Oracle database and logon triggers. They also have folders in the navigator. They are created, changed, enabled, disabled and dropped with confirmation, with scripts free of secrets. After creating or enabling a logon trigger a new connection is tried: if it fails you can disable the trigger from the connection still open. Stopping and restarting services show the sessions first.

**Memory**: consuming components, cached objects, granted and waiting memory grants and, on Oracle, the advice views for SGA, PGA, buffer cache and shared pool. Changing a parameter also shows the command to go back and tells whether a restart is needed.
Above the advice views a curve shows the server's estimate with the current point (if collection is off, the window says so). From objects in memory, plans and the shared pool you open the object or the query in the editor.

**In-memory tables**: consumption, hash indexes with chain length, native modules, candidates from observed usage and conversion obstacles; on Oracle the column store, a paid option, with priority and population status.
The script of a memory-optimized table includes hash indexes, bucket counts and durability; from the candidates you open a conversion script that copies into a new table, compares the rows and leaves the rename commented out. Table types can be scripted too; on Oracle you choose compression and single partitions.

**Tamper-evident tables**: ledger on SQL Server (creation, history with user, digest and verification) and immutable or blockchain tables on Oracle. Irreversible limits are listed before creation; a verification that did not run never appears successful.
In the navigator these tables are marked (ledger, immutable, blockchain) and the script of a ledger table includes its rules. Digest generation and verification have a step window, from which you save the outcome with date, server, digest and result.

**FileTable**: on SQL Server missing requirements, database enabling, creation, folder and file listing with size and dates, rename, delete and files in use.
"Browse files" lists folders and files with size and dates and uploads, downloads and deletes them as streams, with cancel: a downloaded file reaches the chosen folder only when complete, and overwrites and deletions are confirmed. On a Linux server or with FILESTREAM off the window says why.

**External code**: on SQL Server assemblies with permissions, trust and usage, linked functions, external languages, installed libraries and a smallest test. The app never lowers server security.
An assembly is registered, updated and exported from a file: first you see whether it is signed and, if the server would refuse it, why and how to fix it (the script that trusts it opens in the editor, it is not run). Linked functions and procedures can be created, and libraries are listed with their version.

**Management policies**: on SQL Server policies, conditions, targets and evaluation history with non-compliant objects; enable, disable and delete with confirmation.
Policies can be created (on a database property), renamed, edited and exported as a script to run on another server. On-demand evaluation runs on several servers, with separate results, expected and found value; it only reads, and database fixes are confirmed one at a time. Unsupported facets, targets or filters show as "not evaluated". They can also be created on tables, views, procedures, logins and the server surface area, with a filter on target names; evaluation and export take filters and category into account, and “Show the fixes…” lists them all before they are applied one at a time.

**Row rules**: security policies on SQL Server and PostgreSQL, with a per-user preview inside a rolled back transaction; on Oracle rules, column redaction (paid) and fine-grained audit.
Rules can be edited, read access granted or revoked, and "Inverse script" rewrites the starting situation. On Oracle there are policy groups, application contexts, enabling and disabling of redaction and audit, server edition and options; the per-user test is a script that uses a proxy connection, without the user's password. Before creating or changing a rule, the app counts read-only, with a time limit, the rows the predicate leaves: if there are none in a table that has rows, the confirmation warns that the rule could block everyone.

<a id="controlli-di-qualità-dei-dati"></a>

### Data quality checks

Rules say what must be true in the data; the client checks them when you
ask or at fixed times and warns you when one no longer holds.

1. Choose **Tools › Data quality…**.
2. «New set…»: give it a name and choose the connection to check.
3. «Add…» for each rule. Choose the «Check» and fill in the fields that
   stay enabled:

   | Check | What must be true |
   | --- | --- |
   | Not null | the column has no null values |
   | Unique | the column has no repeated values (nulls do not count) |
   | Range | the numbers lie between «Minimum» and «Maximum», bounds included; one of the two is enough |
   | Regular expression | every non-null value matches the expression in full (Java syntax) |
   | Foreign key | every non-null value exists in the referenced column: no orphan keys |
   | Freshness | the most recent value of the date column is at most N hours old |
   | Custom query | a query written by you that must return zero rows |

4. «Run now» checks at once. The «Last outcome» column says, rule by rule,
   «Passing», «Violated» with the number of violations, or «Error».
5. «Schedule…» chooses when to run them again: every day, on certain days,
   every N minutes or with a cron expression. The schedule also appears in
   **Tools › Scheduler…**, where «System job…» registers it with
   the system so that it runs with the application closed.

When a rule is violated or cannot be checked, a notification arrives at the
bottom right and stays in the notification center (the bell). The «History»
tab keeps the last 300 checks with the outcome of each rule.

**Reads only.** Rules never write: a custom query that is not a single read
(`UPDATE`, `DELETE`, two statements, `SELECT … INTO`, `FOR UPDATE`) is not
saved and does not run. The checks use a connection separate from the
editor's and do not touch your transactions. Counts go into the history and
the notifications, never the values read.

**Sharing the rules.** Each set is a `<nome>.quality.json` file, designed
for Git: a changed rule is a diff of a few lines. At the bottom of the
window, «Folder…» chooses where the files live, for example a folder of the
project's repository. If `deer-client.project.json` contains
`"quality": "<cartella>"`, when you open the project the client asks
whether to use it. «Import…» and «Export…» copy a set from or to a file.
Rules name the connection by id: with the connections of the project file
the id is the same for everyone.

From the command line: `deer-client --cli run --quality <insieme>` exits
with 0 if all the rules pass and with 1 otherwise (see [CLI.md](CLI.md)).

Limits: a rule with a regular expression checks at most 100 000 distinct
values and says so in the outcome; freshness needs a column that the driver
returns as an ISO date, a date and time or seconds since 1970, and without
a time zone it uses the computer's; renaming a set requires scheduling it
again. The reasons are in
[ADR 0017](adr/0017-regole-di-qualita-dei-dati.md).

<a id="lineage-delle-colonne"></a>

### Column lineage

«Where does this number come from?» and «what breaks if I change this
column?»: in the navigator, right-click a column, **Analysis › Column
lineage** (on a table or a view, **Column lineage** too).

- The chosen column is in the middle. On the left are the columns it takes
  its value from, through all the views in between, down to the tables; on
  the right the columns that take their value from it and the procedures,
  triggers and scripts that read it.
- A dashed line is a condition (`WHERE`, `JOIN`, `GROUP BY`): that column
  decides which rows exist, not the value. «Show conditions too» hides
  them.
- A click on a column puts it in the middle; a double-click opens the view
  or the procedure where the step is written. The «Find a column» field
  narrows the list.

The same lineage opens from the **impact analysis** of a column («Column
lineage…» button), which now also lists the columns derived several views
further on, and from the **table designer** («Lineage» button on the
selected column).

The client reads the source of the views, procedures, functions, triggers
and packages of the schema and the `.sql` files in the scripts folder.
Limits: dynamic SQL (`EXECUTE`) is not read; in procedures it follows the
variables filled with `SELECT … INTO`, with an assignment or with a
cursor, not records and collections; PostgreSQL, Oracle and SQLite have
their own grammar, the other databases are read with the closest one. If
a text has syntax errors the window says so: there the lineage may be
incomplete.

<a id="mappa-delle-chiamate"></a>

### Call map

In the navigator, **Analysis › Call map** on a procedure, function, trigger, package, table or view opens a tree of what the object uses or of who uses it; the same map opens from the **Dependencies** tab, where a double click (or Enter) opens the chosen object.

- Branches are read one level at a time, when you open them; “Cancel reading” drops the read in progress.
- An object already present above itself is marked as a cycle. Double click or Enter opens the object, Delete hides the branch, “Export…” saves the open branches to a text file.
- “Dynamic SQL” warns that the routine runs statements built as text: its dependencies may be incomplete.
- Dependencies between routines exist in Oracle, SQL Server and PostgreSQL (SQL-standard bodies only, from 14); other engines say so.
- Before saving a changed signature or renaming a procedure or function, the confirmation lists who uses it.

<a id="costruttore-di-query"></a>

### Query builder

Choose **Tools › Query builder**: a tab opens on the selected
connection.

1. Drag a table from the «Tables and views» list (or from the navigator)
   onto the canvas, or double-click its name. «Filter the tables» narrows
   the list.
2. Tables joined by a foreign key are linked by themselves. For another
   join drag a column onto a column of another table; a right-click on the
   line changes the type of the join or removes it.
3. Tick the columns to read. No column ticked means all of them (`*`).
4. Below, in the «Columns», «Conditions» and «Sort and limit» tabs, choose
   aggregations and labels, the `WHERE` conditions, the sort order,
   `DISTINCT` and the limit.

The SQL is written as you draw, with the quoting and the limit of the
database. «Open in SQL editor» brings it into an editor: the builder runs
nothing. «From SQL…» does the opposite: you paste a `SELECT` and, if the
builder can draw it, it goes back onto the canvas; otherwise it stays
read-only and the window says why (for example `CROSS JOIN`, `USING`
or a subquery in `FROM`).

Until you type the value, a condition on a non-text column is left out of the SQL.

**Conditions and changes.** Each condition is linked to the previous one with `AND` or `OR`, parentheses open and close at its sides and with a function (`SUM`, `COUNT`…) it goes into `HAVING`. A subquery is written as an expression. «Create view…» brings into the editor a `CREATE VIEW` with the drawn query. «Prepare change…», with a single table, writes `INSERT`, `UPDATE` or `DELETE`, shows how many rows it affects now and opens it in the editor, where the usual confirmations apply.

- The builder also draws `EXISTS`, `NOT EXISTS`, `NOT IN` and queries joined with `UNION` (you choose the part); right-click on a view in the list opens it in the diagram. On a table, «Linked grids» shows on several levels the rows linked to the selected one, with a savable layout and export to JSON or XML. Rows can be edited, added and deleted where the table has a key: “Save changes…” shows the statements and saves all levels in a single transaction. A condition or a group can be negated with `NOT`, and “Draw subquery…” opens the subquery in its own builder.

<a id="confrontare-i-dati-di-due-tabelle"></a>

### Comparing the data of two tables

Choose **Tools › Data comparison…**.

1. In «Left (the reference)» and in «Right (to align)» choose the
   connection and a table, or write a query. The two sides can be on
   different connections.
2. «Key columns» comes from the primary key of the left table; you can
   change them, separated by commas. A table without a primary key asks
   for them.
3. Press «Compare». The two sides are read in chunks, sorted by key;
   «Stop» interrupts.

The columns that the two sides have in common are compared, with the same
name regardless of case. If one side has others, next to the outcome you read
how many and which were not compared, for each side; if the key is the only
common column, only the presence of rows is compared. The same notice is in
the sync script and in the HTML report.

At the end the window says how many rows are only on the left, only on the
right, different and equal, and the grid shows the differences with the
changed cells highlighted. «Sync script…» prepares the SQL that makes the
right side equal to the left and shows it before running it: it runs only
if you confirm. «HTML report…» saves the comparison to a file.

Columns computed by the database are compared, but the script does not write
them and lists them at the top. If a row differs only there, no script can
make it equal, and the window says so before showing it.

- Between two connections of the same PostgreSQL, MySQL, Oracle or SQL Server engine the comparison first uses fingerprints computed by the server. Resume also works after closing the window. In linked test data «Generators…» chooses the generators column by column, saved in the project. On PostgreSQL, MySQL, Oracle and SQL Server (with snapshot isolation allowed) the tables of each side are read as of the same instant and the summary says so; Oracle and SQL Server also compute fingerprints on the server, from the bytes of the values.

<a id="dati-di-prima-e-cestino"></a>

### Past data and recycle bin

From a table's menu, **Recovery: as it was at…** reads the data at a past
moment. It works on Oracle and on SQL Server tables with system versioning.
Reading changes nothing and also works on read-only connections.

- Pick date and time and press “Show past data”. The window states the time
  zone used, the matching time on the server and how far back you can go.
  On Oracle you can also type an SCN.
- “Compare with now” lists deleted, added and changed rows. “Script for
  selected rows” opens in the editor the SQL that puts them back, without
  running it.
- “Row history” shows the versions of the selected row, with their time
  and, on Oracle, the operation.
- On SQL Server you can turn system versioning on, change it and turn it
  off, with the months of retention. Turning it off stops point-in-time
  reads and leaves a period without history.
- On Oracle “Rewind the table…” checks edition and row movement and lists
  the triggers and foreign keys involved.

On Oracle a schema's menu has **Recycle bin…**: original name, date and
space of dropped tables, restore even under a new name, permanent deletion
of one or all. Foreign keys are not recovered. Every command is shown first
and asks for confirmation.

On Oracle **Search the redo logs…** finds the changes to a table in a period, also for one user only, and opens the inverse SQL in the editor without running it. It needs the `LOGMINING` privilege and the logs of the period still available; without supplemental data the SQL may be incomplete, and the app says so without enabling it. In the T-SQL engines history tables are marked in the navigator.

<a id="più-insiemi-di-righe-e-prove-collegate"></a>

### Whole schemas and linked samples

**Tools > Compare many tables** compares a group of tables of two connections. **Load tables** pairs them by name; the pairing can be corrected, and each table has its own key, filter, excluded columns and tolerances. Rows of each table are counted and then values are read in key order. The overall result is «equal» only if every table is compared and equal. **Resume** continues a cancelled comparison without reading finished tables again, as long as the window stays open. The script covers the selected tables, follows the order of foreign keys and runs only after confirmation.

Dates and times are compared in ISO form, numbers by value, text exactly: an empty string and NULL are different, except in engines that treat them as the same.

**Tools > Test data for linked tables** fills several tables, parents first. For each table you give the number of rows, or how many per parent row (as a total: distribution among parents is random). Look at the script, then confirm the insert. The project can be saved and reopened: with the same seed and the same starting tables you get the same rows. Nothing is generated on a production connection.

<a id="eseguire-una-query-su-più-connessioni"></a>
### Running a query on several connections

**SQL Editor › Run › Run on several connections…**, also on the right-click menu of the editor, runs the same
query on several instances, for example DEV, TEST and PROD, and compares the
results. It applies to the query under the cursor, or to the selected one.

1. Tick the connections, from at least two (at most a hundred). The list has those for the same
   engine as the editor.
2. Choose the «Reference» the others are compared with: at first it is the
   editor's connection.
3. Press «Run on all». Each connection runs on its own: a slow or failing one
   does not stop the others. «Stop all» and «Stop this one» interrupt.

For each connection the summary shows outcome, time, rows and comparison; the
rows that were read are in a tab with its name. The comparison ignores the order
of the rows, and lists separately the columns that only one connection has. To
see which rows change, select a connection and press «Differences…»: the data
comparison opens and asks for the key columns.

Good to know:
- only reads run: anything that changes data, or that the client does not
  recognise as a read, is not sent to any connection;
- where the engine allows it, as in PostgreSQL, the connection is read-only while
  the query runs: a function that writes gives an error. Elsewhere a function
  called by the query can still leave effects;
- at most «Rows per connection» rows are read (10,000 at first). If there are
  more, the summary says that the comparison covers the part that was read;
- times include the network, but not opening the connection: they are not a
  benchmark;
- the query uses a separate connection: it does not touch the transaction open
  in an editor, and does not see its uncommitted changes;
- parameters are asked once and apply to all; the schema chosen in the editor is
  used on all of them.

**Groups and merged grid.** In **Tools › Connection groups…** give a group a name, a color, its connections and their order. In the «Query on several connections» window the «Group» menu ticks them all, even across different engines. Once all are done, the «Merged grid» tab holds the rows of every server with a «Server» column, ready to filter and export; servers that did not answer and missing columns are written in the «Anomaly» column, in the export too. At most 500,000 rows are kept in total. A PROD connection is confirmed separately.

**Script on a group.** **Tools › Script on a group…** runs a script, changes included, on several connections or schemas, one at a time or with a maximum in parallel. On error it stops, continues or asks; with «Try on one first», if the first fails the others do not start, unless the rule is «Ask». Before starting it shows the plan and asks for confirmation, separately for PROD; read-only and policy apply to every connection. Each database has its own outcome and log, and «Retry failed ones» runs again only those that failed or were not run.

<a id="dashboard-personali"></a>

### Custom dashboards

Choose **Tools › Monitoring › Custom dashboards…**, or in the navigator,
right-click a connection, **Analysis › Custom dashboards**. A dashboard is
a grid of tiles; each tile has its own read-only query and shows it as a
number, gauge, bars, line over time, pie or table.

- «New…» creates a dashboard; «Templates» prepares one with the statistics
  of the server or of the tables.
- Turn on «Edit» to change the layout: «Add tile…», drag the title of a
  tile to move it and its bottom-right corner to resize it. From the
  keyboard: Alt+arrows moves, Shift+arrows resizes, Enter edits, Delete
  removes.
- A tile accepts a single `SELECT`: no writes, no `SELECT … INTO`, no
  `FOR UPDATE`. The client checks this before saving it. Each tile
  refreshes on its own interval, or with «Refresh».
- «Save» keeps the dashboard in the configuration folder; «Export…» and
  «Import…» pass it around as a JSON file.

<a id="mappa-percorsi-impatto-e-crescita"></a>

### Map, paths, impact and growth

In the navigator, right-click a connection, a schema or a table,
**Analysis** menu:

- **Database map**: one rectangle per table, as large as its rows, colored
  by how many foreign keys touch it. A click opens the table.
- **How do I join A to B?**: the shortest paths between two tables through
  the foreign keys, real and virtual, and the `SELECT` with the `JOIN`s of
  the chosen path, to open in an editor. Opened from a MySQL or MariaDB
  connection it sees all its databases: tables carry the database name in
  front, and two with the same name stay distinct. The map does the same.
- **Impact analysis**: what uses a table or a column: views, procedures,
  foreign keys, indexes, scripts and SQL templates.
- **Growth**: rows and size of the tables over time. Recording is off until
  you turn it on for the connection, and the data stays on the computer.

<a id="query-nel-codice-delle-applicazioni"></a>

### Queries in application code

**Tools › Queries in code…** looks for SQL statements in the sources of a folder (Java, C#, Python, JavaScript, COBOL, XML, SQL and scripts) without running them or touching the files. Every query has file, line and verdict: simple, complex, problem, invalid or incomplete (built from pieces), with the reason. “Open in editor” brings it to the editor, where you can ask for its plan. The report can be saved and compared with the previous one: `+` new, `~` changed, `-` gone. It may contain confidential parts of the code. Command line: `scan --folder dir`. The scan can be limited with “Only files” (glob patterns) and can also search binaries: only strings stored whole are found (inside the classes for jars), not encrypted or composed ones, and without a line. “Plans and indexes as a group…” reads the estimated plans of the chosen queries on the connection and suggests indexes, without running them. From the command line also `--include` and `--binary`.

<a id="stimare-lo-spazio-di-una-tabella"></a>

### Estimating the size of a table

In the navigator, on a table of Oracle, SQL Server or PostgreSQL, **Estimate size…** computes the space of the table and its indexes, now and after the chosen months. You can change rows, growth, fill factor, compression (compressed size as a percentage), LOB bytes per row and average lengths, proposed from statistics or, on SQL Server, from a sample. The formula counts rows per page, with a 30% margin; Oracle adds the `DBMS_SPACE` estimate. Missing or old statistics and insufficient free space are reported. Advanced compression may require a paid option. Nothing is created or changed. The estimate also opens from the table designer, before creating the object, with lengths taken from the declared types. For the indexes of an existing table Oracle also gives its own estimate, which uses the temporary plan table.

<a id="dati-esterni"></a>

### External data

From the connection administration menu, “External data” lists external tables, directories, data sources, formats, credentials and foreign servers, depending on the engine. The selected row shows the first rows, the count, the DDL and, on Oracle, the log and bad files. Commands are shown before running; columns can be detected from a sample file and corrected. File paths are those seen by the server. Before a command the app says whether a component or a permission seems to be missing. When a value cannot be converted, it shows the row and column first, if the server reports them. On Oracle the log and bad files open with the names written in the access parameters, and “File formats” lists those per table.

<a id="pacchetti-di-integrazione"></a>

### Integration packages

From the administration menu of a T-SQL engine, “Integration packages” browses the SSISDB catalog: folders, projects with versions and parameters, packages, environments and executions. You can deploy an .ispac file, restore a version, run and stop a package, read messages with errors first and create the job. Every command is shown first; sensitive values are never read. Before deploying, “Show differences” lists the parameters added, removed and changed compared with the project on the server; environment variables and references can be created; “Refresh every 5 s” follows executions, and error rows are shown in red.

<a id="proprietà-estese"></a>

### Extended properties Schema comparison reports differing properties and the script aligns them; documentation and schema script include them, with the “Extended properties” box to leave them out; from the search, “Show in navigator” takes you to the object.

From the administration menu of a T-SQL engine, “Extended properties” lists the database properties with their object, value and type. You can search them by text, add, edit while keeping the type and delete them, always seeing the command first. The DDL of tables, views and routines includes them.

<a id="modelli-analitici"></a>

### Analytical models

From the administration menu of a T-SQL engine, “Analytical models” connects over HTTPS (XMLA) to an analytics server: it browses databases, models, measures, dimensions, tables, partitions, roles and sessions, and runs DAX and MDX queries. Processing, backup and restore ask for confirmation and are absent on read-only connections. The editor highlights DAX and MDX, numeric columns are aligned and sorted as numbers, roles can be changed (members and permission, filters kept), deleted and obtained as a TMSL script, and the sign-in can be remembered in the keychain.

<a id="server-dei-rapporti"></a>

### Report server

From the administration menu of a T-SQL engine, “Report server” connects to the portal over REST on HTTPS: folders, reports, data sources, permissions, schedules and subscriptions with the outcome of the last run. A report is downloaded with its parameters in the chosen format. Changes are made on the JSON content, with confirmation; read-only connections cannot write. “Executions” shows date, user, outcome and reason from the ExecutionLog3 view (failed only, or for one report or subscription); schedules and subscriptions have a guided form; sections the server does not offer are disabled; the sign-in can be remembered in the keychain and policy restrictions apply.

<a id="database-t-sql-nel-cloud"></a>

### T-SQL database in the cloud

From the administration menu, “Cloud database” shows server and database network rules, service level, usage against limits, operations and geo-replicas. Rules, level, replicas and failover are changed after seeing the command; costs, overly wide rules and failover have an extra warning. When the network rules refuse a connection, the message gives the address and the rule to run, without creating it. With enterprise sign-in, “Cloud management service” lists, creates, changes and deletes elastic pools, failover groups and server network rules (useful even when the database refuses the connection) and shows managed instances and links; every request is shown first, with the cost warning.

<a id="prove-di-carico"></a>

### Load tests

**Tools › Load test…** runs the queries of a scenario with several users at once. The scenario is a text: `utenti=1,10,50` (user steps), `durata`, `riscaldamento` (warm-up, seconds), `pausa` (milliseconds), `massimo` (session cap), `modifiche=annulla` (rollback) or `conferma` (commit), then one `--- name peso=80` section per transaction. The report gives transactions per second, percentiles and errors by type; it can be saved and compared with an earlier one. The test never starts on PROD, nor with changes on a read-only connection. Command line: `load --scenario file --connection name`. With `parametri=` (a CSV with headers or a read query) the `${column}` placeholders take the values of a random row on every transaction. The report also holds the server parameters that differ from the default and, after the warm-up, its indicators, so the comparison shows what changed. “Ready-made load…” prepares a transactional or analytic scenario and the script for the tables with generated data: it is not an official benchmark.

**Tools › Replay workload…** replays a recorded workload on the chosen connection: the CSV export of server events or a `session,time,sql` CSV. You pick the origin connection, which must point to a different database; it never starts on PROD. Each session keeps its order and pauses, also at a different speed. Statements without values or incomplete are counted and listed. Writes are sent only after ticking the box and confirming; a read can also call functions that write. The report holds no values, can be saved and compared with an earlier one. The workload can also be read from a session trace file or from the origin's plan cache, with a note of what is missing. “Save workload…” writes it as CSV, optionally with masked values. The comparison also reports changed estimated plans.

<a id="8-assistente-ai"></a>

## 8. AI assistant

The assistant generates a query from a request in natural language, and
explains a query. It is off until you choose a provider.

<a id="configurare-provider-e-chiave"></a>

### Setting up provider and key

1. Open **Preferences › AI assistant**.
2. Choose the «Provider»: «Anthropic», or «OpenAI-compatible (local servers
   too)». «None (assistant off)» turns it off.
3. Enter the «Model» and, for an OpenAI-compatible service, the «Service
   URL».
4. Paste the «API key» and press «Save key».

The key goes in the system credential store, never on disk in clear
text. «Clear key» removes it.

Limit: a plain `http://` address with a key is refused, except to your own
computer.

<a id="generare-e-spiegare"></a>

### Generating and explaining

In the editor's **AI** bar, enter a question and click «Ask». The bar
automatically selects the tables to describe and shows the question and
schema in the preview. Click «Send» to send the text to the provider.
The bar sends table structures and their notes without data rows.

«Advanced…» opens a separate request. To generate a query in the
advanced dialog:

1. In an editor choose **SQL Editor › AI assistant…** (Cmd+Shift+I,
   Ctrl+Shift+I).
2. Describe the query you need.
3. In «Tables to describe» tick the useful tables. When it opens, none is
   ticked.
4. Read the «Exact text that will be sent to the provider».
5. Press «Generate SQL».

The query enters the editor at the cursor, after a comment that flags it.

It stays a statement of its own: the previous one gets the `;` if it lacks it.

To explain a query, select it in the editor, open the assistant and press
«Explain query». The explanation appears in «Answer». «Cancel» stops a
request in progress.

<a id="che-cosa-parte-e-che-cosa-non-parte-mai"></a>

### What is sent and what is never sent

In the advanced dialog, only what you see in the preview is sent:
- the instructions for the model;
- your request, or the query to explain;
- the name of the SQL dialect;
- for the ticked tables only: names, types, nullability and keys;
- the notes you wrote on those tables and on their columns
  ([Notes on objects](#note-sugli-oggetti)), except those of masked
  columns.

These are never sent:
- comments, default values and statistics of the tables; only «Optimize with
  AI» sends row counts and indexes;
- database passwords;
- rows of data, unless you ask.

To send rows of data tick «Include a few sample rows from the selected
tables». They are real data, at most five rows per table. The checkbox
applies to one request: it turns off after each send. Without a connection
in the editor no metadata is sent.

<a id="nulla-si-esegue-da-solo"></a>

### Nothing runs by itself

A generated query never runs by itself. You run it, after reading it. In
protected environments running it still asks for confirmation.

The reasons are in [ADR 0009](adr/0009-assistente-ai.md). What the provider
does with what it receives is decided by its own policy:
[PRIVACY.md](../PRIVACY.md).

<a id="provider-e-variabili-dambiente"></a>

### Providers and environment variables

In **Preferences › AI assistant** the «Provider» has these presets:

| Preset | Default address | Key | Key variable |
| --- | --- | --- | --- |
| Deer AI SQL | on this computer: Deer Client picks it | no | — |
| Anthropic | `https://api.anthropic.com/v1` | yes | `ANTHROPIC_API_KEY` |
| OpenAI | `https://api.openai.com/v1` | yes | `OPENAI_API_KEY` |
| Ollama | `http://localhost:11434/v1` | no | — |
| LM Studio | `http://localhost:1234/v1` | no | — |
| OpenRouter | `https://openrouter.ai/api/v1` | yes | `OPENROUTER_API_KEY` |
| Azure OpenAI | the deployment's address, plus «api-version» | yes | `AZURE_OPENAI_API_KEY` |
| Mistral | `https://api.mistral.ai/v1` | yes | `MISTRAL_API_KEY` |
| Groq | `https://api.groq.com/openai/v1` | yes | `GROQ_API_KEY` |
| Google Gemini (native API) | `https://generativelanguage.googleapis.com/v1beta` | yes | `GEMINI_API_KEY` |
| OpenAI-compatible | the address you enter | optional | — |

**Deer AI SQL** is Deer Client's own model, `deer-ai-sql-1`: it writes, fixes
and explains SQL for PostgreSQL, SQLite, MySQL and MariaDB and runs on this
computer, so requests and schema never leave it. Choose it and press
**Download model**: Deer Client shows what it downloads (the model, 3.4 GB,
Apache 2.0 license, and the llama.cpp engine, MIT license), checks each file
against its SHA-256 fingerprint and starts it with the first request, on
`127.0.0.1` only. It needs about 4 GB of free memory. The engine exists for
macOS on Apple Silicon, Windows and Linux (x64 and ARM64); not for Intel Macs.
A `llama-server` you already have is used through the
`DEER_CLIENT_LLAMA_SERVER` variable. To use it, press **AI** next to Run in the SQL editor, the bar shows which **Database** it answers about, and you change it there; then type the question (for example «how many orders each customer placed») and press Enter: the query goes into the editor and does not run by itself. Deer Client picks the tables; with **Advanced…** you pick them. **Fix** checks the query at the cursor by asking for its plan, without running it; if the database rejects it, the AI fixes it, Deer Client checks it again and puts it in place (Undo to go back). Typing «fix» in the bar does the same.

«Refresh list» asks the service for its models, if it allows that. «Reads
images» and «Tool use» say what the chosen model can do.
GitHub Copilot is not there: access to it goes through an OAuth that is not ours.

Provider and key can come from the environment, for example in a managed
installation: `DEER_AI_PROVIDER` (the preset's identifier: `anthropic`, `openai`,
`deer-ai`, `ollama`, `lmstudio`, `openrouter`, `azure-openai`, `mistral`, `groq`, `gemini`,
`openai-compatible`), `DEER_AI_MODEL`, `DEER_AI_BASE_URL`, `DEER_AI_API_VERSION`
and `DEER_AI_API_KEY`, or the preset's variable from the table. The provider
chosen in the preferences takes precedence over the environment; a key saved
in the credential store takes precedence over the variable.

<a id="il-pannello-ai"></a>

### The AI panel

**SQL Editor › AI panel** (Cmd+Alt+I, Ctrl+Alt+I) opens a conversation per
connection to the right of the editors. «⧉» moves it to a window of its own
and docks it back.

- Drag tables and views from the navigator into the panel: for a table, its
  structure is sent (names, types, nullability, keys), never rows. Drag a
  text file (up to 1 MB) to put it in the context. Each item is a label with
  «×» to remove it.
- «Image…» attaches an image to the next message, if the model reads
  images (up to 5 MB).
- The answer arrives in pieces; «Stop» stops it and keeps the text received.
- If no answer arrives (an error, or «Stop» before any text), the question goes
  back into the field, with its images, only in the conversation it was sent
  from; it is not sent again by itself. If the field already holds something
  else, it waits until the field is free.
- An SQL block in the answer has «Insert into editor» and «Copy». There is
  no «Run»: the query enters the editor with a comment, and you run it.
  The comment names the model that produced the answer, even if you
  switch models later. If the model is unknown, the comment omits its name.
- «What is sent» shows the exact text of the next request; very long lines
  are broken on screen only.
- «Saved prompts» puts a prompt from the preferences in the field, with
  `{selection}`, `{table}` and `{dialect}` filled in. It does not send it.

If the model uses tools and tool use is ticked in **Preferences › AI
assistant**, the model can ask for the structure of a table, a few sample
rows (at most five) or propose a query. Each request appears in the
conversation with «Allow» and «Deny»: without your click nothing is sent,
and rows are sent only with the click on that request. A proposed query is
not run.

Conversations are kept in memory. With «Save conversations on this
computer» they are saved in the data folder, in `ai-chats/`, without the
images; unticking it deletes them.

<a id="---ai-nelleditor"></a>

### `-- @ai` in the editor

Write a line `-- @ai elenca i clienti di Londra` and, with the cursor on
that line, press Cmd+Alt+K (Ctrl+Alt+K). The proposed query appears below
the line as a suggestion: Tab accepts it, Esc rejects it. What is sent is
the request, the dialect and the AI panel's context for that connection.
Nothing is run.

<a id="query-nel-tempo"></a>

### Queries over time

**Slow queries › Over time…** compares two periods to find what changed.

Tick «Take snapshots of this connection»: Deer Client reads the counters at intervals, only while it is open and the connection is active, and saves them on this computer without the values written in queries. Where the server keeps a history (SQL Server with Query Store, Oracle with AWR, which needs a licence) you can use it instead of snapshots.

Choose the periods and press «Compare»: you see regressed, new, plan changed and more frequently run queries. The chart marks server restarts and spans without data. Set the maximum age and space at the top; «Delete all» removes the snapshots.

<a id="correggi-con-lai"></a>

### Fix with AI

When a statement fails, «Fix with AI» appears above the editor. The window
shows what is sent: the statement, the error message and the structure of the
tables the statement names. After «Send», «Show in editor» presents the fix
as a difference on the statement: Tab accepts it, Esc rejects it. If instead
the simulation cannot start until it is set up, for example with no model
chosen, «Settings…» takes its place.

To look at them all together open **Slow queries** and press «Analyse all»: Deer
Client reads the plan of each query in the list, without running it, for the 100
most expensive at most. At the top are the proposed indexes, each one only once
with the queries it would help; below are the queries by total time. Those whose
plan cannot be read stay in the list with the reason. «Cancel» keeps what has
already been read, «Export…» saves everything to a Markdown file. On Oracle the
plan is asked for in the schema the query ran in; PostgreSQL does not say it, so
the schema of the connection applies.

Choose an index and press «Effect on the queries…» to know what it would do
before creating it. On PostgreSQL with the `hypopg` extension Deer Client asks
for the plan of every query with and without the index: you see the cost before
and after, and how many queries get better, get worse or do not change. Clear
«Count» for the ones you do not want in the count. On the other databases, Oracle
included, the list shows the queries the index can help and those that write
to its table, without a cost «after».
This comparison neither creates the index nor runs the queries. The extra cost on writes
is not included.

*

**Administration → Analyze a group of queries…** collects queries from `.sql` files, views and routines, executed queries and cached plans, and passes them to the same analysis. “Estimated sizes” shows the space of each index and the indexes it would make redundant; with a limit in MB it also lists those left out. “Remember plans” and, after a change of statistics, parameters, version or database, “Compare with remembered plans” list the queries whose plan changed. For each index it also says how many writes of the group will have to update it. For each row written it also estimates the extra space and the pages read and written, from the column widths and the index depth, and shows the formula. For each row written it also estimates the extra space and the pages read and written, from the column widths and the index depth, and shows the formula.

In the window comparing two periods, where the server keeps query history, the “Worse by metric” tab compares the mean per execution of duration, CPU, reads, writes, memory or the chosen metric among the heaviest queries of the second period. A metric the version lacks is reported as unavailable.

<a id="ottimizza-con-lai"></a>

### Optimize with AI

**SQL Editor › Optimize with AI…** asks the assistant why a query is slow and
how to make it faster. The item is also in the right-click menu, and the
button is in the [advice](#consigli-per-una-query) window opened from the
editor.

1. Put the cursor on the statement and choose the item. On PostgreSQL and
   Oracle Deer Client reads the estimated plan without running the query; on
   the other databases the request goes without a plan, and the window says so.
2. Check the text: it has the query, the structure of the tables, the plan,
   the indexes and the row counts of the tables. There are no rows of data,
   but the values used in the query, parameters included, appear in the plan.
3. Press «Send». The answer explains the problem and proposes at most three
   changes: rewritten queries or indexes.
4. «Verify and compare» asks the database for the plan of each proposal,
   without running it, and shows them beside the original query: estimated
   cost, difference and outcome. The cheaper ones are at the top; at the bottom
   are the costlier ones, those that return other columns and those the
   database rejects.
5. Choose a row. «Show in editor» presents it as a difference: Tab accepts it,
   Esc rejects it. «Compare plans» puts the two plans side by side. «Fix with
   AI» sends a rejected proposal back, with its error, only once. «Open all
   proposals», in the window of the answer, puts them in a new editor, each
   with its reason.

The cost is an estimate: a lower one does not guarantee a faster query. The
plan does not prove that the result is the same, so check it before using a
new version. An index is not created: on PostgreSQL with `hypopg` its effect
is tried, elsewhere it is not. The check uses a separate connection: it does
not touch the open transaction and does not see the editor's temporary tables.

For real timings press «Time them…»: choose the proposals, how many rounds to
run and the time limit of each query. **Here the queries do run**, so a
confirmation says how many there are and on which connection; on UAT and PROD it
also warns about the load. The versions run one at a time, in turn, and the
median time counts. Beside it are the rows, the comparison with the original
result and, on Oracle if you may read `V$MYSTAT`, CPU and reads. The order of
the rows matters only if the original query has an `ORDER BY`. A proposal with a
different result is marked as not equivalent. «Cancel» stops everything and
keeps the measurements already taken. Only reads run: `SELECT … FOR UPDATE` and
queries that advance a sequence are refused, but a function that writes may not
be recognised.

No proposal ever runs by itself. Deer AI SQL is trained on PostgreSQL, SQLite,
MySQL and MariaDB: on other dialects the window warns you.

<a id="descrivi-con-lai"></a>

### Describe with AI

In the menu of a table, view, procedure or function in the navigator,
«Describe with AI» sends the object's DDL and references, without rows. If
the database has comments, «Save as COMMENT…» proposes the statement with
the first sentence of the answer; you see it and confirm it like any change.

<a id="server-mcp-per-gli-agenti"></a>

### MCP server for agents

**Preferences › MCP server** turns on an [MCP](https://modelcontextprotocol.io) server
on `127.0.0.1`, off until you turn it on. An agent such as Claude Code can:

- list the connections (names only), the schemas, the tables and the views;
- read the structure of a table or view;
- run a read-only query: only `SELECT`, `WITH` and `EXPLAIN` (not
  `EXPLAIN ANALYZE`); everything else is refused before it reaches the
  database, and the query runs on the metadata connection, read-only.

Every query asks for confirmation in Deer Client. «Always allow for this
connection» avoids the question, but never applies to UAT and PROD
connections. Every request goes into the query history.

The server requires a token, which lives in the credential store: «Copy
token» puts it on the clipboard, «New token» changes it. To register it in
Claude Code, with Deer Client open and the server on:

```sh
export DEER_MCP_TOKEN=...   # the token you copied
claude mcp add --transport http deer-client http://127.0.0.1:7471/mcp \
  --header "Authorization: Bearer ${DEER_MCP_TOKEN}"
```

Or with the stdio launcher, which reads the port and the token by itself
(the token from the credential store or from `DEER_MCP_TOKEN`):

```sh
claude mcp add deer-client -- /percorso/di/deer-client --mcp-stdio
```

The reasons are in [ADR 0013](adr/0013-pannello-ai-provider-e-mcp.md).

<a id="9-plugin-esterni-e-aggiornamenti"></a>

## 9. External plugins and updates

<a id="plugin-esterni"></a>

### External plugins

An external plugin adds one or more databases without changing the
application. A trusted plugin runs code with the same permissions you have.
That is why Deer Client loads it only if:

1. it is a `.jar` or `.zip` file in the plugins folder;
2. it is signed in full, by a single signer;
3. you trust that signer's fingerprint;
4. it declares that it accepts this version of Deer Client;
5. you have not disabled it.

Otherwise it appears as blocked, with the reason, and its code does not
run. To install one:

1. Open **Tools › Plugins…**.
2. Press «Open folder» and copy the file there.
3. Restart Deer Client. The plugin is blocked: «untrusted signer».
4. Compare the fingerprint shown with the one published by the author, on a
   channel other than the one the file came from.
5. Select the plugin, press «Trust signer…» and confirm.
6. Restart Deer Client.

From the same window: «Revoke trust…» and «Enable or disable». Good to know:
- changes take effect from the next start;
- trusting a signer applies to all of its plugins;
- what counts is the fingerprint, not the certificate's expiry date;
- a connection whose plugin is disabled or missing keeps its driver: «Edit…»
  says so, and changes it only if you choose another one.

How to write and sign a plugin is in [PLUGINS.md](PLUGINS.md).

<a id="aggiornamenti"></a>

### Updates

A build configured with an address and a public key reads updates from a signed manifest. A normal build reads the public releases on GitHub: it verifies the SHA-256 of the package, not a signature, and checks on its own only if you turn on automatic checking. If the app was installed by a recognised package manager (the apt or dnf repository, Homebrew, Scoop) the window only shows the command to run and downloads nothing; the administrator can forbid the check altogether with `forbidUpdateCheck` in the policy.

To update ("Skip this version" stops it being offered automatically):

1. Choose **Help › Check for updates…**.
2. If there is a new version, read the release notes.
3. Press «Download and verify», then «Install…», and confirm.

With the installed app the verified installer opens: close Deer Client
before completing it. With the portable app the new version is unpacked into
a new folder, and the app in use stays as it is. To keep your settings, copy
the `deer-client-portable` folder into the new one.

Nothing is installed by itself. The automatic check happens at most once a
day, and you turn it off in **Preferences › Advanced**, on the «Updates»
row. How the client verifies an update is in
[SECURITY.md](../SECURITY.md) and in
[ADR 0010](adr/0010-aggiornamenti-firmati.md).

<a id="10-sicurezza-e-privacy"></a>

## 10. Security and privacy

Here is what someone who uses the client needs. The details are in
[SECURITY.md](../SECURITY.md) and [PRIVACY.md](../PRIVACY.md).

<a id="dove-stanno-i-segreti"></a>

### Where the secrets live

| Secret | Where |
| --- | --- |
| Password of a connection | System store, if you tick the checkbox. Otherwise in memory. |
| SSH password or passphrase | System store, if you ask for it. Otherwise asked every time the connection opens. |
| API key of the AI assistant | System store. |

None of these ends up in configuration files, logs, exports or error
messages. Without a system store, passwords stay in memory for the
session. There is no encrypted fallback file: see
[ADR 0002](adr/0002-credenziali-nell-archivio-del-sistema.md).

<a id="che-cosa-si-scrive-su-disco"></a>

### What is written to disk

- the connections, without passwords;
- the query history: SQL text, duration, outcome;
- the session, with the text of the open editors and notebooks and the names
  of the open objects;
- the preferences, the downloaded drivers and the logs. The logs do not
  contain passwords or the text of results.

Be careful:
- the history and the session contain the text of your queries. If a query
  contains confidential data, that data is on disk. You delete the history
  with «Clear»;
- an exported file contains the data you export. Protect it as you protect
  the data.

Deer Client has no telemetry and does not contact services of its own. It
connects only to what you ask for: your databases, Maven Central for a
driver you agree to download, the AI provider you configure.

<a id="protezioni-contro-gli-errori"></a>

### Protections against mistakes

- `DROP`, `TRUNCATE`, and `DELETE` or `UPDATE` without `WHERE` always ask
  for confirmation, and the question names connection, environment and database.
- In UAT and PROD environments every change asks for confirmation.
- A read-only connection refuses changes.
- Every structure change and every data save shows the SQL
  first.
- A query generated by the assistant does not run by itself.

These protections reduce mistakes. They do not replace database
permissions: to really prevent a change, use a user that cannot make
it.

<a id="pacchetti-non-firmati"></a>

### Unsigned packages

The packages do not have a system signature yet: Gatekeeper on macOS and
SmartScreen on Windows warn you on first start. If you download a package by
hand, you rely on HTTPS. No external audit has been done. To report
a vulnerability do not open a public issue: follow
[SECURITY.md](../SECURITY.md).

<a id="11-scorciatoie"></a>

## 11. Shortcuts

The list, with a search, is also in **Help › Keyboard shortcuts**.
On macOS «Alt» is the Option key.

| Menu | Command | macOS | Windows and Linux |
| --- | --- | --- | --- |
| File | New connection… | Cmd+Shift+N | Ctrl+Shift+N |
| File | New SQL script | Cmd+T | Ctrl+T |
| File | New SQL console | Cmd+Alt+T | Ctrl+Alt+T |
| File | Open SQL file… | Cmd+O | Ctrl+O |
| File | Save | Cmd+S | Ctrl+S |
| File | Save as… | Cmd+Shift+S | Ctrl+Shift+S |
| File | Save all | Cmd+Alt+S | Ctrl+Alt+S |
| File | Close tab | Cmd+W | Ctrl+W |
| File | Close all tabs | Cmd+Shift+W | Ctrl+Shift+W |
| File | Reopen closed tab | Cmd+Shift+T | Ctrl+Shift+T |
| File | Quit | Cmd+Q | Alt+F4 |
| Edit | Undo | Cmd+Z | Ctrl+Z |
| Edit | Redo | Cmd+Shift+Z | Ctrl+Y |
| Edit | Cut | Cmd+X | Ctrl+X |
| Edit | Copy | Cmd+C | Ctrl+C |
| Edit | Paste | Cmd+V | Ctrl+V |
| Edit | Select all | Cmd+A | Ctrl+A |
| Edit | Find | Cmd+F | Ctrl+F |
| Edit | Replace | Cmd+Alt+F | Ctrl+Alt+F |
| Edit | Format SQL | Cmd+Shift+F | Ctrl+Shift+F |
| Edit | Toggle comment | Cmd+/ | Ctrl+/ |
| Edit | Complete | Ctrl+Space | Ctrl+Space |
| Edit | Command palette… | Cmd+Shift+P | Ctrl+Shift+P |
| Edit | Preferences… | Cmd+, | Ctrl+, |
| Edit | Find next | F3 | F3 |
| Edit | Find previous | Shift+F3 | Shift+F3 |
| Edit | Toggle block comment | Cmd+Alt+/ | Ctrl+Alt+/ |
| Navigate | Previous tab | Cmd+Shift+[ | Ctrl+Page Up |
| Navigate | Next tab | Cmd+Shift+] | Ctrl+Page Down |
| Navigate | Back | Cmd+[ | Alt+Left |
| Navigate | Forward | Cmd+] | Alt+Right |
| Navigate | Search database… | Cmd+Shift+D | Ctrl+Shift+D |
| Navigate | Go to line… | Cmd+L | Ctrl+L |
| SQL Editor | Run current statement | Cmd+Enter | Ctrl+Enter |
| SQL Editor | Run script | Cmd+Shift+Enter | Ctrl+Shift+Enter |
| SQL Editor | Execution plan | Cmd+E | Ctrl+E |
| SQL Editor | Plan with execution (ANALYZE) | Cmd+Shift+E | Ctrl+Shift+E |
| SQL Editor | AI assistant… | Cmd+Shift+I | Ctrl+Shift+I |
| SQL Editor › Run | Run in new tab | Cmd+Alt+Enter | Ctrl+Alt+Enter |
| SQL Editor › Run | Run script in separate tabs | Cmd+Alt+Shift+Enter | Ctrl+Alt+Shift+Enter |
| SQL Editor › Run | Run from cursor to end | Alt+Shift+Enter | Alt+Shift+Enter |
| SQL Editor › Run | Count query rows | Cmd+Alt+Shift+C | Ctrl+Alt+Shift+C |
| SQL Editor › View | Show/hide results | Cmd+Shift+R | Ctrl+Shift+R |
| SQL Editor › View | Maximize/restore results | Cmd+Shift+M | Ctrl+Shift+M |
| SQL Editor › View | Next results tab | Cmd+Alt+Right | Ctrl+Alt+Right |
| SQL Editor › View | Script outline | Cmd+Alt+O | Ctrl+Alt+O |
| Database | Query history… | Cmd+Shift+H | Ctrl+Shift+H |
| Database | Query log | Cmd+Shift+L | Ctrl+Shift+L |
| Database | Refresh data | F5 | F5 |
| Window | Side panel | Cmd+B | Ctrl+B |
| Window | Full screen | Ctrl+Cmd+F | F11 |
| Help | Keyboard shortcuts | Cmd+Shift+/ | Ctrl+Shift+/ |
| Help | Manual | F1 | F1 |
| Everywhere | Go to object… | Cmd+Shift+O | Ctrl+Shift+O |
| Everywhere | Next tab | Ctrl+Tab | Ctrl+Tab |
| Everywhere | Previous tab | Ctrl+Shift+Tab | Ctrl+Shift+Tab |

Keys that are not in the menus:

| Where | Key | What it does |
| --- | --- | --- |
| Editor | Tab | Expands a template, or indents. |
| Editor | Cmd+click, Ctrl+click | Opens the table under the mouse. |
| Editor | Cmd+Shift+U, Ctrl+Shift+U (Linux: Ctrl+Alt+U) | Upper case. |
| Completion | Up, Down, Enter or Tab, Esc | Chooses, inserts, closes. |
| Find bar | Enter, Shift+Enter, Esc | Next, previous, closes. |
| Grid | Cmd+C, Ctrl+C | Copies the selected cells. |
| Grid | Shift+Enter | Opens or closes the «Value» panel. |
| Editable grid | Cmd+V, Ctrl+V | Pastes rows. |
| Navigator | Double-click | Opens the connection, or a table's data. |
| Navigator | Esc | Cancels the connection that is opening. |
| Scripts panel | Enter, F2, Delete | Opens, renames, deletes. |

<a id="12-problemi-comuni"></a>

## 12. Common problems

<a id="il-driver-di--non-è-disponibile"></a>

### «The … driver is not available»

The driver is not included and has not been downloaded: you refused the
download, or the download failed. Check that the computer can reach Maven
Central. Then open **Tools › Driver manager…**, select the driver
and press «Download again». A file that does not match its fingerprint is
refused: try the download again.

<a id="duckdb-non-si-apre-su-un-mac-con-processore-intel"></a>

### DuckDB does not open on a Mac with an Intel processor

The message is «The DuckDB driver … does not contain the native library for
this system (macos_amd64)». The driver the client uses no longer has the
library for macOS on Intel. There is no fix in the client: use a Mac
with Apple silicon, Windows or Linux.

<a id="la-password-è-sbagliata"></a>

### The password is wrong

Opening fails with «Could not connect to "negozio"» and the database's
message.

1. Right-click the connection, «Edit…».
2. Retype the password and press «Test connection».
3. Confirm: the new password replaces the saved one.

If the client asks for the password at every start, the connection does not
save it, or the system store is missing: see
[Passwords](#password-e-archivio-del-sistema).

<a id="il-server-non-ha-risposto-entro--secondi"></a>

### «The server did not answer within … seconds»

The server did not answer within the connect timeout. Check host, port and
network, and the SSH tunnel or the proxy if you use them. If the server is
just slow, raise the «Connect timeout»: see
[above](#tempo-dapertura-e-annullare-unapertura).

<a id="la-connessione--è-in-sola-lettura-listruzione-non-è-stata-eseguita"></a>

### «The connection … is read-only: the statement was not run»

The connection has the «Read-only» tick and the statement changes
something. To really make the change: «Edit…», remove the tick, confirm and
reopen the connection.

<a id="il-risultato-non-si-modifica"></a>

### The result cannot be edited

The grid says why: the connection is read-only; the result «does not come
from a single table»; the table «has no primary key that uniquely identifies a row»; or «key columns …
missing from the result», to be added to the `SELECT`. Alternatively, open
the table from the navigator and edit the «Data» page.

<a id="il-salvataggio-dice-che-una-modifica-ha-toccato--righe-invece-di-una"></a>

### Saving says that a change «touched … rows instead of one»

An `UPDATE` or a `DELETE` in the save did not find exactly one row: usually
someone else changed or deleted it. Where the database has
transactions, the whole save is rolled back. Read the data again before
retrying.

<a id="nessun-agente-ssh-in-esecuzione"></a>

### «No SSH agent running»

You chose «SSH agent», but the `SSH_AUTH_SOCK` variable is not set for Deer
Client. Start the agent and Deer Client from the same session, or choose
«Private key».

<a id="il-backup-non-parte-o-esce-con-un-codice-derrore"></a>

### The backup does not start, or exits with an error code

«pg_dump was found neither in the chosen folder nor in PATH»: the tool is
not installed, or is somewhere else. Set the «Tools folder».

«The tool exited with code …»: the tool started and failed. Read its output
in the window. A common case with PostgreSQL: a `pg_dump` older than the
server refuses to make the backup. Install a `pg_dump` of the server's
version, or newer, and set its folder.
