# File rotation and retention

Status: built and tested, except the second write attempt after a full disk (section 10).

The build went further than this design, to match what Logback and Log4j2 offer. [Rolling files](../configuration.md#rolling-files) describes what exists. The differences from the text below:

- **File names** come from a pattern with `%d{...}`, `%i` and folders. The naming of section 6.2 is the default pattern.
- **The roll period** is any unit from a second to a year, taken from the pattern, or a cron expression. A roll at startup is an option.
- **Compression** is chosen by the pattern's ending and covers gzip, zip, deflate, bzip2, xz and zstd. `inkwell.file.compress` adds the ending.
- **Retention** orders and ages finished files by last-modified time, not by the date in the name, and can also run at startup.
- **A sink with no active file** writes straight into pattern names, and can be shared by several processes. Section 10 said two processes are not supported.

## 1. The problem

`Sinks.file` opens one file in append mode and writes to it until the process stops (**checked**: `FileSink.java`). Three things follow:

- The file grows without limit until the disk is full.
- A full disk makes the sink throw. The drainer then stops and every later line is discarded (**checked**: `Drainer.run`).
- An operator cannot delete old logs without deleting the file the process is still writing.

This matters for a process that logs to a file on a virtual machine or a bare host. A container that logs to standard output does not need it: the container runtime rotates.

## 2. Goals

1. **Split the output by size, by time, or by both.**
2. **Bound the disk the logs use**, by file count, by total bytes and by age.
3. **Optionally compress finished files.**
4. **No cost on the log call.** A caller must not wait for a rename, a delete or a compression.
5. **Never split a line across two files.**
6. **Survive a crash in the middle of a rotation** with no lost line and no half-written archive left behind.

## 3. Non-goals

- Rotation driven from outside (`logrotate`). Inkwell keeps the file open, so an outside rename would leave it writing to the renamed file. `copytruncate` is the only outside mode that works, and it can lose lines.
- Rotation of standard output.
- Shipping finished files anywhere.

## 4. The idea in one paragraph

Only the drainer thread writes to the file, and it writes whole lines in batches (**checked**: `Drainer.writeBatch`). So rotation needs no lock and no coordination with callers: a new sink checks, before each batch, whether the batch still fits the current file and the current time period. If not, it closes the file, renames it, opens a new one, and writes the batch there. Deleting old files happens right after the rename. Compression runs on a separate thread, because it is the only step slow enough to matter.

## 5. Architecture

```mermaid
flowchart LR
    C[Calling threads] -->|claim and commit| R[(Ring)]
    R --> D[Drainer thread]
    D -->|batch of whole lines| S[Rolling file sink]
    S -->|write| A[application.log]
    S -->|rename on roll| F[application.2026-12-07.1.log]
    S -->|delete on roll| X[Oldest files]
    F -.->|queue| Z[Compression thread]
    Z -.-> G[application.2026-12-07.1.log.gz]
```

## 6. Rolling

### 6.1 When

Before each batch the sink evaluates two conditions:

- **Size:** `bytesInFile + batchLength > maxBytes`.
- **Time:** the current period differs from the period the file was opened in. Periods are `hourly` and `daily`, in the JVM's time zone.

Either one triggers a roll. The check is two comparisons per batch, not per line. A batch is at most 64 KiB or 1 ms of lines (**checked**: `Drainer.FLUSH_BYTES`, `FLUSH_NANOS`), so a file overshoots `maxBytes` by nothing and undershoots it by less than one batch.

One batch larger than `maxBytes` is written whole into an empty file. A line is never split.

### 6.2 How

1. Close the active file.
2. Rename it to `<name>.<period>.<index>.<extension>`. The index starts at 1 and is one more than the highest index already present for that period.
3. Open a new active file under the original name.
4. Apply retention (section 7).
5. If compression is on, queue the renamed file (section 8).

The rename is within one directory, so it is atomic on the file systems Inkwell is used on (**design**: to be tested on ext4, XFS and APFS).

### 6.3 Which file a line lands in

A line goes to the file that is active when the drainer writes it, not to the file its timestamp names. A line stamped 23:59:59.999 can be written up to the ordering window plus one flush later (0.25 ms plus 1 ms by default) and so land in the next day's file. Order inside and across files is still timestamp order.

### 6.4 At startup

The sink opens the active file in append mode and reads its size and its last-modified time. If that time is in an earlier period, it rolls before the first write. Lines recovered from the ring of a crashed run are written through the same sink, so they obey the same limits.

## 7. Retention

After each roll the sink lists the files that match its own naming pattern in its own directory and deletes the oldest until all configured limits hold:

| Limit | Meaning |
|---|---|
| `maxFiles` | Keep at most this many finished files |
| `maxTotalBytes` | Finished files plus the active file stay under this many bytes |
| `maxAgeDays` | Delete finished files whose period is older than this |

Only files that match `<name>.<period>.<index>.<extension>` with an optional `.gz` are candidates. Nothing else in the directory is touched.

Retention runs on the drainer thread. Listing a directory with a few hundred files and deleting a handful is expected to take well under a millisecond (**design**: to be measured with 1,000 files).

## 8. Compression

Gzip of a 100 MiB text file takes on the order of a second (**design**: to be measured). On the drainer thread that would stop the output, fill the ring and block callers. So compression runs on one separate daemon thread at minimum priority:

1. Write `<file>.gz.tmp`.
2. Sync it and rename it to `<file>.gz`.
3. Delete `<file>`.

A crash at any step leaves either the plain file, or the plain file plus a `.tmp`. At startup the sink deletes every `.tmp` and queues every finished plain file again. No step can lose lines.

Retention counts a file once, whether it is plain, being compressed, or compressed.

## 9. Configuration

```properties
inkwell.sink=file:logs/application.log
inkwell.file.maxBytes=104857600
inkwell.file.roll=daily
inkwell.file.maxFiles=30
inkwell.file.maxTotalBytes=5368709120
inkwell.file.maxAgeDays=14
inkwell.file.compress=gzip
```

| Property | Default | Meaning |
|---|---|---|
| `inkwell.file.maxBytes` | none | Roll when the file would pass this size |
| `inkwell.file.roll` | `none` | `hourly`, `daily` or `none` |
| `inkwell.file.maxFiles` | none | Retention by count |
| `inkwell.file.maxTotalBytes` | none | Retention by bytes |
| `inkwell.file.maxAgeDays` | none | Retention by age |
| `inkwell.file.compress` | `none` | `gzip` or `none` |

With no property set, the file sink behaves as it does in 0.1.0. In code the same options are on a builder: `Sinks.rollingFile(path)`.

## 10. Hazards and how each is handled

| Hazard | Handling |
|---|---|
| The disk fills before retention runs | Retention also runs when a write fails for lack of space, and the write is tried once more. If it still fails, the 0.1.0 behaviour applies: the drainer stops |
| Two processes use the same file | Not supported. The sink takes a file lock on the active file and refuses to start without it |
| The clock jumps backwards | The period only moves forward. A period older than the open file's does not roll |
| A finished file is deleted by hand while queued for compression | The compression thread skips a missing file |
| The directory holds thousands of finished files | Listing time grows. `maxFiles` is the control. To be measured |
| Rename fails (permissions, another file in the way) | The sink keeps writing to the active file and reports the failure once on standard error |

## 11. Proving it

Tests, each through the real sink on a real temporary directory:

- A roll by size never splits a line: every file starts at a line start and ends with a line feed.
- The sum of lines over all files equals the lines logged.
- A roll by time, with an injected clock.
- Each retention limit alone, and all three together.
- A process killed during a roll, and one killed during compression, in a separate JVM. The next start leaves no `.tmp` and loses no line.
- Recovered lines after a crash obey `maxBytes`.

Benchmark: throughput to a file at 1, 4 and 64 threads with rolling off, with `maxBytes` at 100 MiB, and with compression on. The goal is no measurable difference with rolling off, and a drainer pause per roll that stays under the ring's capacity at the tested rate.

## 12. Alternatives considered

| Alternative | Why not |
|---|---|
| Roll on the calling thread | It would put a rename on the log call |
| Write straight into numbered files and never rename | The active file's name would change, which breaks `tail -f` and collectors configured with one path |
| Compress on the drainer thread | A second-long pause of the output |
| Use the line's timestamp to pick the file | Lines arrive up to one ordering window late, so two files would have to be open at once |

## 13. What is decided and what is open

Decided:

- Rotation and retention run on the drainer thread. Compression does not.
- The active file keeps its name.
- A line is never split.

Open:

- Whether `maxBytes` alone, without `maxFiles`, should be rejected at startup, since it rotates but never deletes.
- Whether to offer `zstd` when the library is on the classpath.
- Whether a failed write for lack of space should drop the oldest finished file even when no retention limit is set.

## 14. Build order

1. Size-based rolling and `maxFiles`, with the tests of section 11.
2. Time-based rolling and the other two retention limits.
3. Compression and the crash tests.
4. The benchmark, then the documentation.
