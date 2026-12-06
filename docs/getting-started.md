# Getting started

## Requirements

- Java 25 or later.
- SLF4J 2.x on the classpath. Inkwell declares `slf4j-api` 2.0.20.
- Inkwell must be the only SLF4J provider on the classpath. Remove `logback-classic`, `log4j-slf4j2-impl` and `slf4j-simple`.

## 1. Build and install

Inkwell is not on Maven Central yet. Build it from source:

```
git clone https://github.com/omarmahamid/inkwell.git
cd inkwell
mvn install
```

## 2. Add the dependency

=== "Maven"

    ```xml
    <dependency>
        <groupId>io.github.omarmahamid</groupId>
        <artifactId>inkwell</artifactId>
        <version>0.1.0-SNAPSHOT</version>
    </dependency>
    ```

=== "Gradle"

    ```kotlin
    implementation("io.github.omarmahamid:inkwell:0.1.0-SNAPSHOT")
    ```

If a framework brings logback in, exclude it. For Spring Boot:

```xml
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter</artifactId>
    <exclusions>
        <exclusion>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-logging</artifactId>
        </exclusion>
    </exclusions>
</dependency>
```

The [Spring Boot page](spring-boot.md) has the complete setup and a measured comparison.

## 3. Configure it

The simplest way is a file named `inkwell.properties` in `src/main/resources`:

```properties
inkwell.ring=mapped
inkwell.file=inkwell-ring.bin
inkwell.sink=file:application.log
inkwell.level=INFO
inkwell.shutdownHook=true
```

That is all. The rest of this section is for configuring in code.

SLF4J creates the backend the first time any class asks for a logger. `Inkwell.configure` must run before that, at the top of `main`.

```java
import inkwell.Inkwell;
import inkwell.InkwellConfig;
import inkwell.RingKind;
import inkwell.Sinks;
import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class Application {

    public static void main(String[] args) {
        Inkwell.configure(InkwellConfig.builder()
                .ring(RingKind.MAPPED)
                .ringFile(Path.of("inkwell-ring.bin"))
                .sink(Sinks.file(Path.of("application.log")))
                .build());

        Logger logger = LoggerFactory.getLogger(Application.class);
        logger.info("order {} placed by {}", 42L, "alice");
    }

}
```

`application.log` then holds:

```
2026-12-06 09:15:02,118 [main] INFO  Application  - order 42 placed by alice
```

A logger declared as a `static final` field is created when its class loads. If the class with `main` has one, use the properties file.

## 4. Override settings for one run

```
java -Dinkwell.ring=mapped \
     -Dinkwell.file=inkwell-ring.bin \
     -Dinkwell.sink=file:application.log \
     -jar application.jar
```

With no configuration at all, Inkwell uses a heap ring and writes to standard output.

## 5. Stop it on shutdown

The drainer is a daemon thread. Lines still in the ring when the JVM exits are not written unless Inkwell is stopped first.

Set `inkwell.shutdownHook=true`, or in code `.shutdownHook(true)`, and Inkwell stops itself when the JVM shuts down. To control the order yourself, leave it off and call `stop()`:

```java
import inkwell.InkwellLoggerFactory;
import org.slf4j.LoggerFactory;

Runtime.getRuntime().addShutdownHook(new Thread(() ->
        ((InkwellLoggerFactory) LoggerFactory.getILoggerFactory()).stop()));
```

`stop()` returns after every accepted line has reached the sink and the sink is closed.

With a mapped ring, lines left behind by a process that did not stop cleanly are written out at the next start. See [Crash recovery](how-it-works/crash-recovery.md).

## Next

- [Configuration](configuration.md) lists every setting.
- [Examples](examples.md) has code for common setups.
