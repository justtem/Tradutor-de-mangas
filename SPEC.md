# SPEC — Manga Live Translator (Extensão Firefox Desktop & Android)

## 1. Objetivo
Criar uma extensão de navegador para **Firefox (Manifest V3)** com foco **mobile-first (Firefox Android)** e compatibilidade com Desktop, que detecta automaticamente páginas de mangá (inglês ou japonês) em sites de leitura (como MangaDex e similares), extrai e traduz os balões de fala para **Português (PT-BR)** mantendo o contexto da página, e renderiza a tradução diretamente sobre os balões originais — acompanhando scroll, pinch-to-zoom e rotação de tela sem abrir telas separadas.

## 2. Stack Tecnológica
- **Linguagem:** TypeScript (`strict: true`)
- **Bundler:** esbuild (gerando pasta `dist/` pronta para `about:debugging` e empacotamento `.xpi`)
- **Plataforma:** Firefox WebExtensions API (Manifest V3, `gecko` + `gecko_android`)
- **Motor de Visão + Tradução (MVP):** API multimodal (Gemini Flash) com resposta estruturada em JSON (modelo BYOK — *Bring Your Own Key*).

## 3. Arquitetura e Estrutura de Pastas

```text
manga-live-translator/
├── manifest.json
├── package.json
├── tsconfig.json
├── icons/
│   └── icon.svg
├── scripts/
│   └── build.mjs
└── src/
    ├── background/
    │   ├── index.ts            # Orquestrador de mensagens, fetch de imagem (bypass CORS) e cache LRU
    │   └── translatorApi.ts    # Cliente HTTP isolado para a API multimodal + validação do JSON
    ├── content/
    │   ├── index.ts            # Ponto de entrada na página e controle de estado (ativar/desativar)
    │   ├── observer.ts         # IntersectionObserver + MutationObserver (SPA) para detectar <img> de mangá
    │   └── overlayRenderer.ts  # Renderização dos balões em %, auto-fit de fonte e toggle original/traduzido
    ├── options/
    │   ├── options.html        # Configuração mobile-first de API Key, idioma, modelo e permissões
    │   ├── options.css
    │   └── options.ts
    └── types/
        └── translation.ts      # Interfaces TypeScript, contratos de mensagem e validação JSON
```

## 4. Fluxo de Funcionamento (Pipeline)

1. **Detecção (`content/observer.ts`):**
   - Monitora elementos `<img>` visíveis usando `IntersectionObserver` + `MutationObserver` leve (suporte a SPAs como MangaDex, incluindo troca de `src` in-place).
   - Ignora ícones, avatares e banners (`naturalWidth >= 400 && naturalHeight >= 400`).
   - Marca imagens já processadas ou em fila com `data-mlt-status="pending|done|error"`.

2. **Captura sem CORS (`background/index.ts`):**
   - Recebe a URL da imagem (ou payload Base64 quando for `blob:` da própria origem) via `browser.runtime.sendMessage`.
   - Verifica cache LRU em memória pela chave da imagem.
   - Para URLs `https://`, faz `fetch(imageUrl)` no Background Script (evitando bloqueio de Tainted Canvas), converte o Blob para Base64 e envia para `translatorApi.ts`.

3. **Visão + Tradução (`background/translatorApi.ts`):**
   - Envia a imagem em Base64 para a API do Gemini pedindo detecção de todos os balões de fala e tradução contextualizada para PT-BR em uma única chamada.
   - Valida rigorosamente a estrutura do JSON retornado antes de devolver ao Content Script.

4. **Renderização "Colada" (`content/overlayRenderer.ts`):**
   - Cria um container overlay sincronizado exatamente sobre a posição e dimensões da `<img>` (usando `ResizeObserver` para acompanhar pinch-to-zoom e rotação de tela) com `pointer-events: none` nos balões para não interferir no toque/scroll.
   - Converte as coordenadas normalizadas `[ymin, xmin, ymax, xmax]` (escala 0 a 1000) em porcentagens CSS (`top`, `left`, `width`, `height`).
   - Desenha cada balão com cor de fundo predominante, bordas arredondadas e algoritmo de auto-fit calibrado para telas mobile.
   - Adiciona botão flutuante thumb-friendly para alternar instantaneamente entre Original e Traduzido.

## 5. Contrato JSON da API de Visão

```json
{
  "bubbles": [
    {
      "box_2d": [120, 450, 260, 620],
      "translated_text": "Não pode ser... ele desviou!",
      "bg_color": "#FFFFFF",
      "text_color": "#111111"
    }
  ]
}
```

- `box_2d`: `[ymin, xmin, ymax, xmax]` em escala normalizada de `0` a `1000`.
- `bg_color` e `text_color`: códigos hexadecimais válidos (`#RRGGBB`).

## 6. Requisitos de Segurança, Privacidade e Código Limpo
- **Zero segredos no código ou logs:** API Key inserida em `options.html` e salva exclusivamente em `browser.storage.local`.
- **Prevenção de XSS:** Todo texto vindo da API inserido exclusivamente via `textContent`. Uso de `innerHTML` é proibido.
- **Validação de entrada:** Validar `box_2d` (4 números entre 0 e 1000 com `ymin < ymax` e `xmin < xmax`) e cores hexadecimais válidas antes de aplicar no DOM/CSS.
- **Menor privilégio:** `storage` e `activeTab`, `host_permissions` restritas à API Gemini + MangaDex/CDNs e `optional_host_permissions` sob demanda para outros sites; `browser_specific_settings.gecko` e `gecko_android`.
- **Resiliência:** Falhar silenciosamente em caso de erro ou rate limit sem quebrar a página, exibindo apenas um indicador discreto no toggle.
- **Código Limpo:** Funções pequenas e coesas, tipagem estrita e separação clara entre rede, domínio e DOM.

## 7. Critérios de Aceite do MVP
- [ ] `npm run build` compila sem erros de TypeScript.
- [ ] Extensão carrega corretamente em `about:debugging` no Firefox Desktop e Android.
- [ ] Tela `options.html` salva e recupera a API Key em `browser.storage.local`.
- [ ] Imagens grandes de mangá são detectadas, traduzidas e exibem balões posicionados corretamente durante scroll, rotação e zoom.
- [ ] Botão de toggle alterna instantaneamente entre imagem original e traduzida.
