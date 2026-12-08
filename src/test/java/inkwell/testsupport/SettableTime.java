package inkwell.testsupport;

import java.time.Instant;
import java.time.InstantSource;

public final class SettableTime implements InstantSource {

	private Instant now;

	public SettableTime(Instant now) {
		this.now = now;
	}

	public void set(Instant now) {
		this.now = now;
	}

	@Override
	public Instant instant() {
		return this.now;
	}

}
