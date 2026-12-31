# agentic-java

## Build and verify

Use JDK 17 and Maven. Run `mvn -B clean verify` to compile, run the regression suite,
and package `target/agentic-core-0.1.0-SNAPSHOT.jar`.

Docker integration tests require a running Linux Docker engine and the `alpine:3.20`
image (`docker pull alpine:3.20`). They are skipped when either is unavailable.
POSIX-specific filesystem, shell, and signal tests require a suitable Unix host.

The sandbox runtime is currently exercised directly; `Runner` does not manage sandbox
sessions or bind sandbox capabilities to agents.
