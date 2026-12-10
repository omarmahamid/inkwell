package inkwell.internal.engine;

import inkwell.RingKind;
import inkwell.Sink;
import inkwell.internal.format.JsonLayout;
import inkwell.internal.format.PatternLayout;
import inkwell.internal.ring.Recovery;
import inkwell.internal.ring.Ring;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.atomic.AtomicBoolean;

public final class Engine {

	private final Ring ring;

	private final Drainer drainer;

	private final RecordWriter writer;

	private final Thread drainerThread;

	private final long recovered;

	private final AtomicBoolean stopped = new AtomicBoolean();

	public Engine(EngineSettings settings, InkwellMdcAdapter mdc) {
		var clock = new Clock();
		var layout = PatternLayout.compile(settings.pattern(), settings.colors());
		this.ring = settings.ring() == RingKind.MAPPED
				? Ring.mapped(settings.ringFile(), settings.stripes(), settings.stripeBytes())
				: Ring.heap(settings.stripes(), settings.stripeBytes());
		this.recovered = recoverPreviousRun(this.ring, settings.sink());
		this.ring.writeFreshHeader();
		this.writer = new RecordWriter(this.ring, clock, mdc, layout, settings.json() == null ? null : new JsonLayout(settings.json()));
		this.drainer = new Drainer(this.ring, clock, settings.sink(), settings.orderingWindowNanos());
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

	public void start() {
		this.drainerThread.start();
	}

	public long recovered() {
		return this.recovered;
	}

	public RecordWriter writer() {
		return this.writer;
	}

	public void stop() {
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
