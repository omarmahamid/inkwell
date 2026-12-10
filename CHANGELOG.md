# Changelog

Every release has a section here. The release workflow publishes nothing for a version without one, and the GitHub release shows that section as its notes.

## 0.4.0 - 2026-12-10

Colors in the pattern, on a terminal only, at no cost per call.

### Added

- **Colors in the pattern.** logback's color words (`%highlight()`, `%red()` to `%boldWhite()`, `%gray()`), `%faint()`, and Spring Boot's `%clr()` and `%clr(){name}`, with the same escape bytes logback and Spring Boot write. `inkwell.color=auto` (the default) colors only stdout on a terminal without `NO_COLOR`; `always` and `never` override it. The default pattern does not change. See [Colors](https://omarmahamid.github.io/inkwell/configuration/#colors).
    - `InkwellConfig.builder().color(ColorMode.ALWAYS)` in code, `inkwell.color` in `inkwell.properties` or as `-D`.
    - A color nested in another returns to the outer color when it ends.
    - Measured on one laptop against 0.3.0: no difference outside the error bars on the default pattern, and none with colors on. Numbers: [`bench/results/colors.txt`](https://github.com/omarmahamid/inkwell/blob/main/bench/results/colors.txt).
- **Comparison benchmarks** in `bench/versus`: zerolog (Go), tracing (Rust) and Chronicle Logger.

### Changed

- **The GitHub release notes come from this file.** The release workflow stops before publishing when the version has no section here.

### Upgrading from 0.3.0

- Change the version. Nothing else. A pattern that worked on 0.3.0 writes the same bytes.

### Known gaps

- A line is formatted once for every sink. With `Sinks.all(Sinks.stdout(), file)` and `inkwell.color=always`, the file gets the escape codes too; `auto` keeps both plain.
- `spring.output.ansi.enabled` is not read. Use `inkwell.color`.
- Tomcat's own shutdown lines are not written, and there is no overload policy yet, as in 0.3.0.

**Full changelog**: https://github.com/omarmahamid/inkwell/compare/v0.3.0...v0.4.0

## 0.3.0 - 2026-12-10

Spring Boot with no code, and levels that change while the process runs.

### Added

- **`inkwell-spring-boot`, a new artifact**: `io.github.omarmahamid:inkwell-spring-boot:0.3.0`. Add it, exclude `spring-boot-starter-logging`, and Inkwell is the Spring Boot logging system with no code in `main`.
    - `logging.level.*` and `logging.group.*` from `application.properties` reach Inkwell.
    - The actuator's `loggers` endpoint reads levels and changes them while the service runs.
    - Tomcat and other code that logs through `java.util.logging` goes to Inkwell. `jul-to-slf4j` comes with the artifact.
    - Inkwell stops after the application context has closed, so the lines beans log while they close are written.
    - When SLF4J bound another backend, startup fails with a message that names the exclusion.
    - `logging.config` and `logging.file.*` are reported at startup as not used.
- **Level changes at runtime** on `InkwellLoggerFactory`: `level(name, level)`, `off(name)`, `inherit(name)`, `level(name)`, `levels()` and `loggerNames()`. A change reaches loggers that already exist. The root is `ROOT`. A level set on a name keeps the levels set below it.

### Changed

- **The build is multi-module.** A parent pom, `io.github.omarmahamid:inkwell-parent`, is published with the two artifacts. The `inkwell` coordinates are unchanged.
- **A logger's level is read with an opaque read of a plain field** instead of a final field. Measured on one laptop: a disabled call is 0.03 to 0.13 ns slower; for enabled calls no difference is established. Numbers: [`bench/results/runtime-levels.txt`](https://github.com/omarmahamid/inkwell/blob/main/bench/results/runtime-levels.txt).
- **`examples/` is removed.** The complete Spring Boot service is in the README.

### Upgrading from 0.2.0

- **Plain applications:** change the version. Nothing else.
- **Spring Boot:** replace `inkwell` and `jul-to-slf4j` with `inkwell-spring-boot`, and delete the `LoggingSystem`, `SLF4JBridgeHandler` and shutdown handler lines from `main`. Levels can move from `inkwell.properties` to `logging.level.*`. The 0.2.0 setup still runs on 0.3.0 unchanged.

### Known gaps

- Tomcat's own shutdown lines are not written.
- `logging.pattern.*`, `logging.charset.*` and `logging.structured.*` are not used. The pattern and JSON output stay in `inkwell.properties`.
- There is no overload policy yet. A full ring makes callers wait.

**Full changelog**: https://github.com/omarmahamid/inkwell/compare/v0.2.0...v0.3.0

## 0.2.0 - 2026-12-10

Rolling files and JSON lines.

### Added

- **Rolling files.**
    - File name patterns with dates, indexes and zones.
    - Rolls by size, by hour or day, by a Quartz cron expression, and at start.
    - Compression of finished files on a low-priority thread: `.gz`, `.zip` and `.deflate` with nothing extra; `.bz2`, `.xz` and `.zst` with commons-compress, xz and zstd-jni, which are optional dependencies.
    - Retention by number of files, total size and age, across every folder the pattern produces.
    - Several processes writing the same files with `inkwell.file.shared=true`.
    - Configured with `inkwell.sink=rolling:<pattern>`, the `inkwell.file.*` properties, `Sinks.rollingFile(path)` or `Sinks.rollingPattern(pattern)`.
- **JSON lines** with `inkwell.format=json`.
    - Typed fields without allocation through `Events` and `Event`: `str`, `i64`, `f64`, `bool` and `raw`.
    - Field names, left-out fields, constant fields, epoch-millisecond time and lower-case levels are configurable.

### Changed

- **Implementation classes moved into `inkwell.internal.*`.** The API is the classes in the `inkwell` package.
- **`Compression` keeps only its constants.**

**Full changelog**: https://github.com/omarmahamid/inkwell/compare/v0.1.0...v0.2.0

## 0.1.0 - 2026-12-07

The first release: an SLF4J 2 backend with a striped lock-free ring between the application and the output.

- A heap ring, or a mapped ring that recovers the lines of a killed process at the next start.
- Standard output, file and discard sinks, and sinks of your own.
- A pattern layout, levels per logger name including `OFF` and `ALL`, and the MDC.
- Configuration from `inkwell.properties`, system properties or code.
