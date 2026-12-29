# Nova independent development runner

This workflow is intentionally disabled unless repository variable NOVA_AUTOMATION_ENABLED=yes. Add the Gemini API key as an Actions secret GEMINI_API_KEY and set GEMINI_FREE_TIER_CONFIRMED=yes only after checking this Google project has no paid billing. Do not put a key in source or logs. The user must enable Actions pull request creation if no Nova PR exists. The primary schedule is 08:37 JST, with quota-guarded recovery slots at 09:17, 12:17, 15:17 and 18:17 JST; GitHub can delay/drop scheduled runs. No automatic main merge. Turn off competing ChatGPT code writes after this runner is verified.

One generation attempt per daily slot, with at most one 20-second retry only after an explicit HTTP 503. Quota, access, invalid requests and uncertain network failures are not retried. The daily guard prevents another generation workflow after a model attempt. The proposal is the smallest set of meaningful Java commits with independently verified tests (commit count is never a goal), including focused regression-test-only improvements or implementation changes covered by existing tests; every commit must pass clean Maven verification, never synthetic activity. Generation, validation and publishing are separated: generated code executes in a read-only job with no Gemini secret or persistent checkout credentials; publishing uses a separate runner and applies the exact proposal without running it. Existing single Nova PR is extended; conflicting/multiple PRs stop the run. No secrets in the prompt. GitHub Actions run history records errors, not a false success.

Limits: this is a bounded Java-source-only fallback, not a replacement for larger architectural changes. Source screening is not a comprehensive secret scanner. Human review is still required before merging code. The workflow only runs when on the default branch; merging this setup PR is required, not the inventory PR.

## Optional GitHub Copilot engine

Set repository variable NOVA_ENGINE=copilot and add Actions secret COPILOT_REQUESTS_TOKEN: a fine-grained token with only the account permission "Copilot Requests". Without the variable nothing changes and Gemini is used.

The pinned Copilot CLI edits a disposable clone. It has file tools only (no shell, URL, MCP or memory tools), no repository token and no Gemini key, and is capped at 30 AI credits per run (a soft cap). Its diff passes the same path, secret and size validation, the same Maven job and the same publishing job as a Gemini proposal. If Copilot is not configured, out of quota or fails, the run warns and falls back to Gemini. Before any model call it reads the plan's allowance (no model used) and refuses to run when paid additional usage is allowed, less than 10% is left, or the allowance cannot be read. Keep the Copilot additional-usage budget at $0 on GitHub.

## Unproven fixes are rejected

A commit whose message starts with `fix` must include a test. The test job also runs that test against the code before the commit: if it passes there, or does not compile or run there, the bug was not demonstrated and the whole batch is rejected. This applies to both engines. Other commit types are not checked this way.

## When Nova is stuck

A failed proposal or Maven verification leaves a `nova-stuck` annotation with a fixed code and, for tests, the failing test names. NEXUS may answer by writing `help.json` (`{"created": <unix seconds>, "text": "..."}`) to branch `nova-help`. The next run treats it as untrusted advice and ignores it after three days. Nothing waits for it: without NEXUS, Nova keeps running and reports the failure as usual.
