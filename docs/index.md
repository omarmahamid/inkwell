# Inkwell

Inkwell is an SLF4J 2 logging backend built for three things: many lines per second, little time inside each logging call, and almost no allocation.

Your code keeps calling `org.slf4j.Logger`. Inkwell replaces what happens behind it.

!!! warning "Status: prototype"
    Every number on this site was measured on one 10-core laptop running macOS. Inkwell has not been run on Linux and it lacks features a production backend needs. Read [Limits and open work](limits.md) before you depend on it.

## The idea in one picture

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

1. The calling thread builds the full text line in a buffer only it uses.
2. It reserves space in one stripe of a shared ring with a single compare-and-set. No lock is taken.
3. It copies the line in and marks it ready.
4. One background thread, the drainer, takes ready lines from all stripes in timestamp order and writes them to the sink in batches.

When a stripe is full the caller waits. Inkwell never drops a line.

## What was measured

![Lines written per second for Inkwell, Log4j2 async and Logback async](assets/throughput.svg)

![Time inside one logging call for Inkwell, Log4j2 async and Logback async](assets/call-time.svg)

| | Inkwell | Log4j2 2.24.3 async | Logback 1.6.5 async |
|---|---|---|---|
| Lines per second, 4 threads, file sink | 12.80M | 4.79M | 3.57M |
| Typical time inside one call, 1 thread | 84 ns | 833 ns | 833 ns |
| Bytes allocated per call | 24 | 80 | 376 |

The 24 bytes are the `Long` that the SLF4J method signature forces the benchmark to box. Inkwell itself allocates nothing on that call.

Inkwell does not win everywhere. Its worst-case delay under a fixed arrival rate (p99.9) is worse than Log4j2's at 1 to 16 threads. The full tables, including the losses, are on the [results page](benchmarks/index.md).

## Where to go next

| You want to | Read |
|---|---|
| Add it to a project | [Getting started](getting-started.md) |
| See every setting | [Configuration](configuration.md) |
| Copy working code | [Examples](examples.md) |
| Use it in a Spring Boot service | [Spring Boot](spring-boot.md) |
| Understand the design | [The life of one log call](how-it-works/index.md) |
| Watch the three designs run side by side | [Live simulation](simulation.md) |
| Check the numbers | [Benchmark results](benchmarks/index.md) and [method](benchmarks/method.md) |
