<a id="manuale-di-deer-client"></a>

# Manual do Deer Client

Este guia é para quem usa o Deer Client. Ele explica como fazer cada coisa,
um passo de cada vez. Os nomes de menus, botões e campos são os da interface
em português. Um caminho como **Ferramentas › Backup…** é um
item de menu. Os atalhos aparecem primeiro para macOS, depois para Windows e
Linux.

Os exemplos usam o banco de dados de teste `negozio`, com as tabelas
`clienti` e `ordini`: ele é criado por [negozio.sql](negozio.sql).

<a id="indice"></a>

## Índice

1. [Primeira inicialização](#1-primo-avvio)
2. [Conexões](#2-connessioni)
3. [Navegador e objetos](#3-navigator-e-oggetti)
4. [Editor SQL](#4-editor-sql)
5. [Resultados e dados](#5-risultati-e-dati)
6. [Transações](#6-transazioni)
7. [Ferramentas](#7-strumenti)
8. [Assistente de IA](#8-assistente-ai)
9. [Plugins externos e atualizações](#9-plugin-esterni-e-aggiornamenti)
10. [Segurança e privacidade](#10-sicurezza-e-privacy)
11. [Atalhos](#11-scorciatoie)
12. [Problemas comuns](#12-problemi-comuni)

<a id="1-primo-avvio"></a>

## 1. Primeira inicialização

<a id="installare"></a>

### Instalar

Os pacotes incluem o runtime Java: não é preciso instalar mais nada. Os
passos para cada sistema estão em [INSTALLATION.md](../INSTALLATION.md). Hoje
os pacotes não são assinados: na primeira inicialização o sistema avisa, e a
mesma página explica como prosseguir. As plataformas realmente testadas estão
em [PLATFORM-COMPATIBILITY.md](../PLATFORM-COMPATIBILITY.md).

<a id="lintroduzione"></a>

### A introdução

Na primeira inicialização, quando ainda não há nenhuma conexão, abre-se a
introdução: cenas animadas curtas que mostram os comandos principais, com os
atalhos em uso neste computador. Ela avança sozinha: «Pausar» a detém,
«Próximo» e «Voltar» a percorrem, «Pular» ou `Esc` a fecham. Se o sistema
pede menos animações, ou com um leitor de tela ligado, as cenas ficam paradas
e você avança à mão. Os dados mostrados são fictícios: nenhum banco de dados
é tocado. Para abri-la de novo: **Ajuda › Introdução animada**.

Em **Preferências** você também escolhe a escala da interface (de 100 a 200%, sem reiniciar), o alto contraste sobre o tema claro ou escuro e a redução de movimento, que por padrão segue o sistema. O zoom do editor e da grade fica separado.

<a id="la-finestra"></a>

### A janela

![A janela com navegador, editor e resultados](assets/editor-light.png)

- **Os menus**: Arquivo, Editar, Navegar, Editor SQL, Favoritas, Banco de
  dados, Ferramentas, Janela, Ajuda. As ferramentas ficam no menu
  **Ferramentas**.
- **A barra de ferramentas**: «Conexão», «Editor SQL», abrir, salvar, salvar
  tudo, «Histórico», transações pendentes, «Comandos», tema e preferências.
- **O painel lateral**, com duas abas: «Bancos de dados» (o navegador)
  e «Scripts».
- **As abas no centro**: editores SQL, páginas dos objetos, diagramas. Para
  reordená-las, arraste-as. Quando duas páginas
  de objetos têm o mesmo nome, o título informa também a conexão ou o esquema.
- **A barra de status**: informa qual cofre de credenciais está em uso e,
  enquanto uma conexão é aberta, mostra o nome dela com «Cancelar».

O menu **Janela** mostra ou oculta «Painel lateral» (Cmd+B, Ctrl+B), «Barra
de ferramentas» e «Barra de status». «Redefinir layout» devolve tudo ao
estado original. Ao fechar, o client lembra as abas abertas, o texto delas e
o layout.

Para encontrar um comando, pressione Cmd+Shift+P (Ctrl+Shift+P) ou
«Comandos»: digite parte do nome e pressione Enter.
**Ajuda › Atalhos de teclado** lista os atalhos; **Ajuda › Dicas** dá
algumas sugestões.

<a id="aiuto-in-linea-e-giri-guidati"></a>

### Ajuda integrada e tours guiados

Este manual também está dentro do aplicativo: **Ajuda › Manual** (F1). Não é
preciso rede.

- À esquerda fica o índice. O campo «Pesquisar no manual» encontra as seções
  que contêm todas as palavras digitadas, sem considerar acentos nem
  maiúsculas; Enter abre o primeiro resultado.
- F1, ou o botão «?» em um diálogo ou em uma janela, abre a seção do que
  você está fazendo. Na janela principal a seção depende do painel com o
  foco: navegador, editor, resultados. O «?» da barra de status
  faz o mesmo.
- «Voltar» e «Avançar» percorrem de novo as seções lidas; um link para
  outra página do projeto abre no navegador web.
- O navegador, Scripts e o painel de IA têm cada um o seu
  «?» no topo.
- Em um bloco de código, «Copiar» coloca o texto na área de transferência.
  Na seção de uma função que tem tour guiado, «Iniciar o tour guiado»,
  abaixo do título, inicia o tour. Se você abriu a ajuda a partir de uma
  caixa de diálogo, o tour escolhido começa quando ela é fechada.
- O manual está nos seis idiomas da interface. Uma seção ainda não
  traduzida aparece em italiano, e a ajuda informa isso no topo da página.

**Ajuda › Tours guiados** mostra, na interface de verdade, as partes de uma
função grande, um passo de cada vez: o tour inicial, os painéis
personalizados, a comparação de dados e o construtor de
consultas. Próximo, Voltar, Pular; Esc sai. O tour dos painéis e o da
comparação abrem a janela deles na conexão selecionada.

<a id="tema-e-lingua"></a>

### Tema e idioma

- **Tema**: escolha «Tema claro» ou «Tema escuro» no menu **Janela › Tema**, ou
  pressione o botão do tema na barra de ferramentas.
- **Idioma**: abra **Editar › Preferências…** (Cmd+, ou Ctrl+,). Na seção
  «Geral» escolha «Idioma do sistema», «Italiano» ou «English». O idioma
  muda na próxima inicialização.
- **Fonte**: na seção «Editor» das preferências escolha a fonte e o tamanho do
  editor e da grade. Vazio ou 0 é o valor do tema.

![As preferências](assets/preferences-light.png)

<a id="dove-stanno-i-dati"></a>

### Onde ficam os dados

O Deer Client mantém três pastas: configuração, dados e logs. O caminho
depende do sistema: a tabela está em
[ARCHITECTURE.md](../ARCHITECTURE.md#dove-stanno-i-dati). A pasta em uso
aparece em **Preferências › Avançado**, na linha «Configuração», e em
**Ajuda › Sobre o Deer Client**. As senhas não ficam ali: veja
[Senhas](#password-e-archivio-del-sistema).

<a id="modalità-portatile"></a>

### Modo portátil

No modo portátil, configuração, histórico e logs ficam em uma única pasta
ao lado do aplicativo.

1. Baixe o zip portátil e extraia-o.
2. Inicie o aplicativo a partir dali: ao lado fica a pasta
   `deer-client-portable`.

Ele também é ativado com a variável de ambiente `DEER_CLIENT_HOME`, que
indica a pasta a usar. As preferências mostram então «modo portátil».

Se você mover ou copiar a pasta, as conexões com arquivos de banco de dados
que estão dentro dela, como «Exemplo — loja», abrem os da pasta nova. Os
arquivos escolhidos fora da pasta ficam onde estão.

Limite: as senhas continuam no cofre de credenciais do sistema, não na
pasta. Em outro computador o client as pede de novo.

<a id="2-connessioni"></a>

## 2. Conexões

<a id="creare-una-connessione"></a>

### Criar uma conexão

1. Escolha **Arquivo › Nova conexão…** (Cmd+Shift+N, Ctrl+Shift+N), ou o
   botão «Conexão».
2. Na aba «Principal» escolha o tipo no campo «Banco de dados» e digite um
   «Nome», por exemplo `negozio`.
3. Preencha os campos do banco de dados, que mudam conforme o tipo.
4. Digite «Usuário» e «Senha».
5. Pressione «Testar conexão»: aparece ✓ com a versão do servidor, ou ✗
   com o erro.
6. Confirme. A conexão aparece no navegador: um clique duplo a abre.
   A linha mostra a sigla do motor, o nome, o ambiente e o host ou o
   arquivo; se o painel é estreito, o host é abreviado com reticências e o
   nome fica inteiro.

| Banco de dados | Campos |
| --- | --- |
| Em arquivo, como o SQLite | «Arquivo», a escolher com «Procurar…». Sem usuário nem senha. |
| PostgreSQL, MySQL, MariaDB, SQL Server | «Host», «Porta», «Banco de dados». |
| Oracle | «Host», «Porta», «Nome do serviço / SID». Marque «Usar SID em vez do nome do serviço» se você indicar um SID. |
| JDBC genérico | A URL é escrita à mão: veja [abaixo](#jdbc-generico). |

Em «Avançado» ficam «URL JDBC» e «Propriedades JDBC». A URL vazia é
montada a partir dos campos; ela serve para os casos especiais, como TNS e
wallet do Oracle. As propriedades vão uma por linha, `chave=valor`.

No navegador, o botão direito sobre uma conexão oferece «Editar…»,
«Duplicar…» e «Excluir…». Excluir remove também a senha salva. O banco de
dados não é alterado.

Limite: uma URL que contém uma senha é recusada. A senha vai no campo
dela.

<a id="driver-scaricati-col-consenso"></a>

### Drivers baixados com consentimento

Os drivers de SQLite, PostgreSQL e H2 estão incluídos. Os de Oracle, MySQL,
MariaDB, SQL Server e DuckDB não: na lista eles trazem a indicação «driver a
baixar». Na primeira vez que você testa ou abre uma conexão assim:

1. O client mostra as coordenadas no Maven Central, a licença e o tamanho
   do driver, e pergunta se deve baixá-lo.
2. Se você aceita, ele o baixa e o verifica com SHA-256 antes do uso.
3. Se você recusa, a conexão não é aberta.

Para gerenciar os drivers abra
**Ferramentas › Gerenciador de drivers…**, ou «Gerenciar
drivers baixados…» na aba «Driver» da conexão. A lista informa versão,
licença, status e arquivo. «Excluir» remove o arquivo: as conexões que o
usam o baixarão novamente. «Baixar novamente» o obtém de novo, com o mesmo
pedido de consentimento. O arquivo anterior permanece até a
nova cópia ser baixada e verificada: se o download falhar, o driver continua
funcionando. Os drivers incluídos não aparecem aqui.

Limite: Oracle, MySQL, MariaDB e SQL Server ainda não foram testados contra
um servidor real. O estado de cada banco de dados está em
[PLATFORM-COMPATIBILITY.md](../PLATFORM-COMPATIBILITY.md).

<a id="jdbc-generico"></a>

### JDBC genérico

Para um banco de dados que o Deer Client não conhece, você pode usar o
driver JDBC dele.

1. No campo «Banco de dados» escolha «JDBC genérico».
2. Na aba «Driver» pressione «Adicionar JAR» e escolha os arquivos do driver.
3. Digite a «Classe do driver», por exemplo `com.example.jdbc.Driver`.
4. Na aba «Principal» abra «Avançado» e digite a «URL JDBC».

São necessários os três: pelo menos um JAR, a classe e a URL. Um driver
adicionado assim executa código no seu computador: use só arquivos em que
você confia.

<a id="ambienti-dev-test-uat-prod"></a>

### Ambientes: DEV, TEST, UAT, PROD

Toda conexão tem um «Ambiente», com uma cor. Você a vê no ponto da conexão
no navegador e no rótulo na barra do editor.

| Ambiente | Protegido | O que muda |
| --- | --- | --- |
| DEV, TEST | não | Nada. |
| UAT, PROD | sim | Toda instrução que modifica pede confirmação. |

Nos ambientes protegidos a confirmação vale em qualquer lugar onde se
modifica: editor, salvamento de uma grade, importação, cópia de tabelas.

Em todo ambiente, inclusive DEV, pedem confirmação as instruções que podem
apagar: `DROP`, `TRUNCATE`, `ALTER … DROP`, e `DELETE` ou `UPDATE` sem
`WHERE`.

Antes de um `UPDATE`, um `DELETE` ou um `MERGE` o editor pergunta ao plano do
banco de dados quantas linhas serão afetadas, sem executar a instrução. Se
forem mais que **Preferências › Execução › Avisar acima de linhas afetadas**
(10.000 se você não mudar; 0 desativa o aviso), pede confirmação com a
estimativa. PostgreSQL, MySQL, MariaDB e SQL Server dão a estimativa; se ela
não chegar em 2 segundos, o editor pede confirmação mesmo assim.

<a id="sola-lettura"></a>

### Somente leitura

Marque «Somente leitura» na aba «Principal». O client recusa toda instrução
que modifica, antes de enviá-la ao banco de dados. Além disso:
- as janelas que criam, renomeiam ou excluem objetos mostram o SQL mas não
  o executam: você pode abri-lo no editor;
- os resultados não podem ser editados;
- o plano com `ANALYZE` de uma instrução que modifica é recusado.

<a id="solo-lettura-per-tutte-le-connessioni"></a>

### «Somente leitura» para todas as conexões

Quando você mostra a tela ou está aprendendo, ligue **Somente leitura** com o
cadeado na barra de status, ou em **Banco de dados › Somente leitura**, ou pela paleta
de comandos. Vale para todas as conexões juntas, mesmo as já abertas, e
continua ligado na próxima inicialização até você desligá-lo. O botão
ligado tem a cor âmbar de UAT.

Com o interruptor ligado nenhuma ação que grava chega a um banco de dados:
- as instruções do editor que modificam (também `SELECT … INTO` e
  `EXPLAIN ANALYZE` de uma alteração), os scripts de arquivo e o teste sem
  salvar; por prudência, também o que o client não reconhece como leitura,
  como `SET` ou um bloco procedural;
- a edição das células, a inclusão e a exclusão de linhas e o
  salvamento da grade;
- criar, editar, renomear e excluir objetos, o designer de tabelas e o
  salvamento do código-fonte de visões e procedimentos;
- importação, cópia de tabelas, transferência de dados, tabelas
  coladas, dados de teste, cópias no banco de dados federado e restauração;
- as ações de administração e a interrupção ou o encerramento de uma
  sessão do servidor;
- as tarefas agendadas e a linha de comando, que leem o mesmo
  interruptor na pasta de configuração.

As leituras continuam: consultas, exportações, planos sem `ANALYZE`, o
assistente de IA (as ferramentas dele só leem) e o servidor MCP, que só
aceita leituras de qualquer forma. Toda ação barrada mostra um aviso que diz
o que não foi executado, por quê, e onde se desliga o interruptor; o aviso
fica na central de notificações. Commit e rollback continuam possíveis, para
que as alterações feitas antes de ligar não fiquem pendentes.

**Com o modo apresentação.** Se **Banco de dados › Somente leitura junto com o modo
apresentação** está marcado (está no início), ligar a
apresentação liga também «Somente leitura»; desligá-la o desliga de novo, a
menos que você mesmo o tivesse ligado.

A verificação é feita no client: uma função com efeitos chamada por um
`SELECT` não é reconhecida pelo texto. Para uma garantia também no servidor,
use a somente leitura da conexão ou um usuário sem permissões de gravação.

<a id="password-e-archivio-del-sistema"></a>

### Senhas e cofre de credenciais do sistema

As senhas nunca são gravadas em texto claro no disco. Elas ficam no cofre
de credenciais do sistema: Acesso às Chaves no macOS, Secret Service no
Linux, Gerenciador de Credenciais no Windows.

Para salvar a senha, digite-a na aba «Principal» e marque «Salvar a senha no
cofre de credenciais do sistema». Sem a marca, o client a pede na primeira
abertura e a mantém na memória até ser fechado.

Limite: no Linux é necessário o `secret-tool`. Sem ele, as senhas ficam só
na memória e o client as pede a cada inicialização
([INSTALLATION.md](../INSTALLATION.md)).

<a id="accesso-con-lidentità-aziendale"></a>

### Acesso com a identidade da empresa

Na guia «Acesso» da conexão escolha como entrar. PostgreSQL, SQL Server, Snowflake e Trino também aceitam um token; os outros bancos só usuário e senha. Nenhum tipo com token foi testado ainda com um serviço de identidade real: não é considerado suportado.

- «Identidade da empresa no navegador»: abre o navegador do sistema, que cuida também do segundo fator. O aplicativo nunca vê a senha.
- «Identidade da máquina»: o token vem do serviço de metadados da máquina, sem segredos.
- Numa máquina AWS, “Identidade da máquina” com o endereço `http://169.254.169.254/latest/meta-data/iam/security-credentials/` e a região como escopo assina o token do banco gerenciado (PostgreSQL, MySQL). Não foi testado em um serviço real.
- «Serviço de aplicação»: ID do aplicativo e segredo, guardado no cofre do sistema.
- Um serviço de aplicação pode usar um certificado em vez do segredo («Certificado…»: chave RSA não cifrada e certificado em PEM, guardados no cofre de credenciais). O token também é aceito por MySQL, Oracle e ClickHouse, em conexão cifrada, e passa para as ferramentas nativas de cópia. Nenhum tipo de acesso é declarado suportado ainda: falta o teste num servidor.

O token é renovado quando é preciso uma nova conexão; uma consulta em andamento não é interrompida. A conta em uso aparece na barra de status. «Trocar de usuário» e «Sair» fecham antes as conexões abertas. Na linha de comando, um acesso que precisa do navegador termina logo com um erro.

<a id="tunnel-ssh-proxy-e-ssl"></a>

### Túnel SSH, proxy e SSL

![A aba SSH da conexão](assets/connection-ssh-light.png)

Para um túnel SSH:

1. Na aba «SSH» marque «Conectar por um túnel SSH».
2. Digite «Host», «Porta» e «Usuário» do servidor SSH.
3. Escolha a «Autenticação»: «Senha», «Chave privada» (com o arquivo e, se
   necessário, a «Frase secreta da chave») ou «Agente SSH».
4. Para não digitar o segredo de novo, marque «Salvar o segredo SSH no
   chaveiro do sistema». Caso contrário, o client o pede a cada abertura.

O que convém saber:
- host e porta da aba «Principal» são os vistos pelo servidor SSH;
- a impressão digital do servidor SSH é aceita na primeira vez e verificada
  nas seguintes;
- o agente SSH exige a variável `SSH_AUTH_SOCK`;
- um banco de dados em arquivo não passa por um túnel SSH nem por um proxy.

Para um proxy abra a aba «Proxy» e marque «Conectar por um proxy». Em
«Proxy» escolha «SOCKS 5» ou «HTTP CONNECT» e digite o endereço e a «Porta».
«Usuário» e «Senha» só são necessários se o proxy os pedir. Para não digitar
a senha de novo, marque «Salvar a senha do proxy no chaveiro do sistema».
Com o túnel SSH, o proxy serve para alcançar o primeiro servidor SSH: o
primeiro dos «Jump hosts», se houver, senão o servidor do túnel.

Para usar o mesmo túnel e o mesmo proxy em várias conexões, clique em
«Gerenciar…» na aba «SSH», crie um perfil e escolha-o em «Perfil de rede»:
ele substitui o SSH e o proxy da conexão.

Para SSL abra a aba «SSL», escolha o «Modo» e, se necessário, «Certificado
da CA», «Certificado do cliente» e «Chave do cliente». Limite: as
configurações viram propriedades do driver, e cada banco de dados aceita os
arquivos em formatos próprios. Para MySQL e SQL Server, certificados e
chaves vão em um keystore.

A aba «Inicialização» tem as outras opções: «Consultas de inicialização»,
catálogo e esquema padrão, «Keep-alive», «Reconectar automaticamente se a
conexão cair».

<a id="durata-massima-delle-istruzioni"></a>

### Duração máxima das instruções

Uma instrução demorada demais pode ser interrompida automaticamente. O limite, em
segundos, é definido:
- por ambiente, **Preferências › Avançado**, «Duração máxima das instruções
  (segundos)». 0 para nenhum limite;
- para uma única conexão, aba «Inicialização», «Duração máxima das instruções».
  0 usa o valor do ambiente, -1 remove o limite.

O tempo é contado até a primeira página de linhas. Ao terminar, a mensagem diz se a
transação continua aberta, e o editor pergunta se deve executar a instrução de novo
sem limite, só daquela vez. COMMIT e ROLLBACK nunca são interrompidos. Importações
e exportações não têm esse limite. Se o administrador impuser um, ele não pode ser
ultrapassado.

<a id="tempo-dapertura-e-annullare-unapertura"></a>

### Tempo limite de conexão e cancelar uma abertura

O client espera a resposta do servidor por um tempo máximo: normalmente 20
segundos. Para alterá-lo:
- para todas as conexões, **Preferências › Avançado**, «Tempo limite de
  conexão (segundos)»;
- para uma só, aba «Inicialização», «Tempo limite de conexão». 0 usa o valor
  das preferências.

Para cancelar uma abertura em andamento:
- pressione «Cancelar» na barra de status;
- ou selecione a conexão no navegador e pressione Esc;
- ou botão direito sobre a conexão, «Cancelar conexão».

Cancelar fecha também o que tinha sido aberto pela metade, como o túnel SSH.
A conexão fica pronta para uma nova tentativa.

Se houver uma consulta de inicialização em execução no servidor, o cliente
pede primeiro o cancelamento dela e espera no máximo 5 segundos. O mesmo
acontece quando o tempo de abertura se esgota, inclusive quando a conexão se
reabre sozinha ou abre outra para os metadados. As consultas de inicialização
que só alteram linhas (`INSERT`, `UPDATE`, `DELETE`, `MERGE`, uma por linha)
ficam em uma transação, confirmada somente se a abertura der certo: vale para
PostgreSQL, CockroachDB, MySQL, MariaDB, SQL Server, Oracle, SQLite, H2 e
DuckDB, não para uma conexão somente leitura. Antes delas pode haver
instruções como `SET`. Com outras instruções na lista, ou se o servidor não
admitir essas alterações em uma transação, cada uma é executada como está
escrita. Quando o cliente não tem como saber se os dados mudaram, ele avisa:
**verifique o banco de dados antes de tentar novamente**. Nesse caso a abertura
continua na barra de status até a consulta parar, e o keep-alive não reabre a
conexão sozinho: quem a reabre é a instrução que você executar depois do aviso.

<a id="una-connessione-per-editor"></a>

### Uma conexão por editor

Normalmente os editores de uma conexão compartilham a mesma sessão, e
portanto a mesma transação. O navegador usa uma conexão própria: ele não
espera uma consulta demorada.

Para dar a cada editor a sua conexão, com a sua transação:
- para uma conexão, aba «Inicialização», «Conexões dos editores», «Uma por
  editor, com transação própria»;
- para todas as que não escolhem por si, **Preferências › Avançado**, «Uma
  conexão por editor SQL».

O que convém saber:
- cada editor custa uma conexão a mais no servidor, e um túnel a mais;
- dois editores podem bloquear um ao outro, como dois clientes diferentes;
- fechar a aba fecha a conexão dela; se houver alterações não confirmadas, o
  client pergunta o que fazer com elas.

As razões estão no [ADR 0007](adr/0007-una-connessione-per-profilo.md).

<a id="cartelle-importazione-ed-esportazione"></a>

### Pastas, importação e exportação

A **Tabela de conexões** (junto de importar e exportar) ordena e filtra, mostra duplicadas e nunca usadas, muda ambiente, pasta e somente leitura de várias de uma vez com prévia e desfazer, e testa quatro por vez sem pedir senhas nem tentar de novo. Na tabela também se alteram em bloco servidor, porta, banco, usuário e auto-commit, excluem-se os perfis escolhidos (com confirmação), veem-se a versão e o resultado do último teste e escolhem-se as conexões a abrir no início: as que pediriam senha ou usam túneis e comandos esperam que você as abra.

Também é possível trazer modelos de arquivos `.snippet` e conexões de `connections.json` (Oracle) e `.regsrvr` (SQL Server), sempre sem senhas; a janela de atalhos tem «Esquemas prontos», que mostra os conflitos antes de aplicar e permite voltar atrás enquanto o aplicativo estiver aberto. «Ferramentas → Traga os seus hábitos…», oferecido também no primeiro início, reúne os passos: conexões, modelos, consultas favoritas (um arquivo `.sql` por favorita) e atalhos; antes de importar escolhe-se item a item, o existente só é substituído se marcado e o relatório lista o que foi ignorado.

Digite um nome no campo «Pasta» da conexão: o navegador agrupa as conexões
por pasta. O botão direito sobre uma pasta oferece «Nova conexão nesta
pasta…».

- **Arquivo › Conexões › Exportar conexões…** grava um arquivo JSON, sem senhas.
- **Arquivo › Conexões › Importar conexões…** o lê. Nunca sobrescreve: uma conexão já
  existente chega como cópia. As senhas são pedidas na primeira conexão.

<a id="lo-stesso-profilo-su-più-computer"></a>

### O mesmo perfil em vários computadores

**Arquivo › Perfil e sincronização…** leva de um computador para outro
conexões, preferências, atalhos, barra de ferramentas, snippets, consultas
favoritas, painéis, espaços de trabalho e chaves virtuais. As senhas não:
ficam no cofre de credenciais do sistema de cada computador. Ficam em cada
computador também o tamanho da janela, os arquivos recentes e os caminhos
locais.

- **Exportar** grava um arquivo. Com «Cifrar com uma frase-senha» o arquivo
  só abre com essa frase-senha (pelo menos 8 caracteres): se você a esquecer,
  ele não pode mais ser lido.
- **Importar** lê um arquivo e mostra, por categoria, quantos itens são
  novos, alterados ou iguais, e a lista do que muda. Escolha as
  categorias e pressione «Importar». Nunca remove nada. Uma conexão com
  comandos, URL escrita à mão, consultas de inicialização ou propriedades do
  driver chega sem esses campos, a menos que você marque «Manter também
  esses campos». No final a janela lista as conexões que pedirão a senha.
- **Pasta sincronizada**: escolha uma pasta que o Git, o Syncthing ou uma
  pasta de rede mantêm alinhada entre os seus computadores, dê um nome a
  este computador e pressione «Salvar e sincronizar». Cada computador grava
  só o seu arquivo (`deer-client-<id>.json`) e lê os dos outros. O que
  mudou em outro lugar chega; se um item mudou dos dois
  lados, vence a alteração mais recente e a outra versão fica na lista
  de conflitos, com «Manter a versão daqui» e «Usar a outra
  versão». Um item removido em outro computador não desaparece aqui:
  aparece na lista e quem o remove é você. Com «Cifrar os arquivos da pasta»
  a frase-senha fica no cofre de credenciais do sistema; com «Sincronizar ao
  iniciar e a cada 5 minutos» ele faz isso sozinho e avisa dos conflitos
  novos. Idioma e tema recebidos de outro computador valem a partir da
  próxima inicialização.

As escolhas estão no [ADR 0021](adr/0021-profilo-e-cartella-sincronizzata.md).

<a id="mongodb-e-redis"></a>

### MongoDB e Redis

**Arquivo › Conexões › Nova conexão NoSQL…** cria uma conexão com o MongoDB ou
com o Redis. Preenchem-se servidor, porta, banco de dados (para o Redis o
número, normalmente 0), usuário e senha, ou então um endereço `mongodb://`,
`mongodb+srv://`, `redis://` ou `rediss://` **sem senha**: a senha vai no
campo dela e fica no cofre de credenciais do sistema. As propriedades do
driver (por exemplo `authSource=admin`) são escritas uma por linha; uma
propriedade com nome de segredo é recusada. «Cifra» escolhe o TLS: sem
verificação, com o certificado verificado por uma CA (arquivo PEM) ou
também com o nome do servidor; certificado e chave do cliente são arquivos
PEM, a chave em PKCS#8 sem senha.
A porta proposta é a do mecanismo escolhido (27017 para o MongoDB, 6379 para o
Redis): ela acompanha o mecanismo, a menos que você a tenha digitado.

A conexão aparece no navegador com as outras; o clique duplo abre o
espaço de trabalho.

- **MongoDB:** à esquerda, bancos de dados e coleções com o número de
  documentos. A página Documentos mostra a grade (um campo de primeiro nível
  por coluna, os documentos aninhados como JSON) e a árvore do documento
  escolhido; acima ficam filtro, projeção, ordenação e limite (100 por
  padrão; os comandos do editor sem limite param em 1000 documentos). A página Comandos executa `db.<collezione>.find(…)`,
  `aggregate([…])`, `countDocuments(…)`, as gravações e os índices. A
  página Índices os lista, cria e remove (não `_id_`). Importar e
  exportar leem e gravam JSON: um array, ou um documento por linha
  (`.jsonl`, `.ndjson`). Se a grade parou no limite, a exportação pergunta
  se deve gravar todos os documentos do filtro ou só os do limite.
- **Redis:** o padrão das chaves (`utente:*`) é pesquisado com `SCAN`, em
  páginas de cerca de 500 chaves; «Continuar» pede as outras, e acima aparece
  quantas há no banco de dados. Uma chave abre no editor do seu tipo (string,
  hash, lista, conjunto, conjunto ordenado, stream), com a expiração, a
  renomeação (nunca sobrescreve) e a exclusão. A Consola executa um comando
  de cada vez; os comandos que bloqueiam ou mudam a conexão (`SUBSCRIBE`,
  `MULTI`, `AUTH`…) não são executados daqui.

Toda gravação é mostrada antes, com o comando que será executado, e
precisa ser confirmada. `FLUSHALL`, `FLUSHDB`, `CONFIG`, `SHUTDOWN` e
semelhantes pedem uma segunda confirmação, em que se digita de novo o nome
do comando. Com a somente leitura do perfil ou da policy, as gravações não
são executadas.

Limites de hoje: túnel SSH e proxy não valem para estas conexões; os
plugins externos assinados não podem adicionar motores não SQL; com o Redis
sem usuário, a senha precisa ser salva no perfil (ela não é pedida);
`SET` conserva a expiração com `KEEPTTL`, que exige Redis 6 ou superior.

As funções SQL (editor, comparações, exportação e cópia, painéis,
ferramentas, assistente, linha de comando) não listam estas conexões. Se a
conexão em uso, no navegador ou na aba que está na frente, é NoSQL e você escolhe uma função SQL no
menu, uma mensagem explica que a função só vale para os bancos de dados SQL.

<a id="3-navigator-e-oggetti"></a>

## 3. Navegador e objetos

<a id="sfogliare-e-filtrare"></a>

### Navegar e filtrar

1. Abra a aba «Bancos de dados» e dê um clique duplo em uma conexão.
2. Abra os esquemas, depois as pastas: «Tabelas», «Visões», «Procedimentos
   e funções» e, onde o banco de dados as tem, «Visões materializadas»,
   «Sequências», «Triggers», «Sinônimos», «Pacotes».
3. Abaixo de uma tabela você encontra «Colunas», «Chave primária», «Chaves
   estrangeiras» e «Índices».

O conteúdo é lido quando você abre um nó; «Atualizar» o lê de novo. Um clique
duplo em uma tabela ou visão abre os dados dela. Para ver os objetos do
sistema marque **Janela › Mostrar objetos do sistema**. F5 também lê de novo
o nó escolhido no navegador.

O que foi lido fica em memória, compartilhado pelo navegador, pelo
autocompletar e pela pesquisa, e é lido de novo do banco de dados após 10
minutos: assim aparecem também as alterações feitas por outros clientes.
Para mudar o tempo escolha **Preferências › Avançado**, «Metadados em
memória (minutos)», de 0 a 1440; 0 quer dizer que nunca expiram sozinhos. A
escolha vale na hora, também para o que já está em memória. «Atualizar» e o
DDL executado no Deer Client leem de novo de qualquer forma.

Os filtros são dois:
- o campo «Filtrar conexões», no topo, restringe a lista pelo nome da
  conexão ou da pasta;
- «Filtrar esquemas e tabelas…», no botão direito sobre a conexão, oculta
  esquemas e tabelas. Preencha «Incluir esquemas», «Excluir esquemas»,
  «Incluir tabelas», «Excluir tabelas».

Nos padrões, `*` vale por qualquer texto e `?` por um caractere. Vários
padrões são separados por vírgulas, por exemplo `vendite*, hr`. Maiúsculas e
minúsculas não fazem diferença. «Incluir» vazio mostra tudo; «Excluir»
sempre prevalece. Uma conexão filtrada tem o rótulo «filtro».

Outras ajudas: «Adicionar aos favoritos» põe um objeto no topo do
navegador; o botão «Vincular ao editor» mostra na árvore o objeto da aba
ativa.

Com várias tabelas selecionadas (Cmd+clique, Ctrl+clique), «Gerar SQL › SELECT
com JOIN» as une pelas chaves estrangeiras. Duas chaves da mesma tabela para a
mesma tabela são dois papéis: a tabela de destino aparece duas vezes, com dois
aliases. As outras chaves não usadas e os grupos de tabelas sem ligação entre
si (`CROSS JOIN`) são indicados por um comentário.

Quando o servidor tem vários bancos de dados com seus esquemas, os bancos aparecem abaixo da conexão, e os objetos de cada um só são lidos quando você o abre. Um banco que não pode ser aberto continua na lista com o motivo: offline, em restauração, indisponível, sem permissão de acesso. Os de sistema aparecem com **Janela › Mostrar objetos de sistema**. Em «Filtrar esquemas e tabelas…» você escolhe quais bancos mostrar, ou somente o do perfil.

Cada aba do editor mostra seu banco de dados em uma lista: a escolha, ou um `USE` bem-sucedido, vale só para essa aba. Com uma transação aberta a troca pede confirmação e não a encerra. O preenchimento automático, a descrição ao passar o mouse e a abertura seguem o banco da aba e os nomes de três partes. Para um objeto de outro banco a árvore não oferece criar, alterar a estrutura, renomear nem excluir, e o código-fonte não pode ser alterado. Onde o servidor não permite trocar de banco na mesma conexão, como em alguns serviços gerenciados, o aplicativo abre uma conexão por banco: com uma transação aberta não passa para outro, e avisa.

<a id="le-pagine-di-un-oggetto"></a>

### As páginas de um objeto

Botão direito sobre um objeto, depois «Abrir», «Abrir dados» ou «Mostrar
DDL». Abre-se uma aba com as páginas na parte de baixo. Para uma tabela:

| Página | O que mostra |
| --- | --- |
| «Propriedades» | Colunas, tipos, valores padrão, comentários. |
| «Chaves», «Índices» | Chave primária, chaves estrangeiras, índices. |
| «Referências» | As tabelas que apontam para esta. |
| «Triggers» | Os triggers da tabela. |
| «Dependências» | O que ela usa e por quem é usada. |
| «Privilégios» | Os privilégios descritos pelo driver. |
| «Estatísticas» | Linhas e espaço ocupado. |
| «Diagrama» | A tabela e as suas vizinhas. |
| «DDL» | A instrução que a cria, com «Copiar» e «Abrir no editor SQL». |
| «Dados» | As linhas: veja [Resultados e dados](#5-risultati-e-dati). |

![A página Referências da tabela clienti](assets/references-light.png)

Uma visão tem «Propriedades», «Dependências», «Privilégios»,
«Estatísticas», «Código-fonte» e «Dados». Procedimentos e funções têm
«Código-fonte» e «Dependências». O código-fonte pode ser editado: altere o
texto, pressione «Salvar», leia a pré-visualização e pressione
«Executar».

**Erros de compilação.** O Oracle salva um procedimento, um package, um trigger ou uma
view mesmo com erros. Nesse caso, a página «Código-fonte» diz que o objeto é inválido
e lista os erros abaixo do texto: um clique leva à linha.

No Oracle o navegador marca os objetos inválidos. «Objetos inválidos…» no esquema lista-os com o motivo e recompila-os por ordem de dependências, mostrando antes o SQL; após um DDL um aviso indica o que se partiu. Na saída do editor, um clique num erro de compilação leva à linha.

No código de procedures, funções, triggers e packages, à esquerda fica a estrutura.

- A árvore lista rotinas, variáveis, cursores e blocos; pesquisa-se pelo nome e um clique ou Enter leva à linha.
- F12 ou Ctrl/Cmd+clique vai para a declaração, o mouse parado sobre um nome a descreve, Ctrl+Espaço completa os nomes do código e abaixo do texto aparece a assinatura da chamada que você escreve.
- Com Oracle a especificação e o corpo de um package ficam em duas abas: F4 passa de uma para outra e «Salvar» vale para a aberta. «Compilar…» escolhe otimização, depuração, avisos, PL/Scope e compilação nativa.
- Se o objeto mudou no servidor, antes de salvar os dois textos são comparados. No menu «Criar» do navegador parte-se de um modelo ou de um objeto existente, com prévia do código. Com a conexão aberta, o autocompletar, a assinatura e a descrição conhecem também as rotinas, os membros de pacotes, os sinônimos e os tipos do servidor (após `EXEC` aparecem os parâmetros), e o mouse sobre uma coluna mostra o tipo e a tabela. Na janela «Novo…», «Salvar como modelo» usa o seu código no lugar do modelo original.
- Com Oracle, «Modificar o código» renomeia variáveis, parâmetros, cursores e rotinas internas no bloco delas, extrai a seleção para um procedimento ou função local, remove variáveis não usadas e adiciona ou remove rastreamentos. Cada alteração é mostrada antes e muda só o texto: para gravar use «Salvar».

No Oracle, o espaço das tabelas de outro esquema exige acesso de leitura a
`DBA_SEGMENTS`.

No PostgreSQL com a extensão pldebugger, «Depurar» na página «Código-fonte» executa passo a passo uma função ou um procedimento PL/pgSQL. F9 ou um clique na margem cria um ponto de interrupção, F5 inicia e continua, F10 passa por cima, F11 entra, Shift+F11 sai, Shift+F5 para. No final a transação é desfeita, salvo escolha diferente. Se faltar um componente ou permissão, aparece o comando para quem administra o servidor. No PROD a depuração fica desligada, salvo se a política permitir. Não há pontos condicionais. O formulário “Executar…” também tem “Depurar”, que parte dos valores escritos nele.

Durante uma parada, o ponteiro sobre um nome, ou F2 no cursor, mostra o valor; registros e arrays se abrem campo a campo e os valores alterados desde a última parada ficam destacados e marcados com um ponto. F8 adiciona o nome sob o cursor às expressões observadas, que continuam lá ao reabrir o mesmo objeto: observam-se variáveis, campos e elementos, não expressões SQL. Ctrl+F10 executa até a linha do cursor. Um gatilho é depurado pela sua página ou pela página da função, com um INSERT, UPDATE ou DELETE de teste que é sempre desfeito.

Com o Oracle a depuração usa `DBMS_DEBUG` e vale também para os subprogramas de um pacote (F9 na aba do corpo) e para os gatilhos. São necessários os privilégios `DEBUG CONNECT SESSION` e, em outros esquemas, `DEBUG` sobre o objeto. Se a rotina não estiver compilada para depuração, o aplicativo mostra as recompilações e executa apenas as escolhidas; ao fechar, lista os objetos ainda compilados para depuração e propõe restaurá-los. Veem-se variáveis, parâmetros, campos de registros e elementos de coleções com índice inteiro. “Conectar a uma sessão externa…” mostra o código com que a outra aplicação consente: sem ele nada é conectado, e se fechar o aplicativo essa sessão continua em 30 segundos.

Limite: nem todos os bancos de dados descrevem triggers, dependências ou
privilégios. Nesse caso a página informa isso.
No MariaDB, as dependências são obtidas do texto das views: sem o privilégio
`SHOW VIEW` em uma view, os vínculos dela não aparecem.

<a id="creare-modificare-ed-eliminare-oggetti"></a>

### Criar, editar e excluir objetos

Toda operação mostra o SQL antes de executá-lo, em uma janela com a
«Pré-visualização do SQL» e os botões «Executar» e «Abrir no editor SQL».
A pré-visualização vale como confirmação: «Executar» pede outra somente para
o que exclui e nos ambientes protegidos. Se há um erro, a janela continua
aberta com o que você escreveu, e a mensagem diz se uma parte das instruções
já foi executada. Se dá certo ela se fecha, e o resultado aparece em um
aviso. Enquanto trabalha, «Cancelar» a interrompe e «Continuar em segundo
plano» oculta a janela, que só volta se houver um erro.

- **Criar**: botão direito sobre uma conexão ou um esquema, «Criar», depois
  «Criar esquema…», «Criar visão…» ou «Criar sequência…». Em uma tabela há
  «Criar índice…».
- **Renomear, truncar, excluir**: botão direito sobre o objeto,
  «Renomear…», «Truncar…» ou «Excluir…». Ao excluir você pode marcar
  «Excluir também os objetos dependentes (CASCADE)». Vale também para vários
  objetos selecionados. Uma coluna de uma tabela é excluída sem CASCADE; as de
  uma visão não podem ser excluídas. Depois da mudança a árvore continua
  aberta onde estava.
- **Tabelas**: «Nova tabela…» em um esquema, ou «Editar estrutura…» em uma
  tabela. Nas abas «Colunas», «Índices» e «Chaves estrangeiras» você define
  a tabela; a aba «SQL» mostra o script no dialeto do banco de dados.
  Pressione «Aplicar» e confirme. Depois de «Aplicar» a aba continua na
  tabela como ela está agora, mesmo nova ou com outro nome, e o script
  recomeça vazio. Se um script para no meio, só falta aplicar o que ainda
  não foi feito.

Excluir não pode ser desfeito. Truncar apaga todas as linhas e, em muitos
bancos de dados, não há como voltar atrás.

Limites:
- as instruções que alteram uma estrutura são executadas uma de cada vez. Se
  uma falha, as anteriores já foram executadas: a mensagem diz qual;
- a ordem das colunas existentes não muda;
- onde um banco de dados não sabe fazer uma alteração, o script traz um
  comentário que diz isso.

Um servidor vinculado se expande em catálogos, tabelas e visões; o DDL de um diretório Oracle lista os arquivos onde o servidor permite, e avisa quando não é possível. Se uma pasta não puder ser lida, a mensagem indica a permissão normalmente necessária.

<a id="eseguire-procedure-e-funzioni"></a>

### Executar procedimentos e funções

No navegador, **Executar…** sobre um procedimento, uma função ou um pacote (PostgreSQL, Oracle, SQL Server, MySQL e MariaDB) abre um formulário com os parâmetros. Para cada um escolhe-se um valor, NULL, texto vazio ou o padrão. A chamada é mostrada antes de executar e pode ser aberta no editor. «Testar sem salvar» desfaz tudo, exceto um COMMIT dentro da rotina. Saídas, cursores e mensagens aparecem juntos. Os últimos valores e os casos de teste são lembrados; os marcados como «Reservado» não são salvos.

Outras ações sobre os objetos, sempre com o comando mostrado antes:

- **Sequências**: mínimo, máximo, cache e ciclo na criação; «Alterar sequência…» e «Realinhar a uma coluna…», que a faz recomeçar depois do maior valor da coluna.
- **Sinônimos** (Oracle e SQL Server): «Criar sinônimo…» sobre um ou vários objetos; no Oracle também público.
- **Oracle**: pastas de tipos, logs e grupos de atualização, e sob a conexão diretórios e sinônimos públicos. Pelo menu criam-se database links, diretórios e visões materializadas, testa-se um database link, atualiza-se agora uma visão materializada e apaga-se uma tabela com PURGE, sem passar pela lixeira.
- **SQL Server**: tipos, gatilhos de banco de dados, funções e esquemas de partição, servidores vinculados (criar, associar um logon, testar, apagar); assemblies, chaves e certificados só para leitura.
- A senha de um database link ou de um servidor vinculado é digitada no formulário e não aparece na prévia.
- **Lista em colunas…** numa pasta: ordenação, seleção múltipla, propriedades, colunas à escolha (estado, data de alteração, linhas quando o banco as fornece) e filtros por nome, esquema e data, que podem ser salvos com um nome.

<a id="vincoli-e-trigger"></a>

### Restrições e triggers

No Oracle, SQL Server e PostgreSQL a aba de uma tabela tem a página “Restrições”: lista chaves, CHECKs, chaves estrangeiras e triggers, e diz se cada um está ativo e verificado nas linhas existentes.

- Adicione um CHECK ou um UNIQUE, exclua uma restrição, ative e desative restrições e triggers, um de cada vez ou todos.
- Antes de adicionar, ativar ou verificar uma restrição o programa procura as linhas que a violam e as lista acima do comando.
- O PostgreSQL não desativa restrições; o SQL Server desativa só CHECKs e chaves estrangeiras.

Cada comando é mostrado antes e só é executado com “Executar”; somente leitura e ambientes protegidos valem como no resto.

<a id="partizioni-spazio-e-indici"></a>

### Partições, armazenamento e índices

No Oracle e no SQL Server o menu de pastas, tabelas, partições e índices tem formulários que mostram o comando antes de executá-lo.

- Tabela nova com tablespace ou grupos de arquivos, compressão, LOB, temporária ou organizada por índice, e tabela particionada; colunas calculadas e de identidade.
- Índices bitmap, sobre expressão, reversos, comprimidos, invisíveis e locais (Oracle); colunas incluídas, filtro e grupo de arquivos (SQL Server).
- Partições: dividir, unir, mover, esvaziar, renomear, trocar e janela deslizante, que executada duas vezes não perde linhas. No SQL Server também funções e esquemas de partição.
- As opções pagas do Oracle, como o particionamento, só são usadas depois de marcar a caixa da licença.

A tabela tem as páginas «Partições» e «Espaço», e o projetista a aba «Armazenamento e partições» com os valores atuais: sem alterações não propõe nada. As opções que o servidor não tem ficam desativadas com o motivo, antes de uma operação você vê os índices afetados e as diferenças que impediriam uma troca, e os índices também podem ser particionados globalmente.

<a id="ricerca-nel-testo-e-indici-speciali"></a>

### Pesquisa de texto e índices especiais

Com SQL Server, o menu de um banco, esquema ou tabela tem «Pesquisa de texto…»: índices com colunas, idioma, chave e controle de alterações, linhas indexadas, pendentes e com erro, e a última atualização. Aqui se criam, editam e excluem índices e catálogos e se inicia o preenchimento; cada instrução é mostrada antes, e um preenchimento completo pode pesar no servidor. Se faltar o componente ou uma chave adequada, a janela diz o motivo.

«Testar uma pesquisa» procura palavras ou uma frase e diz se uma palavra é ignorada, se o índice está atrasado ou se o texto realmente não existe.

O menu de uma tabela tem também «Novo índice XML, JSON ou vetorial…». O navegador lista as coleções de esquemas XML, e o DDL de uma tabela as inclui com os índices XML. Os índices JSON e vetoriais exigem as versões mais recentes e ainda não foram testados. Nos motores T-SQL o DDL da tabela recria também os índices XML seletivos, com caminhos e namespaces.

- O projetista de tabelas oferece os tipos json e vector onde a versão do servidor os tem, e o visualizador de valores mostra a dimensão de um vetor.

<a id="il-diagramma-er"></a>

### O diagrama ER

![Um diagrama ER](assets/er-light.png)

1. Botão direito sobre um esquema, «Diagrama ER».
2. Arraste as tabelas para organizá-las. Um clique duplo em uma tabela a abre.
3. Use a barra: «Reduzir zoom», «Aumentar zoom», «Ajustar», «Reorganizar»,
   «Nota» e «Localizar tabela…».
4. Para exportar, pressione «PNG…», «SVG…» ou «PDF…» e escolha o arquivo.

As tabelas movidas à mão e as notas são salvas por esquema. «Layout
automático» esquece as posições salvas e mantém as notas.

<a id="versioni-precedenti"></a>

### Versões anteriores

Após uma pausa na digitação, e antes de uma alteração que remove muito texto, o texto de cada editor (mesmo sem arquivo; consoles não) é salvo no computador. **Versões anteriores…** (menu Arquivo ou menu do editor) lista as versões com data e conexão, pesquisa no texto, compara lado a lado e restaura tudo ou a parte selecionada em um único passo de Desfazer. Por padrão duram 30 dias dentro de 20 MB; ali se alteram os limites, se exclui uma aba ou conexão e se apagam as versões. As senhas reconhecidas são salvas mascaradas e voltam como `***`.

<a id="confrontare-due-schemi"></a>

### Comparar dois esquemas

1. Escolha **Ferramentas › Comparar esquemas**, ou «Comparar com…» no
   botão direito sobre um esquema.
2. Escolha conexão e esquema de «Origem» e «Destino», mesmo de conexões
   diferentes. A página propõe o esquema atual; o botão ao lado lê novamente
   os esquemas, se você criou um fora do aplicativo.
3. Escolha as opções: «Ignorar maiúsculas e minúsculas», «Ignorar
   comentários», «Comparar índices», «Somente diferenças», «Excluir tabelas
   extras».
4. Pressione «Comparar».

O resultado é uma árvore de tabelas adicionadas, removidas, alteradas e
iguais. Ao lado você vê o DDL da tabela nos dois esquemas e o «Script de
migração (destino → origem)». O script não é executado sozinho: abra-o no
editor e revise-o.

Acima do script você lê qual banco de dados ele altera: a conexão, o banco de
dados e o esquema do destino comparado. «Abrir no editor SQL» o abre ali, nunca
em outra conexão. Se você mudar uma conexão, um esquema ou uma opção, o
resultado é retirado: pressione «Comparar» de novo.

Também são comparadas views, views materializadas, procedures, funções,
packages, triggers, sequências e sinônimos, quando o mecanismo os tem. O
código aparece lado a lado, linha a linha; é possível ignorar espaços,
comentários e o nome do esquema, nunca o conteúdo dos textos entre aspas. A
caixa ao lado de um objeto (ou a barra de espaço) escolhe se ele vai para o
destino. O script segue a ordem das dependências e avisa das circulares. O
que não pôde ser lido é listado, e a comparação aparece como incompleta.
Tipos definidos pelo usuário, jobs do Oracle e eventos do MySQL também são comparados.

No PostgreSQL a herança (`INHERITS`), as partições e as tabelas `UNLOGGED`
contam: tabelas que diferem nisso aparecem alteradas, em `STRUCTURE`. O script
não as escreve: um comentário diz em que tabelas fazê-lo à mão.

No PostgreSQL duas colunas `serial` ou identity são iguais mesmo que suas
sequências tenham nomes diferentes, e uma tabela nova recebe a própria
sequência. Um valor padrão que usa uma sequência compartilhada continua
sendo uma diferença.

No PostgreSQL uma coluna calculada (`GENERATED ALWAYS AS`) continua
calculada também no script, e não é igual a uma coluna normal com o mesmo
valor padrão. Onde o banco não sabe mudá-la sem removê-la, o script a remove
e a cria de novo, com a chave e os índices que a usam: um comentário diz
isso, porque as restrições `CHECK` e as permissões dela precisam ser
refeitas à mão. Uma coluna normal que se torna calculada perde os valores
escritos à mão; uma calculada que se torna normal mantém os seus, mesmo que
fosse virtual. Nos outros bancos a diferença aparece, mas a fórmula é você
quem escreve: o script diz onde.

Numa chave primária composta conta também a ordem das colunas: `CREATE TABLE`
escreve-a como na origem, e uma chave com as mesmas colunas noutra ordem
aparece alterada e o script refá-la. Onde o banco não a sabe mudar, um
comentário o diz.

Ao remover as tabelas a mais, o script remove primeiro as que apontam e depois
as apontadas. Se as chaves estrangeiras formam um ciclo, um comentário o diz e
as restrições são removidas antes dos `DROP`; se uma tabela que permanece aponta
para uma removida e o script não consegue remover a restrição, um comentário
avisa.

No SQLite e no DuckDB uma chave estrangeira só se declara ao criar a tabela:
numa tabela nova o script escreve-a dentro do `CREATE TABLE`, criando antes as
tabelas apontadas. O comentário que pede para reconstruir a tabela fica para as
tabelas que já existem e, no DuckDB, para as chaves que assim não se podem
escrever (um ciclo, colunas apontadas que não são a chave primária, ou uma
regra que o motor recusa).

Com «Comparar índices», conta também o que um índice tem além das colunas: a
condição `WHERE`, as expressões, a ordem, as colunas incluídas. O script o
reescreve como é. Se o destino é outro motor e não sabe escrevê-lo, o script
diz isso em um comentário e mantém o índice que existe.

<a id="test-delle-routine"></a>

### Testes de rotinas

“Testes de rotinas…” (menu Ferramentas, ou “Criar um teste…” com o botão direito em um procedimento ou função) salva verificações para executar de novo. Cada caso tem preparação, chamada, limpeza e verificações de um valor, das linhas de um resultado, do conteúdo lido por uma consulta ou de um erro esperado.

Com o Oracle a janela tem ainda «Perfil por linhas» (tempo e execuções de cada linha, da mais lenta, com a diferença em relação ao perfil anterior), «Perfil de todos os casos» com o filtro de linhas nunca executadas, «Árvore de chamadas» com tempo próprio e total e «Suítes utPLSQL…», que executa as suítes do esquema e informa as contagens. Os dados da chamada são desfeitos; se faltarem componentes ou permissões aparece o script para o administrador, sem instalar nada.

“Gravar a partir de uma execução…” executa a chamada e propõe o que verificar. Na chamada `:out_nome` é um valor de saída e `:cursor_nome` um cursor; `${nome}` é uma variável, e os nomes reservados não são salvos.

Tudo roda em uma transação desfeita no fim. Um COMMIT dentro da rotina não pode ser desfeito: o aplicativo avisa antes e, se o detectar, também no resultado, e depois confirma a limpeza. Se a assinatura da rotina mudar, o caso precisa ser atualizado. Em somente leitura não executa; em produção pede uma escolha à parte.

A suíte é salva em um arquivo e também roda pela linha de comando com `--cli test --suite file.json --connection nome --report resultado.xml`; o relatório é XML no formato JUnit e o código de saída não é zero se um teste não passar. Os valores reservados vêm das variáveis de ambiente `DEER_SECRET_nome`.

<a id="progettare-un-modello-prima-del-database"></a>

### Projetar um modelo antes do banco de dados

O designer de modelos desenha entidades e relacionamentos antes que o banco
de dados exista, e salva o desenho em um arquivo `.deermodel` para manter no
Git ao lado do código.

1. Escolha **Ferramentas › Projetar um modelo…**.
2. «Entidade» adiciona uma entidade: nome, descrição, atributos com um tipo
   abstrato (`integer`, `bigint`, `decimal(p,s)`, `double`, `text(n)`,
   `boolean`, `date`, `time`, `timestamp`, `uuid`, `json`, `binary`),
   obrigatório, chave, padrão; abaixo, restrições de unicidade e índices.
   Um clique duplo em uma entidade a edita.
3. «Relacionamento» liga uma filha a um pai: cardinalidade `1:N`, `1:1` ou
   `N:M`, atributos da chave estrangeira (os que faltam são criados com o
   tipo do pai), regra ao excluir. Um `N:M` vira uma tabela de
   ligação com as chaves primárias das duas entidades. «Relacionamentos…» os
   lista para editá-los ou removê-los.
4. «Desfazer» e «Refazer» (Ctrl+Z, Ctrl+Shift+Z) valem para entidades,
   relacionamentos e notas; mover as entidades não conta como alteração a
   desfazer.
5. «Salvar» (Ctrl+S) grava o arquivo. O JSON é canônico: entidades e
   relacionamentos em ordem de nome, dois salvamentos do mesmo modelo dão os
   mesmos bytes.

«DDL…» mostra o DDL para o motor escolhido, com os tipos desse motor (por
exemplo `uuid` vira `UUID` no PostgreSQL e `CHAR(36)` no SQLite). Ele pode
ser copiado ou salvo em um `.sql`. Para aplicá-lo escolha conexão e esquema
e pressione «Executar…»: o script passa pela janela das ações SQL e só é
executado depois da confirmação.

Um motor pode não ter tudo o que o modelo pede: o Trino, por exemplo, não
tem chaves, índices nem valores padrão. Nesse caso um aviso acima do script
diz quantas partes se perdem, o script lista cada uma acima da sua tabela e
contém só instruções que o motor tem. «Executar…» pergunta antes, tabela por
tabela, se pode criá-las sem essas partes; com «Cancelar» nada é executado.
Já `NOT NULL`, os comentários e alguns tipos dependem do conector do
catálogo do Trino, e isso só se vê na execução.

«Comparar…» compara o modelo com um esquema: as tabelas a criar,
as que só existem no banco de dados e as diferenças de colunas, chaves e
índices, com o script que alinha o banco de dados ao modelo. O script também
só é executado depois da confirmação, na conexão e no esquema comparados; depois
da execução a comparação é repetida. Se você mudar a conexão, o esquema, as opções
ou o modelo, o script é retirado: pressione «Comparar» de novo.

«Do banco de dados…» obtém o modelo de um esquema que existe: as tabelas
viram entidades, as chaves estrangeiras relacionamentos, os índices únicos
restrições de unicidade. Os tipos que não têm um tipo abstrato viram `text`
e são listados em um aviso.

Um índice com uma condição, ou um índice único sobre uma expressão, não
entra no modelo: o aviso o lista, e «Comparar…» não mexe nele.

A barra do diagrama exporta também em «PDF…», vetorial, além de PNG,
SVG e GraphML.

<a id="progetti-di-database-e-pacchetti"></a>

### Projetos de banco de dados e pacotes

**Ferramentas › Projeto de banco de dados…** abre um projeto `.sqlproj` como árvore de arquivos e objetos; Enter ou duplo clique abre o arquivo no editor. «Criar a partir do banco…» grava um projeto novo a partir da conexão atual, um arquivo por objeto. Nos projetos que listam os arquivos, a lista acompanha os objetos trazidos ou removidos. Em «Comparar», «O banco de dados é a origem da comparação» inverte a direção entre banco e pacote.

«Verificar referências» aponta objetos citados mas ausentes, duplicados e arquivos que faltam, com salto para a linha. «Compilar» usa o `dotnet` instalado, depois de mostrar o comando. «Comparar com o banco» lista as diferenças; «Levar para o projeto» grava só os arquivos dos objetos escolhidos.

A aba «Pacotes» extrai, exporta, importa, compara e publica pacotes DACPAC e BACPAC com o `sqlpackage` instalado. Antes de publicar leem-se riscos, alterações e script; perder dados exige uma escolha explícita. Funciona com a autenticação integrada do Windows ou interativa do Microsoft Entra: com senha a operação não começa, porque não há forma segura de passá-la.

<a id="cercare-oggetti-e-dati"></a>

### Pesquisar objetos e dados

Para um objeto, pelo nome:

1. Escolha **Navegar › Pesquisar no banco de dados…** (Cmd+Shift+D,
   Ctrl+Shift+D).
2. Digite o nome, com `*` e `?` se necessário.
3. Marque o que pesquisar: «Tabelas», «Visões», «Colunas», «Procedimentos e
   funções». Em «Onde:» escolha «Conexões abertas» ou «Todas as
   conexões».
4. Pressione «Pesquisar». Um clique duplo abre o objeto.

Enquanto a pesquisa está em andamento você pode mudar o nome ou as opções e
pressionar Enter, ou «Pesquisar»: a pesquisa anterior para e a nova começa,
e na lista ficam só os resultados novos. Com o mesmo nome e as mesmas opções
o botão vira «Cancelar» e para a pesquisa sem recomeçar.

Para um texto dentro dos dados:

1. Escolha **Navegar › Pesquisar dados…**.
2. Escolha o «Esquema», digite o texto e as «Linhas por tabela».
3. Pressione «Pesquisar», depois «Abrir consulta» na tabela encontrada.

Limite: a pesquisa nos dados lê muitas tabelas e pode demorar bastante.
«Cancelar» a interrompe.

A janela parte do esquema escolhido no navegador. Números, datas, enums e JSON
são pesquisados como texto, na forma que o banco de dados dá; as colunas binárias
não são pesquisadas. O texto vale à letra, também `%` e `_`. «100+» quer dizer que a contagem parou no limite.

No SQL Server, se um bloqueio impedir a leitura, a pesquisa ignora a tabela e
mostra o erro na linha correspondente. Os resultados são parciais. Repita a
pesquisa quando a transação que bloqueia a leitura terminar.

<a id="la-copia-locale-del-catalogo"></a>

### A cópia local do catálogo

O Deer Client mantém para cada conexão uma cópia local dos nomes de esquemas, tabelas, colunas, chaves e rotinas. O preenchimento automático e a busca geral usam essa cópia logo após a inicialização, mesmo com a conexão fechada e sem senha, por exemplo para saber onde existe a coluna `codice_cliente`. O que ainda não foi relido aparece como «não verificado» com a sua idade; a análise de consultas não confia nele.

O espaço por conexão é definido em Preferências › Avançado; se algo ficar de fora, a busca avisa. No menu da conexão a cópia pode ser desativada ou excluída. Ela não contém dados das tabelas nem senhas.

<a id="cercare-nel-sorgente"></a>

### Pesquisar no código-fonte

Para encontrar um texto em views, procedimentos, funções, packages, triggers e tipos:

1. Escolha **Navegar › Pesquisar no código-fonte…**.
2. Digite o texto. Você pode pedir expressão regular, palavra inteira, maiúsculas, e ignorar comentários ou textos entre aspas.
3. Marque «Banco de dados» e escolha a conexão, o esquema e os tipos; indique também uma «Pasta de scripts» para pesquisar o mesmo texto nos arquivos. No SQL Server, «Bancos de dados» permite escolher vários bancos do mesmo servidor; com uma única palavra o servidor descarta antes os objetos que com certeza não a contêm.
4. Clique em «Pesquisar». Cada linha mostra origem, objeto, número da linha e contexto; abaixo aparece o código naquele ponto. «Abrir o objeto», ou o duplo clique, abre o objeto.

«Estado» e «Modificados desde» valem no Oracle, no SQL Server e, para rotinas, no MySQL e no MariaDB. Objetos criptografados, ofuscados ou sem permissão aparecem em «Não verificados». «Salvar…» guarda a pesquisa, não o código; «Exportar…» grava os resultados em CSV. Os objetos de sistema só são pesquisados se o navegador os mostrar.

<a id="trovare-i-dati-personali-regole-e-audit"></a>

### Dados pessoais, regras e auditoria

**Banco de dados › Procurar dados pessoais…** lê, somente ao premer «Procurar», uma amostra de linhas de cada tabela do esquema (500 se não mudar o número) e reconhece e-mail, telefone, IBAN, cartões de pagamento e código fiscal italiano. Pode acrescentar regras suas, uma por linha, como `nome = expressão regular`.

Para cada coluna vê o tipo provável, a percentagem e a confiança, nunca os valores. Uma coluna «não verificada» (permissões, tempo, tipo binário, cancelamento) não é uma coluna sem dados sensíveis, e as linhas fora da amostra não foram lidas.

«Mascarar na aplicação» acrescenta as colunas ao mascaramento. «Guardar relatório…» escreve um CSV com quem tem permissão direta de leitura. No SQL Server «Guardar etiquetas no servidor…» mostra as instruções e só as executa após confirmação.

Em **Administração**, SQL Server e Oracle listam regras sobre linhas, colunas ocultas, regras de auditoria e o registo de auditoria. O campo de filtro procura nas linhas lidas. Um registo vazio não significa que não houve acessos. No SQL Server também pode ocultar ou revelar uma coluna, conceder ou revogar UNMASK e ativar ou desativar uma regra sobre linhas: o comando é mostrado antes. O separador de dados avisa quando uma tabela tem regras.

- No registro de auditoria é possível ler um período escolhido e perguntar se uma tabela é auditada: sem cobertura o aplicativo não diz «nenhum acesso». «Nova regra de auditoria…» mostra o comando antes de executá-lo. No SQL Server «Prévia e quem não vê…» testa o mascaramento em poucas linhas, e ao desligar uma regra de linhas informa quem verá mais dados.

<a id="note-sugli-oggetti"></a>

### Notas sobre os objetos

Uma nota explica para que serve um objeto, de onde vêm os dados, o que
não fazer. Ela é escrita em Markdown.

1. Botão direito sobre a conexão (a nota do banco de dados), sobre um
   esquema, uma tabela, uma visão ou uma coluna, depois **Nota…**.
2. Escreva a nota e pressione «Salvar». «Excluir a nota» a remove.
   Se enquanto isso a nota mudou no arquivo, por exemplo depois de um
   `git pull`, o cliente mostra a versão nova e pergunta antes de substituí-la.

Onde ela é salva:
- se a conexão vem de um projeto compartilhado (**Arquivo › Conexões › Abrir um
  projeto compartilhado…**), no arquivo `deer-client.notes.json` da pasta do
  projeto, ao lado de `deer-client.project.json`. Faça commit do arquivo: quem
  abre o mesmo projeto vê as mesmas notas, e depois de um `git pull` as notas
  novas aparecem sozinhas;
- caso contrário em `notes.json`, na pasta de configuração, só para
  você. A janela diz qual dos dois.

Onde ela aparece:
- no navegador, um lápis ao lado do nome; o texto na dica;
- no preenchimento automático do editor, a primeira linha ao lado da tabela
  ou da coluna, a nota inteira na dica;
- na documentação do esquema (**Ferramentas ›
  Documentação do banco de dados…**), abaixo do título, abaixo de cada
  tabela e em uma coluna «Nota»;
- no contexto do assistente de IA, como comentário acima da tabela ou da
  coluna. A nota de uma coluna mascarada não é enviada.

Onde o banco de dados tem comentários (PostgreSQL, Oracle, H2 e outros),
«Escrever também como COMMENT…» salva a nota e propõe a instrução que a
grava como comentário do objeto, sem os sinais do Markdown. A instrução é
mostrada antes e só é executada com «Executar». SQLite e SQL
Server não têm comentários; MySQL e MariaDB os têm nas tabelas, mas não nas
colunas sem reescrever a definição delas, e ali a proposta não aparece.

<a id="generare-lo-script-di-uno-schema"></a>

### Gerar o script de um esquema

**Ferramentas → Gerar script…**, ou a mesma opção em um esquema ou banco do navegador, grava o script de um esquema ou de todos os esquemas: somente estrutura, somente dados ou ambos. A pré-visualização mostra o texto e um resumo do que não pode ser lido, foi reconstruído em parte ou depende em círculo; a mesma lista está nos comentários no início do script. Nada é executado.

- Escolhem-se os tipos de objeto, as permissões em tabelas e visões, **CREATE** ou **DROP e CREATE**.
- O nome do esquema (com um único esquema) e o tablespace ou grupo de arquivos são mantidos, removidos ou substituídos.
- **Salvar…** grava um único arquivo ou, com um arquivo por objeto, uma pasta com os arquivos numerados em ordem de dependência e o script principal `00_main.sql`, que contém todos. Os dados são lidos ao salvar.
- Com somente a estrutura o script também abre no editor. Duas gerações do mesmo esquema dão arquivos idênticos.
- Usuários, papéis, jobs e ligações com outros bancos não são incluídos; as permissões em rotinas sim (PostgreSQL, Oracle, SQL Server).
- **Criar somente se não existir** é a terceira opção de criação, também no menu de um objeto; **Criar como…** abre no editor o código com um nome novo.
- Com outro nome de esquema já existente, os objetos de mesmo nome são ignorados e listados no resumo.
- **Salvar fotografia…** grava em arquivo o DDL dos esquemas, sem dados; **Comparar duas fotografias…** mostra o que mudou, mesmo sem conexão.
- **Testar em um esquema vazio…** cria a estrutura num esquema sem objetos, após confirmação, e a compara com o original. No SQL Server o script inclui também as restrições CHECK e o histórico de linhas. A documentação pode incluir permissões e todos os esquemas de uma vez.
- Sem **Opções de espaço** ficam de fora tablespaces, armazenamento, compressão e fator de preenchimento. Com uma **Versão de destino** o resumo lista, antes de salvar, o que essa versão não tem.
- **Copiar para outro servidor…** recria os esquemas escolhidos em uma conexão do mesmo mecanismo: primeiro mostra o script inteiro e, após confirmação, cria logins, usuários e objetos, copia os dados e por último triggers e jobs. Das senhas só o hash é copiado, onde o servidor o fornece; senão fica um comentário com `<password>`. Um objeto já presente não é alterado. A documentação de uma tarefa agendada inclui todos os tipos de objeto e as permissões, também de vários esquemas.

Em um objeto do navegador, **Script de criação** grava **CREATE** ou **DROP e CREATE** no editor ou diretamente em um arquivo. A documentação do banco lista também pacotes, gatilhos, sequências e sinônimos.

<a id="4-editor-sql"></a>

## 4. Editor SQL

<a id="aprire-un-editor"></a>

### Abrir um editor

- **Arquivo › Novo script SQL** (Cmd+T, Ctrl+T) cria um arquivo `.sql` na
  pasta de scripts. Se ele ficar vazio, o arquivo é removido ao fechar.
- Um script aberto que você renomeia no painel Scripts (também renomeando a
  pasta dele) continua na mesma aba, com o nome novo. Se você o excluir, a aba
  mantém o texto, mas não tem mais arquivo.
- **Arquivo › Novo console SQL** (Cmd+Alt+T, Ctrl+Alt+T) abre um editor
  descartável: ele não pede para salvar e não volta na próxima inicialização.
- Botão direito sobre uma conexão, «Novo editor SQL».

No topo do editor escolha a conexão no campo «Conexão…». Ao lado você vê o
ambiente e o campo «Esquema»: o esquema dos objetos nomeados sem
esquema.

<a id="codifiche-e-fine-riga"></a>

### Codificações e fins de linha

Os scripts abrem em UTF-8 (com ou sem BOM), UTF-16 e codificações de um byte; um arquivo binário é recusado. Se a codificação for incerta, o aplicativo pergunta, com uma prévia. A barra de status mostra codificação e fim de linha, e por ali se reabre ou salva com outra codificação ou se muda o fim de linha. Salvar os mantém; um caractere ausente na codificação interrompe a gravação indicando linha e coluna. Na linha de comando use `--encoding`.

<a id="aprire-file-dal-sistema"></a>

### Abrir arquivos pelo sistema

Arquivos arrastados para a janela abrem cada um em uma aba. Na inicialização é possível indicar arquivos, `--connection nome` e `--database nome`; com o aplicativo aberto, chegam à mesma janela. Os pacotes para Linux e macOS declaram `.sql`, `.deernb` e os arquivos de plano (`.sqlplan`, `.dcplan`) sem mudar o programa padrão; no macOS o duplo clique abre o arquivo também no aplicativo já aberto. No Windows, «Associar arquivos…», no menu Janela do aplicativo instalado, adiciona o Deer Client a «Abrir com» para o usuário atual e o remove. Arquivos com mais de 50 MB não são abertos no editor. Abrir um arquivo não executa nada.

<a id="menu-delle-schede"></a>

### Menu das abas

Com o botão direito na aba, ou em «Arquivo ▸ Aba», é possível renomear (o arquivo não muda), fixar, fechar as outras ou as da direita, copiar o caminho ou mostrar a pasta. As abas fixadas ficam à frente, permanecem em «Fechar todas» e voltam ao reabrir. «Mover para o outro grupo», ou uma aba arrastada até a borda direita, coloca ao lado um segundo grupo de abas: depois dá para arrastá-las de um para o outro, e o grupo some com a última. Nome e fixação valem também para notebooks e objetos.

Pelo mesmo menu divide-se o script em duas vistas, em cima e embaixo ou lado a lado, cada uma com o seu cursor e rolagem e um único «Desfazer»: os comandos do editor usam o cursor da vista em que você está. Também se pode dar uma cor à conexão: aparece como um quadradinho na aba e ao lado do sinal do ambiente, sem substituí-lo. A divisão e as cores voltam ao reabrir.

<a id="impostazioni-di-sessione"></a>

### Configurações da sessão

Em «Arquivo ▸ Aba» (ou no menu da aba) escolhem-se, para SQL Server e Oracle, as opções da sessão daquela aba. As instruções são mostradas antes de aplicar, reenviadas após reconectar, e a aba com valores fora do padrão leva ⚙.

Marcando «Padrão para as abas desta conexão», os valores valem também para as abas novas, após uma reconexão e ao reabrir. «Descartar resultados», na barra do editor, lê todas as linhas sem guardá-las e informa o tempo e o número de linhas; as confirmações são as de uma execução normal.

<a id="preferiti-da-tastiera"></a>

### Favoritas por tecla

Em «Arquivo ▸ Favoritas por tecla» estão os comandos das nove primeiras consultas favoritas da conexão; a tecla é definida na janela de atalhos, que avisa sobre conflitos. A seleção, ou o nome sob o cursor, é proposta como valor do primeiro parâmetro: você vê e confirma antes de executar.

**Ferramentas › Ferramentas externas › Comandos próprios…** adiciona programas e ações sobre objetos. Um programa recebe os argumentos um por linha, com os marcadores `{file}`, `{selection}`, `{object}`, `{server}` e `{database}` (nenhum para senhas), inicia sem shell, mostra a saída numa janela e pode ser parado; `forbidExternalTools` na política o proíbe, junto com o comando que abre o terminal na pasta do projeto. Uma ação é uma instrução SQL para um tipo de objeto, no menu dele no navegador: `{name}` vira o nome entre aspas; uma leitura roda na hora, o resto aparece no editor e é você quem executa. Uma consulta favorita também pode usar `{name}` para o nome sob o cursor; para procedimentos, salve a chamada como favorita e dê a ela uma tecla.

<a id="confrontare-file-e-cartelle"></a>

### Comparar arquivos e pastas

«Arquivo ▸ Comparar dois arquivos» mostra-os lado a lado e editáveis, com as palavras alteradas sublinhadas; é possível ignorar espaços, maiúsculas e comentários sem tocar nas strings, copiar um bloco, desfazer e salvar, com confirmação se o arquivo mudou por fora. «Comparar duas pastas» lista arquivos iguais, diferentes ou de um só lado e salva o relatório. O limite é de 2 MB por arquivo. «Comparar dois textos…» abre as duas vistas vazias para colar; «Relatório» salva as linhas diferentes também de dois arquivos ou de dois textos.

<a id="eseguire-unistruzione-o-uno-script"></a>

### Executar uma instrução ou um script

| Para | Faça |
| --- | --- |
| Executar a instrução sob o cursor, ou a seleção | «Executar», ou Cmd+Enter (Ctrl+Enter) |
| Executar o script inteiro | Cmd+Shift+Enter (Ctrl+Shift+Enter) |
| Executar em uma nova aba de resultados | Cmd+Alt+Enter (Ctrl+Alt+Enter) |
| Executar da posição até o fim | Alt+Shift+Enter |
| Executar o script com cada resultado em uma aba | Cmd+Alt+Shift+Enter (Ctrl+Alt+Shift+Enter) |
| Interromper a consulta em execução | O botão de parar, ou **Editor SQL › Cancelar consulta** |

As instruções são separadas por ponto e vírgula. Uma linha em branco também
serve, se depois começar outra instrução: uma linha em branco antes de `WHERE`
não divide um `DELETE`.

Se cinco segundos depois do cancelamento a instrução ainda estiver em execução
(o driver ou o servidor não o atendem), ao lado do botão de parar aparece
"Fechar a conexão…". Depois de uma confirmação, a conexão do editor é fechada e
reaberta: a instrução é interrompida e não é repetida, e as alterações não
confirmadas da transação aberta são perdidas.

Os mesmos itens estão no menu **Editor SQL** e no botão direito do
editor. Abaixo do editor há três abas: «Resultados», «Saída» (uma linha por
instrução, com resultado, linhas e duração) e «Plano».

O script é dividido em instruções levando em conta os blocos PL/SQL, o
terminador `/` e os dollar quotes do PostgreSQL. Ele para na primeira
instrução que falha.

Um script com várias consultas dá várias abas: «Resultado 1», «Resultado 2»
e assim por diante. Cmd+Alt+Direita (Ctrl+Alt+Direita) passa para a seguinte.
Cmd+Shift+R (Ctrl+Shift+R) mostra ou oculta os resultados; Cmd+Shift+M
(Ctrl+Shift+M) os maximiza.

Para dar um nome a um resultado, escreva `-- @name` e o nome em um comentário
logo acima da consulta, sem linhas vazias entre eles:

```sql
-- @name Clientes ativos
SELECT * FROM clienti;

-- @name Pedidos de dezembro
SELECT * FROM ordini;
```

As abas se chamam «Clientes ativos» e «Pedidos de dezembro». O nome vale só para
a consulta que vem depois; se for longo, é abreviado na aba e aparece inteiro na
dica. Para os outros clientes é um comentário comum.

**Editor SQL › Executar › Contar linhas da consulta** diz quantas linhas a consulta
retornaria, sem lê-las.

<a id="parametri-e-variabili"></a>

### Parâmetros e variáveis

Uma consulta pode ter parâmetros: `:nome`, `?` e `${nome}`.

```sql
SELECT * FROM ordini WHERE cliente_id = :cliente AND importo > ?;
```

Quando você a executa, abre-se a janela «Parâmetros». Para cada parâmetro
escolha o tipo e digite o valor:
- «Texto» vai entre aspas simples, com as aspas duplicadas;
- «Número» é validado;
- «NULL»;
- «Expressão» é inserida como está.

Pressione «Executar». «Executar sem substituir» envia a consulta como está
escrita. Os valores ficam na memória para a próxima vez.

Uma variável é definida no script, com uma linha que o client trata. Ela
vive na aba, e o nome dela não diferencia maiúsculas de
minúsculas:

```sql
@set cliente = 2
SELECT * FROM ordini WHERE cliente_id = ${cliente};
```

O valor de um `@set` pode usar as variáveis definidas antes, também dentro de
um texto entre aspas simples: depois de `@set anno = 2026`,
`@set inizio = '${anno}-01-01'` vale `'2026-01-01'`. Numa instrução, pelo
contrário, o que está entre aspas simples fica como está escrito: use
`${inizio}` sem aspas. Num `@set`, um nome ainda não definido fica como está
escrito.

Limite: parâmetros e variáveis são substituídos no texto antes da
execução. Não são parâmetros do driver.

Entre as linhas `@set`, `@include` e `@export` podem existir linhas em branco
e comentários, de linha ou de bloco.

Em um script, `@include outro.sql` executa outro arquivo no seu lugar e
`@export ordini.csv` grava no arquivo o resultado da próxima instrução. Um
caminho relativo parte da pasta do arquivo que contém o comando, mesmo quando
esse arquivo é incluído por outro.

<a id="script-di-sqlplus-e-di-sqlcmd"></a>

### Scripts do SQL*Plus e do sqlcmd

Os scripts escritos para Oracle ou SQL Server são executados sem precisar limpá-los, com «Executar como script…» no menu de contexto do editor ou na janela de execução de script. No Oracle, «Executar script» também abre essa janela quando o texto tem comandos ou variáveis do SQL*Plus.

- Oracle: `@`, `@@`, `START`, `DEFINE`, `UNDEFINE`, `&nome`, `&&nome`, `ACCEPT`, `PROMPT`, `SET` (DEFINE, SERVEROUTPUT, ECHO, FEEDBACK), `SPOOL`, `EXEC`, `DESC`, `SHOW ERRORS`, `WHENEVER SQLERROR`, `REM`, `CONNECT`, `EXIT`.
- SQL Server, com o «Modo sqlcmd» ligado: `:setvar`, `$(nome)`, `:r`, `:connect`, `:on error`, `:out`, `:exit`. `GO 5` repete o lote cinco vezes mesmo com o modo desligado.
- Antes de começar aparecem, com a linha, arquivos ausentes, comandos não suportados, arquivos que serão sobrescritos e variáveis a preencher. `CONNECT` usa apenas o nome de uma conexão salva: a senha escrita no texto é descartada. `HOST` e `!!` nunca são executados.

Pela linha de comando os mesmos scripts são executados com `--sqlcmd` e `--define nome=valor`. No Oracle `VARIABLE` declara parâmetros usados como `:nome` e mostrados com `PRINT`, cursores incluídos; `COLUMN` (HEADING, FORMAT, NOPRINT), `BREAK ON` e `TTITLE`/`BTITLE` valem na saída em texto.

<a id="completamento"></a>

### Preenchimento automático

![O preenchimento automático das colunas](assets/completion-light.png)

Pressione Ctrl+Espaço, em qualquer sistema. As setas para cima e para baixo
escolhem, Enter ou Tab inserem, Esc fecha. O preenchimento automático propõe
esquemas, tabelas, colunas com o tipo, palavras-chave e `JOIN` a partir das
chaves estrangeiras.

Ele também se abre sozinho enquanto você digita: logo depois de um ponto, a
partir da terceira letra de um nome e, onde entra o nome de uma tabela (depois
de `FROM`, `JOIN`, `INSERT INTO`, `UPDATE`), a partir da primeira. Vem ligado:
para desligar, desmarque «Abrir o preenchimento automático ao digitar» em
**Preferências › Editor**.

O mouse sobre uma tabela mostra as colunas dela. Cmd+clique (Ctrl+clique) a
abre.

<a id="correzioni-rapide-e-rinomina"></a>

### Correções rápidas e renomeação

Alt+Enter (ou a marca `*` na margem) mostra as correções disponíveis no cursor. Elas mudam só o texto, são desfeitas com um único Desfazer e não executam nada no banco de dados.

- Expandir `*`, qualificar as colunas (as colunas do catálogo precisam estar carregadas), adicionar alias.
- «= NULL» vira «IS NULL»: o resultado pode mudar, e o aplicativo avisa.
- As tabelas separadas por vírgula viram JOIN; o número no ORDER BY vira o nome da coluna.
- F2 renomeia um alias, uma CTE ou um alias de coluna, só nos usos reais.

Com mais de uma alteração, as diferenças aparecem antes. Em dialetos diferentes de PostgreSQL, Oracle e SQLite restam só adicionar alias, «IS NULL» e o número do ORDER BY.

<a id="formattare"></a>

### Formatar

Pressione «Formatar», ou Cmd+Shift+F (Ctrl+Shift+F). As opções estão em
**Preferências › Formatação SQL**: «Palavras-chave em maiúsculas» e «Recuo
(espaços)», com uma pré-visualização.
As linhas dos comandos `@set`, `@include` e `@export` ficam como foram
escritas.

Cmd+/ (Ctrl+/) comenta ou descomenta as linhas; Cmd+Alt+/ (Ctrl+Alt+/) faz
isso em bloco. «Maiúsculas» e «Minúsculas» estão no botão direito.

Com uma conexão Oracle ou SQL Server também são recuados blocos, procedimentos, funções, pacotes, corpos de tipo e gatilhos; blocos de outros motores ficam como estão. Se não for possível provar que o resultado é igual, ou o código estiver incompleto, o texto não muda e o registro indica a linha. Entre `-- @formatter:off` e `-- @formatter:on` nada é alterado.

Na mesma página você alinha parâmetros e atribuições, altera apenas maiúsculas e minúsculas, testa as escolhas no seu código e salva perfis com nome. «Salvar no projeto» grava `.deer-format.properties` na pasta de scripts: vale para toda a equipe e na linha de comando ([CLI.md](CLI.md)).

**Editar › Formatar arquivos…** recebe arquivos ou uma pasta, mostra cada arquivo como está e como ficará, e só grava com «Gravar» e a confirmação.

<a id="piano-di-esecuzione"></a>

### Plano de execução

![O plano de execução](assets/plan-light.png)

1. Ponha o cursor na instrução.
2. Pressione «Plano», ou Cmd+E (Ctrl+E).
3. A aba «Plano» mostra uma árvore com «Operação», «Custo», «Linhas
   estimadas», «Linhas reais» e «Detalhes», e abaixo o texto.

**Editor SQL › Plano com execução (ANALYZE)** (Cmd+Shift+E,
Ctrl+Shift+E) mede de verdade. O client avisa e pede confirmação, porque:
- executa de fato a instrução;
- se a instrução altera dados, as alterações são desfeitas no final;
- o que não é transacional, como uma sequência, não é desfeito.

No SQLite e em outros motores que oferecem apenas um plano estimado, o
comando mostra um aviso em «Saída». Use «Plano» para ver o plano estimado.

A árvore existe quando o banco de dados fornece um plano estruturado. Caso
contrário fica o texto.

No menu «Execução»: «Executar com estatísticas…» avisa, executa a instrução numa conexão à parte, desfaz e mostra lado a lado as últimas cinco medidas (CPU, tempos, leituras, redo, ordenações, idas e voltas e bytes; com SQL Server as leituras por tabela; «—» se o motor não fornece o dado). Com o Oracle, «Executar com rastreamento da sessão…» liga o rastreamento só para essa execução e informa o arquivo, e «Plano da memória do servidor…» lê o plano de uma instrução já executada sem repeti-la. «Plano de uma consulta do histórico…» pede o plano estimado de uma consulta passada: com um plano fixado os dois são comparados, emparelhando operações semelhantes mesmo que um passo tenha sido acrescentado.

<a id="perché-queste-righe"></a>

### Por que estas linhas?

«Executar → Por que estas linhas?» decompõe o SELECT atual em passos: tabela inicial, JOIN, condições do WHERE, agrupamento, DISTINCT e limite; as CTEs são escolhidas na lista suspensa. O SQL de cada contagem aparece antes de começar. «Contar» lê em uma segunda conexão dentro do limite de tempo e «Parar» mantém os passos já contados. O passo que elimina todas as linhas e os que as multiplicam ficam em negrito, com as possíveis causas e seu SQL; «Linhas de exemplo» mostra o que é descartado ou repetido. Não são decompostas consultas com UNION, CTEs recursivas, tabelas separadas por vírgulas ou funções que possam modificar dados.

No Oracle e no SQL Server o plano medido mostra para cada operação linhas reais, execuções, tempo e leituras, quando o servidor as fornece. «Desvio» marca as operações cujas linhas reais são pelo menos dez vezes mais ou menos do que as estimadas. No Oracle é preciso SELECT em V_$SESSION e V_$SQL_PLAN_STATISTICS_ALL.

«Incluir o plano medido», na barra do editor, coleta os planos durante a execução normal: a instrução chega ao servidor uma única vez, as alterações seguem a transação da aba e cada instrução, inclusive as internas de um procedimento, tem o seu plano com tempo e linhas. No SQL Server, com a permissão SHOWPLAN, e no Oracle, com SELECT nas visões V$SQL, V$SQL_PLAN_STATISTICS_ALL, V$OPEN_CURSOR e V$SESSION: ali a sessão passa para statistics_level ALL na instrução e depois volta para TYPICAL. O plano mais pesado aparece primeiro; são mantidos no máximo 100 planos e uma consulta com mais de 10.000 linhas é executada uma segunda vez para que todas possam ser percorridas (as instruções que modificam nunca se repetem). No PostgreSQL, MySQL, MariaDB e nos outros mecanismos que medem um plano, o interruptor vale só para as consultas de leitura, executadas duas vezes.

No menu das funções de execução, «Salvar o plano…» guarda o plano com a conexão e a versão do servidor, retirando se quiser os valores escritos na consulta; no SQL Server também se pode salvar o arquivo XML do motor. «Abrir um plano…» reabre-o sem conexão: com um plano fixado abre-se a comparação, com as diferenças de linhas, tempos e propriedades.

A aba «Diagrama» mostra as mesmas operações como caixas ligadas, com linhas
mais grossas onde passam mais linhas. As setas do teclado levam ao pai, à filha
e às irmãs; há zoom, pesquisa, «Mais custosa» e exportação para PNG. Avisos e
custo aparecem como texto e borda. Se você selecionar várias instruções, o plano
estimado tem um diagrama para cada uma, com o seu peso.

No SQL Server «Plano ao vivo», no menu do editor e no monitor de sessões, lê por
uma conexão separada as linhas de cada operação enquanto a consulta roda. Exige
a permissão VIEW SERVER STATE. Fechar a janela interrompe as leituras, não a
consulta.

<a id="consigli-per-una-query"></a>

### Conselhos para uma consulta

O conselheiro lê o plano e diz em palavras simples por que uma consulta é
lenta e o que fazer. Ele lê os planos do PostgreSQL e do Oracle.

1. Ponha o cursor na instrução.
2. Escolha **Editor SQL › Conselhos para esta consulta…**, ou o mesmo item
   no menu do botão direito. Abre-se também em **Consultas lentas**, com
   «Conselhos».
3. A janela lê o plano sem executar a consulta e mostra um cartão
   por problema:
   - **Tabela lida por inteiro**: uma tabela grande lida toda para
     ficar com poucas linhas;
   - **Estimativa errada**: o banco de dados esperava um número de linhas
     muito diferente do real;
   - **Ordenação em disco**: a memória não foi suficiente;
   - **Join que repassa as mesmas linhas**: um join aninhado sem um índice
     na coluna do join.

Onde um índice ajudaria, o cartão mostra a instrução dele e uma estimativa.
Se a extensão `hypopg` está instalada no banco de dados, o índice é testado
sem ser criado: o cartão diz quanto cai o custo estimado e quanto o índice
ocuparia, ou então que o banco de dados não o usaria. Sem
`hypopg` a estimativa vem das linhas lidas e mantidas.

As estimativas erradas e as ordenações em disco só aparecem medindo:
«Medir executando a consulta» a executa de verdade, depois de uma
confirmação, e só vale para as consultas que leem.

No Oracle, medir executando a consulta coleta as estatísticas da última execução (`V$SQL_PLAN_STATISTICS_ALL`) e aponta também estimativas erradas e ordenações em disco; é preciso SELECT em `V_$SESSION` e `V_$SQL_PLAN_STATISTICS_ALL`. Os índices só são testados com o teste de índice invisível, descrito mais adiante. O número de linhas vem das estatísticas: se uma tabela não as tem, colete-as, senão uma leitura completa pode não ser apontada.

No SQL Server o conselheiro lê o plano em XML, também a partir de **Consultas lentas** e para a otimização com IA. Ele também aponta operadores caros, conversões implícitas, estatísticas ausentes, comparações gravadas em disco (só ao medir) e os índices que o plano diz estarem faltando. «Índices ausentes do servidor» lê as visões do servidor: reúne sugestões parecidas, compara com os índices existentes, diz quando basta estender um e desde quando os contadores valem; eles são zerados ao reiniciar. É preciso a permissão `VIEW SERVER STATE`. As sugestões não escolhem a melhor ordem das colunas nem consideram o custo nas gravações.

Uma reescrita, por exemplo `NOT IN` com uma subconsulta que vira
`NOT EXISTS`, aparece como diferença. «Propor no editor» a leva
para a instrução: ela só entra no texto se você a aceita com Tab. Leia
o aviso sobre os `NULL` antes de aceitá-la.

Além de `NOT IN`, o conselheiro propõe `IN` para `EXISTS` ou `JOIN`, `EXISTS` para `IN` e `OR` para `UNION ALL`, e diz a regra de cada variante; `NOT IN` é marcada como equivalência não garantida. «Comparar tempos» coloca ao lado da original as variantes e a que você escrever em «Variante escrita à mão», retira as que têm o mesmo plano e abre o teste de tempos, que executa apenas leituras e só depois da confirmação.

O conselheiro nunca executa uma proposta. «Abrir no editor» abre
a instrução em um editor, e quem a executa é você. De cada cartão passa-se
para a **Análise de índices** da tabela.

A análise só propõe remover um índice quando outro faz com certeza a mesma
coisa: mesmas colunas, mesma condição `WHERE`, mesmas opções. Dois índices
únicos com condições diferentes ficam os dois. Se o banco de dados não diz o
suficiente sobre um índice, a análise não o propõe.

Um índice «Nunca usado» não tem leituras registradas, mas se for o último que
sustenta uma chave estrangeira a análise não o propõe: ele voltaria a ser
necessário logo depois.

O consultor também propõe calcular antes, com um `LEFT JOIN`, uma subconsulta agregada repetida em cada linha. No SQL Server e no Oracle, a comparação de tempos acrescenta as variantes com hints e mantém só as de plano diferente. Quando uma tabela muito grande é lida por inteiro, um cartão pode sugerir avaliar um índice columnstore, uma visão materializada ou indexada ou um particionamento, com um script a completar: ele nunca roda sozinho e, onde é preciso uma opção paga, só aparece depois que você declara ter a licença.

<a id="storia-delle-query"></a>

### Histórico de consultas

Com o SQL Server 2016 e posteriores e com o Azure SQL, **Administração → Histórico de consultas…** (também em **Consultas lentas**) lê o histórico que o servidor guarda no Query Store. No topo fica o estado: se a coleta está ligada, desligada ou somente leitura e por quê, o espaço usado e o período coberto.

- **Ativar e ajustar…** e **Limpar o histórico…** mostram o SQL e só o executam após a confirmação; em somente leitura só é possível consultar. Se o espaço se esgotar, **Sugerir o script…** dobra o espaço e religa a coleta.
- **Classificação**: num período escolhido, por duração, CPU, leituras, gravações, memória ou execuções, como total, média ou máximo. Busca-se por texto ou identificador e veem-se só as consultas de tempos muito variáveis ou só as acompanhadas; a lista das acompanhadas fica no computador e contém apenas identificadores.
- **Consumo ao longo do tempo**: onde não há dados a linha se interrompe e o trecho é listado abaixo. Um clique num ponto escolhe esse intervalo e com Shift o amplia.
- **Esperas** (a partir de 2017): as categorias ao longo do tempo e as consultas que as causam.
- **Evolução e planos** de uma consulta (duplo clique): os planos usados, quando o mais usado mudou e dois planos lado a lado.

A aba **Uso dos índices** mostra para cada índice buscas, varreduras, leituras na tabela, atualizações e desde quando se observa, na medida em que o motor os conta (PostgreSQL, SQL Server, MySQL, MariaDB e Oracle). Também no Oracle os índices sem acessos são propostos como «Nunca usado».

<a id="storia-delle-prestazioni"></a>

### Histórico de desempenho

No menu **Administração** de uma conexão Oracle, **Histórico de desempenho…** mostra o que aconteceu antes. No primeiro uso, o Deer Client pergunta se o banco tem a licença Diagnostics Pack: sem um sim não lê nenhuma visão que a exija e usa somente o Statspack, que já deve estar instalado. A escolha é salva por conexão, pode ser mudada ou revogada com **Mudar a fonte…**, e a política do administrador pode proibi-la.

- Arraste na linha do tempo para escolher o intervalo, ou use as duas listas. Um intervalo que atravessa um reinício é recusado.
- **Relatório** mostra o relatório AWR do servidor ou, com o Statspack, um resumo dos totais; **Salvar…** grava em um arquivo.
- **Comparação** coloca dois intervalos lado a lado, por segundo, com as diferenças de tempo no topo.
- Com a licença, **Atividade das sessões** agrupa as amostras por espera, consulta, usuário, programa e objeto, filtra a cada passo e abre o plano daquele momento.
- Com a licença, **Diagnóstico automático** inicia o ADDM e lê os resultados, e um intervalo pode ser protegido como referência. Cada comando é mostrado antes e pede confirmação; em somente leitura ele não existe.

<a id="errori"></a>

### Erros

![Um erro marcado no editor](assets/error-light.png)

Quando uma instrução falha:
- a instrução é sublinhada, e a posição do erro é marcada se o banco de
  dados a informa;
- a margem marca a linha;
- a aba «Saída» mostra a mensagem do banco de dados, depois de ✗.

<a id="controllo-del-t-sql"></a>

### Verificação do T-SQL

Com uma conexão SQL Server o editor marca enquanto você digita os erros certos e diz o que esperava. Reconhece os lotes separados por `GO`, os blocos, as variáveis e as tabelas temporárias do script. Lê também a estrutura de consultas, alterações, instruções de definição e código procedural; uma forma que não conhece não é um erro. O servidor ainda pode recusar algo não marcado.

- Uma variável não declarada, ou usada depois de um `GO`, é sublinhada onde está.
- Uma instrução de forma desconhecida tem apenas a nota «forma não reconhecida».
- **Execução › Verificar no servidor** envia o script por uma conexão à parte com `SET PARSEONLY ON`: nada é executado, e os erros voltam nas linhas.
- O servidor verifica somente a sintaxe, não os nomes dos objetos.
- Um script que contém `PARSEONLY`, `NOEXEC` ou `FMTONLY` não é enviado. Se a resposta demorar, «Cancelar» fecha essa conexão.

<a id="simulazione"></a>

### Simulação

Com a Simulação ligada, o que você executa no editor não chega ao banco de dados: quem responde é um mundo simulado, com linhas falsas mas coerentes que um modelo de IA neste computador inventa apenas a partir do esquema das tabelas. Serve para experimentar consultas em um banco de dados de produção sem ver os dados, para demonstrações e treinamento, para escrever consultas antes de existirem dados e para compartilhar capturas de tela.

- Ela é ligada por conexão com «Simulação» na barra do editor, ou em Banco de dados › Simulação › Simulação da conexão; vale para todas as abas da conexão e nunca se liga sozinha.
- A aba mostra a marca SIM e uma faixa roxa, o aviso fica acima do editor, e resultados, histórico, exportações e cópias são marcados como «simulado».
- `INSERT`, `UPDATE`, `DELETE` e o DDL só mudam o mundo simulado, e o `SELECT` seguinte enxerga a mudança; «Redefinir simulação» recomeça do zero, «Desligar» volta ao banco de dados real.
- O modelo recebe o esquema e as linhas já simuladas, nunca dados do banco de dados, e roda neste computador.
- Se você não escolheu outra coisa, quem inventa as linhas é o modelo interno, Deer AI SQL, o mesmo de «Corrigir». Na primeira vez o aplicativo pergunta se deve baixá-lo; se você disser não, a simulação continua ligada e o aviso oferece «Baixar modelo». O aviso também mostra quando o modelo está sendo baixado ou iniciado, com «Cancelar».
- O modelo interno é treinado para SQL, não para inventar dados: as linhas podem ser pouco realistas. As chaves e as referências entre tabelas são atribuídas pelo aplicativo, e uma tabela com muitas colunas recebe menos linhas.
- Em «Configurações…» você escolhe entre o modelo interno e um serviço seu neste computador (com o Ollama `http://localhost:11434/v1`) com o modelo dele, as linhas por tabela e a semente. Um serviço já configurado continua em uso.

Os números de uma tabela são estimados: a simulação lê do catálogo quantas linhas a tabela realmente tem (no SQLite, execute `ANALYZE` no banco de dados, fora da simulação) e leva para essa escala `COUNT(*)` sobre uma única tabela, com ou sem `WHERE`, e as linhas afetadas por `UPDATE` e `DELETE`. A grade e a saída mostram «≈ estimadas» ao lado do número da amostra, e a saída diz uma vez por tabela de qual estatística vem a estimativa. As junções, o `GROUP BY`, as somas e outras agregações ficam na escala da amostra, e o texto informa isso; sem estatísticas (um motor que não as fornece, uma tabela nunca analisada) todos os números são da amostra. Um `INSERT` conta uma linha de cada vez, e «Redefinir simulação» recomeça do zero.

Uma consulta que o mundo simulado não sabe executar, porque usa uma função que só o motor real tem, é resolvida pelo modelo com as linhas simuladas: a saída avisa, e os totais podem ser menos precisos. Uma resposta do modelo que não respeita o esquema é repetida uma vez, depois aparece um erro: nunca dados incoerentes.

<a id="controllo-del-codice"></a>

### Revisão do código

“Ferramentas ▸ Revisão do código…” procura erros escondidos em PL/SQL. O código só é lido, nunca executado.

- Escolha as fontes: “Ler objetos” para o esquema da conexão (pode selecionar só alguns), ou “Pasta…” para arquivos.
- “Analisar” lista os apontamentos com o risco, as métricas (linhas, complexidade, profundidade) e o que não pôde ser analisado, com a linha.
- Para ignorar um apontamento escreva `-- lint:ignore regra: motivo` na linha dele ou na anterior. Sem motivo não vale.
- Na aba “Regras” você desliga regras, lê os exemplos, escreve regras próprias de texto ou estrutura testando na hora e salva o conjunto em um arquivo para a equipe.
- “Salvar base…” fixa os apontamentos de hoje; “Só os novos desde…” mostra apenas o que foi acrescentado, mesmo que as linhas tenham mudado de lugar.
- “Relatório HTML…” salva apontamentos e métricas no computador. Na linha de comando há `analyze`.
- Na aba «Planos», «Verificar os planos estimados» pede ao servidor o plano das instruções SQL do código e aponta varreduras completas e produtos cartesianos, sem executá-las.

<a id="trovare-e-sostituire"></a>

### Localizar e substituir

1. Pressione Cmd+F (Ctrl+F) para localizar, Cmd+Alt+F (Ctrl+Alt+F) para
   substituir.
2. Digite o texto. As opções são «Diferenciar maiúsculas de minúsculas»,
   «Palavra inteira» e «Expressão regular».
3. Enter vai para o próximo, Shift+Enter para o anterior. Valem também F3 e
   Shift+F3.
4. «Substituir» altera o resultado atual, «Substituir tudo» todos eles.
5. Esc fecha a barra.

Cmd+L (Ctrl+L) vai para uma linha. Cmd+Alt+O (Ctrl+Alt+O) mostra a
«Estrutura do script»: a lista das instruções. Um clique leva à instrução.

<a id="righe-blocchi-segnalibri-e-macro"></a>

### Linhas, blocos, marcadores e macros

Os gestos ficam no menu de contexto do editor, **Linhas e blocos**. Cada um se desfaz com um único Desfazer.

- Tab e Shift+Tab recuam e voltam as linhas selecionadas; ao mudar de linha o recuo é automático.
- Alt+Cima e Alt+Baixo movem linhas, Alt+Shift+Baixo as duplica.
- Cmd/Ctrl+Alt+J recolhe ou expande um bloco, um comentário, uma instrução ou uma área entre `-- region` e `-- endregion`. Ao executar, o texto oculto também é executado e volta a aparecer.
- Cmd/Ctrl+Shift+B salta entre o início e o fim de BEGIN, IF, LOOP e CASE; Cmd/Ctrl+Alt+W envolve as linhas num bloco válido para o dialeto.
- Cmd/Ctrl+F2 põe um marcador, F4 e Shift+F4 os percorrem; Cmd/Ctrl+Alt+1…9 põe os numerados e Cmd/Ctrl+1…9 volta a eles. Marcadores e recolhimentos ficam com a aba.
- Cmd/Ctrl+Alt+R grava uma macro e Cmd/Ctrl+Alt+P a repete. Uma macro escreve e move o cursor, nunca executa.
- Uma macro pode ser salva com nome e atalho («Salvar macro…», «Macros salvas…»). Cmd/Ctrl+Alt+M abre a biblioteca de modelos por tipo de objeto, com busca: insira com Enter ou arrastando. «Aliases preferidos…» diz ao autocompletar qual alias usar em cada tabela.
- **Copiar como string** prepara a consulta para Java, C#, Python ou JavaScript; **Colar a consulta do código** faz o contrário.

Um modelo pode pedir valores escritos como `<nome, tipo, valor>`: aparecem ao expandi-lo ou com **Preencher os parâmetros do modelo**. Em **Preferências › Escrita** desligam-se o recuo automático e o destaque dos blocos e escrevem-se as substituições automáticas. Nas janelas de favoritas e histórico, **Exportar…** e **Importar…** atuam nas entradas escolhidas.

<a id="modelli"></a>

### Modelos

Um modelo é uma abreviação que se expande: digite `sel` e pressione Tab. Os
modelos padrão são `sel`, `selw`, `selc`, `dist`, `ord`, `cnt`, `ins`, `upd`,
`del`, `join`, `ljoin`, `grp`, `cte`, `case`, `exists` e `in`.

Para gerenciá-los escolha **Editor SQL › Modelos SQL…**. Cada modelo tem
«Abreviação», «Descrição» e «Texto». No texto valem `${table}`,
`${column}` e `${cursor}`, onde fica o cursor; `$$` escreve `$`. Pressione
«Salvar». «Restaurar padrões» traz de volta os iniciais.

<a id="cronologia-script-e-file"></a>

### Histórico, scripts e arquivos

**Histórico.** Toda consulta executada vai para o histórico. Escolha
**Banco de dados › Histórico de consultas…** (Cmd+Shift+H, Ctrl+Shift+H),
filtre com «Pesquisar no texto da consulta» e dê um clique duplo para trazer
a consulta de volta ao editor. «Limpar» o apaga inteiro, e não pode ser
desfeito.
**Banco de dados › Log de consultas** (Cmd+Shift+L, Ctrl+Shift+L) mostra as
consultas desta sessão de trabalho, com duração e linhas. Cada instrução fica em
uma linha; a dica a mostra como está escrita, até 2.000 caracteres.

**Scripts.** A aba «Scripts» do painel lateral lista os arquivos `.sql` da
pasta de scripts. Um clique duplo abre um arquivo. Os botões criam um script
ou uma pasta. O botão direito oferece «Renomear…» e «Excluir», que move o
arquivo para a lixeira. A pasta é escolhida em
**Preferências › Scripts**: vazia, é a pasta `scripts` nos dados do
aplicativo.

**Arquivos.** **Arquivo › Abrir arquivo SQL…** (Cmd+O, Ctrl+O) abre um
arquivo; **Arquivo › Arquivos recentes** lista os dez últimos. Salva-se com
«Salvar» (Cmd+S, Ctrl+S), «Salvar como…» e «Salvar tudo». Uma aba com
alterações não salvas tem um ponto no título, e ao fechá-la pergunta «Salvar»,
«Não salvar» ou «Cancelar». Ao fechar várias abas de uma vez, com «Fechar todas
as abas» ou fechando uma janela adicional, a pergunta é uma só, com a lista.
«Salvar» num script sem arquivo pergunta onde; se você desistir, ou se a
gravação falhar, a aba continua aberta. Os consoles não perguntam. Ao sair, os
scripts da janela principal não perguntam: voltam ao reabrir o aplicativo.
O ponto fica até o arquivo ser gravado. Se você fechar o aplicativo enquanto
uma gravação não termina, depois de alguns segundos ele diz quais são os
arquivos e pergunta se deve sair mesmo assim: ao sair, eles podem ficar
incompletos. As abas da janela principal voltam com o seu texto, ainda por
salvar, ao reabrir.

Para o salvamento automático, informe os segundos em
**Preferências › Editor**, «Salvamento automático (segundos)». 0 nunca salva
sozinho. Vale para os scripts abertos que têm um arquivo e
alterações: uma aba sem alterações não é gravada, nem sozinha nem com «Salvar
tudo».

**Arquivos alterados por fora.** A aba lembra como o arquivo era quando o leu ou
salvou, mesmo depois de reabrir o aplicativo. Se outro programa ou outra aba o
alterou, apagou ou moveu, o salvamento automático não toca nele, e um aviso
aparece acima do editor. «Salvar» e «Salvar tudo» perguntam se devem
sobrescrevê-lo, ou recriá-lo; com «Cancelar», o arquivo fica como está e as
alterações ficam na aba. Um arquivo reescrito com o mesmo conteúdo não conta. Se o arquivo
não puder ser lido para a conferência, o salvamento automático não o grava e o
aviso diz isso. Se o arquivo não puder ser gravado, um único aviso diz o motivo
e o salvamento automático continua tentando. A
aba não relê o arquivo sozinha: para manter os dois textos, use «Salvar como…»
com outro arquivo.

«Voltar como estava» desfaz um UPDATE ou DELETE já confirmado. Liga-se por conexão em «Cópias de restauração…», escolhendo o máximo de linhas, espaço e duração: antes de um UPDATE ou DELETE em uma única tabela com chave primária, e antes de salvar a grade, as linhas atingidas são copiadas, criptografadas, neste computador. Se a cópia não for possível, isso é dito antes de executar. No histórico ou na janela das cópias, «Voltar como estava…» compara as linhas atuais, marca as alteradas por outros e abre o script no editor sem executá-lo. Não são restaurados efeitos em cascata e de triggers, colunas calculadas, linhas além do limite nem linhas inseridas; no SQL Server e no SQLite as linhas não são bloqueadas durante a cópia.

<a id="git-oggetti-e-file"></a>

### Git, objetos e arquivos

O menu **Git** do painel «Scripts» clona ou cria um repositório, cria e troca
de branch, mostra o histórico do arquivo escolhido (diferenças do último
commit ou entre duas revisões, volta a uma versão) e mescla dois arquivos, com
ou sem uma versão inicial comum. As credenciais ficam com o git: um endereço
com senha é recusado. Antes de trocar de branch, avisa sobre editores não
salvos.

Para vincular um esquema a uma pasta, clique com o botão direito no esquema,
«Vincular a uma pasta do repositório…». Cada visão, procedimento, função,
trigger ou package tem seu arquivo; a janela diz se está igual, alterado no
banco, no arquivo ou nos dois, e leva a alteração em um sentido ou no outro
depois de mostrar as diferenças. Para o banco, o SQL só é executado com
«Executar». Depois de salvar pela página de código-fonte, propõe atualizar o O mesmo após um CREATE ou ALTER bem-sucedido no editor. Tabelas, sequências, sinônimos e tipos também têm arquivo, mas os existentes são alterados à mão.
arquivo e preparar o commit.

Na página de código-fonte de um esquema vinculado, «Estou trabalhando nisso»
grava um aviso com validade, «Liberar» o remove. Ele avisa e não bloqueia; os
colegas o veem após commit e envio.

No arquivo de projeto `deer-client.project.json`, as entradas `disabledRules`,
`format` e `snippets` trazem regras, formatação e trechos: ao abrir o projeto,
pergunta-se se devem ser adotados.

<a id="notebook-sql"></a>

### Notebook SQL

Um notebook reúne em um único arquivo consultas, texto e gráficos: útil para
um relatório refeito todo mês ou para passar uma investigação a um colega.

**Criar e abrir.** **Arquivo › Novo notebook SQL** abre um notebook em uma
aba, com uma célula de texto e uma célula SQL na conexão escolhida no
navegador. **Arquivo › Abrir notebook…** abre um arquivo `.deernb`; eles
também estão na página inicial e nos arquivos recentes. O botão «Salvar o
notebook» salva; «Mais › Salvar como…» escolhe outro arquivo.

Os notebooks da janela principal voltam ao reabrir o aplicativo, mesmo os
nunca salvos e mesmo após um encerramento repentino: ao sair não se pergunta
se deseja salvá-los. As alterações voltam por salvar, sem os resultados das
células que não estão no arquivo.

**Células.** «Adicionar» põe uma célula abaixo da escolhida:
- **Célula SQL**: o editor com realce e preenchimento automático (Ctrl+Espaço).
  Cada célula escolhe a sua conexão e tem um nome (`q1`, `top`…).
  «Executar» ou Ctrl+Enter executa a célula; o resultado fica abaixo.
- **Célula de texto**: Markdown (títulos com `#`, **negrito**, *itálico*,
  `código`, listas, citações, blocos ```` ``` ````, links
  `https://`). «Editar» passa para o texto, um clique duplo também; ele é
  lido como é desenhado.
- **Célula de gráfico**: em «Dados de» escolha uma célula SQL; tipo, eixo X,
  valores e função são os do painel «Gráfico» da grade.

As setas movem uma célula, a lixeira a exclui.

**Executar.** «Executar tudo» executa as células SQL de cima para baixo;
«Executar a partir daqui» começa na célula escolhida; o quadrado para. No
primeiro erro a execução para, salvo com «Continuar após um erro». Uma
instrução que modifica o banco de dados é mostrada em uma janela e só é
executada se você confirma. Abrir um notebook não executa nada: você vê os
resultados salvos, com a data deles.

**Variáveis.** `${top.nome}` em uma célula vira o valor da coluna
`nome` na primeira linha da célula `top`, já como literal SQL: um
número como está, um texto entre aspas simples. Escreva então
`WHERE nome = ${top.nome}`, sem aspas: dentro de um texto ou nome entre
aspas, ou de um comentário, `${…}` fica como está. Para textos com mais de 2.000
caracteres, o arquivo guarda apenas uma pré-visualização que termina em «…».
Ao reabrir o notebook, execute de novo a célula `top` antes de usar um valor
mascarado ou abreviado.

**O que fica no arquivo.** O arquivo é JSON legível, com os campos sempre
na mesma ordem: funciona bem no Git. Para cada célula SQL há a data,
as linhas lidas e as primeiras linhas do resultado; «Linhas salvas» diz
quantas (0 para salvar só data e contagem). Os valores das colunas marcadas
em «Dados sensíveis» da conexão são salvos como `•••`. As senhas nunca
estão ali: a conexão é uma referência ao perfil, que em outra
máquina é encontrado pelo nome.
O limite vale só para o arquivo: depois de uma execução, a grade e os
gráficos usam todas as linhas lidas (no máximo 1000 por célula); ao reabrir,
mostram as salvas.

**Exportar.** «Exportar › HTML» grava um único arquivo, com o estilo e os
gráficos dentro; «Exportar › PDF» um PDF A4. No PDF os caracteres que não são
do alfabeto latino viram `?`.

<a id="blocchi-dei-ddl"></a>

### Bloqueios de DDL

Antes de um `ALTER TABLE`, `CREATE INDEX`, `DROP INDEX`, `DROP TABLE` ou `TRUNCATE`, o deer client diz o que será bloqueado, se a tabela será reescrita, o tamanho e quantas sessões a usam, quando o servidor informa. Em ambientes protegidos abre uma janela; nos outros o aviso vai para a saída. Há regras para PostgreSQL e SQL Server; nos outros casos o efeito é desconhecido.

A variante que bloqueia menos e a espera máxima são SQL proposto: abre num editor novo e só é executado se você o executar. O mesmo aviso aparece no designer de tabelas e na comparação de esquemas. Para SET NOT NULL (PostgreSQL 12 ou posterior) e para chaves primárias e únicas é uma sequência de etapas confirmadas uma a uma; no SQL Server as chaves propõem ONLINE = ON.

<a id="5-risultati-e-dati"></a>

## 5. Resultados e dados

As linhas aparecem na aba «Resultados» de um editor e na página «Dados» de
uma tabela. A grade é a mesma: muda onde as linhas são ordenadas e
filtradas.

![A grade de dados](assets/grid-light.png)

<a id="pagine"></a>

### Páginas

As linhas chegam em páginas: normalmente 200.
- «Carregar mais linhas» lê a página seguinte.
- «Carregar tudo» lê todas, uma página após a outra. Se já forem muitas,
  pede confirmação. «Parar» interrompe.

O resumo abaixo da grade diz quantas linhas estão carregadas e se há
outras. Os tamanhos estão em **Preferências › Resultados**: «Linhas por
página» e «Linhas por requisição (fetch size)».

Na mesma página você escolhe como as células mostram as datas, com «Formato de
data» e «Formato de data e hora», e quanto texto, com «Máximo de caracteres por
célula». Só muda o que se vê: o painel «Valor», a cópia, os filtros, as
alterações e as exportações usam o valor inteiro, como foi lido. Se o valor tem
um deslocamento de fuso e o formato não o escreve, ele fica no fim.

Ao rolar, quando você chega a cerca de três quartos das linhas carregadas,
a página seguinte é lida sozinha, com antecedência, uma de cada vez. Isso
não acontece se as linhas estão ordenadas ou filtradas na grade. A primeira
página chega em uma única requisição; continuando a rolar, o cliente pede
mais linhas por requisição, e «Linhas por requisição» aumenta esse teto.

Quando as linhas carregadas passam da «Memória máxima por resultado (MB)»
(normalmente 256 MB estimados; 0 remove o limite), o carregamento
automático para, o resumo avisa e o botão vira «Carregar mesmo assim»: lê a
página seguinte e aumenta o limite para esse resultado.

Na página «Dados», com uma ordenação escolhida, ou em uma visão ou uma tabela
sem chave primária, a grade para em 5.000 linhas. Se houver outras, o resumo
avisa, e «Ler de novo sem limite» lê os dados desde o início: depois
«Carregar tudo» vai até a última linha.

Limite: se você executa outra instrução na mesma conexão, o cursor do
resultado anterior é fechado. Para carregar mais linhas, execute a consulta
de novo.

<a id="ordinare-e-filtrare"></a>

### Ordenar e filtrar

Na página «Dados», ordenação e filtro são feitos **no servidor**:

1. Digite uma condição no campo `WHERE` e uma ordenação em `ORDER BY`.
2. Pressione «Aplicar», ou Enter. O botão com o X remove filtro e ordenação.
3. Como alternativa, clique no cabeçalho de uma coluna. Shift+clique
   adiciona uma ordenação secundária.

Para filtrar a partir de uma célula: botão direito, «Filtro», depois a
condição. As condições são `=`, `<>`, `>`, `<`, `>=`, `<=`, `IS NULL`,
`IS NOT NULL`, `LIKE` e `IN` com os valores selecionados. A condição
é acrescentada com `AND` ao que está no campo `WHERE` (que fica entre
parênteses se tiver um `OR`) e os dados são lidos de novo. «Remover filtro»
retira as condições escolhidas nas células; o que você escreveu fica. Se uma
condição estiver errada, as linhas anteriores permanecem e o erro aparece
abaixo do campo.

![O filtro a partir de uma célula](assets/filter-light.png)

Na aba «Resultados» de um editor, ordenação e filtro valem **somente para as
linhas já carregadas**: o clique no cabeçalho, o menu «Filtro» e o campo
«Filtrar linhas carregadas». Para ordenar ou filtrar todas as linhas, altere
a consulta.

<a id="rileggere-i-dati"></a>

### Reler os dados

F5, «Atualizar os dados» no menu «Banco de dados» ou o botão com o mesmo nome
na barra da página «Dados» leem as linhas de novo. O filtro, a ordenação, as
colunas e a célula escolhida permanecem; se aquela linha não existe mais,
nenhuma célula fica escolhida. Com alterações não salvas o cliente pergunta
antes.
Enquanto um salvamento está em andamento, as alterações não podem ser
descartadas: fechar, reordenar ou reler espera o resultado.

Depois de «Importar CSV…» e «Dados de teste», a página «Dados» aberta naquela
tabela se atualiza sozinha, se não tiver alterações pendentes.

Em um editor SQL, F5 executa de novo a consulta do resultado mostrado. Uma
instrução que grava nunca é repetida assim: execute-a de novo pelo editor.

<a id="modificare-le-righe"></a>

### Editar as linhas

Na página «Dados» de uma tabela:

1. Edite uma célula. «Adicionar linha», «Duplicar linha» e «Excluir linha»
   atuam sobre as linhas. O botão direito oferece «Definir como NULL»,
   «Definir como DEFAULT» e «Colar linhas».
   Tab confirma a célula e abre a seguinte, Shift+Tab a anterior; no fim da
   linha passa-se à linha seguinte. Em uma linha nova, as colunas que o banco
   de dados preenche (chaves automáticas, colunas calculadas) mostram
   `[DEFAULT]`: deixe-as assim e o banco de dados fornece o valor.
   «Duplicar linha» copia cada valor como está, também os NULL e os textos
   longos; se um valor não puder ser lido por inteiro, pergunta antes de deixá-lo
   no padrão. Nas colunas de texto, um `[NULL]` ou `[DEFAULT]` escrito à mão é
   texto: para a palavra do banco de dados use o botão direito.
   Na lista de um array, para trocar um elemento NULL por um texto vazio escreva
   um texto qualquer, pressione Enter, depois abra-o de novo e apague-o.
   Se as linhas coladas tiverem mais campos do que a grade tem colunas, o
   cliente pergunta para onde vai cada um: escolha quais manter ou cancele.
   Se a primeira linha só se parecer em parte com os nomes das colunas,
   pergunta se é um cabeçalho ou um dado.
2. Pressione «Mostrar SQL» para ver as instruções que o salvamento executará.
3. Pressione «Salvar». «Reverter» descarta tudo, e Ctrl+Z traz de volta as
   alterações descartadas. Os dois botões só ficam ativos quando há alterações
   para salvar.

Um salvamento concluído é indicado por um aviso embaixo à direita, que some
sozinho. Um erro fica em uma janela.

Como funciona o salvamento:
- todas as alterações vão em uma única transação, se o banco de dados as tiver;
- antes de gravar, lê de novo as linhas a alterar. Se uma mudou desde que você a
  leu, ou se a sua chave agora é de outra linha, diz qual valor é diferente e
  pergunta antes de sobrescrevê-lo;
- cada `UPDATE` e cada `DELETE` deve atingir exatamente uma linha. Se não
  for assim, nenhuma alteração é aplicada e a mensagem diz qual;
- nos ambientes protegidos pede confirmação;
- em commit manual a transação continua aberta: confirme com Commit ou
  desfaça com Rollback, no canto superior direito da aba.

Limite: uma tabela sem chave, ou com uma chave que admite duplicados como a do
ClickHouse, mostra «Sem chave: só é possível adicionar linhas».

<a id="effetto-a-catena-di-un-delete"></a>

### Efeito em cascata de um DELETE

Antes de excluir você pode escolher «Mostrar o efeito em cascata»: no menu do editor ou da grade, em «Mostrar SQL» e nas janelas de confirmação. Uma árvore indica as linhas excluídas em cascata, as referências anuladas, as restrições que fariam a instrução falhar e os gatilhos que podem disparar, cujo efeito não é calculado. Só lê; se um limite parar a contagem, escreve «pelo menos N» ou «não contado». Vale para um DELETE em uma única tabela; as chaves virtuais não contam. Também segue os efeitos de SET NULL e SET DEFAULT nas chaves que referenciam as colunas alteradas, pela regra de atualização, e marca como bloqueante um valor padrão literal sem linha referenciada.

<a id="quando-un-risultato-sql-è-modificabile"></a>

### Quando um resultado SQL é editável

O resultado de um editor pode ser editado como a página «Dados» somente se:
- a conexão não é somente leitura;
- a consulta lê uma única tabela, sem junções, agrupamentos, uniões ou
  `DISTINCT`;
- a tabela tem uma chave primária que identifica uma única linha (a do
  ClickHouse é a ordenação e admite duplicatas: ali a grade acrescenta linhas
  na página «Dados», mas não as altera nem as exclui);
- todas as colunas da chave estão no resultado.

```sql
SELECT id, nome FROM clienti WHERE id < 100;                                   -- sim
SELECT c.nome, o.importo FROM clienti c JOIN ordini o ON o.cliente_id = c.id;  -- não
```

Quando não é possível, a grade fica somente leitura e diz por quê.

A tabela é a que a sessão leu naquele momento: um nome sem esquema segue o
`search_path` (ou o esquema ativo), e um nome sem aspas é lido como o banco de dados
o lê. Se não houver certeza, o resultado fica somente leitura.

<a id="valore-record-calcoli-e-gruppi"></a>

### Valor, registro, cálculos e grupos

Os botões acima da grade abrem os painéis:

| Botão | O que faz |
| --- | --- |
| «Valor» | Mostra o valor da célula como texto, JSON, XML, hexadecimal, imagem (PNG, JPEG, GIF, BMP) ou páginas de um PDF. Se a grade é editável, «Aplicar» grava o valor alterado e «Definir como NULL» o anula. |
| «Registro» | Mostra a linha selecionada na vertical, com um filtro sobre as colunas. |
| «Calcular» | Contagem, distintos, NULL, soma, média, mínimo e máximo das células selecionadas. |
| «Agrupar» | Contagem e somas por grupo, em uma ou mais colunas. |
| «Texto» | O resultado como texto em colunas. |
| «Colunas» | Nome, tipo e propriedades das colunas do resultado. |

Um clique em um BLOB, um CLOB ou um texto carregado só em parte abre «Valor»
sozinho. Se você fechar o painel, os cliques não o reabrem até a próxima
inicialização: use o botão ou Shift+Enter. «Pré-visualizar BLOB e CLOB com um
clique», no menu «Exibir» da grade, liga o clique de novo, ou o desliga de vez.

Um PDF é reconhecido pelo conteúdo, não pelo nome da coluna. Você vê uma página
por vez: avançar e voltar, zoom, «Ajustar à largura». Com o foco na página valem
também Page Up, Page Down, `+`, `-` e `0`.

Para um valor binário, o botão direito oferece «Carregar de arquivo…» e
«Salvar em arquivo…».

Em uma coluna de texto, o arquivo de «Carregar de arquivo…» deve ser UTF-8
válido: caso contrário, não é carregado e a célula fica como estava.

Limites:
- cálculos e grupos valem para as linhas carregadas, não para todas as da
  consulta;
- um texto longo é mostrado em partes, com «Parte anterior» e «Próxima parte»;
  aplicar e salvar em arquivo usam o texto inteiro. Com emojis, sinais
  combinantes ou escritas da direita para a esquerda as partes são menores, e as
  linhas muito longas são quebradas apenas para exibição: essas quebras não
  entram no valor nem na cópia;
- acima de dois milhões de caracteres o texto é mostrado truncado e somente
  leitura;
- um arquivo maior que 16 MB não é carregado na grade;
- um PDF ou uma imagem são desenhados até 32 MB, e só se o valor estiver inteiro.
  Um valor acima de 64 KB é relido da sua linha: é preciso uma chave e, em um
  resultado SQL, uma só tabela com a chave entre as colunas;
- um PDF danificado ou protegido por senha aparece em hexadecimal. Um PDF sem as
  suas fontes é desenhado com fontes parecidas; as imagens JPEG 2000 e JBIG2 e
  os degradês em malha dentro de um PDF não aparecem.

**Pivot.** No menu de análise da grade escolha linhas, colunas e um ou mais valores. O cálculo é sobre as linhas carregadas ou, com «Calcular no banco de dados», sobre todo o resultado, mostrando antes o SQL; o texto abaixo diz qual dos dois. Um clique duplo (ou Enter) numa célula abre as linhas que a formam. «Salvar pivot…» guarda a definição, não os dados; exporta para CSV e Excel.

<a id="colori-colonne-e-aggiornamento"></a>

### Cores, colunas e atualização

No menu «Exibir» da grade:
- «Colunas…» escolhe as colunas visíveis; «Números das linhas» os mostra;
- «Colorir por valor…» colore as células que correspondem a uma regra. As
  regras valem em ordem: conta a primeira que corresponde;
- «Atualização automática» lê os dados de novo a cada 5, 10, 30 ou 60
  segundos, na página «Dados».

Limite: as regras de cor duram enquanto a vista está aberta. Elas não são
salvas.

Com o botão direito sobre uma linha, «Ir para a linha referenciada» e
«Linhas que referenciam esta» seguem as chaves estrangeiras. «Gerar SQL»
escreve `SELECT`, `INSERT`, `UPDATE` ou `DELETE` para as linhas selecionadas.

As colunas que o banco de dados calcula com uma fórmula não aceitam um
valor: «Gerar SQL», «Copiar como `INSERT`» e as exportações em `INSERT` não as
escrevem. Se o resultado vem de várias tabelas, ou se o Deer Client não sabe de qual,
as colunas estão todas lá e um comentário no início avisa: remova as calculadas.

Já uma chave `GENERATED ALWAYS AS IDENTITY` fica no `INSERT`, com o seu número: no
PostgreSQL, no CockroachDB e no H2 a instrução tem `OVERRIDING SYSTEM VALUE`, no SQL Server
ela fica entre `SET IDENTITY_INSERT … ON` e `OFF`. O Oracle não tem como escrevê-la, e um
comentário avisa. Os `UPDATE` não a alteram.

Nos modelos do navegador («Gerar SQL» no nome de uma tabela), `INSERT`, `UPDATE` e
`MERGE / UPSERT` não escrevem as colunas calculadas nem aquelas cujo valor só o servidor
atribui, identity incluídas; no `MERGE / UPSERT` a chave fica, porque serve para
encontrar a linha.

<a id="copiare"></a>

### Copiar

- Cmd+C (Ctrl+C) copia as células selecionadas, separadas por tabulações.
- «Copiar com cabeçalho» acrescenta os nomes das colunas.
- «Copiar como» oferece JSON, Markdown e `INSERT`.
- «Cópia avançada…» deixa escolher delimitador, aspas, fim de linha e
  texto para NULL.

<a id="esportare"></a>

### Exportar

No botão «Exportar» da grade:
- «Linhas carregadas» grava as linhas que você vê, no formato escolhido no
  submenu;
- «Todas as linhas» executa a consulta de novo e grava tudo no disco, com
  progresso e «Cancelar».

Os formatos são CSV, TSV, JSON, JSON Lines, Excel (XLSX), SQL `INSERT`,
Markdown, HTML, XML e texto em colunas fixas.

Os valores são exportados inteiros, também textos, JSON e XML muito longos.
Os valores binários saem inteiros: nos `INSERT` com o literal do banco de dados
(`'\x…'` para PostgreSQL, `X'…'` para SQLite e MySQL, `0x…` para SQL Server),
nos outros formatos como `0x` seguido de todos os dígitos hexadecimais, que a
importação lê de volta.
Datas e horas com fuso saem com o deslocamento, como
`2024-10-27 02:30:00.0+02:00`, o mesmo que a grade mostra.
Em Parquet, que as guarda sem fuso, ficam em UTC.

Também se exporta por **Editor SQL › Executar › Exportar da consulta…**, sem carregar
antes as linhas, e por «Exportar dados» no botão direito de uma tabela. Para
várias tabelas veja [Ferramentas](#copiare-ed-esportare-tabelle).

Ao terminar a exportação, «Abrir o arquivo» abre o arquivo com o aplicativo
dele e «Abrir a pasta» a pasta que o contém.

As janelas para escolher um arquivo ou uma pasta partem da última usada para o
mesmo tipo de operação (exportações, importações, scripts, outros). Um tipo
nunca usado parte da última pasta de qualquer um deles, assim a primeira
importação começa onde você acabou de exportar; sem escolhas anteriores, parte
de Documentos. A de um documento já salvo parte da pasta dele.

Limites:
- se só a pré-visualização de um valor está carregada, «Linhas carregadas como …»,
  «Copiar» e «Copiar como» não gravam nada e avisam: use «Todas as linhas como …».
  De um texto a grade carrega os primeiros 65.536 caracteres;
- uma célula do Excel não contém um texto de mais de 32.767 caracteres nem um
  binário de mais de 16.382 bytes: a exportação para e avisa;
- um arquivo XML, DbUnit ou HTML não contém caracteres de controle, como o NUL:
  a exportação para e indica a coluna. CSV, JSON e Excel os mantêm;
- uma exportação cancelada deixa um arquivo incompleto: a mensagem diz qual. Um
  arquivo que já tinha esse nome fica como estava até o novo estar completo;
- os arquivos Excel são XLSX padrão, mas ainda não foram abertos no Excel.

<a id="importare-un-file"></a>

### Importar um arquivo

**Relatórios e formulários.** «Novo relatório da consulta…» e «Desenhar relatório ou formulário…» abrem o desenho: consulta principal e outras, grupos, subtotais e totais, cabeçalho e rodapé, gráfico, formatação condicional, quebras de página; a definição é salva em um arquivo sem senhas nem dados. «Executar relatório…» pede os parâmetros `:nome`, passados como valores, pode ser cancelado e abre a visualização, de onde se salva em PDF, HTML ou Excel ou se imprime. O mesmo relatório roda como passo «Executar relatório» de uma tarefa composta ou com `--cli run --connection nome --report arquivo.json --export resultado.pdf --define nome=valor`. «Abrir formulário…» é o modo de somente uso: campos com validação e listas a partir de consultas, grade, gráfico, exportação e botões; os que gravam mostram comando, parâmetros e conexão e pedem confirmação. No início, `--form arquivo.json --connection nome` abre apenas o formulário. Abrir não executa nada; as consultas de leitura trazem no máximo 10.000 linhas, mascaradas, e os limites reais continuam sendo as permissões do banco.

**Arquivo › Imprimir o script…**, **Imprimir os resultados…** e **Imprimir o diagrama do plano…** (e «Imprimir…» no diagrama ER) abrem a visualização do PDF, que se salva ou se envia à impressora, com orientação, margens, escala e intervalo de páginas. O script tem cores de sintaxe e números de linha (a seleção, se houver); a grade repete os cabeçalhos e permite escolher colunas e linhas entre as já lidas, mascaradas como sempre; um diagrama é reduzido a uma página ou dividido em várias folhas, cortando nos espaços vazios.

1. Botão direito sobre uma tabela, «Importar CSV…». O item também está no
   menu «Mais» da página «Dados».
2. Escolha o arquivo: CSV, Excel ou JSON. Veja a pré-visualização.
3. Associe a cada coluna da tabela a coluna do arquivo que a preenche.
4. Escolha «Valores vazios como NULL» e «Remover espaços».
5. Pressione «Importar».

As linhas são inseridas em uma transação. As que não podem
ser convertidas são ignoradas e listadas no final.
O resumo conta as linhas que o banco de dados diz ter inserido e indica à parte
as que ele ignorou sem erro, por exemplo com `ON CONFLICT IGNORE`.

Um valor binário é escrito em hexadecimal, `0x…` ou `\x…`. Uma coluna de array
do PostgreSQL aceita tanto `{a,"b,c"}` quanto um array JSON, `["a","b,c"]`.

Um CSV é lido em UTF-8, ou na codificação que o seu BOM declara. Se o arquivo
não está em UTF-8, antes da pré-visualização o client pergunta com qual
codificação lê-lo e mostra como ficaria um pedaço do texto.

<a id="aggiornare-righe-e-creare-tabelle-da-un-file"></a>

### Atualizar linhas e criar tabelas a partir de um arquivo

- «Modo» escolhe entre inserir, atualizar, inserir ou atualizar e pular as linhas existentes, reconhecidas pelas colunas de «Chave».
- «Testar sem gravar» conta as linhas novas, alteradas, iguais e rejeitadas e mostra os valores que mudam e as instruções. Só se grava ao pressionar «Importar», em uma transação. Em somente leitura só é possível o teste.
- «Salvar as linhas rejeitadas…» cria um CSV com o motivo, para corrigir e recarregar.
- Em um arquivo Excel escolhe-se a planilha; para um texto de largura fixa «Colunas de largura fixa…» permite marcar as colunas na prévia.
- «Salvar configurações…» e «Carregar configurações…» reaproveitam modo, chave e associação em outro arquivo.
- Com um arquivo Excel de várias planilhas, «Várias planilhas…» envia cada planilha para uma tabela, existente ou nova, respeitando as chaves estrangeiras. Se o banco rejeitar linhas, é possível repetir uma linha por vez e salvar as rejeitadas. No Oracle, «Exportar para SQL*Loader e tabela externa…» grava o CSV, o arquivo de controle e o DDL, para usar com as próprias ferramentas.

Em um esquema, «Nova tabela a partir de um arquivo…» propõe nomes e tipos lendo o arquivo inteiro; mudam-se nomes, tipos, chave e colunas obrigatórias vendo o `CREATE TABLE`. Em uma tabela com chave primária, «Exportar como MERGE…» grava um arquivo de instruções que pode ser executado duas vezes sem duplicatas.

<a id="6-transazioni"></a>

## 6. Transações

<a id="commit-automatico-o-manuale"></a>

### Commit automático ou manual

Com o **commit automático** cada instrução é confirmada na hora. Com o
**commit manual** as alterações ficam em uma transação até você pressionar
Commit ou Rollback.

- O modo inicial é a caixa «Auto-commit» na aba «Principal» da
  conexão.
- Enquanto trabalha, você o altera com «Auto-commit» na barra do editor. Se
  você o religa com uma transação aberta, o client pede antes Commit ou
  Rollback.

<a id="lindicatore-commit-e-rollback"></a>

### O indicador, Commit e Rollback

Na barra do editor, à direita:
- «Auto-commit» fica pressionado quando o commit é automático;
- «transação aberta» aparece quando há alterações não confirmadas. A barra
  de status repete isso, para a aba ativa;
- «Commit» e «Rollback» ficam ativos em commit manual.

Também se confirma ou se desfaz por **Banco de dados › Commit** e
**Banco de dados › Rollback**, que agem sobre a conexão da aba ativa.
Em um editor o resultado aparece na aba «Saída».

Em commit manual a aba de uma tabela, ou de outro objeto, tem os mesmos
comandos no canto superior direito: «transação aberta», «Commit» e
«Rollback». Antes ela pede confirmação, porque a transação pode conter também
alterações feitas em outras abas da mesma conexão. Depois de um rollback a
página «Dados» relê as linhas.

No PostgreSQL e no CockroachDB, quando uma instrução da transação falha o
servidor recusa todas as outras: é preciso um Rollback, e a mensagem diz isso. Se
você pressionar Commit mesmo assim, o servidor desfaz a transação e o cliente diz
que as alterações não foram salvas.

Depois de alguns erros o SQLite desfaz sozinho toda a transação, não só a
instrução: por exemplo, quando você interrompe uma escrita ou o disco está
cheio. A mensagem de erro diz isso, e «transação aberta» desaparece.
Interromper uma leitura não muda nada.

Oracle, H2, MySQL e MariaDB confirmam sozinhos a transação quando executam uma instrução
de esquema, como `CREATE`, `DROP` ou `GRANT`, mesmo que depois falhe. Com alterações
pendentes o cliente pergunta antes. Depois o indicador de transação aberta
desaparece e um Rollback não desfaz mais essas alterações.

<a id="modalità-smart"></a>

### Modo inteligente

No modo inteligente o commit continua automático até você modificar algo.
Na primeira modificação abre-se uma transação. Depois de Commit ou Rollback
o commit volta a ser automático.

Ele é ativado na aba «Inicialização» da conexão: «Modo inteligente:
auto-commit até algo ser modificado». Neste modo a troca manual entre
automático e manual não está disponível na janela da
transação.

<a id="isolamento-e-istruzioni-della-transazione"></a>

### Isolamento e instruções da transação

![A janela da transação](assets/transaction-light.png)

Selecione a conexão e escolha
**Banco de dados › Transação e isolamento…**. A janela mostra:
- em qual sessão ela age: a do editor ativo, se ele tiver a própria conexão,
  ou a sessão compartilhada da conexão;
- o modo («Modo inteligente», «Auto-commit» ou «Commit manual») e quantas
  instruções a transação aberta tem. No PostgreSQL e no CockroachDB diz também
  se ela está aberta sem alterações ou se falhou;
- «Isolamento da sessão»: escolha o nível e pressione «Aplicar»;
- «Instruções da transação aberta», com «Copiar instruções»;
- «Mudar para commit manual» ou «Mudar para auto-commit», «Commit» e
  «Rollback».

Com alterações pendentes, «Mudar para auto-commit» pergunta antes Commit,
Rollback ou Cancelar, como «Auto-commit» na barra do editor.

Os níveis são `DEFAULT`, `READ_UNCOMMITTED`, `READ_COMMITTED`,
`REPEATABLE_READ` e `SERIALIZABLE`. `DEFAULT` deixa o do driver. Para ter um
deles a cada abertura, escolha-o no campo «Isolamento» da aba
«Inicialização».

Limite: com uma transação aberta o nível não pode ser alterado. Antes
confirme ou desfaça.

<a id="transazioni-in-sospeso"></a>

### Transações pendentes

Escolha **Banco de dados › Transações pendentes…**, ou o botão na barra de
ferramentas. A lista mostra cada conexão com alterações não confirmadas,
inclusive as próprias dos editores. Para cada linha pressione
«Commit» ou «Rollback», e confirme.

No PostgreSQL e no CockroachDB a lista tem também as transações sem
alterações, que podem bloquear outros usuários, por exemplo depois de um
`SELECT … FOR UPDATE`, e as que falharam, que só se fecham com «Rollback».

<a id="che-cosa-succede-alla-chiusura"></a>

### O que acontece ao fechar

O client nunca fecha uma conexão com alterações não confirmadas sem
perguntar. Ele mostra «Transação aberta» com três opções: Commit, Rollback,
Cancelar. Isso acontece quando:
- você fecha o Deer Client;
- você desconecta uma conexão, ou escolhe **Banco de dados › Desconectar tudo**;
- você fecha um editor que tem uma conexão própria, ou troca a conexão dele.

Com «Cancelar» a operação para e tudo continua aberto.

O que convém saber: se a conexão cai com uma transação aberta e o client a
reabre, as alterações não confirmadas são perdidas. O client avisa e não
executa a instrução.

<a id="quando-una-query-è-ferma"></a>

### Quando uma consulta está parada

Se uma instrução passa do limite (preferências, página «Execução», 5 segundos;
0 desativa), a aba diz qual sessão ela aguarda, há quanto tempo a transação
dela está aberta e, se as permissões deixarem, o programa e a última
instrução. Dali: «Cancelar a minha», «Encerrar aquela» (com confirmação) e
«Mostrar a cadeia». Com uma transação aberta que segura outras sessões aparece
«Você está bloqueando … sessões», com Commit e Rollback. O progresso só é
mostrado se o servidor o informar. A verificação usa uma conexão separada
(PostgreSQL, MySQL, MariaDB, SQL Server, Oracle, H2).

<a id="7-strumenti"></a>

## 7. Ferramentas

As ferramentas estão em **Ferramentas**. Elas atuam sobre a
conexão selecionada no navegador, ou sobre a do editor ativo. As operações
demoradas aparecem em **Janela › Tarefas em segundo plano**, de onde podem
ser canceladas.

<a id="copiare-ed-esportare-tabelle"></a>

### Copiar e exportar tabelas

![A cópia de tabelas](assets/transfer-light.png)

Para copiar tabelas para outro banco de dados:

1. Escolha **Ferramentas › Copiar tabelas entre bancos de dados…**.
2. Escolha o «Esquema de origem» e marque as tabelas.
3. Escolha a «Conexão de destino» e, se necessário, «Catálogo de
   destino» e «Esquema de destino». Vazio é o esquema padrão.
4. Escolha as «Linhas por lote» e se deixa marcado «Criar tabelas
   ausentes».
5. Pressione «Colunas» para ver o que será feito: quais tabelas são criadas
   e quais colunas não são copiadas.
6. Pressione «Copiar».

As tabelas criadas usam os tipos do motor de destino, com a precisão de origem
onde o motor alcança. Se um valor não cabe como está, por exemplo um decimal
com dígitos demais, a cópia avisa antes de gravá-lo: com «OK» ele é truncado,
arredondado ou convertido, com «Cancelar» as linhas dessa tabela não são
copiadas. Em uma tabela que já existe valem os tipos dela, sem perguntas,
exceto para datas e horas com mais de nove casas decimais de segundo que não
cabem: a cópia pergunta, e com «OK» as trunca. O
mesmo vale para a cópia de uma tabela pelo navegador.

Se o destino está em commit manual, no final a transação continua
aberta: faça commit para confirmar.

Para exportar várias tabelas escolha **Ferramentas ›
Exportar várias tabelas…**. Escolha «Esquema», «Formato» e «Pasta», marque as
tabelas e pressione «Exportar». O client grava um arquivo por tabela.
«Esquema» começa pelo atual da conexão, como em «Documentação do banco de
dados».
Se a pasta já tem arquivos com esses nomes, o client os lista antes de gravar: você
pode substituí-los, usar outros nomes ou cancelar. Uma tarefa salva os substitui sem
perguntar.

<a id="copia-anonimizzata-per-lo-sviluppo"></a>

### Cópia anonimizada para o desenvolvimento

Para ter no desenvolvimento uma parte do banco de dados de produção sem os
dados pessoais:

1. No navegador, clique com o botão direito em uma tabela e escolha
   **Cópia anonimizada…**.
2. Digite o «Filtro (WHERE)», por exemplo `citta = 'Milano'`, e o número
   de «Linhas de partida» (0 = todas).
3. Marque «Incluir linhas filhas» se quiser também as linhas que apontam
   para as escolhidas (os pedidos de um cliente), com os «Níveis» e o limite
   de «Linhas filhas por relação». As linhas apontadas (o cliente de um
   pedido) sempre estão: sem elas, a cópia não seria coerente. Valem também
   as chaves estrangeiras virtuais declaradas na grade.
4. Pressione «Pré-visualização». O client lê a origem, só com `SELECT`, e
   mostra as tabelas com as linhas e por que estão ali, e as colunas com o
   valor que terão na cópia.
5. Confira as colunas. As sensíveis (as das regras de
   mascaramento, as com nome como email, telefone, IBAN, código
   fiscal, data de nascimento, e os nomes de pessoa) viram valores falsos
   no mesmo formato. Você pode mudar a escolha de cada coluna; «Em
   claro (escolha explícita)» copia o valor verdadeiro e é a única forma de
   fazer isso.
6. Escolha o destino: «Outra conexão» (com o esquema) ou «Um arquivo
   local» com o formato e o arquivo.
7. Pressione «Copiar…». A confirmação mostra as colunas mascaradas, as em
   claro por sua escolha e o SQL que será executado. O botão
   padrão é «Cancelar»; «Escrever» copia.

No final o «Relatório» diz quantas linhas foram para cada tabela e
quais colunas foram mascaradas.

O que continua coerente:

- O mesmo valor dá o mesmo valor falso em todas as tabelas da mesma
  cópia: um email usado como chave, mesmo virtual, ainda encontra a sua
  linha. Se você mascara uma chave primária, as chaves estrangeiras que
  apontam para ela são mascaradas do mesmo modo.
- Nenhum valor falso é um dos valores originais copiados. Os emails
  ficam em `example.com`, `example.org` ou `example.net`; os IBANs têm os
  dígitos de controle corretos; as datas são deslocadas em até um ano, para
  frente ou para trás.
- Os valores falsos vêm de um segredo criado para aquela cópia e nunca
  salvo: refazer a cópia dá valores diferentes, e da cópia não se volta aos
  valores verdadeiros.

O que não se pode fazer:

- Gravar na conexão de origem ou em uma conexão somente
  leitura: elas não aparecem entre os destinos.
- Um arquivo local, se a policy do administrador proíbe a exportação.
- Um subconjunto além de «Linhas no total, no máximo»: a leitura para e
  diz para restringir o filtro ou o limite das filhas.

<a id="attività-salvate"></a>

### Tarefas salvas

Uma cópia ou uma exportação de várias tabelas pode ser salva e repetida.

1. Na janela da cópia ou da exportação pressione «Salvar como tarefa…» e
   dê um nome.
2. Para repeti-la escolha **Ferramentas › Tarefas salvas…**,
   selecione a tarefa e pressione «Executar».

As tarefas são salvas sem senhas. Se uma conexão delas não existe mais, o
client avisa.

Uma janela «Tarefas» aberta é atualizada quando você salva uma tarefa. Se a
selecionada mudou ou já não existe quando você pressiona «Executar» ou
«Excluir», o client avisa e não executa nem exclui nada.

- Nas tarefas compostas um passo pode usar um grupo de conexões, uma condição (`ok`, `failed`, `exists`, `${n} > 0`) e uma repetição (`values`, `files`, `rows`, `group`) com `${item}`; há passos para importar, compactar, executar um programa sem shell e enviar arquivos por e-mail ou SFTP para destinos configurados e ligados. «Simulação» lista o que faria. Se um script muda, o agendamento não pode mais escrever até ser salvo de novo. «Scripts de administração…» oferece consultas somente leitura; em «Grupos de conexões» lê-se a lista compartilhada de servidores do SQL Server. As tarefas também têm os passos “Comparar esquemas” e “Comparar dados” (gravam o script sem executá-lo), “Documentação”, “Verificação de integridade” e “Análise do código”, que gravam o relatório no arquivo escolhido.

<a id="eseguire-uno-script-da-file"></a>

### Executar um script de arquivo

1. Escolha **Ferramentas › Executar script de arquivo…** e o «Arquivo».
2. Escolha se deixa marcado «Parar no primeiro erro».
3. Pressione «Executar» e confirme: o client diz quantas instruções executará.

No final você vê quantas instruções foram executadas e quantas com erro.

<a id="backup-e-ripristino"></a>

### Backup e restauração

Backup e restauração usam as ferramentas do banco de dados, que precisam
estar instaladas no seu computador.

| Banco de dados | Backup | Restauração |
| --- | --- | --- |
| PostgreSQL | `pg_dump` | `psql` ou `pg_restore` |
| MySQL | `mysqldump` | `mysql` |
| MariaDB | `mariadb-dump` ou `mysqldump` | `mariadb` ou `mysql` |

No PostgreSQL a ferramenta de restauração é escolhida pelo conteúdo do
arquivo, não pela extensão: `pg_restore` para os formatos `custom` e `tar`
do `pg_dump`, `psql` para os arquivos SQL. As duas param no primeiro erro.

Os comandos de **Ferramentas** agem no último lugar usado: a conexão da
aba que está na frente, se você trabalha nela, ou a selecionada no navegador, se
a última coisa que você tocou foi o navegador. A linha «Conexão» da janela diz
qual.

1. Escolha **Ferramentas › Backup…**, ou «Restaurar…».
2. A linha «Programa» diz qual ferramenta será usada. Se ela não está no
   `PATH`, indique a «Pasta das ferramentas».
3. Escolha o «Arquivo».
4. Pressione «Fazer backup», ou «Restaurar» e confirme.

A saída da ferramenta aparece na janela. A senha é passada a ela no
ambiente, não nos argumentos. Uma restauração pode sobrescrever os dados
existentes. Se o arquivo do backup já existe, o client pergunta antes de
substituí-lo.

Se a conexão está aberta e a senha ainda está na memória, ela não é pedida de
novo. Caso contrário, a janela que a pede diz por quê.

Nos motores com T-SQL, **Ferramentas › Backup…** abre o backup feito pelo
servidor: completo, diferencial, do log, de um arquivo ou grupo de arquivos,
também somente cópia, em um arquivo do servidor ou em uma URL com uma
credencial já existente. É possível escolher compactação, soma de verificação,
criptografia com um certificado existente e verificação no final. A instrução
é mostrada antes e pode ser salva. Sem verificação o backup está apenas
gravado, não conferido. O backup para URL ainda não foi testado em um serviço
real.

No Oracle, «Backup…» e «Restaurar…» abrem **Data Pump e RMAN**: exportação e
importação, o DDL contido em um arquivo de dump, trabalhos para suspender,
retomar ou encerrar, scripts RMAN para salvar (executados com o seu programa
`rman`) e o histórico de backups. Arquivos e logs ficam no servidor. Um
trabalho Data Pump continua mesmo se fechar o aplicativo.

Limite: para os outros bancos de dados o client diz que não há ferramenta
nativa para esta operação.

Nos motores com T-SQL há também a restauração para um momento exato: no navegador, no menu da conexão, **Administração › Restaurar…**. Os caminhos são os vistos pelo servidor.

- **Backups**: mostra o histórico mantido pelo servidor ou lê um arquivo ou URL; verifica se pode ser lido e lista os arquivos contidos.
- **Restauração**: escolha o instante ou a transação marcada. O cliente propõe completo, diferencial e logs e, se faltar um, diz qual trecho falta e até onde se chega. Por padrão cria um banco novo com arquivos em caminhos livres. A substituição salva antes o final do log, lista as sessões, pede para digitar o nome e fica desligada em PROD. Também é possível deixar o banco esperando mais logs, ou restaurar apenas grupos de arquivos ou páginas (as páginas ainda não foram testadas em um servidor real).
- **Instantâneos**: criar, excluir e voltar a um instantâneo do banco. Voltar interrompe a cadeia de backups do log: depois é preciso um backup completo.

Cada instrução é mostrada antes e só é executada após a confirmação; em somente leitura nada é restaurado. Nos serviços gerenciados que não permitem esses comandos a janela avisa e não os oferece.

No Oracle, o script RMAN também pode ser executado com o programa `rman` instalado neste computador (**Executar com RMAN…**): primeiro confirma-se, a senha passa pela entrada padrão e não pelos argumentos, e a saída aparece na janela. Na importação, **O que vai mudar…** lê o DDL do arquivo, sem importar, e lista as tabelas que serão criadas, sobrescritas ou ignoradas. Uma pasta sem permissões, ou que não existe no servidor, é sinalizada antes de começar. Um backup do servidor é salvo com **Salvar como tarefa…** e reaberto nas tarefas salvas, onde precisa ser confirmado.

<a id="sessioni-lock-e-dashboard"></a>

### Sessões, bloqueios e painel

- **Sessões**: escolha **Ferramentas › Monitoramento › Sessões do servidor**. «Atualizar»
  lê de novo; «A cada … segundos» faz isso sozinho. Em uma sessão,
  «Cancelar consulta» ou «Encerrar sessão». Encerrar uma sessão faz com que
  ela perca as alterações não confirmadas.
- **Bloqueios**: escolha **Ferramentas › Monitoramento › Monitor de bloqueios…**.
  Você pode marcar «Atualizar a cada 5 segundos».
- **Consumo** (Oracle e SQL Server): as sessões mostram também programa, computador, memória e a CPU, as leituras e as gravações entre duas atualizações. Pode filtrar por coluna, agrupar, escolher a classificação e ver o plano em uso com «Mostrar plano». O monitor de bloqueios tem os separadores «Quem bloqueia», «Consultas caras» e, no Oracle, «Operações longas». A vista de vários nós de um cluster Oracle não foi testada num cluster real.
- **Painel**: **Ferramentas › Monitoramento › Painel do servidor…** mostra
  ao longo do tempo «Sessões ativas», «Transações por segundo» e «Leituras
  por segundo».
- **Saúde do servidor**: **Ferramentas › Monitoramento › Saúde do
  servidor…** reúne a visão das conexões, indicadores com limites, esperas,
  verificações, parâmetros e relatórios, a comparação entre dois servidores
  e o registro de erros. As leituras periódicas ficam desligadas até você
  ligá-las; os alertas só chegam com a janela aberta. Uma verificação
  impossível aparece como “não executada”, com a permissão necessária. Cada
  verificação aponta um problema por linha encontrada: espaço livre abaixo
  de 10 % (conexões acima de 80 % do máximo onde o espaço não é lido),
  proteções desligadas, administradores e senhas fracas, objetos inválidos,
  backup ausente ou com mais de 7 dias, sessões bloqueadas há mais de um
  minuto.

Limite: nem todos os bancos de dados oferecem sessões, bloqueios ou
estatísticas. Nesse caso o client avisa.

Na sessão escolhida, **Trace…** (Oracle) liga o trace por um tempo máximo, acompanha as instruções à medida que chegam (alguma pode escapar) e abre o arquivo de trace do servidor ou do computador, com totais, esperas e plano por instrução. O trace desliga no fim do prazo e ao fechar o app; se ficou ligado, na próxima conexão aparece o comando para desligá-lo. Nos motores com T-SQL, **Registrar eventos…** inicia o registro dessa sessão.

A aba **Histórico** mostra as leituras salvas de um indicador no intervalo escolhido; **Ir para** (ou um clique no gráfico) leva a sessões, arquivos, registros de eventos e índices ausentes; no log, ao escolher um erro conhecido aparece a explicação. As verificações podem ser agendadas no **Agendador** («Verificações de saúde»), também como tarefa do sistema, ou executadas pela linha de comando com `--cli run --health <conexão> [--report arquivo.html]`.

<a id="job-del-server"></a>

### Trabalhos do servidor

No Oracle e no SQL Server, **Administração → Trabalhos do servidor…** (também pela pasta de trabalhos do navegador) mostra os trabalhos que rodam no servidor. Não são as tarefas agendadas do Deer Client, que rodam no seu computador.

- A lista, filtrável, mostra último resultado, duração, próxima execução, proprietário, categoria, falhas repetidas e por que um trabalho não vai rodar. «Histórico» mostra as execuções etapa por etapa, com a mensagem do servidor e as etapas não executadas.
- É possível habilitar, desabilitar, iniciar (no SQL Server também a partir de uma etapa), parar e excluir; cria-se e edita-se por um formulário, com etapas e agendamentos. Cada comando é mostrado antes e só roda se confirmado. No modo somente leitura só se consulta.
- «Script completo» recria o trabalho; «Sobreposições» lista os trabalhos que coincidem nas próximas execuções. Operadores, alertas, registro de e-mail, cadeias e trabalhos do DBMS_JOB são consultados em **Listas do servidor…**.

«Outros objetos…» cria e altera operadores, alertas (com o operador a notificar ou o job a iniciar), contas e perfis de e-mail e, no Oracle, programas, agendas, classes, janelas e cadeias com passos e regras; um job do DBMS_JOB pode ser migrado para o Scheduler. Cada comando é mostrado antes; a senha do e-mail fica oculta e a mensagem de teste só é enviada depois da confirmação que mostra o destinatário.

<a id="utenti-ruoli-e-permessi"></a>

### Usuários, papéis e permissões

Em “Administração”, na guia **Usuários e papéis**, você cria, altera e exclui usuários e papéis. Na alteração, os papéis do mecanismo ficam em um grupo à parte; um papel que a janela não mostra nunca é alterado.

- **Permissões…** lista as permissões efetivas, com os papéis de onde vêm e a negação que as anula. Os direitos de proprietário e de superusuário não são contados.
- Ali você concede, nega (onde o mecanismo permite) e revoga, compara dois usuários e cria um como outro. A senha nunca é copiada.
- Onde o mecanismo os tem, há logons do servidor, usuários sem logon, perfis, cotas e membros de papéis.

Cada comando é mostrado antes de ser executado. Se o servidor mostrar apenas parte das permissões, a janela informa.

Nos motores com T-SQL as permissões incluem também as do servidor, e a lista de logons tem **Outros usuários e funções…**: usuários sem logon, funções de servidor e funções de aplicativo. No MySQL e MariaDB **Permissões** mostra as permissões efetivas (globais, de banco, tabela, coluna e rotina) e permite concedê-las e revogá-las. A aba de permissões de um objeto mostra também negações e permissões de coluna.

<a id="spazio"></a>

### Espaço

No Oracle e no SQL Server, «Administração → Espaço…» mostra arquivos e contêineres (tablespaces e grupos de arquivos) com tamanho, espaço usado e livre, crescimento automático e máximo. «O que o preenche» lista os maiores objetos do contêiner; no Oracle «Mapa do arquivo» mostra os últimos extents, os que impedem a redução. Outras abas mostram o log, o banco temporário, o undo e o espaço temporário.

Ao escolher um arquivo de dados aparece a previsão de quando o contêiner ficará cheio, com a margem de incerteza. Usa o histórico registrado pelo aplicativo (Análise → Crescimento): com menos de 7 dias registrados em pelo menos uma semana não há previsão.

É possível adicionar, ampliar, reduzir e remover arquivos, mudar o crescimento automático, criar tablespaces e grupos de arquivos, escolher o padrão e deixá-los somente leitura. No Oracle a aba «Reconstrução» prepara um script que move ou reconstrói tabelas, índices e LOB. Cada instrução é mostrada antes e só é executada após confirmação; em somente leitura não há ações.

No Oracle, a aba **Estatísticas do otimizador** coleta as estatísticas de uma tabela (amostra, histogramas), bloqueia-as, exporta-as para a tabela `DC_STATS`, reimporta-as ou restaura-as do histórico; cada ação é mostrada e confirmada. A lista para reconstrução inclui também partições de tabelas, índices e LOBs.

<a id="misura-e-piano-di-manutenzione"></a>

### Medição e plano de manutenção

Com um servidor que usa T-SQL, a entrada «Medição e plano de manutenção…» de uma conexão, um esquema ou uma tabela abre uma janela que não lê nada até você pedir. Na aba «Índices», «Medir» lê a fragmentação e, com a leitura por amostra ou completa (após um aviso de custo), a densidade das páginas; «Interromper» cancela. Cada índice recebe uma proposta com o motivo, segundo os limites escolhidos. Você pode reconstruir (também online, retomável, com fator de preenchimento), reorganizar, desabilitar, pausar e retomar.

As abas «Estatísticas», «Compressão» e «Verificações» listam as estatísticas com idade, amostra, modificações e histograma, estimam a compressão e verificam a integridade sem oferecer reparos. A aba «Plano» compõe os passos, com ordem, limite de tempo e objetos excluídos, e os salva como script, tarefa do aplicativo ou job do servidor. Cada alteração mostra o SQL e pede confirmação; em somente leitura restam apenas as leituras.

A medição abrange também os heaps (tabelas sem índice clusterizado, que só podem ser reconstruídas) e os índices columnstore, nos quais o percentual é o das linhas excluídas. O plano pode começar com um passo de **Backup completo**, gravado na pasta de backups do servidor.

<a id="deadlock-già-avvenuti"></a>

### Deadlocks passados

Escolha **Ferramentas › Monitoramento › Deadlocks…** para saber quem travou com quem. Com uma conexão SQL Server o cliente lê os deadlocks que o servidor ainda guarda; com **Abrir arquivo…** lê um relatório `.xdl`, mesmo sem conexão.

- Deadlocks iguais formam um só grupo, com quantas vezes e em que período se repetiram.
- **Diagrama** mostra processos, recursos e esperas, com a sessão cancelada em destaque. **Texto** conta o mesmo e propõe soluções a avaliar, nunca aplicadas.
- **Salvar arquivo…** grava o relatório do caso escolhido. Ele contém as instruções das sessões: confira antes de compartilhar.

Limite: o servidor guarda só os últimos eventos, e para lê-los é preciso a permissão de ver o estado do servidor. A leitura não altera nada.

<a id="piani-del-server"></a>

### Planos do servidor

No SQL Server a aba **Planos do servidor** (menu **Administração** da conexão) mostra os planos guardados pelo Query Store, que precisa estar ligado, com estado, última execução e medidas.

- **Forçar no servidor** e **Deixar de forçar** mostram a instrução e só a executam depois da confirmação. **Verificar** diz com qual plano a consulta rodou da última vez.
- Para cada plano forçado você pode escrever uma **Nota** com motivo, medidas e data de revisão: nessa data o Deer Client lembra você ao iniciar. As notas ficam neste computador.
- **Só planos forçados** lista todos; os que o servidor não consegue aplicar ficam em vermelho com o motivo, que aparece depois que a consulta roda de novo.
- As outras abas aplicam dicas a uma consulta sem mudar o texto dela (SQL Server 2022 ou Azure), gerenciam as guias de plano e mostram as recomendações com o script proposto. A correção automática só é ligada pelo botão dela.

Abrir a aba não modifica nada; em somente leitura só é possível consultar. Os outros motores ainda não têm esta aba. A comparação de planos no editor, «Guardar o plano para comparar», não muda nada no servidor.

**Bancos de dados e servidor.** No menu da conexão, **Administração › Bancos de
dados e servidor…** (ou **Parâmetros do servidor…**), onde o banco permite, você
cria, renomeia, exclui, coloca offline e online, passa a usuário único,
desanexa e anexa um banco de dados, altera suas propriedades e lê e altera a
configuração do servidor. Antes de executar você vê o comando, o comando inverso,
se é preciso reiniciar e as sessões que serão fechadas.

Para excluir é preciso digitar o nome do banco. Em ambientes PROD as ações
destrutivas ficam desligadas até você habilitá-las na janela. Um banco que ficou
em usuário único é avisado, com o botão «Reabrir a todos».

Um banco deixado em usuário único também é avisado na conexão, com o comando para reabri-lo. Em um cluster Oracle escolhe-se se um parâmetro vale para todas as instâncias ou para uma. O **histórico de consultas** serve para comparar antes e depois de uma mudança de compatibilidade.

No Oracle a mesma aba usa o SQL Plan Management (`DBMS_SPM`). Um plano conhecido pode ser fixado, ativado, desativado, excluído, verificado e aceito só se for melhor, sempre depois de mostrar a instrução. «Planos em memória» carrega um plano da shared pool ou aplica à consulta original o plano de uma variante, sem mudar o texto. «Exportar planos…» e «Importar planos…» levam-nos a outro banco por uma tabela intermediária; as outlines existentes podem ser consultadas.

A aba «Consultores (licença)» oferece o consultor de uma consulta, os perfis SQL e conselhos sobre índices, visões materializadas e partições. Exigem os pacotes pagos da Oracle: ela só é ativada depois que você declara, para essa conexão, ter a licença; a escolha pode ser revogada e a política `forbidLicensedDiagnostics` a proíbe. Os scripts abrem no editor e nunca rodam sozinhos.

<a id="eventi-del-server"></a>

### Eventos do servidor

**Ferramentas → Monitoramento → Eventos do servidor** (motores com T-SQL) grava no servidor o que chega de todos os aplicativos. O **Início rápido** responde a uma pergunta: consultas acima de um segundo, erros, bloqueios, instruções de uma sessão. **Nova** e **Editar** escolhem eventos, campos, filtros, destino e limites.

- Cada comando é mostrado antes e confirmado; em somente leitura ele não roda. As sessões do sistema não podem ser editadas nem excluídas.
- Uma gravação para no limite de duração ou de eventos, ou ao fechar a janela; se a conexão cair, a próxima mostra o aviso com o comando para pará-la.
- Os dados são relidos a cada 2 segundos; podem ser filtrados, agrupados e exportados em CSV. Se o servidor descartou eventos, os totais são marcados como incompletos.
- Os valores escritos nas instruções ficam ocultos até escolher **Mostrar os valores**; ainda assim ficam na memória e nos arquivos do servidor.
- **Abrir um arquivo do servidor** lê um arquivo de eventos através do servidor.

São necessárias as permissões VIEW SERVER STATE e ALTER ANY EVENT SESSION. No Azure SQL Database as sessões são por banco de dados, com as permissões VIEW DATABASE STATE e ALTER ANY DATABASE EVENT SESSION.

<a id="cifratura-chiavi-e-certificati"></a>

### Criptografia, chaves e certificados

No SQL Server, **Administração › Criptografia, chaves e certificados…** mostra quais bancos estão criptografados, com qual certificado, e lista as chaves e certificados do banco da conexão e de `master`.

- Cada certificado vencido ou que vence em até 90 dias tem seu aviso, assim como o que não tem cópia registrada. Se o servidor não diz se existe uma cópia, a janela escreve «não se sabe».
- **Nova chave…** cria a chave mestra, certificados e chaves assimétricas e simétricas; **Fazer backup…** copia a chave mestra ou um certificado para arquivos do servidor. O SQL é mostrado antes, com as senhas ocultas, e só é executado após a confirmação.
- **Ler as colunas protegidas…** reabre a conexão com um arquivo de chaves PKCS12 (Always Encrypted): desligado no início, as abas e as grades mostram “COLUNAS ABERTAS”, toda saída dos valores (copiar, exportar, transferir, comparar) pede confirmação, as tarefas agendadas e os assistentes a recusam e os valores das variáveis vão como parâmetros. Assim se criam chaves de coluna e se criptografam colunas existentes numa transação verificada.
- **Criptografar um banco…** só ativa o TDE depois de reabrir a cópia do certificado num servidor de teste.

Limite: enclaves seguros não estão disponíveis.

<a id="istanza-repliche-redo-e-archivio"></a>

### Instância: réplicas, redo e arquivamento

No Oracle e no SQL Server o menu da conexão tem «Administração → Instância (réplicas, redo, arquivamento)…». As visões são relidas com «Atualizar».

- Réplicas: grupos de disponibilidade, bancos e listeners do SQL Server; papel e atrasos de um standby Oracle, com os destinos de arquivamento.
- Redo do Oracle: grupos, membros e uma grade das trocas de log dos últimos 30 dias por dia e hora do servidor.
- Modo de arquivamento, arquivos de controle e área de recuperação, com aviso quando está quase cheia ou vai encher em 24 horas.
- Bancos plugáveis: abrir, fechar, criar, clonar e excluir; para excluir digita-se o nome.
- Passagem no SQL Server: só conectado a uma secundária sincronizada. Não existe a forçada.

As ações ficam desligadas até marcar «Ativar as ações administrativas» na conexão; continuam desligadas em somente leitura e se a política as proibir. Cada uma mostra o comando e pede confirmação. As conexões Oracle têm também o «Papel administrativo» (SYSDBA ou SYSOPER), sempre visível ao lado do ambiente. Não há partida e parada da instância nem troca do banco plugável em uso. As visões e ações de standby e grupos de disponibilidade não foram testadas em servidores replicados.

Com as ações ativas, **Parar instância…** e **Iniciar instância…** (Oracle, papel SYSDBA ou SYSOPER) mostram os passos e pedem a senha e o nome da conexão; a parada lista as sessões interrompidas e fecha a conexão sem reconectar. «Usar em um editor» prepara a troca de banco plugável, e as visões podem atualizar a cada 10 segundos.

<a id="offuscare-il-codice-di-oracle"></a>

### Ofuscar o código do Oracle
«Administração → Ofuscar o código…» usa o pacote do servidor para tornar ilegíveis procedimentos, funções e corpos de tipos e pacotes; as especificações só se você escolher. Ofuscar não é criptografar.

Primeiro o código de cada objeto é salvo em uma pasta nova e relido; só o que coincide passa para a prévia e a confirmação, e a saída informa o resultado de cada objeto. «Ofuscar para arquivo…» grava os arquivos .plb ofuscados sem alterar o banco.

<a id="risorse-del-server-e-carichi"></a>

### Recursos do servidor e cargas

No Oracle e no SQL Server «Administração → Recursos e cargas…» mostra planos ou pools, grupos, limites, sessões atribuídas, consumo e, no Oracle, janelas de horário e serviços.

Toda alteração passa por pré-visualização e confirmação; o comando inverso pode ser aberto no editor antes de alterar.

Também se alteram vários limites ou usuários de uma vez, testa-se onde um usuário cairia sem ativar nada e, no SQL Server, cria-se e ativa-se a função de classificação (apenas se devolver um grupo existente).

<a id="gruppi-di-dischi-asm"></a>

### Grupos de discos ASM

No Oracle «Administração → Grupos de discos ASM…» mostra grupos, espaço utilizável com a redundância, discos com erros, arquivos, aliases e rebalanceamento. O suporte ainda não foi testado em um ASM real.

Adicionar e remover discos, mudar a potência e criar grupos passam por pré-visualização e confirmação; a remoção é bloqueada se não houver espaço.

Há também uma aba de grupos de falha, montar, desmontar, atributos, excluir um grupo vazio e a redundância do grupo novo. Para a instância ASM escolha o papel SYSASM na conexão; sem ASM a entrada do menu fica desativada.

<a id="sistema-del-server-via-ssh"></a>

### Sistema do servidor via SSH

«Administração → Sistema do servidor…» usa o túnel SSH da conexão para ler, em um servidor Linux, CPU, memória, discos, rede, processos, registros do sistema e crontab. Os comandos são fixos, somente de leitura e exibidos; a busca filtra as linhas lidas.

A função é ativada na conexão («Ler o sistema do servidor via SSH») e a política `forbidSystemAccess` a proíbe. É possível acompanhar os registros ao vivo, pesquisar um registro inteiro, ler alguns arquivos de configuração, ver a evolução de CPU, memória, discos e rede, passar de um processo à sua sessão e editar o crontab: antes de salvar você vê as diferenças, a cópia anterior fica neste computador e um crontab alterado por outros não é sobrescrito.

<a id="oracle-apex-e-ords"></a>

### Oracle APEX e ORDS

No Oracle «Administração → APEX e serviços REST…» mostra workspaces, aplicações, páginas, esquemas, módulos, manipuladores e funções REST do esquema conectado.

A busca no código e a exportação abrem a consulta no editor; as alterações nos serviços passam por pré-visualização e confirmação.

O navegador mostra pastas de espaços de trabalho, aplicações e páginas APEX quando o APEX existe. A exportação e o script de um módulo também são salvos em arquivos; «Testar o endereço…» chama um manipulador REST com método, parâmetros e corpo, pede confirmação para o que altera dados, fica bloqueado para esses métodos em somente leitura e pela política `forbidRestCalls`, e guarda as credenciais apenas no chaveiro.

<a id="aggiornamento-di-versione-di-oracle"></a>

### Atualização de versão do Oracle

No Oracle «Administração → Atualização de versão…» há uma aba para cada destino previsto (19, 21, 23): objetos inválidos, funções removidas ou obsoletas no código do esquema, parâmetros e tipos superados, com a substituição e a fonte.

BLOCK indica o que quebra, CHANGE o que muda, NOT_CHECKED o que não pôde ser verificado, como código ofuscado e SQL dinâmico. A análise apenas lê e não atualiza o servidor.

Existe também para SQL Server, para 2019, 2022, 2025 e Azure SQL Database. As regras que não se conseguem ler aparecem como não verificadas; o relatório é salvo, comparado com um anterior e o objeto abre na linha. Pela linha de comando: `deer-client upgrade-check --connection nome --target versão --report arquivo.tsv --previous antigo.tsv` (código de saída 1 se houver bloqueios).

<a id="java-librerie-e-altri-oggetti-di-oracle"></a>

### Java, bibliotecas e outros objetos do Oracle
A árvore tem pastas de bibliotecas, operadores, indextypes, clusters, dimensões, contextos de aplicação e objetos Java, com DDL, dependências, permissões e exclusão após confirmação; «Administração → Java e outros objetos…» os lista juntos, com compilar e resolver.

- Um fonte Java abre e é editado na sua página: os erros de compilação levam à linha.
- «Carregar Java…» aceita arquivos .java, .class e .jar de até 4 MB: antes lista o que será criado ou substituído. Para os binários usa a tabela auxiliar CREATE$JAVA$LOB$TABLE.

<a id="file-di-rete-di-oracle"></a>

### Arquivos de rede do Oracle
«Administração → Arquivos de rede…» abre e salva tnsnames.ora, sqlnet.ora e listener.ora: verifica os parênteses, mantém os comentários, mostra as linhas alteradas e cria a cópia .bak.

- Cada entrada é alterada sozinha, também com os campos HOST, PORT e SERVICE_NAME; os arquivos incluídos com IFILE abrem pela lista.
- O teste de um alias, sem credenciais, distingue nome não definido, rede inalcançável, listener ausente e serviço desconhecido.
- Estado, início e parada do listener usam o lsnrctl instalado, aqui ou em outro computador por ssh com chave, após confirmação.
- Na janela de conexão «Do LDAP…» e «Do wallet…» preenchem a URL. Se o pacote tem `ewallet.p12`, a senha é pedida ali e vai para o cofre de credenciais, separada da senha do banco. O wallet SSO (`cwallet.sso`) não é aberto: exige a biblioteca oraclepki.

<a id="edizioni-di-oracle"></a>

### Edições do Oracle
«Administração → Edições…» mostra a árvore das edições, a atual, os objetos próprios ou herdados e as diferenças em relação à superior. A edição da aba aparece na barra do editor.

- A edição é escolhida por conexão (campo «Edição») ou por aba com o script ALTER SESSION; permanece após uma reconexão.
- Compilar um objeto herdado pede confirmação: nasce uma cópia na edição atual.
- O script de comparação mostra as linhas de código diferentes entre duas edições quaisquer.
- Antes de excluir uma edição são listados os objetos que se perdem. Habilitar um usuário não pode ser desfeito.

<a id="riorganizzazione-in-linea-delle-tabelle-di-oracle"></a>

### Reorganização online de tabelas Oracle
«Administração → Reorganização online…» usa DBMS_REDEFINITION: para a tabela escolhida, também de outro esquema, verifica requisitos, permissões e espaço antes de criar qualquer objeto, cria a tabela provisória (tablespace, colunas, partições, compressão) e copia dados, comentários e objetos dependentes.

- A aba dos trabalhos mostra o andamento da cópia, os tamanhos, as alterações aguardando sincronização e a duração da última: são a estimativa do bloqueio final.
- Trabalhos pela metade são avisados na conexão: são sincronizados, concluídos ou cancelados.
- Com erros nos objetos copiados, concluir exige uma confirmação à parte.

<a id="oggetti-collezioni-e-cursori-di-oracle-nei-risultati"></a>

### Objetos, coleções e cursores do Oracle nos resultados
Um objeto, uma coleção ou uma coluna CURSOR(...) aparece na célula como resumo (tipo, número de elementos, primeiros valores); ao abrir o valor ele é explorado em árvore e copiado.

- São lidas até 100 linhas ou elementos e 8 níveis; o que é cortado é indicado por «@tagliato». Os valores compostos não são alterados.
- As coleções abrem como grade; «Achatar a coluna composta…» põe os atributos em colunas, para copiar ou salvar em CSV. Vale também para arrays e estruturas de outros motores.
- Na exportação JSON a estrutura é mantida.

<a id="ripristino-di-oracle-a-un-istante"></a>

### Restaurar o Oracle para um instante
No Oracle, «Administração → Restauração a um instante…» reúne pontos de restauração, a janela do Flashback Database, a cobertura de backups e redo, tablespaces, bancos plugáveis e arquivos.

- Pontos de restauração normais e garantidos são criados e excluídos após uma prévia.
- A linha do tempo desenha backups, redo, pontos e a janela do Flashback, com a lista abaixo.
- Um instante ou SCN fora da cobertura não gera o script.
- Os scripts RMAN (instante, SCN, ponto, duplicata, tablespace, banco plugável, arquivo) abrem no editor. Com as ações administrativas ativas também são executados com o RMAN instalado no computador (para a duplicata o alias auxiliar precisa estar no wallet).
- Antes de executar, os objetos alterados depois do ponto são listados e repetidos na confirmação.

<a id="replica-code-e-altri-oggetti-del-server"></a>

### Replicação, filas e outros objetos do servidor

No SQL Server e no Oracle o menu «Administração» também tem as áreas de ferramentas do servidor: visões em abas, relidas com «Atualizar», e ações que mostram o comando e pedem confirmação, com as mesmas regras da instância. Os botões que preparam uma leitura ou um script abrem o texto no editor SQL sem executá-lo.

**Replicação** (SQL Server): distribuidor (que pode ser configurado e removido), publicações e artigos, assinaturas com comandos pendentes, erros dos agentes e latência dos tokens de teste. Criam-se publicações transacionais, de mesclagem e ponto a ponto, filtram-se linhas e colunas, escolhem-se outras contas de agente (a senha é mascarada e não é salva), reinicializa-se e remove-se. «Script completo» monta o script por servidor, sem senhas.

**Grupos de disponibilidade** (SQL Server): requisitos por banco, adicionar e remover bancos, réplicas e listeners, sincronização, preferência de backup e roteamento de leituras. «Criar o grupo em vários servidores» usa uma conexão para o primário e outra para o secundário: verifica os requisitos nos dois e executa os passos em ordem. Após um erro, continua do passo que falhou; fornece o script por servidor e os comandos para voltar atrás.

**Envio de logs** (SQL Server): último backup, cópia e restauração com o atraso e aviso acima do limite, erros, cópia do final do log, troca para o secundário e remoção. «Configuração guiada» prepara primário e secundário de uma vez, com um servidor monitor opcional, depois de verificar pastas, modelo de recuperação e serviço de jobs. «Quais logs faltam» lista-os por nome.

**Alterações de dados** (SQL Server): estado da captura (CDC) e do rastreamento por banco e tabela, ativação e desativação, jobs com o atraso, erros e avisos para tabelas cuja estrutura mudou. As alterações de um intervalo abrem como consulta no editor, de onde são exportadas: a captura dá os valores antes e depois, o rastreamento só chaves e operação. As colunas mascaradas no servidor continuam mascaradas. Um início já limpo gera um erro e não uma lista parcial.

**Filas de mensagens**: no Oracle filas, assinantes, propagação e privilégios; no SQL Server filas, serviços, tipos, contratos, rotas, prioridades, permissões e mensagens paradas na transmissão com o motivo. Criam-se, iniciam-se, param-se e eliminam-se filas, leem-se mensagens sem removê-las, alteram-se permissões, ativação, prioridades e propagação, e obtêm-se os scripts. Antes de esvaziar ou eliminar, mostra-se o que será afetado.

**Objetos do servidor**: no SQL Server gatilhos de servidor e de logon, endpoints, credenciais, proxies de jobs, dispositivos de backup e serviços; no Oracle gatilhos de banco e de logon. Também têm pastas no navegador. Criam-se, alteram-se, habilitam-se, desabilitam-se e eliminam-se com confirmação, com scripts sem segredos. Após criar ou habilitar um gatilho de logon, testa-se uma conexão nova: se falhar, é possível desativá-lo pela conexão ainda aberta. Parar e reiniciar serviços mostra antes as sessões.

**Memória**: componentes que a consomem, objetos em memória, concessões em uso e em espera e, no Oracle, as visões de orientação de SGA, PGA, buffer cache e shared pool. Alterar um parâmetro mostra também o comando para voltar e se é preciso reiniciar.
Acima das visões de orientação, uma curva mostra a estimativa do servidor com o ponto atual (se a coleta estiver desligada, isso é informado). Dos objetos na memória, planos e shared pool abre-se o objeto ou a consulta no editor.

**Tabelas em memória**: consumo, índices hash com comprimento das cadeias, módulos nativos, candidatas pelo uso observado e obstáculos à conversão; no Oracle a área colunar, opção paga, com prioridade e estado de carga.
O script de uma tabela na memória inclui índices hash, número de buckets e durabilidade; a partir dos candidatos abre-se um script de conversão que copia para uma tabela nova, compara as linhas e deixa a troca de nomes comentada. Os tipos de tabela também podem ser gerados; no Oracle escolhem-se compressão e partições específicas.

**Tabelas à prova de adulteração**: ledger no SQL Server (criação, história com usuário, digest e verificação) e tabelas imutáveis ou blockchain no Oracle. Os limites irreversíveis são listados antes de criar; uma verificação não executada nunca aparece como bem-sucedida.
No navegador essas tabelas são marcadas (ledger, immutable, blockchain) e o script de uma tabela ledger inclui suas regras. A geração do digest e a verificação têm uma janela em etapas, na qual se salva o resultado com data, servidor, digest e desfecho.

**FileTable**: no SQL Server requisitos ausentes, ativação no banco, criação, lista de pastas e arquivos com tamanho e datas, renomear, excluir e arquivos em uso.
«Procurar arquivos» lista pastas e arquivos com tamanho e datas e os envia, baixa e exclui em fluxo, com cancelamento: o arquivo baixado chega à pasta escolhida só se completo, e substituições e exclusões são confirmadas. Num servidor Linux ou com FILESTREAM desligado a janela explica o motivo.

**Código externo**: no SQL Server assemblies com permissões, confiança e uso, funções vinculadas, linguagens externas, bibliotecas instaladas e teste mínimo. O app não reduz a segurança do servidor.
Um assembly é registrado, atualizado e exportado a partir de arquivo: antes se vê se está assinado e, se o servidor o recusaria, por quê e como corrigir (o script que o declara confiável abre no editor, sem executar). Criam-se funções e procedimentos vinculados e as bibliotecas são listadas com a versão.

**Políticas de gerenciamento**: no SQL Server políticas, condições, destinos e histórico de avaliações com violações; ativar, desativar e excluir com confirmação.
As políticas são criadas (sobre uma propriedade de banco), renomeadas, alteradas e exportadas como script para outro servidor. A avaliação sob demanda roda em vários servidores, com resultados separados, valor esperado e encontrado; só lê, e as correções são confirmadas uma a uma. Facetas, destinos ou filtros não suportados aparecem como «não avaliados». Também são criadas sobre tabelas, views, procedures, logins e a área de superfície do servidor, com um filtro pelo nome dos destinos; avaliação e exportação consideram filtros e categoria, e «Mostrar as correções…» lista todas antes de aplicá-las uma a uma.

**Regras de linhas**: políticas de segurança no SQL Server e PostgreSQL, com teste por usuário em transação desfeita; no Oracle regras, ocultação de colunas (paga) e auditoria detalhada.
As regras podem ser alteradas, a leitura concedida ou revogada, e «Script inverso» reescreve a situação inicial. No Oracle há grupos de regras, contextos de aplicação, ligar e desligar ocultação e auditoria, edição e opções do servidor; o teste por usuário é um script com conexão delegada, sem a senha dele. Antes de criar ou alterar uma regra, o app conta somente em leitura, com limite de tempo, as linhas que o predicado deixa: se forem zero em uma tabela com linhas, a confirmação avisa que a regra pode bloquear todos.

<a id="controlli-di-qualità-dei-dati"></a>

### Verificações de qualidade dos dados

As regras dizem o que precisa ser verdade nos dados; o client as verifica
quando você pede ou em horários fixos e avisa quando uma deixa de valer.

1. Escolha **Ferramentas › Qualidade dos dados…**.
2. «Novo conjunto…»: dê um nome e escolha a conexão a verificar.
3. «Adicionar…» para cada regra. Escolha a «Verificação» e preencha os
   campos que ficam ativos:

   | Verificação | O que precisa ser verdade |
   | --- | --- |
   | Não nulo | a coluna não tem valores nulos |
   | Único | a coluna não tem valores repetidos (os nulos não contam) |
   | Intervalo | os números ficam entre «Mínimo» e «Máximo», extremos incluídos; basta um deles |
   | Expressão regular | todo valor não nulo corresponde por inteiro à expressão (sintaxe do Java) |
   | Chave estrangeira | todo valor não nulo existe na coluna referenciada: nenhuma chave órfã |
   | Atualidade | o valor mais recente da coluna de data tem no máximo N horas |
   | Consulta personalizada | uma consulta escrita por você que deve retornar zero linhas |

4. «Executar agora» verifica imediatamente. A coluna «Último resultado» diz,
   regra por regra, «Em ordem», «Violada» com o número de violações, ou «Erro».
5. «Agendar…» escolhe quando executá-las de novo: todo dia, em certos dias,
   a cada N minutos ou com uma expressão cron. O agendamento aparece também
   em **Ferramentas › Agendador…**, onde «Job do sistema…»
   o registra no sistema para que rode com o aplicativo fechado.

Quando uma regra é violada ou não pode ser verificada chega uma notificação
embaixo à direita, que fica na central de notificações (o sino). A aba
«Histórico» guarda as últimas 300 verificações com o resultado de cada regra.

**Somente leitura.** As regras nunca gravam: uma consulta personalizada que
não é uma única leitura (`UPDATE`, `DELETE`, duas instruções, `SELECT …
INTO`, `FOR UPDATE`) não é salva nem executada. As verificações usam uma
conexão separada da do editor e não tocam nas suas transações.
Para o histórico e as notificações vão as contagens, nunca os valores lidos.

**Compartilhar as regras.** Cada conjunto é um arquivo `<nome>.quality.json`,
pensado para o Git: uma regra alterada é um diff de poucas linhas. Na parte de
baixo da janela, «Pasta…» escolhe onde ficam os arquivos, por exemplo uma
pasta do repositório do projeto. Se `deer-client.project.json` contém
`"quality": "<cartella>"`, ao abrir o projeto o client pergunta se deve usá-la.
«Importar…» e «Exportar…» copiam um conjunto de ou para um arquivo. As regras
indicam a conexão pelo id: com as conexões do arquivo de projeto
o id é o mesmo para todos.

Pela linha de comando: `deer-client --cli run --quality <insieme>` sai com
0 se todas as regras estão em ordem e com 1 caso contrário (veja [CLI.md](CLI.md)).

Limites: uma regra com expressão regular verifica no máximo 100 000 valores
diferentes e informa isso no resultado; a atualidade exige uma coluna que o
driver devolve como data ISO, data e hora ou segundos desde 1970, e sem fuso
usa o do computador; renomear um conjunto exige agendá-lo de novo. As
razões estão no [ADR 0017](adr/0017-regole-di-qualita-dei-dati.md).

<a id="lineage-delle-colonne"></a>

### Linhagem das colunas

«De onde vem este número?» e «o que quebra se eu alterar esta coluna?»: no
navegador, clique com o botão direito em uma coluna, **Análise › Linhagem
da coluna** (em uma tabela ou uma visão, **Linhagem das colunas**).

- No centro fica a coluna escolhida. À esquerda, as colunas de onde ela
  tira o valor, passando por todas as visões intermediárias, até as
  tabelas; à direita, as colunas que tiram o valor dela e os procedimentos,
  os triggers e os scripts que a leem.
- Uma linha tracejada é uma condição (`WHERE`, `JOIN`, `GROUP BY`): essa
  coluna decide quais linhas existem, não o valor. «Mostrar também as
  condições» as oculta.
- Um clique em uma coluna a coloca no centro; um clique duplo abre a visão
  ou o procedimento em que o passo está escrito. O campo «Procurar uma
  coluna» reduz a lista.

A mesma linhagem abre a partir da **análise de impacto** de uma coluna
(botão «Linhagem da coluna…»), que agora também lista as colunas derivadas
várias visões adiante, e do **designer de tabelas** (botão «Linhagem» na
coluna escolhida).

O cliente lê o código-fonte das visões, dos procedimentos, das funções, dos
triggers e dos pacotes do esquema e os arquivos `.sql` da pasta de scripts.
Limites: o SQL dinâmico (`EXECUTE`) não é lido; nos procedimentos são
seguidas as variáveis preenchidas com `SELECT … INTO`, com uma atribuição
ou com um cursor, não os registros nem as coleções; PostgreSQL, Oracle e
SQLite têm a sua própria gramática, os outros bancos de dados são lidos com
a mais próxima. Se um texto tiver erros de sintaxe, a janela avisa: ali a
linhagem pode estar incompleta.

<a id="mappa-delle-chiamate"></a>

### Mapa de chamadas

No navegador, **Análise › Mapa de chamadas** em um procedimento, função, gatilho, pacote, tabela ou visão abre uma árvore do que o objeto usa ou de quem o usa; o mesmo mapa se abre pela aba **Dependências**, onde um clique duplo (ou Enter) abre o objeto escolhido.

- Os ramos são lidos um nível por vez, quando abertos; “Cancelar leitura” abandona a que está em andamento.
- Um objeto já presente acima de si é marcado como ciclo. Clique duplo ou Enter abre o objeto, Delete oculta o ramo, “Exportar…” salva os ramos abertos em um arquivo de texto.
- “SQL dinâmico” avisa que a rotina executa instruções montadas como texto: suas dependências podem estar incompletas.
- As dependências entre rotinas existem no Oracle, SQL Server e PostgreSQL (somente corpos SQL padrão, a partir da 14); os outros bancos avisam.
- Antes de salvar uma assinatura alterada ou de renomear um procedimento ou função, a confirmação lista quem a usa.

<a id="costruttore-di-query"></a>

### Construtor de consultas

Escolha **Ferramentas › Construtor de consultas**: abre-se
uma aba na conexão selecionada.

1. Arraste uma tabela da lista «Tabelas e visões» (ou do navegador) para o
   desenho, ou dê um clique duplo no nome dela. «Filtrar as tabelas»
   restringe a lista.
2. As tabelas unidas por uma chave estrangeira se ligam sozinhas. Para
   outro join arraste uma coluna sobre uma coluna de outra tabela; um
   clique com o botão direito na linha muda o tipo do join ou o remove.
3. Marque as colunas a ler. Nenhuma coluna marcada quer dizer todas
   (`*`).
4. Abaixo, nas abas «Colunas», «Condições» e «Ordenação e limite»,
   escolha agregações e rótulos, as condições do `WHERE`,
   a ordenação, `DISTINCT` e o limite.

O SQL é escrito enquanto você desenha, com as aspas e o limite do
banco de dados. «Abrir no editor SQL» o leva para um editor: o construtor
não executa nada. «A partir de SQL…» faz o contrário: você cola um `SELECT`
e, se o construtor sabe desenhá-lo, ele volta para o desenho; caso contrário
fica somente leitura e a janela diz por quê (por exemplo `CROSS JOIN`,
`USING` ou uma subconsulta no `FROM`).

Enquanto você não digitar o valor, uma condição em uma coluna que não é de texto não entra no SQL.

**Condições e alterações.** Cada condição se liga à anterior com `AND` ou `OR`, os parênteses abrem e fecham nos lados e com uma função (`SUM`, `COUNT`…) ela vai para o `HAVING`. Uma subconsulta é escrita como expressão. «Criar visão…» leva para o editor um `CREATE VIEW` com a consulta desenhada. «Preparar alteração…», com uma única tabela, escreve `INSERT`, `UPDATE` ou `DELETE`, mostra quantas linhas afeta agora e o abre no editor, onde valem as confirmações habituais.

- O construtor desenha também `EXISTS`, `NOT EXISTS`, `NOT IN` e consultas unidas com `UNION` (escolhe-se a parte); o botão direito numa visão da lista a abre no desenho. Numa tabela, «Grades vinculadas» mostra em vários níveis as linhas ligadas à linha escolhida, com disposição salvável e exportação para JSON ou XML. As linhas se modificam, acrescentam e excluem onde a tabela tem chave: “Salvar alterações…” mostra as instruções e salva todos os níveis em uma única transação. Uma condição ou um grupo se nega com `NOT`, e “Desenhar subconsulta…” abre a subconsulta num construtor próprio.

<a id="confrontare-i-dati-di-due-tabelle"></a>

### Comparar os dados de duas tabelas

Escolha **Ferramentas › Comparação de dados…**.

1. Em «Esquerda (a referência)» e em «Direita (a alinhar)» escolha a
   conexão e uma tabela, ou então escreva uma consulta. Os dois lados
   podem estar em conexões diferentes.
2. «Colunas de chave» vem da chave primária da tabela da esquerda;
   você pode alterá-las, separadas por vírgulas. Uma tabela sem chave
   primária as pede.
3. Pressione «Comparar». Os dois lados são lidos em blocos, ordenados pela
   chave; «Parar» interrompe.

São comparadas as colunas que os dois lados têm em comum, com o mesmo nome
sem diferenciar maiúsculas. Se um lado tem outras, ao lado do resultado se lê
quantas e quais não foram comparadas, em cada lado; se só a chave é comum, é
comparada apenas a presença das linhas. O mesmo aviso está no script de
sincronização e no relatório HTML.

No final a janela diz quantas linhas estão só à esquerda, só à
direita, diferentes e iguais, e a grade mostra as diferenças com as células
alteradas em destaque. «Script de sincronização…» prepara o SQL que deixa a
direita igual à esquerda e o mostra antes de executá-lo: ele só é executado
se você confirma. «Relatório HTML…» salva a comparação em um arquivo.

As colunas calculadas pelo banco são comparadas, mas o script não as escreve
e as lista no início. Se uma linha difere só nelas, nenhum script pode
deixá-la igual, e a janela diz isso antes de mostrá-lo.

- Entre duas conexões do mesmo motor PostgreSQL, MySQL, Oracle ou SQL Server a comparação usa primeiro impressões calculadas pelo servidor. A retomada vale também depois de fechar a janela. Nos dados de teste ligados «Geradores…» escolhe os geradores coluna por coluna, salvos no projeto. No PostgreSQL, MySQL, Oracle e SQL Server (com o isolamento por instantâneo permitido) as tabelas de cada lado são lidas no mesmo instante e o resumo informa; Oracle e SQL Server também calculam as impressões no servidor, a partir dos bytes dos valores.

<a id="dati-di-prima-e-cestino"></a>

### Dados anteriores e lixeira

No menu de uma tabela, **Recuperação: como era às…** lê os dados de um
momento passado. Vale para Oracle e para as tabelas do SQL Server com
versionamento do sistema. A leitura não modifica nada e funciona também em
somente leitura.

- Escolha data e hora e pressione “Mostrar como era”. A janela informa o
  fuso usado, a hora correspondente no servidor e até onde se pode voltar.
  No Oracle também se pode digitar um SCN.
- “Comparar com agora” lista as linhas excluídas, incluídas e alteradas.
  “Script das linhas escolhidas” abre no editor o SQL que as devolve como
  eram, sem executá-lo.
- “Histórico da linha” mostra as versões da linha selecionada, com o
  momento e, no Oracle, a operação.
- No SQL Server ativa-se, muda-se e desativa-se o versionamento, com os
  meses de retenção. Ao desativar, as leituras por instante param e fica um
  período sem histórico.
- No Oracle “Voltar a tabela…” verifica a edição e o movimento de linhas e
  lista os gatilhos e as chaves estrangeiras envolvidos.

No Oracle o menu de um esquema tem **Lixeira…**: nome original, data e
espaço das tabelas excluídas, restauração também com um nome novo, exclusão
definitiva de uma ou de todas. As chaves estrangeiras não são recuperadas.
Cada comando é mostrado antes e pede confirmação.

No Oracle, **Pesquisar nos redo…** encontra as alterações de uma tabela num período, também de um só usuário, e abre no editor o SQL inverso sem executá-lo. São necessários o privilégio `LOGMINING` e os logs do período ainda presentes; sem dados suplementares o SQL pode ficar incompleto, e o app informa isso sem ativá-los. Nos motores com T-SQL as tabelas de histórico são indicadas no navegador.

<a id="più-insiemi-di-righe-e-prove-collegate"></a>

### Esquemas inteiros e amostras relacionadas

**Ferramentas > Comparar várias tabelas** compara um grupo de tabelas de duas conexões. **Carregar tabelas** associa-as pelo nome; a associação pode ser corrigida e cada tabela tem chave, filtro, colunas excluídas e tolerâncias. As linhas são contadas e depois os valores lidos na ordem da chave. O resultado geral só é «igual» se todas as tabelas forem comparadas e iguais. **Retomar** continua uma comparação cancelada sem reler as tabelas concluídas, enquanto a janela estiver aberta. O script abrange as tabelas marcadas, segue a ordem das chaves estrangeiras e só é executado após confirmação.

Datas e horas são comparadas no formato ISO, números pelo valor e textos exatamente: um texto vazio e NULL são diferentes, exceto nos motores que os tratam como iguais.

**Ferramentas > Dados de teste para tabelas relacionadas** preenche várias tabelas, primeiro as pai. Para cada tabela indica-se o número de linhas, ou quantas por linha pai (no total: a distribuição é aleatória). Veja o script e confirme a inserção. O projeto pode ser salvo e reaberto: com a mesma semente e as mesmas tabelas de partida saem as mesmas linhas. Numa conexão de produção nada é gerado.

<a id="eseguire-una-query-su-più-connessioni"></a>
### Executar uma consulta em várias conexões

**Editor SQL › Executar › Executar em várias conexões…**, também pelo botão direito no editor, lança a mesma consulta
em várias instâncias, por exemplo DEV, TEST e PROD, e compara os resultados. Vale
para a consulta sob o cursor, ou para a selecionada.

1. Marque as conexões, pelo menos duas (no máximo cem). A lista tem as do mesmo motor do editor.
2. Escolha a «Referência» com que as outras são comparadas: no início é a conexão
   do editor.
3. Pressione «Executar em todas». Cada conexão segue por conta própria: uma lenta
   ou com erro não para as outras. «Parar todas» e «Parar esta» interrompem.

Para cada conexão o resumo mostra resultado, tempo, linhas e comparação; as
linhas lidas ficam em uma aba com o seu nome. A comparação não olha a ordem das
linhas, e indica à parte as colunas que só uma conexão tem. Para ver quais linhas
mudam, escolha uma conexão e pressione «Diferenças…»: abre-se a comparação de
dados, que pede as colunas-chave.

É bom saber:
- só se executam leituras: o que altera dados, ou que o cliente não reconhece
  como leitura, não é enviado a nenhuma conexão;
- onde o motor permite, como no PostgreSQL, a conexão fica somente leitura
  enquanto a consulta roda: uma função que escreve dá um erro. Nos outros, uma
  função chamada pela consulta ainda pode deixar efeitos;
- leem-se no máximo as «Linhas por conexão» (10.000 no início). Se houver mais, o
  resumo diz que a comparação vale para a parte lida;
- os tempos incluem a rede, mas não a abertura da conexão: não são um benchmark;
- a consulta usa uma conexão à parte: não toca na transação aberta em um editor,
  nem vê as suas alterações não confirmadas;
- os parâmetros são pedidos uma vez e valem para todas; o esquema escolhido no
  editor é usado em todas.

**Grupos e grade unificada.** Em **Ferramentas › Grupos de conexões…** dê a um grupo nome, cor, conexões e ordem. Na janela de consulta em várias conexões o menu «Grupo» marca todas, mesmo de mecanismos diferentes. Quando todas terminam, a aba «Grade unificada» traz as linhas de todos os servidores com a coluna «Servidor», para filtrar e exportar; os que não responderam e as colunas ausentes aparecem na coluna «Anomalia», também na exportação. No máximo 500.000 linhas são mantidas no total. Uma conexão PROD é confirmada à parte.

**Script em um grupo.** **Ferramentas › Script em um grupo…** executa um script, inclusive com alterações, em várias conexões ou esquemas, em série ou com um máximo em paralelo. Em caso de erro ele para, continua ou pergunta; com «Testar primeiro em uma», se a primeira falhar as outras não começam, a menos que a regra seja «Perguntar». Antes de começar mostra o plano e pede confirmação, à parte para PROD; somente leitura e política valem para cada conexão. Cada banco tem seu resultado e registro, e «Tentar de novo os que falharam» repete apenas os que falharam ou não foram executados.

<a id="dashboard-personali"></a>

### Painéis personalizados

Escolha **Ferramentas › Monitoramento › Painéis personalizados…**, ou no
navegador, botão direito sobre uma conexão, **Análise › Painéis
personalizados**. Um painel é uma grade de blocos; cada bloco tem a sua
consulta somente leitura e a mostra como número, indicador, barras, linha no
tempo, pizza ou tabela.

- «Novo…» cria um painel; «Modelos» prepara um com as estatísticas
  do servidor ou das tabelas.
- Ligue «Editar» para mudar o layout: «Adicionar bloco…»,
  arraste o título de um bloco para movê-lo e o canto inferior
  direito para redimensioná-lo. Pelo teclado: Alt+setas move,
  Shift+setas redimensiona, Enter edita, Delete remove.
- Um bloco aceita uma única `SELECT`: nada de gravações, nada de
  `SELECT … INTO`, nada de `FOR UPDATE`. O client verifica isso antes de
  salvá-lo. Cada bloco se atualiza no seu intervalo, ou com «Atualizar».
- «Salvar» guarda o painel na pasta de configuração;
  «Exportar…» e «Importar…» o passam como arquivo JSON.

<a id="mappa-percorsi-impatto-e-crescita"></a>

### Mapa, caminhos, impacto e crescimento

No navegador, botão direito sobre uma conexão, um esquema ou uma tabela,
menu **Análise**:

- **Mapa do banco de dados**: um retângulo por tabela, do tamanho das suas
  linhas, colorido conforme quantas chaves estrangeiras a tocam. Um clique
  abre a tabela.
- **Como ligo A a B?**: os caminhos mais curtos entre duas tabelas através
  das chaves estrangeiras, reais e virtuais, e o `SELECT` com os `JOIN` do
  caminho escolhido, para abrir em um editor. Aberta a partir de uma conexão
  MySQL ou MariaDB, a janela vê todos os seus bancos de dados: as tabelas
  trazem na frente o nome do banco de dados, e duas com o mesmo nome continuam
  distintas. O mesmo vale para o mapa.
- **Análise de impacto**: o que usa uma tabela ou uma coluna: visões,
  procedimentos, chaves estrangeiras, índices, scripts e modelos SQL.
- **Crescimento**: linhas e tamanho das tabelas ao longo do tempo. O
  registro fica desligado até você ligá-lo para a conexão, e os dados
  ficam no computador.

<a id="query-nel-codice-delle-applicazioni"></a>

### Consultas no código das aplicações

**Ferramentas › Consultas no código…** procura instruções SQL nos fontes de uma pasta (Java, C#, Python, JavaScript, COBOL, XML, SQL e scripts) sem executá-las nem alterar os arquivos. Cada consulta tem arquivo, linha e avaliação: simples, complexa, problemática, inválida ou incompleta (montada em pedaços), com o motivo. “Abrir no editor” leva-a ao editor, onde se pode pedir o plano. O relatório pode ser salvo e comparado com o anterior: `+` nova, `~` alterada, `-` desaparecida. Pode conter partes reservadas do código. Linha de comando: `scan --folder pasta`. A busca pode ser limitada com “Só os arquivos” (padrões glob) e incluir binários: só se encontram os textos gravados inteiros (nos jar, dentro das classes), não os cifrados ou compostos, e sem linha. “Planos e índices em grupo…” lê os planos estimados das consultas escolhidas na conexão e propõe índices, sem executá-las. Na linha de comando também `--include` e `--binary`.

<a id="stimare-lo-spazio-di-una-tabella"></a>

### Estimar o espaço de uma tabela

No navegador, no menu de uma tabela do Oracle, SQL Server ou PostgreSQL, **Estimar o espaço…** calcula quanto ocuparão a tabela e os índices, agora e após os meses escolhidos. É possível alterar linhas, crescimento, preenchimento, compressão (tamanho comprimido em porcentagem), LOB por linha e comprimentos médios, propostos pelas estatísticas ou, no SQL Server, por uma amostra. A fórmula conta linhas por página, com margem de 30%; o Oracle acrescenta a estimativa do `DBMS_SPACE`. Estatísticas ausentes ou antigas e espaço livre insuficiente são avisados. A compressão avançada pode exigir uma opção paga. Nada é criado nem alterado. A estimativa abre também no designer de tabelas, antes de criar o objeto, com comprimentos tirados dos tipos declarados. Para os índices de uma tabela existente o Oracle dá também a própria estimativa, que usa a tabela temporária de planos.

<a id="dati-esterni"></a>

### Dados externos

No menu de administração da conexão, “Dados externos” lista tabelas externas, diretórios, fontes, formatos, credenciais e servidores externos conforme o motor. A linha escolhida mostra as primeiras linhas, a contagem, o DDL e, no Oracle, o log e as linhas rejeitadas. Os comandos são mostrados antes de executar; as colunas podem ser detectadas de um arquivo de exemplo e corrigidas. Os caminhos são os vistos pelo servidor. Antes de um comando o aplicativo diz se parece faltar um componente ou uma permissão. Quando um valor não se converte, mostra no topo a linha e a coluna, se o servidor as informar. No Oracle o log e o arquivo de rejeitados abrem com os nomes escritos nos parâmetros de acesso, e “Formatos de arquivo” os lista por tabela.

<a id="pacchetti-di-integrazione"></a>

### Pacotes de integração

No menu de administração de um mecanismo T-SQL, “Pacotes de integração” percorre o catálogo SSISDB: pastas, projetos com versões e parâmetros, pacotes, ambientes e execuções. É possível implantar um arquivo .ispac, voltar a uma versão, executar e parar um pacote, ler as mensagens com os erros primeiro e criar o job. Cada comando é mostrado antes; os valores confidenciais não são lidos. Antes de implantar, «Ver diferenças» lista os parâmetros adicionados, removidos e alterados em relação ao projeto no servidor; é possível criar variáveis de ambiente e referências; «Atualizar a cada 5 s» acompanha as execuções e as linhas de erro aparecem em vermelho.

<a id="proprietà-estese"></a>

### Propriedades estendidas A comparação de esquemas indica as propriedades diferentes e o script as alinha; a documentação e o script do esquema as incluem, com a caixa «Propriedades estendidas» para excluí-las; a partir da busca, «Mostrar no navegador» leva ao objeto.

No menu de administração de um mecanismo T-SQL, “Propriedades estendidas” lista as propriedades com objeto, valor e tipo. É possível pesquisar por texto, adicionar, alterar mantendo o tipo e excluir, sempre vendo antes o comando. O DDL de tabelas, visões e rotinas as inclui.

<a id="modelli-analitici"></a>

### Modelos analíticos

No menu de administração de um mecanismo T-SQL, “Modelos analíticos” conecta-se por HTTPS (XMLA) a um servidor analítico: percorre bancos, modelos, medidas, dimensões, tabelas, partições, funções e sessões e executa consultas DAX e MDX. Processar, fazer backup e restaurar pedem confirmação e não aparecem em conexões somente leitura. O editor colore DAX e MDX, as colunas numéricas são alinhadas e ordenadas como números, as funções podem ser alteradas (membros e permissão, filtros mantidos), excluídas e obtidas como script TMSL, e o acesso pode ser lembrado no chaveiro.

<a id="server-dei-rapporti"></a>

### Servidor de relatórios

No menu de administração de um mecanismo T-SQL, “Servidor de relatórios” conecta-se ao portal por REST sobre HTTPS: pastas, relatórios, fontes de dados, permissões, agendamentos e assinaturas com o resultado da última execução. Um relatório é baixado com seus parâmetros no formato escolhido. As alterações são feitas no conteúdo JSON, com confirmação; em somente leitura não se grava. «Execuções» mostra data, usuário, resultado e motivo a partir da visão ExecutionLog3 (só as que falharam, ou de um relatório ou assinatura); agendamentos e assinaturas têm um formulário guiado; as seções que o servidor não oferece ficam desativadas; o acesso pode ser lembrado no chaveiro e as proibições da política valem.

<a id="database-t-sql-nel-cloud"></a>

### Banco de dados T-SQL na nuvem

No menu de administração, “Banco de dados na nuvem” mostra as regras de rede do servidor e do banco, o nível de serviço, o consumo, as operações e as réplicas geográficas. Regras, nível, réplicas e alternância são alterados vendo antes o comando; custos, regras amplas demais e alternância têm um aviso a mais. Se as regras de rede recusam a conexão, a mensagem indica o endereço e a regra, sem criá-la. Com o acesso corporativo, “Serviço de gerenciamento na nuvem” lista, cria, altera e exclui pools elásticos, grupos de failover e regras de rede do servidor (útil mesmo quando o banco recusa a conexão) e mostra instâncias gerenciadas e vínculos; cada solicitação é mostrada antes, com o aviso de custo.

<a id="prove-di-carico"></a>

### Testes de carga

**Ferramentas › Teste de carga…** executa as consultas de um cenário com vários usuários ao mesmo tempo. O cenário é um texto: `utenti=1,10,50` (degraus), `durata`, `riscaldamento` (aquecimento, segundos), `pausa` (milissegundos), `massimo` (limite de sessões), `modifiche=annulla` (desfazer) ou `conferma` (confirmar), depois uma seção `--- nome peso=80` por transação. O relatório traz transações por segundo, percentis e erros por tipo; pode ser salvo e comparado com um anterior. Em PROD o teste não começa, nem com alterações em somente leitura. Linha de comando: `load --scenario arquivo --connection nome`. Com `parametri=` (um CSV com títulos ou uma consulta de leitura) os marcadores `${coluna}` recebem a cada transação os valores de uma linha aleatória. O relatório traz também os parâmetros do servidor diferentes do padrão e, depois do aquecimento, os seus indicadores, e a comparação mostra o que mudou. “Carga pronta…” prepara um cenário transacional ou analítico e o script das tabelas com dados gerados: não é um benchmark oficial.

**Ferramentas › Reexecutar carga…** reexecuta na conexão escolhida uma carga registrada: a exportação CSV dos eventos do servidor ou um CSV `session,time,sql`. Indica-se a conexão de origem, que deve apontar para outro banco; em PROD não começa. Cada sessão mantém ordem e pausas, também em outra velocidade. As instruções sem valores ou incompletas são contadas e listadas. As escritas só são enviadas marcando a caixa e confirmando; uma leitura também pode chamar funções que escrevem. O relatório não contém valores, pode ser salvo e comparado. A carga também é lida de um arquivo de rastreamento de sessão ou do cache de planos da origem, com o aviso do que falta. “Salvar carga…” grava-a em CSV, se desejado com os valores mascarados. A comparação também aponta os planos estimados que mudaram.

<a id="8-assistente-ai"></a>

## 8. Assistente de IA

O assistente gera uma consulta a partir de um pedido em linguagem natural,
e explica uma consulta. Ele fica desativado até você escolher um provedor.

<a id="configurare-provider-e-chiave"></a>

### Configurar provedor e chave

1. Abra **Preferências › Assistente de IA**.
2. Escolha o «Provedor»: «Anthropic», ou «Compatível com OpenAI (inclusive
   servidores locais)». «Nenhum (assistente desativado)» o desativa.
3. Digite o «Modelo» e, para um serviço compatível com OpenAI,
   a «URL do serviço».
4. Cole a «Chave de API» e pressione «Salvar chave».

A chave vai para o cofre de credenciais do sistema, nunca para o disco em
texto claro. «Apagar chave» a remove.

Limite: um endereço `http://` em texto claro com uma chave é recusado, exceto
para o seu próprio computador.

<a id="generare-e-spiegare"></a>

### Gerar e explicar

Na barra **IA** do editor, digite uma pergunta e clique em «Perguntar».
A barra seleciona automaticamente as tabelas a descrever e mostra a
pergunta e o esquema na pré-visualização. Clique em «Enviar» para enviar
o texto ao provedor. A barra envia a estrutura das tabelas e as suas
notas sem linhas de dados.

«Avançado…» abre um pedido separado. Para gerar uma consulta na
janela avançada:

1. Em um editor escolha **Editor SQL › Assistente de IA…** (Cmd+Shift+I,
   Ctrl+Shift+I).
2. Descreva a consulta de que você precisa.
3. Em «Tabelas a descrever» marque as tabelas úteis. Ao abrir, nenhuma
   está marcada.
4. Leia o «Texto exato que será enviado ao provedor».
5. Pressione «Gerar SQL».

A consulta entra no editor na posição do cursor, depois de um comentário que
a identifica.

Ela fica como uma instrução à parte: a anterior recebe o `;` se faltar.

Para explicar uma consulta, selecione-a no editor, abra o assistente e
pressione «Explicar consulta». A explicação aparece em «Resposta».
«Cancelar» interrompe um pedido em andamento.

<a id="che-cosa-parte-e-che-cosa-non-parte-mai"></a>

### O que é enviado e o que nunca é enviado

Na janela avançada, só é enviado o que você vê na pré-visualização:
- as instruções para o modelo;
- o seu pedido, ou a consulta a explicar;
- o nome do dialeto SQL;
- somente das tabelas marcadas: nomes, tipos, nulabilidade e chaves;
- as notas que você escreveu sobre essas tabelas e sobre as colunas delas
  ([Notas sobre os objetos](#note-sugli-oggetti)), exceto as das colunas
  mascaradas.

Nunca são enviados:
- comentários, valores padrão e estatísticas das tabelas; só «Otimizar com
  IA» envia o número de linhas e os índices;
- as senhas dos bancos de dados;
- linhas de dados, se você não pedir.

Para enviar linhas de dados marque «Incluir algumas linhas de exemplo das
tabelas selecionadas». São dados reais, no máximo cinco linhas por tabela. A
caixa vale para um pedido: ela é desmarcada depois de cada envio. Sem uma
conexão no editor, não são enviados metadados.

<a id="nulla-si-esegue-da-solo"></a>

### Nada é executado sozinho

Uma consulta gerada nunca é executada sozinha. Quem a executa é você, depois
de lê-la. Nos ambientes protegidos a execução pede confirmação de qualquer
modo.

As razões estão no [ADR 0009](adr/0009-assistente-ai.md). O que o
provedor faz com o que recebe é definido pela política dele:
[PRIVACY.md](../PRIVACY.md).

<a id="provider-e-variabili-dambiente"></a>

### Provedores e variáveis de ambiente

Em **Preferências › Assistente de IA** o «Provedor» tem estas predefinições:

| Predefinição | Endereço padrão | Chave | Variável da chave |
| --- | --- | --- | --- |
| Deer AI SQL | neste computador (ver a secção) | não | — |
| Anthropic | `https://api.anthropic.com/v1` | sim | `ANTHROPIC_API_KEY` |
| OpenAI | `https://api.openai.com/v1` | sim | `OPENAI_API_KEY` |
| Ollama | `http://localhost:11434/v1` | não | — |
| LM Studio | `http://localhost:1234/v1` | não | — |
| OpenRouter | `https://openrouter.ai/api/v1` | sim | `OPENROUTER_API_KEY` |
| Azure OpenAI | o endereço do deployment, mais «api-version» | sim | `AZURE_OPENAI_API_KEY` |
| Mistral | `https://api.mistral.ai/v1` | sim | `MISTRAL_API_KEY` |
| Groq | `https://api.groq.com/openai/v1` | sim | `GROQ_API_KEY` |
| Google Gemini (API nativa) | `https://generativelanguage.googleapis.com/v1beta` | sim | `GEMINI_API_KEY` |
| Compatível com OpenAI | o endereço que você digita | opcional | — |

**Deer AI SQL** é o modelo próprio do Deer Client, `deer-ai-sql-1`: escreve,
corrige e explica SQL para PostgreSQL, SQLite, MySQL e MariaDB e funciona neste
computador, por isso os pedidos e o esquema não saem dele. Escolha-o e pressione
**Baixar modelo**: o Deer Client mostra o que vai baixar (o modelo, 3,4 GB,
licença Apache 2.0, e o motor llama.cpp, licença MIT), verifica cada arquivo
com a sua impressão SHA-256 e o inicia com o primeiro pedido, só em
`127.0.0.1`. Precisa de cerca de 4 GB de memória livre. O motor existe para
macOS com Apple Silicon, Windows e Linux (x64 e ARM64); não para os Mac Intel.
Um `llama-server` já instalado usa-se com a variável
`DEER_CLIENT_LLAMA_SERVER`. Para usar, clique em **IA** ao lado de Executar no editor SQL, a barra mostra sobre qual **Banco** ela responde, e você o troca ali; depois escreva a pergunta (por exemplo «quantos pedidos cada cliente fez») e pressione Enter: a consulta entra no editor e não é executada sozinha. O Deer Client escolhe as tabelas; com **Avançado…** você as escolhe. **Corrigir** verifica a consulta sob o cursor pedindo o plano, sem executá-la; se o banco a rejeitar, a IA a corrige, o Deer Client a verifica de novo e a coloca no lugar (Desfazer para voltar). Escrever «corrigir» na barra faz o mesmo.

«Atualizar lista» pede os modelos ao serviço, se ele permitir. «Lê
imagens» e «Uso de ferramentas» dizem o que o modelo escolhido sabe fazer.
O GitHub Copilot não está na lista: o acesso dele passa por um OAuth que não é nosso.

Provedor e chave podem vir do ambiente, por exemplo em uma instalação
gerenciada: `DEER_AI_PROVIDER` (o identificador da predefinição: `anthropic`, `openai`,
`deer-ai`, `ollama`, `lmstudio`, `openrouter`, `azure-openai`, `mistral`, `groq`, `gemini`,
`openai-compatible`), `DEER_AI_MODEL`, `DEER_AI_BASE_URL`, `DEER_AI_API_VERSION`
e `DEER_AI_API_KEY`, ou a variável da predefinição na tabela. O provedor
escolhido nas preferências vale antes do ambiente; uma chave salva
no cofre de credenciais vale antes da variável.

<a id="il-pannello-ai"></a>

### O painel de IA

**Editor SQL › Painel de IA** (Cmd+Alt+I, Ctrl+Alt+I) abre à direita dos
editores uma conversa por conexão. «⧉» o move para uma janela própria
e o encaixa de volta.

- Arraste para o painel tabelas e visões do navegador: da tabela é enviada a
  estrutura (nomes, tipos, nulabilidade, chaves), nunca linhas. Arraste um
  arquivo de texto (até 1 MB) para colocá-lo no contexto. Cada elemento é
  um rótulo com «×» para removê-lo.
- «Imagem…» anexa uma imagem à próxima mensagem, se o modelo lê
  imagens (até 5 MB).
- A resposta chega aos poucos; «Parar» a interrompe e mantém o texto recebido.
- Se a resposta não chega (um erro, ou «Parar» antes de qualquer texto), a
  pergunta volta ao campo, com as imagens, só na conversa de onde partiu; ela
  não é enviada de novo sozinha. Se o campo já tem outra coisa, ela espera que
  ele fique livre.
- Um bloco SQL da resposta tem «Inserir no editor» e «Copiar». Não há
  «Executar»: a consulta entra no editor com um comentário, e quem a executa é você.
  O comentário indica o modelo que gerou a resposta, mesmo que você
  mude de modelo depois. Se o modelo for desconhecido, o nome é omitido.
- «O que é enviado» mostra o texto exato do próximo pedido; as linhas muito
  longas são quebradas só na tela.
- «Prompts salvos» põe no campo um prompt das preferências, com
  `{selection}`, `{table}` e `{dialect}` preenchidos. Não o envia.

Se o modelo usa ferramentas e em **Preferências › Assistente de IA** está
marcado o uso de ferramentas, o modelo pode pedir a estrutura de uma tabela,
algumas linhas de exemplo (no máximo cinco) ou propor uma consulta. Cada
pedido aparece na conversa com «Permitir» e «Negar»: sem o seu clique nada
é enviado, e as linhas só são enviadas com o clique naquele
pedido. Uma consulta proposta não é executada.

As conversas ficam na memória. Com «Salvar conversas neste
computador» elas são salvas na pasta de dados, em `ai-chats/`, sem as
imagens; ao desmarcar a caixa elas são apagadas.

<a id="---ai-nelleditor"></a>

### `-- @ai` no editor

Escreva uma linha `-- @ai liste os clientes de Londres` e, com o cursor
nessa linha, pressione Cmd+Alt+K (Ctrl+Alt+K). A consulta proposta aparece
abaixo da linha como sugestão: Tab a aceita, Esc a recusa. São enviados o
pedido, o dialeto e o contexto do painel de IA para aquela conexão. Nada é
executado.

<a id="query-nel-tempo"></a>

### Consultas ao longo do tempo

**Consultas lentas › Ao longo do tempo…** compara dois períodos para encontrar o que mudou.

Marque «Tirar instantâneos desta conexão»: o Deer Client lê os contadores em intervalos, só enquanto está aberto e a conexão ativa, e os grava neste computador sem os valores escritos nas consultas. Onde o servidor guarda um histórico (SQL Server com Query Store, Oracle com AWR, que exige licença) você pode usá-lo no lugar dos instantâneos.

Escolha os períodos e pressione «Comparar»: você vê as consultas pioradas, novas, com plano alterado e mais executadas. O gráfico marca os reinícios do servidor e os trechos sem dados. A idade e o espaço máximos são escolhidos no topo; «Apagar tudo» remove os instantâneos.

<a id="correggi-con-lai"></a>

### Corrigir com IA

Quando uma instrução falha, acima do editor aparece «Corrigir com IA». A
janela mostra o que é enviado: a instrução, a mensagem de erro e a estrutura
das tabelas que a instrução menciona. Depois de «Enviar», «Mostrar no editor»
apresenta a correção como diferença sobre a instrução: Tab a aceita, Esc a
recusa. Se em vez disso a simulação não começa porque falta configurá-la, por
exemplo sem um modelo escolhido, no lugar aparece «Configurações…».

Para ver todas juntas abra **Consultas lentas** e clique em «Analisar todas»: o
Deer Client lê o plano de cada consulta da lista, sem executá-la, no máximo das
100 mais caras. No alto ficam os índices propostos, cada um uma única vez com as
consultas que ajudaria; abaixo, as consultas por tempo total. Aquelas cujo plano
não pode ser lido ficam na lista com o motivo. «Cancelar» mantém o que já foi
lido, «Exportar…» salva tudo em um arquivo Markdown. No Oracle o plano é pedido
no esquema em que a consulta rodou; o PostgreSQL não o informa, então vale o
esquema da conexão.

Escolha um índice e clique em «Efeito nas consultas…» para saber o que ele faria
antes de criá-lo. No PostgreSQL com a extensão `hypopg` o Deer Client pede o plano
de cada consulta com e sem o índice: você vê o custo antes e depois e quantas
consultas melhoram, pioram ou não mudam. Desmarque «Contar» nas que não quer na
conta. Nos outros bancos de dados, inclusive no Oracle, a lista mostra as
consultas que o índice pode ajudar e as que escrevem na tabela dele, sem um
custo «depois». Esta comparação não cria o índice nem executa as consultas. O custo a mais nas escritas não está
incluído.

*

**Administração → Analisar um grupo de consultas…** reúne consultas de arquivos `.sql`, de visões e rotinas, das consultas executadas e dos planos em memória e as passa à mesma análise. «Tamanhos estimados» mostra o espaço de cada índice e os índices que ele tornaria desnecessários; com um limite em MB, lista também os excluídos. «Lembrar os planos» e, depois de uma mudança de estatísticas, parâmetros, versão ou banco, «Comparar com os planos lembrados» listam as consultas cujo plano mudou. Para cada índice informa também quantas gravações do grupo precisarão atualizá-lo. Para cada linha gravada, também estima o espaço a mais e as páginas lidas e gravadas, pela largura das colunas e pela profundidade do índice, e mostra a fórmula.

Na janela que compara dois períodos, quando o servidor guarda o histórico das consultas, a aba «Pioradas por métrica» compara a média por execução de duração, CPU, leituras, gravações, memória ou a métrica escolhida entre as consultas mais pesadas do segundo período. Uma métrica que a versão não tem é indicada como indisponível.

<a id="ottimizza-con-lai"></a>

### Otimizar com IA

**Editor SQL › Otimizar com IA…** pergunta ao assistente por que uma consulta é lenta e
como torná-la mais rápida. O item também está no menu do botão direito, e o
botão na janela dos [conselhos](#consigli-per-una-query) aberta pelo editor.

1. Coloque o cursor na instrução e escolha o item. No PostgreSQL e no Oracle o
   Deer Client lê o plano estimado, sem executar a consulta; nos outros bancos
   de dados a solicitação segue sem plano, e a janela avisa.
2. Confira o texto: ele tem a consulta, a estrutura das tabelas, o plano, os
   índices e o número de linhas das tabelas. Não há linhas de dados, mas os
   valores usados na consulta, inclusive os parâmetros, aparecem no plano.
3. Clique em «Enviar». A resposta explica o problema e propõe no máximo três
   mudanças: consultas reescritas ou índices.
4. «Verificar e comparar» pede ao banco de dados o plano de cada proposta, sem
   executá-la, e as mostra ao lado da consulta original: custo estimado,
   diferença e resultado. As mais baratas ficam no alto; no fim ficam as mais
   caras, as que retornam outras colunas e as que o banco de dados recusa.
5. Escolha uma linha. «Mostrar no editor» a apresenta como diferença: Tab a
   aceita, Esc a recusa. «Comparar os planos» põe os dois planos lado a lado.
   «Corrigir com IA» devolve uma proposta recusada, com o seu erro, uma única
   vez. «Abrir todas as propostas», na janela da resposta, as coloca em um
   editor novo, cada uma com o seu motivo.

O custo é uma estimativa: um custo menor não garante uma consulta mais rápida.
O plano não prova que o resultado seja o mesmo, então confira antes de usar uma
versão nova. Um índice não é criado: no PostgreSQL com `hypopg` o efeito dele é
testado, nos outros não. A verificação usa uma conexão à parte: não toca na
transação aberta e não vê as tabelas temporárias do editor.

Para ter os tempos reais clique em «Testar os tempos…»: escolha as propostas,
quantas rodadas fazer e o tempo máximo de cada consulta. **Aqui as consultas são
executadas**, então uma confirmação diz quantas são e em qual conexão; em UAT e
PROD ela avisa também sobre a carga. As versões rodam uma por vez, em turnos, e
conta o tempo mediano. Ao lado ficam as linhas, a comparação com o resultado
original e, no Oracle se você puder ler `V$MYSTAT`, CPU e leituras. A ordem das
linhas só conta se a consulta original tiver um `ORDER BY`. Uma proposta com
resultado diferente é marcada como não equivalente. «Cancelar» para tudo e
mantém as medidas já feitas. Só leituras são executadas: `SELECT … FOR UPDATE` e
as consultas que avançam uma sequência são recusadas, mas uma função que grava
pode não ser reconhecida.

Nenhuma proposta é executada sozinha. O Deer AI SQL foi treinado em PostgreSQL,
SQLite, MySQL e MariaDB: em outros dialetos a janela avisa.

<a id="descrivi-con-lai"></a>

### Descrever com IA

No menu de uma tabela, visão, procedimento ou função do navegador,
«Descrever com IA» envia o DDL e as referências do objeto, sem linhas.
Se o banco de dados tem comentários, «Salvar como COMMENT…» propõe a
instrução com a primeira frase da resposta; você a vê e a confirma como
qualquer alteração.

<a id="server-mcp-per-gli-agenti"></a>

### Servidor MCP para os agentes

**Preferências › Servidor MCP** liga um servidor [MCP](https://modelcontextprotocol.io)
em `127.0.0.1`, desligado até você ligá-lo. Um agente como o Claude Code pode:

- listar as conexões (só os nomes), os esquemas, as tabelas e as visões;
- ler a estrutura de uma tabela ou de uma visão;
- executar uma consulta somente leitura: apenas `SELECT`, `WITH` e `EXPLAIN`
  (não `EXPLAIN ANALYZE`); o resto é recusado antes de chegar ao banco de
  dados, e a consulta roda na conexão dos metadados, em somente leitura.

Cada consulta pede confirmação no Deer Client. «Sempre permitir para esta
conexão» evita a pergunta, mas nunca vale nas conexões UAT e PROD.
Cada pedido vai para o histórico de consultas.

O servidor exige um token, que fica no cofre de credenciais: «Copiar
token» o põe na área de transferência, «Novo token» o troca. Para registrá-lo
no Claude Code, com o Deer Client aberto e o servidor ligado:

```sh
export DEER_MCP_TOKEN=...   # o token copiado
claude mcp add --transport http deer-client http://127.0.0.1:7471/mcp \
  --header "Authorization: Bearer ${DEER_MCP_TOKEN}"
```

Ou com o lançador stdio, que lê porta e token sozinho (o token
do cofre de credenciais ou de `DEER_MCP_TOKEN`):

```sh
claude mcp add deer-client -- /percorso/di/deer-client --mcp-stdio
```

As razões estão no [ADR 0013](adr/0013-pannello-ai-provider-e-mcp.md).

<a id="9-plugin-esterni-e-aggiornamenti"></a>

## 9. Plugins externos e atualizações

<a id="plugin-esterni"></a>

### Plugins externos

Um plugin externo acrescenta um ou mais bancos de dados sem alterar o
aplicativo. Um plugin confiável executa código com as mesmas permissões que
você. Por isso o Deer Client só o carrega se:

1. é um arquivo `.jar` ou `.zip` na pasta de plugins;
2. está assinado por inteiro, por um único assinante;
3. você confia na impressão digital desse assinante;
4. declara aceitar esta versão do Deer Client;
5. você não o desativou.

Caso contrário ele aparece como bloqueado, com o motivo, e o código dele não
é executado. Para instalar um:

1. Abra **Ferramentas › Plugins…**.
2. Pressione «Abrir pasta» e copie o arquivo para lá.
3. Reinicie o Deer Client. O plugin está bloqueado: «assinante não confiável».
4. Compare a impressão digital mostrada com a publicada pelo autor, em um
   canal diferente daquele do arquivo.
5. Selecione o plugin, pressione «Confiar no assinante…» e confirme.
6. Reinicie o Deer Client.

Na mesma janela: «Revogar confiança…» e «Ativar ou desativar». O que convém saber:
- as alterações valem a partir da próxima inicialização;
- confiar em um assinante vale para todos os plugins dele;
- o que conta é a impressão digital, não a validade do certificado;
- uma conexão cujo plugin está desativado ou ausente mantém o driver dela:
  «Editar…» avisa, e só o muda se você escolher outro.

Como se escreve e se assina um plugin está em [PLUGINS.md](PLUGINS.md).

<a id="aggiornamenti"></a>

### Atualizações

Uma versão compilada com um endereço e uma chave pública lê as atualizações de um manifesto assinado. Uma versão normal lê as releases públicas no GitHub: verifica o SHA-256 do pacote, não uma assinatura, e só procura sozinha se você ligar a verificação automática. Se o aplicativo foi instalado por um gerenciador de pacotes reconhecido (repositório apt ou dnf, Homebrew, Scoop), a janela apenas indica o comando e não baixa nada; o administrador pode proibir a busca com `forbidUpdateCheck` na política.

Para atualizar («Pular esta versão» faz com que não seja mais proposta sozinha):

1. Escolha **Ajuda › Verificar atualizações…**.
2. Se há uma versão nova, leia as notas de versão.
3. Pressione «Baixar e verificar», depois «Instalar…», e confirme.

Com o aplicativo instalado abre-se o instalador verificado: feche o Deer
Client antes de concluir. Com o aplicativo portátil a versão nova é extraída
em uma pasta nova, e o aplicativo em uso fica como está. Para manter as
configurações copie a pasta `deer-client-portable` para a nova.

Nada é instalado sozinho. A verificação automática acontece no máximo uma
vez por dia, e é desativada em **Preferências › Avançado**, na linha
«Atualizações». Como o client verifica uma atualização está em
[SECURITY.md](../SECURITY.md) e no
[ADR 0010](adr/0010-aggiornamenti-firmati.md).

<a id="10-sicurezza-e-privacy"></a>

## 10. Segurança e privacidade

Aqui está o que interessa a quem usa o client. Os detalhes estão em
[SECURITY.md](../SECURITY.md) e [PRIVACY.md](../PRIVACY.md).

<a id="dove-stanno-i-segreti"></a>

### Onde ficam os segredos

| Segredo | Onde |
| --- | --- |
| Senha de uma conexão | Cofre de credenciais do sistema, se você marcar a caixa. Caso contrário, na memória. |
| Senha ou frase secreta SSH | Cofre de credenciais do sistema, se você pedir. Caso contrário, pedida a cada abertura. |
| Chave de API do assistente de IA | Cofre de credenciais do sistema. |

Nenhum deles vai parar nos arquivos de configuração, nos logs, nas
exportações ou nas mensagens de erro. Sem um cofre de credenciais do sistema
as senhas ficam na memória durante a sessão. Não há um arquivo criptografado
de reserva: veja o
[ADR 0002](adr/0002-credenziali-nell-archivio-del-sistema.md).

<a id="che-cosa-si-scrive-su-disco"></a>

### O que é gravado no disco

- as conexões, sem senhas;
- o histórico de consultas: texto SQL, duração, resultado;
- a sessão, com o texto dos editores e notebooks abertos e os nomes dos
  objetos abertos;
- as preferências, os drivers baixados e os logs. Os logs não contêm senhas
  nem o texto dos resultados.

Atenção:
- histórico e sessão contêm o texto das suas consultas. Se uma consulta
  contém um dado confidencial, esse dado está no disco. O histórico é
  apagado com «Limpar»;
- um arquivo exportado contém os dados que você exporta. Proteja-o como os dados.

Deer Client não tem telemetria e não contata serviços próprios. Ele só se
conecta ao que você pede: os seus bancos de dados, o Maven Central para um
driver que você aceita baixar, o provedor de IA que você configura.

<a id="protezioni-contro-gli-errori"></a>

### Proteções contra erros

- `DROP`, `TRUNCATE`, e `DELETE` ou `UPDATE` sem `WHERE` sempre pedem
  confirmação, e a pergunta nomeia a conexão, o ambiente e o banco de dados.
- Nos ambientes UAT e PROD toda alteração pede confirmação.
- Uma conexão somente leitura recusa as alterações.
- Toda alteração de estrutura e todo salvamento de dados mostra antes
  o SQL.
- Uma consulta gerada pelo assistente não é executada sozinha.

Essas proteções reduzem os erros. Elas não substituem as permissões do
banco de dados: para impedir de fato uma alteração, use um usuário que não
possa fazê-la.

<a id="pacchetti-non-firmati"></a>

### Pacotes não assinados

Hoje os pacotes não têm a assinatura do sistema: o Gatekeeper no macOS e o
SmartScreen no Windows avisam na primeira inicialização. Quem baixa um
pacote à mão confia no HTTPS. Nenhuma auditoria externa foi feita. Para
relatar uma vulnerabilidade não abra uma issue pública: siga
[SECURITY.md](../SECURITY.md).

<a id="11-scorciatoie"></a>

## 11. Atalhos

A lista, com uma pesquisa, também está em **Ajuda › Atalhos de teclado**.
No macOS «Alt» é a tecla Option.

| Menu | Comando | macOS | Windows e Linux |
| --- | --- | --- | --- |
| Arquivo | Nova conexão… | Cmd+Shift+N | Ctrl+Shift+N |
| Arquivo | Novo script SQL | Cmd+T | Ctrl+T |
| Arquivo | Novo console SQL | Cmd+Alt+T | Ctrl+Alt+T |
| Arquivo | Abrir arquivo SQL… | Cmd+O | Ctrl+O |
| Arquivo | Salvar | Cmd+S | Ctrl+S |
| Arquivo | Salvar como… | Cmd+Shift+S | Ctrl+Shift+S |
| Arquivo | Salvar tudo | Cmd+Alt+S | Ctrl+Alt+S |
| Arquivo | Fechar aba | Cmd+W | Ctrl+W |
| Arquivo | Fechar todas as abas | Cmd+Shift+W | Ctrl+Shift+W |
| Arquivo | Reabrir a aba fechada | Cmd+Shift+T | Ctrl+Shift+T |
| Arquivo | Sair | Cmd+Q | Alt+F4 |
| Editar | Desfazer | Cmd+Z | Ctrl+Z |
| Editar | Refazer | Cmd+Shift+Z | Ctrl+Y |
| Editar | Recortar | Cmd+X | Ctrl+X |
| Editar | Copiar | Cmd+C | Ctrl+C |
| Editar | Colar | Cmd+V | Ctrl+V |
| Editar | Selecionar tudo | Cmd+A | Ctrl+A |
| Editar | Localizar | Cmd+F | Ctrl+F |
| Editar | Substituir | Cmd+Alt+F | Ctrl+Alt+F |
| Editar | Formatar SQL | Cmd+Shift+F | Ctrl+Shift+F |
| Editar | Alternar comentário | Cmd+/ | Ctrl+/ |
| Editar | Completar | Ctrl+Espaço | Ctrl+Espaço |
| Editar | Paleta de comandos… | Cmd+Shift+P | Ctrl+Shift+P |
| Editar | Preferências… | Cmd+, | Ctrl+, |
| Editar | Localizar próximo | F3 | F3 |
| Editar | Localizar anterior | Shift+F3 | Shift+F3 |
| Editar | Alternar comentário de bloco | Cmd+Alt+/ | Ctrl+Alt+/ |
| Navegar | Aba anterior | Cmd+Shift+[ | Ctrl+PgUp |
| Navegar | Próxima aba | Cmd+Shift+] | Ctrl+PgDn |
| Navegar | Voltar | Cmd+[ | Alt+Esquerda |
| Navegar | Avançar | Cmd+] | Alt+Direita |
| Navegar | Pesquisar no banco de dados… | Cmd+Shift+D | Ctrl+Shift+D |
| Navegar | Ir para linha… | Cmd+L | Ctrl+L |
| Editor SQL | Executar instrução atual | Cmd+Enter | Ctrl+Enter |
| Editor SQL | Executar script | Cmd+Shift+Enter | Ctrl+Shift+Enter |
| Editor SQL | Plano de execução | Cmd+E | Ctrl+E |
| Editor SQL | Plano com execução (ANALYZE) | Cmd+Shift+E | Ctrl+Shift+E |
| Editor SQL | Assistente de IA… | Cmd+Shift+I | Ctrl+Shift+I |
| Editor SQL › Executar | Executar em nova aba | Cmd+Alt+Enter | Ctrl+Alt+Enter |
| Editor SQL › Executar | Executar script em abas separadas | Cmd+Alt+Shift+Enter | Ctrl+Alt+Shift+Enter |
| Editor SQL › Executar | Executar do cursor até o fim | Alt+Shift+Enter | Alt+Shift+Enter |
| Editor SQL › Executar | Contar linhas da consulta | Cmd+Alt+Shift+C | Ctrl+Alt+Shift+C |
| Editor SQL › Exibir | Mostrar/ocultar resultados | Cmd+Shift+R | Ctrl+Shift+R |
| Editor SQL › Exibir | Maximizar/restaurar resultados | Cmd+Shift+M | Ctrl+Shift+M |
| Editor SQL › Exibir | Próxima aba de resultados | Cmd+Alt+Direita | Ctrl+Alt+Direita |
| Editor SQL › Exibir | Estrutura do script | Cmd+Alt+O | Ctrl+Alt+O |
| Banco de dados | Histórico de consultas… | Cmd+Shift+H | Ctrl+Shift+H |
| Banco de dados | Log de consultas | Cmd+Shift+L | Ctrl+Shift+L |
| Banco de dados | Atualizar os dados | F5 | F5 |
| Janela | Painel lateral | Cmd+B | Ctrl+B |
| Janela | Tela cheia | Ctrl+Cmd+F | F11 |
| Ajuda | Atalhos de teclado | Cmd+Shift+/ | Ctrl+Shift+/ |
| Ajuda | Manual | F1 | F1 |
| Em qualquer lugar | Ir para objeto… | Cmd+Shift+O | Ctrl+Shift+O |
| Em qualquer lugar | Próxima aba | Ctrl+Tab | Ctrl+Tab |
| Em qualquer lugar | Aba anterior | Ctrl+Shift+Tab | Ctrl+Shift+Tab |

Teclas que não estão nos menus:

| Onde | Tecla | O que faz |
| --- | --- | --- |
| Editor | Tab | Expande um modelo, ou aplica o recuo. |
| Editor | Cmd+clique, Ctrl+clique | Abre a tabela sob o mouse. |
| Editor | Cmd+Shift+U, Ctrl+Shift+U (Linux: Ctrl+Alt+U) | Maiúsculas. |
| Preenchimento automático | Seta para cima, Seta para baixo, Enter ou Tab, Esc | Escolhe, insere, fecha. |
| Barra de pesquisa | Enter, Shift+Enter, Esc | Próximo, anterior, fecha. |
| Grade | Cmd+C, Ctrl+C | Copia as células selecionadas. |
| Grade | Shift+Enter | Abre ou fecha o painel «Valor». |
| Grade editável | Cmd+V, Ctrl+V | Cola linhas. |
| Navegador | Clique duplo | Abre a conexão, ou os dados de uma tabela. |
| Navegador | Esc | Cancela a conexão que está sendo aberta. |
| Painel Scripts | Enter, F2, Delete | Abre, renomeia, exclui. |

<a id="12-problemi-comuni"></a>

## 12. Problemas comuns

<a id="il-driver-di--non-è-disponibile"></a>

### «O driver … não está disponível»

O driver não está incluído e não foi baixado: você recusou o download, ou o
download falhou. Verifique se o computador alcança o Maven Central. Depois
abra **Ferramentas › Gerenciador de drivers…**, selecione o
driver e pressione «Baixar novamente». Um arquivo que não corresponde à
impressão digital dele é recusado: tente o download de novo.

<a id="duckdb-non-si-apre-su-un-mac-con-processore-intel"></a>

### O DuckDB não abre em um Mac com processador Intel

A mensagem é «O driver DuckDB … não contém a biblioteca nativa para este
sistema (macos_amd64)». O driver que o client usa não tem mais a
biblioteca para macOS em Intel. Não há solução no client: use um Mac
com Apple silicon, Windows ou Linux.

<a id="la-password-è-sbagliata"></a>

### A senha está errada

A abertura falha com «Não foi possível conectar a "negozio"» e a
mensagem do banco de dados.

1. Botão direito sobre a conexão, «Editar…».
2. Digite a senha de novo e pressione «Testar conexão».
3. Confirme: a nova senha substitui a salva.

Se o client pede a senha a cada inicialização, a conexão não a salva, ou
falta o cofre de credenciais do sistema: veja
[Senhas](#password-e-archivio-del-sistema).

<a id="il-server-non-ha-risposto-entro--secondi"></a>

### «O servidor não respondeu em … segundos»

O servidor não respondeu dentro do tempo limite de conexão. Verifique host,
porta e rede, e o túnel SSH ou o proxy se você os usa. Se o servidor é só
lento, aumente o «Tempo limite de conexão»: veja
[acima](#tempo-dapertura-e-annullare-unapertura).

<a id="la-connessione--è-in-sola-lettura-listruzione-non-è-stata-eseguita"></a>

### «A conexão … é somente leitura: a instrução não foi executada»

A conexão tem a marca «Somente leitura» e a instrução modifica
algo. Para modificar de fato: «Editar…», desmarque a caixa, confirme e
reabra a conexão.

<a id="il-risultato-non-si-modifica"></a>

### O resultado não pode ser editado

A grade diz por quê: a conexão é somente leitura; o resultado «não vem de
uma única tabela»; a tabela «não tem uma chave primária que identifique uma única linha»; ou há
«colunas de chave … ausentes do resultado», a acrescentar ao `SELECT`. Como
alternativa, abra a tabela pelo navegador e edite a página «Dados».

<a id="il-salvataggio-dice-che-una-modifica-ha-toccato--righe-invece-di-una"></a>

### O salvamento diz que uma alteração «atingiu … linhas em vez de uma»

Um `UPDATE` ou um `DELETE` do salvamento não encontrou exatamente uma
linha: em geral ela foi alterada ou apagada por outra pessoa. Onde o banco de dados tem
transações, o salvamento é desfeito por inteiro. Leia os dados de novo antes
de tentar novamente.

<a id="nessun-agente-ssh-in-esecuzione"></a>

### «Nenhum agente SSH em execução»

Você escolheu «Agente SSH», mas a variável `SSH_AUTH_SOCK` não está definida
para o Deer Client. Inicie o agente e o Deer Client na mesma sessão, ou
escolha «Chave privada».

<a id="il-backup-non-parte-o-esce-con-un-codice-derrore"></a>

### O backup não inicia, ou termina com um código de erro

«pg_dump não foi encontrado nem na pasta escolhida nem no PATH»: a
ferramenta não está instalada, ou está em outro lugar. Indique a «Pasta das
ferramentas».

«A ferramenta terminou com o código …»: a ferramenta iniciou e
falhou. Leia a saída dela na janela. Um caso frequente com
PostgreSQL: um `pg_dump` mais antigo que o servidor se recusa a fazer o
backup. Instale um `pg_dump` da versão do servidor, ou mais novo, e indique
a pasta dele.
