package bench;

import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import org.slf4j.LoggerFactory;

final class ThroughputRun {

	private final int threads;

	private final long warmPerThread;

	private final long linesPerThread;

	ThroughputRun(int threads, long warmTotal, long linesTotal) {
		this.threads = threads;
		this.warmPerThread = warmTotal / threads;
		this.linesPerThread = linesTotal / threads;
	}

	RunResult run(SinkTarget target, Runnable stop) throws Exception {
		var logger = LoggerFactory.getLogger(Workload.LOGGER_NAME);
		var warmed = new CountDownLatch(this.threads);
		var go = new CountDownLatch(1);
		var callerAllocated = new long[this.threads];
		var callerFinished = new long[this.threads];
		var callerCpu = new long[this.threads];
		var workers = new Thread[this.threads];
		for (var t = 0; t < this.threads; t++) {
			var index = t;
			var name = Workload.threadName(index);
			workers[t] = Thread.ofPlatform().name(name).start(() -> {
				Workload.enterRequestContext(index);
				var sequence = 0L;
				for (var i = 0L; i < this.warmPerThread; i++) {
					Workload.logOne(logger, sequence++, name);
				}
				warmed.countDown();
				awaitQuietly(go);
				var before = Meters.threadAllocatedBytes();
				var cpuAtStart = Meters.threadCpuNanos();
				for (var i = 0L; i < this.linesPerThread; i++) {
					Workload.logOne(logger, sequence++, name);
				}
				callerCpu[index] = Meters.threadCpuNanos() - cpuAtStart;
				callerAllocated[index] = Meters.threadAllocatedBytes() - before;
				callerFinished[index] = System.nanoTime();
			});
		}
		warmed.await();
		target.awaitQuiet(this.warmPerThread * this.threads);
		var sinkLinesAtStart = target.linesSoFar();
		var cpuBefore = Meters.processCpuNanos();
		var allocatedBefore = Meters.totalAllocatedBytes();
		var start = System.nanoTime();
		go.countDown();
		for (var worker : workers) {
			worker.join();
		}
		stop.run();
		var end = System.nanoTime();
		var cpu = Meters.processCpuNanos() - cpuBefore;
		var allocated = Meters.totalAllocatedBytes() - allocatedBefore;
		var lastCaller = 0L;
		var callerBytes = 0L;
		var callerCpuTotal = 0L;
		for (var t = 0; t < this.threads; t++) {
			lastCaller = Math.max(lastCaller, callerFinished[t]);
			callerBytes += callerAllocated[t];
			callerCpuTotal += callerCpu[t];
		}
		var timed = this.linesPerThread * this.threads;
		var seconds = (end - start) / 1e9;
		var callerSeconds = (lastCaller - start) / 1e9;
		var calls = new long[this.threads];
		java.util.Arrays.fill(calls, this.warmPerThread + this.linesPerThread);
		var fields = String.format(Locale.ROOT,
				" sink_lines_at_start=%d timed=%d seconds=%.4f lines_per_s=%.0f caller_seconds=%.4f caller_calls_per_s=%.0f cpu_s_per_M=%.3f caller_bytes_per_call=%.1f process_bytes_per_line=%.1f caller_cpu_s_per_M=%.3f other_cpu_cores=%.2f",
				sinkLinesAtStart, timed, seconds, timed / seconds, callerSeconds, timed / callerSeconds, cpu / 1e9 / (timed / 1e6), (double) callerBytes / timed, (double) allocated / timed,
				callerCpuTotal / 1e9 / (timed / 1e6), (cpu - callerCpuTotal) / 1e9 / seconds);
		return new RunResult(calls, fields);
	}

	private static void awaitQuietly(CountDownLatch latch) {
		try {
			latch.await();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException("The worker was interrupted while waiting to start", e);
		}
	}

}
