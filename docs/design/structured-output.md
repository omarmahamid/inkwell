# Structured output: JSON lines and typed fields

Status: steps 1 to 6 of the [build order](#16-build-order) are built and measured. Not built: `%kv` for text lines, the vector class, and an allocation-free writer for doubles that are not whole numbers. [What was built](#17-what-was-built-and-measured) lists the results and where the build differs from this design.

## 1. The problem

Inkwell writes text lines. Data reaches a line in two ways only: as arguments of the message (`"order {} placed"`) and as MDC entries printed as `key=value` (**checked**: `PatternLayout`).

Log platforms want something else: one JSON object per line, where `order` is a field with the number 42. A reader then needs no parsing rule, and a reworded message breaks nothing.

Two costs of today's path would carry over if JSON were added carelessly.

- **A number argument is boxed.** The benchmark's `long` argument costs 24 bytes per call, the boxed `Long` (**measured**: [results](../benchmarks/index.md)).
- **Every message string is scanned one character at a time** for non-ASCII before it is copied (**checked**: `RecordWriter.textOf`). JSON adds three more things to look for in every string: control characters, `"` and `\`.

## 2. Goals

1. **JSON lines as a layout.** One object per line. Text stays the default.
2. **Typed fields with no allocation.** A call with number and string fields allocates 0 bytes.
3. **Always valid JSON**, for every input, including control characters, lone surrogates and very long strings.
4. **No slower than text.** A JSON line costs the calling thread no more CPU than the text line with the same content. To be proven or dropped.
5. **It works through plain SLF4J.** Code that uses SLF4J's fluent API gets fields without importing Inkwell.
6. **No required JVM flag.** Anything that needs a flag is optional and switches itself off when the flag is missing.
7. **Ring, drainer, recovery and rolling do not change.** A JSON line is bytes in a record like any other.

## 3. Non-goals

- A binary encoding such as CBOR.
- Coloured or pretty console output.
- Sampling and hooks.
- Nested objects and arrays as field values. The first version has flat fields.
- Removing duplicate keys. Two fields with the same name are both written, as in zerolog (**recalled**).
- Reading or writing another library's JSON schema (Logstash, ECS) as a whole. Field names can be changed one by one, see [section 17](#configuration).

## 4. The idea in one paragraph

The calling thread builds the JSON line as bytes, in the scratch buffer it already owns, and nothing that is constant is built twice. The part that is the same for every call of a thread on a logger at a level is rendered once and copied. The MDC is rendered as JSON when it changes, not when a line is logged. A field name is escaped and quoted the first time a call site uses it. That leaves the values: a number is written as digits, and a string is copied in one step and then checked 8 or 16 bytes at a time for anything JSON must escape, which is almost never found. The date is stamped last, as today.

## 5. Architecture

```mermaid
flowchart LR
    A["log.atInfo()<br/>or Events.info(log)"] --> B["per-thread event<br/>writes into scratch"]
    B --> C["cached prefix<br/>level, thread, logger"]
    B --> D["cached MDC<br/>as JSON"]
    B --> E["fields<br/>key cached, value written"]
    B --> F["message<br/>copy, then wide scan"]
    C --> G["claim, stamp the time,<br/>copy to the stripe, commit"]
    D --> G
    E --> G
    F --> G
    G --> H["drainer and sink,<br/>unchanged"]
```

One line, and who pays for each part:

```
{"time":"2026-12-09T10:15:02.118+02:00","level":"INFO","thread":"worker-3","logger":"shop.Orders","user":"u01","order":42,"message":"order placed"}
 |------- stamped last -------------| |----- once per thread, logger and level -----------------| |- MDC, -----| |- per -----| |- per call ----------|
                                                                                                    once per      call
                                                                                                    MDC change
```

## 6. The line format

| Field | Value | Notes |
|---|---|---|
| `time` | `"2026-12-09T10:15:02.118+02:00"` or a number of milliseconds | See [configuration](#11-configuration) |
| `level` | `"INFO"` | |
| `thread` | thread name | |
| `logger` | full logger name | |
| MDC entries | one field each | In insertion order, as today's `%X` |
| fields of the call | one field each | In the order the call added them |
| `message` | the message with its arguments filled in | Left out when the call has no message |
| `error` | exception class and message | Only with a cause |
| `stack` | the stack trace as one string | Only with a cause |

- **Order is fixed**, so a line can be read by eye and compared by `diff`.
- **Numbers are JSON numbers.** A `long` beyond 2^53 is still written as digits. A reader that uses doubles loses precision, and that is the reader's choice.
- **`NaN` and infinities** have no JSON form. They are written as strings: `"NaN"`.
- **A field named like a built-in** (`time`, `level`) is written as given. No renaming and no check, for the same reason as duplicates: a check costs every call.

## 7. The API

Two ways in, one implementation behind both.

### Plain SLF4J

```java
log.atInfo().addKeyValue("user", user).addKeyValue("order", 42).log("order placed");
```

`org.slf4j.Logger.makeLoggingEventBuilder(Level)` is a method a backend can override (**checked**: `javap` on `slf4j-api` 2.0.20). Today `InkwellLogger` does not, so SLF4J's default builder is used. Inkwell would return its own: one reusable object per thread that writes each key and value straight into the scratch.

Cost that remains: `addKeyValue(String, Object)` takes an `Object`, so `42` is boxed by the caller before Inkwell sees it. Small values come from the JVM's `Integer` cache, others allocate.

### Inkwell's typed fields

```java
Events.info(log).str("user", user).i64("order", 42).f64("price", 9.5).bool("gift", false).log("order placed");
```

| Method | Writes |
|---|---|
| `str(String, String)` | a JSON string |
| `i64(String, long)` | digits |
| `f64(String, double)` | the shortest digits that read back as the same double |
| `bool(String, boolean)` | `true` or `false` |
| `raw(String, byte[])` | bytes the caller states are valid JSON |
| `cause(Throwable)` | `error` and `stack` |

No `Object`, so nothing is boxed. When the level is off, `Events.info(log)` returns one shared object whose methods do nothing.

### Fields in a text line

A new pattern word, `%kv`, prints the fields as `key=value, key=value`, like `%X` prints the MDC. Without it a text line ignores fields.

## 8. The hot path, step by step

| Step | Technique | State |
|---|---|---|
| 1. `{"time":"` and the space for the date | copied with the prefix | **Design** |
| 2. `"level":"INFO","thread":"…","logger":"…"` | rendered once per thread, logger and level, kept in `LineCache`, copied with one `arraycopy` | **Checked**: `LineCache` does this for text today |
| 3. MDC fields | rendered as JSON in `ThreadContext.withMdc`, when the MDC changes | **Checked**: the text form is built there today |
| 4. `,"order":` | the escaped, quoted key is cached by the identity of the key `String`, in a 256-slot table | **Checked**: `RecordWriter.templates` caches message templates this way |
| 5. a `long` value | the existing digit writer in `MessageTemplate` | **Checked** |
| 6. a `double` value | a shortest-digits writer that allocates nothing | **Design**, the largest unknown. `Double.toString` allocates a `String` |
| 7. a string value, and the message | copy, then scan wide | **Measured**, section 9 |
| 8. the date | written after the stripe space is claimed | **Checked**: `PatternLayout.stamp` |
| 9. `}\n`, claim, copy, commit | unchanged | **Checked** |

**The size bound.** Before formatting, today's code computes the largest size the record can need. For JSON the bound of a string is its length, on the assumption that nothing needs escaping. When the scan does find something, the slow path computes the exact escaped size and takes a larger array if the scratch is too small. The common case pays nothing for the rare one.

**The slow path of a string.** From the first byte that needs it: `"` becomes `\"`, `\` becomes `\\`, a control character becomes `\n`, `\t` or `\u00XX`, and a character above 127 is written as UTF-8. A lone surrogate is written as `\uXXXX`, so the line stays valid.

## 9. The string scan, measured

A string value needs two things: its bytes in the scratch, and the knowledge that none of them is a control character, a `"`, a `\` or non-ASCII. Four ways to get both were compared, on a string with nothing to escape, which is the common case.

| Way | What it does |
|---|---|
| Character by character | One loop: check each `char`, store it as a byte. Today's `textOf` extended with the JSON checks |
| Copy, then byte by byte | `String.getBytes(int, int, byte[], int)`, then one byte per step |
| Copy, then 8 bytes at a time | The same copy, then one `long` per step, tested with bit arithmetic. Plain Java |
| Copy, then 16 bytes at a time | The same copy, then one vector per step with `jdk.incubator.vector` |

**Measured**, nanoseconds per string, lower is better. Apple M5, JDK 25.0.4, JMH 1.37, one fork, 5 iterations of 1 second, load 4 to 5. The vector width the JVM chose was 128 bits.

| String length | Character by character | Copy, byte by byte | Copy, 8 at a time | Copy, 16 at a time | The copy alone |
|---|---|---|---|---|---|
| 16 | 6.84 | 7.49 | 4.19 | 3.51 | 1.61 |
| 64 | 23.21 | 19.63 | 11.18 | 4.83 | 1.92 |
| 256 | 90.06 | 72.19 | 38.10 | 11.42 | 3.96 |

Against "character by character":

| String length | 8 at a time | 16 at a time |
|---|---|---|
| 16 | 1.6x | 1.9x |
| 64 | 2.1x | 4.8x |
| 256 | 2.4x | 7.9x |

Source and raw output: `bench/experiments/escape-scan/` and `bench/results/design-escape-scan.txt`. Before timing, the experiment checks that all four ways reject each of `"`, `\`, a line feed, `0x1f` and `é` at every position of the string, and accept the clean string.

What this does and does not show:

- **It shows** that the copy is nearly free and the check is the cost, and that the check gets faster in proportion to how many bytes one step covers.
- **Scale** (**calculated**): the calling thread spends about 61 ns of CPU per text line at one thread (**measured**: lab notebook, 0.061 s per million). One 64-character string costs 23 ns the slow way, 11 ns at 8 bytes a step, 5 ns at 16.
- **It does not show** the gain inside a real log call. A loop measured alone has the whole CPU to itself. The number that counts is caller CPU per line before and after, with `bench/ab.py`.
- **It does not cover** x86. A CPU with 256-bit or 512-bit vectors covers 32 or 64 bytes per step. Not measured.
- **One fork, a loaded laptop.** The ratios are large against the error bars. The single values are not precise.

The 8-bytes-at-a-time test, for one `long` `x` read from the scratch:

```java
var quote = x ^ (ONES * '"');
var slash = x ^ (ONES * '\\');
var bad = (x & HIGH)
        | ((x - ONES * 0x20) & ~x & HIGH)
        | ((quote - ONES) & ~quote & HIGH)
        | ((slash - ONES) & ~slash & HIGH);
```

`ONES` is `0x0101010101010101L` and `HIGH` is `0x8080808080808080L`. `bad` is zero exactly when none of the 8 bytes is above 127, below 32, a `"` or a `\`.

## 10. Vectors: default, optional, never required

| Level | Needs | Used when |
|---|---|---|
| 8 bytes at a time | nothing | always available. The default |
| 16 or more bytes at a time | the JVM started with `--add-modules jdk.incubator.vector` | the module is present and `inkwell.json.vector` is not `off` |

- **The vector API is an incubator module in JDK 25** (**checked**: `java --list-modules` lists `jdk.incubator.vector`; the experiment needed the flag to compile and to run). A library can not turn it on for its user.
- **Isolation.** The vector code lives in one class that nothing else names. A small loader asks the boot layer for the module and loads that class only when it is there. Without the flag Inkwell behaves exactly as a build with no vector code.
- **The risk.** An incubator API may change between JDK releases. The class is compiled against one release and may fail to link on another. The loader catches that, reports it once, and falls back to 8 bytes at a time.
- **Both levels must agree.** One test feeds every byte value at every position through the scalar, the 8-byte and the vector check and compares the three.

## 11. Configuration

| Property | Default | Meaning |
|---|---|---|
| `inkwell.format` | `text` | `text` uses `inkwell.pattern`. `json` writes JSON lines and ignores the pattern |
| `inkwell.json.time` | `iso` | `iso` writes `"2026-12-09T10:15:02.118+02:00"`. `epochMillis` writes a number |
| `inkwell.json.vector` | `auto` | `auto` uses vectors when the JVM has the module. `off` never does |

`InkwellConfig.builder().json()` and `.jsonTime(...)` set the same in code.

## 12. Hazards and how each is handled

| Hazard | Handling |
|---|---|
| A string holds characters above 255. `getBytes(int, int, byte[], int)` keeps only the low byte of each `char` | The string is checked for such characters before the copy is trusted, as the experiment does. A hit takes the slow path, which encodes UTF-8 |
| The reusable event is kept and used later, or on another thread | The event records its thread and a sequence number. A call that does not match throws `IllegalStateException` with the reason |
| A field value's `toString()` logs, so one event starts inside another | The thread keeps a depth counter. A nested event gets a fresh object, the rare case that allocates |
| A caller adds fields and never calls `log()` | The next event on that thread starts by resetting the scratch position. The half-built line is dropped |
| `raw(...)` is given bytes that are not valid JSON | Not checked. The method's name and documentation say so |
| The 8-byte check reads past the end of the string | The loop stops at the last full 8 bytes. The rest is checked byte by byte |
| The line exceeds half a stripe | Cut as today, and then closed with `"}` so the line stays valid JSON. A `truncated` field is added |
| A text reader of the log, such as the crash test's line checker, sees JSON | The checker gets a JSON mode. The gate stays: every line parses, counts match, no gap and no duplicate per thread |

## 13. Proving it

Correctness, before any speed number:

1. **Every line parses.** A test writes fields built from random strings over all of Unicode, including control characters, quotes, backslashes and lone surrogates, and reads each line back with a JSON parser from another library. The values must be equal.
2. **The three checks agree**, as in section 10.
3. **The benchmark gate in JSON mode.** Line count, order per thread and no duplicates, on parsed lines.
4. **The kill test in JSON mode.** A recovered ring yields valid lines.

Speed, with the method of the [lab notebook](../benchmarks/lab-notebook.md): two builds alternating for 5 rounds, medians, ranges and a rank-sum p-value.

| Question | Measurement |
|---|---|
| Does JSON cost more than text? | Caller CPU per line, same content, `text` against `json` |
| Does the typed API remove the allocation? | Bytes per call, `log.info("…{}…", long)` against `Events.info(log).i64(…)`. Expected 24 against 0 |
| Does the 8-byte check help in a real call? | Caller CPU per line with the character loop against the 8-byte check, for lines with one 16, 64 and 256 character string |
| Does the vector check help beyond that? | The same, with the flag on |
| How does it compare? | The same lines through Logback and Log4j2 with their JSON layouts. Which layouts, and whether their output can be made byte-comparable, is not checked yet |

A change that stays inside the noise is reverted, as lever 15 was.

## 14. Alternatives considered

| Alternative | Why not |
|---|---|
| The caller stores typed values in the ring and the drainer builds the JSON | **Measured** for text: formatting on the caller beat binary records formatted by the drainer by 58% to 67% at 4 to 16 threads, because one drainer then formats for everyone (lab notebook). It was faster at 1 thread. Possible later as a mode for callers that need the shortest call |
| A JSON library on the calling thread | General libraries build through objects, generators and buffers of their own. The goal is 0 bytes per call into a buffer Inkwell already owns |
| One character at a time, as today | **Measured** 1.6x to 2.4x slower than 8 bytes at a time on the scan alone |
| Vectors required | A library can not add a JVM flag for its user. Without the flag it would not start |
| Always escape into a bound of six bytes per character | Sizes the scratch for a case that almost never happens, and a longer bound means more lines take the "too large for the scratch" path |
| Escape on the drainer | The same single-thread limit as formatting on the drainer |
| A field API on the logger factory instead of on events | Fields fixed per logger are a different feature. Possible later |

## 15. What is decided and what is open

Proposed, to be decided by the project owner:

- **JSON is built on the calling thread**, into the scratch.
- **Text stays the default.**
- **Two APIs**: SLF4J's fluent calls, and typed methods without boxing.
- **8 bytes at a time is the default check.** Vectors are optional and never required.
- **Flat fields, fixed names and fixed order** in the first version.

Open:

- **The name and shape of the typed API.** `Events.info(log).i64(...)` is a placeholder. A method on a public Inkwell logger type would read better and ties calling code to Inkwell more.
- **Doubles.** Writing the shortest digits without allocating needs its own algorithm. The first version could ship without `f64` and accept the allocation of `Double.toString` through `addKeyValue`.
- **Whether to ship the vector class at all in the first version.** The gain is measured on the scan alone. If the 8-byte check already takes the scan out of the profile of a real call, the vector class is risk for no gain.
- **Field names.** Fixed, or a property per name for teams with an existing schema.
- **`epochMillis` or `iso` as the default time.**
- **MDC as flat fields or under one `mdc` object.**

## 16. Build order

Each step ends in a test or a measurement, and the next does not start before it passes.

1. **The JSON writer on its own**: escape and write strings, longs and booleans into a `byte[]`. Proven by the round-trip test of section 13, with the scalar check only.
2. **The 8-byte check**, proven equal to the scalar one on every byte at every position.
3. **The JSON layout**: prefix, MDC, message. `inkwell.format=json` works for plain `log.info(...)` calls. Gate and kill test pass in JSON mode.
4. **Measure** text against JSON for the benchmark's line. Decide whether goal 4 holds.
5. **The per-thread event and SLF4J's fluent API.**
6. **The typed methods.** Measure bytes per call.
7. **`%kv` for text lines.**
8. **The vector class**, only if step 4's profile still shows the scan.
9. **Doubles.**

## 17. What was built and measured

Built: the JSON writer and the 8-byte check, the JSON layout, the per-thread event, SLF4J's fluent API, and the typed methods `str`, `i64`, `f64`, `bool`, `raw` and `cause`.

```properties
inkwell.format=json
inkwell.json.time=epochMillis
```

```java
Events.info(log).i64("order", 42).str("user", "alice").log("order placed");
```

```
{"time":1796789392780,"level":"INFO","thread":"worker-0","logger":"bench.Orders","order":42,"user":"alice","message":"order placed"}
```

### Correctness

- **Checked**: 26 new tests, 329 in total, all pass. They cover every byte value at every position through the 8-byte check, hard and random text as a value, a key, a message, a message argument and an MDC value, typed fields, the fluent API, exceptions, nested events, four threads, and a line larger than half a stripe, renamed, left-out and constant fields, and every configuration error.
- **Checked**: every example line in [JSON lines](../configuration.md#json-lines) was printed by Inkwell with that configuration.
- **Checked**: Python's `json` module parsed all 200,000 lines of one run of the comparison harness.

### The calling thread

**Measured**: CPU time of the calling thread per line and bytes allocated per line. One thread, 10,000,000 lines after a warm-up of the same size, sink `discard`, 5 rounds alternating, a fresh JVM per run. Apple M5, JDK 25.0.4, load 7 to 8. Raw output: `bench/results/json-caller-cpu.txt`.

| Call | CPU per line, median (range) | Bytes per line |
|---|---|---|
| Text: `log.info("order {} placed by {}", n, "alice")` | 69.9 ns (57.3-82.8) | 24 |
| JSON, typed: `Events.info(log).i64(...).str(...).log(...)`, time in milliseconds | 49.1 ns (46.9-51.2) | 0 |
| JSON, typed, time as ISO text | 52.3 ns (50.3-53.9) | 0 |
| JSON, SLF4J fluent: `log.atInfo().addKeyValue(...)` | 58.1 ns (56.8-70.9) | 24 |
| JSON, plain: `log.info("order {} placed by {}", n, "alice")` | 61.8 ns (60.1-64.9) | 24 |

- **Goal 2 holds for the typed methods**: 0 bytes per line. The 24 bytes of the other calls are the `Long` that the caller boxes before Inkwell sees it.
- **Goal 4 holds on this machine**: the typed JSON call costs less CPU than the text call with the same data. The text range is wide, so the size of the gap is not established.

Where the 49 ns go, each piece timed alone in a loop (**measured**, not additive with certainty): formatting 15 ns, reading the clock 8.7 ns, claim and commit 7 ns, the time stamp 3 ns, the copy into the ring 3 ns, the thread lookup 1.4 ns. About 10 ns are not attributed.

### What was tried on the way

| Change | Result |
|---|---|
| Time stamp: the digits of the second stay in the thread's prefix, and only the three millisecond digits are written per call | kept. With the next row: about 64 ns to about 48 ns per line. A profile had put 35% of the caller's samples on the loop that wrote 13 digits |
| Numbers written two digits per step, with `int` arithmetic below 100,000,000 | kept. The profile had put about 20% of the samples on the old digit loop |
| A hand-written loop in place of `System.arraycopy` for arrays of up to 16 bytes | reverted. Formatting alone went from 15 ns to 17 ns |

### Against zerolog

**Measured**: lines per second written to a file, in millions. 2,000,000 lines per run, one warm-up and 5 measured runs, median. Every run was checked by counting the lines in the file. Load 7 to 11. Raw output: `bench/results/json-versus-zerolog.txt`. The harness that produced it is not in this repository yet.

| Setup | 1 thread | 4 threads | 8 threads |
|---|---|---|---|
| Inkwell, JSON, heap ring | 16.70 | 16.73 | 17.27 |
| Inkwell, JSON, mapped ring | 16.60 | 17.76 | 18.24 |
| Inkwell, text, heap ring | 12.50 | 15.09 | 17.10 |
| zerolog, 64 KiB buffer behind a mutex | 9.38 | 5.34 | 4.68 |
| zerolog, 1 MiB buffer behind a mutex | 9.80 | 5.40 | 4.65 |
| zerolog, lines handed to a goroutine over a channel | 3.48 | 3.27 | 2.96 |
| zerolog, writing straight to the file | 0.39 | 0.27 | 0.27 |

Inkwell JSON on the heap ring against the fastest zerolog setup of each column: 1.7x, 3.1x and 3.7x.

What the comparison is and is not:

- **Two whole stacks**, the JVM and Go, not two algorithms.
- **Different designs.** zerolog writes on the calling goroutine. Inkwell hands the line to a background thread and uses one more core.
- **Different lines.** Inkwell's line is 139 bytes and carries the thread and the logger name. zerolog's carries neither and is shorter.
- **zerolog's setups are the harness's**, not tuned by a zerolog user. Its diode writer was left out because it drops lines.
- **Medians of 5 on a loaded laptop**, with no ranges printed by the harness.

### Configuration

Added after the first measurements: field names, left-out fields, the level case and constant fields. All of them are resolved into the per-thread prefix and the cached keys at startup. Reference: [JSON lines](../configuration.md#json-lines).

```properties
inkwell.json.level=lower
inkwell.json.omit=thread,logger
inkwell.json.name.time=@timestamp
inkwell.json.field.service=orders
```

**Measured**: the calling thread's CPU per line, as above, 5 rounds, load 7 to 10. Raw output: `bench/results/json-configured-versus-zerolog.txt`.

| Configuration | CPU per line, median (range) | Bytes per line |
|---|---|---|
| Defaults | 50.5 ns (48.6-53.6) | 0 |
| Thread and logger left out, level in lower case | 50.2 ns (49.0-60.5) | 0 |
| Text, for reference | 69.8 ns (57.2-99.3) | 24 |

The defaults measured 49.1 ns before the configuration was added. The difference is inside both ranges.

With thread and logger left out and the level in lower case, Inkwell's line has the same fields as zerolog's line in this harness:

```
{"time":1796790453992,"level":"info","order":10000000,"user":"alice","message":"order placed"}
```

**Measured**, lines per second to a file, in millions, as above:

| Setup | 1 thread | 4 threads | 8 threads |
|---|---|---|---|
| Inkwell, JSON, defaults | 15.46 | 16.22 | 18.24 |
| Inkwell, JSON, the same fields as zerolog | 19.86 | 16.01 | 17.84 |
| zerolog, 64 KiB buffer behind a mutex | 9.05 | 5.28 | 4.74 |
| zerolog, 1 MiB buffer behind a mutex | 9.08 | 5.22 | 4.69 |

Same fields against zerolog's faster setup per column: 2.2x, 3.0x and 3.8x. The other limits of the comparison above still apply.

### Where the build differs from this design

| Design | Build |
|---|---|
| The MDC is rendered as JSON when it changes | It is rendered with the prefix, the first time a line is logged after the change. Same count of renderings, less code |
| A line beyond half a stripe is cut and closed, with a `truncated` field | The whole line is replaced by a short valid one that carries `truncated` and the size. Cutting inside an escape would have needed more care than the case is worth |
| An event that is never logged is reset by the next one | The next event can not tell it from an event that is still open around a nested call, so it gets its own buffer. After 1,000 such events in a row the open one is taken as abandoned and reused |
| `f64` allocates nothing | Whole numbers below 2^53 allocate nothing. Others go through `Double.toString` |
| Field names are fixed in the first version | Names, left-out fields, the level case and constant fields are configurable. They cost nothing per call, measured above |
| `message` comes before `error` and `stack` | `message` is the last field. A call's fields come before both |
| A message argument keeps every character | A lone surrogate in a message argument becomes `?`, as in text mode, because arguments are encoded as UTF-8 first. A typed `str` value keeps it as `\uXXXX` |

### What is left

- `%kv` for text lines. Today a text line gets fields only through SLF4J's own event builder, which puts `key=value` in front of the message and boxes numbers (**checked** by running it).
- The vector class. The 8-byte check does not show in the caller's profile any more, so there is no measurement that asks for it.
- A writer for doubles that allocates nothing.
- The two largest remaining costs are outside the JSON path: reading the clock, 8.7 ns, and the about 10 ns that are not attributed. A coarser clock would change how lines of different threads are ordered. That is a design decision of its own.
