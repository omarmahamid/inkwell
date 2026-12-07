# The ring and its stripes

The ring is the memory that calling threads write into and the drainer reads from. It is one `MemorySegment`, backed by either a Java `long[]` (heap ring) or a memory-mapped file (mapped ring). Both use the same code.

## Layout of the whole ring

```
offset 0                                                  4096
+---------------------------------------------------------+
| file header                                             |
|   0  magic            8 bytes   "INKWELL1"              |
|   8  stripe count     4 bytes                           |
|  16  stripe size      8 bytes                           |
|  24  clean shutdown   4 bytes   0 = running, 1 = clean  |
+---------------------------------------------------------+
| stripe 0 header    384 bytes  = tail | head | clean     |
| stripe 1 header    384 bytes                            |
| ...                                                     |
+---------------------------------------------------------+   <- rounded up to 4096
| stripe 0 data      1 MiB                                |
| stripe 1 data      1 MiB                                |
| ...                                                     |
+---------------------------------------------------------+
```

With the defaults on a 10-core machine: 32 stripes, 16 KiB of headers, 32 MiB of data.

## One stripe

A stripe is a ring buffer of bytes with three 64-bit counters. The counters only ever grow. A counter's position inside the stripe is `counter & (stripeBytes - 1)`, which is why the stripe size must be a power of two.

| Counter | Written by | Meaning |
|---|---|---|
| `tail` | callers, with compare-and-set | Everything below it has been claimed |
| `head` | drainer | Everything below it has been written to the sink |
| `clean` | drainer | Everything below it has been zeroed and can be claimed again |

```
            clean      head                         tail
              |          |                            |
   -----------+----------+----------------------------+-----------
    reusable  | being    |  claimed or committed,     |  free
    (zeroed)  | zeroed   |  waiting for the drainer   |  (zeroed)
```

Each counter sits on its own 128 bytes. Callers write `tail` constantly and the drainer writes `head` and `clean`. If they shared a cache line, every write by one side would force the other side's core to reload that line.

## Which stripe a thread uses

```java
private int stripeOf(Thread thread) {
    return (int) ((thread.threadId() * 0x9E3779B97F4A7C15L) >>> 40) & this.stripeMask;
}
```

The thread id is multiplied by a large odd constant and five middle bits are kept. A thread always gets the same stripe, so its lines stay in order.

Two threads can hash to the same stripe: thread ids 1 to 8, for example, use 7 of the 32 stripes. They then compete on that stripe's `tail` and nothing else. [Patterns worth knowing](patterns.md#choosing-a-stripe-golden-ratio-hashing) explains the constant, proves what it guarantees, and shows what the current shift gives up.

## Claiming space

This is `Ring.claim`, the only place where calling threads meet.

```java
long claim(int stripe, int size) {
    var tailAt = tailAt(stripe);
    var cleanAt = cleanAt(stripe);
    var spins = 0;
    while (true) {
        var tail = (long) LONG.getVolatile(this.segment, tailAt);
        var offset = tail & this.stripeMask;
        var pad = offset + size > this.stripeBytes ? this.stripeBytes - offset : 0;
        var clean = (long) LONG.getAcquire(this.segment, cleanAt);
        if (tail + pad + size >= clean + this.stripeBytes) {
            if (this.waiters[stripe].closed()) {
                return NO_SPACE;
            }
            if (spins < SPINS_BEFORE_WAIT) {
                spins++;
                Thread.onSpinWait();
            } else {
                this.waiters[stripe].awaitCleanPast(this.segment, cleanAt, clean);
            }
            continue;
        }
        if (LONG.compareAndSet(this.segment, tailAt, tail, tail + pad + size)) {
            var base = dataAt(stripe);
            if (pad > 0) {
                this.segment.set(ValueLayout.JAVA_BYTE, base + offset + 4, KIND_PAD);
                INT.setRelease(this.segment, base + offset, (int) pad);
                offset = 0;
            }
            var record = base + offset;
            INT.set(this.segment, record, -size);
            return record;
        }
    }
}
```

Read it in four parts.

**1. Read `tail`.** This is where the record would start.

**2. Would it cross the end of the stripe?** A record is never split. If it does not fit before the end, the rest of the stripe is filled with a pad record and the real record starts at offset 0.

**3. Is there room?** The stripe is full when the new tail would reach `clean + stripeBytes`. The comparison is `>=`, not `>`, so one slot always stays free. Without that, a completely full stripe would let the drainer read the slot at the tail, which still holds the previous lap's record. That bug was found by the benchmark's correctness check and fixed this way.

If the stripe is full and Inkwell has stopped, or its sink has failed, the claim returns `NO_SPACE` and the line is discarded. Nobody will ever free the space, so waiting would never end.

**4. Compare-and-set.** If `tail` is still the value read in part 1, it moves forward and the bytes belong to this thread. If another thread moved it first, the loop starts again. Nobody sleeps on this path.

```mermaid
flowchart TD
    A["read tail and clean"] --> B{"room for the record<br/>plus any padding?"}
    B -- no --> C{"spun 16 times?"}
    C -- no --> D["spin once"] --> A
    C -- yes --> E["sleep until the drainer<br/>moves clean"] --> A
    B -- yes --> F{"compare-and-set tail"}
    F -- "lost to another thread" --> A
    F -- won --> G["write pad record if needed"]
    G --> H["write length negative:<br/>claimed"]
    H --> I["return the record's address"]
```

## One record

```
 0        4      5        8                16            24
 +--------+------+--------+----------------+-------------+--------------------+
 | length | kind | unused | timestamp      | text length | the text line      |
 | int    | byte |        | long, epoch ns | int         | UTF-8, ends in \n  |
 +--------+------+--------+----------------+-------------+--------------------+
```

- `length` is the whole record rounded up to 8 bytes. Its sign is the [record state](index.md#the-states-of-a-record).
- `kind` is `1` for a log line and `2` for padding.
- `timestamp` is what the drainer merges on.
- `text length` is the exact number of text bytes, without the rounding.

The caller builds bytes 4 onward in its private buffer, then does one copy into the ring and one final write of `length`:

```java
MemorySegment.copy(r, Integer.BYTES, this.segment, ValueLayout.JAVA_BYTE, record + Integer.BYTES, aligned - Integer.BYTES);
this.ring.commit(record, aligned);
```

```java
void commit(long record, int size) {
    INT.setRelease(this.segment, record, size);
}
```

`setRelease` guarantees that when the drainer sees the positive length, it also sees every byte written before it.

## When the stripe is full

A caller that finds no room spins 16 times, then waits in `SpaceWaiters`:

```java
void awaitCleanPast(MemorySegment segment, long cleanAt, long seenClean) {
    this.lock.lock();
    try {
        this.waiting++;
        while (!this.closed && (long) LONG.getVolatile(segment, cleanAt) == seenClean) {
            this.released.awaitUninterruptibly();
        }
    } finally {
        this.waiting--;
        this.lock.unlock();
    }
}
```

This is a real lock and a real sleep. It is the one place Inkwell uses them, and only when the drainer has fallen behind by a whole stripe. The drainer wakes the waiters each time it frees space, and it skips the lock entirely when nobody is waiting.

## Freeing space

After a batch is written to the sink, the drainer releases the space of each stripe:

```java
void release(int stripe, long from, long to) {
    LONG.setRelease(this.segment, headAt(stripe), to);
    var base = dataAt(stripe);
    var position = from;
    while (position < to) {
        var offset = position & this.stripeMask;
        var run = Math.min(to - position, this.stripeBytes - offset);
        this.segment.asSlice(base + offset, run).fill((byte) 0);
        position += run;
    }
    LONG.setVolatile(this.segment, cleanAt(stripe), to);
    this.waiters[stripe].wakeAll();
}
```

The order matters:

1. `head` moves first. From here on, recovery will not replay these records.
2. The bytes are zeroed. A zero length means free, which is what the next claim and recovery rely on.
3. `clean` moves last. Only now can callers claim this space again.

## Hazards of this design

- **A stalled claimer blocks its stripe.** If a thread is descheduled between claim and commit, the drainer cannot pass its record, and the stripe fills behind it. Other stripes keep flowing. At 64 threads on 10 cores this is the measured limiter.
- **A record must fit in half a stripe.** A record that wraps needs padding of up to its own size, so only records of at most half a stripe can always be claimed. `RecordWriter` cuts longer lines to that length before it claims.
