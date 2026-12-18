package io.github.sytbiu.upgradeimpact.check;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.github.sytbiu.upgradeimpact.bytecode.ClassLookup;
import io.github.sytbiu.upgradeimpact.bytecode.ClassModel;
import io.github.sytbiu.upgradeimpact.bytecode.MemberModel;

/**
 * Member resolution as the JVM does it at link time (JVMS 5.4.3.2 to 5.4.3.4), over a possibly
 * incomplete class world. When resolution would need a class nobody knows (from another
 * library), the result is {@link Outcome#UNKNOWN} rather than a guess.
 */
final class Resolver {

	private static final String OBJECT = "java/lang/Object";

	private final ClassLookup lookup;

	Resolver(ClassLookup lookup) {
		this.lookup = lookup;
	}

	enum Outcome {

		FOUND, NOT_FOUND, UNKNOWN

	}

	record Resolution(Outcome outcome, ClassModel declaringClass, MemberModel member, String missingClass) {

		static Resolution found(ClassModel declaringClass, MemberModel member) {
			return new Resolution(Outcome.FOUND, declaringClass, member, null);
		}

		static Resolution notFound() {
			return new Resolution(Outcome.NOT_FOUND, null, null, null);
		}

		static Resolution unknown(String missingClass) {
			return new Resolution(Outcome.UNKNOWN, null, null, missingClass);
		}

		boolean isFound() {
			return outcome == Outcome.FOUND;
		}

	}

	ClassModel find(String internalName) {
		return lookup.find(internalName);
	}

	/** Method resolution for a reference naming {@code owner}. Constructors resolve in the owner only. */
	Resolution resolveMethod(String owner, String name, String descriptor) {
		ClassModel ownerClass = lookup.find(owner);
		if (ownerClass == null) {
			return Resolution.unknown(owner);
		}
		if ("<init>".equals(name) || "<clinit>".equals(name)) {
			MemberModel member = ownerClass.method(name, descriptor);
			return member != null ? Resolution.found(ownerClass, member) : Resolution.notFound();
		}
		String missing = null;
		if (ownerClass.isInterface()) {
			MemberModel member = ownerClass.method(name, descriptor);
			if (member != null) {
				return Resolution.found(ownerClass, member);
			}
			ClassModel object = lookup.find(OBJECT);
			if (object != null) {
				MemberModel objectMember = object.method(name, descriptor);
				if (objectMember != null && objectMember.visibility() == io.github.sytbiu.upgradeimpact.bytecode.Visibility.PUBLIC
						&& !objectMember.isStatic()) {
					return Resolution.found(object, objectMember);
				}
			}
		}
		else {
			String current = owner;
			while (current != null) {
				ClassModel model = lookup.find(current);
				if (model == null) {
					missing = current;
					break;
				}
				MemberModel member = model.method(name, descriptor);
				if (member != null) {
					return Resolution.found(model, member);
				}
				current = model.superName();
			}
		}
		// Superinterfaces of the owner and of every superclass reached.
		Resolution fromInterfaces = searchSuperinterfaces(ownerClass, name, descriptor);
		if (fromInterfaces.isFound()) {
			return fromInterfaces;
		}
		if (missing == null && fromInterfaces.outcome() == Outcome.UNKNOWN) {
			missing = fromInterfaces.missingClass();
		}
		return missing != null ? Resolution.unknown(missing) : Resolution.notFound();
	}

	private Resolution searchSuperinterfaces(ClassModel start, String name, String descriptor) {
		Deque<String> queue = new ArrayDeque<>();
		Set<String> seen = new HashSet<>();
		String missing = null;
		ClassModel current = start;
		while (current != null) {
			queue.addAll(current.interfaces());
			if (current.isInterface() || current.superName() == null) {
				break;
			}
			current = lookup.find(current.superName());
		}
		while (!queue.isEmpty()) {
			String itf = queue.removeFirst();
			if (!seen.add(itf)) {
				continue;
			}
			ClassModel model = lookup.find(itf);
			if (model == null) {
				missing = missing == null ? itf : missing;
				continue;
			}
			MemberModel member = model.method(name, descriptor);
			if (member != null && !member.isPrivate() && !member.isStatic()) {
				return Resolution.found(model, member);
			}
			queue.addAll(model.interfaces());
		}
		return missing != null ? Resolution.unknown(missing) : Resolution.notFound();
	}

	/** Field resolution: the class itself, then its superinterfaces, then its superclass. */
	Resolution resolveField(String owner, String name, String descriptor) {
		return resolveField(owner, name, descriptor, new HashSet<>());
	}

	private Resolution resolveField(String owner, String name, String descriptor, Set<String> seen) {
		if (owner == null || !seen.add(owner)) {
			return Resolution.notFound();
		}
		ClassModel model = lookup.find(owner);
		if (model == null) {
			return Resolution.unknown(owner);
		}
		MemberModel field = model.field(name, descriptor);
		if (field != null) {
			return Resolution.found(model, field);
		}
		String missing = null;
		for (String itf : model.interfaces()) {
			Resolution r = resolveField(itf, name, descriptor, seen);
			if (r.isFound()) {
				return r;
			}
			if (r.outcome() == Outcome.UNKNOWN && missing == null) {
				missing = r.missingClass();
			}
		}
		Resolution fromSuper = resolveField(model.superName(), name, descriptor, seen);
		if (fromSuper.isFound()) {
			return fromSuper;
		}
		if (missing == null && fromSuper.outcome() == Outcome.UNKNOWN) {
			missing = fromSuper.missingClass();
		}
		return missing != null ? Resolution.unknown(missing) : Resolution.notFound();
	}

	/**
	 * All classes and interfaces above {@code start} (excluding it). {@code missing} receives the
	 * names of supertypes no lookup knows.
	 */
	List<ClassModel> supertypes(ClassModel start, Set<String> missing) {
		List<ClassModel> result = new ArrayList<>();
		Deque<String> queue = new ArrayDeque<>();
		Set<String> seen = new HashSet<>();
		if (start.superName() != null) {
			queue.add(start.superName());
		}
		queue.addAll(start.interfaces());
		while (!queue.isEmpty()) {
			String name = queue.removeFirst();
			if (!seen.add(name)) {
				continue;
			}
			ClassModel model = lookup.find(name);
			if (model == null) {
				missing.add(name);
				continue;
			}
			result.add(model);
			if (model.superName() != null) {
				queue.add(model.superName());
			}
			queue.addAll(model.interfaces());
		}
		return result;
	}

	/** Whether {@code sub} is {@code ancestor} or has it among its superclasses or interfaces. */
	boolean isSubtypeOf(String sub, String ancestor) {
		if (sub.equals(ancestor)) {
			return true;
		}
		ClassModel model = lookup.find(sub);
		if (model == null) {
			return false;
		}
		for (ClassModel superType : supertypes(model, new HashSet<>())) {
			if (superType.name().equals(ancestor)) {
				return true;
			}
		}
		return false;
	}

	/** Same-name methods visible from {@code owner}, used to suggest what a removed method became. */
	List<String[]> sameNameMethods(String owner, String name) {
		List<String[]> result = new ArrayList<>();
		ClassModel ownerClass = lookup.find(owner);
		if (ownerClass == null) {
			return result;
		}
		List<ClassModel> classes = new ArrayList<>();
		classes.add(ownerClass);
		if (!"<init>".equals(name)) {
			classes.addAll(supertypes(ownerClass, new HashSet<>()));
		}
		Set<String> seenKeys = new HashSet<>();
		for (ClassModel model : classes) {
			if (OBJECT.equals(model.name()) && !OBJECT.equals(owner)) {
				continue;
			}
			for (MemberModel member : model.methods().values()) {
				if (member.name().equals(name) && !member.isSynthetic() && !member.isPrivate()
						&& seenKeys.add(member.key())) {
					result.add(new String[] { model.name(), member.descriptor() });
				}
			}
		}
		return result;
	}

}
