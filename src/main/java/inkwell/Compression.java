package inkwell;

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.Locale;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public enum Compression {

	NONE(""),
	GZIP(".gz"),
	ZIP(".zip"),
	DEFLATE(".deflate"),
	BZIP2(".bz2", RequiredLibraries.COMMONS_COMPRESS),
	XZ(".xz", RequiredLibraries.COMMONS_COMPRESS, RequiredLibraries.XZ),
	ZSTD(".zst", RequiredLibraries.COMMONS_COMPRESS, RequiredLibraries.ZSTD);

	private final String ending;

	private final List<RequiredLibrary> libraries;

	Compression(String ending, RequiredLibrary... libraries) {
		this.ending = ending;
		this.libraries = List.of(libraries);
	}

	String ending() {
		return this.ending;
	}

	static Compression named(String name) {
		var wanted = name.trim().toUpperCase(Locale.ROOT);
		for (var compression : values()) {
			if (compression.name().equals(wanted)) {
				return compression;
			}
		}
		throw new IllegalArgumentException("The compression must be one of gzip, zip, deflate, bzip2, xz, zstd, none, got " + name);
	}

	static Compression endingOf(String pattern) {
		for (var compression : values()) {
			if (compression != NONE && pattern.endsWith(compression.ending)) {
				return compression;
			}
		}
		return NONE;
	}

	void requireLibraries(ClassLoader loader) {
		for (var library : this.libraries) {
			if (!library.isLoadableFrom(loader)) {
				throw new IllegalArgumentException("Compressing to " + this.ending + " needs the library " + library.coordinates() + " on the classpath");
			}
		}
		if (!this.libraries.isEmpty()) {
			probeLibraries();
		}
	}

	OutputStream wrap(OutputStream output, String entryName) throws IOException {
		return switch (this) {
			case NONE -> output;
			case GZIP -> new GZIPOutputStream(output);
			case DEFLATE -> new DeflaterOutputStream(output);
			case ZIP -> zipOf(output, entryName);
			case BZIP2, XZ, ZSTD -> CommonsCompression.wrap(this, output);
		};
	}

	private void probeLibraries() {
		try (var probe = CommonsCompression.wrap(this, OutputStream.nullOutputStream())) {
			probe.flush();
		} catch (IOException | LinkageError e) {
			throw new IllegalArgumentException("Compressing to " + this.ending + " is not possible because a library it needs does not work: " + e, e);
		}
	}

	private static OutputStream zipOf(OutputStream output, String entryName) throws IOException {
		var zip = new ZipOutputStream(output);
		zip.putNextEntry(new ZipEntry(entryName));
		return zip;
	}

}
