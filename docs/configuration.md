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
| `format(LineFormat)` | `TEXT` | `JSON` writes one JSON object per line and ignores the pattern. See [JSON lines](#json-lines). |
| `jsonTime(JsonTime)` | `ISO` | `EPOCH_MILLIS` writes the time as a number of milliseconds. |
| `jsonLowerCaseLevels(boolean)` | `false` | `true` writes `info` in place of `INFO`. |
| `jsonOmit(JsonField...)` | none | Leaves built-in fields out of every line. |
| `jsonName(JsonField, String)` | the field's own name | Renames a built-in field. |
| `jsonField(String, String)` | none | Adds a field with a fixed value to every line. |

`Level` is `org.slf4j.event.Level`.

`build()` throws `IllegalArgumentException` when a stripe count or size is not a power of two, when a mapped ring has no file, or when no sink is set.

## With system properties

Every key of the properties file can also be given as a `-D` flag.

| Property | Default | Meaning |
|---|---|---|
| `inkwell.ring` | `heap` | `heap` or `mapped`. |
| `inkwell.file` | none | The ring file. Required for `mapped`. |
| `inkwell.sink` | `stdout` | `stdout`, `discard` or `file:<path>`. |
| `inkwell.sink` (rolling) | | `rolling:<pattern>` writes straight into pattern names. See [Rolling files](#rolling-files). |
| `inkwell.file.pattern` | date and index next to the file | The names of finished files. |
| `inkwell.file.maxBytes` | none | Roll before the file would pass this size. Bytes, or `KB`, `MB`, `GB`. |
| `inkwell.file.roll` | `none` | `hourly`, `daily` or `none`. Only without a pattern. |
| `inkwell.file.cron` | none | Roll at the fire times of a Quartz expression. |
| `inkwell.file.rollOnStart` | `false` | Roll a file that holds bytes when the sink opens. |
| `inkwell.file.compress` | `none` | `gzip`, `zip`, `deflate`, `bzip2`, `xz`, `zstd` or `none`. |
| `inkwell.file.maxFiles` | none | Keep at most this many finished files. |
| `inkwell.file.maxTotalBytes` | none | Keep the finished files plus the current file under this size. |
| `inkwell.file.maxAgeDays` | none | Delete finished files older than this many days. |
| `inkwell.file.cleanOnStart` | `false` | Apply the retention limits when the sink opens. |
| `inkwell.file.shared` | `false` | Several processes write the same files. |
| `inkwell.stripes` | smallest power of two at or above 2 x cores | Also sets the builder's default. |
| `inkwell.stripeBytes` | `1048576` | Also sets the builder's default. |
| `inkwell.windowNanos` | `250000` | Also sets the builder's default. |
| `inkwell.level` | `INFO` | `TRACE`, `DEBUG`, `INFO`, `WARN` or `ERROR`. |
| `inkwell.level.<logger>` | none | A level for one logger and everything below it. |
| `inkwell.pattern` | see [Pattern](#pattern) | The line layout. |
| `inkwell.color` | `auto` | `auto`, `always` or `never`. When the color words of the pattern write colors. See [Colors](#colors). |
| `inkwell.format` | `text` | `text` uses the pattern. `json` writes one JSON object per line and ignores the pattern. See [JSON lines](#json-lines). |
| `inkwell.json.time` | `iso` | `iso` writes `"2026-12-09T10:15:02.118+02:00"`. `epochMillis` writes a number. |
| `inkwell.json.level` | `upper` | `lower` writes `info` in place of `INFO`. |
| `inkwell.json.omit` | none | Built-in fields to leave out, separated by commas: `time`, `level`, `thread`, `logger`, `mdc`. |
| `inkwell.json.name.<field>` | the field's own name | A new name for `time`, `level`, `thread`, `logger`, `message`, `error` or `stack`. |
| `inkwell.json.field.<name>` | none | A field with this name and a fixed value on every line. |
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

A disabled call costs one integer comparison.

### Changing levels while the process runs

The logger factory changes levels at runtime. A change reaches the loggers that already exist, and every logger created afterwards.

```java
var logging = (InkwellLoggerFactory) LoggerFactory.getILoggerFactory();
logging.level("com.example.orders", Level.DEBUG);
logging.off("com.example.noisy");
logging.inherit("com.example.orders");
logging.level("ROOT", Level.WARN);
```

| Method | Effect |
|---|---|
| `level(name, level)` | That name and every name under it without a level of its own log at `level` |
| `off(name)` | That name and every name under it without a level of its own write nothing |
| `inherit(name)` | Removes the level set on that name, so it follows its parent again. The root cannot inherit |
| `level(name)` | The level a logger of that name has now. Empty means off |
| `levels()` | Every level that is set, by name. The root is under `ROOT`, and an empty value means off |
| `loggerNames()` | The names of the loggers created so far |

- **The root is `ROOT`**, the name SLF4J gives it.
- **A level set on a name keeps the levels set below it.** With `com.example.orders` at `WARN`, setting `com.example` to `DEBUG` leaves `com.example.orders` at `WARN`. This is how logback, Log4j2 and Spring Boot behave.
- **A call that has already passed its level check finishes under the old level.** Each thread sees the new level on its next call at the latest.
- **Turning on `DEBUG` for a busy package can fill the ring.** Callers then wait for space, as with any burst.
- **Code that keeps `isDebugEnabled()` in a field of its own does not see a change.**

In Spring Boot, `logging.level.*` and the actuator's `loggers` endpoint use this API through [`inkwell-spring-boot`](spring-boot.md).

## Shutdown

`stop()` drains every accepted line, closes the sink and marks the ring file as clean. There are three ways to get it called:

| Way | When |
|---|---|
| `inkwell.shutdownHook=true` | A plain application |
| `inkwell-spring-boot` on the classpath | Spring Boot. Inkwell stops after the application context has closed. See [Spring Boot](spring-boot.md). |
| Call `stop()` yourself | You control the shutdown order |

A line logged after `stop()` has returned is discarded. The call returns, it never blocks.

!!! note "The two defaults for the ring differ"
    The builder defaults to `MAPPED`. The system-property path defaults to `heap`, because a mapped ring needs a file path and there is no sensible default for one.

## Sinks

| Factory | Writes to | Notes |
|---|---|---|
| `Sinks.file(Path)` | A file, opened for append and created if missing | No rotation. No `fsync`: the bytes are handed to the operating system. |
| `Sinks.rollingFile(Path)` | A file that is rolled by size, period or cron, with finished files renamed, compressed and deleted | Returns a builder. See [Rolling files](#rolling-files). |
| `Sinks.rollingPattern(String)` | Files named by a pattern, with no fixed active file | Returns the same builder. |
| `Sinks.stdout()` | Standard output, file descriptor 1 | Flushes after every batch. |
| `Sinks.stream(OutputStream)` | Any stream | Flushes after every batch. `close` flushes but does not close the stream. |
| `Sinks.all(Sink...)` | Every sink given, in order | For example the console and a file: `Sinks.all(Sinks.stdout(), Sinks.file(path))`. |
| `Sinks.discard()` | Nowhere | For measuring. |

### Rolling files

```properties
inkwell.sink=file:logs/application.log
inkwell.file.pattern=archive/application.%d{yyyy-MM-dd}.%i.log.gz
inkwell.file.maxBytes=100MB
inkwell.file.maxFiles=30
inkwell.file.maxTotalBytes=5GB
inkwell.file.maxAgeDays=14
```

```java
Sinks.rollingFile(Path.of("logs/application.log"))
        .pattern("archive/application.%d{yyyy-MM-dd}.%i.log.gz")
        .maxBytes(100L << 20)
        .maxFiles(30)
        .maxTotalBytes(5L << 30)
        .maxAgeDays(14)
        .build();
```

With a `file:` sink, setting any `inkwell.file.*` key turns rolling on. With none set, the file sink behaves as in 0.1.0.

#### The file name pattern

| In the pattern | Meaning |
|---|---|
| `%d{yyyy-MM-dd}` | The date of the file, as a `java.time` `DateTimeFormatter` pattern. A bare `%d` is `yyyy-MM-dd`. |
| `%d{yyyy-MM-dd, UTC}` | The same in a named time zone. An unknown zone is rejected. |
| `%d{yyyy/MM, aux}` | A second date that only names folders. Exactly one `%d` is not `aux`. |
| `%i` | An index that starts at 1 and counts up within one date. `%03i` pads it with zeros. |
| `/` | A folder. Missing folders are created. |
| An ending of `.gz`, `.zip`, `.deflate`, `.bz2`, `.xz` or `.zst` | Finished files are compressed in that format. |

- **The roll period is the smallest unit in the `%d`**: second, minute, hour, day, week, month or year. `%d{yyyy-MM-dd_HH}` rolls every hour, `%d{yyyy-MM}` every month.
- **Without a pattern** the finished files are named `application.2026-12-07.1.log` next to the active file, and `inkwell.file.roll` (`hourly`, `daily` or `none`) decides whether time rolls the file. `roll` can not be combined with a pattern.
- **A pattern with `%i` and no `%d`** rolls by size only.
- **`%i` is required** with `maxBytes`, `rollOnStart` or `cron`, because a file can then be finished more than once per period.
- **A relative pattern** is resolved against the folder of the active file, or against the working directory when there is no active file.
- **Date letters that can not name a period**, such as the time zone or the am/pm marker, are rejected.

#### When a file is rolled

| Setting | Property | Rolls when |
|---|---|---|
| `maxBytes(long)` | `inkwell.file.maxBytes` | The next batch would pass this size. Bytes, or a number with `KB`, `MB` or `GB` |
| the `%d` in the pattern, or `roll(RollPeriod)` | `inkwell.file.pattern`, `inkwell.file.roll` | The period changed |
| `cron(String)` | `inkwell.file.cron` | A fire time of the expression has passed since the file was opened |
| `rollOnStart(true)` | `inkwell.file.rollOnStart` | The sink opens and the active file holds bytes |

- **A line is never split across two files.** One batch larger than `maxBytes` is written whole into an empty file. An empty file is never rolled.
- **Time is checked when a batch is written**, as in Logback. A process that logs nothing does not roll, and a line stamped just before midnight can land in the next day's file.
- **Cron** uses the Quartz field order `second minute hour day-of-month month day-of-week [year]`, with `*`, `?`, lists, ranges, steps and the names `JAN`-`DEC` and `SUN`-`SAT`. `L`, `W` and `#` are rejected. With cron set, the `%d` no longer rolls the file and shows the time the file was opened. Cron needs an active file.

#### Compression

- **Formats:** `.gz`, `.zip` and `.deflate` need nothing extra. `.bz2`, `.xz` and `.zst` need Apache commons-compress on the classpath, with `org.tukaani:xz` for xz and `com.github.luben:zstd-jni` for zstd. A missing library is rejected at start with a message that names it.
- **`compress(Compression)` or `inkwell.file.compress`** (`gzip`, `zip`, `deflate`, `bzip2`, `xz`, `zstd`, `none`) adds the ending to a pattern that has none.
- **It runs on its own low-priority thread**, so a roll never waits for it. `stop()` waits for the queue to finish.
- **A crash loses nothing.** The file is compressed into a `.tmp`, renamed, and only then is the plain file deleted. The next start removes a leftover `.tmp` and compresses the plain file again.

#### Retention

| Setting | Property | Meaning |
|---|---|---|
| `maxFiles(int)` | `inkwell.file.maxFiles` | Keep at most this many finished files |
| `maxTotalBytes(long)` | `inkwell.file.maxTotalBytes` | Finished files plus the current file stay under this size |
| `maxAgeDays(int)` | `inkwell.file.maxAgeDays` | Delete finished files last modified more than this many days ago |
| `cleanOnStart(true)` | `inkwell.file.cleanOnStart` | Also apply the limits when the sink opens |

- **Retention runs after each roll** and deletes the oldest finished files, by last-modified time, until every limit holds.
- **Only files that match the pattern are deleted**, in every folder the pattern can produce. A folder the pattern created is removed when it becomes empty.
- **A limit needs something that rolls**: `maxBytes`, a period, cron or `rollOnStart`.

#### Without an active file

```properties
inkwell.sink=rolling:logs/application.%d{yyyy-MM-dd}.log
```

`Sinks.rollingPattern(String)` and the `rolling:` sink write straight into the pattern's name for the current period. Nothing is renamed: at a period change the sink closes the file and opens the next. With `maxBytes` the pattern needs `%i`, and a restart continues in the highest index of the current period. Cron and `rollOnStart` are not available in this mode.

#### Several processes on one file

```properties
inkwell.sink=rolling:logs/application.%d{yyyy-MM-dd}.log
inkwell.file.shared=true
```

`shared(true)` lets several processes write the same files, as Logback's prudent mode does. Each batch is written under a file lock. It needs a pattern sink with a `%d`, and can not be combined with `maxBytes`, compression, cron or `rollOnStart`. Each process still needs its own ring file. Without `shared`, the sink locks its file and refuses to start when another process holds it.

#### Failures

- **A failed rename does not stop the output.** The sink keeps writing to the active file, reports the failure once on standard error, and tries again before each later batch. A finished file is never overwritten: an existing target counts as a failed rename.
- **The pattern's folder must be on the same volume as the active file.** The rename is atomic and there is no copy fallback.
- **A failed compression** is reported once and the file stays uncompressed.
- **Not built:** a second write attempt after a full disk. A full disk still stops the output.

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

Not supported: other date formats, logger name abbreviation to a length (`%logger{36}`), a single MDC key (`%X{user}`), caller data.

### Colors

A color word wraps part of the pattern, the way it does in logback:

```properties
inkwell.pattern=%d %highlight(%-5level) [%thread] %cyan(%logger) - %msg%n
```

| Word | Color |
|---|---|
| `%black()`, `%red()`, `%green()`, `%yellow()`, `%blue()`, `%magenta()`, `%cyan()`, `%white()` | That color |
| `%gray()`, `%boldRed()`, `%boldGreen()`, `%boldYellow()`, `%boldBlue()`, `%boldMagenta()`, `%boldCyan()`, `%boldWhite()` | Bold, as in logback |
| `%faint()` | Faint. Not in logback |
| `%highlight()` | By level, as in logback: `ERROR` bold red, `WARN` red, `INFO` blue, `DEBUG` and `TRACE` the terminal's default |
| `%clr()` | By level, as in Spring Boot: `ERROR` red, `WARN` yellow, every other level green |
| `%clr(){name}` | A color by Spring Boot's name: `red`, `bright_red`, `faint`, `bold` and the others of Spring Boot's list |

The Spring Boot look:

```properties
inkwell.pattern=%faint(%d{yyyy-MM-dd HH:mm:ss.SSSXXX}) %clr(%-5level) %faint(--- [%thread]) %cyan(%logger) %faint(:) %msg%n
```

When the colors are written:

| `inkwell.color` | Colors |
|---|---|
| `auto` (the default) | Only when the sink is stdout, Java sees a terminal on stdin and stdout, and the `NO_COLOR` environment variable is not set to a non-empty value |
| `always` | Always, also into files and pipes |
| `never` | Never |

So with `auto` a pod, a file, a pipe and a CI log get plain lines. An IDE's run window is usually not a terminal: set `-Dinkwell.color=always` in the run configuration. In code: `InkwellConfig.builder().color(ColorMode.ALWAYS)`.

The colors cost nothing per call: they are written into the parts of the line Inkwell renders once per thread, logger and level. With colors off, the color words are dropped when the pattern compiles, and the lines are the same bytes as the pattern without them.

A color word inside another one returns to the outer color when it ends. Parentheses inside a color word must be balanced. With `inkwell.format=json` the pattern, and so the colors, are not used.

## JSON lines

Set `inkwell.format=json` and every line is one JSON object. The pattern is not used.

```properties
inkwell.format=json
```

```java
logger.info("order {} placed by {}", 42L, "alice");
```

```
{"time":"2026-12-09T10:15:02.118+02:00","level":"INFO","thread":"main","logger":"com.example.Orders","message":"order 42 placed by alice"}
```

### Fields of your own

Three ways to put fields on a line. They can be mixed.

| Way | Example | Allocates per call |
|---|---|---|
| Inkwell's typed methods | `Events.info(logger).i64("order", 42).str("user", "alice").log("order placed")` | nothing |
| SLF4J's fluent API | `logger.atInfo().addKeyValue("order", 42).addKeyValue("user", "alice").log("order placed")` | the boxed number |
| The MDC | `MDC.put("request", id)` | nothing per line; the MDC is rendered once after each change |

```
{"time":"2026-12-09T10:15:02.118+02:00","level":"INFO","thread":"main","logger":"com.example.Orders","request":"r-17","order":42,"user":"alice","message":"order placed"}
```

| Typed method | Writes |
|---|---|
| `str(String key, String value)` | a JSON string, or `null` |
| `i64(String key, long value)` | digits |
| `f64(String key, double value)` | a number. `NaN` and the infinities are written as strings |
| `bool(String key, boolean value)` | `true` or `false` |
| `raw(String key, byte[] json)` | the bytes as given. They are not checked, so they must be valid JSON |
| `cause(Throwable cause)` | the `error` and `stack` fields |

`Events` has `trace`, `debug`, `info`, `warn`, `error` and `at(logger, level)`. An event ends with one of the `log` methods, which also take a message with `{}` arguments.

- **A level that is off** returns an event whose methods do nothing.
- **Finish an event on the thread that started it**, and do not keep it after `log`. The object is reused by the next event of that thread.
- **With `inkwell.format=text`** both ways go through SLF4J's own event builder. It writes the fields as `key=value` in front of the message: `order=42 user=alice order placed`.
- **With another SLF4J backend** `Events` falls back to that backend's fluent API.

### The order of the fields

| Position | Field | Default name | Rename | Leave out |
|---|---|---|---|---|
| 1 | time | `time` | yes | yes |
| 2 | level | `level` | yes | yes |
| 3 | thread name | `thread` | yes | yes |
| 4 | logger name | `logger` | yes | yes |
| 5 | constant fields | as configured | | |
| 6 | MDC entries | the MDC keys | no | yes, all of them, as `mdc` |
| 7 | fields of the call | as given | | |
| 8 | exception | `error` and `stack` | yes | no. Only written when the call has a cause |
| 9 | message | `message` | yes | no. Only written when the call has a message |

### Settings

```properties
inkwell.format=json
inkwell.json.time=epochMillis
inkwell.json.level=lower
inkwell.json.omit=thread,logger
inkwell.json.name.time=@timestamp
inkwell.json.name.level=severity
inkwell.json.name.message=msg
inkwell.json.field.env=prod
inkwell.json.field.service=orders
```

```java
Inkwell.configure(InkwellConfig.builder()
        .ring(RingKind.HEAP)
        .sink(Sinks.stdout())
        .format(LineFormat.JSON)
        .jsonTime(JsonTime.EPOCH_MILLIS)
        .jsonLowerCaseLevels(true)
        .jsonOmit(JsonField.THREAD, JsonField.LOGGER)
        .jsonName(JsonField.TIME, "@timestamp")
        .jsonName(JsonField.LEVEL, "severity")
        .jsonName(JsonField.MESSAGE, "msg")
        .jsonField("env", "prod")
        .jsonField("service", "orders")
        .build());
```

```
{"@timestamp":1796790453992,"severity":"info","env":"prod","service":"orders","order":42,"msg":"order placed"}
```

| Property | Builder method | Values |
|---|---|---|
| `inkwell.format` | `format(LineFormat)` | `text` (default), `json` |
| `inkwell.json.time` | `jsonTime(JsonTime)` | `iso` (default): `"2026-12-09T10:15:02.118+02:00"`, in the JVM's time zone. `epochMillis`: `1796790453992` |
| `inkwell.json.level` | `jsonLowerCaseLevels(boolean)` | `upper` (default): `INFO`. `lower`: `info` |
| `inkwell.json.omit` | `jsonOmit(JsonField...)` | any of `time`, `level`, `thread`, `logger`, `mdc` |
| `inkwell.json.name.<field>` | `jsonName(JsonField, String)` | `<field>` is one of `time`, `level`, `thread`, `logger`, `message`, `error`, `stack` |
| `inkwell.json.field.<name>` | `jsonField(String, String)` | any name and value. Written in the order given in code, and in name order from a properties file |

All of these are applied once, at startup. A log call costs the same with any of them: 50.5 ns of the calling thread's CPU per line with the defaults, 50.2 ns with thread and logger left out (**measured**, [results](design/structured-output.md#17-what-was-built-and-measured)).

These are rejected at startup with `IllegalArgumentException` and a message that names the value:

- an unknown format, time, level case or field,
- leaving out `message`, `error` or `stack`,
- two fields with the same name, built-in or constant,
- an empty name,
- a name for `mdc`, which has no name of its own.

### Values

| Value | Written as |
|---|---|
| `long`, `int`, `short`, `byte` | digits |
| `double` or `float` that is a whole number below 2^53 | `3.0`, with no allocation |
| any other `double` or `float` | the digits of `Double.toString`, which allocates |
| `NaN`, `Infinity`, `-Infinity` | the strings `"NaN"`, `"Infinity"`, `"-Infinity"` |
| `Boolean` | `true` or `false` |
| `null` | `null` |
| any other object, through `addKeyValue` | its `toString()`, as a string |

- **Strings** are escaped as JSON requires. Characters above 127 are written as UTF-8. A lone surrogate in a typed value is written as `\uXXXX`. In a message argument it becomes `?`, as in text lines.
- **A line larger than half a stripe** is replaced by one that keeps the built-in fields and says `"truncated":true` with the size in bytes.
- **Markers** are ignored.

## Sizing the ring

Ring memory is `stripes x stripeBytes`, plus 16 KiB of headers at the defaults. On a 10-core machine that is 32 x 1 MiB = 32 MiB.

- **Stripes.** Each thread always writes to one stripe, chosen from its thread id. More stripes means fewer threads share one. The drainer looks at every stripe on every pass, so more is not free.
- **Stripe size.** This is the backlog one stripe holds before its callers must wait. With 100-byte lines, 1 MiB holds about 8,000 lines. A line longer than half a stripe (512 KiB at the default) is cut to that length.
- **Ordering window.** A larger window orders lines from different threads more strictly and delays every line by that much. A smaller one does the opposite. Lines from one thread are always in order, whatever the window.

Measured: at 64 threads, 1 MiB stripes beat 4 MiB stripes (discard sink 8.96M against 2.84M lines/s). At 1 thread, 1, 2 and 4 MiB were inside the noise of each other. 64 stripes against 32 made no measurable difference. The detail is in the [lab notebook](benchmarks/lab-notebook.md).
