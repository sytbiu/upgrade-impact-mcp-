package io.github.sytbiu.upgradeimpact.bytecode;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * All classes of one jar file or classes directory, keyed by internal name.
 *
 * <p>
 * Multi-release entries under {@code META-INF/versions/} and {@code module-info} /
 * {@code package-info} files are ignored: the base classes are what code compiled against the
 * jar links to.
 */
public final class ClassIndex implements ClassLookup {

	private final Map<String, ClassModel> classes;

	private ClassIndex(Map<String, ClassModel> classes) {
		this.classes = Collections.unmodifiableMap(classes);
	}

	public static ClassIndex of(Collection<ClassModel> models) {
		Map<String, ClassModel> map = new LinkedHashMap<>();
		for (ClassModel model : models) {
			map.put(model.name(), model);
		}
		return new ClassIndex(map);
	}

	/** Reads a jar file or a directory of class files. */
	public static ClassIndex read(Path path) {
		if (Files.isDirectory(path)) {
			return readDirectory(path);
		}
		if (Files.isRegularFile(path)) {
			return readJar(path);
		}
		throw new IllegalArgumentException("Not a jar file or directory: " + path);
	}

	public static ClassIndex readJar(Path jar) {
		Map<String, ClassModel> map = new LinkedHashMap<>();
		try (ZipFile zip = new ZipFile(jar.toFile())) {
			Enumeration<? extends ZipEntry> entries = zip.entries();
			while (entries.hasMoreElements()) {
				ZipEntry entry = entries.nextElement();
				if (!entry.isDirectory() && isIndexedClassFile(entry.getName())) {
					try (InputStream in = zip.getInputStream(entry)) {
						ClassModel model = ClassModelReader.read(in.readAllBytes());
						map.put(model.name(), model);
					}
				}
			}
		}
		catch (IOException e) {
			throw new UncheckedIOException("Cannot read jar " + jar + ": " + e.getMessage(), e);
		}
		return new ClassIndex(map);
	}

	private static ClassIndex readDirectory(Path dir) {
		Map<String, ClassModel> map = new LinkedHashMap<>();
		try (Stream<Path> files = Files.walk(dir)) {
			for (Path file : (Iterable<Path>) files::iterator) {
				String relative = dir.relativize(file).toString().replace('\\', '/');
				if (Files.isRegularFile(file) && isIndexedClassFile(relative)) {
					ClassModel model = ClassModelReader.read(Files.readAllBytes(file));
					map.put(model.name(), model);
				}
			}
		}
		catch (IOException e) {
			throw new UncheckedIOException("Cannot read classes in " + dir + ": " + e.getMessage(), e);
		}
		return new ClassIndex(map);
	}

	static boolean isIndexedClassFile(String entryName) {
		if (!entryName.endsWith(".class") || entryName.startsWith("META-INF/")) {
			return false;
		}
		String simple = entryName.substring(entryName.lastIndexOf('/') + 1);
		return !simple.equals("module-info.class") && !simple.equals("package-info.class");
	}

	@Override
	public ClassModel find(String internalName) {
		return classes.get(internalName);
	}

	public boolean contains(String internalName) {
		return classes.containsKey(internalName);
	}

	public Set<String> names() {
		return classes.keySet();
	}

	public Collection<ClassModel> classes() {
		return classes.values();
	}

	public int size() {
		return classes.size();
	}

}
