package com.moa.assistant.search;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 키워드 검색용 토큰 만들기. 문서 조각(ingest)과 질문(search)에 똑같이 쓴다.
 * <ul>
 *   <li>한글: 두 글자씩 겹쳐 자름 (연차는 → 연차, 차는 / 반반차 → 반반, 반차). 한 글자 단어는 그대로.
 *       Postgres 기본 전문 검색은 한국어 조사("연차는", "연차를")를 못 떼어 내서, 한중일 검색에서 흔한 bigram 방식을 씀</li>
 *   <li>영문·숫자·하이픈: 통째로 (MOA-PAY → moa-pay, 그리고 moa, pay도). 제품 코드·약어는 정확히 맞아야 해서 (plan.md 5장)</li>
 *   <li>"제3조"는 통째로 한 토큰 더 (조문 번호 검색)</li>
 * </ul>
 * 결과 토큰은 [가-힣a-z0-9-]만 담는다 (SQL 배열 문자열로 넘길 때 안전하게).
 */
public final class KeywordTokenizer {

    private static final Pattern ARTICLE = Pattern.compile("제\\s*(\\d+)\\s*조");
    private static final Pattern ASCII_WORD = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");
    private static final Pattern HANGUL_RUN = Pattern.compile("[가-힣]+");

    private KeywordTokenizer() {
    }

    public static List<String> tokenize(String text) {
        String s = text.toLowerCase(Locale.ROOT);
        Set<String> tokens = new LinkedHashSet<>();

        Matcher article = ARTICLE.matcher(s);
        while (article.find()) {
            tokens.add("제" + article.group(1) + "조");
        }
        Matcher ascii = ASCII_WORD.matcher(s);
        while (ascii.find()) {
            String w = ascii.group();
            tokens.add(w);
            if (w.indexOf('-') > 0) {
                for (String part : w.split("-")) {
                    tokens.add(part);
                }
            }
        }
        Matcher hangul = HANGUL_RUN.matcher(s);
        while (hangul.find()) {
            String run = hangul.group();
            if (run.length() == 1) {
                tokens.add(run);
            }
            for (int i = 0; i + 2 <= run.length(); i++) {
                tokens.add(run.substring(i, i + 2));
            }
        }
        return List.copyOf(tokens);
    }

    private static final Pattern SAFE_TOKEN = Pattern.compile("[가-힣a-z0-9-]+");

    /**
     * JDBC에 text[] 로 넘길 Postgres 배열 문자열 {"a","b"}. 토큰마다 큰따옴표로 감싼다.
     * (Gemini 교차 검토 2026-11-25: 따옴표가 없으면 토큰 "null"이 SQL NULL로 해석돼 검색에서 사라짐 — 재현 확인)
     */
    public static String toPgArray(List<String> tokens) {
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < tokens.size(); i++) {
            String t = tokens.get(i);
            if (!SAFE_TOKEN.matcher(t).matches()) {
                throw new IllegalArgumentException("토큰에 허용되지 않는 문자: " + t);
            }
            if (i > 0) {
                sb.append(',');
            }
            sb.append('"').append(t).append('"');
        }
        return sb.append('}').toString();
    }
}
