package inkwell.internal.rolling.compress;

import java.io.IOException;
import java.io.OutputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream;
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream;
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorOutputStream;

final class CommonsCompression {

	private CommonsCompression() {
	}

	static OutputStream wrap(CompressionFormat compression, OutputStream output) throws IOException {
		return switch (compression) {
			case BZIP2 -> new BZip2CompressorOutputStream(output);
			case XZ -> new XZCompressorOutputStream(output);
			case ZSTD -> new ZstdCompressorOutputStream(output);
			default -> throw new IllegalArgumentException(compression + " is not written by commons-compress");
		};
	}

}
