# Manga Live Translator (App Android Nativo + Extensão Firefox)

Suite open-source (BYOK, **zero anúncios** e **zero telemetria**) para ler e traduzir mangás, manhwas e webtoons de **Inglês ou Japonês para Português (PT-BR)** diretamente sobre os balões originais — preservando o traço desenhado à mão.

O repositório reúne **duas versões** que compartilham o mesmo algoritmo de limpeza pixel-a-pixel de balões:

1. **[App Android Nativo (`android-app/`)](#1-app-android-nativo-android-app)** — **Recomendado para celular:** Kotlin + Jetpack Compose com **OCR 100% local (Google MLKit)**, tradução em lote só de texto (**1 requisição = até 20 páginas**), fallback automático entre **Gemini, Groq e OpenRouter**, mini-glossário por mangá e leitor AMOLED pensado para ler deitado.
2. **[Extensão Firefox MV3 (`src/`)](#2-extensão-firefox-mv3-src)** — Extensão para **Firefox Desktop e Android** que traduz páginas ao vivo diretamente no navegador no MangaDex.

---

## 1. App Android Nativo (`android-app/`)

### Por que esta arquitetura resolve o limite de cota (HTTP 429)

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

### Principais Funcionalidades do App Android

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

### Requisitos e Comandos do App Android

- **Android Studio** (ou **Android SDK** + **JDK 17/21/25**) — testado com Gradle `9.1.0`, AGP `9.0.1` e Android `minSdk 26` (Android 8.0+).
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

O APK gerado fica em:
`android-app/app/build/outputs/apk/debug/app-debug.apk`

#### Instalar no celular
- **Copiando o arquivo:** transfira `app-debug.apk` para o celular e toque nele para instalar.
- **Via cabo USB (`adb`):**
  ```powershell
  adb install -r android-app\app\build\outputs\apk\debug\app-debug.apk
  ```
- No app, toque na **engrenagem (Configurações)**, cole sua(s) API Key(s) (ex.: Gemini como principal e Groq ou OpenRouter como fallback), toque em **Testar** e salve.

---

## 2. Extensão Firefox MV3 (`src/`)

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
├── android-app/                            # App Android Nativo (Kotlin + Jetpack Compose + MLKit)
│   ├── build.gradle.kts
│   ├── settings.gradle.kts
│   └── app/
│       ├── build.gradle.kts
│       └── src/
│           ├── main/
│           │   ├── AndroidManifest.xml
│           │   ├── res/                    # Adaptive Icon, tema AMOLED e network_security_config
│           │   └── java/com/mangalivetranslator/app/
│           │       ├── MainActivity.kt
│           │       ├── model/Models.kt
│           │       ├── security/           # AndroidKeyStore AES-256-GCM + validação HTTPS/anti-SSRF
│           │       ├── data/               # MangaDexClient, LocalDatabase (SQLite), SettingsStore
│           │       ├── ocr/                # LocalMangaOcr (Google MLKit Latin + Japanese)
│           │       ├── translation/        # BatchTranslator (multi-provedor) + ChapterPipeline
│           │       ├── inpaint/            # BubbleInpainter (flood-fill, Voronoi, auto-fit)
│           │       └── ui/                 # Theme + Library, MangaDetail, Reader, Settings screens
│           └── test/                       # Testes unitários JVM (segurança, tradução, inpainting, pipeline e cache)
├── src/                                    # Extensão Firefox MV3 (TypeScript)
│   ├── background/                         # Fila com prioridade, cache LRU, cliente Gemini REST
│   ├── content/                            # Observer SPA, bubbleInpainter.ts, overlayRenderer.ts
│   ├── options/                            # Tela de configurações da extensão
│   └── types/                              # Contratos, validação e sanitização
├── scripts/                                # Build, pack .xpi e runner de testes da extensão
├── tests/                                  # Testes unitários da extensão
├── icons/icon.svg                          # Identidade visual compartilhada (extensão + app)
└── manifest.json                           # Manifesto Firefox MV3
```

---

## Segurança e Privacidade

- **Chaves protegidas localmente (BYOK):**
  - No **App Android**, cada API Key é armazenada separadamente e criptografada via **AndroidKeyStore (`AES/GCM/NoPadding`)** em `SecureKeyStore.kt`, com `android:allowBackup="false"` no manifesto.
  - Na **Extensão Firefox**, a chave é salva apenas em `browser.storage.local`, nunca enviada ao Content Script e autenticada via header `x-goog-api-key`.
  - Chaves nunca são gravadas em logs e são automaticamente redigidas de mensagens de erro (`UrlSafety.kt`).
- **Fronteira de rede segura:** tráfego exclusivamente **HTTPS** (`cleartextTrafficPermitted="false"` no `network_security_config.xml`) e proteção anti-SSRF bloqueando hosts privados/locais e credenciais em URLs.
- **Persistência segura:** todas as consultas SQLite em `LocalDatabase.kt` usam queries parametrizadas (`?`).
- **Zero anúncios e zero telemetria:** comunicação direta do seu dispositivo apenas com o MangaDex e com os provedores de IA configurados por você.

---

## Limitações Conhecidas

- **Catálogo do MangaDex:** capítulos removidos por DMCA ou hospedados em sites externos (sem imagens nos servidores do MangaDex) não aparecem como legíveis; o app sinaliza e oferece fallback automático para outros idiomas disponíveis.
- **Fontes muito estilizadas em OCR:** textos extremamente artísticos ou sobrepostos a fundos muito ruidosos podem exigir ajuste ou retradução, embora o 2º passe em alto contraste melhore significativamente a detecção em Webtoons coloridos.
