package inkwell;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RollingFileSinkTest {

	private static final Instant DECEMBER_7 = Instant.parse("2026-12-07T10:00:00Z");

	private static final Instant DECEMBER_8 = Instant.parse("2026-12-08T00:00:01Z");

	@TempDir
	Path directory;

	@Test
	void aRollBySizeNeverSplitsALineAndKeepsEveryLineInOrder() throws IOException {
		var sink = Sinks.rollingFile(this.directory.resolve("application.log")).maxBytes(100).build();
		var written = new ArrayList<String>();

		for (var batch = 0; batch < 100; batch++) {
			var text = new StringBuilder();
			for (var line = 0; line < 1 + batch % 4; line++) {
				var content = "line " + written.size() + " " + "x".repeat(batch % 7);
				written.add(content);
				text.append(content).append('\n');
			}
			write(sink, text.toString());
		}
		sink.close();

		var files = RolledFiles.inFileOrder(this.directory);
		assertThat(files.size()).isGreaterThan(5);
		for (var file : files) {
			assertThat(RolledFiles.content(file)).startsWith("line ").endsWith("\n");
		}
		assertThat(RolledFiles.linesOverAllFiles(this.directory)).containsExactlyElementsOf(written);
	}

	@Test
	void oneBatchLargerThanMaxBytesLandsWholeInOneFile() throws IOException {
		var sink = Sinks.rollingFile(this.directory.resolve("application.log")).maxBytes(50).build();
		var big = "big line " + "x".repeat(190) + "\n";

		write(sink, "small\n");
		write(sink, big);
		sink.close();

		assertThat(RolledFiles.names(this.directory)).hasSize(2).contains("application.log");
		assertThat(RolledFiles.content(this.directory.resolve("application.log"))).isEqualTo(big);
		assertThat(RolledFiles.linesOverAllFiles(this.directory)).hasSize(2).first().isEqualTo("small");
	}

	@Test
	void aBatchLargerThanMaxBytesGoesWholeIntoAnEmptyFileWithoutRolling() throws IOException {
		var sink = Sinks.rollingFile(this.directory.resolve("application.log")).maxBytes(50).build();
		var big = "big line " + "x".repeat(190) + "\n";

		write(sink, big);
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("application.log");
		assertThat(RolledFiles.content(this.directory.resolve("application.log"))).isEqualTo(big);
	}

	@Test
	void aDailyRollHappensWhenTheDayChanges() throws IOException {
		var time = new SettableTime(DECEMBER_7);
		var sink = utcSink(time, RollPeriod.DAILY);

		write(sink, "first\n");
		time.set(Instant.parse("2026-12-07T23:59:59Z"));
		write(sink, "same day\n");
		time.set(DECEMBER_8);
		write(sink, "next day\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("application.2026-12-07.1.log", "application.log");
		assertThat(RolledFiles.content(this.directory.resolve("application.2026-12-07.1.log"))).isEqualTo("first\nsame day\n");
		assertThat(RolledFiles.content(this.directory.resolve("application.log"))).isEqualTo("next day\n");
	}

	@Test
	void anHourlyRollHappensWhenTheHourChanges() throws IOException {
		var time = new SettableTime(DECEMBER_7);
		var sink = utcSink(time, RollPeriod.HOURLY);

		write(sink, "first\n");
		time.set(Instant.parse("2026-12-07T10:59:59Z"));
		write(sink, "same hour\n");
		time.set(Instant.parse("2026-12-07T11:00:00Z"));
		write(sink, "next hour\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("application.2026-12-07-10.1.log", "application.log");
		assertThat(RolledFiles.content(this.directory.resolve("application.2026-12-07-10.1.log"))).isEqualTo("first\nsame hour\n");
		assertThat(RolledFiles.content(this.directory.resolve("application.log"))).isEqualTo("next hour\n");
	}

	@Test
	void theDayIsReadInTheConfiguredZone() throws IOException {
		var time = new SettableTime(Instant.parse("2026-12-07T21:30:00Z"));
		var sink = Sinks.rollingFile(this.directory.resolve("application.log"))
				.roll(RollPeriod.DAILY)
				.timeSource(time, ZoneOffset.ofHours(2))
				.build();

		write(sink, "before midnight in the zone\n");
		time.set(Instant.parse("2026-12-07T22:00:01Z"));
		write(sink, "after midnight in the zone\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("application.2026-12-07.1.log", "application.log");
	}

	@Test
	void aClockThatJumpsBackwardsDoesNotRoll() throws IOException {
		var time = new SettableTime(DECEMBER_8);
		var sink = utcSink(time, RollPeriod.DAILY);

		write(sink, "later\n");
		time.set(DECEMBER_7);
		write(sink, "earlier\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("application.log");
		assertThat(RolledFiles.content(this.directory.resolve("application.log"))).isEqualTo("later\nearlier\n");
	}

	@Test
	void aFileLeftFromAnEarlierPeriodIsRolledBeforeTheFirstWrite() throws IOException {
		var active = this.directory.resolve("application.log");
		Files.writeString(active, "left over\n");
		Files.setLastModifiedTime(active, FileTime.from(Instant.parse("2026-12-06T12:00:00Z")));
		var sink = utcSink(new SettableTime(DECEMBER_8), RollPeriod.DAILY);

		write(sink, "new\n");
		sink.close();

		assertThat(RolledFiles.content(this.directory.resolve("application.2026-12-06.1.log"))).isEqualTo("left over\n");
		assertThat(RolledFiles.content(active)).isEqualTo("new\n");
	}

	@Test
	void anEmptyFileFromAnEarlierPeriodIsNeverRenamed() throws IOException {
		var active = this.directory.resolve("application.log");
		Files.createFile(active);
		Files.setLastModifiedTime(active, FileTime.from(Instant.parse("2026-12-06T12:00:00Z")));
		var sink = utcSink(new SettableTime(DECEMBER_8), RollPeriod.DAILY);

		write(sink, "new\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("application.log");
		assertThat(RolledFiles.content(active)).isEqualTo("new\n");
	}

	@Test
	void theIndexContinuesAfterTheHighestExistingIndexOfThePeriodIncludingCompressedFiles() throws IOException {
		Files.writeString(this.directory.resolve("application.2026-12-07.1.log"), "one\n");
		Files.writeString(this.directory.resolve("application.2026-12-07.2.log.gz"), "two\n");
		Files.writeString(this.directory.resolve("application.2026-12-06.9.log"), "other period\n");
		var sink = Sinks.rollingFile(this.directory.resolve("application.log"))
				.maxBytes(10)
				.timeSource(new SettableTime(DECEMBER_7), ZoneOffset.UTC)
				.build();

		write(sink, "aaaaaa\n");
		write(sink, "bbbbbb\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly(
				"application.2026-12-06.9.log",
				"application.2026-12-07.1.log",
				"application.2026-12-07.2.log.gz",
				"application.2026-12-07.3.log",
				"application.log");
		assertThat(RolledFiles.content(this.directory.resolve("application.2026-12-07.3.log"))).isEqualTo("aaaaaa\n");
	}

	@Test
	void aNameWithoutAnExtensionGetsTheIndexAtTheEnd() throws IOException {
		var sink = Sinks.rollingFile(this.directory.resolve("application"))
				.maxBytes(10)
				.timeSource(new SettableTime(DECEMBER_7), ZoneOffset.UTC)
				.build();

		write(sink, "aaaaaa\n");
		write(sink, "bbbbbb\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("application", "application.2026-12-07.1");
	}

	@Test
	void maxFilesKeepsTheNewestFinishedFilesOnly() throws IOException {
		var sink = Sinks.rollingFile(this.directory.resolve("application.log"))
				.maxBytes(10)
				.maxFiles(2)
				.timeSource(new SettableTime(DECEMBER_7), ZoneOffset.UTC)
				.build();

		for (var line = 1; line <= 6; line++) {
			write(sink, "line " + line + "\n");
		}
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly(
				"application.2026-12-07.4.log",
				"application.2026-12-07.5.log",
				"application.log");
		assertThat(RolledFiles.linesOverAllFiles(this.directory)).containsExactly("line 4", "line 5", "line 6");
	}

	@Test
	void maxTotalBytesDeletesTheOldestUntilFinishedAndActiveFilesFit() throws IOException {
		var sink = Sinks.rollingFile(this.directory.resolve("application.log"))
				.maxBytes(10)
				.maxTotalBytes(20)
				.timeSource(new SettableTime(DECEMBER_7), ZoneOffset.UTC)
				.build();

		for (var line = 1; line <= 5; line++) {
			write(sink, "line " + line + "\n");
		}
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly(
				"application.2026-12-07.3.log",
				"application.2026-12-07.4.log",
				"application.log");
	}

	@Test
	void maxAgeDaysDeletesFinishedFilesOlderThanTheLimitOnly() throws IOException {
		for (var day : new String[] {"04", "05", "06"}) {
			Files.writeString(this.directory.resolve("application.2026-12-" + day + ".1.log"), "old\n");
		}
		var sink = Sinks.rollingFile(this.directory.resolve("application.log"))
				.maxBytes(10)
				.maxAgeDays(2)
				.timeSource(new SettableTime(DECEMBER_8), ZoneOffset.UTC)
				.build();

		write(sink, "line 1\n");
		write(sink, "line 2\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly(
				"application.2026-12-06.1.log",
				"application.2026-12-08.1.log",
				"application.log");
	}

	@Test
	void allThreeRetentionLimitsWorkTogether() throws IOException {
		Files.writeString(this.directory.resolve("application.2026-12-01.1.log"), "x".repeat(5));
		for (var day : new String[] {"04", "05", "06", "07"}) {
			Files.writeString(this.directory.resolve("application.2026-12-" + day + ".1.log"), "x".repeat(30));
		}
		var sink = Sinks.rollingFile(this.directory.resolve("application.log"))
				.maxBytes(10)
				.maxFiles(4)
				.maxTotalBytes(80)
				.maxAgeDays(5)
				.timeSource(new SettableTime(DECEMBER_8), ZoneOffset.UTC)
				.build();

		write(sink, "line 1\n");
		write(sink, "line 2\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly(
				"application.2026-12-06.1.log",
				"application.2026-12-07.1.log",
				"application.2026-12-08.1.log",
				"application.log");
	}

	@Test
	void retentionNeverTouchesFilesThatDoNotMatchTheNamingPattern() throws IOException {
		var unrelated = new String[] {
				"notes.txt",
				"application.log.bak",
				"application.2026-01-01.log",
				"application.2026-01-01.1.log.tmp",
				"application.2026-01-01.1.txt",
				"other.2026-01-01.1.log",
				"xapplication.2026-01-01.1.log"};
		for (var name : unrelated) {
			Files.writeString(this.directory.resolve(name), "keep\n");
		}
		var sink = Sinks.rollingFile(this.directory.resolve("application.log"))
				.maxBytes(10)
				.maxFiles(1)
				.maxTotalBytes(15)
				.maxAgeDays(1)
				.timeSource(new SettableTime(DECEMBER_8), ZoneOffset.UTC)
				.build();

		for (var line = 1; line <= 5; line++) {
			write(sink, "line " + line + "\n");
		}
		sink.close();

		assertThat(RolledFiles.names(this.directory)).contains(unrelated);
		assertThat(RolledFiles.names(this.directory)).contains("application.2026-12-08.4.log", "application.log");
	}

	@Test
	void aSecondSinkOnTheSameActiveFileIsRefused() throws IOException {
		var file = this.directory.resolve("application.log");
		var first = Sinks.rollingFile(file).maxBytes(100).build();

		try {
			assertThatThrownBy(() -> Sinks.rollingFile(file).maxBytes(100).build())
					.isInstanceOf(IllegalStateException.class)
					.hasMessageContaining("in use by another process");
		} finally {
			first.close();
		}
	}

	@Test
	void theActiveFileCanBeOpenedAgainAfterTheFirstSinkIsClosed() throws IOException {
		var file = this.directory.resolve("application.log");
		var first = Sinks.rollingFile(file).maxBytes(100).build();
		write(first, "one\n");
		first.close();

		var second = Sinks.rollingFile(file).maxBytes(100).build();
		write(second, "two\n");
		second.close();

		assertThat(RolledFiles.content(file)).isEqualTo("one\ntwo\n");
	}

	@Test
	void aFailedRenameKeepsTheLinesFlowingIntoTheActiveFile() throws IOException {
		assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
		var sink = Sinks.rollingFile(this.directory.resolve("application.log")).maxBytes(10).build();
		write(sink, "first\n");
		Files.setPosixFilePermissions(this.directory, PosixFilePermissions.fromString("r-xr-xr-x"));
		try {
			assumeTrue(!Files.isWritable(this.directory));

			write(sink, "second line\n");
			write(sink, "third line\n");
		} finally {
			Files.setPosixFilePermissions(this.directory, PosixFilePermissions.fromString("rwxr-xr-x"));
			sink.close();
		}

		assertThat(RolledFiles.names(this.directory)).containsExactly("application.log");
		assertThat(RolledFiles.content(this.directory.resolve("application.log"))).isEqualTo("first\nsecond line\nthird line\n");
	}

	@Test
	void theBuilderRejectsEveryInvalidValueAndNamesIt() {
		var file = this.directory.resolve("application.log");

		assertThatThrownBy(() -> Sinks.rollingFile(null)).isInstanceOf(IllegalArgumentException.class).hasMessage("The log file can not be null");
		assertThatThrownBy(() -> Sinks.rollingFile(file).maxBytes(0)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("got 0");
		assertThatThrownBy(() -> Sinks.rollingFile(file).maxFiles(0)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("got 0");
		assertThatThrownBy(() -> Sinks.rollingFile(file).maxTotalBytes(-5)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("got -5");
		assertThatThrownBy(() -> Sinks.rollingFile(file).maxAgeDays(0)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("got 0");
		assertThatThrownBy(() -> Sinks.rollingFile(file).roll(null)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("roll period");
	}

	@Test
	void aRetentionLimitWithNothingThatRollsIsRejected() {
		var file = this.directory.resolve("application.log");

		assertThatThrownBy(() -> Sinks.rollingFile(file).maxFiles(3).build())
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("needs maxBytes or a roll period");
		assertThatThrownBy(() -> Sinks.rollingFile(file).maxAgeDays(3).roll(RollPeriod.NONE).build())
				.isInstanceOf(IllegalArgumentException.class);
		assertThat(RolledFiles.names(this.directory)).isEmpty();
	}

	@Test
	void aRetentionLimitIsAcceptedWithEitherAMaxSizeOrARollPeriod() throws IOException {
		Sinks.rollingFile(this.directory.resolve("by-size.log")).maxFiles(3).maxBytes(10).build().close();
		Sinks.rollingFile(this.directory.resolve("by-time.log")).maxFiles(3).roll(RollPeriod.DAILY).build().close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("by-size.log", "by-time.log");
	}

	private Sink utcSink(InstantSource time, RollPeriod roll) {
		return Sinks.rollingFile(this.directory.resolve("application.log"))
				.roll(roll)
				.timeSource(time, ZoneOffset.UTC)
				.build();
	}

	private static void write(Sink sink, String text) throws IOException {
		var bytes = text.getBytes(StandardCharsets.UTF_8);
		sink.write(bytes, bytes.length);
	}

	private static final class SettableTime implements InstantSource {

		private Instant now;

		private SettableTime(Instant now) {
			this.now = now;
		}

		private void set(Instant now) {
			this.now = now;
		}

		@Override
		public Instant instant() {
			return this.now;
		}

	}

}
