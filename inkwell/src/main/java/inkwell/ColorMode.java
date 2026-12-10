package inkwell;

import inkwell.internal.sink.StreamSink;

public enum ColorMode {

	AUTO,
	ALWAYS,
	NEVER;

	boolean colorsFor(Sink sink) {
		return switch (this) {
			case ALWAYS -> true;
			case NEVER -> false;
			case AUTO -> autoColors(sink instanceof StreamSink stream && stream.writesToStandardOutput(), standardOutputIsTerminal(), System.getenv("NO_COLOR"));
		};
	}

	static boolean autoColors(boolean standardOutput, boolean terminal, String noColor) {
		return standardOutput && terminal && (noColor == null || noColor.isEmpty());
	}

	private static boolean standardOutputIsTerminal() {
		var console = System.console();
		return console != null && console.isTerminal();
	}

}
