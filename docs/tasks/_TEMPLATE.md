# T-XXX Short title

Agent: claude | codex | any | Depends on: T-YYY (or none) | Owns: `app/src/main/java/app/versecards/<pkg>/**`, `app/src/test/java/app/versecards/<pkg>/**`
Subagents: none | which ones and why (see AGENTS.md section 7)

## Goal
One paragraph: what changes for the user, and why.

## Behaviour
- Bullet per rule. Precise enough that a test can be written from each bullet without reading the code.

## Acceptance
- One test per behaviour bullet (name them if you can).
- The command that proves it, e.g. `./gradlew testDebugUnitTest --tests "app.versecards.<pkg>.<Class>Test"`.

<!--
Add it to the board after this file is merged to main (agents read specs from main):
  bash -c 'source scripts/agents/common.sh; board add T-XXX --agent codex --title "..." --spec docs/tasks/T-XXX.md \
    --owns "app/src/main/java/app/versecards/<pkg>/**" "app/src/test/java/app/versecards/<pkg>/**" \
    --accept "./gradlew testDebugUnitTest --tests \"app.versecards.<pkg>.*\""'
Keep owns lists disjoint between tasks that should run in parallel. Hot spots (AGENTS.md section 5) get their own task.
-->
