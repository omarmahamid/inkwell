# Inkwell

**An SLF4J 2 logging backend built for raw speed: many lines per second, little time inside each call, almost no allocation.**

Your code keeps calling `org.slf4j.Logger`. Inkwell replaces what happens behind it.

```java
logger.info("order {} placed by {}", 42L, "alice");
```

| Measured on one laptop | Inkwell | Log4j2 2.24.3 async | Logback 1.6.5 async |
|---|---|---|---|
| Lines per second, 4 threads, file | **12.80M** | 4.79M | 3.57M |
| Typical time inside one call, 1 thread | **84 ns** | 833 ns | 833 ns |
| Bytes allocated per call | **24** | 80 | 376 |

> **Status: prototype.** Measured on one 10-core macOS laptop. Not run on Linux. It loses to Log4j2 on worst-case delay (p99.9) at 1 to 16 threads. It lacks file rotation, JSON output and more. See [Limits](docs/limits.md).

## How it works

```mermaid
flowchart LR
    subgraph callers["Your threads"]
        A["thread A<br/>formats its line"]
        B["thread B<br/>formats its line"]
        C["thread C<br/>formats its line"]
    end
    subgraph ring["Ring: shared memory, optionally a mapped file"]
        S0["stripe 0"]
        S1["stripe 1"]
        S2["stripe ..."]
        S3["stripe 31"]
    end
    A -- "compare-and-set" --> S0
    B -- "compare-and-set" --> S1
    C -- "compare-and-set" --> S3
    S0 --> D
    S1 --> D
    S2 --> D
    S3 --> D
    D["drainer thread<br/>merges by timestamp,<br/>batches"] --> K["sink<br/>file, stdout, yours"]
```

1. **The calling thread formats the whole line** into a buffer only it uses. Line parts that do not change are cached per thread, message templates are compiled once, numbers are written as digits.
2. **It reserves space with one compare-and-set.** The ring is cut into independent stripes, and a thread always uses the same one. No lock is taken.
3. **It copies the line in and marks it ready.** The call returns.
4. **One background thread drains.** It takes the oldest ready line across all stripes, batches the bytes and writes them to the sink.
5. **Nothing is dropped.** A caller whose stripe is full waits for the drainer.
6. **A killed process loses nothing it accepted.** With a memory-mapped ring, lines still in the ring are written out at the next start.

The state of a record is one 4-byte field:

```mermaid
stateDiagram-v2
    direction LR
    [*] --> Free: bytes are zero
    Free --> Claimed: caller wins the compare-and-set
    Claimed --> Committed: caller copied the line
    Committed --> Free: drainer wrote it and zeroed it
```

The claim is the only point where calling threads meet:

```java
if (LONG.compareAndSet(this.segment, tailAt, tail, tail + pad + size)) {
    ...
    var record = base + offset;
    INT.set(this.segment, record, -size);
    return record;
}
```

## Compared with logback and Log4j2

| | Logback sync | Logback `AsyncAppender` | Log4j2 async loggers | Inkwell |
|---|---|---|---|---|
| Between caller and file | One lock | One queue with one lock | One lock-free ring | 32 lock-free stripes |
| Who formats the line | Caller | Background thread | Background thread | Caller |
| What is handed over | Nothing | Event object | Event object | Finished text bytes |
| Survives `kill -9` | Written lines | Loses the queue | Loses the ring | Mapped ring is recovered |

## Measured

![Lines written per second](docs/assets/throughput.svg)

![Time inside one logging call](docs/assets/call-time.svg)

Lines per second, median of 3 rounds (range). The same call, the same pattern and byte-identical output for every backend. Every run is checked: all lines present, each thread's lines in order.

| Sink | Threads | Inkwell, mapped ring | Log4j2 async | Logback async | Logback sync |
|---|---|---|---|---|---|
| discard | 1 | **16.83M** (16.33 to 18.43) | 5.02M | 4.51M | 3.26M |
| discard | 4 | **16.91M** (14.59 to 17.83) | 4.95M | 5.19M | 2.43M |
| discard | 64 | **11.68M** (9.43 to 14.26) | 5.40M | 4.89M | 2.29M |
| file | 1 | **13.74M** (13.25 to 14.31) | 4.53M | 3.76M | 0.30M |
| file | 4 | **12.80M** (12.64 to 13.77) | 4.79M | 3.57M | 0.19M |
| file | 64 | **15.65M** (13.79 to 16.68) | 5.02M | 3.68M | 0.19M |

JDK 25, a 10-core Apple laptop with other applications running. Logback async is set to never drop. Log4j2 runs all loggers asynchronous at its defaults. The 24 bytes per call are the `Long` that SLF4J's `Object` parameter forces the benchmark to box, and Inkwell adds nothing to it.

**Where Inkwell loses.** Timed from each call's scheduled start, its p99.9 is 2.3 to 4.0 ms at 1 to 16 threads, against 0.016 to 0.57 ms for Log4j2. A control run with logging switched off shows the same gap, so the cause is outside the log call. It has not been found.

All tables, the method and every change that was tried are in the [benchmark docs](docs/benchmarks/index.md).

### Inside a Spring Boot service

The same small service built with Inkwell and with logback, under HTTP load from 32 connections. Requests per second, median of 3 rounds.

![A Spring Boot service under HTTP load](docs/assets/service.svg)

| Log lines per request | Inkwell | Logback async | Logback sync, the Spring Boot default |
|---|---|---|---|
| 0, the control | 58,505 | 72,256 | 58,422 |
| 10 | **56,758** | 28,668 | 17,947 |
| 50 | **49,906** | 6,363 | 4,044 |

The control row shows the noise of this test, about 25%. All 27 runs wrote exactly the expected number of lines. Setup, p99 values and what this test does not show are in the [Spring Boot docs](docs/spring-boot.md).

## Quick start

Requires Java 25. Inkwell must be the only SLF4J provider on the classpath.

```
git clone https://github.com/omarmahamid/inkwell.git
cd inkwell
mvn install
```

```xml
<dependency>
    <groupId>io.github.omarmahamid</groupId>
    <artifactId>inkwell</artifactId>
    <version>0.1.0-SNAPSHOT</version>
</dependency>
```

Configure it with a file, `src/main/resources/inkwell.properties`:

```properties
inkwell.ring=mapped
inkwell.file=inkwell-ring.bin
inkwell.sink=file:application.log
inkwell.level=INFO
inkwell.level.org.springframework=WARN
inkwell.level.com.example.orders=DEBUG
inkwell.shutdownHook=true
```

Or in code, before the first logger is created:

```java
import inkwell.Inkwell;
import inkwell.InkwellConfig;
import inkwell.InkwellLoggerFactory;
import inkwell.RingKind;
import inkwell.Sinks;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

public final class Application {

    public static void main(String[] args) {
        Inkwell.configure(InkwellConfig.builder()
                .ring(RingKind.MAPPED)
                .ringFile(Path.of("inkwell-ring.bin"))
                .sink(Sinks.file(Path.of("application.log")))
                .build());

        Logger logger = LoggerFactory.getLogger(Application.class);
        MDC.put("user", "alice");
        logger.info("order {} placed by {}", 42L, "alice");

        ((InkwellLoggerFactory) LoggerFactory.getILoggerFactory()).stop();
    }

}
```

```
2026-12-06 09:15:02,118 [main] INFO  Application user=alice - order 42 placed by alice
```

Every key of the file also works as a `-D` flag:

```
java -Dinkwell.ring=mapped -Dinkwell.file=inkwell-ring.bin -Dinkwell.sink=file:application.log -jar application.jar
```

| Property | Default | Meaning |
|---|---|---|
| `inkwell.ring` | `heap` | `heap` or `mapped` |
| `inkwell.file` | none | Ring file, required for `mapped` |
| `inkwell.sink` | `stdout` | `stdout`, `discard` or `file:<path>` |
| `inkwell.stripes` | smallest power of two at or above 2 x cores | Number of stripes |
| `inkwell.stripeBytes` | `1048576` | Bytes per stripe |
| `inkwell.windowNanos` | `250000` | How long a line is held back so earlier lines from other threads can be written first |
| `inkwell.level` | `INFO` | Root level |
| `inkwell.level.<logger>` | none | Level for one logger and everything below it |
| `inkwell.pattern` | `%d{ISO8601} [%thread] %-5level %logger %X - %msg%n` | Line layout |
| `inkwell.shutdownHook` | `false` | `true` stops Inkwell when the JVM shuts down |

Inkwell must be stopped before the JVM exits, by the shutdown hook or by calling `stop()`.

### Spring Boot

Exclude `spring-boot-starter-logging`, add Inkwell and `jul-to-slf4j`, add `inkwell.properties`, and put three lines in `main`:

```java
System.setProperty("org.springframework.boot.logging.LoggingSystem", "none");
SLF4JBridgeHandler.removeHandlersForRootLogger();
SLF4JBridgeHandler.install();
var logging = (InkwellLoggerFactory) LoggerFactory.getILoggerFactory();
SpringApplication.getShutdownHandlers().add(logging::stop);
SpringApplication.run(Application.class, args);
```

A complete service is in [`examples/spring-boot`](examples/spring-boot), and every step is explained in the [Spring Boot docs](docs/spring-boot.md).

## Documentation

The full documentation is a MkDocs site in [`docs/`](docs/index.md).

```
pip install -r docs/requirements.txt
mkdocs serve
```

| Page | What is in it |
|---|---|
| [Getting started](docs/getting-started.md) | Dependency, first configuration, shutdown |
| [Configuration](docs/configuration.md) | Every setting, sinks, pattern words, sizing |
| [Examples](docs/examples.md) | MDC, exceptions, a custom sink, moving from logback |
| [Spring Boot](docs/spring-boot.md) | A complete service, its log output, and a load test against logback |
| [The life of one log call](docs/how-it-works/index.md) | The whole path with a sequence diagram |
| [The ring and its stripes](docs/how-it-works/ring.md) | Memory layout, the claim, back-pressure |
| [Formatting on the calling thread](docs/how-it-works/formatting.md) | Why a call takes 84 ns |
| [The drainer](docs/how-it-works/drainer.md) | The timestamp merge and the ordering window |
| [Crash recovery](docs/how-it-works/crash-recovery.md) | What survives a kill, and how it was tested |
| [Compared with logback and Log4j2](docs/how-it-works/compared.md) | With their source code |
| [Benchmark results](docs/benchmarks/index.md) and [method](docs/benchmarks/method.md) | Every table, including the losses |
| [Limits and open work](docs/limits.md) | Open bugs, missing features, what is not verified |

The site also has a live simulation of the three designs running side by side (`docs/assets/simulation.html`).

## Build and benchmark

```
mvn verify
```

```
bench/fetch-libs.sh
bench/build.sh
bench/check-text.sh
bench/suite.sh 3 throughput bench/results/my-run.txt "1 4 64" "discard file" "logback:async-blocking-buffered log4j2:async inkwell:mapped" -Dbench.warm=400000 -Dbench.lines=2000000
python3 bench/summarize.py bench/results/my-run.txt
```

## License

Apache License 2.0.
