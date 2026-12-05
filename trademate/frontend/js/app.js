// TradeMate phone app. Plain JavaScript, no build step.
// Talks only to its own server (/api/...). No API keys ever exist on the phone.
(function () {
  "use strict";

  const $ = (sel, root = document) => root.querySelector(sel);
  const $$ = (sel, root = document) => Array.from(root.querySelectorAll(sel));

  const state = {
    lang: localGet("lang") || "ar",
    conversationId: null,
    mode: "analysis",
    image: null,            // Blob of the compressed screenshot to send
    busy: false,
    lockMinutes: 5,
    hiddenAt: 0,
    settings: null,
  };

  // ---------- small helpers ----------
  function localGet(k) { try { return localStorage.getItem(k); } catch (_) { return null; } }
  function localSet(k, v) { try { localStorage.setItem(k, v); } catch (_) { /* private mode */ } }
  const t = (key) => (I18N[state.lang] && I18N[state.lang][key]) ?? I18N.en[key] ?? key;
  function esc(s) { const d = document.createElement("div"); d.textContent = s ?? ""; return d.innerHTML; }
  function toast(msg, ms = 3500) {
    const el = $("#toast"); el.textContent = msg; el.hidden = false;
    clearTimeout(toast._t); toast._t = setTimeout(() => { el.hidden = true; }, ms);
  }
  function fmtMoney(v) { return Number(v).toLocaleString("en-US", { maximumFractionDigits: 2 }); }
  function fmtCost(v) { return "$" + Number(v || 0).toFixed(Number(v) < 1 ? 4 : 2); }

  // ---------- API ----------
  class ApiError extends Error { constructor(status, detail) { super(detail); this.status = status; } }

  async function api(path, opts = {}) {
    const init = { method: opts.method || "GET", headers: { "x-trademate": "1" }, credentials: "same-origin" };
    if (opts.json !== undefined) { init.headers["content-type"] = "application/json"; init.body = JSON.stringify(opts.json); }
    if (opts.form) init.body = opts.form;
    let res;
    try { res = await fetch(path, init); } catch (_) { throw new ApiError(0, t("network_error")); }
    let body = null;
    try { body = await res.json(); } catch (_) { /* empty */ }
    if (!res.ok) {
      const detail = body && typeof body.detail === "string" ? body.detail : `Error ${res.status}`;
      if (res.status === 401 && !opts.authCall) {
        if (detail === "locked") showScreen("lock"); else showScreen("login");
      }
      throw new ApiError(res.status, detail);
    }
    return body;
  }

  // ---------- language ----------
  function applyLang() {
    const html = document.documentElement;
    html.lang = state.lang; html.dir = state.lang === "ar" ? "rtl" : "ltr";
    $$("[data-i18n]").forEach(el => { el.textContent = t(el.dataset.i18n); });
    $$("[data-i18n-ph]").forEach(el => { el.placeholder = t(el.dataset.i18nPh); });
    $$("[data-i18n-label]").forEach(el => { el.setAttribute("aria-label", t(el.dataset.i18nLabel)); el.title = t(el.dataset.i18nLabel); });
    renderSuggestions();
  }
  function toggleLang() {
    state.lang = state.lang === "ar" ? "en" : "ar";
    localSet("lang", state.lang);
    applyLang();
    api("/api/settings", { method: "PUT", json: { language: state.lang } }).catch(() => {});
    if (!$("#tab-settings").hidden) loadSettings();
  }

  // ---------- screens ----------
  function showScreen(name) {
    $("#screen-login").hidden = name !== "login";
    $("#screen-lock").hidden = name !== "lock";
    $("#screen-app").hidden = name !== "app";
    if (name === "lock") setTimeout(() => $("#unlock-form [name=pin]").focus(), 50);
  }

  async function boot() {
    applyLang();
    if ("serviceWorker" in navigator) navigator.serviceWorker.register("sw.js").catch(() => {});
    try {
      const s = await api("/api/session", { authCall: true });
      state.lockMinutes = s.pin_lock_minutes || 5;
      if (s.state === "ok") return enterApp();
      showScreen(s.state === "locked" ? "lock" : "login");
    } catch (e) { showScreen("login"); $("#login-error").textContent = e.message; }
  }

  async function enterApp() {
    showScreen("app");
    loadSymbols();
    try {
      state.settings = await api("/api/settings");
      if (state.settings.language && state.settings.language !== state.lang && !localGet("lang")) {
        state.lang = state.settings.language; applyLang();
      }
      updateSubtitle();
    } catch (_) { /* shown when needed */ }
    const lastId = Number(localGet("conversation")) || null;
    if (lastId) openConversation(lastId).catch(() => newChat()); else newChat();
    if (location.hash.length > 1) switchTab(location.hash.slice(1));
  }

  // Lock when the app was in the background longer than the lock time
  document.addEventListener("visibilitychange", () => {
    if (document.hidden) { state.hiddenAt = Date.now(); return; }
    if (state.hiddenAt && Date.now() - state.hiddenAt > state.lockMinutes * 60000 && !$("#screen-app").hidden) {
      api("/api/lock", { method: "POST", authCall: true }).finally(() => showScreen("lock"));
    }
  });

  $("#login-form").addEventListener("submit", async (ev) => {
    ev.preventDefault();
    const f = ev.target; $("#login-error").textContent = "";
    try {
      await api("/api/login", { method: "POST", json: { password: f.password.value, pin: f.pin.value }, authCall: true });
      f.reset(); enterApp();
    } catch (e) { $("#login-error").textContent = e.message; }
  });

  $("#unlock-form").addEventListener("submit", async (ev) => {
    ev.preventDefault();
    const f = ev.target; $("#unlock-error").textContent = "";
    try {
      await api("/api/unlock", { method: "POST", json: { pin: f.pin.value }, authCall: true });
      f.reset();
      if (!state.settings) enterApp(); else showScreen("app");
    } catch (e) {
      f.reset(); $("#unlock-error").textContent = e.message;
      if (e.status === 401 && /password|كلمة/i.test(e.message)) setTimeout(() => showScreen("login"), 1500);
    }
  });

  $$(".lang-toggle").forEach(b => b.addEventListener("click", toggleLang));

  // ---------- tabs ----------
  const TABS = ["chat", "alerts", "market", "settings"];
  let alertsTimer = null;
  function switchTab(name) {
    if (!TABS.includes(name)) name = "chat";
    $$(".tabbar button").forEach(b => b.classList.toggle("active", b.dataset.tab === name));
    TABS.forEach(n => { $("#tab-" + n).hidden = n !== name; });
    $("#btn-new").hidden = $("#btn-history").hidden = $("#top-sub").hidden = name !== "chat";
    if (name === "settings") loadSettings();
    clearInterval(alertsTimer);
    if (name === "alerts") { loadAlerts(); alertsTimer = setInterval(loadAlerts, 30000); }
    if (name !== "chat") $("#top-title").textContent = t("tab_" + name);
    else updateTitle();
  }
  $$(".tabbar button").forEach(btn => btn.addEventListener("click", () => {
    history.replaceState(null, "", btn.dataset.tab === "chat" ? location.pathname : "#" + btn.dataset.tab);
    switchTab(btn.dataset.tab);
  }));
  // Notification taps open "/#alerts"
  window.addEventListener("hashchange", () => { if (!$("#screen-app").hidden) switchTab(location.hash.slice(1)); });

  function updateSubtitle() {
    const s = state.settings;
    const sub = $("#top-sub");
    if (!s) { sub.textContent = ""; return; }
    const mode = state.mode === "quick" ? t("mode_quick") : t("mode_analysis");
    sub.textContent = mode + (s.market.mock ? " · " + t("mock_data") : " · " + s.market.provider.toUpperCase());
  }
  let currentTitle = "";
  function updateTitle() { $("#top-title").textContent = currentTitle || "TradeMate"; }

  // ---------- chat ----------
  function renderSuggestions() {
    const box = $("#suggestions"); if (!box) return;
    box.innerHTML = "";
    (t("suggestions") || []).forEach(s => {
      const b = document.createElement("button"); b.type = "button"; b.textContent = s;
      b.addEventListener("click", () => { $("#input").value = s; sendMessage(); });
      box.appendChild(b);
    });
  }

  $$(".mode-btn").forEach(b => b.addEventListener("click", () => {
    state.mode = b.dataset.mode;
    $$(".mode-btn").forEach(x => x.classList.toggle("active", x === b));
    updateSubtitle();
  }));

  function newChat() {
    state.conversationId = null; currentTitle = ""; localSet("conversation", "");
    $("#messages").innerHTML = ""; $("#messages").hidden = true; $("#empty-chat").hidden = false;
    updateTitle(); updateSubtitle();
  }
  $("#btn-new").addEventListener("click", () => { if (!state.busy) newChat(); });

  function toolChips(tools) {
    if (!tools || !tools.length) return "";
    return tools.map(x => {
      const args = [x.input.symbol, x.input.timeframe].filter(Boolean).join(" ");
      return `<span class="chip${x.ok ? "" : " bad"}">${esc(x.name)}${args ? " " + esc(args) : ""}</span>`;
    }).join("");
  }

  function addMessage(m) {
    $("#empty-chat").hidden = true; $("#messages").hidden = false;
    const el = document.createElement("div");
    el.className = "msg " + m.role + (m.error ? " error" : "");
    let html = "";
    if (m.imageUrl) html += `<img class="shot" alt="" src="${esc(m.imageUrl)}">`;
    if (m.role === "assistant" && !m.error) html += renderMarkdown(m.text);
    else html += m.text ? `<p dir="auto">${esc(m.text).replace(/\n/g, "<br>")}</p>` : "";
    if (m.role === "assistant" && !m.error && (m.tools?.length || m.cost)) {
      html += `<div class="meta">${toolChips(m.tools)}${m.cost ? `<span>${t("answer_cost")}: ${fmtCost(m.cost)}</span>` : ""}</div>`;
    }
    el.innerHTML = html;
    $("#messages").appendChild(el);
    el.scrollIntoView({ block: "end" });
    return el;
  }

  async function openConversation(id) {
    const conv = await api("/api/conversations/" + id);
    state.conversationId = conv.id; state.mode = conv.mode; currentTitle = conv.title || "";
    localSet("conversation", String(conv.id));
    $("#messages").innerHTML = "";
    if (!conv.messages.length) { newChat(); return; }
    conv.messages.forEach(m => addMessage({
      role: m.role, text: m.text, tools: m.tools_json ? JSON.parse(m.tools_json) : [],
      cost: m.cost_usd, imageUrl: m.image ? "/api/uploads/" + encodeURIComponent(m.image) : null,
    }));
    updateTitle(); updateSubtitle();
  }

  async function sendMessage() {
    if (state.busy) return;
    const input = $("#input");
    const text = input.value.trim();
    if (!text && !state.image) return;
    state.busy = true; $("#btn-send").disabled = true;
    stopVoice();

    const imageUrl = state.image ? URL.createObjectURL(state.image) : null;
    addMessage({ role: "user", text, imageUrl });
    const form = new FormData();
    form.append("text", text);
    form.append("mode", state.mode);
    if (state.conversationId) form.append("conversation_id", state.conversationId);
    if (state.image) form.append("image", state.image, "chart.jpg");
    input.value = ""; autoGrow(); clearAttachment();

    const typing = document.createElement("div");
    typing.className = "msg assistant typing";
    typing.innerHTML = `<span class="dots"><span></span><span></span><span></span></span><span>${t("thinking")}</span>`;
    $("#messages").appendChild(typing); typing.scrollIntoView({ block: "end" });

    try {
      const r = await api("/api/chat", { method: "POST", form });
      typing.remove();
      const isNew = !state.conversationId;
      state.conversationId = r.conversation_id; localSet("conversation", String(r.conversation_id));
      addMessage({ role: "assistant", text: r.text, tools: r.tools, cost: r.cost_usd });
      if (isNew) setTimeout(refreshTitle, 2500);
    } catch (e) {
      typing.remove();
      if (e.status !== 401) addMessage({ role: "assistant", text: e.message, error: true });
    } finally {
      state.busy = false; $("#btn-send").disabled = false;
    }
  }

  async function refreshTitle() {
    if (!state.conversationId) return;
    try {
      const list = await api("/api/conversations");
      const c = list.find(x => x.id === state.conversationId);
      if (c && c.title) { currentTitle = c.title; updateTitle(); }
    } catch (_) { /* not important */ }
  }

  $("#composer").addEventListener("submit", ev => { ev.preventDefault(); sendMessage(); });
  const autoGrow = () => { const i = $("#input"); i.style.height = "auto"; i.style.height = Math.min(i.scrollHeight, 140) + "px"; };
  $("#input").addEventListener("input", autoGrow);
  $("#input").addEventListener("keydown", ev => {
    // Enter sends on desktop; on phones Enter makes a new line (send button is right there)
    if (ev.key === "Enter" && !ev.shiftKey && window.matchMedia("(pointer: fine)").matches) { ev.preventDefault(); sendMessage(); }
  });

  // ---------- chart screenshot ----------
  async function compressImage(file) {
    // Resize to max 1568 px (Claude's sweet spot) and re-encode as JPEG to save data & cost
    const bmp = await createImageBitmap(file);
    const scale = Math.min(1, 1568 / Math.max(bmp.width, bmp.height));
    const canvas = document.createElement("canvas");
    canvas.width = Math.round(bmp.width * scale); canvas.height = Math.round(bmp.height * scale);
    canvas.getContext("2d").drawImage(bmp, 0, 0, canvas.width, canvas.height);
    return new Promise(res => canvas.toBlob(b => res(b), "image/jpeg", 0.85));
  }
  $("#file-input").addEventListener("change", async ev => {
    const file = ev.target.files[0]; ev.target.value = "";
    if (!file) return;
    try { state.image = await compressImage(file); } catch (_) { state.image = file; }
    const prev = $("#attach-preview"); prev.hidden = false;
    $("img", prev).src = URL.createObjectURL(state.image);
  });
  function clearAttachment() { state.image = null; $("#attach-preview").hidden = true; }
  $("#attach-preview .remove").addEventListener("click", clearAttachment);

  // ---------- voice input (Android Chrome: Google speech recognition) ----------
  let recog = null;
  function stopVoice() { if (recog) { recog.stop(); recog = null; $("#btn-mic").classList.remove("on"); } }
  $("#btn-mic").addEventListener("click", () => {
    if (recog) return stopVoice();
    const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
    if (!SR) return toast(t("voice_unsupported"));
    recog = new SR();
    recog.lang = state.lang === "ar" ? "ar-SA" : "en-US";
    recog.interimResults = true; recog.continuous = false;
    const base = $("#input").value ? $("#input").value + " " : "";
    recog.onresult = e => {
      const said = Array.from(e.results).map(r => r[0].transcript).join("");
      $("#input").value = base + said; autoGrow();
    };
    recog.onend = () => { recog = null; $("#btn-mic").classList.remove("on"); };
    recog.onerror = () => stopVoice();
    $("#btn-mic").classList.add("on"); toast(t("listening"), 1500);
    recog.start();
  });

  // ---------- history drawer ----------
  async function openDrawer() {
    const list = $("#conv-list"); list.innerHTML = "";
    $("#drawer").hidden = false;
    try {
      const convs = await api("/api/conversations");
      if (!convs.length) { list.innerHTML = `<li class="muted">${t("no_conversations")}</li>`; return; }
      convs.forEach(c => {
        const li = document.createElement("li");
        li.innerHTML = `<button type="button" class="open${c.id === state.conversationId ? " current" : ""}">
            <span class="ct">${esc(c.title || t("untitled"))}</span>
            <small>${c.mode === "quick" ? t("mode_quick") : t("mode_analysis")} · ${esc(c.updated_at.slice(0, 16))}</small></button>
          <button type="button" class="icon-btn del" aria-label="${t("delete")}">
            <svg viewBox="0 0 24 24"><path d="M5 7h14M10 7V4h4v3M7 7l1 13h8l1-13"/></svg></button>`;
        $(".open", li).addEventListener("click", () => { $("#drawer").hidden = true; openConversation(c.id); });
        $(".del", li).addEventListener("click", async () => {
          if (!confirm(t("confirm_delete"))) return;
          await api("/api/conversations/" + c.id, { method: "DELETE" });
          if (c.id === state.conversationId) newChat();
          li.remove();
        });
        list.appendChild(li);
      });
    } catch (_) { /* handled by api() */ }
  }
  $("#btn-history").addEventListener("click", openDrawer);
  $(".drawer-bg").addEventListener("click", () => { $("#drawer").hidden = true; });


  // ---------- alerts tab (Phase 2) ----------
  function showKindFields() {
    const kind = $("#alert-form [name=kind]").value;
    $$("#alert-form [data-kinds]").forEach(el => { el.hidden = !el.dataset.kinds.split(" ").includes(kind); });
  }
  $("#alert-form [name=kind]").addEventListener("change", showKindFields);
  showKindFields();

  $("#alert-form").addEventListener("submit", async ev => {
    ev.preventDefault();
    const f = ev.target, msg = $("#alert-msg");
    const body = { symbol: f.symbol.value, kind: f.kind.value, note: f.note.value };
    $$("[data-kinds]", f).forEach(lbl => {
      if (lbl.hidden) return;
      const input = $("input, select", lbl);
      if (input.value === "") return;
      body[input.name] = input.type === "number" ? Number(input.value) : input.value;
    });
    try {
      const a = await api("/api/alerts", { method: "POST", json: body });
      msg.className = "ok small";
      msg.textContent = `${t("alert_created")}: ${state.lang === "ar" ? a.description_ar : a.description} · ${t("now_value")}: ${a.current}` + (a.warning ? `\n⚠ ${a.warning}` : "");
      f.note.value = ""; if (f.level) f.level.value = "";
      loadAlerts();
    } catch (e) { msg.className = "error"; msg.textContent = e.message; }
  });

  function alertItem(a, triggered) {
    const li = document.createElement("li");
    const sub = triggered
      ? `${t("fired_at")} ${esc((a.triggered_at || "").slice(5, 16))} @ ${esc(String(a.trigger_value ?? ""))}`
      : (a.last_error ? `<span class="error">${t("error_label")}: ${esc(a.last_error)}</span>`
                      : (a.last_detail ? `${t("now_value")}: ${esc(a.last_detail)}` : ""));
    li.innerHTML = `<div class="ai">
        <div class="ad" dir="auto">${esc(state.lang === "ar" ? a.description_ar : a.description)}${a.created_by === "agent" ? ` <span class="badge ok">${t("by_ai")}</span>` : ""}</div>
        ${a.note ? `<div class="an" dir="auto">📝 ${esc(a.note)}</div>` : ""}
        <div class="as">${sub}</div></div>
      <div class="acts">
        ${triggered ? `<button type="button" class="btn small-btn rearm">${t("rearm")}</button>` : ""}
        <button type="button" class="icon-btn del" aria-label="${t("delete")}">
          <svg viewBox="0 0 24 24"><path d="M5 7h14M10 7V4h4v3M7 7l1 13h8l1-13"/></svg></button></div>`;
    $(".del", li).addEventListener("click", async () => {
      await api("/api/alerts/" + a.id, { method: "DELETE" }); loadAlerts();
    });
    if (triggered) $(".rearm", li).addEventListener("click", async () => {
      try { await api(`/api/alerts/${a.id}/rearm`, { method: "POST" }); loadAlerts(); } catch (e) { toast(e.message); }
    });
    return li;
  }

  async function loadAlerts() {
    try {
      const data = await api("/api/alerts");
      const fill = (sel, list, trig) => {
        const ul = $(sel); ul.innerHTML = "";
        if (!list.length) ul.innerHTML = `<li class="muted">${t("no_alerts")}</li>`;
        list.forEach(a => ul.appendChild(alertItem(a, trig)));
      };
      fill("#active-alerts", data.active, false);
      fill("#triggered-alerts", data.triggered, true);
      $("#active-count").textContent = data.active.length ? `(${data.active.length})` : "";
      const hist = await api("/api/notifications");
      $("#notif-history").innerHTML = hist.map(n =>
        `<div><span class="t">${esc(n.at.slice(5, 16))}</span><span class="n" dir="auto">${esc(n.title)} — ${esc(n.body)}
          <br><small class="${n.channels ? "muted" : "error"}">${n.channels ? t("sent") + ": " + esc(n.channels) : t("not_delivered")}</small></span></div>`).join("")
        || `<p class="muted small">${t("no_alerts")}</p>`;
      const s = await api("/api/settings"); state.settings = s;
      const tg = s.notifications.telegram;
      $("#tg-status").textContent = !tg.token_configured ? t("tg_no_token")
        : tg.chat_connected ? `✅ ${t("tg_connected")} ${tg.chat_name}` : t("tg_not_connected");
      $("#btn-tg-connect").disabled = !tg.token_configured;
      $("#tg-mode").value = tg.mode;
      refreshPushStatus();
    } catch (_) { /* handled by api() */ }
  }

  // Web Push: the phone gives us an address; the PC sends encrypted messages to it.
  function b64ToBytes(b64) {
    const pad = "=".repeat((4 - b64.length % 4) % 4);
    const raw = atob((b64 + pad).replace(/-/g, "+").replace(/_/g, "/"));
    return Uint8Array.from(raw, c => c.charCodeAt(0));
  }
  const pushSupported = () => "serviceWorker" in navigator && "PushManager" in window && "Notification" in window;

  async function currentSubscription() {
    if (!pushSupported()) return null;
    const reg = await navigator.serviceWorker.ready;
    return reg.pushManager.getSubscription();
  }

  async function refreshPushStatus() {
    const el = $("#push-status"), btn = $("#btn-push");
    if (!pushSupported()) { el.textContent = t("push_unsupported"); btn.disabled = true; return; }
    if (Notification.permission === "denied") { el.textContent = t("push_blocked"); btn.disabled = true; return; }
    const sub = await currentSubscription();
    const n = state.settings?.notifications?.push_devices ?? 0;
    el.textContent = (sub ? t("push_on") : t("push_off")) + ` · ${n} ${t("devices")}`;
    btn.textContent = sub ? t("disable_push") : t("enable_push");
    btn.classList.toggle("primary", !sub);
    btn.disabled = false;
  }

  $("#btn-push").addEventListener("click", async () => {
    try {
      const existing = await currentSubscription();
      if (existing) {
        await api("/api/push/unsubscribe", { method: "POST", json: { endpoint: existing.endpoint } });
        await existing.unsubscribe();
      } else {
        const perm = await Notification.requestPermission();
        if (perm !== "granted") { toast(t("push_blocked")); return refreshPushStatus(); }
        const { public_key } = await api("/api/push/key");
        const reg = await navigator.serviceWorker.ready;
        const sub = await reg.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: b64ToBytes(public_key) });
        await api("/api/push/subscribe", { method: "POST", json: sub.toJSON() });
      }
      state.settings = await api("/api/settings");
      refreshPushStatus();
    } catch (e) { toast(e.message || String(e)); }
  });

  $("#btn-test-notify").addEventListener("click", async () => {
    try {
      const r = await api("/api/notify/test", { method: "POST" });
      toast(r.delivered ? `${t("sent")}: ${r.channels.join(", ")}` : t("not_delivered"));
      loadAlerts();
    } catch (e) { toast(e.message); }
  });

  $("#btn-tg-connect").addEventListener("click", async () => {
    try { const c = await api("/api/telegram/connect", { method: "POST" }); toast(`✅ ${t("tg_connected")} ${c.name}`); loadAlerts(); }
    catch (e) { toast(e.message, 6000); }
  });
  $("#tg-mode").addEventListener("change", ev =>
    api("/api/settings", { method: "PUT", json: { telegram_mode: ev.target.value } }).catch(e => toast(e.message)));

  // ---------- market tab ----------
  async function loadSymbols() {
    try {
      const r = await api("/api/market/symbols");
      $("#symbol-list").innerHTML = r.symbols.slice(0, 500).map(s => `<option value="${esc(s)}">`).join("");
    } catch (_) { /* optional */ }
  }

  $("#price-form").addEventListener("submit", async ev => {
    ev.preventDefault();
    const out = $("#price-out"); out.textContent = "…";
    try {
      const p = await api("/api/market/price?symbol=" + encodeURIComponent(ev.target.symbol.value));
      out.innerHTML = `${p.source === "MOCK" ? `<p><span class="badge warn">${t("mock_banner")}</span></p>` : ""}
        <div class="quote"><div><small>${t("bid")}</small><b>${p.bid}</b></div>
        <div><small>${t("ask")}</small><b>${p.ask}</b></div>
        <div><small>${t("spread")}</small><b>${p.spread ?? "—"}</b></div></div>
        ${p.market_open === false ? `<p class="warnings small">⚠ ${t("market_closed")}</p>` : ""}
        <p class="muted small">${esc(p.symbol)} · ${esc(p.time)}</p>`;
    } catch (e) { out.innerHTML = `<p class="error">${esc(e.message)}</p>`; }
  });

  $("#risk-form").addEventListener("submit", async ev => {
    ev.preventDefault();
    const f = ev.target, out = $("#risk-out");
    const num = n => f[n].value === "" ? undefined : Number(f[n].value);
    const body = { symbol: f.symbol.value, entry: num("entry"), stop_loss: num("stop_loss"),
                   take_profit: num("take_profit"), risk_percent: num("risk_percent"), balance: num("balance") };
    try {
      const r = await api("/api/risk/calc", { method: "POST", json: body });
      out.innerHTML = `<div class="result">
        <div class="big">${r.lots} lot</div>
        <dl class="kv">
          <dt>${t("direction")}</dt><dd>${r.direction === "buy" ? t("buy") : t("sell")}</dd>
          <dt>${t("risk_money")}</dt><dd>${fmtMoney(r.actual_risk_money)} (${r.actual_risk_percent}%)</dd>
          <dt>${t("balance")}</dt><dd>${fmtMoney(r.balance)}</dd>
          ${r.risk_reward != null ? `<dt>${t("rr")}</dt><dd>1 : ${r.risk_reward}</dd>` : ""}
        </dl>
        ${r.warnings.length ? `<div class="warnings">⚠ ${r.warnings.map(esc).join("<br>⚠ ")}</div>` : ""}
        ${r.source === "MOCK" ? `<p class="muted small">${t("mock_data")}</p>` : ""}</div>`;
    } catch (e) { out.innerHTML = `<p class="error">${esc(e.message)}</p>`; }
  });

  // ---------- settings tab ----------
  async function loadSettings() {
    try {
      const s = await api("/api/settings"); state.settings = s;
      const u = s.usage;
      $("#cost-out").innerHTML = [["today", u.today], ["month", u.month], ["total", u.total]].map(([k, v]) =>
        `<div><small>${t(k)}</small><b>${fmtCost(v.cost)}</b><small>${v.calls} ${t("calls")}</small></div>`).join("");
      const f = $("#settings-form");
      f.paper_balance.value = s.balance; f.default_risk_percent.value = s.default_risk_percent;
      f.max_risk_percent.value = s.max_risk_percent;
      const rf = $("#risk-form");
      if (!rf.balance.value) rf.balance.placeholder = s.balance;
      if (!rf.risk_percent.value) rf.risk_percent.placeholder = s.default_risk_percent;
      const m = s.market;
      $("#system-out").innerHTML = `
        <dt>${t("data_source")}</dt><dd>${m.mock ? `<span class="badge warn">${t("mock_data")}</span>` :
          `${esc(m.provider.toUpperCase())} <span class="badge ${m.connected ? "ok" : "bad"}">${m.connected ? t("connected") : t("disconnected")}</span>
           ${m.server ? esc(m.server) : ""} ${m.account_type ? `(${esc(m.account_type)})` : ""} ${m.error ? esc(m.error) : ""}`}</dd>
        <dt>${t("ai_models")}</dt><dd>${esc(s.models.analysis)} (${esc(s.models.effort)}) / ${esc(s.models.routine)}</dd>
        <dt>${t("ai_key")}</dt><dd><span class="badge ${s.ai_configured ? "ok" : "bad"}">${s.ai_configured ? t("configured") : t("missing")}</span></dd>
        <dt>${t("execution")}</dt><dd><span class="badge ok">${t("off")}</span></dd>`;
      updateSubtitle();
      const audit = await api("/api/audit?limit=50");
      $("#audit-out").innerHTML = audit.map(a =>
        `<div><span class="t">${esc(a.at.slice(5, 16))}</span><span class="n">${a.ok ? "✓" : "✗"} ${esc(a.kind)}: ${esc(a.name)} ${esc((a.input_json || "").slice(0, 80))}</span></div>`).join("");
    } catch (_) { /* handled */ }
  }

  $("#settings-form").addEventListener("submit", async ev => {
    ev.preventDefault();
    const f = ev.target, msg = $("#settings-msg");
    try {
      await api("/api/settings", { method: "PUT", json: {
        paper_balance: Number(f.paper_balance.value), default_risk_percent: Number(f.default_risk_percent.value),
        max_risk_percent: Number(f.max_risk_percent.value) } });
      msg.className = "ok small"; msg.textContent = t("saved");
    } catch (e) { msg.className = "error"; msg.textContent = e.message; }
  });

  $("#btn-lock").addEventListener("click", () => api("/api/lock", { method: "POST", authCall: true }).finally(() => showScreen("lock")));
  $("#btn-logout").addEventListener("click", () => api("/api/logout", { method: "POST", authCall: true }).finally(() => { localSet("conversation", ""); showScreen("login"); }));

  boot();
})();
