package io.github.sytbiu.upgradeimpact.bytecode;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.objectweb.asm.Opcodes;

/**
 * The parts of a class file that matter for linking: its kind, supertypes and declared
 * members.
 *
 * @param name       internal name, e.g. {@code com/example/Foo$Bar}
 * @param access     class access flags (for nested classes, the flags from the InnerClasses
 *                   attribute are merged in so that {@code private}/{@code protected} nested
 *                   classes are seen as such)
 * @param superName  internal name of the superclass, {@code null} for {@code java/lang/Object}
 * @param interfaces internal names of the directly implemented interfaces
 * @param methods    declared methods keyed by {@link MemberModel#key()}
 * @param fields     declared fields keyed by {@link MemberModel#key()}
 * @param deprecated whether the class is marked deprecated
 */
public record ClassModel(String name, int access, String superName, List<String> interfaces,
		Map<String, MemberModel> methods, Map<String, MemberModel> fields, boolean deprecated) {

	public ClassModel {
		interfaces = List.copyOf(interfaces);
		methods = Collections.unmodifiableMap(methods);
		fields = Collections.unmodifiableMap(fields);
	}

	public boolean isInterface() {
		return (access & Opcodes.ACC_INTERFACE) != 0;
	}

	public boolean isAbstract() {
		return (access & Opcodes.ACC_ABSTRACT) != 0;
	}

	public boolean isFinal() {
		return (access & Opcodes.ACC_FINAL) != 0;
	}

	public Visibility visibility() {
		return Visibility.of(access);
	}

	/** The package part of the internal name, e.g. {@code com/example}; empty for the default package. */
	public String packageName() {
		return packageOf(name);
	}

	public static String packageOf(String internalName) {
		int slash = internalName.lastIndexOf('/');
		return slash < 0 ? "" : internalName.substring(0, slash);
	}

	public MemberModel method(String name, String descriptor) {
		return methods.get(MemberModel.key(name, descriptor));
	}

	public MemberModel field(String name, String descriptor) {
		return fields.get(MemberModel.key(name, descriptor));
	}

}
