import { Fragment, type ReactNode } from 'react'
import type { Citation } from '../api/types'

export interface SafeMarkdownProps {
  text: string
  citations?: Citation[]
  activeCitation?: number | null
  onSelectCitation?: (n: number) => void
}

type MarkdownBlock =
  | { type: 'paragraph'; lines: string[] }
  | { type: 'ul'; items: string[] }
  | { type: 'ol'; items: string[] }
  | { type: 'table'; headers: string[]; rows: string[][] }
  | { type: 'blockquote'; lines: string[] }
  | { type: 'codeblock'; content: string }

const UNORDERED_ITEM_RE = /^\s*-\s+(.*)$/
const ORDERED_ITEM_RE = /^\s*\d+\.\s+(.*)$/
const BLOCKQUOTE_RE = /^\s*>\s?(.*)$/
const TABLE_SEP_RE = /^\s*\|?\s*:?-{3,}:?\s*(?:\|\s*:?-{3,}:?\s*)*\|?\s*$/

function splitTableRow(line: string): string[] {
  const trimmed = line.trim().replace(/^\|/, '').replace(/\|$/, '')
  return trimmed.split('|').map((cell) => cell.trim())
}

function isTableStart(lines: string[], index: number): boolean {
  if (index + 1 >= lines.length) return false
  const headerLine = lines[index]
  const sepLine = lines[index + 1]
  if (!headerLine.includes('|') || !sepLine.includes('|')) return false
  return TABLE_SEP_RE.test(sepLine)
}

function isBlockStarter(lines: string[], index: number): boolean {
  const line = lines[index]
  if (line.trim() === '') return true
  if (line.trim().startsWith('```')) return true
  if (isTableStart(lines, index)) return true
  if (UNORDERED_ITEM_RE.test(line)) return true
  if (ORDERED_ITEM_RE.test(line)) return true
  if (BLOCKQUOTE_RE.test(line)) return true
  return false
}

function parseMarkdownBlocks(text: string): MarkdownBlock[] {
  const lines = text.replace(/\r\n/g, '\n').split('\n')
  const blocks: MarkdownBlock[] = []
  let i = 0

  while (i < lines.length) {
    const line = lines[i]

    if (line.trim() === '') {
      i++
      continue
    }

    if (line.trim().startsWith('```')) {
      const codeLines: string[] = []
      i++
      while (i < lines.length && !lines[i].trim().startsWith('```')) {
        codeLines.push(lines[i])
        i++
      }
      if (i < lines.length && lines[i].trim().startsWith('```')) {
        i++
      }
      blocks.push({ type: 'codeblock', content: codeLines.join('\n') })
      continue
    }

    if (isTableStart(lines, i)) {
      const headers = splitTableRow(lines[i])
      i += 2
      const rows: string[][] = []
      while (i < lines.length && lines[i].trim() !== '' && lines[i].includes('|')) {
        const rawCells = splitTableRow(lines[i])
        const normalized = headers.map((_, colIdx) => rawCells[colIdx] ?? '')
        rows.push(normalized)
        i++
      }
      blocks.push({ type: 'table', headers, rows })
      continue
    }

    if (UNORDERED_ITEM_RE.test(line)) {
      const items: string[] = []
      while (i < lines.length) {
        const match = UNORDERED_ITEM_RE.exec(lines[i])
        if (!match) break
        items.push(match[1])
        i++
      }
      blocks.push({ type: 'ul', items })
      continue
    }

    if (ORDERED_ITEM_RE.test(line)) {
      const items: string[] = []
      while (i < lines.length) {
        const match = ORDERED_ITEM_RE.exec(lines[i])
        if (!match) break
        items.push(match[1])
        i++
      }
      blocks.push({ type: 'ol', items })
      continue
    }

    if (BLOCKQUOTE_RE.test(line)) {
      const quoteLines: string[] = []
      while (i < lines.length) {
        const match = BLOCKQUOTE_RE.exec(lines[i])
        if (!match) break
        quoteLines.push(match[1])
        i++
      }
      blocks.push({ type: 'blockquote', lines: quoteLines })
      continue
    }

    const paraLines: string[] = [line]
    i++
    while (i < lines.length && !isBlockStarter(lines, i)) {
      paraLines.push(lines[i])
      i++
    }
    blocks.push({ type: 'paragraph', lines: paraLines })
  }

  return blocks
}

interface InlineOptions {
  citationMap: Map<number, Citation>
  activeCitation: number | null
  onSelectCitation?: (n: number) => void
  allowBold: boolean
}

function renderInline(text: string, options: InlineOptions, keyPrefix: string): ReactNode[] {
  // HTML 태그는 절대 해석하지 않고 React 텍스트 노드로 그대로 출력 (XSS 방지)
  const pattern = options.allowBold
    ? /`([^`\n]+)`|\*\*([^*\n]+?)\*\*|\[(\d+)\]/g
    : /`([^`\n]+)`|\[(\d+)\]/g

  const parts: ReactNode[] = []
  let lastIndex = 0
  let match: RegExpExecArray | null = pattern.exec(text)

  while (match !== null) {
    const start = match.index
    if (start > lastIndex) {
      parts.push(text.slice(lastIndex, start))
    }

    const codeGroup = match[1]
    const boldGroup = options.allowBold ? match[2] : undefined
    const citationGroup = options.allowBold ? match[3] : match[2]

    if (codeGroup !== undefined) {
      parts.push(
        <code key={`${keyPrefix}-code-${start}`} className="md-code">
          {codeGroup}
        </code>,
      )
    } else if (boldGroup !== undefined) {
      parts.push(
        <strong key={`${keyPrefix}-bold-${start}`}>
          {renderInline(boldGroup, { ...options, allowBold: false }, `${keyPrefix}-b-${start}`)}
        </strong>,
      )
    } else if (citationGroup !== undefined) {
      const num = Number(citationGroup)
      const citation = options.citationMap.get(num)
      if (citation && options.onSelectCitation) {
        const handleClick = options.onSelectCitation
        parts.push(
          <button
            key={`${keyPrefix}-cite-${start}-${num}`}
            type="button"
            className={`citation-marker ${options.activeCitation === num ? 'citation-marker-active' : ''}`}
            onClick={() => handleClick(num)}
            title={`${citation.title} · ${citation.section}`}
            aria-label={`출처 ${num}: ${citation.title} ${citation.section}`}
          >
            {num}
          </button>,
        )
      } else {
        parts.push(match[0])
      }
    }

    lastIndex = pattern.lastIndex
    match = pattern.exec(text)
  }

  if (lastIndex < text.length) {
    parts.push(text.slice(lastIndex))
  }

  return parts
}

function renderLines(lines: string[], options: InlineOptions, keyPrefix: string): ReactNode[] {
  return lines.map((line, idx) => (
    <Fragment key={`${keyPrefix}-line-${idx}`}>
      {idx > 0 && <br />}
      {renderInline(line, options, `${keyPrefix}-l-${idx}`)}
    </Fragment>
  ))
}

export function SafeMarkdown({
  text,
  citations = [],
  activeCitation = null,
  onSelectCitation,
}: SafeMarkdownProps) {
  const citationMap = new Map<number, Citation>(citations.map((item) => [item.n, item]))
  const inlineOptions: InlineOptions = {
    citationMap,
    activeCitation,
    onSelectCitation,
    allowBold: true,
  }
  const blocks = parseMarkdownBlocks(text)

  return (
    <div className="md-content">
      {blocks.map((block, index) => {
        const key = `block-${index}`
        switch (block.type) {
          case 'paragraph':
            return (
              <p key={key} className="md-p">
                {renderLines(block.lines, inlineOptions, key)}
              </p>
            )
          case 'ul':
            return (
              <ul key={key} className="md-list">
                {block.items.map((item, itemIdx) => (
                  <li key={`${key}-li-${itemIdx}`}>
                    {renderInline(item, inlineOptions, `${key}-li-${itemIdx}`)}
                  </li>
                ))}
              </ul>
            )
          case 'ol':
            return (
              <ol key={key} className="md-list">
                {block.items.map((item, itemIdx) => (
                  <li key={`${key}-li-${itemIdx}`}>
                    {renderInline(item, inlineOptions, `${key}-li-${itemIdx}`)}
                  </li>
                ))}
              </ol>
            )
          case 'table':
            return (
              <div key={key} className="md-table-wrap">
                <table className="md-table">
                  <thead>
                    <tr>
                      {block.headers.map((header, colIdx) => (
                        <th key={`${key}-th-${colIdx}`}>
                          {renderInline(header, inlineOptions, `${key}-th-${colIdx}`)}
                        </th>
                      ))}
                    </tr>
                  </thead>
                  <tbody>
                    {block.rows.map((row, rowIdx) => (
                      <tr key={`${key}-tr-${rowIdx}`}>
                        {row.map((cell, colIdx) => (
                          <td key={`${key}-td-${rowIdx}-${colIdx}`}>
                            {renderInline(cell, inlineOptions, `${key}-td-${rowIdx}-${colIdx}`)}
                          </td>
                        ))}
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )
          case 'blockquote':
            return (
              <blockquote key={key} className="md-quote">
                {renderLines(block.lines, inlineOptions, key)}
              </blockquote>
            )
          case 'codeblock':
            return (
              <pre key={key} className="md-pre">
                <code>{block.content}</code>
              </pre>
            )
        }
      })}
    </div>
  )
}
