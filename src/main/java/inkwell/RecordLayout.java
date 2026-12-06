package inkwell;

final class RecordLayout {

	static final int KIND = 4;

	static final int TIMESTAMP = 8;

	static final int TEXT_LENGTH = 16;

	static final int PAYLOAD = 24;

	private RecordLayout() {
	}

	static int aligned(int size) {
		return (size + 7) & ~7;
	}

}
