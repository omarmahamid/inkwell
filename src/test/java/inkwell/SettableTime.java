package inkwell;

import java.time.Instant;
import java.time.InstantSource;

final class SettableTime implements InstantSource {

	private Instant now;

	SettableTime(Instant now) {
		this.now = now;
	}

	void set(Instant now) {
		this.now = now;
	}

	@Override
	public Instant instant() {
		return this.now;
	}

}
