package bench;

import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.locks.LockSupport;
import org.slf4j.LoggerFactory;

final class LatencyRun {

	private static final int SPIN_THREAD_LIMIT = 4;

	private final int threads;

	private final long interval;

	private final long warmNanos;

	private final long measureNanos;

	private final long capacity;

	LatencyRun(int threads, long ratePerSecond, long warmSeconds, long measureSeconds) {
		this.threads = threads;
		this.interval = threads * 1_000_000_000L / ratePerSecond;
		this.warmNanos = warmSeconds * 1_000_000_000L;
		this.measureNanos = measureSeconds * 1_000_000_000L;
		this.capacity = measureSeconds * ratePerSecond / threads + 1_000;
	}

	RunResult run(SinkTarget target, Runnable stop) throws Exception {
		var logger = LoggerFactory.getLogger(Workload.LOGGER_NAME);
		var spin = this.threads <= SPIN_THREAD_LIMIT;
		var samples = new long[this.threads][];
		var services = new long[this.threads][];
		var counts = new int[this.threads];
		var calls = new long[this.threads];
		var allocated = new long[this.threads];
		var shifted = new long[this.threads];
		var start = System.nanoTime() + 200_000_000L;
		var measureFrom = start + this.warmNanos;
		var measureUntil = measureFrom + this.measureNanos;
		var workers = new Thread[this.threads];
		for (var t = 0; t < this.threads; t++) {
			var index = t;
			var name = Workload.threadName(index);
			samples[t] = new long[(int) this.capacity];
			services[t] = new long[(int) this.capacity];
			workers[t] = Thread.ofPlatform().name(name).start(() -> {
				Workload.enterRequestContext(index);
				var latencies = samples[index];
				var serviceTimes = services[index];
				var recorded = 0;
				var sequence = 0L;
				var intended = start + index * (this.interval / this.threads);
				var allocatedAtMeasureStart = -1L;
				var shift = 0L;
				while (intended < measureUntil) {
					var now = System.nanoTime();
					if (now < intended) {
						waitUntil(intended, spin);
						var woke = System.nanoTime();
						if (woke > intended) {
							shift += woke - intended;
							intended = woke;
						}
					}
					var measuring = intended >= measureFrom;
					if (measuring && allocatedAtMeasureStart < 0) {
						allocatedAtMeasureStart = Meters.threadAllocatedBytes();
					}
					var begin = System.nanoTime();
					Workload.logOne(logger, sequence++, name);
					var end = System.nanoTime();
					if (measuring && recorded < latencies.length) {
						serviceTimes[recorded] = end - begin;
						latencies[recorded++] = end - intended;
					}
					intended += this.interval;
				}
				allocated[index] = allocatedAtMeasureStart < 0 ? 0 : Meters.threadAllocatedBytes() - allocatedAtMeasureStart;
				counts[index] = recorded;
				calls[index] = sequence;
				shifted[index] = shift;
			});
		}
		for (var worker : workers) {
			worker.join();
		}
		stop.run();
		var total = 0;
		var bytes = 0L;
		var shiftTotal = 0L;
		for (var t = 0; t < this.threads; t++) {
			total += counts[t];
			bytes += allocated[t];
			shiftTotal += shifted[t];
		}
		var merged = merge(samples, counts, total);
		var service = merge(services, counts, total);
		var achieved = total / (this.measureNanos / 1e9);
		var fields = String.format(Locale.ROOT,
				" samples=%d achieved_rate=%.0f p50_ns=%d p99_ns=%d p999_ns=%d max_ns=%d svc_p50_ns=%d svc_p99_ns=%d svc_p999_ns=%d caller_bytes_per_call=%.1f schedule_shift_ms=%.1f spin=%b",
				total, achieved, percentile(merged, 0.50), percentile(merged, 0.99), percentile(merged, 0.999), merged.length == 0 ? 0 : merged[merged.length - 1],
				percentile(service, 0.50), percentile(service, 0.99), percentile(service, 0.999),
				total == 0 ? 0.0 : (double) bytes / total, shiftTotal / 1e6, spin);
		return new RunResult(calls, fields);
	}

	private static long[] merge(long[][] perThread, int[] counts, int total) {
		var merged = new long[total];
		var at = 0;
		for (var t = 0; t < perThread.length; t++) {
			System.arraycopy(perThread[t], 0, merged, at, counts[t]);
			at += counts[t];
		}
		Arrays.sort(merged);
		return merged;
	}

	private static void waitUntil(long deadline, boolean spin) {
		while (true) {
			var remaining = deadline - System.nanoTime();
			if (remaining <= 0) {
				return;
			}
			if (spin) {
				Thread.onSpinWait();
			} else {
				LockSupport.parkNanos(remaining);
			}
		}
	}

	private static long percentile(long[] sorted, double quantile) {
		if (sorted.length == 0) {
			return 0;
		}
		var index = (int) Math.min(sorted.length - 1, Math.ceil(quantile * sorted.length) - 1);
		return sorted[Math.max(0, index)];
	}

}
