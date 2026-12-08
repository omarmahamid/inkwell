package inkwell;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SeparateProcessTest {

	private static final long LINES = 5_000;

	@Test
	void aPropertiesFileConfiguresTheLoggerAndTheShutdownHookWritesEveryLine(@TempDir Path directory) throws Exception {
		var log = directory.resolve("app.log");
		Files.writeString(directory.resolve("inkwell.properties"), String.join("\n",
				"inkwell.ring=mapped",
				"inkwell.file=" + path(directory.resolve("ring.bin")),
				"inkwell.sink=file:" + path(log),
				"inkwell.level=WARN",
				"inkwell.level.child=DEBUG",
				"inkwell.pattern=%level %logger: %msg%n",
				"inkwell.shutdownHook=true"));

		var child = run(directory, List.of(), "levels");

		assertThat(child.exit()).isZero();
		assertThat(Files.readAllLines(log)).containsExactly(
				"DEBUG child.orders: child debug 1",
				"INFO child.orders: child info 2",
				"WARN other.Service: other warn");
	}

	@Test
	void aSystemPropertyOverridesThePropertiesFile(@TempDir Path directory) throws Exception {
		var log = directory.resolve("app.log");
		Files.writeString(directory.resolve("inkwell.properties"), String.join("\n",
				"inkwell.sink=file:" + path(log),
				"inkwell.level=WARN",
				"inkwell.level.child=DEBUG",
				"inkwell.pattern=%level %logger: %msg%n",
				"inkwell.shutdownHook=true"));

		var child = run(directory, List.of("-Dinkwell.level.child=ERROR", "-Dinkwell.level=INFO"), "levels");

		assertThat(child.exit()).isZero();
		assertThat(Files.readAllLines(log)).containsExactly(
				"INFO other.Service: other info",
				"WARN other.Service: other warn");
	}

	@Test
	void linesAcceptedBeforeTheProcessDiesAreWrittenByTheNextStart(@TempDir Path directory) throws Exception {
		var log = directory.resolve("app.log");
		Files.writeString(directory.resolve("inkwell.properties"), String.join("\n",
				"inkwell.ring=mapped",
				"inkwell.file=" + path(directory.resolve("ring.bin")),
				"inkwell.sink=file:" + path(log),
				"inkwell.windowNanos=60000000000",
				"inkwell.pattern=%msg%n"));

		var killed = run(directory, List.of(), "lines", Long.toString(LINES), "halt");
		var writtenBeforeRestart = Files.readAllLines(log).size();
		var restarted = run(directory, List.of(), "lines", "0", "stop");

		assertThat(killed.exit()).isZero();
		assertThat(killed.output()).contains("recovered=0");
		assertThat(writtenBeforeRestart).isZero();
		assertThat(restarted.exit()).isZero();
		assertThat(restarted.output()).contains("recovered=" + LINES);
		assertThat(Files.readAllLines(log)).containsExactlyElementsOf(
				LongStream.range(0, LINES).mapToObj(i -> "line " + i + " end").toList());
	}

	@Test
	void aKilledProcessWithARollingSinkLosesNoAcceptedLineOverAllFiles(@TempDir Path directory) throws Exception {
		Files.writeString(directory.resolve("inkwell.properties"), String.join("\n",
				"inkwell.ring=mapped",
				"inkwell.file=" + path(directory.resolve("ring.bin")),
				"inkwell.sink=file:" + path(directory.resolve("application.log")),
				"inkwell.file.maxBytes=2000",
				"inkwell.file.maxFiles=1000",
				"inkwell.pattern=%msg%n"));

		var killed = run(directory, List.of(), "lines", Long.toString(LINES), "halt");
		var restarted = run(directory, List.of(), "lines", "0", "stop");

		assertThat(killed.exit()).isZero();
		assertThat(restarted.exit()).isZero();
		assertThat(RolledFiles.inFileOrder(directory).size()).isGreaterThan(1);
		assertThat(RolledFiles.linesOverAllFiles(directory)).containsAll(
				LongStream.range(0, LINES).mapToObj(i -> "line " + i + " end").toList());
	}

	@Test
	void aCleanStopLeavesNothingToRecover(@TempDir Path directory) throws Exception {
		var log = directory.resolve("app.log");
		Files.writeString(directory.resolve("inkwell.properties"), String.join("\n",
				"inkwell.ring=mapped",
				"inkwell.file=" + path(directory.resolve("ring.bin")),
				"inkwell.sink=file:" + path(log),
				"inkwell.pattern=%msg%n"));

		var first = run(directory, List.of(), "lines", "1000", "stop");
		var second = run(directory, List.of(), "lines", "0", "stop");

		assertThat(first.exit()).isZero();
		assertThat(second.output()).contains("recovered=0");
		assertThat(Files.readAllLines(log)).hasSize(1000);
	}

	private static String path(Path path) {
		return path.toString().replace('\\', '/');
	}

	private static Child run(Path classpathDirectory, List<String> jvmOptions, String... arguments) throws IOException, InterruptedException {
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
		if (!process.waitFor(60, TimeUnit.SECONDS)) {
			process.destroyForcibly();
			throw new AssertionError("The child process did not exit: " + Files.readString(output, StandardCharsets.UTF_8));
		}
		return new Child(process.exitValue(), Files.readString(output, StandardCharsets.UTF_8));
	}

	private record Child(int exit, String output) {
	}

}
