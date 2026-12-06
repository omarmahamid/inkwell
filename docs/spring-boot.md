# Spring Boot

Inkwell runs as the logging backend of a Spring Boot service. This page shows the complete setup, what the log looks like, and what it measured under HTTP load.

The code is in [`examples/spring-boot`](https://github.com/omarmahamid/inkwell/tree/main/examples/spring-boot). It was run with Spring Boot 4.1.1 on embedded Tomcat, Java 25.

## 1. Replace logback with Inkwell

Spring Boot brings logback in through `spring-boot-starter-logging`. Exclude it and add Inkwell.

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
    <artifactId>inkwell</artifactId>
    <version>0.1.0-SNAPSHOT</version>
</dependency>
<dependency>
    <groupId>org.slf4j</groupId>
    <artifactId>jul-to-slf4j</artifactId>
</dependency>
```

`jul-to-slf4j` is for Tomcat, which logs through `java.util.logging`. Without it Tomcat's lines go to standard error in their own format.

## 2. Configure it with a file

`src/main/resources/inkwell.properties`:

```properties
inkwell.ring=mapped
inkwell.file=inkwell-ring.bin
inkwell.sink=stdout
inkwell.level=INFO
inkwell.level.org.springframework=WARN
inkwell.level.example=DEBUG
```

Your classes keep their loggers exactly as they are:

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

## 3. Three lines in `main`

```java
@SpringBootApplication
public class Application {

    public static void main(String[] args) {
        System.setProperty("org.springframework.boot.logging.LoggingSystem", "none");
        SLF4JBridgeHandler.removeHandlersForRootLogger();
        SLF4JBridgeHandler.install();
        var logging = (InkwellLoggerFactory) LoggerFactory.getILoggerFactory();
        SpringApplication.getShutdownHandlers().add(logging::stop);
        SpringApplication.run(Application.class, args);
    }

}
```

| Line | Why |
|---|---|
| `LoggingSystem` set to `none` | Spring Boot does not know Inkwell. Left alone, it configures `java.util.logging` itself and undoes the bridge installed on the next line. Checked: without this line Tomcat's lines go back to standard error in their own format. |
| `SLF4JBridgeHandler.install()` | Sends `java.util.logging` records, Tomcat's included, to SLF4J and so to Inkwell. |
| `getShutdownHandlers().add(logging::stop)` | Spring runs these handlers after the application context has closed. Inkwell then stops last and writes the lines your beans log while they shut down. |

Do not use `inkwell.shutdownHook=true` in a Spring Boot service. JVM shutdown hooks run at the same time, so Inkwell could stop while Spring is still closing beans, and their last lines would be discarded.

## What the log looks like

Started, called twice, then stopped with `SIGTERM`:

```
2026-12-06 07:36:40,886 [main] INFO  example.Application  - Starting Application v0.1.0-SNAPSHOT using Java 25.0.4 with PID 61872
2026-12-06 07:36:40,887 [main] DEBUG example.Application  - Running with Spring Boot v4.1.1, Spring v7.0.9
2026-12-06 07:36:40,887 [main] INFO  example.Application  - No active profile set, falling back to 1 default profile: "default"
2026-12-06 07:36:41,228 [main] INFO  org.apache.coyote.http11.Http11NioProtocol  - Initializing ProtocolHandler ["http-nio-8791"]
2026-12-06 07:36:41,229 [main] INFO  org.apache.catalina.core.StandardService  - Starting service [Tomcat]
2026-12-06 07:36:41,229 [main] INFO  org.apache.catalina.core.StandardEngine  - Starting Servlet engine: [Apache Tomcat/11.0.24]
2026-12-06 07:36:41,360 [main] INFO  org.apache.coyote.http11.Http11NioProtocol  - Starting ProtocolHandler ["http-nio-8791"]
2026-12-06 07:36:41,376 [main] INFO  example.Application  - Started Application in 0.627 seconds (process running for 0.848)
2026-12-06 07:36:41,647 [http-nio-8791-exec-1] INFO  example.OrderController order=1 - order 1 requested
2026-12-06 07:36:41,647 [http-nio-8791-exec-1] DEBUG example.OrderController order=1 - order 1 has 3 items
2026-12-06 07:36:41,677 [http-nio-8791-exec-3] INFO  example.OrderController order=42 - order 42 requested
2026-12-06 07:36:41,677 [http-nio-8791-exec-3] DEBUG example.OrderController order=42 - order 42 has 3 items
2026-12-06 07:36:59,383 [SpringApplicationShutdownHook] INFO  example.OrderController  - order service stopping
```

What this run shows:

- Spring's own loggers are at `WARN`, the `example` package is at `DEBUG`.
- Tomcat's lines come through Inkwell in the same format.
- The MDC value appears on the request's lines and is gone afterwards.
- The line logged during shutdown is written. Over three runs it was the last line every time, and the process exited.

## Measured under HTTP load

One small service, built twice from the same source: once with Inkwell and once with Spring Boot's default logback. Each request logs a fixed number of lines with one MDC value. All three write the same pattern to standard output, redirected to a file.

![A Spring Boot service under HTTP load](assets/service.svg)

Requests per second, median of 3 rounds (range):

| Log lines per request | Inkwell | Logback `AsyncAppender` | Logback sync, the Spring Boot default |
|---|---|---|---|
| 0, the control | 58,505 (57,503 to 61,041) | 72,256 (56,010 to 74,984) | 58,422 (54,257 to 61,974) |
| 10 | **56,758** (48,855 to 59,311) | 28,668 (22,772 to 31,769) | 17,947 (16,890 to 19,286) |
| 50 | **49,906** (41,146 to 66,406) | 6,363 (5,878 to 6,611) | 4,044 (3,557 to 4,606) |

Slowest 1% of requests (p99), in milliseconds, per round:

| Log lines per request | Inkwell | Logback `AsyncAppender` | Logback sync |
|---|---|---|---|
| 0, the control | 2, 3, 2 | 2, 1, 1 | 3, 2, 2 |
| 10 | **4, 2, 2** | 26, 21, 24 | 8, 6, 7 |
| 50 | **2, 3, 1** | 37, 34, 31 | 32, 25, 35 |

How to read it:

- **The control row is the noise.** With no logging the three should be equal. They range from 54,000 to 75,000, so a difference of that size means nothing.
- **At 10 lines per request** Inkwell serves 2.0 times the requests of logback async and 3.2 times those of logback sync.
- **At 50 lines per request** it serves 7.8 times and 12.3 times.
- **Inkwell's rows stay close to the control.** With Inkwell the logging is no longer what limits the service. The load tool and Tomcat are.
- **Every run was checked.** The number of lines in the output equals requests times lines per request in all 27 runs, and no request failed.

The setup:

- 150,000 timed requests per run after 30,000 warm-up requests, 32 keep-alive connections, driven by ApacheBench on the same machine.
- Logback async is set to never drop: `queueSize` 8192, `discardingThreshold` 0, `neverBlock` false.
- JDK 25, `-Xms1g -Xmx1g`, a 10-core Apple laptop with other applications running (1-minute load 10 to 23).
- The variants alternate inside each round.

What it does not show:

- The load tool runs on the same machine and takes CPU from the service.
- Standard output goes to a file on a local SSD. In a container it goes to a pipe, which was not measured.
- A real service does more per request than log. The more work a request does besides logging, the smaller these ratios become.
- Log4j2 was not part of this test.

Run it yourself:

```
mvn install
cd bench/service
mvn package -Pinkwell
mvn package -Plogback
./run.sh 3
```

## What does not work

- **`logging.*` properties.** `logging.level.*`, `logging.pattern.*` and `logging.file.*` in `application.properties` do not reach Inkwell. Use `inkwell.properties`.
- **Changing levels at runtime.** The actuator's `loggers` endpoint has nothing to talk to.
- **`logback-spring.xml`.** It is ignored.
- **Tomcat's lines during shutdown.** Tomcat's own stop messages were not written in these runs. The likely cause is that `java.util.logging` removes its handlers when the JVM shuts down. That cause is inferred, not traced. Your application's lines are written.

A Spring Boot `LoggingSystem` for Inkwell would fix the first two. It is not written yet.

## Run the example

```
mvn install
cd examples/spring-boot
mvn package
java -jar target/inkwell-spring-boot-example-0.1.0-SNAPSHOT.jar
curl http://localhost:8080/orders/42
```
