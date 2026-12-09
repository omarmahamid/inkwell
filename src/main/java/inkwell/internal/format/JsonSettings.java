package inkwell.internal.format;

import inkwell.JsonField;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public record JsonSettings(boolean epochMillis, boolean lowerCaseLevels, Map<JsonField, String> names, Set<JsonField> omitted, Map<String, String> constants) {

	private static final Map<JsonField, String> DEFAULT_NAMES = Map.of(
			JsonField.TIME, "time",
			JsonField.LEVEL, "level",
			JsonField.THREAD, "thread",
			JsonField.LOGGER, "logger",
			JsonField.MESSAGE, "message",
			JsonField.ERROR, "error",
			JsonField.STACK, "stack");

	private static final Set<JsonField> CAN_BE_OMITTED = Set.of(JsonField.TIME, JsonField.LEVEL, JsonField.THREAD, JsonField.LOGGER, JsonField.MDC);

	public JsonSettings {
		names = Map.copyOf(names);
		omitted = Set.copyOf(omitted);
		constants = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(constants));
		for (var field : omitted) {
			if (!CAN_BE_OMITTED.contains(field)) {
				throw new IllegalArgumentException("Only time, level, thread, logger and mdc can be left out, got " + field.name().toLowerCase(java.util.Locale.ROOT));
			}
		}
		var used = new HashSet<String>();
		for (var field : DEFAULT_NAMES.keySet()) {
			var name = names.getOrDefault(field, DEFAULT_NAMES.get(field));
			if (name.isBlank()) {
				throw new IllegalArgumentException("The name of the " + field.name().toLowerCase(java.util.Locale.ROOT) + " field can not be empty");
			}
			if (!omitted.contains(field) && !used.add(name)) {
				throw new IllegalArgumentException("Two JSON fields are both named " + name);
			}
		}
		if (names.containsKey(JsonField.MDC)) {
			throw new IllegalArgumentException("The mdc is written as one field per entry and has no name of its own");
		}
		for (var key : constants.keySet()) {
			if (key.isBlank()) {
				throw new IllegalArgumentException("The name of a constant JSON field can not be empty");
			}
			if (!used.add(key)) {
				throw new IllegalArgumentException("Two JSON fields are both named " + key);
			}
		}
	}

	public static JsonSettings defaults(boolean epochMillis) {
		return new JsonSettings(epochMillis, false, Map.of(), Set.of(), Map.of());
	}

	String name(JsonField field) {
		return this.names.getOrDefault(field, DEFAULT_NAMES.get(field));
	}

	boolean writes(JsonField field) {
		return !this.omitted.contains(field);
	}

}
