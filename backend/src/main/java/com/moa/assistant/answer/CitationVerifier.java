package com.moa.assistant.answer;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 출처는 코드가 검사한다 (CLAUDE.md 원칙 3, plan.md 6장 ③).
 * <ol>
 *   <li>답에 [n]이 하나 이상 있어야 하고, n은 넘긴 자료 번호(1~k) 안이어야 함</li>
 *   <li>답에 나온 숫자(금액·일수·시간·비율)는 <b>인용한 자료</b> 글 안에 그대로 있어야 함</li>
 * </ol>
 * 걸리면 답을 버린다 (BLOCKED). Quiet Consensus의 Facts.accepts, 라이브 데모의 LineCheck와 같은 생각: LLM이 쓴 문장을 믿지 않고 확인.
 */
public final class CitationVerifier {

    /** [1], [1][2], [1, 2] 모두 받음 */
    private static final Pattern MARKER = Pattern.compile("\\[(\\d+(?:\\s*,\\s*\\d+)*)\\]");
    /**
     * 3, 15, 0.25, 4억 8,000만의 8,000, 10:30. 영문자에 붙은 숫자(5xx, P1, MOA-POS-S2, Q-202610)는 양이 아니라 코드라 뺀다.
     * (5일차 평가에서 실제로 겪음: 자료의 "5xx 에러율"의 5 때문에 지어낸 "5분"이 검사를 통과했음)
     */
    private static final Pattern NUMBER = Pattern.compile("(?<![A-Za-z0-9-])\\d+(?:[.,:]\\d+)*(?![A-Za-z0-9])");

    public record Result(boolean ok, String reason, Set<Integer> cited, String normalizedAnswer) {
    }

    private CitationVerifier() {
    }

    /** @param excerpts 넘긴 자료 글 (index 0 = [1]). 숫자 검사에 쓰므로 제목·절 제목까지 포함한 글 */
    public static Result verify(String answer, List<String> excerpts) {
        String normalized = MARKER.matcher(answer).replaceAll(m -> {  // [1, 2] → [1][2]
            StringBuilder sb = new StringBuilder();
            for (String n : m.group(1).split("\\s*,\\s*")) {
                sb.append('[').append(n).append(']');
            }
            return Matcher.quoteReplacement(sb.toString());
        }).strip();

        Set<Integer> cited = new LinkedHashSet<>();
        Matcher m = MARKER.matcher(normalized);
        while (m.find()) {
            cited.add(Integer.parseInt(m.group(1)));
        }
        if (cited.isEmpty()) {
            return new Result(false, "출처 번호가 없음", cited, normalized);
        }
        for (int n : cited) {
            if (n < 1 || n > excerpts.size()) {
                return new Result(false, "넘기지 않은 번호 [" + n + "]", cited, normalized);
            }
        }

        StringBuilder citedText = new StringBuilder();
        for (int n : cited) {
            citedText.append(excerpts.get(n - 1)).append('\n');
        }
        // 글자 포함이 아니라 "같은 숫자"가 있는지: 답의 3이 자료의 13에 걸리면 안 됨
        Set<String> allowed = numbers(citedText.toString());
        Matcher num = NUMBER.matcher(MARKER.matcher(normalized).replaceAll(" "));
        while (num.find()) {
            if (!allowed.contains(num.group().replace(",", ""))) {
                return new Result(false, "숫자 '" + num.group() + "'가 인용한 자료에 없음", cited, normalized);
            }
        }
        return new Result(true, "ok", cited, normalized);
    }

    /** 글 속 숫자 모음. 쉼표는 빼서 "8,000"과 "8000"을 같게 봄 */
    public static Set<String> numbers(String text) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = NUMBER.matcher(text);
        while (m.find()) {
            out.add(m.group().replace(",", ""));
        }
        return out;
    }
}
