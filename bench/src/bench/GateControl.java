package bench;

import java.nio.charset.StandardCharsets;

public final class GateControl {

	private GateControl() {
	}

	public static void main(String[] args) {
		report("clean", new long[] { 0, 1, 2, 3 }, false, false);
		report("one line missing", new long[] { 0, 1, 3 }, false, false);
		report("two lines swapped", new long[] { 0, 2, 1, 3 }, false, false);
		report("one line duplicated", new long[] { 0, 1, 1, 2, 3 }, false, false);
		report("one line garbled", new long[] { 0, 1, 2, 3 }, true, false);
		report("lossy with a gap", new long[] { 0, 2, 3 }, false, true);
		reportZeroedStamp("one line with its timestamp zeroed");
		reportOrder("timestamps 0 5 2 6 9 1 ms, expect 2 backward lines and a max step of 8 ms", new int[] { 0, 5, 2, 6, 9, 1 });
		reportOrder("timestamps 0 0 1 1 2 ms, expect 0 backward lines", new int[] { 0, 0, 1, 1, 2 });
	}

	private static void reportOrder(String name, int[] millis) {
		var checker = new LineChecker(1);
		for (var sequence = 0; sequence < millis.length; sequence++) {
			var line = String.format("2026-12-05 08:00:00,%03d [w00] INFO  bench.Orders user=u00, req=r-00 - order %d placed by w00\n", millis[sequence], sequence);
			var bytes = line.getBytes(StandardCharsets.US_ASCII);
			checker.feed(bytes, 0, bytes.length);
		}
		var verdict = checker.verdict(new long[] { millis.length }, false);
		System.out.println(name + ": " + (verdict.passed() ? "PASS" : "FAIL " + verdict.problems()) + " backward_lines=" + verdict.backwardLines() + " max_backward_ms=" + verdict.maxBackwardMillis());
	}

	private static void reportZeroedStamp(String name) {
		var checker = new LineChecker(1);
		for (var sequence = 0; sequence < 4; sequence++) {
			var line = "2026-12-05 08:00:00,000 [w00] INFO  bench.Orders user=u00, req=r-00 - order " + sequence + " placed by w00\n";
			var bytes = line.getBytes(StandardCharsets.US_ASCII);
			if (sequence == 2) {
				java.util.Arrays.fill(bytes, 0, 23, (byte) 0);
			}
			checker.feed(bytes, 0, bytes.length);
		}
		var verdict = checker.verdict(new long[] { 4 }, false);
		System.out.println(name + ": " + (verdict.passed() ? "PASS" : "FAIL " + verdict.problems()));
	}

	private static void report(String name, long[] sequences, boolean garble, boolean lossAllowed) {
		var checker = new LineChecker(1);
		for (var sequence : sequences) {
			var line = "2026-12-05 08:00:00,000 [w00] INFO  bench.Orders user=u00, req=r-00 - order " + sequence + (garble && sequence == 2 ? " placed bx w00\n" : " placed by w00\n");
			var bytes = line.getBytes(StandardCharsets.US_ASCII);
			checker.feed(bytes, 0, bytes.length);
		}
		var verdict = checker.verdict(new long[] { 4 }, lossAllowed);
		System.out.println(name + ": " + (verdict.passed() ? "PASS" : "FAIL " + verdict.problems()));
	}

}
