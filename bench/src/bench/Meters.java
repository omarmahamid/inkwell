package bench;

import java.lang.management.ManagementFactory;

final class Meters {

	private static final com.sun.management.ThreadMXBean THREADS = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

	private static final com.sun.management.OperatingSystemMXBean SYSTEM = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();

	private Meters() {
	}

	static long threadAllocatedBytes() {
		return THREADS.getCurrentThreadAllocatedBytes();
	}

	static long threadCpuNanos() {
		return THREADS.getCurrentThreadCpuTime();
	}

	static long totalAllocatedBytes() {
		return THREADS.getTotalThreadAllocatedBytes();
	}

	static long processCpuNanos() {
		return SYSTEM.getProcessCpuTime();
	}

}
