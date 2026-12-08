package inkwell;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import inkwell.testsupport.RolledFiles;
import inkwell.testsupport.SettableTime;
import inkwell.testsupport.TestWrites;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RollingRulesTest {

	@TempDir
	Path directory;

	@Test
	void aRollPeriodTogetherWithAnExplicitPatternIsRejected() {
		assertThatThrownBy(() -> file().pattern("app.%d{yyyy-MM-dd}.log").roll(RollPeriod.DAILY).build())
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("roll can not be combined with a file name pattern");
		assertThatThrownBy(() -> file().pattern("app.%i.log").roll(RollPeriod.NONE).build())
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("roll can not be combined with a file name pattern");
	}

	@Test
	void aRollPeriodOnADirectSinkIsRejected() {
		assertThatThrownBy(() -> Sinks.rollingPattern(this.directory + "/app.%d{yyyy-MM-dd}.log").roll(RollPeriod.DAILY).build())
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("roll can not be combined with a file name pattern");
	}

	@Test
	void theFileNamePatternCanBeSetOnlyOnce() {
		assertThatThrownBy(() -> Sinks.rollingPattern("app.%d.log").pattern("other.%d.log"))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("already set to app.%d.log");
		assertThatThrownBy(() -> file().pattern("a.%d.log").pattern("b.%d.log"))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("already set");
	}

	@Test
	void aBlankPatternIsRejected() {
		assertThatThrownBy(() -> file().pattern(" ")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("can not be empty");
		assertThatThrownBy(() -> Sinks.rollingPattern(null)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("can not be empty");
	}

	@Test
	void aPatternThatDoesNotParseIsRejectedAtBuildAndLeavesNoFile() {
		assertThatThrownBy(() -> file().pattern("app.%d{yyyy-MM-dd}.%d{HH}.log").build())
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("more than one primary %d");
		assertThat(RolledFiles.names(this.directory)).isEmpty();
	}

	@Test
	void everyRollingTriggerNeedsAnIndexInThePattern() {
		assertThatThrownBy(() -> file().pattern("app.%d.log").maxBytes(10).build())
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("maxBytes needs %i");
		assertThatThrownBy(() -> file().pattern("app.%d.log").rollOnStart(true).build())
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("rollOnStart needs %i");
		assertThatThrownBy(() -> file().pattern("app.%d.log").cron("0 0 * * * ?").build())
				.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("cron needs %i");
	}

	@Test
	void aPeriodOnlyPatternNeedsNoIndex() throws IOException {
		file().pattern("app.%d{yyyy-MM-dd}.log").maxFiles(3).build().close();
	}

	@Test
	void aRetentionLimitNeedsSomethingThatRolls() {
		assertThatThrownBy(() -> file().pattern("app.%i.log").maxFiles(3).build())
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("needs maxBytes or a roll period");
		assertThatThrownBy(() -> Sinks.rollingPattern(this.directory + "/app.log").maxAgeDays(3).build())
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("needs maxBytes or a roll period");
	}

	@Test
	void aRetentionLimitIsAcceptedWithEachKindOfRoller() throws IOException {
		file().maxFiles(2).maxBytes(10).build().close();
		file().pattern("a.%d.log").maxFiles(2).build().close();
		file().pattern("b.%i.log").maxFiles(2).cron("0 0 * * * ?").build().close();
		file().pattern("c.%i.log").maxFiles(2).rollOnStart(true).build().close();
		Sinks.rollingPattern(this.directory + "/d.%d.log").maxFiles(2).build().close();
	}

	@Test
	void compressAddsTheEndingToTheDefaultPatternWhenThePatternHasNone() throws IOException {
		var sink = file().compress(Compression.GZIP).maxBytes(10)
				.timeSource(new SettableTime(Instant.parse("2026-12-07T10:00:00Z")), ZoneOffset.UTC).build();

		TestWrites.write(sink, "line 1\n");
		TestWrites.write(sink, "line 2\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("application.2026-12-07.1.log.gz", "application.log");
	}

	@Test
	void compressAddsTheEndingToAnExplicitPatternToo() throws IOException {
		var sink = file().compress(Compression.ZIP).pattern("app.%i.log").maxBytes(10).build();

		TestWrites.write(sink, "line 1\n");
		TestWrites.write(sink, "line 2\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("app.1.log.zip", "application.log");
	}

	@Test
	void compressMatchingThePatternEndingIsAccepted() throws IOException {
		file().compress(Compression.GZIP).pattern("app.%i.log.gz").maxBytes(10).build().close();
	}

	@Test
	void compressConflictingWithThePatternEndingIsRejected() {
		assertThatThrownBy(() -> file().compress(Compression.ZIP).pattern("app.%i.log.gz").maxBytes(10).build())
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("compress ZIP conflicts with the ending of the file name pattern");
		assertThatThrownBy(() -> file().compress(Compression.NONE).pattern("app.%i.log.gz").maxBytes(10).build())
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("conflicts");
	}

	@Test
	void compressNoneKeepsTheFilesPlain() throws IOException {
		var sink = file().compress(Compression.NONE).pattern("app.%i.log").maxBytes(10).build();

		TestWrites.write(sink, "line 1\n");
		TestWrites.write(sink, "line 2\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("app.1.log", "application.log");
	}

	private RollingFileSink.Builder file() {
		return Sinks.rollingFile(this.directory.resolve("application.log"));
	}

}
