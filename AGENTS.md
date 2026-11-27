# ParrotBox development

- Java 17, Spring Boot 3, SQLite (JdbcTemplate), native browser JavaScript with no build step. Prefer small changes within this stack.
- Preserve public URLs (`/p/{id}`, `/p/{id}/cover.*`, `/p/{id}/audio.*`), the MCP tool names and argument names, and `/api/v1` shapes. Callers (BubblePilot and others) depend on them.
- Caller Markdown, titles and provider responses are untrusted. Rendering escapes everything first; keep it that way. Admin JS inserts data with `textContent`, never `innerHTML`.
- A client only sees pages it created. Keep the `scope` check in `PageService.get` on every caller-facing path.
- Asset jobs are guarded by job counters: a superseded or deleted job must not write state or leave files behind.
- Settings responses never include API keys. Do not log keys, prompts or provider response bodies at INFO.
- Tests use isolated temp data directories and the fake provider in `FakeUpstream`; never real providers or production data.
- Schema changes must keep existing pages, clients and settings working (`CREATE ... IF NOT EXISTS`, additive columns).
- Run `./mvnw -B verify` and `node --test src/test/js/*.test.mjs` for behavior changes. For UI changes, check the page in a browser at phone width (393 px) and desktop width, including keyboard focus.
- Update README.md with final behavior and remaining limitations.
