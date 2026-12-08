package inkwell.internal.engine;

import inkwell.internal.format.ThreadContext;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.spi.MDCAdapter;

public final class InkwellMdcAdapter implements MDCAdapter {

	private final ThreadLocal<ThreadContext> contexts = ThreadLocal.withInitial(() -> ThreadContext.of(Thread.currentThread()));

	private final ThreadLocal<Map<String, Deque<String>>> deques = ThreadLocal.withInitial(HashMap::new);

	ThreadContext context() {
		var context = this.contexts.get();
		var name = Thread.currentThread().getName();
		if (context.threadName() != name) {
			context = context.renamed(name);
			this.contexts.set(context);
		}
		return context;
	}

	@Override
	public void put(String key, String value) {
		if (key == null) {
			throw new IllegalArgumentException("The MDC key can not be null");
		}
		this.contexts.set(this.contexts.get().put(key, value));
	}

	@Override
	public String get(String key) {
		return this.contexts.get().get(key);
	}

	@Override
	public void remove(String key) {
		this.contexts.set(this.contexts.get().remove(key));
	}

	@Override
	public void clear() {
		this.contexts.set(this.contexts.get().withMdc(new String[0], new String[0]));
	}

	@Override
	public Map<String, String> getCopyOfContextMap() {
		var context = this.contexts.get();
		var copy = new LinkedHashMap<String, String>();
		for (var i = 0; i < context.keys().length; i++) {
			copy.put(context.keys()[i], context.values()[i]);
		}
		return copy;
	}

	@Override
	public void setContextMap(Map<String, String> contextMap) {
		var keys = contextMap.keySet().toArray(new String[0]);
		var values = new String[keys.length];
		for (var i = 0; i < keys.length; i++) {
			values[i] = contextMap.get(keys[i]);
		}
		this.contexts.set(this.contexts.get().withMdc(keys, values));
	}

	@Override
	public void pushByKey(String key, String value) {
		this.deques.get().computeIfAbsent(key, ignored -> new ArrayDeque<>()).push(value);
	}

	@Override
	public String popByKey(String key) {
		var deque = this.deques.get().get(key);
		return deque == null ? null : deque.poll();
	}

	@Override
	public Deque<String> getCopyOfDequeByKey(String key) {
		var deque = this.deques.get().get(key);
		return deque == null ? null : new ArrayDeque<>(deque);
	}

	@Override
	public void clearDequeByKey(String key) {
		var deque = this.deques.get().get(key);
		if (deque != null) {
			deque.clear();
		}
	}

}
