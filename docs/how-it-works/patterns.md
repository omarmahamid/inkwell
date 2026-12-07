# Patterns worth knowing

A few lines in Inkwell look like magic numbers. Each one is a small, known technique. This page gives, for each: the problem it solves, the code, and a proof where one exists.

| Pattern | Where | Solves |
|---|---|---|
| [Round up to a multiple of 8](#round-up-to-a-multiple-of-8) | `RecordLayout.aligned` | Every record starts on an 8-byte boundary |
| [Remainder without a division](#remainder-without-a-division) | `& stripeMask` | Reduce a number to `0..31` cheaply |
| [One number as length and state](#one-number-as-length-and-state) | `Ring.claim`, `Ring.commit` | The reader never sees a half-written record |
| [One counter per cache line](#one-counter-per-cache-line) | `Ring.LINE` | Callers and the drainer do not slow each other down |
| [Choosing a stripe: golden-ratio hashing](#choosing-a-stripe-golden-ratio-hashing) | `RecordWriter.stripeOf` | Spread threads evenly over the stripes |

## Round up to a multiple of 8

```java
static int aligned(int size) {
    return (size + 7) & ~7;
}
```

**Problem.** A record header holds an 8-byte timestamp. If every record starts at a multiple of 8, that field always sits on an 8-byte boundary.

!!! abstract "Claim"
    For every integer \(n \ge 0\):

    \[
    (n + 7) \;\&\; \sim\!7 \;=\; 8 \left\lceil \frac{n}{8} \right\rceil
    \]

!!! note "Proof"
    Write \(n + 7 = 8q + r\) with \(0 \le r \le 7\). In binary, \(r\) is exactly the lowest three bits of \(n + 7\).

    \(\sim\!7\) is the mask \(\ldots 11111000\). The `&` clears the lowest three bits, which removes \(r\):

    \[
    (n + 7) \;\&\; \sim\!7 \;=\; 8q \;=\; 8 \left\lfloor \frac{n + 7}{8} \right\rfloor \;=\; 8 \left\lceil \frac{n}{8} \right\rceil
    \qquad \blacksquare
    \]

| `size` | `size + 7` | binary | lowest 3 bits cleared | result |
|---|---|---|---|---|
| 136 | 143 | `1000 1111` | `1000 1000` | 136 |
| 137 | 144 | `1001 0000` | `1001 0000` | 144 |
| 139 | 146 | `1001 0010` | `1001 0000` | 144 |
| 144 | 151 | `1001 0111` | `1001 0000` | 144 |
| 145 | 152 | `1001 1000` | `1001 1000` | 152 |

The same pattern with 4095 rounds the start of the stripe data up to a 4096-byte memory page: `(x + 4095) & ~4095L` in `Ring.dataStart`.

## Remainder without a division

```java
... & this.stripeMask      // stripeMask = stripes - 1
```

**Problem.** A number has to be reduced to `0..31` on every log call. A division costs many CPU cycles. An `&` costs one.

!!! abstract "Claim"
    For every integer \(x \ge 0\) and every \(k \ge 0\):

    \[
    x \;\&\; (2^k - 1) \;=\; x \bmod 2^k
    \]

!!! note "Proof"
    Write \(x = 2^k q + r\) with \(0 \le r < 2^k\). The term \(2^k q\) only has bits at position \(k\) and above, so the lowest \(k\) bits of \(x\) are exactly \(r\). The mask \(2^k - 1\) is \(k\) ones, so the `&` keeps exactly those bits. \(\blacksquare\)

```
   1001101     77
&  0011111     31
   -------
   0001101     13        77 = 2 x 32 + 13
```

This is why the number of stripes and the size of a stripe must be powers of two.

## One number as length and state

The first four bytes of a record hold its length. The sign of that number is the whole agreement between the thread that writes and the drainer that reads.

| Value | Meaning | Written by |
|---|---|---|
| `0` | nothing here | the drainer, when it frees space |
| negative, `-size` | claimed, bytes not complete, do not read | the calling thread, right after it wins the claim |
| positive, `+size` | complete, ready to read | the calling thread, as its last step |

**Problem.** A thread can be paused between claiming space and filling it. The drainer must not put half-written bytes into the file. It stops at the first length that is not positive and continues when it becomes positive.

No lock and no second flag are needed. One 4-byte write publishes the record.

## One counter per cache line

```java
private static final long LINE = 128;
```

Each stripe has three counters: `tail`, `head` and `clean`. Each gets its own 128 bytes.

**Problem.** Calling threads write `tail` all the time. The drainer writes `head` and `clean`. A CPU core keeps memory in blocks called cache lines. If two counters shared a block, every write by one side would force the other side's core to load that block again, although the two sides never touch the same counter.

## Choosing a stripe: golden-ratio hashing

```java
private int stripeOf(Thread thread) {
    return (int) ((thread.threadId() * 0x9E3779B97F4A7C15L) >>> 40) & this.stripeMask;
}
```

### The problem

If every thread wrote into one buffer, all of them would compete for one `tail` counter. The ring is cut into stripes so that they do not. That raises a new question: which stripe does a thread use? The rule has to meet three requirements.

1. **The same thread always gets the same stripe.** Otherwise its lines would be spread over several stripes.
2. **Different threads get different stripes, as far as possible.** Otherwise they compete again.
3. **It is cheap.** It runs on every log call.

### The idea

Multiply the thread id by a fixed number and keep some of the high bits. The fixed number is

\[
C \;=\; \texttt{0x9E3779B97F4A7C15} \;\approx\; \alpha \cdot 2^{64},
\qquad
\alpha \;=\; \frac{\sqrt{5} - 1}{2} \;=\; 0.6180339887\ldots
\]

\(\alpha\) is one divided by the golden ratio. Java keeps only the lowest 64 bits of the product, so

\[
\frac{(i \cdot C) \bmod 2^{64}}{2^{64}} \;\approx\; \{\, i\alpha \,\}
\]

where \(\{x\}\) is the part of \(x\) after the decimal point. Thread \(i\) becomes a point \(\{i\alpha\}\) on a circle of length 1. With \(S\) stripes, taking the top \(\log_2 S\) bits of the product selects which of the \(S\) equal arcs the point falls in.

Consecutive ids land like this:

| \(i\) | 1 | 2 | 3 | 4 | 5 | 6 | 7 | 8 |
|---|---|---|---|---|---|---|---|---|
| \(\{i\alpha\}\) | 0.618 | 0.236 | 0.854 | 0.472 | 0.090 | 0.708 | 0.326 | 0.944 |

```
0                                                           1
|----5-------2--------7------4---------1-----6-------3----8--|
```

Each new point falls into one of the largest gaps left by the earlier ones. No two points are close, and no large hole remains.

### Try it

Choose a multiplier, move the sliders, and press the play button to add the thread ids one by one. "Golden ratio" is the textbook form with the top bits. "Golden, middle bits" is what the code does today.

<iframe src="../../assets/golden-ratio.html" title="Interactive wheel: where consecutive thread ids land for different multipliers" style="width:100%;height:1780px;border:1px solid var(--md-default-fg-color--lightest);border-radius:6px" loading="lazy"></iframe>

[Open it on its own page](../assets/golden-ratio.html){ target=_blank }

### The proof

Let \(\lVert x \rVert\) be the distance from \(x\) to the nearest integer.

!!! abstract "Theorem"
    For every integer \(q \ge 1\):

    \[
    \lVert q\alpha \rVert \;\ge\; \frac{1}{\left(\sqrt{5} + \tfrac{1}{2}\right) q} \;>\; \frac{0.365}{q}
    \]

    A multiple of \(\alpha\) can never come very close to a whole number.

!!! note "Proof"
    **Step 1.** \(\alpha\) is a root of \(f(x) = x^2 + x - 1\). The other root is \(-\beta\) with \(\beta = \frac{\sqrt{5} + 1}{2}\). So

    \[
    f(x) \;=\; (x - \alpha)(x + \beta)
    \]

    **Step 2.** For any integers \(p\) and \(q \ge 1\):

    \[
    f\!\left(\frac{p}{q}\right) \;=\; \frac{p^2 + pq - q^2}{q^2}
    \]

    **Step 3.** The numerator is an integer. It is not zero, because that would make \(\frac{p}{q}\) a root of \(f\), and both roots contain \(\sqrt{5}\), which is irrational. So its absolute value is at least 1:

    \[
    \left\lvert f\!\left(\frac{p}{q}\right) \right\rvert \;\ge\; \frac{1}{q^2}
    \]

    **Step 4.** Combine steps 1 and 3:

    \[
    \left\lvert \frac{p}{q} - \alpha \right\rvert \cdot \left\lvert \frac{p}{q} + \beta \right\rvert \;\ge\; \frac{1}{q^2}
    \]

    **Step 5.** Let \(p\) be the integer nearest to \(q\alpha\). Then \(\left\lvert \frac{p}{q} - \alpha \right\rvert \le \frac{1}{2q} \le \frac{1}{2}\), so

    \[
    \frac{p}{q} + \beta \;\le\; \alpha + \beta + \frac{1}{2} \;=\; \sqrt{5} + \frac{1}{2}
    \]

    **Step 6.** Put step 5 into step 4 and multiply by \(q\):

    \[
    \lVert q\alpha \rVert \;=\; \lvert q\alpha - p \rvert \;\ge\; \frac{1}{\left(\sqrt{5} + \tfrac{1}{2}\right) q}
    \qquad \blacksquare
    \]

### What it guarantees

!!! abstract "Corollary 1: no two threads land close together"
    Take any \(N\) consecutive thread ids, starting anywhere. For two of them, \(i \ne j\), the distance on the circle between their points is \(\lVert (j - i)\alpha \rVert\). Since \(1 \le \lvert j - i \rvert \le N - 1\):

    \[
    \lVert (j - i)\alpha \rVert \;\ge\; \frac{0.365}{N - 1}
    \]

    Evenly placed points would be \(\frac{1}{N}\) apart. The closest pair is never closer than about 36% of that, for every \(N\) and every starting id.

!!! abstract "Corollary 2: a limit on threads per stripe"
    A stripe is an arc of length \(\frac{1}{S}\). Points that are pairwise at least \(g\) apart: at most \(1 + \left\lfloor \frac{1/S}{g} \right\rfloor\) of them fit in one arc. With \(g\) from corollary 1:

    \[
    \text{threads on one stripe} \;\le\; 1 + \left\lfloor \frac{(N - 1)\left(\sqrt{5} + \tfrac{1}{2}\right)}{S} \right\rfloor
    \]

    For \(S = 32\) and \(N \le 12\) the right side is 1: **any 12 consecutive thread ids are certain to use 12 different stripes.**

Proven limit against the calculated result, 32 stripes, top five bits, for five different starting ids (1, 30, 1000, 123456 and \(2^{31}\)):

| Consecutive threads | Proven: at most on one stripe | Calculated: most on one stripe | Calculated: stripes used |
|---|---|---|---|
| 12 | 1 | 1 | 12 |
| 16 | 2 | 1 | 16 |
| 32 | 3 | 2 | 27 to 29 |
| 64 | 6 | 3 | 32 |

Two remarks on the proof.

- **The code uses an integer, not \(\alpha\) itself.** \(C / 2^{64}\) differs from \(\alpha\) by \(5 \times 10^{-20}\). For thread ids below \(2^{32}\) a point moves by less than \(10^{-10}\). A stripe is 0.03 wide.
- **The constant 0.365 is not the best possible.** The best is \(\frac{1}{\sqrt{5}} = 0.447\), by Hurwitz's theorem, and no number has a larger one. That is the precise sense in which the golden ratio is the best choice. A numerical check of \(q \lVert q\alpha \rVert\) for every \(q\) up to 2,000,000 gives a smallest value of 0.382, at \(q = 1\).

### Why not another number

Stripes used out of 32, top five bits, consecutive ids. Calculated.

| Multiplier | 8 ids | 16 ids | 32 ids | Why |
|---|---|---|---|---|
| \(\alpha \cdot 2^{64}\), the golden one | 8 | 16 | 28 | the theorem above |
| \(0.5 \cdot 2^{64}\) | 2 | 2 | 2 | \(\lVert 2 \cdot 0.5 \rVert = 0\): ids two apart land on the same point |
| \(0.6 \cdot 2^{64}\) | 5 | 5 | 5 | \(\lVert 5 \cdot 0.6 \rVert = 0\): it repeats after five |
| Pure random choice, expected | 7.2 | 12.7 | 20.4 | \(S\left(1 - \left(1 - \frac{1}{S}\right)^{N}\right)\) |

Plain `id & mask`, with no multiplication, is perfect for consecutive ids and puts every thread on **one** stripe when the ids are a multiple of 32 apart.

The JDK uses the same constant for the same purpose. `java.lang.ThreadLocal` spreads its keys over a power-of-two table with it, and `java.util.concurrent.ThreadLocalRandom` uses it for the per-thread probe that `LongAdder` uses to pick a cell.

### What the code does today

!!! warning "The shift is not the textbook one"
    The theorem is about the **top** bits of the product: a shift of \(64 - \log_2 S\), which is 59 for 32 stripes. The code shifts by 40 and so reads bits 40 to 44. That is the same as multiplying by a different number, and the theorem does not cover it.

Stripes used out of 32, consecutive ids. Calculated.

| | 8 ids | 16 ids | 32 ids |
|---|---|---|---|
| Top bits, `>>> 59` | 8 | 16 | 28 |
| The code today, `>>> 40` | 7 | 12 | 23 |
| Pure random choice, expected | 7.2 | 12.7 | 20.4 |

Today's line spreads threads about as well as random choice. It is correct: a shared stripe costs retries on one `tail`, never a lost or damaged line. Whether the top bits give more throughput is **not measured**. The one experiment on stripe choice, [lever 2 in the lab notebook](../benchmarks/lab-notebook.md), compared the current line with plain `id & mask` and found no difference above the noise.
