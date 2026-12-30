---
name: lessons
description: Review recent merged commits on main to extract recurring failure classes into LESSONS.md, bump Seen counts with commit evidence, and graduate 3x lessons into deterministic guard tests or AGENTS.md. Use when asked to run a lessons pass, audit recent rework/regressions, or distill merged-work pitfalls.
---

# Merged-Work Lessons Loop (`LESSONS.md`)

Incremental feedback loop turning merged-work rework into deterministic guards without letting docs bloat.

1. **Read Cursor & Diff Range**
   - Fetch `origin/main` and read line 1 of `LESSONS.md`: `<!-- reviewed-through: <sha> (...) -->`.
   - Inspect `TZ=Asia/Shanghai git log <sha>..origin/main` focusing on: same-day/next-day follow-up fixes, reverts, missed siblings (`app/` · `js/` · `native/` · `docs/` · `res/values*`), stale contract references, packaging omissions, worktree integration drops (`git show --stat`), and bugs that escaped thin verification.

2. **Classify & Deduplicate (Fix the Class, Not the Sample)**
   - Skip one-off typos, routine feature work, and static architecture/protocol facts (those belong in `docs/`, `js/README.md`, or `native/README.md`).
   - Check active sections and `## 已晋升` in `LESSONS.md` plus `AGENTS.md`:
     - **Existing active rule**: append the new `<cause/fix sha>` evidence and add the commit's `+0800` calendar date (`YYYY-MM-DD`) to `Seen N× (...)` (`N` = count of distinct dates).
     - **Already graduated rule broken again**: strengthen or relocate the guard test so it catches the escaped case where edits actually run.
     - **New failure class**: add `**Falsifiable imperative rule**` → concise why + literal commit SHA(s) → `Seen 1× (YYYY-MM-DD)`.

3. **3× Graduation (Anti-Bloat Invariant)**
   - Any rule reaching **3 distinct dates** (`Seen 3×`) — or broken again immediately after being written — **must graduate in the same commit**:
     1. **Preferred**: add a fast (`<1s`) deterministic guard test in `app/src/test/` or `js/test/` (or a verify check in `js/build-engine.sh`); verify it fails on the broken pattern and passes on `HEAD`.
     2. **Fallback** (only when static/unit enforcement is infeasible): distill into one crisp clause in `AGENTS.md`.
   - Collapse the graduated entry to a single line under `## 已晋升（门禁 / AGENTS.md）` naming its enforcement target. Keep active lines ≤ 200.

4. **Advance Watermark**
   - Update line 1 to `<!-- reviewed-through: <short-sha> (<YYYY-MM-DD HH:MM +0800>) -->` using the `origin/main` commit SHA just reviewed (so rebasing the lessons commit never invalidates the watermark).
