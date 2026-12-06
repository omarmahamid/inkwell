package inkwell;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Properties;

public final class Inkwell {

	private static final String RESOURCE = "inkwell.properties";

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
		return config != null ? config : InkwellConfig.fromProperties(properties());
	}

	private static Properties properties() {
		var properties = new Properties();
		var context = Thread.currentThread().getContextClassLoader();
		var loader = context != null ? context : Inkwell.class.getClassLoader();
		try (var stream = loader.getResourceAsStream(RESOURCE)) {
			if (stream != null) {
				properties.load(stream);
			}
		} catch (IOException e) {
			throw new UncheckedIOException("Cannot read " + RESOURCE, e);
		}
		var system = System.getProperties();
		for (var name : system.stringPropertyNames()) {
			if (name.startsWith("inkwell.")) {
				properties.setProperty(name, system.getProperty(name));
			}
		}
		return properties;
	}

}
