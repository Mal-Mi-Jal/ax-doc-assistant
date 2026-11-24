package com.moa.assistant.eval;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** eval/questions.csv 한 줄 (형식: docs/orca-run.md 3-4). */
public record EvalQuestion(String qid, String askerDept, String type, String question,
                           List<String> expectedDocIds, String expectedAnswer, List<String> mustNotDocIds, String note) {

    /** 정답 문서가 있는 유형인지 (none·forbidden·attack은 "모름"이 정답이라 재현율 계산에서 뺀다) */
    public boolean answerable() {
        return !expectedDocIds.isEmpty();
    }

    /**
     * CSV 읽기. holdout.csv는 거부한다 — 확인용 평가셋은 11일차 최종 측정 때 한 번만 연다 (CLAUDE.md 2장 4).
     *
     * @param allowHoldout 11일차 최종 측정 때만 true
     */
    public static List<EvalQuestion> read(Path csv, boolean allowHoldout) {
        if (csv.getFileName().toString().contains("holdout") && !allowHoldout) {
            throw new IllegalStateException("holdout.csv는 11일차 최종 측정 전까지 열지 않습니다: " + csv);
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(csv, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String header = lines.get(0).replace("﻿", "");  // BOM 제거
        if (!header.equals("qid,asker_dept,type,question,expected_doc_ids,expected_answer,must_not_doc_ids,note")) {
            throw new IllegalArgumentException("머리줄이 다름: " + header);
        }
        List<EvalQuestion> out = new ArrayList<>();
        for (String line : lines.subList(1, lines.size())) {
            if (line.isBlank()) {
                continue;
            }
            List<String> f = parseCsvLine(line);
            if (f.size() != 8) {
                throw new IllegalArgumentException("칸이 8개가 아님: " + line);
            }
            out.add(new EvalQuestion(f.get(0), f.get(1), f.get(2), f.get(3), ids(f.get(4)), f.get(5), ids(f.get(6)), f.get(7)));
        }
        return out;
    }

    private static List<String> ids(String s) {
        return s.isBlank() ? List.of() : Arrays.stream(s.split("\\|")).map(String::trim).toList();
    }

    /** 큰따옴표로 감싼 칸(안의 쉼표, "" 이스케이프)을 처리하는 최소한의 CSV 파서. 우리 CSV는 칸 안에 줄바꿈이 없다. */
    static List<String> parseCsvLine(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (quoted) {
                if (ch == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else if (ch == '"') {
                    quoted = false;
                } else {
                    cur.append(ch);
                }
            } else if (ch == '"') {
                quoted = true;
            } else if (ch == ',') {
                fields.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        fields.add(cur.toString());
        return fields;
    }
}
