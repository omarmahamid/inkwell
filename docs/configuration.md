# Configuration

There are two ways to configure Inkwell. Code wins: if `Inkwell.configure` was called, the `inkwell.ring`, `inkwell.file` and `inkwell.sink` system properties are ignored.

## In code

```java
Inkwell.configure(InkwellConfig.builder()
        .ring(RingKind.MAPPED)
        .ringFile(Path.of("/var/run/app/inkwell-ring.bin"))
        .stripes(32)
        .stripeBytes(1 << 20)
        .sink(Sinks.file(Path.of("/var/log/app/application.log")))
        .level(Level.INFO)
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
| `level(Level)` | `INFO` | The lowest level that is written. One threshold for all loggers. |
| `pattern(String)` | `%d{ISO8601} [%thread] %-5level %logger %X - %msg%n` | The line layout. See [Pattern](#pattern). |
| `orderingWindowNanos(long)` | `250000` (0.25 ms) | How long the drainer holds a line back so that lines from other threads with an earlier timestamp can be written first. |

`Level` is `org.slf4j.event.Level`.

`build()` throws `IllegalArgumentException` when a stripe count or size is not a power of two, when a mapped ring has no file, or when no sink is set.

## With system properties

| Property | Default | Meaning |
|---|---|---|
| `inkwell.ring` | `heap` | `heap` or `mapped`. |
| `inkwell.file` | none | The ring file. Required for `mapped`. |
| `inkwell.sink` | `stdout` | `stdout`, `discard` or `file:<path>`. |
| `inkwell.stripes` | smallest power of two at or above 2 x cores | Also sets the builder's default. |
| `inkwell.stripeBytes` | `1048576` | Also sets the builder's default. |
| `inkwell.windowNanos` | `250000` | Also sets the builder's default. |

The level and the pattern have no system property. Set them in code.

!!! note "The two defaults for the ring differ"
    The builder defaults to `MAPPED`. The system-property path defaults to `heap`, because a mapped ring needs a file path and there is no sensible default for one.

## Sinks

| Factory | Writes to | Notes |
|---|---|---|
| `Sinks.file(Path)` | A file, opened for append and created if missing | No rotation. No `fsync`: the bytes are handed to the operating system. |
| `Sinks.stdout()` | Standard output, file descriptor 1 | Flushes after every batch. |
| `Sinks.stream(OutputStream)` | Any stream | Flushes after every batch. `close` flushes but does not close the stream. |
| `Sinks.discard()` | Nowhere | For measuring. |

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
| `%thread` | `%t` | Thread name |
| `%level` | `%p` | `INFO` |
| `%-5level` | `%-5p` | Level padded to 5 characters: `INFO ` |
| `%logger` | `%c` | Full logger name |
| `%X` | | All MDC entries as `key=value, key=value` |
| `%msg` | `%m`, `%message` | The message with its arguments filled in |
| `%n` | | Line feed |

Any other text is copied as written. Any other `%` word makes Inkwell throw `IllegalArgumentException` at startup with the word and the pattern in the message.

Not supported: other date formats, logger name abbreviation (`%logger{36}`), a single MDC key (`%X{user}`), caller data, colours.

## Sizing the ring

Ring memory is `stripes x stripeBytes`, plus 16 KiB of headers at the defaults. On a 10-core machine that is 32 x 1 MiB = 32 MiB.

- **Stripes.** Each thread always writes to one stripe, chosen from its thread id. More stripes means fewer threads share one. The drainer looks at every stripe on every pass, so more is not free.
- **Stripe size.** This is the backlog one stripe holds before its callers must wait. With 100-byte lines, 1 MiB holds about 8,000 lines. A single line must fit in one stripe.
- **Ordering window.** A larger window orders lines from different threads more strictly and delays every line by that much. A smaller one does the opposite. Lines from one thread are always in order, whatever the window.

Measured: at 64 threads, 1 MiB stripes beat 4 MiB stripes (discard sink 8.96M against 2.84M lines/s). At 1 thread, 1, 2 and 4 MiB were inside the noise of each other. 64 stripes against 32 made no measurable difference. The detail is in the [lab notebook](benchmarks/lab-notebook.md).
