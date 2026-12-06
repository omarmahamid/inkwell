package bench;

import java.io.OutputStream;
import java.nio.file.Path;

public interface BackendSetup {

	Runnable start(String variant, boolean enabled, OutputStream discardSink, Path file);

	default String path() {
		return "-";
	}

}
