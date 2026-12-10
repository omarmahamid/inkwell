package inkwell.internal.rolling;

import java.time.Instant;

public final class SizeTrigger implements RollTrigger {

	private final long maxBytes;

	public SizeTrigger(long maxBytes) {
		this.maxBytes = maxBytes;
	}

	@Override
	public boolean isDue(OpenLog file, int incomingBytes, Instant now) {
		return file.bytes() + incomingBytes > this.maxBytes;
	}

}
