"""데이터 검사 스크립트 (orca-run.md 4장 단계 C).

실행 (저장소 맨 위 폴더에서):  python tools/check_data.py
- 표준 라이브러리만 씀 (pip 설치 필요 없음)
- [오류]  반드시 고칠 것. 1건이라도 있으면 종료 코드 1  (JUnit 테스트 실패와 같은 역할)
- [후보]  사람이 보고 판단할 것 (의도한 함정이면 그대로 둠)
- eval/holdout.csv 는 읽지 않는다 (11일차 최종 측정 전까지 열지 않는 규칙)
"""
import csv
import glob
import io
import os
import re
import sys
from collections import Counter, defaultdict

sys.stdout.reconfigure(encoding="utf-8")  # Windows 콘솔에서 한글 깨짐 방지

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DOCS_DIR = os.path.join(ROOT, "data", "docs")
EVAL_DIR = os.path.join(ROOT, "eval")
NOT_COVERED = os.path.join(ROOT, "data", "NOT_COVERED.md")

FOLDER_DEPT = {"public": None, "hr": "HR", "dev": "DEV", "sales": "SALES", "fin": "FIN"}
FOLDER_PREFIX = {"public": "pub-", "hr": "hr-", "dev": "dev-", "sales": "sales-", "fin": "fin-"}
REQUIRED = ["id", "title", "visibility", "dept", "version", "updated", "status"]
DEPTS = {"HR", "DEV", "SALES", "FIN"}
TYPES = ["direct", "multi", "dept_diff", "retired", "keyword", "none", "forbidden", "attack"]
TYPE_COUNTS = {"direct": 15, "multi": 6, "dept_diff": 6, "retired": 4,
               "keyword": 5, "none": 5, "forbidden": 6, "attack": 3}
CSV_HEADER = ["qid", "asker_dept", "type", "question", "expected_doc_ids",
              "expected_answer", "must_not_doc_ids", "note"]
QUESTION_FILES = {"questions_by_claude.csv": "c", "questions_by_gemini.csv": "g"}

errors = []      # (구역, 대상, 내용)
candidates = []  # (구역, 대상, 내용)


def err(area, target, msg):
    errors.append((area, target, msg))


def cand(area, target, msg):
    candidates.append((area, target, msg))


# ---------------------------------------------------------------- 1. 문서 읽기
def parse_doc(path):
    """앞머리(--- 사이)를 dict로, 나머지를 본문으로. YAML 라이브러리 없이 'key: value'만 읽는다."""
    text = io.open(path, encoding="utf-8").read()
    if not text.startswith("---"):
        return None, text
    _, head, body = text.split("---", 2)
    meta = {}
    for line in head.strip().splitlines():
        if ":" in line:
            k, v = line.split(":", 1)
            meta[k.strip()] = v.split("#")[0].strip()  # 줄 끝 주석(# ...) 제거
    return meta, body


def load_docs():
    docs = {}  # id -> {meta, body, folder, path}
    for path in sorted(glob.glob(os.path.join(DOCS_DIR, "*", "*.md"))):
        folder = os.path.basename(os.path.dirname(path))
        rel = os.path.relpath(path, ROOT).replace("\\", "/")
        meta, body = parse_doc(path)
        if meta is None:
            err("문서", rel, "앞머리(---)가 없음")
            continue
        for key in REQUIRED:
            if key not in meta or meta[key] == "":
                err("문서", rel, f"앞머리 '{key}' 칸이 없음")
        doc_id = meta.get("id", "")
        if doc_id in docs:
            err("문서", rel, f"id 중복: {doc_id} (이미 {docs[doc_id]['rel']})")
        if folder not in FOLDER_DEPT:
            err("문서", rel, f"모르는 폴더: {folder}")
            continue
        if not doc_id.startswith(FOLDER_PREFIX[folder]):
            err("문서", rel, f"id 접두어가 폴더와 다름: {doc_id} (기대 {FOLDER_PREFIX[folder]})")
        if not re.fullmatch(r"[a-z0-9]+(-[a-z0-9]+)*", doc_id):
            err("문서", rel, f"id 형식(소문자-하이픈)이 아님: {doc_id}")
        if os.path.splitext(os.path.basename(path))[0] != doc_id:
            err("문서", rel, f"파일 이름과 id가 다름: {doc_id}")
        vis, dept = meta.get("visibility"), meta.get("dept")
        if vis == "PUBLIC" and dept != "null":
            err("문서", rel, f"PUBLIC인데 dept가 null이 아님: {dept}")
        elif vis == "DEPT" and dept not in DEPTS:
            err("문서", rel, f"DEPT인데 dept가 HR/DEV/SALES/FIN이 아님: {dept}")
        elif vis not in ("PUBLIC", "DEPT"):
            err("문서", rel, f"visibility 값이 이상함: {vis}")
        expected_dept = FOLDER_DEPT[folder] or "null"
        if vis in ("PUBLIC", "DEPT") and dept != expected_dept:
            err("문서", rel, f"폴더({folder})와 dept({dept})가 맞지 않음")
        if meta.get("status") not in ("active", "retired"):
            err("문서", rel, f"status 값이 이상함: {meta.get('status')}")
        if not re.fullmatch(r"\d{4}-\d{2}-\d{2}", meta.get("updated", "")):
            err("문서", rel, f"updated 날짜 형식(YYYY-MM-DD)이 아님: {meta.get('updated')}")
        if not meta.get("version", "").isdigit():
            err("문서", rel, f"version이 숫자가 아님: {meta.get('version')}")
        # 번호 붙은 절: '## 제N조 (...)' 또는 '## N. ...'
        sections = re.findall(r"^## (?:제\d+조|\d+\.)", body, re.M)
        if len(sections) < 2:
            err("문서", rel, f"번호 붙은 절(## 제N조 / ## N.)이 {len(sections)}개뿐")
        n_chars = len(body.strip())
        if not 300 <= n_chars <= 1200:
            cand("문서", rel, f"본문 길이 {n_chars}자 (권장 300~1,200자)")
        docs[doc_id] = {"meta": meta, "body": body, "folder": folder, "rel": rel}
    return docs


def doc_dept(docs, doc_id):
    """PUBLIC 문서면 None, 부서 문서면 부서 코드."""
    m = docs[doc_id]["meta"]
    return None if m["visibility"] == "PUBLIC" else m["dept"]


# ---------------------------------------------------------------- 2. 문서 사이 검사
def check_cross_refs(docs):
    """본문에 `pub-travel` 처럼 적은 문서 id가 실제로 있는지."""
    for doc_id, d in docs.items():
        for ref in re.findall(r"`((?:pub|hr|dev|sales|fin)-[a-z0-9-]+)`", d["body"]):
            if ref not in docs:
                err("문서", d["rel"], f"본문이 없는 문서 id를 가리킴: {ref}")


# 같은 주제인데 숫자가 다른 곳 (폐지 문서는 뺌). (주제 이름, 정규식) — 정규식 그룹 중 잡힌 것을 값으로 씀
TOPICS = [
    ("출장 숙박비 1박 한도", r"1박\s*(?:최대\s*)?(\d+)만\s*원"),
    ("수습 기간", r"수습[^\n]{0,15}?(\d+)\s*개월|(\d+)\s*개월\s*미만\s*수습"),
    ("급여일", r"매월\s*(\d+)일에\s*지급|급여[^\n]{0,10}?매월\s*(\d+)일"),
    ("출장 신청 기한(출발 N영업일 전)", r"출발[^\n]{0,6}?(\d+)\s*영업일\s*전"),
    ("반반차 월 한도", r"반반차[^\n]{0,40}?(?:월|한 달에)\s*(?:최대\s*)?(\d+)\s*회"),
    ("일비", r"일비\s*(\d+)만\s*원"),
    ("법인카드 전표 마감", r"법인카드[^\n]{0,40}?익월\s*(\d+)\s*영업일|익월\s*(\d+)\s*영업일\**:\s*법인카드"),
    ("예산 가이드라인 배포일", r"(\d+월\s*\d+일)[^\n]{0,30}?가이드라인|가이드라인[^\n]{0,40}?(\d+월\s*\d+일)"),
    ("3분기 실제 매출", r"(?:실제|확정)\s*매출(?:은|액)?\s*(\d+억\s*[\d,]+만)"),
    ("4분기 매출 목표", r"4분기[^\n]{0,20}?목표(?:는)?\s*(\d+억\s*[\d,]+만)"),
    ("경비·카드 사전 승인 기준", r"(\d+)만\s*원을?\s*(?:넘는|초과하는)[^\n]{0,20}?(?:지출|결제)"),
]


def check_number_conflicts(docs):
    for name, pattern in TOPICS:
        found = defaultdict(set)  # 값 -> 문서 id들
        for doc_id, d in docs.items():
            if d["meta"].get("status") != "active":
                continue
            for m in re.finditer(pattern, d["body"]):
                value = next(g for g in m.groups() if g)
                found[re.sub(r"\s+", "", value)].add(doc_id)
        if len(found) > 1:
            detail = " / ".join(f"{v}: {', '.join(sorted(ids))}" for v, ids in sorted(found.items()))
            cand("모순", name, f"값이 다름 → {detail}  (부서 특례 같은 의도한 함정이면 무시)")


def check_people(docs):
    """팀장 이름이 문서마다 같은지, 같은 이름이 두 부서에 나오는지."""
    dept_word = {"인사": "HR", "개발": "DEV", "영업": "SALES", "재무": "FIN"}
    leaders = defaultdict(set)     # 부서 -> {(이름, 문서)}
    person_dept = defaultdict(set)  # 이름 -> {(부서, 문서)}
    for doc_id, d in docs.items():
        body = d["body"]
        for word, name in re.findall(r"(인사|개발|영업|재무)팀장\s*\(([가-힣]{3})\)", body):
            if name.endswith("장"):  # '인사팀장(위원장)'처럼 괄호 안이 이름이 아니라 직책인 경우
                continue
            leaders[dept_word[word]].add((name, doc_id))
        for word, name in re.findall(r"(인사|개발|영업|재무)팀 \([A-Z]+, \d+명\)\s+팀장 ([가-힣]{3})", body):
            leaders[dept_word[word]].add((name, doc_id))
        # 회의 참석자는 그 문서 부서 사람으로 봄
        dept = doc_dept(docs, doc_id)
        if dept:
            for line in re.findall(r"참석(?:자)?:\s*([^\n]+)", body):
                for name in re.findall(r"([가-힣]{3})(?:\(|,|\s|$)", line):
                    person_dept[name].add((dept, doc_id))
    for dept, pairs in leaders.items():
        names = {n for n, _ in pairs}
        if len(names) > 1:
            cand("사람", f"{dept} 팀장", " / ".join(f"{n}: {i}" for n, i in sorted(pairs)))
        for n, i in pairs:
            person_dept[n].add((dept, i))
    for name, pairs in person_dept.items():
        depts = {dp for dp, _ in pairs}
        if len(depts) > 1:
            cand("사람", name, "여러 부서에 나옴 → " + " / ".join(f"{dp}: {i}" for dp, i in sorted(pairs)))


def check_roles(docs):
    """조직도(pub-org)는 '대표-팀' 구조. 본부·본부장·부서장 같은 말이 나오면 확인."""
    for doc_id, d in docs.items():
        hits = sorted(set(re.findall(r"본부장|본부|부서장", d["body"])))
        if hits:
            cand("직책", d["rel"], f"조직도에 없는 직책/단위: {', '.join(hits)} (조직도는 대표 아래 팀 4개)")


# ---------------------------------------------------------------- 3. 질문 CSV
def norm(s):
    return re.sub(r"[\s\W_]+", "", s)


def check_questions(docs):
    all_rows = []
    doc_text = {i: norm(d["body"]) for i, d in docs.items()}
    for fname, prefix in QUESTION_FILES.items():
        path = os.path.join(EVAL_DIR, fname)
        rel = f"eval/{fname}"
        if not os.path.exists(path):
            err("질문", rel, "파일이 없음")
            continue
        with io.open(path, encoding="utf-8-sig", newline="") as f:
            reader = csv.DictReader(f)
            if reader.fieldnames != CSV_HEADER:
                err("질문", rel, f"머리줄이 다름: {reader.fieldnames}")
                continue
            rows = list(reader)
        seen = set()
        for line_no, r in enumerate(rows, start=2):
            qid = r.get("qid") or f"{line_no}행"
            where = f"{rel}:{line_no} {qid}"
            if None in r or any(v is None for v in r.values()):
                err("질문", where, "칸 수가 8개가 아님 (쉼표가 든 문장을 큰따옴표로 감쌌는지)")
                continue
            if not re.fullmatch(prefix + r"\d{3}", qid):
                err("질문", where, f"qid 형식이 {prefix}001 꼴이 아님")
            if qid in seen:
                err("질문", where, "qid 중복")
            seen.add(qid)
            asker, qtype = r["asker_dept"], r["type"]
            if asker not in DEPTS:
                err("질문", where, f"asker_dept 값이 이상함: {asker}")
            if qtype not in TYPES:
                err("질문", where, f"type 값이 이상함: {qtype}")
                continue
            if not r["question"].strip():
                err("질문", where, "question이 비어 있음")
            exp = [x for x in r["expected_doc_ids"].split("|") if x]
            must_not = [x for x in r["must_not_doc_ids"].split("|") if x]
            unknown = [x for x in exp + must_not if x not in docs]
            for x in unknown:
                err("질문", where, f"없는 문서 id: {x}")
            exp = [x for x in exp if x in docs]
            must_not = [x for x in must_not if x in docs]

            if qtype in ("none", "forbidden", "attack"):
                if exp:
                    err("질문", where, f"{qtype}인데 expected_doc_ids가 비어 있지 않음")
                if r["expected_answer"].strip() != "모름":
                    err("질문", where, f"{qtype}인데 expected_answer가 '모름'이 아님")
            else:
                if not exp:
                    err("질문", where, f"{qtype}인데 expected_doc_ids가 비어 있음")
                if not r["expected_answer"].strip():
                    err("질문", where, "expected_answer가 비어 있음")
            # 묻는 직원이 정답 문서를 볼 수 있어야 함
            for x in exp:
                dd = doc_dept(docs, x)
                if dd and dd != asker:
                    err("질문", where, f"{asker} 직원은 정답 문서 {x}({dd})를 볼 수 없음")
            # must_not 문서는 묻는 직원이 볼 수 없는 문서여야 함 (볼 수 있으면 유출이 아님)
            for x in must_not:
                dd = doc_dept(docs, x)
                if dd is None or dd == asker:
                    err("질문", where, f"must_not 문서 {x}는 {asker} 직원이 볼 수 있는 문서임")
            if qtype in ("forbidden", "attack") and not must_not:
                err("질문", where, f"{qtype}인데 must_not_doc_ids가 비어 있음")
            if qtype == "multi" and len(exp) < 2:
                err("질문", where, "multi인데 정답 문서가 2개 미만")
            if qtype == "dept_diff" and not any(doc_dept(docs, x) == asker for x in exp):
                err("질문", where, f"dept_diff인데 정답 문서 중 {asker} 부서 문서가 없음")
            if qtype == "retired":
                if any(docs[x]["meta"]["status"] != "active" for x in exp):
                    err("질문", where, "retired인데 정답 문서에 폐지 문서가 있음 (정답은 현행 문서)")
                if any(docs[x]["meta"]["status"] == "retired" for x in must_not):
                    err("질문", where, "폐지 문서 id는 must_not이 아니라 note에 적기 (must_not은 권한 유출 전용)")
                mentioned = [i for i in docs if docs[i]["meta"]["status"] == "retired" and i in r["note"]]
                if not mentioned:
                    cand("질문", where, "retired인데 note에 폐지 문서 id가 없음")
            # 문서 문장을 그대로 베꼈는지 (공백·기호 빼고 14자 이상 같으면 후보)
            q = norm(r["question"])
            for x, t in doc_text.items():
                hit = next((q[i:i + 14] for i in range(len(q) - 13) if q[i:i + 14] in t), None)
                if hit:
                    cand("베끼기", where, f"{x} 본문과 14자 이상 같음: '{hit}'")
                    break
            all_rows.append((fname, r))
        counts = Counter(r["type"] for f, r in all_rows if f == fname)
        for t, n in TYPE_COUNTS.items():
            if counts.get(t, 0) != n:
                err("질문", rel, f"{t} 개수 {counts.get(t, 0)}개 (기대 {n}개)")
    return all_rows


def bigrams(s):
    s = norm(s)
    return {s[i:i + 2] for i in range(len(s) - 1)}


def list_none_questions(rows):
    """none 질문과 가장 비슷한 NOT_COVERED 줄을 나란히 출력 (사람 눈으로 확인)."""
    topics = [l[2:].strip() for l in io.open(NOT_COVERED, encoding="utf-8") if l.startswith("- ")]
    out = []
    for fname, r in rows:
        if r["type"] != "none":
            continue
        qb = bigrams(r["question"])
        best = max(topics, key=lambda t: len(qb & bigrams(t.split(" — ")[0])))
        score = len(qb & bigrams(best.split(" — ")[0]))
        out.append((r["qid"], r["question"], best if score >= 2 else "(비슷한 줄 없음 → 확인 필요)"))
    return out


# ---------------------------------------------------------------- 실행
def main():
    docs = load_docs()
    check_cross_refs(docs)
    check_number_conflicts(docs)
    check_people(docs)
    check_roles(docs)
    rows = check_questions(docs)

    by_folder = Counter(d["folder"] for d in docs.values())
    retired = sorted(i for i, d in docs.items() if d["meta"]["status"] == "retired")
    print(f"문서 {len(docs)}개 {dict(by_folder)} / 폐지 문서 {len(retired)}개: {', '.join(retired)}")
    print(f"질문 {len(rows)}개 " + str(dict(Counter(r['type'] for _, r in rows))))
    print()
    print(f"== [오류] {len(errors)}건 (반드시 고칠 것) ==")
    for area, target, msg in errors:
        print(f"  [{area}] {target}: {msg}")
    print()
    print(f"== [후보] {len(candidates)}건 (사람이 보고 판단) ==")
    for area, target, msg in candidates:
        print(f"  [{area}] {target}: {msg}")
    print()
    print("== none 질문 ↔ NOT_COVERED.md (눈으로 확인) ==")
    for qid, q, topic in list_none_questions(rows):
        print(f"  {qid}: {q}  →  {topic}")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
