package inkwell;

import java.util.List;

final class HidingClassLoader extends ClassLoader {

	private final List<String> hiddenPrefixes;

	HidingClassLoader(String... hiddenPrefixes) {
		super(HidingClassLoader.class.getClassLoader());
		this.hiddenPrefixes = List.of(hiddenPrefixes);
	}

	@Override
	protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
		for (var prefix : this.hiddenPrefixes) {
			if (name.startsWith(prefix)) {
				throw new ClassNotFoundException(name);
			}
		}
		return super.loadClass(name, resolve);
	}

}
