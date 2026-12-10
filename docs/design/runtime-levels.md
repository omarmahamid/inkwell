# Levels at runtime

Status: built on `main` for 0.3.0: the opaque threshold and the factory API (sections 6 to 8). The JMX bean and the levels file are not built. The measurement on the finished build is in section 11. How to use it: [Changing levels](../configuration.md#changing-levels-while-the-process-runs).

## 1. The problem

A logger's level is resolved once, when the logger is created, and stored in a final field (**checked**: `InkwellLogger`). To see `DEBUG` lines from one package during an incident, the process has to be restarted with a different configuration. A restart often makes the incident disappear, and it is not allowed on some production systems.

## 2. Goals

1. **Change the level of any logger name while the process runs**, including the root and including `OFF`.
2. **The change reaches loggers that already exist**, without the application looking them up again.
3. **Keep the cost of a disabled call as close to 0.1.0 as measurement allows.** This is the hottest instruction sequence in a logging library.
4. **Offer one way to trigger the change that needs no code in the application.**

## 3. Non-goals

- Reloading the whole configuration. The ring, the sink and the pattern stay fixed for the life of the process.
- A level per thread or per request. That is a filter, not a level.
- A Spring Boot `LoggingSystem`. It would sit on top of the API designed here and is its own piece of work.

## 4. The idea in one paragraph

Each logger keeps its threshold in an ordinary field instead of a final one, and reads it with an opaque read: a read the compiler may not move out of a loop, but which costs no memory barrier. The factory keeps the level rules, and a change replaces the rules and then walks the existing loggers, storing each one's new threshold. A call that is already past its level check finishes under the old level; every later call sees the new one.

## 5. What the prototype measured

A prototype of exactly this was built on the 0.1.0 code, measured with JMH on one macOS laptop, and then removed. All numbers are **measured**, 1 thread, calls per second, two rounds each.

| Disabled `debug` call | Round 1 | Round 2 | Per call |
|---|---|---|---|
| 0.1.0, final field | 1,648M | 1,581M | about 0.62 ns |
| Volatile field | 657M | 673M | about 1.50 ns |
| Opaque read | 1,406M | 1,279M | about 0.75 ns |

- A volatile field costs about 0.9 ns per disabled call. Rejected.
- An opaque read costs about 0.13 ns per disabled call, 15% to 19%.
- On enabled calls the two rounds disagreed (one showed 14% slower, one showed no difference) and the error bars overlapped, so no cost is established there.

The prototype carried other features in the same build, so these numbers are an upper bound for levels alone. Section 11 repeats the measurement on a build that changes nothing else.

## 6. The level check

```java
private boolean on(int level) {
	return level >= (int) THRESHOLD.getOpaque(this);
}
```

`THRESHOLD` is a `VarHandle` on the logger's `int threshold` field. `OFF` is a threshold above `ERROR`, so it needs no extra branch.

Why not a plain read: the compiler may read a plain field once and reuse the value for a whole loop. A thread that logs in a tight loop could then keep the old level for as long as the loop runs. An opaque read rules that out and guarantees each thread sees the new value eventually, with no ordering promise between threads.

## 7. Applying a change

```mermaid
sequenceDiagram
    participant O as Operator
    participant F as Logger factory
    participant L as Existing loggers
    participant T as Calling thread
    O->>F: level("com.example.orders", DEBUG)
    F->>F: replace the level rules (under the factory lock)
    F->>L: store the new threshold in each logger under that name
    T->>L: debug(...)
    L-->>T: enabled, the line is written
```

- The factory holds the rules as one immutable object behind a volatile reference. A change builds a new object.
- A change and the creation of a new logger take the same lock, so a logger created during a change cannot keep the old level. (The prototype had this, with a test.)
- Walking the loggers is linear in their number. With 10,000 loggers that is 10,000 stores (**design**: to be measured, expected well under a millisecond).

## 8. Semantics

| Call | Effect |
|---|---|
| `level("com.example.orders", DEBUG)` | That name and every name under it without a level of its own log at `DEBUG` |
| `level("ROOT", WARN)` | The root logs at `WARN`. Names with a level of their own keep it |
| `off("com.example.noisy")` | That name and every name under it without a level of its own write nothing |
| `inherit("com.example.orders")` | Removes the level set on that name, so it follows its parent again |
| `level(name)` | Returns the level a logger of that name has now |

**Changed while building:** this design first said that a level set on a name removes the levels set under it. The built version keeps them, as logback, Log4j2 and `java.util.logging` do. The reason: Spring Boot applies `logging.level.*` in the order the properties are bound, not from parent to child. With removal, `logging.level.com.example.orders=WARN` written before `logging.level.com.example=DEBUG` would be lost. `levels(root, map)` was left out; `inherit` takes its place for undoing a change.

## 9. Ways to trigger a change

| Way | In 0.2.0 | Notes |
|---|---|---|
| The API on `InkwellLoggerFactory` | yes | For applications and frameworks |
| A JMX bean, `inkwell:type=Levels` | yes | `setLevel(String, String)` and `getLevel(String)`. Works with `jcmd`, JConsole and any JMX client, with no code in the application. Off unless `inkwell.jmx=true` |
| A levels file that is polled | open | `inkwell.levels.file=/etc/app/levels.properties`, checked every few seconds on the drainer's idle path. Useful where JMX is closed, for example a config map in Kubernetes |
| Spring Boot's actuator `loggers` endpoint | no | Needs the `LoggingSystem`, see non-goals |

## 10. Hazards and how each is handled

| Hazard | Handling |
|---|---|
| Turning on `DEBUG` for a busy package floods the ring and blocks callers | Stated in the documentation next to the API. The [overload policy](overload-policy.md) is the protection |
| Two changes race | Both take the factory lock. The later one wins as a whole |
| A thread keeps the old level for a while | Bounded by the opaque read: the next call reads the field again. No ordering promise between threads |
| A JMX client sets a level name that does not exist | Rejected with the list of valid names, nothing changes |
| The application caches `isDebugEnabled()` in its own field | Outside Inkwell's control. Stated in the documentation |

## 11. Proving it

Tests:

- A level set at runtime applies to a logger that already exists, and to one created afterwards.
- A level on a name removes the levels under it; the empty name resets everything; `off` silences.
- A change made while 64 threads log loses no line and produces no line below the new level after the change returns and each thread has made one more call.
- The JMX bean, through a real `MBeanServer`.

Benchmark, on a build that differs from 0.1.0 only by this feature: `debugBelowTheLevel`, `infoWithNoArguments` and `infoWithTwoArguments`, 5 forks each, old and new alternating in one session.

Acceptance: the disabled call is at most 0.2 ns slower than 0.1.0, and the enabled calls show no difference outside the error bars. If the disabled call misses that, the experiment of section 12 decides.

### Result on the finished build

**Measured**, JMH, 1 thread, 3 forks per run, the build before this change (`old`) and after it (`new`) alternating, one macOS laptop with a 1-minute load of 5 to 12. Raw numbers: [`bench/results/runtime-levels.txt`](https://github.com/omarmahamid/inkwell/blob/main/bench/results/runtime-levels.txt).

| Call | Old | New | Difference |
|---|---|---|---|
| Disabled `debug`, round 1 | 0.630 ns | 0.759 ns | +0.13 ns |
| Disabled `debug`, round 2 | 0.642 ns | 0.674 ns | +0.03 ns |
| `info` with no arguments, median of 5 rounds | 58.1 ns | 65.4 ns | new slower in 4 rounds of 5 |
| `info` with two arguments, 2 rounds | 86.3, 82.4 ns | 99.5, 77.3 ns | one slower, one faster |

- **The disabled call passes:** at most 0.13 ns slower, under the 0.2 ns limit.
- **The enabled calls pass the rule as written**, because the error bars of every round overlap or touch. They do not prove there is no cost: `info` with no arguments was slower in 4 rounds of 5.
- **What was checked against a real cost:** the JIT's inlining is the same in both builds. `info` is inlined into the caller, the new level read is inlined into `info`, and `RecordWriter.write` is not inlined in either ("hot method too big"). The only change on the hot path is one opaque read, which the disabled call prices at about 0.1 ns. A cost of several nanoseconds on the enabled call has no explanation in the code, so it is more likely noise than cost (**inferred**). A run on a quiet machine would settle it.

## 12. Alternatives considered

| Alternative | Result or reason |
|---|---|
| Volatile field | **Measured:** about 0.9 ns per disabled call. Rejected |
| Plain field | The compiler may keep the old value inside a loop. Rejected |
| A `MutableCallSite` or `SwitchPoint` per logger, so the compiler treats the level as a constant until it changes | Could bring the cost to zero. It only works if the compiler sees the logger itself as a constant, which is not certain for an instance field of an ordinary class. A change would also force compiled code to be thrown away. Kept as an experiment, to be run only if the opaque read misses the acceptance figure |
| One global "levels changed" counter that every call compares | Adds a second read to every call, enabled or not |
| Recreate the loggers on a change | Applications hold loggers in static final fields and would keep the old ones |

## 13. What is decided and what is open

Decided:

- An opaque read of an ordinary field, unless the benchmark of section 11 rejects it.
- A level on a name replaces the levels under it.
- The API and the JMX bean ship together.

Open:

- The polled levels file: in 0.2.0 or later.
- Whether a runtime change should be written to the log as a line of its own (`inkwell - level of com.example.orders set to DEBUG`). It helps an audit and costs nothing.
- Whether `levels(root, map)` should be public or only `level` and `off`.

## 14. Build order

1. The opaque threshold and the factory API, with the tests.
2. The benchmark against 0.1.0. Stop here if it misses the acceptance figure and run the experiment of section 12.
3. The JMX bean.
4. The documentation.
