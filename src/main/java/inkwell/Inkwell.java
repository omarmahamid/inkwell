package inkwell;

public final class Inkwell {

	private static volatile InkwellConfig configured;

	private Inkwell() {
	}

	public static void configure(InkwellConfig config) {
		if (config == null) {
			throw new IllegalArgumentException("The config can not be null");
		}
		configured = config;
	}

	static InkwellConfig config() {
		var config = configured;
		return config != null ? config : InkwellConfig.fromSystemProperties();
	}

}
