package io.github.sytbiu.upgradeimpact.bytecode;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Looks up platform classes ({@code java.*}, {@code javax.*}, ...) from the running JDK, so that
 * members a dependency inherits from the JDK (e.g. {@code toString()} from {@code Object}) are
 * found.
 *
 * <p>
 * Only classes loaded by the platform or bootstrap class loader are answered: this server's own
 * libraries must never be mistaken for the user's.
 */
public final class JdkClassLookup implements ClassLookup {

	private static final JdkClassLookup INSTANCE = new JdkClassLookup();

	private final Map<String, Optional<ClassModel>> cache = new ConcurrentHashMap<>();

	private JdkClassLookup() {
	}

	public static JdkClassLookup instance() {
		return INSTANCE;
	}

	@Override
	public ClassModel find(String internalName) {
		return cache.computeIfAbsent(internalName, JdkClassLookup::load).orElse(null);
	}

	private static Optional<ClassModel> load(String internalName) {
		ClassLoader platform = ClassLoader.getPlatformClassLoader();
		try (InputStream in = platform.getResourceAsStream(internalName + ".class")) {
			if (in == null) {
				return Optional.empty();
			}
			return Optional.of(ClassModelReader.read(in.readAllBytes()));
		}
		catch (IOException | RuntimeException e) {
			return Optional.empty();
		}
	}

}
