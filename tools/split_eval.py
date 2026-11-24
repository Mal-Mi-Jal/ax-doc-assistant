"""평가 질문을 튜닝용 70% / 확인용 30%로 나눈다 (orca-run.md 4장 단계 C-3).

실행 (저장소 맨 위 폴더에서):  python tools/split_eval.py
- 입력: eval/questions_by_claude.csv + eval/questions_by_gemini.csv
- 출력: eval/questions.csv (튜닝용), eval/holdout.csv (확인용)
- 유형(type)별로 따로 섞어서 나눔 → 두 파일의 유형 비율이 같음 (층화 분리)
- 시드 고정 → 몇 번을 돌려도 같은 결과
- 화면에는 개수만 출력하고, holdout.csv 내용은 출력하지 않는다
- holdout.csv 는 11일차 최종 측정 때 한 번만 연다. 코드를 짜는 에이전트는 이 파일을 열지 않는다
"""
import csv
import io
import os
import random
import sys
from collections import Counter, defaultdict

sys.stdout.reconfigure(encoding="utf-8")

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
EVAL_DIR = os.path.join(ROOT, "eval")
SOURCES = ["questions_by_claude.csv", "questions_by_gemini.csv"]
SEED = 20261124
HOLDOUT_RATIO = 0.3
TYPE_ORDER = ["direct", "multi", "dept_diff", "retired", "keyword", "none", "forbidden", "attack"]


def read_rows():
    rows, header = [], None
    for name in SOURCES:
        with io.open(os.path.join(EVAL_DIR, name), encoding="utf-8-sig", newline="") as f:
            reader = csv.DictReader(f)
            header = header or reader.fieldnames
            rows.extend(reader)
    return header, rows


def holdout_sizes(by_type, total):
    """유형별 30%를 내림으로 정하고, 모자란 만큼 소수점이 큰 유형부터 1개씩 더한다 (합이 정확히 30%)."""
    exact = {t: len(by_type[t]) * HOLDOUT_RATIO for t in by_type}
    sizes = {t: int(v) for t, v in exact.items()}
    target = round(total * HOLDOUT_RATIO)
    order = sorted(by_type, key=lambda t: (-(exact[t] - sizes[t]), TYPE_ORDER.index(t)))
    for t in order[: target - sum(sizes.values())]:
        sizes[t] += 1
    return sizes


def write(path, header, rows):
    # Excel에서도 한글이 깨지지 않게 BOM 붙은 UTF-8, 줄바꿈은 \n
    with io.open(path, "w", encoding="utf-8-sig", newline="") as f:
        w = csv.DictWriter(f, fieldnames=header, lineterminator="\n")
        w.writeheader()
        w.writerows(rows)


def main():
    header, rows = read_rows()
    by_type = defaultdict(list)
    for r in rows:
        by_type[r["type"]].append(r)
    sizes = holdout_sizes(by_type, len(rows))

    rng = random.Random(SEED)  # 전역 random이 아니라 시드 고정 객체 (Java의 new Random(seed)와 같음)
    tune, hold = [], []
    for t in TYPE_ORDER:
        group = sorted(by_type.get(t, []), key=lambda r: r["qid"])  # 입력 순서와 무관하게
        rng.shuffle(group)
        hold.extend(group[: sizes.get(t, 0)])
        tune.extend(group[sizes.get(t, 0):])
    key = lambda r: (r["qid"][0], int(r["qid"][1:]))
    tune.sort(key=key)
    hold.sort(key=key)

    write(os.path.join(EVAL_DIR, "questions.csv"), header, tune)
    write(os.path.join(EVAL_DIR, "holdout.csv"), header, hold)

    tc, hc = Counter(r["type"] for r in tune), Counter(r["type"] for r in hold)
    print(f"시드 {SEED}, 전체 {len(rows)}개 → 튜닝용 {len(tune)} / 확인용 {len(hold)}")
    print(f"{'유형':<10}{'튜닝용':>6}{'확인용':>6}")
    for t in TYPE_ORDER:
        print(f"{t:<10}{tc[t]:>6}{hc[t]:>6}")
    ta, ha = Counter(r["asker_dept"] for r in tune), Counter(r["asker_dept"] for r in hold)
    print("묻는 부서 튜닝용", dict(ta), "/ 확인용", dict(ha))
    print("작성자 튜닝용", dict(Counter(r["qid"][0] for r in tune)),
          "/ 확인용", dict(Counter(r["qid"][0] for r in hold)))


if __name__ == "__main__":
    main()
