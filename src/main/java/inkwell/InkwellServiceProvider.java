package inkwell;

import inkwell.internal.engine.Engine;
import inkwell.internal.engine.InkwellMdcAdapter;
import inkwell.internal.slf4j.LevelRules;
import org.slf4j.IMarkerFactory;
import org.slf4j.helpers.BasicMarkerFactory;
import org.slf4j.spi.MDCAdapter;
import org.slf4j.spi.SLF4JServiceProvider;

public final class InkwellServiceProvider implements SLF4JServiceProvider {

	private final IMarkerFactory markerFactory = new BasicMarkerFactory();

	private final InkwellMdcAdapter mdcAdapter = new InkwellMdcAdapter();

	private final Engine engine;

	private final InkwellLoggerFactory loggerFactory;

	private final boolean shutdownHook;

	public InkwellServiceProvider() {
		var config = Inkwell.config();
		this.engine = new Engine(config.engineSettings(), this.mdcAdapter);
		this.loggerFactory = new InkwellLoggerFactory(this.engine, new LevelRules(config.level(), config.loggerLevels()));
		this.shutdownHook = config.shutdownHook();
	}

	@Override
	public InkwellLoggerFactory getLoggerFactory() {
		return this.loggerFactory;
	}

	@Override
	public IMarkerFactory getMarkerFactory() {
		return this.markerFactory;
	}

	@Override
	public MDCAdapter getMDCAdapter() {
		return this.mdcAdapter;
	}

	@Override
	public String getRequestedApiVersion() {
		return "2.0.99";
	}

	@Override
	public void initialize() {
		this.engine.start();
		if (this.shutdownHook) {
			Runtime.getRuntime().addShutdownHook(Thread.ofPlatform().name("inkwell-shutdown").unstarted(this.engine::stop));
		}
	}

}
