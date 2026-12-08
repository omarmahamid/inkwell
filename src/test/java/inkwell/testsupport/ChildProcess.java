package inkwell.testsupport;

import inkwell.InkwellServiceProvider;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class ChildProcess {

	private final Process process;

	private final Path output;

	private ChildProcess(Process process, Path output) {
		this.process = process;
		this.output = output;
	}

	public static ChildProcess start(Path classpathDirectory, List<String> jvmOptions, String... arguments) throws IOException {
		var command = new ArrayList<String>();
		command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
		command.add("-Dslf4j.provider=" + InkwellServiceProvider.class.getName());
		command.addAll(jvmOptions);
		command.add("-cp");
		command.add(classpathDirectory + File.pathSeparator + System.getProperty("java.class.path"));
		command.add(ChildApplication.class.getName());
		command.addAll(List.of(arguments));
		var output = Files.createTempFile(classpathDirectory, "child", ".out");
		var process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
		return new ChildProcess(process, output);
	}

	public boolean hasPrinted(String text) {
		return printed().contains(text);
	}

	public Result awaitExit() throws InterruptedException {
		if (!this.process.waitFor(60, TimeUnit.SECONDS)) {
			this.process.destroyForcibly();
			throw new AssertionError("The child process did not exit: " + printed());
		}
		return new Result(this.process.exitValue(), printed());
	}

	private String printed() {
		try {
			return Files.readString(this.output, StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	public record Result(int exit, String output) {
	}

}
