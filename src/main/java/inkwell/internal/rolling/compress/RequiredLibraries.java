package inkwell.internal.rolling.compress;

final class RequiredLibraries {

	static final RequiredLibrary COMMONS_COMPRESS = new RequiredLibrary(
			"org.apache.commons.compress.compressors.CompressorOutputStream", "org.apache.commons:commons-compress");

	static final RequiredLibrary XZ = new RequiredLibrary("org.tukaani.xz.XZOutputStream", "org.tukaani:xz");

	static final RequiredLibrary ZSTD = new RequiredLibrary("com.github.luben.zstd.ZstdOutputStream", "com.github.luben:zstd-jni");

	private RequiredLibraries() {
	}

}
