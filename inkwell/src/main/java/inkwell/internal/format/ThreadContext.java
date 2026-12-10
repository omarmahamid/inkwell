package inkwell.internal.format;

import java.nio.charset.StandardCharsets;

public record ThreadContext(String threadName, byte[] threadNameBytes, String[] keys, String[] values, byte[] mdcBytes, byte[] scratch, LineCache lines, JsonLine json) {

	private static final String[] NONE = new String[0];

	public static ThreadContext of(Thread thread) {
		var name = thread.getName();
		return new ThreadContext(name, name.getBytes(StandardCharsets.UTF_8), NONE, NONE, new byte[0], new byte[1024], new LineCache(), new JsonLine());
	}

	public ThreadContext renamed(String name) {
		return new ThreadContext(name, name.getBytes(StandardCharsets.UTF_8), this.keys, this.values, this.mdcBytes, this.scratch, new LineCache(), this.json);
	}

	public ThreadContext withMdc(String[] keys, String[] values) {
		var text = new StringBuilder();
		for (var i = 0; i < keys.length; i++) {
			if (i > 0) {
				text.append(", ");
			}
			text.append(keys[i]).append('=').append(values[i]);
		}
		return new ThreadContext(this.threadName, this.threadNameBytes, keys, values, text.toString().getBytes(StandardCharsets.UTF_8), this.scratch, new LineCache(), this.json);
	}

	public String get(String key) {
		var index = indexOf(key);
		return index < 0 ? null : this.values[index];
	}

	public ThreadContext put(String key, String value) {
		var index = indexOf(key);
		if (index >= 0) {
			var values = this.values.clone();
			values[index] = value;
			return withMdc(this.keys, values);
		}
		var keys = java.util.Arrays.copyOf(this.keys, this.keys.length + 1);
		var values = java.util.Arrays.copyOf(this.values, this.values.length + 1);
		keys[this.keys.length] = key;
		values[this.values.length] = value;
		return withMdc(keys, values);
	}

	public ThreadContext remove(String key) {
		var index = indexOf(key);
		if (index < 0) {
			return this;
		}
		var keys = new String[this.keys.length - 1];
		var values = new String[this.values.length - 1];
		for (int from = 0, to = 0; from < this.keys.length; from++) {
			if (from != index) {
				keys[to] = this.keys[from];
				values[to] = this.values[from];
				to++;
			}
		}
		return withMdc(keys, values);
	}

	private int indexOf(String key) {
		for (var i = 0; i < this.keys.length; i++) {
			if (this.keys[i].equals(key)) {
				return i;
			}
		}
		return -1;
	}

}
