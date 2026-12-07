package net.clickarr.core.common

/**
 * Self-contained, zero-CDN HTML page for the temporary LAN diagnostics viewer.
 * Fetches redacted data from the sibling JSON and plain-text endpoints under [token].
 */
object DiagnosticsHtml {
    fun render(token: String, deviceName: String): String {
        val safeName = escapeHtml(deviceName.ifBlank { "Clickarr TV" })
        val safeToken = escapeHtml(token)
        return buildString {
            append("<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n<meta charset=\"utf-8\">\n")
            append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">\n")
            append("<title>Clickarr Diagnostics - ").append(safeName).append("</title>\n")
            append("<style>\n").append(STYLE).append("\n</style>\n</head>\n<body>\n")
            append(bodyMarkup(safeName, safeToken))
            append("<script>\nconst BASE = \"/").append(safeToken).append("\";\n")
            append(SCRIPT).append("\n</script>\n</body>\n</html>\n")
        }
    }

    private fun bodyMarkup(safeName: String, safeToken: String): String = """
<header>
  <div>
    <h1>Clickarr Diagnostics - $safeName</h1>
    <div class="sub">Temporary local viewer. Tokens are redacted.</div>
  </div>
  <div class="bar" style="margin:0">
    <button id="refreshBtn" type="button">Refresh</button>
    <button id="copyBtn" type="button">Copy report</button>
    <a class="btn" href="/$safeToken/clickarr-diagnostics.txt" download="clickarr-diagnostics.txt">Download .txt</a>
    <label class="toggle"><input id="autoChk" type="checkbox"> Auto-refresh (3s)</label>
  </div>
</header>
<div class="bar">
  <button class="flt active" data-f="all" type="button">All</button>
  <button class="flt" data-f="errors" type="button">Warnings &amp; errors</button>
  <button class="flt" data-f="playback" type="button">Playback</button>
  <button class="flt" data-f="sync" type="button">Sync</button>
  <input id="q" type="search" placeholder="Search logs (Media3, HTTP, 404, Tune...)">
  <span id="status">Loading...</span>
</div>
<details id="sysBox">
  <summary>System &amp; channels</summary>
  <pre id="sys" class="summary"></pre>
</details>
<div id="log" class="log"></div>
""".trimIndent() + "\n"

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

    private val STYLE = """
:root{color-scheme:dark;--bg:#05070f;--panel:#0a1220;--cell:#131a36;--accent:#1479fd;--glow:#00acff;
  --text:#f2f5fa;--muted:#9aa6bd;--warn:#ffb020;--err:#ff4d5e}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--text);font:14px/1.45 system-ui,-apple-system,sans-serif;
  padding:16px;max-width:1200px;margin-inline:auto}
header{display:flex;flex-wrap:wrap;gap:12px;align-items:center;justify-content:space-between;margin-bottom:14px}
h1{margin:0;font-size:20px}
.sub{color:var(--muted);font-size:12px}
.bar{display:flex;flex-wrap:wrap;gap:8px;align-items:center;margin-bottom:12px}
button,a.btn{background:var(--cell);color:var(--text);border:1px solid #263659;border-radius:8px;
  padding:7px 12px;font:inherit;cursor:pointer;text-decoration:none}
button.active{background:var(--accent);border-color:var(--accent)}
button:hover,a.btn:hover{border-color:var(--glow)}
input[type=search]{flex:1;min-width:220px;background:var(--panel);color:var(--text);
  border:1px solid #263659;border-radius:8px;padding:8px 10px;font:inherit}
label.toggle{display:inline-flex;align-items:center;gap:6px;color:var(--muted);font-size:13px;cursor:pointer}
details{background:var(--panel);border:1px solid #1b2847;border-radius:10px;padding:10px 12px;margin-bottom:12px}
summary{cursor:pointer;font-weight:600}
pre.summary{margin:10px 0 0;font:12px/1.4 ui-monospace,SFMono-Regular,Menlo,monospace;
  white-space:pre-wrap;color:var(--muted)}
.log{background:var(--panel);border:1px solid #1b2847;border-radius:10px;padding:8px;
  font:12px/1.45 ui-monospace,SFMono-Regular,Menlo,monospace;max-height:70vh;overflow:auto}
.row{padding:4px 6px;border-bottom:1px solid #0f1b33;white-space:pre-wrap;word-break:break-word}
.row:last-child{border-bottom:none}
.lvl-ERROR{color:var(--err)}
.lvl-WARN{color:var(--warn)}
.lvl-INFO{color:var(--text)}
.lvl-DEBUG,.lvl-VERBOSE{color:var(--muted)}
.empty{padding:16px;color:var(--muted);text-align:center}
#status{color:var(--muted);font-size:12px;margin-left:auto}
""".trimIndent()

    private val SCRIPT = """
let data = { summary: [], entries: [] };
let filter = "all";
let timer = null;

function matchesFilter(e) {
  if (filter === "errors") return e.level === "WARN" || e.level === "ERROR";
  if (filter === "playback") return e.category === "playback";
  if (filter === "sync") return e.category === "sync";
  return true;
}

function render() {
  const q = document.getElementById("q").value.trim().toLowerCase();
  const counts = { all: data.entries.length, errors: 0, playback: 0, sync: 0 };
  for (const e of data.entries) {
    if (e.level === "WARN" || e.level === "ERROR") counts.errors++;
    if (e.category === "playback") counts.playback++;
    if (e.category === "sync") counts.sync++;
  }
  const names = { all: "All", errors: "Warnings & errors", playback: "Playback", sync: "Sync" };
  document.querySelectorAll(".flt").forEach(b => {
    const k = b.dataset.f;
    b.textContent = names[k] + " (" + counts[k] + ")";
    b.classList.toggle("active", k === filter);
  });
  document.getElementById("sys").textContent = data.summary.join("\n");
  const filtered = data.entries.filter(e => {
    if (!matchesFilter(e)) return false;
    if (!q) return true;
    return (e.tag + " " + e.level + " " + e.message).toLowerCase().includes(q);
  }).slice().reverse();
  const box = document.getElementById("log");
  box.textContent = "";
  if (!filtered.length) {
    const d = document.createElement("div");
    d.className = "empty";
    d.textContent = "No matching log entries.";
    box.appendChild(d);
  } else {
    const frag = document.createDocumentFragment();
    for (const e of filtered) {
      const d = document.createElement("div");
      d.className = "row lvl-" + e.level;
      d.textContent = e.time + " " + e.level[0] + "/" + e.tag + ": " + e.message;
      frag.appendChild(d);
    }
    box.appendChild(frag);
  }
  document.getElementById("status").textContent =
    "Showing " + filtered.length + " of " + data.entries.length + " entries";
}

async function load() {
  try {
    const r = await fetch(BASE + "/data.json", { cache: "no-store" });
    if (!r.ok) throw new Error("HTTP " + r.status);
    data = await r.json();
    render();
  } catch (err) {
    document.getElementById("status").textContent = "Stopped or unreachable (" + err.message + ")";
  }
}

document.querySelectorAll(".flt").forEach(b => b.addEventListener("click", () => {
  filter = b.dataset.f;
  render();
}));
document.getElementById("q").addEventListener("input", render);
document.getElementById("refreshBtn").addEventListener("click", load);
document.getElementById("autoChk").addEventListener("change", e => {
  if (timer) { clearInterval(timer); timer = null; }
  if (e.target.checked) timer = setInterval(load, 3000);
});
document.getElementById("copyBtn").addEventListener("click", async () => {
  try {
    const r = await fetch(BASE + "/clickarr-diagnostics.txt", { cache: "no-store" });
    const text = await r.text();
    await navigator.clipboard.writeText(text);
    document.getElementById("status").textContent = "Copied report to clipboard";
  } catch (err) {
    document.getElementById("status").textContent = "Copy failed; use Download .txt";
  }
});
load();
""".trimIndent()
}
