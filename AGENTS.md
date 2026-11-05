# Aura Project AI Instructions

### Mandatory Test Reliability Requirements

These requirements apply whenever creating, modifying, or reviewing Aura tests.

1. Each coroutine test must have independent test-scope and scheduler ownership.
2. Never share class-level TestScope instances across test methods.
3. Every background coroutine must have an identifiable owner and cancellation path.
4. Repository close() methods must clean up repository-owned jobs and collectors.
5. Use virtual time for delays and debounce testing.
6. Never use advanceUntilIdle() blindly with recurring background work.
7. Use backgroundScope for intentionally long-running test collectors.
8. Apply reasonable test timeouts and Gradle execution safeguards.
9. Verify database, dispatcher, singleton, and coroutine cleanup.
10. Preserve production behavior when improving test isolation.
11. Do not weaken assertions, skip tests, or hide failures to make tests pass.
12. Investigate test failures individually before changing unrelated tests.

### Required Reporting

Before completing any test-related task, report:

- Test isolation status.
- Coroutine ownership and cleanup status.
- Timeout protection status.
- Tests executed and results.
- Remaining reliability risks.

These requirements apply to new tests and existing tests being modified. Do not initiate an unrelated full-suite refactor without authorization.
