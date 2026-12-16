# Agent skills for this repo

The third-party Android references live in `.skills/` and are **gitignored**. They
are not automatically registered as DSH skills because DSH only scans flat
`<root>/<name>/SKILL.md` entries, while one of the reference repos nests its
skills by category.

## One-time setup

```bash
./scripts/setup-local-skills.sh
```

This creates `.dsh/skills/`, a flat, gitignored root of symlinks to the direct
skill directories. DSH's local skill provider scans `<repo>/.dsh/skills` at rank
100, ahead of user-level roots. Start a **new DSH session** after running it;
the current session's skill catalog is fixed when the session starts.

The provider row (`@deepseek-ai/dsh-skill-filesystem`) must be enabled in the
DSH profile. In this profile it is enabled with the default project/user roots;
no custom path is needed.

In the new session, the skill catalog should include
`android-kotlin-core`, `android-permissions-activity-results`, and the other
entries listed below.

## Which skill for which change

| Change | Load before editing |
|---|---|
| Kotlin domain, sealed state, nullability | `android-kotlin-core` |
| Coroutines, Flow, cancellation, Mutex | `android-coroutines-flow` |
| Compose state/effects/lifecycle | `android-compose-state-effects` |
| Compose accessibility/semantics | `android-compose-accessibility` |
| Permissions, activity results, denial recovery | `android-permissions-activity-results` |
| Notifications, FGS, execution limits | `android-workmanager-notifications` |
| ViewModel/UDF/state ownership | `android-viewmodel` |
| Unit/Robolectric tests | `android-testing-unit` |
| Security, exported components, storage | `android-security-best-practices` |
| Reviewing a PR | `code-review-skill` |

`android-workmanager-notifications` is for notification and execution-limit
guidance only. WorkManager is **not** used for exact-time medication alarms;
`AlarmManager` remains the scheduler.


## Installing external skills with `npx skills`

The `skills` CLI can install compatible `SKILL.md` bundles directly. Its project
default is `.agents/skills/`, which DSH scans at rank 200, so no extra copy or
link is needed:

```bash
npx skills add https://github.com/cursor/plugins --skill thermo-nuclear-code-quality-review -a cursor --copy -y
```

This creates `.agents/skills/thermo-nuclear-code-quality-review/SKILL.md`.
DSH's watcher sees it in the next catalog. Global installs (`-g`) land in
`~/.agents/skills/`, also scanned by DSH.

Two Cursor-specific details matter:

- `disable-model-invocation: true` is honored by DSH and keeps the skill out of
  the model catalog. The thermo-nuclear skill ships with it set because Cursor
  invokes it through a Task subagent. If you want DSH's `skill` tool to load it,
  change that line to `false` (or remove it) after installation.
- Cursor-only frontmatter and tool names are not DSH tools. The skill body is
  prose and still works; fields such as `allowed-tools` are not a DSH permission
  mechanism.

`npx skills` defaults to symlinks in agent directories, but the canonical
`.agents/skills/<name>/SKILL.md` is what DSH reads. `--copy` is safer when you
plan to edit the frontmatter. Review the skill and its license before committing
it; `.agents/skills/` is gitignored in this repo.

## Rules

- Read the relevant skill **before** writing the change, not after review.
- In the PR description, list the skills loaded and any finding that changed the
  implementation. "Used the docs" is not enough.
- Skills are principles, not prescriptions. This repo deliberately has no Hilt,
  Room, Retrofit, WorkManager-for-alarms, or multi-module split. Follow the
  caveats in `.skills/README.md`.
- A skill does not replace the contract (`docs/alarm-policy.md`), the test case
  IDs, or device verification. If a skill conflicts with the contract, stop and
  resolve the contract explicitly.
- If a required skill cannot be loaded, say so before proceeding; do not
  silently fall back to memory.

## Maintenance

`.skills/` and `.dsh/skills/` are not committed. Refresh the references with the
commands in `.skills/README.md`, then rerun `./scripts/setup-local-skills.sh`.
