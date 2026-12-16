package net.clickarr.core.common

/**
 * Self-contained, zero-CDN responsive web app for the opt-in LAN Clickarr Channel Studio.
 * All requests stay on the local origin under `/[token]/api/...` and obey a strict CSP.
 */
object StudioHtml {
    fun render(token: String, deviceName: String): String {
        val safeName = escapeHtml(deviceName.ifBlank { "Clickarr TV" })
        val safeToken = escapeHtml(token)
        return buildString {
            append("<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n")
            append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">\n")
            append("<title>Clickarr Channel Studio - ").append(safeName).append("</title>\n")
            append("<style>\n").append(STYLE).append("\n</style>\n</head>\n<body>\n")
            append(bodyMarkup(safeName))
            append("<script>\nconst BASE = \"/").append(safeToken).append("\";\n")
            append(SCRIPT_CORE).append("\n")
            append(SCRIPT_VIEWS).append("\n")
            append(SCRIPT_ACTIONS).append("\n</script>\n</body>\n</html>\n")
        }
    }

    internal fun escapeHtml(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    private fun bodyMarkup(safeName: String): String = """
<div class="shell">
  <header class="top">
    <div class="brand">
      <div class="brand-row">
        <span class="logo-pill">CLICKARR</span>
        <h1>Channel Studio</h1>
        <span id="livePill" class="live-pill">LIVE</span>
      </div>
      <div class="sub">Managing <strong id="deviceName">$safeName</strong> on local Wi-Fi</div>
    </div>
    <button id="refreshBtn" class="btn" type="button">Refresh</button>
  </header>
  <nav class="tabs" role="tablist">
    <button class="tab active" data-tab="channels" type="button">Channels <span id="chCount" class="cnt">0</span></button>
    <button class="tab" data-tab="new" type="button">+ New Channel</button>
    <button class="tab" data-tab="groups" type="button">Groups <span id="grpCount" class="cnt">0</span></button>
  </nav>
  <div id="toast" class="toast hidden" role="status"></div>
  <main>
    <section id="panel-channels" class="panel"></section>
    <section id="panel-new" class="panel hidden"></section>
    <section id="panel-groups" class="panel hidden"></section>
  </main>
</div>
<div id="modalBackdrop" class="backdrop hidden" role="dialog" aria-modal="true">
  <div id="modalCard" class="modal"></div>
</div>
""".trimIndent() + "\n"
}

private val STYLE = """
:root{color-scheme:dark;--bg:#060e24;--panel:#0c1a3d;--surface:#122454;--cell:#182f68;--border:#213a78;
  --amber:#f5b82e;--amber-ink:#071026;--cyan:#38d9ff;--ok:#2ce58a;--err:#ff5c6c;
  --text:#f6f8ff;--muted:#9fb2d8;--dim:#6f84b0}
*{box-sizing:border-box}
body{margin:0;background:radial-gradient(circle at top,#0f2354 0%,var(--bg) 58%);color:var(--text);
  font:15px/1.45 system-ui,-apple-system,Segoe UI,Roboto,sans-serif;min-height:100vh}
.shell{max-width:1040px;margin:0 auto;padding:18px 14px 48px}
.top{display:flex;flex-wrap:wrap;gap:12px;align-items:center;justify-content:space-between;
  padding-bottom:14px;border-bottom:1px solid var(--border);margin-bottom:16px}
.brand-row{display:flex;flex-wrap:wrap;align-items:center;gap:10px}
.logo-pill{background:linear-gradient(135deg,var(--amber),#ff942e);color:var(--amber-ink);font-weight:800;
  font-size:11px;letter-spacing:.12em;padding:4px 9px;border-radius:999px}
h1{margin:0;font-size:21px;letter-spacing:-.01em}
h2{margin:0 0 12px;font-size:17px}
.sub{color:var(--muted);font-size:13px;margin-top:4px}
.live-pill{font-size:11px;font-weight:700;letter-spacing:.08em;padding:3px 9px;border-radius:999px;
  background:rgba(44,229,138,.14);color:var(--ok);border:1px solid rgba(44,229,138,.45)}
.live-pill.off{background:rgba(255,92,108,.14);color:var(--err);border-color:rgba(255,92,108,.45)}
.tabs{display:flex;gap:8px;margin-bottom:16px;flex-wrap:wrap}
.tab{background:var(--panel);color:var(--muted);border:1px solid var(--border);border-radius:10px;
  padding:9px 14px;font:inherit;font-weight:600;cursor:pointer;display:inline-flex;align-items:center;gap:6px}
.tab.active{background:var(--amber);color:var(--amber-ink);border-color:var(--amber)}
.cnt{font-size:12px;opacity:.85;background:rgba(0,0,0,.22);padding:1px 7px;border-radius:999px}
.toast{padding:11px 14px;border-radius:10px;margin-bottom:14px;font-weight:500;
  background:rgba(56,217,255,.14);border:1px solid rgba(56,217,255,.45);color:var(--text)}
.toast.ok{background:rgba(44,229,138,.14);border-color:rgba(44,229,138,.45)}
.toast.err{background:rgba(255,92,108,.16);border-color:rgba(255,92,108,.55)}
.hidden{display:none!important}
.card{background:var(--panel);border:1px solid var(--border);border-radius:14px;padding:14px;margin-bottom:12px}
.ch-row{display:flex;flex-wrap:wrap;gap:12px;align-items:center;justify-content:space-between}
.ch-main{display:flex;gap:12px;align-items:flex-start;min-width:0;flex:1 1 280px}
.ch-num{font-size:20px;font-weight:800;font-variant-numeric:tabular-nums;color:var(--amber);
  min-width:44px;text-align:center;padding:6px 8px;border-radius:10px;background:var(--surface);
  border:1px solid var(--border)}
.ch-info{min-width:0;flex:1}
.ch-head{display:flex;flex-wrap:wrap;align-items:center;gap:8px}
.ch-name{font-size:16px;font-weight:700;word-break:break-word}
.badge-pill{display:inline-flex;align-items:center;padding:2px 8px;border-radius:6px;font-size:11px;
  font-weight:800;letter-spacing:.08em;text-transform:uppercase;color:#fff;background:var(--surface);
  border:1.5px solid var(--cyan)}
.on-now{color:var(--cyan);font-size:13px;margin-top:4px;word-break:break-word}
.on-now.idle{color:var(--dim)}
.tags{display:flex;flex-wrap:wrap;gap:6px;margin-top:7px}
.tag{font-size:11px;font-weight:600;color:var(--muted);background:var(--surface);
  border:1px solid var(--border);padding:2px 8px;border-radius:999px}
.tag.hi{color:var(--amber);border-color:rgba(245,184,46,.45)}
.ch-acts{display:flex;flex-wrap:wrap;gap:6px;align-items:center}
.btn{background:var(--surface);color:var(--text);border:1px solid var(--border);border-radius:9px;
  padding:8px 12px;font:inherit;font-size:13px;font-weight:600;cursor:pointer;min-height:38px}
.btn:hover:not(:disabled){border-color:var(--cyan)}
.btn:disabled{opacity:.4;cursor:not-allowed}
.btn.primary{background:var(--amber);color:var(--amber-ink);border-color:var(--amber)}
.btn.danger{color:var(--err);border-color:rgba(255,92,108,.45)}
.btn.danger:hover:not(:disabled){background:rgba(255,92,108,.14)}
.btn.star{font-size:17px;padding:6px 10px;color:var(--dim)}
.btn.star.on{color:var(--amber);border-color:rgba(245,184,46,.6)}
.form-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(220px,1fr));gap:12px}
.field{display:flex;flex-direction:column;gap:5px;margin-bottom:12px}
.field label{font-size:12px;font-weight:700;letter-spacing:.06em;text-transform:uppercase;color:var(--muted)}
input[type=text],input[type=number],select{width:100%;background:var(--bg);color:var(--text);
  border:1px solid var(--border);border-radius:9px;padding:10px 11px;font:inherit;min-height:40px}
input:focus,select:focus{outline:none;border-color:var(--cyan)}
.check-row{display:flex;align-items:center;gap:9px;cursor:pointer;padding:10px 12px;
  background:var(--surface);border:1px solid var(--border);border-radius:10px;margin-bottom:12px}
.check-row input{width:18px;height:18px;accent-color:var(--amber)}
.badge-grid{display:flex;flex-wrap:wrap;gap:7px}
.badge-opt{background:var(--surface);color:var(--text);border:1.5px solid var(--border);border-radius:9px;
  padding:6px 10px;font:inherit;font-size:12px;font-weight:700;cursor:pointer;display:inline-flex;
  align-items:center;gap:6px}
.badge-opt.sel{box-shadow:0 0 0 2px var(--amber);border-color:var(--amber)}
.dot{width:9px;height:9px;border-radius:50%;display:inline-block}
.grp-head{display:flex;flex-wrap:wrap;gap:8px;align-items:center;margin-bottom:10px}
.grp-head input{flex:1 1 180px}
.member-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(200px,1fr));gap:7px;margin-top:8px}
.member-item{display:flex;align-items:center;gap:8px;padding:8px 10px;border-radius:9px;
  background:var(--surface);border:1px solid var(--border);cursor:pointer;font-size:13px}
.member-item input{width:16px;height:16px;accent-color:var(--amber)}
.empty{text-align:center;color:var(--muted);padding:28px 16px}
.backdrop{position:fixed;inset:0;background:rgba(3,7,18,.78);display:flex;align-items:center;
  justify-content:center;padding:14px;z-index:50;overflow:auto}
.modal{width:100%;max-width:560px;max-height:92vh;overflow:auto;background:var(--panel);
  border:1px solid var(--border);border-radius:16px;padding:18px}
.modal-foot{display:flex;gap:8px;justify-content:flex-end;margin-top:14px;flex-wrap:wrap}
.row-inline{display:flex;gap:8px;flex-wrap:wrap;align-items:center}
@media (max-width:600px){.ch-acts{width:100%}.ch-acts .btn{flex:1 1 auto;text-align:center}}
""".trimIndent()

private val SCRIPT_CORE = """
let state = { deviceName: "", channels: [], groups: [], libraries: [], badges: [] };
let activeTab = "channels";
let toastTimer = null;
let newDraft = {
  libKey: "", name: "", number: "", recentlyAdded: false,
  genre: "", decade: "", badgeCode: "", order: "SHUFFLE", rounding: 30
};

function el(tag, cls, text) {
  const node = document.createElement(tag);
  if (cls) node.className = cls;
  if (text !== undefined && text !== null) node.textContent = String(text);
  return node;
}

function showToast(msg, kind) {
  const box = document.getElementById("toast");
  box.textContent = msg;
  box.className = "toast " + (kind || "ok");
  if (toastTimer) clearTimeout(toastTimer);
  toastTimer = setTimeout(() => box.classList.add("hidden"), 4500);
}

function setLive(ok) {
  const pill = document.getElementById("livePill");
  pill.textContent = ok ? "LIVE" : "OFFLINE";
  pill.classList.toggle("off", !ok);
}

async function apiGet(path) {
  const r = await fetch(BASE + path, { cache: "no-store" });
  const data = await r.json().catch(() => ({ ok: false, error: "Invalid server response" }));
  if (!r.ok || data.ok === false) throw new Error(data.error || ("HTTP " + r.status));
  return data;
}

async function apiPost(path, body) {
  const r = await fetch(BASE + path, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    cache: "no-store",
    body: JSON.stringify(body || {})
  });
  const data = await r.json().catch(() => ({ ok: false, error: "Invalid server response" }));
  if (!r.ok || data.ok === false) throw new Error(data.error || ("HTTP " + r.status));
  return data;
}

async function loadState(silent) {
  try {
    state = await apiGet("/api/state");
    setLive(true);
    document.getElementById("deviceName").textContent = state.deviceName || "Clickarr TV";
    document.getElementById("chCount").textContent = String(state.channels.length);
    document.getElementById("grpCount").textContent = String(state.groups.length);
    if (!newDraft.libKey && state.libraries.length) {
      const first = state.libraries[0];
      newDraft.libKey = first.providerId + "|" + first.itemId;
    }
    renderAll();
  } catch (err) {
    setLive(false);
    if (!silent) showToast("Studio unreachable: " + err.message, "err");
  }
}

function switchTab(tab) {
  activeTab = tab;
  document.querySelectorAll(".tab").forEach(b => b.classList.toggle("active", b.dataset.tab === tab));
  ["channels", "new", "groups"].forEach(k => {
    document.getElementById("panel-" + k).classList.toggle("hidden", k !== tab);
  });
}

function makeBadgePill(code, accent) {
  const pill = el("span", "badge-pill", code);
  if (accent) {
    pill.style.borderColor = accent;
    pill.style.background = "linear-gradient(180deg," + accent + "44,#0b0f1ae0)";
  }
  return pill;
}

function fillerLabel(mode) {
  if (mode === "TRAILERS") return "Trailers";
  if (mode === "PROMO_CARD") return "Promo card";
  if (mode === "OFF") return "No filler";
  if (mode === "CUSTOM_POOL") return "Custom filler";
  return "";
}

function closeModal() {
  document.getElementById("modalBackdrop").classList.add("hidden");
  document.getElementById("modalCard").textContent = "";
}

function openModal(content) {
  const card = document.getElementById("modalCard");
  card.textContent = "";
  card.appendChild(content);
  document.getElementById("modalBackdrop").classList.remove("hidden");
}

function openConfirm(title, message, confirmLabel, onConfirm) {
  const box = el("div");
  box.appendChild(el("h2", "", title));
  box.appendChild(el("p", "sub", message));
  const foot = el("div", "modal-foot");
  const cancelBtn = el("button", "btn", "Cancel");
  cancelBtn.type = "button";
  cancelBtn.addEventListener("click", closeModal);
  const okBtn = el("button", "btn danger", confirmLabel);
  okBtn.type = "button";
  okBtn.addEventListener("click", async () => {
    okBtn.disabled = true;
    await onConfirm();
    closeModal();
  });
  foot.append(cancelBtn, okBtn);
  box.appendChild(foot);
  openModal(box);
}
""".trimIndent()

private val SCRIPT_VIEWS = """
function renderAll() {
  renderChannels();
  renderNewChannel();
  renderGroups();
}

function renderChannels() {
  const root = document.getElementById("panel-channels");
  root.textContent = "";
  if (!state.channels.length) {
    const empty = el("div", "card empty", "No channels yet. Open + New Channel to create your first channel.");
    root.appendChild(empty);
    return;
  }
  const regulars = state.channels.filter(c => !c.holiday);
  const regIndex = new Map(regulars.map((c, idx) => [c.id, idx]));
  for (const ch of state.channels) {
    const card = el("div", "card ch-row");
    const main = el("div", "ch-main");
    main.appendChild(el("div", "ch-num", ch.number));
    const info = el("div", "ch-info");
    const head = el("div", "ch-head");
    if (ch.badgeCode) head.appendChild(makeBadgePill(ch.badgeCode, ch.badgeAccent));
    else if (ch.glyphName) head.appendChild(el("span", "tag", ch.glyphName));
    head.appendChild(el("span", "ch-name", ch.name));
    info.appendChild(head);
    const nowText = ch.onNow ? ("On Now: " + ch.onNow) : "On Now: Ready";
    info.appendChild(el("div", ch.onNow ? "on-now" : "on-now idle", nowText));
    const tags = el("div", "tags");
    tags.appendChild(el("span", "tag", ch.order === "SHUFFLE" ? "Shuffle" : "In order"));
    tags.appendChild(el("span", "tag", ch.slotRoundingMinutes ? (ch.slotRoundingMinutes + "m slots") : "Back to back"));
    if (ch.hasDayparts) tags.appendChild(el("span", "tag hi", "Dayparts"));
    const fl = fillerLabel(ch.fillerMode);
    if (fl) tags.appendChild(el("span", "tag", fl));
    if (ch.holiday) tags.appendChild(el("span", "tag hi", "Holiday: " + ch.holiday));
    info.appendChild(tags);
    main.appendChild(info);

    const acts = el("div", "ch-acts");
    const starBtn = el("button", "btn star" + (ch.favorite ? " on" : ""), ch.favorite ? "\u2605" : "\u2606");
    starBtn.type = "button";
    starBtn.title = ch.favorite ? "Remove favorite" : "Add favorite";
    starBtn.addEventListener("click", () => toggleFavorite(ch));
    acts.appendChild(starBtn);

    if (!ch.holiday) {
      const idx = regIndex.get(ch.id);
      const upBtn = el("button", "btn", "\u2191");
      upBtn.type = "button";
      upBtn.title = "Move up";
      upBtn.disabled = idx <= 0;
      upBtn.addEventListener("click", () => moveChannel(regulars, idx, -1));
      const downBtn = el("button", "btn", "\u2193");
      downBtn.type = "button";
      downBtn.title = "Move down";
      downBtn.disabled = idx >= regulars.length - 1;
      downBtn.addEventListener("click", () => moveChannel(regulars, idx, 1));
      acts.append(upBtn, downBtn);
    }

    const editBtn = el("button", "btn", "Edit");
    editBtn.type = "button";
    editBtn.addEventListener("click", () => openEditModal(ch));
    const delBtn = el("button", "btn danger", "Delete");
    delBtn.type = "button";
    delBtn.addEventListener("click", () => {
      openConfirm("Delete channel", "Delete \"" + ch.name + "\" (#" + ch.number + ")?", "Delete", () => deleteChannel(ch));
    });
    acts.append(editBtn, delBtn);
    card.append(main, acts);
    root.appendChild(card);
  }
}

function buildBadgePicker(selected, includeKeep, onSelect) {
  const wrap = el("div", "badge-grid");
  const choices = [];
  if (includeKeep) choices.push({ code: "__keep__", label: "Keep icon", accentHex: "" });
  choices.push({ code: "", label: "None", accentHex: "" });
  for (const b of state.badges) choices.push(b);
  for (const item of choices) {
    const btn = el("button", "badge-opt" + (selected === item.code ? " sel" : ""));
    btn.type = "button";
    if (item.accentHex) {
      const dot = el("span", "dot");
      dot.style.background = item.accentHex;
      btn.appendChild(dot);
    }
    btn.appendChild(document.createTextNode(item.code && item.code !== "__keep__" ? item.code : item.label));
    btn.addEventListener("click", () => {
      wrap.querySelectorAll(".badge-opt").forEach(x => x.classList.remove("sel"));
      btn.classList.add("sel");
      onSelect(item.code);
    });
    wrap.appendChild(btn);
  }
  return wrap;
}

function renderNewChannel() {
  const root = document.getElementById("panel-new");
  root.textContent = "";
  const card = el("div", "card");
  card.appendChild(el("h2", "", "Create a New Channel"));
  if (!state.libraries.length) {
    card.appendChild(el("div", "empty", "No connected server libraries found. Connect Plex or Jellyfin on your TV first."));
    root.appendChild(card);
    return;
  }
  const form = el("form");
  const grid1 = el("div", "form-grid");

  const libField = el("div", "field");
  libField.appendChild(el("label", "", "Server Library"));
  const libSel = el("select");
  for (const lib of state.libraries) {
    const opt = el("option");
    opt.value = lib.providerId + "|" + lib.itemId;
    opt.textContent = lib.name + " (" + lib.kind.replace("_", " ").toLowerCase() + " \u00b7 " + lib.serverName + ")";
    if (opt.value === newDraft.libKey) opt.selected = true;
    libSel.appendChild(opt);
  }
  libSel.addEventListener("change", () => { newDraft.libKey = libSel.value; });
  libField.appendChild(libSel);

  const nameField = el("div", "field");
  nameField.appendChild(el("label", "", "Channel Name (optional)"));
  const nameIn = el("input");
  nameIn.type = "text";
  nameIn.placeholder = "Auto from library or filter";
  nameIn.value = newDraft.name;
  nameIn.addEventListener("input", () => { newDraft.name = nameIn.value; });
  nameField.appendChild(nameIn);

  const numField = el("div", "field");
  numField.appendChild(el("label", "", "Channel Number (optional)"));
  const numIn = el("input");
  numIn.type = "number";
  numIn.min = "1";
  numIn.placeholder = "Next free number";
  numIn.value = newDraft.number;
  numIn.addEventListener("input", () => { newDraft.number = numIn.value; });
  numField.appendChild(numIn);

  grid1.append(libField, nameField, numField);
  form.appendChild(grid1);

  const recentRow = el("label", "check-row");
  const recentChk = el("input");
  recentChk.type = "checkbox";
  recentChk.checked = newDraft.recentlyAdded;
  recentRow.append(recentChk, document.createTextNode("Recently Added channel (newest items in this library)"));
  form.appendChild(recentRow);

  const filterGrid = el("div", "form-grid" + (newDraft.recentlyAdded ? " hidden" : ""));
  const genreField = el("div", "field");
  genreField.appendChild(el("label", "", "Genre Filter (optional)"));
  const genreIn = el("input");
  genreIn.type = "text";
  genreIn.placeholder = "e.g. Comedy, Sci-Fi";
  genreIn.value = newDraft.genre;
  genreIn.addEventListener("input", () => { newDraft.genre = genreIn.value; });
  genreField.appendChild(genreIn);

  const decField = el("div", "field");
  decField.appendChild(el("label", "", "Decade Filter (optional)"));
  const decIn = el("input");
  decIn.type = "text";
  decIn.placeholder = "e.g. 1980 or 1990s";
  decIn.value = newDraft.decade;
  decIn.addEventListener("input", () => { newDraft.decade = decIn.value; });
  decField.appendChild(decIn);

  filterGrid.append(genreField, decField);
  form.appendChild(filterGrid);
  recentChk.addEventListener("change", () => {
    newDraft.recentlyAdded = recentChk.checked;
    filterGrid.classList.toggle("hidden", newDraft.recentlyAdded);
  });

  const grid2 = el("div", "form-grid");
  const ordField = el("div", "field");
  ordField.appendChild(el("label", "", "Playback Order"));
  const ordSel = el("select");
  [["SHUFFLE", "Shuffle"], ["SEQUENTIAL", "In order"]].forEach(([v, t]) => {
    const o = el("option", "", t);
    o.value = v;
    if (v === newDraft.order) o.selected = true;
    ordSel.appendChild(o);
  });
  ordSel.addEventListener("change", () => { newDraft.order = ordSel.value; });
  ordField.appendChild(ordSel);

  const rndField = el("div", "field");
  rndField.appendChild(el("label", "", "Time Slot Rounding"));
  const rndSel = el("select");
  [[0, "None (back to back)"], [15, "15 minutes"], [30, "30 minutes"], [60, "60 minutes"]].forEach(([v, t]) => {
    const o = el("option", "", t);
    o.value = String(v);
    if (v === newDraft.rounding) o.selected = true;
    rndSel.appendChild(o);
  });
  rndSel.addEventListener("change", () => { newDraft.rounding = Number(rndSel.value); });
  rndField.appendChild(rndSel);
  grid2.append(ordField, rndField);
  form.appendChild(grid2);

  const badgeField = el("div", "field");
  badgeField.appendChild(el("label", "", "Network Badge"));
  badgeField.appendChild(buildBadgePicker(newDraft.badgeCode, false, code => { newDraft.badgeCode = code; }));
  form.appendChild(badgeField);

  const submitBtn = el("button", "btn primary", "Create Channel");
  submitBtn.type = "submit";
  form.appendChild(submitBtn);
  form.addEventListener("submit", async ev => {
    ev.preventDefault();
    submitBtn.disabled = true;
    submitBtn.textContent = "Building lineup...";
    try {
      await createChannel();
    } finally {
      submitBtn.disabled = false;
      submitBtn.textContent = "Create Channel";
    }
  });
  card.appendChild(form);
  root.appendChild(card);
}

function renderGroups() {
  const root = document.getElementById("panel-groups");
  root.textContent = "";
  const addCard = el("div", "card");
  addCard.appendChild(el("h2", "", "Create Channel Group"));
  const addRow = el("form", "row-inline");
  const addIn = el("input");
  addIn.type = "text";
  addIn.placeholder = "Group name (e.g. Kids, 90s Night, Sci-Fi)";
  addIn.style.flex = "1 1 220px";
  const addBtn = el("button", "btn primary", "Create Group");
  addBtn.type = "submit";
  addRow.append(addIn, addBtn);
  addRow.addEventListener("submit", async ev => {
    ev.preventDefault();
    const name = addIn.value.trim();
    if (!name) return;
    addBtn.disabled = true;
    try {
      await apiPost("/api/groups", { action: "create", name });
      addIn.value = "";
      showToast("Created group \"" + name + "\"", "ok");
      await loadState(false);
    } catch (err) {
      showToast(err.message, "err");
    } finally {
      addBtn.disabled = false;
    }
  });
  addCard.appendChild(addRow);
  root.appendChild(addCard);

  if (!state.groups.length) {
    root.appendChild(el("div", "card empty", "No channel groups yet. Create one above to organize the TV guide."));
    return;
  }
  for (const grp of state.groups) {
    const card = el("div", "card");
    const head = el("div", "grp-head");
    const nameIn = el("input");
    nameIn.type = "text";
    nameIn.value = grp.name;
    const renameBtn = el("button", "btn", "Rename");
    renameBtn.type = "button";
    renameBtn.addEventListener("click", async () => {
      try {
        await apiPost("/api/groups", { action: "rename", id: grp.id, name: nameIn.value.trim() });
        showToast("Renamed group", "ok");
        await loadState(false);
      } catch (err) {
        showToast(err.message, "err");
      }
    });
    const delBtn = el("button", "btn danger", "Delete");
    delBtn.type = "button";
    delBtn.addEventListener("click", () => {
      openConfirm("Delete group", "Remove group \"" + grp.name + "\"? Channels stay untouched.", "Delete", async () => {
        try {
          await apiPost("/api/groups", { action: "delete", id: grp.id });
          showToast("Deleted group \"" + grp.name + "\"", "ok");
          await loadState(false);
        } catch (err) {
          showToast(err.message, "err");
        }
      });
    });
    head.append(nameIn, renameBtn, delBtn);
    card.appendChild(head);

    const memberSet = new Set(grp.channelIds || []);
    card.appendChild(el("div", "sub", memberSet.size + " of " + state.channels.length + " channels selected"));
    const grid = el("div", "member-grid");
    for (const ch of state.channels) {
      const lbl = el("label", "member-item");
      const chk = el("input");
      chk.type = "checkbox";
      chk.checked = memberSet.has(ch.id);
      chk.addEventListener("change", async () => {
        if (chk.checked) memberSet.add(ch.id);
        else memberSet.delete(ch.id);
        try {
          await apiPost("/api/groups", { action: "setMembers", id: grp.id, channelIds: Array.from(memberSet) });
          await loadState(false);
        } catch (err) {
          showToast(err.message, "err");
          await loadState(true);
        }
      });
      lbl.append(chk, document.createTextNode("#" + ch.number + " " + ch.name));
      grid.appendChild(lbl);
    }
    card.appendChild(grid);
    root.appendChild(card);
  }
}
""".trimIndent()

private val SCRIPT_ACTIONS = """
function openEditModal(ch) {
  const hasNonBadgeIcon = !ch.badgeCode && Boolean(ch.glyphName || ch.hasCustomIcon);
  let selectedBadge = ch.badgeCode || (hasNonBadgeIcon ? "__keep__" : "");
  const form = el("form");
  form.appendChild(el("h2", "", "Edit Channel #" + ch.number));

  const grid1 = el("div", "form-grid");
  const nameField = el("div", "field");
  nameField.appendChild(el("label", "", "Name"));
  const nameIn = el("input");
  nameIn.type = "text";
  nameIn.required = true;
  nameIn.value = ch.name;
  nameField.appendChild(nameIn);

  const numField = el("div", "field");
  numField.appendChild(el("label", "", "Number"));
  const numIn = el("input");
  numIn.type = "number";
  numIn.min = "1";
  numIn.required = true;
  numIn.value = String(ch.number);
  numField.appendChild(numIn);
  grid1.append(nameField, numField);
  form.appendChild(grid1);

  const badgeField = el("div", "field");
  badgeField.appendChild(el("label", "", "Network Badge"));
  badgeField.appendChild(buildBadgePicker(selectedBadge, hasNonBadgeIcon, code => { selectedBadge = code; }));
  form.appendChild(badgeField);

  const grid2 = el("div", "form-grid");
  const ordField = el("div", "field");
  ordField.appendChild(el("label", "", "Order"));
  const ordSel = el("select");
  [["SHUFFLE", "Shuffle"], ["SEQUENTIAL", "In order"]].forEach(([v, t]) => {
    const o = el("option", "", t);
    o.value = v;
    if (v === ch.order) o.selected = true;
    ordSel.appendChild(o);
  });
  ordField.appendChild(ordSel);

  const rndField = el("div", "field");
  rndField.appendChild(el("label", "", "Slot Rounding"));
  const rndSel = el("select");
  [[0, "None"], [15, "15m"], [30, "30m"], [60, "60m"]].forEach(([v, t]) => {
    const o = el("option", "", t);
    o.value = String(v);
    if (v === (ch.slotRoundingMinutes || 0)) o.selected = true;
    rndSel.appendChild(o);
  });
  rndField.appendChild(rndSel);

  const fillField = el("div", "field");
  fillField.appendChild(el("label", "", "Gap Filler"));
  const fillSel = el("select");
  const fillOpts = [
    ["DEFAULT", "Default"], ["TRAILERS", "Trailers"], ["PROMO_CARD", "Promo card"], ["OFF", "Off"]
  ];
  if (ch.fillerMode === "CUSTOM_POOL") fillOpts.push(["CUSTOM_POOL", "Custom pool (keep)"]);
  fillOpts.forEach(([v, t]) => {
    const o = el("option", "", t);
    o.value = v;
    if (v === (ch.fillerMode || "DEFAULT")) o.selected = true;
    fillSel.appendChild(o);
  });
  fillField.appendChild(fillSel);
  grid2.append(ordField, rndField, fillField);
  form.appendChild(grid2);

  const dpRow = el("label", "check-row");
  const dpChk = el("input");
  dpChk.type = "checkbox";
  dpChk.checked = Boolean(ch.hasDayparts);
  dpRow.append(dpChk, document.createTextNode("4-block Daypart Schedule (Morning / Afternoon / Prime Time / Late Night)"));
  form.appendChild(dpRow);

  const foot = el("div", "modal-foot");
  const cancelBtn = el("button", "btn", "Cancel");
  cancelBtn.type = "button";
  cancelBtn.addEventListener("click", closeModal);
  const saveBtn = el("button", "btn primary", "Save Changes");
  saveBtn.type = "submit";
  foot.append(cancelBtn, saveBtn);
  form.appendChild(foot);

  form.addEventListener("submit", async ev => {
    ev.preventDefault();
    saveBtn.disabled = true;
    try {
      const rounding = Number(rndSel.value);
      await apiPost("/api/channels/" + encodeURIComponent(ch.id) + "/update", {
        name: nameIn.value.trim(),
        number: Number(numIn.value),
        order: ordSel.value,
        slotRoundingMinutes: rounding > 0 ? rounding : null,
        badgeCode: selectedBadge,
        fillerMode: fillSel.value,
        hasDayparts: dpChk.checked
      });
      closeModal();
      showToast("Saved \"" + nameIn.value.trim() + "\"", "ok");
      await loadState(false);
    } catch (err) {
      showToast(err.message, "err");
      saveBtn.disabled = false;
    }
  });
  openModal(form);
}

async function toggleFavorite(ch) {
  try {
    await apiPost("/api/channels/" + encodeURIComponent(ch.id) + "/favorite", { favorite: !ch.favorite });
    await loadState(false);
  } catch (err) {
    showToast(err.message, "err");
  }
}

async function moveChannel(regulars, idx, delta) {
  const target = idx + delta;
  if (target < 0 || target >= regulars.length) return;
  const ids = regulars.map(c => c.id);
  const moved = ids.splice(idx, 1)[0];
  ids.splice(target, 0, moved);
  try {
    await apiPost("/api/channels/reorder", { orderedIds: ids });
    await loadState(false);
  } catch (err) {
    showToast(err.message, "err");
  }
}

async function deleteChannel(ch) {
  try {
    await apiPost("/api/channels/" + encodeURIComponent(ch.id) + "/delete", {});
    showToast("Deleted \"" + ch.name + "\"", "ok");
    await loadState(false);
  } catch (err) {
    showToast(err.message, "err");
  }
}

async function createChannel() {
  const parts = (newDraft.libKey || "").split("|");
  if (parts.length < 2 || !parts[0]) {
    showToast("Select a library first", "err");
    return;
  }
  const numVal = Number(newDraft.number);
  const payload = {
    libraryProviderId: parts[0],
    libraryItemId: parts.slice(1).join("|"),
    name: newDraft.name.trim() || null,
    number: numVal > 0 ? numVal : null,
    order: newDraft.order,
    slotRoundingMinutes: newDraft.rounding > 0 ? newDraft.rounding : null,
    badgeCode: newDraft.badgeCode || null,
    recentlyAdded: Boolean(newDraft.recentlyAdded),
    genre: newDraft.recentlyAdded ? null : (newDraft.genre.trim() || null),
    decade: newDraft.recentlyAdded ? null : (newDraft.decade.trim() || null)
  };
  try {
    const res = await apiPost("/api/channels", payload);
    newDraft.name = "";
    newDraft.number = "";
    newDraft.genre = "";
    newDraft.decade = "";
    showToast("Created channel #" + res.number + " " + res.name, "ok");
    await loadState(false);
    switchTab("channels");
  } catch (err) {
    showToast(err.message, "err");
  }
}

document.querySelectorAll(".tab").forEach(b => b.addEventListener("click", () => switchTab(b.dataset.tab)));
document.getElementById("refreshBtn").addEventListener("click", () => loadState(false));
document.getElementById("modalBackdrop").addEventListener("click", ev => {
  if (ev.target.id === "modalBackdrop") closeModal();
});
loadState(false);
""".trimIndent()
