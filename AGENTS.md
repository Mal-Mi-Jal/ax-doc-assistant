# AGENTS.md

This project's rules live in `CLAUDE.md` (written for Claude Code, but they apply to you too). Read these three files before doing anything:

1. `CLAUDE.md` — project rules (Korean). Most important: section 2 "절대 원칙" (fictional data only, no paid APIs, never print or commit secrets).
2. `docs/plan.md` — the design: what we build and why.
3. `docs/orca-run.md` — **your task sheet.** You are the "Gemini" role (Antigravity CLI or any non-Claude agent takes this role). Only touch the files your role owns (section 2, file-ownership table).

Working rules for you:
- Write project content (documents, questions, UI text) in **Korean**. Talk to the user in Korean too.
- The user knows Java/Spring well, and React/TypeScript is new to them. When you add a technology for the first time, explain it briefly (`CLAUDE.md` 2-1) and add a short section to `docs/learn-notes.md`.
- Never open `eval/holdout.csv`.
- Commit only in your own worktree, with a `[data]` / `[ui]` / `[eval]` prefix. Do not push.
- Author for commits: `Mal-Mi-Jal <207973782+Mal-Mi-Jal@users.noreply.github.com>`.
