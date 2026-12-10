package inkwell.internal.engine;

import inkwell.internal.format.JsonSettings;
import inkwell.RingKind;
import inkwell.Sink;
import java.nio.file.Path;

public record EngineSettings(RingKind ring, Path ringFile, int stripes, int stripeBytes, Sink sink, String pattern, long orderingWindowNanos, JsonSettings json, boolean colors) {

	public EngineSettings(RingKind ring, Path ringFile, int stripes, int stripeBytes, Sink sink, String pattern, long orderingWindowNanos) {
		this(ring, ringFile, stripes, stripeBytes, sink, pattern, orderingWindowNanos, null, false);
	}
}
