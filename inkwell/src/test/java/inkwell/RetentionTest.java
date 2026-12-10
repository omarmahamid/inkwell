package inkwell;

import static org.assertj.core.api.Assertions.assertThat;

import inkwell.testsupport.RolledFiles;
import inkwell.testsupport.SettableTime;
import inkwell.testsupport.TestWrites;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RetentionTest {

	private static final Instant DECEMBER_7 = Instant.parse("2026-12-07T10:00:00Z");

	private final Instant now = Instant.now();

	@TempDir
	Path directory;

	@Test
	void finishedFilesAcrossFoldersMixedPlainAndCompressedAreCountedAndDeletedOldestFirst() throws IOException {
		file("archive/2026/10/app.2026-10-01.1.log.gz", 10, 40);
		file("archive/2026/11/app.2026-11-01.1.log", 10, 30);
		file("archive/2026/11/app.2026-11-02.1.log.gz", 10, 20);
		file("archive/2026/12/app.2026-12-01.1.log", 10, 10);
		file("archive/2026/12/app.2026-12-02.1.log.gz", 10, 5);

		cleaningSink("archive/%d{yyyy/MM, aux}/app.%d{yyyy-MM-dd}.%i.log", 2).close();

		assertThat(RolledFiles.relativeFiles(this.directory.resolve("archive"))).containsExactly(
				"2026/12/app.2026-12-01.1.log", "2026/12/app.2026-12-02.1.log.gz");
	}

	@Test
	void aFileCountsOnceWhileItIsBothPlainAndCompressed() throws IOException {
		file("app.2026-12-01.1.log", 10, 40);
		file("app.2026-12-01.1.log.gz", 5, 40);
		file("app.2026-12-02.1.log.gz", 10, 30);
		file("app.2026-12-03.1.log", 10, 20);

		cleaningSink("app.%d{yyyy-MM-dd}.%i.log", 3).close();

		assertThat(RolledFiles.names(this.directory)).containsExactly(
				"app.2026-12-01.1.log", "app.2026-12-01.1.log.gz", "app.2026-12-02.1.log.gz", "app.2026-12-03.1.log", "application.log");
	}

	@Test
	void bothVariantsOfAFileAreDeletedTogether() throws IOException {
		file("app.2026-12-01.1.log", 10, 40);
		file("app.2026-12-01.1.log.gz", 5, 40);
		file("app.2026-12-02.1.log.gz", 10, 30);

		cleaningSink("app.%d{yyyy-MM-dd}.%i.log", 1).close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("app.2026-12-02.1.log.gz", "application.log");
	}

	@Test
	void foldersThePatternCreatedThatBecameEmptyAreRemovedAndOtherFoldersAreKept() throws IOException {
		file("archive/2026/10/app.2026-10-01.1.log", 10, 90);
		file("archive/2026/11/app.2026-11-01.1.log", 10, 60);
		file("archive/2026/12/app.2026-12-01.1.log", 10, 1);
		file("archive/other/notes.txt", 10, 90);
		Files.createDirectories(this.directory.resolve("archive/empty"));

		var sink = Sinks.rollingFile(this.directory.resolve("application.log"))
				.pattern("archive/%d{yyyy/MM, aux}/app.%d{yyyy-MM-dd}.%i.log")
				.maxBytes(1000)
				.maxAgeDays(30)
				.cleanOnStart(true)
				.build();
		sink.close();

		assertThat(RolledFiles.relativeFiles(this.directory.resolve("archive"))).containsExactly("2026/12/app.2026-12-01.1.log", "other/notes.txt");
		assertThat(this.directory.resolve("archive/2026/10")).doesNotExist();
		assertThat(this.directory.resolve("archive/2026/11")).doesNotExist();
		assertThat(this.directory.resolve("archive/empty")).isDirectory();
		assertThat(this.directory.resolve("archive")).isDirectory();
	}

	@Test
	void filesThatDoNotMatchThePatternOrSitDeeperThanItsFoldersAreNeverTouched() throws IOException {
		file("archive/2026/12/app.2026-12-01.1.log", 10, 90);
		file("archive/2026/12/app.2026-12-02.1.log", 10, 1);
		file("archive/2026/12/app.2026-12-01.1.log.bak", 10, 90);
		file("archive/2026/12/app.2026-12-01.1.log.gz.tmp", 10, 90);
		file("archive/2026/12/extra/app.2026-12-01.2.log", 10, 90);
		file("archive/app.2026-12-01.3.log", 10, 90);
		file("elsewhere/app.2026-12-01.4.log", 10, 90);

		cleaningSink("archive/%d{yyyy/MM, aux}/app.%d{yyyy-MM-dd}.%i.log", 1).close();

		assertThat(RolledFiles.relativeFiles(this.directory)).containsExactly(
				"application.log",
				"archive/2026/12/app.2026-12-01.1.log.bak",
				"archive/2026/12/app.2026-12-01.1.log.gz.tmp",
				"archive/2026/12/app.2026-12-02.1.log",
				"archive/2026/12/extra/app.2026-12-01.2.log",
				"archive/app.2026-12-01.3.log",
				"elsewhere/app.2026-12-01.4.log");
	}

	@Test
	void theOrderIsLastModifiedTimeAndThenIndex() throws IOException {
		file("app.2026-12-01.1.log", 10, 1);
		file("app.2026-12-01.2.log", 10, 5);
		file("app.2026-12-01.3.log", 10, 5);

		cleaningSink("app.%d{yyyy-MM-dd}.%i.log", 1).close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("app.2026-12-01.1.log", "application.log");
	}

	@Test
	void maxTotalBytesCountsFinishedFilesInAnyFolderPlusTheCurrentFile() throws IOException {
		file("archive/app.2026-12-01.1.log", 40, 3);
		file("archive/app.2026-12-02.1.log", 40, 2);
		file("archive/app.2026-12-03.1.log", 40, 1);
		Files.writeString(this.directory.resolve("application.log"), "x".repeat(30));

		Sinks.rollingFile(this.directory.resolve("application.log"))
				.pattern("archive/app.%d{yyyy-MM-dd}.%i.log")
				.maxBytes(1000)
				.maxTotalBytes(100)
				.cleanOnStart(true)
				.build()
				.close();

		assertThat(RolledFiles.relativeFiles(this.directory)).containsExactly("application.log", "archive/app.2026-12-03.1.log");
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
	void maxAgeDaysDeletesFinishedFilesLastModifiedBeforeTheLimitOnly() throws IOException {
		var now = Instant.now();
		createdDaysAgo("application.2026-12-01.1.log", "old\n", now, 5);
		createdDaysAgo("application.2026-12-02.1.log", "old\n", now, 4);
		createdDaysAgo("application.2026-12-03.1.log", "recent\n", now, 2);
		var sink = Sinks.rollingFile(this.directory.resolve("application.log"))
				.maxBytes(10)
				.maxAgeDays(3)
				.timeSource(new SettableTime(now), ZoneOffset.UTC)
				.build();

		write(sink, "line 1\n");
		write(sink, "line 2\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly(
				"application.2026-12-03.1.log",
				todaysFinishedFile(now, 1),
				"application.log");
	}

	@Test
	void retentionFollowsLastModifiedTimeAndNotTheNameOrTheIndex() throws IOException {
		var now = Instant.now();
		createdDaysAgo("application.2026-12-05.1.log", "newer\n", now, 1);
		createdDaysAgo("application.2026-12-05.2.log", "older\n", now, 4);
		createdDaysAgo("application.2026-12-05.3.log", "oldest\n", now, 6);
		var sink = Sinks.rollingFile(this.directory.resolve("application.log"))
				.maxBytes(10)
				.maxFiles(2)
				.timeSource(new SettableTime(now), ZoneOffset.UTC)
				.build();

		write(sink, "line 1\n");
		write(sink, "line 2\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly(
				"application.2026-12-05.1.log",
				todaysFinishedFile(now, 1),
				"application.log");
	}

	@Test
	void allThreeRetentionLimitsWorkTogether() throws IOException {
		var now = Instant.now();
		createdDaysAgo("application.2026-12-01.1.log", "x".repeat(5), now, 10);
		createdDaysAgo("application.2026-12-04.1.log", "x".repeat(30), now, 4);
		createdDaysAgo("application.2026-12-05.1.log", "x".repeat(30), now, 3);
		createdDaysAgo("application.2026-12-06.1.log", "x".repeat(30), now, 2);
		createdDaysAgo("application.2026-12-07.1.log", "x".repeat(30), now, 1);
		var sink = Sinks.rollingFile(this.directory.resolve("application.log"))
				.maxBytes(10)
				.maxFiles(4)
				.maxTotalBytes(80)
				.maxAgeDays(5)
				.timeSource(new SettableTime(now), ZoneOffset.UTC)
				.build();

		write(sink, "line 1\n");
		write(sink, "line 2\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly(
				"application.2026-12-06.1.log",
				"application.2026-12-07.1.log",
				todaysFinishedFile(now, 1),
				"application.log");
	}

	@Test
	void retentionNeverTouchesFilesThatDoNotMatchTheNamingPattern() throws IOException {
		var now = Instant.now();
		var unrelated = new String[] {
				"notes.txt",
				"application.log.bak",
				"application.2026-01-01.log",
				"application.2026-01-01.1.log.tmp",
				"application.2026-01-01.1.txt",
				"other.2026-01-01.1.log",
				"xapplication.2026-01-01.1.log"};
		for (var name : unrelated) {
			createdDaysAgo(name, "keep\n", now, 30);
		}
		var sink = Sinks.rollingFile(this.directory.resolve("application.log"))
				.maxBytes(10)
				.maxFiles(1)
				.maxTotalBytes(15)
				.maxAgeDays(1)
				.timeSource(new SettableTime(now), ZoneOffset.UTC)
				.build();

		for (var line = 1; line <= 5; line++) {
			write(sink, "line " + line + "\n");
		}
		sink.close();

		assertThat(RolledFiles.names(this.directory)).contains(unrelated);
		assertThat(RolledFiles.names(this.directory)).contains(todaysFinishedFile(now, 4), "application.log");
	}

	private Sink cleaningSink(String pattern, int maxFiles) {
		return Sinks.rollingFile(this.directory.resolve("application.log"))
				.pattern(pattern)
				.maxBytes(1000)
				.maxFiles(maxFiles)
				.cleanOnStart(true)
				.build();
	}

	private void file(String relative, int bytes, int daysOld) throws IOException {
		var path = this.directory.resolve(relative);
		Files.createDirectories(path.getParent());
		Files.writeString(path, "x".repeat(bytes));
		Files.setLastModifiedTime(path, FileTime.from(this.now.minus(Duration.ofDays(daysOld))));
	}

	private void createdDaysAgo(String name, String content, Instant now, int daysAgo) throws IOException {
		var file = this.directory.resolve(name);
		Files.writeString(file, content);
		Files.setLastModifiedTime(file, FileTime.from(now.minus(Duration.ofDays(daysAgo))));
	}

	private static String todaysFinishedFile(Instant now, int index) {
		return "application." + LocalDate.ofInstant(now, ZoneOffset.UTC) + "." + index + ".log";
	}

	private static void write(Sink sink, String text) throws IOException {
		TestWrites.write(sink, text);
	}

}
