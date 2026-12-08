package inkwell;

import inkwell.internal.format.PatternLayout;
import inkwell.internal.ring.Recovery;
import inkwell.internal.ring.Ring;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.atomic.AtomicBoolean;

final class Engine {

	private final Ring ring;

	private final Drainer drainer;

	private final RecordWriter writer;

	private final Thread drainerThread;

	private final long recovered;

	private final AtomicBoolean stopped = new AtomicBoolean();

	Engine(InkwellConfig config, InkwellMdcAdapter mdc) {
		var clock = new Clock();
		var layout = PatternLayout.compile(config.pattern());
		this.ring = config.ring() == RingKind.MAPPED
				? Ring.mapped(config.ringFile(), config.stripes(), config.stripeBytes())
				: Ring.heap(config.stripes(), config.stripeBytes());
		this.recovered = recoverPreviousRun(this.ring, config.sink());
		this.ring.writeFreshHeader();
		this.writer = new RecordWriter(this.ring, clock, mdc, layout);
		this.drainer = new Drainer(this.ring, clock, config.sink(), config.orderingWindowNanos());
		this.drainerThread = Thread.ofPlatform().name("inkwell-drainer").daemon(true).unstarted(this.drainer);
	}

	private static long recoverPreviousRun(Ring ring, Sink sink) {
		if (!ring.holdsUncleanRun() || !ring.matchesGeometry()) {
			return 0;
		}
		try {
			return Recovery.emit(ring, sink);
		} catch (IOException e) {
			throw new UncheckedIOException("Recovery of the previous run failed", e);
		}
	}

	void start() {
		this.drainerThread.start();
	}

	long recovered() {
		return this.recovered;
	}

	RecordWriter writer() {
		return this.writer;
	}

	void stop() {
		if (!this.stopped.compareAndSet(false, true)) {
			return;
		}
		this.drainer.requestStop();
		try {
			this.drainerThread.join();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("Interrupted while draining the ring", e);
		}
		if (!this.drainer.failed()) {
			this.ring.markCleanShutdown();
		}
		this.ring.close();
	}

}
