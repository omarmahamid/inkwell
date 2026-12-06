package bench;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.Locale;

public final class Main {

	private Main() {
	}

	public static void main(String[] args) throws Exception {
		var mode = System.getProperty("bench.mode", "throughput");
		var threads = Integer.getInteger("bench.threads", 1);
		var sink = System.getProperty("bench.sink", "discard");
		var file = Path.of(System.getProperty("bench.file", "bench-out.log"));
		var variant = System.getProperty("bench.variant");
		var enabled = !"off".equals(System.getProperty("bench.level", "info"));
		startWatchdog(Long.getLong("bench.timeoutSeconds", 120), mode, threads, sink, variant);
		var setup = (BackendSetup) Class.forName(System.getProperty("bench.setup")).getDeclaredConstructor().newInstance();
		var target = SinkTarget.of(sink, file, threads);
		var stop = setup.start(variant, enabled, target.discard(), target.file());
		var result = switch (mode) {
			case "throughput" -> new ThroughputRun(threads, Long.getLong("bench.warm", 20_000), Long.getLong("bench.lines", 100_000)).run(target, stop);
			case "latency" -> new LatencyRun(threads, Long.getLong("bench.rate", 100_000), Long.getLong("bench.warmSeconds", 2), Long.getLong("bench.seconds", 4)).run(target, stop);
			default -> throw new IllegalArgumentException("The mode must be throughput or latency, got " + mode);
		};
		var lossAllowed = variant != null && variant.contains("lossy");
		var verdict = enabled ? target.verify(result.callsPerThread(), lossAllowed) : new Verdict(result.calls(), 0, 0, 0, 0, "");
		var line = new StringBuilder("RESULT")
				.append(" setup=").append(System.getProperty("bench.setup").replace("bench.", ""))
				.append(" variant=").append(variant)
				.append(" mode=").append(mode)
				.append(" sink=").append(sink)
				.append(" threads=").append(threads)
				.append(" enabled=").append(enabled)
				.append(" calls=").append(verdict.calls())
				.append(" lines=").append(verdict.lines())
				.append(" dropped=").append(verdict.dropped())
				.append(" gate=").append(verdict.passed() ? "PASS" : "FAIL")
				.append(" backward_lines=").append(verdict.backwardLines())
				.append(" backward_share_pct=").append(String.format(Locale.ROOT, "%.4f", verdict.lines() == 0 ? 0.0 : 100.0 * verdict.backwardLines() / verdict.lines()))
				.append(" max_backward_ms=").append(verdict.maxBackwardMillis())
				.append(" sink_writer=").append(target.writer())
				.append(" path=").append(setup.path().replace(' ', '_'))
				.append(result.fields())
				.append(" gc=").append(gcSummary());
		if (!verdict.passed()) {
			line.append(" problems=").append(verdict.problems().replace(' ', ';'));
		}
		System.out.println(line);
		System.out.flush();
		System.exit(verdict.passed() ? 0 : 3);
	}

	private static void startWatchdog(long seconds, String mode, int threads, String sink, String variant) {
		Thread.ofPlatform().daemon(true).name("bench-watchdog").start(() -> {
			try {
				Thread.sleep(seconds * 1000);
			} catch (InterruptedException e) {
				return;
			}
			System.out.println("RESULT setup=" + System.getProperty("bench.setup").replace("bench.", "") + " variant=" + variant + " mode=" + mode + " sink=" + sink + " threads=" + threads + " gate=TIMEOUT");
			System.out.flush();
			Runtime.getRuntime().halt(4);
		});
	}

	private static String gcSummary() {
		var count = 0L;
		var millis = 0L;
		for (var bean : ManagementFactory.getGarbageCollectorMXBeans()) {
			count += Math.max(0, bean.getCollectionCount());
			millis += Math.max(0, bean.getCollectionTime());
		}
		return String.format(Locale.ROOT, "%d/%dms", count, millis);
	}

}
