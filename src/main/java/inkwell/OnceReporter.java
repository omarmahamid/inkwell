package inkwell;

final class OnceReporter {

	private final String problem;

	private boolean reported;

	OnceReporter(String problem) {
		this.problem = problem;
	}

	void report(Exception cause) {
		if (!this.reported) {
			this.reported = true;
			System.err.println("Inkwell " + this.problem + ": " + cause);
		}
	}

}
