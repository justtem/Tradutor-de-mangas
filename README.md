<p align="center">
  <img src="./icons/icon.svg" alt="Manga Live Translator" width="88" height="88" />
</p>

# Manga Live Translator (App Android "2 em 1" + Desktop Windows + Extensão Firefox)

Suite open-source (BYOK, **zero anúncios** e **zero telemetria**) para ler e traduzir mangás, manhwas e webtoons de **Inglês ou Japonês para Português (PT-BR)** diretamente sobre os balões originais — preservando o traço desenhado à mão — e agora também ler sua coleção local de **HQs (`.cbr`, `.cbz` e `.pdf`) 100% offline** dentro do mesmo APK no celular.

O repositório reúne **três versões** que compartilham o mesmo algoritmo de limpeza pixel-a-pixel de balões (`BubbleInpainter`) e a mesma experiência AMOLED:

1. **[App Android Nativo (`android-app/`)](#1-app-android-nativo-android-app--dois-apps-dentro-de-um)** — **Recomendado para celular:** Kotlin + Jetpack Compose com **dois universos dentro de um único APK**:
   - **Manga Live (Laranja + Preto AMOLED):** MangaDex + OCR 100% local (Google MLKit) + tradução em lote só de texto (**1 requisição = até 20 páginas**) + fallback automático (**Gemini, Groq, OpenRouter, Custom**) + mini-glossário + pré-tradução do próximo capítulo aos 50%.
   - **HQ Reader integrado (Verde Escuro + Preto AMOLED):** alternância em 1 toque por pílula discreta no cabeçalho para ler HQs locais `.cbr` (**RAR4 e RAR5**), `.cbz` e `.pdf` 100% offline via Pasta Central (Android SAF).
2. **[App Desktop Windows (`desktop-app/`)](#2-app-desktop-windows-desktop-app--iniciar-manga-livebat)** — Janela dedicada estilo aplicativo para Windows (sem abas nem barra de URL), replicando as mesmas mecânicas do APK (tradução em lotes do capítulo inteiro via SSE, pré-tradução aos 50%, `BubbleInpainter`, chaves protegidas com Windows DPAPI + AES-256-GCM e atalho fixável na Barra de Tarefas).
3. **[Extensão Firefox MV3 (`src/`)](#3-extensão-firefox-mv3-src)** — Extensão para **Firefox Desktop e Android** que traduz páginas ao vivo diretamente no navegador no MangaDex.

---

## 1. App Android Nativo (`android-app/`) — "Dois Apps Dentro de Um"

### 1.1 Universo Manga Live (Laranja + Preto AMOLED + Branco)

#### Por que esta arquitetura resolve o limite de cota (HTTP 429)

Em vez de enviar 1 imagem por página para a nuvem, o app separa **visão/OCR** (rodando de graça no aparelho) de **tradução** (apenas texto em lote):

```text
MangaDex API oficial
   ↓ (fatiamento em alta resolução via BitmapRegionDecoder)
Google MLKit OCR Local (Inglês + Japonês offline, 2 passes com reforço de contraste)
   ↓ (somente o texto dos balões de 5 a 20 páginas + mini-glossário do mangá)
LLM em Lote (1 requisição = várias páginas | Gemini → Groq → OpenRouter)
   ↓
Limpeza de Balões Local (flood-fill + Voronoi + Maior Retângulo Inscrito + auto-fit)
   ↓
Cache SQLite Persistente + Leitor AMOLED (PT / ORG instantâneo)
```

#### Principais Funcionalidades (Manga Live)

- **Leitor nativo conectado à API oficial do MangaDex (`MangaDexClient.kt`, `MangaDetailScreen.kt`):**
  - Busca em tempo real, listagem de mangás **Ativos agora** e **Populares**, histórico **Continuar lendo** e filtro por idioma (`EN + JA`, `EN`, `JA` e `Todos` com fallback automático caso capítulos em inglês tenham sido removidos ou movidos para links externos).
  - **Paginação completa de capítulos (até 2.500 capítulos em blocos de 500)** com botão de alternância de ordem (**Mais novos ↓** ↔ **Cap. 1 primeiro ↑**), ideal para mangás longos.
  - Capítulos que já existem em `pt-br` abrem diretamente com **0 requisições de API**.
  - **Fatiamento inteligente de Webtoons/Manhwas (`BitmapRegionDecoder`):** preserva 100% da nitidez na largura (até `1440px`) e procura linhas horizontais uniformes entre quadros para nunca cortar um balão ao meio.
- **OCR 100% Local e Offline (`LocalMangaOcr.kt`):**
  - Usa **Google MLKit** (*bundled* para Latim/Inglês e Japonês) diretamente no hardware do celular.
  - **2º passe em alto contraste (escala de cinza reforçada):** recupera textos coloridos claros comuns em manhwas/webtoons (ex.: azul pastel sobre fundo branco).
  - Agrupamento espacial de linhas pertencentes ao mesmo balão e amostragem automática da cor real do fundo.
- **Tradução em Lote + Multi-Provedor + Mini-Glossário (`BatchTranslator.kt`, `ChapterPipeline.kt`):**
  - Envia lotes de **5, 10 ou 20 páginas em uma única chamada só de texto** com **teto inteligente de até 40 balões por sub-lote** (evita timeouts/estouro de TPM em capítulos muito falados e reduz o gasto de RPD em até ~10×–20×).
  - **Modo rápido:** envia `thinkingLevel: minimal/low` no Gemini e `reasoning_effort: low` no Groq `gpt-oss` para respostas em poucos segundos.
  - **Chaves independentes e fallback automático:** configure **Google Gemini** (`gemini-3.5-flash-lite`, `gemini-3.6-flash`, `gemini-3.8-flash`, `gemini-3.5-flash`, `gemini-2.5-flash-lite`), **Groq** (`openai/gpt-oss-120b`, `qwen/qwen3.8-27b`, `openai/gpt-oss-20b`), **OpenRouter** (`openrouter/free` ou modelos `:free`) ou qualquer **endpoint OpenAI-compatible HTTPS**.
  - *Circuit breaker* inteligente (diferencia limite por minuto, cota diária esgotada e timeout/falha de rede), provedor visível ao vivo durante a tradução e botão **"Testar"** individual para validar cada chave nas configurações.
  - **Mini-glossário automático por mangá** salvo em SQLite para manter nomes de personagens e termos consistentes entre capítulos.
- **Limpeza pixel-a-pixel e tipografia legível (`BubbleInpainter.kt`):**
  - *Flood-fill* interno e externo preservando 100% dos contornos dos balões, separação Voronoi para balões unidos e cálculo do **Maior Retângulo Inscrito**.
  - Auto-fit por busca binária que garante palavras inteiras na largura do balão (evitando cortes no meio da palavra) e corrige espaçamento antes de pontuação.
- **Pensado para ler deitado no celular (`ReaderScreen.kt`):**
  - Tema **AMOLED preto puro (`#000000`)** com controle extra de escurecimento noturno.
  - **Trava de rotação em retrato** com 1 toque (não gira a tela ao deitar de lado).
  - Modo **Rolagem contínua** ou **Página única** (toque nas bordas com uma mão + zoom por pinça).
  - **Controles minimalistas de navegação (`‹` | `☰` | `›`)** no final do capítulo e na barra flutuante ao tocar na tela — volta para o capítulo anterior, abre a lista de todos os capítulos ou avança para o próximo (com indicador verde quando já estiver pré-traduzido), funcionando inclusive ao abrir pelo *"Continuar lendo"*.
  - Botão flutuante **`PT / ORG`** para comparar com o original instantaneamente e pílula flutuante de status/progresso em tempo real.
- **Cache persistente, compressão WebP e pré-tradução (`LocalDatabase.kt`, `MangaDexClient.kt`, `ChapterPipeline.kt`):**
  - Traduções, glossário e histórico ficam salvos localmente em SQLite (capítulos já traduzidos abrem com **0 requisições**).
  - **Compressão assíncrona em fatias WebP (qualidade 84):** exibe a página imediatamente e otimiza em segundo plano (1 fatia por vez — zero pico de RAM em Webtoons longos), com medidor de uso em MB/KB nas Configurações e botões separados para **Limpar apenas imagens** ou **Limpar tudo**.
  - **Pré-tradução automática do próximo capítulo:** ao passar de **50%** do capítulo atual (opção configurável), o app baixa e traduz silenciosamente o próximo capítulo em segundo plano para abrir instantaneamente ao chegar no fim.

---

### 1.2 Universo HQ Reader Integrado no APK (Verde Escuro + Preto AMOLED + Branco)

O **HQ Reader** foi integrado ao APK mantendo **1 único ícone no launcher** (*Manga Live*) e a sensação real de **dois aplicativos independentes dentro de um só**:

- **Alternância instantânea por pílula discreta (`AppSpaceSwitcherPill.kt`):**
  - No cabeçalho do **Manga Live** (tema laranja), uma pílula discreta exibe o ícone verde do **HQ Reader** (`HQs`).
  - Ao tocar, o aplicativo inteiro muda a identidade visual para **Verde Escuro (`#14532D` / `#1F8A52`) + Preto AMOLED (`#000000`) + Branco**, com a logo própria do **HQ Reader** e a pílula `"Mangás"` (ícone laranja) para voltar a qualquer momento. O app também lembra qual dos dois universos você usou por último.
- **Isolamento total do tradutor (`com.mangalivetranslator.app.hq.*`):**
  - Usa banco SQLite próprio (`hq_reader.db`), preferências próprias (`hq_reader_prefs`) e cache separado (`cacheDir/hq_cache/`), sem tocar em nenhuma tradução, glossário ou chave de API do Manga Live.
- **Pasta Central Automática via Android SAF (`HqLibraryRepository.kt`):**
  - Escolha 1 vez sua Pasta Central no celular via `OpenDocumentTree` (ex.: `Downloads/HQs`).
  - Subpastas viram **Séries** automaticamente com capa da 1ª edição e ordenação natural (`001` → `#002` → `#024`), e arquivos soltos na raiz entram em **"HQs Avulsas (Pasta Central)"**.
  - Re-escaneamento incremental automático (`lastModified` + `size`) toda vez que você abre o modo HQ ou retorna para o app após baixar novas HQs.
- **Suporte 100% offline por *Magic Bytes* (`HqMagicBytes.kt`, `HqArchiveExtractor.kt`, `HqPdfHelper.kt`):**
  - **`.cbr` (RAR4 e RAR5):** motor Java puro `io.github.realburst:unrar5j:v3.0.0` (sem precisar de NDK nem apps externos).
  - **`.cbz` / ZIP:** leitura nativa (`java.util.zip.ZipFile`), inclusive para arquivos ZIP nomeados como `.cbr`.
  - **`.pdf`:** renderização nativa em alta definição via `android.graphics.pdf.PdfRenderer` (capas e páginas sob demanda).
  - **Somente leitura + segurança:** nunca altera seus arquivos originais; nomes extraídos são sanitizados (`0001.jpg`, ...) com validação de assinatura de imagem e limites anti-*Zip Slip* / *Archive Bomb*.
- **Leitor HQ AMOLED (`HqReaderScreen.kt`, `HqSettingsScreen.kt`):**
  - Modos **Rolagem contínua**, **Página única** e **Página dupla** (com opção de capa isolada na pág. 1), ajuste (**Altura / Largura / Original**), zoom por pinça/duplo toque/arrastar, direção **`E → D` / `D → E`**, **Dimmer noturno**, trava de rotação em retrato, barra flutuante minimalista (`‹ | ☰ | ›`), "Continuar lendo" e controle/limpeza do cache LRU (padrão 512 MB, configurável de 128 MB a 2048 MB).

---

### Requisitos e Comandos do App Android

- **Android Studio** (ou **Android SDK** + **JDK 17/21**, como o JBR embutido no Android Studio) — testado com Gradle `9.1.0`, AGP `9.0.1` e Android `minSdk 26` (Android 8.0+).
- Criar `android-app/local.properties` apontando para o seu Android SDK (gerado automaticamente ao abrir `android-app/` no Android Studio):
  ```properties
  sdk.dir=C\:\\Caminho\\Para\\Android\\Sdk
  ```

#### Compilar e testar pelo terminal (Windows PowerShell)

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
cd android-app
.\gradlew.bat testDebugUnitTest assembleDebug --no-daemon
```

> Os **20 testes JVM** validam segurança (`UrlSafetyTest`), tradução/pipeline/inpainting do Manga Live e detecção por *magic bytes*, ordenação natural e extração real RAR5/RAR4/ZIP + bloqueio *Zip Slip* do módulo HQ.

O APK gerado fica em:
`android-app/app/build/outputs/apk/debug/app-debug.apk`

#### Instalar no celular ou emulador
- **Copiando o arquivo:** transfira `app-debug.apk` para o celular e toque nele para instalar.
- **Via cabo USB ou Emulador (`adb`):**
  ```powershell
  adb install -r android-app\app\build\outputs\apk\debug\app-debug.apk
  ```
- No app, toque na **engrenagem (Configurações)** para cadastrar suas API Keys (e testar cada uma com o botão **Testar**), ou toque na **pílula `"HQs"`** no topo para escolher sua Pasta Central de HQs no celular.

---

## 2. App Desktop Windows (`desktop-app/` + `iniciar-manga-live.bat`)

Versão desktop dedicada para Windows 10/11 — construída com **Node.js + Express + SQLite nativo (`node:sqlite`) + React + Vite + TypeScript** — espelhando a arquitetura e todas as mecânicas do APK:

- **Janela dedicada estilo aplicativo:** `iniciar-manga-live.bat` inicia o servidor local exclusivamente em `127.0.0.1:43822` e abre via **Microsoft Edge `--app`** (sem abas nem barra de URL), encerrando o servidor automaticamente ao fechar a janela.
- **Atalho pronto para a Barra de Tarefas:** inclui lançador silencioso (`desktop-app/scripts/iniciar-silencioso.vbs`) e ícone oficial multi-resolução (`icons/manga-live.ico`) — zero janela preta de terminal.
- **Mesmo motor completo do APK:**
  - **Catálogo MangaDex** com proxy e cache local de capas (`/api/manga/:id/cover/:fileName`, evitando bloqueios *anti-hotlink* do navegador).
  - **`ChapterPipeline` em lotes + SSE (`/api/chapters/:id/stream`):** traduz o capítulo inteiro automaticamente em lotes configuráveis (`1 / 3 / 5 / 8 págs / req`), reaproveita cache SQLite e pula capítulos em `pt-br` com `0 req`.
  - **Pré-tradução silenciosa aos 50%:** ao passar da metade do capítulo atual, prepara o próximo capítulo em segundo plano (`POST /api/chapters/:nextId/prefetch`) com indicador verde quando pronto.
  - **`BubbleInpainter` pixel-a-pixel + hifenização silábica PT-BR + auto-fit binário** direto sobre `<canvas>` local, com toggle **`PT-BR / ORG` (`T`)**, dimmer noturno, zoom e atalhos de teclado (`←`/`→`, `[`/`]`, `T`, `H`, `F`, `+`/`-`/`0`).
  - **Cofre local de chaves (BYOK):** API Keys criptografadas em disco com **AES-256-GCM + Windows DPAPI (`CurrentUser`)** — nunca retornadas em texto claro ao frontend — com botão **"Testar conexão"** individual por provedor (`gemini-3.5-flash-lite`, `qwen/qwen3.8-27b` no Groq, `openrouter/free` ou Custom HTTPS).

### Comandos do App Desktop (`desktop-app/`)

- Requisito: **Node.js 22.5+** (recomendado v24+/v26+ com `node:sqlite`)

```powershell
cd desktop-app
npm.cmd install
npm.cmd run typecheck
npm.cmd test
npm.cmd run build
```

Para abrir em janela dedicada, dê um duplo clique em **`iniciar-manga-live.bat`** na raiz do projeto (ou use o atalho **`Manga Live`** com o ícone `icons/manga-live.ico`).

---

## 3. Extensão Firefox MV3 (`src/`)

Extensão **Firefox Manifest V3** para **Firefox Desktop e Firefox Android** que traduz páginas de mangá ao vivo diretamente sobre o navegador no **MangaDex** usando a API de visão do **Google Gemini (BYOK)**.

### Comandos da Extensão

- Requisito: **Node.js 20+**

```bash
npm install        # instala dependências (TypeScript, esbuild, types do Firefox)
npm run typecheck  # checagem estrita de tipos (tsc --noEmit)
npm run build      # compila TypeScript + gera dist/
npm test           # executa os testes unitários da extensão
npm run pack       # empacota o .xpi pronto para Firefox Android
npm run clean      # remove dist/
```

> **Windows (PowerShell com política de execução restrita):** use `npm.cmd` (ex.: `npm.cmd run build`).

### Instalação rápida no Firefox Desktop
1. Execute `npm install` e `npm run build`.
2. Abra `about:debugging#/runtime/this-firefox` → **Carregar extensão temporária…** → selecione **`dist/manifest.json`**.
3. Abra `about:addons` → **Manga Live Translator** → **Permissões e dados** e confirme as permissões para MangaDex e `generativelanguage.googleapis.com`.
4. Abra as **Opções** da extensão, informe sua Gemini API Key e salve.

### Instalação no Firefox Android
Gere o pacote `.xpi` com `npm run pack` e instale via **Firefox Nightly** (menu de depuração com `xpinstall.signatures.required = false`) ou assine gratuitamente como *Unlisted* no [AMO](https://addons.mozilla.org/developers/) para o Firefox Android estável.

---

## Estrutura do Projeto

```text
manga-live-translator/
├── iniciar-manga-live.bat                  # Launcher Windows do App Desktop (janela dedicada)
├── android-app/                            # App Android Nativo (Manga Live + HQ Reader "2 em 1")
│   ├── build.gradle.kts & settings.gradle.kts
│   └── app/src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── res/                        # Ícones vetoriais Manga Live + HQ Reader, tema AMOLED e network_security_config
│       │   └── java/com/mangalivetranslator/app/
│       │       ├── MainActivity.kt         # Roteamento duplo (AppSpace.MANGA ↔ AppSpace.HQ) + Android SAF
│       │       ├── model/Models.kt
│       │       ├── security/               # AndroidKeyStore AES-256-GCM + validação HTTPS/anti-SSRF
│       │       ├── data/                   # MangaDexClient, LocalDatabase (SQLite), SettingsStore
│       │       ├── ocr/                    # LocalMangaOcr (Google MLKit Latin + Japanese)
│       │       ├── translation/            # BatchTranslator (multi-provedor) + ChapterPipeline (lotes + prefetch 50%)
│       │       ├── inpaint/                # BubbleInpainter (flood-fill, Voronoi, auto-fit)
│       │       ├── ui/                     # Theme duplo (Laranja/Verde), AppSpaceSwitcherPill e telas Manga Live
│       │       └── hq/                     # Módulo isolado do HQ Reader (RAR4/RAR5, ZIP, PDF, SAF, hq_reader.db, telas HQ)
│       └── test/                           # 20 testes JVM (segurança, tradução, inpainting, pipeline, cache e extratores HQ)
├── desktop-app/                            # App Desktop Windows (Node.js + Express + React + Vite + node:sqlite)
│   ├── shared/types.ts                     # Contratos DTO e catálogo de provedores/modelos
│   ├── server/src/                         # DPAPI+AES-256-GCM keystore, anti-SSRF, MangaDex + proxy de capas, ChapterPipeline SSE
│   ├── web/src/                            # React AMOLED, BubbleInpainter, hifenização PT-BR, Reader e Settings com teste de chave
│   ├── scripts/                            # launch-windows.mjs, iniciar-silencioso.vbs e generate-icons.mjs
│   └── tests/                              # Testes unitários e de API local
├── src/                                    # Extensão Firefox MV3 (TypeScript)
│   ├── background/                         # Fila com prioridade, cache LRU, cliente Gemini REST
│   ├── content/                            # Observer SPA, bubbleInpainter.ts, overlayRenderer.ts
│   ├── options/                            # Tela de configurações da extensão
│   └── types/                              # Contratos, validação e sanitização
├── scripts/                                # Build, pack .xpi e runner de testes da extensão
├── tests/                                  # Testes unitários da extensão
├── icons/                                  # icon.svg e manga-live.ico
└── manifest.json                           # Manifesto Firefox MV3
```

---

## Segurança e Privacidade

- **Chaves protegidas localmente (BYOK):**
  - No **App Android**, cada API Key é armazenada separadamente e criptografada via **AndroidKeyStore (`AES/GCM/NoPadding`)** em `SecureKeyStore.kt`, com `android:allowBackup="false"` no manifesto.
  - No **App Desktop Windows**, cada API Key é criptografada em disco com **AES-256-GCM** usando chave mestra protegida pelo **Windows DPAPI (`CurrentUser`)** em `secureKeyStore.ts` e nunca retorna em texto claro ao frontend.
  - Na **Extensão Firefox**, a chave é salva apenas em `browser.storage.local`, nunca enviada ao Content Script e autenticada via header `x-goog-api-key`.
  - Chaves nunca são gravadas em logs e são automaticamente redigidas de mensagens de erro (`UrlSafety.kt` / `urlSafety.ts`).
- **Fronteira de rede e arquivos segura:**
  - Tráfego externo exclusivamente **HTTPS** (`cleartextTrafficPermitted="false"` no Android) e proteção anti-SSRF bloqueando hosts privados/locais e credenciais em URLs.
  - No Desktop, servidor vinculado estritamente a `127.0.0.1` com validação de `Host`/`Origin`, `helmet` (CSP restritiva) e validação de entrada com **Zod `.strict()`**.
  - No módulo **HQ Reader**, leitura somente-leitura via Android SAF com detecção por *magic bytes* e extração imune a *Zip Slip* / *Archive Bomb*.
- **Persistência segura:** todas as consultas SQLite (`LocalDatabase.kt`, `HqLocalDatabase.kt` e `localDatabase.ts`) usam queries parametrizadas (`?`).
- **Zero anúncios e zero telemetria:** comunicação direta do seu dispositivo apenas com o MangaDex e com os provedores de IA configurados por você (e 100% offline no modo HQ Reader).

---

## Limitações Conhecidas

- **Catálogo do MangaDex:** capítulos removidos por DMCA ou hospedados em sites externos (sem imagens nos servidores do MangaDex) não aparecem como legíveis; o app sinaliza e oferece fallback automático para outros idiomas disponíveis.
- **Fontes muito estilizadas em OCR:** textos extremamente artísticos ou sobrepostos a fundos muito ruidosos podem exigir ajuste ou retradução, embora o 2º passe em alto contraste (Android) e o `responseSchema` calibrado (Desktop) melhorem significativamente a detecção.
