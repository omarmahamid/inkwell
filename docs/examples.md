# Examples

Every example on this page is compiled and run against the current build.

## Log to a file, crash-safe

```java
Inkwell.configure(InkwellConfig.builder()
        .ring(RingKind.MAPPED)
        .ringFile(Path.of("inkwell-ring.bin"))
        .sink(Sinks.file(Path.of("application.log")))
        .build());

Logger logger = LoggerFactory.getLogger("orders");
logger.info("order {} placed by {}", 42L, "alice");
```

Keep the ring file on a local disk and give each process its own file.

## Log to standard output in a container

```java
Inkwell.configure(InkwellConfig.builder()
        .ring(RingKind.HEAP)
        .sink(Sinks.stdout())
        .build());
```

The heap ring needs no file. Lines still in the ring when the process is killed are lost.

## Add request context with MDC

```java
Logger logger = LoggerFactory.getLogger("orders");

MDC.put("user", "alice");
MDC.put("request", "r-1001");
logger.info("order {} placed", 42L);
MDC.clear();
```

```
2026-12-06 09:15:02,118 [main] INFO  orders user=alice, request=r-1001 - order 42 placed
```

The MDC text is built once, when you call `MDC.put`, and reused by every later call on that thread. Logging with an MDC costs one extra copy.

## Log an exception

```java
try {
    Files.readString(Path.of("missing.txt"));
} catch (IOException e) {
    logger.error("could not read {}", "missing.txt", e);
}
```

```
2026-12-06 09:15:02,118 [main] ERROR orders  - could not read missing.txt
java.nio.file.NoSuchFileException: missing.txt
	at java.base/sun.nio.fs.UnixException.translateToIOException(UnixException.java:92)
	...
```

The stack trace is written as part of the same record, so lines from other threads never land inside it. This path allocates: it is built for correctness, not speed.

## Change the level and the pattern

```java
Inkwell.configure(InkwellConfig.builder()
        .ring(RingKind.HEAP)
        .sink(Sinks.stdout())
        .level(Level.DEBUG)
        .pattern("%d %-5level [%thread] %logger: %msg%n")
        .build());
```

`Level` is `org.slf4j.event.Level`. A call below the level returns after one integer comparison.

## Levels per logger

```java
Inkwell.configure(InkwellConfig.builder()
        .ring(RingKind.HEAP)
        .sink(Sinks.stdout())
        .level(Level.INFO)
        .level("org.springframework", Level.WARN)
        .level("com.example.orders", Level.DEBUG)
        .build());
```

Or in `inkwell.properties`:

```properties
inkwell.level=INFO
inkwell.level.org.springframework=WARN
inkwell.level.com.example.orders=DEBUG
```

## A custom sink

A sink receives batches of finished lines from the drainer thread. This one counts bytes and forwards them to another sink.

```java
final class CountingSink implements Sink {

    private final Sink target;

    private final AtomicLong bytes = new AtomicLong();

    CountingSink(Sink target) {
        this.target = target;
    }

    @Override
    public void write(byte[] buffer, int length) throws IOException {
        this.bytes.addAndGet(length);
        this.target.write(buffer, length);
    }

    @Override
    public void close() throws IOException {
        this.target.close();
    }

    long bytes() {
        return this.bytes.get();
    }

}
```

```java
var sink = new CountingSink(Sinks.file(Path.of("application.log")));
Inkwell.configure(InkwellConfig.builder()
        .ring(RingKind.HEAP)
        .sink(sink)
        .build());
```

Rules for a sink:

- Only the drainer thread calls it. It needs no locking of its own.
- `buffer` is reused. Copy the bytes if you keep them after `write` returns.
- Time spent in `write` is time the drainer is not draining. A slow sink fills the ring, and then callers wait.
- An `IOException` from `write` stops the drainer. The error is printed once, and lines logged from then on are discarded. Callers do not block.

## Stop cleanly

```java
Inkwell.configure(InkwellConfig.builder()
        .ring(RingKind.HEAP)
        .sink(Sinks.stdout())
        .shutdownHook(true)
        .build());
```

Or stop it yourself, when you need to control the order:

```java
var factory = (InkwellLoggerFactory) LoggerFactory.getILoggerFactory();
factory.stop();
```

`stop()` drains every accepted line, closes the sink and marks the ring file as cleanly shut down. Calling it twice is harmless.

## Find out whether the last run crashed

```java
var factory = (InkwellLoggerFactory) LoggerFactory.getILoggerFactory();
long recovered = factory.recoveredRecords();
if (recovered > 0) {
    LoggerFactory.getLogger("startup").warn("previous run ended uncleanly, {} lines were recovered", recovered);
}
```

`recoveredRecords()` is the number of lines Inkwell found in the ring file at startup and wrote to the sink before accepting new ones.

## Move from logback

| Logback | Inkwell |
|---|---|
| `logback-classic` dependency | `inkwell` dependency, `logback-classic` removed |
| `logback.xml` | `inkwell.properties`, or `Inkwell.configure(...)` |
| `<pattern>` | `.pattern(...)`, with the [supported words](configuration.md#pattern) only |
| `<root level="INFO">` | `inkwell.level=INFO` |
| `<logger name="x" level="DEBUG"/>` | `inkwell.level.x=DEBUG` |
| `FileAppender` | `Sinks.file(path)` |
| `ConsoleAppender` | `Sinks.stdout()` |
| `RollingFileAppender` | Not supported |
| `AsyncAppender` | Not needed. Inkwell is always asynchronous. |

Your application code does not change: it already calls `org.slf4j.Logger`.
