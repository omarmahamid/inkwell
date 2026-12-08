package inkwell;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

final class RolledFiles {

	private static final Pattern FINISHED = Pattern.compile("application\\.(\\d{4}-\\d{2}-\\d{2}(?:-\\d{2})?)\\.(\\d+)\\.log");

	private RolledFiles() {
	}

	static List<String> names(Path directory) {
		try (Stream<Path> files = Files.list(directory)) {
			return files.map(file -> file.getFileName().toString()).sorted().toList();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	static List<Path> inFileOrder(Path directory) {
		var finished = names(directory).stream()
				.filter(name -> FINISHED.matcher(name).matches())
				.sorted(Comparator.comparing((String name) -> period(name)).thenComparingInt(name -> index(name)))
				.map(directory::resolve)
				.toList();
		var files = new ArrayList<>(finished);
		if (Files.exists(directory.resolve("application.log"))) {
			files.add(directory.resolve("application.log"));
		}
		return files;
	}

	static String content(Path file) {
		try {
			return Files.readString(file, StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	static List<String> linesOverAllFiles(Path directory) {
		var lines = new ArrayList<String>();
		for (var file : inFileOrder(directory)) {
			lines.addAll(content(file).lines().toList());
		}
		return lines;
	}

	private static String period(String name) {
		var matcher = FINISHED.matcher(name);
		matcher.matches();
		return matcher.group(1);
	}

	private static int index(String name) {
		var matcher = FINISHED.matcher(name);
		matcher.matches();
		return Integer.parseInt(matcher.group(2));
	}

}
