package inkwell.internal.format;

public final class LineCache {

	private PatternLayout layout;

	private byte[] logger;

	private int level = -1;

	private byte[] bytes = new byte[256];

	private int[] ends = new int[0];

	private int[] dateAt = new int[0];

	boolean holds(PatternLayout layout, byte[] logger, int level) {
		return this.layout == layout && this.logger == logger && this.level == level;
	}

	byte[] bytes(int capacity) {
		if (this.bytes.length < capacity) {
			this.bytes = new byte[capacity];
		}
		return this.bytes;
	}

	int[] ends(int count) {
		if (this.ends.length != count) {
			this.ends = new int[count];
		}
		return this.ends;
	}

	int[] dateAt(int count) {
		if (this.dateAt.length != count) {
			this.dateAt = new int[count];
		}
		return this.dateAt;
	}

	void hold(PatternLayout layout, byte[] logger, int level) {
		this.layout = layout;
		this.logger = logger;
		this.level = level;
	}

	byte[] bytes() {
		return this.bytes;
	}

	int[] ends() {
		return this.ends;
	}

	int[] dateAt() {
		return this.dateAt;
	}

}
