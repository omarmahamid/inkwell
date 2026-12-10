package inkwell.internal.engine;

import static org.assertj.core.api.Assertions.assertThat;

import inkwell.Events;
import inkwell.RingKind;
import inkwell.Sink;
import inkwell.JsonField;
import inkwell.internal.format.JsonSettings;
import inkwell.internal.slf4j.InkwellLogger;
import inkwell.testsupport.Json;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.event.Level;

class JsonOutputTest {

	private static final long WINDOW_NANOS = 250_000L;

	private static final int STRIPE_BYTES = 1 << 16;

	private static final String[] HARD_TEXTS = {
			"",
			"plain ascii",
			"exactly8",
			"quote \" inside",
			"backslash \\ inside",
			"line\nfeed and\ttab and\rreturn",
			"control \u0000 \u0001 \u001f and delete \u007f",
			"latin é ü ñ",
			"cjk 中文 日本語",
			"emoji 😀 🚀",
			"lone high \uD800 surrogate",
			"lone low \uDC00 surrogate",
			"ends with a quote\"",
			"\"",
			"\\",
			"a".repeat(3000),
			"é".repeat(700) + "\"" + "b".repeat(900),
	};

	private final Collected sink = new Collected();

	private final InkwellMdcAdapter mdc = new InkwellMdcAdapter();

	private Engine engine;

	@AfterEach
	void stopTheEngine() {
		if (this.engine != null) {
			this.engine.stop();
		}
	}

	@Test
	void aPlainCallBecomesOneObjectWithTimeLevelThreadLoggerAndMessage() throws Exception {
		var logger = logger("shop.Orders", false);

		var worker = Thread.ofPlatform().name("worker-1").start(() -> logger.info("order {} placed by {}", 42L, "alice"));
		worker.join();

		var line = lines().getFirst();
		assertThat(line.keySet()).containsExactly("time", "level", "thread", "logger", "message");
		assertThat((String) line.get("time")).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}[+-]\\d{2}:\\d{2}");
		assertThat(line).containsEntry("level", "INFO").containsEntry("thread", "worker-1").containsEntry("logger", "shop.Orders")
				.containsEntry("message", "order 42 placed by alice");
	}

	@Test
	void typedFieldsKeepTheirTypesAndTheirOrder() {
		var logger = logger("typed", false);

		Events.info(logger).str("user", "alice").i64("order", 42).i64("negative", Long.MIN_VALUE).f64("price", 9.5).f64("whole", 3.0)
				.f64("tiny", 1.0e-7).f64("minusZero", -0.0).f64("nan", Double.NaN).bool("gift", true).bool("paid", false).str("none", null)
				.raw("list", "[1,2]".getBytes(StandardCharsets.US_ASCII)).log("order placed");

		var line = lines().getFirst();
		assertThat(line.keySet()).containsExactly("time", "level", "thread", "logger", "user", "order", "negative", "price", "whole", "tiny",
				"minusZero", "nan", "gift", "paid", "none", "list", "message");
		assertThat(line).containsEntry("user", "alice").containsEntry("order", 42L).containsEntry("negative", Long.MIN_VALUE)
				.containsEntry("price", 9.5).containsEntry("whole", 3.0).containsEntry("tiny", 1.0e-7).containsEntry("minusZero", -0.0)
				.containsEntry("nan", "NaN").containsEntry("gift", true).containsEntry("paid", false).containsEntry("none", null)
				.containsEntry("list", List.of(1L, 2L)).containsEntry("message", "order placed");
	}

	@Test
	void theTimeCanBeANumberOfMilliseconds() {
		var before = System.currentTimeMillis();
		var logger = logger("epoch", true);

		logger.info("now");

		var time = (Long) lines().getFirst().get("time");
		assertThat(time).isBetween(before - 1000, System.currentTimeMillis() + 1000);
	}

	@Test
	void everyHardTextComesBackUnchangedAsAValueAKeyAMessageAnArgumentAndAnMdcValue() {
		var logger = logger("hard", false);
		for (var text : HARD_TEXTS) {
			this.mdc.put("mdc", text);
			Events.info(logger).str("value", text).str("k" + text, "v").log(text);
			logger.info("argument <{}> and <{}>", text, text);
			this.mdc.clear();
		}

		var lines = lines();
		assertThat(lines).hasSize(2 * HARD_TEXTS.length);
		for (var i = 0; i < HARD_TEXTS.length; i++) {
			var text = HARD_TEXTS[i];
			var event = lines.get(2 * i);
			assertThat(event).as("event with <%s>", text).containsEntry("value", text).containsEntry("k" + text, "v").containsEntry("message", text)
					.containsEntry("mdc", text);
			var argument = new String(text.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
			assertThat(lines.get(2 * i + 1)).as("template with <%s>", text).containsEntry("message", "argument <" + argument + "> and <" + argument + ">");
		}
	}

	@Test
	void randomTextOverAllCharactersComesBackUnchanged() {
		var logger = logger("random", false);
		var random = new Random(20261209L);
		var texts = new ArrayList<String>();
		for (var i = 0; i < 3000; i++) {
			var length = random.nextInt(60);
			var text = new StringBuilder();
			for (var c = 0; c < length; c++) {
				var kind = random.nextInt(10);
				text.append((char) (kind < 5 ? 0x20 + random.nextInt(0x5f) : kind < 7 ? random.nextInt(0x100) : random.nextInt(0x10000)));
			}
			texts.add(text.toString());
			Events.info(logger).str("value", text.toString()).log(text.toString());
		}

		var lines = lines();
		assertThat(lines).hasSize(texts.size());
		for (var i = 0; i < texts.size(); i++) {
			assertThat(lines.get(i)).as("text number %s", i).containsEntry("value", texts.get(i)).containsEntry("message", texts.get(i));
		}
	}

	@Test
	void theFluentApiOfSlf4jWritesFieldsAndFillsInArguments() {
		var logger = logger("fluent", false);

		logger.atInfo().addKeyValue("user", "alice").addKeyValue("order", 42).addKeyValue("big", 1L << 40).addKeyValue("ok", true)
				.addKeyValue("ratio", 0.5).addKeyValue("lazy", () -> "made late").addArgument("x").addArgument(() -> 7).log("placed {} and {}");
		logger.atDebug().addKeyValue("hidden", 1).log("not written");
		logger.atWarn().setMessage("only a message").log();

		var lines = lines();
		assertThat(lines).hasSize(2);
		assertThat(lines.getFirst()).containsEntry("user", "alice").containsEntry("order", 42L).containsEntry("big", 1L << 40).containsEntry("ok", true)
				.containsEntry("ratio", 0.5).containsEntry("lazy", "made late").containsEntry("message", "placed x and 7");
		assertThat(lines.get(1)).containsEntry("level", "WARN").containsEntry("message", "only a message");
	}

	@Test
	void anExceptionBecomesAnErrorFieldAndAStackField() {
		var logger = logger("failing", false);

		logger.error("payment {} failed", 43, new IllegalStateException("time \"out\""));
		Events.warn(logger).cause(new IllegalArgumentException("bad")).i64("order", 44).log("typed");

		var lines = lines();
		assertThat(lines.getFirst()).containsEntry("level", "ERROR").containsEntry("message", "payment 43 failed")
				.containsEntry("error", "java.lang.IllegalStateException: time \"out\"");
		assertThat((String) lines.getFirst().get("stack")).startsWith("java.lang.IllegalStateException: time \"out\"\n\tat ").contains("JsonOutputTest");
		assertThat(lines.get(1)).containsEntry("order", 44L).containsEntry("error", "java.lang.IllegalArgumentException: bad").containsEntry("message", "typed");
	}

	@Test
	void anEventStartedInsideAnotherDoesNotDisturbIt() {
		var logger = logger("nested", false);

		var outer = Events.info(logger).str("phase", "outer start");
		Events.info(logger).i64("inner", 1).log("inner line");
		logger.info("plain inner line");
		outer.i64("after", 2).log("outer line");
		Events.info(logger).log("later line");

		var lines = lines();
		assertThat(lines).extracting(line -> line.get("message")).containsExactly("inner line", "plain inner line", "outer line", "later line");
		assertThat(lines.get(2)).containsEntry("phase", "outer start").containsEntry("after", 2L).doesNotContainKey("inner");
	}

	@Test
	void theMdcBecomesFieldsAndAChangeIsSeenByTheNextLine() {
		var logger = logger("context", false);

		this.mdc.put("request", "r-1");
		logger.info("first");
		this.mdc.put("user", "u\"1");
		logger.info("second");
		this.mdc.clear();
		logger.info("third");

		var lines = lines();
		assertThat(lines.getFirst()).containsEntry("request", "r-1").doesNotContainKey("user");
		assertThat(lines.get(1).keySet()).containsExactly("time", "level", "thread", "logger", "request", "user", "message");
		assertThat(lines.get(1)).containsEntry("user", "u\"1");
		assertThat(lines.get(2)).doesNotContainKeys("request", "user");
	}

	@Test
	void aLineLargerThanHalfAStripeIsReplacedByAValidLineThatSaysSo() {
		var logger = logger("large", false);

		Events.info(logger).str("blob", "x".repeat(STRIPE_BYTES)).log("too large");
		logger.info("after");

		var lines = lines();
		assertThat(lines.getFirst()).containsEntry("truncated", true).containsEntry("logger", "large");
		assertThat((String) lines.getFirst().get("message")).startsWith("the line was larger than half a stripe, bytes: ");
		assertThat(lines.get(1)).containsEntry("message", "after");
	}

	@Test
	void fieldsCanBeRenamedAndTheLevelWrittenInLowerCase() {
		var names = Map.of(JsonField.TIME, "@timestamp", JsonField.LEVEL, "severity", JsonField.THREAD, "t", JsonField.LOGGER, "log\"ger",
				JsonField.MESSAGE, "msg", JsonField.ERROR, "err", JsonField.STACK, "trace");
		var logger = logger("renamed", new JsonSettings(false, true, names, Set.of(), Map.of()));

		logger.warn("plain");
		Events.info(logger).i64("order", 1).log("typed twice");
		Events.info(logger).i64("order", 2).log("typed twice");
		Events.info(logger).i64("order", 3).log("typed twice");
		logger.error("failed", new IllegalStateException("boom"));

		var lines = lines();
		assertThat(lines.getFirst().keySet()).containsExactly("@timestamp", "severity", "t", "log\"ger", "msg");
		assertThat(lines.getFirst()).containsEntry("severity", "warn").containsEntry("msg", "plain");
		assertThat(lines.get(3)).containsEntry("severity", "info").containsEntry("order", 3L).containsEntry("msg", "typed twice");
		assertThat(lines.get(4).keySet()).containsExactly("@timestamp", "severity", "t", "log\"ger", "err", "trace", "msg");
		assertThat(lines.get(4)).containsEntry("err", "java.lang.IllegalStateException: boom");
	}

	@Test
	void fieldsCanBeLeftOutDownToALineWithNothingButTheCall() {
		var logger = logger("lean", new JsonSettings(true, false, Map.of(), Set.of(JsonField.TIME, JsonField.LEVEL, JsonField.THREAD, JsonField.LOGGER, JsonField.MDC), Map.of()));
		this.mdc.put("request", "r-1");

		Events.info(logger).i64("order", 7).log("with a field");
		logger.info("only a message");
		Events.info(logger).log();
		Events.info(logger).str("blob", "x".repeat(STRIPE_BYTES)).log("too large");

		var lines = lines();
		assertThat(lines.getFirst().keySet()).containsExactly("order", "message");
		assertThat(lines.get(1).keySet()).containsExactly("message");
		assertThat(lines.get(2)).isEmpty();
		assertThat(lines.get(3).keySet()).containsExactly("truncated", "message");
	}

	@Test
	void someFieldsCanBeLeftOutWhileTheOthersStay() {
		var logger = logger("partly", new JsonSettings(true, true, Map.of(), Set.of(JsonField.THREAD, JsonField.LOGGER), Map.of()));
		this.mdc.put("request", "r-1");

		Events.info(logger).i64("order", 7).log("order placed");

		var line = lines().getFirst();
		assertThat(line.keySet()).containsExactly("time", "level", "request", "order", "message");
		assertThat(line).containsEntry("level", "info");
		assertThat(line.get("time")).isInstanceOf(Long.class);
	}

	@Test
	void constantFieldsAreOnEveryLineAfterTheLoggerAndBeforeTheMdc() {
		var constants = new java.util.LinkedHashMap<String, String>();
		constants.put("service", "orders");
		constants.put("env", "pro\"d");
		var logger = logger("constant", new JsonSettings(false, false, Map.of(), Set.of(), constants));
		this.mdc.put("request", "r-1");

		logger.info("first");
		Events.info(logger).i64("order", 1).log("second");

		var lines = lines();
		assertThat(lines.getFirst().keySet()).containsExactly("time", "level", "thread", "logger", "service", "env", "request", "message");
		assertThat(lines.get(1)).containsEntry("service", "orders").containsEntry("env", "pro\"d").containsEntry("order", 1L);
	}

	@Test
	void everyLineOfEveryThreadArrivesCompleteAndInThatThreadsOrder() throws Exception {
		var logger = logger("threads", true);
		var workers = new Thread[4];
		for (var t = 0; t < workers.length; t++) {
			var tag = "w" + t;
			workers[t] = Thread.ofPlatform().name(tag).start(() -> {
				for (var i = 0L; i < 5000; i++) {
					Events.info(logger).i64("sequence", i).str("tag", tag).log("order placed");
				}
			});
		}
		for (var worker : workers) {
			worker.join();
		}

		var next = new java.util.HashMap<String, Long>();
		for (var line : lines()) {
			assertThat(line.get("thread")).isEqualTo(line.get("tag"));
			var expected = next.getOrDefault((String) line.get("thread"), 0L);
			assertThat(line.get("sequence")).as("sequence of %s", line.get("thread")).isEqualTo(expected);
			next.put((String) line.get("thread"), expected + 1);
		}
		assertThat(next).hasSize(4).containsValue(5000L);
	}

	private InkwellLogger logger(String name, boolean epochMillis) {
		return logger(name, JsonSettings.defaults(epochMillis));
	}

	private InkwellLogger logger(String name, JsonSettings settings) {
		this.engine = new Engine(new EngineSettings(RingKind.HEAP, null, 4, STRIPE_BYTES, this.sink, "%msg%n", WINDOW_NANOS, settings, false), this.mdc);
		this.engine.start();
		return new InkwellLogger(name, this.engine.writer(), Level.INFO);
	}

	private List<Map<String, Object>> lines() {
		this.engine.stop();
		this.engine = null;
		var lines = new ArrayList<Map<String, Object>>();
		for (var line : this.sink.text().split("\n")) {
			if (!line.isEmpty()) {
				lines.add(Json.object(line));
			}
		}
		return lines;
	}

	private static final class Collected implements Sink {

		private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

		@Override
		public synchronized void write(byte[] buffer, int length) {
			this.bytes.write(buffer, 0, length);
		}

		@Override
		public void close() {
		}

		private synchronized String text() {
			return this.bytes.toString(StandardCharsets.UTF_8);
		}

	}

}
