# Compared with logback and Log4j2

All four designs below solve the same problem: many threads produce lines and one file receives them. They differ in where threads wait for each other and in who does the formatting.

## Side by side

| | Logback, synchronous | Logback `AsyncAppender` | Log4j2 async loggers | Inkwell |
|---|---|---|---|---|
| Between caller and file | One lock | One `ArrayBlockingQueue` | One lock-free ring (LMAX Disruptor) | 32 lock-free stripes |
| How a caller gets in | Takes the lock | Takes the queue's lock | Claims a slot, no lock | Compare-and-set on its stripe's tail |
| What is handed over | Nothing, the caller writes | An event object | An event object in a reused slot | Finished text bytes |
| Who formats the line | The caller, before the lock | The background thread | The background thread | The caller |
| Who writes to the file | The caller, under the lock | The background thread | The background thread | The background thread |
| Order of lines | Lock order | Queue order | Ring order | Rebuilt by timestamp merge |
| Survives `kill -9` | Lines already written | Loses the queue | Loses the ring | Mapped ring is recovered |

```mermaid
flowchart TB
    subgraph sync["Logback, synchronous"]
        direction LR
        a1["callers format"] --> a2(["one lock"]) --> a3["the caller holding the lock writes"] --> a4[("file")]
    end
    subgraph async["Logback AsyncAppender"]
        direction LR
        b1["callers build an event"] --> b2(["one queue, one lock"]) --> b3["worker formats and writes"] --> b4[("file")]
    end
    subgraph ink["Inkwell"]
        direction LR
        c1["callers format"] --> c2(["32 stripes, no lock"]) --> c3["drainer merges and writes"] --> c4[("file")]
    end
```

## Logback, synchronous: one lock around every write

From `ch.qos.logback.core.OutputStreamAppender`, logback 1.6.5. The excerpts on this page are shortened and their comments are removed.

```java
protected final ReentrantLock streamWriteLock = new ReentrantLock(false);
boolean immediateFlush = true;
```

```java
private void writeBytes(byte[] byteArray) throws IOException {
    if (byteArray == null || byteArray.length == 0)
        return;

    streamWriteLock.lock();
    try {
        if(isStarted()) {
            writeByteArrayToOutputStreamWithPossibleFlush(byteArray);
            updateByteCount(byteArray);
        }
    } finally {
        streamWriteLock.unlock();
    }
}
```

```java
protected final void writeByteArrayToOutputStreamWithPossibleFlush(byte[] byteArray) throws IOException {
    this.outputStream.write(byteArray);
    if (immediateFlush) {
        this.outputStream.flush();
    }
}
```

- The line is formatted before the lock is taken, so formatting runs in parallel.
- The write and the flush happen while the lock is held, so one thread writes at a time.
- Flushing after every line is the default.

Measured, file sink: 0.30M lines/s at 1 thread, 0.19M at 4 and at 64.

## Logback `AsyncAppender`: one queue with one lock

From `ch.qos.logback.core.AsyncAppenderBase`:

```java
blockingQueue = new ArrayBlockingQueue<E>(queueSize);
```

```java
blockingQueue.put(eventObject);
```

```java
E e0 = parent.blockingQueue.take();
```

The first `put` is called by every logging thread and the `take` by the one worker. `ArrayBlockingQueue` in the JDK guards both with a single lock:

```java
final ReentrantLock lock;

public void put(E e) throws InterruptedException {
    Objects.requireNonNull(e);
    final ReentrantLock lock = this.lock;
    lock.lockInterruptibly();
    try {
        while (count == items.length)
            notFull.await();
        enqueue(e);
    } finally {
        lock.unlock();
    }
}
```

- Every logging thread and the worker compete for that one lock.
- A thread that does not get it soon is parked by the operating system and woken later. When the queue is full, callers wait in `notFull.await()`.
- The worker formats every line. With many callers, one thread's formatting speed is the limit.

Measured, file sink: 3.6M to 3.8M lines/s at 1, 4 and 64 threads. It does not grow with more threads.

## Log4j2 async loggers: one lock-free ring

Log4j2 with all loggers asynchronous puts each event into one ring buffer from the LMAX Disruptor library. Callers claim slots without a lock, and one background thread formats and writes. This is described in the [Log4j2 manual](https://logging.apache.org/log4j/2.x/manual/async.html).

- No lock, and lines come out in ring order with no extra work.
- Every caller still competes on the ring's one sequence counter.
- One background thread still formats every line.

Measured, file sink: 4.5M to 5.0M lines/s. Its worst-case delay at 1 to 16 threads is better than Inkwell's.

## Inkwell: stripes, and formatting on the caller

- Callers in different stripes share nothing.
- All callers format in parallel.
- The background thread copies bytes and nothing else.
- The price is that order must be rebuilt, which costs a 0.25 ms hold-back and a merge.

Measured, file sink: 12.8M to 15.7M lines/s.

## Which difference matters most

The runs do not separate "stripes" from "caller formats" from "bytes, not objects". One observation does narrow it: at 1 thread there is no competition between callers, so stripes cannot help, and Inkwell still writes 13.74M lines/s against Log4j2's 4.53M. So at 1 thread the gain does not come from stripes. It comes from how little work one call does: cached line parts, compiled templates and bytes in place of event objects.

A run of Inkwell with a single stripe against the default would measure what stripes add at higher thread counts. That run has not been done.

## See it move

The [live simulation](../simulation.md) animates the synchronous, asynchronous and Inkwell designs at their measured rates.
