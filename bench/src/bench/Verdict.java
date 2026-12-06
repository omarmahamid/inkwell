package bench;

record Verdict(long calls, long lines, long dropped, long backwardLines, long maxBackwardMillis, String problems) {

	boolean passed() {
		return this.problems.isEmpty();
	}

}
