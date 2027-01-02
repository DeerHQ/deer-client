<a id="manuale-di-deer-client"></a>

# Manuel de Deer Client

Ce guide s'adresse aux personnes qui utilisent Deer Client. Il explique
comment faire chaque chose, une étape à la fois. Les noms des menus, des
boutons et des champs sont ceux de l'interface en français. Un chemin comme
**Outils › Sauvegarde…** désigne une commande de menu. Les
raccourcis sont indiqués d'abord pour macOS, puis pour Windows et Linux.

Les exemples utilisent la base de données de test `negozio`, avec les tables
`clienti` et `ordini` : c'est [negozio.sql](negozio.sql) qui la crée.

<a id="indice"></a>

## Sommaire

1. [Premier démarrage](#1-primo-avvio)
2. [Connexions](#2-connessioni)
3. [Navigateur et objets](#3-navigator-e-oggetti)
4. [Éditeur SQL](#4-editor-sql)
5. [Résultats et données](#5-risultati-e-dati)
6. [Transactions](#6-transazioni)
7. [Outils](#7-strumenti)
8. [Assistant IA](#8-assistente-ai)
9. [Plug-ins externes et mises à jour](#9-plugin-esterni-e-aggiornamenti)
10. [Sécurité et confidentialité](#10-sicurezza-e-privacy)
11. [Raccourcis](#11-scorciatoie)
12. [Problèmes courants](#12-problemi-comuni)

<a id="1-primo-avvio"></a>

## 1. Premier démarrage

<a id="installare"></a>

### Installer

Les paquets incluent le runtime Java : il n'y a rien d'autre à installer.
Les étapes pour chaque système sont dans
[INSTALLATION.md](../INSTALLATION.md). Les paquets ne sont pas signés pour
l'instant : au premier démarrage, le système affiche un avertissement, et la
même page explique comment continuer. Les plateformes réellement testées
sont dans [PLATFORM-COMPATIBILITY.md](../PLATFORM-COMPATIBILITY.md).

<a id="lintroduzione"></a>

### L'introduction

Au premier démarrage, tant qu'il n'y a aucune connexion, l'introduction
s'ouvre : de courtes scènes animées montrent les commandes principales, avec
les raccourcis utilisés sur cet ordinateur. Elle avance toute seule :
« Pause » l'arrête, « Suivant » et « Précédent » la parcourent, « Passer » ou
`Esc` la ferment. Si le système demande moins d'animations, ou avec un
lecteur d'écran actif, les scènes sont fixes et vous avancez à la main. Les
données affichées sont fictives : aucune base de données n'est touchée. Pour
la rouvrir : **Aide › Introduction animée**.

Dans les **Préférences**, on choisit aussi l’échelle de l’interface (de 100 à 200 %, sans redémarrer), le contraste élevé par-dessus le thème clair ou sombre et la réduction des animations, qui suit le système par défaut. Le zoom de l’éditeur et de la grille reste à part.

<a id="la-finestra"></a>

### La fenêtre

![La fenêtre avec le navigateur, l'éditeur et les résultats](assets/editor-light.png)

- **Les menus** : Fichier, Édition, Navigation, Éditeur SQL, Favoris, Base de
  données, Outils, Fenêtre, Aide. Les outils sont dans le menu **Outils**.
- **La barre d'outils** : « Connexion », « Éditeur SQL », ouvrir,
  enregistrer, tout enregistrer, « Historique », transactions en attente,
  « Commandes », thème et préférences.
- **Le panneau latéral**, avec deux onglets : « Bases de données » (le
  navigateur) et « Scripts ».
- **Les onglets au centre** : éditeurs SQL, pages des objets, diagrammes.
  Vous les réorganisez en les faisant glisser. Quand
  deux pages d'objets portent le même nom, le titre indique aussi la connexion
  ou le schéma.
- **La barre d'état** : elle indique quel magasin d'identifiants est utilisé
  et, pendant l'ouverture d'une connexion, affiche son nom avec « Annuler ».

Le menu **Fenêtre** affiche ou masque « Panneau latéral » (Cmd+B, Ctrl+B),
« Barre d'outils » et « Barre d'état ». « Réinitialiser la disposition »
remet tout comme au départ. À la fermeture, le client mémorise les onglets
ouverts, leur texte et la disposition.

Pour trouver une commande, appuyez sur Cmd+Maj+P (Ctrl+Maj+P), ou sur
« Commandes » : saisissez une partie du nom et appuyez sur Entrée.
**Aide › Raccourcis clavier** liste les raccourcis ; **Aide › Astuces**
donne quelques conseils.

<a id="aiuto-in-linea-e-giri-guidati"></a>

### Aide en ligne et visites guidées

Ce manuel est aussi dans l'application : **Aide › Manuel** (F1). Le réseau
n'est pas nécessaire.

- À gauche se trouve le sommaire. Le champ « Rechercher dans le manuel »
  trouve les sections qui contiennent tous les mots saisis, sans tenir compte
  des accents ni de la casse ; Entrée ouvre le premier résultat.
- F1, ou le bouton « ? » dans une boîte de dialogue ou une fenêtre, ouvre la
  section qui correspond à ce que vous êtes en train de faire. Dans la fenêtre
  principale, la section dépend du panneau qui a le focus : navigateur,
  éditeur, résultats. Le « ? » de la barre d'état fait de même.
- « Précédent » et « Suivant » reparcourent les sections lues ; un lien vers
  une autre page du projet s'ouvre dans le navigateur web.
- Le navigateur, Scripts et le panneau IA ont chacun leur
  « ? » en haut.
- Dans un bloc de code, « Copier » met le texte dans le presse-papiers. Dans
  la section d'une fonction qui a une visite guidée, « Lancer la visite
  guidée », sous le titre, la démarre. Si vous avez ouvert l'aide depuis une
  boîte de dialogue, la visite choisie commence quand vous la fermez.
- Le manuel existe dans les six langues de l'interface. Une section pas
  encore traduite se lit en italien, et l'aide l'indique en haut de la page.

**Aide › Visites guidées** montre, sur la vraie interface, les parties d'une
grande fonction, une étape à la fois : la visite de départ, les tableaux de
bord personnels, la comparaison des données et le générateur
de requêtes. Suivant, Précédent, Passer ; Échap quitte. La visite des tableaux
de bord et celle de la comparaison ouvrent leur fenêtre sur la connexion
sélectionnée.

<a id="tema-e-lingua"></a>

### Thème et langue

- **Thème** : choisissez « Thème clair » ou « Thème sombre » dans le menu
  **Fenêtre › Thème**, ou appuyez sur le bouton du thème dans la barre d'outils.
- **Langue** : ouvrez **Édition › Préférences…** (Cmd+, ou Ctrl+,). Dans
  la section « Général », choisissez « Langue du système », « Italiano » ou
  « English ». La langue change au prochain démarrage.
- **Police** : dans la section « Éditeur » des préférences, choisissez la
  police et la taille de l'éditeur et de la grille. Vide ou 0 correspond à
  la valeur du thème.

![Les préférences](assets/preferences-light.png)

<a id="dove-stanno-i-dati"></a>

### Où se trouvent les données

Deer Client utilise trois dossiers : configuration, données et journaux. Le
chemin dépend du système : le tableau est dans
[ARCHITECTURE.md](../ARCHITECTURE.md#dove-stanno-i-dati). Le dossier utilisé
se lit dans **Préférences › Avancé**, à la ligne « Configuration », et dans
**Aide › À propos de Deer Client**. Les mots de passe ne s'y trouvent pas :
voir [Mots de passe](#password-e-archivio-del-sistema).

<a id="modalità-portatile"></a>

### Mode portable

En mode portable, la configuration, l'historique et les journaux sont dans
un seul dossier, à côté de l'application.

1. Téléchargez le zip portable et extrayez-le.
2. Démarrez l'application depuis cet emplacement : le dossier
   `deer-client-portable` se trouve à côté.

Ce mode s'active aussi avec la variable d'environnement `DEER_CLIENT_HOME`,
qui indique le dossier à utiliser. Les préférences affichent alors « mode
portable ».

Si vous déplacez ou copiez le dossier, les connexions aux fichiers de base de
données qui s'y trouvent, comme « Exemple — boutique », ouvrent ceux du
nouveau dossier. Les fichiers choisis hors du dossier restent où ils sont.

Limite : les mots de passe restent dans le magasin d'identifiants du
système, pas dans le dossier. Sur un autre ordinateur, le client les
redemande.

<a id="2-connessioni"></a>

## 2. Connexions

<a id="creare-una-connessione"></a>

### Créer une connexion

1. Choisissez **Fichier › Nouvelle connexion…** (Cmd+Maj+N, Ctrl+Maj+N), ou
   le bouton « Connexion ».
2. Dans l'onglet « Principal », choisissez le type dans le champ « Base de
   données » et saisissez un « Nom », par exemple `negozio`.
3. Remplissez les champs de la base de données, qui changent selon le type.
4. Saisissez « Utilisateur » et « Mot de passe ».
5. Appuyez sur « Tester la connexion » : ✓ apparaît avec la version du
   serveur, ou bien ✗ avec l'erreur.
6. Confirmez. La connexion apparaît dans le navigateur : un double-clic
   l'ouvre. La ligne affiche le sigle du moteur, le nom, l'environnement et
   l'hôte ou le fichier ; si le panneau est étroit, l'hôte est abrégé par
   des points de suspension et le nom reste entier.

| Base de données | Champs |
| --- | --- |
| Sur fichier, comme SQLite | « Fichier », à choisir avec « Parcourir… ». Sans utilisateur ni mot de passe. |
| PostgreSQL, MySQL, MariaDB, SQL Server | « Hôte », « Port », « Base de données ». |
| Oracle | « Hôte », « Port », « Nom du service / SID ». Cochez « Utiliser le SID au lieu du nom du service » si vous indiquez un SID. |
| JDBC générique | L'URL s'écrit à la main : voir [ci-dessous](#jdbc-generico). |

Sous « Avancé » se trouvent « URL JDBC » et « Propriétés JDBC ». Si l'URL
est vide, elle est construite à partir des champs ; elle sert aux cas
particuliers, comme TNS et les wallets Oracle. Les propriétés s'écrivent une
par ligne, `clé=valeur`.

Dans le navigateur, un clic droit sur une connexion propose « Modifier… »,
« Dupliquer… » et « Supprimer… ». La suppression retire aussi le mot de
passe enregistré. La base de données n'est pas touchée.

Limite : une URL qui contient un mot de passe est refusée. Le mot de passe
se saisit dans son propre champ.

<a id="driver-scaricati-col-consenso"></a>

### Pilotes téléchargés avec votre accord

Les pilotes de SQLite, PostgreSQL et H2 sont inclus. Ceux d'Oracle, MySQL,
MariaDB, SQL Server et DuckDB ne le sont pas : dans la liste, ils portent la
mention « pilote à télécharger ». La première fois que vous testez ou ouvrez
une telle connexion :

1. Le client affiche les coordonnées sur Maven Central, la licence et la
   taille du pilote, et demande s'il doit le télécharger.
2. Si vous acceptez, il le télécharge et le vérifie avec SHA-256 avant de
   l'utiliser.
3. Si vous refusez, la connexion ne s'ouvre pas.

Pour gérer les pilotes, ouvrez
**Outils › Gestionnaire de pilotes…**, ou « Gérer les
pilotes téléchargés… » dans l'onglet « Driver » de la connexion. La liste
indique la version, la licence, l'état et le fichier. « Supprimer » retire
le fichier : les connexions qui l'utilisent le téléchargeront à nouveau.
« Télécharger à nouveau » le récupère, avec la même demande d'accord. L'ancien
fichier reste tant que la nouvelle copie n'est pas téléchargée et vérifiée :
si le téléchargement échoue, le pilote continue de fonctionner. Les
pilotes inclus n'apparaissent pas ici.

Limite : Oracle, MySQL, MariaDB et SQL Server n'ont pas encore été testés
avec un vrai serveur. L'état de chaque base de données est dans
[PLATFORM-COMPATIBILITY.md](../PLATFORM-COMPATIBILITY.md).

<a id="jdbc-generico"></a>

### JDBC générique

Pour une base de données que Deer Client ne connaît pas, vous pouvez
utiliser son pilote JDBC.

1. Dans le champ « Base de données », choisissez « JDBC générique ».
2. Dans l'onglet « Driver », appuyez sur « Ajouter un JAR » et choisissez
   les fichiers du pilote.
3. Saisissez la « Classe du pilote », par exemple `com.example.jdbc.Driver`.
4. Dans l'onglet « Principal », ouvrez « Avancé » et saisissez l'« URL
   JDBC ».

Les trois sont nécessaires : au moins un JAR, la classe et l'URL. Un pilote
ajouté de cette façon exécute du code sur votre ordinateur : n'utilisez que
des fichiers en lesquels vous avez confiance.

<a id="ambienti-dev-test-uat-prod"></a>

### Environnements : DEV, TEST, UAT, PROD

Chaque connexion a un « Environnement », avec une couleur. Vous le voyez sur
la pastille de la connexion dans le navigateur et sur l'étiquette dans la
barre de l'éditeur.

| Environnement | Protégé | Ce qui change |
| --- | --- | --- |
| DEV, TEST | non | Rien. |
| UAT, PROD | oui | Toute instruction qui modifie demande une confirmation. |

Dans les environnements protégés, la confirmation s'applique partout où l'on
modifie : éditeur, enregistrement d'une grille, importation, copie de
tables.

Dans tous les environnements, même DEV, les instructions qui peuvent
supprimer demandent une confirmation : `DROP`, `TRUNCATE`, `ALTER … DROP`,
et `DELETE` ou `UPDATE` sans `WHERE`.

Avant un `UPDATE`, un `DELETE` ou un `MERGE`, l'éditeur demande au plan de la
base de données combien de lignes seront touchées, sans exécuter l'instruction.
Au-delà de **Préférences › Exécution › Avertir au-dessus de ce nombre de lignes
affectées** (10 000 par défaut ; 0 désactive l'avertissement), il demande une
confirmation et affiche l'estimation. PostgreSQL, MySQL, MariaDB et SQL Server
fournissent l'estimation ; si elle n'arrive pas en 2 secondes, l'éditeur
demande quand même.

<a id="sola-lettura"></a>

### Lecture seule

Cochez « Lecture seule » dans l'onglet « Principal ». Le client refuse toute
instruction qui modifie, avant de l'envoyer à la base de données. De plus :
- les fenêtres qui créent, renomment ou suppriment des objets affichent le
  SQL mais ne l'exécutent pas : vous pouvez l'ouvrir dans l'éditeur ;
- les résultats ne sont pas modifiables ;
- le plan avec `ANALYZE` d'une instruction qui modifie est refusé.

<a id="solo-lettura-per-tutte-le-connessioni"></a>

### « Lecture seule » pour toutes les connexions

Lorsque vous montrez votre écran ou que vous apprenez, activez **Lecture
seule** avec le cadenas dans la barre d'état, ou depuis **Base de données › Lecture
seule**, ou depuis la palette de commandes. Elle vaut pour toutes les
connexions à la fois, même celles déjà ouvertes, et reste activée au prochain
démarrage tant que vous ne la désactivez pas. Le bouton activé a la couleur
ambre de UAT.

Avec l'interrupteur activé, aucune action qui écrit n'atteint une base de
données :
- les instructions de l'éditeur qui modifient (y compris `SELECT … INTO` et
  `EXPLAIN ANALYZE` d'une modification), les scripts depuis un fichier et
  l'essai sans enregistrer ; par prudence, aussi ce que le client ne reconnaît
  pas comme une lecture, comme `SET` ou un bloc procédural ;
- la modification des cellules, l'ajout et la suppression de lignes et
  l'enregistrement de la grille ;
- créer, modifier, renommer et supprimer des objets, le concepteur de tables
  et l'enregistrement de la source des vues et des procédures ;
- l'importation, la copie de tables, le transfert des données, les tables
  collées, les données de test, les copies dans la base de données fédérée et
  la restauration ;
- les actions d'administration et l'interruption ou la fermeture d'une session
  du serveur ;
- les tâches planifiées et la ligne de commande, qui lisent le même
  interrupteur dans le dossier de configuration.

Les lectures continuent : requêtes, exports, plans sans `ANALYZE`, l'assistant
IA (ses outils ne font que lire) et le serveur MCP, qui n'accepte de toute
façon que des lectures. Chaque action arrêtée affiche un avertissement qui
indique ce qui n'a pas été exécuté, pourquoi, et où l'interrupteur se
désactive ; l'avertissement reste dans le centre de notifications. Commit et
rollback restent possibles : ainsi, les modifications faites avant
l'activation ne restent pas en suspens.

**Avec le mode présentation.** Si **Base de données › Lecture seule avec le mode
présentation** est cochée (elle l'est au départ), activer la présentation
active aussi « Lecture seule » ; la désactiver la désactive à nouveau, sauf si
c'est vous qui l'aviez activée.

Le contrôle se fait dans le client : une fonction à effets de bord appelée par
un `SELECT` ne se reconnaît pas à partir du texte. Pour une garantie côté
serveur aussi, utilisez la lecture seule de la connexion ou un utilisateur
sans droits d'écriture.

<a id="password-e-archivio-del-sistema"></a>

### Mots de passe et magasin d'identifiants du système

Les mots de passe ne sont jamais écrits en clair sur le disque. Ils sont
dans le magasin d'identifiants du système : Trousseau sur macOS, Secret
Service sur Linux, Gestionnaire d'identification sur Windows.

Pour enregistrer le mot de passe, saisissez-le dans l'onglet « Principal »
et cochez « Enregistrer le mot de passe dans le magasin d'identifiants du
système ». Si la case n'est pas cochée, le client le demande à la première
ouverture et le garde en mémoire jusqu'à la fermeture.

Limite : sur Linux, `secret-tool` est nécessaire. Sans lui, les mots de
passe restent uniquement en mémoire et le client les demande à chaque
démarrage ([INSTALLATION.md](../INSTALLATION.md)).

<a id="accesso-con-lidentità-aziendale"></a>

### Accès avec l'identité d'entreprise

Dans l'onglet « Connexion au compte » de la connexion, choisissez comment entrer. PostgreSQL, SQL Server, Snowflake et Trino acceptent aussi un jeton ; les autres moteurs seulement utilisateur et mot de passe. Aucun type à jeton n'a encore été essayé avec un vrai service d'identité : il n'est pas considéré comme pris en charge.

- « Identité d'entreprise dans le navigateur » : le navigateur du système s'ouvre et gère aussi le second facteur. L'application ne voit jamais le mot de passe.
- « Identité de la machine » : le jeton vient du service de métadonnées de la machine, sans secrets.
- Sur une machine AWS, « Identité de la machine » avec l'adresse `http://169.254.169.254/latest/meta-data/iam/security-credentials/` et la région comme portée signe le jeton de la base gérée (PostgreSQL, MySQL). Non essayé sur un service réel.
- « Service applicatif » : ID d'application et secret, conservé dans le coffre du système.
- Un service applicatif peut utiliser un certificat à la place du secret (« Certificat… » : clé RSA non chiffrée et certificat en PEM, conservés dans le coffre d'identifiants). Le jeton est aussi accepté par MySQL, Oracle et ClickHouse, sur une connexion chiffrée, et transmis aux outils natifs de sauvegarde. Aucun type d'accès n'est encore déclaré pris en charge : il manque l'essai sur un serveur.

Le jeton est renouvelé quand une nouvelle connexion est nécessaire ; une requête en cours n'est pas interrompue. Le compte utilisé figure dans la barre d'état. « Changer d'utilisateur » et « Se déconnecter » ferment d'abord les connexions ouvertes. En ligne de commande, un accès qui exige le navigateur se termine aussitôt par une erreur.

<a id="tunnel-ssh-proxy-e-ssl"></a>

### Tunnel SSH, proxy et SSL

![L'onglet SSH de la connexion](assets/connection-ssh-light.png)

Pour un tunnel SSH :

1. Dans l'onglet « SSH », cochez « Se connecter via un tunnel SSH ».
2. Saisissez « Hôte », « Port » et « Utilisateur » du serveur SSH.
3. Choisissez l'« Authentification » : « Mot de passe », « Clé privée »
   (avec le fichier et, si nécessaire, la « Phrase secrète de la clé ») ou
   « Agent SSH ».
4. Pour ne pas ressaisir le secret, cochez « Enregistrer le secret SSH dans
   le trousseau du système ». Sinon, le client le demande à chaque
   ouverture.

À savoir :
- l'hôte et le port de l'onglet « Principal » sont ceux vus depuis le
  serveur SSH ;
- l'empreinte du serveur SSH est acceptée la première fois et vérifiée les
  fois suivantes ;
- l'agent SSH a besoin de la variable `SSH_AUTH_SOCK` ;
- une base de données sur fichier ne passe ni par un tunnel SSH ni par un
  proxy.

Pour un proxy, ouvrez l'onglet « Proxy » et cochez « Se connecter via un
proxy ». Sous « Proxy », choisissez « SOCKS 5 » ou « HTTP CONNECT », puis
saisissez l'adresse et le « Port ». « Utilisateur » et « Mot de passe » ne
servent que si le proxy les demande. Pour ne pas ressaisir le mot de passe,
cochez « Enregistrer le mot de passe du proxy dans le trousseau du
système ». Avec le tunnel SSH, le proxy sert à joindre le premier serveur
SSH : le premier des « Hôtes de rebond », s'il y en a, sinon le serveur du tunnel.

Pour utiliser le même tunnel et le même proxy dans plusieurs connexions,
cliquez sur « Gérer… » dans l'onglet « SSH », créez un profil, puis
choisissez-le dans « Profil réseau » : il remplace le SSH et le proxy de la
connexion.

Pour SSL, ouvrez l'onglet « SSL », choisissez le « Mode » et, si nécessaire,
« Certificat de l'autorité (CA) », « Certificat client » et « Clé client ».
Limite : les paramètres deviennent des propriétés du pilote, et chaque base
de données accepte les fichiers dans ses propres formats. Pour MySQL et SQL
Server, les certificats et les clés vont dans un keystore.

L'onglet « Démarrage » contient les autres options : « Requêtes de
démarrage », catalogue et schéma par défaut, « Keep-alive », « Se
reconnecter automatiquement si la connexion est coupée ».

<a id="durata-massima-delle-istruzioni"></a>

### Durée maximale des instructions

Une instruction trop longue peut s'arrêter toute seule. La limite, en secondes, se
choisit :
- par environnement, **Préférences › Avancé**, «Durée maximale des instructions
  (secondes)». 0 pour aucune limite ;
- pour une seule connexion, onglet «Démarrage», «Durée maximale des
  instructions». 0 utilise la valeur de l'environnement, -1 retire la limite.

Le temps est compté jusqu'à la première page de lignes. À l'échéance, le message
dit si la transaction est encore ouverte, et l'éditeur demande s'il faut relancer
l'instruction sans limite, seulement cette fois. COMMIT et ROLLBACK ne sont jamais
arrêtés. Les importations et les exportations n'ont pas cette limite. Si
l'administrateur en impose une, elle ne peut pas être dépassée.

<a id="tempo-dapertura-e-annullare-unapertura"></a>

### Délai de connexion et annulation d'une ouverture

Le client attend la réponse du serveur pendant un délai maximal : 20
secondes par défaut. Pour le modifier :
- pour toutes les connexions, **Préférences › Avancé**, « Délai de connexion
  (secondes) » ;
- pour une seule, onglet « Démarrage », « Délai de connexion ». 0 utilise la
  valeur des préférences.

Pour annuler une ouverture en cours :
- appuyez sur « Annuler » dans la barre d'état ;
- ou sélectionnez la connexion dans le navigateur et appuyez sur Échap ;
- ou faites un clic droit sur la connexion, « Annuler la connexion ».

L'annulation ferme aussi ce qui était à moitié ouvert, comme le tunnel SSH.
La connexion reste prête pour un nouvel essai.

Si une requête de démarrage est en cours sur le serveur, le client demande
d'abord son annulation et l'attend au plus 5 secondes. Il en va de même quand
le délai d'ouverture est écoulé, y compris quand la connexion se rouvre seule
ou en ouvre une autre pour les métadonnées. Les requêtes de démarrage qui ne
modifient que des lignes (`INSERT`, `UPDATE`, `DELETE`, `MERGE`, une par
ligne) s'exécutent dans une transaction, validée seulement si l'ouverture
réussit : cela vaut pour PostgreSQL, CockroachDB, MySQL, MariaDB, SQL Server,
Oracle, SQLite, H2 et DuckDB, pas pour une connexion en lecture seule. Des
instructions comme `SET` peuvent les précéder. Avec d'autres instructions dans
la liste, ou si le serveur n'admet pas ces modifications dans une transaction,
chacune s'exécute telle qu'elle est écrite. Quand le client ne peut pas savoir
si les données ont changé, il le dit : **vérifiez la base de données avant de
réessayer**. Dans ce cas, l'ouverture reste dans la barre d'état jusqu'à l'arrêt
de la requête, et le keep-alive ne rouvre pas la connexion tout seul : c'est
l'instruction que vous exécutez après l'avertissement qui la rouvre.

<a id="una-connessione-per-editor"></a>

### Une connexion par éditeur

Par défaut, les éditeurs d'une connexion partagent la même session, et donc
la même transaction. Le navigateur utilise sa propre connexion : il n'attend
pas la fin d'une longue requête.

Pour donner à chaque éditeur sa propre connexion, avec sa propre
transaction :
- pour une connexion, onglet « Démarrage », « Connexions des éditeurs »,
  « Une par éditeur, avec sa propre transaction » ;
- pour toutes celles qui ne font pas leur propre choix,
  **Préférences › Avancé**, « Une connexion par éditeur SQL ».

À savoir :
- chaque éditeur coûte une connexion de plus sur le serveur, et un tunnel de
  plus ;
- deux éditeurs peuvent se bloquer mutuellement, comme deux clients
  différents ;
- fermer l'onglet ferme sa connexion ; s'il a des modifications non
  validées, le client demande ce qu'il faut en faire.

Les raisons sont dans l'[ADR 0007](adr/0007-una-connessione-per-profilo.md).

<a id="cartelle-importazione-ed-esportazione"></a>

### Dossiers, importation et exportation

Le **Tableau des connexions** (près de l’import et l’export) les trie et les filtre, montre doublons et jamais utilisées, change environnement, dossier et lecture seule pour plusieurs à la fois avec aperçu et annulation, et les teste par quatre sans demander de mot de passe ni réessayer. Depuis le tableau on modifie aussi en bloc serveur, port, base, utilisateur et auto-commit, on supprime les profils choisis (avec confirmation), on voit la version et le résultat du dernier test et on choisit les connexions à ouvrir au démarrage : celles qui demanderaient un mot de passe ou utilisent tunnels et commandes attendent que vous les ouvriez.

On peut aussi reprendre des modèles de fichiers `.snippet` et des connexions de `connections.json` (Oracle) et `.regsrvr` (SQL Server), toujours sans mot de passe ; la fenêtre des raccourcis propose « Schémas prêts », qui montre les conflits avant d’appliquer et permet de revenir en arrière tant que l’application reste ouverte. « Outils → Reprenez vos habitudes… », proposé aussi au premier démarrage, réunit les étapes : connexions, modèles, requêtes favorites (un fichier `.sql` par favorite) et raccourcis ; avant d'importer on choisit élément par élément, l'existant n'est remplacé que s'il est coché et le rapport liste ce qui est ignoré.

Saisissez un nom dans le champ « Dossier » de la connexion : le navigateur
regroupe les connexions par dossier. Un clic droit sur un dossier propose
« Nouvelle connexion dans ce dossier… ».

- **Fichier › Connexions › Exporter les connexions…** écrit un fichier JSON, sans mots de
  passe.
- **Fichier › Connexions › Importer des connexions…** le lit. Il n'écrase jamais rien :
  une connexion déjà présente arrive comme copie. Les mots de passe sont
  demandés à la première connexion.

<a id="lo-stesso-profilo-su-più-computer"></a>

### Le même profil sur plusieurs ordinateurs

**Fichier › Profil et synchronisation…** transporte d'un ordinateur à l'autre
les connexions, les préférences, les raccourcis, la barre d'outils, les
extraits, les requêtes favorites, les tableaux de bord, les espaces de travail
et les clés virtuelles. Pas les mots de passe : ils restent dans le magasin
d'identifiants du système de chaque ordinateur. Restent aussi sur chaque
ordinateur la taille de la fenêtre, les fichiers récents et les chemins
locaux.

- **Exporter** écrit un fichier. Avec « Chiffrer avec une phrase secrète », le
  fichier ne s'ouvre qu'avec cette phrase secrète (au moins 8 caractères) : si
  vous l'oubliez, il n'est plus lisible.
- **Importer** lit un fichier et affiche, par catégorie, combien d'éléments
  sont nouveaux, modifiés ou identiques, et la liste de ce qui change.
  Choisissez les catégories et appuyez sur « Importer ». Il ne retire jamais
  rien. Une connexion avec des commandes, une URL saisie à la main, des
  requêtes de démarrage ou des propriétés du pilote arrive sans ces champs,
  sauf si vous cochez « Garder aussi ces champs ». À la fin, la fenêtre liste
  les connexions qui demanderont le mot de passe.
- **Dossier synchronisé** : choisissez un dossier que Git, Syncthing ou un
  dossier réseau maintiennent aligné entre vos ordinateurs, donnez un nom à
  cet ordinateur et appuyez sur « Enregistrer et synchroniser ». Chaque
  ordinateur écrit seulement son fichier (`deer-client-<id>.json`) et lit ceux
  des autres. Ce qui a changé ailleurs arrive ; si un élément a changé des
  deux côtés, la modification la plus récente l'emporte et l'autre version
  reste dans la liste des conflits, avec « Garder la version d'ici » et
  « Prendre l'autre version ». Un élément retiré sur un autre ordinateur ne
  disparaît pas ici : il apparaît dans la liste et c'est vous qui le retirez.
  Avec « Chiffrer les fichiers du dossier », la phrase secrète reste dans le
  magasin d'identifiants du système ; avec « Synchroniser au démarrage et
  toutes les 5 minutes », il le fait tout seul et signale les nouveaux
  conflits. La langue et le thème pris d'un autre ordinateur s'appliquent au
  prochain démarrage.

Les choix sont dans l'[ADR
0021](adr/0021-profilo-e-cartella-sincronizzata.md).

<a id="mongodb-e-redis"></a>

### MongoDB et Redis

**Fichier › Connexions › Nouvelle connexion NoSQL…** crée une connexion à MongoDB
ou à Redis. Vous renseignez le serveur, le port, la base de données (pour
Redis le numéro, en général 0), l'utilisateur et le mot de passe, ou bien une
adresse `mongodb://`, `mongodb+srv://`, `redis://` ou `rediss://` **sans mot
de passe** : le mot de passe se saisit dans son propre champ et va dans le
magasin d'identifiants du système. Les propriétés du pilote (par exemple
`authSource=admin`) s'écrivent une par ligne ; une propriété qui porte le nom
d'un secret est refusée. « Chiffrement » choisit le TLS : sans vérification,
avec le certificat vérifié par une CA (fichier PEM) ou avec le nom du serveur
en plus ; le certificat et la clé du client sont des fichiers PEM, la clé en
PKCS#8 sans mot de passe.
Le port proposé est celui du moteur choisi (27017 pour MongoDB, 6379 pour
Redis) : il suit le moteur tant que vous ne l'avez pas saisi vous-même.

La connexion apparaît dans le navigateur avec les autres ; le double-clic
ouvre l'espace de travail.

- **MongoDB :** à gauche, les bases de données et les collections avec le
  nombre de documents. La page Documents affiche la grille (un champ de
  premier niveau par colonne, les documents imbriqués en JSON) et
  l'arborescence du document choisi ; au-dessus se trouvent le filtre, la
  projection, le tri et la limite (100 par défaut ; les commandes de l'éditeur
  sans limite s'arrêtent à 1000 documents). La page Commandes exécute
  `db.<collezione>.find(…)`, `aggregate([…])`, `countDocuments(…)`, les
  écritures et les index. La page Index les liste, les crée et les supprime
  (pas `_id_`). Importer et exporter lisent et écrivent du JSON : un tableau,
  ou bien un document par ligne (`.jsonl`, `.ndjson`). Si la grille s'est
  arrêtée à la limite, l'export demande s'il faut écrire tous les documents du
  filtre ou seulement ceux de la limite.
- **Redis :** le motif des clés (`utente:*`) se recherche avec `SCAN`, par
  pages d'environ 500 clés ; « Continuer » demande les suivantes, et au-dessus
  figure leur nombre dans la base de données. Une clé s'ouvre dans l'éditeur
  de son type (chaîne, hash, liste, ensemble, ensemble trié, flux), avec
  l'expiration, le renommage (il n'écrase jamais) et la suppression. La
  Console exécute une commande à la fois ; les commandes qui bloquent ou
  changent la connexion (`SUBSCRIBE`, `MULTI`, `AUTH`…) ne s'exécutent pas
  d'ici.

Chaque écriture est d'abord affichée avec la commande qui sera exécutée, puis
confirmée. `FLUSHALL`, `FLUSHDB`, `CONFIG`, `SHUTDOWN` et les commandes
similaires demandent une seconde confirmation dans laquelle vous ressaisissez
le nom de la commande. Avec la lecture seule du profil ou de la politique, les
écritures ne partent pas.

Limites actuelles : le tunnel SSH et le proxy ne valent pas pour ces
connexions ; les plug-ins externes signés ne peuvent pas ajouter de moteurs
non SQL ; avec Redis sans utilisateur, le mot de passe doit être enregistré
dans le profil (il n'est pas demandé) ; `SET` conserve l'expiration avec
`KEEPTTL`, qui exige Redis 6 ou plus.

Les fonctions SQL (éditeur, comparaisons, export et copie, tableaux de bord,
outils, assistant, ligne de commande) ne listent pas ces connexions. Si la
connexion utilisée, dans le navigateur ou dans l'onglet au premier plan, est
NoSQL et que vous choisissez une fonction SQL dans le menu, un message explique que la fonction ne vaut que
pour les bases de données SQL.

<a id="3-navigator-e-oggetti"></a>

## 3. Navigateur et objets

<a id="sfogliare-e-filtrare"></a>

### Parcourir et filtrer

1. Ouvrez l'onglet « Bases de données » et double-cliquez sur une connexion.
2. Ouvrez les schémas, puis les dossiers : « Tables », « Vues »,
   « Procédures et fonctions » et, lorsque la base de données en a, « Vues
   matérialisées », « Séquences », « Déclencheurs », « Synonymes »,
   « Packages ».
3. Sous une table, vous trouvez « Colonnes », « Clé primaire », « Clés
   étrangères » et « Index ».

Le contenu est lu lorsque vous ouvrez un nœud ; « Actualiser » le relit. Un
double-clic sur une table ou une vue ouvre ses données. Pour voir les objets
système, cochez **Fenêtre › Afficher les objets système**. F5 relit aussi le
nœud choisi dans le navigateur.

Ce qui a été lu reste en mémoire, partagé par le navigateur, la complétion
et la recherche, et se relit depuis la base de données après 10 minutes :
ainsi les modifications faites par d'autres clients apparaissent aussi.
Pour changer ce délai, choisissez **Préférences › Avancé**, « Métadonnées
en mémoire (minutes) », de 0 à 1440 ; 0 signifie qu'elles n'expirent
jamais d'elles-mêmes. Le choix s'applique tout de suite, y compris à ce qui
est déjà en mémoire. « Actualiser » et le DDL exécuté depuis Deer Client
relisent de toute façon.

Il y a deux filtres :
- le champ « Filtrer les connexions », en haut, restreint la liste par nom
  de connexion ou de dossier ;
- « Filtrer les schémas et les tables… », par un clic droit sur la
  connexion, masque des schémas et des tables. Remplissez « Inclure des
  schémas », « Exclure des schémas », « Inclure des tables », « Exclure des
  tables ».

Dans les motifs, `*` correspond à n'importe quel texte et `?` à un
caractère. Plusieurs motifs se séparent par des virgules, par exemple
`vendite*, hr`. La casse est ignorée. Un champ « Inclure » vide affiche
tout ; « Exclure » l'emporte toujours. Une connexion filtrée porte
l'étiquette « filtre ».

Autres aides : « Ajouter aux signets » place un objet en haut du
navigateur ; le bouton « Lier à l'éditeur » affiche dans l'arborescence
l'objet de l'onglet actif.

Avec plusieurs tables sélectionnées (Cmd+clic, Ctrl+clic), « Générer le SQL ›
SELECT avec JOIN » les relie par leurs clés étrangères. Deux clés de la même
table vers la même table sont deux rôles : la table visée apparaît deux fois, Là où le serveur ne permet pas de changer de base en restant connecté, comme dans certains services gérés, l'application ouvre une connexion par base : avec une transaction ouverte, elle ne passe pas à une autre et le dit.
avec deux alias. Les autres clés non utilisées et les groupes de tables sans
lien entre eux (`CROSS JOIN`) sont signalés par un commentaire.

Quand le serveur a plusieurs bases avec leurs schémas, les bases sont listées sous la connexion, et les objets de chacune ne sont lus qu'à son ouverture. Une base impossible à ouvrir reste dans la liste avec la raison : hors ligne, en restauration, indisponible, pas d'autorisation d'accès. Les bases système s'affichent avec **Fenêtre › Afficher les objets système**. Dans « Filtrer schémas et tables… » vous choisissez les bases à afficher, ou seulement celle du profil.

Chaque onglet de l'éditeur montre sa base dans une liste : votre choix, ou un `USE` réussi, ne vaut que pour cet onglet. Avec une transaction ouverte, le changement demande confirmation et ne la ferme pas. La complétion, la description au survol et l'ouverture suivent la base de l'onglet et les noms en trois parties. Pour un objet d'une autre base, l'arbre ne propose ni création, ni modification de structure, ni renommage, ni suppression, et le code source n'est pas modifiable.

<a id="le-pagine-di-un-oggetto"></a>

### Les pages d'un objet

Clic droit sur un objet, puis « Ouvrir », « Ouvrir les données » ou
« Afficher le DDL ». Un onglet s'ouvre, avec les pages en bas. Pour une
table :

| Page | Ce qu'elle affiche |
| --- | --- |
| « Propriétés » | Colonnes, types, valeurs par défaut, commentaires. |
| « Clés », « Index » | Clé primaire, clés étrangères, index. |
| « Références » | Les tables qui pointent vers celle-ci. |
| « Déclencheurs » | Les déclencheurs de la table. |
| « Dépendances » | Ce qu'elle utilise et ce qui l'utilise. |
| « Privilèges » | Les privilèges décrits par le pilote. |
| « Statistiques » | Lignes et espace occupé. |
| « Diagramme » | La table et ses voisines. |
| « DDL » | L'instruction qui la crée, avec « Copier » et « Ouvrir dans l'éditeur SQL ». |
| « Données » | Les lignes : voir [Résultats et données](#5-risultati-e-dati). |

![La page Références de la table clienti](assets/references-light.png)

Une vue a « Propriétés », « Dépendances », « Privilèges », « Statistiques »,
« Source » et « Données ». Les procédures et les fonctions ont « Source » et
« Dépendances ». La source est modifiable : changez le texte, appuyez sur
« Enregistrer », lisez l'aperçu et appuyez sur « Exécuter ».

**Erreurs de compilation.** Oracle enregistre une procédure, un package, un trigger
ou une vue même avec des erreurs. Dans ce cas, la page « Source » indique que l'objet
n'est pas valide et liste les erreurs sous le texte : un clic mène à la ligne.

Avec Oracle, le navigateur signale les objets non valides. « Objets non valides… » sur le schéma les liste avec la raison et les recompile dans l’ordre des dépendances, après avoir montré le SQL ; après un DDL, un avis nomme les objets cassés. Dans la sortie de l’éditeur, un clic sur une erreur de compilation mène à la ligne.

Dans le source des procédures, fonctions, déclencheurs et packages, la structure du code est à gauche.

- L'arbre liste routines, variables, curseurs et blocs ; on cherche par nom, un clic ou Entrée mène à la ligne.
- F12 ou Ctrl/Cmd+clic va à la déclaration, la souris posée sur un nom la décrit, Ctrl+Espace complète les noms du code et la signature de l'appel saisi apparaît sous le texte.
- Avec Oracle, la spécification et le corps d'un package sont dans deux onglets : F4 passe de l'un à l'autre et « Enregistrer » concerne celui qui est ouvert. « Compiler… » choisit optimisation, débogage, avertissements, PL/Scope et compilation native.
- Si l'objet a changé sur le serveur, les deux textes sont comparés avant l'enregistrement. Le menu « Créer » du navigateur part d'un modèle ou d'un objet existant, avec l'aperçu du code. Connexion ouverte, la complétion, la signature et la description connaissent aussi les routines, les membres de package, les synonymes et les types du serveur (après `EXEC`, les paramètres sont proposés), et la souris sur une colonne indique son type et sa table. Dans la fenêtre « Nouveau… », « Enregistrer comme modèle » remplace le modèle d'origine par votre code.
- Avec Oracle, « Modifier le code » renomme variables, paramètres, curseurs et routines internes dans leur bloc, extrait la sélection en procédure ou fonction locale, retire les variables inutilisées et ajoute ou retire des traces. Chaque modification est prévisualisée et ne change que le texte : « Enregistrer » l'écrit.

Sous Oracle, l'espace des tables d'un autre schéma demande de pouvoir lire
`DBA_SEGMENTS`.

Sur PostgreSQL avec l'extension pldebugger, « Déboguer » dans la page « Source » exécute pas à pas une fonction ou une procédure PL/pgSQL. F9 ou un clic dans la marge pose un point d'arrêt, F5 lance et continue, F10 passe par-dessus, F11 entre, Maj+F11 sort, Maj+F5 arrête. À la fin la transaction est annulée, sauf choix contraire. S'il manque un composant ou un droit, la commande à transmettre à l'administrateur du serveur s'affiche. En PROD le débogage est désactivé, sauf autorisation dans la stratégie. Les points conditionnels n'existent pas. Le formulaire « Exécuter… » a aussi « Déboguer », qui part des valeurs saisies.

Pendant une pause, le pointeur sur un nom, ou F2 au curseur, montre sa valeur ; les enregistrements et les tableaux s'ouvrent champ par champ et les valeurs modifiées depuis la dernière pause sont mises en évidence et marquées d'un point. F8 ajoute le nom sous le curseur aux expressions observées, que l'on retrouve en rouvrant le même objet : on observe des variables, des champs et des éléments, pas des expressions SQL. Ctrl+F10 exécute jusqu'à la ligne du curseur. Un trigger se débogue depuis sa page ou celle de sa fonction, avec un INSERT, UPDATE ou DELETE d'essai toujours annulé.

Avec Oracle, le débogage utilise `DBMS_DEBUG` et vaut aussi pour les sous-programmes d'un package (F9 dans l'onglet du corps) et pour les déclencheurs. Il faut les privilèges `DEBUG CONNECT SESSION` et, sur les autres schémas, `DEBUG` sur l'objet. Si la routine n'est pas compilée pour le débogage, l'application montre les recompilations et n'exécute que celles choisies ; à la fermeture, elle liste les objets encore compilés pour le débogage et propose de les remettre en état. On voit les variables, les paramètres, les champs des enregistrements et les éléments des collections à indice entier. « Se rattacher à une session externe… » montre le code par lequel l'autre application consent : sans lui rien n'est rattaché, et si vous fermez l'application cette session reprend en 30 secondes.

Limite : toutes les bases de données ne décrivent pas les déclencheurs, les
dépendances ou les privilèges. Dans ce cas, la page l'indique.
Avec MariaDB, les dépendances sont tirées du texte des vues : sans le privilège
`SHOW VIEW` sur une vue, ses liens n'apparaissent pas.

<a id="creare-modificare-ed-eliminare-oggetti"></a>

### Créer, modifier et supprimer des objets

Chaque opération affiche le SQL avant de l'exécuter, dans une fenêtre avec
l'« Aperçu du SQL » et les boutons « Exécuter » et « Ouvrir dans l'éditeur
SQL ». L'aperçu vaut confirmation : « Exécuter » n'en demande une autre que
pour ce qui supprime et dans les environnements protégés. En cas d'erreur, la
fenêtre reste ouverte avec ce que vous avez saisi, et le message indique si
une partie des instructions a déjà été exécutée. En cas de réussite, elle se
ferme et le résultat s'affiche dans une notification. Pendant l'exécution,
« Annuler » l'arrête et « Continuer en arrière-plan » masque la fenêtre, qui
ne revient qu'en cas d'erreur.

- **Créer** : clic droit sur une connexion ou un schéma, « Créer », puis
  « Créer un schéma… », « Créer une vue… » ou « Créer une séquence… ». Sur
  une table, il y a « Créer un index… ».
- **Renommer, tronquer, supprimer** : clic droit sur l'objet, « Renommer… »,
  « Tronquer… » ou « Supprimer… ». Pour supprimer, vous pouvez cocher
  « Supprimer aussi les objets dépendants (CASCADE) ». Cela vaut aussi pour
  plusieurs objets sélectionnés. Une colonne d'une table se supprime sans
  CASCADE ; celles d'une vue ne se suppriment pas. Après la modification,
  l'arbre reste ouvert là où il était.
- **Tables** : « Nouvelle table… » sur un schéma, ou « Modifier la
  structure… » sur une table. Dans les onglets « Colonnes », « Index » et
  « Clés étrangères », vous définissez la table ; l'onglet « SQL » affiche
  le script dans le dialecte de la base de données. Appuyez sur
  « Appliquer » et confirmez. Après « Appliquer », l'onglet continue sur la
  table telle qu'elle est maintenant, même nouvelle ou renommée, et le
  script repart vide. Si un script s'arrête à mi-chemin, il ne reste à
  appliquer que ce qui manque.

Une suppression ne s'annule pas. Tronquer supprime toutes les lignes et, sur
de nombreuses bases de données, cette action est irréversible.

Limites :
- les instructions qui modifient une structure s'exécutent une à la fois. Si
  l'une échoue, les précédentes sont déjà exécutées : le message indique
  laquelle ;
- l'ordre des colonnes existantes ne change pas ;
- lorsqu'une base de données ne sait pas faire une modification, le script
  contient un commentaire qui l'indique.

Un serveur lié se déplie en catalogues, tables et vues ; le DDL d'un répertoire Oracle liste ses fichiers lorsque le serveur le permet, et le signale sinon. Si un dossier est illisible, le message indique la permission généralement nécessaire.

<a id="eseguire-procedure-e-funzioni"></a>

### Exécuter des procédures et des fonctions

Dans le navigateur, **Exécuter…** sur une procédure, une fonction ou un package (PostgreSQL, Oracle, SQL Server, MySQL et MariaDB) ouvre un formulaire avec les paramètres. Pour chacun on choisit une valeur, NULL, un texte vide ou la valeur par défaut. L'appel est affiché avant l'exécution et peut être ouvert dans l'éditeur. « Essayer sans enregistrer » annule tout, sauf un COMMIT interne à la routine. Les sorties, les curseurs et les messages sont affichés ensemble. Les dernières valeurs et les cas de test sont mémorisés ; les valeurs « Confidentiel » ne sont pas enregistrées.

Autres actions sur les objets, toujours avec la commande affichée d'abord :

- **Séquences** : minimum, maximum, cache et cycle à la création ; « Modifier la séquence… » et « Réaligner sur une colonne… », qui la fait reprendre après la plus grande valeur de la colonne.
- **Synonymes** (Oracle et SQL Server) : « Créer un synonyme… » sur un ou plusieurs objets ; avec Oracle, aussi public.
- **Oracle** : dossiers des types, journaux et groupes d'actualisation, et sous la connexion les répertoires et synonymes publics. Le menu permet de créer des liens de base de données, des répertoires et des vues matérialisées, de tester un lien, d'actualiser tout de suite une vue matérialisée et de supprimer une table avec PURGE, sans passer par la corbeille.
- **SQL Server** : types, déclencheurs de base de données, fonctions et schémas de partition, serveurs liés (créer, associer une connexion, tester, supprimer) ; assemblys, clés et certificats en lecture seule.
- Le mot de passe d'un lien de base de données ou d'un serveur lié se saisit dans le formulaire et n'apparaît pas dans l'aperçu.
- **Liste en colonnes…** sur un dossier : tri, sélection multiple, propriétés, colonnes au choix (état, date de modification, lignes quand la base les donne) et filtres par nom, schéma et date, enregistrables sous un nom.

<a id="vincoli-e-trigger"></a>

### Contraintes et triggers

Avec Oracle, SQL Server et PostgreSQL, l'onglet d'une table a la page « Contraintes » : elle liste clés, CHECK, clés étrangères et triggers, et dit si chacun est actif et vérifié sur les lignes existantes.

- Ajouter un CHECK ou un UNIQUE, supprimer une contrainte, activer et désactiver contraintes et triggers, un à un ou tous.
- Avant d'ajouter, d'activer ou de vérifier une contrainte, le programme cherche les lignes qui la violent et les liste au-dessus de l'instruction.
- PostgreSQL ne désactive pas les contraintes ; SQL Server ne désactive que les CHECK et les clés étrangères.

Chaque instruction est d'abord affichée et ne part qu'avec « Exécuter » ; la lecture seule et les environnements protégés s'appliquent comme ailleurs.

<a id="partizioni-spazio-e-indici"></a>

### Partitions, stockage et index

Avec Oracle et SQL Server, le menu des dossiers, tables, partitions et index propose des formulaires qui affichent l'instruction avant de l'exécuter.

- Nouvelle table avec tablespace ou groupes de fichiers, compression, LOB, temporaire ou organisée en index, et table partitionnée ; colonnes calculées et d'identité.
- Index bitmap, sur expression, inversés, compressés, invisibles et locaux (Oracle) ; colonnes incluses, filtre et groupe de fichiers (SQL Server).
- Partitions : diviser, fusionner, déplacer, vider, renommer, échanger et fenêtre glissante, qui exécutée deux fois ne perd aucune ligne. Avec SQL Server aussi les fonctions et schémas de partition.
- Les options payantes d'Oracle, comme le partitionnement, ne servent qu'après avoir coché la case de licence.

Une table a les pages « Partitions » et « Espace », et le concepteur l'onglet « Stockage et partitions » avec les valeurs actuelles : sans modification il ne propose rien. Les options absentes du serveur sont désactivées avec le motif, avant une opération vous voyez les index touchés et les différences qui empêcheraient un échange, et les index peuvent aussi être partitionnés globalement.

<a id="ricerca-nel-testo-e-indici-speciali"></a>

### Recherche en texte intégral et index spéciaux

Avec SQL Server, le menu d'une base, d'un schéma ou d'une table propose « Recherche en texte intégral… » : index avec colonnes, langue, clé et suivi des modifications, lignes indexées, en attente et en erreur, et dernière mise à jour. On y crée, modifie et supprime index et catalogues et on démarre l'alimentation ; chaque instruction est affichée avant, et une alimentation complète peut charger le serveur. Si le composant ou une clé adaptée manque, la fenêtre dit pourquoi.

« Essayer une recherche » cherche des mots ou une phrase et indique si un mot est ignoré, si l'index est en retard ou si le texte manque vraiment.

Le menu d'une table propose aussi « Nouvel index XML, JSON ou vectoriel… ». Le navigateur liste les collections de schémas XML, et le DDL d'une table les inclut avec ses index XML. Les index JSON et vectoriels demandent les versions les plus récentes et n'ont pas encore été testés. Sur les moteurs T-SQL, le DDL de la table recrée aussi les index XML sélectifs, avec chemins et espaces de noms.

- Le concepteur de tables propose les types json et vector quand la version du serveur les possède, et la visionneuse de valeur affiche la dimension d'un vecteur.

<a id="il-diagramma-er"></a>

### Le diagramme ER

![Un diagramme ER](assets/er-light.png)

1. Clic droit sur un schéma, « Diagramme ER ».
2. Faites glisser les tables pour les disposer. Un double-clic sur une table
   l'ouvre.
3. Utilisez la barre : « Zoom arrière », « Zoom avant », « Ajuster »,
   « Réorganiser », « Note » et « Rechercher une table… ».
4. Pour exporter, appuyez sur « PNG… », « SVG… » ou « PDF… » et choisissez
   le fichier.

Les tables déplacées à la main et les notes sont enregistrées par schéma.
« Disposition automatique » oublie les positions enregistrées et conserve
les notes.

<a id="versioni-precedenti"></a>

### Versions précédentes

Après une pause dans la saisie, et avant une modification qui retire beaucoup de texte, le texte de chaque éditeur (même sans fichier ; les consoles non) est enregistré sur l'ordinateur. **Versions précédentes…** (menu Fichier ou menu de l'éditeur) les liste avec date et connexion, cherche dans le texte, les compare côte à côte et restaure tout ou la partie sélectionnée en une seule annulation. Par défaut elles durent 30 jours dans la limite de 20 Mo ; on y change les limites, exclut un onglet ou une connexion et supprime les versions. Les mots de passe reconnus sont enregistrés masqués et reviennent sous la forme `***`.

<a id="confrontare-due-schemi"></a>

### Comparer deux schémas

1. Choisissez **Outils › Comparer les schémas**, ou « Comparer
   avec… » par un clic droit sur un schéma.
2. Choisissez la connexion et le schéma de « Source » et de « Cible », même
   sur des connexions différentes. La page propose le schéma courant ; le
   bouton à côté relit les schémas, si vous en avez créé un hors de
   l'application.
3. Choisissez les options : « Ignorer la casse », « Ignorer les
   commentaires », « Comparer les index », « Différences uniquement »,
   « Supprimer les tables en trop ».
4. Appuyez sur « Comparer ».

Le résultat est une arborescence de tables ajoutées, supprimées, modifiées
et identiques. À côté, vous voyez le DDL de la table dans les deux schémas
et le « Script de migration (cible → source) ». Le script ne s'exécute pas
tout seul : ouvrez-le dans l'éditeur et relisez-le.

Au-dessus du script, vous lisez quelle base de données il modifie : la
connexion, la base de données et le schéma de la cible comparée. « Ouvrir dans
l'éditeur SQL » l'ouvre là, jamais sur une autre connexion. Si vous changez une
connexion, un schéma ou une option, le résultat est retiré : appuyez de nouveau
sur « Comparer ».

Les vues, vues matérialisées, procédures, fonctions, packages, déclencheurs,
séquences et synonymes sont aussi comparés, quand le moteur les a. Le code
est affiché côte à côte, ligne par ligne ; on peut ignorer les espaces, les
commentaires et le nom du schéma, jamais le contenu des textes entre
apostrophes. La case à côté d'un objet (ou la barre d'espace) choisit de
l'appliquer ou non à la cible. Le script suit l'ordre des dépendances et
signale les circulaires. Ce qui n'a pas pu être lu est listé, et la
comparaison est signalée comme incomplète.
Les types définis par l'utilisateur, les jobs Oracle et les événements MySQL sont aussi comparés.

Dans PostgreSQL, l'héritage (`INHERITS`), les partitions et les tables `UNLOGGED`
comptent : des tables qui diffèrent sur ces points apparaissent modifiées, sous
`STRUCTURE`. Le script ne les écrit pas : un commentaire indique pour quelles
tables le faire à la main.

Dans PostgreSQL, deux colonnes `serial` ou identity sont identiques même si
leurs séquences ont des noms différents, et une nouvelle table reçoit sa
propre séquence. Une valeur par défaut qui utilise une séquence partagée
reste une différence.

Dans PostgreSQL, une colonne calculée (`GENERATED ALWAYS AS`) reste calculée
dans le script aussi, et elle n'est pas identique à une colonne normale avec
la même valeur par défaut. Là où la base ne sait pas la modifier sur place,
le script la supprime et la recrée, avec la clé et les index qui l'utilisent
: un commentaire le dit, car ses contraintes `CHECK` et ses droits sont à
remettre à la main. Une colonne normale qui devient calculée perd les valeurs
écrites à la main ; une colonne calculée qui devient normale garde les
siennes, même si elle était virtuelle. Dans les autres moteurs, la différence
se voit, mais la formule est à écrire vous-même : le script dit où.

Dans une clé primaire composée, l'ordre des colonnes compte aussi :
`CREATE TABLE` l'écrit comme dans la source, et une clé avec les mêmes colonnes
dans un autre ordre apparaît modifiée et le script la refait. Là où la base ne
sait pas la changer, un commentaire le dit.

Lorsqu'il supprime les tables en trop, le script supprime d'abord celles qui
référencent, puis celles qui sont référencées. Si les clés étrangères forment un
cycle, un commentaire le dit et les contraintes sont supprimées avant les
`DROP` ; si une table qui reste pointe vers une table supprimée et que le script
ne peut pas ôter la contrainte, un commentaire le signale.

Dans SQLite et DuckDB, une clé étrangère ne se déclare qu'à la création de la
table : pour une nouvelle table, le script l'écrit dans le `CREATE TABLE`, en
créant d'abord les tables référencées. Le commentaire qui demande de
reconstruire la table reste pour les tables qui existent déjà et, dans DuckDB,
pour les clés impossibles à écrire ainsi (un cycle, des colonnes référencées qui
ne sont pas la clé primaire, ou une règle que le moteur refuse).

Avec « Comparer les index », ce qu'un index a en plus de ses colonnes compte
aussi : la condition `WHERE`, les expressions, l'ordre, les colonnes
incluses. Le script le réécrit tel quel. Si la destination est un autre
moteur qui ne sait pas l'écrire, le script le dit dans un commentaire et
garde l'index existant.

<a id="test-delle-routine"></a>

### Tests de routines

« Tests de routines… » (menu Outils, ou « Créer un test… » par clic droit sur une procédure ou une fonction) enregistre des vérifications à rejouer. Chaque cas a une préparation, un appel, un nettoyage et des vérifications sur une valeur, sur les lignes d'un résultat, sur le contenu lu par une requête ou sur une erreur attendue.

Avec Oracle, la fenêtre offre aussi « Profil par lignes » (temps et exécutions de chaque ligne, la plus lente d'abord, avec la différence par rapport au profil précédent), « Profil de tous les cas » avec le filtre des lignes jamais exécutées, « Arbre des appels » avec temps propre et total et « Suites utPLSQL… », qui exécute les suites du schéma et rapporte leurs décomptes. Les données de l'appel sont annulées ; s'il manque des composants ou des droits, le script pour l'administrateur s'affiche et rien n'est installé.

« Enregistrer depuis une exécution… » exécute l'appel et propose quoi vérifier. Dans l'appel, `:out_nom` est une valeur de sortie et `:cursor_nom` un curseur ; `${nom}` est une variable, et les noms réservés ne sont pas enregistrés.

Tout s'exécute dans une transaction annulée à la fin. Un COMMIT dans la routine ne peut pas être annulé : l'application prévient avant et, si elle le détecte, aussi dans le résultat, puis valide le nettoyage. Si la signature de la routine change, le cas est à mettre à jour. Rien ne s'exécute en lecture seule ; en production un choix à part est demandé.

La suite s'enregistre dans un fichier et s'exécute aussi en ligne de commande avec `--cli test --suite file.json --connection nom --report resultat.xml` ; le rapport est un XML au format JUnit et le code de sortie n'est pas nul si un test échoue. Les valeurs réservées viennent des variables d'environnement `DEER_SECRET_nom`.

<a id="progettare-un-modello-prima-del-database"></a>

### Concevoir un modèle avant la base de données

Le concepteur dessine des entités et des relations avant que la base de
données existe, et enregistre le dessin dans un fichier `.deermodel` à
conserver dans Git à côté du code.

1. Choisissez **Outils › Concevoir un modèle…**.
2. « Entité » ajoute une entité : nom, description, attributs avec un type
   abstrait (`integer`, `bigint`, `decimal(p,s)`, `double`, `text(n)`,
   `boolean`, `date`, `time`, `timestamp`, `uuid`, `json`, `binary`),
   obligatoire, clé, valeur par défaut ; en dessous, contraintes d'unicité et
   index. Un double-clic sur une entité la modifie.
3. « Relation » lie un enfant à un parent : cardinalité `1:N`, `1:1` ou `N:M`,
   attributs de la clé étrangère (ceux qui manquent sont créés avec le type du
   parent), règle à la suppression. Une `N:M` devient une table de liaison
   avec les clés primaires des deux entités. « Relations… » les liste pour les
   modifier ou les retirer.
4. « Annuler » et « Rétablir » (Ctrl+Z, Ctrl+Maj+Z) valent pour les entités,
   les relations et les notes ; déplacer les entités ne compte pas comme une
   modification à annuler.
5. « Enregistrer » (Ctrl+S) écrit le fichier. Le JSON est canonique : entités
   et relations par ordre de nom, deux enregistrements du même modèle donnent
   les mêmes octets.

« DDL… » affiche le DDL pour le moteur choisi, avec les types de ce moteur
(par exemple `uuid` devient `UUID` sur PostgreSQL et `CHAR(36)` sur SQLite).
Vous le copiez ou vous l'enregistrez dans un `.sql`. Pour l'appliquer,
choisissez la connexion et le schéma et appuyez sur « Exécuter… » : le script
passe par la fenêtre des actions SQL et ne s'exécute qu'après la confirmation.

Un moteur peut ne pas avoir tout ce que demande le modèle : Trino, par
exemple, n'a ni clés, ni index, ni valeurs par défaut. Dans ce cas un avis
au-dessus du script dit combien d'éléments se perdent, le script les énumère
au-dessus de leur table et ne contient que des instructions que le moteur
possède. « Exécuter… » demande d'abord, table par table, si les créer sans
ces éléments convient ; avec « Annuler » rien ne s'exécute. C'est en
revanche le connecteur du catalogue Trino qui accepte ou non `NOT NULL`, les
commentaires et certains types, et cela ne se voit qu'à l'exécution.

« Comparer… » compare le modèle avec un schéma : les tables à créer, celles
qui ne sont que dans la base de données et les différences de colonnes, de
clés et d'index, avec le script qui aligne la base de données sur le modèle.
Ce script aussi ne s'exécute qu'après la confirmation, sur la connexion et le
schéma comparés ; après l'exécution, la comparaison est refaite. Si vous changez
la connexion, le schéma, les options ou le modèle, le script est retiré : appuyez
de nouveau sur « Comparer ».

« Depuis la base… » tire le modèle d'un schéma qui existe : les tables
deviennent des entités, les clés étrangères des relations, les index uniques
des contraintes d'unicité. Les types qui n'ont pas de type abstrait deviennent
`text` et sont listés dans un avertissement.

Un index avec une condition, ou un index unique sur une expression, n'entre
pas dans le modèle : l'avertissement le liste, et « Comparer… » n'y touche
pas.

La barre du diagramme exporte aussi en « PDF… », vectoriel, en plus de PNG,
SVG et GraphML.

<a id="progetti-di-database-e-pacchetti"></a>

### Projets de base de données et paquets

**Outils › Projet de base de données…** ouvre un projet `.sqlproj` en arborescence de fichiers et d'objets ; Entrée ou un double clic ouvre le fichier dans l'éditeur. « Créer depuis la base… » écrit un nouveau projet à partir de la connexion en cours, un fichier par objet. Dans les projets qui listent leurs fichiers, la liste suit les objets rapportés ou retirés. Dans « Comparer », « La base de données est la source de la comparaison » inverse le sens entre base et paquet.

« Vérifier les références » signale les objets nommés mais absents, les doublons et les fichiers manquants, avec saut à la ligne. « Construire » utilise le `dotnet` installé, après avoir montré la commande. « Comparer avec la base » liste les différences ; « Reporter dans le projet » n'écrit que les fichiers des objets choisis.

L'onglet « Paquets » extrait, exporte, importe, compare et publie des paquets DACPAC et BACPAC avec le `sqlpackage` installé. Avant de publier on lit les risques, les modifications et le script ; perdre des données demande un choix explicite. Cela fonctionne avec l'authentification Windows intégrée ou Microsoft Entra interactive : avec un mot de passe l'opération ne démarre pas, faute de moyen sûr de le transmettre.

<a id="cercare-oggetti-e-dati"></a>

### Rechercher des objets et des données

Pour un objet, par son nom :

1. Choisissez **Navigation › Rechercher dans la base…** (Cmd+Maj+D,
   Ctrl+Maj+D).
2. Saisissez le nom, avec `*` et `?` si nécessaire.
3. Cochez ce qu'il faut rechercher : « Tables », « Vues », « Colonnes »,
   « Procédures et fonctions ». Dans « Où : », choisissez « Connexions
   ouvertes » ou « Toutes les connexions ».
4. Appuyez sur « Rechercher ». Un double-clic ouvre l'objet.

Pendant une recherche, vous pouvez changer le nom ou les options et appuyer
sur Entrée, ou sur « Rechercher » : la recherche précédente s'arrête et la
nouvelle démarre, et seuls les nouveaux résultats restent dans la liste.
Avec le même nom et les mêmes options, le bouton devient « Annuler » et
arrête la recherche sans en relancer une.

Pour un texte dans les données :

1. Choisissez **Navigation › Rechercher dans les données…**.
2. Choisissez le « Schéma », saisissez le texte et les « Lignes par table ».
3. Appuyez sur « Rechercher », puis sur « Ouvrir la requête » pour la table
   trouvée.

Limite : la recherche dans les données lit beaucoup de tables et peut durer
longtemps. « Annuler » l'arrête.

La fenêtre part du schéma choisi dans le navigateur. Les nombres, les dates, les
enum et le JSON sont recherchés comme du texte, sous la forme que donne la base ;
les colonnes binaires ne sont pas recherchées. Le texte est pris à la lettre, `%` et `_` compris. « 100+ » signifie que le comptage
s'est arrêté à la limite.

Sur SQL Server, si un verrou empêche la lecture, la recherche ignore la table
et affiche l’erreur sur la ligne correspondante. Les résultats sont partiels.
Relancez la recherche une fois la transaction bloquante
terminée.

<a id="la-copia-locale-del-catalogo"></a>

### La copie locale du catalogue

Deer Client garde pour chaque connexion une copie locale des noms de schémas, tables, colonnes, clés et routines. La complétion et la recherche globale s'en servent dès le démarrage, même connexion fermée et sans mot de passe, par exemple pour savoir où existe la colonne `codice_cliente`. Ce qui n'a pas encore été relu est marqué « non vérifié » avec son âge ; l'analyse des requêtes ne s'y fie pas.

L'espace par connexion se règle dans Préférences › Avancé ; s'il manque quelque chose, la recherche le dit. Le menu de la connexion permet de désactiver ou de supprimer la copie. Elle ne contient ni données des tables ni mots de passe.

<a id="cercare-nel-sorgente"></a>

### Chercher dans le code source

Pour trouver un texte dans les vues, procédures, fonctions, packages, déclencheurs et types :

1. Choisissez **Naviguer › Chercher dans le code source…**.
2. Saisissez le texte. Vous pouvez demander une expression régulière, le mot entier, la casse, et ignorer les commentaires ou le texte entre apostrophes.
3. Cochez « Base de données » et choisissez la connexion, le schéma et les types ; indiquez aussi un « Dossier de scripts » pour chercher le même texte dans les fichiers. Sur SQL Server, « Bases de données » permet de choisir plusieurs bases du même serveur ; pour un seul mot, le serveur écarte d'abord les objets qui ne le contiennent certainement pas.
4. Appuyez sur « Chercher ». Chaque ligne indique l'origine, l'objet, le numéro de ligne et le contexte ; le code à cet endroit apparaît en dessous. « Ouvrir l’objet », ou un double clic, ouvre l'objet.

« État » et « Modifiés depuis » fonctionnent sur Oracle, SQL Server et, pour les routines, MySQL et MariaDB. Les objets chiffrés, brouillés ou sans autorisation figurent dans « Non contrôlés ». « Enregistrer… » conserve la recherche, pas le code ; « Exporter… » écrit les résultats en CSV. Les objets système ne sont examinés que si le navigateur les affiche.

<a id="trovare-i-dati-personali-regole-e-audit"></a>

### Données personnelles, règles et audit

**Base de données › Chercher des données personnelles…** lit, seulement après « Chercher », un échantillon de lignes de chaque table du schéma (500 sauf changement) et reconnaît adresse électronique, téléphone, IBAN, cartes de paiement et code fiscal italien. Vous pouvez ajouter vos règles, une par ligne, sous la forme `nom = expression régulière`.

Pour chaque colonne on voit le type probable, le pourcentage et la fiabilité, jamais les valeurs. Une colonne « non contrôlée » (droits, délai, type binaire, annulation) n'est pas une colonne sans données sensibles, et les lignes hors de l'échantillon n'ont pas été lues.

« Masquer dans l'application » ajoute les colonnes au masquage. « Enregistrer le rapport… » écrit un CSV avec les droits directs de lecture. Sur SQL Server « Enregistrer les étiquettes sur le serveur… » montre les instructions et ne les exécute qu'après confirmation.

Dans **Administration**, SQL Server et Oracle listent les règles sur les lignes, les colonnes masquées, les règles d'audit et le journal d'audit. Le champ de filtre cherche dans les lignes lues. Un journal vide ne veut pas dire qu'il n'y a eu aucun accès. Sur SQL Server on peut aussi masquer ou démasquer une colonne, accorder ou révoquer UNMASK et activer ou désactiver une règle sur les lignes : la commande est montrée avant. L'onglet des données avertit quand une table a des règles.

- Dans le journal d'audit, on peut lire une période choisie et demander si une table est auditée : sans couverture, l'application ne dit pas « aucun accès ». « Nouvelle règle d'audit… » montre la commande avant de l'exécuter. Sous SQL Server, « Aperçu et qui ne voit pas… » essaie le masquage sur quelques lignes, et l'extinction d'une règle sur les lignes indique qui verra plus de données.

<a id="note-sugli-oggetti"></a>

### Notes sur les objets

Une note explique à quoi sert un objet, d'où viennent les données, ce qu'il ne
faut pas faire. Elle s'écrit en Markdown.

1. Clic droit sur la connexion (la note de la base de données), sur un schéma,
   une table, une vue ou une colonne, puis **Note…**.
2. Écrivez la note et appuyez sur « Enregistrer ». « Supprimer la note » la
   retire.
   Si la note a changé entre-temps dans le fichier, par exemple après un
   `git pull`, le client montre la nouvelle version et demande avant de la
   remplacer.

Où elle est enregistrée :
- si la connexion vient d'un projet partagé (**Fichier › Connexions › Ouvrir un projet
  partagé…**), dans le fichier `deer-client.notes.json` du dossier du projet,
  à côté de `deer-client.project.json`. Faites un commit du fichier : les
  personnes qui ouvrent le même projet voient les mêmes notes, et après un
  `git pull` les nouvelles notes apparaissent toutes seules ;
- sinon dans `notes.json`, dans le dossier de configuration, seulement pour
  vous. La fenêtre indique lequel des deux.

Où elle s'affiche :
- dans le navigateur, un crayon à côté du nom ; le texte dans l'infobulle ;
- dans la complétion de l'éditeur, la première ligne à côté de la table ou de
  la colonne, toute la note dans l'infobulle ;
- dans la documentation du schéma (**Outils › Documentation
  de la base de données…**), sous le titre, sous chaque table et dans une
  colonne « Note » ;
- dans le contexte de l'assistant IA, comme commentaire au-dessus de la table
  ou de la colonne. La note d'une colonne masquée n'est pas envoyée.

Lorsque la base de données a des commentaires (PostgreSQL, Oracle, H2 et
d'autres), « Écrire aussi comme COMMENT… » enregistre la note et propose
l'instruction qui l'écrit comme commentaire de l'objet, sans les signes du
Markdown. L'instruction s'affiche d'abord et ne s'exécute qu'avec « Exécuter ».
SQLite et SQL Server n'ont pas de commentaires ; MySQL et
MariaDB en ont sur les tables, mais pas sur les colonnes sans en réécrire la
définition, et là, la proposition n'existe pas.

<a id="generare-lo-script-di-uno-schema"></a>

### Générer le script d'un schéma

**Outils → Générer le script…**, ou la même entrée sur un schéma ou une base du navigateur, écrit le script d'un schéma ou de tous les schémas : structure seule, données seules ou les deux. L'aperçu montre le texte et un récapitulatif de ce qui est illisible, reconstruit en partie ou en dépendance circulaire ; la même liste figure dans les commentaires en tête du script. Rien n'est exécuté.

- On choisit les types d'objet, les droits sur les tables et les vues, **CREATE** ou **DROP et CREATE**.
- Le nom du schéma (avec un seul schéma) et le tablespace ou groupe de fichiers sont conservés, retirés ou remplacés.
- **Enregistrer…** écrit un seul fichier ou, avec un fichier par objet, un dossier de fichiers numérotés dans l'ordre des dépendances et le script principal `00_main.sql`, qui les contient tous. Les données sont lues à l'enregistrement.
- Avec la structure seule, le script s'ouvre aussi dans l'éditeur. Deux générations du même schéma donnent des fichiers identiques.
- Les utilisateurs, rôles, jobs et liens vers d'autres bases ne sont pas inclus ; les autorisations sur les routines le sont (PostgreSQL, Oracle, SQL Server).
- **Créer seulement si absent** est le troisième choix de création, aussi depuis le menu d'un objet ; **Créer comme…** ouvre dans l'éditeur le source avec un nouveau nom.
- Avec un autre nom de schéma déjà existant, les objets de même nom sont ignorés et listés dans le résumé.
- **Enregistrer un instantané…** écrit dans un fichier le DDL des schémas, sans données ; **Comparer deux instantanés…** montre les changements, même sans connexion.
- **Essayer dans un schéma vide…** crée la structure dans un schéma sans objets, après confirmation, et la compare à l'original. Sous SQL Server le script reprend aussi les contraintes CHECK et l'historique des lignes. La documentation peut inclure les autorisations et tous les schémas à la fois.
- Sans **Options d’espace**, les tablespaces, le stockage, la compression et le facteur de remplissage sont omis. Avec une **Version de destination**, le résumé liste, avant l’enregistrement, ce que cette version n’a pas.
- **Copier vers un autre serveur…** recrée les schémas choisis sur une connexion du même moteur : il montre d’abord tout le script, puis après confirmation crée les connexions, les utilisateurs et les objets, copie les données et en dernier les triggers et les travaux. Des mots de passe, seule l’empreinte est copiée, là où le serveur la donne ; sinon reste un commentaire avec `<password>`. Un objet déjà présent n’est pas touché. La documentation d’une tâche planifiée comprend tous les types d’objets et les autorisations, aussi pour plusieurs schémas.

Sur un objet du navigateur, **Script de création** écrit **CREATE** ou **DROP et CREATE** dans l'éditeur ou directement dans un fichier. La documentation de la base liste aussi les packages, déclencheurs, séquences et synonymes.

<a id="4-editor-sql"></a>

## 4. Éditeur SQL

<a id="aprire-un-editor"></a>

### Ouvrir un éditeur

- **Fichier › Nouveau script SQL** (Cmd+T, Ctrl+T) crée un fichier `.sql`
  dans le dossier des scripts. S'il reste vide, le fichier est supprimé à la
  fermeture.
- Un script ouvert que vous renommez depuis le panneau Scripts (aussi en
  renommant son dossier) reste dans le même onglet, sous le nouveau nom. Si vous
  le supprimez, l'onglet garde le texte mais n'a plus de fichier.
- **Fichier › Nouvelle console SQL** (Cmd+Alt+T, Ctrl+Alt+T) ouvre un
  éditeur jetable : il ne demande pas d'enregistrer et ne revient pas au
  prochain démarrage.
- Clic droit sur une connexion, « Nouvel éditeur SQL ».

En haut de l'éditeur, choisissez la connexion dans le champ « Connexion… ».
À côté, vous voyez l'environnement et le champ « Schéma » : le schéma des
objets nommés sans schéma.

<a id="codifiche-e-fine-riga"></a>

### Encodages et fins de ligne

Les scripts s'ouvrent en UTF-8 (avec ou sans BOM), UTF-16 et encodages sur un octet ; un fichier binaire est refusé. En cas de doute, l'application demande, avec un aperçu. La barre d'état montre l'encodage et la fin de ligne ; on peut y rouvrir ou enregistrer avec un autre encodage, ou changer la fin de ligne. L'enregistrement les conserve ; un caractère absent de l'encodage arrête l'écriture en indiquant ligne et colonne. En ligne de commande : `--encoding`.

<a id="aprire-file-dal-sistema"></a>

### Ouvrir des fichiers depuis le système

Les fichiers déposés sur la fenêtre s'ouvrent chacun dans un onglet. Au démarrage on peut indiquer des fichiers, `--connection nom` et `--database nom` ; si l'application est ouverte, ils arrivent dans la même fenêtre. Les paquets Linux et macOS déclarent `.sql`, `.deernb` et les fichiers de plan (`.sqlplan`, `.dcplan`) sans changer le programme par défaut ; sur macOS le double-clic ouvre aussi le fichier dans l'application déjà ouverte. Sur Windows, « Associer les fichiers… », dans le menu Fenêtre de l'application installée, ajoute Deer Client à « Ouvrir avec » pour l'utilisateur courant et le retire. Les fichiers de plus de 50 Mo ne s'ouvrent pas dans l'éditeur. Ouvrir un fichier n'exécute rien.

<a id="menu-delle-schede"></a>

### Menu des onglets

Par clic droit sur l'onglet, ou « Fichier ▸ Onglet », on le renomme (le fichier ne change pas), on l'épingle, on ferme les autres ou ceux de droite, on copie le chemin ou on affiche le dossier. Les onglets épinglés restent devant, survivent à « Tout fermer » et reviennent à la réouverture. « Déplacer dans l'autre groupe », ou un onglet glissé sur le bord droit, place à côté un second groupe d'onglets : on peut ensuite les glisser de l'un à l'autre, et le groupe disparaît avec le dernier. Le nom et l'épinglage valent aussi pour les notebooks et les objets.

Le même menu divise le script en deux vues, en haut et en bas ou côte à côte, chacune avec son curseur et son défilement et une seule annulation : les commandes de l'éditeur utilisent le curseur de la vue où vous êtes. On peut aussi donner une couleur à la connexion : elle apparaît en petit carré sur l'onglet et à côté du signe de l'environnement, sans le remplacer. La division et les couleurs se retrouvent à la réouverture.

<a id="impostazioni-di-sessione"></a>

### Réglages de session

Par « Fichier ▸ Onglet » (ou le menu de l'onglet), on choisit pour SQL Server et Oracle les options de la session de cet onglet. Les instructions sont affichées avant application, renvoyées après reconnexion, et l'onglet aux valeurs modifiées porte ⚙.

En cochant « Valeurs par défaut des onglets de cette connexion », les valeurs valent aussi pour les nouveaux onglets, après une reconnexion et à la réouverture. « Ignorer les résultats », dans la barre de l'éditeur, lit toutes les lignes sans les garder et indique la durée et le nombre de lignes ; les confirmations sont celles d'une exécution normale.

<a id="preferiti-da-tastiera"></a>

### Favoris au clavier

« Fichier ▸ Favoris au clavier » contient les commandes des neuf premières requêtes favorites de la connexion ; la touche s'attribue dans la fenêtre des raccourcis, qui signale les conflits. La sélection, ou le nom sous le curseur, est proposée comme valeur du premier paramètre : on la voit et on confirme avant l'exécution.

**Outils › Outils externes › Commandes personnelles…** ajoute des programmes et des actions sur les objets. Un programme reçoit ses arguments un par ligne, avec les marqueurs `{file}`, `{selection}`, `{object}`, `{server}` et `{database}` (aucun pour les mots de passe), démarre sans shell, affiche sa sortie dans une fenêtre et peut être arrêté ; `forbidExternalTools` dans la politique l'interdit, ainsi que la commande qui ouvre le terminal dans le dossier du projet. Une action est une instruction SQL pour un type d'objet, dans son menu du navigateur : `{name}` devient le nom entre guillemets ; une lecture s'exécute aussitôt, le reste s'affiche dans l'éditeur et c'est vous qui l'exécutez. Une requête favorite peut aussi utiliser `{name}` pour le nom sous le curseur ; pour les procédures, enregistrez l'appel en favori et donnez-lui une touche.

<a id="confrontare-file-e-cartelle"></a>

### Comparer des fichiers et des dossiers

« Fichier ▸ Comparer deux fichiers » les affiche côte à côte et modifiables, les mots changés soulignés ; on peut ignorer espaces, casse et commentaires sans toucher aux chaînes, copier un bloc, annuler et enregistrer, avec confirmation si le fichier a changé à l'extérieur. « Comparer deux dossiers » liste les fichiers identiques, différents ou d'un seul côté et enregistre un rapport. Limite : 2 Mo par fichier. « Comparer deux textes… » ouvre les deux vues vides pour les coller ; « Rapport » enregistre aussi les lignes différentes de deux fichiers ou de deux textes.

<a id="eseguire-unistruzione-o-uno-script"></a>

### Exécuter une instruction ou un script

| Pour | Faites |
| --- | --- |
| Exécuter l'instruction sous le curseur, ou la sélection | « Exécuter », ou Cmd+Entrée (Ctrl+Entrée) |
| Exécuter tout le script | Cmd+Maj+Entrée (Ctrl+Maj+Entrée) |
| Exécuter dans un nouvel onglet de résultats | Cmd+Alt+Entrée (Ctrl+Alt+Entrée) |
| Exécuter du curseur à la fin | Alt+Maj+Entrée |
| Exécuter le script avec chaque résultat dans un onglet | Cmd+Alt+Maj+Entrée (Ctrl+Alt+Maj+Entrée) |
| Arrêter la requête en cours | Le bouton d'arrêt, ou **Éditeur SQL › Annuler la requête** |

Les instructions sont séparées par un point-virgule. Une ligne vide suffit
aussi, si une autre instruction commence après : une ligne vide avant `WHERE`
ne coupe pas un `DELETE`.

Si, cinq secondes après l'annulation, l'instruction s'exécute encore (le pilote
ou le serveur n'en tient pas compte), « Fermer la connexion… » apparaît à côté
du bouton d'arrêt. Après une confirmation, la connexion de l'éditeur est fermée
puis rouverte : l'instruction est interrompue et n'est pas exécutée à nouveau,
et les modifications non validées de la transaction ouverte sont perdues.

Les mêmes commandes sont dans le menu **Éditeur SQL** et dans le menu du
clic droit de l'éditeur. Sous l'éditeur se trouvent trois onglets :
« Résultats », « Sortie » (une ligne par instruction, avec le résultat, les
lignes et la durée) et « Plan ».

Le script est découpé en instructions en tenant compte des blocs PL/SQL, du
terminateur `/` et des dollar quotes de PostgreSQL. Il s'arrête à la
première instruction qui échoue.

Un script avec plusieurs requêtes donne plusieurs onglets : « Résultat 1 »,
« Résultat 2 » et ainsi de suite. Cmd+Alt+Droite (Ctrl+Alt+Droite) passe au
suivant. Cmd+Maj+R (Ctrl+Maj+R) affiche ou masque les résultats ; Cmd+Maj+M
(Ctrl+Maj+M) les agrandit.

Pour donner un nom à un résultat, écrivez `-- @name` et le nom dans un
commentaire juste au-dessus de la requête, sans ligne vide entre les deux :

```sql
-- @name Clients actifs
SELECT * FROM clienti;

-- @name Commandes de décembre
SELECT * FROM ordini;
```

Les onglets s'appellent « Clients actifs » et « Commandes de décembre ». Le nom
ne vaut que pour la requête qui suit ; s'il est long, il est abrégé sur l'onglet
et affiché en entier dans l'infobulle. Pour les autres clients, c'est un
commentaire ordinaire.

**Éditeur SQL › Exécuter › Compter les lignes de la requête** indique combien de lignes
la requête renverrait, sans les lire.

<a id="parametri-e-variabili"></a>

### Paramètres et variables

Une requête peut avoir des paramètres : `:nome`, `?` et `${nome}`.

```sql
SELECT * FROM ordini WHERE cliente_id = :cliente AND importo > ?;
```

Lorsque vous l'exécutez, la fenêtre « Paramètres » s'ouvre. Pour chaque
paramètre, choisissez le type et saisissez la valeur :
- « Texte » est mis entre apostrophes, avec les apostrophes doublées ;
- « Nombre » est vérifié ;
- « NULL » ;
- « Expression » est insérée telle quelle.

Appuyez sur « Exécuter ». « Exécuter sans substitution » envoie la requête
telle qu'elle est écrite. Les valeurs restent en mémoire pour la fois
suivante.

Une variable se définit dans le script, avec une ligne que le client traite
lui-même. Elle vit dans l'onglet, et son nom ne distingue pas les majuscules
des minuscules :

```sql
@set cliente = 2
SELECT * FROM ordini WHERE cliente_id = ${cliente};
```

La valeur d'un `@set` peut utiliser les variables définies avant, même dans un
texte entre apostrophes : après `@set anno = 2026`,
`@set inizio = '${anno}-01-01'` vaut `'2026-01-01'`. Dans une instruction, au
contraire, ce qui est entre apostrophes reste tel quel : utilisez `${inizio}`
sans apostrophes. Dans un `@set`, un nom pas encore défini reste tel quel.

Limite : les paramètres et les variables sont substitués dans le texte avant
l'exécution. Ce ne sont pas des paramètres du pilote.

Des lignes vides et des commentaires, de ligne ou de bloc, peuvent séparer
les lignes `@set`, `@include` et `@export`.

Dans un script, `@include autre.sql` exécute un autre fichier à cet endroit et
`@export ordini.csv` écrit dans le fichier le résultat de l'instruction
suivante. Un chemin relatif part du dossier du fichier qui contient la
commande, même quand ce fichier est inclus par un autre.

<a id="script-di-sqlplus-e-di-sqlcmd"></a>

### Scripts SQL*Plus et sqlcmd

Les scripts écrits pour Oracle ou SQL Server s'exécutent sans retouche, avec « Exécuter comme script… » dans le menu contextuel de l'éditeur ou depuis la fenêtre d'exécution d'un script. Sur Oracle, « Exécuter le script » ouvre aussi cette fenêtre quand le texte contient des commandes ou des variables SQL*Plus.

- Oracle : `@`, `@@`, `START`, `DEFINE`, `UNDEFINE`, `&nom`, `&&nom`, `ACCEPT`, `PROMPT`, `SET` (DEFINE, SERVEROUTPUT, ECHO, FEEDBACK), `SPOOL`, `EXEC`, `DESC`, `SHOW ERRORS`, `WHENEVER SQLERROR`, `REM`, `CONNECT`, `EXIT`.
- SQL Server, avec le « Mode sqlcmd » activé : `:setvar`, `$(nom)`, `:r`, `:connect`, `:on error`, `:out`, `:exit`. `GO 5` répète le lot cinq fois même sans ce mode.
- Avant le départ on voit, avec la ligne, les fichiers manquants, les commandes non prises en charge, les fichiers qui seront écrasés et les variables à remplir. `CONNECT` n'utilise que le nom d'une connexion enregistrée : le mot de passe écrit dans le texte est écarté. `HOST` et `!!` ne sont jamais exécutés.

En ligne de commande, les mêmes scripts s'exécutent avec `--sqlcmd` et `--define nom=valeur`. Sur Oracle, `VARIABLE` déclare des paramètres utilisés comme `:nom` et affichés avec `PRINT`, curseurs compris ; `COLUMN` (HEADING, FORMAT, NOPRINT), `BREAK ON` et `TTITLE`/`BTITLE` s'appliquent à la sortie texte.

<a id="completamento"></a>

### Complétion

![La complétion des colonnes](assets/completion-light.png)

Appuyez sur Ctrl+Espace, sur tous les systèmes. Haut et Bas choisissent,
Entrée ou Tab insèrent, Échap ferme. La complétion propose des schémas, des
tables, des colonnes avec leur type, des mots-clés et des `JOIN` à partir
des clés étrangères.

Elle s'ouvre aussi toute seule pendant la saisie : juste après un point, à la
troisième lettre d'un nom et, là où va le nom d'une table (après `FROM`,
`JOIN`, `INSERT INTO`, `UPDATE`), dès la première. C'est activé par défaut :
pour le désactiver, décochez « Ouvrir la complétion pendant la saisie » dans
**Préférences › Éditeur**.

La souris sur une table en affiche les colonnes. Cmd+clic (Ctrl+clic)
l'ouvre.

<a id="correzioni-rapide-e-rinomina"></a>

### Corrections rapides et renommage

Alt+Entrée (ou la marque `*` en marge) affiche les corrections disponibles au curseur. Elles ne changent que le texte, s'annulent avec un seul Annuler et n'exécutent rien sur la base.

- Développer `*`, qualifier les colonnes (les colonnes du catalogue doivent être chargées), ajouter un alias.
- «= NULL» devient «IS NULL» : le résultat peut changer, et l'application le signale.
- Les tables séparées par une virgule deviennent des JOIN ; le numéro de l'ORDER BY devient le nom de la colonne.
- F2 renomme un alias, une CTE ou un alias de colonne, seulement aux vrais emplois.

Avec plus d'une modification, les différences sont montrées d'abord. Dans les dialectes autres que PostgreSQL, Oracle et SQLite il ne reste que l'ajout d'alias, «IS NULL» et le numéro de l'ORDER BY.

<a id="formattare"></a>

### Formater

Appuyez sur « Formater », ou sur Cmd+Maj+F (Ctrl+Maj+F). Les options sont
dans **Préférences › Formatage SQL** : « Mots-clés en majuscules » et
« Indentation (espaces) », avec un aperçu.
Les lignes des commandes `@set`, `@include` et `@export` restent telles
qu'elles sont écrites.

Cmd+/ (Ctrl+/) commente ou décommente les lignes ; Cmd+Alt+/ (Ctrl+Alt+/) le
fait par bloc. « Majuscules » et « Minuscules » sont dans le menu du clic
droit.

Avec une connexion Oracle ou SQL Server, les blocs, procédures, fonctions, packages, corps de type et déclencheurs sont aussi indentés ; les blocs des autres moteurs restent tels quels. Si le résultat ne peut pas être prouvé identique, ou si le code est incomplet, le texte ne change pas et le journal indique la ligne. Rien n'est touché entre `-- @formatter:off` et `-- @formatter:on`.

Sur la même page, on aligne paramètres et affectations, on change uniquement la casse, on essaie les choix sur son code et on enregistre des profils nommés. « Enregistrer dans le projet » écrit `.deer-format.properties` dans le dossier des scripts : il vaut pour toute l'équipe et en ligne de commande ([CLI.md](CLI.md)).

**Édition › Formater des fichiers…** prend des fichiers ou un dossier, montre chaque fichier avant et après, et n'écrit qu'avec « Écrire » et la confirmation.

<a id="piano-di-esecuzione"></a>

### Plan d'exécution

![Le plan d'exécution](assets/plan-light.png)

1. Placez le curseur sur l'instruction.
2. Appuyez sur « Plan », ou sur Cmd+E (Ctrl+E).
3. L'onglet « Plan » affiche une arborescence avec « Opération », « Coût »,
   « Lignes estimées », « Lignes réelles » et « Détails », et le texte en
   dessous.

**Éditeur SQL › Plan avec exécution (ANALYZE)** (Cmd+Maj+E, Ctrl+Maj+E)
mesure réellement. Le client avertit et demande une confirmation, car :
- il exécute réellement l'instruction ;
- si l'instruction modifie des données, les modifications sont annulées à la
  fin ;
- ce qui n'est pas transactionnel, comme une séquence, ne s'annule pas.

Avec SQLite et les autres moteurs qui fournissent uniquement un plan estimé,
la commande affiche un avis dans « Sortie ». Utilisez « Plan » pour le consulter.

L'arborescence existe lorsque la base de données fournit un plan structuré.
Sinon, il reste le texte.

Depuis le menu « Exécution » : « Exécuter avec statistiques… » avertit, exécute l'instruction sur une connexion à part, l'annule et affiche côte à côte les cinq dernières mesures (CPU, temps, lectures, redo, tris, allers-retours et octets ; avec SQL Server les lectures par table ; « — » si le moteur ne fournit pas la donnée). Avec Oracle, « Exécuter avec la trace de session… » active la trace pour cette seule exécution et indique le fichier, et « Plan depuis la mémoire du serveur… » lit le plan d'une instruction déjà exécutée sans la répéter. « Plan d'une requête de l'historique… » demande le plan estimé d'une requête passée : avec un plan épinglé, les deux sont comparés en appariant les opérations semblables même si une étape a été ajoutée.

<a id="perché-queste-righe"></a>

### Pourquoi ces lignes ?

« Exécuter → Pourquoi ces lignes ? » décompose le SELECT courant en étapes : table de départ, JOIN, conditions du WHERE, regroupement, DISTINCT et limite ; les CTE se choisissent dans la liste déroulante. Le SQL de chaque comptage est visible avant de lancer. « Compter » lit sur une seconde connexion dans la limite de temps et « Arrêter » conserve les étapes déjà comptées. L'étape qui supprime toutes les lignes et celles qui les multiplient sont en gras, avec les causes possibles et leur SQL ; « Lignes d'exemple » montre ce qui est écarté ou répété. Les UNION, les CTE récursives, les tables séparées par des virgules et les requêtes avec des fonctions pouvant modifier des données ne sont pas décomposées.

Sur Oracle et SQL Server, le plan mesuré affiche pour chaque opération les lignes réelles, les exécutions, le temps et les lectures, quand le serveur les fournit. « Écart » signale les opérations dont les lignes réelles sont au moins dix fois plus ou moins nombreuses que prévu. Sur Oracle il faut SELECT sur V_$SESSION et V_$SQL_PLAN_STATISTICS_ALL.

« Inclure le plan mesuré », dans la barre de l'éditeur, recueille les plans pendant l'exécution normale : l'instruction arrive une seule fois au serveur, les modifications suivent la transaction de l'onglet et chaque instruction, y compris celles d'une procédure, a son plan avec durée et lignes. Sur SQL Server, avec l'autorisation SHOWPLAN, et sur Oracle, avec SELECT sur les vues V$SQL, V$SQL_PLAN_STATISTICS_ALL, V$OPEN_CURSOR et V$SESSION : la session y passe à statistics_level ALL pour l'instruction puis revient à TYPICAL. Le plan le plus lourd est en tête de liste ; au plus 100 plans sont conservés et une requête de plus de 10 000 lignes est exécutée une seconde fois pour les parcourir toutes (les instructions qui modifient ne sont jamais répétées). Sur PostgreSQL, MySQL, MariaDB et les autres moteurs qui mesurent un plan, l'interrupteur ne vaut que pour les requêtes de lecture, exécutées deux fois.

Dans le menu des fonctions d'exécution, « Enregistrer le plan… » conserve le plan avec la connexion et la version du serveur, en retirant si vous le souhaitez les valeurs écrites dans la requête ; avec SQL Server on peut aussi enregistrer le fichier XML du moteur. « Ouvrir un plan… » le rouvre sans connexion : avec un plan épinglé la comparaison s'ouvre, avec les différences de lignes, de temps et de propriétés.

L'onglet «Diagramme» montre les mêmes opérations comme des cadres reliés, avec
des traits plus épais là où passent plus de lignes. Les flèches du clavier vont
au parent, à l'enfant et aux frères; il y a le zoom, la recherche, «La plus
coûteuse» et l'export PNG. Les avertissements et le coût se lisent en texte et
en bordure. Si vous sélectionnez plusieurs instructions, le plan estimé a un
diagramme pour chacune, avec son poids.

Sur SQL Server «Plan en direct», dans le menu de l'éditeur et dans le moniteur
des sessions, lit depuis une connexion séparée les lignes de chaque opération
pendant que la requête tourne. Il faut l'autorisation VIEW SERVER STATE. Fermer
la fenêtre arrête les lectures, pas la requête.

<a id="consigli-per-una-query"></a>

### Conseils pour une requête

Le conseiller lit le plan et explique simplement pourquoi une requête est
lente et quoi faire. Il lit les plans de PostgreSQL et d'Oracle.

1. Placez le curseur sur l'instruction.
2. Choisissez **Éditeur SQL › Conseils pour cette requête…**, ou la même
   commande dans le menu du clic droit. Il s'ouvre aussi depuis **Requêtes
   lentes**, avec « Conseils ».
3. La fenêtre lit le plan sans exécuter la requête et affiche une fiche par
   problème :
   - **Table lue en entier** : une grande table lue en entier pour n'en garder
     que quelques lignes ;
   - **Estimation fausse** : la base de données attendait un nombre de lignes
     très différent du nombre réel ;
   - **Tri sur disque** : la mémoire n'a pas suffi ;
   - **Jointure qui repasse sur les mêmes lignes** : une jointure imbriquée
     sans index sur la colonne de jointure.

Là où un index aiderait, la fiche en affiche l'instruction et une estimation.
Si l'extension `hypopg` est installée dans la base de données, l'index est
essayé sans être créé : la fiche indique de combien baisse le coût estimé et
quelle place occuperait l'index, ou bien que la base de données ne
l'utiliserait pas. Sans `hypopg`, l'estimation vient des lignes lues et
conservées.

Les estimations fausses et les tris sur disque ne se voient qu'en mesurant :
« Mesurer en exécutant la requête » l'exécute réellement, après une
confirmation, et ne vaut que pour les requêtes qui lisent.

Sur Oracle, la mesure par exécution recueille les statistiques de la dernière exécution (`V$SQL_PLAN_STATISTICS_ALL`) et signale aussi les estimations erronées et les tris sur disque ; il faut SELECT sur `V_$SESSION` et `V_$SQL_PLAN_STATISTICS_ALL`. Les index ne sont essayés qu'avec l'essai d'un index invisible, décrit plus loin. Le nombre de lignes vient des statistiques : si une table n'en a pas, collectez-les, sinon une lecture complète peut ne pas être signalée.

Avec SQL Server, le conseiller lit le plan en XML, aussi depuis **Requêtes lentes** et pour l'optimisation par l'IA. Il signale aussi les opérateurs coûteux, les conversions implicites, les statistiques manquantes, les comparaisons écrites sur disque (seulement en mesurant) et les index que le plan déclare manquants. « Index manquants du serveur » lit les vues du serveur : il regroupe les suggestions proches, les compare aux index existants, dit quand il suffit d'en étendre un et depuis quand les compteurs sont valables ; ils repartent à zéro au redémarrage. La permission `VIEW SERVER STATE` est nécessaire. Les suggestions ne choisissent pas le meilleur ordre des colonnes et ignorent le coût des écritures.

Une réécriture, par exemple `NOT IN` avec une sous-requête qui devient
`NOT EXISTS`, apparaît comme une différence. « Proposer dans l'éditeur » la
place sur l'instruction : elle n'entre dans le texte que si vous l'acceptez
avec Tab. Lisez l'avertissement sur les `NULL` avant de l'accepter.

Outre `NOT IN`, le conseiller propose `IN` en `EXISTS` ou en `JOIN`, `EXISTS` en `IN` et `OR` en `UNION ALL`, et indique la règle de chaque variante ; `NOT IN` est signalée comme équivalence non certaine. « Comparer les temps » place à côté de l'originale les variantes et celle que vous écrivez dans « Variante écrite à la main », retire celles qui ont le même plan et ouvre l'essai des temps, qui n'exécute que des lectures et seulement après confirmation.

Le conseiller n'exécute jamais une proposition. « Ouvrir dans l'éditeur »
ouvre l'instruction dans un éditeur, et c'est vous qui l'exécutez. Depuis
chaque fiche, vous passez à l'**Analyse des index** de la table.

L'analyse ne propose de supprimer un index que si un autre fait à coup sûr
la même chose : mêmes colonnes, même condition `WHERE`, mêmes options. Deux
index uniques avec des conditions différentes restent tous les deux. Si la
base de données n'en dit pas assez sur un index, l'analyse ne le propose
pas.

Un index « Jamais utilisé » n'a aucune lecture enregistrée, mais s'il est le
dernier à soutenir une clé étrangère, l'analyse ne le propose pas : il serait
de nouveau nécessaire juste après.

Le conseiller propose aussi de calculer à l'avance, avec un `LEFT JOIN`, une sous-requête agrégée répétée pour chaque ligne. Avec SQL Server et Oracle, la comparaison des temps ajoute les variantes avec hints et ne garde que celles dont le plan diffère. Quand une très grande table est lue en entier, une fiche peut proposer d'évaluer un index columnstore, une vue matérialisée ou indexée ou un partitionnement, avec un script à compléter : il ne s'exécute jamais seul, et là où une option payante est nécessaire il n'apparaît qu'après que vous avez déclaré avoir la licence.

<a id="storia-delle-query"></a>

### Historique des requêtes

Avec SQL Server 2016 et suivants et avec Azure SQL, **Administration → Historique des requêtes…** (aussi depuis **Requêtes lentes**) lit l'historique que le serveur conserve dans le Query Store. L'état figure en haut : collecte activée, désactivée ou en lecture seule et pourquoi, espace utilisé et période couverte.

- **Activer et régler…** et **Vider l'historique…** montrent le SQL et ne l'exécutent qu'après confirmation ; en lecture seule on ne peut que consulter. Si l'espace est plein, **Proposer le script…** le double et relance la collecte.
- **Classement** : sur une période choisie, par durée, CPU, lectures, écritures, mémoire ou exécutions, en total, moyenne ou maximum. On cherche par texte ou identifiant et l'on n'affiche que les requêtes aux temps très variables ou que celles suivies ; la liste des requêtes suivies reste sur l'ordinateur et ne contient que des identifiants.
- **Consommation dans le temps** : là où les données manquent, la ligne s'interrompt et l'intervalle est listé dessous. Un clic sur un point choisit cet intervalle, avec Maj on l'élargit.
- **Attentes** (à partir de 2017) : les catégories dans le temps et les requêtes qui les causent.
- **Évolution et plans** d'une requête (double clic) : les plans utilisés, le moment où le plus utilisé a changé et deux plans côte à côte.

L'onglet **Utilisation des index** montre pour chaque index les recherches, les parcours, les accès à la table, les mises à jour et depuis quand on observe, pour autant que le moteur les compte (PostgreSQL, SQL Server, MySQL, MariaDB et Oracle). Avec Oracle aussi, les index sans accès sont proposés comme « Jamais utilisé ».

<a id="storia-delle-prestazioni"></a>

### Historique des performances

Dans le menu **Administration** d'une connexion Oracle, **Historique des performances…** montre ce qui s'est passé auparavant. À la première utilisation, Deer Client demande si la base a la licence Diagnostics Pack : sans un oui, il ne lit aucune vue qui l'exige et n'utilise que Statspack, qui doit être déjà installé. Le choix est enregistré par connexion, se change ou se révoque avec **Changer de source…**, et la politique de l'administrateur peut l'interdire.

- Faites glisser sur la chronologie pour choisir l'intervalle, ou utilisez les deux listes. Un intervalle qui traverse un redémarrage est refusé.
- **Rapport** affiche le rapport AWR du serveur ou, avec Statspack, un résumé des totaux ; **Enregistrer…** l'écrit dans un fichier.
- **Comparaison** place deux intervalles côte à côte, par seconde, les écarts de temps en tête.
- Avec la licence, **Activité des sessions** regroupe les échantillons par attente, requête, utilisateur, programme et objet, filtre à chaque étape et ouvre le plan de ce moment-là.
- Avec la licence, **Diagnostic automatique** lance ADDM et lit ses résultats, et un intervalle peut être protégé comme référence. Chaque commande est montrée avant et demande confirmation ; elle n'existe pas en lecture seule.

<a id="errori"></a>

### Erreurs

![Une erreur signalée dans l'éditeur](assets/error-light.png)

Lorsqu'une instruction échoue :
- l'instruction est soulignée, et la position de l'erreur est marquée si la
  base de données l'indique ;
- la marge signale la ligne ;
- l'onglet « Sortie » affiche le message de la base de données, après ✗.

<a id="controllo-del-t-sql"></a>

### Vérification du T-SQL

Avec une connexion SQL Server, l'éditeur signale pendant la saisie les erreurs certaines et dit ce qu'il attendait. Il reconnaît les lots séparés par `GO`, les blocs, les variables et les tables temporaires du script. Il lit aussi la structure des requêtes, des modifications, des instructions de définition et du code procédural ; une forme qu'il ne connaît pas n'est pas une erreur. Le serveur peut refuser ce qui n'est pas signalé.

- Une variable non déclarée, ou utilisée après un `GO`, est soulignée à sa place.
- Une instruction de forme inconnue reçoit seulement la note « forme non reconnue ».
- **Exécution › Vérifier sur le serveur** envoie le script sur une connexion à part avec `SET PARSEONLY ON` : rien n'est exécuté, et les erreurs reviennent sur les lignes.
- Le serveur ne vérifie que la syntaxe, pas les noms des objets.
- Un script contenant `PARSEONLY`, `NOEXEC` ou `FMTONLY` n'est pas envoyé. Si la réponse tarde, « Annuler » ferme cette connexion.

<a id="simulazione"></a>

### Simulation

Avec la Simulation allumée, ce que vous exécutez dans l'éditeur n'atteint pas la base de données : un monde simulé répond, avec des lignes fictives mais cohérentes qu'un modèle d'IA sur cet ordinateur invente à partir du seul schéma des tables. Elle sert à essayer des requêtes sur une base de production sans voir ses données, pour les démos et la formation, pour écrire des requêtes avant d'avoir des données et pour partager des captures.

- Elle s'allume par connexion avec « Simulation » dans la barre de l'éditeur, ou depuis Base de données › Simulation › Simulation de la connexion ; elle vaut pour tous les onglets de la connexion et ne s'allume jamais seule.
- L'onglet porte la marque SIM et une bande violette, la bannière est au-dessus de l'éditeur, et résultats, historique, exports et copies sont marqués « simulé ».
- `INSERT`, `UPDATE`, `DELETE` et le DDL ne changent que le monde simulé, et le `SELECT` suivant le voit ; « Réinitialiser la simulation » repart de zéro, « Éteindre » revient à la vraie base.
- Le modèle reçoit le schéma et les lignes déjà simulées, jamais de données de la base, et il tourne sur cet ordinateur.
- Si vous n'avez rien choisi d'autre, les lignes viennent du modèle interne, Deer AI SQL, le même que « Corriger ». La première fois, l'application demande s'il faut le télécharger ; si vous refusez, la simulation reste allumée et la bannière propose « Télécharger le modèle ». La bannière indique aussi quand le modèle se télécharge ou démarre, avec « Annuler ».
- Le modèle interne est entraîné pour le SQL, pas pour inventer des données : les lignes peuvent être peu réalistes. L'application attribue les clés et les références entre tables, et une table avec beaucoup de colonnes reçoit moins de lignes.
- Dans « Paramètres… », choisissez entre le modèle interne et un service à vous sur cet ordinateur (avec Ollama `http://localhost:11434/v1`) avec son modèle, les lignes par table et la graine. Un service déjà configuré reste utilisé.

Les nombres d'une table sont estimés : la simulation lit dans le catalogue combien de lignes la table a vraiment (pour SQLite, lancez `ANALYZE` sur la base, en dehors de la simulation) et ramène à cette échelle `COUNT(*)` sur une seule table, avec ou sans `WHERE`, et les lignes touchées par `UPDATE` et `DELETE`. La grille et la sortie affichent « ≈ estimées » à côté du nombre de l'échantillon, et la sortie indique une fois par table de quelle statistique vient l'estimation. Les jointures, `GROUP BY`, les sommes et les autres agrégats restent à l'échelle de l'échantillon, et le texte le dit ; sans statistiques (un moteur qui n'en fournit pas, une table jamais analysée), tous les nombres sont ceux de l'échantillon. Un `INSERT` compte une ligne à la fois, et « Réinitialiser la simulation » repart de zéro.

Une requête que le monde simulé ne sait pas exécuter, parce qu'elle utilise une fonction du seul moteur réel, est résolue par le modèle avec les lignes simulées : la sortie l'indique, et les totaux peuvent être moins précis. Une réponse du modèle qui ne respecte pas le schéma est réessayée une fois, puis une erreur apparaît : jamais de données incohérentes.

<a id="controllo-del-codice"></a>

### Contrôle du code

« Outils ▸ Contrôle du code… » cherche les erreurs cachées dans le PL/SQL. Le code est seulement lu, jamais exécuté.

- Choisissez les sources : « Lire les objets » pour le schéma de la connexion (on peut n’en sélectionner que certains), ou « Dossier… » pour des fichiers.
- « Analyser » liste les signalements avec leur risque, les métriques (lignes, complexité, profondeur) et ce qui n’a pas pu être analysé, avec la ligne.
- Pour ignorer un signalement, écrivez `-- lint:ignore règle: motif` sur sa ligne ou la précédente. Sans motif, cela ne vaut pas.
- L’onglet « Règles » permet de désactiver des règles, lire les exemples, écrire vos règles de texte ou de structure et les essayer aussitôt, et enregistrer le jeu dans un fichier pour l’équipe.
- « Enregistrer la base… » fige les signalements du jour ; « Nouveaux seulement depuis… » ne montre que les ajouts, même si les lignes ont bougé.
- « Rapport HTML… » enregistre signalements et métriques sur l’ordinateur. En ligne de commande : `analyze`.
- Dans l'onglet « Plans », « Vérifier les plans estimés » demande au serveur le plan des instructions SQL du code et signale les parcours complets et les produits cartésiens, sans les exécuter.

<a id="trovare-e-sostituire"></a>

### Rechercher et remplacer

1. Appuyez sur Cmd+F (Ctrl+F) pour rechercher, sur Cmd+Alt+F (Ctrl+Alt+F)
   pour remplacer.
2. Saisissez le texte. Les options sont « Respecter la casse », « Mot
   entier » et « Expression régulière ».
3. Entrée va au suivant, Maj+Entrée au précédent. F3 et Maj+F3 fonctionnent
   aussi.
4. « Remplacer » change le résultat courant, « Tout remplacer » les change
   tous.
5. Échap ferme la barre.

Cmd+L (Ctrl+L) va à une ligne. Cmd+Alt+O (Ctrl+Alt+O) affiche la « Structure
du script » : la liste des instructions. Un clic mène à l'instruction.

<a id="righe-blocchi-segnalibri-e-macro"></a>

### Lignes, blocs, signets et macros

Les gestes sont dans le menu contextuel de l’éditeur, **Lignes et blocs**. Chacun s’annule avec un seul Annuler.

- Tab et Maj+Tab indentent et désindentent les lignes sélectionnées ; le retrait est automatique à la ligne.
- Alt+Haut et Alt+Bas déplacent les lignes, Alt+Maj+Bas les duplique.
- Cmd/Ctrl+Alt+J plie ou déplie un bloc, un commentaire, une instruction ou une zone entre `-- region` et `-- endregion`. À l’exécution, le texte masqué s’exécute aussi et redevient visible.
- Cmd/Ctrl+Maj+B saute entre le début et la fin de BEGIN, IF, LOOP et CASE ; Cmd/Ctrl+Alt+W entoure les lignes d’un bloc valide pour le dialecte.
- Cmd/Ctrl+F2 pose un signet, F4 et Maj+F4 les parcourent ; Cmd/Ctrl+Alt+1…9 pose les signets numérotés et Cmd/Ctrl+1…9 y revient. Signets et plis restent avec l’onglet.
- Cmd/Ctrl+Alt+R enregistre une macro et Cmd/Ctrl+Alt+P la répète. Une macro écrit et déplace le curseur, elle n’exécute rien.
- Une macro s'enregistre avec un nom et un raccourci (« Enregistrer la macro… », « Macros enregistrées… »). Cmd/Ctrl+Alt+M ouvre la bibliothèque de modèles par type d'objet, avec recherche : insertion avec Entrée ou par glisser-déposer. « Alias préférés… » indique à la complétion l'alias à utiliser pour chaque table.
- **Copier comme chaîne** prépare la requête pour Java, C#, Python ou JavaScript ; **Coller la requête depuis du code** fait l’inverse.

Un modèle peut demander des valeurs écrites `<nom, type, valeur>` : elles apparaissent à l’expansion ou avec **Remplir les paramètres du modèle**. Dans **Préférences › Écriture**, on désactive le retrait automatique et le surlignage des blocs et on saisit les remplacements automatiques. Dans les fenêtres des favorites et de l’historique, **Exporter…** et **Importer…** agissent sur les entrées choisies.

<a id="modelli"></a>

### Modèles

Un modèle est une abréviation qui se développe : saisissez `sel` et appuyez
sur Tab. Les modèles par défaut sont `sel`, `selw`, `selc`, `dist`, `ord`,
`cnt`, `ins`, `upd`, `del`, `join`, `ljoin`, `grp`, `cte`, `case`, `exists`
et `in`.

Pour les gérer, choisissez **Éditeur SQL › Modèles SQL…**. Chaque modèle
a « Abréviation », « Description » et « Texte ». Dans le texte, vous pouvez
utiliser `${table}`, `${column}` et `${cursor}`, là où va le curseur ; `$$`
écrit `$`. Appuyez sur « Enregistrer ». « Rétablir les valeurs par défaut »
remet les modèles initiaux.

<a id="cronologia-script-e-file"></a>

### Historique, scripts et fichiers

**Historique.** Chaque requête exécutée est ajoutée à l'historique.
Choisissez **Base de données › Historique des requêtes…** (Cmd+Maj+H,
Ctrl+Maj+H), filtrez avec « Rechercher dans le texte des requêtes » et
double-cliquez pour remettre la requête dans l'éditeur. « Effacer » le
supprime en entier, et cela ne s'annule pas.
**Base de données › Journal des requêtes** (Cmd+Maj+L, Ctrl+Maj+L) affiche
les requêtes de cette session de travail, avec la durée et les lignes. Chaque
instruction tient sur une ligne ; l'infobulle la montre telle qu'elle est
écrite, jusqu'à 2 000 caractères.

**Scripts.** L'onglet « Scripts » du panneau latéral liste les fichiers
`.sql` du dossier des scripts. Un double-clic ouvre un fichier. Les boutons
créent un script ou un dossier. Le clic droit propose « Renommer… » et
« Supprimer », qui déplace le fichier vers la corbeille. Le dossier se
choisit dans **Préférences › Scripts** : vide, c'est le dossier `scripts`
dans les données de l'application.

**Fichiers.** **Fichier › Ouvrir un fichier SQL…** (Cmd+O, Ctrl+O) ouvre un
fichier ; **Fichier › Fichiers récents** liste les dix derniers. Vous
enregistrez avec « Enregistrer » (Cmd+S, Ctrl+S), « Enregistrer sous… » et
« Tout enregistrer ». Un onglet avec des modifications non enregistrées a
une pastille dans son titre, et sa fermeture propose « Enregistrer », « Ne pas
enregistrer » ou « Annuler ». Quand vous fermez plusieurs onglets à la fois,
avec « Fermer tous les onglets » ou en fermant une fenêtre supplémentaire, il
n'y a qu'une question, avec la liste. « Enregistrer » sur un script sans fichier
demande où ; si vous renoncez, ou si l'écriture échoue, l'onglet reste ouvert.
Les consoles ne demandent rien. En quittant, les scripts de la fenêtre
principale ne demandent rien : ils reviennent à la réouverture.
La pastille reste tant que le fichier n'est pas écrit. Si vous fermez
l'application alors qu'une écriture ne se termine pas, au bout de quelques
secondes elle nomme les fichiers et demande s'il faut quitter quand même : en
quittant, ils peuvent rester incomplets. Les onglets de la fenêtre principale
reviennent avec leur texte, à enregistrer, à la réouverture.

Pour l'enregistrement automatique, saisissez les secondes dans
**Préférences › Éditeur**, « Enregistrement automatique (secondes) ». 0
n'enregistre jamais automatiquement. Cela vaut pour les scripts ouverts qui
ont un fichier et des modifications : un onglet sans modification n'est pas
écrit, ni tout seul ni par « Tout enregistrer ».

**Fichiers modifiés de l'extérieur.** L'onglet se souvient de l'état du fichier
quand il l'a lu ou enregistré, même après la réouverture de l'application. Si un
autre programme ou un autre onglet l'a modifié, supprimé ou déplacé,
l'enregistrement automatique n'y touche pas, et un avis apparaît au-dessus de
l'éditeur. « Enregistrer » et « Tout enregistrer » demandent s'il faut l'écraser,
ou le recréer ; avec « Annuler », le fichier reste tel quel et vos modifications
restent dans l'onglet. Un fichier réécrit avec le même contenu ne compte pas. Si le
fichier ne peut pas être lu pour le vérifier, l'enregistrement automatique ne
l'écrit pas et l'avis le dit. Si le fichier ne peut pas être écrit, un seul avis en
donne la raison et l'enregistrement automatique réessaie de lui-même.
L'onglet ne relit pas le fichier tout seul : pour garder les deux textes,
utilisez « Enregistrer sous… » avec un autre fichier.

« Remettre comme avant » annule un UPDATE ou un DELETE déjà validé. On l'active par connexion depuis « Copies de restauration… », en choisissant le nombre de lignes, l'espace et la durée maximaux : avant un UPDATE ou un DELETE sur une seule table avec clé primaire, et avant d'enregistrer la grille, les lignes touchées sont copiées, chiffrées, sur l'ordinateur. Si la copie est impossible, on le dit avant d'exécuter. Depuis l'historique ou la fenêtre des copies, « Remettre comme avant… » compare les lignes actuelles, signale celles modifiées par d'autres et ouvre le script dans l'éditeur sans l'exécuter. Les effets en cascade et des triggers, les colonnes calculées, les lignes au-delà de la limite et les lignes insérées ne sont pas restaurés ; avec SQL Server et SQLite les lignes ne sont pas verrouillées pendant la copie.

<a id="git-oggetti-e-file"></a>

### Git, objets et fichiers

Le menu **Git** du panneau « Scripts » clone ou crée un dépôt, crée et change
de branche, montre l'historique du fichier choisi (différences avec le dernier
commit ou entre deux révisions, retour à une version) et fusionne deux
fichiers, avec ou sans version de départ commune. Les identifiants restent
chez git : une adresse contenant un mot de passe est refusée. Avant de changer
de branche, il signale les éditeurs non enregistrés.

Pour lier un schéma à un dossier, clic droit sur le schéma, « Lier à un
dossier du dépôt… ». Chaque vue, procédure, fonction, trigger ou package a son
fichier ; la fenêtre indique s'il est identique, modifié dans la base, dans le
fichier ou des deux côtés, et porte la modification dans un sens ou dans
l'autre après avoir montré les différences. Vers la base, le SQL ne part
qu'avec « Exécuter ». Après un enregistrement depuis la page Source, elle Il en va de même après un CREATE ou ALTER réussi dans l'éditeur. Tables, séquences, synonymes et types ont aussi leur fichier, mais ceux qui existent se modifient à la main.
propose de mettre à jour le fichier et de préparer le commit.

Sur la page Source d'un schéma lié, « J'y travaille » écrit un signalement
avec échéance, « Libérer » le retire. Il avertit sans bloquer ; les collègues
le voient après commit et envoi.

Dans le fichier de projet `deer-client.project.json`, les entrées
`disabledRules`, `format` et `snippets` portent règles, formatage et extraits
: à l'ouverture du projet, on demande s'il faut les adopter.

<a id="notebook-sql"></a>

### Notebook SQL

Un notebook réunit dans un seul fichier des requêtes, du texte et des
graphiques : utile pour un rapport refait chaque mois ou pour transmettre une
enquête à un collègue.

**Créer et ouvrir.** **Fichier › Nouveau notebook SQL** ouvre un notebook dans
un onglet, avec une cellule de texte et une cellule SQL sur la connexion
choisie dans le navigateur. **Fichier › Ouvrir un notebook…** ouvre un fichier
`.deernb` ; vous les trouvez aussi dans la page d'accueil et dans les fichiers
récents. Le bouton « Enregistrer le notebook » enregistre ;
« Plus › Enregistrer sous… » choisit un autre fichier.

Les notebooks de la fenêtre principale reviennent à la réouverture, même
jamais enregistrés et même après un arrêt brutal : en quittant, l'application
ne demande pas de les enregistrer. Les modifications reviennent à enregistrer,
sans les résultats des cellules qui ne sont pas dans le fichier.

**Cellules.** « Ajouter » place une cellule sous celle qui est choisie :
- **Cellule SQL** : l'éditeur avec coloration et complétion (Ctrl+Espace).
  Chaque cellule choisit sa connexion et a un nom (`q1`, `top`…). « Exécuter »
  ou Ctrl+Entrée exécute la cellule ; le résultat reste en dessous.
- **Cellule de texte** : Markdown (titres avec `#`, **gras**, *italique*,
  `code`, listes, citations, blocs ```` ``` ````, liens `https://`).
  « Modifier » passe au texte, un double-clic aussi ; elle se lit telle
  qu'elle est mise en forme.
- **Cellule graphique** : dans « Données de », choisissez une cellule SQL ; le
  type, l'axe X, les valeurs et la fonction sont ceux du panneau « Graphique »
  de la grille.

Les flèches déplacent une cellule, la corbeille la supprime.

**Exécuter.** « Tout exécuter » exécute les cellules SQL depuis le haut ;
« Exécuter à partir d'ici » part de la cellule choisie ; le carré arrête. À la
première erreur, l'exécution s'arrête, sauf avec « Continuer après une
erreur ». Une instruction qui modifie la base de données est affichée dans une
fenêtre et ne s'exécute que si vous confirmez. Ouvrir un notebook n'exécute
rien : vous voyez les résultats enregistrés, avec leur date.

**Variables.** `${top.nome}` dans une cellule devient la valeur de la colonne
`nome` dans la première ligne de la cellule `top`, déjà sous forme de littéral
SQL : un nombre tel quel, un texte entre apostrophes. Écrivez donc
`WHERE nome = ${top.nome}`, sans apostrophes : dans un texte ou un nom entre
guillemets, ou dans un commentaire, `${…}` reste tel quel. Au-delà de 2 000 caractères,
le fichier ne conserve qu'un aperçu du texte qui se termine par « … ».
Après la réouverture, réexécutez la cellule `top` avant d'utiliser une
valeur masquée ou abrégée.

**Ce qui reste dans le fichier.** Le fichier est du JSON lisible, avec les
champs toujours dans le même ordre : il convient à Git. Pour chaque cellule
SQL, il y a la date, les lignes lues et les premières lignes du résultat ;
« Lignes enregistrées » indique combien (0 pour n'enregistrer que la date et
le décompte). Les valeurs des colonnes marquées dans « Données sensibles » de
la connexion sont enregistrées comme `•••`. Les mots de passe n'y sont
jamais : la connexion est une référence au profil, qui se retrouve par son nom
sur une autre machine.
La limite ne concerne que le fichier : après une exécution, la grille et les
graphiques utilisent toutes les lignes lues (au maximum 1000 par cellule) ;
à la réouverture, ils montrent les lignes enregistrées.

**Exporter.** « Exporter › HTML » écrit un seul fichier, avec le style et les
graphiques à l'intérieur ; « Exporter › PDF » un PDF A4. Dans le PDF, les
caractères qui ne sont pas de l'alphabet latin deviennent `?`.

<a id="blocchi-dei-ddl"></a>

### Verrous des DDL

Avant un `ALTER TABLE`, `CREATE INDEX`, `DROP INDEX`, `DROP TABLE` ou `TRUNCATE`, deer client indique ce qui sera verrouillé, si la table sera réécrite, sa taille et combien de sessions l’utilisent, quand le serveur le communique. En environnement protégé une fenêtre s’ouvre; ailleurs l’avis va dans la sortie. Les règles couvrent PostgreSQL et SQL Server; sinon l’effet est inconnu.

La variante qui verrouille moins et l’attente maximale sont du SQL proposé: il s’ouvre dans un nouvel éditeur et ne s’exécute que si vous le lancez. Le même avis apparaît dans le concepteur de tables et la comparaison de schémas. Pour SET NOT NULL (PostgreSQL 12 et suivants) et pour les clés primaires et uniques, c'est une suite d'étapes à valider une par une ; sur SQL Server les clés proposent ONLINE = ON.

<a id="5-risultati-e-dati"></a>

## 5. Résultats et données

Les lignes s'affichent dans l'onglet « Résultats » d'un éditeur et dans la
page « Données » d'une table. La grille est la même : ce qui change, c'est
l'endroit où les lignes sont triées et filtrées.

![La grille des données](assets/grid-light.png)

<a id="pagine"></a>

### Pages

Les lignes arrivent par pages : 200 par défaut.
- « Charger plus de lignes » lit la page suivante.
- « Tout charger » les lit toutes, une page après l'autre. S'il y en a déjà
  beaucoup, il demande une confirmation. « Arrêter » interrompt le
  chargement.

Le résumé sous la grille indique combien de lignes sont chargées et s'il y
en a d'autres. Les tailles sont dans **Préférences › Résultats** : « Lignes
par page » et « Lignes par aller-retour (fetch size) ».

Sur la même page, vous choisissez comment les cellules montrent les dates, avec
« Format de date » et « Format de date et d'heure », et combien de texte, avec
« Nombre maximal de caractères par cellule ». Seul l'affichage change : le
panneau « Valeur », la copie, les filtres, les modifications et les exports
utilisent la valeur entière, telle qu'elle a été lue. Si la valeur a un
décalage horaire et que le format ne l'écrit pas, il reste à la fin.

Pendant le défilement, quand vous arrivez à environ trois quarts des lignes
chargées, la page suivante est lue d'avance, toute seule, une à la fois.
Cela n'arrive pas si les lignes sont triées ou filtrées dans la grille. La
première page arrive en un seul aller-retour ; si vous continuez à défiler,
le client demande plus de lignes par aller-retour, et « Lignes par
aller-retour » relève ce plafond.

Quand les lignes chargées dépassent la « Mémoire maximale par résultat
(Mo) » (256 Mo estimés par défaut ; 0 supprime la limite), le chargement
automatique s'arrête, le résumé l'indique et le bouton devient « Charger
quand même » : il lit la page suivante et relève la limite pour ce
résultat.

Dans la page « Données », avec un tri choisi, ou sur une vue ou une table
sans clé primaire, la grille s'arrête à 5 000 lignes. S'il y en a d'autres,
le résumé l'indique, et « Relire sans limite » relit les données depuis le
début : « Tout charger » va ensuite jusqu'à la dernière ligne.

Limite : si vous exécutez une autre instruction sur la même connexion, le
curseur du résultat précédent se ferme. Pour charger plus de lignes,
exécutez à nouveau la requête.

<a id="ordinare-e-filtrare"></a>

### Trier et filtrer

Dans la page « Données », le tri et le filtre se font **sur le serveur** :

1. Saisissez une condition dans le champ `WHERE` et un tri dans `ORDER BY`.
2. Appuyez sur « Appliquer », ou sur Entrée. Le bouton avec le X retire le
   filtre et le tri.
3. Vous pouvez aussi cliquer sur l'en-tête d'une colonne. Maj+clic ajoute un
   tri secondaire.

Pour filtrer à partir d'une cellule : clic droit, « Filtrer », puis la
condition. Les conditions sont `=`, `<>`, `>`, `<`, `>=`, `<=`, `IS NULL`,
`IS NOT NULL`, `LIKE` et `IN` avec les valeurs sélectionnées. La condition
s'ajoute avec `AND` au contenu du champ `WHERE` (mis entre parenthèses s'il
contient un `OR`) et les données sont relues. « Supprimer le filtre » retire
les conditions choisies depuis les cellules ; ce que vous avez saisi reste.
Si une condition est fausse, les lignes précédentes restent et l'erreur
s'affiche sous le champ.

![Le filtre à partir d'une cellule](assets/filter-light.png)

Dans l'onglet « Résultats » d'un éditeur, le tri et le filtre s'appliquent
**uniquement aux lignes déjà chargées** : le clic sur l'en-tête, le menu
« Filtrer » et le champ « Filtrer les lignes chargées ». Pour trier ou
filtrer toutes les lignes, modifiez la requête.

<a id="rileggere-i-dati"></a>

### Relire les données

F5, « Actualiser les données » du menu « Base de données » ou le bouton du
même nom dans la barre de la page « Données » relisent les lignes. Le filtre,
l'ordre, les colonnes et la cellule choisie restent ; si cette ligne n'existe
plus, aucune cellule n'est choisie. Avec des modifications non enregistrées,
le client demande d'abord.
Pendant un enregistrement, les modifications ne peuvent pas être
abandonnées : fermer, trier ou relire attend son résultat.

Après « Importer un CSV… » et « Données de test », la page « Données » ouverte
sur cette table se relit d'elle-même, si elle n'a pas de modifications en
attente.

Dans un éditeur SQL, F5 exécute de nouveau la requête du résultat affiché. Une
instruction qui écrit n'est jamais répétée ainsi : exécutez-la de nouveau
depuis l'éditeur.

<a id="modificare-le-righe"></a>

### Modifier les lignes

Dans la page « Données » d'une table :

1. Modifiez une cellule. « Ajouter une ligne », « Dupliquer la ligne » et
   « Supprimer la ligne » agissent sur les lignes. Le clic droit propose
   « Définir à NULL », « Définir à DEFAULT » et « Coller des lignes ».
   Tab valide la cellule et ouvre la suivante, Maj+Tab la précédente ; en fin
   de ligne, on passe à la ligne suivante. Dans une nouvelle ligne, les
   colonnes que la base de données remplit (clés automatiques, colonnes
   calculées) affichent `[DEFAULT]` : laissez-les ainsi, la base de données
   fournit la valeur.
   « Dupliquer la ligne » copie chaque valeur telle quelle, y compris les NULL et
   les textes longs ; si une valeur ne peut pas être lue en entier, l'application
   demande avant de laisser la valeur par défaut. Dans les colonnes de texte, un
   `[NULL]` ou un `[DEFAULT]` saisi à la main est un texte : pour le mot-clé de la
   base de données, utilisez le clic droit.
   Dans la liste d'un tableau, pour changer un élément NULL en texte vide,
   saisissez un texte quelconque, appuyez sur Entrée, puis rouvrez-le et videz-le.
   Si les lignes collées ont plus de champs que la grille n'a de colonnes, le
   client demande où va chacun : choisissez ceux à garder, ou annulez.
   Si la première ligne ne ressemble qu'en partie aux noms des colonnes, il
   demande si c'est un en-tête ou une donnée.
2. Appuyez sur « Afficher le SQL » pour voir les instructions que
   l'enregistrement exécutera.
3. Appuyez sur « Enregistrer ». « Rétablir » abandonne tout, et Ctrl+Z ramène
   les modifications abandonnées. Les deux boutons ne sont actifs que s'il y a
   des modifications à enregistrer.

Un enregistrement réussi est signalé par un avis en bas à droite, qui disparaît
tout seul. Une erreur reste dans une fenêtre.

Comment fonctionne l'enregistrement :
- toutes les modifications vont dans une seule transaction, si la base de données
  en a ;
- avant d'écrire, il relit les lignes à modifier. Si l'une a changé depuis que
  vous l'avez lue, ou si sa clé est maintenant celle d'une autre ligne, il dit
  quelle valeur est différente et demande avant de l'écraser ;
- chaque `UPDATE` et chaque `DELETE` doit toucher exactement une ligne. Si
  ce n'est pas le cas, aucune modification n'est appliquée et le message
  indique laquelle ;
- dans les environnements protégés, il demande une confirmation ;
- en commit manuel, la transaction reste ouverte : confirmez avec Commit ou
  annulez avec Rollback, en haut à droite de l'onglet.

Limite : une table sans clé, ou avec une clé qui admet des doublons comme celle de
ClickHouse, affiche « Pas de clé : seules des lignes peuvent être ajoutées ».

<a id="effetto-a-catena-di-un-delete"></a>

### Effet en cascade d'un DELETE

Avant de supprimer, vous pouvez choisir « Afficher l'effet en cascade » : dans le menu de l'éditeur ou de la grille, dans « Afficher le SQL » et dans les fenêtres de confirmation. Un arbre indique les lignes supprimées en cascade, les références mises à NULL, les contraintes qui feraient échouer l'instruction et les déclencheurs susceptibles de se lancer, dont l'effet n'est pas calculé. Il ne fait que lire ; si une limite arrête le comptage, il écrit « au moins N » ou « non compté ». Cela vaut pour un DELETE sur une seule table ; les clés virtuelles ne comptent pas. Il suit aussi les effets de SET NULL et SET DEFAULT sur les clés qui référencent les colonnes modifiées, selon leur règle de mise à jour, et signale comme bloquante une valeur par défaut littérale sans ligne référencée.

<a id="quando-un-risultato-sql-è-modificabile"></a>

### Quand un résultat SQL est modifiable

Le résultat d'un éditeur se modifie comme la page « Données » seulement si :
- la connexion n'est pas en lecture seule ;
- la requête lit une seule table, sans jointures, regroupements, unions ni
  `DISTINCT` ;
- la table a une clé primaire qui désigne une seule ligne (celle de
  ClickHouse est le tri et admet des doublons : la grille y ajoute des lignes
  dans la page « Données », mais ne les modifie ni ne les supprime) ;
- toutes les colonnes de la clé sont dans le résultat.

```sql
SELECT id, nome FROM clienti WHERE id < 100;                                   -- oui
SELECT c.nome, o.importo FROM clienti c JOIN ordini o ON o.cliente_id = c.id;  -- non
```

Lorsque ce n'est pas possible, la grille reste en lecture seule et indique
pourquoi.

La table est celle que la session a lue à ce moment-là : un nom sans schéma suit le
`search_path` (ou le schéma actif), et un nom sans guillemets est lu comme le lit la
base de données. En cas de doute, le résultat reste en lecture seule.

<a id="valore-record-calcoli-e-gruppi"></a>

### Valeur, enregistrement, calculs et groupes

Les boutons au-dessus de la grille ouvrent les panneaux :

| Bouton | Ce qu'il fait |
| --- | --- |
| « Valeur » | Affiche la valeur de la cellule sous forme de texte, JSON, XML, hexadécimal, image (PNG, JPEG, GIF, BMP) ou pages d'un PDF. Si la grille est modifiable, « Appliquer » écrit la valeur modifiée et « Définir à NULL » la met à NULL. |
| « Enregistrement » | Affiche la ligne sélectionnée à la verticale, avec un filtre sur les colonnes. |
| « Calculer » | Nombre, valeurs distinctes, NULL, somme, moyenne, minimum et maximum des cellules sélectionnées. |
| « Grouper » | Nombre et sommes par groupe, sur une ou plusieurs colonnes. |
| « Texte » | Le résultat sous forme de texte en colonnes. |
| « Colonnes » | Nom, type et propriétés des colonnes du résultat. |

Un clic sur un BLOB, un CLOB ou un texte chargé seulement en partie ouvre
« Valeur » tout seul. Si vous fermez le panneau, les clics ne le rouvrent pas
jusqu'au prochain démarrage : utilisez le bouton ou Maj+Entrée. « Aperçu des BLOB
et CLOB en un clic », dans le menu « Affichage » de la grille, réactive le clic,
ou le désactive pour de bon.

Un PDF se reconnaît à son contenu, pas au nom de la colonne. Vous voyez une page
à la fois : suivante et précédente, zoom, « Ajuster à la largeur ». Quand la page
a le focus, Page préc., Page suiv., `+`, `-` et `0` fonctionnent aussi.

Pour une valeur binaire, le clic droit propose « Charger depuis un
fichier… » et « Enregistrer dans un fichier… ».

Dans une colonne de texte, le fichier de « Charger depuis un fichier… » doit
être en UTF-8 valide : sinon il n'est pas chargé et la cellule reste telle quelle.

Limites :
- les calculs et les groupes portent sur les lignes chargées, pas sur toutes
  celles de la requête ;
- un texte long s’affiche partie par partie, avec « Partie précédente » et
  « Partie suivante » ; appliquer et enregistrer dans un fichier prennent le
  texte entier. Avec des emojis, des signes combinants ou des écritures de
  droite à gauche, les parties sont plus petites et les lignes très longues sont
  coupées pour l’affichage seulement : ces coupures n’entrent ni dans la valeur
  ni dans la copie ;
- au-delà de deux millions de caractères, le texte est affiché tronqué et en
  lecture seule ;
- un fichier de plus de 16 Mo ne se charge pas dans la grille ;
- un PDF ou une image se dessinent jusqu'à 32 Mo, et seulement si la valeur est
  entière. Une valeur de plus de 64 Ko est relue depuis sa ligne : il faut une clé
  et, dans un résultat SQL, une seule table avec la clé parmi les colonnes ;
- un PDF endommagé ou protégé par un mot de passe s'affiche en hexadécimal. Un PDF
  sans ses polices est dessiné avec des polices proches ; les images JPEG 2000 et
  JBIG2 et les dégradés à maillage dans un PDF ne s'affichent pas.

**Pivot.** Dans le menu d'analyse de la grille, choisissez les lignes, les colonnes et une ou plusieurs valeurs. Le calcul porte sur les lignes chargées ou, avec « Calculer dans la base », sur tout le résultat, en montrant d'abord le SQL ; le texte en dessous dit lequel des deux. Un double clic (ou Entrée) sur une cellule ouvre les lignes qui la composent. « Enregistrer le pivot… » garde la définition, pas les données ; export en CSV et Excel.

<a id="colori-colonne-e-aggiornamento"></a>

### Couleurs, colonnes et actualisation

Depuis le menu « Affichage » de la grille :
- « Colonnes… » choisit les colonnes visibles ; « Numéros de ligne » les
  affiche ;
- « Colorer par valeur… » colore les cellules qui correspondent à une règle.
  Les règles s'appliquent dans l'ordre : c'est la première qui correspond
  qui compte ;
- « Actualisation automatique » relit les données toutes les 5, 10, 30 ou 60
  secondes, dans la page « Données ».

Limite : les règles de couleur restent tant que la vue est ouverte. Elles ne
sont pas enregistrées.

Par un clic droit sur une ligne, « Aller à la ligne référencée » et « Lignes
qui référencent celle-ci » suivent les clés étrangères. « Générer le SQL »
écrit `SELECT`, `INSERT`, `UPDATE` ou `DELETE` pour les lignes
sélectionnées.

Les colonnes que la base de données calcule avec une formule n'acceptent
pas de valeur : « Générer le SQL », « Copier en `INSERT` » et les exports en `INSERT`
ne les écrivent pas. Si le résultat vient de plusieurs tables, ou si Deer Client ne
sait pas de laquelle, toutes les colonnes y sont et un commentaire au début le dit :
retirez celles qui sont calculées.

Une clé `GENERATED ALWAYS AS IDENTITY` reste en revanche dans l'`INSERT`, avec son numéro :
dans PostgreSQL, CockroachDB et H2 l'instruction contient `OVERRIDING SYSTEM VALUE`, dans
SQL Server elle est entre `SET IDENTITY_INSERT … ON` et `OFF`. Oracle n'a aucun moyen de
l'écrire, et un commentaire le dit. Les `UPDATE` ne la changent pas.

Dans les modèles du navigateur (« Générer le SQL » sur le nom d'une table), `INSERT`,
`UPDATE` et `MERGE / UPSERT` n'écrivent ni les colonnes calculées ni celles dont seul le
serveur attribue la valeur, identity comprises ; dans `MERGE / UPSERT` la clé reste, car
elle sert à trouver la ligne.

<a id="copiare"></a>

### Copier

- Cmd+C (Ctrl+C) copie les cellules sélectionnées, séparées par des
  tabulations.
- « Copier avec l'en-tête » ajoute les noms des colonnes.
- « Copier en » propose JSON, Markdown et `INSERT`.
- « Copie avancée… » permet de choisir le séparateur, les guillemets, la fin
  de ligne et le texte pour NULL.

<a id="esportare"></a>

### Exporter

Depuis le bouton « Exporter » de la grille :
- « Lignes chargées » écrit les lignes que vous voyez, au format choisi dans le
  sous-menu ;
- « Toutes les lignes » exécute à nouveau la requête et écrit tout sur le
  disque, avec une progression et « Annuler ».

Les formats sont CSV, TSV, JSON, JSON Lines, Excel (XLSX), SQL `INSERT`,
Markdown, HTML, XML et texte à colonnes fixes.

Les valeurs sont exportées entières, y compris les textes, JSON et XML très longs.
Les valeurs binaires sont écrites en entier : dans les `INSERT` avec le
littéral de la base (`'\x…'` pour PostgreSQL, `X'…'` pour SQLite et MySQL,
`0x…` pour SQL Server), dans les autres formats sous la forme `0x` suivie de
tous les chiffres hexadécimaux, que l'importation relit.
Les dates et heures avec fuseau sont écrites avec leur décalage, comme
`2024-10-27 02:30:00.0+02:00`, le même que dans la grille.
En Parquet, qui les garde sans fuseau, elles sont en UTC.

Vous pouvez aussi exporter depuis
**Éditeur SQL › Exécuter › Exporter depuis la requête…**, sans charger les lignes
auparavant, et depuis « Exporter les données » dans le menu du clic droit
d'une table. Pour plusieurs tables, voir
[Outils](#copiare-ed-esportare-tabelle).

À la fin de l'exportation, « Ouvrir le fichier » ouvre le fichier avec son
application et « Ouvrir le dossier » le dossier qui le contient.

Les fenêtres de choix d'un fichier ou d'un dossier partent du dernier utilisé
pour le même type d'opération (exportations, importations, scripts, autre). Un
type jamais utilisé part du dernier dossier utilisé, tous types confondus : la
première importation commence là où vous venez d'exporter ; sans choix
précédent, on part de Documents. La fenêtre d'un document déjà enregistré part
de son dossier.

Limites :
- si seul l'aperçu d'une valeur est chargé, « Lignes chargées en … »,
  « Copier » et « Copier en » n'écrivent rien et le disent : utilisez « Toutes
  les lignes en … ». D'un texte, la grille charge les 65 536 premiers
  caractères ;
- une cellule Excel ne contient pas un texte de plus de 32 767 caractères, ni une
  valeur binaire de plus de 16 382 octets : l'export s'arrête et le dit ;
- un fichier XML, DbUnit ou HTML ne contient pas de caractères de contrôle, comme
  NUL : l'export s'arrête et indique la colonne. CSV, JSON et Excel les gardent ;
- un export annulé laisse un fichier incomplet : le message indique lequel. Un
  fichier qui portait déjà ce nom reste tel quel tant que le nouveau n'est pas
  complet ;
- les fichiers Excel sont des XLSX standard, mais ils n'ont pas encore été
  ouverts dans Excel.

<a id="importare-un-file"></a>

### Importer un fichier

**Rapports et formulaires.** « Nouveau rapport depuis la requête… » et « Concevoir un rapport ou un formulaire… » ouvrent le concepteur : requête principale et autres, groupes, sous-totaux et totaux, en-tête et pied, graphique, mise en forme conditionnelle, sauts de page ; la définition est enregistrée dans un fichier sans mot de passe ni données. « Exécuter un rapport… » demande les paramètres `:nom`, transmis comme valeurs, peut être annulé et ouvre l'aperçu, d'où l'on enregistre en PDF, HTML ou Excel ou l'on imprime. Le même rapport s'exécute comme étape « Exécuter un rapport » d'une tâche composée ou avec `--cli run --connection nom --report fichier.json --export resultat.pdf --define nom=valeur`. « Ouvrir un formulaire… » est le mode d'utilisation seule : champs contrôlés et listes issues de requêtes, grille, graphique, export et boutons ; ceux qui écrivent affichent la commande, les paramètres et la connexion et demandent confirmation. Au démarrage, `--form fichier.json --connection nom` n'ouvre que le formulaire. Ouvrir n'exécute rien ; les requêtes de lecture lisent au plus 10 000 lignes, masquées, et les vraies limites restent les droits sur la base.

**Fichier › Imprimer le script…**, **Imprimer les résultats…** et **Imprimer le diagramme du plan…** (et « Imprimer… » dans le diagramme ER) ouvrent l'aperçu du PDF, qu'on enregistre ou envoie à l'imprimante, avec orientation, marges, échelle et intervalle de pages. Le script a les couleurs de syntaxe et les numéros de ligne (la sélection, s'il y en a une) ; la grille répète les en-têtes et laisse choisir colonnes et lignes parmi celles déjà lues, masquées comme d'habitude ; un diagramme est réduit à une page ou réparti sur plusieurs feuilles, coupé dans les espaces vides.

1. Clic droit sur une table, « Importer un CSV… ». La commande est aussi
   dans le menu « Plus » de la page « Données ».
2. Choisissez le fichier : CSV, Excel ou JSON. Regardez l'aperçu.
3. Associez à chaque colonne de la table la colonne du fichier qui la
   remplit.
4. Choisissez « Valeurs vides comme NULL » et « Supprimer les espaces ».
5. Appuyez sur « Importer ».

Les lignes sont insérées dans une transaction. Celles dont
la conversion échoue sont ignorées et listées à la fin.
Le résumé compte les lignes que la base de données dit avoir insérées et indique
à part celles qu'elle a ignorées sans erreur, par exemple avec `ON CONFLICT IGNORE`.

Une valeur binaire s'écrit en hexadécimal, `0x…` ou `\x…`. Une colonne tableau
de PostgreSQL accepte `{a,"b,c"}` comme un tableau JSON, `["a","b,c"]`.

Un CSV est lu en UTF-8, ou dans l'encodage que déclare son BOM. Si le fichier
n'est pas en UTF-8, le client demande avant l'aperçu avec quel encodage le lire
et montre ce que donnerait un morceau du texte.

<a id="aggiornare-righe-e-creare-tabelle-da-un-file"></a>

### Mettre à jour des lignes et créer des tables depuis un fichier

- «Mode» choisit entre insérer, mettre à jour, insérer ou mettre à jour et ignorer les lignes existantes, reconnues par les colonnes de «Clé».
- «Essai sans écrire» compte les lignes nouvelles, modifiées, identiques et rejetées et montre les valeurs qui changent et les instructions. Rien n'est écrit avant «Importer», dans une transaction. En lecture seule, seul l'essai est possible.
- «Enregistrer les lignes rejetées…» crée un CSV avec le motif, à corriger et recharger.
- Pour un fichier Excel on choisit la feuille ; pour un texte à largeur fixe, «Colonnes à largeur fixe…» permet de marquer les colonnes dans l'aperçu.
- «Enregistrer les réglages…» et «Charger les réglages…» réutilisent mode, clé et correspondance sur un autre fichier.
- Avec un fichier Excel à plusieurs feuilles, «Plusieurs feuilles…» envoie chaque feuille dans une table, existante ou nouvelle, en respectant les clés étrangères. Si la base refuse des lignes, on peut recommencer ligne par ligne et enregistrer les lignes refusées. Sous Oracle, «Exporter pour SQL*Loader et table externe…» écrit le CSV, le fichier de contrôle et le DDL, à utiliser avec ses propres outils.

Sur un schéma, «Nouvelle table à partir d'un fichier…» propose noms et types en lisant tout le fichier ; on modifie noms, types, clé et colonnes obligatoires en voyant le `CREATE TABLE`. Sur une table avec clé primaire, «Exporter en MERGE…» écrit un fichier d'instructions qui peut être exécuté deux fois sans doublons.

<a id="6-transazioni"></a>

## 6. Transactions

<a id="commit-automatico-o-manuale"></a>

### Auto-commit ou commit manuel

Avec l'**auto-commit**, chaque instruction est validée immédiatement. Avec
le **commit manuel**, les modifications restent dans une transaction tant
que vous n'appuyez pas sur Commit ou Rollback.

- Le mode initial est la case « Auto-commit » dans l'onglet « Principal » de
  la connexion.
- Pendant le travail, vous le changez avec « Auto-commit » dans la barre de
  l'éditeur. Si vous le réactivez avec une transaction ouverte, le client
  demande d'abord Commit ou Rollback.

<a id="lindicatore-commit-e-rollback"></a>

### L'indicateur, Commit et Rollback

Dans la barre de l'éditeur, à droite :
- « Auto-commit » est enfoncé lorsque le commit est automatique ;
- « transaction ouverte » apparaît lorsqu'il y a des modifications non
  validées. La barre d'état le répète, pour l'onglet actif ;
- « Commit » et « Rollback » sont actifs en commit manuel.

Vous validez ou annulez aussi depuis **Base de données › Commit** et
**Base de données › Rollback**, qui agissent sur la connexion de l'onglet
actif. Dans un éditeur, le résultat apparaît dans l'onglet « Sortie ».

En commit manuel, l'onglet d'une table, ou d'un autre objet, a les mêmes
commandes en haut à droite : « transaction ouverte », « Commit » et
« Rollback ». Il demande d'abord confirmation, car la transaction peut aussi
contenir des modifications faites depuis d'autres onglets de la même
connexion. Après un rollback, la page « Données » relit les lignes.

Sur PostgreSQL et CockroachDB, lorsqu'une instruction de la transaction échoue,
le serveur refuse toutes les autres : il faut un Rollback, et le message le dit.
Si vous appuyez quand même sur Commit, le serveur annule la transaction et le
client dit que les modifications ne sont pas enregistrées.

Après certaines erreurs, SQLite annule de lui-même toute la transaction, pas
seulement l'instruction : par exemple quand vous arrêtez une écriture ou que
le disque est plein. Le message d'erreur le dit, et « transaction ouverte »
disparaît. Arrêter une lecture ne change rien.

Oracle, H2, MySQL et MariaDB valident d'eux-mêmes la transaction quand ils exécutent une
instruction de schéma, comme `CREATE`, `DROP` ou `GRANT`, même si elle échoue
ensuite. Avec des modifications en attente, le client demande d'abord. Ensuite
l'indicateur de transaction ouverte disparaît et un Rollback n'annule plus ces
modifications.

<a id="modalità-smart"></a>

### Mode intelligent

En mode intelligent, le commit reste automatique tant que vous ne modifiez
rien. À la première modification, une transaction s'ouvre. Après Commit ou
Rollback, le commit redevient automatique.

Il s'active dans l'onglet « Démarrage » de la connexion : « Mode
intelligent : auto-commit tant que rien n'est modifié ». Dans ce mode, le
passage manuel entre automatique et manuel n'est pas disponible dans la
fenêtre de la transaction.

<a id="isolamento-e-istruzioni-della-transazione"></a>

### Isolation et instructions de la transaction

![La fenêtre de la transaction](assets/transaction-light.png)

Sélectionnez la connexion et choisissez
**Base de données › Transaction et isolation…**. La fenêtre
affiche :
- la session concernée : celle de l'éditeur actif, s'il a sa propre
  connexion, ou la session partagée de la connexion ;
- le mode (« Mode intelligent », « Auto-commit » ou « Commit manuel ») et le
  nombre d'instructions de la transaction ouverte. Sur PostgreSQL et
  CockroachDB, elle indique aussi si elle est ouverte sans modification ou si
  elle a échoué ;
- « Isolation de la session » : choisissez le niveau et appuyez sur
  « Appliquer » ;
- « Instructions de la transaction ouverte », avec « Copier les
  instructions » ;
- « Passer en commit manuel » ou « Passer en auto-commit », « Commit » et
  « Rollback ».

S'il y a des modifications en attente, « Passer en auto-commit » demande
d'abord Commit, Rollback ou Annuler, comme « Auto-commit » dans la barre de
l'éditeur.

Les niveaux sont `DEFAULT`, `READ_UNCOMMITTED`, `READ_COMMITTED`,
`REPEATABLE_READ` et `SERIALIZABLE`. `DEFAULT` conserve celui du pilote.
Pour en avoir un à chaque ouverture, choisissez-le dans le champ
« Isolation » de l'onglet « Démarrage ».

Limite : avec une transaction ouverte, le niveau ne peut pas être changé.
Validez ou annulez d'abord.

<a id="transazioni-in-sospeso"></a>

### Transactions en attente

Choisissez **Base de données › Transactions en attente…**, ou le bouton dans
la barre d'outils. La liste affiche chaque connexion qui a des modifications
non validées, y compris les connexions propres aux éditeurs. Pour chaque
ligne, appuyez sur « Commit » ou « Rollback », et confirmez.

Sur PostgreSQL et CockroachDB, la liste contient aussi les transactions sans
modification, qui peuvent bloquer d'autres utilisateurs, par exemple après un
`SELECT … FOR UPDATE`, et celles qui ont échoué, qui ne se ferment qu'avec
« Rollback ».

<a id="che-cosa-succede-alla-chiusura"></a>

### Ce qui se passe à la fermeture

Le client ne ferme jamais une connexion qui a des modifications non validées
sans demander. Il affiche « Transaction ouverte » avec trois choix : Commit,
Rollback, Annuler. Cela arrive lorsque :
- vous fermez Deer Client ;
- vous déconnectez une connexion, ou vous choisissez
  **Base de données › Tout déconnecter** ;
- vous fermez un éditeur qui a sa propre connexion, ou vous changez sa
  connexion.

Avec « Annuler », l'opération s'arrête et tout reste ouvert.

À savoir : si la connexion est coupée avec une transaction ouverte et que le
client la rouvre, les modifications non validées sont perdues. Le client
l'indique et n'exécute pas l'instruction.

<a id="quando-una-query-è-ferma"></a>

### Quand une requête est bloquée

Si une instruction dépasse le seuil (préférences, page « Exécution », 5
secondes ; 0 désactive), l'onglet indique la session attendue, depuis quand sa
transaction est ouverte et, si les droits le permettent, le programme et la
dernière instruction. De là : « Annuler la mienne », « Terminer celle-là »
(après confirmation) et « Afficher la chaîne ». Si une transaction ouverte en
retient d'autres, « Vous bloquez … sessions » apparaît, avec Commit et
Rollback. La progression n'est affichée que si le serveur la donne. La
vérification utilise une connexion séparée (PostgreSQL, MySQL, MariaDB, SQL
Server, Oracle, H2).

<a id="7-strumenti"></a>

## 7. Outils

Les outils sont dans **Outils**. Ils agissent sur la
connexion sélectionnée dans le navigateur, ou sur celle de l'éditeur actif.
Les opérations longues apparaissent dans
**Fenêtre › Tâches en arrière-plan**, d'où vous pouvez les annuler.

<a id="copiare-ed-esportare-tabelle"></a>

### Copier et exporter des tables

![La copie de tables](assets/transfer-light.png)

Pour copier des tables dans une autre base de données :

1. Choisissez
   **Outils › Copier des tables entre bases de données…**.
2. Choisissez le « Schéma source » et cochez les tables.
3. Choisissez la « Connexion cible » et, si nécessaire, « Catalogue cible »
   et « Schéma cible ». Vide, c'est le schéma par défaut.
4. Choisissez les « Lignes par lot » et s'il faut laisser « Créer les tables
   manquantes ».
5. Appuyez sur « Colonnes » pour voir ce qui sera fait : quelles tables sont
   créées et quelles colonnes ne sont pas copiées.
6. Appuyez sur « Copier ».

Les tables créées ont les types du moteur cible, avec la précision d'origine
là où le moteur le permet. Si une valeur ne tient pas telle quelle, par
exemple un décimal avec trop de chiffres, la copie vous le dit avant de
l'écrire : avec « OK » elle est tronquée, arrondie ou convertie, avec
« Annuler » les lignes de cette table ne sont pas copiées. Dans une table qui
existe déjà, ses types s'appliquent, sans question, sauf pour les dates et heures
ayant plus de neuf décimales de seconde qui ne tiennent pas : la copie demande,
et avec « OK » les tronque. Il en va de même pour la
copie d'une table depuis le navigateur.

Si la cible est en commit manuel, la transaction reste ouverte à la fin :
faites un commit pour valider.

Pour exporter plusieurs tables, choisissez **Outils ›
Exporter plusieurs tables…**. Choisissez « Schéma », « Format » et « Dossier
», cochez les tables et appuyez sur « Exporter ». Le client écrit un fichier
par table. « Schéma » part du schéma courant de la connexion, comme dans «
Documentation de la base de données ».
Si le dossier contient déjà des fichiers portant ces noms, le client les liste avant
d'écrire : vous pouvez les remplacer, utiliser d'autres noms ou annuler. Une tâche
enregistrée les remplace sans demander.

<a id="copia-anonimizzata-per-lo-sviluppo"></a>

### Copie anonymisée pour le développement

Pour avoir en développement une partie de la base de données de production
sans les données personnelles :

1. Dans le navigateur, faites un clic droit sur une table et choisissez
   **Copie anonymisée…**.
2. Saisissez le « Filtre (WHERE) », par exemple `citta = 'Milano'`, et le
   nombre de « Lignes de départ » (0 = toutes).
3. Cochez « Inclure les lignes enfants » si vous voulez aussi les lignes qui
   pointent vers celles choisies (les commandes d'un client), avec les
   « Niveaux » et la limite de « Lignes enfants par relation ». Les lignes
   pointées (le client d'une commande) y sont toujours : sans elles, la copie
   ne serait pas cohérente. Les clés étrangères virtuelles déclarées dans la
   grille comptent aussi.
4. Appuyez sur « Aperçu ». Le client lit la source, uniquement avec `SELECT`,
   et affiche les tables avec leurs lignes et la raison de leur présence, et
   les colonnes avec la valeur qu'elles auront dans la copie.
5. Vérifiez les colonnes. Les colonnes sensibles (celles des règles de
   masquage, celles dont le nom évoque un e-mail, un téléphone, un IBAN, un
   code fiscal, une date de naissance, et les noms de personne) deviennent des
   valeurs fictives au même format. Vous pouvez changer le choix pour chaque
   colonne ; « En clair (choix explicite) » copie la vraie valeur, et c'est la
   seule façon de le faire.
6. Choisissez la destination : « Une autre connexion » (avec le schéma) ou « Un
   fichier local » avec le format et le fichier.
7. Appuyez sur « Copier… ». La confirmation affiche les colonnes masquées,
   celles en clair par votre choix et le SQL qui sera exécuté. Le bouton par
   défaut est « Annuler » ; « Écrire » copie.

À la fin, le « Rapport » indique combien de lignes sont allées dans chaque
table et quelles colonnes ont été masquées.

Ce qui reste cohérent :

- La même valeur donne la même valeur fictive dans toutes les tables de la
  même copie : un e-mail utilisé comme clé, même virtuelle, retrouve encore sa
  ligne. Si vous masquez une clé primaire, les clés étrangères qui pointent
  vers elle sont masquées de la même façon.
- Aucune valeur fictive n'est l'une des valeurs d'origine copiées. Les e-mails
  sont sur `example.com`, `example.org` ou `example.net` ; les IBAN ont les
  bons chiffres de contrôle ; les dates sont décalées d'un an au plus, en
  avant ou en arrière.
- Les valeurs fictives viennent d'un secret créé pour cette copie et jamais
  enregistré : refaire la copie donne des valeurs différentes, et la copie ne
  permet pas de remonter aux vraies valeurs.

Ce qui n'est pas possible :

- Écrire dans la connexion source ou dans une connexion en lecture seule :
  elles n'apparaissent pas parmi les destinations.
- Un fichier local, si la politique de l'administrateur interdit l'export.
- Un sous-ensemble au-delà de « Lignes au total, au maximum » : la lecture
  s'arrête et demande de restreindre le filtre ou la limite des lignes
  enfants.

<a id="attività-salvate"></a>

### Tâches enregistrées

Une copie ou un export de plusieurs tables peut être enregistré et répété.

1. Dans la fenêtre de la copie ou de l'export, appuyez sur « Enregistrer
   comme tâche… » et donnez un nom.
2. Pour la répéter, choisissez
   **Outils › Tâches enregistrées…**, sélectionnez la
   tâche et appuyez sur « Exécuter ».

Les tâches sont enregistrées sans mots de passe. Si l'une de leurs
connexions n'existe plus, le client l'indique.

Une fenêtre « Tâches » ouverte se met à jour quand vous enregistrez une tâche.
Si la tâche sélectionnée a changé ou n'existe plus quand vous appuyez sur
« Exécuter » ou « Supprimer », le client l'indique et n'exécute ni ne supprime
rien. Les tâches ont aussi les étapes « Comparer des schémas » et « Comparer des données » (elles écrivent le script sans l'exécuter), « Documentation », « Contrôle de santé » et « Analyse du code », qui écrivent le rapport dans le fichier choisi.

- Dans les tâches composées, une étape peut utiliser un groupe de connexions, une condition (`ok`, `failed`, `exists`, `${n} > 0`) et une répétition (`values`, `files`, `rows`, `group`) avec `${item}` ; des étapes permettent d'importer, compresser, lancer un programme sans shell et envoyer des fichiers par courriel ou SFTP vers des destinations configurées et allumées. «Essai à blanc» énumère ce qu'elle ferait. Si un script change, la planification ne peut plus écrire tant qu'elle n'est pas enregistrée à nouveau. «Scripts d'administration…» propose des requêtes en lecture seule ; «Groupes de connexions» lit la liste de serveurs partagée de SQL Server.

<a id="eseguire-uno-script-da-file"></a>

### Exécuter un script depuis un fichier

1. Choisissez
   **Outils › Exécuter un script depuis un fichier…** et
   le « Fichier ».
2. Choisissez s'il faut laisser « S'arrêter à la première erreur ».
3. Appuyez sur « Exécuter » et confirmez : le client indique combien
   d'instructions il exécutera.

À la fin, vous voyez combien d'instructions ont été exécutées et combien ont
échoué.

<a id="backup-e-ripristino"></a>

### Sauvegarde et restauration

La sauvegarde et la restauration utilisent les outils de la base de données,
qui doivent être installés sur votre ordinateur.

| Base de données | Sauvegarde | Restauration |
| --- | --- | --- |
| PostgreSQL | `pg_dump` | `psql` ou `pg_restore` |
| MySQL | `mysqldump` | `mysql` |
| MariaDB | `mariadb-dump` ou `mysqldump` | `mariadb` ou `mysql` |

Avec PostgreSQL, l'outil de restauration est choisi d'après le contenu du
fichier, et non d'après son extension : `pg_restore` pour les formats
`custom` et `tar` de `pg_dump`, `psql` pour les fichiers SQL. Les deux
s'arrêtent à la première erreur.

Les commandes de **Outils** agissent sur le dernier endroit
utilisé : la connexion de l'onglet au premier plan, si vous y travaillez, ou
celle sélectionnée dans le navigateur, si vous avez touché le navigateur en
dernier. La ligne « Connexion » de la fenêtre indique laquelle.

1. Choisissez **Outils › Sauvegarde…**, ou
   « Restauration… ».
2. La ligne « Programme » indique quel outil sera utilisé. S'il n'est pas
   dans le `PATH`, indiquez le « Dossier des outils ».
3. Choisissez le « Fichier ».
4. Appuyez sur « Sauvegarder », ou sur « Restaurer » et confirmez.

La sortie de l'outil apparaît dans la fenêtre. Le mot de passe lui est
transmis dans l'environnement, pas dans les arguments. Une restauration peut
écraser les données existantes. Si le fichier de la sauvegarde
existe déjà, le client demande avant de le remplacer.

Si la connexion est ouverte et que le mot de passe est encore en mémoire, il
n'est pas redemandé. Sinon, la fenêtre qui le demande indique pourquoi.

Avec les moteurs T-SQL, **Outils › Sauvegarde…** ouvre la sauvegarde faite par
le serveur : complète, différentielle, du journal, d'un fichier ou groupe de
fichiers, aussi en copie seule, vers un fichier du serveur ou une URL avec un
identifiant déjà présent. On peut choisir la compression, la somme de
contrôle, le chiffrement avec un certificat existant et la vérification
finale. L'instruction est montrée avant et peut être enregistrée. Sans
vérification, la sauvegarde est seulement écrite, pas contrôlée. La sauvegarde
vers une URL n'a pas encore été essayée sur un service réel.

Avec Oracle, « Sauvegarde… » et « Restauration… » ouvrent **Data Pump et
RMAN** : export et import, le DDL contenu dans un fichier de dump, les travaux
à suspendre, reprendre ou terminer, des scripts RMAN à enregistrer (exécutés
avec votre programme `rman`) et l'historique des sauvegardes. Les fichiers et
journaux sont sur le serveur. Un travail Data Pump continue même si vous
fermez l'application.

Limite : pour les autres bases de données, le client indique qu'il n'y a pas
d'outil natif pour cette opération.

Sur les moteurs T-SQL, il existe aussi la restauration à un instant précis : dans le navigateur, menu de la connexion, **Administration › Restaurer…**. Les chemins sont ceux vus par le serveur.

- **Sauvegardes** : affiche l'historique conservé par le serveur, ou lit un fichier ou une URL ; vérifie la lisibilité et liste les fichiers contenus.
- **Restauration** : choisissez l'instant ou la transaction marquée. Le client propose la complète, la différentielle et les journaux et, s'il en manque un, indique le tronçon manquant et jusqu'où l'on peut aller. Par défaut, une nouvelle base est créée avec des fichiers dans des chemins libres. L'écrasement sauvegarde d'abord la fin du journal, liste les sessions, demande de saisir le nom et est désactivé sur PROD. On peut aussi laisser la base en attente d'autres journaux, ou restaurer seulement des groupes de fichiers ou des pages (les pages n'ont pas encore été essayées sur un vrai serveur).
- **Instantanés** : créer, supprimer et revenir à un instantané de base. Le retour rompt la chaîne des sauvegardes du journal : il faut ensuite une sauvegarde complète.

Chaque instruction est montrée d'abord et ne s'exécute qu'après confirmation ; en lecture seule, rien n'est restauré. Sur les services gérés qui n'autorisent pas ces commandes, la fenêtre le dit et ne les propose pas.

Sous Oracle, le script RMAN peut aussi être exécuté avec le programme `rman` installé sur cet ordinateur (**Exécuter avec RMAN…**) : on confirme d’abord, le mot de passe passe par l’entrée standard et non par les arguments, et la sortie s’affiche dans la fenêtre. À l’importation, **Ce qui va changer…** lit le DDL du fichier, sans importer, et liste les tables qui seront créées, écrasées ou ignorées. Un dossier sans droits, ou absent du serveur, est signalé avant de commencer. Une sauvegarde serveur s’enregistre avec **Enregistrer comme tâche…** et se rouvre depuis les tâches enregistrées, où il faut la confirmer.

<a id="sessioni-lock-e-dashboard"></a>

### Sessions, verrous et tableau de bord

- **Sessions** : choisissez **Outils › Surveillance › Sessions du serveur**.
  « Actualiser » relit ; « Toutes les … secondes » le fait automatiquement.
  Sur une session, « Annuler la requête » ou « Terminer la session ».
  Terminer une session lui fait perdre ses modifications non validées.
- **Verrous** : choisissez
  **Outils › Surveillance › Moniteur de verrous…**. Vous pouvez cocher
  « Actualiser toutes les 5 secondes ».
- **Consommation** (Oracle et SQL Server) : les sessions montrent aussi le programme, l'ordinateur, la mémoire et la CPU, les lectures et les écritures entre deux actualisations. Vous pouvez filtrer par colonne, grouper, choisir le classement et voir le plan utilisé avec « Afficher le plan ». Le moniteur des verrous a les onglets « Qui bloque », « Requêtes coûteuses » et, sur Oracle, « Opérations longues ». La vue sur plusieurs nœuds d'un cluster Oracle n'est pas éprouvée sur un vrai cluster.
- **Tableau de bord** :
  **Outils › Surveillance › Tableau de bord du serveur…** affiche dans le
  temps « Sessions actives », « Transactions par seconde » et « Lectures par
  seconde ».
- **Santé du serveur** : **Outils › Surveillance › Santé du serveur…**
  réunit la vue des connexions, des indicateurs avec seuils, les attentes,
  les contrôles, les paramètres et rapports, la comparaison de deux
  serveurs et le journal des erreurs. Les lectures périodiques sont
  désactivées tant que vous ne les activez pas ; les alertes n'arrivent que
  fenêtre ouverte. Un contrôle impossible apparaît comme « non exécuté »,
  avec le droit nécessaire. Chaque contrôle signale un problème par ligne
  trouvée : espace libre sous 10 % (connexions au-delà de 80 % du maximum
  là où l'espace ne se lit pas), protections désactivées, administrateurs
  et mots de passe faibles, objets non valides, sauvegarde absente ou de
  plus de 7 jours, sessions bloquées depuis plus d'une minute.

Limite : toutes les bases de données n'offrent pas de sessions, de verrous
ou de statistiques. Dans ce cas, le client l'indique.

Depuis la session choisie, **Trace…** (Oracle) active la trace pour une durée maximale, suit les instructions à mesure (certaines peuvent échapper) et ouvre le fichier de trace depuis le serveur ou l’ordinateur, avec totaux, attentes et plan par instruction. La trace s’arrête à l’échéance et à la fermeture de l’application ; si elle est restée active, la commande pour la désactiver apparaît à la connexion suivante. Sur les moteurs T-SQL, **Enregistrer les événements…** lance l’enregistrement de cette session.

L’onglet **Historique** montre les mesures enregistrées d’un indicateur sur l’intervalle choisi ; **Aller à** (ou un clic sur le graphique) mène aux sessions, fichiers, enregistrements d’événements et index manquants ; dans le journal, choisir une erreur connue affiche son explication. Les contrôles se planifient depuis le **Planificateur** (« Contrôles de santé »), aussi comme tâche système, ou s’exécutent en ligne de commande avec `--cli run --health <connexion> [--report fichier.html]`.

<a id="job-del-server"></a>

### Travaux du serveur

Pour Oracle et SQL Server, **Administration → Travaux du serveur…** (aussi depuis le dossier des travaux du navigateur) montre les travaux qui tournent dans le serveur. Ce ne sont pas les tâches planifiées de Deer Client, qui tournent sur votre ordinateur.

- La liste, filtrable, donne le dernier résultat, la durée, le prochain lancement, le propriétaire, la catégorie, les échecs répétés et pourquoi un travail ne partira pas. « Historique » montre les exécutions étape par étape, avec le message du serveur et les étapes non lancées.
- On active, désactive, lance (dans SQL Server aussi depuis une étape), arrête et supprime ; on crée et modifie avec un formulaire, avec étapes et planifications. Chaque commande est montrée avant et ne part qu'après confirmation. En lecture seule, on ne peut que consulter.
- « Script complet » recrée le travail ; « Chevauchements » liste les travaux qui se croisent dans les prochains lancements. Opérateurs, alertes, journal du courrier, chaînes et travaux DBMS_JOB se consultent dans **Listes du serveur…**.

« Autres objets… » crée et modifie les opérateurs, les alertes (avec l’opérateur à prévenir ou le job à démarrer), les comptes et profils de messagerie et, sous Oracle, les programmes, calendriers, classes, fenêtres et chaînes avec leurs étapes et règles ; un job DBMS_JOB peut passer au Scheduler. Chaque commande est montrée avant ; le mot de passe de messagerie reste masqué et le message d’essai ne part qu’après la confirmation qui montre le destinataire.

<a id="utenti-ruoli-e-permessi"></a>

### Utilisateurs, rôles et autorisations

Dans « Administration », onglet **Utilisateurs et rôles**, vous créez, modifiez et supprimez utilisateurs et rôles. À la modification, les rôles du moteur sont dans un groupe à part ; un rôle que la fenêtre n'affiche pas n'est jamais touché.

- **Autorisations…** liste les autorisations effectives, avec les rôles d'où elles viennent et l'interdiction qui les annule. Les droits de propriétaire et de superutilisateur ne sont pas comptés.
- De là vous accordez, interdisez (si le moteur le permet) et révoquez, comparez deux utilisateurs et en créez un comme un autre. Le mot de passe n'est jamais copié.
- Lorsque le moteur en a, on trouve les connexions serveur, les utilisateurs sans connexion, les profils, les quotas et les membres des rôles.

Chaque commande est affichée avant d'être exécutée. Si le serveur ne montre qu'une partie des autorisations, la fenêtre le dit.

Sur les moteurs T-SQL, les droits comprennent aussi ceux du serveur, et la liste des connexions propose **Autres utilisateurs et rôles…** : utilisateurs sans connexion, rôles serveur et rôles d’application. Sous MySQL et MariaDB, **Droits** montre les droits effectifs (globaux, base, table, colonne et routine) et permet de les accorder et de les révoquer. L’onglet des droits d’un objet montre aussi les refus et les droits sur les colonnes.

<a id="spazio"></a>

### Espace

Sur Oracle et SQL Server, « Administration → Espace… » montre les fichiers et conteneurs (tablespaces et groupes de fichiers) avec taille, espace utilisé et libre, croissance automatique et maximum. « Ce qui le remplit » liste les objets les plus volumineux du conteneur ; sur Oracle « Carte du fichier » montre les derniers extents, ceux qui empêchent de le réduire. D'autres onglets présentent le journal, la base temporaire, l'undo et l'espace temporaire.

En choisissant un fichier de données, la prévision du remplissage du conteneur apparaît avec sa marge d'incertitude. Elle utilise l'historique enregistré par l'application (Analyse → Croissance) : avec moins de 7 jours enregistrés sur au moins une semaine, il n'y a pas de prévision.

On peut ajouter, agrandir, réduire et retirer des fichiers, changer la croissance automatique, créer des tablespaces et des groupes de fichiers, choisir celui par défaut et les mettre en lecture seule. Sur Oracle l'onglet « Reconstruction » prépare un script qui déplace ou reconstruit tables, index et LOB. Chaque instruction est montrée d'abord et ne s'exécute qu'après confirmation ; en lecture seule les actions sont absentes.

Sous Oracle, l’onglet **Statistiques de l’optimiseur** collecte les statistiques d’une table (échantillon, histogrammes), les verrouille, les exporte dans la table `DC_STATS`, les réimporte ou les restaure depuis l’historique ; chaque action est affichée et confirmée. La liste à reconstruire comprend aussi les partitions de tables, d’index et de LOB.

<a id="misura-e-piano-di-manutenzione"></a>

### Mesure et plan de maintenance

Avec un serveur utilisant T-SQL, l'entrée « Mesure et plan de maintenance… » d'une connexion, d'un schéma ou d'une table ouvre une fenêtre qui ne lit rien tant que vous ne le demandez pas. Dans l'onglet « Index », « Mesurer » lit la fragmentation et, avec la lecture par échantillon ou complète (après un avertissement sur le coût), la densité des pages ; « Interrompre » l'annule. Chaque index reçoit une proposition motivée selon les seuils choisis. Vous pouvez reconstruire (aussi en ligne, avec reprise, avec un facteur de remplissage), réorganiser, désactiver, suspendre et reprendre.

Les onglets « Statistiques », « Compression » et « Contrôles » listent les statistiques avec âge, échantillon, modifications et histogramme, estiment la compression et vérifient l'intégrité sans proposer de réparation. L'onglet « Plan » compose les étapes, avec ordre, limite de temps et objets exclus, et les enregistre en script, tâche de l'application ou travail du serveur. Chaque modification montre le SQL et demande confirmation ; en lecture seule il ne reste que les lectures.

La mesure comprend aussi les tas (tables sans index cluster, que l’on peut seulement reconstruire) et les index columnstore, dont le pourcentage est celui des lignes supprimées. Le plan peut commencer par une étape de **Sauvegarde complète**, écrite dans le dossier des sauvegardes du serveur.

<a id="deadlock-già-avvenuti"></a>

### Interblocages passés

Choisissez **Outils › Surveillance › Interblocages…** pour savoir qui a bloqué qui. Avec une connexion SQL Server, le client lit les interblocages que le serveur conserve encore ; avec **Ouvrir un fichier…**, il lit un rapport `.xdl`, même sans connexion.

- Les interblocages identiques forment un seul groupe, avec le nombre de répétitions et la période.
- **Schéma** montre les processus, les ressources et les attentes, la session annulée mise en évidence. **Texte** raconte la même chose et propose des remèdes à évaluer, jamais appliqués.
- **Enregistrer le fichier…** écrit le rapport du cas choisi. Il contient les instructions des sessions : vérifiez-le avant de le partager.

Limite : le serveur ne garde que les derniers événements, et la lecture demande le droit de voir l’état du serveur. La lecture ne modifie rien.

<a id="piani-del-server"></a>

### Plans du serveur

Sur SQL Server, l'onglet **Plans du serveur** (menu **Administration** de la connexion) montre les plans conservés par le Query Store, qui doit être activé, avec état, dernière exécution et mesures.

- **Forcer sur le serveur** et **Ne plus forcer** montrent l'instruction et ne l'exécutent qu'après confirmation. **Vérifier** indique avec quel plan la requête a tourné la dernière fois.
- Pour chaque plan forcé, vous pouvez écrire une **Note** avec motif, mesures et date de contrôle : à cette date, Deer Client vous le rappelle au démarrage. Les notes restent sur cet ordinateur.
- **Plans forcés seulement** les liste tous ; ceux que le serveur ne peut pas appliquer sont en rouge avec la raison, qui apparaît après une nouvelle exécution de la requête.
- Les autres onglets appliquent des indications à une requête sans changer son texte (SQL Server 2022 ou Azure), gèrent les guides de plan et montrent les recommandations avec le script proposé. La correction automatique ne s'active que par son bouton.

Ouvrir l'onglet ne modifie rien ; en lecture seule, on ne peut que consulter. Les autres moteurs n'ont pas encore cet onglet. La comparaison de plans de l'éditeur, « Garder le plan pour comparer », ne change rien sur le serveur.

**Bases de données et serveur.** Depuis le menu de la connexion,
**Administration › Bases de données et serveur…** (ou **Paramètres du
serveur…**), là où la base le permet, vous créez, renommez, supprimez, mettez
hors ligne et en ligne, passez en utilisateur unique, détachez et attachez une
base, changez ses propriétés et lisez et modifiez la configuration du serveur.
Avant d'exécuter, vous voyez la commande, la commande inverse, si un redémarrage
est nécessaire et les sessions qui seront fermées.

Pour supprimer, vous devez saisir le nom de la base. Sur les environnements PROD,
les actions destructrices restent désactivées tant que vous ne les activez pas
dans la fenêtre. Une base restée en utilisateur unique est signalée, avec le
bouton « Rouvrir à tous ».

Une base restée en mode mono-utilisateur est aussi signalée à la connexion, avec la commande pour la rouvrir. Dans un cluster Oracle, on choisit si un paramètre vaut pour toutes les instances ou une seule. L’**historique des requêtes** permet de comparer avant et après un changement de compatibilité.

Avec Oracle, le même onglet utilise SQL Plan Management (`DBMS_SPM`). Un plan connu se fixe, s'active, se désactive, se supprime, se vérifie et n'est accepté que s'il est meilleur, toujours après affichage de l'instruction. « Plans en mémoire » charge un plan de la shared pool ou applique à la requête d'origine le plan d'une variante, sans changer son texte. « Exporter les plans… » et « Importer des plans… » les transfèrent vers une autre base par une table de transit ; les outlines existantes se consultent.

L'onglet « Conseillers (licence) » propose le conseiller d'une requête, les profils SQL et des conseils sur les index, vues matérialisées et partitions. Ils nécessitent les packs payants d'Oracle : il ne s'active qu'après que vous avez déclaré, pour cette connexion, avoir la licence ; ce choix est révocable et la stratégie `forbidLicensedDiagnostics` l'interdit. Les scripts s'ouvrent dans l'éditeur et ne s'exécutent jamais seuls.

<a id="eventi-del-server"></a>

### Événements du serveur

**Outils → Surveillance → Événements du serveur** (moteurs T-SQL) enregistre sur le serveur ce qui arrive de toutes les applications. Le **Démarrage rapide** répond à une question : requêtes de plus d'une seconde, erreurs, blocages, instructions d'une session. **Nouvelle** et **Modifier** choisissent événements, champs, filtres, destination et limites.

- Chaque commande est affichée puis confirmée ; en lecture seule elle ne part pas. Les sessions système ne se modifient ni ne se suppriment.
- Un enregistrement s'arrête à la durée ou au nombre d'événements limite, ou à la fermeture de la fenêtre ; si la connexion tombe, la suivante affiche un avertissement avec la commande d'arrêt.
- Les données sont relues toutes les 2 secondes ; elles se filtrent, se groupent et s'exportent en CSV. Si le serveur a écarté des événements, les totaux sont signalés incomplets.
- Les valeurs écrites dans les instructions restent masquées tant qu'on ne choisit pas **Afficher les valeurs** ; elles restent pourtant dans la mémoire et les fichiers du serveur.
- **Ouvrir un fichier du serveur** lit un fichier d'événements à travers le serveur.

Les autorisations VIEW SERVER STATE et ALTER ANY EVENT SESSION sont requises. Sur Azure SQL Database, les sessions sont propres à chaque base, avec les permissions VIEW DATABASE STATE et ALTER ANY DATABASE EVENT SESSION.

<a id="cifratura-chiavi-e-certificati"></a>

### Chiffrement, clés et certificats

Sur SQL Server, **Administration › Chiffrement, clés et certificats…** indique quelles bases sont chiffrées, avec quel certificat, et liste les clés et certificats de la base de la connexion et de `master`.

- Chaque certificat expiré ou expirant dans les 90 jours a son avertissement, tout comme celui dont aucune copie n'est enregistrée. Si le serveur ne dit pas si une copie existe, la fenêtre indique « inconnu ».
- **Nouvelle clé…** crée la clé principale, des certificats et des clés asymétriques et symétriques ; **Sauvegarder…** copie la clé principale ou un certificat dans des fichiers du serveur. Le SQL est montré avant, mots de passe masqués, et ne s'exécute qu'après confirmation.
- **Lire les colonnes protégées…** rouvre la connexion avec un fichier de clés PKCS12 (Always Encrypted) : désactivé au départ, les onglets et les grilles affichent « COLONNES EN CLAIR », toute sortie des valeurs (copie, export, transfert, comparaison) demande confirmation, les tâches planifiées et les assistants la refusent et les valeurs des variables partent en paramètres. On peut alors créer les clés de colonne et chiffrer des colonnes existantes, dans une transaction vérifiée.
- **Chiffrer une base…** n’active TDE qu’après réouverture de la copie du certificat sur un serveur de test.

Limite : les enclaves sécurisées ne sont pas disponibles.

<a id="istanza-repliche-redo-e-archivio"></a>

### Instance : réplicas, redo et archivage

Sur Oracle et SQL Server, le menu de la connexion propose « Administration → Instance (réplicas, redo, archivage)… ». « Actualiser » relit les vues.

- Réplicas : groupes de disponibilité, bases et écouteurs de SQL Server ; rôle et retards d'un standby Oracle, avec les destinations d'archivage.
- Redo Oracle : groupes, membres et grille des changements de journal des 30 derniers jours par jour et heure du serveur.
- Mode d'archivage, fichiers de contrôle et zone de récupération, avec un avertissement quand elle est presque pleine ou le sera sous 24 heures.
- Bases enfichables : ouvrir, fermer, créer, cloner et supprimer ; pour supprimer, on saisit le nom.
- Bascule SQL Server : seulement connecté à un secondaire synchronisé. La bascule forcée n'existe pas.

Les actions sont désactivées tant que « Activer les actions d'administration » n'est pas coché dans la connexion ; elles le restent en lecture seule et si la politique les interdit. Chacune montre la commande et demande confirmation. Les connexions Oracle ont aussi le « Rôle d'administration » (SYSDBA ou SYSOPER), toujours visible près de l'environnement. Le démarrage et l'arrêt de l'instance et le changement de base enfichable courante n'y sont pas. Les vues et actions de standby et de groupes de disponibilité n'ont pas été essayées sur des serveurs répliqués.

Avec les actions activées, **Arrêter l’instance…** et **Démarrer l’instance…** (Oracle, rôle SYSDBA ou SYSOPER) montrent les étapes et demandent le mot de passe et le nom de la connexion ; l’arrêt liste les sessions interrompues et ferme la connexion sans se reconnecter. « Utiliser dans un éditeur » prépare le changement de base enfichable, et les vues peuvent s’actualiser toutes les 10 secondes.

<a id="offuscare-il-codice-di-oracle"></a>

### Obscurcir le code Oracle
« Administration → Obfusquer le code… » utilise le paquet fourni par le serveur pour rendre illisibles procédures, fonctions et corps de types et de packages ; les spécifications seulement si vous les choisissez. Obfusquer n'est pas chiffrer.

D'abord le source de chaque objet est enregistré dans un nouveau dossier et relu ; seul ce qui concorde passe à l'aperçu et à la confirmation, et la sortie donne le résultat de chaque objet. « Obfusquer vers un fichier… » écrit au contraire les fichiers .plb obfusqués sans modifier la base.

<a id="risorse-del-server-e-carichi"></a>

### Ressources du serveur et charges

Sur Oracle et SQL Server, «Administration → Ressources et charges…» montre les plans ou pools, groupes, limites, sessions affectées, consommation et, sur Oracle, fenêtres horaires et services.

Chaque modification passe par un aperçu et une confirmation ; la commande inverse s'ouvre dans l'éditeur avant de modifier.

On peut aussi modifier plusieurs limites ou utilisateurs à la fois, vérifier où irait un utilisateur sans rien activer et, sous SQL Server, créer et activer la fonction de classification (seulement si elle renvoie un groupe existant).

<a id="gruppi-di-dischi-asm"></a>

### Groupes de disques ASM

Sur Oracle, «Administration → Groupes de disques ASM…» montre les groupes, l'espace utilisable avec la redondance, les disques et leurs erreurs, fichiers, alias et rééquilibrage. La prise en charge n'a pas encore été essayée sur un vrai ASM.

Ajouter et retirer des disques, changer la puissance et créer des groupes passent par un aperçu et une confirmation ; le retrait est bloqué si l'espace ne suffit pas.

On trouve aussi un onglet des groupes de défaillance, le montage, le démontage, les attributs, la suppression d'un groupe vide et la redondance d'un nouveau groupe. Pour l'instance ASM, choisissez le rôle SYSASM dans la connexion ; sans ASM, l'entrée du menu est désactivée.

<a id="sistema-del-server-via-ssh"></a>

### Système du serveur via SSH

«Administration → Système du serveur…» utilise le tunnel SSH de la connexion pour lire sur un serveur Linux CPU, mémoire, disques, réseau, processus, journaux système et crontab. Les commandes sont fixes, en lecture seule et affichées ; la recherche filtre les lignes lues.

La fonction s'active dans la connexion («Lire le système du serveur par SSH») et la politique `forbidSystemAccess` l'interdit. On peut suivre les journaux en direct, chercher dans tout un journal, lire quelques fichiers de configuration, voir l'évolution du CPU, de la mémoire, des disques et du réseau, passer d'un processus à sa session et modifier le crontab : les différences s'affichent avant d'enregistrer, la copie précédente reste sur cet ordinateur et un crontab modifié par d'autres n'est pas écrasé.

<a id="oracle-apex-e-ords"></a>

### Oracle APEX et ORDS

Sur Oracle, «Administration → APEX et services REST…» montre les espaces de travail, applications, pages, schémas, modules, gestionnaires et rôles REST du schéma connecté.

La recherche dans le code et l'exportation ouvrent la requête dans l'éditeur ; les modifications des services passent par un aperçu et une confirmation.

Le navigateur affiche des dossiers pour les espaces de travail, applications et pages APEX lorsqu'APEX est présent. L'export et le script d'un module s'enregistrent aussi dans des fichiers ; « Essayer l'adresse… » appelle un gestionnaire REST avec méthode, paramètres et corps, demande une confirmation pour ce qui modifie, est bloqué pour ces méthodes en lecture seule et par la politique `forbidRestCalls`, et garde les identifiants uniquement dans le trousseau.

<a id="aggiornamento-di-versione-di-oracle"></a>

### Mise à niveau de version Oracle

Sur Oracle, «Administration → Mise à niveau de version…» a un onglet par destination prévue (19, 21, 23) : objets non valides, fonctions supprimées ou obsolètes dans le code du schéma, paramètres et types dépassés, avec le remplacement et la source.

BLOCK signale ce qui casse, CHANGE ce qui change, NOT_CHECKED ce qui n'a pas pu être vérifié, comme le code obscurci et le SQL dynamique. L'analyse ne fait que lire et ne met pas le serveur à niveau.

Disponible aussi pour SQL Server, vers 2019, 2022, 2025 et Azure SQL Database. Les règles illisibles sont signalées comme non vérifiées ; le rapport s'enregistre, se compare à un précédent et l'objet s'ouvre à la ligne. En ligne de commande : `deer-client upgrade-check --connection nom --target version --report fichier.tsv --previous ancien.tsv` (code de sortie 1 s'il y a des blocages).

<a id="java-librerie-e-altri-oggetti-di-oracle"></a>

### Java, bibliothèques et autres objets Oracle
L'arbre a des dossiers pour bibliothèques, opérateurs, indextypes, clusters, dimensions, contextes applicatifs et objets Java, avec DDL, dépendances, droits et suppression après confirmation ; « Administration → Java et autres objets… » les liste ensemble, avec compiler et résoudre.

- Une source Java s'ouvre et se modifie sur sa page : les erreurs de compilation mènent à la ligne.
- « Charger du Java… » accepte les fichiers .java, .class et .jar jusqu'à 4 Mo : il liste d'abord ce qui sera créé ou remplacé. Pour les binaires il utilise la table auxiliaire CREATE$JAVA$LOB$TABLE.

<a id="file-di-rete-di-oracle"></a>

### Fichiers réseau d'Oracle
« Administration → Fichiers réseau… » ouvre et enregistre tnsnames.ora, sqlnet.ora et listener.ora : elle vérifie les parenthèses, conserve les commentaires, montre les lignes modifiées et crée la copie .bak.

- Chaque entrée se modifie seule, aussi avec les champs HOST, PORT et SERVICE_NAME ; les fichiers inclus par IFILE s'ouvrent depuis la liste.
- Le test d'un alias, sans identifiants, distingue nom non défini, réseau injoignable, listener absent et service inconnu.
- L'état, le démarrage et l'arrêt du listener utilisent le lsnrctl installé, ici ou sur un autre ordinateur par ssh à clé, après confirmation.
- Dans la fenêtre de connexion, « Depuis LDAP… » et « Depuis un wallet… » remplissent l'URL. Si le paquet contient `ewallet.p12`, son mot de passe est demandé là et va dans le coffre d'identifiants, à part de celui de la base. Le wallet SSO (`cwallet.sso`) ne s'ouvre pas : il demande la bibliothèque oraclepki.

<a id="edizioni-di-oracle"></a>

### Éditions Oracle
« Administration → Éditions… » affiche l'arbre des éditions, l'édition courante, les objets propres ou hérités et les différences avec la parente. L'édition de l'onglet est écrite dans la barre de l'éditeur.

- L'édition se choisit par connexion (champ « Édition ») ou par onglet avec le script ALTER SESSION ; elle est conservée après une reconnexion.
- Compiler un objet hérité demande confirmation : une copie naît dans l'édition courante.
- Le script de comparaison montre les lignes de code qui diffèrent entre deux éditions quelconques.
- Avant de supprimer une édition, les objets perdus sont listés. Activer un utilisateur est irréversible.

<a id="riorganizzazione-in-linea-delle-tabelle-di-oracle"></a>

### Réorganisation en ligne des tables Oracle
« Administration → Réorganisation en ligne… » utilise DBMS_REDEFINITION : pour la table choisie, même d'un autre schéma, elle vérifie prérequis, droits et espace avant de créer quoi que ce soit, crée la table intermédiaire (tablespace, colonnes, partitions, compression) et copie données, commentaires et objets dépendants.

- L'onglet des travaux montre l'avancement de la copie, les tailles, les modifications en attente de synchronisation et la durée de la dernière : ils estiment le verrou final.
- Les travaux restés à moitié sont signalés à la connexion : on les synchronise, les termine ou les annule.
- En cas d'erreurs sur les objets copiés, terminer demande une confirmation à part.

<a id="oggetti-collezioni-e-cursori-di-oracle-nei-risultati"></a>

### Objets, collections et curseurs Oracle dans les résultats
Un objet, une collection ou une colonne CURSOR(...) apparaît dans la cellule sous forme de résumé (type, nombre d'éléments, premières valeurs) ; à l'ouverture la valeur s'explore en arbre et se copie.

- Jusqu'à 100 lignes ou éléments et 8 niveaux sont lus ; ce qui est coupé est signalé par « @tagliato ». Les valeurs composées ne se modifient pas.
- Les collections s'ouvrent en grille ; « Aplatir la colonne composée… » met les attributs en colonnes, à copier ou enregistrer en CSV. Cela vaut aussi pour les tableaux et structures des autres moteurs.
- L'export JSON conserve la structure.

<a id="ripristino-di-oracle-a-un-istante"></a>

### Restaurer Oracle à un instant
Sur Oracle, « Administration → Restauration à un instant… » réunit les points de restauration, la fenêtre Flashback Database, la couverture des sauvegardes et du redo, les tablespaces, les bases enfichables et les fichiers.

- Les points de restauration normaux et garantis se créent et se suppriment après un aperçu.
- La chronologie dessine sauvegardes, redo, points et fenêtre Flashback, avec la liste en dessous.
- Un instant ou un SCN hors couverture ne produit pas de script.
- Les scripts RMAN (instant, SCN, point, duplicata, tablespace, base enfichable, fichier) s'ouvrent dans l'éditeur. Avec les actions d'administration activées, ils se lancent aussi avec le RMAN installé sur l'ordinateur (pour le duplicata, l'alias auxiliaire doit être dans le wallet).
- Avant le lancement, les objets modifiés après le point choisi sont listés et repris dans la confirmation.

<a id="replica-code-e-altri-oggetti-del-server"></a>

### Réplication, files d'attente et autres objets du serveur

Sur SQL Server et Oracle, le menu « Administration » contient aussi les domaines d'outils du serveur : des vues en onglets, relues avec « Actualiser », et des actions qui montrent la commande et demandent confirmation, avec les mêmes règles que l'instance. Les boutons qui préparent une lecture ou un script ouvrent le texte dans l'éditeur SQL sans l'exécuter.

**Réplication** (SQL Server) : distributeur (configurable et supprimable), publications et articles, abonnements avec commandes en attente, erreurs des agents et latence des jetons de suivi. On crée des publications transactionnelles, de fusion et pair à pair, on filtre lignes et colonnes, on choisit d'autres comptes d'agent (le mot de passe est masqué et non enregistré), on réinitialise et on supprime. « Script complet » compose le script par serveur, sans mot de passe.

**Groupes de disponibilité** (SQL Server) : conditions par base, ajout et retrait de bases, réplicas et écouteurs, synchronisation, préférence de sauvegarde et routage des lectures. « Créer le groupe sur plusieurs serveurs » utilise une connexion pour le principal et une pour le secondaire : il vérifie les conditions sur les deux puis exécute les étapes dans l'ordre. Après une erreur il reprend à l'étape en échec ; il donne le script par serveur et les commandes pour revenir en arrière.

**Copie des journaux** (SQL Server) : dernière sauvegarde, copie et restauration avec leur retard et un avertissement au-delà du seuil, erreurs, copie de la fin du journal, bascule vers le secondaire et suppression. « Configuration guidée » prépare principal et secondaire en une fois, avec un serveur moniteur facultatif, après contrôle des dossiers, du mode de récupération et du service des travaux. « Quels journaux manquent » les liste par nom.

**Modifications des données** (SQL Server) : état de la capture (CDC) et du suivi par base et table, activation et arrêt, travaux avec leur retard, erreurs et avertissements pour les tables dont la structure a changé. Les modifications d'un intervalle s'ouvrent comme requête dans l'éditeur, d'où on les exporte : la capture donne les valeurs avant et après, le suivi seulement les clés et l'opération. Les colonnes masquées sur le serveur restent masquées. Un début déjà purgé produit une erreur et non une liste partielle.

**Files de messages** : sous Oracle files, abonnés, propagation et privilèges ; sous SQL Server files, services, types, contrats, routes, priorités, droits et messages bloqués en transmission avec la raison. On crée, démarre, arrête et supprime des files, on lit les messages sans les retirer, on change droits, activation, priorités et propagation, et on obtient les scripts. Avant de vider ou supprimer, ce qui sera touché est montré.

**Objets du serveur** : sous SQL Server déclencheurs de serveur et de connexion, points de terminaison, informations d'identification, proxys de travaux, unités de sauvegarde et services ; sous Oracle déclencheurs de base et de connexion. Ils ont aussi des dossiers dans le navigateur. Ils se créent, se modifient, s'activent, se désactivent et se suppriment avec confirmation, avec des scripts sans secrets. Après la création ou l'activation d'un déclencheur de connexion, une nouvelle connexion est essayée : si elle échoue, on peut le désactiver depuis la connexion encore ouverte. L'arrêt et le redémarrage des services montrent d'abord les sessions.

**Mémoire** : composants consommateurs, objets en mémoire, allocations accordées et en attente et, sur Oracle, les vues de conseil SGA, PGA, buffer cache et shared pool. La modification d'un paramètre montre aussi la commande de retour et indique si un redémarrage est requis.
Au-dessus des vues de conseil, une courbe montre l'estimation du serveur avec le point actuel (si la collecte est désactivée, c'est indiqué). Depuis les objets en mémoire, les plans et le shared pool, on ouvre l'objet ou la requête dans l'éditeur.

**Tables en mémoire** : consommation, index hash avec longueur des chaînes, modules natifs, candidates d'après l'usage observé et obstacles à la conversion ; sur Oracle le magasin en colonnes, option payante, avec priorité et état de chargement.
Le script d'une table en mémoire reprend les index de hachage, le nombre de compartiments et la durabilité ; depuis les candidats on ouvre un script de conversion qui copie dans une nouvelle table, compare les lignes et laisse le renommage en commentaire. Les types de table se scriptent aussi ; sous Oracle on choisit la compression et des partitions précises.

**Tables inviolables** : ledger sur SQL Server (création, historique avec utilisateur, digest et vérification) et tables immuables ou blockchain sur Oracle. Les limites irréversibles sont listées avant la création ; une vérification non exécutée n'est jamais présentée comme réussie.
Dans le navigateur, ces tables sont signalées (ledger, immutable, blockchain) et le script d'une table ledger reprend ses règles. La génération du condensat et la vérification ont une fenêtre par étapes, d'où l'on enregistre le résultat avec date, serveur, condensat et issue.

**FileTable** : sur SQL Server prérequis manquants, activation dans la base, création, liste des dossiers et fichiers avec taille et dates, renommage, suppression et fichiers en cours d'usage.
« Parcourir les fichiers » liste dossiers et fichiers avec taille et dates et les téléverse, télécharge et supprime en flux, avec annulation : le fichier téléchargé n'arrive dans le dossier choisi que complet, et les écrasements et suppressions sont confirmés. Sur un serveur Linux ou avec FILESTREAM désactivé, la fenêtre en dit la raison.

**Code externe** : sur SQL Server les assemblys avec droits, confiance et usage, les fonctions liées, les langages externes, les bibliothèques installées et un test minimal. L'application n'abaisse jamais la sécurité du serveur.
Un assembly s'enregistre, se met à jour et s'exporte depuis un fichier : on voit d'abord s'il est signé et, si le serveur le refuserait, pourquoi et comment y remédier (le script qui le déclare fiable s'ouvre dans l'éditeur, sans être exécuté). On crée des fonctions et procédures liées et les bibliothèques sont listées avec leur version.

**Stratégies de gestion** : sur SQL Server stratégies, conditions, cibles et historique des évaluations avec les écarts ; activation, désactivation et suppression avec confirmation.
Les stratégies se créent (sur une propriété de base), se renomment, se modifient et s'exportent en script pour un autre serveur. L'évaluation à la demande porte sur plusieurs serveurs, avec résultats séparés, valeur attendue et trouvée ; elle ne fait que lire, et les corrections se confirment une à une. Les facettes, cibles ou filtres non pris en charge apparaissent « non évalués ». Elles se créent aussi sur les tables, vues, procédures, connexions et la surface d’exposition du serveur, avec un filtre sur le nom des cibles ; l’évaluation et l’export tiennent compte des filtres et de la catégorie, et « Afficher les corrections… » les liste toutes avant de les appliquer une à une.

**Règles sur les lignes** : stratégies de sécurité sur SQL Server et PostgreSQL, avec essai par utilisateur dans une transaction annulée ; sur Oracle règles, masquage de colonnes (payant) et audit détaillé.
Les règles se modifient, la lecture s'accorde ou se révoque et « Script inverse » réécrit la situation de départ. Sous Oracle : groupes de règles, contextes applicatifs, activation et désactivation du masquage et de l'audit, édition et options du serveur ; l'essai pour un utilisateur est un script avec connexion déléguée, sans son mot de passe. Avant de créer ou de modifier une règle, l’application compte en lecture seule, avec une limite de temps, les lignes que le prédicat laisse : s’il n’y en a aucune dans une table qui a des lignes, la confirmation avertit que la règle pourrait bloquer tout le monde.

<a id="controlli-di-qualità-dei-dati"></a>

### Contrôles de qualité des données

Les règles disent ce qui doit être vrai dans les données ; le client les
contrôle lorsque vous le demandez ou à heures fixes, et vous avertit
lorsqu'une règle n'est plus respectée.

1. Choisissez **Outils › Qualité des données…**.
2. « Nouveau jeu… » : donnez un nom et choisissez la connexion à contrôler.
3. « Ajouter… » pour chaque règle. Choisissez le « Contrôle » et remplissez
   les champs qui restent actifs :

   | Contrôle | Ce qui doit être vrai |
   | --- | --- |
   | Non nul | la colonne n'a pas de valeurs nulles |
   | Unique | la colonne n'a pas de valeurs répétées (les valeurs nulles ne comptent pas) |
   | Intervalle | les nombres sont entre « Minimum » et « Maximum », bornes incluses ; une seule borne suffit |
   | Expression régulière | chaque valeur non nulle correspond en entier à l'expression (syntaxe de Java) |
   | Clé étrangère | chaque valeur non nulle existe dans la colonne référencée : aucune clé orpheline |
   | Fraîcheur | la valeur la plus récente de la colonne de date a au plus N heures |
   | Requête personnalisée | une requête écrite par vous, qui doit renvoyer zéro ligne |

4. « Exécuter maintenant » contrôle tout de suite. La colonne « Dernier
   résultat » indique, règle par règle, « Conforme », « Enfreinte » avec le
   nombre de violations, ou « Erreur ».
5. « Planifier… » choisit quand les réexécuter : tous les jours, certains
   jours, toutes les N minutes ou avec une expression cron. La planification
   apparaît aussi dans **Outils › Planificateur…**, où « Job
   système… » l'enregistre dans le système pour qu'elle s'exécute lorsque
   l'application est fermée.

Lorsqu'une règle est enfreinte ou ne peut pas être contrôlée, une notification
arrive en bas à droite et reste dans le centre de notifications (la cloche).
L'onglet « Historique » conserve les 300 derniers contrôles avec le résultat
de chaque règle.

**Lectures uniquement.** Les règles n'écrivent jamais : une requête
personnalisée qui n'est pas une lecture unique (`UPDATE`, `DELETE`, deux
instructions, `SELECT … INTO`, `FOR UPDATE`) ne s'enregistre pas et ne
s'exécute pas. Les contrôles utilisent une connexion distincte de celle de
l'éditeur et ne touchent pas à vos transactions. L'historique et les
notifications contiennent les décomptes, jamais les valeurs lues.

**Partager les règles.** Chaque jeu est un fichier `<nome>.quality.json`,
pensé pour Git : une règle modifiée est un diff de quelques lignes. En bas de
la fenêtre, « Dossier… » choisit où se trouvent les fichiers, par exemple un
dossier du dépôt du projet. Si `deer-client.project.json` contient
`"quality": "<cartella>"`, le client demande à l'ouverture du projet s'il faut
l'utiliser. « Importer… » et « Exporter… » copient un jeu depuis ou vers un
fichier. Les règles désignent la connexion par son id : avec les connexions du
fichier de projet, l'id est le même pour tout le monde.

Depuis la ligne de commande : `deer-client --cli run --quality <insieme>` se
termine avec 0 si toutes les règles sont conformes et avec 1 sinon (voir
[CLI.md](CLI.md)).

Limites : une règle avec expression régulière contrôle au plus 100 000 valeurs
différentes et l'indique dans le résultat ; la fraîcheur exige une colonne que
le pilote renvoie comme date ISO, date et heure ou secondes depuis 1970, et
sans fuseau horaire elle utilise celui de l'ordinateur ; renommer un jeu exige
de le replanifier. Les raisons sont dans l'[ADR
0017](adr/0017-regole-di-qualita-dei-dati.md).

<a id="lineage-delle-colonne"></a>

### Lignage des colonnes

« D'où vient ce nombre ? » et « qu'est-ce qui casse si je modifie cette
colonne ? » : dans le navigateur, clic droit sur une colonne, **Analyse ›
Lignage de la colonne** (sur une table ou une vue, **Lignage des
colonnes**).

- Au centre se trouve la colonne choisie. À gauche, les colonnes dont elle
  tire sa valeur, à travers toutes les vues intermédiaires, jusqu'aux
  tables ; à droite, les colonnes qui tirent leur valeur d'elle et les
  procédures, les triggers et les scripts qui la lisent.
- Une ligne en pointillés est une condition (`WHERE`, `JOIN`, `GROUP BY`) :
  cette colonne décide quelles lignes existent, pas la valeur. « Afficher
  aussi les conditions » les masque.
- Un clic sur une colonne la place au centre ; un double-clic ouvre la vue
  ou la procédure où l'étape est écrite. Le champ « Chercher une colonne »
  restreint la liste.

Le même lignage s'ouvre depuis l'**analyse d'impact** d'une colonne (bouton
« Lignage de la colonne… »), qui énumère désormais aussi les colonnes
dérivées plusieurs vues plus loin, et depuis le **concepteur de tables**
(bouton « Lignage » sur la colonne choisie).

Le client lit le code source des vues, des procédures, des fonctions, des
triggers et des packages du schéma ainsi que les fichiers `.sql` du dossier
des scripts. Limites : le SQL dynamique (`EXECUTE`) n'est pas lu ; dans les
procédures, il suit les variables remplies par `SELECT … INTO`, par une
affectation ou par un curseur, pas les enregistrements ni les collections ;
PostgreSQL, Oracle et SQLite ont leur propre grammaire, les autres bases de
données sont lues avec la plus proche. Si un texte contient des erreurs de
syntaxe, la fenêtre le dit : le lignage peut alors y être incomplet.

<a id="mappa-delle-chiamate"></a>

### Carte des appels

Dans le navigateur, **Analyse › Carte des appels** sur une procédure, une fonction, un déclencheur, un package, une table ou une vue ouvre un arbre de ce que l’objet utilise ou de ce qui l’utilise ; la même carte s’ouvre depuis l’onglet **Dépendances**, où un double clic (ou Entrée) ouvre l’objet choisi.

- Les branches se lisent niveau par niveau, quand on les ouvre ; « Annuler la lecture » abandonne celle en cours.
- Un objet déjà présent au-dessus de lui-même est marqué comme cycle. Double clic ou Entrée ouvre l’objet, Suppr masque la branche, « Exporter… » enregistre les branches ouvertes dans un fichier texte.
- « SQL dynamique » avertit que la routine exécute des instructions construites comme texte : ses dépendances peuvent être incomplètes.
- Les dépendances entre routines existent dans Oracle, SQL Server et PostgreSQL (corps SQL standard seulement, depuis la 14) ; les autres moteurs le disent.
- Avant d’enregistrer une signature modifiée ou de renommer une procédure ou une fonction, la confirmation liste ce qui l’utilise.

<a id="costruttore-di-query"></a>

### Générateur de requêtes

Choisissez **Outils › Générateur de requêtes** : un onglet
s'ouvre sur la connexion sélectionnée.

1. Faites glisser une table depuis la liste « Tables et vues » (ou depuis le
   navigateur) sur le dessin, ou bien double-cliquez sur son nom. « Filtrer
   les tables » restreint la liste.
2. Les tables unies par une clé étrangère se relient toutes seules. Pour une
   autre jointure, faites glisser une colonne sur une colonne d'une autre
   table ; un clic droit sur la ligne change le type de la jointure ou la
   retire.
3. Cochez les colonnes à lire. Aucune colonne cochée signifie toutes (`*`).
4. En dessous, dans les onglets « Colonnes », « Conditions » et « Tri et
   limite », choisissez les agrégations et les étiquettes, les conditions du
   `WHERE`, le tri, `DISTINCT` et la limite.

Le SQL s'écrit pendant que vous dessinez, avec les guillemets et la limite de
la base de données. « Ouvrir dans l'éditeur SQL » le place dans un éditeur :
le générateur n'exécute rien. « Depuis le SQL… » fait l'inverse : vous collez
un `SELECT` et, si le générateur sait le dessiner, il revient dans le dessin ;
sinon, il reste en lecture seule et la fenêtre indique pourquoi (par exemple
`CROSS JOIN`, `USING` ou une sous-requête dans le `FROM`).

Tant que vous n'avez pas saisi la valeur, une condition sur une colonne non textuelle n'entre pas dans le SQL.

**Conditions et modifications.** Chaque condition se lie à la précédente par `AND` ou `OR`, les parenthèses s'ouvrent et se ferment de part et d'autre et avec une fonction (`SUM`, `COUNT`…) elle va dans le `HAVING`. Une sous-requête s'écrit comme expression. « Créer une vue… » place dans l'éditeur un `CREATE VIEW` avec la requête dessinée. « Préparer une modification… », avec une seule table, écrit `INSERT`, `UPDATE` ou `DELETE`, montre combien de lignes elle touche maintenant et l'ouvre dans l'éditeur, où s'appliquent les confirmations habituelles.

- Le constructeur dessine aussi `EXISTS`, `NOT EXISTS`, `NOT IN` et les requêtes unies par `UNION` (on choisit la partie) ; un clic droit sur une vue de la liste l'ouvre dans le schéma. Sur une table, « Grilles liées » montre sur plusieurs niveaux les lignes liées à la ligne choisie, avec disposition enregistrable et export en JSON ou XML. Les lignes se modifient, s'ajoutent et se suppriment là où la table a une clé : « Enregistrer les modifications… » montre les instructions et enregistre tous les niveaux dans une seule transaction. Une condition ou un groupe se nie avec `NOT`, et « Dessiner la sous-requête… » ouvre la sous-requête dans son propre constructeur.

<a id="confrontare-i-dati-di-due-tabelle"></a>

### Comparer les données de deux tables

Choisissez **Outils › Comparaison de données…**.

1. Dans « Gauche (la référence) » et dans « Droite (à aligner) », choisissez
   la connexion et une table, ou bien écrivez une requête. Les deux côtés
   peuvent être sur des connexions différentes.
2. « Colonnes de clé » vient de la clé primaire de la table de gauche ; vous
   pouvez les changer, séparées par des virgules. Une table sans clé primaire
   les demande.
3. Appuyez sur « Comparer ». Les deux côtés sont lus par morceaux, triés par
   clé ; « Arrêter » interrompt.

La comparaison porte sur les colonnes que les deux côtés ont en commun, avec
le même nom sans tenir compte de la casse. Si un côté en a d'autres, à côté du
résultat on lit combien et lesquelles n'ont pas été comparées, pour chaque
côté ; si seule la clé est commune, seule la présence des lignes est comparée.
Le même avis figure dans le script de synchronisation et dans le rapport
HTML.

À la fin, la fenêtre indique combien de lignes sont uniquement à gauche,
uniquement à droite, différentes et identiques, et la grille montre les
différences avec les cellules modifiées mises en évidence. « Script de
synchronisation… » prépare le SQL qui rend la droite identique à la gauche et
l'affiche avant de l'exécuter : il ne s'exécute que si vous confirmez.
« Rapport HTML… » enregistre la comparaison dans un fichier.

Les colonnes calculées par la base sont comparées, mais le script ne les
écrit pas et les énumère en tête. Si une ligne ne diffère que là, aucun
script ne peut la rendre identique, et la fenêtre le dit avant de
l'afficher.

- Entre deux connexions du même moteur PostgreSQL, MySQL, Oracle ou SQL Server, la comparaison utilise d'abord des empreintes calculées par le serveur. La reprise fonctionne aussi après la fermeture de la fenêtre. Dans les données de test liées, « Générateurs… » choisit les générateurs colonne par colonne, enregistrés dans le projet. Sur PostgreSQL, MySQL, Oracle et SQL Server (avec l'isolation par instantané autorisée), les tables de chaque côté sont lues au même instant et le résumé le dit ; Oracle et SQL Server calculent aussi les empreintes sur le serveur, à partir des octets des valeurs.

<a id="dati-di-prima-e-cestino"></a>

### Données passées et corbeille

Dans le menu d'une table, **Récupération : tel qu'à…** lit les données à un
moment passé. Cela vaut pour Oracle et pour les tables SQL Server avec
versionnement système. La lecture ne modifie rien et fonctionne aussi en
lecture seule.

- Choisissez la date et l'heure puis « Afficher l'état passé ». La fenêtre
  indique le fuseau utilisé, l'heure correspondante sur le serveur et
  jusqu'où remonter. Sur Oracle on peut aussi saisir un SCN.
- « Comparer avec maintenant » liste les lignes supprimées, ajoutées et
  modifiées. « Script des lignes choisies » ouvre dans l'éditeur le SQL qui
  les remet en l'état, sans l'exécuter.
- « Historique de la ligne » montre les versions de la ligne sélectionnée,
  avec leur moment et, sur Oracle, l'opération.
- Sur SQL Server on active, modifie et désactive le versionnement, avec les
  mois de conservation. Après désactivation les lectures à un instant ne
  fonctionnent plus et une période sans historique subsiste.
- Sur Oracle « Ramener la table… » vérifie l'édition et le déplacement de
  lignes et liste les déclencheurs et clés étrangères concernés.

Sur Oracle le menu d'un schéma a **Corbeille…** : nom d'origine, date et
espace des tables supprimées, restauration même sous un nouveau nom,
suppression définitive d'une ou de toutes. Les clés étrangères ne se
récupèrent pas. Chaque commande est montrée avant et demande confirmation.

Sous Oracle, **Chercher dans les redo…** retrouve les modifications d’une table sur une période, même pour un seul utilisateur, et ouvre le SQL inverse dans l’éditeur sans l’exécuter. Il faut le privilège `LOGMINING` et les journaux de la période encore présents ; sans données supplémentaires le SQL peut être incomplet, et l’application le dit sans les activer. Sur les moteurs T-SQL, les tables d’historique sont signalées dans le navigateur.

<a id="più-insiemi-di-righe-e-prove-collegate"></a>

### Schémas entiers et échantillons liés

**Outils > Comparer plusieurs tables** compare un groupe de tables de deux connexions. **Charger les tables** les associe par nom ; l'association se corrige, et chaque table a sa clé, son filtre, ses colonnes exclues et ses tolérances. Les lignes sont comptées puis les valeurs lues dans l'ordre de la clé. Le résultat global n'est « identique » que si toutes les tables sont comparées et identiques. **Reprendre** continue une comparaison annulée sans relire les tables terminées, tant que la fenêtre reste ouverte. Le script porte sur les tables cochées, suit l'ordre des clés étrangères et ne s'exécute qu'après confirmation.

Les dates et heures sont comparées au format ISO, les nombres par valeur, les textes exactement : un texte vide et NULL sont différents, sauf dans les moteurs qui les confondent.

**Outils > Données de test pour tables liées** remplit plusieurs tables, les parentes d'abord. Pour chaque table on indique le nombre de lignes, ou combien par ligne parente (au total : la répartition est aléatoire). On regarde le script, puis on confirme l'insertion. Le projet s'enregistre et se rouvre : avec la même graine et les mêmes tables de départ on obtient les mêmes lignes. Rien n'est généré sur une connexion de production.

<a id="eseguire-una-query-su-più-connessioni"></a>
### Exécuter une requête sur plusieurs connexions

**Éditeur SQL › Exécuter › Exécuter sur plusieurs connexions…**, aussi par clic droit dans l'éditeur, lance la même requête
sur plusieurs instances, par exemple DEV, TEST et PROD, et compare les résultats.
Cela vaut pour la requête sous le curseur, ou pour celle qui est sélectionnée.

1. Cochez les connexions, au moins deux (au plus cent). La liste contient celles du même moteur
   que l'éditeur.
2. Choisissez la « Référence » à laquelle les autres sont comparées : au départ,
   c'est la connexion de l'éditeur.
3. Appuyez sur « Exécuter sur toutes ». Chaque connexion avance de son côté : une
   connexion lente ou en erreur n'arrête pas les autres. « Tout arrêter » et
   « Arrêter celle-ci » interrompent.

Pour chaque connexion, le résumé indique résultat, temps, lignes et comparaison ;
les lignes lues sont dans un onglet à son nom. La comparaison ne tient pas compte
de l'ordre des lignes, et signale à part les colonnes qu'une seule connexion
possède. Pour voir quelles lignes changent, choisissez une connexion et appuyez
sur « Différences… » : la comparaison des données s'ouvre et demande les colonnes
clés.

À savoir :
- seules les lectures s'exécutent : ce qui modifie des données, ou que le client
  ne reconnaît pas comme une lecture, n'est envoyé à aucune connexion ;
- là où le moteur le permet, comme avec PostgreSQL, la connexion est en lecture
  seule pendant la requête : une fonction qui écrit donne une erreur. Ailleurs,
  une fonction appelée par la requête peut quand même laisser des effets ;
- on lit au plus les « Lignes par connexion » (10 000 au départ). S'il y en a
  d'autres, le résumé dit que la comparaison vaut pour la partie lue ;
- les temps comprennent le réseau, mais pas l'ouverture de la connexion : ce
  n'est pas un benchmark ;
- la requête utilise une connexion à part : elle ne touche pas à la transaction
  ouverte dans un éditeur, et n'en voit pas les modifications non validées ;
- les paramètres sont demandés une fois et valent pour toutes ; le schéma choisi
  dans l'éditeur est utilisé sur toutes.

**Groupes et grille unifiée.** Dans **Outils › Groupes de connexions…**, donnez à un groupe un nom, une couleur, des connexions et un ordre. Dans la fenêtre de requête sur plusieurs connexions, le menu « Groupe » les coche toutes, même de moteurs différents. Quand toutes ont fini, l'onglet « Grille unifiée » réunit les lignes de tous les serveurs avec la colonne « Serveur », à filtrer et exporter ; les serveurs muets et les colonnes manquantes figurent dans la colonne « Anomalie », aussi dans l'export. Au plus 500 000 lignes sont gardées au total. Une connexion PROD se confirme à part.

**Script sur un groupe.** **Outils › Script sur un groupe…** exécute un script, modifications comprises, sur plusieurs connexions ou schémas, en série ou avec un maximum en parallèle. En cas d'erreur il s'arrête, continue ou demande ; avec « Essayer d'abord sur une seule », si la première échoue les autres ne démarrent pas, sauf si la règle est « Demander ». Avant de partir il montre le plan et demande confirmation, à part pour PROD ; la lecture seule et la politique valent pour chaque connexion. Chaque base a son résultat et son journal, et « Réessayer les échecs » ne relance que les échecs et les non exécutés.

<a id="dashboard-personali"></a>

### Tableaux de bord personnels

Choisissez **Outils › Surveillance › Tableaux de bord personnels…**, ou
dans le navigateur, clic droit sur une connexion, **Analyse › Tableaux de bord
personnels**. Un tableau de bord est une grille de tuiles ; chaque tuile a sa
propre requête en lecture seule et l'affiche sous forme de nombre, de jauge,
de barres, de courbe dans le temps, de secteurs ou de tableau.

- « Nouveau… » crée un tableau de bord ; « Modèles » en prépare un avec les
  statistiques du serveur ou des tables.
- Activez « Modifier » pour changer la disposition : « Ajouter une tuile… »,
  faites glisser le titre d'une tuile pour la déplacer et le coin inférieur
  droit pour la redimensionner. Au clavier : Alt+flèches déplace, Maj+flèches
  redimensionne, Entrée modifie, Suppr retire.
- Une tuile accepte un seul `SELECT` : pas d'écritures, pas de
  `SELECT … INTO`, pas de `FOR UPDATE`. Le client le vérifie avant de
  l'enregistrer. Chaque tuile s'actualise selon son intervalle, ou avec
  « Actualiser ».
- « Enregistrer » conserve le tableau de bord dans le dossier de
  configuration ; « Exporter… » et « Importer… » le transmettent sous forme de
  fichier JSON.

<a id="mappa-percorsi-impatto-e-crescita"></a>

### Carte, chemins, impact et croissance

Dans le navigateur, clic droit sur une connexion, un schéma ou une table, menu
**Analyse** :

- **Carte de la base de données** : un rectangle par table, proportionnel à
  son nombre de lignes, coloré selon le nombre de clés étrangères qui la
  touchent. Un clic ouvre la table.
- **Comment relier A à B ?** : les chemins les plus courts entre deux tables à
  travers les clés étrangères, réelles et virtuelles, et le `SELECT` avec les
  `JOIN` du chemin choisi, à ouvrir dans un éditeur. Ouverte depuis une
  connexion MySQL ou MariaDB, la fenêtre voit toutes ses bases de données : les
  tables portent devant elles le nom de la base, et deux homonymes restent
  distinctes. Il en va de même pour la carte.
- **Analyse d'impact** : ce qui utilise une table ou une colonne : vues,
  procédures, clés étrangères, index, scripts et modèles SQL.
- **Croissance** : lignes et taille des tables dans le temps. L'enregistrement
  est désactivé tant que vous ne l'activez pas pour la connexion, et les
  données restent sur l'ordinateur.

<a id="query-nel-codice-delle-applicazioni"></a>

### Requêtes dans le code des applications

**Outils › Requêtes dans le code…** cherche les instructions SQL dans les sources d'un dossier (Java, C#, Python, JavaScript, COBOL, XML, SQL et scripts) sans les exécuter ni toucher aux fichiers. Chaque requête a fichier, ligne et verdict : simple, complexe, problématique, non valide ou incomplète (composée par morceaux), avec le motif. « Ouvrir dans l'éditeur » la place dans l'éditeur, où l'on peut demander son plan. Le rapport s'enregistre et se compare au précédent : `+` nouvelle, `~` modifiée, `-` disparue. Il peut contenir des parties confidentielles du code. Ligne de commande : `scan --folder dossier`. La recherche peut être limitée avec « Seulement les fichiers » (motifs glob) et porter aussi sur les binaires : seuls les textes écrits en entier sont trouvés (dans les classes pour les jar), pas les textes chiffrés ou composés, et sans ligne. « Plans et index en groupe… » lit les plans estimés des requêtes choisies sur la connexion et propose des index, sans les exécuter. En ligne de commande aussi `--include` et `--binary`.

<a id="stimare-lo-spazio-di-una-tabella"></a>

### Estimer l’espace d’une table

Dans le navigateur, au menu d’une table Oracle, SQL Server ou PostgreSQL, **Estimer l’espace…** calcule la place de la table et de ses index, maintenant et après les mois choisis. On peut changer lignes, croissance, remplissage, compression (taille compressée en pourcentage), LOB par ligne et longueurs moyennes, proposées d’après les statistiques ou, sur SQL Server, d’après un échantillon. La formule compte les lignes par page, avec une marge de 30 % ; Oracle ajoute l’estimation de `DBMS_SPACE`. Les statistiques absentes ou anciennes et l’espace libre insuffisant sont signalés. La compression avancée peut exiger une option payante. Rien n’est créé ni modifié. L'estimation s'ouvre aussi depuis le concepteur de tables, avant de créer l'objet, avec des longueurs tirées des types déclarés. Pour les index d'une table existante, Oracle donne aussi sa propre estimation, qui utilise la table temporaire des plans.

<a id="dati-esterni"></a>

### Données externes

Dans le menu d'administration de la connexion, « Données externes » liste les tables externes, répertoires, sources, formats, identifiants et serveurs distants selon le moteur. La ligne choisie montre les premières lignes, le compte, le DDL et, sous Oracle, le journal et les lignes rejetées. Les commandes sont affichées avant exécution ; les colonnes se détectent depuis un fichier d'exemple et se corrigent. Les chemins sont ceux vus par le serveur. Avant une commande, l'application indique si un composant ou une autorisation semble manquer. Quand une valeur ne se convertit pas, elle affiche en tête la ligne et la colonne, si le serveur les donne. Sur Oracle, le journal et le fichier des rejets s'ouvrent avec les noms écrits dans les paramètres d'accès, et « Formats de fichier » les liste par table.

<a id="pacchetti-di-integrazione"></a>

### Packages d'intégration

Dans le menu d'administration d'un moteur T-SQL, « Packages d'intégration » parcourt le catalogue SSISDB : dossiers, projets avec versions et paramètres, packages, environnements et exécutions. On peut déployer un fichier .ispac, revenir à une version, exécuter et arrêter un package, lire les messages avec les erreurs d'abord et créer le job. Chaque commande est affichée avant ; les valeurs sensibles ne sont jamais lues. Avant de déployer, « Voir les différences » liste les paramètres ajoutés, retirés et modifiés par rapport au projet du serveur ; on peut créer des variables d'environnement et des références ; « Actualiser toutes les 5 s » suit les exécutions et les lignes d'erreur sont en rouge.

<a id="proprietà-estese"></a>

### Propriétés étendues La comparaison de schémas signale les propriétés différentes et le script les aligne ; la documentation et le script du schéma les incluent, avec la case « Propriétés étendues » pour les exclure ; depuis la recherche, « Afficher dans le navigateur » mène à l'objet.

Dans le menu d'administration d'un moteur T-SQL, « Propriétés étendues » liste les propriétés avec leur objet, valeur et type. On les cherche par texte, on en ajoute, on les modifie en gardant le type et on les supprime, la commande étant toujours affichée avant. Le DDL des tables, vues et routines les inclut.

<a id="modelli-analitici"></a>

### Modèles analytiques

Dans le menu d'administration d'un moteur T-SQL, « Modèles analytiques » se connecte en HTTPS (XMLA) à un serveur analytique : il parcourt bases, modèles, mesures, dimensions, tables, partitions, rôles et sessions, et exécute des requêtes DAX et MDX. Traitement, sauvegarde et restauration demandent confirmation et sont absents des connexions en lecture seule. L'éditeur colore DAX et MDX, les colonnes numériques sont alignées et triées comme des nombres, les rôles se modifient (membres et autorisation, filtres conservés), se suppriment et s'obtiennent en script TMSL, et la connexion peut être mémorisée dans le trousseau.

<a id="server-dei-rapporti"></a>

### Serveur de rapports

Dans le menu d'administration d'un moteur T-SQL, « Serveur de rapports » se connecte au portail en REST sur HTTPS : dossiers, rapports, sources de données, droits, planifications et abonnements avec le résultat de la dernière exécution. Un rapport se télécharge avec ses paramètres au format choisi. Les modifications portent sur le contenu JSON, avec confirmation ; en lecture seule rien n'est écrit. « Exécutions » montre la date, l'utilisateur, le résultat et le motif depuis la vue ExecutionLog3 (les échecs seuls, ou pour un rapport ou un abonnement) ; les planifications et abonnements ont un formulaire guidé ; les sections absentes du serveur sont désactivées ; la connexion peut être mémorisée dans le trousseau et les interdictions de la politique s'appliquent.

<a id="database-t-sql-nel-cloud"></a>

### Base de données T-SQL dans le cloud

Dans le menu d'administration, « Base de données dans le cloud » montre les règles réseau du serveur et de la base, le niveau de service, la consommation, les opérations et les réplicas géographiques. Règles, niveau, réplicas et bascule se modifient après affichage de la commande ; coûts, règles trop larges et bascule ont un avertissement en plus. Si les règles réseau refusent la connexion, le message donne l'adresse et la règle, sans la créer. Avec l'authentification d'entreprise, « Service de gestion cloud » liste, crée, modifie et supprime pools élastiques, groupes de basculement et règles réseau du serveur (utile même quand la base refuse la connexion) et montre les instances gérées et leurs liens ; chaque requête est affichée avant, avec l'avertissement de coût.

<a id="prove-di-carico"></a>

### Tests de charge

**Outils › Test de charge…** exécute les requêtes d'un scénario avec plusieurs utilisateurs à la fois. Le scénario est un texte : `utenti=1,10,50` (paliers), `durata`, `riscaldamento` (mise en chauffe, secondes), `pausa` (millisecondes), `massimo` (plafond de sessions), `modifiche=annulla` (annuler) ou `conferma` (valider), puis une section `--- nom peso=80` par transaction. Le rapport donne les transactions par seconde, les centiles et les erreurs par type ; il s'enregistre et se compare à un précédent. Sur PROD le test ne démarre pas, ni avec des modifications en lecture seule. Ligne de commande : `load --scenario fichier --connection nom`. Avec `parametri=` (un CSV avec en-têtes ou une requête de lecture), les marqueurs `${colonne}` prennent à chaque transaction les valeurs d'une ligne au hasard. Le rapport contient aussi les paramètres du serveur différents de la valeur par défaut et, après la chauffe, ses indicateurs : la comparaison montre ainsi ce qui a changé. « Charge prête… » prépare un scénario transactionnel ou analytique et le script des tables avec des données générées : ce n'est pas un banc d'essai officiel.

**Outils › Rejouer une charge…** rejoue sur la connexion choisie une charge enregistrée : l'export CSV des événements du serveur ou un CSV `session,time,sql`. On indique la connexion d'origine, qui doit viser une autre base ; sur PROD rien ne démarre. Chaque session garde son ordre et ses pauses, même à une autre vitesse. Les instructions sans valeurs ou incomplètes sont comptées et listées. Les écritures ne partent qu'après avoir coché la case et confirmé ; une lecture peut aussi appeler des fonctions qui écrivent. Le rapport ne contient aucune valeur, s'enregistre et se compare. La charge se lit aussi depuis un fichier de trace de session ou depuis le cache des plans d'origine, en indiquant ce qui manque. « Enregistrer la charge… » l'écrit en CSV, avec les valeurs masquées si souhaité. La comparaison signale aussi les plans estimés modifiés.

<a id="8-assistente-ai"></a>

## 8. Assistant IA

L'assistant génère une requête à partir d'une demande en langage naturel, et
explique une requête. Il est désactivé tant que vous n'avez pas choisi un
fournisseur.

<a id="configurare-provider-e-chiave"></a>

### Configurer le fournisseur et la clé

1. Ouvrez **Préférences › Assistant IA**.
2. Choisissez le « Fournisseur » : « Anthropic », ou bien « Compatible
   OpenAI (serveurs locaux inclus) ». « Aucun (assistant désactivé) » le
   désactive.
3. Saisissez le « Modèle » et, pour un service compatible OpenAI, l'« URL du
   service ».
4. Collez la « Clé d'API » et appuyez sur « Enregistrer la clé ».

La clé va dans le magasin d'identifiants du système, jamais en clair sur le
disque. « Effacer la clé » la retire.

Limite : une adresse `http://` en clair avec une clé est refusée, sauf vers
votre propre ordinateur.

<a id="generare-e-spiegare"></a>

### Générer et expliquer

Dans la barre **IA** de l’éditeur, saisissez une question et cliquez sur
« Demander ». La barre sélectionne automatiquement les tables à décrire
et affiche la question et le schéma dans l’aperçu. Cliquez sur « Envoyer »
pour envoyer le texte au fournisseur. La barre envoie la structure des
tables et leurs notes sans lignes de données.

« Avancé… » ouvre une demande distincte. Pour générer une requête dans
la fenêtre avancée :

1. Dans un éditeur, choisissez **Éditeur SQL › Assistant IA…** (Cmd+Maj+I,
   Ctrl+Maj+I).
2. Décrivez la requête dont vous avez besoin.
3. Dans « Tables à décrire », cochez les tables utiles. À l'ouverture,
   aucune n'est cochée.
4. Lisez le « Texte exact qui sera envoyé au fournisseur ».
5. Appuyez sur « Générer le SQL ».

La requête est insérée dans l'éditeur à la position du curseur, après un
commentaire qui la signale.

Elle reste une instruction à part : le `;` est ajouté à la précédente s'il manque.

Pour expliquer une requête, sélectionnez-la dans l'éditeur, ouvrez
l'assistant et appuyez sur « Expliquer la requête ». L'explication apparaît
dans « Réponse ». « Annuler » arrête une demande en cours.

<a id="che-cosa-parte-e-che-cosa-non-parte-mai"></a>

### Ce qui est envoyé et ce qui ne l'est jamais

Dans la fenêtre avancée, seul le contenu de l’aperçu est envoyé :
- les instructions pour le modèle ;
- votre demande, ou la requête à expliquer ;
- le nom du dialecte SQL ;
- pour les seules tables cochées : noms, types, nullabilité et clés ;
- les notes que vous avez écrites sur ces tables et sur leurs colonnes
  ([Notes sur les objets](#note-sugli-oggetti)), sauf celles des colonnes
  masquées.

Ne sont jamais envoyés :
- les commentaires, les valeurs par défaut et les statistiques des tables ;
  seul « Optimiser avec l'IA » envoie le nombre de lignes et les index ;
- les mots de passe des bases de données ;
- des lignes de données, sauf si vous le demandez.

Pour envoyer des lignes de données, cochez « Inclure quelques lignes
d'exemple des tables sélectionnées ». Ce sont des données réelles, cinq
lignes par table au maximum. La case vaut pour une seule demande : elle se
décoche après chaque envoi. Sans connexion dans l'éditeur, aucune
métadonnée n'est envoyée.

<a id="nulla-si-esegue-da-solo"></a>

### Rien ne s'exécute tout seul

Une requête générée ne s'exécute jamais toute seule. C'est vous qui
l'exécutez, après l'avoir lue. Dans les environnements protégés, l'exécution
demande de toute façon une confirmation.

Les raisons sont dans l'[ADR 0009](adr/0009-assistente-ai.md). Ce que le
fournisseur fait de ce qu'il reçoit dépend de sa propre politique de
confidentialité :
[PRIVACY.md](../PRIVACY.md).

<a id="provider-e-variabili-dambiente"></a>

### Fournisseurs et variables d'environnement

Dans **Préférences › Assistant IA**, le « Fournisseur » propose ces
préréglages :

| Préréglage | Adresse par défaut | Clé | Variable de la clé |
| --- | --- | --- | --- |
| Deer AI SQL | sur cet ordinateur (voir la section) | non | — |
| Anthropic | `https://api.anthropic.com/v1` | oui | `ANTHROPIC_API_KEY` |
| OpenAI | `https://api.openai.com/v1` | oui | `OPENAI_API_KEY` |
| Ollama | `http://localhost:11434/v1` | non | — |
| LM Studio | `http://localhost:1234/v1` | non | — |
| OpenRouter | `https://openrouter.ai/api/v1` | oui | `OPENROUTER_API_KEY` |
| Azure OpenAI | l'adresse du déploiement, plus « api-version » | oui | `AZURE_OPENAI_API_KEY` |
| Mistral | `https://api.mistral.ai/v1` | oui | `MISTRAL_API_KEY` |
| Groq | `https://api.groq.com/openai/v1` | oui | `GROQ_API_KEY` |
| Google Gemini (API native) | `https://generativelanguage.googleapis.com/v1beta` | oui | `GEMINI_API_KEY` |
| Compatible OpenAI | l'adresse que vous saisissez | facultative | — |

**Deer AI SQL** est le modèle de Deer Client, `deer-ai-sql-1` : il écrit,
corrige et explique le SQL pour PostgreSQL, SQLite, MySQL et MariaDB et tourne
sur cet ordinateur, donc les demandes et le schéma n'en sortent pas.
Choisissez-le et appuyez sur **Télécharger le modèle** : Deer Client montre ce
qu'il télécharge (le modèle, 3,4 Go, licence Apache 2.0, et le moteur
llama.cpp, licence MIT), vérifie chaque fichier avec son empreinte SHA-256 et
le démarre à la première demande, uniquement sur `127.0.0.1`. Il faut environ
4 Go de mémoire libre. Le moteur existe pour macOS sur Apple Silicon, Windows
et Linux (x64 et ARM64), pas pour les Mac Intel. Un `llama-server` déjà
installé s'utilise avec la variable `DEER_CLIENT_LLAMA_SERVER`. Pour l'utiliser, appuie sur **IA** à côté d'Exécuter dans l'éditeur SQL, la barre montre sur quelle **Base** elle répond, et tu la changes là ; puis écris la question (par exemple « combien de commandes par client ») et appuie sur Entrée : la requête entre dans l'éditeur et ne s'exécute pas toute seule. Deer Client choisit les tables ; avec **Avancé…** tu les choisis. **Corriger** vérifie la requête sous le curseur en demandant son plan, sans l'exécuter ; si la base la refuse, l'IA la corrige, Deer Client la vérifie à nouveau et la met à sa place (Annuler pour revenir). Écrire « corriger » dans la barre fait de même.

« Actualiser la liste » demande les modèles au service, s'il le permet.
« Lit les images » et « Utilisation d'outils » indiquent ce que sait faire
le modèle choisi. GitHub Copilot n'y figure pas : son accès passe par un
OAuth qui n'est pas le nôtre.

Le fournisseur et la clé peuvent venir de l'environnement, par exemple dans
une installation gérée : `DEER_AI_PROVIDER` (l'identifiant du préréglage :
`anthropic`, `openai`, `deer-ai`, `ollama`, `lmstudio`, `openrouter`, `azure-openai`,
`mistral`, `groq`, `gemini`, `openai-compatible`), `DEER_AI_MODEL`,
`DEER_AI_BASE_URL`, `DEER_AI_API_VERSION` et `DEER_AI_API_KEY`, ou bien la
variable du préréglage indiquée dans le tableau. Le fournisseur choisi dans
les préférences passe avant l'environnement ; une clé enregistrée dans le
magasin d'identifiants passe avant la variable.

<a id="il-pannello-ai"></a>

### Le panneau IA

**Éditeur SQL › Panneau IA** (Cmd+Alt+I, Ctrl+Alt+I) ouvre à droite des
éditeurs une conversation par connexion. « ⧉ » le déplace dans sa propre
fenêtre et le rattache.

- Faites glisser dans le panneau des tables et des vues depuis le
  navigateur : pour une table, c'est la structure qui est envoyée (noms,
  types, nullabilité, clés), jamais les lignes. Faites glisser un fichier
  texte (jusqu'à 1 Mo) pour le mettre dans le contexte. Chaque élément est
  une étiquette avec « × » pour le retirer.
- « Image… » joint une image au prochain message, si le modèle lit les
  images (jusqu'à 5 Mo).
- La réponse arrive par morceaux ; « Arrêter » l'interrompt et conserve le
  texte déjà reçu.
- Si aucune réponse n'arrive (une erreur, ou « Arrêter » avant tout texte), la
  question revient dans le champ, avec ses images, uniquement dans la
  conversation d'où elle est partie ; elle n'est pas renvoyée toute seule. Si
  le champ contient déjà autre chose, elle attend qu'il soit libre.
- Un bloc SQL de la réponse a « Insérer dans l'éditeur » et « Copier ». Il
  n'y a pas de « Exécuter » : la requête est insérée dans l'éditeur avec un
  commentaire, et c'est vous qui l'exécutez.
  Le commentaire indique le modèle qui a produit la réponse, même si vous
  en changez ensuite. Si le modèle est inconnu, son nom est omis.
- « Ce qui est envoyé » affiche le texte exact de la prochaine demande ; les
  lignes très longues ne sont coupées qu'à l'écran.
- « Invites enregistrées » place dans le champ une invite des préférences,
  avec `{selection}`, `{table}` et `{dialect}` renseignés. Il ne l'envoie
  pas.

Si le modèle utilise des outils et que l'utilisation des outils est cochée
dans **Préférences › Assistant IA**, le modèle peut demander la structure
d'une table, quelques lignes d'exemple (cinq au maximum) ou proposer une
requête. Chaque demande apparaît dans la conversation avec « Autoriser » et
« Refuser » : sans votre clic, rien n'est envoyé, et les lignes ne sont
envoyées qu'avec le clic sur cette demande. Une requête proposée n'est pas
exécutée.

Les conversations sont en mémoire. Avec « Enregistrer les conversations sur
cet ordinateur », elles sont enregistrées dans le dossier des données, dans
`ai-chats/`, sans les images ; si vous décochez la case, elles sont
supprimées.

<a id="---ai-nelleditor"></a>

### `-- @ai` dans l'éditeur

Écrivez une ligne `-- @ai liste les clients de Londres` et, avec le curseur
sur cette ligne, appuyez sur Cmd+Alt+K (Ctrl+Alt+K). La requête proposée
apparaît sous la ligne comme suggestion : Tab l'accepte, Échap la rejette.
Sont envoyés la demande, le dialecte et le contexte du panneau IA pour cette
connexion. Rien n'est exécuté.

<a id="query-nel-tempo"></a>

### Requêtes dans le temps

**Requêtes lentes › Dans le temps…** compare deux périodes pour trouver ce qui a changé.

Cochez «Prendre des instantanés de cette connexion» : Deer Client lit les compteurs à intervalles, seulement tant qu'il est ouvert et la connexion active, et les enregistre sur cet ordinateur sans les valeurs écrites dans les requêtes. Quand le serveur conserve un historique (SQL Server avec Query Store, Oracle avec AWR, sous licence), vous pouvez l'utiliser à la place.

Choisissez les périodes et appuyez sur «Comparer» : vous voyez les requêtes dégradées, nouvelles, au plan changé et plus exécutées. Le graphique signale les redémarrages et les périodes sans données. L'âge et l'espace maximaux se règlent en haut ; «Tout effacer» supprime les instantanés.

<a id="correggi-con-lai"></a>

### Corriger avec l'IA

Lorsqu'une instruction échoue, « Corriger avec l'IA » apparaît au-dessus de
l'éditeur. La fenêtre affiche ce qui est envoyé : l'instruction, le message
d'erreur et la structure des tables que l'instruction nomme. Après « Envoyer
», « Afficher dans l'éditeur » présente la correction comme une différence
sur l'instruction : Tab l'accepte, Échap la rejette. Si en revanche la
simulation ne démarre pas faute de réglages, par exemple sans modèle choisi,
« Paramètres… » prend sa place.

Pour les voir toutes ensemble, ouvrez **Requêtes lentes** et cliquez sur « Tout
analyser » : Deer Client lit le plan de chaque requête de la liste, sans
l'exécuter, pour les 100 plus coûteuses au maximum. En haut figurent les index
proposés, chacun une seule fois avec les requêtes qu'il aiderait ; en dessous,
les requêtes par temps total. Celles dont le plan ne peut pas être lu restent
dans la liste avec la raison. « Annuler » garde ce qui est déjà lu, « Exporter… »
enregistre tout dans un fichier Markdown. Sur Oracle, le plan est demandé dans le
schéma où la requête s'est exécutée ; PostgreSQL ne le dit pas, c'est donc le
schéma de la connexion qui vaut.

Choisissez un index et cliquez sur « Effet sur les requêtes… » pour savoir ce
qu'il ferait avant de le créer. Sur PostgreSQL avec l'extension `hypopg`, Deer
Client demande le plan de chaque requête avec et sans l'index : vous voyez le coût
avant et après, et combien de requêtes s'améliorent, se dégradent ou ne changent
pas. Décochez « Compter » pour celles que vous ne voulez pas dans le compte. Sur
les autres bases de données, Oracle compris, la liste montre les requêtes que
l'index peut aider et celles qui écrivent dans sa table, sans coût « après ». Cette comparaison ne crée pas l'index et n'exécute pas les requêtes. Le coût supplémentaire des écritures n'est pas compris.

*

**Administration → Analyser un groupe de requêtes…** réunit des requêtes issues de fichiers `.sql`, de vues et routines, des requêtes exécutées et des plans en mémoire, et les soumet à la même analyse. « Tailles estimées » montre l'espace de chaque index et ceux qu'il rendrait superflus ; avec une limite en Mo, les exclus sont aussi listés. « Mémoriser les plans » puis, après un changement de statistiques, de paramètres, de version ou de base, « Comparer aux plans mémorisés » listent les requêtes dont le plan a changé. Pour chaque index est aussi indiqué combien d'écritures du groupe devront le mettre à jour. Pour chaque ligne écrite, il estime aussi l'espace ajouté et les pages lues et écrites, d'après la largeur des colonnes et la profondeur de l'index, et montre la formule.

Dans la fenêtre de comparaison de deux périodes, quand le serveur garde l'historique des requêtes, l'onglet « Dégradées par métrique » compare la moyenne par exécution de la durée, du CPU, des lectures, écritures, de la mémoire ou de la métrique choisie parmi les requêtes les plus lourdes de la seconde période. Une métrique absente de la version est indiquée comme indisponible.

<a id="ottimizza-con-lai"></a>

### Optimiser avec l'IA

**Éditeur SQL › Optimiser avec l'IA…** demande à l'assistant pourquoi une requête est
lente et comment la rendre plus rapide. L'entrée figure aussi dans le menu du
clic droit, et le bouton dans la fenêtre des
[conseils](#consigli-per-una-query) ouverte depuis l'éditeur.

1. Placez le curseur sur l'instruction et choisissez l'entrée. Avec PostgreSQL
   et Oracle, Deer Client lit le plan estimé sans exécuter la requête ; avec
   les autres bases de données, la demande part sans plan et la fenêtre le dit.
2. Vérifiez le texte : il contient la requête, la structure des tables, le
   plan, les index et le nombre de lignes des tables. Il n'y a aucune ligne de
   données, mais les valeurs utilisées dans la requête, paramètres compris,
   figurent dans le plan.
3. Cliquez sur « Envoyer ». La réponse explique le problème et propose au plus
   trois modifications : requêtes réécrites ou index.
4. « Vérifier et comparer » demande à la base de données le plan de chaque
   proposition, sans l'exécuter, et les affiche à côté de la requête d'origine :
   coût estimé, différence et résultat. Les moins coûteuses sont en haut ; en
   bas se trouvent les plus coûteuses, celles qui renvoient d'autres colonnes et
   celles que la base de données refuse.
5. Choisissez une ligne. « Afficher dans l'éditeur » la présente comme une
   différence : Tab l'accepte, Échap la rejette. « Comparer les plans » met les
   deux plans côte à côte. « Corriger avec l'IA » renvoie une proposition
   refusée, avec son erreur, une seule fois. « Ouvrir toutes les propositions »,
   dans la fenêtre de la réponse, les place dans un nouvel éditeur, chacune avec
   sa raison.

Le coût est une estimation : un coût plus bas ne garantit pas une requête plus
rapide. Le plan ne prouve pas que le résultat est le même, vérifiez-le donc
avant d'utiliser une nouvelle version. Un index n'est pas créé : avec PostgreSQL
et `hypopg` son effet est essayé, ailleurs non. La vérification utilise une
connexion à part : elle ne touche pas la transaction ouverte et ne voit pas les
tables temporaires de l'éditeur.

Pour obtenir les temps réels, cliquez sur « Mesurer les temps… » : choisissez les
propositions, le nombre de tours et le temps maximal de chaque requête. **Ici les
requêtes s'exécutent**, donc une confirmation indique combien il y en a et sur
quelle connexion ; sur UAT et PROD elle avertit aussi de la charge. Les versions
s'exécutent une à la fois, à tour de rôle, et c'est le temps médian qui compte. À
côté figurent les lignes, la comparaison avec le résultat d'origine et, sur
Oracle si vous pouvez lire `V$MYSTAT`, le CPU et les lectures. L'ordre des lignes
ne compte que si la requête d'origine a un `ORDER BY`. Une proposition au
résultat différent est marquée comme non équivalente. « Annuler » arrête tout et
garde les mesures déjà prises. Seules des lectures s'exécutent : `SELECT … FOR
UPDATE` et les requêtes qui font avancer une séquence sont refusées, mais une
fonction qui écrit peut ne pas être reconnue.

Aucune proposition ne s'exécute d'elle-même. Deer AI SQL est entraîné sur
PostgreSQL, SQLite, MySQL et MariaDB : avec les autres dialectes, la fenêtre
vous avertit.

<a id="descrivi-con-lai"></a>

### Décrire avec l'IA

Dans le menu d'une table, d'une vue, d'une procédure ou d'une fonction du
navigateur, « Décrire avec l'IA » envoie le DDL et les références de
l'objet, sans lignes. Si la base de données a des commentaires,
« Enregistrer comme COMMENT… » propose l'instruction avec la première phrase
de la réponse ; vous la voyez et vous la confirmez comme toute modification.

<a id="server-mcp-per-gli-agenti"></a>

### Serveur MCP pour les agents

**Préférences › Serveur MCP** active un serveur [MCP](https://modelcontextprotocol.io)
sur `127.0.0.1`, désactivé tant que vous ne l'activez pas. Un agent comme Claude Code peut :

- lister les connexions (seulement les noms), les schémas, les tables et les vues ;
- lire la structure d'une table ou d'une vue ;
- exécuter une requête en lecture seule : uniquement `SELECT`, `WITH` et
  `EXPLAIN` (pas `EXPLAIN ANALYZE`) ; le reste est refusé avant d'arriver à
  la base de données, et la requête s'exécute sur la connexion des
  métadonnées, en lecture seule.

Chaque requête demande une confirmation dans Deer Client. « Toujours
autoriser pour cette connexion » évite la question, mais ne vaut jamais sur
les connexions UAT et PROD. Chaque demande est ajoutée à l'historique des
requêtes.

Le serveur exige un jeton, qui se trouve dans le magasin d'identifiants :
« Copier le jeton » le place dans le presse-papiers, « Nouveau jeton » le
change. Pour l'enregistrer dans Claude Code, avec Deer Client ouvert et le
serveur activé :

```sh
export DEER_MCP_TOKEN=...   # le jeton copié
claude mcp add --transport http deer-client http://127.0.0.1:7471/mcp \
  --header "Authorization: Bearer ${DEER_MCP_TOKEN}"
```

Ou bien avec le lanceur stdio, qui lit le port et le jeton tout seul (le
jeton depuis le magasin d'identifiants ou depuis `DEER_MCP_TOKEN`) :

```sh
claude mcp add deer-client -- /percorso/di/deer-client --mcp-stdio
```

Les raisons sont dans l'[ADR 0013](adr/0013-pannello-ai-provider-e-mcp.md).

<a id="9-plugin-esterni-e-aggiornamenti"></a>

## 9. Plug-ins externes et mises à jour

<a id="plugin-esterni"></a>

### Plug-ins externes

Un plug-in externe ajoute une ou plusieurs bases de données sans modifier
l'application. Un plug-in de confiance exécute du code avec les mêmes droits
que vous. C'est pourquoi Deer Client ne le charge que si :

1. c'est un fichier `.jar` ou `.zip` dans le dossier des plug-ins ;
2. il est signé en entier, par un seul signataire ;
3. vous faites confiance à l'empreinte de ce signataire ;
4. il déclare accepter cette version de Deer Client ;
5. vous ne l'avez pas désactivé.

Sinon, il apparaît comme bloqué, avec la raison, et son code ne s'exécute
pas. Pour en installer un :

1. Ouvrez **Outils › Plug-ins…**.
2. Appuyez sur « Ouvrir le dossier » et copiez-y le fichier.
3. Redémarrez Deer Client. Le plug-in est bloqué : « signataire non
   fiable ».
4. Comparez l'empreinte affichée avec celle publiée par l'auteur, par un
   canal différent de celui du fichier.
5. Sélectionnez le plug-in, appuyez sur « Faire confiance au signataire… »
   et confirmez.
6. Redémarrez Deer Client.

Depuis la même fenêtre : « Révoquer la confiance… » et « Activer ou
désactiver ». À savoir :
- les modifications prennent effet au prochain démarrage ;
- faire confiance à un signataire vaut pour tous ses plug-ins ;
- c'est l'empreinte qui compte, pas l'expiration du certificat;
- une connexion dont le plug-in est désactivé ou absent garde son pilote :
  « Modifier… » l'indique, et ne le change que si vous en choisissez un autre.

La façon d'écrire et de signer un plug-in est dans [PLUGINS.md](PLUGINS.md).

<a id="aggiornamenti"></a>

### Mises à jour

Une version construite avec une adresse et une clé publique lit les mises à jour dans un manifeste signé. Une version normale lit les releases publiques sur GitHub : elle vérifie le SHA-256 du paquet, pas une signature, et ne cherche seule que si tu actives la vérification automatique. Si l'application est installée par un gestionnaire de paquets reconnu (dépôt apt ou dnf, Homebrew, Scoop), la fenêtre indique seulement la commande et ne télécharge rien ; l'administrateur peut interdire la recherche avec `forbidUpdateCheck` dans la politique.

Pour mettre à jour (« Ignorer cette version » ne la repropose plus d’elle-même) :

1. Choisissez **Aide › Rechercher des mises à jour…**.
2. S'il y a une nouvelle version, lisez les notes de version.
3. Appuyez sur « Télécharger et vérifier », puis sur « Installer… », et
   confirmez.

Avec l'application installée, l'installateur vérifié s'ouvre : fermez Deer
Client avant de terminer. Avec l'application portable, la nouvelle version
est décompressée dans un nouveau dossier, et l'application en cours
d'utilisation reste telle quelle. Pour conserver les réglages, copiez le
dossier `deer-client-portable` dans le nouveau.

Rien ne s'installe tout seul. La vérification automatique a lieu au plus une
fois par jour, et se désactive dans **Préférences › Avancé**, à la ligne
« Mises à jour ». La façon dont le client vérifie une mise à jour est dans
[SECURITY.md](../SECURITY.md) et dans l'
[ADR 0010](adr/0010-aggiornamenti-firmati.md).

<a id="10-sicurezza-e-privacy"></a>

## 10. Sécurité et confidentialité

Vous trouvez ici ce qui est utile aux personnes qui utilisent le client. Le
détail est dans [SECURITY.md](../SECURITY.md) et [PRIVACY.md](../PRIVACY.md).

<a id="dove-stanno-i-segreti"></a>

### Où se trouvent les secrets

| Secret | Où |
| --- | --- |
| Mot de passe d'une connexion | Magasin d'identifiants du système, si vous cochez la case. Sinon, en mémoire. |
| Mot de passe ou phrase secrète SSH | Magasin d'identifiants du système, si vous le demandez. Sinon, demandé à chaque ouverture. |
| Clé d'API de l'assistant IA | Magasin d'identifiants du système. |

Aucun de ces secrets ne se retrouve dans les fichiers de configuration, les
journaux, les exports ou les messages d'erreur. Sans magasin d'identifiants
du système, les mots de passe restent en mémoire pendant la session. Il n'y
a pas de fichier chiffré de secours : voir l'
[ADR 0002](adr/0002-credenziali-nell-archivio-del-sistema.md).

<a id="che-cosa-si-scrive-su-disco"></a>

### Ce qui est écrit sur le disque

- les connexions, sans mots de passe ;
- l'historique des requêtes : texte SQL, durée, résultat ;
- la session, avec le texte des éditeurs et des notebooks ouverts et les noms
  des objets ouverts ;
- les préférences, les pilotes téléchargés et les journaux. Les journaux ne
  contiennent ni mots de passe ni le texte des résultats.

Attention :
- l'historique et la session contiennent le texte de vos requêtes. Si une
  requête contient une donnée confidentielle, cette donnée est sur le
  disque. L'historique se supprime avec « Effacer » ;
- un fichier exporté contient les données que vous exportez. Protégez-le
  comme les données.

Deer Client n'a pas de télémétrie et ne contacte aucun service qui lui soit
propre. Il se connecte seulement à ce que vous demandez : vos bases de
données, Maven Central pour un pilote que vous acceptez de télécharger, le fournisseur d'IA que vous configurez.

<a id="protezioni-contro-gli-errori"></a>

### Protections contre les erreurs

- `DROP`, `TRUNCATE`, et `DELETE` ou `UPDATE` sans `WHERE` demandent
  toujours une confirmation, et la question nomme la connexion, l'environnement et
  la base de données.
- Dans les environnements UAT et PROD, chaque modification demande une
  confirmation.
- Une connexion en lecture seule refuse les modifications.
- Chaque modification de la structure et chaque enregistrement des données
  affiche d'abord le SQL.
- Une requête générée par l'assistant ne s'exécute pas toute seule.

Ces protections réduisent les erreurs. Elles ne remplacent pas les droits de
la base de données : pour empêcher réellement une modification, utilisez un
utilisateur qui ne peut pas la faire.

<a id="pacchetti-non-firmati"></a>

### Paquets non signés

Les paquets n'ont pas pour l'instant la signature du système : Gatekeeper
sur macOS et SmartScreen sur Windows affichent un avertissement au premier
démarrage. Une personne qui télécharge un paquet à la main s'en remet à
HTTPS. Aucun audit externe n'a été réalisé. Pour signaler une vulnérabilité,
n'ouvrez pas une issue publique : suivez
[SECURITY.md](../SECURITY.md).

<a id="11-scorciatoie"></a>

## 11. Raccourcis

La liste, avec une recherche, est aussi dans **Aide › Raccourcis clavier**.
Sur macOS, « Alt » est la touche Option.

| Menu | Commande | macOS | Windows et Linux |
| --- | --- | --- | --- |
| Fichier | Nouvelle connexion… | Cmd+Maj+N | Ctrl+Maj+N |
| Fichier | Nouveau script SQL | Cmd+T | Ctrl+T |
| Fichier | Nouvelle console SQL | Cmd+Alt+T | Ctrl+Alt+T |
| Fichier | Ouvrir un fichier SQL… | Cmd+O | Ctrl+O |
| Fichier | Enregistrer | Cmd+S | Ctrl+S |
| Fichier | Enregistrer sous… | Cmd+Maj+S | Ctrl+Maj+S |
| Fichier | Tout enregistrer | Cmd+Alt+S | Ctrl+Alt+S |
| Fichier | Fermer l'onglet | Cmd+W | Ctrl+W |
| Fichier | Fermer tous les onglets | Cmd+Maj+W | Ctrl+Maj+W |
| Fichier | Rouvrir l'onglet fermé | Cmd+Maj+T | Ctrl+Maj+T |
| Fichier | Quitter | Cmd+Q | Alt+F4 |
| Édition | Annuler | Cmd+Z | Ctrl+Z |
| Édition | Rétablir | Cmd+Maj+Z | Ctrl+Y |
| Édition | Couper | Cmd+X | Ctrl+X |
| Édition | Copier | Cmd+C | Ctrl+C |
| Édition | Coller | Cmd+V | Ctrl+V |
| Édition | Tout sélectionner | Cmd+A | Ctrl+A |
| Édition | Rechercher | Cmd+F | Ctrl+F |
| Édition | Remplacer | Cmd+Alt+F | Ctrl+Alt+F |
| Édition | Formater le SQL | Cmd+Maj+F | Ctrl+Maj+F |
| Édition | Commenter/décommenter | Cmd+/ | Ctrl+/ |
| Édition | Compléter | Ctrl+Espace | Ctrl+Espace |
| Édition | Palette de commandes… | Cmd+Maj+P | Ctrl+Maj+P |
| Édition | Préférences… | Cmd+, | Ctrl+, |
| Édition | Rechercher le suivant | F3 | F3 |
| Édition | Rechercher le précédent | Maj+F3 | Maj+F3 |
| Édition | Commenter/décommenter le bloc | Cmd+Alt+/ | Ctrl+Alt+/ |
| Navigation | Onglet précédent | Cmd+Maj+[ | Ctrl+PgPréc |
| Navigation | Onglet suivant | Cmd+Maj+] | Ctrl+PgSuiv |
| Navigation | Précédent | Cmd+[ | Alt+Gauche |
| Navigation | Suivant | Cmd+] | Alt+Droite |
| Navigation | Rechercher dans la base… | Cmd+Maj+D | Ctrl+Maj+D |
| Navigation | Aller à la ligne… | Cmd+L | Ctrl+L |
| Éditeur SQL | Exécuter l'instruction courante | Cmd+Entrée | Ctrl+Entrée |
| Éditeur SQL | Exécuter le script | Cmd+Maj+Entrée | Ctrl+Maj+Entrée |
| Éditeur SQL | Plan d'exécution | Cmd+E | Ctrl+E |
| Éditeur SQL | Plan avec exécution (ANALYZE) | Cmd+Maj+E | Ctrl+Maj+E |
| Éditeur SQL | Assistant IA… | Cmd+Maj+I | Ctrl+Maj+I |
| Éditeur SQL › Exécuter | Exécuter dans un nouvel onglet | Cmd+Alt+Entrée | Ctrl+Alt+Entrée |
| Éditeur SQL › Exécuter | Exécuter le script dans des onglets séparés | Cmd+Alt+Maj+Entrée | Ctrl+Alt+Maj+Entrée |
| Éditeur SQL › Exécuter | Exécuter du curseur à la fin | Alt+Maj+Entrée | Alt+Maj+Entrée |
| Éditeur SQL › Exécuter | Compter les lignes de la requête | Cmd+Alt+Maj+C | Ctrl+Alt+Maj+C |
| Éditeur SQL › Affichage | Afficher/masquer les résultats | Cmd+Maj+R | Ctrl+Maj+R |
| Éditeur SQL › Affichage | Agrandir/restaurer les résultats | Cmd+Maj+M | Ctrl+Maj+M |
| Éditeur SQL › Affichage | Onglet de résultats suivant | Cmd+Alt+Droite | Ctrl+Alt+Droite |
| Éditeur SQL › Affichage | Structure du script | Cmd+Alt+O | Ctrl+Alt+O |
| Base de données | Historique des requêtes… | Cmd+Maj+H | Ctrl+Maj+H |
| Base de données | Journal des requêtes | Cmd+Maj+L | Ctrl+Maj+L |
| Base de données | Actualiser les données | F5 | F5 |
| Fenêtre | Panneau latéral | Cmd+B | Ctrl+B |
| Fenêtre | Plein écran | Ctrl+Cmd+F | F11 |
| Aide | Raccourcis clavier | Cmd+Maj+/ | Ctrl+Maj+/ |
| Aide | Manuel | F1 | F1 |
| Partout | Aller à l'objet… | Cmd+Maj+O | Ctrl+Maj+O |
| Partout | Onglet suivant | Ctrl+Tab | Ctrl+Tab |
| Partout | Onglet précédent | Ctrl+Maj+Tab | Ctrl+Maj+Tab |

Touches qui ne sont pas dans les menus :

| Où | Touche | Ce qu'elle fait |
| --- | --- | --- |
| Éditeur | Tab | Développe un modèle, ou indente. |
| Éditeur | Cmd+clic, Ctrl+clic | Ouvre la table sous la souris. |
| Éditeur | Cmd+Maj+U, Ctrl+Maj+U (Linux : Ctrl+Alt+U) | Majuscules. |
| Complétion | Haut, Bas, Entrée ou Tab, Échap | Choisit, insère, ferme. |
| Barre de recherche | Entrée, Maj+Entrée, Échap | Suivant, précédent, ferme. |
| Grille | Cmd+C, Ctrl+C | Copie les cellules sélectionnées. |
| Grille | Maj+Entrée | Ouvre ou ferme le panneau « Valeur ». |
| Grille modifiable | Cmd+V, Ctrl+V | Colle des lignes. |
| Navigateur | Double-clic | Ouvre la connexion, ou les données d'une table. |
| Navigateur | Échap | Annule la connexion en cours d'ouverture. |
| Panneau Scripts | Entrée, F2, Suppr | Ouvre, renomme, supprime. |

<a id="12-problemi-comuni"></a>

## 12. Problèmes courants

<a id="il-driver-di--non-è-disponibile"></a>

### « Le pilote … n'est pas disponible »

Le pilote n'est pas inclus et n'a pas été téléchargé : vous avez refusé le
téléchargement, ou le téléchargement a échoué. Vérifiez que l'ordinateur
peut joindre Maven Central. Ouvrez ensuite
**Outils › Gestionnaire de pilotes…**, sélectionnez le
pilote et appuyez sur « Télécharger à nouveau ». Un fichier qui ne
correspond pas à son empreinte est refusé : relancez le téléchargement.

<a id="duckdb-non-si-apre-su-un-mac-con-processore-intel"></a>

### DuckDB ne s'ouvre pas sur un Mac à processeur Intel

Le message est « Le pilote DuckDB … ne contient pas la bibliothèque native
pour ce système (macos_amd64) ». Le pilote que le client utilise n'a plus la
bibliothèque pour macOS sur Intel. Il n'y a pas de solution dans le client :
utilisez un Mac avec Apple silicon, Windows ou Linux.

<a id="la-password-è-sbagliata"></a>

### Le mot de passe est incorrect

L'ouverture échoue avec « Impossible de se connecter à « negozio » » et le
message de la base de données.

1. Clic droit sur la connexion, « Modifier… ».
2. Ressaisissez le mot de passe et appuyez sur « Tester la connexion ».
3. Confirmez : le nouveau mot de passe remplace celui qui était enregistré.

Si le client demande le mot de passe à chaque démarrage, c'est que la
connexion ne l'enregistre pas, ou que le magasin d'identifiants du système
est absent : voir
[Mots de passe](#password-e-archivio-del-sistema).

<a id="il-server-non-ha-risposto-entro--secondi"></a>

### « Le serveur n'a pas répondu dans un délai de … secondes »

Le serveur n'a pas répondu dans le délai de connexion. Vérifiez l'hôte, le
port et le réseau, ainsi que le tunnel SSH ou le proxy si vous les utilisez.
Si le serveur est simplement lent, augmentez le « Délai de connexion » :
voir
[ci-dessus](#tempo-dapertura-e-annullare-unapertura).

<a id="la-connessione--è-in-sola-lettura-listruzione-non-è-stata-eseguita"></a>

### « La connexion … est en lecture seule : l'instruction n'a pas été exécutée »

La case « Lecture seule » de la connexion est cochée et l'instruction
modifie quelque chose. Pour modifier réellement : « Modifier… », décochez la
case, confirmez et rouvrez la connexion.

<a id="il-risultato-non-si-modifica"></a>

### Le résultat n'est pas modifiable

La grille indique pourquoi : la connexion est en lecture seule ; le résultat
« ne provient pas d'une seule table » ; la table « ne possède pas de clé
primaire identifiant une ligne unique » ; ou bien des colonnes de clé sont
« absentes du résultat », et il faut les ajouter au `SELECT`. Vous pouvez aussi ouvrir la table depuis le
navigateur et modifier la page « Données ».

<a id="il-salvataggio-dice-che-una-modifica-ha-toccato--righe-invece-di-una"></a>

### L'enregistrement indique qu'une modification « a touché … lignes au lieu d'une »

Un `UPDATE` ou un `DELETE` de l'enregistrement n'a pas trouvé exactement une
ligne : en général, elle a été modifiée ou supprimée par quelqu'un d'autre.
Quand la base a des transactions, tout l'enregistrement est annulé. Relisez
les données avant de recommencer.

<a id="nessun-agente-ssh-in-esecuzione"></a>

### « Aucun agent SSH en cours d'exécution »

Vous avez choisi « Agent SSH », mais la variable `SSH_AUTH_SOCK` n'est pas
définie pour Deer Client. Démarrez l'agent et Deer Client depuis la même
session, ou bien choisissez « Clé privée ».

<a id="il-backup-non-parte-o-esce-con-un-codice-derrore"></a>

### La sauvegarde ne démarre pas, ou se termine avec un code d'erreur

« pg_dump est introuvable, ni dans le dossier choisi ni dans le PATH » :
l'outil n'est pas installé, ou il est ailleurs. Indiquez le « Dossier des
outils ».

« L'outil s'est terminé avec le code … » : l'outil a démarré puis a échoué.
Lisez sa sortie dans la fenêtre. Un cas fréquent avec PostgreSQL : un
`pg_dump` plus ancien que le serveur refuse de faire la sauvegarde.
Installez un `pg_dump` de la version du serveur, ou plus récent, et indiquez
son dossier.
