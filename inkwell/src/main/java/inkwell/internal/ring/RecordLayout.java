package inkwell.internal.ring;

public final class RecordLayout {

	public static final int KIND = 4;

	public static final int TIMESTAMP = 8;

	public static final int TEXT_LENGTH = 16;

	public static final int PAYLOAD = 24;

	private RecordLayout() {
	}

	// Rounds up to the next multiple of 8, so every record and its 8-byte timestamp start on an 8-byte boundary.
	public static int aligned(int size) {
		return (size + 7) & ~7;
	}

}
