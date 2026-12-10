package inkwell.internal.rolling.compress;

record RequiredLibrary(String className, String coordinates) {

	boolean isLoadableFrom(ClassLoader loader) {
		try {
			Class.forName(this.className, false, loader);
			return true;
		} catch (ClassNotFoundException | LinkageError e) {
			return false;
		}
	}

}
