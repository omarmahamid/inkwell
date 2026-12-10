# Colors

Status: built on main after 0.3.0, not released yet. The measurement is in section 10. How to use it: [Colors](../configuration.md#colors).

## 1. The problem

Inkwell's pattern has no color words. A word it does not know makes it throw at startup, so `%highlight(%-5level)` copied from a logback pattern is an error (**checked**: `PatternLayout.compile`). On a terminal, every Inkwell line comes out in one color, while logback and Spring Boot color the level, the logger and the separators.

## 2. Goals

1. **Accept logback's color words and Spring Boot's `%clr`**, with the same escape bytes they write, so a colored logback pattern works unchanged.
2. **No cost per call.** The work of coloring is done once, when the pattern compiles and when a thread first writes a line for a logger at a level. It never happens inside the call.
3. **No escape codes where nobody reads colors**: files, pipes, pods and CI logs.
4. **The default pattern stays exactly as it is**, byte for byte.

## 3. Non-goals

- Colors in JSON lines. With `inkwell.format=json` the pattern is not used.
- Color on Windows consoles that need the console API rather than ANSI codes.
- Coloring the stdout part of `Sinks.all(stdout, file)` while the file stays plain. One line is formatted once and goes to every sink (**checked**: `RecordWriter` holds one `PatternLayout`).
- Spring Boot's other pattern words (`%5p`, `%15.15t`, `%-40.40logger{39}`, the process id). They are separate work.

## 4. The idea in one paragraph

A color word wraps part of the pattern: `%cyan(%logger)`. When the pattern compiles, a fixed color becomes two pieces of literal text around what it wraps: the code that starts the color, and the code that resets it. A level color (`%highlight`, `%clr`) becomes an op that writes the code for the line's level. Inkwell already renders every part of the line except the date and the message once per thread, logger and level, and caches it (**checked**: `PatternLayout.renderFixedParts`, `LineCache.holds`). Color codes are written there with the other fixed parts. The call itself copies the same cached segments as before, now with a few more bytes in them. When colors are off, the color words compile to nothing, and the layout is the same as for the pattern without them.

## 5. The words

Every color word writes `ESC[<code>m` before what it wraps and `ESC[0;39m` after it. These are the bytes logback 1.6.5 and Spring Boot 4.1.1 write (**measured**: both libraries run on Java 25, output printed byte by byte).

**Fixed colors, logback's names:**

| Word | Code | Word | Code |
|---|---|---|---|
| `%black()` | `30` | `%gray()` | `1;30` |
| `%red()` | `31` | `%boldRed()` | `1;31` |
| `%green()` | `32` | `%boldGreen()` | `1;32` |
| `%yellow()` | `33` | `%boldYellow()` | `1;33` |
| `%blue()` | `34` | `%boldBlue()` | `1;34` |
| `%magenta()` | `35` | `%boldMagenta()` | `1;35` |
| `%cyan()` | `36` | `%boldCyan()` | `1;36` |
| `%white()` | `37` | `%boldWhite()` | `1;37` |
| `%faint()` | `2` | | |

`%faint` is not a logback word (**measured**: logback 1.6.5 prints a parser error for it). It is added because the Spring Boot look needs it.

**Level colors:**

| Word | ERROR | WARN | INFO | DEBUG | TRACE | Same as |
|---|---|---|---|---|---|---|
| `%highlight()` | `1;31` bold red | `31` red | `34` blue | `39` default | `39` default | logback's `%highlight` (**measured**) |
| `%clr()` or `%clr(){}` | `31` red | `33` yellow | `32` green | `32` green | `32` green | Spring Boot's `%clr` (**measured**) |

**Spring Boot's named form:** `%clr(...){name}`. The names are the ones Spring Boot accepts (**checked**: `ColorConverter` builds them from `AnsiColor` and `AnsiStyle`):

| Names | Codes |
|---|---|
| `default`, `black`, `red`, `green`, `yellow`, `blue`, `magenta`, `cyan`, `white` | `39`, `30` to `37` |
| `bright_black`, `bright_red`, `bright_green`, `bright_yellow`, `bright_blue`, `bright_magenta`, `bright_cyan`, `bright_white` | `90` to `97` |
| `normal`, `bold`, `faint`, `italic`, `underline`, `reverse` | `0`, `1`, `2`, `3`, `4`, `7` |

A pattern in the Spring Boot look:

```properties
inkwell.pattern=%faint(%d{yyyy-MM-dd HH:mm:ss.SSSXXX}) %clr(%-5level) %faint(--- [%thread]) %cyan(%logger) %faint(:) %msg%n
```

## 6. When colors are on

```properties
inkwell.color=auto
```

| `inkwell.color` | Colors |
|---|---|
| `auto` (the default) | On when all three hold: the sink is stdout, Java reports a terminal, and `NO_COLOR` is not set to a non-empty value |
| `always` | On, whatever the sink. `NO_COLOR` is ignored, because an explicit setting overrides it ([no-color.org](https://no-color.org/)) |
| `never` | Off |

In code: `InkwellConfig.builder().color(ColorMode.ALWAYS)`. As a system property: `-Dinkwell.color=always`.

How `auto` sees a terminal: `System.console()` is not null and `isTerminal()` is true. **Measured** on Java 25.0.4, under a pseudo-terminal:

| stdin | stdout | `System.console()` | Colors with `auto` |
|---|---|---|---|
| terminal | terminal | a console, `isTerminal()` true | on |
| terminal | pipe | null | off |
| `/dev/null` | terminal | null | off |
| not a terminal | not a terminal | null | off |

What follows from the table:

- A pod, a file, a pipe to `grep` and a CI log get no escape codes.
- A process started with its input redirected gets no colors even on a terminal.
- An IDE's run window is often a pipe, not a terminal, so `auto` stays off there (**inferred**). Set `-Dinkwell.color=always` in the run configuration.
- `Sinks.all(Sinks.stdout(), file)` stays plain with `auto`, so the file gets no escape codes. With `always`, the file gets them too.

The decision is made once, when Inkwell starts. A terminal that appears or goes away later does not change it.

## 7. Why the call costs nothing more

The call path today (**checked**: `PatternLayout.format`):

```text
format(call)
  lines = the thread's cached fixed parts for (layout, logger, level)
  for each date or message slot
    copy the cached segment before it
    write the date slot or the message
  copy the last cached segment
```

What changes:

| Part | With colors on | With colors off or no color words |
|---|---|---|
| `format` | No change. The same loop over date and message slots | No change |
| The cached fixed parts | Carry the color codes, about 5 to 10 bytes per color word | Same bytes as today |
| When the fixed parts are rendered | No change: on the first line of a thread for a logger and a level. The level is already part of the cache key, so `%highlight` adds no new renders | No change |
| `compile` | Turns color words into literal text and level-color ops | Drops the color words |

So with colors off, or with a pattern that has no color words, the ops are the ones Inkwell builds today and the output is the same bytes. With colors on, the only extra work per call is copying the extra bytes of escape codes along with the segments already being copied.

## 8. Nesting

A color word can wrap other words and other colors: `%faint(--- [%thread] %cyan(%logger))`. When an inner color ends, Inkwell resets and then writes the codes of every color still open, so the text after the inner color goes back to the outer one. Logback writes only the reset there, so the rest of the outer group loses its color (**measured**: logback 1.6.5 writes `%red(a %blue(b) c)` as `ESC[31ma ESC[34mbESC[0;39m cESC[0;39m`, with `c` uncolored). This is decided when the pattern compiles and costs nothing per call.

Parentheses inside a color word must be balanced. The first `)` that balances the opening one closes the word.

## 9. Errors

All of these are thrown as `IllegalArgumentException` when Inkwell starts, with the word and the pattern in the message:

- A color word with no closing `)`.
- `%clr(...){name}` with a name not in the table of section 5.
- An unknown word before `(`, for example `%purple(...)`.

`inkwell.color` with a value other than `auto`, `always` or `never` is rejected the same way.

## 10. Proving it

Tests:

- Each word writes the bytes of section 5, for each level where the color depends on the level.
- With colors off, a pattern with color words gives the same bytes as the same pattern with the words removed.
- The default pattern gives the same bytes as before the change.
- Nested colors restore the outer color.
- Each error of section 9 names the word and the pattern.
- The `auto` decision for each row of the table in section 6, with the terminal and `NO_COLOR` given to the decision as inputs.
- A run under a real pseudo-terminal: colors with `auto`, none when stdout is piped.

Benchmark: `infoWithNoArguments` and `infoWithTwoArguments`, with the default pattern, the build before this change against the build after it, alternating in one session. Acceptance: no difference outside the error bars. A second run prices colors that are on: a pattern with five color words against the same pattern without them.

### Result on the finished build

**Measured**, JMH, 1 thread, 3 forks per run, the build before this change (`old`) and after it (`new`) alternating, one macOS laptop with a 1-minute load of 7.5 to 12.3. Raw numbers: [`bench/results/colors.txt`](https://github.com/omarmahamid/inkwell/blob/main/bench/results/colors.txt).

| Default pattern | Round 1 | Round 2 | Round 3 |
|---|---|---|---|
| `info`, no arguments, old against new | 79.7 against 65.5 ns | 60.9 against 60.7 ns | 57.8 against 63.4 ns |
| `info`, two arguments, old against new | 84.4 against 78.1 ns | 82.2 against 79.6 ns | 74.6 against 77.1 ns |

- **The default pattern passes:** the error bars of every pair overlap. The new build is faster in 3 pairs, slower in 2, and equal in 1, so there is no direction.
- **Why no cost was expected:** `format` and `lineBound` are not changed by this work (**checked**: the diff touches only `compile`, the fixed-part renderer and the imports). With no color words the compiled ops are the same as before. The spread between rounds is the laptop's load, which fell from 12.3 to 7.8 during the run.

| Colors on against off, `info` with two arguments | ns per call |
|---|---|
| The Spring Boot look, `inkwell.color=never` | 83.7 ± 5.6 |
| The same with `%faint`, `%clr` and `%cyan`, `inkwell.color=always` | 80.3 ± 4.0 |

- **Colors that are on cost nothing measurable:** the colored line carries 57 more bytes (**calculated**: five starts and five resets), all inside the cached segments, and the difference is inside the error bars.

**Measured** on a real pseudo-terminal, Java 25.0.4, pattern `%highlight(%-5level) %cyan(%logger) %msg%n`:

| Run | Output |
|---|---|
| stdin and stdout a terminal, `auto` | `ESC[31mWARN ESC[0;39m ESC[36mshop.OrdersESC[0;39m warned` |
| stdout piped, `auto` | `WARN  shop.Orders warned` |
| a terminal with `NO_COLOR=1`, `auto` | `WARN  shop.Orders warned` |
| stdout piped, `inkwell.color=always` | `ESC[31mWARN ESC[0;39m ESC[36mshop.OrdersESC[0;39m warned` |

## 11. Alternatives considered

| Alternative | Reason it lost |
|---|---|
| Strip the escape codes in the file sink, so stdout is colored and the file is not | A scan of every byte of every line on the drainer thread |
| Format each line twice, once colored for stdout and once plain | Twice the formatting work per call |
| A color flag read on each call | A read and a branch on the hot path, for a choice that never changes after startup |
| Colors in the default pattern on a terminal | The default output would change. Rejected when this design was decided |
| Logback's words only | No way to get the Spring Boot look (green `INFO`, yellow `WARN`, faint separators) |

## 12. What is decided and what is open

Decided:

- logback's words, `%faint`, and Spring Boot's `%clr` with its names.
- `inkwell.color=auto` by default, with the rules of section 6.
- The default pattern does not change.

Open:

- Whether `inkwell-spring-boot` should read `spring.output.ansi.enabled`. Inkwell starts before Spring Boot reads its properties, so only a system property would be seen in time.

## 13. Build order

1. `PatternLayout`: compile color words into literal text and level-color ops, the nesting rule, the errors.
2. `ColorMode`, `inkwell.color`, the `auto` decision, the stdout check on the sink.
3. Tests, then the pseudo-terminal run.
4. The benchmark. Stop if the default pattern misses the acceptance rule.
5. The documentation: the pattern table and a colors section in the configuration page.
