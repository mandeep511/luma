# Retained provenance and source authority

Begin with [HANDOFF.md](../../HANDOFF.md), [Start here](../start-here.md), [project state](../project-state.md) and the [roadmap](../roadmap.md). These maintained documents explain policy, current evidence and the next task without chat, old logs or superseded checkpoint files.

## What each source means

| Source class | Meaning and maintenance |
|---|---|
| Desired product | [Specification](../spec.md), linked design/architecture contracts, screen contracts, mocks and boards define what to build. Update for a deliberate product decision; a spec feature is not verification. |
| Current status and evidence | [Project state](../project-state.md), [verification ledger](../development/verification-ledger.md) and current feature docs distinguish committed, saved, packaged, tested and unqualified work. Update when a material verified result or remaining gap changes. |
| Operating policy | [AGENTS.md](../../AGENTS.md), [workflow](../development/workflow.md), [quality standard](../quality-standard.md) and latest explicit user instructions govern authorized work. The latest parallel-feature policy requires explicit ownership, dependency coordination and independent review. |
| Next work | [Roadmap](../roadmap.md) and [HANDOFF.md](../../HANDOFF.md) point to bounded tasks. Maintain these rather than creating dated pause/resume ledgers. |
| Retained provenance | The original brief, user-message export/audit, decision/research records and protected original transfer ZIP explain intent and rationale. They are not instructions to replay obsolete work. |
| Local proof | Raw build logs, XML, screenshots and `.runtime` output are host-local evidence, not portable onboarding dependencies. Preserve useful result scope/hash/date in the maintained ledger before authorized stale-file cleanup. |

## Sources to retain

- [User messages exported 10 November 2026](chat-user-messages-2026-11-10.json): verbatim text with stable U references. Human messages, reply envelopes and an automation envelope are labeled separately. Turn start is not the individual-message time; embedded assistant text is not a new user instruction. [The intent audit](../development/user-intent-audit.md) reconciles the full export into current policy, including the latest cleanup direction.
- [Original brief](../brief.md): verbatim product ambition; never edit. [Decisions](../decisions.md) and [research](../research/) retain the subsequent synthesis and model findings.
- The **original transfer ZIP is protected** by the latest user instruction. Do not delete, replace or rewrite it during cleanup. Its exact local identity is recorded in the cleanup inventory; it remains outside the portable reading path.
- Original-machine chat provenance referenced by [quality standard](../quality-standard.md), including message UUID/JSONL line references and the host-local `../chat-transcript.zip` entry `transcript.jsonl`, remains useful when available. Do not require access to it to understand craftsmanship or current instructions.

## Cleanup without losing context

The latest user instruction supersedes the earlier plan to retain the entire RESUME chronology. Stale build logs and superseded pause/resume/checkpoint material may be removed through the reviewed cleanup inventory after useful current state, evidence limits and next actions are consolidated. Do not promise retention of every old report or link a newcomer to retired checkpoint files.

Keep outcome and limits in project state and the verification ledger, next action in roadmap/handoff, implementation details in the affected feature doc, and durable working rules in workflow/AGENTS. Keep links relative and label machine-local artifacts explicitly. The delivered APK has its own identity; never transfer tests, runtime claims or performance measurements from a different build. Four-ABI debug packaging also does not prove native ML support on every ABI.
