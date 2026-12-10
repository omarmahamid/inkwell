package inkwell.internal.engine;

final class Clock {

	private final long anchorEpochNanos;

	private final long anchorNanoTime;

	Clock() {
		var instant = java.time.Instant.now();
		this.anchorNanoTime = System.nanoTime();
		this.anchorEpochNanos = instant.getEpochSecond() * 1_000_000_000L + instant.getNano();
	}

	long now() {
		return this.anchorEpochNanos + (System.nanoTime() - this.anchorNanoTime);
	}

}
