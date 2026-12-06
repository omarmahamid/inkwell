# The life of one log call

This page follows one call, `logger.info("order {} placed by {}", 42L, "alice")`, from your thread to the file. The later pages go into each part.

## The parts

| Part | Class | Runs on | Job |
|---|---|---|---|
| Logger | `InkwellLogger` | calling thread | Level check, then hands the call to the writer |
| Writer | `RecordWriter` | calling thread | Formats the line, claims space, copies, commits |
| Layout | `PatternLayout`, `MessageTemplate`, `LineCache`, `DateCache` | calling thread | Turn the call into text bytes |
| Ring | `Ring`, `SpaceWaiters` | shared | The memory between callers and the drainer |
| Drainer | `Drainer` | one background thread | Merges stripes by timestamp, batches, writes |
| Sink | `Sink` | drainer thread | The destination |
| Recovery | `Recovery` | startup | Writes out lines left by a killed process |

## The sequence

```mermaid
sequenceDiagram
    autonumber
    participant T as Calling thread
    participant S as Its stripe in the ring
    participant D as Drainer thread
    participant K as Sink

    T->>T: level check
    T->>T: format the full line into a private buffer
    T->>S: claim: compare-and-set on the stripe's tail
    S-->>T: these bytes are yours (length written negative)
    T->>T: read the clock, write the timestamp into the line
    T->>S: copy the line in
    T->>S: commit: write the length positive
    Note over T: the call returns here
    D->>S: is the record at my cursor committed and old enough?
    S-->>D: yes
    D->>D: pick the oldest record across all stripes, copy to the batch
    D->>K: write the batch (64 KiB or 1 ms)
    D->>S: release: zero the bytes, move head and clean, wake waiters
```

## What each step costs

1. **Level check.** One integer comparison. A call below the level stops here.
2. **Format.** The parts of the line that never change for this thread, logger and level are copied from a per-thread cache in one copy. Only the message and the date are produced fresh. See [Formatting on the calling thread](formatting.md).
3. **Claim.** One compare-and-set on a counter that only threads of the same stripe touch. See [The ring and its stripes](ring.md).
4. **Timestamp.** Read after the claim, so the order of timestamps inside a stripe matches the order of the records.
5. **Copy and commit.** One copy into the ring, then one write that makes the record visible to the drainer.

Nothing in these steps takes a lock or makes a system call, as long as the stripe has room.

## What the caller waits for

Only one thing: space. If the stripe is full, the caller spins 16 times and then sleeps until the drainer frees space. This is the back-pressure that keeps Inkwell from dropping lines.

## The states of a record

Each record starts with a 4-byte length. That one field is the whole protocol between the callers and the drainer.

```mermaid
stateDiagram-v2
    direction LR
    [*] --> Free: bytes are zero
    Free --> Claimed: caller wins the compare-and-set,<br/>writes length negative
    Claimed --> Committed: caller copied the line,<br/>writes length positive
    Committed --> Free: drainer wrote it to the sink,<br/>zeroes the bytes
```

| Length field | State | Who may touch the bytes |
|---|---|---|
| `0` | Free | Nobody yet |
| negative | Claimed, being filled | The one caller that claimed it |
| positive | Committed | The drainer |

## Where the design spends its complexity

- **Callers do the formatting.** All calling threads format in parallel. The drainer only copies bytes. Compare this with [logback and Log4j2](compared.md), where one background thread formats every line.
- **Stripes remove the shared counter.** Threads in different stripes never write the same cache line.
- **Order is rebuilt afterwards.** Stripes break arrival order, so the drainer merges by timestamp. See [The drainer](drainer.md).
