package inkwell;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import inkwell.testsupport.RolledFiles;
import inkwell.testsupport.SettableTime;
import inkwell.testsupport.TestWrites;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StartupTest {

	private static final Instant DECEMBER_7 = Instant.parse("2026-12-07T10:00:00Z");

	@TempDir
	Path directory;

	@Test
	void rollOnStartRollsAFileThatHoldsBytesBeforeTheFirstWrite() throws IOException {
		var active = this.directory.resolve("application.log");
		Files.writeString(active, "from the last run\n");
		Files.setLastModifiedTime(active, FileTime.from(Instant.parse("2026-12-06T12:00:00Z")));

		var sink = rollOnStartSink(DECEMBER_7);

		assertThat(RolledFiles.names(this.directory)).containsExactly("application.2026-12-06.1.log", "application.log");
		assertThat(RolledFiles.content(this.directory.resolve("application.2026-12-06.1.log"))).isEqualTo("from the last run\n");
		assertThat(RolledFiles.content(active)).isEmpty();
		TestWrites.write(sink, "new\n");
		sink.close();
		assertThat(RolledFiles.content(active)).isEqualTo("new\n");
	}

	@Test
	void rollOnStartDoesNotRollAnEmptyOrMissingFileOrRollAgainLater() throws IOException {
		var sink = rollOnStartSink(DECEMBER_7);
		TestWrites.write(sink, "first\n");
		TestWrites.write(sink, "second\n");
		sink.close();
		assertThat(RolledFiles.names(this.directory)).containsExactly("application.log");

		Files.writeString(this.directory.resolve("empty.log"), "");
		Sinks.rollingFile(this.directory.resolve("empty.log")).maxBytes(100).rollOnStart(true).build().close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("application.log", "empty.log");
	}

	@Test
	void withoutRollOnStartAFileWithBytesIsAppendedTo() throws IOException {
		var active = this.directory.resolve("application.log");
		Files.writeString(active, "from the last run\n");

		var sink = Sinks.rollingFile(active).maxBytes(1000).timeSource(new SettableTime(DECEMBER_7), ZoneOffset.UTC).build();
		TestWrites.write(sink, "new\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("application.log");
		assertThat(RolledFiles.content(active)).isEqualTo("from the last run\nnew\n");
	}

	@Test
	void cleanOnStartAppliesRetentionWhenTheSinkOpensWithoutAnyRoll() throws IOException {
		var now = Instant.now();
		for (var index = 1; index <= 5; index++) {
			var file = this.directory.resolve("application.2026-12-06." + index + ".log");
			Files.writeString(file, "old " + index + "\n");
			Files.setLastModifiedTime(file, FileTime.from(now.minus(Duration.ofHours(10 - index))));
		}

		var sink = Sinks.rollingFile(this.directory.resolve("application.log"))
				.maxBytes(1000)
				.maxFiles(2)
				.cleanOnStart(true)
				.build();

		assertThat(RolledFiles.names(this.directory)).containsExactly("application.2026-12-06.4.log", "application.2026-12-06.5.log", "application.log");
		sink.close();
	}

	@Test
	void withoutCleanOnStartRetentionWaitsForTheFirstRoll() throws IOException {
		var now = Instant.now();
		for (var index = 1; index <= 5; index++) {
			var file = this.directory.resolve("application.2026-12-06." + index + ".log");
			Files.writeString(file, "old " + index + "\n");
			Files.setLastModifiedTime(file, FileTime.from(now.minus(Duration.ofHours(10 - index))));
		}

		var sink = Sinks.rollingFile(this.directory.resolve("application.log")).maxBytes(1000).maxFiles(2).build();

		assertThat(RolledFiles.names(this.directory)).hasSize(6);
		sink.close();
	}

	@Test
	void cleanOnStartCountsTheActiveFileAgainstTheTotalSizeAndTouchesNothingElse() throws IOException {
		var now = Instant.now();
		Files.writeString(this.directory.resolve("application.log"), "x".repeat(50));
		Files.writeString(this.directory.resolve("notes.txt"), "x".repeat(500));
		var oldest = this.directory.resolve("application.2026-12-05.1.log");
		var newest = this.directory.resolve("application.2026-12-06.1.log");
		Files.writeString(oldest, "x".repeat(40));
		Files.writeString(newest, "x".repeat(40));
		Files.setLastModifiedTime(oldest, FileTime.from(now.minus(Duration.ofDays(2))));
		Files.setLastModifiedTime(newest, FileTime.from(now.minus(Duration.ofDays(1))));

		Sinks.rollingFile(this.directory.resolve("application.log"))
				.maxBytes(1000)
				.maxTotalBytes(100)
				.cleanOnStart(true)
				.build()
				.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("application.2026-12-06.1.log", "application.log", "notes.txt");
	}

	@Test
	void cleanOnStartAndRollOnStartCanBeUsedTogether() throws IOException {
		var active = this.directory.resolve("application.log");
		Files.writeString(active, "last run\n");
		var now = Instant.now();
		Files.setLastModifiedTime(active, FileTime.from(now.minus(Duration.ofDays(1))));
		var stale = this.directory.resolve("application.2026-11-01.1.log");
		Files.writeString(stale, "stale\n");
		Files.setLastModifiedTime(stale, FileTime.from(now.minus(Duration.ofDays(40))));

		Sinks.rollingFile(active).maxBytes(1000).rollOnStart(true).cleanOnStart(true).maxAgeDays(7)
				.timeSource(new SettableTime(now), ZoneOffset.UTC).build().close();

		assertThat(RolledFiles.names(this.directory)).hasSize(2).contains("application.log").doesNotContain("application.2026-11-01.1.log");
	}

	@Test
	void cleanOnStartWithoutAnyRetentionLimitIsRejected() {
		assertThatThrownBy(() -> Sinks.rollingFile(this.directory.resolve("application.log")).maxBytes(10).cleanOnStart(true).build())
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("cleanOnStart needs a retention limit");
	}

	@Test
	void rollOnStartNeedsAnActiveFileAndAnIndex() {
		assertThatThrownBy(() -> Sinks.rollingPattern(this.directory + "/app.%i.log").rollOnStart(true).build())
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("rollOnStart needs an active file");
		assertThatThrownBy(() -> Sinks.rollingFile(this.directory.resolve("a.log")).pattern("app.%d.log").rollOnStart(true).build())
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("rollOnStart needs %i");
	}

	private Sink rollOnStartSink(Instant now) {
		return Sinks.rollingFile(this.directory.resolve("application.log"))
				.rollOnStart(true)
				.timeSource(new SettableTime(now), ZoneOffset.UTC)
				.build();
	}

}
