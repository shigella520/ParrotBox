// ParrotBox admin UI. All server data is inserted with textContent/attributes, never as HTML.

const PAGE_SIZE = 20;
const STATUS_LABELS = {
    active: "有效", revoked: "已撤下", expired: "已过期",
    skipped: "未生成", pending: "排队中", generating: "生成中", ready: "完成", failed: "失败"
};

const state = {
    tab: "pages",
    offset: 0,
    total: 0,
    settings: null,
    current: null
};

const $ = (selector, root = document) => root.querySelector(selector);
const $$ = (selector, root = document) => Array.from(root.querySelectorAll(selector));

export function el(tag, attrs = {}, children = []) {
    const node = document.createElement(tag);
    Object.entries(attrs).forEach(([key, value]) => {
        if (value === null || value === undefined || value === false) {
            return;
        }
        if (key === "text") {
            node.textContent = value;
        } else if (key === "class") {
            node.className = value;
        } else if (key.startsWith("on")) {
            node.addEventListener(key.slice(2), value);
        } else {
            node.setAttribute(key, value === true ? "" : String(value));
        }
    });
    (Array.isArray(children) ? children : [children]).forEach((child) => {
        if (child !== null && child !== undefined && child !== false) {
            node.append(child instanceof Node ? child : document.createTextNode(String(child)));
        }
    });
    return node;
}

export function formatDate(iso) {
    if (!iso) {
        return "—";
    }
    const date = new Date(iso);
    const pad = (n) => String(n).padStart(2, "0");
    return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

function badge(status) {
    return el("span", {class: `badge ${status}`, text: STATUS_LABELS[status] || status});
}

class HttpError extends Error {
    constructor(status, message) {
        super(message);
        this.status = status;
    }
}

async function api(path, options = {}) {
    const init = {method: options.method || "GET", credentials: "same-origin", headers: {}};
    if (options.body !== undefined) {
        init.headers["Content-Type"] = "application/json";
        init.body = JSON.stringify(options.body);
    }
    const response = await fetch(path, init);
    if (response.status === 401) {
        show("login");
        throw new HttpError(401, "请先登录。");
    }
    if (response.status === 204) {
        return null;
    }
    const data = await response.json().catch(() => null);
    if (!response.ok) {
        throw new HttpError(response.status, (data && data.message) || `请求失败（${response.status}）`);
    }
    return data;
}

function show(view) {
    $$("[data-view]").forEach((node) => {
        node.hidden = node.dataset.view !== view;
    });
}

function selectTab(name) {
    state.tab = name;
    $$("[data-tab]").forEach((tab) => tab.setAttribute("aria-selected", String(tab.dataset.tab === name)));
    $$("[data-panel]").forEach((panel) => {
        panel.hidden = panel.dataset.panel !== name;
    });
    if (name === "pages") {
        loadPages();
    } else if (name === "clients") {
        loadClients();
    } else {
        loadSettings();
    }
}

// ---- Pages ----

async function loadPages() {
    const list = $("[data-page-list]");
    const params = new URLSearchParams({limit: String(PAGE_SIZE), offset: String(state.offset)});
    const status = $("[data-page-status]").value;
    const q = $("[data-page-search]").value.trim();
    if (status) {
        params.set("status", status);
    }
    if (q) {
        params.set("q", q);
    }
    try {
        const data = await api(`/api/admin/pages?${params}`);
        state.total = data.total;
        $("[data-page-total]").textContent = `共 ${data.total} 个分享页`;
        list.replaceChildren(...(data.pages.length ? data.pages.map(pageItem) : [el("div", {class: "empty", text: "还没有分享页"})]));
        $("[data-page-prev]").disabled = state.offset === 0;
        $("[data-page-next]").disabled = state.offset + PAGE_SIZE >= data.total;
    } catch (error) {
        if (error.status !== 401) {
            list.replaceChildren(el("div", {class: "empty", text: error.message}));
        }
    }
}

function pageItem(page) {
    return el("article", {class: "item"}, [
        el("img", {class: "item-thumb", src: (page.cover && page.cover.url) || "/default-cover.png", alt: "", loading: "lazy"}),
        el("div", {}, [
            el("p", {class: "item-title", text: page.title}),
            el("div", {class: "item-meta"}, [
                badge(page.status),
                el("span", {}, ["封面 ", badge(page.cover.status)]),
                el("span", {}, ["朗读 ", badge(page.narration.status)]),
                el("span", {text: page.client_name || "管理员/已删除的调用方"}),
                el("span", {text: `${page.view_count} 次访问`}),
                el("span", {text: formatDate(page.created_at)})
            ])
        ]),
        el("button", {class: "button", type: "button", text: "详情", onclick: () => openPage(page.id)})
    ]);
}

async function openPage(id) {
    const dialog = $("[data-page-dialog]");
    try {
        state.current = await api(`/api/admin/pages/${encodeURIComponent(id)}`);
        renderDetail();
        if (!dialog.open) {
            dialog.showModal();
        }
    } catch (error) {
        if (error.status !== 401) {
            window.alert(error.message);
        }
    }
}

function renderDetail() {
    const page = state.current;
    $("[data-detail-title]").textContent = page.title;
    const action = (label, handler, extra = "") => el("button", {class: `button ${extra}`, type: "button", text: label, onclick: handler});
    const assetRow = (label, asset) => [
        el("dt", {text: label}),
        el("dd", {}, [badge(asset.status), asset.error || asset.reason ? ` ${asset.error || asset.reason}` : "", asset.truncated ? "（正文过长，只朗读了前面部分）" : ""])
    ];
    const actions = [
        el("a", {class: "button", href: page.url, target: "_blank", rel: "noopener", text: "打开页面"}),
        action("复制链接", () => copy(page.url)),
        action("重新生成封面", () => pageAction("regenerate", {cover: true, narration: false}, "将重新调用生图接口（计费），确定吗？")),
        action("重新生成朗读", () => pageAction("regenerate", {cover: false, narration: true}, "将重新调用语音接口（计费），确定吗？")),
        page.status === "revoked"
            ? action("恢复", () => pageAction("restore"))
            : action("撤下", () => pageAction("revoke", undefined, "撤下后链接立即失效（可以再恢复），确定吗？"), "danger"),
        action("设置有效期", setExpiry),
        action("永久删除", deletePage, "danger")
    ];
    const children = [
        el("img", {class: "detail-cover", src: (page.cover && page.cover.url) || "/default-cover.png", alt: "封面"}),
        page.narration.url ? el("audio", {controls: true, preload: "none", src: page.narration.url}) : null,
        el("div", {class: "detail-actions"}, actions),
        el("dl", {class: "detail-grid"}, [
            el("dt", {text: "状态"}), el("dd", {}, [badge(page.status)]),
            el("dt", {text: "链接"}), el("dd", {}, [el("a", {href: page.url, target: "_blank", rel: "noopener", text: page.url})]),
            el("dt", {text: "页面 id"}), el("dd", {}, [el("code", {text: page.id})]),
            ...assetRow("封面", page.cover),
            ...assetRow("朗读", page.narration),
            el("dt", {text: "描述"}), el("dd", {text: page.description || "—"}),
            el("dt", {text: "来源"}), el("dd", {text: [page.source_name, page.source_url].filter(Boolean).join(" · ") || "—"}),
            el("dt", {text: "封面要求"}), el("dd", {text: page.image_style || "—"}),
            el("dt", {text: "调用方"}), el("dd", {text: page.client_name || "—"}),
            el("dt", {text: "访问次数"}), el("dd", {text: String(page.view_count)}),
            el("dt", {text: "创建时间"}), el("dd", {text: formatDate(page.created_at)}),
            el("dt", {text: "有效期至"}), el("dd", {text: page.expires_at ? formatDate(page.expires_at) : "永久"})
        ]),
        el("details", {}, [el("summary", {text: "正文 Markdown"}), el("pre", {class: "markdown", text: page.markdown})])
    ];
    $("[data-detail]").replaceChildren(...children.filter(Boolean));
}

async function pageAction(name, body, confirmText) {
    if (confirmText && !window.confirm(confirmText)) {
        return;
    }
    try {
        state.current = await api(`/api/admin/pages/${encodeURIComponent(state.current.id)}/${name}`, {method: "POST", body: body || {}});
        renderDetail();
        loadPages();
    } catch (error) {
        if (error.status !== 401) {
            window.alert(error.message);
        }
    }
}

async function setExpiry() {
    const value = window.prompt("从现在起有效多少天？填 0 表示永久有效。", "30");
    if (value === null) {
        return;
    }
    const days = Number(value);
    if (!Number.isInteger(days) || days < 0 || days > 3650) {
        window.alert("请填写 0 到 3650 之间的整数。");
        return;
    }
    await pageAction("expiry", {days});
}

async function deletePage() {
    if (!window.confirm("永久删除会同时删除封面和音频文件，不能恢复。确定吗？")) {
        return;
    }
    try {
        await api(`/api/admin/pages/${encodeURIComponent(state.current.id)}`, {method: "DELETE"});
        $("[data-page-dialog]").close();
        loadPages();
    } catch (error) {
        if (error.status !== 401) {
            window.alert(error.message);
        }
    }
}

// ---- Clients ----

async function loadClients() {
    const list = $("[data-client-list]");
    try {
        const clients = await api("/api/admin/clients");
        list.replaceChildren(...(clients.length ? clients.map(clientItem) : [el("div", {class: "empty", text: "还没有调用方"})]));
    } catch (error) {
        if (error.status !== 401) {
            list.replaceChildren(el("div", {class: "empty", text: error.message}));
        }
    }
}

function clientItem(client) {
    const toggle = async () => {
        try {
            await api(`/api/admin/clients/${client.id}`, {method: "PATCH", body: {enabled: !client.enabled}});
            loadClients();
        } catch (error) {
            window.alert(error.message);
        }
    };
    const remove = async () => {
        if (!window.confirm(`删除调用方“${client.name}”？它的密钥立即失效，已创建的分享页保留。`)) {
            return;
        }
        try {
            await api(`/api/admin/clients/${client.id}`, {method: "DELETE"});
            loadClients();
        } catch (error) {
            window.alert(error.message);
        }
    };
    return el("article", {class: "item client-item"}, [
        el("div", {}, [
            el("p", {class: "item-title", text: client.name}),
            el("div", {class: "item-meta"}, [
                el("span", {class: `badge ${client.enabled ? "active" : "revoked"}`, text: client.enabled ? "启用" : "已停用"}),
                el("code", {text: `${client.keyPrefix}…`}),
                el("span", {text: `${client.pageCount} 个分享页`}),
                el("span", {text: client.lastUsedAt ? `最近使用 ${formatDate(client.lastUsedAt)}` : "未使用"})
            ])
        ]),
        el("div", {class: "detail-actions"}, [
            el("button", {class: "button", type: "button", text: client.enabled ? "停用" : "启用", onclick: toggle}),
            el("button", {class: "button danger", type: "button", text: "删除", onclick: remove})
        ])
    ]);
}

async function createClient(event) {
    event.preventDefault();
    const form = event.currentTarget;
    try {
        const created = await api("/api/admin/clients", {method: "POST", body: {name: form.name.value}});
        form.reset();
        $("[data-client-key-value]").textContent = created.key;
        $("[data-client-key]").hidden = false;
        loadClients();
    } catch (error) {
        if (error.status !== 401) {
            window.alert(error.message);
        }
    }
}

// ---- Settings ----

async function loadSettings() {
    try {
        state.settings = await api("/api/admin/settings");
        fill("image", state.settings.image);
        renderChannels("image", state.settings.imageChannels || []);
        renderChannels("audio", state.settings.audioChannels || []);
        fill("general", state.settings.general);
    } catch (error) {
        if (error.status !== 401) {
            window.alert(error.message);
        }
    }
}

function fill(name, values) {
    fillForm($(`[data-settings-form="${name}"]`), values);
}

function fillForm(form, values) {
    Object.entries(values).forEach(([key, value]) => {
        const input = form.elements.namedItem(key);
        if (!input) {
            return;
        }
        if (input.type === "checkbox") {
            input.checked = Boolean(value);
        } else if (input.type !== "password") {
            input.value = value === null || value === undefined ? "" : String(value);
            // A saved value that is no longer offered (e.g. size "auto") falls back to the first option.
            if (input.tagName === "SELECT" && input.selectedIndex < 0) {
                input.selectedIndex = 0;
            }
        }
    });
    const keyInput = $("[data-key-input]", form);
    if (keyInput) {
        keyInput.value = "";
        keyInput.placeholder = values.apiKeyConfigured ? "已保存（留空则保持不变）" : "未设置";
        $("[data-clear-key]", form).hidden = !values.apiKeyConfigured;
        form.elements.namedItem("clearApiKey").checked = false;
    }
}

export function collect(form) {
    const values = {};
    Array.from(form.elements).forEach((input) => {
        if (!input.name || input.name === "clearApiKey") {
            return;
        }
        if (input.type === "checkbox") {
            values[input.name] = input.checked;
        } else if (input.type === "number") {
            values[input.name] = input.value === "" ? 0 : Number(input.value);
        } else {
            values[input.name] = input.value;
        }
    });
    return values;
}

function setStatus(form, message, kind) {
    const node = $("[data-form-status]", form);
    node.textContent = message;
    node.className = `status ${kind || ""}`;
}

async function saveSettings(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const name = form.dataset.settingsForm;
    const clear = form.elements.namedItem("clearApiKey");
    setStatus(form, "保存中…");
    try {
        const saved = await api(`/api/admin/settings/${name}`, {
            method: "PUT",
            body: {settings: collect(form), clearApiKey: Boolean(clear && clear.checked)}
        });
        fill(name, saved);
        setStatus(form, "已保存", "ok");
    } catch (error) {
        setStatus(form, error.message, "fail");
    }
}

// ---- Channels (narration and cover) ----

const PROVIDER_DEFAULTS = {
    OPENAI_COMPATIBLE: {baseUrl: "", endpointPath: "/v1/audio/speech", model: "", outputFormat: "mp3", style: ""},
    MIMO_TTS: {baseUrl: "https://api.xiaomimimo.com", endpointPath: "/v1/chat/completions", model: "mimo-v2.5-tts", outputFormat: "wav", style: ""},
    DASHSCOPE_QWEN_TTS: {baseUrl: "https://dashscope.aliyuncs.com", endpointPath: "/api/v1/services/aigc/multimodal-generation/generation", model: "qwen3-tts-flash", outputFormat: "wav", style: "Chinese"},
    DASHSCOPE_QWEN_AUDIO_TTS: {baseUrl: "https://dashscope.aliyuncs.com", endpointPath: "/api/v1/services/audio/tts/SpeechSynthesizer", model: "qwen-audio-3.1-tts-flash", outputFormat: "wav", style: ""}
};

/**
 * Per-kind differences between the narration and cover channel lists. Narration channels carry a full provider
 * configuration under `settings`; cover channels are flat and share size, prompts etc. with the cover form.
 */
const CHANNEL_KINDS = {
    audio: {
        endpoint: "/api/admin/settings/audio-channels",
        fill(form, channel) {
            fillForm(form, channel.settings || {});
            form.elements.namedItem("name").value = channel.name || "";
        },
        payload(form) {
            const settings = collect(form);
            delete settings.name;
            return {id: form.dataset.channelId || null, name: form.elements.namedItem("name").value, settings,
                clearApiKey: form.elements.namedItem("clearApiKey").checked};
        },
        blank: () => ({id: "", name: "新渠道", settings: {enabled: false, providerType: "OPENAI_COMPATIBLE",
            ...PROVIDER_DEFAULTS.OPENAI_COMPATIBLE, voice: "", speed: 1, pitch: 0, requestTimeoutSeconds: 120,
            maxChars: 8000, apiKeyConfigured: false}}),
        setup(form) {
            form.elements.namedItem("providerType").addEventListener("change", applyProviderDefaults);
        },
        test: {path: "/api/admin/settings/audio/test", busy: "合成中…", note: "试听不会保存设置",
            body: (form) => {
                const {id, settings} = CHANNEL_KINDS.audio.payload(form);
                return {channelId: id, settings};
            }}
    },
    image: {
        endpoint: "/api/admin/settings/image-channels",
        fill(form, channel) {
            fillForm(form, channel);
        },
        payload(form) {
            return {id: form.dataset.channelId || null, ...collect(form),
                clearApiKey: form.elements.namedItem("clearApiKey").checked};
        },
        blank: () => ({id: "", name: "新渠道", enabled: false, baseUrl: "", endpointPath: "/v1/images/generations",
            model: "", apiKeyConfigured: false}),
        setup() {
        },
        test: {path: "/api/admin/settings/image/test", busy: "生成中，可能需要一两分钟…", note: "测试不会保存设置",
            // The shared settings as currently shown (size, prompts…) plus this channel.
            body: (form) => {
                const {id, ...channel} = CHANNEL_KINDS.image.payload(form);
                delete channel.clearApiKey;
                return {channelId: id, channel, settings: collect($('[data-settings-form="image"]'))};
            }}
    }
};

function channelPanel(kind) {
    return $(`[data-panel="${kind}"]`);
}

function channelForms(kind) {
    return $$("[data-channel-list] [data-channel]", channelPanel(kind));
}

function renderChannels(kind, channels) {
    $("[data-channel-list]", channelPanel(kind)).replaceChildren(...channels.map((channel) => channelForm(kind, channel)));
    updateChannelRanks(kind);
    setChannelStatus(kind, "");
}

function channelForm(kind, channel) {
    const spec = CHANNEL_KINDS[kind];
    const fragment = $("[data-channel-template]", channelPanel(kind)).content.cloneNode(true);
    const form = $("[data-channel]", fragment);
    form.dataset.channelId = channel.id || "";
    spec.fill(form, channel);
    spec.setup(form);
    form.addEventListener("submit", (event) => event.preventDefault());
    form.elements.namedItem("enabled").addEventListener("change", () => updateChannelRanks(kind));
    $("[data-channel-test]", form).addEventListener("click", () => testChannel(kind, form));
    $("[data-channel-remove]", form).addEventListener("click", () => {
        if (window.confirm("删除这个渠道？保存后生效。")) {
            form.remove();
            updateChannelRanks(kind);
            setChannelStatus(kind, "有未保存的修改");
        }
    });
    $$("[data-move]", form).forEach((button) => button.addEventListener("click", () => {
        const forms = channelForms(kind);
        const target = forms[forms.indexOf(form) + Number(button.dataset.move)];
        if (target) {
            Number(button.dataset.move) < 0 ? target.before(form) : target.after(form);
            updateChannelRanks(kind);
            setChannelStatus(kind, "有未保存的修改");
            // At the top or bottom this button becomes disabled; keep focus on the card's other move button.
            (button.disabled ? $(`[data-move="${-Number(button.dataset.move)}"]`, form) : button).focus();
        }
    }));
    return form;
}

/** Badge per channel: the first enabled one is in use, later enabled ones are fallbacks. */
export function channelRanks(enabledFlags) {
    let backup = 0;
    let current = false;
    return enabledFlags.map((enabled) => {
        if (!enabled) {
            return {label: "未启用", kind: "off"};
        }
        if (!current) {
            current = true;
            return {label: "当前使用", kind: "current"};
        }
        backup += 1;
        return {label: `备用 ${backup}`, kind: "backup"};
    });
}

function updateChannelRanks(kind) {
    const forms = channelForms(kind);
    const ranks = channelRanks(forms.map((form) => form.elements.namedItem("enabled").checked));
    forms.forEach((form, index) => {
        const badge = $("[data-channel-rank]", form);
        badge.textContent = ranks[index].label;
        badge.className = `badge ${ranks[index].kind}`;
        $('[data-move="-1"]', form).disabled = index === 0;
        $('[data-move="1"]', form).disabled = index === forms.length - 1;
    });
}

function setChannelStatus(kind, message, statusKind) {
    const node = $("[data-channel-status]", channelPanel(kind));
    node.textContent = message;
    node.className = `status ${statusKind || ""}`;
}

function addChannel(kind) {
    const form = channelForm(kind, CHANNEL_KINDS[kind].blank());
    $("[data-channel-list]", channelPanel(kind)).append(form);
    updateChannelRanks(kind);
    setChannelStatus(kind, "有未保存的修改");
    form.elements.namedItem("name").focus();
    form.elements.namedItem("name").select();
}

async function saveChannels(kind) {
    const forms = channelForms(kind);
    const invalid = forms.find((form) => !form.reportValidity());
    if (invalid) {
        return;
    }
    setChannelStatus(kind, "保存中…");
    try {
        const saved = await api(CHANNEL_KINDS[kind].endpoint, {
            method: "PUT",
            body: {channels: forms.map((form) => CHANNEL_KINDS[kind].payload(form))}
        });
        renderChannels(kind, saved);
        setChannelStatus(kind, "已保存", "ok");
    } catch (error) {
        setChannelStatus(kind, error.message, "fail");
    }
}

async function testChannel(kind, form) {
    const test = CHANNEL_KINDS[kind].test;
    const output = $("[data-test-output]", form);
    const button = $("[data-channel-test]", form);
    button.disabled = true;
    output.hidden = true;
    setStatus(form, test.busy);
    try {
        const result = await api(test.path, {method: "POST", body: test.body(form)});
        const seconds = (result.durationMs / 1000).toFixed(1);
        if (result.ok) {
            output.src = result.dataUrl;
            output.hidden = false;
            setStatus(form, `成功，用时 ${seconds} 秒（${test.note}）`, "ok");
        } else {
            setStatus(form, `失败：${result.message}`, "fail");
        }
    } catch (error) {
        setStatus(form, error.message, "fail");
    } finally {
        button.disabled = false;
    }
}

function applyProviderDefaults(event) {
    const form = event.currentTarget.form;
    const next = PROVIDER_DEFAULTS[event.currentTarget.value];
    const known = Object.values(PROVIDER_DEFAULTS);
    ["baseUrl", "endpointPath", "model", "style"].forEach((name) => {
        const input = form.elements.namedItem(name);
        // Replace only values the user has not customised.
        if (input.value === "" || known.some((defaults) => defaults[name] === input.value)) {
            input.value = next[name];
        }
    });
    form.elements.namedItem("outputFormat").value = next.outputFormat;
}

async function copy(text) {
    try {
        await navigator.clipboard.writeText(text);
    } catch (error) {
        window.prompt("复制下面的内容：", text);
    }
}

// ---- Boot ----

async function login(event) {
    event.preventDefault();
    const form = event.currentTarget;
    const error = $("[data-login-error]");
    error.hidden = true;
    try {
        await api("/api/admin/login", {method: "POST", body: {password: form.password.value}});
        form.reset();
        show("main");
        selectTab(state.tab);
    } catch (failure) {
        error.textContent = failure.status === 403 ? "密码不对" : failure.message;
        error.hidden = false;
    }
}

function bind() {
    $("[data-login-form]").addEventListener("submit", login);
    $("[data-logout]").addEventListener("click", async () => {
        await api("/api/admin/logout", {method: "POST", body: {}}).catch(() => null);
        show("login");
    });
    $$("[data-tab]").forEach((tab) => tab.addEventListener("click", () => selectTab(tab.dataset.tab)));
    $("[data-page-status]").addEventListener("change", () => {
        state.offset = 0;
        loadPages();
    });
    let searchTimer;
    $("[data-page-search]").addEventListener("input", () => {
        clearTimeout(searchTimer);
        searchTimer = setTimeout(() => {
            state.offset = 0;
            loadPages();
        }, 300);
    });
    $("[data-page-refresh]").addEventListener("click", loadPages);
    $("[data-page-prev]").addEventListener("click", () => {
        state.offset = Math.max(0, state.offset - PAGE_SIZE);
        loadPages();
    });
    $("[data-page-next]").addEventListener("click", () => {
        state.offset += PAGE_SIZE;
        loadPages();
    });
    $("[data-dialog-close]").addEventListener("click", () => $("[data-page-dialog]").close());
    $("[data-client-form]").addEventListener("submit", createClient);
    $("[data-copy-key]").addEventListener("click", () => copy($("[data-client-key-value]").textContent));
    $$("[data-settings-form]").forEach((form) => form.addEventListener("submit", saveSettings));
    Object.keys(CHANNEL_KINDS).forEach((kind) => {
        $("[data-channel-add]", channelPanel(kind)).addEventListener("click", () => addChannel(kind));
        $("[data-channel-save]", channelPanel(kind)).addEventListener("click", () => saveChannels(kind));
    });
}

async function boot() {
    bind();
    const session = await fetch("/api/admin/session", {credentials: "same-origin"}).then((r) => r.json());
    if (!session.enabled) {
        show("disabled");
    } else if (!session.authenticated) {
        show("login");
    } else {
        show("main");
        selectTab("pages");
    }
}

if (typeof document !== "undefined" && document.querySelector("[data-app]")) {
    boot();
}
