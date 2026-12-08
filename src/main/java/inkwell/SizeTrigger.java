package inkwell;

import java.time.Instant;

final class SizeTrigger implements RollTrigger {

	private final long maxBytes;

	SizeTrigger(long maxBytes) {
		this.maxBytes = maxBytes;
	}

	@Override
	public boolean isDue(OpenLog file, int incomingBytes, Instant now) {
		return file.bytes() + incomingBytes > this.maxBytes;
	}

}
