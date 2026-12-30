# Community PRs: safety review and attribution

DSH-Android reviews community PRs with AI assistance. Two rules keep this safe and fair: check for harm before executing untrusted PR code, and always credit contributors in Git trailers.

## 1. Look for harm first

Before running tests or building a community PR locally (especially on a machine with API keys, signing keystores, or connected devices), read the full diff for anything outside its stated goal. Stop and ask the maintainer to clear it before running if the diff:

- touches `.github/`, `tools/make-update-manifest.py`, `tools/fetch-shizuku.sh`, `native/prebuilt.sh`, `update/`, release signing config in `app/build.gradle.kts`, or `js/build-engine.sh` install/verify logic;
- adds a network endpoint, upload/telemetry call, or reads/forwards `SecretStore`, `DEEPSEEK_API_KEY`, `DSH_ANDROID_KEY_*`, `DSH_MCP_*`, SSH keys, or `$DSH_HOME` credentials;
- adds a Gradle/npm dependency, Maven `repositories`, install script, binary/minified/encoded blob, or runtime code generation;
- adds a third-party relay, reseller/affiliate URL, or weakens `plugin-guard` hardline, `ApkCheck` signature verification, or `network_security_config` cleartext restrictions.

State the exact file and line that stopped the review. Never merge a PR while a review finding is unresolved; use `gh pr merge --match-head-commit <reviewed-sha>` when merging directly.

## 2. Close early without full review

Close with a brief reason when a PR:

- reverses a deliberate product boundary in `AGENTS.md` (e.g., Root mode, forking `dsh`, embedding dsh's Web UI, weakening update signature verification);
- resubmits a previously rejected approach without addressing the stated reason;
- is machine-generated spam or duplicate burst PRs.

## 3. Credit contributors properly

- **Direct merge**: keep the contributor's commits and authorship; put any follow-up adjustments in a separate commit on top and note why on the PR.
- **Rewritten / ported patch or issue fix**: whenever a commit builds on a contributor's PR, branch, patch, fixture, error capture, or root-cause analysis, include the Git trailer:
  ```text
  Co-authored-by: <login> <email>
  ```
  If no email is known, use GitHub's noreply address `<id>+<login>@users.noreply.github.com` (`gh api users/<login> --jq .id`). Prose thanks alone do not count on GitHub; verify `git log -1 --format='%(trailers:key=Co-authored-by)'` before pushing.
- **Bug report only** (no code, fixture, or root cause): credit `#<n>, @<login>` in the commit body without a `Co-authored-by` trailer.
