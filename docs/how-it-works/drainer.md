# The drainer

The drainer is the one thread that reads the ring. It has three jobs: put lines from all stripes back into time order, write them to the sink in batches, and give the space back.

## Why order has to be rebuilt

Each stripe is in order on its own. Across stripes there is no order: thread A's line from 09:15:02,118 sits in stripe 3 and thread B's line from 09:15:02,117 sits in stripe 7.

The drainer fixes this by always taking the record with the smallest timestamp among the first unread record of every stripe. This is a k-way merge.

```mermaid
flowchart LR
    subgraph stripes["First unread record of each stripe"]
        S0["stripe 0: 09:15:02,118"]
        S1["stripe 1: 09:15:02,117"]
        S2["stripe 2: empty"]
        S3["stripe 3: 09:15:02,121"]
    end
    S0 --> H
    S1 --> H
    S3 --> H
    H["min-heap ordered by timestamp"] -- "smallest: stripe 1" --> B["batch buffer"]
    B --> K["sink"]
```

## The ordering window

There is a catch. When the drainer looks, a thread in stripe 2 may be about to commit a record with an earlier timestamp than anything in the heap. If the drainer wrote the others first, that record would come out late.

So a record is only eligible once it is older than the ordering window, 0.25 ms by default:

```java
var watermark = stopping ? Long.MAX_VALUE : this.clock.now() - this.windowNanos;
```

```java
var timestamp = this.segment.get(ValueLayout.JAVA_LONG, record + RecordLayout.TIMESTAMP);
return timestamp > watermark ? NOT_READY : timestamp;
```

Any thread that read the clock more than 0.25 ms ago has, in the normal case, finished its copy and committed. The window is a bet on that. A thread that is descheduled for longer between reading the clock and committing can still produce a line that comes out late.

Measured: at most 0.002% of lines had a timestamp earlier than the line before them. The largest backward step was 37 to 77 ms at 64 threads on 10 cores, where threads do get descheduled for that long.

The window was 1 ms at first. Shortening it to 0.25 ms raised 1-thread throughput by 36% on the discard sink and 60% on the file sink, because a fast single thread could fill its stripe with records that were still too young to drain.

## One cycle

```java
private int cycle(boolean stopping) throws IOException {
    var watermark = stopping ? Long.MAX_VALUE : this.clock.now() - this.windowNanos;
    var advanced = false;
    var size = 0;
    for (var s = 0; s < this.cursors.length; s++) {
        var before = this.cursors[s];
        var timestamp = readyHead(s, watermark);
        advanced |= this.cursors[s] != before;
        if (timestamp != NOT_READY) {
            size = push(size, timestamp, s);
        }
    }
    var count = 0;
    while (size > 0 && count < CYCLE_BUDGET) {
        var stripe = this.heapStripes[0];
        emit(stripe);
        count++;
        var timestamp = readyHead(stripe, watermark);
        if (timestamp == NOT_READY) {
            size--;
            this.heapTimestamps[0] = this.heapTimestamps[size];
            this.heapStripes[0] = this.heapStripes[size];
        } else {
            this.heapTimestamps[0] = timestamp;
        }
        siftDown(size);
    }
    if (count == 0) {
        return advanced ? 1 : 0;
    }
    if (this.batchLength >= FLUSH_BYTES || System.nanoTime() - this.firstUnflushedAt >= FLUSH_NANOS) {
        flush();
    }
    return count;
}
```

1. **Fix the watermark** for this cycle.
2. **Build the heap.** For each stripe, look at the record at the drainer's cursor. If it is committed and older than the watermark, push its timestamp.
3. **Merge.** Take the smallest, copy its text to the batch, advance that stripe's cursor, look at that stripe's next record, and repair the heap. Repeat for up to 65,536 records.
4. **Flush** when the batch holds 64 KiB or the oldest line in it has waited 1 ms.

The heap is two plain arrays, `long[] heapTimestamps` and `int[] heapStripes`. Nothing is allocated per record.

## What "ready" means

```java
private long readyHead(int stripe, long watermark) {
    while (true) {
        var record = this.ring.recordAt(stripe, this.cursors[stripe]);
        var length = this.ring.lengthAt(record);
        if (length <= 0) {
            return NOT_READY;
        }
        if (this.segment.get(ValueLayout.JAVA_BYTE, record + RecordLayout.KIND) == Ring.KIND_PAD) {
            this.cursors[stripe] += length;
            continue;
        }
        var timestamp = this.segment.get(ValueLayout.JAVA_LONG, record + RecordLayout.TIMESTAMP);
        return timestamp > watermark ? NOT_READY : timestamp;
    }
}
```

- Length `0`: nothing there.
- Length negative: a caller is still filling it. The drainer waits. It does not skip ahead, because that would break the stripe's order.
- Pad record: skipped.
- Committed but too young: not yet.

## Flushing and releasing

```java
private void flush() throws IOException {
    writeBatch();
    for (var s = 0; s < this.cursors.length; s++) {
        if (this.released[s] != this.cursors[s]) {
            this.ring.release(s, this.released[s], this.cursors[s]);
            this.released[s] = this.cursors[s];
        }
    }
}
```

The batch is written to the sink first. Only then is the ring space released. If the process dies between the two, the lines are in the sink and still in the ring, and recovery writes them a second time. That is why delivery after a crash is at least once, never zero times.

## Idling

When a cycle finds nothing, the drainer flushes what it has and backs off in three stages:

| Idle cycles so far | What it does |
|---|---|
| under 100 | `Thread.onSpinWait()` |
| 100 to 199 | `Thread.yield()` |
| 200 and more | Sleeps 0.1 ms |

So an idle Inkwell wakes up to 10,000 times a second. A change to make it sleep sooner was measured and made no difference to latency, so it was not kept.

## Stopping

`stop()` sets a flag. The drainer then sets the watermark to infinity, so the window no longer holds anything back, drains until every stripe's cursor equals its tail, flushes, and closes the sink.

## Limits of one drainer

All lines pass through one thread and one sink. Sustained throughput cannot exceed what that thread can copy and the sink can take. In the measurements the limit was the one calling thread at 1 thread, the CPU the loaded machine had left at 4 and 16 threads, and callers waiting on shared stripes at 64 threads. The first is measured, the other two are partly inferred.
