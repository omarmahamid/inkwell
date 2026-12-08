package inkwell;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import inkwell.internal.rolling.compress.CompressionFormat;
import inkwell.internal.rolling.compress.Compressor;
import inkwell.testsupport.Decompressed;
import inkwell.testsupport.HidingClassLoader;
import inkwell.testsupport.RolledFiles;
import inkwell.testsupport.SettableTime;
import inkwell.testsupport.TestWrites;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class CompressionTest {

	private static final Instant DECEMBER_7 = Instant.parse("2026-12-07T10:00:00Z");

	private static final Instant OLD_MODIFIED = Instant.parse("2026-12-06T12:00:00Z");

	@TempDir
	Path directory;

	@ParameterizedTest
	@EnumSource(value = Compression.class, names = {"GZIP", "ZIP", "DEFLATE", "BZIP2", "XZ", "ZSTD"})
	void everyEndingRoundTripsEveryLineAndLeavesNeitherAPlainNorATemporaryFile(Compression compression) throws IOException {
		var sink = Sinks.rollingFile(this.directory.resolve("application.log"))
				.pattern("application.%d{yyyy-MM-dd}.%i.log" + CompressionFormat.of(compression).ending())
				.maxBytes(60)
				.timeSource(new SettableTime(DECEMBER_7), ZoneOffset.UTC)
				.build();
		var written = new ArrayList<String>();

		for (var line = 0; line < 40; line++) {
			written.add("line " + line + " " + "x".repeat(line % 9));
			TestWrites.write(sink, written.get(line) + "\n");
		}
		sink.close();

		var names = RolledFiles.names(this.directory);
		var finished = names.stream().filter(name -> !name.equals("application.log")).toList();
		assertThat(finished.size()).isGreaterThan(5);
		assertThat(finished).allMatch(name -> name.endsWith(CompressionFormat.of(compression).ending()));
		assertThat(names).noneMatch(name -> name.endsWith(".tmp"));
		assertThat(RolledFiles.linesOverAllFiles(this.directory)).containsExactlyElementsOf(written);
	}

	@Test
	void aZipHoldsOneEntryNamedAfterThePlainFile() throws IOException {
		var sink = Sinks.rollingFile(this.directory.resolve("application.log"))
				.pattern("application.%i.log.zip")
				.maxBytes(10)
				.build();

		TestWrites.write(sink, "line 1\n");
		TestWrites.write(sink, "line 2\n");
		sink.close();

		assertThat(Decompressed.zipEntryNames(this.directory.resolve("application.1.log.zip"))).containsExactly("application.1.log");
	}

	@ParameterizedTest
	@EnumSource(value = Compression.class, names = {"GZIP", "ZIP", "DEFLATE", "BZIP2", "XZ", "ZSTD"})
	void aLeftoverTemporaryFileAndPlainFileAtStartEndAsOneCompressedFileWithAllLines(Compression compression) throws IOException {
		var plain = this.directory.resolve("application.2026-12-06.1.log");
		Files.writeString(plain, "one\ntwo\n");
		Files.setLastModifiedTime(plain, FileTime.from(OLD_MODIFIED));
		var leftover = this.directory.resolve("application.2026-12-06.1.log" + CompressionFormat.of(compression).ending() + ".tmp");
		Files.writeString(leftover, "half written garbage");
		var unrelated = this.directory.resolve("other.2026-12-06.1.log" + CompressionFormat.of(compression).ending() + ".tmp");
		Files.writeString(unrelated, "not ours");

		Sinks.rollingFile(this.directory.resolve("application.log"))
				.pattern("application.%d{yyyy-MM-dd}.%i.log" + CompressionFormat.of(compression).ending())
				.maxBytes(1000)
				.timeSource(new SettableTime(DECEMBER_7), ZoneOffset.UTC)
				.build()
				.close();

		var compressed = this.directory.resolve("application.2026-12-06.1.log" + CompressionFormat.of(compression).ending());
		assertThat(RolledFiles.names(this.directory)).containsExactly(
				"application.2026-12-06.1.log" + CompressionFormat.of(compression).ending(),
				"application.log",
				unrelated.getFileName().toString());
		assertThat(Decompressed.text(compressed)).isEqualTo("one\ntwo\n");
		assertThat(Files.getLastModifiedTime(compressed).toInstant()).isEqualTo(OLD_MODIFIED);
	}

	@Test
	void aPlainFileAndItsCompressedTwinLeftByACrashEndAsTheCompressedFileOnly() throws IOException {
		Files.writeString(this.directory.resolve("application.2026-12-06.1.log"), "one\ntwo\n");
		Files.writeString(this.directory.resolve("application.2026-12-06.1.log.gz"), "an incomplete twin");

		Sinks.rollingFile(this.directory.resolve("application.log"))
				.pattern("application.%d{yyyy-MM-dd}.%i.log.gz")
				.maxBytes(1000)
				.build()
				.close();

		assertThat(RolledFiles.names(this.directory)).containsExactly("application.2026-12-06.1.log.gz", "application.log");
		assertThat(RolledFiles.content(this.directory.resolve("application.2026-12-06.1.log.gz"))).isEqualTo("one\ntwo\n");
	}

	@Test
	void aFileThatVanishesWhileQueuedIsSkippedWithoutAMessage() throws IOException {
		var captured = new ByteArrayOutputStream();
		var savedError = System.err;
		System.setErr(new PrintStream(captured, true, StandardCharsets.UTF_8));
		try {
			var compressor = new Compressor(CompressionFormat.GZIP);
			compressor.submit(this.directory.resolve("application.2026-12-06.1.log"));
			compressor.close();
		} finally {
			System.setErr(savedError);
		}

		assertThat(captured.toString(StandardCharsets.UTF_8)).doesNotContain("could not compress");
		assertThat(RolledFiles.names(this.directory)).isEmpty();
	}

	@Test
	void aFailureToCompressIsReportedOnceAndTheFileStaysPlain() throws IOException {
		Files.writeString(this.directory.resolve("application.2026-12-06.1.log"), "one\n");
		Files.writeString(this.directory.resolve("application.2026-12-06.2.log"), "two\n");
		Files.createDirectory(this.directory.resolve("application.2026-12-06.1.log.gz.tmp"));
		Files.createDirectory(this.directory.resolve("application.2026-12-06.2.log.gz.tmp"));
		var captured = new ByteArrayOutputStream();
		var savedError = System.err;
		System.setErr(new PrintStream(captured, true, StandardCharsets.UTF_8));
		try {
			Sinks.rollingFile(this.directory.resolve("application.log"))
					.pattern("application.%d{yyyy-MM-dd}.%i.log.gz")
					.maxBytes(1000)
					.build()
					.close();
		} finally {
			System.setErr(savedError);
		}

		assertThat(RolledFiles.content(this.directory.resolve("application.2026-12-06.1.log"))).isEqualTo("one\n");
		assertThat(RolledFiles.content(this.directory.resolve("application.2026-12-06.2.log"))).isEqualTo("two\n");
		assertThat(RolledFiles.names(this.directory)).noneMatch(name -> name.endsWith(".log.gz"));
		assertThat(captured.toString(StandardCharsets.UTF_8)).containsOnlyOnce("could not compress");
	}

	@Test
	void aMissingCommonsCompressLibraryIsRejectedAtBuildWithItsName() {
		var withoutCommons = new HidingClassLoader("org.apache.commons.compress");

		for (var ending : new String[] {".bz2", ".xz", ".zst"}) {
			assertThatThrownBy(() -> builder("application.%i.log" + ending).classpath(withoutCommons).build())
					.isInstanceOf(IllegalArgumentException.class)
					.hasMessageContaining(ending)
					.hasMessageContaining("org.apache.commons:commons-compress");
		}
		assertThat(RolledFiles.names(this.directory)).isEmpty();
	}

	@Test
	void aMissingXzLibraryIsRejectedAtBuildWithItsName() {
		assertThatThrownBy(() -> builder("application.%i.log.xz").classpath(new HidingClassLoader("org.tukaani")).build())
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("org.tukaani:xz");
	}

	@Test
	void aMissingZstdLibraryIsRejectedAtBuildWithItsName() {
		assertThatThrownBy(() -> builder("application.%i.log.zst").classpath(new HidingClassLoader("com.github.luben")).build())
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessageContaining("com.github.luben:zstd-jni");
	}

	@Test
	void theJdkEndingsNeedNoLibrary() throws IOException {
		var withoutLibraries = new HidingClassLoader("org.apache.commons", "org.tukaani", "com.github.luben");

		for (var ending : new String[] {".gz", ".zip", ".deflate"}) {
			builder("application.%i.log" + ending).classpath(withoutLibraries).build().close();
		}
	}

	private RollingFileSink.Builder builder(String pattern) {
		return Sinks.rollingFile(this.directory.resolve("application.log")).pattern(pattern).maxBytes(100);
	}

}
