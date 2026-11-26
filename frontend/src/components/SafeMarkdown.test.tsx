import { renderToStaticMarkup } from 'react-dom/server'
import { describe, expect, it, vi } from 'vitest'
import type { Citation } from '../api/types'
import { SafeMarkdown } from './SafeMarkdown'

describe('SafeMarkdown', () => {
  it('HTML·스크립트 태그(<script>, <img onerror=...>)는 요소가 아니라 일반 텍스트로 이스케이프된다', () => {
    const malicious =
      '주의 <script>alert(1)</script> 그리고 <img src="x" onerror="alert(2)"> **안전한 굵게**'
    const html = renderToStaticMarkup(<SafeMarkdown text={malicious} />)

    expect(html).not.toContain('<script')
    expect(html).not.toContain('<img')
    expect(html).toContain('&lt;script&gt;alert(1)&lt;/script&gt;')
    expect(html).toContain('&lt;img src=&quot;x&quot; onerror=&quot;alert(2)&quot;&gt;')
    expect(html).toContain('<strong>안전한 굵게</strong>')
  })

  it('굵게(**bold**)와 인라인 코드(`code`) 및 중첩 표현을 올바르게 렌더링한다', () => {
    const text = '권한은 **`RO-TEMP` (읽기 전용)**이며 `MOA-PAY` 로그를 조회해요.'
    const html = renderToStaticMarkup(<SafeMarkdown text={text} />)

    expect(html).toContain(
      '<strong><code class="md-code">RO-TEMP</code> (읽기 전용)</strong>',
    )
    expect(html).toContain('<code class="md-code">MOA-PAY</code>')
  })

  it('글머리 기호 목록("- ")과 번호 목록("1. ")을 ul/ol 요소로 렌더링한다', () => {
    const text = [
      '- 첫째 **항목**',
      '- 둘째 `RO-TEMP`',
      '',
      '1. 1단계 신청',
      '2. 2단계 승인',
    ].join('\n')
    const html = renderToStaticMarkup(<SafeMarkdown text={text} />)

    expect(html).toContain('<ul class="md-list">')
    expect(html).toContain('<li>첫째 <strong>항목</strong></li>')
    expect(html).toContain('<li>둘째 <code class="md-code">RO-TEMP</code></li>')
    expect(html).toContain('<ol class="md-list">')
    expect(html).toContain('<li>1단계 신청</li>')
    expect(html).toContain('<li>2단계 승인</li>')
  })

  it('파이프 표(| a | b |)를 thead와 tbody가 있는 table로 렌더링한다', () => {
    const text = [
      '| 사유 | 휴가 일수 |',
      '|---|---|',
      '| 본인 결혼 | **5일** |',
      '| 조부모 사망 | 3일 |',
    ].join('\n')
    const html = renderToStaticMarkup(<SafeMarkdown text={text} />)

    expect(html).toContain('<table class="md-table">')
    expect(html).toContain('<thead><tr><th>사유</th><th>휴가 일수</th></tr></thead>')
    expect(html).toContain('<td>본인 결혼</td><td><strong>5일</strong></td>')
    expect(html).toContain('<td>조부모 사망</td><td>3일</td>')
  })

  it('답변 본문의 [n] 마커는 인용 버튼으로 변환되고, 코드 안이나 없는 번호는 일반 텍스트로 남는다', () => {
    const citations: Citation[] = [
      { n: 1, docId: 'pub-leave', title: '휴가 규정', section: '제3조 (신청 시기)' },
      { n: 2, docId: 'pub-benefits', title: '복리후생 안내', section: '3. 경조금' },
    ]
    const answer =
      '- **연차**는 3영업일 전 신청 [1]\n- 경조금은 `50만 원` [2], 없는 번호 [9], 코드 `[1]`'
    const html = renderToStaticMarkup(
      <SafeMarkdown
        text={answer}
        citations={citations}
        activeCitation={2}
        onSelectCitation={vi.fn()}
      />,
    )

    expect(html).toContain(
      '<button type="button" class="citation-marker " title="휴가 규정 · 제3조 (신청 시기)" aria-label="출처 1: 휴가 규정 제3조 (신청 시기)">1</button>',
    )
    expect(html).toContain('class="citation-marker citation-marker-active"')
    expect(html).toContain('없는 번호 [9]')
    expect(html).toContain('<code class="md-code">[1]</code>')
  })

  it('인용구("> ")와 코드 블록(```)도 안전하게 렌더링한다', () => {
    const text = ['> 이 규정은 폐지됨', '', '```', '대표 <script>x</script>', '```'].join('\n')
    const html = renderToStaticMarkup(<SafeMarkdown text={text} />)

    expect(html).toContain('<blockquote class="md-quote">이 규정은 폐지됨</blockquote>')
    expect(html).toContain('<pre class="md-pre"><code>대표 &lt;script&gt;x&lt;/script&gt;</code></pre>')
    expect(html).not.toContain('<script>')
  })
})
