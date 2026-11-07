## Clojure codebase exploration

Use the `clj-surgeon` skill (auto-loaded from `.claude/skills/clj-surgeon/`) for structural ops on .clj files. ALWAYS run `/clj-surgeon` with `:op :ls` before reading any .clj file over 200 lines or spawning an Explore agent for Clojure code — measured 150x more token-efficient (~1k tokens vs ~150k) and returns in ms vs ~100s. Use `:ls` for form boundaries, then Read only the specific line ranges you need. Only spawn Explore agents for targeted follow-ups with specific file paths.


## Running tests during development

Don't run any tests during development unless instructed to. User will usually prefer to manually monitor failing tests.


## Session Logging

At the end of each session, Claude should save a summary of work completed to `.claude/session-log.md` (gitignored, not in version control) using the following format:

### Session: [Date - Time]
- **Task**: [Brief description of what was asked]
- **Outcome**: [What was completed/decided]
- **Key Files Changed**: [List affected files]
- **Notes**: [Any learnings or decisions for future sessions]

Append new entries to the end of the file. Keep entries concise (2-4 lines per task).

When asked to "log session" or at natural breakpoints, write these summaries without being asked.

At the end of each session, before exiting, append a summary entry to `.claude/session-log.md` (gitignored, not in version control).


## Prompt Queue Workflow

Claude reads prompts from `.claude/prompt-queue.md` when asked.

When you say "run queue" or "process queue", Claude should:       
1. Read `.claude/prompt-queue.md`
2. Process each prompt in order
3. After completing each prompt, move it to `.claude/prompt-archive.md` with a timestamp and outcome
4. Report what was completed. Never display diffs or content for any files inside `.claude/`. A brief summary such as "prompt archived, queue cleared" is sufficient.

Format for `.claude/prompt-queue.md`:

```markdown
## Pending Prompts

### [Priority] Task Name
[Full prompt text here]

### [Priority] Another Task
[Full prompt text here]
```

Archive format:

```markdown
### Task Name
#### [Date - Time]
- **Prompt**: [Original prompt]
- **Outcome**: [What was done]
- **Files**: [What changed]
```

## Writing top-level comments for major sections of a namespace, and the subsections.

For top-level sections of a namespace, use top-level comments like this:

```clojure
;; -----------------------------------------------------------------------------
;; # <top level description>
;; -----------------------------------------------------------------------------
```

For second-level sections, comment like this:

```clojure
;; ## <second level description> -----------------------------------------------
```
