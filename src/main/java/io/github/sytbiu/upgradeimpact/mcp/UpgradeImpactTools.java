package io.github.sytbiu.upgradeimpact.mcp;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.sytbiu.upgradeimpact.bytecode.ClassIndex;
import io.github.sytbiu.upgradeimpact.bytecode.ClassModel;
import io.github.sytbiu.upgradeimpact.bytecode.MemberModel;
import io.github.sytbiu.upgradeimpact.bytecode.TypeNames;
import io.github.sytbiu.upgradeimpact.bytecode.Visibility;
import io.github.sytbiu.upgradeimpact.check.CompatibilityChecker;
import io.github.sytbiu.upgradeimpact.check.Report;
import io.github.sytbiu.upgradeimpact.maven.Coordinates;
import io.github.sytbiu.upgradeimpact.maven.MavenRepository;
import io.github.sytbiu.upgradeimpact.maven.MavenRepository.Version;
import io.github.sytbiu.upgradeimpact.scan.UsageScanner;
import io.github.sytbiu.upgradeimpact.scan.UsageScanner.ScanResult;

/** The work behind each MCP tool, kept free of protocol types so it is easy to test and to call from the CLI. */
public final class UpgradeImpactTools {

	static final int DEFAULT_MAX_USAGES = 5;

	private final MavenRepository repository;

	public UpgradeImpactTools(MavenRepository repository) {
		this.repository = repository;
	}

	/** Result of a tool: Markdown for reading plus the same data as a map. */
	public record ToolOutput(String markdown, Map<String, Object> data) {
	}

	public Report checkUpgrade(Path project, Coordinates coordinates, String fromVersion, String toVersion,
			int maxUsages) {
		Path projectPath = project.toAbsolutePath().normalize();
		if (!Files.exists(projectPath)) {
			throw new IllegalArgumentException("Project path does not exist: " + projectPath
					+ ". Point it at compiled classes (e.g. target/classes or build/classes/java/main) or a jar.");
		}
		String from = Coordinates.requireVersion(fromVersion);
		String to = Coordinates.requireVersion(toVersion);
		ScanResult scan = UsageScanner.scan(projectPath);
		ClassIndex oldLibrary = ClassIndex.readJar(repository.jar(coordinates, from));
		ClassIndex newLibrary = ClassIndex.readJar(repository.jar(coordinates, to));
		return CompatibilityChecker.check(coordinates.toString(), from, to, scan, oldLibrary, newLibrary,
				maxUsages <= 0 ? DEFAULT_MAX_USAGES : Math.min(maxUsages, 100));
	}

	public ToolOutput listVersions(Coordinates coordinates, boolean includePreReleases, int limit) {
		List<Version> all = repository.versions(coordinates);
		List<Version> shown = all.stream()
			.filter(v -> includePreReleases || !v.preRelease())
			.limit(limit <= 0 ? 30 : Math.min(limit, 500))
			.toList();
		StringBuilder md = new StringBuilder();
		md.append("## ").append(coordinates).append("\n\n");
		if (shown.isEmpty()) {
			md.append("No ").append(includePreReleases ? "" : "stable ").append("versions are listed.\n");
		}
		else {
			md.append("Newest ").append(includePreReleases ? "" : "stable ").append("version: ")
				.append(shown.get(0).version()).append("\n\n");
			for (Version version : shown) {
				md.append("- ").append(version.version());
				if (version.preRelease()) {
					md.append(" (pre-release)");
				}
				md.append('\n');
			}
		}
		md.append("\nSource: ").append(repository.baseUrl()).append(" (versions listed in maven-metadata.xml, newest first)\n");
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("artifact", coordinates.toString());
		data.put("totalListed", all.size());
		data.put("versions", shown.stream().map(v -> Map.of("version", v.version(), "preRelease", v.preRelease())).toList());
		return new ToolOutput(md.toString(), data);
	}

	public ToolOutput describeClass(Coordinates coordinates, String version, String className, String memberFilter) {
		String checkedVersion = Coordinates.requireVersion(version);
		ClassIndex library = ClassIndex.readJar(repository.jar(coordinates, checkedVersion));
		ClassModel model = findClass(library, className);
		if (model == null) {
			List<String> similar = similarClasses(library, className);
			throw new IllegalArgumentException("No class " + className + " in " + coordinates + ":" + checkedVersion
					+ (similar.isEmpty() ? "." : ". Did you mean: " + String.join(", ", similar) + "?"));
		}
		String filter = memberFilter == null ? "" : memberFilter.trim();
		StringBuilder md = new StringBuilder();
		md.append("## ").append(describeKind(model)).append(' ').append(TypeNames.javaName(model.name()))
			.append("\n\n");
		md.append("From ").append(coordinates).append(':').append(checkedVersion);
		if (model.deprecated()) {
			md.append(" — **deprecated**");
		}
		md.append("\n\n");
		if (model.superName() != null && !"java/lang/Object".equals(model.superName())) {
			md.append("- extends ").append(TypeNames.javaName(model.superName())).append('\n');
		}
		for (String itf : model.interfaces()) {
			md.append(model.isInterface() ? "- extends " : "- implements ").append(TypeNames.javaName(itf))
				.append('\n');
		}
		List<String> constructors = new ArrayList<>();
		List<String> methods = new ArrayList<>();
		List<String> fields = new ArrayList<>();
		for (MemberModel member : model.methods().values()) {
			if (!isApi(member) || "<clinit>".equals(member.name()) || !matches(member.name(), filter)) {
				continue;
			}
			String line = memberLine(member, TypeNames.methodSignatureWithReturn(model.name(), member.name(),
					member.descriptor()));
			("<init>".equals(member.name()) ? constructors : methods).add(line);
		}
		for (MemberModel member : model.fields().values()) {
			if (isApi(member) && matches(member.name(), filter)) {
				fields.add(memberLine(member, TypeNames.fieldSignature(model.name(), member.name(),
						member.descriptor())));
			}
		}
		appendSection(md, "Constructors", constructors);
		appendSection(md, "Methods", methods);
		appendSection(md, "Fields", fields);
		if (constructors.isEmpty() && methods.isEmpty() && fields.isEmpty()) {
			md.append("\nNo public or protected members").append(filter.isEmpty() ? "" : " match '" + filter + "'")
				.append(".\n");
		}
		md.append("\nInherited members are not listed; describe the supertypes to see them.\n");
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("class", TypeNames.javaName(model.name()));
		data.put("kind", describeKind(model));
		data.put("deprecated", model.deprecated());
		data.put("constructors", constructors);
		data.put("methods", methods);
		data.put("fields", fields);
		return new ToolOutput(md.toString(), data);
	}

	private static ClassModel findClass(ClassIndex library, String className) {
		String internal = TypeNames.internalName(className);
		ClassModel model = library.find(internal);
		if (model != null) {
			return model;
		}
		// Allow Outer.Inner as well as Outer$Inner.
		String candidate = internal;
		while (model == null && candidate.contains("/")) {
			int slash = candidate.lastIndexOf('/');
			candidate = candidate.substring(0, slash) + "$" + candidate.substring(slash + 1);
			model = library.find(candidate);
		}
		return model;
	}

	private static List<String> similarClasses(ClassIndex library, String className) {
		String simple = className.substring(className.lastIndexOf('.') + 1);
		return library.names()
			.stream()
			.filter(n -> n.endsWith("/" + simple) || n.endsWith("$" + simple))
			.filter(n -> library.find(n).visibility() == Visibility.PUBLIC)
			.sorted()
			.limit(5)
			.map(TypeNames::javaName)
			.toList();
	}

	private static boolean isApi(MemberModel member) {
		Visibility visibility = member.visibility();
		return (visibility == Visibility.PUBLIC || visibility == Visibility.PROTECTED) && !member.isSynthetic();
	}

	private static boolean matches(String name, String filter) {
		return filter.isEmpty() || name.toLowerCase(java.util.Locale.ROOT).contains(filter.toLowerCase(java.util.Locale.ROOT));
	}

	private static String memberLine(MemberModel member, String signature) {
		StringBuilder line = new StringBuilder();
		if (member.visibility() == Visibility.PROTECTED) {
			line.append("protected ");
		}
		if (member.isStatic()) {
			line.append("static ");
		}
		if (member.isAbstract()) {
			line.append("abstract ");
		}
		if (member.isFinal() && !member.isStatic()) {
			line.append("final ");
		}
		line.append(signature);
		if (member.deprecated()) {
			line.append(" [deprecated]");
		}
		return line.toString();
	}

	private static String describeKind(ClassModel model) {
		if ((model.access() & org.objectweb.asm.Opcodes.ACC_ANNOTATION) != 0) {
			return "annotation";
		}
		if ((model.access() & org.objectweb.asm.Opcodes.ACC_ENUM) != 0) {
			return "enum";
		}
		if ((model.access() & org.objectweb.asm.Opcodes.ACC_RECORD) != 0) {
			return "record";
		}
		if (model.isInterface()) {
			return "interface";
		}
		return model.isAbstract() ? "abstract class" : model.isFinal() ? "final class" : "class";
	}

	private static void appendSection(StringBuilder md, String title, List<String> lines) {
		if (lines.isEmpty()) {
			return;
		}
		md.append("\n### ").append(title).append("\n\n");
		for (String line : lines) {
			md.append("- ").append(line).append('\n');
		}
	}

}
