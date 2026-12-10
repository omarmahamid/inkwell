package inkwell;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import inkwell.internal.engine.Engine;
import inkwell.internal.engine.InkwellMdcAdapter;
import inkwell.internal.slf4j.LevelRules;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.slf4j.event.Level;

class RuntimeLevelsTest {

	private final ByteArrayOutputStream output = new ByteArrayOutputStream();

	private final InkwellLoggerFactory factory = factory(new LevelRules(Level.INFO, Map.of("shop.orders", Level.WARN)));

	@Test
	void aLevelSetAtRuntimeReachesALoggerThatAlreadyExists() {
		var logger = this.factory.getLogger("shop.cart.CartService");

		logger.debug("before");
		this.factory.level("shop.cart", Level.DEBUG);
		logger.debug("after");

		assertThat(written()).isEqualTo("DEBUG shop.cart.CartService after\n");
	}

	@Test
	void aLevelSetAtRuntimeAppliesToALoggerCreatedAfterwards() {
		this.factory.level("shop.cart", Level.DEBUG);

		this.factory.getLogger("shop.cart.CartService").debug("created later");

		assertThat(written()).isEqualTo("DEBUG shop.cart.CartService created later\n");
	}

	@Test
	void aLevelSetOnAParentKeepsTheLevelSetBelowIt() {
		var orders = this.factory.getLogger("shop.orders.OrderService");
		var cart = this.factory.getLogger("shop.cart.CartService");

		this.factory.level("shop", Level.DEBUG);
		orders.info("orders stay at warn");
		cart.debug("cart follows shop");

		assertThat(written()).isEqualTo("DEBUG shop.cart.CartService cart follows shop\n");
	}

	@Test
	void anInheritedNameFollowsItsParentAgain() {
		var orders = this.factory.getLogger("shop.orders.OrderService");

		this.factory.inherit("shop.orders");
		orders.info("orders follow the root");

		assertThat(written()).isEqualTo("INFO shop.orders.OrderService orders follow the root\n");
	}

	@Test
	void theRootIsChangedThroughItsSlf4jName() {
		var cart = this.factory.getLogger("shop.cart.CartService");

		this.factory.level("ROOT", Level.ERROR);
		cart.warn("below the new root level");
		cart.error("written");

		assertThat(this.factory.level("ROOT")).contains(Level.ERROR);
		assertThat(written()).isEqualTo("ERROR shop.cart.CartService written\n");
	}

	@Test
	void offSilencesANameAndEverythingBelowIt() {
		var cart = this.factory.getLogger("shop.cart.CartService");

		this.factory.off("shop.cart");
		cart.error("silenced");

		assertThat(this.factory.level("shop.cart.CartService")).isEmpty();
		assertThat(written()).isEmpty();
	}

	@Test
	void theConfiguredLevelsNameTheRootRoot() {
		this.factory.off("shop.noisy");

		assertThat(this.factory.levels()).containsOnly(
				Map.entry("ROOT", Optional.of(Level.INFO)),
				Map.entry("shop.orders", Optional.of(Level.WARN)),
				Map.entry("shop.noisy", Optional.empty()));
	}

	@Test
	void theLoggerNamesAreTheLoggersCreatedSoFar() {
		this.factory.getLogger("shop.cart.CartService");
		this.factory.getLogger("shop.orders.OrderService");

		assertThat(this.factory.loggerNames()).containsExactlyInAnyOrder("shop.cart.CartService", "shop.orders.OrderService");
	}

	@Test
	void aMissingLevelIsRejectedWithTheWayToSilenceALogger() {
		assertThatThrownBy(() -> this.factory.level("shop", null))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessage("The level can not be null, use off(logger) to silence a logger");
	}

	@Test
	void aMissingLoggerNameIsRejectedWithTheRootName() {
		assertThatThrownBy(() -> this.factory.off(null))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessage("The logger name can not be null, use ROOT for the root");
	}

	@Test
	void theRootLevelCanNotBeInherited() {
		assertThatThrownBy(() -> this.factory.inherit("ROOT"))
				.isInstanceOf(IllegalArgumentException.class)
				.hasMessage("The root level can not be removed, set it to a level or to off");
	}

	@Test
	void aChangeWhileThreadsLogLosesNoLineAndWritesNothingBelowTheNewLevelOnceSeen() throws InterruptedException {
		this.factory.level("shop", Level.DEBUG);
		var threads = 16;
		var started = new CountDownLatch(threads);
		var changed = new AtomicBoolean();
		var infoLines = new long[threads];
		var workers = new ArrayList<Thread>();
		for (var index = 0; index < threads; index++) {
			var id = index;
			workers.add(Thread.ofPlatform().start(() -> {
				var logger = this.factory.getLogger("shop.worker" + id);
				started.countDown();
				while (!changed.get()) {
					logger.debug("early {}", id);
					logger.info("counted {}", id);
					infoLines[id]++;
				}
				logger.debug("late {}", id);
			}));
		}
		started.await();
		Thread.sleep(20);
		this.factory.level("shop", Level.INFO);
		changed.set(true);
		for (var worker : workers) {
			worker.join();
		}

		var lines = written().lines().toList();
		assertThat(lines).noneMatch(line -> line.contains(" late "));
		for (var id = 0; id < threads; id++) {
			var marker = "INFO shop.worker" + id + " counted " + id;
			assertThat(lines.stream().filter(marker::equals).count()).isEqualTo(infoLines[id]);
		}
	}

	private InkwellLoggerFactory factory(LevelRules levels) {
		var engine = new Engine(InkwellConfig.builder()
				.ring(RingKind.HEAP)
				.stripes(4)
				.stripeBytes(1 << 20)
				.pattern("%level %logger %msg%n")
				.sink(Sinks.stream(this.output))
				.build().engineSettings(), new InkwellMdcAdapter());
		engine.start();
		return new InkwellLoggerFactory(engine, levels);
	}

	private String written() {
		this.factory.stop();
		return this.output.toString(StandardCharsets.UTF_8);
	}

}
