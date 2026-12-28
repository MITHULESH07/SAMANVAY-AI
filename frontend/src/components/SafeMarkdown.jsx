import { Fragment } from "react"

/**
 * Pure React safe Markdown renderer (ZERO dangerouslySetInnerHTML).
 * Safely renders headings, paragraphs, bold, italic, inline code, fenced code blocks,
 * ordered/unordered lists, tables, and safe http/https links.
 */
function renderInline(text, keyPrefix = "in") {
  if (!text) return null
  const tokens = []
  const regex = /(\*\*[^*]+\*\*|`[^`]+`|\*[^*]+\*|\[([^\]]+)\]\((https?:\/\/[^\s)]+)\))/g
  let lastIndex = 0
  let match
  let idx = 0

  while ((match = regex.exec(text)) !== null) {
    if (match.index > lastIndex) {
      tokens.push(<Fragment key={`${keyPrefix}-t-${idx++}`}>{text.slice(lastIndex, match.index)}</Fragment>)
    }
    const raw = match[0]
    if (raw.startsWith("**") && raw.endsWith("**")) {
      tokens.push(
        <strong key={`${keyPrefix}-b-${idx++}`} className="font-semibold text-slate-900 dark:text-white">
          {renderInline(raw.slice(2, -2), `${keyPrefix}-bi-${idx}`)}
        </strong>
      )
    } else if (raw.startsWith("`") && raw.endsWith("`")) {
      tokens.push(
        <code
          key={`${keyPrefix}-c-${idx++}`}
          className="px-1.5 py-0.5 rounded bg-slate-100 dark:bg-slate-800 font-mono text-[11px] text-violet-700 dark:text-violet-300"
        >
          {raw.slice(1, -1)}
        </code>
      )
    } else if (raw.startsWith("*") && raw.endsWith("*")) {
      tokens.push(<em key={`${keyPrefix}-i-${idx++}`} className="italic">{raw.slice(1, -1)}</em>)
    } else if (match[2] && match[3]) {
      tokens.push(
        <a
          key={`${keyPrefix}-a-${idx++}`}
          href={match[3]}
          target="_blank"
          rel="noopener noreferrer"
          className="text-blue-600 dark:text-blue-400 underline hover:opacity-80"
        >
          {match[2]}
        </a>
      )
    }
    lastIndex = regex.lastIndex
  }

  if (lastIndex < text.length) {
    tokens.push(<Fragment key={`${keyPrefix}-end`}>{text.slice(lastIndex)}</Fragment>)
  }
  return tokens
}

export default function SafeMarkdown({ content = "", className = "" }) {
  if (!content) return null
  const lines = String(content).replace(/\r\n/g, "\n").split("\n")
  const blocks = []
  let i = 0
  let key = 0

  while (i < lines.length) {
    const line = lines[i]

    // Fenced code block
    if (line.trim().startsWith("```")) {
      const codeLines = []
      i++
      while (i < lines.length && !lines[i].trim().startsWith("```")) {
        codeLines.push(lines[i])
        i++
      }
      i++
      blocks.push(
        <pre
          key={`b-${key++}`}
          className="my-2 p-3 rounded-xl bg-slate-900 text-slate-100 font-mono text-xs overflow-x-auto border border-slate-700"
        >
          <code>{codeLines.join("\n")}</code>
        </pre>
      )
      continue
    }

    // Blank line
    if (!line.trim()) {
      i++
      continue
    }

    // Heading
    const headingMatch = /^(#{1,4})\s+(.*)$/.exec(line.trim())
    if (headingMatch) {
      const level = headingMatch[1].length
      const cls =
        level === 1
          ? "text-base font-extrabold text-[#0f2140] dark:text-white mt-3 mb-1.5"
          : level === 2
          ? "text-sm font-bold text-[#0f2140] dark:text-white mt-2.5 mb-1"
          : "text-xs font-bold uppercase tracking-wide text-slate-700 dark:text-slate-200 mt-2 mb-1"
      blocks.push(
        <div key={`b-${key++}`} className={cls}>
          {renderInline(headingMatch[2], `h-${key}`)}
        </div>
      )
      i++
      continue
    }

    // Markdown table
    if (line.includes("|") && i + 1 < lines.length && /^\s*\|?[\s:-]+\|[\s|:-]+\|?\s*$/.test(lines[i + 1])) {
      const parseRow = (r) => r.trim().replace(/^\|/, "").replace(/\|$/, "").split("|").map((c) => c.trim())
      const headers = parseRow(line)
      i += 2
      const rows = []
      while (i < lines.length && lines[i].includes("|") && lines[i].trim() !== "") {
        rows.push(parseRow(lines[i]))
        i++
      }
      blocks.push(
        <div key={`b-${key++}`} className="my-2 overflow-x-auto">
          <table className="min-w-full text-xs border border-slate-200 dark:border-night-border rounded-lg overflow-hidden">
            <thead className="bg-slate-100 dark:bg-night-elevated">
              <tr>
                {headers.map((h, hi) => (
                  <th key={hi} className="px-3 py-1.5 text-left font-semibold text-slate-700 dark:text-slate-200 border-b border-slate-200 dark:border-night-border">
                    {renderInline(h, `th-${hi}`)}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {rows.map((row, ri) => (
                <tr key={ri} className="border-b last:border-b-0 border-slate-100 dark:border-night-border">
                  {row.map((cell, ci) => (
                    <td key={ci} className="px-3 py-1.5 text-slate-600 dark:text-slate-300">
                      {renderInline(cell, `td-${ri}-${ci}`)}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )
      continue
    }

    // Unordered list
    if (/^\s*[-*]\s+/.test(line)) {
      const items = []
      while (i < lines.length && /^\s*[-*]\s+/.test(lines[i])) {
        items.push(lines[i].replace(/^\s*[-*]\s+/, ""))
        i++
      }
      blocks.push(
        <ul key={`b-${key++}`} className="my-1.5 list-disc pl-5 space-y-1 text-slate-600 dark:text-slate-300">
          {items.map((it, ii) => (
            <li key={ii}>{renderInline(it, `ul-${key}-${ii}`)}</li>
          ))}
        </ul>
      )
      continue
    }

    // Ordered list
    if (/^\s*\d+\.\s+/.test(line)) {
      const items = []
      while (i < lines.length && /^\s*\d+\.\s+/.test(lines[i])) {
        items.push(lines[i].replace(/^\s*\d+\.\s+/, ""))
        i++
      }
      blocks.push(
        <ol key={`b-${key++}`} className="my-1.5 list-decimal pl-5 space-y-1 text-slate-600 dark:text-slate-300">
          {items.map((it, ii) => (
            <li key={ii}>{renderInline(it, `ol-${key}-${ii}`)}</li>
          ))}
        </ol>
      )
      continue
    }

    // Paragraph
    const paraLines = []
    while (
      i < lines.length &&
      lines[i].trim() &&
      !lines[i].trim().startsWith("#") &&
      !lines[i].trim().startsWith("```") &&
      !/^\s*[-*]\s+/.test(lines[i]) &&
      !/^\s*\d+\.\s+/.test(lines[i])
    ) {
      paraLines.push(lines[i].trim())
      i++
    }
    blocks.push(
      <p key={`b-${key++}`} className="my-1.5 leading-relaxed text-slate-600 dark:text-slate-300">
        {renderInline(paraLines.join(" "), `p-${key}`)}
      </p>
    )
  }

  return <div className={`text-sm space-y-1 ${className}`}>{blocks}</div>
}
