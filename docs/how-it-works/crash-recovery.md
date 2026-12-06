# Crash recovery

An asynchronous logger has a window in which a line has been accepted from the caller but is not yet in the file. If the process is killed in that window, those lines are gone, and they are usually the ones that explain the crash.

With a mapped ring, Inkwell closes that window for process death.

## Why a mapped file survives a kill

A memory-mapped file is memory that the operating system backs with a file. When a calling thread copies a line into the ring, the bytes are in the operating system's page cache at once. They no longer belong to the Java process.

If the process is killed, even with `SIGKILL`, the operating system still holds those pages and writes them to the file.

| Event | Lines in the ring |
|---|---|
| The JVM exits or crashes, `kill -9`, out-of-memory kill | Survive |
| The machine loses power or the kernel crashes | Can be lost. Inkwell does not call `force()` on the ring. |

## What happens at startup

```mermaid
flowchart TD
    A["open the ring file"] --> B{"magic number present<br/>and clean flag = 0?"}
    B -- "no: first run or clean stop" --> F
    B -- yes --> C{"same stripe count<br/>and stripe size?"}
    C -- "no" --> F
    C -- yes --> D["for each stripe, walk from head to tail"]
    D --> E["write every committed log record to the sink"]
    E --> F["reset the ring, write a fresh header"]
    F --> G["start the drainer, accept new lines"]
```

The header's clean flag is set to `0` when a run starts and to `1` only by `stop()`. A ring file that still says `0` at startup was left by a run that did not stop cleanly.

## The recovery walk

```java
for (var s = 0; s < ring.stripes(); s++) {
    var position = ring.head(s);
    var tail = ring.tail(s);
    while (position < tail) {
        var record = ring.recordAt(s, position);
        var size = ring.lengthAt(record);
        if (size == 0) {
            position += 8;
            continue;
        }
        if (size < 0) {
            position += -size;
            continue;
        }
        if (segment.get(ValueLayout.JAVA_BYTE, record + RecordLayout.KIND) == Ring.KIND_LOG) {
            var textLength = segment.get(ValueLayout.JAVA_INT, record + RecordLayout.TEXT_LENGTH);
            ...
            recovered++;
        }
        position += size;
    }
}
```

For each stripe it reads from `head`, the last position known to be in the sink, to `tail`, the last position claimed.

| Length found | Meaning | Action |
|---|---|---|
| positive | Committed. The caller's `logger.info` had returned, or was about to. | Written to the sink |
| negative | Claimed, the copy was not finished when the process died | Skipped, using the claimed size |
| zero | Already written and zeroed by the drainer | Skipped, 8 bytes at a time |

## What is guaranteed

- **Every line whose call returned is written,** either by the first run or by recovery.
- **A line can appear twice.** The drainer writes a batch to the sink and then moves `head`. A kill between those two steps leaves lines that are both in the sink and still in the ring. Delivery is at least once.
- **Recovered lines are in order per thread, not across threads.** Recovery replays one stripe after another and does not merge by timestamp.
- **A half-copied line is never written.** It still has a negative length.

## How it was tested

`bench/kill-test.sh` runs this loop:

1. A child JVM logs from 8 threads at full speed into a mapped ring and a file sink. Each thread records the sequence number of its last returned call in a separate mapped file.
2. The parent kills the child with `SIGKILL` after 200 to 1,500 ms.
3. A second JVM opens the same ring, recovers into a second file and stops cleanly.
4. The check: every sequence number whose call returned must be in one of the two files, and each file must be in per-thread order.

Result on the current build: 20 of 20 iterations passed. In every iteration the first file was short by 3,346 to 101,205 lines and recovery supplied them, so the test would have failed all 20 times without recovery.

This was run on macOS only, with 20 iterations. It has not been run on Linux.

## Using it

```java
Inkwell.configure(InkwellConfig.builder()
        .ring(RingKind.MAPPED)
        .ringFile(Path.of("/var/run/app/inkwell-ring.bin"))
        .sink(Sinks.file(Path.of("/var/log/app/application.log")))
        .build());
```

- Use the same ring file path on every start, or there is nothing to recover from.
- Use one ring file per process.
- Keep the stripe count and stripe size the same between runs. If they differ, the old ring is discarded without recovery.
- On a container platform, put the ring file on a volume that outlives the container, or recovery never sees it.

## The cost

Measured: the mapped ring and the heap ring were inside the noise of each other on throughput. Crash safety did not cost measurable speed on this machine.
