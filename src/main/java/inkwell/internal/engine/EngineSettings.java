package inkwell.internal.engine;

import inkwell.RingKind;
import inkwell.Sink;
import java.nio.file.Path;

public record EngineSettings(RingKind ring, Path ringFile, int stripes, int stripeBytes, Sink sink, String pattern, long orderingWindowNanos) {
}
