# Learning journal

> Written by the agent at the end of every BUILD_PLAN step (newest at the bottom). Short and concrete:
> it should let the owner re-learn the step in five minutes. Copy the template below for each entry.

<!--
## Step N.M — Title (YYYY-MM-DD)

**What was built:** one or two sentences.

**Concepts used**
- Concept — one-line explanation in plain words, and where it lives in the code (`path/File.java`).

**Decisions and trade-offs**
- What was chosen over what, and why (link the ADR if there is one).

**Gotchas hit**
- What went wrong or surprised, and how it was solved.

**Official docs**
- [Title](https://…)

**Explore further**
- One question or small exercise for the owner (e.g. "What happens to in-flight requests if you lower
  the graceful shutdown timeout to 1 s? Try it with the Gatling run.").
-->

## Step 0.1 — Repository bootstrap (2026-12-17)

**What was built:** the Git repository with root tooling config (`.gitignore`, `.gitattributes`,
`.editorconfig`, version files), a pnpm workspace root, and the first ADR.

**Concepts used**
- Line-ending normalisation: `.gitattributes` `* text=auto eol=lf` makes Git store and check out LF
  everywhere; `*.bat` stays CRLF. Check what Git does with `git ls-files --eol`.
- Pinned package manager: `packageManager: "pnpm@12.29.0"` in `package.json` makes every machine and CI
  use the same pnpm (via Corepack or pnpm's own version switching).
- pnpm workspace: `pnpm-workspace.yaml` lists `frontend` and `e2e` as packages of one monorepo with one
  lockfile. The Java backend stays outside it (Gradle builds it).
- Version hint files: `.nvmrc` (Node 24) and `.java-version` / `.sdkmanrc` (Java 25) let version
  managers (nvm, jenv, SDKMAN!) pick the right runtime automatically.
- ADRs: `docs/adr/0001-record-architecture-decisions.md`.

**Decisions and trade-offs**
- `.gitignore` ignores every `.env*` except `.env.example`, all Terraform state and plans, and
  kubeconfigs from day one, so a secret can't be committed by accident in later phases.
- `engines.node` is `>=24` (not `<25`), so the newer Node releases still work; `.nvmrc` sets 24 LTS.

**Gotchas hit**
- The machine had JDK 17/21/22 but no JDK 25, and `JAVA_HOME` points at 17. The Gradle toolchain
  (Step 0.2) can find JDK 25 by itself, but `JAVA_HOME` still decides which JDK runs Gradle.

**Official docs**
- [gitattributes — end-of-line conversion](https://git-scm.com/docs/gitattributes#_end_of_line_conversion)
- [pnpm workspaces](https://pnpm.io/workspaces)
- [Node.js `packageManager` field / Corepack](https://nodejs.org/api/corepack.html)
- [EditorConfig](https://editorconfig.org/)

**Explore further**
- Make a file with CRLF line endings, `git add` it, then run `git ls-files --eol` on it. What do the
  `i/` and `w/` columns show, and why does that matter for a shell script copied into a Linux image?
