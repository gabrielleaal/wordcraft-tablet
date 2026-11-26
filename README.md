# WordCraft para tablet Android

Um app Android que roda o [WordCraft](https://github.com/storytold/wordcraft), editor de texto de
código aberto escrito em Rust, num tablet. Ele empacota a versão web do WordCraft (WebAssembly)
dentro do APK e cuida do que um navegador não faz: guardar documentos, abrir arquivos de outros
apps e salvar onde você quiser.

Este projeto não é afiliado ao WordCraft nem à ArtCraft. Ele usa o WordCraft sob a licença
MIT/Apache-2.0.

## O que o app faz

- **Tela inicial com seus documentos:** "Novo documento", "Abrir do tablet…" e a lista dos
  documentos salvos no app e dos abertos recentemente de outras pastas.
- **Salvar no app ou no tablet:** um documento que já tem arquivo é salvo nele. Um documento novo,
  "Salvar como" e as exportações (PDF etc.) perguntam onde salvar: em "Meus documentos (no app)" ou
  em qualquer pasta pelo seletor do Android (Documentos, Downloads, Google Drive…).
- **Abrir arquivos de outros apps:** `.docx`, `.doc`, `.odt` e `.rtf` vindos do gerenciador de
  arquivos, do e-mail, do WhatsApp ou do Drive abrem direto no app (Abrir com / Compartilhar).
- **Sem perder o documento ao girar a tela** ou ao conectar um teclado físico.
- Interface em português quando o Android está em português.

O que **não** faz: salvamento automático. Salve com Arquivo › Salvar (ou Ctrl+S) antes de sair;
o app avisa se houver alterações não salvas.

> Documentos guardados só em "Meus documentos (no app)" são apagados se o app for desinstalado.
> Para arquivos importantes, salve numa pasta do tablet ou no Google Drive.

## Instalar

Baixe o APK em [Releases](../../releases), abra no tablet e permita "instalar apps desconhecidos"
para o app que você usou para abrir o arquivo. Android 10 ou mais novo.

O APK é assinado com uma chave de depuração; para instalar uma versão nova por cima, ela precisa
vir da mesma chave.

## Como funciona

```
MainActivity (lista de documentos)
      │
EditorActivity ── WebView ── https://appassets.androidplatform.net/app/shell/host.html
      ▲                              │  (iframe, mesma origem)
      │ AndroidHost (JavascriptInterface)    ▼
      └──────────────── /app/web/index.html?host=parent&webgl  (WordCraft web)
```

- O WordCraft web tem um **modo host** (`?host=parent`): em vez de baixar o arquivo ao salvar, ele
  entrega o documento à página que o hospeda (`wordcraft:save`), e abre os documentos que ela envia
  (`wordcraft:open`). A página [`host.html`](app/src/main/assets/shell/host.html) repassa essas
  mensagens ao app Android.
- [`AssetHandler`](app/src/main/java/com/wordcraft/tablet/AssetHandler.java) serve os arquivos do
  APK com os tipos MIME certos (o `.wasm` precisa de `application/wasm`).
- [`DocStore`](app/src/main/java/com/wordcraft/tablet/DocStore.java) guarda os documentos do app e
  a lista de recentes com permissão persistente do Android.
- `webgl` força WebGL2, que todo WebView Android tem.

## Compilar

Você precisa de:

- Rust 1.95+ com o alvo `wasm32-unknown-unknown` e o [trunk](https://trunkrs.dev/)
- Android SDK (plataforma 37) e um JDK 17+ (o do Android Studio serve)

1. Baixe a versão do WordCraft usada aqui (com os ajustes para tablet) e as traduções, lado a lado
   com este repositório:

   ```sh
   git clone -b tablet https://github.com/gabrielleaal/wordcraft
   git clone -b tablet https://github.com/gabrielleaal/craft-i18n
   git clone https://github.com/gabrielleaal/wordcraft-tablet
   ```

   A pasta deve ficar assim: `wordcraft/`, `craft-i18n/` e `wordcraft-tablet/` no mesmo lugar.

2. Compile a versão web (demora; o passo `wasm-opt` é o mais lento):

   ```sh
   cd wordcraft/apps/wordcraft-web
   CRAFT_I18N_DIR="$PWD/../../../craft-i18n" trunk build --release
   ```

3. Gere o APK (a tarefa `copyWordcraftWeb` copia `wordcraft/dist/web` para dentro dele):

   ```sh
   cd ../../../wordcraft-tablet
   ./gradlew assembleDebug
   ```

   O APK sai em `app/build/outputs/apk/debug/app-debug.apk`.

### Dar outro nome ao app

O nome embaixo do ícone é "WordCraft". Para um build pessoal com outro nome, ponha no
`local.properties` (que não vai para o git):

```properties
app.name=Meu Editor
```

ou passe `-PappName="Meu Editor"` para o Gradle.

## Ajustes no WordCraft

A branch `tablet` dos forks tem poucas mudanças sobre o WordCraft original:

- [wordcraft@tablet](https://github.com/gabrielleaal/wordcraft/tree/tablet): esconde o botão do
  Discord (pode ser ligado em Arquivo › Opções) e o botão Compartilhar (exportar continua em
  Arquivo › Exportar); remove os logotipos da ArtCraft, como a licença da marca pede para versões
  modificadas.
- [craft-i18n@tablet](https://github.com/gabrielleaal/craft-i18n/tree/tablet): tradução de
  "Paragraph Tools" para "Ferramentas de parágrafo".

## Licença

O código deste repositório é licenciado sob [MIT](LICENSE-MIT) ou [Apache-2.0](LICENSE-APACHE), à
sua escolha, como o WordCraft. O APK inclui o WordCraft e o ícone dele (MIT OR Apache-2.0,
© ArtCraft Team e colaboradores do WordCraft); veja [NOTICE](NOTICE).
