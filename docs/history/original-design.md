# Inkwell: a crash-safe asynchronous logging backend for SLF4J

!!! warning "This is the first design, kept for history"
    It was written before any measurement. It describes binary records that the drainer formats. The build now stores finished text that the caller formats, which measured 58% to 67% faster at 4 to 16 threads. For the current design read [The life of one log call](../how-it-works/index.md).

Status: design, nothing built yet. "Inkwell" is a working name and has not been checked for collisions.

Each claim in this document carries one of three labels:

- **Measured**: observed in a benchmark or test run for this design.
- **Checked**: confirmed by running code or reading the artifact named next to it.
- **Design**: a decision or expectation that the prototype still has to prove.

## 1. The problem

Java logging today forces a choice.

| Mode | Speed under load | A line is safe when the call returns |
|---|---|---|
| Synchronous appender | Poor: every thread queues for one lock | Yes |
| Asynchronous appender | Good | No: lines in the queue die with the process |

The lines lost by the asynchronous mode are the last ones before a crash, which are the ones an engineer needs most.

Evidence that the synchronous cost is real, from a Spring Boot service with a PostgreSQL database, driven to saturation on a laptop. All of it **measured**:

- With logs going to stdout at INFO level, each request wrote nine log lines.
- With 64 clients, request threads spent 34% of their time inside the logging code, and 97.5% of that time was waiting for the appender's lock.
- The same service handled 6,197 to 7,343 requests per second with the synchronous console appender and 11,709 to 13,605 with logback's `AsyncAppender` configured never to drop.
- With a slow log disk the gap widened: 3,691 to 3,936 synchronous against 10,109 to 17,149 with the per-query log line switched off.

So the asynchronous mode is worth 1.6 to 2.1 times the throughput in that service, and its price is losing lines on a crash. Inkwell exists to remove that price.

## 2. Goals

1. **A log call never takes a lock and never makes a system call.**
2. **A line that was accepted survives the death of the process.** This covers `kill -9`, an out-of-memory kill and a JVM crash.
3. **Strict order within a thread, timestamp order across threads.**
4. **No line is dropped silently.** Under overload the caller waits, or the drop is counted and reported, by configuration.
5. **Drop-in.** It is a normal SLF4J 2 backend. Application code does not change.
6. **Works in Kubernetes as deployed today.** Text on stdout, collected by whatever agent the cluster already runs.
7. **Friendly to virtual threads.** No per-thread buffers and no thread-local state on the hot path.

## 3. Non-goals

- Surviving power loss or a kernel crash by default. An optional periodic sync narrows that window (section 9).
- A new logging API. A fast API with primitive arguments may come later as an add-on.
- Shipping logs over the network. Inkwell hands text to stdout or a file.
- Reading logback or Log4j2 configuration files in the first version.

## 4. The idea in one paragraph

The queue between the application and the output is a memory-mapped file instead of a Java heap structure. A log call claims space in that file with one atomic instruction, writes a compact binary record into it, and marks the record committed. The operating system owns the file's pages, so a committed record outlives the process. One background thread, the drainer, reads committed records, turns them into text, and writes them out in batches. When the process starts, it first emits whatever the previous run committed but did not get out.

What the mapped file buys is safety, not speed. **Measured** on JDK 25, single thread, a reused 4 MiB ring, each memory type in its own JVM: writing a 128-byte record took 124.6 to 139.4 ns on the heap, 127.5 to 136.1 ns off-heap and 126.2 to 132.1 ns in a mapped file. The write loop of that test limited all three, so the result means "the same cost", not "a log call costs 125 ns". A write to a mapped file is a write to memory; the kernel copies the pages to disk later, in the background.

Any speed advantage over existing asynchronous appenders has to come from the lock-free claim, from formatting on the drainer instead of the caller, and from batching the output. None of those is measured yet.

## 5. Architecture

```mermaid
flowchart LR
  subgraph APP[Application threads]
    T1[thread]
    T2[thread]
    T3[virtual thread]
  end
  API[SLF4J 2 API]
  ENC[Record encoder]
  subgraph MAP[Memory-mapped file on the pod volume]
    S0[stripe 0]
    S1[stripe 1]
    S2[stripe N]
    DICT[dictionary]
  end
  DR[Drainer thread: merge, format, batch]
  OUT[stdout or file]
  REC[Recovery at startup]

  T1 --> API
  T2 --> API
  T3 --> API
  API --> ENC
  ENC -->|claim, write, commit| S0
  ENC --> S1
  ENC --> S2
  ENC -.first use of a name.-> DICT
  S0 --> DR
  S1 --> DR
  S2 --> DR
  DICT --> DR
  DR -->|one write per batch| OUT
  REC -->|records left by the previous run| OUT
  MAP -.read once.-> REC
```

| Component | Runs on | Responsibility |
|---|---|---|
| SLF4J provider | caller | Implements `SLF4JServiceProvider`: logger factory, marker factory and the MDC adapter |
| Record encoder | caller | Checks the level, classifies arguments, writes one binary record |
| Stripes | shared memory | A fixed set of append-only rings inside the mapped file |
| Dictionary | shared memory | Logger names, message templates, thread names and MDC keys, each stored once and referred to by number |
| Drainer | one background thread | Merges stripes by timestamp, formats text, writes batches, frees space |
| Sinks | drainer | stdout, or a file with rotation |
| Recovery | startup, before the drainer | Emits committed records left by the previous run |
| Verifier | tests | Proves no loss and no reordering (section 13) |

## 6. Data layout

### 6.1 The mapped file

One file per process, on a directory that outlives the process. In Kubernetes this is an `emptyDir` volume.

```text
+-----------------------------+
| file header        4 KiB    |  magic, version, stripe count, stripe size, clean-shutdown flag
+-----------------------------+
| stripe 0 header    128 B    |  head, clean, tail hint  (each on its own cache line)
| stripe 0 data      S bytes  |
+-----------------------------+
| stripe 1 ...                |
+-----------------------------+
| dictionary         D bytes  |  append-only
+-----------------------------+
```

- **Stripe count** defaults to twice the number of cores, rounded up to a power of two.
- **Stripe size** defaults to 4 MiB.
- **The whole file is written with zeros at creation.** Section 12 explains why this matters.

### 6.2 A record

All fields little-endian, records aligned to 8 bytes.

```text
offset  size  field
0       4     length      0 = free, negative = claimed, positive = committed
4       4     crc32c      of bytes 8 .. length
8       8     timestamp   nanoseconds since the epoch
16      1     kind        LOG, PAD, COUNTERS
17      1     level
18      2     argument count
20      4     thread name id
24      4     logger id
28      4     template id
32      ..    MDC block:  count, then (key id, value length, value bytes) per entry
..      ..    arguments:  one tag byte then the value
..      ..    throwable:  rendered text, present only when a throwable was passed
```

Argument tags: `INT`, `LONG`, `DOUBLE`, `BOOLEAN`, `CHAR`, `UTF8` (length then bytes), `NULL`, `UUID`, `INSTANT`, `ENUM` (dictionary id).

### 6.3 What is stored as it is and what is turned to text at once

A record must not hold a reference to a Java object, because the object could change before the drainer formats it, and because a reference means nothing after a crash.

| Argument type | At the call |
|---|---|
| Boxed primitives, `String`, enums, `UUID`, `java.time` values | Encoded in binary, formatted later by the drainer |
| Anything else | `toString()` is called on the calling thread and the text is stored |

**Checked** in logback 1.6.5 bytecode: its `AsyncAppender` formats the whole message on the calling thread before queueing (`prepareForDeferredProcessing` calls `getFormattedMessage`). So this rule is never less safe than logback, and it does less work on the caller for the common argument types.

## 7. The hot path

### 7.1 Claim, write, commit

```text
log(level, template, arguments):
    if level is disabled: return
    size   = upper bound of the encoded record, rounded up to 8
    stripe = stripes[ mix(threadId) & mask ]

    loop:
        position = stripe.tailHint
        if position + size - stripe.clean > stripeSize:
            apply the overload policy              (section 10)
            continue
        if the record would cross the end of the ring:
            claim the rest of the ring as a PAD record, continue
        if compareAndSet(length at position, 0, -size):
            break
        advance stripe.tailHint past the record that won
    advance stripe.tailHint to position + size

    write timestamp, ids, MDC block and arguments in place
    write crc32c
    setRelease(length at position, +size)
```

Why the claim is a compare-and-set on the length field itself:

- **Claiming and recording the size are one atomic step.** There is never a region whose size is unknown. A reader that meets a negative length knows exactly how far to skip.
- **`tailHint` is only a hint.** Any thread that sees a non-zero length at the hint moves the hint forward, so a stalled thread cannot block other producers.
- **No scratch buffer.** The record is encoded directly into the claimed region, so nothing is kept per thread. This is what makes virtual threads cheap here.

**Checked** on JDK 25: `compareAndSet` and `setRelease` work on a `MemorySegment` returned by `FileChannel.map(mode, offset, size, Arena)`. Two claims on the same slot gave one winner. Eight threads racing for 160,000 slots produced 160,000 committed slots and none left half-claimed.

### 7.2 What the caller pays

**Design** targets, not measured:

- One level check, one clock read, one compare-and-set, a few dozen memory writes, one ordered store.
- No lock, no system call, no allocation inside Inkwell.

What Inkwell cannot remove, **checked** in `slf4j-api` 2.0.20: every logging method takes `Object` arguments, so primitive values are boxed before Inkwell is called. `info(String, Object)` and `info(String, Object, Object)` are separate methods, so one- and two-argument calls build no array.

### 7.3 Names and MDC

- **Logger names, templates and thread names** are written to the dictionary once and referred to by a 4-byte id afterwards. The lookup is an identity-keyed cache, because a message template is a constant and is always the same `String` instance.
- **MDC values change per request,** so they are not put in the dictionary. Inkwell supplies the SLF4J `MDCAdapter`, keeps the context as an immutable snapshot, encodes the snapshot once when it changes, and copies those bytes into each record.

## 8. The drainer

One thread. It owns all output, so sinks need no locks.

```text
loop:
    for each stripe:
        read committed records from stripe.head into the merge heap
        stop at the first record that is free or still claimed
    watermark = now - orderingWindow
    while heap.min.timestamp <= watermark:
        format the record into the batch buffer
    if the batch is full or the flush interval passed:
        write the batch to the sink with one call
        for each stripe: head = position after the last record written
        zero the consumed bytes, then clean = head
    if nothing was read: back off (spin, then yield, then park)
```

### 8.1 Ordering

- **Within a thread: strict.** A thread always maps to the same stripe, a stripe is read in claim order, and timestamps come from a monotonic clock, so a thread's records can never swap.
- **Across threads: by timestamp, inside a window.** A record is held until it is older than `orderingWindow` (default 1 ms), so a slightly later record from another stripe cannot overtake it.
- **A record that arrives later than the window** is emitted at once and counted in `late_records`. It never blocks the log.

For comparison, **measured**: logback's synchronous appender wrote 0.105% of lines with an earlier timestamp than the line above, up to 9 ms earlier. It makes no cross-thread promise at all.

### 8.2 The clock

Timestamps are `wall clock at startup + (System.nanoTime() - nanoTime at startup)`. This gives nanosecond resolution and never goes backwards. The anchor is corrected slowly against the wall clock so long-running processes do not drift, and the correction is never allowed to move time backwards.

### 8.3 Formatting and batching

- **Layouts:** a pattern layout for text and a JSON layout. Both write bytes straight into the batch buffer.
- **The date is formatted once per millisecond** and reused for every record in that millisecond.
- **One write per batch.** The batch is flushed when it reaches 64 KiB or after 1 ms, whichever comes first.

### 8.4 Three positions per stripe

| Position | Written by | Meaning |
|---|---|---|
| `head` | drainer | Everything before it has been handed to the sink. Recovery starts here. |
| `clean` | drainer | Everything before it has been zeroed. Producers may use space up to `clean + stripeSize`. |
| `tailHint` | producers | Where the next claim will probably succeed. |

The drainer stores `head` first and zeroes afterwards. If the process dies while zeroing, recovery starts at `head` and never looks at the half-zeroed bytes.

## 9. Durability and recovery

### 9.1 What survives what

| Event | Committed records |
|---|---|
| `kill -9`, out-of-memory kill, JVM crash | Survive. The kernel owns the dirty pages of the mapping. |
| Container restart inside the same pod | Survive. The volume belongs to the pod. |
| Pod deleted or evicted | Lost with the volume, unless the volume is a host path. |
| Node reboot, power loss | Lost if the volume is memory-backed. On disk, lost back to the last sync. |

**Checked:**

- A JVM wrote 1,000 values into a mapped file, did not call `force()`, and was halted with `Runtime.halt`. A second process read all 1,000. Run on macOS; Linux has to be tested the same way before this is claimed for Linux.
- The Kubernetes documentation states that `emptyDir` data is kept across container crashes and restarts, and is deleted when the pod leaves the node.

### 9.2 Sync policy

- **`none` (default):** rely on the kernel. Protects against process death.
- **`interval`:** the drainer calls `force()` every N milliseconds. Narrows the power-loss window to N.

### 9.3 Recovery at startup

```text
take an exclusive file lock on the mapped file
if the file exists and was not shut down cleanly:
    for each stripe, from head:
        positive length and correct crc  -> emit, tagged recovered=true
        negative length                  -> skip that many bytes, count as in_flight
        positive length and wrong crc    -> skip, count as corrupt
        zero                             -> end of this stripe
    emit one line with the counts
reset the file, clear the clean-shutdown flag, start the drainer
```

- **A negative length is a call that never returned.** The application was never told that line was logged, so skipping it breaks no promise.
- **Delivery after a crash is at least once.** A batch can reach stdout just before the crash, without `head` being stored. Those records are emitted again on restart, tagged `recovered=true` and carrying their stripe and position, so a collector can remove duplicates.

### 9.4 Clean shutdown

A JVM shutdown hook stops new claims, drains every stripe, flushes the sink, and sets the clean-shutdown flag. There is no time limit by default. Logback's `AsyncAppender` gives up after 1,000 ms by default (**checked**: `DEFAULT_MAX_FLUSH_TIME = 1000` in 1.6.5).

## 10. Overload

A stripe is full when the drainer cannot keep up with the sink. Three policies, no others:

| Policy | Behaviour |
|---|---|
| `WAIT` (default) | The caller spins briefly, then parks, until space is free. No line is lost. |
| `DROP_BELOW_WARN` | INFO and lower are dropped and counted. WARN and ERROR wait. |
| `DROP` | Every level is dropped and counted. The application is never slowed. |

Dropped lines are never silent. The drainer writes a `COUNTERS` record every second that any counter changed, so the log itself says how many lines were dropped, and the same counters are available to a metrics library.

With `WAIT`, a slow sink eventually slows the application. That is intended, and it is what **measurement** showed with logback on a slow disk: once the queue filled, the slowest 1% of requests took 152 to 159 ms. The answer to a slow sink is fewer or shorter lines, not a deeper queue.

## 11. Configuration

One properties file or system properties. First version:

```properties
inkwell.dir=/var/run/inkwell
inkwell.stripes=auto
inkwell.stripe.size=4MiB
inkwell.sink=stdout
inkwell.layout=pattern
inkwell.pattern=%d{ISO8601} [%thread] %-5level %logger{36} %X - %msg%n
inkwell.overload=WAIT
inkwell.sync=none
inkwell.ordering.window=1ms
inkwell.level.root=INFO
inkwell.level.com.example.db=WARN
```

The pattern syntax follows logback's conversion words, so existing patterns can be copied.

Kubernetes, the only change to a deployment:

```yaml
volumes:
  - name: inkwell
    emptyDir:
      sizeLimit: 128Mi
containers:
  - name: app
    volumeMounts:
      - name: inkwell
        mountPath: /var/run/inkwell
```

## 12. Hazards and how each is handled

| Hazard | What happens | Handling |
|---|---|---|
| The volume is full when a mapped page is first touched | The kernel cannot back the page and the process is killed by a signal | The whole file is written with zeros at creation, so every block exists before any log call. Startup fails loudly if that write fails. |
| A page of the mapping has to be read from a slow disk | The thread stalls inside a memory access and can delay a JVM pause | Keep the file small so its pages stay in memory, touch every page at startup, and recommend a memory-backed volume where the node allows it. To be measured. |
| A thread is descheduled between claim and commit | The drainer cannot pass that record in that stripe | Other stripes keep draining. The window is the time to encode one record. If it exceeds the ordering window the record is counted as late. |
| A producer dies between claim and commit | A negative length stays in the stripe | Only possible if the whole process dies. Recovery skips it by its recorded size. |
| Two processes open the same file | Corruption | Exclusive file lock at startup. The second process fails to start its logger and says why. |
| The dictionary fills up | New names cannot be stored | Names fall back to inline text in the record. A counter reports it. |
| Memory-backed volume counts against the container's memory limit | The pod can be killed for memory | Size the file explicitly and document the sum. The default file is under 100 MiB on a 16-core machine. |
| The sink blocks forever | Stripes fill and callers wait | That is the `WAIT` policy working. Choose `DROP_BELOW_WARN` where blocking is worse than losing INFO lines. |

The second hazard is the least understood and gets its own benchmark before any release.

## 13. Proving it

Speed claims are easy to make and hard to trust. Correctness is what a logging library is chosen for, so the proof is built before the features.

1. **Sequence checker.** Every test thread logs its id and a counter. The checker reads the output and fails on any gap, duplicate or swap within a thread, and reports cross-thread timestamp inversions.
2. **Kill loop.** Start a process that logs at full speed, kill it with `kill -9` at a random moment, restart it, and run the checker on the combined output. Repeat thousands of times. Pass condition: every line whose call returned is present, and nothing is out of order within a thread.
3. **Concurrency stress** of claim, commit, hint advance and wrap-around with the OpenJDK `jcstress` harness.
4. **Codec round trip** with generated records of every argument type and size, including records that cross the end of a ring.
5. **Fault injection:** full volume at startup, sink that blocks, sink that fails, dictionary full, clock stepped backwards.

The sequence checker and the kill loop were already used by hand to produce the logback numbers in this document: 2,435,862 lines through logback's `AsyncAppender` with none out of order within a thread.

## 14. Benchmark plan

Two kinds, both run against logback synchronous, logback `AsyncAppender` and Log4j2 asynchronous loggers:

1. **Microbenchmark (JMH):** cost of one log call by argument count and type, with 1, 8 and 64 threads, with an idle sink and with a saturated sink.
2. **End to end:** the same Spring Boot service and load used for the numbers in section 1, alternating backends, reporting requests per second, latency percentiles and the count of lines written against lines expected.

Rules for every published number: the command, the hardware, the JDK, the machine load during the run, the range and not only the median, and a statement of what limited the result.

Target, to be proven or dropped: at least the throughput of logback's `AsyncAppender` in the end-to-end test, with no line lost in the kill loop. If Inkwell cannot do both, it has no reason to exist.

## 15. Alternatives considered

| Alternative | Why not |
|---|---|
| A ring buffer on the Java heap, as in Log4j2's asynchronous loggers | Fast, but the queue dies with the process. This is the problem being solved. |
| Synchronous writes of formatted text to a mapped file, as in Chronicle Logger | Crash-safe, but the caller still pays for formatting, and the output is a file, not stdout. |
| One buffer per thread | Fastest claim, but a million virtual threads need a million buffers, and buffers of dead threads need a collector. |
| A separate process that ships the file | Removes stdout from the path, but changes how the platform collects logs. Possible later as an optional sink. |
| A fast custom API first | Removes boxing, but nobody can adopt it without changing code. SLF4J first, fast API later. |

## 16. What is decided and what is open

Decided, by the project owner, changeable until the first release:

- SLF4J 2 backend, binary records, striped mapped rings, `WAIT` by default, strict order within a thread and a 1 ms window across threads, stdout and file sinks.

Open:

- **Java baseline.** The mapped-memory API used here is final from JDK 22. Supporting JDK 17 means a second implementation on `MappedByteBuffer` with its 2 GB limit.
- **Reading logback XML.** Would ease migration. Not in the first version.
- **Throwable rendering.** Rendered on the caller today. Storing frames in binary would be faster and is more work.
- **Name.**

## 17. Build order

1. Sequence checker and kill loop, run against logback as the baseline.
2. Mapped file, one stripe, claim, write, commit, recovery. Kill loop must pass.
3. Stripes, merge by timestamp, ordering window.
4. SLF4J provider, MDC adapter, pattern layout, stdout sink.
5. End-to-end benchmark against logback and Log4j2. Decision point: continue or stop.
6. Overload policies, counters, file sink with rotation, JSON layout.
7. Hazard benchmarks from section 12, on Linux.
8. First public release with the numbers and the commands to reproduce them.
