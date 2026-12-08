package inkwell;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import inkwell.internal.rolling.FileSinkProperties;
import inkwell.testsupport.RolledFiles;
import inkwell.testsupport.TestWrites;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class FileSinkPropertiesTest {

	private static final String TODAYS_DATE = "\\d{4}-\\d{2}-\\d{2}";

	@TempDir
	Path directory;

	@ParameterizedTest
	@CsvSource({
			"1024,1024",
			"0,0",
			"10 KB,10240",
			"10kb,10240",
			"1KB,1024",
			"2MB,2097152",
			"2 mb,2097152",
			"3GB,3221225472",
			"3 Gb,3221225472",
			" 5 MB ,5242880"})
	void sizesAcceptBytesOrBinaryMultiples(String value, long expected) {
		assertThat(FileSinkProperties.sizeOf("inkwell.file.maxBytes", value)).isEqualTo(expected);
	}

	@ParameterizedTest
	@ValueSource(strings = {"abc", "5TB", "-1", "1.5KB", "KB", "", "1 2 KB", "0x10", "99999999999999GB"})
	void aSizeThatIsNeitherBytesNorAMultipleIsRejectedWithTheKeyAndTheValue(String value) {
		assertThatThrownBy(() -> FileSinkProperties.sizeOf("inkwell.file.maxBytes", value))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("inkwell.file.maxBytes")
				.hasMessageContaining(value);
	}

	@Test
	void maxBytesAcceptsASuffixThroughTheProperties() throws IOException {
		var sink = fromProperties("file:" + this.directory.resolve("application.log"), "inkwell.file.maxBytes", "1 KB");

		TestWrites.write(sink, "a".repeat(599) + "\n");
		TestWrites.write(sink, "b".repeat(599) + "\n");
		TestWrites.write(sink, "c".repeat(100) + "\n");
		sink.close();

		var finished = RolledFiles.names(this.directory).stream().filter(name -> name.matches("application\\." + TODAYS_DATE + "\\.1\\.log")).toList();
		assertThat(finished).hasSize(1);
		assertThat(RolledFiles.content(this.directory.resolve(finished.get(0)))).startsWith("aaa");
		assertThat(RolledFiles.content(this.directory.resolve("application.log"))).startsWith("bbb").contains("ccc");
	}

	@Test
	void maxTotalBytesAcceptsASuffixThroughTheProperties() throws IOException {
		var now = Instant.now();
		for (var index = 1; index <= 3; index++) {
			var file = this.directory.resolve("application.2026-12-06." + index + ".log");
			Files.writeString(file, "x".repeat(400));
			Files.setLastModifiedTime(file, FileTime.from(now.minus(Duration.ofHours(10 - index))));
		}
		var properties = base("file:" + this.directory.resolve("application.log"));
		properties.setProperty("inkwell.file.maxBytes", "1MB");
		properties.setProperty("inkwell.file.maxTotalBytes", "1 KB");
		properties.setProperty("inkwell.file.cleanOnStart", "true");

		InkwellConfig.fromProperties(properties).sink().close();

		assertThat(RolledFiles.names(this.directory)).containsExactly(
				"application.2026-12-06.2.log", "application.2026-12-06.3.log", "application.log");
	}

	@Test
	void thePatternKeySendsFinishedFilesToAnotherFolder() throws IOException {
		var properties = base("file:" + this.directory.resolve("application.log"));
		properties.setProperty("inkwell.file.pattern", "archive/app.%d{yyyy-MM-dd}.%i.log");
		properties.setProperty("inkwell.file.maxBytes", "10");
		var sink = InkwellConfig.fromProperties(properties).sink();

		TestWrites.write(sink, "line 1\n");
		TestWrites.write(sink, "line 2\n");
		sink.close();

		assertThat(RolledFiles.relativeFiles(this.directory)).hasSize(2).contains("application.log")
				.anyMatch(name -> name.matches("archive/app\\." + TODAYS_DATE + "\\.1\\.log"));
	}

	@Test
	void theCompressKeyCompressesFinishedFiles() throws IOException {
		var properties = base("file:" + this.directory.resolve("application.log"));
		properties.setProperty("inkwell.file.compress", "GZip");
		properties.setProperty("inkwell.file.maxBytes", "10");
		var sink = InkwellConfig.fromProperties(properties).sink();

		TestWrites.write(sink, "line 1\n");
		TestWrites.write(sink, "line 2\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).hasSize(2).contains("application.log")
				.anyMatch(name -> name.matches("application\\." + TODAYS_DATE + "\\.1\\.log\\.gz"));
	}

	@Test
	void theCronKeyRollsAtTheNextFireTime() throws Exception {
		var properties = base("file:" + this.directory.resolve("application.log"));
		properties.setProperty("inkwell.file.cron", "* * * * * ?");
		var sink = InkwellConfig.fromProperties(properties).sink();

		TestWrites.write(sink, "first\n");
		Thread.sleep(1100);
		TestWrites.write(sink, "second\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).hasSize(2).contains("application.log");
		assertThat(RolledFiles.content(this.directory.resolve("application.log"))).isEqualTo("second\n");
	}

	@Test
	void theRollOnStartKeyRollsTheFileThatIsThere() throws IOException {
		Files.writeString(this.directory.resolve("application.log"), "from the last run\n");
		var properties = base("file:" + this.directory.resolve("application.log"));
		properties.setProperty("inkwell.file.rollOnStart", "true");

		InkwellConfig.fromProperties(properties).sink().close();

		assertThat(RolledFiles.names(this.directory)).hasSize(2).contains("application.log");
		assertThat(RolledFiles.content(this.directory.resolve("application.log"))).isEmpty();
	}

	@Test
	void theCleanOnStartKeyAppliesRetentionAtOpen() throws IOException {
		var now = Instant.now();
		for (var index = 1; index <= 3; index++) {
			var file = this.directory.resolve("application.2026-12-06." + index + ".log");
			Files.writeString(file, "old\n");
			Files.setLastModifiedTime(file, FileTime.from(now.minus(Duration.ofHours(10 - index))));
		}
		var properties = base("file:" + this.directory.resolve("application.log"));
		properties.setProperty("inkwell.file.maxBytes", "1000");
		properties.setProperty("inkwell.file.maxFiles", "1");
		properties.setProperty("inkwell.file.cleanOnStart", "true");

		InkwellConfig.fromProperties(properties).sink().close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("application.2026-12-06.3.log", "application.log");
	}

	@Test
	void theRollingSinkFormWritesStraightIntoThePatternName() throws IOException {
		var properties = base("rolling:" + this.directory + "/app.%d{yyyy-MM-dd}.%i.log");
		properties.setProperty("inkwell.file.maxBytes", "10");
		var sink = InkwellConfig.fromProperties(properties).sink();

		TestWrites.write(sink, "line 1\n");
		TestWrites.write(sink, "line 2\n");
		sink.close();

		assertThat(RolledFiles.names(this.directory)).hasSize(2)
				.allMatch(name -> name.matches("app\\." + TODAYS_DATE + "\\.[12]\\.log"));
	}

	@Test
	void theSharedKeyMakesTwoSinksShareOneFile() throws IOException {
		var properties = base("rolling:" + this.directory + "/app.%d{yyyy-MM-dd}.log");
		properties.setProperty("inkwell.file.shared", "true");

		var first = InkwellConfig.fromProperties(properties).sink();
		var second = InkwellConfig.fromProperties(properties).sink();
		TestWrites.write(first, "first\n");
		TestWrites.write(second, "second\n");
		first.close();
		second.close();

		assertThat(RolledFiles.names(this.directory)).hasSize(1);
		assertThat(RolledFiles.content(this.directory.resolve(RolledFiles.names(this.directory).get(0)))).isEqualTo("first\nsecond\n");
	}

	@ParameterizedTest
	@CsvSource({
			"inkwell.file.maxBytes,100",
			"inkwell.file.roll,hourly",
			"inkwell.file.pattern,app.%d.%i.log",
			"inkwell.file.compress,gzip",
			"inkwell.file.cron,0 0 * * * ?",
			"inkwell.file.rollOnStart,true",
			"inkwell.file.cleanOnStart,false",
			"inkwell.file.shared,false"})
	void anyOneOfTheKeysSwitchesAFileSinkToTheRollingSink(String key, String value) throws IOException {
		var file = this.directory.resolve("application.log");
		var properties = base("file:" + file);
		properties.setProperty(key, value);

		var first = InkwellConfig.fromProperties(properties).sink();
		try {
			assertThatThrownBy(() -> InkwellConfig.fromProperties(properties).sink())
					.isInstanceOf(IllegalStateException.class)
					.hasMessageContaining("in use by another process");
		} finally {
			first.close();
		}
	}

	@Test
	void aFileSinkWithNoneOfTheKeysStaysThePlainFileSink() throws IOException {
		var file = this.directory.resolve("application.log");

		var first = InkwellConfig.fromProperties(base("file:" + file)).sink();
		var second = InkwellConfig.fromProperties(base("file:" + file)).sink();
		TestWrites.write(first, "first\n");
		TestWrites.write(second, "second\n");
		first.close();
		second.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("application.log");
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"inkwell.file.maxBytes|12 TB|inkwell.file.maxBytes",
			"inkwell.file.maxTotalBytes|lots|inkwell.file.maxTotalBytes",
			"inkwell.file.maxFiles|many|inkwell.file.maxFiles",
			"inkwell.file.maxAgeDays|1.5|inkwell.file.maxAgeDays",
			"inkwell.file.rollOnStart|maybe|inkwell.file.rollOnStart",
			"inkwell.file.cleanOnStart|1|inkwell.file.cleanOnStart",
			"inkwell.file.shared|yes|inkwell.file.shared",
			"inkwell.file.compress|lz4|lz4",
			"inkwell.file.roll|weekly|weekly",
			"inkwell.file.cron|0 0 L * * ?|0 0 L * * ?",
			"inkwell.file.pattern|app.%d.%d.log|more than one primary"})
	void everyInvalidValueIsRejectedWithTheKeyOrTheValue(String key, String value, String expectedInMessage) {
		var properties = base("file:" + this.directory.resolve("application.log"));
		properties.setProperty("inkwell.file.maxBytes", "100");
		properties.setProperty(key, value);

		assertThatThrownBy(() -> InkwellConfig.fromProperties(properties))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining(expectedInMessage);
	}

	@Test
	void everyForbiddenCombinationIsRejectedWithTheSettingsThatClash() {
		var file = "file:" + this.directory.resolve("application.log");

		assertClash(file, "inkwell.file.pattern", "app.%d.log", "inkwell.file.roll", "daily", "roll can not be combined");
		assertClash(file, "inkwell.file.cron", "0 0 * * * ?", "inkwell.file.roll", "daily", "cron can not be combined with roll");
		assertClash(file, "inkwell.file.shared", "true", "inkwell.file.maxBytes", "10", "shared needs a rolling pattern sink");
		assertClash(file, "inkwell.file.compress", "zip", "inkwell.file.pattern", "app.%i.log.gz", "conflicts with the ending");
		assertClash(file, "inkwell.file.maxFiles", "3", "inkwell.file.roll", "none", "needs maxBytes or a roll period");
		var rolling = "rolling:" + this.directory + "/app.%d.%i.log";
		assertClash(rolling, "inkwell.file.roll", "daily", "inkwell.file.maxBytes", "10", "roll can not be combined");
		assertClash(rolling, "inkwell.file.cron", "0 0 * * * ?", "inkwell.file.maxFiles", "3", "cron needs an active file");
		assertClash(rolling, "inkwell.file.rollOnStart", "true", "inkwell.file.maxFiles", "3", "rollOnStart needs an active file");
		assertClash(rolling, "inkwell.file.pattern", "other.%d.log", "inkwell.file.maxFiles", "3", "inkwell.file.pattern");
		assertClash(rolling, "inkwell.file.shared", "true", "inkwell.file.maxBytes", "10", "shared can not be combined with maxBytes");
	}

	@Test
	void theSinkFormMustBeKnown() {
		var properties = base("tcp:somewhere");

		assertThatThrownBy(() -> InkwellConfig.fromProperties(properties))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessage("The sink must be stdout, discard, file:<path> or rolling:<pattern>, got tcp:somewhere");
	}

	private void assertClash(String sink, String firstKey, String firstValue, String secondKey, String secondValue, String message) {
		var properties = base(sink);
		properties.setProperty(firstKey, firstValue);
		properties.setProperty(secondKey, secondValue);

		assertThatThrownBy(() -> InkwellConfig.fromProperties(properties))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining(message);
	}

	private static Properties base(String sink) {
		var properties = new Properties();
		properties.setProperty("inkwell.sink", sink);
		return properties;
	}

	private static Sink fromProperties(String sink, String key, String value) {
		var properties = base(sink);
		properties.setProperty(key, value);
		return InkwellConfig.fromProperties(properties).sink();
	}

}
