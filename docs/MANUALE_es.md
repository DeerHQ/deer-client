<a id="manuale-di-deer-client"></a>

# Manual de Deer Client

Esta guía es para quien usa Deer Client. Explica cómo se hace cada cosa, paso
a paso. Los nombres de menús, botones y campos son los de la interfaz en
español. Una ruta como **Herramientas › Copia de seguridad…**
es una opción de menú. Los atajos se indican primero para macOS y después
para Windows y Linux.

Los ejemplos usan la base de datos de prueba `negozio`, con las tablas
`clienti` y `ordini`: la crea [negozio.sql](negozio.sql).

<a id="indice"></a>

## Índice

1. [Primer inicio](#1-primo-avvio)
2. [Conexiones](#2-connessioni)
3. [Navegador y objetos](#3-navigator-e-oggetti)
4. [Editor SQL](#4-editor-sql)
5. [Resultados y datos](#5-risultati-e-dati)
6. [Transacciones](#6-transazioni)
7. [Herramientas](#7-strumenti)
8. [Asistente de IA](#8-assistente-ai)
9. [Complementos externos y actualizaciones](#9-plugin-esterni-e-aggiornamenti)
10. [Seguridad y privacidad](#10-sicurezza-e-privacy)
11. [Atajos](#11-scorciatoie)
12. [Problemas frecuentes](#12-problemi-comuni)

<a id="1-primo-avvio"></a>

## 1. Primer inicio

<a id="installare"></a>

### Instalar

Los paquetes incluyen el runtime de Java: no hace falta instalar nada más.
Los pasos para cada sistema están en [INSTALLATION.md](../INSTALLATION.md).
Hoy los paquetes no están firmados: en el primer inicio el sistema avisa, y
esa misma página explica cómo continuar. Las plataformas probadas de verdad
están en [PLATFORM-COMPATIBILITY.md](../PLATFORM-COMPATIBILITY.md).

<a id="lintroduzione"></a>

### La introducción

En el primer inicio, cuando todavía no hay ninguna conexión, se abre la
introducción: escenas animadas breves que muestran los comandos principales,
con los atajos en uso en este ordenador. Avanza sola: «Pausa» la detiene,
«Siguiente» y «Atrás» la recorren, «Saltar» o `Esc` la cierran. Si el sistema
pide menos animaciones, o con un lector de pantalla activo, las escenas están
quietas y se avanza a mano. Los datos que se ven son ficticios: no se toca
ninguna base de datos. Se vuelve a abrir desde **Ayuda › Introducción
animada**.

En **Preferencias** también se eligen la escala de la interfaz (del 100 al 200 %, sin reiniciar), el alto contraste sobre el tema claro u oscuro y la reducción del movimiento, que por defecto sigue al sistema. El zoom del editor y la cuadrícula va aparte.

<a id="la-finestra"></a>

### La ventana

![La ventana con el navegador, el editor y los resultados](assets/editor-light.png)

- **Los menús**: Archivo, Edición, Navegar, Editor SQL, Favoritas, Base de
  datos, Herramientas, Ventana, Ayuda. Las herramientas están en el menú
  **Herramientas**.
- **La barra de herramientas**: «Conexión», «Editor SQL», abrir, guardar,
  guardar todo, «Historial», transacciones pendientes, «Comandos», tema y
  preferencias.
- **El panel lateral**, con dos pestañas: «Bases de datos» (el navegador)
  y «Scripts».
- **Las pestañas del centro**: editores SQL, páginas de los objetos,
  diagramas. Se reordenan arrastrándolas. Si dos páginas de
  objetos tienen el mismo nombre, el título indica además la conexión o el
  esquema.
- **La barra de estado**: indica qué almacén de credenciales está en uso y,
  mientras se abre una conexión, muestra su nombre con «Cancelar».

El menú **Ventana** muestra u oculta «Panel lateral» (Cmd+B, Ctrl+B),
«Barra de herramientas» y «Barra de estado». «Restablecer disposición» lo
deja todo como estaba. Al cerrar, el cliente recuerda las pestañas abiertas,
su texto y la disposición.

Para encontrar un comando pulsa Cmd+Mayús+P (Ctrl+Mayús+P), o «Comandos»:
escribe una parte del nombre y pulsa Intro. **Ayuda › Atajos de teclado**
enumera los atajos; **Ayuda › Consejos** da algunas recomendaciones.

<a id="aiuto-in-linea-e-giri-guidati"></a>

### Ayuda en línea y visitas guiadas

Este manual está también dentro de la aplicación: **Ayuda › Manual** (F1).
No hace falta la red.

- A la izquierda está el índice. El campo «Buscar en el manual» encuentra
  las secciones que contienen todas las palabras escritas, sin fijarse en
  acentos ni mayúsculas; Intro abre el primer resultado.
- F1, o el botón «?» de un diálogo o de una ventana, abre la sección de lo
  que estás haciendo. En la ventana principal la sección depende del panel
  que tiene el foco: navegador, editor, resultados. El «?» de
  la barra de estado hace lo mismo.
- «Atrás» y «Adelante» recorren las secciones leídas; un enlace a otra
  página del proyecto se abre en el navegador web.
- El navegador, Scripts y el panel de IA tienen su propio
  «?» en la parte superior.
- En un bloque de código, «Copiar» pone el texto en el portapapeles. En la
  sección de una función que tiene visita guiada, «Iniciar la visita
  guiada», debajo del título, la pone en marcha. Si abriste la ayuda desde un
  cuadro de diálogo, la visita elegida empieza cuando lo cierras.
- El manual está en los seis idiomas de la interfaz. Una sección aún no
  traducida se lee en italiano, y la ayuda lo indica en la parte superior
  de la página.

**Ayuda › Visitas guiadas** muestra, sobre la interfaz real, las partes de
una función grande, paso a paso: la visita inicial, los paneles
personales, la comparación de datos y el generador de
consultas. Siguiente, Atrás, Saltar; Esc sale. La visita de los paneles y
la de la comparación abren su ventana sobre la conexión seleccionada.

<a id="tema-e-lingua"></a>

### Tema e idioma

- **Tema**: elige «Tema claro» o «Tema oscuro» en el menú **Ventana › Tema**, o
  pulsa el botón del tema en la barra de herramientas.
- **Idioma**: abre **Edición › Preferencias…** (Cmd+, o Ctrl+,). En la
  sección «General» elige «Idioma del sistema», «Italiano» o «English». El
  idioma cambia en el siguiente inicio.
- **Fuente**: en la sección «Editor» de las preferencias elige la fuente y
  el tamaño del editor y de la cuadrícula. Vacío o 0 es el valor del tema.

![Las preferencias](assets/preferences-light.png)

<a id="dove-stanno-i-dati"></a>

### Dónde están los datos

Deer Client mantiene tres carpetas: configuración, datos y registros. La
ruta depende del sistema: la tabla está en
[ARCHITECTURE.md](../ARCHITECTURE.md#dove-stanno-i-dati). La carpeta en uso
se ve en **Preferencias › Avanzado**, en la línea «Configuración», y en
**Ayuda › Acerca de Deer Client**. Las contraseñas no están ahí: consulta
[Contraseñas](#password-e-archivio-del-sistema).

<a id="modalità-portatile"></a>

### Modo portátil

En modo portátil, la configuración, el historial y los registros están en
una sola carpeta junto a la aplicación.

1. Descarga el zip portátil y extráelo.
2. Inicia la aplicación desde ahí: al lado está la carpeta
   `deer-client-portable`.

También se activa con la variable de entorno `DEER_CLIENT_HOME`, que indica
la carpeta que se usará. Las preferencias muestran entonces «modo portátil».

Si mueves o copias la carpeta, las conexiones a archivos de base de datos que
están dentro, como «Ejemplo — tienda», abren los de la carpeta nueva. Los
archivos elegidos fuera de la carpeta se quedan donde están.

Límite: las contraseñas se quedan en el almacén del sistema, no en la
carpeta. En otro equipo el cliente las vuelve a pedir.

<a id="2-connessioni"></a>

## 2. Conexiones

<a id="creare-una-connessione"></a>

### Crear una conexión

1. Elige **Archivo › Nueva conexión…** (Cmd+Mayús+N, Ctrl+Mayús+N), o el
   botón «Conexión».
2. En la pestaña «Principal» elige el tipo en el campo «Base de datos» y
   escribe un «Nombre», por ejemplo `negozio`.
3. Rellena los campos de la base de datos, que cambian según el tipo.
4. Escribe «Usuario» y «Contraseña».
5. Pulsa «Probar conexión»: aparece ✓ con la versión del servidor, o bien ✗
   con el error.
6. Confirma. La conexión aparece en el navegador: un doble clic la abre.
   La fila muestra la sigla del motor, el nombre, el entorno y el host o
   el archivo; si el panel es estrecho, el host se acorta con puntos
   suspensivos y el nombre queda entero.

| Base de datos | Campos |
| --- | --- |
| De archivo, como SQLite | «Archivo», que se elige con «Examinar…». Sin usuario ni contraseña. |
| PostgreSQL, MySQL, MariaDB, SQL Server | «Host», «Puerto», «Base de datos». |
| Oracle | «Host», «Puerto», «Nombre de servicio / SID». Marca «Usar SID en lugar del nombre de servicio» si indicas un SID. |
| JDBC genérico | La URL se escribe a mano: consulta [más abajo](#jdbc-generico). |

En «Avanzado» están «URL JDBC» y «Propiedades JDBC». Si la URL está vacía,
se construye a partir de los campos; sirve para los casos particulares, como
TNS y los wallets de Oracle. Las propiedades van una por línea,
`clave=valor`.

En el navegador, el botón derecho sobre una conexión ofrece «Editar…»,
«Duplicar…» y «Eliminar…». Eliminar quita también la contraseña guardada. La
base de datos no se toca.

Límite: una URL que contiene una contraseña se rechaza. La contraseña va en
su campo.

<a id="driver-scaricati-col-consenso"></a>

### Controladores descargados con tu consentimiento

Los controladores de SQLite, PostgreSQL y H2 están incluidos. Los de Oracle,
MySQL, MariaDB, SQL Server y DuckDB no: en la lista llevan la indicación
«controlador por descargar». La primera vez que pruebas o abres una conexión
de este tipo:

1. El cliente muestra las coordenadas en Maven Central, la licencia y el
   tamaño del controlador, y pregunta si lo descarga.
2. Si aceptas, lo descarga y lo verifica con SHA-256 antes de usarlo.
3. Si lo rechazas, la conexión no se abre.

Para gestionar los controladores abre
**Herramientas › Administrador de controladores…**, o
«Administrar controladores descargados…» en la pestaña «Driver» de la
conexión. La lista indica versión, licencia, estado y archivo. «Eliminar»
quita el archivo: las conexiones que lo usan lo descargarán de nuevo.
«Descargar de nuevo» lo vuelve a traer, con la misma petición de
consentimiento. El archivo anterior se conserva
hasta que la nueva copia se haya descargado y verificado: si la descarga
falla, el controlador sigue funcionando. Los controladores incluidos no aparecen aquí.

Límite: Oracle, MySQL, MariaDB y SQL Server todavía no se han probado contra
un servidor real. El estado de cada base de datos está en
[PLATFORM-COMPATIBILITY.md](../PLATFORM-COMPATIBILITY.md).

<a id="jdbc-generico"></a>

### JDBC genérico

Para una base de datos que Deer Client no conoce puedes usar su controlador
JDBC.

1. En el campo «Base de datos» elige «JDBC genérico».
2. En la pestaña «Driver» pulsa «Añadir JAR» y elige los archivos del
   controlador.
3. Escribe la «Clase del controlador», por ejemplo
   `com.example.jdbc.Driver`.
4. En la pestaña «Principal» abre «Avanzado» y escribe la «URL JDBC».

Hacen falta los tres: al menos un JAR, la clase y la URL. Un controlador
añadido así ejecuta código en tu equipo: usa solo archivos en los que
confíes.

<a id="ambienti-dev-test-uat-prod"></a>

### Entornos: DEV, TEST, UAT, PROD

Cada conexión tiene un «Entorno», con un color. Lo ves en el punto de la
conexión en el navegador y en la etiqueta de la barra del editor.

| Entorno | Protegido | Qué cambia |
| --- | --- | --- |
| DEV, TEST | no | Nada. |
| UAT, PROD | sí | Cada sentencia que modifica pide confirmación. |

En los entornos protegidos la confirmación vale en cualquier sitio donde se
modifique: editor, guardado de una cuadrícula, importación, copia de tablas.

En todos los entornos, también en DEV, piden confirmación las sentencias que
pueden borrar: `DROP`, `TRUNCATE`, `ALTER … DROP`, y `DELETE` o `UPDATE` sin
`WHERE`.

Antes de un `UPDATE`, un `DELETE` o un `MERGE` el editor pregunta al plan de la
base de datos cuántas filas afectará, sin ejecutar la sentencia. Si son más de
**Preferencias › Ejecución › Avisar por encima de filas afectadas** (10.000 si
no lo cambias; 0 desactiva el aviso), pide confirmación con la estimación. La
estimación la dan PostgreSQL, MySQL, MariaDB y SQL Server; si no llega en 2
segundos, el editor pide confirmación igualmente.

<a id="sola-lettura"></a>

### Solo lectura

Marca «Solo lectura» en la pestaña «Principal». El cliente rechaza cualquier
sentencia que modifique, antes de enviarla a la base de datos. Además:
- las ventanas que crean, renombran o eliminan objetos muestran el SQL pero
  no lo ejecutan: puedes abrirlo en el editor;
- los resultados no se pueden modificar;
- el plan con `ANALYZE` de una sentencia que modifica se rechaza.

<a id="solo-lettura-per-tutte-le-connessioni"></a>

### «Solo lectura» para todas las conexiones

Cuando muestras la pantalla o estás aprendiendo, activa **Solo lectura**
con el candado de la barra de estado, o desde **Base de datos › Solo lectura**, o
desde la paleta de comandos. Vale para todas las conexiones a la vez,
también las ya abiertas, y sigue activado en el siguiente inicio hasta que
lo desactivas. El botón activado tiene el color ámbar de UAT.

Con el interruptor activado ninguna acción que escribe llega a una base de
datos:
- las sentencias del editor que modifican (también `SELECT … INTO` y
  `EXPLAIN ANALYZE` de un cambio), los scripts desde un archivo y la prueba
  sin guardar; por prudencia, también lo que el cliente no reconoce como
  lectura, como `SET` o un bloque procedimental;
- la modificación de las celdas, la adición y la eliminación de filas y el
  guardado de la cuadrícula;
- crear, modificar, renombrar y eliminar objetos, el diseñador de tablas y
  el guardado del código fuente de vistas y procedimientos;
- importación, copia de tablas, transferencia de datos, tablas pegadas,
  datos de prueba, copias en la base de datos federada y restauración;
- las acciones de administración y la interrupción o el cierre de una
  sesión del servidor;
- las tareas programadas y la línea de comandos, que leen el mismo
  interruptor de la carpeta de configuración.

Las lecturas continúan: consultas, exportaciones, planes sin `ANALYZE`, el
asistente de IA (sus herramientas solo leen) y el servidor MCP, que de
todos modos solo acepta lecturas. Cada acción detenida muestra un aviso que
indica qué no se ha ejecutado, por qué, y dónde se desactiva el
interruptor; el aviso queda en el centro de notificaciones. Commit y
rollback siguen siendo posibles, para que los cambios hechos antes de
activarlo no queden pendientes.

**Con el modo presentación.** Si **Base de datos › Solo lectura junto con el
modo presentación** está marcada (lo está al principio), activar la
presentación activa también «Solo lectura»; desactivarla lo vuelve a
desactivar, a menos que lo hubieras activado tú.

El control está en el cliente: una función con efectos llamada desde una
`SELECT` no se reconoce por el texto. Para una garantía también en el
servidor usa el solo lectura de la conexión o un usuario sin permisos de
escritura.

<a id="password-e-archivio-del-sistema"></a>

### Contraseñas y almacén del sistema

Las contraseñas nunca se escriben en claro en el disco. Están en el almacén
de credenciales del sistema: Llavero en macOS, Secret Service en Linux,
Administrador de credenciales en Windows.

Para guardar la contraseña escríbela en la pestaña «Principal» y marca
«Guardar la contraseña en el almacén de credenciales del sistema». Sin la
marca, el cliente la pide en la primera apertura y la mantiene en memoria
hasta que se cierra.

Límite: en Linux hace falta `secret-tool`. Sin él, las contraseñas quedan
solo en memoria y el cliente las pide en cada inicio
([INSTALLATION.md](../INSTALLATION.md)).

<a id="accesso-con-lidentità-aziendale"></a>

### Acceso con la identidad de la empresa

En la pestaña «Acceso» de la conexión elige cómo entrar. PostgreSQL, SQL Server, Snowflake y Trino admiten también un token; los demás motores solo usuario y contraseña. Ningún tipo con token se ha probado todavía con un servicio de identidad real: no se considera admitido.

- «Identidad de la empresa en el navegador»: se abre el navegador del sistema, que gestiona también el segundo factor. La aplicación no ve la contraseña.
- «Identidad de la máquina»: el token llega del servicio de metadatos de la máquina, sin secretos.
- En una máquina de AWS, «Identidad de la máquina» con la dirección `http://169.254.169.254/latest/meta-data/iam/security-credentials/` y la región como ámbito firma el token de la base gestionada (PostgreSQL, MySQL). No se ha probado en un servicio real.
- «Servicio de aplicación»: ID de la aplicación y secreto, guardado en el almacén del sistema.
- Un servicio de aplicación puede usar un certificado en lugar del secreto («Certificado…»: clave RSA sin cifrar y certificado en PEM, guardados en el almacén de credenciales). El token también lo aceptan MySQL, Oracle y ClickHouse, con conexión cifrada, y se pasa a las herramientas nativas de copia. Ningún tipo de acceso se declara aún compatible: falta la prueba en un servidor.

El token se renueva cuando hace falta una conexión nueva; una consulta en curso no se interrumpe. La cuenta en uso aparece en la barra de estado. «Cambiar de usuario» y «Salir» cierran antes las conexiones abiertas. En la línea de órdenes, un acceso que requiere el navegador termina enseguida con un error.

<a id="tunnel-ssh-proxy-e-ssl"></a>

### Túnel SSH, proxy y SSL

![La pestaña SSH de la conexión](assets/connection-ssh-light.png)

Para un túnel SSH:

1. En la pestaña «SSH» marca «Conectar mediante un túnel SSH».
2. Escribe «Host», «Puerto» y «Usuario» del servidor SSH.
3. Elige la «Autenticación»: «Contraseña», «Clave privada» (con el archivo
   y, si hace falta, la «Frase de contraseña de la clave») o «Agente SSH».
4. Para no volver a escribir el secreto marca «Guardar el secreto SSH en el
   llavero del sistema». Si no, el cliente lo pide en cada apertura.

Conviene saber:
- el host y el puerto de la pestaña «Principal» son los que ve el servidor
  SSH;
- la huella del servidor SSH se acepta la primera vez y se comprueba en las
  siguientes;
- el agente SSH requiere la variable `SSH_AUTH_SOCK`;
- una base de datos de archivo no pasa por un túnel SSH ni por un proxy.

Para un proxy abre la pestaña «Proxy» y marca «Conectar mediante un proxy».
En «Proxy» elige «SOCKS 5» o «HTTP CONNECT», y escribe la dirección y el
«Puerto». «Usuario» y «Contraseña» solo hacen falta si el proxy los pide.
Para no volver a escribir la contraseña marca «Guardar la contraseña del
proxy en el llavero del sistema». Con el túnel SSH, el proxy sirve para
llegar al primer servidor SSH: el primero de los «Hosts de salto», si los hay, o si no
el servidor del túnel.

Para usar el mismo túnel y el mismo proxy en varias conexiones, pulsa
«Administrar…» en la pestaña «SSH», crea un perfil y elígelo en «Perfil de
red»: sustituye el SSH y el proxy de la conexión.

Para SSL abre la pestaña «SSL», elige el «Modo» y, si hacen falta,
«Certificado de la CA», «Certificado de cliente» y «Clave de cliente».
Límite: los ajustes se convierten en propiedades del controlador, y cada
base de datos acepta los archivos en sus propios formatos. Para MySQL y SQL
Server, los certificados y las claves van en un keystore.

La pestaña «Inicio» tiene las demás opciones: «Consultas de inicio»,
catálogo y esquema predeterminados, «Keep-alive», «Reconectar
automáticamente si se pierde la conexión».

<a id="durata-massima-delle-istruzioni"></a>

### Duración máxima de las instrucciones

Una instrucción que tarda demasiado puede detenerse sola. El límite, en segundos,
se elige:
- por entorno, **Preferencias › Avanzado**, «Duración máxima de las
  instrucciones (segundos)». 0 para ningún límite;
- para una sola conexión, pestaña «Inicio», «Duración máxima de las
  instrucciones». 0 usa el valor del entorno, -1 quita el límite.

El tiempo se cuenta hasta la primera página de filas. Al agotarse, el mensaje dice
si la transacción sigue abierta, y el editor pregunta si ejecutar de nuevo la
instrucción sin límite, solo esa vez. COMMIT y ROLLBACK no se detienen nunca. Las
importaciones y exportaciones no tienen este límite. Si el administrador impone
uno, no se puede superar.

<a id="tempo-dapertura-e-annullare-unapertura"></a>

### Tiempo de espera de conexión y cancelar una apertura

El cliente espera la respuesta del servidor durante un tiempo máximo:
normalmente 20 segundos. Para cambiarlo:
- para todas las conexiones, **Preferencias › Avanzado**, «Tiempo de espera
  de conexión (segundos)»;
- para una sola, pestaña «Inicio», «Tiempo de espera de conexión». 0 usa el
  valor de las preferencias.

Para cancelar una apertura en curso:
- pulsa «Cancelar» en la barra de estado;
- o selecciona la conexión en el navegador y pulsa Esc;
- o botón derecho sobre la conexión, «Cancelar conexión».

Cancelar cierra también lo que había quedado a medio abrir, como el túnel
SSH. La conexión queda lista para volver a intentarlo.

Si en el servidor se está ejecutando una consulta de inicio, el cliente pide
primero que se cancele, y la espera como máximo 5 segundos. Lo mismo ocurre
cuando se agota el tiempo de apertura, también cuando la conexión se vuelve a
abrir sola o abre otra para los metadatos. Las consultas de inicio que solo
cambian filas (`INSERT`, `UPDATE`, `DELETE`, `MERGE`, una por línea) van en
una transacción, confirmada solo si la apertura funciona: vale para
PostgreSQL, CockroachDB, MySQL, MariaDB, SQL Server, Oracle, SQLite, H2 y
DuckDB, no para una conexión de solo lectura. Antes de ellas puede haber
instrucciones como `SET`. Con otras instrucciones en la lista, o si el servidor
no admite esos cambios en una transacción, cada una se ejecuta tal como está
escrita. Cuando el cliente no puede saber si los datos han cambiado, lo dice:
**revisa la base de datos antes de volver a intentarlo**. En ese caso la
apertura sigue en la barra de estado hasta que la consulta se detiene, y el
keep-alive no vuelve a abrir la conexión por sí solo: lo hace la instrucción
que ejecutes después del aviso.

<a id="una-connessione-per-editor"></a>

### Una conexión por editor

Normalmente los editores de una conexión comparten la misma sesión, y por
tanto la misma transacción. El navegador usa una conexión propia: no espera
a una consulta larga.

Para dar a cada editor su conexión, con su transacción:
- para una conexión, pestaña «Inicio», «Conexiones de los editores», «Una
  por editor, con su propia transacción»;
- para todas las que no eligen por sí mismas, **Preferencias › Avanzado**,
  «Una conexión por editor SQL».

Conviene saber:
- cada editor cuesta una conexión más en el servidor, y un túnel más;
- dos editores pueden bloquearse entre sí, como dos clientes distintos;
- cerrar la pestaña cierra su conexión; si tiene cambios sin confirmar, el
  cliente pregunta qué hacer con ellos.

Las razones están en el [ADR 0007](adr/0007-una-connessione-per-profilo.md).

<a id="cartelle-importazione-ed-esportazione"></a>

### Carpetas, importación y exportación

La **Tabla de conexiones** (junto a importar y exportar) las ordena y filtra, muestra duplicadas y nunca usadas, cambia entorno, carpeta y solo lectura a muchas a la vez con vista previa y deshacer, y las prueba de cuatro en cuatro sin pedir contraseñas ni reintentar. Desde la tabla se cambian en bloque también servidor, puerto, base de datos, usuario y auto-commit, se eliminan los perfiles elegidos (con confirmación), se ven la versión y el resultado de la última prueba y se eligen las conexiones que abrir al iniciar: las que pedirían contraseña o usan túneles y comandos esperan a que las abras.

También puedes traer plantillas de archivos `.snippet` y conexiones de `connections.json` (Oracle) y `.regsrvr` (SQL Server), siempre sin contraseñas; la ventana de atajos tiene «Esquemas preparados», que muestra los conflictos antes de aplicar y permite volver atrás mientras la aplicación siga abierta. «Herramientas → Trae tus costumbres…», propuesto también en el primer arranque, reúne los pasos: conexiones, plantillas, consultas favoritas (un archivo `.sql` por favorita) y atajos; antes de importar se elige elemento por elemento, lo existente solo se sustituye si se marca y el informe enumera lo omitido.

Escribe un nombre en el campo «Carpeta» de la conexión: el navegador agrupa
las conexiones por carpeta. El botón derecho sobre una carpeta ofrece
«Nueva conexión en esta carpeta…».

- **Archivo › Conexiones › Exportar conexiones…** escribe un archivo JSON, sin
  contraseñas.
- **Archivo › Conexiones › Importar conexiones…** lo lee. Nunca sobrescribe: una conexión
  que ya existe llega como copia. Las contraseñas las pide la primera
  conexión.

<a id="lo-stesso-profilo-su-più-computer"></a>

### El mismo perfil en varios equipos

**Archivo › Perfil y sincronización…** lleva de un equipo a otro
conexiones, preferencias, atajos, barra de herramientas, fragmentos,
consultas favoritas, paneles, espacios de trabajo y claves virtuales. Las
contraseñas no: se quedan en el almacén del sistema de cada equipo. Se
quedan también en cada equipo el tamaño de la ventana, los archivos
recientes y las rutas locales.

- **Exportar** escribe un archivo. Con «Cifrar con una frase de paso» el
  archivo solo se abre con esa frase de paso (al menos 8 caracteres): si
  la olvidas, ya no se puede leer.
- **Importar** lee un archivo y muestra, por categoría, cuántos elementos
  son nuevos, cambiados o iguales, y la lista de lo que cambia. Elige las
  categorías y pulsa «Importar». Nunca quita nada. Una conexión con
  comandos, URL escrita a mano, consultas de inicio o propiedades del
  controlador llega sin esos campos, a menos que marques «Conservar
  también esos campos». Al final la ventana enumera las conexiones que
  pedirán la contraseña.
- **Carpeta sincronizada**: elige una carpeta que Git, Syncthing o una
  carpeta de red mantienen alineada entre tus equipos, da un nombre a
  este equipo y pulsa «Guardar y sincronizar». Cada equipo escribe solo
  su archivo (`deer-client-<id>.json`) y lee los de los demás. Lo que ha
  cambiado en otro sitio llega; si un elemento ha cambiado en los dos
  lados gana el cambio más reciente y la otra versión queda en la lista
  de conflictos, con «Conservar la versión de aquí» y «Tomar la otra
  versión». Un elemento quitado en otro equipo aquí no desaparece:
  aparece en la lista y lo quitas tú. Con «Cifrar los archivos de la
  carpeta» la frase de paso se queda en el almacén del sistema; con
  «Sincronizar al iniciar y cada 5 minutos» lo hace solo y avisa de los
  conflictos nuevos. El idioma y el tema tomados de otro equipo valen
  desde el siguiente inicio.

Las decisiones están en el [ADR 0021](adr/0021-profilo-e-cartella-sincronizzata.md).

<a id="mongodb-e-redis"></a>

### MongoDB y Redis

**Archivo › Conexiones › Nueva conexión NoSQL…** crea una conexión a MongoDB o a
Redis. Se rellenan servidor, puerto, base de datos (para Redis el número,
normalmente 0), usuario y contraseña, o bien una dirección `mongodb://`,
`mongodb+srv://`, `redis://` o `rediss://` **sin contraseña**: la
contraseña va en su campo y acaba en el almacén del sistema. Las
propiedades del controlador (por ejemplo `authSource=admin`) se escriben
una por línea; una propiedad que se llama como un secreto se rechaza.
«Cifrado» elige el TLS: sin verificación, con el certificado verificado
por una CA (archivo PEM) o también con el nombre del servidor; el
certificado y la clave del cliente son archivos PEM, la clave en PKCS#8
sin contraseña.
El puerto propuesto es el del motor elegido (27017 para MongoDB, 6379 para
Redis): cambia con el motor si no lo ha escrito usted.

La conexión aparece en el navegador con las demás; el doble clic abre el
espacio de trabajo.

- **MongoDB:** a la izquierda, bases de datos y colecciones con el número
  de documentos. La página Documentos muestra la cuadrícula (un campo de
  primer nivel por columna, los documentos anidados como JSON) y el árbol
  del documento elegido; arriba están el filtro, la proyección, el orden y
  el límite (100 de serie; los comandos del editor sin límite se detienen
  en 1000 documentos). La página Comandos ejecuta `db.<collezione>.find(…)`,
  `aggregate([…])`, `countDocuments(…)`, las escrituras y los índices. La
  página Índices los enumera, los crea y los quita (no `_id_`). Importar y
  exportar leen y escriben JSON: un array, o bien un documento por línea
  (`.jsonl`, `.ndjson`). Si la cuadrícula se ha detenido en el límite, la
  exportación pregunta si escribir todos los documentos del filtro o solo los
  del límite.
- **Redis:** el patrón de las claves (`utente:*`) se busca con `SCAN`, por
  páginas de unas 500 claves; «Continuar» pide las demás, y arriba se
  indica cuántas hay en la base de datos. Una clave se abre en el editor de
  su tipo (cadena, hash, lista, conjunto, conjunto ordenado, flujo), con
  la caducidad, el cambio de nombre (nunca sobrescribe) y el borrado. La
  Consola ejecuta un comando cada vez; los comandos que bloquean o cambian
  la conexión (`SUBSCRIBE`, `MULTI`, `AUTH`…) no se ejecutan desde aquí.

Cada escritura se muestra antes con el comando que se ejecutará y se
confirma. `FLUSHALL`, `FLUSHDB`, `CONFIG`, `SHUTDOWN` y similares piden una
segunda confirmación en la que se vuelve a escribir el nombre del comando.
Con el solo lectura del perfil o de la política las escrituras no se
ejecutan.

Límites de hoy: el túnel SSH y el proxy no valen para estas conexiones;
los complementos externos firmados no pueden añadir motores no SQL; con
Redis sin usuario la contraseña hay que guardarla en el perfil (no se
pide); `SET` conserva la caducidad con `KEEPTTL`, que exige Redis 6 o
posterior.

Las funciones SQL (editor, comparaciones, exportación y copia, paneles,
herramientas, asistente, línea de comandos) no enumeran estas conexiones.
Si la conexión en uso, en el navegador o en la pestaña que está delante, es
NoSQL y eliges una función SQL en el menú, un mensaje explica que la función solo vale para
las bases de datos SQL.

<a id="3-navigator-e-oggetti"></a>

## 3. Navegador y objetos

<a id="sfogliare-e-filtrare"></a>

### Explorar y filtrar

1. Abre la pestaña «Bases de datos» y haz doble clic en una conexión.
2. Abre los esquemas y después las carpetas: «Tablas», «Vistas»,
   «Procedimientos y funciones» y, donde la base de datos las tiene, «Vistas
   materializadas», «Secuencias», «Triggers», «Sinónimos», «Paquetes».
3. Bajo una tabla encuentras «Columnas», «Clave primaria», «Claves externas»
   e «Índices».

El contenido se lee cuando abres un nodo; «Actualizar» lo vuelve a leer. Un
doble clic en una tabla o una vista abre sus datos. Para ver los objetos del
sistema marca **Ventana › Mostrar objetos del sistema**. F5 también vuelve a
leer el nodo elegido en el navegador.

Lo que se ha leído queda en memoria, compartido por el navegador, el
autocompletado y la búsqueda, y se vuelve a leer de la base de datos a los
10 minutos: así se ven también los cambios hechos por otros clientes. Para
cambiar el tiempo elige **Preferencias › Avanzado**, «Metadatos en memoria
(minutos)», de 0 a 1440; 0 quiere decir que no caducan nunca por sí solos.
La elección vale enseguida, también para lo que ya está en memoria.
«Actualizar» y el DDL ejecutado desde Deer Client vuelven a leer de todos
modos.

Hay dos filtros:
- el campo «Filtrar conexiones», arriba, reduce la lista por nombre de la
  conexión o de la carpeta;
- «Filtrar esquemas y tablas…», desde el botón derecho sobre la conexión,
  oculta esquemas y tablas. Rellena «Incluir esquemas», «Excluir esquemas»,
  «Incluir tablas», «Excluir tablas».

En los patrones, `*` vale por cualquier texto y `?` por un carácter. Varios
patrones se separan con comas, por ejemplo `vendite*, hr`. No se distingue
entre mayúsculas y minúsculas. «Incluir» vacío lo muestra todo; «Excluir»
gana siempre. Una conexión filtrada lleva la etiqueta «filtro».

Otras ayudas: «Añadir a marcadores» pone un objeto en la parte superior del
navegador; el botón «Enlazar con el editor» muestra en el árbol el objeto
de la pestaña activa.

Con varias tablas seleccionadas (Cmd+clic, Ctrl+clic), «Generar SQL › SELECT con
JOIN» las une siguiendo las claves externas. Dos claves de la misma tabla hacia
la misma tabla son dos papeles: la tabla de destino aparece dos veces, con dos
alias. Las demás claves no usadas y los grupos de tablas sin relación entre sí
(`CROSS JOIN`) se indican con un comentario.

Cuando el servidor tiene varias bases de datos con sus esquemas, bajo la conexión aparecen las bases de datos, y los objetos de cada una se leen solo al abrirla. Una base de datos que no se puede abrir sigue en la lista con el motivo: sin conexión, en restauración, no disponible, sin permiso de acceso. Las del sistema se ven con **Ventana › Mostrar objetos del sistema**. En «Filtrar esquemas y tablas…» eliges qué bases de datos mostrar, o solo la del perfil. Donde el servidor no permite cambiar de base de datos sin reconectar, como en algunos servicios gestionados, la aplicación abre una conexión por base de datos: con una transacción abierta no pasa a otra, y lo indica.

Cada pestaña del editor muestra su base de datos en una lista: tu elección, o un `USE` correcto, vale solo para esa pestaña. Con una transacción abierta el cambio pide confirmación y no la cierra. El autocompletado, la descripción al pasar el ratón y la apertura siguen la base de datos de la pestaña y los nombres de tres partes. Para un objeto de otra base de datos el árbol no ofrece crear, cambiar la estructura, renombrar ni eliminar, y el código fuente no se puede modificar.

<a id="le-pagine-di-un-oggetto"></a>

### Las páginas de un objeto

Botón derecho sobre un objeto y después «Abrir», «Abrir datos» o «Mostrar
DDL». Se abre una pestaña con las páginas en la parte inferior. Para una
tabla:

| Página | Qué muestra |
| --- | --- |
| «Propiedades» | Columnas, tipos, valores por defecto, comentarios. |
| «Claves», «Índices» | Clave primaria, claves externas, índices. |
| «Referencias» | Las tablas que apuntan a esta. |
| «Triggers» | Los triggers de la tabla. |
| «Dependencias» | Qué usa y qué la usa. |
| «Privilegios» | Los permisos que describe el controlador. |
| «Estadísticas» | Filas y espacio ocupado. |
| «Diagrama» | La tabla y sus vecinas. |
| «DDL» | La sentencia que la crea, con «Copiar» y «Abrir en el editor SQL». |
| «Datos» | Las filas: consulta [Resultados y datos](#5-risultati-e-dati). |

![La página Referencias de la tabla clienti](assets/references-light.png)

Una vista tiene «Propiedades», «Dependencias», «Privilegios»,
«Estadísticas», «Código fuente» y «Datos». Los procedimientos y las
funciones tienen «Código fuente» y «Dependencias». El código fuente se puede
modificar: cambia el texto, pulsa «Guardar», lee la vista previa y pulsa
«Ejecutar».

**Errores de compilación.** Oracle guarda un procedimiento, un paquete, un trigger o
una vista aunque tenga errores. En ese caso la página «Código fuente» dice que el
objeto no es válido y muestra los errores bajo el texto: un clic lleva a la línea.

En Oracle el navegador marca los objetos no válidos. «Objetos no válidos…» en el esquema los muestra con el motivo y los recompila en orden de dependencias, enseñando antes el SQL; tras un DDL un aviso indica qué se ha roto. En la salida del editor, un clic en un error de compilación lleva a la línea.

En el código de procedimientos, funciones, triggers y paquetes, a la izquierda está la estructura.

- El árbol lista rutinas, variables, cursores y bloques; se busca por nombre y un clic o Intro lleva a la línea.
- F12 o Ctrl/Cmd+clic va a la declaración, el ratón quieto sobre un nombre la describe, Ctrl+Espacio completa los nombres del código y bajo el texto aparece la firma de la llamada que escribes.
- Con Oracle la especificación y el cuerpo de un paquete están en dos pestañas: F4 pasa de una a otra y «Guardar» afecta a la abierta. «Compilar…» elige optimización, depuración, avisos, PL/Scope y compilación nativa.
- Si el objeto ha cambiado en el servidor, antes de guardar se comparan los dos textos. Desde el menú «Crear» del navegador se parte de un modelo o de un objeto existente, con vista previa del código. Con la conexión abierta, el autocompletado, la firma y la descripción conocen también las rutinas, los miembros de paquetes, los sinónimos y los tipos del servidor (tras `EXEC` aparecen los parámetros), y el ratón sobre una columna indica su tipo y tabla. En la ventana «Nuevo…», «Guardar como plantilla» usa tu código en lugar de la plantilla original.
- Con Oracle, «Modificar el código» renombra variables, parámetros, cursores y rutinas internas en su bloque, extrae la selección a un procedimiento o función local, quita las variables sin usar y añade o quita trazas. Cada cambio se ve antes y solo modifica el texto: para escribirlo usa «Guardar».

En Oracle, el espacio de las tablas de otro esquema requiere poder leer
`DBA_SEGMENTS`.

En PostgreSQL con la extensión pldebugger, «Depurar» en la página «Código fuente» ejecuta paso a paso una función o un procedimiento PL/pgSQL. F9 o un clic en el margen pone un punto de interrupción, F5 inicia y continúa, F10 pasa por encima, F11 entra, Mayús+F11 sale, Mayús+F5 detiene. Al final la transacción se anula, salvo que elijas otra cosa. Si falta un componente o un permiso, aparece la orden para quien administra el servidor. En PROD la depuración está apagada, salvo que la política la permita. No hay puntos condicionales. El formulario «Ejecutar…» también tiene «Depurar», que parte de los valores escritos en él.

Durante una parada, el puntero sobre un nombre, o F2 en el cursor, muestra su valor; los registros y las matrices se abren campo a campo y los valores cambiados desde la última parada aparecen resaltados y marcados con un punto. F8 añade el nombre del cursor a las expresiones observadas, que siguen ahí al volver a abrir el mismo objeto: se observan variables, campos y elementos, no expresiones SQL. Ctrl+F10 ejecuta hasta la línea del cursor. Un disparador se depura desde su página o desde la de su función, con un INSERT, UPDATE o DELETE de prueba que siempre se deshace.

Con Oracle la depuración usa `DBMS_DEBUG` y vale también para los subprogramas de un paquete (F9 en la pestaña del cuerpo) y para los disparadores. Se necesitan los privilegios `DEBUG CONNECT SESSION` y, en esquemas ajenos, `DEBUG` sobre el objeto. Si la rutina no está compilada para depurar, la aplicación muestra las recompilaciones y ejecuta solo las elegidas; al cerrar enumera los objetos que siguen compilados para depurar y propone restaurarlos. Se ven variables, parámetros, campos de registros y elementos de colecciones con índice entero. «Conectarse a una sesión externa…» muestra el código con el que la otra aplicación da su consentimiento: sin él no se conecta, y si cierras la aplicación esa sesión continúa en 30 segundos.

Límite: no todas las bases de datos describen triggers, dependencias o
permisos. En ese caso la página lo indica.
Con MariaDB las dependencias se obtienen del texto de las vistas: sin el permiso
`SHOW VIEW` sobre una vista, sus relaciones no aparecen.

<a id="creare-modificare-ed-eliminare-oggetti"></a>

### Crear, modificar y eliminar objetos

Cada operación muestra el SQL antes de ejecutarlo, en una ventana con la
«Vista previa del SQL» y los botones «Ejecutar» y «Abrir en el editor SQL».
La vista previa vale como confirmación: «Ejecutar» pide otra solo para lo que
elimina y en los entornos protegidos. Si hay un error, la ventana sigue
abierta con lo que has escrito, y el mensaje dice si una parte de las
sentencias ya se ha ejecutado. Si termina bien se cierra, y el resultado
aparece en un aviso. Mientras trabaja, «Cancelar» la detiene y «Continuar en
segundo plano» oculta la ventana, que vuelve solo si hay un error.

- **Crear**: botón derecho sobre una conexión o un esquema, «Crear», y
  después «Crear esquema…», «Crear vista…» o «Crear secuencia…». Sobre una
  tabla está «Crear índice…».
- **Renombrar, vaciar, eliminar**: botón derecho sobre el objeto,
  «Renombrar…», «Truncar…» o «Eliminar…». Al eliminar puedes marcar
  «Eliminar también los objetos dependientes (CASCADE)». Vale también para
  varios objetos seleccionados. Una columna de una tabla se elimina sin
  CASCADE; las de una vista no se eliminan. Después del cambio el árbol sigue
  abierto donde estaba.
- **Tablas**: «Nueva tabla…» sobre un esquema, o «Editar estructura…» sobre
  una tabla. En las pestañas «Columnas», «Índices» y «Claves externas»
  defines la tabla; la pestaña «SQL» muestra el script en el dialecto de la
  base de datos. Pulsa «Aplicar» y confirma. Después de «Aplicar» la pestaña
  sigue con la tabla tal como está ahora, aunque sea nueva o tenga otro
  nombre, y el script vuelve a empezar vacío. Si un script se detiene a
  medias, solo queda por aplicar lo que falta.

Eliminar no se puede deshacer. Vaciar borra todas las filas y, en muchas
bases de datos, no hay vuelta atrás.

Límites:
- las sentencias que cambian una estructura se ejecutan de una en una. Si
  una falla, las anteriores ya se han ejecutado: el mensaje indica cuál;
- el orden de las columnas existentes no cambia;
- donde una base de datos no sabe hacer un cambio, el script lleva un
  comentario que lo indica.

Un servidor vinculado se despliega en catálogos, tablas y vistas; el DDL de un directorio Oracle lista sus archivos donde el servidor lo permite, y lo dice cuando no puede. Si una carpeta no se puede leer, el mensaje indica el permiso normalmente necesario.

<a id="eseguire-procedure-e-funzioni"></a>

### Ejecutar procedimientos y funciones

En el navegador, **Ejecutar…** sobre un procedimiento, una función o un paquete (PostgreSQL, Oracle, SQL Server, MySQL y MariaDB) abre un formulario con los parámetros. Para cada uno se elige un valor, NULL, texto vacío o el predeterminado. La llamada se muestra antes de ejecutarse y se puede abrir en el editor. «Probar sin guardar» deshace todo, salvo un COMMIT dentro de la rutina. Las salidas, los cursores y los mensajes aparecen juntos. Se recuerdan los últimos valores y los casos de prueba; los marcados como «Reservado» no se guardan.

Más acciones sobre los objetos, siempre con la orden mostrada antes:

- **Secuencias**: mínimo, máximo, caché y ciclo al crearlas; «Modificar secuencia…» y «Realinear con una columna…», que la reinicia después del valor más alto de la columna.
- **Sinónimos** (Oracle y SQL Server): «Crear sinónimo…» sobre uno o varios objetos; en Oracle también público.
- **Oracle**: carpetas de tipos, registros y grupos de actualización, y bajo la conexión directorios y sinónimos públicos. Desde el menú se crean enlaces de base de datos, directorios y vistas materializadas, se prueba un enlace, se actualiza ya una vista materializada y se elimina una tabla con PURGE, sin pasar por la papelera.
- **SQL Server**: tipos, disparadores de base de datos, funciones y esquemas de partición, servidores vinculados (crear, asociar un inicio de sesión, probar, eliminar); ensamblados, claves y certificados en solo lectura.
- La contraseña de un enlace de base de datos o de un servidor vinculado se escribe en el formulario y no aparece en la vista previa.
- **Lista en columnas…** sobre una carpeta: ordenación, selección múltiple, propiedades, columnas a elegir (estado, fecha de cambio, filas cuando la base de datos las da) y filtros por nombre, esquema y fecha, que se guardan con un nombre.

<a id="vincoli-e-trigger"></a>

### Restricciones y triggers

En Oracle, SQL Server y PostgreSQL la pestaña de una tabla tiene la página «Restricciones»: lista claves, CHECK, claves ajenas y triggers, e indica si cada uno está activo y verificado en las filas existentes.

- Añade un CHECK o un UNIQUE, elimina una restricción, activa y desactiva restricciones y triggers, de uno en uno o todos.
- Antes de añadir, activar o verificar una restricción el programa busca las filas que la incumplen y las lista sobre la instrucción.
- PostgreSQL no desactiva restricciones; SQL Server solo desactiva CHECK y claves ajenas.

Cada instrucción se muestra antes y solo se ejecuta con «Ejecutar»; la solo lectura y los entornos protegidos valen como en el resto.

<a id="partizioni-spazio-e-indici"></a>

### Particiones, almacenamiento e índices

En Oracle y SQL Server el menú de carpetas, tablas, particiones e índices tiene formularios que muestran la instrucción antes de ejecutarla.

- Tabla nueva con tablespace o grupos de archivos, compresión, LOB, temporal u organizada por índice, y tabla particionada; columnas calculadas y de identidad.
- Índices bitmap, sobre expresión, inversos, comprimidos, invisibles y locales (Oracle); columnas incluidas, filtro y grupo de archivos (SQL Server).
- Particiones: dividir, combinar, mover, vaciar, renombrar, intercambiar y ventana deslizante, que ejecutada dos veces no pierde filas. En SQL Server también funciones y esquemas de partición.
- Las opciones de pago de Oracle, como el particionado, se usan solo tras marcar la casilla de la licencia.

La tabla tiene las páginas «Particiones» y «Espacio», y el diseñador la pestaña «Almacenamiento y particiones» con los valores actuales: sin cambios no propone nada. Las opciones que el servidor no tiene aparecen desactivadas con el motivo, antes de una operación ves los índices afectados y las diferencias que impedirían un intercambio, y los índices también se pueden particionar globalmente.

<a id="ricerca-nel-testo-e-indici-speciali"></a>

### Búsqueda de texto e índices especiales

Con SQL Server, el menú de una base de datos, un esquema o una tabla tiene «Búsqueda de texto…»: índices con columnas, idioma, clave y seguimiento de cambios, filas indexadas, pendientes y con error, y la última actualización. Desde aquí se crean, editan y eliminan índices y catálogos y se inicia el relleno; cada instrucción se muestra antes, y un relleno completo puede cargar el servidor. Si falta el componente o una clave adecuada, la ventana explica el motivo.

«Probar una búsqueda» busca palabras o una frase y dice si una palabra se ignora, si el índice va con retraso o si el texto realmente no está.

El menú de una tabla tiene también «Nuevo índice XML, JSON o vectorial…». El navegador lista las colecciones de esquemas XML, y el DDL de una tabla las incluye junto con los índices XML. Los índices JSON y vectoriales requieren las versiones más recientes y aún no se han probado. En los motores T-SQL el DDL de la tabla recrea también los índices XML selectivos, con rutas y espacios de nombres.

- El diseñador de tablas propone los tipos json y vector donde la versión del servidor los tiene, y el visor de valores muestra la dimensión de un vector.

<a id="il-diagramma-er"></a>

### El diagrama ER

![Un diagrama ER](assets/er-light.png)

1. Botón derecho sobre un esquema, «Diagrama ER».
2. Arrastra las tablas para colocarlas. Un doble clic en una tabla la abre.
3. Usa la barra: «Alejar», «Acercar», «Ajustar», «Reorganizar», «Nota» y
   «Buscar tabla…».
4. Para exportar pulsa «PNG…», «SVG…» o «PDF…» y elige el archivo.

Las tablas movidas a mano y las notas se guardan por esquema. «Disposición
automática» olvida las posiciones guardadas y conserva las notas.

<a id="versioni-precedenti"></a>

### Versiones anteriores

Tras una pausa al escribir, y antes de un cambio que quita mucho texto, el texto de cada editor (también sin archivo; las consolas no) se guarda en el equipo. **Versiones anteriores…** (menú Archivo o menú del editor) las enumera con fecha y conexión, busca en el texto, las compara en paralelo y restaura todo o la parte seleccionada en un solo paso de Deshacer. De serie duran 30 días dentro de 20 MB; allí se cambian los límites, se excluye una pestaña o una conexión y se borran las versiones. Las contraseñas reconocidas se guardan ocultas y vuelven como `***`.

<a id="confrontare-due-schemi"></a>

### Comparar dos esquemas

1. Elige **Herramientas › Comparar esquemas**, o «Comparar con…» desde el
   botón derecho sobre un esquema.
2. Elige la conexión y el esquema de «Origen» y «Destino», también de
   conexiones distintas. La página propone el esquema actual; el botón de al
   lado vuelve a leer los esquemas, si has creado uno fuera de la aplicación.
3. Elige las opciones: «Ignorar mayúsculas y minúsculas», «Ignorar
   comentarios», «Comparar índices», «Solo diferencias», «Eliminar tablas
   sobrantes».
4. Pulsa «Comparar».

El resultado es un árbol de tablas añadidas, eliminadas, cambiadas e
iguales. Al lado ves el DDL de la tabla en los dos esquemas y el «Script de
migración (destino → origen)». El script no se ejecuta solo: ábrelo en el
editor y revísalo.

Encima del script lees qué base de datos cambia: la conexión, la base de datos
y el esquema del destino comparado. «Abrir en el editor SQL» lo abre ahí, nunca
en otra conexión. Si cambias una conexión, un esquema o una opción, el
resultado se quita: pulsa «Comparar» otra vez.

También se comparan vistas, vistas materializadas, procedimientos,
funciones, paquetes, disparadores, secuencias y sinónimos, si el motor los
tiene. El código se muestra en paralelo, línea a línea; se pueden ignorar
espacios, comentarios y nombre del esquema, nunca el contenido de los textos
entre comillas. La casilla junto a un objeto (o la barra espaciadora) elige
si llevarlo al destino. El script sigue el orden de las dependencias y avisa
de las circulares. Lo que no se ha podido leer aparece listado, y la
comparación queda como incompleta.
También se comparan los tipos definidos por el usuario, los jobs de Oracle y los eventos de MySQL.

En PostgreSQL la herencia (`INHERITS`), las particiones y las tablas `UNLOGGED`
cuentan: las tablas que difieren en ello aparecen cambiadas, en `STRUCTURE`. El
script no las escribe: un comentario dice en qué tablas hacerlo a mano.

En PostgreSQL dos columnas `serial` o identity son iguales aunque sus
secuencias tengan nombres distintos, y una tabla nueva recibe su propia
secuencia. Un valor predeterminado que usa una secuencia compartida sigue
siendo una diferencia.

En PostgreSQL una columna calculada (`GENERATED ALWAYS AS`) sigue siendo
calculada también en el script, y no es igual a una columna normal con el
mismo valor predeterminado. Donde la base de datos no sabe cambiarla sin
quitarla, el script la quita y la vuelve a crear, con la clave y los índices
que la usan: un comentario lo dice, porque sus restricciones `CHECK` y sus
permisos hay que volver a ponerlos a mano. Una columna normal que pasa a ser
calculada pierde los valores escritos a mano; una calculada que pasa a ser
normal conserva los suyos, aunque fuera virtual. En los demás motores la
diferencia se ve, pero la fórmula la escribes tú: el script dice dónde.

En una clave primaria compuesta también cuenta el orden de las columnas:
`CREATE TABLE` la escribe como en el origen, y una clave con las mismas
columnas en otro orden aparece cambiada y el script la rehace. Donde la base de
datos no puede cambiarla, lo dice un comentario.

Al quitar las tablas sobrantes, el script quita primero las que apuntan y
después las apuntadas. Si las claves externas forman un ciclo, un comentario lo
dice y las restricciones se quitan antes de los `DROP`; si una tabla que se
queda apunta a una que se quita y el script no puede quitar la restricción, un
comentario lo avisa.

En SQLite y DuckDB una clave externa solo se declara al crear la tabla: en una
tabla nueva el script la escribe dentro del `CREATE TABLE`, creando antes las
tablas apuntadas. El comentario que pide reconstruir la tabla queda para las
tablas que ya existen y, en DuckDB, para las claves que así no se pueden
escribir (un ciclo, columnas apuntadas que no son la clave primaria, o una
regla que el motor rechaza).

Con «Comparar índices» cuenta también lo que un índice tiene además de las
columnas: la condición `WHERE`, las expresiones, el orden, las columnas
incluidas. El script lo reescribe tal cual. Si el destino es otro motor y no
sabe escribirlo, el script lo dice en un comentario y deja el índice que
hay.

<a id="test-delle-routine"></a>

### Pruebas de rutinas

«Pruebas de rutinas…» (menú Herramientas, o «Crear una prueba…» con clic derecho en un procedimiento o función) guarda pruebas que se pueden repetir. Cada caso tiene preparación, llamada, limpieza y comprobaciones de un valor, de las filas de un resultado, del contenido leído por una consulta o de un error esperado.

Con Oracle la ventana tiene además «Perfil por líneas» (tiempo y ejecuciones de cada línea, de la más lenta, con la diferencia respecto al perfil anterior), «Perfil de todos los casos» con el filtro de líneas nunca ejecutadas, «Árbol de llamadas» con tiempo propio y total y «Suites utPLSQL…», que ejecuta las suites del esquema e informa sus recuentos. Los datos de la llamada se anulan; si faltan componentes o permisos aparece el script para quien administra, sin instalar nada.

«Grabar desde una ejecución…» ejecuta la llamada y propone qué comprobar. En la llamada `:out_nombre` es un valor de salida y `:cursor_nombre` un cursor; `${nombre}` es una variable, y los nombres reservados no se guardan.

Todo se ejecuta en una transacción que al final se deshace. Un COMMIT dentro de la rutina no se puede deshacer: la aplicación avisa antes y, si lo detecta, también en el resultado, y después confirma la limpieza. Si cambia la firma de la rutina, el caso queda por actualizar. En solo lectura no se ejecuta; en producción pide una elección aparte.

La suite se guarda en un archivo y también se ejecuta desde la línea de órdenes con `--cli test --suite file.json --connection nombre --report resultado.xml`; el informe es XML en formato JUnit y el código de salida no es cero si una prueba no pasa. Los valores reservados vienen de las variables de entorno `DEER_SECRET_nombre`.

<a id="progettare-un-modello-prima-del-database"></a>

### Diseñar un modelo antes de la base de datos

El diseñador dibuja entidades y relaciones antes de que la base de datos
exista, y guarda el dibujo en un archivo `.deermodel` para tenerlo en Git
junto al código.

1. Elige **Herramientas › Diseñar un modelo…**.
2. «Entidad» añade una entidad: nombre, descripción, atributos con un tipo
   abstracto (`integer`, `bigint`, `decimal(p,s)`, `double`, `text(n)`,
   `boolean`, `date`, `time`, `timestamp`, `uuid`, `json`, `binary`),
   obligatorio, clave, valor predeterminado; debajo, restricciones de
   unicidad e índices. Un doble clic en una entidad la modifica.
3. «Relación» une una hija a un padre: cardinalidad `1:N`, `1:1` o `N:M`,
   atributos de la clave externa (los que faltan se crean con el tipo del
   padre), regla al borrar. Una `N:M` se convierte en una tabla de enlace
   con las claves primarias de las dos entidades. «Relaciones…» las
   enumera para modificarlas o quitarlas.
4. «Deshacer» y «Rehacer» (Ctrl+Z, Ctrl+Mayús+Z) valen para entidades,
   relaciones y notas; mover las entidades no cuenta como cambio que se
   pueda deshacer.
5. «Guardar» (Ctrl+S) escribe el archivo. El JSON es canónico: entidades y
   relaciones por orden de nombre, dos guardados del mismo modelo dan los
   mismos bytes.

«DDL…» muestra el DDL para el motor elegido, con los tipos de ese motor
(por ejemplo `uuid` se convierte en `UUID` en PostgreSQL y en `CHAR(36)`
en SQLite). Se copia o se guarda en un `.sql`. Para aplicarlo elige
conexión y esquema y pulsa «Ejecutar…»: el script pasa por la ventana de
las acciones SQL y solo se ejecuta después de la confirmación.

Un motor puede no tener todo lo que pide el modelo: Trino, por ejemplo, no
tiene claves, índices ni valores predeterminados. En ese caso un aviso
encima del script dice cuántas partes se pierden, el script las enumera
encima de su tabla y contiene solo instrucciones que el motor tiene.
«Ejecutar…» pregunta antes, tabla por tabla, si está bien crearlas sin
ellas; con «Cancelar» no se ejecuta nada. En cambio, el conector del
catálogo de Trino decide si acepta `NOT NULL`, los comentarios y algunos
tipos, y eso solo se ve al ejecutar.

«Comparar…» compara el modelo con un esquema: las tablas que hay que
crear, las que solo están en la base de datos y las diferencias de
columnas, claves e índices, con el script que alinea la base de datos con
el modelo. También el script se ejecuta solo después de la confirmación, en la
conexión y el esquema comparados; después de la ejecución la comparación se
repite. Si cambias la conexión, el esquema, las opciones o el modelo, el script se
quita: pulsa «Comparar» otra vez.

«Desde la base de datos…» obtiene el modelo de un esquema que existe: las
tablas se convierten en entidades, las claves externas en relaciones, los
índices únicos en restricciones de unicidad. Los tipos que no tienen un
tipo abstracto se convierten en `text` y se enumeran en un aviso.

Un índice con una condición, o un índice único sobre una expresión, no entra
en el modelo: el aviso lo enumera, y «Comparar…» no lo toca.

La barra del diagrama exporta también a «PDF…», vectorial, además de a
PNG, SVG y GraphML.

<a id="progetti-di-database-e-pacchetti"></a>

### Proyectos de base de datos y paquetes

**Herramientas › Proyecto de base de datos…** abre un proyecto `.sqlproj` como árbol de archivos y objetos; Intro o doble clic abre el archivo en el editor. «Crear desde la base de datos…» escribe un proyecto nuevo desde la conexión actual, un archivo por objeto. En los proyectos que enumeran sus archivos, la lista sigue a los objetos traídos o quitados. En «Comparar», «La base de datos es el origen de la comparación» invierte la dirección entre base y paquete.

«Comprobar referencias» señala objetos nombrados pero ausentes, duplicados y archivos que faltan, con salto a la línea. «Compilar» usa el `dotnet` instalado, tras mostrar la orden. «Comparar con la base de datos» enumera las diferencias; «Llevar al proyecto» escribe solo los archivos de los objetos elegidos.

La pestaña «Paquetes» extrae, exporta, importa, compara y publica paquetes DACPAC y BACPAC con el `sqlpackage` instalado. Antes de publicar se leen riesgos, cambios y script; perder datos exige una elección explícita. Funciona con la autenticación integrada de Windows o interactiva de Microsoft Entra: con una contraseña la operación no empieza, porque no hay forma segura de pasarla.

<a id="cercare-oggetti-e-dati"></a>

### Buscar objetos y datos

Para un objeto, por nombre:

1. Elige **Navegar › Buscar en la base de datos…** (Cmd+Mayús+D,
   Ctrl+Mayús+D).
2. Escribe el nombre, con `*` y `?` si hacen falta.
3. Marca qué buscar: «Tablas», «Vistas», «Columnas», «Procedimientos y
   funciones». En «Dónde:» elige «Conexiones abiertas» o «Todas las
   conexiones».
4. Pulsa «Buscar». Un doble clic abre el objeto.

Mientras la búsqueda está en curso puedes cambiar el nombre o las opciones y
pulsar Intro, o «Buscar»: la búsqueda anterior se detiene y empieza la
nueva, y en la lista quedan solo los resultados nuevos. Con el mismo nombre
y las mismas opciones el botón pasa a ser «Cancelar» y detiene la búsqueda
sin volver a empezar.

Para un texto dentro de los datos:

1. Elige **Navegar › Buscar datos…**.
2. Elige el «Esquema», escribe el texto y las «Filas por tabla».
3. Pulsa «Buscar» y después «Abrir consulta» sobre la tabla encontrada.

Límite: la búsqueda en los datos lee muchas tablas y puede tardar mucho.
«Cancelar» la detiene.

La ventana parte del esquema elegido en el navegador. Los números, las fechas,
los enum y el JSON se buscan como texto, en la forma que da la base de datos; las
columnas binarias no se buscan. El texto vale al pie de la letra, también `%` y `_`. «100+» quiere decir que el recuento se ha detenido
en el límite.

En SQL Server, si un bloqueo impide la lectura, la búsqueda omite la tabla y
muestra el error en su fila. Los resultados son parciales. Repite la búsqueda
cuando termine la transacción que bloquea la lectura.

<a id="la-copia-locale-del-catalogo"></a>

### La copia local del catálogo

Deer Client guarda para cada conexión una copia local de los nombres de esquemas, tablas, columnas, claves y rutinas. El autocompletado y la búsqueda global la usan nada más arrancar, incluso con la conexión cerrada y sin contraseña, por ejemplo para saber dónde existe la columna `codice_cliente`. Lo que aún no se ha vuelto a leer aparece como «sin verificar» con su antigüedad; el análisis de consultas no se fía de ello.

El espacio por conexión se ajusta en Preferencias › Avanzado; si algo queda fuera, la búsqueda lo dice. Desde el menú de la conexión la copia se desactiva o se borra. No contiene datos de las tablas ni contraseñas.

<a id="cercare-nel-sorgente"></a>

### Buscar en el código fuente

Para encontrar un texto en vistas, procedimientos, funciones, packages, triggers y tipos:

1. Elige **Navegar › Buscar en el código fuente…**.
2. Escribe el texto. Puedes pedir expresión regular, palabra completa, mayúsculas, y excluir comentarios o textos entre comillas.
3. Marca «Base de datos» y elige la conexión, el esquema y los tipos; indica también una «Carpeta de scripts» para buscar el mismo texto en los archivos. En SQL Server «Bases de datos» permite elegir varias bases del mismo servidor; con una sola palabra el servidor descarta antes los objetos que seguro no la contienen.
4. Pulsa «Buscar». Cada fila muestra origen, objeto, número de línea y contexto; debajo aparece el código en ese punto. «Abrir el objeto», o el doble clic, abre el objeto.

«Estado» y «Modificados desde» funcionan en Oracle, SQL Server y, para las rutinas, MySQL y MariaDB. Los objetos cifrados, ofuscados o sin permiso aparecen en «No comprobados». «Guardar…» conserva la búsqueda, no el código; «Exportar…» escribe los resultados en CSV. Los objetos de sistema se buscan solo si el navegador los muestra.

<a id="trovare-i-dati-personali-regole-e-audit"></a>

### Datos personales, reglas y auditoría

**Base de datos › Buscar datos personales…** lee, solo al pulsar «Buscar», una muestra de filas de cada tabla del esquema (500 si no cambias el número) y reconoce correo, teléfono, IBAN, tarjetas de pago y código fiscal italiano. Puedes añadir reglas propias, una por línea, como `nombre = expresión regular`.

Por cada columna ves el tipo probable, el porcentaje y la fiabilidad, nunca los valores. Una columna «sin comprobar» (permisos, tiempo, tipo binario, cancelación) no es una columna sin datos sensibles, y las filas fuera de la muestra no se han leído.

«Enmascarar en la aplicación» añade las columnas al enmascaramiento. «Guardar informe…» escribe un CSV con quién tiene permiso directo de lectura. En SQL Server «Guardar etiquetas en el servidor…» muestra las sentencias y las ejecuta solo tras confirmar.

En **Administración**, SQL Server y Oracle muestran reglas sobre filas, columnas ofuscadas, reglas de auditoría y el registro de auditoría. El campo de filtro busca en las filas leídas. Un registro vacío no significa que no haya habido accesos. En SQL Server también puedes ofuscar o descubrir una columna, conceder o revocar UNMASK y activar o desactivar una regla sobre filas: la orden se ve antes. La pestaña de datos avisa cuando una tabla tiene reglas.

- En el registro de auditoría se puede leer un periodo elegido y preguntar si una tabla está auditada: sin cobertura la aplicación no dice «ningún acceso». «Nueva regla de auditoría…» muestra el comando antes de ejecutarlo. En SQL Server «Vista previa y quién no ve…» prueba la ocultación en pocas filas, y al apagar una regla de filas se ve quién verá más datos.

<a id="note-sugli-oggetti"></a>

### Notas sobre los objetos

Una nota explica para qué sirve un objeto, de dónde vienen los datos, qué
no hay que hacer. Se escribe en Markdown.

1. Botón derecho sobre la conexión (la nota de la base de datos), sobre un
   esquema, una tabla, una vista o una columna, y después **Nota…**.
2. Escribe la nota y pulsa «Guardar». «Eliminar la nota» la quita.
   Si mientras tanto la nota ha cambiado en el archivo, por ejemplo después de
   un `git pull`, el cliente muestra la versión nueva y pregunta antes de
   reemplazarla.

Dónde se guarda:
- si la conexión viene de un proyecto compartido (**Archivo › Conexiones › Abrir un
  proyecto compartido…**), en el archivo `deer-client.notes.json` de la
  carpeta del proyecto, junto a `deer-client.project.json`. Haz commit del
  archivo: quien abre el mismo proyecto ve las mismas notas, y después de
  un `git pull` las notas nuevas aparecen solas;
- si no, en `notes.json`, en la carpeta de configuración, solo para ti. La
  ventana indica cuál de los dos.

Dónde se ve:
- en el navegador, un lápiz junto al nombre; el texto, en la sugerencia;
- en el autocompletado del editor, la primera línea junto a la tabla o a
  la columna, y toda la nota en la sugerencia;
- en la documentación del esquema (**Herramientas ›
  Documentación de la base de datos…**), bajo el título, bajo cada tabla
  y en una columna «Nota»;
- en el contexto del asistente de IA, como comentario sobre la tabla o la
  columna. La nota de una columna enmascarada no se envía.

Donde la base de datos tiene comentarios (PostgreSQL, Oracle, H2 y otras),
«Escribir también como COMMENT…» guarda la nota y propone la sentencia que
la escribe como comentario del objeto, sin los signos del Markdown. La
sentencia se ve antes y solo se ejecuta con «Ejecutar».
SQLite y SQL Server no tienen comentarios; MySQL y MariaDB los tienen en
las tablas pero no en las columnas sin reescribir su definición, y ahí no
hay propuesta.

<a id="generare-lo-script-di-uno-schema"></a>

### Generar el script de un esquema

**Herramientas → Generar script…**, o la misma entrada sobre un esquema o una base de datos del navegador, escribe el script de un esquema o de todos los esquemas: solo estructura, solo datos o ambos. La vista previa muestra el texto y un resumen de lo que no se puede leer, está reconstruido en parte o depende en círculo; la misma lista está en los comentarios al principio del script. No se ejecuta nada.

- Se eligen los tipos de objeto, los permisos sobre tablas y vistas, **CREATE** o **DROP y CREATE**.
- El nombre del esquema (con un solo esquema) y el tablespace o grupo de archivos se mantienen, se quitan o se sustituyen.
- **Guardar…** escribe un solo archivo o, con un archivo por objeto, una carpeta con los archivos numerados por orden de dependencia y el script principal `00_main.sql`, que los contiene todos. Los datos se leen al guardar.
- Con solo estructura el script también se abre en el editor. Dos generaciones del mismo esquema dan archivos idénticos.
- No se incluyen usuarios, roles, trabajos ni enlaces a otras bases de datos; los permisos sobre rutinas sí (PostgreSQL, Oracle, SQL Server).
- **Crear solo si falta** es la tercera opción de creación, también desde el menú de un objeto; **Crear como…** abre en el editor el código con un nombre nuevo.
- Con otro nombre de esquema que ya existe, los objetos del mismo nombre se omiten y aparecen en el resumen.
- **Guardar instantánea…** escribe en un archivo el DDL de los esquemas, sin datos; **Comparar dos instantáneas…** muestra qué cambió, incluso sin conexión.
- **Probar en un esquema vacío…** crea la estructura en un esquema sin objetos, tras confirmar, y la compara con el original. En SQL Server el script incluye también las restricciones CHECK y el historial de filas. La documentación puede incluir permisos y todos los esquemas a la vez.
- Sin **Opciones de espacio** quedan fuera tablespaces, almacenamiento, compresión y factor de relleno. Con una **Versión de destino** el resumen indica, antes de guardar, lo que esa versión no tiene.
- **Copiar a otro servidor…** rehace los esquemas elegidos en una conexión del mismo motor: primero muestra todo el script y, tras confirmar, crea accesos, usuarios y objetos, copia los datos y por último triggers y trabajos. De las contraseñas solo se copia el hash, donde el servidor lo da; si no, queda un comentario con `<password>`. Un objeto ya presente no se toca. La documentación de una tarea programada incluye todos los tipos de objeto y los permisos, también de varios esquemas.

Sobre un objeto del navegador, **Script de creación** escribe **CREATE** o **DROP y CREATE** en el editor o directamente en un archivo. La documentación de la base de datos incluye también paquetes, disparadores, secuencias y sinónimos.

<a id="4-editor-sql"></a>

## 4. Editor SQL

<a id="aprire-un-editor"></a>

### Abrir un editor

- **Archivo › Nuevo script SQL** (Cmd+T, Ctrl+T) crea un archivo `.sql` en
  la carpeta de scripts. Si queda vacío, el archivo se quita al cerrar.
- Un script abierto que renombras desde el panel Scripts (también al renombrar
  su carpeta) sigue en la misma pestaña, con el nombre nuevo. Si lo eliminas,
  la pestaña conserva el texto, pero ya no tiene archivo.
- **Archivo › Nueva consola SQL** (Cmd+Alt+T, Ctrl+Alt+T) abre un editor
  desechable: no pide guardar y no vuelve en el siguiente inicio.
- Botón derecho sobre una conexión, «Nuevo editor SQL».

En la parte superior del editor eliges la conexión en el campo «Conexión…».
Al lado ves el entorno y el campo «Esquema»: el esquema de los objetos que
se nombran sin esquema.

<a id="codifiche-e-fine-riga"></a>

### Codificaciones y fines de línea

Los scripts se abren en UTF-8 (con o sin BOM), UTF-16 y codificaciones de un byte; un archivo binario se rechaza. Si la codificación es dudosa, la aplicación pregunta con una vista previa. La barra de estado muestra codificación y fin de línea, y desde ahí se reabre o guarda con otra codificación o se cambia el fin de línea. Al guardar se conservan; un carácter que falta en la codificación detiene la escritura e indica línea y columna. En la línea de órdenes se usa `--encoding`.

<a id="aprire-file-dal-sistema"></a>

### Abrir archivos desde el sistema

Los archivos arrastrados a la ventana se abren cada uno en una pestaña. Al arrancar se pueden indicar archivos, `--connection nombre` y `--database nombre`; con la aplicación abierta llegan a la misma ventana. Los paquetes para Linux y macOS declaran `.sql`, `.deernb` y los archivos de plan (`.sqlplan`, `.dcplan`) sin cambiar el programa predeterminado; en macOS el doble clic abre el archivo también en la aplicación ya abierta. En Windows, «Asociar archivos…», en el menú Ventana de la aplicación instalada, añade Deer Client a «Abrir con» para el usuario actual y lo quita. Los archivos de más de 50 MB no se abren en el editor. Abrir un archivo no ejecuta nada.

<a id="menu-delle-schede"></a>

### Menú de pestañas

Con el botón derecho en la pestaña, o desde «Archivo ▸ Pestaña», se renombra (el archivo no cambia), se fija, se cierran las demás o las de la derecha, se copia la ruta o se muestra la carpeta. Las fijadas van delante, sobreviven a «Cerrar todas» y vuelven al reabrir. «Mover al otro grupo», o una pestaña arrastrada al borde derecho, coloca al lado un segundo grupo de pestañas: después se arrastran de uno a otro, y el grupo desaparece con la última. El nombre y la fijación valen también para cuadernos y objetos.

Desde el mismo menú se divide el script en dos vistas, arriba y abajo o lado a lado, cada una con su cursor y desplazamiento y un único «Deshacer»: las órdenes del editor usan el cursor de la vista en la que estás. También se puede dar un color a la conexión: aparece como un cuadradito en la pestaña y junto a la marca del entorno, sin sustituirla. La división y los colores se recuperan al reabrir.

<a id="impostazioni-di-sessione"></a>

### Ajustes de sesión

Desde «Archivo ▸ Pestaña» (o el menú de la pestaña) se eligen, para SQL Server y Oracle, las opciones de la sesión de esa pestaña. Las instrucciones se ven antes de aplicarlas, se reenvían al reconectar y la pestaña con valores no predeterminados lleva ⚙.

Al marcar «Predeterminado para las pestañas de esta conexión», los valores se aplican también a las pestañas nuevas, tras una reconexión y al reabrir. «Descartar resultados», en la barra del editor, lee todas las filas sin conservarlas e indica el tiempo y el número de filas; las confirmaciones son las de una ejecución normal.

<a id="preferiti-da-tastiera"></a>

### Favoritas por tecla

En «Archivo ▸ Favoritas por tecla» están las órdenes de las nueve primeras consultas favoritas de la conexión; la tecla se asigna en la ventana de atajos, que avisa de conflictos. La selección, o el nombre bajo el cursor, se propone como valor del primer parámetro: se ve y se confirma antes de ejecutar.

**Herramientas › Herramientas externas › Comandos propios…** añade programas y acciones sobre objetos. Un programa recibe los argumentos uno por línea, con los marcadores `{file}`, `{selection}`, `{object}`, `{server}` y `{database}` (ninguno para contraseñas), arranca sin shell, muestra la salida en una ventana y se puede detener; `forbidExternalTools` en la política lo prohíbe, junto con la orden que abre el terminal en la carpeta del proyecto. Una acción es una instrucción SQL para un tipo de objeto, en su menú del navegador: `{name}` se convierte en el nombre entrecomillado; una lectura se ejecuta enseguida, lo demás se muestra en el editor y lo ejecutas tú. Una consulta favorita también puede usar `{name}` para el nombre bajo el cursor; para los procedimientos se guarda la llamada como favorita y se le asigna una tecla.

<a id="confrontare-file-e-cartelle"></a>

### Comparar archivos y carpetas

«Archivo ▸ Comparar dos archivos» los muestra en paralelo y editables, con las palabras cambiadas subrayadas; se pueden ignorar espacios, mayúsculas y comentarios sin tocar las cadenas, copiar un bloque, deshacer y guardar, con confirmación si el archivo cambió fuera. «Comparar dos carpetas» lista archivos iguales, distintos o de un solo lado y guarda el informe. El límite es de 2 MB por archivo. «Comparar dos textos…» abre las dos vistas vacías para pegarlos; «Informe» guarda las líneas distintas también para dos archivos o dos textos.

<a id="eseguire-unistruzione-o-uno-script"></a>

### Ejecutar una sentencia o un script

| Para | Haz |
| --- | --- |
| Ejecutar la sentencia bajo el cursor, o la selección | «Ejecutar», o Cmd+Intro (Ctrl+Intro) |
| Ejecutar todo el script | Cmd+Mayús+Intro (Ctrl+Mayús+Intro) |
| Ejecutar en una pestaña de resultados nueva | Cmd+Alt+Intro (Ctrl+Alt+Intro) |
| Ejecutar desde la posición hasta el final | Alt+Mayús+Intro |
| Ejecutar el script con cada resultado en una pestaña | Cmd+Alt+Mayús+Intro (Ctrl+Alt+Mayús+Intro) |
| Detener la consulta en curso | El botón de detener, o **Editor SQL › Cancelar consulta** |

Las sentencias se separan con punto y coma. También sirve una línea en blanco,
si después empieza otra sentencia: una línea en blanco antes de `WHERE` no
parte un `DELETE`.

Si cinco segundos después de la cancelación la sentencia sigue en ejecución (el
controlador o el servidor no la atienden), junto al botón de detener aparece
«Cerrar la conexión…». Tras una confirmación cierra la conexión del editor y la
vuelve a abrir: la sentencia se interrumpe y no se repite, y los cambios sin
confirmar de la transacción abierta se pierden.

Las mismas opciones están en el menú **Editor SQL** y en el botón derecho
del editor. Bajo el editor hay tres pestañas: «Resultados», «Salida» (una
línea por sentencia, con resultado, filas y duración) y «Plan».

El script se divide en sentencias teniendo en cuenta los bloques PL/SQL, el
terminador `/` y los dollar quotes de PostgreSQL. Se detiene en la primera
sentencia que falla.

Un script con varias consultas da varias pestañas: «Resultado 1»,
«Resultado 2», etcétera. Cmd+Alt+Derecha (Ctrl+Alt+Derecha) pasa a la
siguiente. Cmd+Mayús+R (Ctrl+Mayús+R) muestra u oculta los resultados;
Cmd+Mayús+M (Ctrl+Mayús+M) los maximiza.

Para dar nombre a un resultado, escribe `-- @name` y el nombre en un comentario
justo encima de la consulta, sin líneas vacías en medio:

```sql
-- @name Clientes activos
SELECT * FROM clienti;

-- @name Pedidos de diciembre
SELECT * FROM ordini;
```

Las pestañas se llaman «Clientes activos» y «Pedidos de diciembre». El nombre
vale solo para la consulta que sigue; si es largo, se acorta en la pestaña y se
lee entero en la descripción emergente. Para los demás clientes es un
comentario cualquiera.

**Editor SQL › Ejecutar › Contar filas de la consulta** indica cuántas filas daría la
consulta, sin leerlas.

<a id="parametri-e-variabili"></a>

### Parámetros y variables

Una consulta puede tener parámetros: `:nome`, `?` y `${nome}`.

```sql
SELECT * FROM ordini WHERE cliente_id = :cliente AND importo > ?;
```

Cuando la ejecutas se abre la ventana «Parámetros». Para cada parámetro
elige el tipo y escribe el valor:
- «Texto» va entre comillas simples, con las comillas duplicadas;
- «Número» se comprueba;
- «NULL»;
- «Expresión» se inserta tal cual.

Pulsa «Ejecutar». «Ejecutar sin sustituir» envía la consulta tal como está
escrita. Los valores quedan en memoria para la próxima vez.

Una variable se define en el script, con una línea que gestiona el cliente.
Vive en la pestaña, y su nombre no distingue entre mayúsculas y
minúsculas:

```sql
@set cliente = 2
SELECT * FROM ordini WHERE cliente_id = ${cliente};
```

El valor de un `@set` puede usar las variables definidas antes, también dentro
de un texto entre comillas simples: después de `@set anno = 2026`,
`@set inizio = '${anno}-01-01'` vale `'2026-01-01'`. En una instrucción, en
cambio, lo que está entre comillas simples se queda como está escrito: usa
`${inizio}` sin comillas. En un `@set`, un nombre aún no definido se queda
como está escrito.

Límite: los parámetros y las variables se sustituyen en el texto antes de
la ejecución. No son parámetros del controlador.

Entre las líneas `@set`, `@include` y `@export` puede haber líneas vacías y
comentarios, de línea o de bloque.

En un script, `@include otro.sql` ejecuta otro archivo en su lugar y
`@export ordini.csv` escribe en el archivo el resultado de la sentencia
siguiente. Una ruta relativa parte de la carpeta del archivo que contiene el
comando, también cuando ese archivo lo incluye otro.

<a id="script-di-sqlplus-e-di-sqlcmd"></a>

### Scripts de SQL*Plus y de sqlcmd

Los scripts escritos para Oracle o SQL Server se ejecutan sin limpiarlos, con «Ejecutar como script…» en el menú contextual del editor o desde la ventana para ejecutar un script. En Oracle, «Ejecutar script» también abre esa ventana cuando el texto contiene comandos o variables de SQL*Plus.

- Oracle: `@`, `@@`, `START`, `DEFINE`, `UNDEFINE`, `&nombre`, `&&nombre`, `ACCEPT`, `PROMPT`, `SET` (DEFINE, SERVEROUTPUT, ECHO, FEEDBACK), `SPOOL`, `EXEC`, `DESC`, `SHOW ERRORS`, `WHENEVER SQLERROR`, `REM`, `CONNECT`, `EXIT`.
- SQL Server, con el «Modo sqlcmd» activado: `:setvar`, `$(nombre)`, `:r`, `:connect`, `:on error`, `:out`, `:exit`. `GO 5` repite el lote cinco veces incluso con el modo desactivado.
- Antes de empezar se ven, con la línea, los archivos que faltan, los comandos no admitidos, los archivos que se sobrescribirán y las variables por rellenar. `CONNECT` solo usa el nombre de una conexión guardada: la contraseña escrita en el texto se descarta. `HOST` y `!!` nunca se ejecutan.

Desde la línea de órdenes los mismos scripts se ejecutan con `--sqlcmd` y `--define nombre=valor`. En Oracle `VARIABLE` declara parámetros usados como `:nombre` y mostrados con `PRINT`, cursores incluidos; `COLUMN` (HEADING, FORMAT, NOPRINT), `BREAK ON` y `TTITLE`/`BTITLE` se aplican a la salida de texto.

<a id="completamento"></a>

### Autocompletado

![El autocompletado de las columnas](assets/completion-light.png)

Pulsa Ctrl+Espacio, en todos los sistemas. Arriba y abajo eligen, Intro o
Tab insertan, Esc cierra. El autocompletado propone esquemas, tablas,
columnas con su tipo, palabras clave y `JOIN` a partir de las claves
externas.

También se abre solo mientras escribes: justo después de un punto, desde la
tercera letra de un nombre y, donde va el nombre de una tabla (después de
`FROM`, `JOIN`, `INSERT INTO`, `UPDATE`), desde la primera. Viene activado:
para desactivarlo desmarca «Abrir el autocompletado al escribir» en
**Preferencias › Editor**.

El ratón sobre una tabla muestra sus columnas. Cmd+clic (Ctrl+clic) la abre.

<a id="correzioni-rapide-e-rinomina"></a>

### Correcciones rápidas y renombrado

Alt+Intro (o la marca `*` en el margen) muestra las correcciones disponibles en el cursor. Solo cambian el texto, se deshacen con un único Deshacer y no ejecutan nada en la base de datos.

- Expandir `*`, calificar las columnas (las columnas del catálogo deben estar cargadas), añadir alias.
- «= NULL» pasa a «IS NULL»: el resultado puede cambiar, y la aplicación lo dice.
- Las tablas separadas por coma pasan a JOIN; el número del ORDER BY pasa a ser el nombre de la columna.
- F2 renombra un alias, una CTE o un alias de columna, solo en los usos reales.

Con más de un cambio se ven antes las diferencias. En dialectos distintos de PostgreSQL, Oracle y SQLite quedan solo añadir alias, «IS NULL» y el número del ORDER BY.

<a id="formattare"></a>

### Formatear

Pulsa «Formatear», o Cmd+Mayús+F (Ctrl+Mayús+F). Las opciones están en
**Preferencias › Formato SQL**: «Palabras clave en mayúsculas» y «Sangría
(espacios)», con una vista previa.
Las líneas de los comandos `@set`, `@include` y `@export` quedan como están
escritas.

Cmd+/ (Ctrl+/) comenta o descomenta las líneas; Cmd+Alt+/ (Ctrl+Alt+/) lo
hace en bloque. «Mayúsculas» y «Minúsculas» están en el botón derecho.

Con una conexión Oracle o SQL Server también se sangran bloques, procedimientos, funciones, paquetes, cuerpos de tipo y disparadores; los bloques de otros motores quedan como están. Si no se puede demostrar que el resultado es igual, o el código está incompleto, el texto no cambia y el registro indica la línea. Entre `-- @formatter:off` y `-- @formatter:on` no se toca nada.

En la misma página se alinean parámetros y asignaciones, se cambian solo mayúsculas y minúsculas, se prueban las opciones con tu código y se guardan perfiles con nombre. «Guardar en el proyecto» escribe `.deer-format.properties` en la carpeta de scripts: vale para todo el equipo y para la línea de comandos ([CLI.md](CLI.md)).

**Editar › Formatear archivos…** toma archivos o una carpeta, muestra cada archivo como está y como quedará, y solo escribe con «Escribir» y la confirmación.

<a id="piano-di-esecuzione"></a>

### Plan de ejecución

![El plan de ejecución](assets/plan-light.png)

1. Pon el cursor en la sentencia.
2. Pulsa «Plan», o Cmd+E (Ctrl+E).
3. La pestaña «Plan» muestra un árbol con «Operación», «Coste», «Filas
   estimadas», «Filas reales» y «Detalles», y debajo el texto.

**Editor SQL › Plan con ejecución (ANALYZE)** (Cmd+Mayús+E, Ctrl+Mayús+E)
mide de verdad. El cliente avisa y pide confirmación, porque:
- ejecuta de verdad la sentencia;
- si la sentencia modifica datos, los cambios se deshacen al final;
- lo que no es transaccional, como una secuencia, no se deshace.

En SQLite y otros motores que solo ofrecen un plan estimado, el comando
muestra un aviso en «Salida». Usa «Plan» para ver el plan estimado.

El árbol aparece cuando la base de datos da un plan estructurado. Si no,
queda el texto.

Desde el menú «Ejecución»: «Ejecutar con estadísticas…» avisa, ejecuta la instrucción en una conexión aparte, la anula y muestra juntas las últimas cinco medidas (CPU, tiempos, lecturas, redo, ordenaciones, intercambios y bytes; con SQL Server las lecturas por tabla; «—» si el motor no da el dato). Con Oracle «Ejecutar con traza de la sesión…» activa la traza solo para esa ejecución e indica el archivo, y «Plan desde la memoria del servidor…» lee el plan de una instrucción ya ejecutada sin repetirla. «Plan de una consulta del historial…» pide el plan estimado de una consulta anterior: con un plan fijado se comparan los dos, emparejando las operaciones similares aunque se haya añadido un paso.

<a id="perché-queste-righe"></a>

### ¿Por qué estas filas?

«Ejecutar → ¿Por qué estas filas?» descompone el SELECT actual en pasos: tabla inicial, JOIN, condiciones del WHERE, agrupación, DISTINCT y límite; las CTE se eligen en la lista desplegable. El SQL de cada recuento se ve antes de empezar. «Contar» lee en una segunda conexión dentro del límite de tiempo y «Detener» conserva los pasos ya contados. El paso que elimina todas las filas y los que las multiplican aparecen en negrita, con las posibles causas y su SQL; «Filas de ejemplo» muestra lo que se descarta o se repite. No se descomponen UNION, CTE recursivas, tablas separadas por comas ni consultas con funciones que podrían modificar datos.

En Oracle y SQL Server el plan medido muestra para cada operación filas reales, ejecuciones, tiempo y lecturas, cuando el servidor las da. «Desviación» marca las operaciones cuyas filas reales son al menos diez veces más o menos que las estimadas. En Oracle hace falta SELECT sobre V_$SESSION y V_$SQL_PLAN_STATISTICS_ALL.

«Incluir el plan medido», en la barra del editor, recoge los planes durante la ejecución normal: la instrucción llega al servidor una sola vez, los cambios siguen la transacción de la pestaña y cada instrucción, también las internas de un procedimiento, tiene su plan con tiempo y filas. En SQL Server, con el permiso SHOWPLAN, y en Oracle, con SELECT sobre las vistas V$SQL, V$SQL_PLAN_STATISTICS_ALL, V$OPEN_CURSOR y V$SESSION: allí la sesión pasa a statistics_level ALL para la instrucción y después vuelve a TYPICAL. El plan más pesado encabeza la lista; se conservan como máximo 100 planes y una consulta con más de 10.000 filas se ejecuta una segunda vez para poder recorrerlas todas (las instrucciones que modifican no se repiten nunca). En PostgreSQL, MySQL, MariaDB y los demás motores que miden un plan, el interruptor vale solo para las consultas de lectura, que se ejecutan dos veces.

En el menú de las funciones de ejecución, «Guardar el plan…» conserva el plan con la conexión y la versión del servidor, quitando si quieres los valores escritos en la consulta; con SQL Server también se puede guardar el archivo XML del motor. «Abrir un plan…» lo reabre sin conexión: con un plan fijado se abre la comparación, con las diferencias de filas, tiempos y propiedades.

La pestaña «Diagrama» muestra las mismas operaciones como recuadros unidos, con
líneas más gruesas donde pasan más filas. Las flechas del teclado llevan al
padre, a la hija y a las hermanas; hay zoom, búsqueda, «Más costosa» y
exportación a PNG. Los avisos y el coste se leen como texto y borde. Si
seleccionas varias instrucciones, el plan estimado tiene un diagrama para cada
una, con su peso.

En SQL Server «Plan en vivo», en el menú del editor y en el monitor de sesiones,
lee desde una conexión aparte las filas de cada operación mientras la consulta
se ejecuta. Requiere el permiso VIEW SERVER STATE. Cerrar la ventana detiene las
lecturas, no la consulta.

<a id="consigli-per-una-query"></a>

### Consejos para una consulta

El consejero lee el plan y dice con palabras sencillas por qué una consulta
es lenta y qué hacer. Lee los planes de PostgreSQL y de Oracle.

1. Pon el cursor en la sentencia.
2. Elige **Editor SQL › Consejos para esta consulta…**, o la misma opción
   en el menú del botón derecho. Se abre también desde **Consultas
   lentas**, con «Consejos».
3. La ventana lee el plan sin ejecutar la consulta y muestra una tarjeta
   por problema:
   - **Tabla leída entera**: una tabla grande leída entera para quedarse
     con pocas filas;
   - **Estimación errónea**: la base de datos esperaba un número de filas
     muy distinto del real;
   - **Ordenación en disco**: la memoria no ha bastado;
   - **Join que repasa las mismas filas**: un join anidado sin un índice
     en la columna del join.

Donde un índice ayudaría, la tarjeta muestra su sentencia y una
estimación. Si en la base de datos está instalada la extensión `hypopg`,
el índice se prueba sin crearlo: la tarjeta indica cuánto baja el coste
estimado y cuánto ocuparía el índice, o bien que la base de datos no lo
usaría. Sin `hypopg` la estimación sale de las filas leídas y conservadas.

Las estimaciones erróneas y las ordenaciones en disco solo se ven
midiendo: «Medir ejecutando la consulta» la ejecuta de verdad, tras una
confirmación, y solo vale para las consultas que leen.

En Oracle, medir ejecutando la consulta recoge las estadísticas de la última ejecución (`V$SQL_PLAN_STATISTICS_ALL`) y señala también estimaciones erróneas y ordenaciones en disco; hace falta SELECT sobre `V_$SESSION` y `V_$SQL_PLAN_STATISTICS_ALL`. Los índices solo se prueban con la prueba de un índice invisible, descrita más adelante. El número de filas viene de las estadísticas: si una tabla no las tiene, recógelas; si no, una lectura completa puede no señalarse.

Con SQL Server el consejero lee el plan en XML, también desde **Consultas lentas** y para la optimización con IA. Además señala operadores costosos, conversiones implícitas, estadísticas ausentes, comparaciones volcadas a disco (solo al medir) y los índices que el plan da por ausentes. «Índices ausentes del servidor» lee las vistas del servidor: une las sugerencias parecidas, las compara con los índices existentes, dice cuándo basta con ampliar uno y desde cuándo valen los contadores, que se reinician al reiniciar. Hace falta el permiso `VIEW SERVER STATE`. Las sugerencias no eligen el mejor orden de columnas ni cuentan el coste en las escrituras.

Una reescritura, por ejemplo `NOT IN` con una subconsulta que se convierte
en `NOT EXISTS`, aparece como diferencia. «Proponer en el editor» la lleva
sobre la sentencia: entra en el texto solo si la aceptas con Tab. Lee la
advertencia sobre los `NULL` antes de aceptarla.

Además de `NOT IN`, el consejero propone `IN` a `EXISTS` o a `JOIN`, `EXISTS` a `IN` y `OR` a `UNION ALL`, y dice la regla de cada variante; `NOT IN` se marca como equivalencia no segura. «Comparar tiempos» pone junto a la original las variantes y la que escribas en «Variante escrita a mano», quita las que tienen el mismo plan y abre la prueba de tiempos, que solo ejecuta lecturas y solo tras confirmar.

El consejero nunca ejecuta una propuesta. «Abrir en el editor» abre la
sentencia en un editor, y la ejecutas tú. Desde cada tarjeta se pasa al
**Análisis de índices** de la tabla.

El análisis propone quitar un índice solo cuando otro hace con seguridad lo
mismo: mismas columnas, misma condición `WHERE`, mismas opciones. Dos
índices únicos con condiciones distintas se quedan los dos. Si la base de
datos no dice lo suficiente de un índice, el análisis no lo propone.

Un índice «Nunca usado» no tiene lecturas registradas, pero si es el último que
sostiene una clave foránea el análisis no lo propone: volvería a hacer falta
enseguida.

El consejero también propone calcular antes, con un `LEFT JOIN`, una subconsulta agregada que se repite en cada fila. Con SQL Server y Oracle, la comparación de tiempos añade las variantes con hints y conserva solo las de plan distinto. Cuando se lee entera una tabla muy grande, una ficha puede proponer valorar un índice de columnas, una vista materializada o indizada o una partición, con un script por completar: nunca se ejecuta solo, y donde hace falta una opción de pago aparece solo después de declarar que tienes la licencia.

<a id="storia-delle-query"></a>

### Historial de consultas

Con SQL Server 2016 y posteriores y con Azure SQL, **Administración → Historial de consultas…** (también desde **Consultas lentas**) lee el historial que el servidor conserva en Query Store. Arriba está el estado: si la recogida está activada, desactivada o en solo lectura y por qué, el espacio usado y el periodo cubierto.

- **Activar y ajustar…** y **Vaciar el historial…** muestran el SQL y lo ejecutan solo tras la confirmación; en conexiones de solo lectura solo se puede consultar. Si se agota el espacio, **Proponer el script…** lo duplica y reactiva la recogida.
- **Clasificación**: en un periodo elegido, por duración, CPU, lecturas, escrituras, memoria o ejecuciones, como total, media o máximo. Se busca por texto o identificador y se ven solo las consultas de tiempos muy variables o solo las que sigues; la lista de seguidas queda en el equipo y contiene solo identificadores.
- **Consumo en el tiempo**: donde no hay datos la línea se interrumpe y el tramo aparece debajo. Un clic en un punto elige ese intervalo y con Mayús lo amplía.
- **Esperas** (desde 2017): las categorías en el tiempo y las consultas que las causan.
- **Evolución y planes** de una consulta (doble clic): los planes usados, cuándo cambió el más usado y dos planes lado a lado.

La pestaña **Uso de los índices** muestra para cada índice búsquedas, recorridos, lecturas a la tabla, actualizaciones y desde cuándo se observa, en la medida en que el motor los cuenta (PostgreSQL, SQL Server, MySQL, MariaDB y Oracle). También en Oracle los índices sin accesos se proponen como «Nunca usado».

<a id="storia-delle-prestazioni"></a>

### Historial de rendimiento

En el menú **Administración** de una conexión Oracle, **Historial de rendimiento…** muestra lo que ocurrió antes. La primera vez Deer Client pregunta si la base de datos tiene la licencia Diagnostics Pack: sin un sí no lee ninguna vista que la requiera y usa solo Statspack, que debe estar ya instalado. La elección se guarda por conexión, se cambia o revoca con **Cambiar fuente…**, y la política del administrador puede prohibirla.

- Arrastra sobre la línea temporal para elegir el intervalo, o usa las dos listas. Un intervalo que atraviesa un reinicio se rechaza.
- **Informe** muestra el informe AWR del servidor o, con Statspack, un resumen de los totales; **Guardar…** lo escribe en un archivo.
- **Comparación** pone dos intervalos uno al lado del otro, por segundo, con las diferencias de tiempo primero.
- Con licencia, **Actividad de las sesiones** agrupa las muestras por espera, consulta, usuario, programa y objeto, filtra en cada paso y abre el plan de aquel momento.
- Con licencia, **Diagnóstico automático** inicia ADDM y lee sus resultados, y un intervalo se puede proteger como referencia. Cada comando se muestra antes y pide confirmación; en solo lectura no está.

<a id="errori"></a>

### Errores

![Un error señalado en el editor](assets/error-light.png)

Cuando una sentencia falla:
- la sentencia queda subrayada, y la posición del error se señala si la
  base de datos la indica;
- el margen señala la línea;
- la pestaña «Salida» muestra el mensaje de la base de datos, después de ✗.

<a id="controllo-del-t-sql"></a>

### Comprobación del T-SQL

Con una conexión SQL Server el editor señala mientras escribes los errores seguros y dice qué esperaba. Reconoce los lotes separados por `GO`, los bloques, las variables y las tablas temporales del script. También lee la estructura de consultas, modificaciones, instrucciones de definición y código procedimental; una forma que no conoce no es un error. El servidor puede rechazar algo que no se señala.

- Una variable no declarada, o usada después de un `GO`, se subraya donde está.
- Una instrucción de forma desconocida solo tiene la nota «forma no reconocida».
- **Ejecución › Comprobar en el servidor** envía el script por una conexión aparte con `SET PARSEONLY ON`: no ejecuta nada y los errores vuelven a las líneas.
- El servidor comprueba solo la sintaxis, no los nombres de los objetos.
- Un script que contiene `PARSEONLY`, `NOEXEC` o `FMTONLY` no se envía. Si la respuesta tarda, «Cancelar» cierra esa conexión.

<a id="simulazione"></a>

### Simulación

Con la Simulación encendida, lo que ejecutas en el editor no llega a la base de datos: responde un mundo simulado, con filas falsas pero coherentes que un modelo de IA en este equipo inventa solo a partir del esquema de las tablas. Sirve para probar consultas en una base de datos de producción sin ver sus datos, para demos y formación, para escribir consultas antes de tener datos y para compartir capturas.

- Se enciende por conexión con «Simulación» en la barra del editor, o desde Base de datos › Simulación › Simulación de la conexión; vale para todas las pestañas de la conexión y nunca se enciende sola.
- La pestaña muestra la marca SIM y una franja morada, el aviso está sobre el editor, y resultados, historial, exportaciones y copias se marcan «simulado».
- `INSERT`, `UPDATE`, `DELETE` y el DDL solo cambian el mundo simulado, y el `SELECT` siguiente lo ve; «Reiniciar simulación» empieza de cero, «Apagar» vuelve a la base de datos real.
- El modelo recibe el esquema y las filas ya simuladas, nunca datos de la base de datos, y se ejecuta en este equipo.
- Si no has elegido otra cosa, las filas las inventa el modelo interno, Deer AI SQL, el mismo de «Corregir». La primera vez la aplicación pregunta si quieres descargarlo; si dices que no, la simulación sigue encendida y el aviso ofrece «Descargar modelo». El aviso también indica cuándo el modelo se descarga o se inicia, con «Cancelar».
- El modelo interno está entrenado para SQL, no para inventar datos: las filas pueden ser poco realistas. Las claves y las referencias entre tablas las asigna la aplicación, y una tabla con muchas columnas recibe menos filas.
- En «Ajustes…» eliges entre el modelo interno y un servicio tuyo en este equipo (con Ollama `http://localhost:11434/v1`) con su modelo, las filas por tabla y la semilla. Un servicio ya configurado sigue en uso.

Los números de una tabla son estimados: la simulación lee del catálogo cuántas filas tiene de verdad la tabla (en SQLite hace falta `ANALYZE` en la base de datos, fuera de la simulación) y lleva a esa escala `COUNT(*)` sobre una sola tabla, con o sin `WHERE`, y las filas afectadas por `UPDATE` y `DELETE`. La cuadrícula y la salida muestran «≈ estimadas» junto al número de la muestra, y la salida dice una vez por tabla de qué estadística viene la estimación. Los joins, `GROUP BY`, las sumas y otras agregaciones siguen en la escala de la muestra, y el texto lo indica; sin estadísticas (un motor que no las ofrece, una tabla nunca analizada) todos los números son de la muestra. Un `INSERT` cuenta una fila cada vez, y «Reiniciar simulación» empieza de cero.

Una consulta que el mundo simulado no sabe ejecutar, porque usa una función solo del motor real, la resuelve el modelo con las filas simuladas: la salida lo indica, y los totales pueden ser menos precisos. Una respuesta del modelo que no respeta el esquema se reintenta una vez, luego aparece un error: nunca datos incoherentes.

<a id="controllo-del-codice"></a>

### Revisión del código

«Herramientas ▸ Revisión del código…» busca errores ocultos en PL/SQL. El código solo se lee, no se ejecuta.

- Elige las fuentes: «Leer objetos» para el esquema de la conexión (puedes seleccionar solo algunos), o «Carpeta…» para archivos.
- «Analizar» muestra los hallazgos con su riesgo, las métricas (líneas, complejidad, profundidad) y lo que no se pudo analizar, con la línea.
- Para ignorar un hallazgo escribe `-- lint:ignore regla: motivo` en su línea o en la anterior. Sin motivo no vale.
- En la pestaña «Reglas» se desactivan reglas, se leen los ejemplos, se escriben reglas propias de texto o estructura probándolas al momento y se guarda el conjunto en un archivo para el equipo.
- «Guardar base…» fija los hallazgos de hoy; «Solo nuevos desde…» muestra solo lo añadido, aunque las líneas se hayan movido.
- «Informe HTML…» guarda hallazgos y métricas en el equipo. En la línea de órdenes está `analyze`.
- En la pestaña «Planes», «Revisar los planes estimados» pide al servidor el plan de las instrucciones SQL del código y señala recorridos completos y productos cartesianos, sin ejecutarlas.

<a id="trovare-e-sostituire"></a>

### Buscar y reemplazar

1. Pulsa Cmd+F (Ctrl+F) para buscar, Cmd+Alt+F (Ctrl+Alt+F) para reemplazar.
2. Escribe el texto. Las opciones son «Coincidir mayúsculas y minúsculas»,
   «Palabra completa» y «Expresión regular».
3. Intro va al siguiente, Mayús+Intro al anterior. También valen F3 y
   Mayús+F3.
4. «Reemplazar» cambia el resultado actual, «Reemplazar todo» todos.
5. Esc cierra la barra.

Cmd+L (Ctrl+L) va a una línea. Cmd+Alt+O (Ctrl+Alt+O) muestra el «Esquema
del script»: la lista de las sentencias. Un clic lleva a la sentencia.

<a id="righe-blocchi-segnalibri-e-macro"></a>

### Líneas, bloques, marcadores y macros

Los gestos están en el menú contextual del editor, **Líneas y bloques**. Cada uno se deshace con un solo Deshacer.

- Tab y Mayús+Tab sangran y devuelven las líneas seleccionadas; al cambiar de línea la sangría es automática.
- Alt+Arriba y Alt+Abajo mueven líneas, Alt+Mayús+Abajo las duplica.
- Cmd/Ctrl+Alt+J pliega o despliega un bloque, un comentario, una instrucción o una zona entre `-- region` y `-- endregion`. Al ejecutar, el texto oculto también se ejecuta y vuelve a verse.
- Cmd/Ctrl+Mayús+B salta entre el inicio y el final de BEGIN, IF, LOOP y CASE; Cmd/Ctrl+Alt+W envuelve las líneas en un bloque válido para el dialecto.
- Cmd/Ctrl+F2 pone un marcador, F4 y Mayús+F4 los recorren; Cmd/Ctrl+Alt+1…9 pone los numerados y Cmd/Ctrl+1…9 vuelve a ellos. Marcadores y pliegues se conservan con la pestaña.
- Cmd/Ctrl+Alt+R graba una macro y Cmd/Ctrl+Alt+P la repite. Una macro escribe y mueve el cursor, nunca ejecuta.
- Una macro se guarda con nombre y atajo («Guardar macro…», «Macros guardadas…»). Cmd/Ctrl+Alt+M abre la biblioteca de plantillas por tipo de objeto, con búsqueda: se insertan con Intro o arrastrándolas. «Alias preferidos…» indica al autocompletado qué alias usar en cada tabla.
- **Copiar como cadena** prepara la consulta para Java, C#, Python o JavaScript; **Pegar la consulta desde código** hace lo contrario.

Una plantilla puede pedir valores escritos como `<nombre, tipo, valor>`: aparecen al expandirla o con **Rellenar los parámetros de la plantilla**. En **Preferencias › Escritura** se desactivan la sangría automática y el resaltado de bloques y se escriben las sustituciones automáticas. En las ventanas de favoritas e historial, **Exportar…** e **Importar…** trabajan sobre las entradas elegidas.

<a id="modelli"></a>

### Plantillas

Una plantilla es una abreviatura que se expande: escribe `sel` y pulsa Tab.
Las predeterminadas son `sel`, `selw`, `selc`, `dist`, `ord`, `cnt`, `ins`,
`upd`, `del`, `join`, `ljoin`, `grp`, `cte`, `case`, `exists` e `in`.

Para gestionarlas elige **Editor SQL › Plantillas SQL…**. Cada plantilla
tiene «Abreviatura», «Descripción» y «Texto». En el texto valen `${table}`,
`${column}` y `${cursor}`, donde va el cursor; `$$` escribe `$`. Pulsa
«Guardar». «Restaurar valores predeterminados» recupera las iniciales.

<a id="cronologia-script-e-file"></a>

### Historial, scripts y archivos

**Historial.** Cada consulta ejecutada pasa al historial. Elige
**Base de datos › Historial de consultas…** (Cmd+Mayús+H, Ctrl+Mayús+H),
filtra con «Buscar en el texto de la consulta» y haz doble clic para
recuperar la consulta en el editor. «Borrar» lo elimina entero, y no se
puede deshacer.
**Base de datos › Registro de consultas** (Cmd+Mayús+L, Ctrl+Mayús+L)
muestra las consultas de esta sesión de trabajo, con duración y filas. Cada sentencia
ocupa una línea; la sugerencia la muestra tal como está escrita, hasta
2.000 caracteres.

**Scripts.** La pestaña «Scripts» del panel lateral enumera los archivos
`.sql` de la carpeta de scripts. Un doble clic abre un archivo. Los botones
crean un script o una carpeta. El botón derecho ofrece «Renombrar…» y
«Eliminar», que mueve el archivo a la papelera. La carpeta se elige en
**Preferencias › Scripts**: vacía, es la carpeta `scripts` de los datos de
la aplicación.

**Archivos.** **Archivo › Abrir archivo SQL…** (Cmd+O, Ctrl+O) abre un
archivo; **Archivo › Archivos recientes** enumera los diez últimos. Se
guarda con «Guardar» (Cmd+S, Ctrl+S), «Guardar como…» y «Guardar todo». Una
pestaña con cambios sin guardar lleva un punto en el título, y al cerrarla
pregunta «Guardar», «No guardar» o «Cancelar». Al cerrar varias pestañas a la
vez, con «Cerrar todas las pestañas» o al cerrar una ventana adicional, la
pregunta es una sola, con la lista. «Guardar» en un script sin archivo pregunta
dónde; si renuncias, o si la escritura falla, la pestaña sigue abierta. Las
consolas no preguntan. Al salir, los scripts de la ventana principal no
preguntan: vuelven al abrir de nuevo la aplicación.
El punto se queda hasta que el archivo está escrito. Si cierras la aplicación
mientras una escritura no termina, a los pocos segundos dice qué archivos son
y pregunta si salir de todos modos: al salir pueden quedar incompletos. Las
pestañas de la ventana principal vuelven con su texto, pendiente de guardar,
al abrirla de nuevo.

Para el autoguardado escribe los segundos en **Preferencias › Editor**,
«Autoguardado (segundos)». 0 no guarda nunca solo. Vale para los scripts
abiertos que tienen un archivo y cambios: una pestaña sin cambios no se escribe,
ni sola ni con «Guardar todo».

**Archivos cambiados desde fuera.** La pestaña recuerda cómo era el archivo
cuando lo leyó o lo guardó, también al volver a abrir la aplicación. Si otro
programa u otra pestaña lo ha cambiado, borrado o movido, el autoguardado no lo
toca, y sobre el editor aparece un aviso. «Guardar» y «Guardar todo» preguntan si
sobrescribirlo, o volver a crearlo; con «Cancelar» el archivo queda como está y
los cambios siguen en la pestaña. Un archivo reescrito con el mismo contenido no
cuenta. Si el archivo no se puede leer para comprobarlo, el
autoguardado no lo escribe y el aviso lo dice. Si el archivo no se
puede escribir, un solo aviso dice el motivo y el autoguardado sigue intentándolo. La pestaña no vuelve a leer el archivo por sí sola: para conservar los
dos textos usa «Guardar como…» con otro archivo.

«Dejar como estaba» deshace un UPDATE o un DELETE ya confirmado. Se activa por conexión desde «Copias de restauración…», eligiendo filas, espacio y duración máximos: antes de un UPDATE o DELETE sobre una sola tabla con clave primaria, y antes de guardar la cuadrícula, las filas afectadas se copian cifradas en el equipo. Si la copia no es posible se avisa antes de ejecutar. Desde el historial o la ventana de copias, «Dejar como estaba…» compara las filas actuales, marca las cambiadas por otros y abre el script en el editor sin ejecutarlo. No se restauran los efectos en cascada y de triggers, las columnas calculadas, las filas por encima del límite ni las filas insertadas; en SQL Server y SQLite las filas no se bloquean durante la copia.

<a id="git-oggetti-e-file"></a>

### Git, objetos y archivos

El menú **Git** del panel «Scripts» clona o crea un repositorio, crea y cambia
de rama, muestra el historial del archivo elegido (diferencias con el último
commit o entre dos revisiones, vuelta a una versión) y fusiona dos archivos,
con o sin una versión de partida. Las credenciales quedan en git: una
dirección con contraseña se rechaza. Antes de cambiar de rama avisa si hay
editores sin guardar.

Para vincular un esquema a una carpeta, clic derecho en el esquema, «Vincular
a una carpeta del repositorio…». Cada vista, procedimiento, función, trigger o
package tiene su archivo; la ventana indica si es igual, cambiado en la base
de datos, en el archivo o en ambos, y lleva el cambio en un sentido u otro
tras mostrar las diferencias. Hacia la base de datos el SQL solo se ejecuta
con «Ejecutar». Tras guardar desde la página de código fuente propone Lo mismo tras un CREATE o ALTER correcto en el editor. También tablas, secuencias, sinónimos y tipos tienen su archivo, pero los que ya existen se modifican a mano.
actualizar el archivo y preparar el commit.

En la página de código fuente de un esquema vinculado, «Estoy trabajando en
esto» escribe un aviso con caducidad, «Liberar» lo quita. Avisa y no bloquea;
los colegas lo ven tras el commit y el envío.

En el archivo de proyecto `deer-client.project.json` las entradas
`disabledRules`, `format` y `snippets` llevan reglas, formato y fragmentos: al
abrir el proyecto se pregunta si adoptarlos.

<a id="notebook-sql"></a>

### Notebook SQL

Un notebook pone en un solo archivo consultas, texto y gráficos: útil para
un informe que se rehace cada mes o para pasar una investigación a un
compañero.

**Crear y abrir.** **Archivo › Nuevo notebook SQL** abre un notebook en una
pestaña, con una celda de texto y una celda SQL sobre la conexión elegida
en el navegador. **Archivo › Abrir notebook…** abre un archivo `.deernb`;
también se encuentran en la página de inicio y en los archivos recientes.
El botón «Guardar el notebook» guarda; «Más › Guardar como…» elige otro
archivo.

Los notebooks de la ventana principal vuelven al abrir de nuevo la aplicación,
también los que nunca se guardaron y también tras un cierre repentino: al salir
no se pregunta si guardarlos. Los cambios vuelven pendientes de guardar, sin
los resultados de las celdas que no están en el archivo.

**Celdas.** «Añadir» pone una celda debajo de la elegida:
- **Celda SQL**: el editor con resaltado y autocompletado (Ctrl+Espacio).
  Cada celda elige su conexión y tiene un nombre (`q1`, `top`…).
  «Ejecutar» o Ctrl+Intro ejecuta la celda; el resultado queda debajo.
- **Celda de texto**: Markdown (títulos con `#`, **negrita**, *cursiva*,
  `código`, listas, citas, bloques ```` ``` ````, enlaces `https://`).
  «Editar» pasa al texto, un doble clic también; se lee tal como se
  dibuja.
- **Celda de gráfico**: en «Datos de» elige una celda SQL; tipo, eje X,
  valores y función son los del panel «Gráfico» de la cuadrícula.

Las flechas mueven una celda, la papelera la elimina.

**Ejecutar.** «Ejecutar todo» ejecuta las celdas SQL desde arriba;
«Ejecutar desde aquí» empieza en la celda elegida; el cuadrado detiene. En
el primer error se detiene, salvo con «Continuar tras un error». Una
sentencia que modifica la base de datos se muestra en una ventana y solo
se ejecuta si confirmas. Abrir un notebook no ejecuta nada: ves los
resultados guardados, con su fecha.

**Variables.** `${top.nome}` en una celda se convierte en el valor de la
columna `nome` en la primera fila de la celda `top`, ya como literal SQL:
un número tal cual, un texto entre comillas simples. Escribe, por tanto,
`WHERE nome = ${top.nome}`, sin comillas: dentro de un
texto o un nombre entre comillas, o de un comentario, `${…}` se queda como
está. Si el texto supera los 2000
caracteres, el archivo solo guarda una vista previa que termina en «…».
Al abrir de nuevo el notebook, vuelve a ejecutar la celda `top` antes de
usar un valor enmascarado o abreviado.

**Qué queda en el archivo.** El archivo es JSON legible, con los campos
siempre en el mismo orden: va bien con Git. Para cada celda SQL están la
fecha, las filas leídas y las primeras filas del resultado; «Filas
guardadas» indica cuántas (0 para guardar solo fecha y recuento). Los
valores de las columnas marcadas en «Datos sensibles» de la conexión se
guardan como `•••`. Las contraseñas no están nunca: la conexión es una
referencia al perfil, que en otro equipo se encuentra por nombre.
El límite solo afecta al archivo: tras una ejecución, la cuadrícula y los
gráficos usan todas las filas leídas (como máximo 1000 por celda); al volver
a abrir muestran las guardadas.

**Exportar.** «Exportar › HTML» escribe un solo archivo, con el estilo y
los gráficos dentro; «Exportar › PDF», un PDF A4. En el PDF los caracteres
que no son del alfabeto latino se convierten en `?`.

<a id="blocchi-dei-ddl"></a>

### Bloqueos de DDL

Antes de un `ALTER TABLE`, `CREATE INDEX`, `DROP INDEX`, `DROP TABLE` o `TRUNCATE`, deer client dice qué se bloqueará, si la tabla se reescribirá, su tamaño y cuántas sesiones la usan, cuando el servidor lo indica. En entornos protegidos se abre una ventana; en los demás el aviso va a la salida. Hay reglas para PostgreSQL y SQL Server; en otros casos el efecto es desconocido.

La variante que bloquea menos y la espera máxima son SQL propuesto: se abre en un editor nuevo y solo se ejecuta si lo ejecutas tú. El mismo aviso aparece en el diseñador de tablas y en la comparación de esquemas. Para SET NOT NULL (PostgreSQL 12 o posterior) y para claves primarias y únicas es una secuencia de pasos que se confirman uno a uno; en SQL Server las claves proponen ONLINE = ON.

<a id="5-risultati-e-dati"></a>

## 5. Resultados y datos

Las filas se ven en la pestaña «Resultados» de un editor y en la página
«Datos» de una tabla. La cuadrícula es la misma: cambia dónde se ordenan y
se filtran las filas.

![La cuadrícula de datos](assets/grid-light.png)

<a id="pagine"></a>

### Páginas

Las filas llegan por páginas: normalmente de 200.
- «Cargar más filas» lee la página siguiente.
- «Cargar todo» las lee todas, una página tras otra. Si ya son muchas pide
  confirmación. «Detener» lo para.

El resumen bajo la cuadrícula indica cuántas filas hay cargadas y si hay
más. Los tamaños están en **Preferencias › Resultados**: «Filas por página»
y «Filas por acceso al servidor (fetch size)».

En la misma página eliges cómo muestran las celdas las fechas, con «Formato de
fecha» y «Formato de fecha y hora», y cuánto texto, con «Máximo de caracteres
por celda». Solo cambia lo que se ve: el panel «Valor», la copia, los filtros,
las modificaciones y las exportaciones usan el valor entero, tal como se leyó.
Si el valor tiene un desfase horario y el formato no lo escribe, queda al final.

Al desplazarte, cuando llegas a unas tres cuartas partes de las filas
cargadas, la página siguiente se lee sola, por adelantado, de una en una.
No ocurre si las filas están ordenadas o filtradas en la cuadrícula. La
primera página llega con un solo acceso al servidor; al seguir
desplazándote el cliente pide más filas por acceso, y «Filas por acceso al
servidor» sube ese tope.

Cuando las filas cargadas superan la «Memoria máxima por resultado (MB)»
(normalmente 256 MB estimados; 0 quita el límite) la carga automática se
detiene, el resumen lo indica y el botón pasa a ser «Cargar de todos
modos»: lee la página siguiente y sube el límite para ese resultado.

En la página «Datos», con un orden elegido, o en una vista o una tabla sin
clave primaria, la cuadrícula se detiene en 5.000 filas. Si hay más, el
resumen lo indica, y «Volver a leer sin límite» lee los datos desde el
principio: después «Cargar todo» llega hasta la última fila.

Límite: si ejecutas otra sentencia en la misma conexión, el cursor del
resultado anterior se cierra. Para cargar más filas vuelve a ejecutar la
consulta.

<a id="ordinare-e-filtrare"></a>

### Ordenar y filtrar

En la página «Datos», el orden y el filtro se hacen **en el servidor**:

1. Escribe una condición en el campo `WHERE` y un orden en `ORDER BY`.
2. Pulsa «Aplicar», o Intro. El botón con la X quita el filtro y el orden.
3. Como alternativa, haz clic en el encabezado de una columna. Mayús+clic
   añade un orden secundario.

Para filtrar desde una celda: botón derecho, «Filtrar», y después la
condición. Las condiciones son `=`, `<>`, `>`, `<`, `>=`, `<=`, `IS NULL`,
`IS NOT NULL`, `LIKE` e `IN` con los valores seleccionados. La condición
se añade con `AND` a lo que haya en el campo `WHERE` (que va entre paréntesis
si contiene un `OR`) y los datos se vuelven a leer. «Quitar filtro» quita las
condiciones elegidas desde las celdas; lo que escribiste a mano se queda. Si
una condición es errónea, siguen las filas anteriores y el error aparece
debajo del campo.

![El filtro desde una celda](assets/filter-light.png)

En la pestaña «Resultados» de un editor, el orden y el filtro valen **solo
sobre las filas ya cargadas**: el clic en el encabezado, el menú «Filtrar» y
el campo «Filtrar filas cargadas». Para ordenar o filtrar todas las filas
cambia la consulta.

<a id="rileggere-i-dati"></a>

### Volver a leer los datos

F5, «Actualizar los datos» del menú «Base de datos» o el botón con el mismo
nombre en la barra de la página «Datos» vuelven a leer las filas. Se conservan
el filtro, el orden, las columnas y la celda elegida; si esa fila ya no
existe, no queda ninguna celda elegida. Con cambios sin guardar el cliente
pregunta antes.
Mientras se está guardando, los cambios no se pueden descartar: para cerrar,
reordenar o volver a leer hay que esperar el resultado.

Después de «Importar CSV…» y «Datos de prueba», la página «Datos» abierta en
esa tabla se vuelve a leer sola, si no tiene cambios pendientes.

En un editor SQL, F5 vuelve a ejecutar la consulta del resultado mostrado. Una
sentencia que escribe nunca se repite así: ejecútala de nuevo desde el editor.

<a id="modificare-le-righe"></a>

### Modificar las filas

En la página «Datos» de una tabla:

1. Modifica una celda. «Añadir fila», «Duplicar fila» y «Eliminar fila»
   trabajan sobre las filas. El botón derecho ofrece «Establecer NULL»,
   «Establecer DEFAULT» y «Pegar filas».
   Tab confirma la celda y abre la siguiente, Mayús+Tab la anterior; al final
   de la fila se pasa a la fila siguiente. En una fila nueva las columnas que
   rellena la base de datos (claves automáticas, columnas calculadas) muestran
   `[DEFAULT]`: déjalas así y el valor lo da la base de datos.
   «Duplicar fila» copia cada valor tal cual, también los NULL y los textos
   largos; si un valor no se puede leer entero, pregunta antes de dejarle el
   predeterminado. En las columnas de texto un `[NULL]` o un `[DEFAULT]` escrito
   a mano es texto: para la palabra de la base de datos usa el botón derecho.
   En la lista de un array, para cambiar un elemento NULL por un texto vacío
   escribe cualquier texto, pulsa Intro, vuelve a abrirlo y bórralo.
   Si las filas pegadas tienen más campos que columnas la cuadrícula, el cliente
   pregunta dónde va cada uno: elige cuáles conservar o cancela.
   Si la primera fila se parece solo en parte a los nombres de las columnas,
   pregunta si es un encabezado o un dato.
2. Pulsa «Mostrar SQL» para ver las sentencias que ejecutará el guardado.
3. Pulsa «Guardar». «Revertir» lo descarta todo, y Ctrl+Z recupera los cambios
   descartados. Los dos botones solo están activos cuando hay cambios que
   guardar.

Un guardado correcto se indica con un aviso abajo a la derecha, que desaparece
solo. Un error se queda en una ventana.

Cómo funciona el guardado:
- todos los cambios van en una sola transacción, si la base de datos las tiene;
- antes de escribir vuelve a leer las filas que va a cambiar. Si una ha cambiado
  desde que la leíste, o si su clave es ahora de otra fila, dice qué valor es
  distinto y pregunta antes de sobrescribirlo;
- cada `UPDATE` y cada `DELETE` debe afectar exactamente a una fila. Si no
  es así, no se aplica ningún cambio y el mensaje indica cuál;
- en los entornos protegidos pide confirmación;
- en commit manual la transacción queda abierta: confirma con Commit o
  deshaz con Rollback, arriba a la derecha en la pestaña.

Límite: una tabla sin clave, o con una clave que admite duplicados como la de
ClickHouse, muestra «Sin clave: solo se pueden añadir filas».

<a id="effetto-a-catena-di-un-delete"></a>

### Efecto en cascada de un DELETE

Antes de borrar puedes elegir «Mostrar el efecto en cascada»: en el menú del editor o de la cuadrícula, en «Mostrar SQL» y en las ventanas de confirmación. Un árbol indica las filas eliminadas en cascada, las referencias puestas a nulo, las restricciones que harían fallar la instrucción y los triggers que pueden dispararse, cuyo efecto no se calcula. Solo lee; si un límite detiene el recuento escribe «al menos N» o «no contado». Vale para un DELETE sobre una sola tabla; las claves virtuales no cuentan. También sigue los efectos de SET NULL y SET DEFAULT sobre las claves que referencian las columnas cambiadas, según su regla de actualización, y marca como bloqueante un valor predeterminado literal sin fila referenciada.

<a id="quando-un-risultato-sql-è-modificabile"></a>

### Cuándo se puede modificar un resultado SQL

El resultado de un editor se modifica como la página «Datos» solo si:
- la conexión no es de solo lectura;
- la consulta lee una sola tabla, sin joins, agrupaciones, uniones ni
  `DISTINCT`;
- la tabla tiene una clave primaria que identifica una sola fila (la de
  ClickHouse es el orden y admite duplicados: allí la cuadrícula añade filas
  en la página «Datos», pero no las modifica ni las elimina);
- todas las columnas de la clave están en el resultado.

```sql
SELECT id, nome FROM clienti WHERE id < 100;                                   -- sí
SELECT c.nome, o.importo FROM clienti c JOIN ordini o ON o.cliente_id = c.id;  -- no
```

Cuando no se puede, la cuadrícula queda en solo lectura e indica por qué.

La tabla es la que la sesión leyó en ese momento: un nombre sin esquema sigue el
`search_path` (o el esquema activo), y un nombre sin comillas se lee como lo lee la
base de datos. Si no se sabe con certeza, el resultado queda en solo lectura.

<a id="valore-record-calcoli-e-gruppi"></a>

### Valor, registro, cálculos y grupos

Los botones sobre la cuadrícula abren los paneles:

| Botón | Qué hace |
| --- | --- |
| «Valor» | Muestra el valor de la celda como texto, JSON, XML, hexadecimal, imagen (PNG, JPEG, GIF, BMP) o páginas de un PDF. Si la cuadrícula se puede modificar, «Aplicar» escribe el valor cambiado y «Establecer NULL» lo pone a NULL. |
| «Registro» | Muestra la fila seleccionada en vertical, con un filtro sobre las columnas. |
| «Calcular» | Recuento, distintos, NULL, suma, media, mínimo y máximo de las celdas seleccionadas. |
| «Agrupar» | Recuento y sumas por grupo, sobre una o varias columnas. |
| «Texto» | El resultado como texto en columnas. |
| «Columnas» | Nombre, tipo y propiedades de las columnas del resultado. |

Un clic en un BLOB, un CLOB o un texto cargado solo en parte abre «Valor» por sí
solo. Si cierras el panel, los clics no lo vuelven a abrir hasta el próximo
inicio: usa el botón o Mayús+Intro. «Vista previa con un clic en BLOB y CLOB», en
el menú «Vista» de la cuadrícula, vuelve a activar el clic, o lo desactiva para
siempre.

Un PDF se reconoce por el contenido, no por el nombre de la columna. Se ve una
página cada vez: adelante y atrás, zoom, «Ajustar al ancho». Con el foco en la
página valen también Re Pág, Av Pág, `+`, `-` y `0`.

Para un valor binario, el botón derecho ofrece «Cargar desde archivo…» y
«Guardar en archivo…».

En una columna de texto, el archivo de «Cargar desde archivo…» debe ser UTF-8
válido: si no, no se carga y la celda queda como estaba.

Límites:
- los cálculos y los grupos valen sobre las filas cargadas, no sobre todas
  las de la consulta;
- un texto largo se ve por partes, con «Parte anterior» y «Parte siguiente»;
  aplicar y guardar en archivo toman el texto entero. Con emojis, signos
  combinantes o escrituras de derecha a izquierda las partes son más pequeñas, y
  las líneas muy largas se parten solo para mostrarlas: esos saltos no entran en
  el valor ni en la copia;
- a partir de dos millones de caracteres el texto se muestra truncado y en solo
  lectura;
- un archivo de más de 16 MB no se carga en la cuadrícula;
- un PDF o una imagen se dibujan hasta 32 MB, y solo si el valor está entero. Un
  valor de más de 64 KB se vuelve a leer de su fila: hace falta una clave y, en un
  resultado SQL, una sola tabla con la clave entre las columnas;
- un PDF dañado o protegido con contraseña se muestra en hexadecimal. Un PDF sin
  sus fuentes se dibuja con fuentes parecidas; las imágenes JPEG 2000 y JBIG2 y
  los degradados de malla dentro de un PDF no se ven.

**Pivot.** En el menú de análisis de la rejilla elige filas, columnas y uno o varios valores. Se calcula sobre las filas cargadas o, con «Calcular en la base de datos», sobre todo el resultado, mostrando antes el SQL; el texto de abajo dice cuál de los dos. Doble clic (o Intro) en una celda abre las filas que la forman. «Guardar pivot…» conserva la definición, no los datos; se exporta a CSV y Excel.

<a id="colori-colonne-e-aggiornamento"></a>

### Colores, columnas y actualización

Desde el menú «Vista» de la cuadrícula:
- «Columnas…» elige las columnas visibles; «Números de fila» los muestra;
- «Colorear por valor…» colorea las celdas que cumplen una regla. Las
  reglas valen en orden: cuenta la primera que se cumple;
- «Actualización automática» vuelve a leer los datos cada 5, 10, 30 o 60
  segundos, en la página «Datos».

Límite: las reglas de color duran mientras la vista está abierta. No se
guardan.

Con el botón derecho sobre una fila, «Ir a la fila referenciada» y «Filas
que referencian esta» siguen las claves externas. «Generar SQL» escribe
`SELECT`, `INSERT`, `UPDATE` o `DELETE` para las filas seleccionadas.

Las columnas que la base de datos calcula con una fórmula no aceptan un
valor: «Generar SQL», «Copiar como `INSERT`» y las exportaciones en `INSERT` no las
escriben. Si el resultado viene de varias tablas, o Deer Client no sabe de cuál, las
columnas están todas y un comentario al principio lo dice: quite las calculadas.

En cambio, una clave `GENERATED ALWAYS AS IDENTITY` se queda en el `INSERT`, con su número:
en PostgreSQL, CockroachDB y H2 la instrucción lleva `OVERRIDING SYSTEM VALUE`, en SQL
Server va entre `SET IDENTITY_INSERT … ON` y `OFF`. Oracle no tiene forma de escribirla, y
un comentario lo dice. Los `UPDATE` no la cambian.

En las plantillas del navegador («Generar SQL» sobre el nombre de una tabla), `INSERT`,
`UPDATE` y `MERGE / UPSERT` no escriben las columnas calculadas ni aquellas cuyo valor
solo asigna el servidor, identity incluidas; en `MERGE / UPSERT` la clave se queda,
porque sirve para encontrar la fila.

<a id="copiare"></a>

### Copiar

- Cmd+C (Ctrl+C) copia las celdas seleccionadas, separadas por tabuladores.
- «Copiar con encabezado» añade los nombres de las columnas.
- «Copiar como» ofrece JSON, Markdown e `INSERT`.
- «Copia avanzada…» deja elegir separador, comillas, fin de línea y texto
  para NULL.

<a id="esportare"></a>

### Exportar

Desde el botón «Exportar» de la cuadrícula:
- «Filas cargadas» escribe las filas que ves, en el formato elegido en el
  submenú;
- «Todas las filas» vuelve a ejecutar la consulta y lo escribe todo en el
  disco, con progreso y «Cancelar».

Los formatos son CSV, TSV, JSON, JSON Lines, Excel (XLSX), SQL `INSERT`,
Markdown, HTML, XML y texto de columnas fijas.

Los valores se exportan enteros, también los textos, JSON y XML muy largos.
Los valores binarios salen enteros: en los `INSERT` con el literal de la base
de datos (`'\x…'` para PostgreSQL, `X'…'` para SQLite y MySQL, `0x…` para SQL
Server), en los demás formatos como `0x` seguido de todas las cifras
hexadecimales, que la importación vuelve a leer.
Las fechas y horas con zona horaria salen con su desplazamiento, como
`2024-10-27 02:30:00.0+02:00`, el mismo que muestra la cuadrícula.
En Parquet, que las guarda sin zona, van en UTC.

También se exporta desde **Editor SQL › Ejecutar › Exportar desde la consulta…**, sin
cargar antes las filas, y desde «Exportar datos» en el botón derecho de una
tabla. Para varias tablas consulta
[Herramientas](#copiare-ed-esportare-tabelle).

Al terminar la exportación, «Abrir el archivo» abre el archivo con su
aplicación y «Abrir la carpeta» la carpeta que lo contiene.

Las ventanas para elegir un archivo o una carpeta parten de la última usada
para el mismo tipo de operación (exportaciones, importaciones, scripts, otros).
Un tipo nunca usado parte de la última carpeta de cualquiera de ellos, así la
primera importación empieza donde acabas de exportar; sin elecciones anteriores
se parte de Documentos. La de un documento ya guardado parte de la suya.

Límites:
- si de un valor solo está cargada la vista previa, «Filas cargadas como …»,
  «Copiar» y «Copiar como» no escriben nada y lo indican: usa «Todas las filas
  como …». De un texto la cuadrícula carga los primeros 65.536 caracteres;
- una celda de Excel no contiene un texto de más de 32.767 caracteres ni un
  binario de más de 16.382 bytes: la exportación se detiene y lo indica;
- un archivo XML, DbUnit o HTML no contiene caracteres de control, como el NUL:
  la exportación se detiene e indica la columna. CSV, JSON y Excel los conservan;
- una exportación cancelada deja un archivo incompleto: el mensaje indica
  cuál. Un archivo que ya tenía ese nombre queda como estaba hasta que el
  nuevo está completo;
- los archivos Excel son XLSX estándar, pero todavía no se han abierto en
  Excel.

<a id="importare-un-file"></a>

### Importar un archivo

**Informes y formularios.** «Nuevo informe desde la consulta…» y «Diseñar informe o formulario…» abren el diseño: consulta principal y otras, grupos, subtotales y totales, encabezado y pie, gráfico, formato condicional, saltos de página; la definición se guarda en un archivo sin contraseñas ni datos. «Ejecutar informe…» pide los parámetros `:nombre`, pasados como valores, se puede cancelar y abre la vista previa, desde la que se guarda en PDF, HTML o Excel o se imprime. El mismo informe se ejecuta como paso «Ejecutar informe» de una tarea compuesta o con `--cli run --connection nombre --report archivo.json --export resultado.pdf --define nombre=valor`. «Abrir formulario…» es el modo de solo uso: campos con controles y listas desde consultas, cuadrícula, gráfico, exportación y botones; los que escriben muestran comando, parámetros y conexión y piden confirmación. Al arrancar, `--form archivo.json --connection nombre` abre solo el formulario. Abrir no ejecuta nada; las consultas de lectura traen como máximo 10.000 filas, enmascaradas, y los límites reales siguen siendo los permisos de la base de datos.

**Archivo › Imprimir el script…**, **Imprimir los resultados…** e **Imprimir el diagrama del plan…** (y «Imprimir…» en el diagrama ER) abren la vista previa del PDF, que se guarda o se envía a la impresora, con orientación, márgenes, escala e intervalo de páginas. El script lleva colores de sintaxis y números de línea (la selección, si la hay); la cuadrícula repite los encabezados y deja elegir columnas y filas entre las ya leídas, enmascaradas como siempre; un diagrama se reduce a una página o se reparte en varias hojas cortando por el espacio vacío.

1. Botón derecho sobre una tabla, «Importar CSV…». La opción está también en
   el menú «Más» de la página «Datos».
2. Elige el archivo: CSV, Excel o JSON. Mira la vista previa.
3. Asocia a cada columna de la tabla la columna del archivo que la rellena.
4. Elige «Valores vacíos como NULL» y «Eliminar espacios».
5. Pulsa «Importar».

Las filas se insertan en una transacción. Las que no se
pueden convertir se descartan y se enumeran al final.
El resumen cuenta las filas que la base de datos dice haber insertado e indica
aparte las que ignoró sin ningún error, por ejemplo con `ON CONFLICT IGNORE`.

Un valor binario se escribe en hexadecimal, `0x…` o `\x…`. Una columna de tipo
array de PostgreSQL acepta tanto `{a,"b,c"}` como un array JSON, `["a","b,c"]`.

Un CSV se lee en UTF-8, o en la codificación que declara su BOM. Si el archivo
no está en UTF-8, antes de la vista previa el cliente pregunta con qué
codificación leerlo y muestra cómo quedaría un trozo del texto.

<a id="aggiornare-righe-e-creare-tabelle-da-un-file"></a>

### Actualizar filas y crear tablas desde un archivo

- «Modo» elige entre insertar, actualizar, insertar o actualizar y omitir las filas existentes, reconocidas por las columnas de «Clave».
- «Probar sin escribir» cuenta las filas nuevas, cambiadas, iguales y rechazadas y muestra los valores que cambian y las instrucciones. Solo se escribe al pulsar «Importar», en una transacción. En solo lectura solo se puede hacer la prueba.
- «Guardar las filas rechazadas…» crea un CSV con el motivo, para corregir y volver a cargar.
- En un archivo Excel se elige la hoja; para un texto de ancho fijo «Columnas de ancho fijo…» permite marcar las columnas en la vista previa.
- «Guardar ajustes…» y «Cargar ajustes…» reutilizan modo, clave y asignación en otro archivo.
- Con un archivo Excel de varias hojas, «Varias hojas…» lleva cada hoja a una tabla, existente o nueva, respetando las claves externas. Si la base de datos rechaza filas, se puede repetir fila a fila y guardar las rechazadas. En Oracle, «Exportar para SQL*Loader y tabla externa…» escribe el CSV, el archivo de control y el DDL, para usarlos con las propias herramientas.

En un esquema, «Nueva tabla desde un archivo…» propone nombres y tipos leyendo todo el archivo; se cambian nombres, tipos, clave y columnas obligatorias viendo el `CREATE TABLE`. En una tabla con clave primaria, «Exportar como MERGE…» escribe un archivo de instrucciones que se puede ejecutar dos veces sin duplicados.

<a id="6-transazioni"></a>

## 6. Transacciones

<a id="commit-automatico-o-manuale"></a>

### Auto-commit o commit manual

Con el **auto-commit** cada sentencia se confirma enseguida. Con el
**commit manual** los cambios quedan en una transacción hasta que pulsas
Commit o Rollback.

- El modo inicial es la casilla «Auto-commit» de la pestaña «Principal» de
  la conexión.
- Mientras trabajas lo cambias con «Auto-commit» en la barra del editor. Si
  lo vuelves a activar con una transacción abierta, el cliente pide antes
  Commit o Rollback.

<a id="lindicatore-commit-e-rollback"></a>

### El indicador, Commit y Rollback

En la barra del editor, a la derecha:
- «Auto-commit» está pulsado cuando el commit es automático;
- «transacción abierta» aparece cuando hay cambios sin confirmar. Lo repite
  la barra de estado, para la pestaña activa;
- «Commit» y «Rollback» están activos en commit manual.

También se confirma o se deshace desde **Base de datos › Commit** y
**Base de datos › Rollback**, que actúan sobre la conexión de la pestaña
activa. En un editor el resultado aparece en la pestaña «Salida».

En commit manual la pestaña de una tabla, o de otro objeto, tiene los mismos
comandos arriba a la derecha: «transacción abierta», «Commit» y «Rollback».
Antes pide confirmación, porque la transacción puede contener también cambios
hechos desde otras pestañas de la misma conexión. Después de un rollback la
página «Datos» vuelve a leer las filas.

En PostgreSQL y CockroachDB, cuando una instrucción de la transacción falla el
servidor rechaza todas las demás: hace falta un Rollback, y el mensaje lo dice.
Si pulsas Commit de todos modos, el servidor anula la transacción y el cliente
dice que los cambios no se han guardado.

Después de algunos errores SQLite deshace por sí solo toda la transacción, no
solo la instrucción: por ejemplo, cuando detienes una escritura o el disco
está lleno. El mensaje de error lo dice, y «transacción abierta» desaparece.
Detener una lectura no cambia nada.

Oracle, H2, MySQL y MariaDB confirman por sí solos la transacción cuando ejecutan una
instrucción de esquema, como `CREATE`, `DROP` o `GRANT`, aunque después falle. Con
cambios pendientes el cliente pregunta antes. Después el indicador de transacción
abierta desaparece y un Rollback ya no anula esos cambios.

<a id="modalità-smart"></a>

### Modo inteligente

En modo inteligente el commit sigue siendo automático hasta que modificas
algo. Con el primer cambio se abre una transacción. Después de Commit o
Rollback el commit vuelve a ser automático.

Se activa en la pestaña «Inicio» de la conexión: «Modo inteligente:
auto-commit hasta que se modifique algo». En este modo, el cambio a mano
entre automático y manual no está disponible en la ventana de la
transacción.

<a id="isolamento-e-istruzioni-della-transazione"></a>

### Aislamiento y sentencias de la transacción

![La ventana de la transacción](assets/transaction-light.png)

Selecciona la conexión y elige
**Base de datos › Transacción y aislamiento…**. La ventana
muestra:
- sobre qué sesión actúa: la del editor activo, si tiene su propia conexión,
  o la sesión compartida de la conexión;
- el modo («Modo inteligente», «Auto-commit» o «Commit manual») y cuántas
  sentencias tiene la transacción abierta. En PostgreSQL y CockroachDB dice
  también si está abierta sin cambios o si ha fallado;
- «Aislamiento de la sesión»: elige el nivel y pulsa «Aplicar»;
- «Sentencias de la transacción abierta», con «Copiar sentencias»;
- «Cambiar a commit manual» o «Cambiar a auto-commit», «Commit» y
  «Rollback».

Con cambios pendientes, «Cambiar a auto-commit» pregunta antes Commit,
Rollback o Cancelar, como «Auto-commit» en la barra del editor.

Los niveles son `DEFAULT`, `READ_UNCOMMITTED`, `READ_COMMITTED`,
`REPEATABLE_READ` y `SERIALIZABLE`. `DEFAULT` deja el del controlador. Para
tener uno en cada apertura elígelo en el campo «Aislamiento» de la pestaña
«Inicio».

Límite: con una transacción abierta el nivel no se puede cambiar. Antes
confirma o deshaz.

<a id="transazioni-in-sospeso"></a>

### Transacciones pendientes

Elige **Base de datos › Transacciones pendientes…**, o el botón de la barra
de herramientas. La lista muestra cada conexión con cambios sin confirmar,
incluidas las propias de los editores. En cada fila pulsa «Commit» o
«Rollback», y confirma.

En PostgreSQL y CockroachDB la lista incluye también las transacciones sin
cambios, que pueden bloquear a otros usuarios, por ejemplo tras un
`SELECT … FOR UPDATE`, y las fallidas, que solo se cierran con «Rollback».

<a id="che-cosa-succede-alla-chiusura"></a>

### Qué ocurre al cerrar

El cliente nunca cierra una conexión con cambios sin confirmar sin
preguntar. Muestra «Transacción abierta» con tres opciones: Commit,
Rollback, Cancelar. Ocurre cuando:
- cierras Deer Client;
- desconectas una conexión, o eliges **Base de datos › Desconectar todo**;
- cierras un editor que tiene una conexión propia, o le cambias la conexión.

Con «Cancelar» la operación se detiene y todo queda abierto.

Conviene saber: si la conexión se pierde con una transacción abierta y el
cliente la vuelve a abrir, los cambios sin confirmar se pierden. El cliente
lo indica y no ejecuta la sentencia.

<a id="quando-una-query-è-ferma"></a>

### Cuando una consulta está detenida

Si una instrucción supera el umbral (preferencias, página «Ejecución», 5
segundos; 0 lo desactiva), la pestaña dice a qué sesión espera, desde cuándo
está abierta su transacción y, si los permisos lo permiten, programa y última
instrucción. Desde ahí: «Cancelar la mía», «Terminar esa» (con confirmación) y
«Mostrar la cadena». Con una transacción abierta que detiene a otros aparece
«Está bloqueando … sesiones», con Commit y Rollback. El progreso se muestra
solo si el servidor lo indica. La comprobación usa una conexión aparte
(PostgreSQL, MySQL, MariaDB, SQL Server, Oracle, H2).

<a id="7-strumenti"></a>

## 7. Herramientas

Las herramientas están en **Herramientas**. Trabajan sobre
la conexión seleccionada en el navegador, o sobre la del editor activo. Las
operaciones largas aparecen en **Ventana › Tareas en segundo plano**, desde
donde se cancelan.

<a id="copiare-ed-esportare-tabelle"></a>

### Copiar y exportar tablas

![La copia de tablas](assets/transfer-light.png)

Para copiar tablas a otra base de datos:

1. Elige **Herramientas › Copiar tablas entre bases de datos…**.
2. Elige el «Esquema de origen» y marca las tablas.
3. Elige la «Conexión de destino» y, si hace falta, «Catálogo de destino» y
   «Esquema de destino». Vacío es el esquema predeterminado.
4. Elige las «Filas por lote» y si dejas marcado «Crear las tablas que
   falten».
5. Pulsa «Columnas» para ver qué hará: qué tablas crea y qué columnas no
   copia.
6. Pulsa «Copiar».

Las tablas creadas usan los tipos del motor de destino, con la precisión de
origen donde el motor llega. Si un valor no cabe tal cual, por ejemplo un
decimal con demasiadas cifras, la copia te lo dice antes de escribirlo: con
«Aceptar» se trunca, se redondea o se convierte, con «Cancelar» las
filas de esa tabla no se copian. En una tabla que ya existe valen sus tipos,
sin preguntas, salvo para fechas y horas con más de nueve decimales de
segundo que no quepan: la copia pregunta, y con «Aceptar» los trunca. Lo
mismo vale para la copia de una tabla desde el navegador.

Si el destino está en commit manual, al final la transacción queda abierta:
haz commit para confirmar.

Para exportar varias tablas elige **Herramientas › Exportar
varias tablas…**. Elige «Esquema», «Formato» y «Carpeta», marca las tablas y
pulsa «Exportar». El cliente escribe un archivo por tabla. «Esquema» parte
del actual de la conexión, como en «Documentación de la base de datos».
Si la carpeta ya contiene archivos con esos nombres, el cliente los muestra antes de
escribir: puedes reemplazarlos, usar otros nombres o cancelar. Una tarea guardada
los reemplaza sin preguntar.

<a id="copia-anonimizzata-per-lo-sviluppo"></a>

### Copia anonimizada para el desarrollo

Para tener en desarrollo una parte de la base de datos de producción sin
los datos personales:

1. En el navegador, haz clic derecho sobre una tabla y elige
   **Copia anonimizada…**.
2. Escribe el «Filtro (WHERE)», por ejemplo `citta = 'Milano'`, y el número
   de «Filas de partida» (0 = todas).
3. Marca «Incluir filas hijas» si quieres también las filas que apuntan a
   las elegidas (los pedidos de un cliente), con los «Niveles» y el límite
   de «Filas hijas por relación». Las filas apuntadas (el cliente de un
   pedido) están siempre: sin ellas, la copia no sería coherente. Valen
   también las claves externas virtuales declaradas en la cuadrícula.
4. Pulsa «Vista previa». El cliente lee el origen, solo con `SELECT`, y
   muestra las tablas con las filas y por qué están, y las columnas con el
   valor que tendrán en la copia.
5. Revisa las columnas. Las sensibles (las de las reglas de
   enmascaramiento, las que tienen un nombre como email, teléfono, IBAN,
   código fiscal, fecha de nacimiento, y los nombres de persona) se
   convierten en valores ficticios con el mismo formato. Puedes cambiar la
   elección para cada columna; «En claro (elección explícita)» copia el
   valor real y es la única forma de hacerlo.
6. Elige el destino: «Otra conexión» (con el esquema) o «Un archivo
   local» con el formato y el archivo.
7. Pulsa «Copiar…». La confirmación muestra las columnas enmascaradas, las
   que van en claro por tu elección y el SQL que se ejecutará. El botón
   predeterminado es «Cancelar»; «Escribir» copia.

Al final, el «Informe» indica cuántas filas han ido a cada tabla y qué
columnas se han enmascarado.

Qué sigue siendo coherente:

- El mismo valor da el mismo valor falso en todas las tablas de la misma
  copia: un email usado como clave, aunque sea virtual, sigue encontrando
  su fila. Si enmascaras una clave primaria, las claves externas que
  apuntan a ella se enmascaran del mismo modo.
- Ningún valor ficticio es uno de los valores originales copiados. Los
  emails están en `example.com`, `example.org` o `example.net`; los IBAN
  tienen los dígitos de control correctos; las fechas se desplazan hasta
  un año, hacia delante o hacia atrás.
- Los valores falsos salen de un secreto creado para esa copia y nunca
  guardado: rehacer la copia da valores distintos, y desde la copia no se
  vuelve a los valores reales.

Qué no se puede hacer:

- Escribir en la conexión de origen o en una conexión de solo lectura: no
  aparecen entre los destinos.
- Un archivo local, si la política del administrador prohíbe la
  exportación.
- Un subconjunto por encima de «Filas en total, como máximo»: la lectura
  se detiene e indica que hay que acotar el filtro o el límite de las
  hijas.

<a id="attività-salvate"></a>

### Tareas guardadas

Una copia o una exportación de varias tablas se puede guardar y repetir.

1. En la ventana de la copia o de la exportación pulsa «Guardar como
   tarea…» y ponle un nombre.
2. Para repetirla elige **Herramientas › Tareas guardadas…**,
   selecciona la tarea y pulsa «Ejecutar».

Las tareas se guardan sin contraseñas. Si una de sus conexiones ya no
existe, el cliente lo indica.

Una ventana «Tareas» abierta se actualiza cuando guardas una tarea. Si la
seleccionada ha cambiado o ya no existe cuando pulsas «Ejecutar» o «Eliminar»,
el cliente lo indica y no ejecuta ni elimina nada.

- En las tareas compuestas un paso puede usar un grupo de conexiones, una condición (`ok`, `failed`, `exists`, `${n} > 0`) y una repetición (`values`, `files`, `rows`, `group`) con `${item}`; hay pasos para importar, comprimir, ejecutar un programa sin shell y enviar archivos por correo o SFTP a destinos configurados y encendidos. «Simulacro» enumera lo que haría. Si un script cambia, la programación ya no puede escribir hasta guardarla de nuevo. «Scripts de administración…» ofrece consultas de solo lectura; en «Grupos de conexiones» se lee la lista compartida de servidores de SQL Server. Las tareas tienen además los pasos «Comparar esquemas» y «Comparar datos» (escriben el script sin ejecutarlo), «Documentación», «Comprobación de estado» y «Análisis del código», que escriben el informe en el archivo elegido.

<a id="eseguire-uno-script-da-file"></a>

### Ejecutar un script desde un archivo

1. Elige **Herramientas › Ejecutar script desde archivo…** y
   el «Archivo».
2. Elige si dejas marcado «Detener en el primer error».
3. Pulsa «Ejecutar» y confirma: el cliente indica cuántas sentencias
   ejecutará.

Al final ves cuántas sentencias se han ejecutado y cuántas con error.

<a id="backup-e-ripristino"></a>

### Copia de seguridad y restauración

La copia de seguridad y la restauración usan las herramientas de la base de
datos, que deben estar instaladas en tu equipo.

| Base de datos | Copia de seguridad | Restauración |
| --- | --- | --- |
| PostgreSQL | `pg_dump` | `psql` o `pg_restore` |
| MySQL | `mysqldump` | `mysql` |
| MariaDB | `mariadb-dump` o `mysqldump` | `mariadb` o `mysql` |

En PostgreSQL la herramienta de restauración se elige según el contenido del
archivo, no según la extensión: `pg_restore` para los formatos `custom` y
`tar` de `pg_dump`, `psql` para los archivos SQL. Ambas se detienen en el
primer error.

Los comandos de **Herramientas** actúan sobre el último lugar usado: la
conexión de la pestaña que está delante, si trabajas en ella, o la seleccionada
en el navegador, si lo último que has tocado es el navegador. La línea
«Conexión» de la ventana indica cuál.

1. Elige **Herramientas › Copia de seguridad…**, o
   «Restaurar…».
2. La línea «Programa» indica qué herramienta se usará. Si no está en el
   `PATH`, indica la «Carpeta de herramientas».
3. Elige el «Archivo».
4. Pulsa «Crear copia», o «Restaurar» y confirma.

La salida de la herramienta aparece en la ventana. La contraseña se le pasa
en el entorno, no en los argumentos. Una restauración puede sobrescribir
los datos existentes. Si el archivo de la copia ya existe, el
cliente pregunta antes de sustituirlo.

Si la conexión está abierta y la contraseña sigue en memoria, no se vuelve a
pedir. Si no, la ventana que la pide indica el motivo.

En los motores con T-SQL **Herramientas › Copia de seguridad…** abre la copia
hecha por el servidor: completa, diferencial, del registro, de un archivo o
grupo de archivos, también de solo copia, en un archivo del servidor o en una
URL con una credencial ya existente. Se pueden elegir compresión, suma de
comprobación, cifrado con un certificado existente y verificación final. La
sentencia se muestra antes y se puede guardar. Sin verificación la copia solo
está escrita, no comprobada. La copia a URL todavía no se ha probado en un
servicio real.

En Oracle «Copia de seguridad…» y «Restaurar…» abren **Data Pump y RMAN**:
exportación e importación, el DDL contenido en un archivo de volcado, trabajos
que suspender, reanudar o terminar, scripts RMAN para guardar (se ejecutan con
tu programa `rman`) y el historial de copias. Los archivos y registros están
en el servidor. Un trabajo Data Pump sigue aunque cierres la aplicación.

Límite: para las demás bases de datos el cliente indica que no hay una
herramienta nativa para esta operación.

En los motores con T-SQL existe además la restauración a un momento concreto: en el navegador, en el menú de la conexión, **Administración › Restaurar…**. Las rutas son las que ve el servidor.

- **Copias**: muestra el historial del servidor o lee un archivo o una URL; comprueba que se puede leer y lista los archivos que contiene.
- **Restauración**: elija el instante o la transacción marcada. El cliente propone copia completa, diferencial y registros y, si falta uno, dice qué tramo falta y hasta dónde se llega. Por defecto crea una base nueva con archivos en rutas libres. Al sobrescribir se guarda antes el final del registro, se listan las sesiones, hay que escribir el nombre y está desactivado en PROD. También puede dejar la base esperando más registros, o restaurar solo grupos de archivos o páginas (las páginas aún no se han probado en un servidor real).
- **Instantáneas**: crear, eliminar y volver a una instantánea de la base. Al volver se rompe la cadena de copias del registro: después hace falta una copia completa.

Cada instrucción se muestra antes y solo se ejecuta tras confirmar; en solo lectura no se restaura. En los servicios gestionados que no permiten estos comandos la ventana lo indica y no los ofrece.

En Oracle el script RMAN también puede ejecutarse con el programa `rman` instalado en este equipo (**Ejecutar con RMAN…**): primero se confirma, la contraseña pasa por la entrada estándar y no por los argumentos, y la salida aparece en la ventana. Al importar, **Qué cambiará…** lee el DDL del archivo, sin importar, y enumera las tablas que se crearán, sobrescribirán u omitirán. Una carpeta sin permisos, o que no existe en el servidor, se avisa antes de empezar. Una copia del servidor se guarda con **Guardar como tarea…** y se reabre desde las tareas guardadas, donde hay que confirmarla.

<a id="sessioni-lock-e-dashboard"></a>

### Sesiones, bloqueos y panel

- **Sesiones**: elige **Herramientas › Supervisión › Sesiones del servidor**.
  «Actualizar» vuelve a leer; «Cada … segundos» lo hace solo. Sobre una
  sesión, «Cancelar consulta» o «Terminar sesión». Terminar una sesión le
  hace perder los cambios sin confirmar.
- **Bloqueos**: elige **Herramientas › Supervisión › Monitor de bloqueos…**.
  Puedes marcar «Actualizar cada 5 segundos».
- **Consumo** (Oracle y SQL Server): las sesiones muestran también programa, equipo, memoria y la CPU, las lecturas y las escrituras entre dos actualizaciones. Puede filtrar por columna, agrupar, elegir la clasificación y ver el plan en uso con «Mostrar plan». El monitor de bloqueos tiene las pestañas «Quién bloquea», «Consultas costosas» y, en Oracle, «Operaciones largas». La vista de varios nodos de un clúster Oracle no está probada en un clúster real.
- **Panel**: **Herramientas › Supervisión › Panel del servidor…** muestra
  a lo largo del tiempo «Sesiones activas», «Transacciones por segundo» y
  «Lecturas por segundo».
- **Estado del servidor**: **Herramientas › Monitorización › Estado del
  servidor…** reúne la vista de conexiones, indicadores con umbrales,
  esperas, comprobaciones, parámetros e informes, la comparación entre dos
  servidores y el registro de errores. Las lecturas periódicas están
  apagadas hasta que las actives; los avisos solo llegan con la ventana
  abierta. Una comprobación imposible aparece como «no ejecutada», con el
  permiso necesario. Cada comprobación señala un problema por cada fila
  encontrada: espacio libre inferior al 10 % (conexiones por encima del 80
  % del máximo donde no se lee el espacio), protecciones desactivadas,
  administradores y contraseñas débiles, objetos no válidos, copia ausente
  o de más de 7 días, sesiones bloqueadas más de un minuto.

Límite: no todas las bases de datos ofrecen sesiones, bloqueos o
estadísticas. En ese caso el cliente lo indica.

Desde la sesión elegida, **Traza…** (Oracle) activa la traza durante un tiempo máximo, sigue las sentencias según llegan (alguna puede escaparse) y abre el archivo de traza del servidor o del equipo, con totales, esperas y plan por sentencia. La traza se desactiva al vencer el plazo y al cerrar la app; si quedó activa, en la siguiente conexión aparece el comando para desactivarla. En los motores con T-SQL, **Registrar eventos…** inicia el registro de esa sesión.

La pestaña **Historial** muestra las lecturas guardadas de un indicador en el intervalo elegido; **Ir a** (o un clic en el gráfico) lleva a sesiones, archivos, registros de eventos e índices que faltan; en el registro, al elegir un error conocido aparece su explicación. Los controles se programan desde el **Planificador** («Controles de estado»), también como tarea del sistema, o se ejecutan por línea de comandos con `--cli run --health <conexión> [--report archivo.html]`.

<a id="job-del-server"></a>

### Trabajos del servidor

En Oracle y SQL Server, **Administración → Trabajos del servidor…** (también desde la carpeta de trabajos del navegador) muestra los trabajos que se ejecutan en el servidor. No son las tareas programadas de Deer Client, que se ejecutan en tu ordenador.

- La lista, filtrable, da último resultado, duración, próxima ejecución, propietario, categoría, errores repetidos y por qué un trabajo no se ejecutará. «Historial» muestra las ejecuciones paso a paso, con el mensaje del servidor y los pasos no ejecutados.
- Se habilita, deshabilita, inicia (en SQL Server también desde un paso), detiene y elimina; se crea y modifica con un formulario, con pasos y programaciones. Cada orden se ve antes y solo se ejecuta si se confirma. En solo lectura solo se puede consultar.
- «Script completo» vuelve a crear el trabajo; «Solapamientos» lista los trabajos que coinciden en las próximas ejecuciones. Operadores, alertas, registro del correo, cadenas y trabajos de DBMS_JOB se consultan en **Listas del servidor…**.

«Otros objetos…» crea y modifica operadores, alertas (con el operador que avisar o el job que iniciar), cuentas y perfiles de correo y, en Oracle, programas, horarios, clases, ventanas y cadenas con pasos y reglas; un job de DBMS_JOB se pasa al Scheduler. Cada comando se muestra antes; la contraseña del correo permanece oculta y el mensaje de prueba solo sale tras la confirmación que muestra el destinatario.

<a id="utenti-ruoli-e-permessi"></a>

### Usuarios, roles y permisos

En «Administración», pestaña **Usuarios y roles**, crea, modifica y elimina usuarios y roles. Al modificar, los roles del motor están en un grupo aparte; un rol que la ventana no muestra no se toca.

- **Permisos…** enumera los permisos efectivos, con los roles de los que proceden y la denegación que los anula. No se cuentan los derechos de propietario ni de superusuario.
- Desde allí concede, deniega (donde el motor lo permite) y revoca, compara dos usuarios y crea uno como otro. La contraseña nunca se copia.
- Donde el motor los tiene, hay inicios de sesión del servidor, usuarios sin inicio de sesión, perfiles, cuotas y miembros de roles.

Cada orden se muestra antes de ejecutarse. Si el servidor solo muestra parte de los permisos, la ventana lo indica.

En los motores con T-SQL los permisos incluyen también los del servidor, y la lista de inicios de sesión tiene **Otros usuarios y roles…**: usuarios sin inicio de sesión, roles del servidor y roles de aplicación. En MySQL y MariaDB **Permisos** muestra los permisos efectivos (globales, de base, tabla, columna y rutina) y permite concederlos y revocarlos. La pestaña de permisos de un objeto muestra también denegaciones y permisos de columna.

<a id="spazio"></a>

### Espacio

En Oracle y SQL Server, «Administración → Espacio…» muestra archivos y contenedores (tablespaces y grupos de archivos) con tamaño, espacio usado y libre, crecimiento automático y máximo. «Qué lo llena» lista los objetos más grandes del contenedor; en Oracle «Mapa del archivo» muestra los últimos extents, los que impiden reducirlo. Otras pestañas informan del registro, la base temporal, el undo y el espacio temporal.

Al elegir un archivo de datos aparece la previsión de cuándo se llenará el contenedor, con su margen de incertidumbre. Usa el historial registrado por la aplicación (Análisis → Crecimiento): con menos de 7 días registrados en al menos una semana no hay previsión.

Se pueden añadir, ampliar, reducir y quitar archivos, cambiar el crecimiento automático, crear tablespaces y grupos de archivos, elegir el predeterminado y ponerlos en solo lectura. En Oracle la pestaña «Reconstrucción» prepara un script que mueve o reconstruye tablas, índices y LOB. Cada instrucción se ve antes y solo se ejecuta tras confirmar; en solo lectura las acciones no aparecen.

En Oracle la pestaña **Estadísticas del optimizador** recopila las estadísticas de una tabla (muestra, histogramas), las bloquea, las exporta a la tabla `DC_STATS`, las reimporta o las restaura del historial; cada acción se muestra y se confirma. La lista de reconstrucción incluye también particiones sueltas de tablas, índices y LOB.

<a id="misura-e-piano-di-manutenzione"></a>

### Medición y plan de mantenimiento

Con un servidor que usa T-SQL, la entrada «Medición y plan de mantenimiento…» de una conexión, un esquema o una tabla abre una ventana que no lee nada hasta que se lo pides. En la pestaña «Índices», «Medir» lee la fragmentación y, con la lectura por muestreo o completa (tras un aviso de coste), la densidad de las páginas; «Interrumpir» la cancela. Cada índice recibe una propuesta con su motivo según los umbrales que elijas. Puedes reconstruir (también en línea, reanudable, con factor de relleno), reorganizar, deshabilitar, pausar y reanudar.

Las pestañas «Estadísticas», «Compresión» y «Comprobaciones» listan las estadísticas con antigüedad, muestra, modificaciones e histograma, estiman la compresión y comprueban la integridad sin ofrecer reparaciones. La pestaña «Plan» compone los pasos, con orden, límite de tiempo y objetos excluidos, y los guarda como script, tarea de la aplicación o trabajo del servidor. Cada cambio muestra el SQL y pide confirmación; en solo lectura quedan solo las lecturas.

La medición incluye también los heaps (tablas sin índice agrupado, que solo se pueden reconstruir) y los índices de almacén de columnas, cuyo porcentaje es el de las filas borradas. El plan puede empezar con un paso de **Copia completa**, escrita en la carpeta de copias del servidor.

<a id="deadlock-già-avvenuti"></a>

### Interbloqueos pasados

Elige **Herramientas › Supervisión › Interbloqueos…** para saber quién se bloqueó con quién. Con una conexión a SQL Server el cliente lee los interbloqueos que el servidor aún conserva; con **Abrir archivo…** lee un informe `.xdl`, incluso sin conexión.

- Los interbloqueos iguales forman un solo grupo, con cuántas veces y en qué periodo se repitieron.
- **Diagrama** muestra procesos, recursos y esperas, con la sesión anulada resaltada. **Texto** cuenta lo mismo y propone remedios que valorar, nunca aplicados.
- **Guardar archivo…** escribe el informe del caso elegido. Contiene las instrucciones de las sesiones: revísalo antes de compartirlo.

Límite: el servidor solo conserva los últimos eventos, y para leerlos se necesita el permiso de ver el estado del servidor. La lectura no modifica nada.

<a id="piani-del-server"></a>

### Planes del servidor

En SQL Server la pestaña **Planes del servidor** (menú **Administración** de la conexión) muestra los planes guardados por Query Store, que debe estar encendido, con estado, última ejecución y medidas.

- **Forzar en el servidor** y **Quitar el forzado** muestran la instrucción y la ejecutan solo tras confirmar. **Comprobar** dice con qué plan se ejecutó la consulta la última vez.
- Para cada plan forzado puede escribir una **Nota** con motivo, medidas y fecha de revisión: en esa fecha Deer Client se lo recuerda al arrancar. Las notas quedan en este equipo.
- **Solo planes forzados** los lista todos; los que el servidor no puede aplicar aparecen en rojo con el motivo, que se muestra cuando la consulta vuelve a ejecutarse.
- Las otras pestañas aplican sugerencias a una consulta sin cambiar su texto (SQL Server 2022 o Azure), gestionan las guías de plan y muestran las recomendaciones con el script propuesto. La corrección automática se activa solo con su botón.

Abrir la pestaña no modifica nada; en solo lectura solo se puede consultar. Los demás motores aún no tienen esta pestaña. La comparación de planes del editor, «Guardar el plan para comparar», no cambia nada en el servidor.

**Bases de datos y servidor.** Desde el menú de la conexión, **Administración ›
Bases de datos y servidor…** (o **Parámetros del servidor…**), donde la base de
datos lo permite, creas, renombras, eliminas, pones sin conexión y en línea, pasas
a usuario único, separas y adjuntas una base de datos, cambias sus propiedades y
lees y modificas la configuración del servidor. Antes de ejecutar ves el comando,
el comando inverso, si hace falta reiniciar y las sesiones que se cerrarán.

Para eliminar tienes que escribir el nombre de la base de datos. En los entornos
PROD las acciones destructivas siguen desactivadas hasta que las habilitas en la
ventana. Una base de datos que quedó en usuario único se señala, con el botón
«Reabrir a todos».

Una base que quedó en usuario único se avisa también al conectar, con el comando para reabrirla. En un clúster Oracle se elige si un parámetro vale para todas las instancias o para una. El **historial de consultas** sirve para comparar antes y después de un cambio de compatibilidad.

Con Oracle la misma pestaña usa SQL Plan Management (`DBMS_SPM`). Un plan conocido se fija, activa, desactiva, elimina, verifica y se acepta solo si rinde más, siempre después de mostrar la instrucción. «Planes en memoria» carga un plan de la shared pool o aplica a la consulta original el plan de una variante, sin cambiar su texto. «Exportar planes…» e «Importar planes…» los llevan a otra base de datos con una tabla intermedia; las outlines existentes se pueden consultar.

La pestaña «Consejeros (licencia)» ofrece el consejero de una consulta, los perfiles SQL y consejos sobre índices, vistas materializadas y particiones. Requieren los paquetes de pago de Oracle: se activa solo después de declarar, para esa conexión, que tienes la licencia; la elección se puede revocar y la política `forbidLicensedDiagnostics` lo prohíbe. Los scripts se abren en el editor y nunca se ejecutan solos.

<a id="eventi-del-server"></a>

### Eventos del servidor

**Herramientas → Supervisión → Eventos del servidor** (motores con T-SQL) graba en el servidor lo que llega de todas las aplicaciones. El **Inicio rápido** responde a una pregunta: consultas de más de un segundo, errores, bloqueos, instrucciones de una sesión. **Nueva** y **Modificar** eligen eventos, campos, filtros, destino y límites.

- Cada comando se muestra antes y se confirma; en solo lectura no se ejecuta. Las sesiones del sistema no se modifican ni se eliminan.
- Una grabación se detiene al llegar al límite de duración o de eventos, o al cerrar la ventana; si la conexión se corta, la siguiente avisa con el comando para detenerla.
- Los datos se releen cada 2 segundos; se filtran, se agrupan y se exportan a CSV. Si el servidor descartó eventos, los totales se marcan como incompletos.
- Los valores escritos en las instrucciones siguen ocultos hasta elegir **Mostrar los valores**; aun así quedan en la memoria y en los archivos del servidor.
- **Abrir un archivo del servidor** lee un archivo de eventos a través del servidor.

Se necesitan los permisos VIEW SERVER STATE y ALTER ANY EVENT SESSION. En Azure SQL Database las sesiones son por base de datos, con los permisos VIEW DATABASE STATE y ALTER ANY DATABASE EVENT SESSION.

<a id="cifratura-chiavi-e-certificati"></a>

### Cifrado, claves y certificados

En SQL Server, **Administración › Cifrado, claves y certificados…** indica qué bases de datos están cifradas, con qué certificado, y enumera las claves y certificados de la base de la conexión y de `master`.

- Cada certificado caducado o que caduca en menos de 90 días tiene su aviso, igual que el que no tiene ninguna copia registrada. Si el servidor no dice si existe una copia, la ventana escribe «no se sabe».
- **Nueva clave…** crea la clave maestra, certificados y claves asimétricas y simétricas; **Copia de seguridad…** copia en archivos del servidor la clave maestra o un certificado. El SQL se muestra antes, con las contraseñas ocultas, y solo se ejecuta con la confirmación.
- **Leer las columnas protegidas…** reabre la conexión con un almacén de claves PKCS12 (Always Encrypted): apagado al principio, las pestañas y las cuadrículas muestran «COLUMNAS EN CLARO», toda salida de los valores (copiar, exportar, transferir, comparar) pide confirmación, las tareas programadas y los asistentes la rechazan y los valores de las variables se envían como parámetros. Así se crean claves de columna y se cifran columnas existentes en una transacción verificada.
- **Cifrar una base de datos…** activa TDE solo después de reabrir la copia del certificado en un servidor de prueba.

Límite: los enclaves seguros no están disponibles.

<a id="istanza-repliche-redo-e-archivio"></a>

### Instancia: réplicas, redo y archivo

En Oracle y SQL Server el menú de la conexión tiene «Administración → Instancia (réplicas, redo, archivo)…». Las vistas se releen con «Actualizar».

- Réplicas: grupos de disponibilidad, bases de datos y listeners de SQL Server; rol y retrasos de un standby de Oracle, con los destinos de archivo.
- Redo de Oracle: grupos, miembros y una cuadrícula de los cambios de log de los últimos 30 días por día y hora del servidor.
- Modo de archivo, archivos de control y área de recuperación, con aviso cuando está casi llena o se llenará en 24 horas.
- Bases conectables: abrir, cerrar, crear, clonar y eliminar; para eliminar se escribe el nombre.
- Conmutación en SQL Server: solo conectado a una secundaria sincronizada. No existe la forzada.

Las acciones están desactivadas hasta marcar «Activar las acciones administrativas» en la conexión; siguen desactivadas en solo lectura y si la política las prohíbe. Cada una muestra el comando y pide confirmación. Las conexiones de Oracle tienen además el «Rol administrativo» (SYSDBA o SYSOPER), siempre visible junto al entorno. No están el arranque y la parada de la instancia ni el cambio de la base conectable en uso. Las vistas y acciones de standby y grupos de disponibilidad no se han probado en servidores replicados.

Con las acciones activas, **Detener instancia…** y **Arrancar instancia…** (Oracle, rol SYSDBA o SYSOPER) muestran los pasos y piden la contraseña y el nombre de la conexión; la parada lista las sesiones que se interrumpirán y cierra la conexión sin reconectar. «Usar en un editor» prepara el cambio de base conectable y las vistas pueden actualizarse cada 10 segundos.

<a id="offuscare-il-codice-di-oracle"></a>

### Ofuscar el código de Oracle
«Administración → Ofuscar el código…» usa el paquete del servidor para hacer ilegibles procedimientos, funciones y cuerpos de tipos y paquetes; las especificaciones solo si las eliges. Ofuscar no es cifrar.

Primero el código de cada objeto se guarda en una carpeta nueva y se relee; solo lo que coincide pasa a la vista previa y a la confirmación, y la salida dice el resultado de cada objeto. «Ofuscar a archivo…» escribe en cambio los archivos .plb ofuscados sin cambiar la base de datos.

<a id="risorse-del-server-e-carichi"></a>

### Recursos del servidor y cargas

En Oracle y SQL Server «Administración → Recursos y cargas…» muestra planes o grupos de recursos, grupos, límites, sesiones asignadas, consumo y, en Oracle, ventanas horarias y servicios.

Cada cambio pasa por vista previa y confirmación; el comando inverso se abre en el editor antes de cambiar.

También se cambian varios límites o usuarios a la vez, se prueba dónde acabaría un usuario sin activar nada y, en SQL Server, se crea y activa la función de clasificación (solo si devuelve un grupo existente).

<a id="gruppi-di-dischi-asm"></a>

### Grupos de discos ASM

En Oracle «Administración → Grupos de discos ASM…» muestra grupos, espacio utilizable con la redundancia, discos con errores, archivos, alias y reequilibrio. Aún no se ha probado con un ASM real.

Añadir y quitar discos, cambiar la potencia y crear grupos pasan por vista previa y confirmación; la retirada se bloquea si no hay espacio suficiente.

También hay una pestaña de grupos de fallo, montar, desmontar, atributos, eliminar un grupo vacío y la redundancia del grupo nuevo. Para la instancia ASM elige el rol SYSASM en la conexión; sin ASM la entrada del menú está desactivada.

<a id="sistema-del-server-via-ssh"></a>

### Sistema del servidor por SSH

«Administración → Sistema del servidor…» usa el túnel SSH de la conexión para leer en un servidor Linux CPU, memoria, discos, red, procesos, registros del sistema y crontab. Los comandos son fijos, de solo lectura y visibles; la búsqueda filtra las líneas leídas.

La función se activa en la conexión («Leer el sistema del servidor por SSH») y la política `forbidSystemAccess` la prohíbe. Se pueden seguir los registros en vivo, buscar en todo un registro, leer algunos archivos de configuración, ver la evolución de CPU, memoria, discos y red, pasar de un proceso a su sesión y editar el crontab: antes de guardar ves las diferencias, la copia anterior queda en este equipo y un crontab cambiado por otros no se sobrescribe.

<a id="oracle-apex-e-ords"></a>

### Oracle APEX y ORDS

En Oracle «Administración → APEX y servicios REST…» muestra espacios de trabajo, aplicaciones, páginas, esquemas, módulos, controladores y roles REST del esquema conectado.

La búsqueda en el código y la exportación abren la consulta en el editor; los cambios en los servicios pasan por vista previa y confirmación.

El navegador muestra carpetas de espacios de trabajo, aplicaciones y páginas APEX cuando APEX existe. La exportación y el script de un módulo también se guardan en archivos; «Probar la dirección…» llama a un gestor REST con método, parámetros y cuerpo, pide confirmación para lo que modifica, se bloquea para esos métodos en solo lectura y con la política `forbidRestCalls`, y guarda las credenciales solo en el llavero.

<a id="aggiornamento-di-versione-di-oracle"></a>

### Actualización de versión de Oracle

En Oracle «Administración → Actualización de versión…» tiene una pestaña por cada destino previsto (19, 21, 23): objetos no válidos, funciones retiradas u obsoletas en el código del esquema, parámetros y tipos superados, con la sustitución y la fuente.

BLOCK indica lo que se rompe, CHANGE lo que cambia, NOT_CHECKED lo que no se pudo comprobar, como el código ofuscado y el SQL dinámico. El análisis solo lee y no actualiza el servidor.

También está para SQL Server, hacia 2019, 2022, 2025 y Azure SQL Database. Las reglas que no se pueden leer figuran como no comprobadas; el informe se guarda, se compara con uno anterior y el objeto se abre en la línea. Desde la línea de órdenes: `deer-client upgrade-check --connection nombre --target versión --report archivo.tsv --previous antiguo.tsv` (código de salida 1 si hay bloqueos).

<a id="java-librerie-e-altri-oggetti-di-oracle"></a>

### Java, bibliotecas y otros objetos de Oracle
El árbol tiene carpetas de bibliotecas, operadores, indextypes, clústeres, dimensiones, contextos de aplicación y objetos Java, con DDL, dependencias, permisos y eliminación tras confirmar; «Administración → Java y otros objetos…» los lista juntos, con compilar y resolver.

- Un fuente Java se abre y se modifica en su página: los errores de compilación llevan a la línea.
- «Cargar Java…» admite archivos .java, .class y .jar de hasta 4 MB: antes lista lo que se creará o sustituirá. Para los binarios usa la tabla auxiliar CREATE$JAVA$LOB$TABLE.

<a id="file-di-rete-di-oracle"></a>

### Archivos de red de Oracle
«Administración → Archivos de red…» abre y guarda tnsnames.ora, sqlnet.ora y listener.ora: comprueba los paréntesis, conserva los comentarios, muestra las líneas cambiadas y crea la copia .bak.

- Cada entrada se modifica por separado, también con los campos HOST, PORT y SERVICE_NAME; los archivos incluidos con IFILE se abren desde la lista.
- La prueba de un alias, sin credenciales, distingue nombre no definido, red inalcanzable, listener ausente y servicio desconocido.
- Estado, inicio y parada del listener usan el lsnrctl instalado, aquí o en otro equipo por ssh con clave, tras confirmar.
- En la ventana de conexión «Desde LDAP…» y «Desde wallet…» rellenan la URL. Si el paquete tiene `ewallet.p12`, la contraseña se pide ahí y va al almacén de credenciales, aparte de la de la base de datos. El wallet SSO (`cwallet.sso`) no se abre: necesita la biblioteca oraclepki.

<a id="edizioni-di-oracle"></a>

### Ediciones de Oracle
«Administración → Ediciones…» muestra el árbol de ediciones, la actual, los objetos propios o heredados y las diferencias con la superior. La edición de la pestaña aparece en la barra del editor.

- La edición se elige por conexión (campo «Edición») o por pestaña con el script ALTER SESSION; se mantiene tras una reconexión.
- Compilar un objeto heredado pide confirmación: nace una copia en la edición actual.
- El script de comparación muestra las líneas de código distintas entre dos ediciones cualesquiera.
- Antes de eliminar una edición se listan los objetos que se pierden. Habilitar a un usuario no se puede deshacer.

<a id="riorganizzazione-in-linea-delle-tabelle-di-oracle"></a>

### Reorganización en línea de tablas Oracle
«Administración → Reorganización en línea…» usa DBMS_REDEFINITION: para la tabla elegida, también de otro esquema, comprueba requisitos, permisos y espacio antes de crear nada, crea la tabla provisional (tablespace, columnas, particiones, compresión) y copia datos, comentarios y objetos dependientes.

- La pestaña de trabajos muestra el avance de la copia, los tamaños, los cambios pendientes de sincronizar y la duración de la última sincronización: son la estimación del bloqueo final.
- Los trabajos a medias se avisan al conectar: se sincronizan, se completan o se anulan.
- Con errores en los objetos copiados, completar exige una confirmación aparte.

<a id="oggetti-collezioni-e-cursori-di-oracle-nei-risultati"></a>

### Objetos, colecciones y cursores de Oracle en los resultados
Un objeto, una colección o una columna CURSOR(...) aparece en la celda como resumen (tipo, número de elementos, primeros valores); al abrir el valor se explora en árbol y se copia.

- Se leen hasta 100 filas o elementos y 8 niveles; lo recortado se indica con «@tagliato». Los valores compuestos no se modifican.
- Las colecciones se abren como cuadrícula; «Aplanar la columna compuesta…» pone los atributos en columnas, para copiar o guardar en CSV. Vale también para arrays y estructuras de otros motores.
- En la exportación JSON se mantiene la estructura.

<a id="ripristino-di-oracle-a-un-istante"></a>

### Restaurar Oracle a un instante
En Oracle, «Administración → Restauración a un instante…» reúne puntos de restauración, la ventana de Flashback Database, la cobertura de copias y redo, tablespaces, bases conectables y archivos.

- Los puntos de restauración normales y garantizados se crean y eliminan tras una vista previa.
- La línea temporal dibuja copias, redo, puntos y la ventana de Flashback, con la lista debajo.
- Un instante o un SCN fuera de la cobertura no genera el script.
- Los scripts RMAN (instante, SCN, punto, duplicado, tablespace, base conectable, archivo) se abren en el editor. Con las acciones administrativas activas también se ejecutan con el RMAN instalado en el equipo (para el duplicado el alias auxiliar debe estar en el wallet).
- Antes de ejecutar se listan los objetos cambiados después del punto elegido, repetidos en la confirmación.

<a id="replica-code-e-altri-oggetti-del-server"></a>

### Replicación, colas y otros objetos del servidor

En SQL Server y Oracle el menú «Administración» tiene además las áreas de herramientas del servidor: vistas en pestañas, releídas con «Actualizar», y acciones que muestran el comando y piden confirmación, con las mismas reglas que la instancia. Los botones que preparan una lectura o un script abren el texto en el editor SQL sin ejecutarlo.

**Replicación** (SQL Server): distribuidor (que se puede configurar y quitar), publicaciones y artículos, suscripciones con comandos pendientes, errores de los agentes y latencia de los testigos. Se crean publicaciones transaccionales, de mezcla y punto a punto, se filtran filas y columnas, se eligen otras cuentas de agente (la contraseña se oculta y no se guarda), se reinicializa y se quita. «Script completo» genera el script por servidor, sin contraseñas.

**Grupos de disponibilidad** (SQL Server): requisitos por base, añadir y quitar bases, réplicas y listeners, sincronización, preferencia de copias y enrutamiento de lecturas. «Crear el grupo en varios servidores» usa una conexión para el principal y otra para el secundario: comprueba los requisitos en ambos y ejecuta los pasos en orden. Tras un error se reanuda en el paso fallido; da el script por servidor y los comandos para volver atrás.

**Trasvase de registros** (SQL Server): última copia, traslado y restauración con su retraso y aviso pasado el umbral, errores, copia de la cola del registro, paso al secundario y eliminación. «Configuración guiada» prepara principal y secundario de una vez, con un servidor de supervisión opcional, tras comprobar carpetas, modelo de recuperación y servicio de trabajos. «Qué registros faltan» los lista por nombre.

**Cambios en los datos** (SQL Server): estado de captura (CDC) y seguimiento por base y tabla, activación y desactivación, trabajos con su retraso, errores y avisos de tablas cuya estructura cambió. Los cambios de un intervalo se abren como consulta en el editor, desde donde se exportan: la captura da los valores antes y después, el seguimiento solo claves y operación. Las columnas enmascaradas en el servidor siguen enmascaradas. Un inicio ya limpiado produce un error y no una lista parcial.

**Colas de mensajes**: en Oracle colas, suscriptores, propagación y privilegios; en SQL Server colas, servicios, tipos, contratos, rutas, prioridades, permisos y mensajes detenidos en la transmisión con el motivo. Se crean, inician, detienen y eliminan colas, se leen mensajes sin quitarlos, se cambian permisos, activación, prioridades y propagación, y se obtienen los scripts. Antes de vaciar o eliminar se muestra lo que se tocará.

**Objetos del servidor**: en SQL Server desencadenadores de servidor y de inicio de sesión, endpoints, credenciales, proxies de trabajos, dispositivos de copia y servicios; en Oracle desencadenadores de base y de inicio de sesión. También tienen carpetas en el navegador. Se crean, modifican, habilitan, deshabilitan y eliminan con confirmación, con scripts sin secretos. Tras crear o habilitar un desencadenador de inicio de sesión se prueba una conexión nueva: si falla se puede desactivar desde la conexión aún abierta. Detener y reiniciar servicios muestra antes las sesiones.

**Memoria**: componentes que la consumen, objetos en memoria, concesiones activas y en espera y, en Oracle, las vistas de consejo de SGA, PGA, buffer cache y shared pool. Al cambiar un parámetro se muestra el comando para volver atrás y si hace falta reiniciar.
Sobre las vistas de consejo una curva muestra la estimación del servidor con el punto actual (si la recogida está apagada, se indica). Desde los objetos en memoria, los planes y la shared pool se abre el objeto o la consulta en el editor.

**Tablas en memoria**: consumo, índices hash con longitud de cadenas, módulos nativos, candidatas según el uso observado y obstáculos a la conversión; en Oracle el almacén columnar, opción de pago, con prioridad y estado de carga.
El script de una tabla en memoria incluye índices hash, número de cubos y durabilidad; desde los candidatos se abre un script de conversión que copia en una tabla nueva, compara las filas y deja el cambio de nombres comentado. También se generan los tipos de tabla; en Oracle se eligen compresión y particiones concretas.

**Tablas a prueba de manipulación**: ledger en SQL Server (creación, historia con usuario, digest y verificación) y tablas inmutables o blockchain en Oracle. Antes de crear se listan los límites irreversibles; una verificación no ejecutada nunca aparece como correcta.
En el navegador estas tablas aparecen marcadas (ledger, immutable, blockchain) y el script de una tabla ledger incluye sus reglas. La generación del resumen y la verificación tienen una ventana por pasos, desde la que se guarda el resultado con fecha, servidor, resumen y desenlace.

**FileTable**: en SQL Server requisitos que faltan, activación en la base, creación, lista de carpetas y archivos con tamaño y fechas, renombrado, eliminación y archivos en uso.
«Examinar archivos» muestra carpetas y archivos con tamaño y fechas y los sube, descarga y elimina en flujo, con cancelación: el archivo descargado llega a la carpeta elegida solo si está completo, y las sobrescrituras y eliminaciones se confirman. En un servidor Linux o con FILESTREAM apagado la ventana explica el motivo.

**Código externo**: en SQL Server ensamblados con permisos, confianza y uso, funciones vinculadas, lenguajes externos, bibliotecas instaladas y prueba mínima. La app no rebaja la seguridad del servidor.
Un ensamblado se registra, actualiza y exporta desde un archivo: antes se ve si está firmado y, si el servidor lo rechazaría, por qué y cómo corregirlo (el script que lo declara de confianza se abre en el editor y no se ejecuta). Se crean funciones y procedimientos vinculados y las bibliotecas se listan con su versión.

**Directivas de administración**: en SQL Server directivas, condiciones, destinos e historia de evaluaciones con los incumplimientos; activar, desactivar y eliminar con confirmación.
Las directivas se crean (sobre una propiedad de base de datos), se renombran, se modifican y se exportan como script para otro servidor. La evaluación a petición recorre varios servidores con resultados separados, valor esperado y encontrado; solo lee, y las correcciones se confirman una a una. Las facetas, destinos o filtros no admitidos figuran como «no evaluados». También se crean sobre tablas, vistas, procedimientos, accesos y el área expuesta del servidor, con un filtro por nombre de destino; la evaluación y la exportación tienen en cuenta filtros y categoría, y «Mostrar las correcciones…» las lista todas antes de aplicarlas una a una.

**Reglas de filas**: directivas de seguridad en SQL Server y PostgreSQL, con prueba por usuario en una transacción anulada; en Oracle reglas, ocultación de columnas (de pago) y auditoría detallada.
Las reglas se modifican, se concede o revoca la lectura y «Script inverso» reescribe la situación inicial. En Oracle hay grupos de reglas, contextos de aplicación, activación y desactivación de ocultación y auditoría, edición y opciones del servidor; la prueba por usuario es un script con conexión delegada, sin su contraseña. Antes de crear o cambiar una regla, la app cuenta en solo lectura, con un límite de tiempo, las filas que deja el predicado: si son cero en una tabla con filas, la confirmación avisa de que la regla podría bloquear a todos.

<a id="controlli-di-qualità-dei-dati"></a>

### Controles de calidad de los datos

Las reglas dicen qué debe ser cierto en los datos; el cliente las comprueba
cuando lo pides o a horas fijas y te avisa cuando una deja de cumplirse.

1. Elige **Herramientas › Calidad de los datos…**.
2. «Nuevo conjunto…»: pon un nombre y elige la conexión que se comprobará.
3. «Añadir…» para cada regla. Elige el «Control» y rellena los campos que
   quedan activos:

   | Control | Qué debe ser cierto |
   | --- | --- |
   | No nulo | la columna no tiene valores nulos |
   | Único | la columna no tiene valores repetidos (los nulos no cuentan) |
   | Intervalo | los números están entre «Mínimo» y «Máximo», extremos incluidos; basta uno de los dos |
   | Expresión regular | cada valor no nulo coincide por completo con la expresión (sintaxis de Java) |
   | Clave externa | cada valor no nulo existe en la columna referenciada: ninguna clave huérfana |
   | Frescura | el valor más reciente de la columna de fecha tiene como máximo N horas |
   | Consulta personalizada | una consulta escrita por ti que debe devolver cero filas |

4. «Ejecutar ahora» comprueba enseguida. La columna «Último resultado»
   indica, regla por regla, «Correcta», «Incumplida» con el número de
   incumplimientos, o «Error».
5. «Programar…» elige cuándo volver a ejecutarlas: cada día, ciertos días,
   cada N minutos o con una expresión cron. La programación aparece
   también en **Herramientas › Planificador…**, donde «Job
   del sistema…» la registra en el sistema para que se ejecute con la
   aplicación cerrada.

Cuando una regla se incumple o no se puede comprobar llega una notificación
abajo a la derecha, que queda en el centro de notificaciones (la campana).
La pestaña «Historial» conserva las últimas 300 comprobaciones con el
resultado de cada regla.

**Solo lecturas.** Las reglas nunca escriben: una consulta personalizada
que no es una lectura única (`UPDATE`, `DELETE`, dos sentencias, `SELECT …
INTO`, `FOR UPDATE`) no se guarda y no se ejecuta. Las comprobaciones usan
una conexión separada de la del editor y no tocan tus transacciones. Al
historial y a las notificaciones van los recuentos, nunca los valores
leídos.

**Compartir las reglas.** Cada conjunto es un archivo `<nome>.quality.json`,
pensado para Git: una regla cambiada es un diff de pocas líneas. En la
parte inferior de la ventana, «Carpeta…» elige dónde están los archivos,
por ejemplo una carpeta del repositorio del proyecto. Si
`deer-client.project.json` contiene `"quality": "<cartella>"`, al abrir el
proyecto el cliente pregunta si la usa. «Importar…» y «Exportar…» copian un
conjunto desde o hacia un archivo. Las reglas indican la conexión por id:
con las conexiones del archivo de proyecto el id es el mismo para todos.

Desde la línea de comandos: `deer-client --cli run --quality <insieme>`
termina con 0 si todas las reglas son correctas y con 1 en caso contrario
(consulta [CLI.md](CLI.md)).

Límites: una regla con expresión regular comprueba como máximo 100 000
valores distintos y lo indica en el resultado; la frescura exige una
columna que el controlador devuelve como fecha ISO, fecha y hora o segundos
desde 1970, y sin zona horaria usa la del equipo; renombrar un conjunto
obliga a volver a programarlo. Las razones están en el
[ADR 0017](adr/0017-regole-di-qualita-dei-dati.md).

<a id="lineage-delle-colonne"></a>

### Linaje de columnas

«¿De dónde viene este número?» y «¿qué se rompe si cambio esta columna?»:
en el navegador, clic derecho sobre una columna, **Análisis › Linaje de la
columna** (sobre una tabla o una vista, **Linaje de columnas**).

- En el centro está la columna elegida. A la izquierda, las columnas de las
  que toma el valor, a través de todas las vistas intermedias, hasta las
  tablas; a la derecha, las columnas que lo toman de ella y los
  procedimientos, los triggers y los scripts que la leen.
- Una línea discontinua es una condición (`WHERE`, `JOIN`, `GROUP BY`): esa
  columna decide qué filas hay, no el valor. «Mostrar también las
  condiciones» las oculta.
- Un clic en una columna la pone en el centro; un doble clic abre la vista
  o el procedimiento donde está escrito el paso. El campo «Buscar una
  columna» reduce la lista.

El mismo linaje se abre desde el **análisis de impacto** de una columna
(botón «Linaje de la columna…»), que ahora también enumera las columnas
derivadas varias vistas más allá, y desde el **diseñador de tablas** (botón
«Linaje» sobre la columna elegida).

El cliente lee el código fuente de las vistas, los procedimientos, las
funciones, los triggers y los paquetes del esquema y los archivos `.sql` de
la carpeta de scripts. Límites: el SQL dinámico (`EXECUTE`) no se lee; en
los procedimientos se siguen las variables rellenadas con `SELECT … INTO`,
con una asignación o con un cursor, no los registros ni las colecciones;
PostgreSQL, Oracle y SQLite tienen su propia gramática, las demás bases de
datos se leen con la más cercana. Si un texto tiene errores de sintaxis, la
ventana lo dice: ahí el linaje puede estar incompleto.

<a id="mappa-delle-chiamate"></a>

### Mapa de llamadas

En el navegador, **Análisis › Mapa de llamadas** sobre un procedimiento, función, disparador, paquete, tabla o vista abre un árbol de lo que el objeto usa o de quién lo usa; el mismo mapa se abre desde la pestaña **Dependencias**, donde un doble clic (o Intro) abre el objeto elegido.

- Las ramas se leen nivel a nivel, al abrirlas; «Cancelar lectura» abandona la que está en curso.
- Un objeto que ya aparece más arriba se marca como ciclo. Doble clic o Intro abre el objeto, Supr oculta la rama, «Exportar…» guarda las ramas abiertas en un archivo de texto.
- «SQL dinámico» avisa de que la rutina ejecuta instrucciones construidas como texto: sus dependencias pueden estar incompletas.
- Las dependencias entre rutinas existen en Oracle, SQL Server y PostgreSQL (solo cuerpos SQL estándar, desde la 14); los demás motores lo dicen.
- Antes de guardar una firma cambiada o de renombrar un procedimiento o función, la confirmación enumera quién la usa.

<a id="costruttore-di-query"></a>

### Generador de consultas

Elige **Herramientas › Generador de consultas**: se abre
una pestaña sobre la conexión seleccionada.

1. Arrastra una tabla de la lista «Tablas y vistas» (o del navegador) al
   dibujo, o bien haz doble clic en su nombre. «Filtrar las tablas» reduce
   la lista.
2. Las tablas unidas por una clave externa se enlazan solas. Para otro
   join arrastra una columna sobre una columna de otra tabla; un clic
   derecho sobre la línea cambia el tipo del join o lo quita.
3. Marca las columnas que hay que leer. Ninguna columna marcada significa
   todas (`*`).
4. Debajo, en las pestañas «Columnas», «Condiciones» y «Orden y límite»,
   elige agregaciones y etiquetas, las condiciones del `WHERE`, el orden,
   `DISTINCT` y el límite.

El SQL se escribe mientras dibujas, con las comillas y el límite de la
base de datos. «Abrir en el editor SQL» lo lleva a un editor: el generador
no ejecuta nada. «Desde SQL…» hace lo contrario: pegas una `SELECT` y, si
el generador sabe dibujarla, vuelve al dibujo; si no, queda en solo
lectura y la ventana indica por qué (por ejemplo `CROSS JOIN`, `USING`
o una subconsulta en el `FROM`).

Mientras no escribas el valor, una condición sobre una columna que no es de texto no entra en el SQL.

**Condiciones y cambios.** Cada condición se enlaza con la anterior con `AND` u `OR`, los paréntesis se abren y se cierran a sus lados y con una función (`SUM`, `COUNT`…) va al `HAVING`. Una subconsulta se escribe como expresión. «Crear vista…» lleva al editor un `CREATE VIEW` con la consulta dibujada. «Preparar cambio…», con una sola tabla, escribe `INSERT`, `UPDATE` o `DELETE`, muestra cuántas filas afecta ahora y lo abre en el editor, donde valen las confirmaciones habituales.

- El constructor dibuja también `EXISTS`, `NOT EXISTS`, `NOT IN` y las consultas unidas con `UNION` (se elige la parte); el botón derecho sobre una vista de la lista la abre en el diseño. En una tabla, «Cuadrículas vinculadas» muestra en varios niveles las filas vinculadas a la elegida, con disposición guardable y exportación a JSON o XML. Las filas se modifican, añaden y eliminan donde la tabla tiene clave: «Guardar cambios…» muestra las sentencias y guarda todos los niveles en una sola transacción. Una condición o un grupo se niega con `NOT`, y «Dibujar subconsulta…» abre la subconsulta en su propio constructor.

<a id="confrontare-i-dati-di-due-tabelle"></a>

### Comparar los datos de dos tablas

Elige **Herramientas › Comparación de datos…**.

1. En «Izquierda (la referencia)» y en «Derecha (por alinear)» elige la
   conexión y una tabla, o bien escribe una consulta. Las dos partes
   pueden estar en conexiones distintas.
2. «Columnas clave» viene de la clave primaria de la tabla de la
   izquierda; puedes cambiarlas, separadas por comas. Una tabla sin clave
   primaria las pide.
3. Pulsa «Comparar». Las dos partes se leen por trozos, ordenadas por
   clave; «Detener» interrumpe.

Se comparan las columnas que las dos partes tienen en común, con el mismo
nombre sin distinguir mayúsculas. Si una parte tiene otras, junto al
resultado se lee cuántas y cuáles no se han comparado, por cada lado; si solo
la clave es común, únicamente se compara qué filas existen. El mismo aviso
está en el script de sincronización y en el informe HTML.

Al final la ventana indica cuántas filas están solo a la izquierda, solo a
la derecha, distintas e iguales, y la cuadrícula muestra las diferencias
con las celdas cambiadas resaltadas. «Script de sincronización…» prepara
el SQL que deja la derecha igual que la izquierda y lo muestra antes de
ejecutarlo: solo se ejecuta si confirmas. «Informe HTML…» guarda la
comparación en un archivo.

Las columnas calculadas por la base de datos se comparan, pero el script no
las escribe y las enumera al principio. Si una fila solo difiere ahí, ningún
script puede igualarla, y la ventana lo dice antes de mostrarlo.

- Entre dos conexiones del mismo motor PostgreSQL, MySQL, Oracle o SQL Server la comparación usa primero huellas calculadas por el servidor. La reanudación vale también tras cerrar la ventana. En los datos de prueba vinculados «Generadores…» elige los generadores columna a columna, guardados en el proyecto. En PostgreSQL, MySQL, Oracle y SQL Server (con el aislamiento de instantánea permitido) las tablas de cada lado se leen del mismo instante y el resumen lo indica; Oracle y SQL Server también calculan las huellas en el servidor, a partir de los bytes de los valores.

<a id="dati-di-prima-e-cestino"></a>

### Datos anteriores y papelera

En el menú de una tabla, **Recuperación: cómo era a las…** lee los datos de
un momento pasado. Vale para Oracle y para las tablas de SQL Server con
versiones históricas. La lectura no modifica nada y funciona también en
solo lectura.

- Elige fecha y hora y pulsa «Mostrar cómo era». La ventana indica la zona
  horaria, la hora correspondiente en el servidor y hasta dónde se puede
  volver. En Oracle también se puede escribir un SCN.
- «Comparar con ahora» enumera las filas eliminadas, añadidas y cambiadas.
  «Script de las filas elegidas» abre en el editor el SQL que las deja como
  estaban, sin ejecutarlo.
- «Historial de la fila» muestra las versiones de la fila seleccionada, con
  su momento y, en Oracle, la operación.
- En SQL Server se activan, cambian y desactivan las versiones históricas,
  con los meses de conservación. Al desactivarlas dejan de funcionar las
  lecturas por instante y queda un periodo sin historial.
- En Oracle «Devolver la tabla…» comprueba edición y movimiento de filas y
  enumera los disparadores y las claves externas implicados.

En Oracle el menú de un esquema tiene **Papelera…**: nombre original, fecha
y espacio de las tablas eliminadas, restauración también con otro nombre,
eliminación definitiva de una o de todas. Las claves externas no se
recuperan. Cada comando se muestra antes y pide confirmación.

En Oracle **Buscar en los redo…** encuentra los cambios de una tabla en un periodo, también de un solo usuario, y abre en el editor el SQL inverso sin ejecutarlo. Hacen falta el privilegio `LOGMINING` y los registros del periodo aún presentes; sin datos suplementarios el SQL puede estar incompleto, y la app lo avisa sin activarlos. En los motores con T-SQL las tablas de historial se señalan en el navegador.

<a id="più-insiemi-di-righe-e-prove-collegate"></a>

### Esquemas completos y muestras relacionadas

**Herramientas > Comparar varias tablas** compara un grupo de tablas de dos conexiones. **Cargar tablas** las empareja por nombre; el emparejamiento se puede corregir y cada tabla tiene su clave, filtro, columnas excluidas y tolerancias. Se cuentan las filas y luego se leen los valores ordenados por clave. El resultado global es «igual» solo si todas las tablas se han comparado y son iguales. **Reanudar** continúa una comparación cancelada sin releer las tablas terminadas, mientras la ventana siga abierta. El script abarca las tablas marcadas, sigue el orden de las claves externas y solo se ejecuta tras confirmar.

Las fechas y horas se comparan en formato ISO, los números por valor y los textos exactamente: un texto vacío y NULL son distintos, salvo en los motores que los tratan igual.

**Herramientas > Datos de prueba para tablas relacionadas** rellena varias tablas, primero las padre. Para cada tabla se indica cuántas filas, o cuántas por fila padre (en total: el reparto es aleatorio). Revisa el script y confirma la inserción. El proyecto se guarda y se vuelve a abrir: con la misma semilla y las mismas tablas de partida salen las mismas filas. En una conexión de producción no se genera nada.

<a id="eseguire-una-query-su-più-connessioni"></a>
### Ejecutar una consulta en varias conexiones

**Editor SQL › Ejecutar › Ejecutar en varias conexiones…**, también con el botón derecho en el editor, lanza la misma
consulta en varias instancias, por ejemplo DEV, TEST y PROD, y compara los
resultados. Vale para la consulta bajo el cursor, o para la seleccionada.

1. Marca las conexiones, al menos dos (como máximo cien). La lista tiene las del mismo motor que
   el editor.
2. Elige la «Referencia» con la que se comparan las demás: al principio es la
   conexión del editor.
3. Pulsa «Ejecutar en todas». Cada conexión va por su cuenta: una lenta o con
   error no detiene las demás. «Detener todas» y «Detener esta» interrumpen.

Para cada conexión el resumen muestra resultado, tiempo, filas y comparación;
las filas leídas están en una pestaña con su nombre. La comparación no mira el
orden de las filas, e indica aparte las columnas que solo tiene una conexión.
Para ver qué filas cambian, elige una conexión y pulsa «Diferencias…»: se abre la
comparación de datos, que pide las columnas clave.

Conviene saber:
- solo se ejecutan lecturas: lo que modifica datos, o que el cliente no reconoce
  como lectura, no se envía a ninguna conexión;
- donde el motor lo permite, como en PostgreSQL, la conexión es de solo lectura
  mientras se ejecuta la consulta: una función que escribe da un error. En los
  demás, una función llamada por la consulta puede dejar efectos;
- se leen como máximo las «Filas por conexión» (10.000 al principio). Si hay más,
  el resumen dice que la comparación vale para la parte leída;
- los tiempos incluyen la red, pero no la apertura de la conexión: no son un
  benchmark;
- la consulta usa una conexión aparte: no toca la transacción abierta en un
  editor, ni ve sus cambios sin confirmar;
- los parámetros se piden una vez y valen para todas; el esquema elegido en el
  editor se usa en todas.

**Grupos y cuadrícula unida.** En **Herramientas › Grupos de conexiones…** das a un grupo nombre, color, conexiones y orden. En la ventana de consulta en varias conexiones el menú «Grupo» las marca todas, aunque sean de motores distintos. Cuando terminan, la pestaña «Cuadrícula unida» tiene las filas de todos los servidores con la columna «Servidor», para filtrar y exportar; los que no respondieron y las columnas que faltan figuran en la columna «Anomalía», también en la exportación. Se guardan como máximo 500.000 filas en total. Una conexión PROD se confirma aparte.

**Script en un grupo.** **Herramientas › Script en un grupo…** ejecuta un script, también con cambios, en varias conexiones o esquemas, en serie o con un máximo en paralelo. Si hay un error se detiene, continúa o pregunta; con «Probar primero en una», si la primera falla las demás no empiezan, salvo que la regla sea «Preguntar». Antes de empezar muestra el plan y pide confirmación, aparte para PROD; la solo lectura y la política valen para cada conexión. Cada base de datos tiene su resultado y su registro, y «Reintentar los fallidos» repite solo los fallidos o no ejecutados.

<a id="dashboard-personali"></a>

### Paneles personales

Elige **Herramientas › Supervisión › Paneles personales…**, o en el
navegador, botón derecho sobre una conexión, **Análisis › Paneles
personales**. Un panel es una cuadrícula de mosaicos; cada mosaico tiene
su consulta de solo lectura y la muestra como número, indicador, barras,
línea en el tiempo, circular o tabla.

- «Nuevo…» crea un panel; «Plantillas» prepara uno con las estadísticas
  del servidor o de las tablas.
- Activa «Editar» para cambiar la disposición: «Añadir mosaico…», arrastra
  el título de un mosaico para moverlo y la esquina inferior derecha para
  cambiar su tamaño. Desde el teclado: Alt+flechas mueve, Mayús+flechas
  cambia el tamaño, Intro edita, Supr quita.
- Un mosaico acepta una sola `SELECT`: nada de escrituras, nada de
  `SELECT … INTO`, nada de `FOR UPDATE`. El cliente lo comprueba antes de
  guardarlo. Cada mosaico se actualiza con su intervalo, o con
  «Actualizar».
- «Guardar» conserva el panel en la carpeta de configuración; «Exportar…»
  e «Importar…» lo pasan como archivo JSON.

<a id="mappa-percorsi-impatto-e-crescita"></a>

### Mapa, rutas, impacto y crecimiento

En el navegador, botón derecho sobre una conexión, un esquema o una tabla,
menú **Análisis**:

- **Mapa de la base de datos**: un rectángulo por tabla, tan grande como
  sus filas, coloreado según cuántas claves externas la tocan. Un clic
  abre la tabla.
- **¿Cómo uno A con B?**: las rutas más cortas entre dos tablas a través
  de las claves externas, reales y virtuales, y la `SELECT` con los `JOIN`
  de la ruta elegida, para abrirla en un editor. Abierta desde una conexión
  MySQL o MariaDB ve todas sus bases de datos: las tablas llevan delante el
  nombre de la base de datos, y dos con el mismo nombre siguen siendo
  distintas. Lo mismo vale para el mapa.
- **Análisis de impacto**: qué usa una tabla o una columna: vistas,
  procedimientos, claves externas, índices, scripts y plantillas SQL.
- **Crecimiento**: filas y tamaño de las tablas a lo largo del tiempo. El
  registro está desactivado hasta que lo activas para la conexión, y los
  datos se quedan en el equipo.

<a id="query-nel-codice-delle-applicazioni"></a>

### Consultas en el código de las aplicaciones

**Herramientas › Consultas en el código…** busca instrucciones SQL en los fuentes de una carpeta (Java, C#, Python, JavaScript, COBOL, XML, SQL y scripts) sin ejecutarlas ni tocar los archivos. Cada consulta tiene archivo, línea y valoración: simple, compleja, problemática, no válida o incompleta (compuesta a trozos), con el motivo. «Abrir en el editor» la lleva al editor, donde se puede pedir el plan. El informe se guarda y se compara con el anterior: `+` nueva, `~` cambiada, `-` desaparecida. Puede contener partes reservadas del código. Línea de órdenes: `scan --folder carpeta`. La búsqueda se puede limitar con «Solo los archivos» (patrones glob) y buscar también en binarios: solo se encuentran los textos guardados enteros (en los jar, dentro de las clases), no los cifrados o compuestos, y sin línea. «Planes e índices en grupo…» lee los planes estimados de las consultas elegidas en la conexión y propone índices, sin ejecutarlas. En la línea de órdenes también `--include` y `--binary`.

<a id="stimare-lo-spazio-di-una-tabella"></a>

### Estimar el espacio de una tabla

En el navegador, en el menú de una tabla de Oracle, SQL Server o PostgreSQL, **Estimar el espacio…** calcula cuánto ocuparán la tabla y sus índices, ahora y tras los meses elegidos. Se pueden cambiar filas, crecimiento, relleno, compresión (tamaño comprimido en porcentaje), LOB por fila y longitudes medias, propuestas a partir de las estadísticas o, en SQL Server, de una muestra. La fórmula cuenta filas por página, con un margen del 30 %; Oracle añade la estimación de `DBMS_SPACE`. Se avisa de estadísticas ausentes o antiguas y de espacio libre insuficiente. La compresión avanzada puede requerir una opción de pago. No se crea ni se modifica nada. La estimación se abre también desde el diseñador de tablas, antes de crear el objeto, con longitudes tomadas de los tipos declarados. Para los índices de una tabla existente Oracle da además su propia estimación, que usa la tabla temporal de planes.

<a id="dati-esterni"></a>

### Datos externos

Desde el menú de administración de la conexión, «Datos externos» muestra tablas externas, directorios, orígenes, formatos, credenciales y servidores externos según el motor. La fila elegida muestra las primeras filas, el recuento, el DDL y, en Oracle, el registro y las filas rechazadas. Las órdenes se muestran antes de ejecutarlas; las columnas se pueden detectar desde un archivo de ejemplo y corregir. Las rutas son las que ve el servidor. Antes de un comando la aplicación dice si parece faltar un componente o un permiso. Cuando un valor no se convierte, muestra arriba la fila y la columna, si el servidor las indica. En Oracle el registro y el fichero de descartes se abren con los nombres escritos en los parámetros de acceso, y «Formatos de archivo» los enumera por tabla.

<a id="pacchetti-di-integrazione"></a>

### Paquetes de integración

Desde el menú de administración de un motor con T-SQL, «Paquetes de integración» recorre el catálogo SSISDB: carpetas, proyectos con versiones y parámetros, paquetes, entornos y ejecuciones. Se puede desplegar un archivo .ispac, volver a una versión, ejecutar y detener un paquete, leer los mensajes con los errores primero y crear el job. Cada orden se muestra antes; los valores confidenciales no se leen. Antes de desplegar, «Ver diferencias» lista los parámetros añadidos, quitados y cambiados respecto al proyecto del servidor; se pueden crear variables de entorno y referencias; «Actualizar cada 5 s» sigue las ejecuciones y las filas de error aparecen en rojo.

<a id="proprietà-estese"></a>

### Propiedades extendidas La comparación de esquemas señala las propiedades distintas y el script las iguala; la documentación y el script del esquema las incluyen, con la casilla «Propiedades extendidas» para excluirlas; desde la búsqueda, «Mostrar en el navegador» lleva al objeto.

Desde el menú de administración de un motor con T-SQL, «Propiedades extendidas» muestra las propiedades con su objeto, valor y tipo. Se pueden buscar por texto, añadir, modificar conservando el tipo y eliminar, viendo siempre antes la orden. El DDL de tablas, vistas y rutinas las incluye.

<a id="modelli-analitici"></a>

### Modelos analíticos

Desde el menú de administración de un motor con T-SQL, «Modelos analíticos» se conecta por HTTPS (XMLA) a un servidor analítico: recorre bases, modelos, medidas, dimensiones, tablas, particiones, roles y sesiones, y ejecuta consultas DAX y MDX. Procesar, copiar y restaurar piden confirmación y no están en las conexiones de solo lectura. El editor colorea DAX y MDX, las columnas numéricas se alinean y ordenan como números, los roles se modifican (miembros y permiso, filtros conservados), se eliminan y se obtienen como script TMSL, y el acceso puede recordarse en el llavero.

<a id="server-dei-rapporti"></a>

### Servidor de informes

Desde el menú de administración de un motor con T-SQL, «Servidor de informes» se conecta al portal por REST sobre HTTPS: carpetas, informes, orígenes de datos, permisos, programaciones y suscripciones con el resultado de la última ejecución. Un informe se descarga con sus parámetros en el formato elegido. Los cambios se hacen sobre el contenido JSON, con confirmación; en solo lectura no se escribe. «Ejecuciones» muestra fecha, usuario, resultado y motivo desde la vista ExecutionLog3 (solo las fallidas, o de un informe o suscripción); las programaciones y suscripciones tienen un formulario guiado; las secciones que el servidor no ofrece están desactivadas; el acceso puede recordarse en el llavero y se aplican las prohibiciones de la política.

<a id="database-t-sql-nel-cloud"></a>

### Base de datos T-SQL en la nube

Desde el menú de administración, «Base de datos en la nube» muestra las reglas de red del servidor y de la base, el nivel de servicio, el consumo, las operaciones y las réplicas geográficas. Reglas, nivel, réplicas y conmutación se cambian viendo antes la orden; costes, reglas demasiado amplias y conmutación tienen un aviso más. Si las reglas de red rechazan la conexión, el mensaje indica la dirección y la regla, sin crearla. Con el acceso corporativo, «Servicio de gestión en la nube» lista, crea, cambia y elimina grupos elásticos, grupos de conmutación y reglas de red del servidor (útil también cuando la base rechaza la conexión) y muestra instancias administradas y vínculos; cada solicitud se muestra antes, con el aviso de coste.

<a id="prove-di-carico"></a>

### Pruebas de carga

**Herramientas › Prueba de carga…** ejecuta las consultas de un escenario con varios usuarios a la vez. El escenario es un texto: `utenti=1,10,50` (escalones), `durata`, `riscaldamento` (calentamiento, segundos), `pausa` (milisegundos), `massimo` (tope de sesiones), `modifiche=annulla` (deshacer) o `conferma` (confirmar), y una sección `--- nombre peso=80` por transacción. El informe da transacciones por segundo, percentiles y errores por tipo; se guarda y se compara con uno anterior. En PROD la prueba no arranca, ni con cambios en solo lectura. Línea de órdenes: `load --scenario archivo --connection nombre`. Con `parametri=` (un CSV con títulos o una consulta de lectura) los marcadores `${columna}` toman en cada transacción los valores de una fila al azar. El informe incluye también los parámetros del servidor distintos del predeterminado y, tras el calentamiento, sus indicadores, de modo que la comparación muestra qué ha cambiado. «Carga preparada…» prepara un escenario transaccional o analítico y el script de las tablas con datos generados: no es un banco de pruebas oficial.

**Herramientas › Reproducir carga…** vuelve a ejecutar en la conexión elegida una carga registrada: la exportación CSV de los eventos del servidor o un CSV `session,time,sql`. Se indica la conexión de origen, que debe apuntar a otra base; en PROD no arranca. Cada sesión mantiene orden y pausas, también a otra velocidad. Las instrucciones sin valores o incompletas se cuentan y se listan. Las escrituras solo se envían marcando la casilla y confirmando; una lectura también puede llamar a funciones que escriben. El informe no contiene valores, se guarda y se compara. La carga también se lee de un archivo de traza de sesión o de la caché de planes del origen, indicando lo que falta. «Guardar carga…» la escribe en CSV, si se desea con los valores enmascarados. La comparación señala también los planes estimados que cambian.

<a id="8-assistente-ai"></a>

## 8. Asistente de IA

El asistente genera una consulta a partir de una petición en lenguaje
natural, y explica una consulta. Está desactivado hasta que eliges un
proveedor.

<a id="configurare-provider-e-chiave"></a>

### Configurar el proveedor y la clave

1. Abre **Preferencias › Asistente de IA**.
2. Elige el «Proveedor»: «Anthropic», o bien «Compatible con OpenAI (también
   servidores locales)». «Ninguno (asistente desactivado)» lo desactiva.
3. Escribe el «Modelo» y, para un servicio compatible con OpenAI, la «URL
   del servicio».
4. Pega la «Clave de API» y pulsa «Guardar clave».

La clave va al almacén de credenciales del sistema, nunca al disco en claro.
«Borrar clave» la quita.

Límite: una dirección `http://` en claro con una clave se rechaza, salvo
hacia tu propio equipo.

<a id="generare-e-spiegare"></a>

### Generar y explicar

En la barra **IA** del editor, escribe una pregunta y pulsa «Preguntar».
La barra selecciona automáticamente las tablas que va a describir y
muestra la pregunta y el esquema en la vista previa. Pulsa «Enviar» para
enviar el texto al proveedor. La barra envía la estructura de las tablas
y sus notas sin filas de datos.

«Avanzado…» abre una solicitud independiente. Para generar una consulta
en el diálogo avanzado:

1. En un editor elige **Editor SQL › Asistente de IA…** (Cmd+Mayús+I,
   Ctrl+Mayús+I).
2. Describe la consulta que necesitas.
3. En «Tablas que describir» marca las tablas útiles. Al abrir no hay
   ninguna marcada.
4. Lee el «Texto exacto que se enviará al proveedor».
5. Pulsa «Generar SQL».

La consulta entra en el editor en la posición del cursor, después de un
comentario que la señala.

Queda como una sentencia aparte: a la anterior se le añade el `;` si le falta.

Para explicar una consulta selecciónala en el editor, abre el asistente y
pulsa «Explicar consulta». La explicación aparece en «Respuesta».
«Cancelar» detiene una petición en curso.

<a id="che-cosa-parte-e-che-cosa-non-parte-mai"></a>

### Qué se envía y qué no se envía nunca

En el diálogo avanzado solo se envía lo que ves en la vista previa:
- las instrucciones para el modelo;
- tu petición, o la consulta que hay que explicar;
- el nombre del dialecto SQL;
- solo de las tablas marcadas: nombres, tipos, nulabilidad y claves;
- las notas que has escrito sobre esas tablas y sobre sus columnas
  ([Notas sobre los objetos](#note-sugli-oggetti)), salvo las de las
  columnas enmascaradas.

No se envían nunca:
- comentarios, valores predeterminados y estadísticas de las tablas; solo
  «Optimizar con IA» envía el número de filas y los índices;
- las contraseñas de las bases de datos;
- filas de datos, si no lo pides.

Para enviar filas de datos marca «Incluir algunas filas de muestra de las
tablas seleccionadas». Son datos reales, como máximo cinco filas por tabla.
La casilla vale para una petición: se desmarca después de cada envío. Sin
una conexión en el editor no se envían metadatos.

<a id="nulla-si-esegue-da-solo"></a>

### Nada se ejecuta solo

Una consulta generada nunca se ejecuta sola. La ejecutas tú, después de
leerla. En los entornos protegidos la ejecución pide confirmación de todos
modos.

Las razones están en el [ADR 0009](adr/0009-assistente-ai.md). Qué hace el
proveedor con lo que recibe lo decide su política de privacidad:
[PRIVACY.md](../PRIVACY.md).

<a id="provider-e-variabili-dambiente"></a>

### Proveedores y variables de entorno

En **Preferencias › Asistente de IA**, el «Proveedor» tiene estos
preajustes:

| Preajuste | Dirección predeterminada | Clave | Variable de la clave |
| --- | --- | --- | --- |
| Deer AI SQL | en este ordenador (ver la sección) | no | — |
| Anthropic | `https://api.anthropic.com/v1` | sí | `ANTHROPIC_API_KEY` |
| OpenAI | `https://api.openai.com/v1` | sí | `OPENAI_API_KEY` |
| Ollama | `http://localhost:11434/v1` | no | — |
| LM Studio | `http://localhost:1234/v1` | no | — |
| OpenRouter | `https://openrouter.ai/api/v1` | sí | `OPENROUTER_API_KEY` |
| Azure OpenAI | la dirección del deployment, más «api-version» | sí | `AZURE_OPENAI_API_KEY` |
| Mistral | `https://api.mistral.ai/v1` | sí | `MISTRAL_API_KEY` |
| Groq | `https://api.groq.com/openai/v1` | sí | `GROQ_API_KEY` |
| Google Gemini (API nativa) | `https://generativelanguage.googleapis.com/v1beta` | sí | `GEMINI_API_KEY` |
| Compatible con OpenAI | la dirección que escribes | opcional | — |

**Deer AI SQL** es el modelo propio de Deer Client, `deer-ai-sql-1`: escribe,
corrige y explica SQL para PostgreSQL, SQLite, MySQL y MariaDB y se ejecuta en
este ordenador, así que las peticiones y el esquema no salen de él. Elígelo y
pulsa **Descargar modelo**: Deer Client muestra lo que descarga (el modelo,
3,4 GB, licencia Apache 2.0, y el motor llama.cpp, licencia MIT), comprueba
cada archivo con su huella SHA-256 y lo inicia con la primera petición, solo en
`127.0.0.1`. Necesita unos 4 GB de memoria libre. El motor existe para macOS
con Apple Silicon, Windows y Linux (x64 y ARM64); no para los Mac Intel. Un
`llama-server` ya instalado se usa con la variable `DEER_CLIENT_LLAMA_SERVER`. Para usarlo, pulsa **IA** junto a Ejecutar en el editor SQL, la barra muestra sobre qué **Base de datos** responde, y la cambias ahí; luego escribe la pregunta (por ejemplo «cuántos pedidos hizo cada cliente») y pulsa Intro: la consulta entra en el editor y no se ejecuta sola. Deer Client elige las tablas; con **Avanzado…** las eliges tú. **Corregir** comprueba la consulta bajo el cursor pidiendo su plan, sin ejecutarla; si la base de datos la rechaza, la IA la corrige, Deer Client la vuelve a comprobar y la pone en su lugar (Deshacer para volver). Escribir «corregir» en la barra hace lo mismo.

«Actualizar lista» pide los modelos al servicio, si lo permite. «Lee
imágenes» y «Uso de herramientas» indican qué sabe hacer el modelo elegido.
GitHub Copilot no está: su acceso pasa por un OAuth que no es nuestro.

El proveedor y la clave pueden venir del entorno, por ejemplo en una instalación
gestionada: `DEER_AI_PROVIDER` (el identificador del preajuste: `anthropic`, `openai`,
`deer-ai`, `ollama`, `lmstudio`, `openrouter`, `azure-openai`, `mistral`, `groq`, `gemini`,
`openai-compatible`), `DEER_AI_MODEL`, `DEER_AI_BASE_URL`, `DEER_AI_API_VERSION`
y `DEER_AI_API_KEY`, o bien la variable del preajuste de la tabla. El proveedor
elegido en las preferencias tiene prioridad sobre el entorno; una clave guardada
en el almacén de credenciales tiene prioridad sobre la variable.

<a id="il-pannello-ai"></a>

### El panel de IA

**Editor SQL › Panel de IA** (Cmd+Alt+I, Ctrl+Alt+I) abre a la derecha de
los editores una conversación por conexión. «⧉» lo pasa a una ventana propia
y lo vuelve a acoplar.

- Arrastra al panel tablas y vistas desde el navegador: de la tabla se envía
  la estructura (nombres, tipos, nulabilidad, claves), nunca filas. Arrastra
  un archivo de texto (hasta 1 MB) para ponerlo en el contexto. Cada
  elemento es una etiqueta con «×» para quitarlo.
- «Imagen…» adjunta una imagen al siguiente mensaje, si el modelo lee
  imágenes (hasta 5 MB).
- La respuesta llega por partes; «Detener» la para y conserva el texto
  recibido.
- Si no llega ninguna respuesta (un error, o «Detener» antes de cualquier
  texto), la pregunta vuelve al campo, con sus imágenes, solo en la conversación
  desde la que se envió; no se reenvía sola. Si el campo ya contiene otra cosa,
  espera a que quede libre.
- Un bloque SQL de la respuesta tiene «Insertar en el editor» y «Copiar». No
  hay «Ejecutar»: la consulta entra en el editor con un comentario, y la
  ejecutas tú.
  El comentario indica qué modelo generó la respuesta, aunque después
  cambies de modelo. Si se desconoce el modelo, se omite su nombre.
- «Lo que se envía» muestra el texto exacto de la siguiente petición; las
  líneas muy largas se parten solo en pantalla.
- «Prompts guardados» pone en el campo un prompt de las preferencias, con
  `{selection}`, `{table}` y `{dialect}` ya rellenados. No lo envía.

Si el modelo usa herramientas y en **Preferencias › Asistente de IA** está
marcado el uso de herramientas, el modelo puede pedir la estructura de una
tabla, algunas filas de muestra (como máximo cinco) o proponer una consulta.
Cada petición aparece en la conversación con «Permitir» y «Denegar»: sin tu
clic no se envía nada, y las filas solo se envían con el clic en esa
petición. Una consulta propuesta no se ejecuta.

Las conversaciones están en memoria. Con «Guardar las conversaciones en
este equipo» se guardan en la carpeta de datos, en `ai-chats/`, sin las
imágenes; al quitar la marca se borran.

<a id="---ai-nelleditor"></a>

### `-- @ai` en el editor

Escribe una línea `-- @ai elenca i clienti di Londra` y, con el cursor en
esa línea, pulsa Cmd+Alt+K (Ctrl+Alt+K). La consulta propuesta aparece bajo
la línea como sugerencia: Tab la acepta, Esc la rechaza. Se envían la
petición, el dialecto y el contexto del panel de IA para esa conexión. No
se ejecuta nada.

<a id="query-nel-tempo"></a>

### Consultas en el tiempo

**Consultas lentas › En el tiempo…** compara dos periodos para encontrar qué ha cambiado.

Marque «Tomar instantáneas de esta conexión»: Deer Client lee los contadores a intervalos, solo mientras está abierto y la conexión activa, y los guarda en este equipo sin los valores escritos en las consultas. Donde el servidor conserva un historial (SQL Server con Query Store, Oracle con AWR, que requiere licencia) puede usarlo en lugar de las instantáneas.

Elija los periodos y pulse «Comparar»: verá las consultas empeoradas, nuevas, con plan cambiado y más ejecutadas. El gráfico marca los reinicios del servidor y los tramos sin datos. La antigüedad y el espacio máximos se eligen arriba; «Borrar todo» elimina las instantáneas.

<a id="correggi-con-lai"></a>

### Corregir con IA

Cuando una sentencia falla, sobre el editor aparece «Corregir con IA». La
ventana muestra qué se envía: la sentencia, el mensaje de error y la
estructura de las tablas que la sentencia nombra. Después de «Enviar»,
«Mostrar en el editor» presenta la corrección como diferencia sobre la
sentencia: Tab la acepta, Esc la rechaza. Si en cambio la simulación no
arranca porque falta configurarla, por ejemplo sin un modelo elegido, en su
lugar está «Ajustes…».

Para verlas todas juntas abre **Consultas lentas** y pulsa «Analizar todas»: Deer
Client lee el plan de cada consulta de la lista, sin ejecutarla, como máximo de
las 100 más costosas. Arriba están los índices propuestos, cada uno una sola vez
con las consultas a las que ayudaría; debajo, las consultas por tiempo total.
Aquellas cuyo plan no se puede leer quedan en la lista con el motivo. «Cancelar»
conserva lo ya leído, «Exportar…» guarda todo en un archivo Markdown. En Oracle
el plan se pide en el esquema en que se ejecutó la consulta; PostgreSQL no lo
dice, así que vale el esquema de la conexión.

Elige un índice y pulsa «Efecto en las consultas…» para saber qué haría antes de
crearlo. En PostgreSQL con la extensión `hypopg` Deer Client pide el plan de cada
consulta con y sin el índice: ves el coste antes y después y cuántas consultas
mejoran, empeoran o no cambian. Quita la marca «Contar» a las que no quieras en
la cuenta. En las demás bases de datos, Oracle incluido, la lista muestra las
consultas que el índice puede ayudar y las que escriben en su tabla, sin un
coste «después». Esta comparación no crea el índice ni ejecuta las consultas. El coste añadido en las escrituras
no está incluido.

*

**Administración → Analizar un grupo de consultas…** reúne consultas de archivos `.sql`, vistas y rutinas, consultas ejecutadas y planes en memoria, y las pasa al mismo análisis. «Tamaños estimados» muestra el espacio de cada índice y los índices que haría innecesarios; con un límite en MB enumera también los excluidos. «Recordar los planes» y, tras un cambio de estadísticas, parámetros, versión o base de datos, «Comparar con los planes recordados» enumeran las consultas cuyo plan cambió. De cada índice dice también cuántas escrituras del grupo tendrán que actualizarlo. Por cada fila escrita estima además el espacio añadido y las páginas leídas y escritas, a partir del ancho de las columnas y la profundidad del índice, y muestra la fórmula. Por cada fila escrita estima además el espacio añadido y las páginas leídas y escritas, a partir del ancho de las columnas y la profundidad del índice, y muestra la fórmula.

En la ventana que compara dos periodos, donde el servidor guarda el historial de consultas, la pestaña «Empeoradas por métrica» compara la media por ejecución de duración, CPU, lecturas, escrituras, memoria o la métrica elegida entre las consultas más pesadas del segundo periodo. Una métrica que la versión no tiene se indica como no disponible.

<a id="ottimizza-con-lai"></a>

### Optimizar con IA

**Editor SQL › Optimizar con IA…** pregunta al asistente por qué una consulta es lenta
y cómo hacerla más rápida. La opción está también en el menú del botón
derecho, y el botón en la ventana de los
[consejos](#consigli-per-una-query) abierta desde el editor.

1. Pon el cursor en la sentencia y elige la opción. En PostgreSQL y Oracle
   Deer Client lee el plan estimado, sin ejecutar la consulta; en las demás
   bases de datos la solicitud sale sin plan, y la ventana lo dice.
2. Revisa el texto: están la consulta, la estructura de las tablas, el plan,
   los índices y el número de filas de las tablas. No hay filas de datos, pero
   los valores usados en la consulta, incluidos los parámetros, aparecen en el
   plan.
3. Pulsa «Enviar». La respuesta explica el problema y propone como máximo tres
   cambios: consultas reescritas o índices.
4. «Verificar y comparar» pide a la base de datos el plan de cada propuesta, sin
   ejecutarla, y las muestra junto a la consulta original: coste estimado,
   diferencia y resultado. Las más baratas están arriba; al final están las más
   costosas, las que devuelven otras columnas y las que la base de datos
   rechaza.
5. Elige una fila. «Mostrar en el editor» la presenta como diferencia: Tab la
   acepta, Esc la rechaza. «Comparar los planes» pone los dos planes uno al
   lado del otro. «Corregir con IA» devuelve una propuesta rechazada, con su
   error, una sola vez. «Abrir todas las propuestas», en la ventana de la
   respuesta, las pone en un editor nuevo, cada una con su motivo.

El coste es una estimación: uno más bajo no garantiza una consulta más rápida.
El plan no demuestra que el resultado sea el mismo, así que compruébalo antes
de usar una versión nueva. Un índice no se crea: en PostgreSQL con `hypopg` se
prueba su efecto, en los demás no. La verificación usa una conexión aparte: no
toca la transacción abierta y no ve las tablas temporales del editor.

Para tener los tiempos reales pulsa «Probar los tiempos…»: elige las propuestas,
cuántas rondas hacer y el tiempo máximo de cada consulta. **Aquí las consultas
se ejecutan**, así que una confirmación dice cuántas son y en qué conexión; en
UAT y PROD avisa también de la carga. Las versiones se ejecutan una por una, por
turnos, y cuenta el tiempo mediano. Al lado están las filas, la comparación con
el resultado original y, en Oracle si puedes leer `V$MYSTAT`, CPU y lecturas. El
orden de las filas cuenta solo si la consulta original tiene un `ORDER BY`. Una
propuesta con un resultado distinto se marca como no equivalente. «Cancelar»
detiene todo y conserva las medidas ya tomadas. Solo se ejecutan lecturas:
`SELECT … FOR UPDATE` y las consultas que avanzan una secuencia se rechazan, pero
una función que escribe puede no reconocerse.

Ninguna propuesta se ejecuta sola. Deer AI SQL está entrenado en PostgreSQL,
SQLite, MySQL y MariaDB: con otros dialectos la ventana te avisa.

<a id="descrivi-con-lai"></a>

### Describir con IA

En el menú de una tabla, vista, procedimiento o función del navegador,
«Describir con IA» envía el DDL y las referencias del objeto, sin filas. Si
la base de datos admite comentarios, «Guardar como COMMENT…» propone la
sentencia con la primera frase de la respuesta; la ves y la confirmas como
cualquier cambio.

<a id="server-mcp-per-gli-agenti"></a>

### Servidor MCP para los agentes

**Preferencias › Servidor MCP** activa un servidor [MCP](https://modelcontextprotocol.io)
en `127.0.0.1`, apagado hasta que lo activas. Un agente como Claude Code puede:

- enumerar las conexiones (solo los nombres), los esquemas, las tablas y las vistas;
- leer la estructura de una tabla o de una vista;
- ejecutar una consulta de solo lectura: solo `SELECT`, `WITH` y `EXPLAIN`
  (no `EXPLAIN ANALYZE`); lo demás se rechaza antes de llegar a la base de
  datos, y la consulta se ejecuta en la conexión de los metadatos, en solo
  lectura.

Cada consulta pide confirmación en Deer Client. «Permitir siempre en esta
conexión» evita la pregunta, pero nunca vale en las conexiones UAT y PROD.
Cada petición pasa al historial de consultas.

El servidor exige un token, que está en el almacén de credenciales: «Copiar
token» lo pone en el portapapeles, «Nuevo token» lo cambia. Para registrarlo
en Claude Code, con Deer Client abierto y el servidor activado:

```sh
export DEER_MCP_TOKEN=...   # el token copiado
claude mcp add --transport http deer-client http://127.0.0.1:7471/mcp \
  --header "Authorization: Bearer ${DEER_MCP_TOKEN}"
```

O bien con el lanzador stdio, que lee el puerto y el token por sí mismo (el
token, del almacén de credenciales o de `DEER_MCP_TOKEN`):

```sh
claude mcp add deer-client -- /percorso/di/deer-client --mcp-stdio
```

Las razones están en el [ADR 0013](adr/0013-pannello-ai-provider-e-mcp.md).

<a id="9-plugin-esterni-e-aggiornamenti"></a>

## 9. Complementos externos y actualizaciones

<a id="plugin-esterni"></a>

### Complementos externos

Un complemento externo añade una o varias bases de datos sin cambiar la
aplicación. Un complemento de confianza ejecuta código con tus mismos
permisos. Por eso Deer Client solo lo carga si:

1. es un archivo `.jar` o `.zip` en la carpeta de complementos;
2. está firmado por completo, por un solo firmante;
3. tú confías en la huella de ese firmante;
4. declara que acepta esta versión de Deer Client;
5. no lo has desactivado.

De lo contrario aparece como bloqueado, con el motivo, y su código no se
ejecuta. Para instalar uno:

1. Abre **Herramientas › Complementos…**.
2. Pulsa «Abrir carpeta» y copia ahí el archivo.
3. Reinicia Deer Client. El complemento está bloqueado: «firmante no
   confiable».
4. Compara la huella mostrada con la que ha publicado el autor, en un canal
   distinto al del archivo.
5. Selecciona el complemento, pulsa «Confiar en el firmante…» y confirma.
6. Reinicia Deer Client.

Desde la misma ventana: «Revocar confianza…» y «Activar o desactivar».
Conviene saber:
- los cambios valen desde el siguiente inicio;
- confiar en un firmante vale para todos sus complementos;
- cuenta la huella, no la caducidad del certificado;
- una conexión cuyo complemento está desactivado o falta conserva su
  controlador: «Editar…» lo indica, y solo lo cambia si eliges otro.

Cómo se escribe y se firma un complemento está en [PLUGINS.md](PLUGINS.md).

<a id="aggiornamenti"></a>

### Actualizaciones

Una compilación configurada con una dirección y una clave pública lee las actualizaciones de un manifiesto firmado. Una compilación normal lee las versiones públicas en GitHub: verifica el SHA-256 del paquete, no una firma, y solo busca por sí sola si activas la comprobación automática. Si la aplicación se instaló con un gestor de paquetes reconocido (el repositorio apt o dnf, Homebrew, Scoop), la ventana solo indica el comando y no descarga nada; el administrador puede prohibir la búsqueda con `forbidUpdateCheck` en la política.

Para actualizar («Omitir esta versión» hace que no se vuelva a proponer sola):

1. Elige **Ayuda › Buscar actualizaciones…**.
2. Si hay una versión nueva, lee las notas de la versión.
3. Pulsa «Descargar y verificar», después «Instalar…», y confirma.

Con la aplicación instalada se abre el instalador verificado: cierra Deer
Client antes de terminar. Con la aplicación portátil, la versión nueva se
descomprime en una carpeta nueva, y la aplicación en uso queda como está.
Para conservar los ajustes copia la carpeta `deer-client-portable` en la
nueva.

Nada se instala solo. La comprobación automática se hace como máximo una
vez al día, y se desactiva en **Preferencias › Avanzado**, en la línea
«Actualizaciones». Cómo verifica el cliente una actualización está en
[SECURITY.md](../SECURITY.md) y en el
[ADR 0010](adr/0010-aggiornamenti-firmati.md).

<a id="10-sicurezza-e-privacy"></a>

## 10. Seguridad y privacidad

Aquí está lo que necesita quien usa el cliente. El detalle está en
[SECURITY.md](../SECURITY.md) y [PRIVACY.md](../PRIVACY.md).

<a id="dove-stanno-i-segreti"></a>

### Dónde están los secretos

| Secreto | Dónde |
| --- | --- |
| Contraseña de una conexión | Almacén del sistema, si marcas la casilla. Si no, en memoria. |
| Contraseña o frase de contraseña SSH | Almacén del sistema, si lo pides. Si no, se pide en cada apertura. |
| Clave de API del asistente de IA | Almacén del sistema. |

Ninguno de ellos acaba en los archivos de configuración, en los registros,
en las exportaciones ni en los mensajes de error. Sin un almacén del sistema
las contraseñas quedan en memoria durante la sesión. No hay un archivo
cifrado de reserva: consulta el
[ADR 0002](adr/0002-credenziali-nell-archivio-del-sistema.md).

<a id="che-cosa-si-scrive-su-disco"></a>

### Qué se escribe en el disco

- las conexiones, sin contraseñas;
- el historial de consultas: texto SQL, duración, resultado;
- la sesión, con el texto de los editores y notebooks abiertos y los nombres de
  los objetos abiertos;
- las preferencias, los controladores descargados y los registros. Los
  registros no contienen contraseñas ni el texto de los resultados.

Atención:
- el historial y la sesión contienen el texto de tus consultas. Si una
  consulta contiene un dato confidencial, ese dato está en el disco. El
  historial se borra con «Borrar»;
- un archivo exportado contiene los datos que exportas. Protégelo como los
  datos.

Deer Client no tiene telemetría y no contacta con servicios propios. Solo se
conecta a lo que pides: tus bases de datos, Maven Central para un
controlador que aceptas descargar, el proveedor de IA que
configuras.

<a id="protezioni-contro-gli-errori"></a>

### Protecciones contra los errores

- `DROP`, `TRUNCATE`, y `DELETE` o `UPDATE` sin `WHERE` piden siempre
  confirmación, y la pregunta nombra la conexión, el entorno y la base de datos.
- En los entornos UAT y PROD cada cambio pide confirmación.
- Una conexión de solo lectura rechaza los cambios.
- Cada cambio de la estructura y cada guardado de los datos muestra antes
  el SQL.
- Una consulta generada por el asistente no se ejecuta sola.

Estas protecciones reducen los errores. No sustituyen a los permisos de la
base de datos: para impedir de verdad un cambio usa un usuario que no pueda
hacerlo.

<a id="pacchetti-non-firmati"></a>

### Paquetes sin firmar

Hoy los paquetes no llevan la firma del sistema: Gatekeeper en macOS y
SmartScreen en Windows avisan en el primer inicio. Quien descarga un paquete
a mano confía en HTTPS. No se ha hecho ninguna auditoría externa. Para
informar de una vulnerabilidad no abras una issue pública: sigue
[SECURITY.md](../SECURITY.md).

<a id="11-scorciatoie"></a>

## 11. Atajos

La lista, con una búsqueda, está también en **Ayuda › Atajos de teclado**.
En macOS, «Alt» es la tecla Opción.

| Menú | Comando | macOS | Windows y Linux |
| --- | --- | --- | --- |
| Archivo | Nueva conexión… | Cmd+Mayús+N | Ctrl+Mayús+N |
| Archivo | Nuevo script SQL | Cmd+T | Ctrl+T |
| Archivo | Nueva consola SQL | Cmd+Alt+T | Ctrl+Alt+T |
| Archivo | Abrir archivo SQL… | Cmd+O | Ctrl+O |
| Archivo | Guardar | Cmd+S | Ctrl+S |
| Archivo | Guardar como… | Cmd+Mayús+S | Ctrl+Mayús+S |
| Archivo | Guardar todo | Cmd+Alt+S | Ctrl+Alt+S |
| Archivo | Cerrar pestaña | Cmd+W | Ctrl+W |
| Archivo | Cerrar todas las pestañas | Cmd+Mayús+W | Ctrl+Mayús+W |
| Archivo | Reabrir la pestaña cerrada | Cmd+Mayús+T | Ctrl+Mayús+T |
| Archivo | Salir | Cmd+Q | Alt+F4 |
| Edición | Deshacer | Cmd+Z | Ctrl+Z |
| Edición | Rehacer | Cmd+Mayús+Z | Ctrl+Y |
| Edición | Cortar | Cmd+X | Ctrl+X |
| Edición | Copiar | Cmd+C | Ctrl+C |
| Edición | Pegar | Cmd+V | Ctrl+V |
| Edición | Seleccionar todo | Cmd+A | Ctrl+A |
| Edición | Buscar | Cmd+F | Ctrl+F |
| Edición | Reemplazar | Cmd+Alt+F | Ctrl+Alt+F |
| Edición | Formatear SQL | Cmd+Mayús+F | Ctrl+Mayús+F |
| Edición | Comentar/descomentar | Cmd+/ | Ctrl+/ |
| Edición | Autocompletar | Ctrl+Espacio | Ctrl+Espacio |
| Edición | Paleta de comandos… | Cmd+Mayús+P | Ctrl+Mayús+P |
| Edición | Preferencias… | Cmd+, | Ctrl+, |
| Edición | Buscar siguiente | F3 | F3 |
| Edición | Buscar anterior | Mayús+F3 | Mayús+F3 |
| Edición | Comentar/descomentar bloque | Cmd+Alt+/ | Ctrl+Alt+/ |
| Navegar | Pestaña anterior | Cmd+Mayús+[ | Ctrl+RePág |
| Navegar | Pestaña siguiente | Cmd+Mayús+] | Ctrl+AvPág |
| Navegar | Atrás | Cmd+[ | Alt+Izquierda |
| Navegar | Adelante | Cmd+] | Alt+Derecha |
| Navegar | Buscar en la base de datos… | Cmd+Mayús+D | Ctrl+Mayús+D |
| Navegar | Ir a la línea… | Cmd+L | Ctrl+L |
| Editor SQL | Ejecutar la sentencia actual | Cmd+Intro | Ctrl+Intro |
| Editor SQL | Ejecutar script | Cmd+Mayús+Intro | Ctrl+Mayús+Intro |
| Editor SQL | Plan de ejecución | Cmd+E | Ctrl+E |
| Editor SQL | Plan con ejecución (ANALYZE) | Cmd+Mayús+E | Ctrl+Mayús+E |
| Editor SQL | Asistente de IA… | Cmd+Mayús+I | Ctrl+Mayús+I |
| Editor SQL › Ejecutar | Ejecutar en una pestaña nueva | Cmd+Alt+Intro | Ctrl+Alt+Intro |
| Editor SQL › Ejecutar | Ejecutar script en pestañas separadas | Cmd+Alt+Mayús+Intro | Ctrl+Alt+Mayús+Intro |
| Editor SQL › Ejecutar | Ejecutar desde el cursor hasta el final | Alt+Mayús+Intro | Alt+Mayús+Intro |
| Editor SQL › Ejecutar | Contar filas de la consulta | Cmd+Alt+Mayús+C | Ctrl+Alt+Mayús+C |
| Editor SQL › Ver | Mostrar/ocultar resultados | Cmd+Mayús+R | Ctrl+Mayús+R |
| Editor SQL › Ver | Maximizar/restaurar resultados | Cmd+Mayús+M | Ctrl+Mayús+M |
| Editor SQL › Ver | Pestaña de resultados siguiente | Cmd+Alt+Derecha | Ctrl+Alt+Derecha |
| Editor SQL › Ver | Esquema del script | Cmd+Alt+O | Ctrl+Alt+O |
| Base de datos | Historial de consultas… | Cmd+Mayús+H | Ctrl+Mayús+H |
| Base de datos | Registro de consultas | Cmd+Mayús+L | Ctrl+Mayús+L |
| Base de datos | Actualizar los datos | F5 | F5 |
| Ventana | Panel lateral | Cmd+B | Ctrl+B |
| Ventana | Pantalla completa | Ctrl+Cmd+F | F11 |
| Ayuda | Atajos de teclado | Cmd+Mayús+/ | Ctrl+Mayús+/ |
| Ayuda | Manual | F1 | F1 |
| En todas partes | Ir al objeto… | Cmd+Mayús+O | Ctrl+Mayús+O |
| En todas partes | Pestaña siguiente | Ctrl+Tab | Ctrl+Tab |
| En todas partes | Pestaña anterior | Ctrl+Mayús+Tab | Ctrl+Mayús+Tab |

Teclas que no están en los menús:

| Dónde | Tecla | Qué hace |
| --- | --- | --- |
| Editor | Tab | Expande una plantilla, o aplica sangría. |
| Editor | Cmd+clic, Ctrl+clic | Abre la tabla que está bajo el ratón. |
| Editor | Cmd+Mayús+U, Ctrl+Mayús+U (Linux: Ctrl+Alt+U) | Mayúsculas. |
| Autocompletado | Arriba, Abajo, Intro o Tab, Esc | Elige, inserta, cierra. |
| Barra de búsqueda | Intro, Mayús+Intro, Esc | Siguiente, anterior, cierra. |
| Cuadrícula | Cmd+C, Ctrl+C | Copia las celdas seleccionadas. |
| Cuadrícula | Mayús+Intro | Abre o cierra el panel «Valor». |
| Cuadrícula modificable | Cmd+V, Ctrl+V | Pega filas. |
| Navegador | Doble clic | Abre la conexión, o los datos de una tabla. |
| Navegador | Esc | Cancela la conexión que se está abriendo. |
| Panel Scripts | Intro, F2, Supr | Abre, renombra, elimina. |

<a id="12-problemi-comuni"></a>

## 12. Problemas frecuentes

<a id="il-driver-di--non-è-disponibile"></a>

### «El controlador de … no está disponible»

El controlador no está incluido y no se ha descargado: has rechazado la
descarga, o la descarga ha fallado. Comprueba que el equipo llega a Maven
Central. Después abre
**Herramientas › Administrador de controladores…**,
selecciona el controlador y pulsa «Descargar de nuevo». Un archivo que no
coincide con su huella se rechaza: vuelve a intentar la descarga.

<a id="duckdb-non-si-apre-su-un-mac-con-processore-intel"></a>

### DuckDB no se abre en un Mac con procesador Intel

El mensaje es «El controlador DuckDB … no contiene la biblioteca nativa
para este sistema (macos_amd64)». El controlador que usa el cliente ya no
trae la biblioteca para macOS en Intel. No hay una solución en el cliente:
usa un Mac con Apple silicon, Windows o Linux.

<a id="la-password-è-sbagliata"></a>

### La contraseña es incorrecta

La apertura falla con «No se pudo conectar a «negozio»» y el mensaje de la
base de datos.

1. Botón derecho sobre la conexión, «Editar…».
2. Vuelve a escribir la contraseña y pulsa «Probar conexión».
3. Confirma: la contraseña nueva sustituye a la guardada.

Si el cliente pide la contraseña en cada inicio, la conexión no la guarda,
o bien falta el almacén del sistema: consulta
[Contraseñas](#password-e-archivio-del-sistema).

<a id="il-server-non-ha-risposto-entro--secondi"></a>

### «El servidor no respondió en … segundos»

El servidor no ha respondido dentro del tiempo de espera de conexión.
Comprueba el host, el puerto y la red, y el túnel SSH o el proxy si los
usas. Si el servidor solo es lento, aumenta el «Tiempo de espera de
conexión»: consulta
[más arriba](#tempo-dapertura-e-annullare-unapertura).

<a id="la-connessione--è-in-sola-lettura-listruzione-non-è-stata-eseguita"></a>

### «La conexión … es de solo lectura: la sentencia no se ha ejecutado»

La conexión tiene marcada la casilla «Solo lectura» y la sentencia modifica
algo. Para modificar de verdad: «Editar…», quita la marca, confirma y
vuelve a abrir la conexión.

<a id="il-risultato-non-si-modifica"></a>

### El resultado no se puede modificar

La cuadrícula indica por qué: la conexión es de solo lectura; el resultado
«no procede de una sola tabla»; la tabla «no tiene una clave primaria que identifique una sola fila»; o bien
«faltan en el resultado las columnas clave», que hay que añadir a la
`SELECT`. Como alternativa, abre la tabla desde el navegador y modifica la
página «Datos».

<a id="il-salvataggio-dice-che-una-modifica-ha-toccato--righe-invece-di-una"></a>

### El guardado dice que un cambio «ha afectado a … filas en lugar de una»

Un `UPDATE` o un `DELETE` del guardado no ha encontrado exactamente una
fila: normalmente otra persona la ha cambiado o borrado. Donde la base de datos
tiene transacciones, el guardado se deshace por completo. Vuelve a leer los
datos antes de reintentarlo.

<a id="nessun-agente-ssh-in-esecuzione"></a>

### «Ningún agente SSH en ejecución»

Has elegido «Agente SSH», pero la variable `SSH_AUTH_SOCK` no está definida
para Deer Client. Inicia el agente y Deer Client desde la misma sesión, o
bien elige «Clave privada».

<a id="il-backup-non-parte-o-esce-con-un-codice-derrore"></a>

### La copia de seguridad no arranca, o termina con un código de error

«No se encontró pg_dump ni en la carpeta elegida ni en PATH»: la herramienta
no está instalada, o está en otro sitio. Indica la «Carpeta de
herramientas».

«La herramienta terminó con el código …»: la herramienta ha arrancado y ha
fallado. Lee su salida en la ventana. Un caso frecuente con PostgreSQL: un
`pg_dump` más antiguo que el servidor se niega a hacer la copia de
seguridad. Instala un `pg_dump` de la versión del servidor, o más nuevo, e
indica su carpeta.
