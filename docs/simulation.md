# Live simulation

Three designs run side by side at their measured rates: logback synchronous, logback `AsyncAppender`, and Inkwell. One dot is 500,000 lines.

Switch the thread count and the sink, and watch where callers wait.

<iframe src="../assets/simulation.html" title="Inkwell, logback async and logback sync simulated side by side" style="width:100%;height:1650px;border:1px solid var(--md-default-fg-color--lightest);border-radius:6px" loading="lazy"></iframe>

[Open the simulation on its own page](assets/simulation.html){ target=_blank }

## What is measured and what is drawn

- **Measured:** the rate of each panel. They are the medians from the [results page](benchmarks/index.md), and the simulation reproduces each within about 6%.
- **Drawn from the source code:** where each design waits. The lock in the synchronous panel and the queue in the asynchronous panel are the ones shown in [Compared with logback and Log4j2](how-it-works/compared.md).
- **Not to scale:** how long a dot stays in each box. Those times are chosen so the measured rate comes out, not measured one by one.
- The synchronous rates come from a separate run on the same machine.
