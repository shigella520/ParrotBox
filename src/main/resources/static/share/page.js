// Public share page (/p/{token}). Per-page values come from server-rendered data-* attributes.
// Importing this module outside a browser (tests) does not touch the DOM.

const SYSTEM_READER_EVENT = "parrotbox:system-reader";
const POLL_INTERVAL_MS = 5000;
const POLL_LIMIT_MS = 15 * 60 * 1000;

export function formatTime(seconds) {
    const total = Math.max(0, Math.floor(seconds || 0));
    return Math.floor(total / 60) + ":" + String(total % 60).padStart(2, "0");
}

export function splitText(value) {
    const normalized = value.replace(/\s+/g, " ").trim();
    if (!normalized) {
        return [];
    }
    const sentences = normalized.match(/[^。！？!?；;]+[。！？!?；;]?/g) || [normalized];
    const result = [];
    let current = "";
    sentences.forEach((sentence) => {
        const text = sentence.trim();
        if (!text) {
            return;
        }
        if (text.length > 140) {
            if (current) {
                result.push(current);
                current = "";
            }
            for (let i = 0; i < text.length; i += 120) {
                result.push(text.slice(i, i + 120));
            }
            return;
        }
        const next = current ? current + " " + text : text;
        if (next.length > 160) {
            result.push(current);
            current = text;
        } else {
            current = next;
        }
    });
    if (current) {
        result.push(current);
    }
    return result;
}

export function initImageViewer() {
    const trigger = document.querySelector("[data-image-open]");
    const cover = document.querySelector("[data-cover]");
    const viewer = document.querySelector("[data-image-viewer]");
    const image = document.querySelector("[data-image-full]");
    const closeButton = document.querySelector("[data-image-close]");
    if (!trigger || !cover || !viewer || !image || !closeButton) {
        return;
    }
    let returnFocus = null;

    function open() {
        returnFocus = document.activeElement;
        image.src = cover.currentSrc || cover.src;
        image.alt = cover.alt || "封面";
        viewer.hidden = false;
        document.body.classList.add("image-viewer-open");
        closeButton.focus({preventScroll: true});
    }

    function close() {
        viewer.hidden = true;
        image.removeAttribute("src");
        document.body.classList.remove("image-viewer-open");
        if (returnFocus && typeof returnFocus.focus === "function") {
            returnFocus.focus({preventScroll: true});
        }
    }

    trigger.addEventListener("click", open);
    closeButton.addEventListener("click", close);
    viewer.addEventListener("click", (event) => {
        if (event.target === viewer || event.target.classList.contains("image-viewer-stage")) {
            close();
        }
    });
    document.addEventListener("keydown", (event) => {
        if (event.key === "Escape" && !viewer.hidden) {
            close();
        }
    });
}

function showSystemReader() {
    const systemRoot = document.querySelector("[data-reader]");
    if (systemRoot) {
        systemRoot.dataset.readerFallback = "true";
        window.dispatchEvent(new CustomEvent(SYSTEM_READER_EVENT));
    }
}

let audioPlayerReady = false;

export function initAudioPlayer() {
    const root = document.querySelector("[data-audio-reader]");
    const audio = root ? root.querySelector("[data-audio-element]") : null;
    if (!root || !audio || !root.dataset.audioSrc || audioPlayerReady) {
        return false;
    }
    audioPlayerReady = true;
    const action = root.querySelector('[data-audio-action="toggle"]');
    const status = root.querySelector("[data-audio-status]");
    const progress = root.querySelector("[data-audio-progress]");
    const time = root.querySelector("[data-audio-time]");
    const progressKey = "parrotbox.audioProgress:" + root.dataset.audioSrc;
    let restored = false;
    let lastSavedAt = 0;
    root.hidden = false;

    function setStatus(message, playing) {
        status.textContent = message;
        action.classList.toggle("is-playing", playing);
        action.setAttribute("aria-label", playing ? "暂停" : "播放");
    }

    function duration() {
        return Number.isFinite(audio.duration) && audio.duration > 0 ? audio.duration : 0;
    }

    function update() {
        const total = duration();
        const position = Math.min(total, Math.max(0, audio.currentTime || 0));
        progress.disabled = !total;
        progress.max = String(total);
        progress.value = String(position);
        progress.style.setProperty("--audio-progress", `${total ? position / total * 100 : 0}%`);
        const label = formatTime(position) + " / " + formatTime(total);
        time.textContent = label;
        progress.setAttribute("aria-valuetext", label);
    }

    function save(force = false) {
        if (!restored || !duration()) {
            return;
        }
        const now = Date.now();
        if (!force && now - lastSavedAt < 1000) {
            return;
        }
        lastSavedAt = now;
        try {
            if (audio.ended || audio.currentTime >= audio.duration) {
                localStorage.removeItem(progressKey);
            } else {
                localStorage.setItem(progressKey, String(audio.currentTime));
            }
        } catch (error) {
            // Storage may be unavailable; playback still works.
        }
    }

    function restore() {
        if (!restored && duration()) {
            try {
                const saved = Number(localStorage.getItem(progressKey));
                if (Number.isFinite(saved) && saved > 0 && saved < audio.duration) {
                    audio.currentTime = saved;
                    setStatus("已恢复上次的播放进度", false);
                }
            } catch (error) {
                // Ignore unavailable storage or an unseekable resource.
            }
            restored = true;
        }
        update();
    }

    function fail() {
        root.hidden = true;
        showSystemReader();
    }

    progress.addEventListener("input", () => {
        if (!duration()) {
            return;
        }
        audio.currentTime = Math.max(0, Math.min(audio.duration, Number(progress.value)));
        update();
        save(true);
    });
    action.addEventListener("click", async () => {
        if (audio.paused) {
            try {
                await audio.play();
            } catch (error) {
                if (error && error.name === "NotAllowedError") {
                    setStatus("请再点一次播放", false);
                } else {
                    fail();
                }
            }
        } else {
            audio.pause();
        }
    });
    audio.addEventListener("play", () => setStatus("正在播放", true));
    audio.addEventListener("pause", () => {
        setStatus(audio.ended ? "播放完成" : "已暂停", false);
        save(true);
    });
    audio.addEventListener("ended", () => {
        update();
        save(true);
        setStatus("播放完成", false);
    });
    audio.addEventListener("timeupdate", () => {
        update();
        save();
    });
    audio.addEventListener("seeked", () => save(true));
    audio.addEventListener("loadedmetadata", restore);
    audio.addEventListener("durationchange", restore);
    audio.addEventListener("error", fail);
    window.addEventListener("pagehide", () => save(true));
    document.addEventListener("visibilitychange", () => {
        if (document.visibilityState === "hidden") {
            save(true);
        }
    });
    restore();
    if (audio.error) {
        fail();
    }
    return true;
}

export function initSystemReader() {
    const root = document.querySelector("[data-reader]");
    const content = document.querySelector("[data-reader-content]");
    if (!root || !content || !("speechSynthesis" in window) || !("SpeechSynthesisUtterance" in window)) {
        return null;
    }
    const synth = window.speechSynthesis;
    const toggleButton = root.querySelector('[data-reader-action="toggle"]');
    const status = root.querySelector("[data-reader-status]");
    const progress = root.querySelector("[data-reader-progress]");
    const rateInput = root.querySelector("[data-reader-rate]");
    const voiceSelect = root.querySelector("[data-reader-voice]");
    const storageKey = "parrotbox.readerVoice";
    let voices = [];
    let chunks = [];
    let chunkIndex = 0;
    let stopRequested = false;

    window.addEventListener(SYSTEM_READER_EVENT, () => {
        root.hidden = false;
    });

    function speaking() {
        return synth.speaking || synth.paused;
    }

    function isChinese(voice) {
        return /^zh/i.test(voice.lang) || /Chinese|Mandarin|中文|普通话/i.test(voice.name);
    }

    function voiceId(voice) {
        return `${voice.name}||${voice.lang}`;
    }

    function populateVoices() {
        const all = synth.getVoices();
        if (!all.length) {
            return;
        }
        const chinese = all.filter(isChinese);
        voices = chinese.length ? chinese : all;
        let remembered = "";
        try {
            remembered = localStorage.getItem(storageKey) || "";
        } catch (error) {
            remembered = "";
        }
        const target = voiceSelect.value || remembered;
        voiceSelect.innerHTML = '<option value="">系统默认</option>';
        voices.forEach((voice) => {
            const option = document.createElement("option");
            option.value = voiceId(voice);
            option.textContent = `${voice.name} (${voice.lang || "默认"})`;
            voiceSelect.appendChild(option);
        });
        if (target && voices.some((voice) => voiceId(voice) === target)) {
            voiceSelect.value = target;
        }
    }

    function selectedVoice() {
        if (voiceSelect.value) {
            return voices.find((voice) => voiceId(voice) === voiceSelect.value) || null;
        }
        return voices.find(isChinese) || null;
    }

    function text() {
        return [document.querySelector("[data-reader-title]"), document.querySelector("[data-reader-description]"), content]
            .filter((node) => node && !node.hidden)
            .map((node) => node.innerText.trim())
            .filter(Boolean)
            .join("\n");
    }

    function setStatus(message, state) {
        status.textContent = message;
        toggleButton.classList.toggle("is-playing", state === "playing");
        toggleButton.setAttribute("aria-label", state === "playing" ? "暂停" : state === "paused" ? "继续" : "播放");
        progress.style.width = `${chunks.length ? Math.min(100, Math.round(chunkIndex / chunks.length * 100)) : 0}%`;
    }

    function play() {
        const next = splitText(text());
        if (!next.length) {
            setStatus("没有可朗读的正文", "idle");
            return;
        }
        stopRequested = true;
        synth.cancel();
        chunks = next;
        chunkIndex = 0;
        stopRequested = false;
        chunks.forEach((chunk, index) => {
            const utterance = new SpeechSynthesisUtterance(chunk);
            utterance.lang = "zh-CN";
            utterance.rate = Number(rateInput.value) || 1.2;
            const voice = selectedVoice();
            if (voice) {
                utterance.voice = voice;
                utterance.lang = voice.lang || "zh-CN";
            }
            utterance.onstart = () => {
                if (!stopRequested) {
                    chunkIndex = index;
                    setStatus(`朗读中 ${index + 1}/${chunks.length}`, "playing");
                }
            };
            utterance.onend = () => {
                if (!stopRequested && index >= chunks.length - 1) {
                    chunkIndex = chunks.length;
                    setStatus("朗读完成", "idle");
                }
            };
            utterance.onerror = () => {
                if (!stopRequested) {
                    setStatus("朗读被浏览器中断，请重试", "idle");
                }
            };
            synth.speak(utterance);
        });
        setStatus(`朗读中 1/${chunks.length}`, "playing");
    }

    function stop(message) {
        stopRequested = true;
        synth.cancel();
        setStatus(message, "idle");
    }

    toggleButton.addEventListener("click", () => {
        if (synth.speaking && !synth.paused) {
            synth.pause();
            setStatus("已暂停", "paused");
        } else if (synth.paused) {
            synth.resume();
            setStatus(`朗读中 ${Math.min(chunkIndex + 1, chunks.length)}/${chunks.length}`, "playing");
        } else {
            play();
        }
    });
    rateInput.addEventListener("change", () => {
        if (speaking()) {
            stop("语速已切换，请重新播放");
        }
    });
    voiceSelect.addEventListener("change", () => {
        try {
            localStorage.setItem(storageKey, voiceSelect.value);
        } catch (error) {
            // Storage can be unavailable in private browsing.
        }
        if (speaking()) {
            stop("音色已切换，请重新播放");
        }
    });
    window.addEventListener("beforeunload", () => {
        stopRequested = true;
        synth.cancel();
    });
    if ("onvoiceschanged" in synth) {
        synth.onvoiceschanged = populateVoices;
    }
    rateInput.value = (window.innerWidth || 1024) <= 520 ? "1.1" : "1.3";
    populateVoices();
    if (root.dataset.readerFallback === "true") {
        root.hidden = false;
    }
    return {speaking, hide: () => {
        if (!speaking()) {
            root.hidden = true;
        }
    }};
}

/** Applies a /status response to the page. Returns true while anything is still pending. */
export function applyStatus(state, reader) {
    const page = document.querySelector("[data-page]");
    const coverButton = document.querySelector("[data-image-open]");
    const cover = document.querySelector("[data-cover]");
    const placeholder = document.querySelector("[data-cover-placeholder]");
    if (page.dataset.coverPending === "true" && !state.cover.pending) {
        page.dataset.coverPending = "false";
        const show = () => {
            coverButton.hidden = false;
            placeholder.hidden = true;
        };
        cover.addEventListener("load", show, {once: true});
        cover.addEventListener("error", show, {once: true});
        cover.src = state.cover.url || "/default-cover.png";
    }
    if (page.dataset.audioPending === "true" && !state.audio.pending) {
        page.dataset.audioPending = "false";
        const note = document.querySelector("[data-audio-pending-note]");
        if (note) {
            note.hidden = true;
        }
        if (state.audio.url) {
            const root = document.querySelector("[data-audio-reader]");
            const audio = root.querySelector("[data-audio-element]");
            root.dataset.audioSrc = state.audio.url;
            audio.src = state.audio.url;
            if (reader) {
                reader.hide();
            }
            initAudioPlayer();
        } else {
            showSystemReader();
        }
    }
    return page.dataset.coverPending === "true" || page.dataset.audioPending === "true";
}

export function pollStatus(reader) {
    const page = document.querySelector("[data-page]");
    if (!page || (page.dataset.coverPending !== "true" && page.dataset.audioPending !== "true")) {
        return;
    }
    const started = Date.now();
    const tick = async () => {
        if (Date.now() - started > POLL_LIMIT_MS) {
            return;
        }
        try {
            const response = await fetch(page.dataset.statusUrl, {cache: "no-store", credentials: "omit"});
            if (response.ok && !applyStatus(await response.json(), reader)) {
                return;
            }
        } catch (error) {
            // Network hiccup; try again on the next tick.
        }
        window.setTimeout(tick, POLL_INTERVAL_MS);
    };
    window.setTimeout(tick, POLL_INTERVAL_MS);
}

export function initPage() {
    initImageViewer();
    const reader = initSystemReader();
    const page = document.querySelector("[data-page]");
    const hasAudio = initAudioPlayer();
    if (!hasAudio && page && page.dataset.audioPending !== "true") {
        showSystemReader();
    }
    pollStatus(reader);
}

if (typeof document !== "undefined") {
    initPage();
}
