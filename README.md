# Island para Android

**Island** é um app que dá ao seu Android uma *ilha dinâmica*: uma pílula preta em volta da câmera
frontal que se transforma para mostrar o que está acontecendo no celular. Ela mostra a música
tocando, o carregamento, um download ou timer em andamento e as notificações que chegam, sem
tirar você do que está fazendo.

A ideia é a mesma da Dynamic Island do iPhone e da Hyper Island do HyperOS 3. O Island existe
para quem tem um celular que **não recebe** essa atualização: ele funciona como um app comum,
sem root. Foi desenvolvido e testado num Redmi 12 com HyperOS 2 (Android 15).

<p align="center">
  <img src="docs/screenshots/compact-music.png" width="32%" alt="Ilha compacta tocando música">
  <img src="docs/screenshots/compact-download.png" width="32%" alt="Ilha compacta com download em andamento">
  <img src="docs/screenshots/compact-charging.png" width="32%" alt="Ilha compacta carregando">
</p>

## Download

Baixe o APK na página de [Releases](../../releases/latest) e instale no celular. Depois, abra o
Island e libere os dois acessos que ele pede (veja [Permissões](#permissões)).

## O que faz

### Música
A capa do álbum fica à esquerda da câmera e as barrinhas animadas à direita, na cor da capa.
Toque para abrir os controles. O fundo ganha um degradê com a cor do álbum.

<img src="docs/screenshots/music-open.png" width="420" alt="Música aberta com controles">

### Notificações
Quando chega uma notificação, a ilha abre com o ícone, o título e o texto. Toque para abrir o
app.

<img src="docs/screenshots/notification.png" width="420" alt="Notificação na ilha">

### Atividades ao vivo
Timer, cronômetro, chamada, download, navegação, e também apps que mandam as "notificações de
foco" da Xiaomi (`miui.focus.param`). A ilha mostra um anel de progresso em volta do ícone do app
e o tempo contando. Toque para ver os detalhes.

<img src="docs/screenshots/download-open.png" width="420" alt="Download aberto com barra de progresso">

### Gestos
| Gesto | O que faz |
|---|---|
| Tocar | Abre a ilha (música, atividade) ou o app da notificação |
| Deslizar para o lado | Troca entre atividades (os pontinhos mostram quantas há) |
| Puxar para baixo | Abre o app numa mini janela flutuante |
| Segurar uma atividade | Esconde aquele app da ilha (o app Island reexibe) |

### Privacidade
Com o celular bloqueado, a ilha segue as regras da tela de bloqueio do Android. Ela oculta o
conteúdo sensível, não mostra notificações secretas e não abre apps.

## Permissões

O app **não pede nenhuma permissão de internet**: nada sai do aparelho.

- **Acessibilidade:** só para desenhar a ilha por cima de tudo. Não lê o conteúdo da tela.
- **Acesso a notificações:** para mostrar notificações, atividades ao vivo e a música tocando.

No HyperOS/MIUI, ative também **Início automático** e deixe a bateria **Sem restrições**. Sem
isso, o sistema fecha a ilha depois de um tempo.

<img src="docs/screenshots/app.png" width="260" alt="Tela de configuração do app">

## Ajustes

A posição da ilha sobre a lente se ajusta no próprio app, na tela "Posição da ilha". A ilha se
move na hora, pixel por pixel. Os valores padrão foram medidos num Redmi 12; outros aparelhos
provavelmente precisam de ajuste.

## Compilar

Requer JDK 17+, Android SDK (API 36) e, para instalar pelo cabo, um celular com depuração USB.

```sh
./install.sh            # compila a release, instala via adb e religa as permissões
./gradlew assembleDebug # só compila (sem chave de assinatura)
```

A assinatura release lê `~/.android/keystores/island.properties` (`storeFile`, `storePassword`,
`keyAlias`, `keyPassword`), fora do projeto.

## Limitações

- A mini janela e a animação sem deslize usam opções internas do Android que funcionam no
  HyperOS 2. Outra versão do sistema pode ignorá-las: o app abre em tela cheia e a janela desliza.
- Sem root não dá para mover os ícones da barra de status. Por isso, a ilha compacta tem largura
  limitada para não cobri-los.
