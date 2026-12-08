package inkwell.internal.ring;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.VarHandle;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

final class SpaceWaiters {

	private static final VarHandle LONG = ValueLayout.JAVA_LONG.varHandle();

	private final ReentrantLock lock = new ReentrantLock();

	private final Condition released = this.lock.newCondition();

	private volatile int waiting;

	private volatile boolean closed;

	void awaitCleanPast(MemorySegment segment, long cleanAt, long seenClean) {
		this.lock.lock();
		try {
			this.waiting++;
			while (!this.closed && (long) LONG.getVolatile(segment, cleanAt) == seenClean) {
				this.released.awaitUninterruptibly();
			}
		} finally {
			this.waiting--;
			this.lock.unlock();
		}
	}

	boolean closed() {
		return this.closed;
	}

	void close() {
		this.closed = true;
		this.lock.lock();
		try {
			this.released.signalAll();
		} finally {
			this.lock.unlock();
		}
	}

	void wakeAll() {
		if (this.waiting == 0) {
			return;
		}
		this.lock.lock();
		try {
			this.released.signalAll();
		} finally {
			this.lock.unlock();
		}
	}

}
