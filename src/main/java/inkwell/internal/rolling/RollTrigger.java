package inkwell.internal.rolling;

import java.time.Instant;

public interface RollTrigger {

	boolean isDue(OpenLog file, int incomingBytes, Instant now);

	static boolean anyDue(RollTrigger[] triggers, OpenLog file, int incomingBytes, Instant now) {
		for (var trigger : triggers) {
			if (trigger.isDue(file, incomingBytes, now)) {
				return true;
			}
		}
		return false;
	}

}
