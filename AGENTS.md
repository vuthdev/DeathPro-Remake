# DeathPro-Remake project rules

## Environment

- Never run the local Paper server (`./gradlew runServer`, `runServer` tasks, or any manual server boot). This machine cannot handle it.
- Verify with `./gradlew build --no-daemon`, jar inspection, and standalone JVM checks (Gradle-cache jars + compiled classes) instead.
- Runtime behaviors that need a live server are deferred to the owner's own server testing.
