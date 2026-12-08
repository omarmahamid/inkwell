package inkwell;

import static org.assertj.core.api.Assertions.assertThat;

import inkwell.testsupport.ChildProcess;
import inkwell.testsupport.RolledFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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

		var killed = run(directory, List.of(), "pausing", Long.toString(LINES), "halt");
		var restarted = run(directory, List.of(), "lines", "0", "stop");

		assertThat(killed.exit()).isZero();
		assertThat(restarted.exit()).isZero();
		assertThat(RolledFiles.inFileOrder(directory).size()).isGreaterThan(1);
		assertThat(RolledFiles.linesOverAllFiles(directory)).containsAll(
				LongStream.range(0, LINES).mapToObj(i -> "line " + i + " end").toList());
	}

	@Test
	void aKilledProcessWithCompressionOnLosesNoAcceptedLineOnceTheNextStartHasFinished(@TempDir Path directory) throws Exception {
		Files.writeString(directory.resolve("inkwell.properties"), String.join("\n",
				"inkwell.ring=mapped",
				"inkwell.file=" + path(directory.resolve("ring.bin")),
				"inkwell.sink=file:" + path(directory.resolve("application.log")),
				"inkwell.file.maxBytes=2000",
				"inkwell.file.maxFiles=1000",
				"inkwell.file.compress=gzip",
				"inkwell.pattern=%msg%n"));

		var killed = run(directory, List.of(), "pausing", Long.toString(LINES), "halt");
		var restarted = run(directory, List.of(), "lines", "0", "stop");

		assertThat(killed.exit()).isZero();
		assertThat(restarted.exit()).isZero();
		var names = RolledFiles.names(directory);
		assertThat(names).anyMatch(name -> name.endsWith(".log.gz"));
		assertThat(names).noneMatch(name -> name.endsWith(".tmp"));
		assertThat(names).noneMatch(name -> name.matches("application\\.\\d{4}-\\d{2}-\\d{2}\\.\\d+\\.log"));
		assertThat(RolledFiles.linesOverAllFiles(directory)).containsAll(
				LongStream.range(0, LINES).mapToObj(i -> "line " + i + " end").toList());
	}

	@Test
	void everyFileKeyWorksAsASystemProperty(@TempDir Path directory) throws Exception {
		var options = List.of(
				"-Dinkwell.sink=file:" + path(directory.resolve("application.log")),
				"-Dinkwell.pattern=%msg%n",
				"-Dinkwell.file.pattern=archive/app.%d{yyyy-MM-dd}.%i.log",
				"-Dinkwell.file.maxBytes=2 KB",
				"-Dinkwell.file.maxFiles=1000",
				"-Dinkwell.file.maxTotalBytes=1GB",
				"-Dinkwell.file.maxAgeDays=30",
				"-Dinkwell.file.compress=gzip",
				"-Dinkwell.file.rollOnStart=true",
				"-Dinkwell.file.cleanOnStart=true");

		var child = run(directory, options, "lines", "1000", "stop");

		assertThat(child.exit()).isZero();
		var archived = RolledFiles.relativeFiles(directory.resolve("archive"));
		assertThat(archived).isNotEmpty().allMatch(name -> name.matches("app\\.\\d{4}-\\d{2}-\\d{2}\\.\\d+\\.log\\.gz"));
		var lines = new ArrayList<String>();
		for (var name : archived) {
			lines.addAll(RolledFiles.content(directory.resolve("archive").resolve(name)).lines().toList());
		}
		lines.addAll(RolledFiles.content(directory.resolve("application.log")).lines().toList());
		assertThat(lines).hasSize(1000);
	}

	@Test
	void theRollingSinkFormAndTheSharedKeyWorkAsSystemProperties(@TempDir Path directory) throws Exception {
		var child = run(directory, List.of(
				"-Dinkwell.sink=rolling:" + path(directory) + "/logs/app.%d{yyyy-MM-dd}.log",
				"-Dinkwell.pattern=%msg%n",
				"-Dinkwell.file.shared=true"), "lines", "100", "stop");

		assertThat(child.exit()).isZero();
		assertThat(RolledFiles.relativeFiles(directory.resolve("logs"))).hasSize(1).allMatch(name -> name.matches("app\\.\\d{4}-\\d{2}-\\d{2}\\.log"));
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

	private static ChildProcess.Result run(Path classpathDirectory, List<String> jvmOptions, String... arguments) throws IOException, InterruptedException {
		return ChildProcess.start(classpathDirectory, jvmOptions, arguments).awaitExit();
	}

}
