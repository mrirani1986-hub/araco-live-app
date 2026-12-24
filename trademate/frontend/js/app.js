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

  // ---------- version check ----------
  // The PC was updated while this page stayed open? Reload once to get the new app.
  const APP_VERSION = "7.4";   // keep equal to VERSION in backend/app/__init__.py
  function checkServerVersion(v) {
    if (!v || v === APP_VERSION || state.busy) return;
    let last = null;
    try { last = sessionStorage.getItem("reloaded_for"); } catch (_) { /* ignore */ }
    if (last === v) return;                  // already tried once for this version: don't loop
    try { sessionStorage.setItem("reloaded_for", v); } catch (_) { /* ignore */ }
    toast(t("updating"), 2000);
    setTimeout(() => location.reload(), 800);
  }

  // ---------- API ----------
  class ApiError extends Error { constructor(status, detail) { super(detail); this.status = status; } }

  async function api(path, opts = {}) {
    const init = { method: opts.method || "GET", headers: { "x-trademate": "1" }, credentials: "same-origin" };
    if (opts.json !== undefined) { init.headers["content-type"] = "application/json"; init.body = JSON.stringify(opts.json); }
    if (opts.form) init.body = opts.form;
    let res;
    try { res = await fetch(path, init); } catch (_) { throw new ApiError(0, t("network_error")); }
    checkServerVersion(res.headers.get("x-trademate-version"));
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
  const TABS = ["chat", "journal", "alerts", "market", "settings"];
  let alertsTimer = null, acctTimer = null;
  function switchTab(name) {
    if (!TABS.includes(name)) name = "chat";
    $$(".tabbar button").forEach(b => b.classList.toggle("active", b.dataset.tab === name));
    TABS.forEach(n => { $("#tab-" + n).hidden = n !== name; });
    $("#btn-new").hidden = $("#btn-history").hidden = $("#top-sub").hidden = name !== "chat";
    if (name === "settings") loadSettings();
    clearInterval(alertsTimer);
    if (name === "alerts") { loadAlerts(); alertsTimer = setInterval(loadAlerts, 30000); }
    if (name === "journal") loadJournal();
    clearInterval(acctTimer);
    if (name === "market") { loadTrading(); loadAccount(); acctTimer = setInterval(() => { if (!document.hidden) loadAccount(); }, 5000); }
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
    (m.tools || []).filter(x => x.ticket_id).forEach(x => {
      const holder = document.createElement("div"); el.appendChild(holder); loadTicket(x.ticket_id, holder);
    });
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
    if (conv.agent_version < conv.latest_agent_version) {
      const note = document.createElement("div"); note.className = "old-chat-note";
      note.innerHTML = `<span>${esc(t("old_chat"))}</span>`;
      const b = document.createElement("button"); b.type = "button"; b.className = "btn primary"; b.textContent = t("new_chat");
      b.addEventListener("click", newChat); note.appendChild(b);
      $("#messages").appendChild(note);
    }
    updateTitle(); updateSubtitle();
    resumePendingJob();
  }

  // The answer is produced as a background JOB on the PC. We poll it and show live
  // progress. The job id is remembered, so a reload / phone sleep resumes the wait.
  const TOOL_ICONS = { get_price: "💲", get_candles: "🕯️", compute_indicators: "📊", calc_position_size: "⚖️",
    create_alert: "🔔", list_alerts: "🔔", journal_add: "📒", journal_stats: "📒", get_account: "💼",
    get_positions: "💼", propose_order: "🎫", execute_order: "🎫", scan_market: "🔎", delete_alerts: "🗑️" };
  function progressHtml(steps) {
    const tools = (steps || []).filter(s => s.type === "tool");
    const lines = tools.slice(-6).map(s => {
      const args = [s.input.symbol, s.input.timeframe, (s.input.symbols || []).slice(0, 4).join(" ")].filter(Boolean).join(" ");
      return `<div class="step">${TOOL_ICONS[s.name] || "🔧"} ${esc(t("tool_" + s.name))}${args ? ` <bdi dir="ltr">${esc(args)}</bdi>` : ""}</div>`;
    }).join("");
    return `<div class="typing-head"><span class="dots"><span></span><span></span><span></span></span><span>${t("thinking")}</span>
      ${tools.length ? `<span class="muted small">· ${tools.length} ${t("steps")}</span>` : ""}</div>${lines}`;
  }

  async function waitForJob(jobId, typing) {
    let failures = 0;
    for (;;) {
      await new Promise(r => setTimeout(r, document.hidden ? 3000 : 1000));
      let j;
      try { j = await api("/api/chat/jobs/" + jobId); failures = 0; }
      catch (e) {
        if (e.status === 404 || e.status === 401) throw e;
        if (++failures > 120) throw e;           // ~2+ minutes without a connection
        continue;                                // phone offline for a moment: keep waiting
      }
      typing.innerHTML = progressHtml(j.steps);
      if (j.status === "done") return j.result;
      if (j.status === "error") { const err = new Error(j.error); err.status = j.code; throw err; }
    }
  }

  async function runJob(jobId, conversationId, isNew) {
    state.busy = true; $("#btn-send").disabled = true;
    localSet("pending_job", JSON.stringify({ id: jobId, conversation: conversationId }));
    const typing = document.createElement("div");
    typing.className = "msg assistant typing";
    typing.innerHTML = progressHtml([]);
    $("#messages").appendChild(typing); typing.scrollIntoView({ block: "end" });
    try {
      const r = await waitForJob(jobId, typing);
      typing.remove();
      if (state.conversationId === conversationId) addMessage({ role: "assistant", text: r.text, tools: r.tools, cost: r.cost_usd });
      if (isNew) setTimeout(refreshTitle, 2500);
    } catch (e) {
      typing.remove();
      if (e.status === 404) { if (state.conversationId === conversationId) openConversation(conversationId); }
      else if (e.status !== 401) addMessage({ role: "assistant", text: e.message, error: true });
    } finally {
      localSet("pending_job", "");
      state.busy = false; $("#btn-send").disabled = false;
    }
  }

  async function sendMessage() {
    if (state.busy) return;
    document.querySelectorAll(".old-chat-note").forEach(n => n.remove());
    const input = $("#input");
    const text = input.value.trim();
    if (!text && !state.image) return;
    stopVoice();

    const imageUrl = state.image ? URL.createObjectURL(state.image) : null;
    addMessage({ role: "user", text, imageUrl });
    const form = new FormData();
    form.append("text", text);
    form.append("mode", state.mode);
    form.append("async", "true");               // job mode: live progress (server 6.1+)
    if (state.conversationId) form.append("conversation_id", state.conversationId);
    if (state.image) form.append("image", state.image, "chart.jpg");
    input.value = ""; autoGrow(); clearAttachment();

    state.busy = true; $("#btn-send").disabled = true;
    let job;
    try { job = await api("/api/chat", { method: "POST", form }); }
    catch (e) {
      state.busy = false; $("#btn-send").disabled = false;
      if (e.status !== 401) addMessage({ role: "assistant", text: e.message, error: true });
      return;
    }
    const isNew = !state.conversationId;
    state.conversationId = job.conversation_id; localSet("conversation", String(job.conversation_id));
    await runJob(job.id, job.conversation_id, isNew);
  }

  function resumePendingJob() {
    let p = null;
    try { p = JSON.parse(localGet("pending_job") || "null"); } catch (_) { /* ignore */ }
    if (p && p.id && p.conversation === state.conversationId && !state.busy) runJob(p.id, p.conversation, false);
  }

  async function refreshTitle() {
    if (!state.conversationId) return;
    try {
      const list = await api("/api/conversations");
      const c = list.find(x => x.id === state.conversationId);
      if (c && c.title) { currentTitle = c.title; if (!$("#tab-chat").hidden) updateTitle(); }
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



  // ---------- journal tab (Phase 3) ----------
  const J = { period: "all", trades: [], editing: null };
  const signed = (v, d = 2) => v == null ? "—" : (v > 0 ? "+" : "") + Number(v).toFixed(d);
  const money = v => v == null ? "—" : (v < 0 ? "-$" : "$") + Math.abs(v).toLocaleString("en-US", { maximumFractionDigits: 2 });
  const polarity = v => v == null || v === 0 ? "" : (v > 0 ? "pos" : "neg");

  $$("#period-seg button").forEach(b => b.addEventListener("click", () => {
    J.period = b.dataset.period;
    $$("#period-seg button").forEach(x => x.classList.toggle("active", x === b));
    loadJournal();
  }));

  async function loadJournal() {
    try {
      const data = await api("/api/journal?period=" + J.period);
      J.trades = data.trades;
      renderStats(data.stats);
      renderChart(data.stats.equity_curve || []);
      renderSetups(data.stats);
      renderTrades(data.trades);
      fillSetups(data.setups);
      $("#btn-import").hidden = !(state.settings && state.settings.account_supported);
      const [reviews, s] = await Promise.all([api("/api/journal-reviews"), api("/api/settings")]);
      state.settings = s;
      $("#j-auto").checked = s.weekly_review_enabled;
      const r = reviews[0];
      $("#j-review").innerHTML = r
        ? `<p class="muted small">${esc(r.created_at.slice(0, 16))}${r.auto ? " · auto" : ""} · ${fmtCost(r.cost_usd)}</p>${renderMarkdown(r.text)}`
        : `<p class="muted small">${t("no_review")}</p>`;
    } catch (_) { /* handled by api() */ }
  }

  function renderStats(st) {
    if (!st.closed_trades) {
      $("#j-stats").innerHTML = "";
      $("#j-stats-note").textContent = t("no_trades") + (st.open_trades ? ` (${st.open_trades} ${t("open_trades")})` : "");
      return;
    }
    const tiles = [
      [t("j_trades"), `${st.closed_trades}`, `${st.wins}W · ${st.losses}L`],
      [t("win_rate"), `${st.win_rate}%`, ""],
      [t("avg_r"), signed(st.avg_r), `Σ ${signed(st.total_r, 1)}R`],
      [t("total_pnl"), money(st.total_pnl), ""],
      [t("profit_factor"), st.profit_factor ?? "—", ""],
      [t("max_dd"), st.max_drawdown_r == null ? "—" : st.max_drawdown_r === 0 ? "0R" : `-${st.max_drawdown_r}R`,
        st.max_drawdown_money ? money(-st.max_drawdown_money) : ""],
    ];
    $("#j-stats").innerHTML = tiles.map(([k, v, sub]) =>
      `<div><small>${esc(k)}</small><b>${esc(String(v))}</b>${sub ? `<small class="num">${esc(sub)}</small>` : ""}</div>`).join("");
    $("#j-stats-note").textContent = [st.closed_trades < 20 ? t("small_sample") : "",
      st.open_trades ? `${t("open_trades")}: ${st.open_trades}` : ""].filter(Boolean).join(" — ");
  }

  // Equity curve: one series (cumulative R), zero baseline, crosshair + tooltip on hover/touch.
  function renderChart(curve) {
    const box = $("#j-chart"), tip = $("#j-tip");
    tip.hidden = true;
    if (curve.length < 1) { box.innerHTML = `<p class="muted small">${t("no_trades")}</p>`; return; }
    const W = Math.max(280, box.clientWidth), H = 170, L = 40, R = 12, T = 12, B = 24;
    const pts = [{ cum_r: 0, date: "", symbol: "" }, ...curve];
    const ys = pts.map(p => p.cum_r);
    let lo = Math.min(0, ...ys), hi = Math.max(0, ...ys);
    if (hi === lo) hi = lo + 1;
    const pad = (hi - lo) * 0.1; lo -= pad; hi += pad;
    const x = i => L + (W - L - R) * i / (pts.length - 1);
    const y = v => T + (H - T - B) * (hi - v) / (hi - lo);
    const path = pts.map((p, i) => `${i ? "L" : "M"}${x(i).toFixed(1)},${y(p.cum_r).toFixed(1)}`).join("");
    const tick = v => `<text x="${L - 6}" y="${y(v) + 4}" class="ax" text-anchor="end">${signed(v, 1)}</text>`;
    const markers = pts.length <= 40 ? pts.slice(1).map((p, i) =>
      `<circle cx="${x(i + 1)}" cy="${y(p.cum_r)}" r="4" class="mk"/>`).join("") : "";
    box.innerHTML = `<svg viewBox="0 0 ${W} ${H}" width="100%" height="${H}" role="img" aria-label="${esc(t("equity_curve"))}">
      <line x1="${L}" x2="${W - R}" y1="${y(0)}" y2="${y(0)}" class="zero"/>
      ${tick(Math.max(...ys))}${Math.min(...ys) < 0 ? tick(Math.min(...ys)) : ""}${tick(0)}
      <text x="${L}" y="${H - 6}" class="ax" text-anchor="start">${esc(curve[0].date.slice(5, 10))}</text>
      <text x="${W - R}" y="${H - 6}" class="ax" text-anchor="end">${esc(curve[curve.length - 1].date.slice(5, 10))}</text>
      <path d="${path}" class="line"/>${markers}
      <line class="cross" y1="${T}" y2="${H - B}" x1="0" x2="0" visibility="hidden"/>
      <rect x="${L}" y="0" width="${W - L - R}" height="${H}" fill="transparent" stroke="none" class="hit"/>
    </svg>`;
    const svg = $("svg", box), cross = $(".cross", box);
    const move = ev => {
      const rect = svg.getBoundingClientRect();
      const px = (ev.clientX - rect.left) * W / rect.width;
      const i = Math.max(1, Math.min(pts.length - 1, Math.round((px - L) / ((W - L - R) / (pts.length - 1)))));
      const p = pts[i];
      cross.setAttribute("x1", x(i)); cross.setAttribute("x2", x(i)); cross.setAttribute("visibility", "visible");
      tip.hidden = false;
      tip.textContent = "";
      const l1 = document.createElement("div"); l1.textContent = `${p.date} · ${p.symbol}`;
      const l2 = document.createElement("b"); l2.textContent = `${signed(p.cum_r)}R`;
      const l3 = document.createElement("div"); l3.textContent = money(p.cum_pnl);
      tip.append(l1, l2, l3);
      const left = Math.min(rect.width - 150, Math.max(0, x(i) * rect.width / W - 70));
      tip.style.left = left + "px";
    };
    svg.addEventListener("pointermove", move);
    svg.addEventListener("pointerdown", move);
    svg.addEventListener("pointerleave", () => { tip.hidden = true; cross.setAttribute("visibility", "hidden"); });
  }

  function renderSetups(st) {
    const rows = st.by_setup || [];
    if (!rows.length) { $("#j-setups").innerHTML = `<p class="muted small">${t("no_trades")}</p>`; return; }
    $("#j-setups").innerHTML = `<div class="table-wrap"><table class="setup-table">
      <thead><tr><th>${t("setup")}</th><th>#</th><th>${t("win_rate")}</th><th>${t("avg_r")}</th><th>ΣR</th></tr></thead>
      <tbody>${rows.map(g => `<tr><td dir="auto">${esc(g.name === "—" ? t("no_setup") : g.name)}
        ${g.name === st.best_setup ? ` <span class="badge ok">${t("best")}</span>` : ""}
        ${g.name === st.worst_setup ? ` <span class="badge bad">${t("worst")}</span>` : ""}</td>
        <td>${g.trades}</td><td>${g.win_rate}%</td>
        <td class="${polarity(g.avg_r)}">${signed(g.avg_r)}</td><td class="${polarity(g.total_r)}">${signed(g.total_r, 1)}</td></tr>`).join("")}
      </tbody></table></div>`;
  }

  function renderTrades(trades) {
    const ul = $("#j-trades"); ul.innerHTML = "";
    $("#j-count").textContent = trades.length ? `(${trades.length})` : "";
    if (!trades.length) { ul.innerHTML = `<li class="muted">${t("no_trades")}</li>`; return; }
    trades.forEach(tr => {
      const li = document.createElement("li");
      const r = tr.r_multiple;
      li.innerHTML = `<button type="button" class="trade">
          ${tr.screenshot ? `<img alt="" src="/api/uploads/${encodeURIComponent(tr.screenshot)}">` : ""}
          <span class="tm">
            <span class="tt"><b>${esc(tr.symbol)}</b> ${tr.direction === "buy" ? t("buy") : t("sell")}
              ${tr.setup ? `<span class="chip">${esc(tr.setup)}</span>` : ""}</span>
            <span class="ts"><bdi dir="ltr">${esc((tr.closed_at || tr.opened_at).slice(0, 16))}</bdi>${tr.status === "open" ? ` · <span class="badge warn">${t("open_label")}</span>` : ""}</span>
            ${tr.notes ? `<span class="tn" dir="auto">${esc(tr.notes.slice(0, 90))}</span>` : ""}
          </span>
          <span class="tr ${polarity(r ?? tr.pnl)}">${r != null ? signed(r) + "R" : ""}<small>${money(tr.pnl)}</small></span>
        </button>`;
      $("button", li).addEventListener("click", () => editTrade(tr));
      ul.appendChild(li);
    });
  }

  function fillSetups(list) {
    const sel = $("#j-setup-select"), cur = sel.value;
    sel.innerHTML = `<option value="">${t("no_setup")}</option>` + list.map(n => `<option>${esc(n)}</option>`).join("");
    sel.value = cur;
    if (document.activeElement !== $("#j-setups-edit")) $("#j-setups-edit").value = list.join("\n");
  }

  const toLocalInput = v => v ? v.replace(" ", "T") : "";
  function resetForm() {
    J.editing = null;
    const f = $("#j-form"); f.reset();
    $("#j-form-title").textContent = t("log_trade");
    $("#j-remove-shot").hidden = true;
    $("#j-msg").textContent = "";
  }
  function editTrade(tr) {
    J.editing = tr.id;
    const f = $("#j-form");
    ["symbol", "direction", "entry", "stop_loss", "take_profit", "lots", "exit_price", "pnl_money", "setup", "notes"]
      .forEach(k => { f[k].value = tr[k] ?? ""; });
    f.opened_at.value = toLocalInput(tr.opened_at); f.closed_at.value = toLocalInput(tr.closed_at);
    $("#j-form-title").textContent = t("edit_trade");
    $("#j-remove-shot").hidden = !tr.screenshot;
    $("#j-form-wrap").open = true;
    $("#j-form-wrap").scrollIntoView({ block: "start" });
    // delete button lives in the form while editing
    let del = $("#j-delete");
    if (!del) {
      del = document.createElement("button"); del.type = "button"; del.id = "j-delete";
      del.className = "btn danger span2"; $("#j-form").appendChild(del);
      del.addEventListener("click", async () => {
        if (!J.editing || !confirm(t("delete") + "?")) return;
        await api("/api/journal/" + J.editing, { method: "DELETE" });
        resetForm(); del.hidden = true; $("#j-form-wrap").open = false; loadJournal();
      });
    }
    del.textContent = t("delete"); del.hidden = false;
  }
  $("#j-cancel").addEventListener("click", () => {
    resetForm(); if ($("#j-delete")) $("#j-delete").hidden = true; $("#j-form-wrap").open = false;
  });

  $("#j-form").addEventListener("submit", async ev => {
    ev.preventDefault();
    const f = ev.target, msg = $("#j-msg");
    const form = new FormData(f);
    const file = f.screenshot.files[0];
    form.delete("screenshot");
    if (file) { try { form.append("screenshot", await compressImage(file), "chart.jpg"); } catch (_) { form.append("screenshot", file); } }
    if (!f.remove_screenshot.checked) form.delete("remove_screenshot");
    try {
      await api(J.editing ? "/api/journal/" + J.editing : "/api/journal", { method: "POST", form });
      msg.className = "ok small"; msg.textContent = t("trade_saved");
      resetForm(); if ($("#j-delete")) $("#j-delete").hidden = true;
      $("#j-form-wrap").open = false;
      loadJournal();
    } catch (e) { msg.className = "error"; msg.textContent = e.message; }
  });

  $("#btn-review").addEventListener("click", async () => {
    const b = $("#btn-review"); b.disabled = true; b.textContent = t("review_writing");
    try { await api("/api/journal-reviews", { method: "POST" }); loadJournal(); }
    catch (e) { toast(e.message, 6000); }
    finally { b.disabled = false; b.textContent = t("review_now"); }
  });
  $("#j-auto").addEventListener("change", ev =>
    api("/api/settings", { method: "PUT", json: { weekly_review_enabled: ev.target.checked } }).catch(e => toast(e.message)));
  $("#btn-setups-save").addEventListener("click", async () => {
    const list = $("#j-setups-edit").value.split("\n").map(x => x.trim()).filter(Boolean);
    try { const r = await api("/api/journal-setups", { method: "PUT", json: { setups: list } }); fillSetups(r.setups); toast(t("saved")); }
    catch (e) { toast(e.message); }
  });



  // ---------- trading with confirmation (Phase 5) ----------
  const statusLabel = st => t("st_" + st);
  function renderTicket(tk, holder) {
    holder.className = "ticket " + tk.status;
    const failedChecks = (tk.checks || []).filter(c => !c.ok);
    const dir = tk.direction === "buy" ? t("buy") : t("sell");
    const res = tk.result || {};
    holder.innerHTML = `
      <div class="tk-head"><b>${esc(t("ticket"))} #${tk.id}</b>
        <span class="badge ${tk.status === "executed" ? "ok" : tk.status === "proposed" ? "warn" : "bad"}">${esc(statusLabel(tk.status))}</span></div>
      <div class="tk-main"><span class="badge ${tk.direction === "buy" ? "ok" : "bad"}">${dir}</span>
        <b dir="ltr">${tk.volume ?? "—"} ${esc(tk.symbol)}</b>
        ${tk.account_type ? `<span class="badge ${tk.account_type === "demo" ? "ok" : "bad"}">${tk.account_type === "demo" ? t("demo") : t("real")}</span>` : ""}</div>
      <dl class="kv">
        <dt>${t("price_ref")}</dt><dd dir="ltr">${tk.price_ref ?? "—"}</dd>
        <dt>${t("stop_loss")}</dt><dd dir="ltr">${tk.sl ?? "—"}</dd>
        <dt>TP</dt><dd dir="ltr">${tk.tp ?? "—"}</dd>
        <dt>${t("risk_l")}</dt><dd dir="ltr">${tk.risk_money != null ? money(tk.risk_money) + " (" + tk.risk_percent + "%)" : "—"}</dd>
        ${tk.rr != null ? `<dt>${t("rr")}</dt><dd dir="ltr">1 : ${tk.rr}</dd>` : ""}
        ${res.price ? `<dt>${t("fill")}</dt><dd dir="ltr">${res.price}</dd>` : ""}
      </dl>
      ${tk.reason ? `<p class="small muted" dir="auto">${esc(tk.reason)}${tk.created_by === "agent" ? " · " + t("by_ai_ticket") : ""}</p>` : ""}
      ${failedChecks.length ? `<div class="warnings small"><b>${t("checks_failed")}:</b><br>${failedChecks.map(c => "✗ " + esc(c.detail)).join("<br>")}</div>` : ""}
      ${res.message && tk.status !== "executed" ? `<p class="error small">${esc(res.message)}</p>` : ""}
      ${tk.status === "proposed" ? `<p class="small muted">${t("expires_in")} <span class="countdown" data-expires="${esc(tk.expires_at)}">…</span></p>
        <div class="row-btns two"><button type="button" class="btn primary tk-confirm">${t("confirm_btn")}</button>
        <button type="button" class="btn tk-cancel">${t("cancel_btn")}</button></div>` : ""}`;
    if (tk.status !== "proposed") return;
    $(".tk-confirm", holder).addEventListener("click", async () => {
      const summary = `${dir} ${tk.volume} ${tk.symbol}\nSL ${tk.sl}${tk.tp ? " · TP " + tk.tp : ""}\n${t("risk_l")} ${money(tk.risk_money)} (${tk.risk_percent}%)`;
      if (!confirm(`${t("confirm_q")}\n\n${summary}`)) return;
      let pin = null;
      if (tk.account_type !== "demo") { pin = prompt(t("pin_real")); if (!pin) return; }
      holder.querySelectorAll("button").forEach(b => { b.disabled = true; });
      try { renderTicket(await api(`/api/orders/${tk.id}/confirm`, { method: "POST", json: { pin } }), holder); }
      catch (e) { toast(e.message, 6000); loadTicket(tk.id, holder); }
      if (!$("#tab-market").hidden) loadAccount();
    });
    $(".tk-cancel", holder).addEventListener("click", async () => {
      renderTicket(await api(`/api/orders/${tk.id}/cancel`, { method: "POST" }), holder);
    });
    tickCountdowns();
  }
  async function loadTicket(id, holder) {
    try { renderTicket(await api("/api/orders/" + id), holder); } catch (_) { /* gone */ }
  }
  function tickCountdowns() {
    $$(".countdown").forEach(el => {
      const left = Math.round((Date.parse(el.dataset.expires.replace(" ", "T") + "Z") - Date.now()) / 1000);
      if (left > 0) { el.textContent = `${left} ${t("sec")}`; return; }
      const card = el.closest(".ticket");
      el.textContent = "0";
      if (card && !card.dataset.refreshing) {
        card.dataset.refreshing = "1";
        const id = card.querySelector(".tk-head b").textContent.split("#")[1];
        setTimeout(() => loadTicket(id, card), 500);
      }
    });
  }
  setInterval(tickCountdowns, 1000);

  async function loadTrading() {
    let st;
    try { st = await api("/api/execution"); } catch (_) { return; }
    const card = $("#trade-card");
    card.hidden = !st.can_trade;
    if (!st.can_trade) return;
    $("#exec-badge").innerHTML = `<span class="badge ${st.enabled ? "ok" : "bad"}">${st.enabled ? t("exec_on") : t("exec_off")}</span>`
      + (st.account_type && st.account_type !== "demo" ? ` <span class="badge bad">${t("real")}</span>` : "");
    const tog = $("#btn-exec-toggle");
    tog.textContent = st.enabled ? t("turn_off") : t("turn_on");
    tog.dataset.on = st.enabled ? "1" : "";
    $("#order-symbol").innerHTML = st.allowed_symbols.map(x => `<option>${esc(x)}</option>`).join("");
    if (document.activeElement !== $("#allowed-edit")) $("#allowed-edit").value = st.allowed_symbols.join(", ");
    const box = $("#tickets"); box.innerHTML = "";
    st.tickets.slice(0, 5).forEach(tk => { const d = document.createElement("div"); box.appendChild(d); renderTicket(tk, d); });
  }

  $("#btn-exec-toggle").addEventListener("click", async () => {
    const on = !!$("#btn-exec-toggle").dataset.on;
    try {
      if (on) await api("/api/execution", { method: "PUT", json: { enabled: false } });
      else {
        const pin = prompt(t("pin_to_enable"));
        if (!pin) return;
        await api("/api/execution", { method: "PUT", json: { enabled: true, pin } });
      }
    } catch (e) { toast(e.message, 5000); }
    loadTrading();
  });

  $("#btn-kill").addEventListener("click", async () => {
    if (!confirm(t("kill_confirm"))) return;
    try {
      const r = await api("/api/kill-switch", { method: "POST" });
      if (r.positions_error) toast(`🛑 ${r.message}`, 15000);   // nothing closed: say so plainly
      else toast(`🛑 ${t("kill_done")}: ${r.closed.length}` + (r.failed.length ? ` · ✗ ${r.failed.map(f => f.symbol).join(", ")}` : ""), 6000);
    } catch (e) { toast(e.message, 6000); }
    loadTrading(); loadAccount();
  });

  $("#order-form").addEventListener("submit", async ev => {
    ev.preventDefault();
    const f = ev.target;
    const num = n => f[n].value === "" ? undefined : Number(f[n].value);
    try {
      const tk = await api("/api/orders", { method: "POST", json: {
        symbol: f.symbol.value, direction: f.direction.value, stop_loss: num("stop_loss"),
        take_profit: num("take_profit"), risk_percent: num("risk_percent"), volume: num("volume") } });
      $("#order-wrap").open = false;
      const d = document.createElement("div"); $("#tickets").prepend(d); renderTicket(tk, d);
    } catch (e) { toast(e.message, 6000); }
  });

  $("#btn-allowed-save").addEventListener("click", async () => {
    const list = $("#allowed-edit").value.split(/[,\s]+/).filter(Boolean);
    try { await api("/api/execution", { method: "PUT", json: { allowed_symbols: list } }); toast(t("saved")); loadTrading(); }
    catch (e) { toast(e.message); }
  });

  // ---------- account (Phase 4, read-only) ----------
  async function loadAccount() {
    let s;
    try { s = await api("/api/account"); }
    catch (e) {
      $("#acct-summary").innerHTML = ""; $("#acct-badge").innerHTML = "";
      $("#acct-note").textContent = e.status === 400 ? t("no_account") : e.message;
      $("#risk-card").hidden = true; $("#pos-card").hidden = true;
      return;
    }
    const a = s.account, d = s.daily;
    $("#pos-card").hidden = false;
    const rb = $("#risk-form").balance;
    if (!rb.value) rb.placeholder = `${a.balance} (MT5)`;
    $("#acct-badge").innerHTML = `<span class="badge ${a.account_type === "demo" ? "ok" : "bad"}">${a.account_type === "demo" ? t("demo") : t("real")}</span>`
      + (s.source === "MOCK" ? ` <span class="badge warn">MOCK</span>` : "");
    const tiles = [
      [t("balance_l"), money(a.balance), a.currency],
      [t("equity"), money(a.equity), ""],
      [t("floating"), money(s.totals.floating), "", polarity(s.totals.floating)],
      [t("today_pl"), money(d.total), d.percent != null ? `${signed(d.percent)}% / ${d.limit_percent}%` : "", polarity(d.total)],
      [t("margin_level"), a.margin_level != null ? Math.round(a.margin_level) + "%" : "—", ""],
      [t("free_margin"), money(a.free_margin), `1:${a.leverage}`],
    ];
    $("#acct-summary").innerHTML = tiles.map(([k, v, sub, cls]) =>
      `<div><small>${esc(k)}</small><b class="${cls || ""}">${esc(String(v))}</b>${sub ? `<small class="num">${esc(sub)}</small>` : ""}</div>`).join("");
    $("#acct-note").textContent = `${a.server} · #${a.login} · ${t("read_only")}`
      + (a.account_type === "demo" ? "" : ` ⚠ ${t("real_warning")}`);

    const ws = s.warnings;
    $("#risk-card").hidden = !ws.length;
    $("#risk-list").innerHTML = ws.map(w =>
      `<li class="${w.level}">${w.level === "critical" ? "⛔" : "⚠️"} <span dir="auto">${esc(state.lang === "ar" ? w.text_ar : w.text_en)}</span></li>`).join("");

    $("#pos-count").textContent = s.positions.length ? `(${s.positions.length})` : "";
    $("#pos-list").innerHTML = s.positions.length ? s.positions.map(p => `<li>
        <div class="pm">
          <div class="pt"><b>${esc(p.symbol)}</b> <span class="badge ${p.direction === "buy" ? "ok" : "bad"}">${p.direction === "buy" ? t("buy") : t("sell")}</span> <bdi dir="ltr">${p.volume}</bdi></div>
          <div class="ps"><bdi dir="ltr">${p.price_open} → ${p.price_current}</bdi></div>
          <div class="ps"><bdi dir="ltr">SL ${p.sl ?? "—"} · TP ${p.tp ?? "—"}</bdi>
            ${p.risk_money == null ? ` <span class="badge bad">${t("no_sl")}</span>`
              : ` · ${t("risk_l")} <bdi dir="ltr">${money(p.risk_money)} (${p.risk_percent}%)</bdi>`}</div>
        </div>
        <div class="pp ${polarity(p.profit)}">${money(p.profit)}</div>
      </li>`).join("") : `<li class="muted">${t("no_positions")}</li>`;
    const tot = s.totals;
    $("#pos-risk").innerHTML = s.positions.length
      ? `${t("open_risk_total")}: <bdi dir="ltr">${money(tot.open_risk_money)} (${tot.open_risk_percent ?? 0}%)</bdi>${tot.has_unprotected ? " + ∞" : ""}`
      : "";
  }

  $("#btn-import").addEventListener("click", async () => {
    try { const r = await api("/api/journal-import?days=30", { method: "POST" }); toast(`${t("imported")}: ${r.added}`); loadJournal(); }
    catch (e) { toast(e.message, 6000); }
  });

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

  // The PC stores times in UTC ("YYYY-MM-DD HH:MM:SS"); show them in the phone's own time.
  function localTime(s) {
    if (!s) return "";
    const d = new Date(String(s).replace(" ", "T") + "Z");
    if (isNaN(d)) return String(s).slice(5, 16);
    const p = n => String(n).padStart(2, "0");
    return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`;
  }

  function alertItem(a, triggered) {
    const li = document.createElement("li");
    const sub = triggered
      ? `${t("fired_at")} ${esc(localTime(a.triggered_at))} @ ${esc(String(a.trigger_value ?? ""))}`
      : (a.last_error ? `<span class="error">${t("error_label")}: ${esc(a.last_error)}</span>`
                      : (a.last_detail ? `${t("now_value")}: ${esc(a.last_detail)}` : ""));
    li.innerHTML = `<div class="ai">
        <div class="ad" dir="auto"><span class="anum">#${esc(String(a.id))}</span> ${esc(state.lang === "ar" ? a.description_ar : a.description)}${a.created_by === "agent" ? ` <span class="badge ok">${t("by_ai")}</span>` : ""}${a.created_by === "external" ? ` <span class="badge ok">${t("by_external")}</span>` : ""}</div>
        ${a.note ? `<div class="an" dir="auto">📝 ${esc(a.note)}</div>` : ""}
        <div class="as">🕒 ${t("set_at")} ${esc(localTime(a.created_at))}</div>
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
      f.ai_daily_budget.value = s.ai_daily_budget;
      f.max_total_risk_percent.value = s.limits.max_total_risk_percent;
      f.max_daily_loss_percent.value = s.limits.max_daily_loss_percent;
      f.max_open_positions.value = s.limits.max_open_positions;
      f.risk_notifications.checked = s.risk_notifications;
      f.auto_import_mt5.checked = s.auto_import_mt5;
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
        <dt>${t("execution")}</dt><dd><span class="badge ${s.execution_enabled ? "bad" : "ok"}">${s.execution_enabled ? t("exec_on") : t("off")}</span></dd>`;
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
        max_risk_percent: Number(f.max_risk_percent.value),
        max_total_risk_percent: Number(f.max_total_risk_percent.value),
        max_daily_loss_percent: Number(f.max_daily_loss_percent.value),
        max_open_positions: Number(f.max_open_positions.value),
        risk_notifications: f.risk_notifications.checked, auto_import_mt5: f.auto_import_mt5.checked,
        ai_daily_budget: Number(f.ai_daily_budget.value) } });
      msg.className = "ok small"; msg.textContent = t("saved");
    } catch (e) { msg.className = "error"; msg.textContent = e.message; }
  });

  $("#btn-lock").addEventListener("click", () => api("/api/lock", { method: "POST", authCall: true }).finally(() => showScreen("lock")));
  $("#btn-logout").addEventListener("click", () => api("/api/logout", { method: "POST", authCall: true }).finally(() => { localSet("conversation", ""); showScreen("login"); }));

  boot();
})();
