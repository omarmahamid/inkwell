package inkwell.testsupport;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipInputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream;
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream;

public final class Decompressed {

	private Decompressed() {
	}

	public static String text(Path file) {
		var name = file.getFileName().toString();
		try (var raw = Files.newInputStream(file)) {
			if (name.endsWith(".zip")) {
				return zipText(raw);
			}
			try (var reader = readerFor(name, raw)) {
				return new String(reader.readAllBytes(), StandardCharsets.UTF_8);
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	public static List<String> zipEntryNames(Path file) {
		var names = new ArrayList<String>();
		try (var zip = new ZipInputStream(Files.newInputStream(file))) {
			for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
				names.add(entry.getName());
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		return names;
	}

	static boolean isCompressed(String name) {
		return name.endsWith(".gz") || name.endsWith(".zip") || name.endsWith(".deflate") || name.endsWith(".bz2")
				|| name.endsWith(".xz") || name.endsWith(".zst");
	}

	private static String zipText(InputStream raw) throws IOException {
		var text = new StringBuilder();
		try (var zip = new ZipInputStream(raw)) {
			while (zip.getNextEntry() != null) {
				text.append(new String(zip.readAllBytes(), StandardCharsets.UTF_8));
			}
		}
		return text.toString();
	}

	private static InputStream readerFor(String name, InputStream raw) throws IOException {
		if (name.endsWith(".gz")) {
			return new GZIPInputStream(raw);
		}
		if (name.endsWith(".deflate")) {
			return new InflaterInputStream(raw);
		}
		if (name.endsWith(".bz2")) {
			return new BZip2CompressorInputStream(raw);
		}
		if (name.endsWith(".xz")) {
			return new XZCompressorInputStream(raw);
		}
		if (name.endsWith(".zst")) {
			return new ZstdCompressorInputStream(raw);
		}
		return raw;
	}

}
