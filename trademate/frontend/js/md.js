// Minimal, safe Markdown -> HTML for the agent's answers.
// Everything is HTML-escaped FIRST, so the AI's text can never inject scripts.
// Supports: headings, **bold**, *italic* / _italic_, `code`, lists, tables, ---.
(function () {
  function esc(s) {
    return s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
            .replace(/"/g, "&quot;").replace(/'/g, "&#39;");
  }
  function inline(s) {
    return esc(s)
      .replace(/`([^`]+)`/g, "<code>$1</code>")
      .replace(/\*\*([^*]+)\*\*/g, "<strong>$1</strong>")
      .replace(/(^|[\s(])\*([^*\s][^*]*)\*/g, "$1<em>$2</em>")
      .replace(/(^|[\s(])_([^_\s][^_]*)_(?=[\s.,)!?]|$)/g, "$1<em>$2</em>");
  }
  function isTableSep(line) { return /^\s*\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?\s*$/.test(line); }
  function cells(line) {
    return line.trim().replace(/^\|/, "").replace(/\|$/, "").split("|").map(c => c.trim());
  }

  window.renderMarkdown = function (text) {
    const lines = (text || "").replace(/\r/g, "").split("\n");
    const out = [];
    let list = null; // "ul" | "ol"
    const closeList = () => { if (list) { out.push(`</${list}>`); list = null; } };

    for (let i = 0; i < lines.length; i++) {
      const line = lines[i];
      let m;
      if (/^\s*$/.test(line)) { closeList(); continue; }
      if (line.includes("|") && i + 1 < lines.length && isTableSep(lines[i + 1])) {
        closeList();
        const head = cells(line).map(c => `<th>${inline(c)}</th>`).join("");
        let body = "";
        i += 2;
        while (i < lines.length && lines[i].includes("|")) {
          body += "<tr>" + cells(lines[i]).map(c => `<td>${inline(c)}</td>`).join("") + "</tr>";
          i++;
        }
        i--;
        out.push(`<div class="table-wrap"><table dir="auto"><thead><tr>${head}</tr></thead><tbody>${body}</tbody></table></div>`);
        continue;
      }
      if ((m = line.match(/^(#{1,4})\s+(.*)$/))) {
        closeList();
        const level = Math.min(m[1].length + 2, 6); // keep headings small on a phone
        out.push(`<h${level} dir="auto">${inline(m[2])}</h${level}>`);
        continue;
      }
      if (/^\s*(-{3,}|\*{3,})\s*$/.test(line)) { closeList(); out.push("<hr>"); continue; }
      if ((m = line.match(/^\s*[-*•]\s+(.*)$/))) {
        if (list !== "ul") { closeList(); out.push('<ul dir="auto">'); list = "ul"; }
        out.push(`<li dir="auto">${inline(m[1])}</li>`);
        continue;
      }
      if ((m = line.match(/^\s*\d+[.)]\s+(.*)$/))) {
        if (list !== "ol") { closeList(); out.push('<ol dir="auto">'); list = "ol"; }
        out.push(`<li dir="auto">${inline(m[1])}</li>`);
        continue;
      }
      closeList();
      out.push(`<p dir="auto">${inline(line)}</p>`);
    }
    closeList();
    return out.join("");
  };
})();
