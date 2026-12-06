package bench;

record RunResult(long[] callsPerThread, String fields) {

	long calls() {
		var total = 0L;
		for (var count : this.callsPerThread) {
			total += count;
		}
		return total;
	}

}
