package inkwell.internal.rolling.compress;

public final class OnceReporter {

	private final String problem;

	private boolean reported;

	public OnceReporter(String problem) {
		this.problem = problem;
	}

	public void report(Exception cause) {
		if (!this.reported) {
			this.reported = true;
			System.err.println("Inkwell " + this.problem + ": " + cause);
		}
	}

}
