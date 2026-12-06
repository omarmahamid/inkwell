# Formatting on the calling thread

Inkwell turns the call into finished text bytes on the thread that made the call. The drainer never formats anything.

Every calling thread formats in parallel, and the one background thread is left with copying bytes.

Measured when this was introduced: 58% to 67% more lines per second at 4 to 16 threads, and 17% fewer at 1 thread, because one caller alone formatted slower than the drainer had. The rest of this page is how that 1-thread cost was then taken out.

## What a line is made of

```
2026-12-06 09:15:02,118 [worker-3] INFO  orders user=alice - order 42 placed by alice
|---------------------| |-----------------------------------| |----------------------|
        date                 fixed for this thread,                  message
                             logger, level and MDC
```

Only two parts change from call to call: the date and the message. Everything between them stays the same as long as the same thread logs to the same logger at the same level with the same MDC.

## 1. The fixed parts are rendered once

`LineCache` holds the fixed parts of the line as bytes, already in order, for one thread. `PatternLayout.format` copies them and leaves gaps for the date and the message:

```java
int format(byte[] out, int start, int level, byte[] logger, ThreadContext context, Object template, int argCount, Object a, Object b, Object[] more) {
    var lines = lines(context, level, logger);
    var bytes = lines.bytes();
    var ends = lines.ends();
    var at = start;
    var from = 0;
    for (var i = 0; i < this.callOps.length; i++) {
        System.arraycopy(bytes, from, out, at, ends[i] - from);
        at += ends[i] - from;
        from = ends[i];
        at = this.callOps[i] == DATE ? at + DateCache.WIDTH : message(out, at, template, argCount, a, b, more);
    }
    var last = ends[this.callOps.length];
    System.arraycopy(bytes, from, out, at, last - from);
    return at + last - from;
}
```

The cache is rebuilt when the logger, the level or the layout differs from the last call on this thread, and when the thread's name or MDC changes.

Measured effect of adding this cache: 1 thread, file sink, 9.68M to 14.91M lines/s, and 29% to 35% less caller CPU.

## 2. Message templates are compiled once

`"order {} placed by {}"` is split at each `{}` into UTF-8 byte parts the first time it is seen. The result is kept in a 256-slot table indexed by the string's hash.

```java
private MessageTemplate compiled(String template) {
    var slot = template.hashCode() & (this.templates.length - 1);
    var cached = this.templates[slot];
    if (cached != null && (cached.source() == template || cached.source().equals(template))) {
        return cached;
    }
    var fresh = MessageTemplate.compile(template);
    this.templates[slot] = fresh;
    return fresh;
}
```

Message strings in source code are constants, so the identity check `==` almost always hits and no characters are compared.

Rendering is then a loop of byte copies with the arguments written between them. Measured effect: 28% less caller CPU.

## 3. Numbers are written as digits, not as strings

A `Long` or `Integer` argument is written straight into the output buffer, digit by digit. No `String` is created.

```java
var digits = 1;
for (var probe = remaining; probe >= 10; probe /= 10) {
    digits++;
}
var end = position + digits;
for (var p = end - 1; p >= position; p--) {
    out[p] = (byte) ('0' + remaining % 10);
    remaining /= 10;
}
```

| Argument type | How it is written |
|---|---|
| `Long`, `Integer`, `Short`, `Byte` | Digits, no allocation |
| `String`, ASCII only | Bytes copied out of the string, no allocation |
| `String` with other characters | Encoded to UTF-8 first, allocates |
| `null` | `null` |
| Anything else | `String.valueOf(value)`, then as a string |

## 4. The date is rendered once per second

`DateCache` keeps the text `2026-12-06 09:15:02` for the current second. Each call copies those 19 bytes and writes the three millisecond digits itself.

```java
int write(long epochMillis, byte[] out, int at) {
    var second = Math.floorDiv(epochMillis, 1000L);
    var rendered = this.current;
    if (rendered.epochSecond() != second) {
        rendered = render(second);
        this.current = rendered;
    }
    System.arraycopy(rendered.text(), 0, out, at, 19);
    var millis = (int) Math.floorMod(epochMillis, 1000L);
    out[at + 19] = ',';
    out[at + 20] = (byte) ('0' + millis / 100);
    out[at + 21] = (byte) ('0' + millis / 10 % 10);
    out[at + 22] = (byte) ('0' + millis % 10);
    return at + WIDTH;
}
```

## 5. The date is written after the space is claimed

The line is formatted with a 23-byte gap where the date goes. The thread then claims space in the ring, reads the clock, and only then fills the gap:

```java
var record = this.ring.claim(stripeOf(Thread.currentThread()), aligned);
var timestamp = this.clock.now();
this.layout.stamp(r, RecordLayout.PAYLOAD, end, timestamp, level, logger, thread, mdcBytes);
```

Because the clock is read after the claim, two records in one stripe always have timestamps in the same order as their positions. The drainer depends on that.

The consequence: the printed time is when the line entered the ring, not when the call began. A caller that waited 200 ms for space prints the later time.

## 6. The clock never goes backwards

```java
long now() {
    return this.anchorEpochNanos + (System.nanoTime() - this.anchorNanoTime);
}
```

The wall-clock time is read once at startup. After that every timestamp is that anchor plus elapsed `System.nanoTime()`. A clock adjustment by the operating system cannot make a later line carry an earlier timestamp. The cost is that Inkwell's timestamps drift from the wall clock if the wall clock is corrected while the process runs.

## 7. One private buffer per thread

Each thread owns a 1 KiB scratch buffer, held in its `ThreadContext`. A line is built there and copied into the ring once. A line that does not fit gets a temporary larger buffer for that call.

## What still allocates

| Path | Allocation |
|---|---|
| `info` with 0, 1 or 2 arguments, numbers and ASCII strings | None by Inkwell. Passing a `long` to SLF4J's `Object` parameter boxes it before Inkwell is called. |
| Three or more arguments | The varargs array created by the call, plus one small array |
| Non-ASCII message or argument | One `byte[]` for the UTF-8 form |
| An exception | The rendered stack trace |
| `MDC.put`, `MDC.remove` | A new immutable context for the thread |
| A line longer than 1 KiB | A temporary buffer |

Measured through the benchmark's workload (a `long` and a `String` argument): 24 bytes per call, which is the boxed `Long`.
