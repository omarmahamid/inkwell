package escbench;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.concurrent.TimeUnit;
import jdk.incubator.vector.ByteVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(value = 1, jvmArgsAppend = {"--add-modules", "jdk.incubator.vector"})
public class EscapeScan {

	private static final VarHandle LONG_AT = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);

	private static final VectorSpecies<Byte> SPECIES = ByteVector.SPECIES_PREFERRED;

	private static final long ONES = 0x0101010101010101L;

	private static final long HIGH = 0x8080808080808080L;

	@Param({"16", "64", "256"})
	int length;

	String text;

	byte[] out;

	@Setup
	public void setUp() {
		var builder = new StringBuilder();
		var words = "order 4711 placed by customer w01 in region eu-west ";
		while (builder.length() < this.length) {
			builder.append(words);
		}
		this.text = builder.substring(0, this.length);
		this.out = new byte[this.length + 64];
		for (var bad : new char[] {'"', '\\', '\n', 'é', 0x1f}) {
			for (var at = 0; at < this.length; at++) {
				var broken = new StringBuilder(this.text);
				broken.setCharAt(at, bad);
				var s = broken.toString();
				if (scalar(s, this.out) || copyThenScalarBytes(s, this.out) || copyThenSwar(s, this.out) || copyThenVector(s, this.out)) {
					throw new IllegalStateException("missed " + (int) bad + " at " + at);
				}
			}
		}
		if (!scalar(this.text, this.out) || !copyThenScalarBytes(this.text, this.out) || !copyThenSwar(this.text, this.out) || !copyThenVector(this.text, this.out)) {
			throw new IllegalStateException("clean text was rejected");
		}
		this.text.getBytes(0, this.length, this.out, 0);
		java.util.Arrays.fill(this.out, this.length, this.out.length, (byte) 'x');
		System.out.println("vector species: " + SPECIES);
	}

	@Benchmark
	public byte[] copyOnly() {
		this.text.getBytes(0, this.text.length(), this.out, 0);
		return this.out;
	}

	@Benchmark
	public boolean scalarChars() {
		return scalar(this.text, this.out);
	}

	@Benchmark
	public boolean copyThenScalar() {
		return copyThenScalarBytes(this.text, this.out);
	}

	@Benchmark
	public boolean copyThenSwar8() {
		return copyThenSwar(this.text, this.out);
	}

	@Benchmark
	public boolean copyThenVectorApi() {
		return copyThenVector(this.text, this.out);
	}

	@Benchmark
	public boolean scanOnlyScalar() {
		var out = this.out;
		var n = this.length;
		for (var i = 0; i < n; i++) {
			var b = out[i];
			if (b < 0x20 || b == '"' || b == '\\') {
				return false;
			}
		}
		return true;
	}

	@Benchmark
	public boolean scanOnlySwar8() {
		var out = this.out;
		var n = this.length;
		for (var i = 0; i + 8 <= n; i += 8) {
			var x = (long) LONG_AT.get(out, i);
			var quote = x ^ (ONES * '"');
			var slash = x ^ (ONES * '\\');
			if (((x & HIGH) | ((x - ONES * 0x20) & ~x & HIGH) | ((quote - ONES) & ~quote & HIGH) | ((slash - ONES) & ~slash & HIGH)) != 0) {
				return false;
			}
		}
		return true;
	}

	@Benchmark
	public boolean scanOnlyVectorApi() {
		var out = this.out;
		var n = this.length;
		for (var i = 0; i < n; i += SPECIES.length()) {
			var v = ByteVector.fromArray(SPECIES, out, i);
			if (v.compare(VectorOperators.LT, (byte) 0x20).or(v.eq((byte) '"')).or(v.eq((byte) '\\')).anyTrue()) {
				return false;
			}
		}
		return true;
	}

	static boolean scalar(String s, byte[] out) {
		var n = s.length();
		for (var i = 0; i < n; i++) {
			var c = s.charAt(i);
			if (c < 0x20 || c == '"' || c == '\\' || c >= 0x80) {
				return false;
			}
			out[i] = (byte) c;
		}
		return true;
	}

	static boolean copyThenScalarBytes(String s, byte[] out) {
		var n = s.length();
		for (var i = 0; i < n; i++) {
			if (s.charAt(i) >= 0x100) {
				return false;
			}
		}
		s.getBytes(0, n, out, 0);
		for (var i = 0; i < n; i++) {
			var b = out[i];
			if (b < 0x20 || b == '"' || b == '\\') {
				return false;
			}
		}
		return true;
	}

	static boolean copyThenSwar(String s, byte[] out) {
		var n = s.length();
		s.getBytes(0, n, out, 0);
		var i = 0;
		for (; i + 8 <= n; i += 8) {
			var x = (long) LONG_AT.get(out, i);
			var quote = x ^ (ONES * '"');
			var slash = x ^ (ONES * '\\');
			var bad = (x & HIGH)
					| ((x - ONES * 0x20) & ~x & HIGH)
					| ((quote - ONES) & ~quote & HIGH)
					| ((slash - ONES) & ~slash & HIGH);
			if (bad != 0) {
				return false;
			}
		}
		for (; i < n; i++) {
			var b = out[i];
			if (b < 0x20 || b == '"' || b == '\\') {
				return false;
			}
		}
		return wide(s, n);
	}

	static boolean copyThenVector(String s, byte[] out) {
		var n = s.length();
		s.getBytes(0, n, out, 0);
		var i = 0;
		var bound = SPECIES.loopBound(n);
		for (; i < bound; i += SPECIES.length()) {
			var v = ByteVector.fromArray(SPECIES, out, i);
			if (v.compare(VectorOperators.LT, (byte) 0x20).or(v.eq((byte) '"')).or(v.eq((byte) '\\')).anyTrue()) {
				return false;
			}
		}
		for (; i < n; i++) {
			var b = out[i];
			if (b < 0x20 || b == '"' || b == '\\') {
				return false;
			}
		}
		return wide(s, n);
	}

	private static boolean wide(String s, int n) {
		for (var i = 0; i < n; i++) {
			if (s.charAt(i) >= 0x100) {
				return false;
			}
		}
		return true;
	}

}
