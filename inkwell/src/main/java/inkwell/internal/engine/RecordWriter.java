package inkwell.internal.engine;

import inkwell.internal.format.JsonLayout;
import inkwell.internal.format.JsonLine;
import inkwell.internal.format.MessageTemplate;
import inkwell.internal.format.PatternLayout;
import inkwell.internal.format.TextCache;
import inkwell.internal.ring.RecordLayout;
import inkwell.internal.ring.Ring;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

public final class RecordWriter {

	private static final VarHandle INT_AT = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.nativeOrder());

	private static final VarHandle LONG_AT = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.nativeOrder());

	private static final int ABANDONED_AFTER = 1000;

	private final Ring ring;

	private final Clock clock;

	private final InkwellMdcAdapter mdc;

	private final PatternLayout layout;

	private final MemorySegment segment;

	private final int stripeMask;

	private final int largestRecord;

	private final MessageTemplate[] templates = new MessageTemplate[256];

	private final JsonLayout json;

	private final TextCache keys = TextCache.ofKeys();

	private final TextCache messages;

	private final byte[] messageKey;

	RecordWriter(Ring ring, Clock clock, InkwellMdcAdapter mdc, PatternLayout layout, JsonLayout json) {
		this.ring = ring;
		this.clock = clock;
		this.mdc = mdc;
		this.layout = layout;
		this.json = json;
		this.messageKey = json == null ? null : json.messageKey();
		this.messages = json == null ? null : TextCache.ofMessages(this.messageKey);
		this.segment = ring.segment();
		this.stripeMask = ring.stripes() - 1;
		this.largestRecord = (int) (ring.stripeBytes() / 2);
	}

	public boolean json() {
		return this.json != null;
	}

	public JsonEvent event(int level, byte[] logger) {
		var context = this.mdc.context();
		var line = context.json();
		if (line.open() && line.staleBegin() <= ABANDONED_AFTER) {
			var nested = new JsonLine();
			nested.begin(this.json, context, level, logger, new byte[context.scratch().length], RecordLayout.PAYLOAD);
			return new JsonEvent(this, nested);
		}
		var event = (JsonEvent) line.attachment();
		if (event == null) {
			event = new JsonEvent(this, line);
			line.attach(event);
		} else if (line.open()) {
			event.clear();
		}
		line.begin(this.json, context, level, logger, context.scratch(), RecordLayout.PAYLOAD);
		return event;
	}

	byte[] errorKey() {
		return this.json.errorKey();
	}

	byte[] stackKey() {
		return this.json.stackKey();
	}

	byte[] keyBytes(String key) {
		return this.keys.find(key);
	}

	void message(JsonLine line, String template, int argCount, Object[] arguments) {
		if (template == null) {
			return;
		}
		if (argCount > 0) {
			templated(line, template, argCount, null, null, arguments);
			return;
		}
		var cached = this.messages.find(template);
		if (cached != null) {
			line.bytes(cached);
			return;
		}
		line.bytes(this.messageKey);
		line.stringValue(template);
	}

	void commit(JsonLine line) {
		var end = line.finish();
		if (end > this.largestRecord) {
			end = line.replaceWithTooLarge(end - RecordLayout.PAYLOAD);
		}
		var r = line.buffer();
		r[RecordLayout.KIND] = Ring.KIND_LOG;
		INT_AT.set(r, RecordLayout.TEXT_LENGTH, end - RecordLayout.PAYLOAD);
		var aligned = RecordLayout.aligned(end);
		var record = this.ring.claim(stripeOf(Thread.currentThread()), aligned);
		if (record == Ring.NO_SPACE) {
			return;
		}
		var timestamp = this.clock.now();
		line.stamp(timestamp);
		LONG_AT.set(r, RecordLayout.TIMESTAMP, timestamp);
		MemorySegment.copy(r, Integer.BYTES, this.segment, ValueLayout.JAVA_BYTE, record + Integer.BYTES, aligned - Integer.BYTES);
		this.ring.commit(record, aligned);
	}

	private void templated(JsonLine line, String template, int argCount, Object first, Object second, Object[] rest) {
		var compiled = compiled(template);
		var a = normalized(rest != null ? rest[0] : first);
		var b = argCount > 1 ? normalized(rest != null ? rest[1] : second) : null;
		Object[] more = null;
		var bound = compiled.length() + textBound(a);
		if (argCount > 1) {
			bound += textBound(b);
		}
		if (argCount > 2) {
			more = new Object[argCount - 2];
			for (var i = 2; i < argCount; i++) {
				more[i - 2] = normalized(rest[i]);
				bound += textBound(more[i - 2]);
			}
		}
		line.bytes(this.messageKey);
		line.templateValue(compiled, bound, argCount, a, b, more);
	}

	private void writeJson(int level, byte[] logger, String template, int argCount, Object first, Object second, Object[] rest) {
		var event = event(level, logger);
		var line = event.line();
		if (template != null && argCount > 0) {
			templated(line, template, argCount, first, second, rest);
		} else {
			message(line, template, 0, null);
		}
		commit(line);
	}

	public void write(int level, byte[] logger, String template, int argCount, Object first, Object second, Object[] rest) {
		if (this.json != null) {
			writeJson(level, logger, template, argCount, first, second, rest);
			return;
		}
		var context = this.mdc.context();
		var templateText = argCount > 0 ? compiled(template) : textOf(template);
		var a = argCount > 0 ? normalized(rest != null ? rest[0] : first) : null;
		var b = argCount > 1 ? normalized(rest != null ? rest[1] : second) : null;
		Object[] more = null;
		var messageBound = textLength(templateText);
		if (argCount > 0) {
			messageBound += textBound(a);
		}
		if (argCount > 1) {
			messageBound += textBound(b);
		}
		if (argCount > 2) {
			more = new Object[argCount - 2];
			for (var i = 2; i < argCount; i++) {
				more[i - 2] = normalized(rest[i]);
				messageBound += textBound(more[i - 2]);
			}
		}
		var bound = RecordLayout.aligned(RecordLayout.PAYLOAD + this.layout.lineBound(context, level, logger, messageBound));
		var r = context.scratch().length >= bound ? context.scratch() : new byte[bound];
		var end = this.layout.format(r, RecordLayout.PAYLOAD, level, logger, context, templateText, argCount, a, b, more);
		var stored = Math.min(end, this.largestRecord);
		r[RecordLayout.KIND] = Ring.KIND_LOG;
		INT_AT.set(r, RecordLayout.TEXT_LENGTH, stored - RecordLayout.PAYLOAD);
		var aligned = RecordLayout.aligned(stored);
		var record = this.ring.claim(stripeOf(Thread.currentThread()), aligned);
		if (record == Ring.NO_SPACE) {
			return;
		}
		var timestamp = this.clock.now();
		this.layout.stamp(r, context.lines(), timestamp);
		if (stored < end) {
			r[stored - 1] = '\n';
		}
		LONG_AT.set(r, RecordLayout.TIMESTAMP, timestamp);
		MemorySegment.copy(r, Integer.BYTES, this.segment, ValueLayout.JAVA_BYTE, record + Integer.BYTES, aligned - Integer.BYTES);
		this.ring.commit(record, aligned);
	}

	private MessageTemplate compiled(String template) {
		var slot = template.hashCode() & (this.templates.length - 1);
		var cached = this.templates[slot];
		if (cached != null && (cached.source() == template || cached.source().equals(template))) {
			return cached;
		}
		var fresh = MessageTemplate.compile(template);
		this.templates[slot] = fresh;
		return fresh;
	}

	// Multiplicative hashing: 0x9E3779B97F4A7C15 is 2^64 / golden ratio, which spreads consecutive ids evenly.
	// The shift picks bits 40..44 of the product; 40 is arbitrary, the textbook form keeps the top bits.
	private int stripeOf(Thread thread) {
		return (int) ((thread.threadId() * 0x9E3779B97F4A7C15L) >>> 40) & this.stripeMask;
	}

	private static Object normalized(Object value) {
		return switch (value) {
			case null -> null;
			case Long l -> l;
			case Integer i -> i;
			case Short s -> (int) s;
			case Byte b -> (int) b;
			case String s -> textOf(s);
			default -> textOf(String.valueOf(value));
		};
	}

	private static Object textOf(String text) {
		for (var i = 0; i < text.length(); i++) {
			if (text.charAt(i) >= 0x80) {
				return text.getBytes(StandardCharsets.UTF_8);
			}
		}
		return text;
	}

	private static int textLength(Object text) {
		return switch (text) {
			case String s -> s.length();
			case MessageTemplate t -> t.length();
			default -> ((byte[]) text).length;
		};
	}

	private static int textBound(Object value) {
		return switch (value) {
			case null -> 4;
			case Long ignored -> 20;
			case Integer ignored -> 11;
			default -> textLength(value);
		};
	}

}
