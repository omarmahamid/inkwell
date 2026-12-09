# Designs for 0.2.0

Four gaps of 0.1.0, one design each. File rotation is built, structured output is built in its first six steps, and the other two are not.

| Design | The gap it closes |
|---|---|
| [File rotation and retention](file-rotation.md) | `Sinks.file` appends to one file forever |
| [Overload policy](overload-policy.md) | A full ring always blocks the caller |
| [Levels at runtime](runtime-levels.md) | A level change needs a restart |
| [Structured output](structured-output.md) | Text lines only, no typed fields, and a boxed number costs 24 bytes per call |

Each claim in these documents carries one of three labels:

- **Measured**: observed in a benchmark or test run of Inkwell.
- **Checked**: confirmed by reading the code named next to it.
- **Design**: a decision or expectation that the build still has to prove.

A fourth label, **Recalled**, marks a statement about another library that was not re-read for this document and must be checked before it is repeated elsewhere.
