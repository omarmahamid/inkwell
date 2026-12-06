package bench;

import inkwell.Inkwell;
import inkwell.InkwellConfig;
import inkwell.InkwellLoggerFactory;
import inkwell.RingKind;
import inkwell.Sinks;
import java.lang.foreign.Arena;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.VarHandle;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.slf4j.LoggerFactory;

public final class KillChild {

	private static final VarHandle LONG = ValueLayout.JAVA_LONG.varHandle();

	private KillChild() {
	}

	public static void main(String[] args) throws Exception {
		var phase = args[0];
		var dir = Path.of(args[1]);
		var threads = Integer.parseInt(args[2]);
		Inkwell.configure(InkwellConfig.builder()
				.ring(RingKind.MAPPED)
				.ringFile(dir.resolve("ring.bin"))
				.stripeBytes(Integer.getInteger("inkwell.stripeBytes", 4 << 20))
				.sink(Sinks.file(dir.resolve(phase.equals("log") ? "out-1.log" : "out-2.log")))
				.pattern(Workload.PATTERN)
				.build());
		var factory = (InkwellLoggerFactory) LoggerFactory.getILoggerFactory();
		if (phase.equals("recover")) {
			factory.stop();
			System.out.println("RECOVERED " + factory.recoveredRecords());
			return;
		}
		var progress = FileChannel.open(dir.resolve("progress.bin"), StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE)
				.map(FileChannel.MapMode.READ_WRITE, 0, threads * 128L, Arena.global());
		var logger = LoggerFactory.getLogger(Workload.LOGGER_NAME);
		for (var t = 0; t < threads; t++) {
			var index = t;
			var name = Workload.threadName(index);
			Thread.ofPlatform().name(name).start(() -> {
				Workload.enterRequestContext(index);
				for (var sequence = 0L; ; sequence++) {
					Workload.logOne(logger, sequence, name);
					LONG.setRelease(progress, index * 128L, sequence + 1);
				}
			});
		}
		System.out.println("READY");
		System.out.flush();
		Thread.sleep(Long.MAX_VALUE);
	}

}
