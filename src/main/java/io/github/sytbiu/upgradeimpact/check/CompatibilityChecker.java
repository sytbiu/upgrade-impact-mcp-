package io.github.sytbiu.upgradeimpact.check;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import io.github.sytbiu.upgradeimpact.bytecode.ClassIndex;
import io.github.sytbiu.upgradeimpact.bytecode.ClassLookup;
import io.github.sytbiu.upgradeimpact.bytecode.ClassModel;
import io.github.sytbiu.upgradeimpact.bytecode.JdkClassLookup;
import io.github.sytbiu.upgradeimpact.bytecode.MemberModel;
import io.github.sytbiu.upgradeimpact.bytecode.TypeNames;
import io.github.sytbiu.upgradeimpact.bytecode.Visibility;
import io.github.sytbiu.upgradeimpact.check.Issue.Severity;
import io.github.sytbiu.upgradeimpact.check.Resolver.Outcome;
import io.github.sytbiu.upgradeimpact.check.Resolver.Resolution;
import io.github.sytbiu.upgradeimpact.scan.Reference;
import io.github.sytbiu.upgradeimpact.scan.Reference.Kind;
import io.github.sytbiu.upgradeimpact.scan.Reference.Location;
import io.github.sytbiu.upgradeimpact.scan.UsageScanner.ScanResult;

/**
 * Checks the references a project makes into one library against two versions of that library.
 *
 * <p>
 * Only what the project actually uses is checked, and every check follows the JVM's own linking
 * rules: a method that moved to a superclass or into an interface as a default method still
 * resolves, so it is not reported.
 */
public final class CompatibilityChecker {

	private final String artifact;

	private final String fromVersion;

	private final String toVersion;

	private final ClassIndex oldLibrary;

	private final ClassIndex newLibrary;

	private final int maxUsagesPerIssue;

	private final Set<String> libraryClasses = new HashSet<>();

	private final ClassIndex project;

	private final List<Reference> references;

	private final Resolver oldWorld;

	private final Resolver newWorld;

	private final Map<String, IssueBuilder> issues = new LinkedHashMap<>();

	private int dependencyReferences;

	private int unverifiedReferences;

	private CompatibilityChecker(String artifact, String fromVersion, String toVersion, ScanResult scan,
			ClassIndex oldLibrary, ClassIndex newLibrary, int maxUsagesPerIssue) {
		this.artifact = artifact;
		this.fromVersion = fromVersion;
		this.toVersion = toVersion;
		this.oldLibrary = oldLibrary;
		this.newLibrary = newLibrary;
		this.maxUsagesPerIssue = Math.max(1, maxUsagesPerIssue);
		libraryClasses.addAll(oldLibrary.names());
		libraryClasses.addAll(newLibrary.names());
		// If the project bundles copies of library classes (a fat jar), the copies are ignored:
		// the library's own versions are the ones being compared.
		this.project = ClassIndex.of(scan.projectClasses()
			.classes()
			.stream()
			.filter(c -> !libraryClasses.contains(c.name()))
			.toList());
		this.references = scan.references()
			.stream()
			.filter(r -> project.contains(r.location().className()))
			.toList();
		this.oldWorld = new Resolver(ClassLookup.chain(oldLibrary, project, JdkClassLookup.instance()));
		this.newWorld = new Resolver(ClassLookup.chain(newLibrary, project, JdkClassLookup.instance()));
	}

	/**
	 * @param artifact {@code group:artifact}, for the report
	 * @param scan the project's classes and references
	 * @param oldLibrary the version the project uses now
	 * @param newLibrary the version being considered
	 * @param maxUsagesPerIssue how many places to list per issue
	 */
	public static Report check(String artifact, String fromVersion, String toVersion, ScanResult scan,
			ClassIndex oldLibrary, ClassIndex newLibrary, int maxUsagesPerIssue) {
		return new CompatibilityChecker(artifact, fromVersion, toVersion, scan, oldLibrary, newLibrary,
				maxUsagesPerIssue)
			.run();
	}

	private Report run() {
		for (Reference reference : references) {
			switch (reference.kind()) {
				case TYPE, EXTENDS, IMPLEMENTS -> checkTypeReference(reference);
				case METHOD -> checkMethodReference(reference);
				case FIELD -> checkFieldReference(reference);
				case OVERRIDE -> {
					// Overrides are found from the project's class models below.
				}
			}
		}
		for (ClassModel userClass : project.classes()) {
			checkOverrides(userClass);
			checkNewAbstractMethods(userClass);
		}
		List<Issue> result = issues.values()
			.stream()
			.map(IssueBuilder::build)
			.sorted(Comparator.comparing(Issue::severity)
				.thenComparing(Issue::category)
				.thenComparing(Issue::symbol))
			.toList();
		return new Report(artifact, fromVersion, toVersion, project.size(), dependencyReferences,
				unverifiedReferences, result);
	}

	// ---------------------------------------------------------------- types

	private boolean isLibraryClass(String internalName) {
		return libraryClasses.contains(internalName);
	}

	/** Checks a use of a type. Returns false when the type is gone, so member checks can stop. */
	private boolean checkTypeReference(Reference reference) {
		String owner = reference.owner();
		if (!isLibraryClass(owner)) {
			return true;
		}
		if (reference.kind() != Kind.METHOD && reference.kind() != Kind.FIELD) {
			dependencyReferences++;
		}
		ClassModel oldClass = oldLibrary.find(owner);
		ClassModel newClass = newLibrary.find(owner);
		Location location = reference.location();
		String symbol = TypeNames.javaName(owner);
		if (newClass == null) {
			if (oldClass != null) {
				add(Severity.BREAKING, "CLASS_REMOVED", symbol, "This class is gone in " + toVersion + ".",
						movedClassHint(owner), location);
			}
			return false;
		}
		if (oldClass == null) {
			return true;
		}
		String userPackage = ClassModel.packageOf(location.className());
		boolean samePackage = userPackage.equals(newClass.packageName());
		Visibility oldVisibility = oldClass.visibility();
		Visibility newVisibility = newClass.visibility();
		if (!samePackage && newVisibility.narrowerThan(oldVisibility)
				&& (oldVisibility == Visibility.PUBLIC || oldVisibility == Visibility.PROTECTED)) {
			if (newVisibility == Visibility.PROTECTED) {
				add(Severity.WARNING, "CLASS_VISIBILITY_REDUCED", symbol,
						"This nested class is now protected in " + toVersion
								+ ", so only subclasses of its outer class can use it.",
						null, location);
			}
			else {
				add(Severity.BREAKING, "CLASS_VISIBILITY_REDUCED", symbol,
						"This class is now " + newVisibility.javaKeyword() + " in " + toVersion
								+ ", so code outside its package can no longer use it.",
						null, location);
			}
		}
		if (reference.kind() == Kind.EXTENDS) {
			if (newClass.isInterface() && !oldClass.isInterface()) {
				add(Severity.BREAKING, "CLASS_BECAME_INTERFACE", symbol,
						"This class is an interface in " + toVersion + ", so your class can no longer extend it.",
						null, location);
			}
			else if (newClass.isFinal() && !oldClass.isFinal()) {
				add(Severity.BREAKING, "CLASS_MADE_FINAL", symbol,
						"This class is final in " + toVersion + ", so your class can no longer extend it.", null,
						location);
			}
		}
		if (reference.kind() == Kind.IMPLEMENTS && !newClass.isInterface() && oldClass.isInterface()) {
			add(Severity.BREAKING, "INTERFACE_BECAME_CLASS", symbol,
					"This interface is a class in " + toVersion + ", so your class can no longer implement it.",
					null, location);
		}
		if (newClass.deprecated() && !oldClass.deprecated()) {
			add(Severity.INFO, "CLASS_DEPRECATED", symbol, "This class is deprecated in " + toVersion + ".", null,
					location);
		}
		return true;
	}

	private static String simpleName(String internalName) {
		return internalName.substring(Math.max(internalName.lastIndexOf('/'), internalName.lastIndexOf('$')) + 1);
	}

	private String movedClassHint(String removed) {
		String simple = simpleName(removed);
		List<String> candidates = newLibrary.names()
			.stream()
			.filter(n -> !n.equals(removed) && simpleName(n).equals(simple))
			.filter(n -> newLibrary.find(n).visibility() == Visibility.PUBLIC)
			.sorted()
			.limit(3)
			.map(TypeNames::javaName)
			.toList();
		if (candidates.isEmpty()) {
			return null;
		}
		return "A class with the same name exists in " + toVersion + ": " + String.join(", ", candidates) + ".";
	}

	// ---------------------------------------------------------------- methods

	private void checkMethodReference(Reference reference) {
		String owner = reference.owner();
		Resolution oldResolution = oldWorld.resolveMethod(owner, reference.name(), reference.descriptor());
		Resolution newResolution = newWorld.resolveMethod(owner, reference.name(), reference.descriptor());
		if (!isRelevant(owner, oldResolution, newResolution)) {
			return;
		}
		dependencyReferences++;
		if (isLibraryClass(owner) && !checkTypeReference(reference)) {
			return;
		}
		Location location = reference.location();
		boolean constructor = "<init>".equals(reference.name());
		String symbol = TypeNames.methodSignatureWithReturn(owner, reference.name(), reference.descriptor());
		switch (newResolution.outcome()) {
			case UNKNOWN -> unverifiedReferences++;
			case NOT_FOUND -> {
				if (oldResolution.isFound()) {
					add(Severity.BREAKING, constructor ? "CONSTRUCTOR_REMOVED" : "METHOD_REMOVED", symbol,
							(constructor ? "This constructor" : "This method")
									+ " is gone in " + toVersion + ", or its parameter or return types changed.",
							sameNameMethodsHint(owner, reference.name(), reference.staticAccess()), location);
				}
				else if (oldResolution.outcome() == Outcome.NOT_FOUND && isLibraryClass(owner)) {
					add(Severity.WARNING, "NOT_IN_EITHER_VERSION", symbol,
							"Not found in " + fromVersion + " or " + toVersion
									+ ". Your code may have been compiled against a different version.",
							sameNameMethodsHint(owner, reference.name(), reference.staticAccess()), location);
				}
				else {
					unverifiedReferences++;
				}
			}
			case FOUND -> checkFoundMethod(reference, oldResolution, newResolution, symbol);
		}
	}

	private boolean isRelevant(String owner, Resolution oldResolution, Resolution newResolution) {
		if (isLibraryClass(owner)) {
			return true;
		}
		if (!project.contains(owner)) {
			return false;
		}
		// Called through one of the project's own classes, e.g. a method inherited from a
		// library superclass.
		return (oldResolution.isFound() && isLibraryClass(oldResolution.declaringClass().name()))
				|| (newResolution.isFound() && isLibraryClass(newResolution.declaringClass().name()));
	}

	private void checkFoundMethod(Reference reference, Resolution oldResolution, Resolution newResolution,
			String symbol) {
		Location location = reference.location();
		MemberModel newMember = newResolution.member();
		MemberModel oldMember = oldResolution.isFound() ? oldResolution.member() : null;
		if (!isLibraryClass(newResolution.declaringClass().name()) && oldMember != null
				&& !isLibraryClass(oldResolution.declaringClass().name())) {
			return;
		}
		if (reference.staticAccess() != newMember.isStatic()
				&& (oldMember == null || oldMember.isStatic() == reference.staticAccess())) {
			add(Severity.BREAKING, "METHOD_STATIC_CHANGED", symbol,
					newMember.isStatic() ? "This method is static in " + toVersion + "; it used to be an instance method."
							: "This method is an instance method in " + toVersion + "; it used to be static.",
					null, location);
		}
		ClassModel newOwner = newWorld.find(reference.owner());
		ClassModel oldOwner = oldWorld.find(reference.owner());
		if (newOwner != null && isLibraryClass(reference.owner()) && !reference.staticAccess()
				&& reference.interfaceOwner() != newOwner.isInterface()
				&& (oldOwner == null || oldOwner.isInterface() == reference.interfaceOwner())) {
			add(Severity.BREAKING, "TYPE_KIND_CHANGED", TypeNames.javaName(reference.owner()),
					newOwner.isInterface() ? "This class is an interface in " + toVersion + "."
							: "This interface is a class in " + toVersion + ".",
					"Code that calls its methods must be recompiled.", location);
		}
		checkMemberAccess(reference, oldResolution, newResolution, symbol,
				"<init>".equals(reference.name()) ? "constructor" : "method");
		if ("<init>".equals(reference.name()) && newOwner != null && isLibraryClass(reference.owner())
				&& (newOwner.isAbstract() || newOwner.isInterface()) && oldOwner != null
				&& !(oldOwner.isAbstract() || oldOwner.isInterface()) && !isSuperConstructorCall(reference)) {
			add(Severity.BREAKING, "CLASS_MADE_ABSTRACT", TypeNames.javaName(reference.owner()),
					"This class is abstract in " + toVersion + ", so it can no longer be created with new.", null,
					location);
		}
		if (newMember.deprecated() && (oldMember == null || !oldMember.deprecated())
				&& isLibraryClass(newResolution.declaringClass().name())) {
			add(Severity.INFO, "METHOD_DEPRECATED", symbol, "This method is deprecated in " + toVersion + ".", null,
					location);
		}
	}

	private boolean isSuperConstructorCall(Reference reference) {
		Location location = reference.location();
		if (!"<init>".equals(location.member())) {
			return false;
		}
		ClassModel caller = project.find(location.className());
		return caller != null && reference.owner().equals(caller.superName());
	}

	private String sameNameMethodsHint(String owner, String name, boolean staticCall) {
		List<String[]> candidates = newWorld.sameNameMethods(owner, name)
			.stream()
			.filter(c -> isLibraryClass(c[0]))
			.toList();
		if (candidates.isEmpty()) {
			if (newWorld.find(owner) == null) {
				return null;
			}
			if ("<init>".equals(name)) {
				return "No constructor with these parameters is left.";
			}
			String elsewhere = staticCall ? staticMethodsElsewhere(owner, name) : "";
			return "No method with this name is left on this type." + elsewhere;
		}
		String list = candidates.stream()
			.limit(5)
			.map(c -> TypeNames.methodSignatureWithReturn(c[0], name, c[1]))
			.collect(Collectors.joining("; "));
		return "Still there with the same name: " + list + (candidates.size() > 5 ? "; …" : "") + ".";
	}

	/** Static utility methods often move to a sibling class (Guava's Objects to MoreObjects). */
	private String staticMethodsElsewhere(String owner, String name) {
		List<String> found = new ArrayList<>();
		for (ClassModel model : newLibrary.classes()) {
			if (model.name().equals(owner) || model.visibility() != Visibility.PUBLIC) {
				continue;
			}
			for (MemberModel member : model.methods().values()) {
				if (member.name().equals(name) && member.isStatic() && !member.isSynthetic()
						&& member.visibility() == Visibility.PUBLIC) {
					found.add(TypeNames.methodSignatureWithReturn(model.name(), name, member.descriptor()));
				}
			}
		}
		if (found.isEmpty()) {
			return "";
		}
		found.sort(null);
		return " A public static method with this name exists on another class in " + toVersion + ": "
				+ String.join("; ", found.subList(0, Math.min(3, found.size()))) + (found.size() > 3 ? "; …" : "")
				+ ".";
	}

	// ---------------------------------------------------------------- fields

	private void checkFieldReference(Reference reference) {
		String owner = reference.owner();
		Resolution oldResolution = oldWorld.resolveField(owner, reference.name(), reference.descriptor());
		Resolution newResolution = newWorld.resolveField(owner, reference.name(), reference.descriptor());
		if (!isRelevant(owner, oldResolution, newResolution)) {
			return;
		}
		dependencyReferences++;
		if (isLibraryClass(owner) && !checkTypeReference(reference)) {
			return;
		}
		Location location = reference.location();
		String symbol = TypeNames.fieldSignature(owner, reference.name(), reference.descriptor());
		switch (newResolution.outcome()) {
			case UNKNOWN -> unverifiedReferences++;
			case NOT_FOUND -> {
				if (oldResolution.isFound()) {
					add(Severity.BREAKING, "FIELD_REMOVED", symbol,
							"This field is gone in " + toVersion + ", or its type changed.",
							sameNameFieldHint(owner, reference.name()), location);
				}
				else if (oldResolution.outcome() == Outcome.NOT_FOUND && isLibraryClass(owner)) {
					add(Severity.WARNING, "NOT_IN_EITHER_VERSION", symbol,
							"Not found in " + fromVersion + " or " + toVersion
									+ ". Your code may have been compiled against a different version.",
							null, location);
				}
				else {
					unverifiedReferences++;
				}
			}
			case FOUND -> {
				MemberModel newMember = newResolution.member();
				MemberModel oldMember = oldResolution.isFound() ? oldResolution.member() : null;
				if (!isLibraryClass(newResolution.declaringClass().name())) {
					return;
				}
				if (reference.staticAccess() != newMember.isStatic()
						&& (oldMember == null || oldMember.isStatic() == reference.staticAccess())) {
					add(Severity.BREAKING, "FIELD_STATIC_CHANGED", symbol,
							newMember.isStatic() ? "This field is static in " + toVersion + "."
									: "This field is no longer static in " + toVersion + ".",
							null, location);
				}
				if (reference.write() && newMember.isFinal() && (oldMember == null || !oldMember.isFinal())) {
					add(Severity.BREAKING, "FIELD_MADE_FINAL", symbol,
							"This field is final in " + toVersion + ", so your code can no longer assign it.", null,
							location);
				}
				checkMemberAccess(reference, oldResolution, newResolution, symbol, "field");
				if (newMember.deprecated() && (oldMember == null || !oldMember.deprecated())) {
					add(Severity.INFO, "FIELD_DEPRECATED", symbol, "This field is deprecated in " + toVersion + ".",
							null, location);
				}
			}
		}
	}

	private String sameNameFieldHint(String owner, String name) {
		ClassModel ownerClass = newWorld.find(owner);
		if (ownerClass == null) {
			return null;
		}
		List<String> types = ownerClass.fields()
			.values()
			.stream()
			.filter(f -> f.name().equals(name))
			.map(f -> TypeNames.typeName(f.descriptor()))
			.toList();
		return types.isEmpty() ? null : "A field with this name now has type " + String.join(", ", types) + ".";
	}

	// ---------------------------------------------------------------- access

	private void checkMemberAccess(Reference reference, Resolution oldResolution, Resolution newResolution,
			String symbol, String what) {
		String user = reference.location().className();
		boolean newAccessible = accessible(newWorld, newResolution.declaringClass(), newResolution.member(), user);
		if (newAccessible) {
			return;
		}
		boolean oldAccessible = !oldResolution.isFound()
				|| accessible(oldWorld, oldResolution.declaringClass(), oldResolution.member(), user);
		if (!oldAccessible) {
			return;
		}
		String keyword = newResolution.member().visibility().javaKeyword();
		add(Severity.BREAKING, what.equals("field") ? "FIELD_VISIBILITY_REDUCED" : "METHOD_VISIBILITY_REDUCED",
				symbol, "This " + what + " is " + keyword + " in " + toVersion + ", so your code can no longer use it.",
				null, reference.location());
	}

	private static boolean accessible(Resolver world, ClassModel declaringClass, MemberModel member,
			String userClass) {
		return switch (member.visibility()) {
			case PUBLIC -> true;
			case PRIVATE -> declaringClass.name().equals(userClass);
			case PACKAGE_PRIVATE -> declaringClass.packageName().equals(ClassModel.packageOf(userClass));
			case PROTECTED -> declaringClass.packageName().equals(ClassModel.packageOf(userClass))
					|| world.isSubtypeOf(userClass, declaringClass.name());
		};
	}

	// ---------------------------------------------------------------- subclassing

	private void checkOverrides(ClassModel userClass) {
		Set<String> oldMissing = new HashSet<>();
		Set<String> newMissing = new HashSet<>();
		List<ClassModel> oldSupers = oldWorld.supertypes(userClass, oldMissing);
		List<ClassModel> newSupers = newWorld.supertypes(userClass, newMissing);
		if (oldSupers.stream().noneMatch(c -> isLibraryClass(c.name()))
				&& newSupers.stream().noneMatch(c -> isLibraryClass(c.name()))) {
			return;
		}
		for (MemberModel method : userClass.methods().values()) {
			if (method.isStatic() || method.isPrivate() || method.isSynthetic() || method.name().startsWith("<")) {
				continue;
			}
			Overridden oldTarget = findOverridden(oldSupers, method, userClass);
			Overridden newTarget = findOverridden(newSupers, method, userClass);
			Location location = new Location(userClass.name(), method.name(), -1);
			if (newTarget != null && isLibraryClass(newTarget.owner().name()) && newTarget.member().isFinal()
					&& (oldTarget == null || !oldTarget.member().isFinal())) {
				add(Severity.BREAKING, "METHOD_MADE_FINAL",
						TypeNames.methodSignatureWithReturn(newTarget.owner().name(), method.name(),
								method.descriptor()),
						"This method is final in " + toVersion + ", so your class can no longer override it.", null,
						location);
			}
			if (oldTarget != null && isLibraryClass(oldTarget.owner().name()) && newTarget == null
					&& newMissing.isEmpty()) {
				add(Severity.WARNING, "OVERRIDE_LOST",
						TypeNames.methodSignatureWithReturn(oldTarget.owner().name(), method.name(),
								method.descriptor()),
						"Your class overrides this method, but it is gone in " + toVersion
								+ ". Your method still compiles without @Override, but the library will no longer call it.",
						sameNameMethodsHint(oldTarget.owner().name(), method.name(), false), location);
			}
		}
	}

	private record Overridden(ClassModel owner, MemberModel member) {
	}

	private static Overridden findOverridden(List<ClassModel> supertypes, MemberModel method, ClassModel userClass) {
		for (ClassModel superType : supertypes) {
			MemberModel candidate = superType.method(method.name(), method.descriptor());
			if (candidate == null || candidate.isStatic() || candidate.isPrivate()) {
				continue;
			}
			if (candidate.visibility() == Visibility.PACKAGE_PRIVATE
					&& !superType.packageName().equals(userClass.packageName())) {
				continue;
			}
			return new Overridden(superType, candidate);
		}
		return null;
	}

	private void checkNewAbstractMethods(ClassModel userClass) {
		if (userClass.isAbstract() || userClass.isInterface()) {
			return;
		}
		Set<String> oldMissing = new HashSet<>();
		Set<String> newMissing = new HashSet<>();
		Map<String, Overridden> oldOpen = unimplemented(oldWorld, userClass, oldMissing);
		Map<String, Overridden> newOpen = unimplemented(newWorld, userClass, newMissing);
		if (!oldMissing.isEmpty() || !newMissing.isEmpty()) {
			if (newOpen.values().stream().anyMatch(o -> isLibraryClass(o.owner().name()))) {
				unverifiedReferences++;
			}
			return;
		}
		for (Map.Entry<String, Overridden> entry : newOpen.entrySet()) {
			Overridden declaration = entry.getValue();
			if (oldOpen.containsKey(entry.getKey()) || !isLibraryClass(declaration.owner().name())) {
				continue;
			}
			add(Severity.BREAKING, "ABSTRACT_METHOD_ADDED",
					TypeNames.methodSignatureWithReturn(declaration.owner().name(), declaration.member().name(),
							declaration.member().descriptor()),
					"This abstract method is new in " + toVersion
							+ ". Your class must implement it; calls to it would fail with AbstractMethodError.",
					null, new Location(userClass.name(), null, -1));
		}
	}

	/** Abstract methods a concrete class would leave without an implementation, keyed by name+descriptor. */
	private static Map<String, Overridden> unimplemented(Resolver world, ClassModel userClass, Set<String> missing) {
		List<ClassModel> supertypes = world.supertypes(userClass, missing);
		Map<String, Overridden> abstractMethods = new LinkedHashMap<>();
		for (ClassModel superType : supertypes) {
			for (MemberModel member : superType.methods().values()) {
				if (member.isAbstract() && !member.isStatic()) {
					abstractMethods.putIfAbsent(member.key(), new Overridden(superType, member));
				}
			}
		}
		Map<String, Overridden> result = new HashMap<>();
		for (Map.Entry<String, Overridden> entry : abstractMethods.entrySet()) {
			if (!isImplemented(world, userClass, supertypes, entry.getKey())) {
				result.put(entry.getKey(), entry.getValue());
			}
		}
		return result;
	}

	private static boolean isImplemented(Resolver world, ClassModel userClass, List<ClassModel> supertypes,
			String key) {
		// The class chain wins over interfaces: the first declaration found decides.
		ClassModel current = userClass;
		while (current != null) {
			MemberModel member = current.methods().get(key);
			if (member != null && !member.isStatic() && !member.isPrivate()) {
				return !member.isAbstract();
			}
			current = current.superName() == null ? null : world.find(current.superName());
		}
		for (ClassModel superType : supertypes) {
			if (!superType.isInterface()) {
				continue;
			}
			MemberModel member = superType.methods().get(key);
			if (member != null && !member.isAbstract() && !member.isStatic() && !member.isPrivate()) {
				return true;
			}
		}
		return false;
	}

	// ---------------------------------------------------------------- grouping

	private void add(Severity severity, String category, String symbol, String message, String hint,
			Location location) {
		String key = category + '|' + symbol;
		issues.computeIfAbsent(key, k -> new IssueBuilder(severity, category, symbol, message, hint))
			.addUsage(location);
	}

	private final class IssueBuilder {

		private final Severity severity;

		private final String category;

		private final String symbol;

		private final String message;

		private final String hint;

		private final Set<Location> usages = new LinkedHashSet<>();

		IssueBuilder(Severity severity, String category, String symbol, String message, String hint) {
			this.severity = severity;
			this.category = category;
			this.symbol = symbol;
			this.message = message;
			this.hint = hint;
		}

		void addUsage(Location location) {
			usages.add(location);
		}

		Issue build() {
			List<Location> sorted = new ArrayList<>(usages);
			// Prefer places with a line number, then the order they were found in.
			sorted.sort(Comparator.comparing((Location l) -> l.line() <= 0));
			List<Location> shown = sorted.subList(0, Math.min(maxUsagesPerIssue, sorted.size()));
			return new Issue(severity, category, symbol, message, hint, shown, usages.size());
		}

	}

}
