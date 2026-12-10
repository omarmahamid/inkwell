# Spring Boot

Inkwell runs as the logging backend of a Spring Boot service. This page shows the complete setup, what the log looks like, and what it measured under HTTP load.

The complete service is on this page and in the [README](https://github.com/omarmahamid/inkwell#spring-boot). It was run with Spring Boot 4.1.1 on embedded Tomcat, Java 25.

## 1. Replace logback with Inkwell

Spring Boot brings logback in through `spring-boot-starter-logging`. Exclude it from each starter that brings it, and add `inkwell-spring-boot`.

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

!!! note "Not released yet"
    `inkwell-spring-boot` is built on `main` and ships with 0.3.0. With 0.2.0, use [the setup for 0.2.0](#the-setup-for-020).

That is the whole setup. There is no code in `main`. `inkwell-spring-boot` brings Inkwell and `jul-to-slf4j`, and makes Inkwell the Spring Boot logging system:

| What | How it works |
|---|---|
| `logging.level.*` and `logging.group.*` | Spring Boot applies them to Inkwell at startup |
| The actuator's `loggers` endpoint | Reads the levels and changes them while the service runs |
| Tomcat and other code that logs through `java.util.logging` | Its lines go to Inkwell in the same format |
| Shutdown | Inkwell stops after the application context has closed, so the lines your beans log while they close are written |
| logback left on the classpath | Startup fails with a message that names the exclusion, instead of logging through logback |

## 2. Configure it

The ring, the sink and the pattern go in `src/main/resources/inkwell.properties`:

```properties
inkwell.ring=mapped
inkwell.file=inkwell-ring.bin
inkwell.sink=stdout
```

Levels go where Spring Boot keeps them, in `application.properties`:

```properties
logging.level.org.springframework=WARN
logging.level.example=DEBUG
```

Levels in `inkwell.properties` still work. Spring Boot applies `logging.level.*` after them, so for the same name `logging.level.*` wins.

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

## 3. Change a level while the service runs

With `spring-boot-starter-actuator` (also without `spring-boot-starter-logging`) and `management.endpoints.web.exposure.include=loggers`:

```
curl -X POST localhost:8080/actuator/loggers/example \
     -H 'Content-Type: application/json' -d '{"configuredLevel":"INFO"}'
```

The change reaches loggers that already exist. `{"configuredLevel":null}` makes the name follow its parent again.

## What the log looks like

The service above with `inkwell-spring-boot` and the actuator, no code in `main`. Started, called three times, `example` switched from `DEBUG` to `INFO` through the actuator before the third call, then stopped with `SIGTERM`:

```
2026-12-10 03:44:04,330 [main] INFO  example.Application  - Starting Application v0.1.0-SNAPSHOT using Java 25.0.4 with PID 9417
2026-12-10 03:44:04,331 [main] DEBUG example.Application  - Running with Spring Boot v4.1.1, Spring v7.0.9
2026-12-10 03:44:04,331 [main] INFO  example.Application  - No active profile set, falling back to 1 default profile: "default"
2026-12-10 03:44:04,746 [main] INFO  org.apache.coyote.http11.Http11NioProtocol  - Initializing ProtocolHandler ["http-nio-8793"]
2026-12-10 03:44:04,747 [main] INFO  org.apache.catalina.core.StandardService  - Starting service [Tomcat]
2026-12-10 03:44:04,747 [main] INFO  org.apache.catalina.core.StandardEngine  - Starting Servlet engine: [Apache Tomcat/11.0.24]
2026-12-10 03:44:04,950 [main] INFO  org.apache.coyote.http11.Http11NioProtocol  - Starting ProtocolHandler ["http-nio-8793"]
2026-12-10 03:44:04,965 [main] INFO  example.Application  - Started Application in 0.76 seconds (process running for 0.936)
2026-12-10 03:44:05,130 [http-nio-8793-exec-1] INFO  org.apache.catalina.core.ContainerBase.[Tomcat].[localhost].[/]  - Initializing Spring DispatcherServlet 'dispatcherServlet'
2026-12-10 03:44:05,145 [http-nio-8793-exec-1] INFO  example.OrderController order=1 - order 1 requested
2026-12-10 03:44:05,145 [http-nio-8793-exec-1] DEBUG example.OrderController order=1 - order 1 has 3 items
2026-12-10 03:44:05,182 [http-nio-8793-exec-2] INFO  example.OrderController order=42 - order 42 requested
2026-12-10 03:44:05,182 [http-nio-8793-exec-2] DEBUG example.OrderController order=42 - order 42 has 3 items
2026-12-10 03:44:05,249 [http-nio-8793-exec-7] INFO  example.OrderController order=7 - order 7 requested
2026-12-10 03:44:05,280 [SpringApplicationShutdownHook] INFO  example.OrderController  - order service stopping
```

What this run shows:

- `logging.level.org.springframework=WARN` and `logging.level.example=DEBUG` from `application.properties` reached Inkwell.
- Tomcat's lines come through Inkwell in the same format. Nothing was written to standard error.
- The actuator answered `{"configuredLevel":"DEBUG","effectiveLevel":"DEBUG"}`, took the change to `INFO`, and order 7 has no `DEBUG` line.
- The line logged during shutdown is the last line, and the process exited.
- The same application with logback left on the classpath stopped at startup with: `inkwell-spring-boot is on the classpath, but SLF4J uses ch.qos.logback.classic.LoggerContext. Exclude spring-boot-starter-logging so that Inkwell is the only SLF4J backend`.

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
cd bench/service
mvn package -Pinkwell
mvn package -Plogback
./run.sh 3
```

## What does not work

- **`logging.config` and `logging.file.*`.** Inkwell writes one line at startup saying they are not used. The sink is set in `inkwell.properties`.
- **`logging.pattern.*`, `logging.charset.*` and `logging.structured.*`.** Not used. The pattern and JSON output are set in `inkwell.properties`.
- **`logback-spring.xml`.** It is ignored.
- **Tomcat's lines during shutdown.** Tomcat's own stop messages were not written in this run either. The likely cause is that `java.util.logging` removes its handlers when the JVM shuts down. That cause is inferred, not traced. Your application's lines are written.

## The setup for 0.2.0

Inkwell 0.2.0 has no `inkwell-spring-boot`. Add `inkwell` 0.2.0 and `org.slf4j:jul-to-slf4j` instead, set levels in `inkwell.properties`, and start like this:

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
| `LoggingSystem` set to `none` | Without `inkwell-spring-boot`, Spring Boot does not know Inkwell. Left alone, it configures `java.util.logging` itself and undoes the bridge installed on the next line |
| `SLF4JBridgeHandler.install()` | Sends `java.util.logging` records, Tomcat's included, to SLF4J and so to Inkwell |
| `getShutdownHandlers().add(logging::stop)` | Spring runs these handlers after the application context has closed. Inkwell then stops last and writes the lines your beans log while they shut down |

Do not use `inkwell.shutdownHook=true` in a Spring Boot service. JVM shutdown hooks run at the same time, so Inkwell could stop while Spring is still closing beans, and their last lines would be discarded.

## Run it

Put the files above in a Spring Boot 4.1.1 project with `spring-boot-starter-web` and `spring-boot-starter-actuator`, both without `spring-boot-starter-logging`. Until 0.3.0 is on Maven Central, run `mvn install -DskipTests` in the Inkwell repository first.

```
mvn package
java -jar target/<your-service>.jar
curl http://localhost:8080/orders/42
curl -X POST localhost:8080/actuator/loggers/example -H 'Content-Type: application/json' -d '{"configuredLevel":"INFO"}'
```
