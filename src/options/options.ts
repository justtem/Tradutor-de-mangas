import {
  EXTRA_SITES_ORIGIN_PATTERN,
  STORAGE_KEY_SETTINGS,
  isValidApiKeyInput,
  sanitizeSettings,
  type ExtensionSettings,
  type GeminiModel,
  type SourceLanguage,
  type TargetLanguage,
  type ThinkingMode,
} from "../types/translation";

interface OptionsDomElements {
  readonly form: HTMLFormElement;
  readonly enabledInput: HTMLInputElement;
  readonly apiKeyInput: HTMLInputElement;
  readonly toggleKeyBtn: HTMLButtonElement;
  readonly clearKeyBtn: HTMLButtonElement;
  readonly sourceLanguageSelect: HTMLSelectElement;
  readonly targetLanguageSelect: HTMLSelectElement;
  readonly modelSelect: HTMLSelectElement;
  readonly thinkingModeSelect: HTMLSelectElement;
  readonly extraSitesStatus: HTMLElement;
  readonly extraSitesBtn: HTMLButtonElement;
  readonly statusMessage: HTMLElement;
}

type StatusTone = "neutral" | "success" | "error";

function requireElement<T extends HTMLElement>(id: string): T {
  const element = document.getElementById(id);
  if (element === null) {
    throw new Error(`Elemento obrigatório ausente na página de opções: #${id}`);
  }
  return element as T;
}

function getDomElements(): OptionsDomElements {
  return {
    form: requireElement<HTMLFormElement>("settings-form"),
    enabledInput: requireElement<HTMLInputElement>("enabled-input"),
    apiKeyInput: requireElement<HTMLInputElement>("api-key-input"),
    toggleKeyBtn: requireElement<HTMLButtonElement>("toggle-key-btn"),
    clearKeyBtn: requireElement<HTMLButtonElement>("clear-key-btn"),
    sourceLanguageSelect: requireElement<HTMLSelectElement>("source-language-select"),
    targetLanguageSelect: requireElement<HTMLSelectElement>("target-language-select"),
    modelSelect: requireElement<HTMLSelectElement>("model-select"),
    thinkingModeSelect: requireElement<HTMLSelectElement>("thinking-mode-select"),
    extraSitesStatus: requireElement<HTMLElement>("extra-sites-status"),
    extraSitesBtn: requireElement<HTMLButtonElement>("extra-sites-btn"),
    statusMessage: requireElement<HTMLElement>("status-message"),
  };
}

function setStatus(
  statusElement: HTMLElement,
  message: string,
  tone: StatusTone = "neutral",
): void {
  statusElement.dataset.tone = tone;
  statusElement.textContent = message;
}

async function loadSettings(): Promise<ExtensionSettings> {
  const stored = await browser.storage.local.get(STORAGE_KEY_SETTINGS);
  return sanitizeSettings(stored[STORAGE_KEY_SETTINGS]);
}

async function saveSettings(settings: ExtensionSettings): Promise<void> {
  await browser.storage.local.set({
    [STORAGE_KEY_SETTINGS]: settings,
  });
}

function populateForm(dom: OptionsDomElements, settings: ExtensionSettings): void {
  dom.enabledInput.checked = settings.enabled;
  dom.apiKeyInput.value = settings.apiKey;
  dom.sourceLanguageSelect.value = settings.sourceLanguage;
  dom.targetLanguageSelect.value = settings.targetLanguage;
  dom.modelSelect.value = settings.model;
  dom.thinkingModeSelect.value = settings.thinkingMode;
}

function readSettingsFromForm(dom: OptionsDomElements): ExtensionSettings {
  return sanitizeSettings({
    apiKey: dom.apiKeyInput.value.trim(),
    enabled: dom.enabledInput.checked,
    sourceLanguage: dom.sourceLanguageSelect.value as SourceLanguage,
    targetLanguage: dom.targetLanguageSelect.value as TargetLanguage,
    model: dom.modelSelect.value as GeminiModel,
    thinkingMode: dom.thinkingModeSelect.value as ThinkingMode,
  });
}

async function refreshExtraSitesPermission(dom: OptionsDomElements): Promise<boolean> {
  try {
    const granted = await browser.permissions.contains({
      origins: [EXTRA_SITES_ORIGIN_PATTERN],
    });

    dom.extraSitesStatus.textContent = granted
      ? "Outros sites HTTPS: liberados"
      : "Somente MangaDex ativo";
    dom.extraSitesBtn.textContent = granted
      ? "Revogar outros sites"
      : "Liberar outros sites HTTPS";

    return granted;
  } catch {
    dom.extraSitesStatus.textContent = "Permissão opcional indisponível";
    dom.extraSitesBtn.disabled = true;
    return false;
  }
}

async function toggleExtraSitesPermission(dom: OptionsDomElements): Promise<void> {
  try {
    const currentlyGranted = await browser.permissions.contains({
      origins: [EXTRA_SITES_ORIGIN_PATTERN],
    });

    if (currentlyGranted) {
      await browser.permissions.remove({
        origins: [EXTRA_SITES_ORIGIN_PATTERN],
      });
      await refreshExtraSitesPermission(dom);
      setStatus(dom.statusMessage, "Acesso a outros sites revogado.", "success");
      return;
    }

    const approved = await browser.permissions.request({
      origins: [EXTRA_SITES_ORIGIN_PATTERN],
    });

    await refreshExtraSitesPermission(dom);
    setStatus(
      dom.statusMessage,
      approved
        ? "Acesso para outros sites HTTPS concedido."
        : "Permissão adicional não concedida.",
      approved ? "success" : "neutral",
    );
  } catch {
    setStatus(
      dom.statusMessage,
      "Não foi possível alterar as permissões de site neste navegador.",
      "error",
    );
  }
}

function bindEvents(dom: OptionsDomElements): void {
  dom.toggleKeyBtn.addEventListener("click", () => {
    const isHidden = dom.apiKeyInput.type === "password";
    dom.apiKeyInput.type = isHidden ? "text" : "password";
    dom.toggleKeyBtn.setAttribute("aria-pressed", String(isHidden));
    dom.toggleKeyBtn.textContent = isHidden ? "Ocultar" : "Mostrar";
  });

  dom.clearKeyBtn.addEventListener("click", async () => {
    try {
      dom.apiKeyInput.value = "";
      const updated = readSettingsFromForm(dom);
      await saveSettings(updated);
      setStatus(dom.statusMessage, "Chave removida do armazenamento local.", "success");
    } catch {
      setStatus(dom.statusMessage, "Erro ao remover a chave salva.", "error");
    }
  });

  dom.extraSitesBtn.addEventListener("click", () => {
    void toggleExtraSitesPermission(dom);
  });

  dom.form.addEventListener("submit", async (event) => {
    event.preventDefault();

    const rawApiKey = dom.apiKeyInput.value.trim();
    if (!isValidApiKeyInput(rawApiKey)) {
      setStatus(
        dom.statusMessage,
        "Formato de API Key inválido. Verifique se não há espaços extras.",
        "error",
      );
      dom.apiKeyInput.focus();
      return;
    }

    try {
      const settings = readSettingsFromForm(dom);
      await saveSettings(settings);
      setStatus(dom.statusMessage, "Configurações salvas localmente.", "success");
    } catch {
      setStatus(dom.statusMessage, "Falha ao salvar as configurações.", "error");
    }
  });
}

async function initOptionsPage(): Promise<void> {
  const dom = getDomElements();
  bindEvents(dom);

  try {
    const settings = await loadSettings();
    populateForm(dom, settings);
  } catch {
    setStatus(dom.statusMessage, "Não foi possível carregar as configurações salvas.", "error");
  }

  await refreshExtraSitesPermission(dom);
}

void initOptionsPage();
