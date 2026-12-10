/*
 * Renders the lessons' Markdown subset to HTML: # headings, paragraphs, - and 1. lists,
 * > notes, pipe tables, **bold**, *italic*, `code` and [text](target) links, where a target of
 * lesson:slug opens another lesson. The app's LessonMarkdown.kt reads the same files.
 * Text is escaped before any markup is added, so a lesson cannot inject HTML.
 */
(function (root) {
  "use strict";
  const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  const ORDERED = /^\d+\.\s+/;

  function inline(text) {
    let out = "";
    let last = 0;
    const re = /\*\*(.+?)\*\*|\*(.+?)\*|`(.+?)`|\[(.+?)\]\((.+?)\)/g;
    let m;
    while ((m = re.exec(text))) {
      out += esc(text.slice(last, m.index));
      if (m[1] !== undefined) out += `<strong>${esc(m[1])}</strong>`;
      else if (m[2] !== undefined) out += `<em>${esc(m[2])}</em>`;
      else if (m[3] !== undefined) out += `<code>${esc(m[3])}</code>`;
      else {
        const target = m[5];
        if (target.startsWith("lesson:")) {
          out += `<a href="#learn/${esc(target.slice(7))}" data-lesson="${esc(target.slice(7))}">${esc(m[4])}</a>`;
        } else if (/^https?:\/\//.test(target)) {
          out += `<a href="${esc(target)}" target="_blank" rel="noopener noreferrer">${esc(m[4])}</a>`;
        } else {
          out += esc(m[4]);
        }
      }
      last = m.index + m[0].length;
    }
    return out + esc(text.slice(last));
  }

  const cells = (line) => line.trim().replace(/^\||\|$/g, "").split("|").map((c) => c.trim());

  function render(md) {
    const lines = md.replace(/\r\n/g, "\n").split("\n");
    const html = [];
    let para = [];
    const flush = () => {
      if (para.length) html.push(`<p>${inline(para.join(" "))}</p>`);
      para = [];
    };
    let i = 0;
    while (i < lines.length) {
      const t = lines[i].trim();
      if (!t) { flush(); i++; continue; }
      if (t.startsWith("#")) {
        flush();
        const level = Math.min(3, t.match(/^#+/)[0].length);
        html.push(`<h${level}>${inline(t.slice(level).trim())}</h${level}>`);
        i++;
      } else if (t.startsWith(">")) {
        flush();
        const parts = [];
        while (i < lines.length && lines[i].trim().startsWith(">")) parts.push(lines[i++].trim().replace(/^>\s?/, ""));
        html.push(`<blockquote>${inline(parts.join(" "))}</blockquote>`);
      } else if (t.startsWith("|")) {
        flush();
        const rows = [];
        while (i < lines.length && lines[i].trim().startsWith("|")) rows.push(cells(lines[i++]));
        const head = rows.shift() || [];
        const body = rows.filter((r) => !r.every((c) => /^:?-{2,}:?$/.test(c)));
        html.push(`<table><thead><tr>${head.map((h) => `<th>${inline(h)}</th>`).join("")}</tr></thead><tbody>${body.map((r) => `<tr>${r.map((c) => `<td>${inline(c)}</td>`).join("")}</tr>`).join("")}</tbody></table>`);
      } else if (t.startsWith("- ") || ORDERED.test(t)) {
        flush();
        const ordered = !t.startsWith("- ");
        const items = [];
        while (i < lines.length) {
          const l = lines[i].trim();
          if (!ordered && l.startsWith("- ")) items.push(l.slice(2));
          else if (ordered && ORDERED.test(l)) items.push(l.replace(ORDERED, ""));
          else if (l && lines[i].startsWith("  ") && items.length) items[items.length - 1] += " " + l;
          else break;
          i++;
        }
        const tag = ordered ? "ol" : "ul";
        html.push(`<${tag}>${items.map((x) => `<li>${inline(x)}</li>`).join("")}</${tag}>`);
      } else {
        para.push(t);
        i++;
      }
    }
    flush();
    return html.join("\n");
  }

  const api = { render, inline };
  if (typeof module === "object" && module.exports) module.exports = api;
  if (root) root.PaperPulseLearn = api;
})(typeof globalThis !== "undefined" ? globalThis : this);
