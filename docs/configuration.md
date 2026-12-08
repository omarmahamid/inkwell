# Configuration

There are three ways to configure Inkwell.

| Way | Use it when |
|---|---|
| An `inkwell.properties` file on the classpath | A service or any application with `static final` loggers. Needs no code. |
| `-Dinkwell.*` system properties | You want to override the file for one run |
| `Inkwell.configure(...)` in code | You need a custom sink, or you build the configuration yourself |

Order of precedence: code, then system properties, then the file, then the defaults. If `Inkwell.configure` was called, the file and the system properties for the ring, sink, levels and pattern are ignored.

## With a properties file

Put `inkwell.properties` in `src/main/resources`:

```properties
inkwell.ring=mapped
inkwell.file=/var/run/app/inkwell-ring.bin
inkwell.sink=stdout
inkwell.level=INFO
inkwell.level.org.springframework=WARN
inkwell.level.com.example.orders=DEBUG
inkwell.pattern=%d{ISO8601} [%thread] %-5level %logger %X - %msg%n
inkwell.shutdownHook=true
```

Inkwell reads it when SLF4J creates the first logger, so it works no matter which class asks first.

## In code

```java
Inkwell.configure(InkwellConfig.builder()
        .ring(RingKind.MAPPED)
        .ringFile(Path.of("/var/run/app/inkwell-ring.bin"))
        .stripes(32)
        .stripeBytes(1 << 20)
        .sink(Sinks.file(Path.of("/var/log/app/application.log")))
        .level(Level.INFO)
        .level("org.springframework", Level.WARN)
        .level("com.example.orders", Level.DEBUG)
        .shutdownHook(true)
        .pattern("%d{ISO8601} [%thread] %-5level %logger %X - %msg%n")
        .orderingWindowNanos(250_000L)
        .build());
```

| Builder method | Default | Meaning |
|---|---|---|
| `ring(RingKind)` | `MAPPED` | `MAPPED` keeps the ring in a memory-mapped file, so accepted lines survive a killed process. `HEAP` keeps it in a Java array. |
| `ringFile(Path)` | none | The ring file. Required for `MAPPED`. |
| `stripes(int)` | smallest power of two at or above 2 x cores | Number of independent lanes in the ring. Must be a power of two. |
| `stripeBytes(int)` | `1048576` (1 MiB) | Size of each stripe. Must be a power of two, at least 4096. |
| `sink(Sink)` | none, required | Where lines are written. See [Sinks](#sinks). |
| `level(Level)` | `INFO` | The lowest level that is written, for every logger without a rule of its own. |
| `level(String, Level)` | none | A level for one logger and everything below it. See [Levels](#levels). |
| `shutdownHook(boolean)` | `false` | Registers a JVM shutdown hook that calls `stop()`. See [Shutdown](#shutdown). |
| `pattern(String)` | `%d{ISO8601} [%thread] %-5level %logger %X - %msg%n` | The line layout. See [Pattern](#pattern). |
| `orderingWindowNanos(long)` | `250000` (0.25 ms) | How long the drainer holds a line back so that lines from other threads with an earlier timestamp can be written first. |

`Level` is `org.slf4j.event.Level`.

`build()` throws `IllegalArgumentException` when a stripe count or size is not a power of two, when a mapped ring has no file, or when no sink is set.

## With system properties

Every key of the properties file can also be given as a `-D` flag.

| Property | Default | Meaning |
|---|---|---|
| `inkwell.ring` | `heap` | `heap` or `mapped`. |
| `inkwell.file` | none | The ring file. Required for `mapped`. |
| `inkwell.sink` | `stdout` | `stdout`, `discard` or `file:<path>`. |
| `inkwell.file.maxBytes` | none | Roll the log file before it would pass this size. See [Rolling files](#rolling-files). |
| `inkwell.file.roll` | `none` | `hourly`, `daily` or `none`. |
| `inkwell.file.maxFiles` | none | Keep at most this many finished files. |
| `inkwell.file.maxTotalBytes` | none | Keep the finished files plus the active file under this many bytes. |
| `inkwell.file.maxAgeDays` | none | Delete finished files older than this many days. |
| `inkwell.stripes` | smallest power of two at or above 2 x cores | Also sets the builder's default. |
| `inkwell.stripeBytes` | `1048576` | Also sets the builder's default. |
| `inkwell.windowNanos` | `250000` | Also sets the builder's default. |
| `inkwell.level` | `INFO` | `TRACE`, `DEBUG`, `INFO`, `WARN` or `ERROR`. |
| `inkwell.level.<logger>` | none | A level for one logger and everything below it. |
| `inkwell.pattern` | see [Pattern](#pattern) | The line layout. |
| `inkwell.shutdownHook` | `false` | `true` registers a JVM shutdown hook that calls `stop()`. |

## Levels

A logger takes the level of the longest configured name that matches it on a dot boundary. Without a match it takes the root level.

```properties
inkwell.level=INFO
inkwell.level.org.springframework=WARN
inkwell.level.org.springframework.web=DEBUG
```

| Logger | Level | Why |
|---|---|---|
| `org.springframework.web.servlet.DispatcherServlet` | `DEBUG` | `org.springframework.web` is the longest match |
| `org.springframework.boot.SpringApplication` | `WARN` | `org.springframework` matches |
| `com.zaxxer.hikari.HikariDataSource` | `INFO` | No match, root level |

The level names are `ALL` (the same as `TRACE`), `TRACE`, `DEBUG`, `INFO`, `WARN`, `ERROR` and `OFF`. `OFF` silences the root or one logger name and everything under it. In code, use `off()` and `off(String)` on the builder.

The level is resolved once, when the logger is created. A disabled call costs one integer comparison. Levels cannot be changed while the process runs.

## Shutdown

`stop()` drains every accepted line, closes the sink and marks the ring file as clean. There are three ways to get it called:

| Way | When |
|---|---|
| `inkwell.shutdownHook=true` | A plain application |
| `SpringApplication.getShutdownHandlers().add(...)` | Spring Boot, so that Inkwell stops after the application context has closed. See [Spring Boot](spring-boot.md). |
| Call `stop()` yourself | You control the shutdown order |

A line logged after `stop()` has returned is discarded. The call returns, it never blocks.

!!! note "The two defaults for the ring differ"
    The builder defaults to `MAPPED`. The system-property path defaults to `heap`, because a mapped ring needs a file path and there is no sensible default for one.

## Sinks

| Factory | Writes to | Notes |
|---|---|---|
| `Sinks.file(Path)` | A file, opened for append and created if missing | No rotation. No `fsync`: the bytes are handed to the operating system. |
| `Sinks.rollingFile(Path)` | A file that is split by size or time, with old files deleted | Returns a builder. See [Rolling files](#rolling-files). |
| `Sinks.stdout()` | Standard output, file descriptor 1 | Flushes after every batch. |
| `Sinks.stream(OutputStream)` | Any stream | Flushes after every batch. `close` flushes but does not close the stream. |
| `Sinks.all(Sink...)` | Every sink given, in order | For example the console and a file: `Sinks.all(Sinks.stdout(), Sinks.file(path))`. |
| `Sinks.discard()` | Nowhere | For measuring. |

### Rolling files

```properties
inkwell.sink=file:logs/application.log
inkwell.file.maxBytes=104857600
inkwell.file.roll=daily
inkwell.file.maxFiles=30
inkwell.file.maxTotalBytes=5368709120
inkwell.file.maxAgeDays=14
```

```java
Sinks.rollingFile(Path.of("logs/application.log"))
        .maxBytes(100L << 20)
        .roll(RollPeriod.DAILY)
        .maxFiles(30)
        .maxTotalBytes(5L << 30)
        .maxAgeDays(14)
        .build();
```

With a `file:` sink, setting any `inkwell.file.*` key above turns rolling on. With none set, the file sink behaves as in 0.1.0.

- **The active file keeps its name.** A finished file is renamed to `application.2026-12-07.1.log`: the period it was written in, then an index that counts up within that period. An hourly roll adds the hour, `application.2026-12-07-13.1.log`.
- **A line is never split across two files.** The file is rolled before a batch that would pass `maxBytes`, so a file can be smaller than the limit by up to one batch. One batch larger than `maxBytes` is written whole into an empty file.
- **Time is checked when a batch is written.** A process that logs nothing does not roll, and a line stamped just before midnight can land in the next day's file.
- **Retention runs after each roll** and deletes the oldest finished files until every limit holds. Only files that match the sink's own naming pattern are deleted.
- **A retention limit needs `maxBytes` or a roll period.** `build()` rejects it otherwise, because no file would ever be finished.
- **One process per file.** The sink locks the active file and refuses to start when another process holds it.
- **A failed rename does not stop the output.** The sink keeps writing to the active file, reports the failure once on standard error, and tries again before each later batch.
- **Not built yet:** compression of finished files, and a second write attempt after a full disk. See the [design](design/file-rotation.md).

A sink is called by the drainer thread only, one batch at a time. To write your own, implement `inkwell.Sink`:

```java
public interface Sink {

    void write(byte[] buffer, int length) throws IOException;

    void close() throws IOException;

}
```

`write` receives whole lines, already formatted and UTF-8 encoded, in `buffer[0..length)`. The array is reused for the next batch, so copy what you keep. See [a custom sink](examples.md#a-custom-sink).

## Pattern

| Word | Short form | Output |
|---|---|---|
| `%d{ISO8601}` | `%d` | `2026-12-06 09:15:02,118`, in the JVM's default time zone |
| `%d{yyyy-MM-dd HH:mm:ss.SSSXXX}` | | `2026-12-06 09:15:02.118+02:00` |
| `%d{yyyy-MM-dd HH:mm:ss.SSSZ}` | | `2026-12-06 09:15:02.118+0200` |
| `%thread` | `%t` | Thread name |
| `%level` | `%p` | `INFO` |
| `%-5level` | `%-5p` | Level padded to 5 characters: `INFO ` |
| `%logger` | `%c` | Full logger name |
| `%logger{0}` | `%c{0}` | The last part of the logger name: `OrderService` |
| `%X` | | All MDC entries as `key=value, key=value` |
| `%msg` | `%m`, `%message` | The message with its arguments filled in |
| `%msgc` | | The message without control characters. Tabs and line feeds stay, and a carriage return stays only before a line feed |
| `%n` | | Line feed |

Any other text is copied as written. Any other `%` word makes Inkwell throw `IllegalArgumentException` at startup with the word and the pattern in the message.

Not supported: other date formats, logger name abbreviation to a length (`%logger{36}`), a single MDC key (`%X{user}`), caller data, colours.

## Sizing the ring

Ring memory is `stripes x stripeBytes`, plus 16 KiB of headers at the defaults. On a 10-core machine that is 32 x 1 MiB = 32 MiB.

- **Stripes.** Each thread always writes to one stripe, chosen from its thread id. More stripes means fewer threads share one. The drainer looks at every stripe on every pass, so more is not free.
- **Stripe size.** This is the backlog one stripe holds before its callers must wait. With 100-byte lines, 1 MiB holds about 8,000 lines. A line longer than half a stripe (512 KiB at the default) is cut to that length.
- **Ordering window.** A larger window orders lines from different threads more strictly and delays every line by that much. A smaller one does the opposite. Lines from one thread are always in order, whatever the window.

Measured: at 64 threads, 1 MiB stripes beat 4 MiB stripes (discard sink 8.96M against 2.84M lines/s). At 1 thread, 1, 2 and 4 MiB were inside the noise of each other. 64 stripes against 32 made no measurable difference. The detail is in the [lab notebook](benchmarks/lab-notebook.md).
