package io.github.sytbiu.upgradeimpact.testutil;

import java.io.IOException;
import java.io.OutputStream;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/** Compiles small Java sources for tests and packs them into jars. */
public final class TestJava {

	private TestJava() {
	}

	/**
	 * Compiles {@code sources} (file path such as {@code lib/Api.java} to source text) into a new
	 * directory under {@code workDir}.
	 */
	public static Path compile(Path workDir, String name, Map<String, String> sources, Path... classpath) {
		try {
			Path srcDir = workDir.resolve(name + "-src");
			Path outDir = workDir.resolve(name + "-classes");
			Files.createDirectories(outDir);
			List<Path> files = new ArrayList<>();
			for (Map.Entry<String, String> entry : sources.entrySet()) {
				Path file = srcDir.resolve(entry.getKey());
				Files.createDirectories(file.getParent());
				Files.writeString(file, entry.getValue());
				files.add(file);
			}
			JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
			StringWriter output = new StringWriter();
			try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(null, null, null)) {
				Iterable<? extends JavaFileObject> units = fileManager.getJavaFileObjectsFromPaths(files);
				List<String> options = new ArrayList<>(List.of("-d", outDir.toString(), "-g", "--release", "17",
						"-proc:none"));
				if (classpath.length > 0) {
					options.add("-classpath");
					options.add(Stream.of(classpath).map(Path::toString).collect(Collectors.joining(
							System.getProperty("path.separator"))));
				}
				boolean ok = compiler.getTask(output, fileManager, null, options, null, units).call();
				if (!ok) {
					throw new IllegalStateException("Compilation of " + name + " failed:\n" + output);
				}
			}
			return outDir;
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/** Packs a classes directory into a jar. */
	public static Path jar(Path classesDir, Path jarFile) {
		try (OutputStream out = Files.newOutputStream(jarFile); JarOutputStream jar = new JarOutputStream(out);
				Stream<Path> files = Files.walk(classesDir)) {
			for (Path file : (Iterable<Path>) files.sorted()::iterator) {
				if (Files.isRegularFile(file)) {
					jar.putNextEntry(new JarEntry(classesDir.relativize(file).toString().replace('\\', '/')));
					jar.write(Files.readAllBytes(file));
					jar.closeEntry();
				}
			}
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		return jarFile;
	}

}
