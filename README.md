<div align="center">

# Inkwell

### Ultra-fast logging for Java

**Up to 3.4x the throughput of Log4j2 async. Up to 4.3x Logback async. 84 nanoseconds per call. No allocation of its own on the fast path.**

A drop-in SLF4J 2 backend for code that logs through SLF4J. Code that calls Logback's or Log4j2's own classes needs changes.

[![Java 25](https://img.shields.io/badge/Java-25-blue)](https://openjdk.org/projects/jdk/25/)
[![SLF4J 2](https://img.shields.io/badge/SLF4J-2.x-brightgreen)](https://www.slf4j.org/)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue)](LICENSE)
[![Maven Central](https://img.shields.io/maven-central/v/io.github.omarmahamid/inkwell)](https://central.sonatype.com/artifact/io.github.omarmahamid/inkwell)
[![Status](https://img.shields.io/badge/status-prototype-orange)](docs/limits.md)

[Documentation site](https://omarmahamid.github.io/inkwell/) · [Quick start](#quick-start) · [Spring Boot](#spring-boot) · [How it works](#how-it-works) · [Benchmarks](#benchmarks)

</div>

---

```java
logger.info("order {} placed by {}", 42L, "alice");
```

| Measured on one laptop | Inkwell | Log4j2 2.24.3 async | Logback 1.6.5 async |
|---|---|---|---|
| Lines per second, 4 threads, to a file | **12,800,000** | 4,790,000 | 3,570,000 |
| Time inside one call, typical | **84 ns** | 833 ns | 833 ns |
| Time inside one call, slowest 1% | **250 ns** | 3,000 ns | 3,166 ns |
| Bytes allocated per call | **24** | 80 | 376 |
| Spring Boot service, 50 log lines per request | **49,906 req/s** | not measured | 6,363 req/s |

![Lines written per second](docs/assets/throughput.svg)

## Why it is fast

| | What Inkwell does | What it avoids |
|---|---|---|
| **No lock** | A thread reserves its bytes with one compare-and-set | Every thread queueing for one lock |
| **No shared counter** | The buffer is cut into 32 stripes, and a thread always uses the same one | All threads competing for one position |
| **Parallel formatting** | Each calling thread formats its own line | One background thread formatting everything |
| **Nothing rebuilt** | Line parts that do not change are cached per thread, message templates are compiled once | Re-rendering the thread name, level and logger on every call |
| **No objects** | Finished text bytes go into the buffer | An event object per line |
| **No lost lines** | A full buffer makes the caller wait, and a memory-mapped buffer survives `kill -9` | Dropping lines under load or on a crash |

## Quick start

Requires Java 25. Inkwell must be the only SLF4J backend on the classpath.

**1. Add it** from Maven Central

```xml
<dependency>
    <groupId>io.github.omarmahamid</groupId>
    <artifactId>inkwell</artifactId>
    <version>0.2.0</version>
</dependency>
```

```kotlin
implementation("io.github.omarmahamid:inkwell:0.2.0")
```

**2. Configure it** in `src/main/resources/inkwell.properties`

```properties
inkwell.ring=mapped
inkwell.file=inkwell-ring.bin
inkwell.sink=file:application.log
inkwell.level=INFO
inkwell.level.com.example.orders=DEBUG
inkwell.shutdownHook=true
```

**3. Log as you always did**

```java
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

public final class Application {

    private static final Logger logger = LoggerFactory.getLogger(Application.class);

    public static void main(String[] args) {
        MDC.put("user", "alice");
        logger.info("order {} placed by {}", 42L, "alice");
    }

}
```

```
2026-12-06 09:15:02,118 [main] INFO  Application user=alice - order 42 placed by alice
```

<details>
<summary><b>Configure in code instead</b></summary>

```java
Inkwell.configure(InkwellConfig.builder()
        .ring(RingKind.MAPPED)
        .ringFile(Path.of("inkwell-ring.bin"))
        .sink(Sinks.file(Path.of("application.log")))
        .level(Level.INFO)
        .level("com.example.orders", Level.DEBUG)
        .shutdownHook(true)
        .build());
```

Call it before the first logger is created.

</details>

<details>
<summary><b>All settings</b></summary>

Every key works in `inkwell.properties` and as a `-D` flag.

| Property | Default | Meaning |
|---|---|---|
| `inkwell.ring` | `heap` | `heap` or `mapped`. Mapped survives a killed process. |
| `inkwell.file` | none | Ring file, required for `mapped` |
| `inkwell.sink` | `stdout` | `stdout`, `discard` or `file:<path>` |
| `inkwell.level` | `INFO` | Root level |
| `inkwell.level.<logger>` | none | Level for one logger and everything below it |
| `inkwell.pattern` | `%d{ISO8601} [%thread] %-5level %logger %X - %msg%n` | Line layout |
| `inkwell.shutdownHook` | `false` | `true` stops Inkwell when the JVM shuts down |
| `inkwell.stripes` | smallest power of two at or above 2 x cores | Number of stripes |
| `inkwell.stripeBytes` | `1048576` | Bytes per stripe |
| `inkwell.windowNanos` | `250000` | How long a line is held back so earlier lines from other threads are written first |
| `inkwell.format` | `text` | `json` writes one JSON object per line |
| `inkwell.json.time` | `iso` | `epochMillis` writes the time as a number |
| `inkwell.json.level` | `upper` | `lower` writes `info` in place of `INFO` |
| `inkwell.json.omit` | none | Built-in fields to leave out: `time`, `level`, `thread`, `logger`, `mdc` |
| `inkwell.json.name.<field>` | the field's own name | Renames `time`, `level`, `thread`, `logger`, `message`, `error` or `stack` |
| `inkwell.json.field.<name>` | none | A field with a fixed value on every line |

Full reference: [Configuration](docs/configuration.md).

</details>

<details>
<summary><b>JSON lines and typed fields</b></summary>

```properties
inkwell.format=json
inkwell.json.time=epochMillis
inkwell.json.field.service=orders
```

```java
Events.info(logger).i64("order", 42).str("user", "alice").log("order placed");
logger.atInfo().addKeyValue("order", 42).log("order placed");
```

```
{"time":1796790453992,"level":"INFO","thread":"main","logger":"com.example.Orders","service":"orders","order":42,"user":"alice","message":"order placed"}
```

`Events` writes typed fields with no allocation. SLF4J's `atInfo().addKeyValue(...)` works without importing Inkwell. Field names, left-out fields and the level case are configurable: [JSON lines](docs/configuration.md#json-lines).

</details>

## Spring Boot

Exclude `spring-boot-starter-logging` and add `inkwell-spring-boot`. There is no code to write:

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-web</artifactId>
    <exclusions>
        <exclusion>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-logging</artifactId>
        </exclusion>
    </exclusions>
</dependency>
<dependency>
    <groupId>io.github.omarmahamid</groupId>
    <artifactId>inkwell-spring-boot</artifactId>
    <version>0.3.0</version>
</dependency>
```

`logging.level.*`, the actuator's `loggers` endpoint, Tomcat's lines and the shutdown order then work as with logback. `inkwell-spring-boot` is built on `main` and ships with 0.3.0; the setup for 0.2.0 is in the [Spring Boot docs](docs/spring-boot.md#the-setup-for-020).

Your controllers and services keep their loggers untouched.

**A complete service.** Spring Boot 4.1.1 with `spring-boot-starter-web`, plus `spring-boot-starter-actuator` (also without `spring-boot-starter-logging`) for changing levels at runtime.

`src/main/resources/application.properties`:

```properties
logging.level.org.springframework=WARN
logging.level.example=DEBUG
management.endpoints.web.exposure.include=loggers
```

`src/main/resources/inkwell.properties`:

```properties
inkwell.ring=mapped
inkwell.file=inkwell-ring.bin
inkwell.sink=stdout
```

`Application.java`, with nothing for logging:

```java
@SpringBootApplication
public class Application {

    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

}
```

`OrderController.java`:

```java
@RestController
class OrderController {

    private static final Logger logger = LoggerFactory.getLogger(OrderController.class);

    @GetMapping("/orders/{id}")
    Order order(@PathVariable long id) {
        MDC.put("order", Long.toString(id));
        try {
            logger.info("order {} requested", id);
            var order = new Order(id, "alice", 3);
            logger.debug("order {} has {} items", id, order.items());
            return order;
        } finally {
            MDC.remove("order");
        }
    }

    @PreDestroy
    void stopping() {
        logger.info("order service stopping");
    }

    record Order(long id, String customer, int items) {
    }

}
```

Run it, call it, then turn `example` down to `INFO` while it runs:

```
mvn package
java -jar target/<your-service>.jar
curl localhost:8080/orders/42
curl -X POST localhost:8080/actuator/loggers/example -H 'Content-Type: application/json' -d '{"configuredLevel":"INFO"}'
```

Until 0.3.0 is on Maven Central, run `mvn install -DskipTests` in this repository first. The log this service writes is in the [Spring Boot docs](docs/spring-boot.md#what-the-log-looks-like).

**The same service, built with Inkwell and with logback, under HTTP load:**

![A Spring Boot service under HTTP load](docs/assets/service.svg)

| Log lines per request | Inkwell | Logback async | Logback sync, the Spring Boot default |
|---|---|---|---|
| 0, the control | 58,505 req/s | 72,256 | 58,422 |
| 10 | **56,758** | 28,668 | 17,947 |
| 50 | **49,906** | 6,363 | 4,044 |

Higher is better. The control row logs nothing, so it shows the noise of the test: about 25%. All 27 runs wrote exactly the expected number of lines.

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

1. **The calling thread formats the whole line** into a buffer only it uses.
2. **It reserves space with one compare-and-set** on its own stripe. No lock is taken.
3. **It copies the line in and marks it ready.** The call returns.
4. **One background thread drains.** It takes the oldest ready line across all stripes, batches the bytes and writes them to the sink.
5. **Nothing is dropped.** A caller whose stripe is full waits for the drainer.
6. **A killed process loses nothing it accepted.** With a memory-mapped ring, lines still in the ring are written out at the next start.

The whole protocol between callers and the drainer is one 4-byte field per record:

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

### Against the others

| | Logback sync | Logback `AsyncAppender` | Log4j2 async loggers | Inkwell |
|---|---|---|---|---|
| Between caller and file | One lock | One queue with one lock | One lock-free ring | 32 lock-free stripes |
| Who formats the line | Caller | Background thread | Background thread | Caller |
| What is handed over | Nothing | Event object | Event object | Finished text bytes |
| Survives `kill -9` | Written lines | Loses the queue | Loses the ring | Mapped ring is recovered |

The docs walk through each part with the real code: [the ring](docs/how-it-works/ring.md), [formatting](docs/how-it-works/formatting.md), [the drainer](docs/how-it-works/drainer.md), [crash recovery](docs/how-it-works/crash-recovery.md), and [logback's and Log4j2's designs](docs/how-it-works/compared.md).

## Benchmarks

Every backend is called through `org.slf4j.Logger` with the same call, the same pattern and byte-identical output. A run counts only if every line arrived and each thread's lines are in order.

**Lines per second**, median of 3 rounds (range):

| Sink | Threads | Inkwell | Log4j2 async | Logback async | Logback sync |
|---|---|---|---|---|---|
| discard | 1 | **16.83M** (16.33 to 18.43) | 5.02M | 4.51M | 3.26M |
| discard | 4 | **16.91M** (14.59 to 17.83) | 4.95M | 5.19M | 2.43M |
| discard | 64 | **11.68M** (9.43 to 14.26) | 5.40M | 4.89M | 2.29M |
| file | 1 | **13.74M** (13.25 to 14.31) | 4.53M | 3.76M | 0.30M |
| file | 4 | **12.80M** (12.64 to 13.77) | 4.79M | 3.57M | 0.19M |
| file | 64 | **15.65M** (13.79 to 16.68) | 5.02M | 3.68M | 0.19M |

**Time inside one call:**

![Time inside one logging call](docs/assets/call-time.svg)

**Crash recovery:** 20 of 20 kill tests passed. In each, a JVM logging from 8 threads was killed with `SIGKILL`, and the next start wrote out every line whose call had returned.

JDK 25, a 10-core Apple laptop with other applications running. Logback async is set to never drop. Log4j2 runs all loggers asynchronous at its defaults. The 24 bytes per call are the `Long` that SLF4J's `Object` parameter forces the caller to box, and Inkwell adds nothing to it.

All tables, the method and every change that was tried: [benchmark docs](docs/benchmarks/index.md).

## What is not proven

- **"Fastest" is not claimed.** Inkwell was measured against logback and against Log4j2 at default settings. It was not measured against a tuned Log4j2 or against Chronicle Logger.
- **Worst-case delay.** Timed from each call's scheduled start, Inkwell's p99.9 is 2.3 to 4.0 ms at 1 to 16 threads, against 0.016 to 0.57 ms for Log4j2. A control run with logging switched off shows the same gap, so the cause is outside the log call. It has not been found.
- **Linux.** Not run. Everything here is macOS on one machine.

The full list is in [Limits and open work](docs/limits.md).

## In progress

Version 0.2.0 added [rolling files](docs/configuration.md#rolling-files) and [JSON lines with typed fields](docs/configuration.md#json-lines). Next on `main`:

| Feature | State |
|---|---|
| Overload policy: drop or bounded wait when the ring is full | [Designed](docs/design/overload-policy.md), not built |
| Level changes at runtime | Built: `level`, `off` and `inherit` on the logger factory. See [Changing levels](docs/configuration.md#changing-levels-while-the-process-runs) |
| Spring Boot with no code: `logging.level.*`, the actuator's `loggers` endpoint, Tomcat's lines and shutdown | Built: the `inkwell-spring-boot` artifact. See [Spring Boot](docs/spring-boot.md) |

## Documentation

The docs are published at **https://omarmahamid.github.io/inkwell/** and built from [`docs/`](docs/index.md) by a GitHub Action on every push. To read them locally:

```
pip install -r docs/requirements.txt
mkdocs serve
```

| Page | What is in it |
|---|---|
| [Getting started](docs/getting-started.md) | Dependency, configuration, shutdown |
| [Configuration](docs/configuration.md) | Every setting, levels, sinks, pattern words, sizing |
| [Examples](docs/examples.md) | MDC, exceptions, a custom sink, moving from logback |
| [Spring Boot](docs/spring-boot.md) | A complete service, its log output, and the load test |
| [The life of one log call](docs/how-it-works/index.md) | The whole path with a sequence diagram |
| [The ring and its stripes](docs/how-it-works/ring.md) | Memory layout, the claim, back-pressure |
| [Formatting on the calling thread](docs/how-it-works/formatting.md) | Why a call takes 84 ns |
| [The drainer](docs/how-it-works/drainer.md) | The timestamp merge and the ordering window |
| [Crash recovery](docs/how-it-works/crash-recovery.md) | What survives a kill, and how it was tested |
| [Compared with logback and Log4j2](docs/how-it-works/compared.md) | With their source code |
| [Benchmark results](docs/benchmarks/index.md) and [method](docs/benchmarks/method.md) | Every table, including the losses |
| [Limits and open work](docs/limits.md) | Missing features and what is not verified |

The site also has a live simulation of the three designs running side by side.

## Build and benchmark

```
mvn verify
```

`mvn verify` runs 32 tests. 12 log through the real `org.slf4j.Logger` and check the written lines. 4 start a separate JVM: they cover the properties file, the shutdown hook, and a process that dies with lines still in the ring, which the next start must write out.

```
bench/fetch-libs.sh
bench/build.sh
bench/check-text.sh
bench/suite.sh 3 throughput bench/results/my-run.txt "1 4 64" "discard file" "logback:async-blocking-buffered log4j2:async inkwell:mapped" -Dbench.warm=400000 -Dbench.lines=2000000
python3 bench/summarize.py bench/results/my-run.txt
```

The Spring Boot load test is in [`bench/service`](bench/service).

There is also a JMH benchmark of the three backends, one class in the test folder: [`LoggingBenchmark`](inkwell/src/test/java/inkwell/LoggingBenchmark.java).

```
bench/jmh.sh -t 1 -prof gc
```

| JMH, 1 thread | Inkwell | Log4j2 async | Logback async |
|---|---|---|---|
| `info` with two arguments, calls per second | **13.83M** | 4.99M | 5.38M |
| `info` with no arguments, calls per second | **17.73M** | 4.92M | 5.99M |
| Bytes allocated per call, whole JVM, no arguments | **0** | 136 | 910 |

## License

Apache License 2.0.
