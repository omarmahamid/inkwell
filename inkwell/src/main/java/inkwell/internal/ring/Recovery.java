package inkwell.internal.ring;

import inkwell.Sink;
import java.io.IOException;
import java.lang.foreign.ValueLayout;

public final class Recovery {

	private Recovery() {
	}

	public static long emit(Ring ring, Sink sink) throws IOException {
		var segment = ring.segment();
		var batch = new byte[1 << 20];
		var length = 0;
		var recovered = 0L;
		for (var s = 0; s < ring.stripes(); s++) {
			var position = ring.head(s);
			var tail = ring.tail(s);
			while (position < tail) {
				var record = ring.recordAt(s, position);
				var size = ring.lengthAt(record);
				if (size == 0) {
					position += 8;
					continue;
				}
				if (size < 0) {
					position += -size;
					continue;
				}
				if (segment.get(ValueLayout.JAVA_BYTE, record + RecordLayout.KIND) == Ring.KIND_LOG) {
					var textLength = segment.get(ValueLayout.JAVA_INT, record + RecordLayout.TEXT_LENGTH);
					if (batch.length - length < textLength) {
						sink.write(batch, length);
						length = 0;
						if (batch.length < textLength) {
							batch = new byte[textLength];
						}
					}
					java.lang.foreign.MemorySegment.copy(segment, ValueLayout.JAVA_BYTE, record + RecordLayout.PAYLOAD, batch, length, textLength);
					length += textLength;
					recovered++;
				}
				position += size;
			}
		}
		if (length > 0) {
			sink.write(batch, length);
		}
		return recovered;
	}

}
