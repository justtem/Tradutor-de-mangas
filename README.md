# Manga Live Translator (Firefox Desktop & Android)

Extensão **Firefox Manifest V3** com foco **mobile-first (Firefox Android)** e suporte completo ao **Firefox Desktop**, que detecta automaticamente páginas de mangá (inglês ou japonês) no **MangaDex**, traduz os balões de fala para **Português (PT-BR)** usando sua própria chave da API **Google Gemini (BYOK)** e renderiza a tradução diretamente sobre os balões originais — preservando o traço do mangá e acompanhando scroll, zoom, rotação e **modo tela cheia**.

---

## Principais Funcionalidades

- **Limpeza pixel-a-pixel preservando o balão original (`bubbleInpainter.ts`):**
  - Algoritmo topológico (*flood-fill* interno e externo no `<canvas>`) que apaga somente as letras originais dentro de cada balão, preservando 100% dos contornos desenhados à mão, caudas e arte externa.
  - Amostragem automática da cor real do papel/fundo do balão.
  - Separação de balões duplos unidos via Voronoi, cálculo do **Maior Retângulo Inscrito** para respeitar curvas de balões e pós-processamento anti-sobreposição.
  - Fallback limpo (caixa de legenda nítida, sem blur) para falas flutuantes sem contorno fechado.
- **Tipografia adaptativa Desktop & Mobile (`overlayRenderer.ts`):**
  - Auto-fit por busca binária (com precisão de `0.5px` em telas compactas) que evita cortar linhas ou quebrar palavras no meio.
  - Suporte completo ao **modo Tela Cheia (Fullscreen API / Top Layer)** do MangaDex, reposicionando automaticamente os balões e o botão flutuante **`PT / ORG`**.
- **Velocidade, Cache e Pré-tradução (`background/index.ts`, `content/index.ts`, `observer.ts`):**
  - **Cache LRU persistente local** (`browser.storage.local`, até 80 páginas) com chave dupla (`mangadex:<capítulo>:<página>` + `blob:`), sobrevivendo a `F5` e à hibernação de 30s do Event Page MV3.
  - **Pré-tradução em segundo plano** da próxima página pré-carregada no DOM, reduzindo viradas de página para ~70–450 ms quando em cache.
  - **Fila de prioridade LIFO:** a página visível atual sempre passa na frente de páginas puladas ou pré-carregamentos.
  - **Keepalive via `runtime.connect` (Port):** impede o Firefox MV3 de encerrar o background script durante requisições mais longas.
  - **Watchdog de SPA:** detecta trocas rápidas de página e capítulo mesmo quando o `IntersectionObserver` não re-dispara após alterações de `display: none`.
- **Resiliência da API Gemini (`translatorApi.ts`):**
  - Suporte à família **Gemini 3 Flash** (`gemini-3.5-flash-lite`, `gemini-3.6-flash`, `gemini-3.8-flash` e `gemini-3.5-flash`).
  - Seletor **Velocidade vs. Qualidade** nas configurações (`minimal` para menor latência ou `low` para mais contexto/japonês).
  - *Circuit breaker* com cooldown de 60s por modelo e fallback automático entre modelos Flash em erros temporários `429` e `5xx`.
  - Decodificação segura de entidades HTML numéricas/nomeadas (ex.: `&#234;` → `ê`) sem uso de `innerHTML`.

---

## Estrutura do Projeto

```text
manga-live-translator/
├── manifest.json                 # Manifesto Firefox MV3 (gecko + gecko_android)
├── package.json
├── tsconfig.json
├── icons/
│   └── icon.svg
├── scripts/
│   ├── build.mjs                 # Bundler esbuild -> dist/
│   ├── pack-xpi.mjs              # Empacotador .xpi com caminhos POSIX (Android)
│   └── run-tests.mjs             # Executor dos testes unitários (node:test)
├── src/
│   ├── background/
│   │   ├── index.ts              # Fila com prioridade, cache LRU persistente, fetch sem CORS e Port MV3
│   │   └── translatorApi.ts      # Cliente Gemini REST, fallback 429/5xx, cooldown e validação JSON
│   ├── content/
│   │   ├── index.ts              # Orquestrador da aba, captura otimizada (1024px JPEG) e pré-tradução
│   │   ├── observer.ts           # IntersectionObserver + MutationObserver + watchdog de SPA
│   │   ├── bubbleInpainter.ts    # Limpeza pixel-a-pixel de balões, Voronoi e Maior Retângulo Inscrito
│   │   └── overlayRenderer.ts    # Renderização, auto-fit de fonte, suporte Fullscreen e toggle PT/ORG
│   ├── options/
│   │   ├── options.html          # Tela de configurações mobile-first (BYOK)
│   │   ├── options.css
│   │   └── options.ts
│   └── types/
│       └── translation.ts        # Contratos TypeScript, sanitização, MIME sniffing e entidades HTML
└── tests/
    ├── stage2.test.ts            # Testes de API, sanitização, anti-SSRF, fallback e entidades
    └── stage3.test.ts            # Testes de dimensões, proporções, inpainting e anti-sobreposição
```

---

## Requisitos

- **Node.js** 20+ (com `npm`)
- **Firefox Desktop** 121+ ou **Firefox Android / Nightly** 121+
- Uma **Gemini API Key** gerada gratuitamente no [Google AI Studio](https://aistudio.google.com/apikey)

---

## Comandos de Desenvolvimento

```bash
npm install        # instala dependências (TypeScript, esbuild, types do Firefox)
npm run typecheck  # checagem estrita de tipos (tsc --noEmit)
npm run build      # compila TypeScript + gera dist/
npm test           # executa a suíte de testes unitários (19 testes)
npm run pack       # compila e gera o pacote .xpi pronto para Firefox Android
npm run clean      # remove a pasta dist/
```

> **Windows (PowerShell com política de execução restrita):** use `npm.cmd` (ex.: `npm.cmd run build`, `npm.cmd test`, `npm.cmd run pack`).

---

## Como Instalar e Testar no Firefox Desktop

1. Compile o projeto:
   ```bash
   npm install
   npm run build
   ```
2. No Firefox, abra `about:debugging#/runtime/this-firefox`.
3. Clique em **Carregar extensão temporária…** e selecione **`dist/manifest.json`** *(importante: escolha o `manifest.json` de dentro da pasta `dist/`, e não o da raiz)*.
4. Abra `about:addons` → **Manga Live Translator** → aba **Permissões e dados** e confirme que o acesso aos sites (`generativelanguage.googleapis.com`, `*.mangadex.org`, `*.mangadex.network`) está liberado.
5. Clique no ícone da extensão (ou em `...` → **Opções**), cole sua **Gemini API Key**, escolha o modelo/modo desejado e salve.
6. Abra qualquer capítulo em inglês ou japonês no **MangaDex** e use o botão flutuante **`PT / ORG`** no canto inferior direito (funciona também em tela cheia).

---

## Como Instalar no Firefox Android (Celular)

Gere o pacote `.xpi` executando `npm run pack` (será criado o arquivo `manga-live-translator-0.1.0.xpi` na raiz).

### Opção 1 — Firefox Nightly (mais rápido, sem precisar assinar)
1. Transfira o arquivo `.xpi` para a pasta `Downloads` do celular.
2. No **Firefox Nightly**, acesse `about:config`, busque `xpinstall.signatures.required` e altere para **`false`**.
3. Vá em **`⋮` → Configurações → Sobre o Firefox Nightly** e **toque 5 vezes no logotipo** para ativar o menu de depuração.
4. Volte para **Configurações → Avançado → Instalar extensão a partir de arquivo** e selecione o `.xpi`.
5. Abra **`⋮` → Extensões → Manga Live Translator → Configurações** para colar sua Gemini API Key e conferir as permissões.

### Opção 2 — Firefox Android Estável (via assinatura gratuita no AMO)
- O Firefox Android estável exige assinatura da Mozilla: envie o `.xpi` como extensão **Unlisted (self-distributed)** gratuitamente no [AMO (addons.mozilla.org)](https://addons.mozilla.org/developers/), baixe a versão assinada e instale pelo mesmo menu **Instalar extensão a partir de arquivo**.

### Opção 3 — Desenvolvimento via USB com `web-ext`
```bash
npx web-ext run -t firefox-android --source-dir dist --adb-device <ID_DO_DISPOSITIVO>
```

---

## Segurança e Privacidade

- **Modelo BYOK (sem segredos no código):** sua Gemini API Key é armazenada apenas localmente em `browser.storage.local`, nunca é enviada ao Content Script e nunca é gravada em logs.
- **Autenticação via header:** a chave é enviada exclusivamente no header `x-goog-api-key` (nunca na URL/query string), com redação automática em mensagens de erro.
- **Prevenção estrita de XSS:** todo texto traduzido é inserido exclusivamente via `textContent` (uso de `innerHTML` é proibido); o botão flutuante e os avisos rodam isolados em **Shadow DOM fechado**.
- **Validação de entrada e anti-SSRF:** validação estrita de `box_2d` (`0..1000`, `ymin < ymax`, `xmin < xmax`), cores hex (`#RRGGBB`), MIME por *magic bytes*, limite de 10 MB e bloqueio de hosts locais/privados antes de qualquer `fetch`.
- **Menor privilégio e zero telemetria:** permissões mínimas (`storage` e `activeTab`) e comunicação direta do navegador com a API do Google Gemini configurada pelo usuário, sem servidor intermediário nem rastreamento.

---

## Status Atual e Limitações Conhecidas

- **Sites suportados automaticamente:** a injeção automática do tradutor está configurada atualmente para `https://*.mangadex.org/*`. A permissão opcional de outros sites HTTPS nas opções já existe, mas o registro dinâmico de content script em domínios arbitrários ainda é um próximo passo.
- **Navegador alvo:** desenvolvido para a API WebExtensions **Firefox MV3** (`browser.*` e `background.scripts`); não carrega diretamente no Chrome/Edge sem adaptação para Service Worker.
- **Limites do plano gratuito Gemini:** em horários de pico, a API gratuita do Google pode oscilar em latência ou retornar `429`/`503` (mitigado pelo fallback automático entre modelos Flash, cooldown por modelo, cache persistente e pré-tradução).
