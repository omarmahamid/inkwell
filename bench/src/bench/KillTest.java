package bench;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public final class KillTest {

	private static final Pattern LINE = Pattern.compile("^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2},\\d{3} \\[w(\\d{2})\\] INFO  bench\\.Orders user=u\\1, req=r-\\1 - order (\\d+) placed by w\\1$");

	private KillTest() {
	}

	public static void main(String[] args) throws Exception {
		var iterations = Integer.parseInt(args[0]);
		var threads = Integer.parseInt(args[1]);
		var classpath = args[2];
		var base = Path.of(args[3]);
		var failures = 0;
		for (var i = 1; i <= iterations; i++) {
			var dir = base.resolve("iteration-" + i);
			deleteTree(dir);
			Files.createDirectories(dir);
			var child = new ProcessBuilder("java", "-Xmx1g", "-cp", classpath, "bench.KillChild", "log", dir.toString(), String.valueOf(threads))
					.redirectErrorStream(true).start();
			var reader = new BufferedReader(new InputStreamReader(child.getInputStream()));
			var ready = reader.readLine();
			if (!"READY".equals(ready)) {
				System.out.println("iteration " + i + " FAIL child did not start: " + ready);
				failures++;
				child.destroyForcibly();
				continue;
			}
			var delay = ThreadLocalRandom.current().nextLong(200, 1500);
			Thread.sleep(delay);
			child.destroyForcibly();
			child.waitFor(10, TimeUnit.SECONDS);
			var returned = readProgress(dir.resolve("progress.bin"), threads);
			var recover = new ProcessBuilder("java", "-Xmx1g", "-cp", classpath, "bench.KillChild", "recover", dir.toString(), String.valueOf(threads))
					.redirectErrorStream(true).start();
			var recoverOutput = new String(recover.getInputStream().readAllBytes()).trim();
			recover.waitFor(60, TimeUnit.SECONDS);
			var verdict = check(dir, threads, returned);
			var passed = verdict.isEmpty();
			if (!passed) {
				failures++;
			}
			var total = 0L;
			for (var count : returned) {
				total += count;
			}
			System.out.println("iteration " + i + (passed ? " PASS" : " FAIL") + " killed_after_ms=" + delay + " exit=" + child.exitValue() + " returned_calls=" + total
					+ " first_run_lines=" + countLines(dir.resolve("out-1.log")) + " " + recoverOutput.replace('\n', ' ') + (passed ? "" : " problems=" + verdict));
		}
		System.out.println("KILLTEST iterations=" + iterations + " failures=" + failures);
	}

	private static long[] readProgress(Path file, int threads) throws IOException {
		var bytes = ByteBuffer.wrap(Files.readAllBytes(file)).order(ByteOrder.nativeOrder());
		var counts = new long[threads];
		for (var t = 0; t < threads; t++) {
			counts[t] = bytes.getLong(t * 128);
		}
		return counts;
	}

	private static String check(Path dir, int threads, long[] returned) throws IOException {
		var seen = new BitSet[threads];
		for (var t = 0; t < threads; t++) {
			seen[t] = new BitSet();
		}
		var problems = new ArrayList<String>();
		for (var name : List.of("out-1.log", "out-2.log")) {
			var file = dir.resolve(name);
			if (!Files.exists(file)) {
				continue;
			}
			var endsWithNewline = endsWithNewline(file);
			var last = new long[threads];
			java.util.Arrays.fill(last, -1);
			try (var reader = Files.newBufferedReader(file, java.nio.charset.StandardCharsets.UTF_8)) {
				var line = reader.readLine();
				while (line != null) {
					var next = reader.readLine();
					if (next == null && !endsWithNewline) {
						break;
					}
					if (!line.isEmpty()) {
						var matcher = LINE.matcher(line);
						if (!matcher.matches()) {
							problems.add(name + " unparseable: " + line);
						} else {
							var thread = Integer.parseInt(matcher.group(1));
							var sequence = Long.parseLong(matcher.group(2));
							if (sequence <= last[thread]) {
								problems.add(name + " thread " + thread + " order broken " + last[thread] + " then " + sequence);
							}
							last[thread] = sequence;
							seen[thread].set((int) sequence);
						}
					}
					line = next;
				}
			}
		}
		for (var t = 0; t < threads; t++) {
			var missing = returned[t] - seen[t].get(0, (int) returned[t]).cardinality();
			if (missing > 0) {
				problems.add("thread " + t + " missing " + missing + " of " + returned[t] + " returned calls, first missing " + seen[t].nextClearBit(0));
			}
		}
		return problems.isEmpty() ? "" : String.join("; ", problems.subList(0, Math.min(5, problems.size())));
	}

	private static long countLines(Path file) throws IOException {
		if (!Files.exists(file)) {
			return 0;
		}
		var count = 0L;
		var buffer = new byte[1 << 20];
		try (var in = Files.newInputStream(file)) {
			var read = in.read(buffer);
			while (read > 0) {
				for (var i = 0; i < read; i++) {
					if (buffer[i] == '\n') {
						count++;
					}
				}
				read = in.read(buffer);
			}
		}
		return count;
	}

	private static boolean endsWithNewline(Path file) throws IOException {
		try (var channel = java.nio.channels.FileChannel.open(file)) {
			if (channel.size() == 0) {
				return true;
			}
			var last = ByteBuffer.allocate(1);
			channel.read(last, channel.size() - 1);
			return last.get(0) == '\n';
		}
	}

	private static void deleteTree(Path dir) throws IOException {
		if (!Files.exists(dir)) {
			return;
		}
		try (var walk = Files.walk(dir)) {
			walk.sorted(java.util.Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
		}
	}

}
